package ru.gidravpn.hydra.data.dpi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Автоподбор стратегии обхода DPI (идея ByeByeDPI, romanvht/ByeByeDPI → «Проверка прокси»), но для человека, а не для знатока:
 * выбираешь, что хочешь открыть (YouTube, Discord, Telegram…), приложение само перебирает стратегии и показывает лучшие
 * с понятным итогом «открылось 11 из 12» по каждой группе.
 *
 * Для каждой стратегии поднимается `ciadpi`, через него открываются сайты выбранных групп по HTTPS, и выигрывает та, где открылось
 * больше. Проверка идёт через локальный SOCKS5, поэтому DPI провайдера видит ровно то же, что увидит реальный трафик.
 * Сначала — проверка «без обхода»: если всё и так открывается, подбирать нечего.
 *
 * Диагностика — порт логики `blockcheck2` из zapret2 (0.8.6):
 *  - если ни один домен не разрешается в IP-адрес, перебор не начинается («test aborted, no reason to continue»);
 *  - DNS, отдающий «пустые» адреса (заглушки) — подмена DNS, обход DPI это не исправит («POSSIBLE DNS HIJACK DETECTED»);
 *  - по обычному HTTP сайт, закрытый по HTTPS, отвечает редиректом на чужой домен — DPI подменяет ответ (`curl_test_http`);
 *  - после перебора закрытые группы проверяются по каждому IP-адресу на уровне TCP (`check_domain_port_block`):
 *    «не отвечает ни один адрес» — блокировка по IP, «домен не разрешается» — проблема с DNS.
 */
object DpiProbe {

    /** Итог по группе сайтов: открылось [ok] из [total]. */
    data class Group(val name: String, val ok: Int, val total: Int)

    data class Result(val strategy: String, val ok: Int, val total: Int, val groups: List<Group> = emptyList()) {
        val ratio get() = if (total == 0) 0.0 else ok.toDouble() / total
        val percent get() = (ratio * 100).toInt()
    }

    /**
     * Диагноз мастера по группам (ключи [DpiStrategies.SITES]). Каждое поле непусто только для групп, где есть проблема.
     */
    data class Diagnostics(
        /** Группы, заблокированные по IP: не открылись ни с одной стратегией, и ни один IP-адрес не отвечает по TCP. */
        val ipBlocked: Set<String> = emptySet(),
        /** Группы, чьи домены не разрешаются в IP-адреса. */
        val unresolved: Set<String> = emptySet(),
        /** Группы, где DNS отдаёт только «пустые» адреса (заглушки) — провайдер подменяет DNS. */
        val dnsHijack: Set<String> = emptySet(),
        /** Группы, где сайт, закрытый по HTTPS, по обычному HTTP отвечает редиректом на чужой домен — DPI подменяет ответ. */
        val httpRedirect: Set<String> = emptySet(),
    )

    /** Режим: быстрый — первые [QUICK] стратегий, полный — все. */
    const val QUICK = 15

    /** Сколько сайтов группы проверяем по IP-адресам (резолвинг, TCP, HTTP-редирект). */
    const val IP_CHECK_SITES = 4

    /** Коды, по которым blockcheck2 смотрит `Location` (301, 302, 307, 308). */
    val REDIRECT_CODES = setOf(301, 302, 307, 308)

    /** Итог одного запроса: [OPEN] — сайт ответил, [CLOSED] — таймаут или сброс (похоже на DPI), [UNRESOLVED] — домен не разрешается. */
    enum class Outcome { OPEN, CLOSED, UNRESOLVED }

    private fun proxy(port: Int) = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))

    private class Target(val host: String, val port: Int)

    private fun target(site: String): Target? {
        val u = runCatching { URL(if (site.startsWith("http")) site else "https://$site") }.getOrNull() ?: return null
        val host = u.host.takeIf { it.isNotEmpty() && it.length <= 255 } ?: return null
        return Target(host, if (u.port > 0) u.port else u.defaultPort)
    }

    private fun connect(site: String, port: Int, timeoutMs: Int, scheme: String = "https"): HttpURLConnection? {
        val t = target(site) ?: return null
        val authority = if (t.port > 0 && t.port != (if (scheme == "https") 443 else 80)) {
            (if (t.host.contains(':')) "[${t.host}]" else t.host) + ":" + t.port
        } else t.host
        val url = runCatching { URL("$scheme://$authority/") }.getOrNull() ?: return null
        val c = url.openConnection(proxy(port)) as? HttpURLConnection ?: return null
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        c.instanceFollowRedirects = false
        c.setRequestProperty("Connection", "close")
        return c
    }

    /**
     * Редирект «в чужой домен» — так blockcheck2 распознаёт подмену ответа: код 301/302/307/308, а `Location` ведёт
     * не на тот же домен (относительный адрес и переход на свой же домен или поддомен — нормальные редиректы сайта).
     */
    fun suspiciousRedirect(host: String, location: String?): Boolean {
        val low = location?.trim()?.lowercase() ?: return false
        if (!(low.startsWith("http://") || low.startsWith("https://"))) return false
        var a = low.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val h = if (a.startsWith("[")) a.substring(1).substringBefore(']') else a.substringBeforeLast(':')
        if (h.isEmpty() || h == host.lowercase()) return false
        val site = host.lowercase()
        return !(h.endsWith(".$site") || site.endsWith(".$h"))
    }

    /** Один запрос по HTTPS: любой HTTP-ответ (даже 403/404) — сайт достижим, значит, ClientHello дошёл. */
    fun outcome(site: String, port: Int, timeoutMs: Int): Outcome {
        var c: HttpURLConnection? = null
        return try {
            c = connect(site, port, timeoutMs) ?: return Outcome.CLOSED
            if (c.responseCode > 0) Outcome.OPEN else Outcome.CLOSED
        } catch (_: java.net.UnknownHostException) {
            Outcome.UNRESOLVED
        } catch (_: Exception) {
            Outcome.CLOSED
        } finally { runCatching { c?.disconnect() } }
    }

    fun reachable(site: String, port: Int, timeoutMs: Int): Boolean = outcome(site, port, timeoutMs) == Outcome.OPEN

    /**
     * Отвечает ли сайт по обычному HTTP редиректом на чужой домен (через уже запущенный прокси на [port]). Так выглядит
     * подмена ответа провайдером: по HTTPS соединение сбрасывается, а по HTTP вместо сайта отдаётся редирект на заглушку.
     */
    fun httpRedirect(site: String, port: Int, timeoutMs: Int): Boolean {
        var c: HttpURLConnection? = null
        return try {
            c = connect(site, port, timeoutMs, scheme = "http") ?: return false
            val code = c.responseCode
            code in REDIRECT_CODES && suspiciousRedirect(target(site)?.host ?: "", c.getHeaderField("Location"))
        } catch (_: Exception) {
            false
        } finally { runCatching { c?.disconnect() } }
    }

    /**
     * Отвечает ли сайт на уровне TCP: SOCKS5 CONNECT через уже запущенный `ciadpi` на [port], без TLS. `ciadpi` отвечает на запрос
     * только после соединения с сервером (проверено на v0.17.3), поэтому «успех» = TCP-путь до сервера открыт. Если он закрыт,
     * ни одна стратегия не поможет: стратегии меняют только ClientHello/HTTP после установки TCP.
     */
    fun tcpReachable(site: String, port: Int, timeoutMs: Int): Boolean {
        val t = target(site) ?: return false
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                s.soTimeout = timeoutMs
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                out.write(byteArrayOf(5, 1, 0)); out.flush()
                if (inp.read() != 5 || inp.read() != 0) return false
                val h = t.host.toByteArray(Charsets.ISO_8859_1)
                out.write(byteArrayOf(5, 1, 0, 3, h.size.toByte())); out.write(h)
                out.write(byteArrayOf((t.port shr 8).toByte(), t.port.toByte())); out.flush()
                inp.read() == 5 && inp.read() == 0
            }
        } catch (_: Exception) { false }
    }

    /** Все адреса домена по системному резолверу (как `mdig_resolve_all` в blockcheck2); пусто — не разрешается. */
    suspend fun resolveAll(host: String, timeoutMs: Int): List<InetAddress> = withContext(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs.toLong()) { runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList()) }
            ?: emptyList()
    }

    /**
     * «Пустой» адрес, который провайдерские DNS выдают вместо заблокированного домена: loopback, 0.0.0.0, частные и
     * служебные диапазоны (10/8, 172.16/12, 192.168/16, 100.64/10, 240/4), для IPv6 — loopback и unique-local.
     */
    fun isBogus(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        return if (a is Inet4Address) {
            val b = a.address
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            (b0 == 100 && (b1 and 0xC0) == 64) || (b0 and 0xF0) == 0xF0
        } else {
            (a.address[0].toInt() and 0xFE) == 0xFC
        }
    }

    /** Прямое TCP-соединение с адресом (как `netcat -z` в blockcheck2). */
    fun tcpOpen(addr: InetAddress, port: Int, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(addr, port), timeoutMs); true }
    } catch (_: Exception) { false }

    private class Measured(val result: Result, val outcomes: Map<String, Outcome>)

    /** Достижимость всех сайтов групп через уже запущенный прокси на [port]; итог по каждому сайту сохраняется. */
    private suspend fun measure(strategy: String, groups: Map<String, List<String>>, port: Int, timeoutMs: Int, concurrency: Int, requests: Int = 1): Measured =
        coroutineScope {
            val sem = Semaphore(concurrency)
            // Сайт открыт, если ответило большинство из [requests] попыток; иначе — самая частая причина отказа.
            val need = requests / 2 + 1
            val checks = groups.map { (g, sites) ->
                g to sites.map { s ->
                    async {
                        val got = List(requests) { sem.withPermit { outcome(s, port, timeoutMs) } }
                        s to (if (got.count { it == Outcome.OPEN } >= need) Outcome.OPEN else got.filter { it != Outcome.OPEN }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Outcome.CLOSED)
                    }
                }
            }
            val per = checks.map { (g, list) -> list.awaitAll().let { rs -> Group(g, rs.count { it.second == Outcome.OPEN }, rs.size) to rs } }
            Measured(Result(strategy, per.sumOf { it.first.ok }, per.sumOf { it.first.total }, per.map { it.first }), per.flatMap { it.second }.toMap())
        }

    /** Cache резолвинга за время работы мастера. */
    private class Resolver(private val timeoutMs: Int) {
        private val cache = ConcurrentHashMap<String, List<InetAddress>>()
        suspend fun ips(host: String): List<InetAddress> = cache[host] ?: resolveAll(host, timeoutMs).also { cache[host] = it }
    }

    /** Группы, где DNS отдаёт только «пустые» адреса хотя бы для одного сайта. */
    private suspend fun dnsHijack(groups: Map<String, List<String>>, r: Resolver): Set<String> = coroutineScope {
        groups.map { (g, sites) ->
            async { g to sites.take(IP_CHECK_SITES).any { s -> target(s)?.let { t -> r.ips(t.host).let { it.isNotEmpty() && it.all { isBogus(it) } } } == true } }
        }.awaitAll().filter { it.second }.map { it.first }.toSet()
    }

    /**
     * Диагноз по группам, где ни один сайт не открылся ни с одной стратегией: по каждому адресу домена — TCP.
     * Все сайты группы не разрешаются → [Diagnostics.unresolved]; адреса есть, но ни один не отвечает → [Diagnostics.ipBlocked].
     */
    private suspend fun portBlockDiagnose(failed: Set<String>, groups: Map<String, List<String>>, r: Resolver, timeoutMs: Int): Pair<Set<String>, Set<String>> = coroutineScope {
        val per = failed.map { g ->
            async {
                val sites = groups[g].orEmpty().take(IP_CHECK_SITES)
                val siteStates = sites.map { s -> async {
                    val t = target(s) ?: return@async null
                    val ips = r.ips(t.host)
                    if (ips.isEmpty()) null else ips.any { ip -> runCatching { tcpOpen(ip, t.port, timeoutMs) }.getOrDefault(false) }
                } }.awaitAll()
                g to when {
                    siteStates.isNotEmpty() && siteStates.all { it == null } -> "unresolved"
                    siteStates.none { it == true } -> "ip"
                    else -> null
                }
            }
        }.awaitAll()
        per.filter { it.second == "ip" }.map { it.first }.toSet() to per.filter { it.second == "unresolved" }.map { it.first }.toSet()
    }

    /**
     * @param strategies аргументы движка [engine].
     * @param groups группа → сайты (см. [DpiStrategies.SITES]).
     * @param engine движок, которым проверяются стратегии (проверка «без обхода» — тем же движком без приёмов).
     * @param start запускает `ciadpi` с этими аргументами и возвращает то, чем его остановить (бросает, если не поднялся).
     * @param onBaseline результат проверки без обхода (приходит первым).
     * @param onResult после каждой стратегии: (номер с 1, всего, результат).
     * @param stopAtFull остановиться, как только нашлась стратегия, открывающая всё.
     * @return результаты по убыванию доли открытых (при равенстве — в порядке списка); пусто, если ни один домен не разрешается.
     */
    suspend fun run(
        strategies: List<String>,
        groups: Map<String, List<String>>,
        port: Int,
        timeoutMs: Int = 3500,
        concurrency: Int = 16,
        stopAtFull: Boolean = true,
        requests: Int = 1,
        /** Пауза между проверками стратегий, мс. */
        delayMs: Long = 0,
        /** SNI для `{sni}` в стратегиях. */
        sni: String = DpiStrategies.FAKE_SNI,
        engine: DpiEngine = DpiEngine.BYEDPI,
        start: (List<String>) -> AutoCloseable,
        onBaseline: (Result) -> Unit = {},
        onResult: (Int, Int, Result) -> Unit = { _, _, _ -> },
        /** После прогона: группы, где не открылся ни один сайт ни с одной стратегией и которые не отвечают даже по TCP (блокировка по IP). */
        onIpBlocked: (Set<String>) -> Unit = {},
        /**
         * Диагноз мастера: сперва (после проверки «без обхода») — подмена DNS и HTTP-редирект, в конце — блокировка по IP
         * и неразрешающиеся домены. Каждым вызовом приходит полный набор известного на этот момент.
         */
        onDiagnosed: (Diagnostics) -> Unit = {},
    ): List<Result> = withContext(Dispatchers.IO) {
        val resolver = Resolver(timeoutMs * 2)
        val total = groups.values.sumOf { it.size }
        val bare = DpiArgs.bare(port, engine = engine)
        val (base, baseline) = runCatching { start(bare) }.fold(
            onSuccess = { p ->
                try {
                    // Прогрев: первое соединение в свежем процессе (классы, DNS, TLS) медленнее остальных и ложно «не открывается».
                    groups.values.firstOrNull()?.firstOrNull()?.let { reachable(it, port, timeoutMs * 2) }
                    measure("", groups, port, timeoutMs * 2, concurrency, requests)
                } finally { runCatching { p.close() } }
            },
            onFailure = { Measured(Result("", 0, total), groups.values.flatten().associateWith { Outcome.CLOSED }) },
        ).let { it.result to it.outcomes }
        onBaseline(base)

        val dnsHijack = dnsHijack(groups, resolver)
        // По обычному HTTP проверяем только сайты, закрытые по HTTPS: для открытых неважно, что отвечает HTTP.
        val closed = groups.mapValues { (_, sites) -> sites.filter { baseline[it] == Outcome.CLOSED }.take(IP_CHECK_SITES) }
        val redirected = if (closed.values.all { it.isEmpty() }) emptySet() else
            runCatching { start(bare) }.fold(
                onSuccess = { p ->
                    try {
                        coroutineScope {
                            val sem = Semaphore(8)
                            closed.map { (g, sites) ->
                                async { g to sites.map { s -> async { sem.withPermit { httpRedirect(s, port, timeoutMs) } } }.awaitAll().any { it } }
                            }.awaitAll().filter { it.second }.map { it.first }.toSet()
                        }
                    } finally { runCatching { p.close() } }
                },
                onFailure = { emptySet() },
            )
        onDiagnosed(Diagnostics(dnsHijack = dnsHijack, httpRedirect = redirected))

        // blockcheck2: если домены не разрешаются, перебирать стратегии бессмысленно — «no reason to continue».
        val allUnresolved = total > 0 && baseline.values.isNotEmpty() && baseline.values.all { it == Outcome.UNRESOLVED }
        if (allUnresolved) {
            onIpBlocked(emptySet())
            onDiagnosed(Diagnostics(unresolved = groups.keys.toSet(), dnsHijack = dnsHijack, httpRedirect = redirected))
            return@withContext emptyList()
        }

        val out = mutableListOf<Result>()
        for ((i, s) in strategies.withIndex()) {
            ensureActive()
            val r = runCatching { start(DpiArgs.build(s, port, sni = sni, engine = engine)) }.fold(
                onSuccess = { p -> try { measure(s, groups, port, timeoutMs, concurrency, requests).result } finally { runCatching { p.close() } } },
                onFailure = { Result(s, 0, total) },
            )
            out += r
            onResult(i + 1, strategies.size, r)
            if (stopAtFull && r.total > 0 && r.ok == r.total) break
            if (delayMs > 0 && i < strategies.size - 1) delay(delayMs)
        }
        // 0.8.5: группа не открылась ни разу — проверяем, доходит ли до серверов хотя бы TCP.
        // 0.8.6 (blockcheck2): по каждому адресу домена, напрямую; «не разрешается» отличается от «не отвечает».
        val failed = groups.keys.filter { g -> (base.groups + out.flatMap { it.groups }).none { it.name == g && it.ok > 0 } }
        val (ipBlocked, unresolved) = if (failed.isEmpty()) emptySet<String>() to emptySet<String>() else portBlockDiagnose(failed.toSet(), groups, resolver, timeoutMs * 2)
        onIpBlocked(ipBlocked)
        onDiagnosed(Diagnostics(ipBlocked = ipBlocked, unresolved = unresolved, dnsHijack = dnsHijack, httpRedirect = redirected))
        out.sortedByDescending { it.ratio }
    }
}
