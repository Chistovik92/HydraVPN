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
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Автоподбор стратегии обхода DPI (идея ByeByeDPI, romanvht/ByeByeDPI → «Проверка прокси»), но для человека, а не для знатока:
 * выбираешь, что хочешь открыть (YouTube, Discord, Telegram…), приложение само перебирает стратегии и показывает лучшие
 * с понятным итогом «открылось 11 из 12» по каждой группе.
 *
 * Для каждой стратегии поднимается `ciadpi`, через него открываются сайты выбранных групп по HTTPS, и выигрывает та, где открылось
 * больше. Проверка идёт через локальный SOCKS5, поэтому DPI провайдера видит ровно то же, что увидит реальный трафик.
 * Сначала — проверка «без обхода»: если всё и так открывается, подбирать нечего.
 *
 * Диагностика — порт логики `blockcheck2` из zapret2 (`blockcheck.sh`, master `5fa754d`; 0.8.6):
 *  - если ни один домен не разрешается в IP-адрес, перебор не начинается («test aborted, no reason to continue»);
 *  - DNS, отдающий «пустые» адреса (заглушки) — подмена DNS, обход DPI это не исправит («POSSIBLE DNS HIJACK DETECTED»);
 *  - по обычному HTTP сайт, закрытый по HTTPS, отвечает редиректом на чужой домен — DPI подменяет ответ (`curl_test_http`);
 *  - после перебора закрытые группы проверяются по каждому IP-адресу на уровне TCP (`check_domain_port_block`):
 *    «не отвечает ни один адрес» — блокировка по IP, «домен не разрешается» — проблема с DNS;
 *  - уровень скана quick / standard / force ([DpiScanLevel]);
 *  - TLS 1.2 и TLS 1.3 — отдельные проверки (`curl_test_https_tls12`, `curl_test_https_tls13`), HTTP/3 — `curl_test_http3`;
 *  - подмена IP (`check_dpi_ip_block`): закрытый домен на чужом («чистом») адресе и чистый домен на адресах закрытого.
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
        /**
         * `check_dns_spoof` (blockcheck.sh): ни один IPv4-адрес сайта из системного DNS нет в ответе публичного DNS
         * (запрос напрямую, минуя системный резолвер) — провайдер может подменять ответы DNS.
         */
        val dnsMismatch: Set<String> = emptySet(),
        /** Группы, где сайт, закрытый по HTTPS, по обычному HTTP отвечает редиректом на чужой домен — DPI подменяет ответ. */
        val httpRedirect: Set<String> = emptySet(),
        /**
         * `check_dpi_ip_block`: закрытый без обхода домен (SNI) открывается, если соединиться с «чистым» адресом — блокировка не по имени
         * (по IP или через DNS), стратегии, меняющие ClientHello, здесь не помогут.
         */
        val ipSubstituted: Set<String> = emptySet(),
        /** `check_dpi_ip_block`: закрытый домен режется и на чистом адресе, а чистый домен доходит до адресов закрытого — DPI блокирует по имени (SNI). */
        val sniBlock: Set<String> = emptySet(),
        /** Группы, где закрытый без обхода сайт открывается по принудительному TLS 1.2 (`curl_test_https_tls12`). */
        val tls12Opens: Set<String> = emptySet(),
        /** Группы, где закрытый без обхода сайт открывается по принудительному TLS 1.3 (`curl_test_https_tls13`). */
        val tls13Opens: Set<String> = emptySet(),
        /** «Чистый» адрес не открывается без обхода — проверка подмены IP пропущена («skipping this test»). */
        val cleanUnavailable: Boolean = false,
        /** Проверки, которых эта платформа не умеет («installed curl version does not support … tests disabled»). */
        val unavailable: Set<Protocol> = emptySet(),
        /**
         * Движок обхода не запустился ни без приёмов, ни с одной стратегией (текст — последняя ошибка запуска): сайты не проверялись,
         * это не «сайты закрыты». Для пакетного движка (zapret / zapret2) причину сообщает вызывающий код.
         */
        val engineFailed: String? = null,
    )

    /** Режим «быстро»: первые столько готовых стратегий. */
    const val QUICK = 15

    /** «Чистый» домен для проверки подмены IP (`UNBLOCKED_DOM`, blockcheck.sh:50). */
    const val CLEAN_HOST = "iana.org"

    /** Сколько сайтов группы проверяем по IP-адресам (резолвинг, TCP, HTTP-редирект, TLS, подмена IP). */
    const val IP_CHECK_SITES = 4

    /** Сколько адресов закрытого домена проверяем в подмене IP («testing $UNBLOCKED_DOM on $blocked_ip» — у blockcheck2 все). */
    const val SUBSTITUTION_IPS = 4

    /** Коды, по которым blockcheck2 смотрит `Location` (301, 302, 307, 308). */
    val REDIRECT_CODES = setOf(301, 302, 307, 308)

    /** Публичные DNS для сравнения с системным (blockcheck.sh `DNSCHECK_DNS`: 8.8.8.8, 1.1.1.1, 77.88.8.1) — по очереди до первого ответившего. */
    val PUBLIC_DNS = listOf("8.8.8.8", "1.1.1.1")

    /** Сколько адресов домена проверяются по TCP одновременно (блокировка по IP, подмена IP). */
    private const val IP_CONCURRENCY = 8

    /** Итог одного запроса: [OPEN] — сайт ответил, [CLOSED] — таймаут или сброс (похоже на DPI), [UNRESOLVED] — домен не разрешается. */
    enum class Outcome { OPEN, CLOSED, UNRESOLVED }

    /**
     * Протокол, которым мастер обращается к сайтам (blockcheck2 запускает подбор отдельно для каждой проверки: `check_domain_http_tcp
     * curl_test_https_tls12`, `…_tls13`, `check_domain_http_udp curl_test_http3`, blockcheck.sh:1825-1844).
     */
    enum class Protocol(val id: String) {
        /** Как договариваются клиент и сервер (умолчание; иначе мастер не умел до переноса blockcheck2). */
        AUTO("auto"),
        /** `curl_test_https_tls12` (735-743): `--tlsv1.2 --tls-max 1.2` — «do not use tls 1.3 to make sure server certificate is not encrypted». */
        TLS12("tls12"),
        /** `curl_test_https_tls13` (744-752): `--tlsv1.3 --tls-max 1.3` — «force TLS1.3 mode». */
        TLS13("tls13"),
        /** `curl_test_http3` (754-761): `--http3-only` — «force QUIC only mode without tcp». */
        HTTP3("http3");

        companion object {
            /** Значение из настроек; отсутствующее и неизвестное — [AUTO]. */
            fun fromId(s: String?): Protocol = entries.firstOrNull { it.id == s?.trim()?.lowercase() } ?: AUTO
        }
    }

    /**
     * HTTP/3 (QUIC): в HTTP-стеке Hydra на JVM и Android нет клиента QUIC, способного сделать запрос «только по HTTP/3», поэтому
     * проверка недоступна — как у blockcheck2 с curl без QUIC: «installed curl version does not support http3 QUIC. tests disabled.»
     * (blockcheck.sh:2016).
     */
    const val SUPPORTS_HTTP3 = false

    private const val TLS12 = "TLSv1.2"
    private const val TLS13 = "TLSv1.3"

    /** Версии TLS, которые умеет стек платформы (TLS 1.3 появляется в Android 10; иначе «does not support TLS 1.3. tests disabled», 2001). */
    private val tlsVersions: Set<String> by lazy {
        runCatching { (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket().use { s -> (s as SSLSocket).supportedProtocols.toSet() } }
            .getOrDefault(emptySet())
    }

    /** Умеет ли платформа обращаться к сайтам по этому протоколу. */
    fun supports(protocol: Protocol): Boolean = when (protocol) {
        Protocol.AUTO -> true
        Protocol.TLS12 -> TLS12 in tlsVersions
        Protocol.TLS13 -> TLS13 in tlsVersions
        Protocol.HTTP3 -> SUPPORTS_HTTP3
    }

    /** Проверки, недоступные на этой платформе. */
    val unavailable: Set<Protocol> get() = Protocol.entries.filter { !supports(it) }.toSet()

    /** Итог отдельной проверки протокола или подмены IP: сервер ответил / таймаут или сброс / платформа не умеет. */
    enum class Verdict { OPEN, CLOSED, NOT_AVAILABLE }

    private fun proxy(port: Int) = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))

    /** Вместо порта: запрос напрямую, без прокси — для движков, которые правят пакеты самой системы (zapret, zapret2). */
    const val DIRECT = -1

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
        val c = url.openConnection(if (port == DIRECT) Proxy.NO_PROXY else proxy(port)) as? HttpURLConnection ?: return null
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
     * Один запрос по выбранному протоколу. TLS 1.2 / TLS 1.3 — рукопожатие через движок без приёмов ([tlsHandshake]): «сайт открыт»,
     * если сервер ответил на ClientHello именно этой версии; домен не разрешается — [Outcome.UNRESOLVED] ([unresolved], резолвинг
     * кэшируется за время работы мастера).
     */
    suspend fun outcome(site: String, port: Int, timeoutMs: Int, protocol: Protocol, unresolved: suspend (String) -> Boolean): Outcome = when (protocol) {
        Protocol.AUTO -> outcome(site, port, timeoutMs)
        Protocol.TLS12, Protocol.TLS13 -> {
            val t = target(site) ?: return Outcome.CLOSED
            if (unresolved(t.host)) Outcome.UNRESOLVED
            else when (tlsHandshake(t.host, t.port, viaSocks = if (port == DIRECT) null else port, version = if (protocol == Protocol.TLS12) TLS12 else TLS13, timeoutMs = timeoutMs)) {
                Verdict.OPEN -> Outcome.OPEN
                Verdict.CLOSED, Verdict.NOT_AVAILABLE -> Outcome.CLOSED
            }
        }
        // HTTP/3 недоступен на этой платформе ([SUPPORTS_HTTP3]); `run` до измерений с ним не доходит.
        Protocol.HTTP3 -> Outcome.CLOSED
    }

    /**
     * Отвечает ли сайт по обычному HTTP редиректом на чужой домен (через уже запущенный прокси на [port] или напрямую — [DIRECT]). Так выглядит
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

    /** SOCKS5 без авторизации: CONNECT к [host]:[port] через прокси на [proxyPort]. При [ip] соединение идёт к этому адресу, а не к адресу домена. */
    private fun socksConnect(s: Socket, proxyPort: Int, host: String, port: Int, ip: InetAddress?, timeoutMs: Int): Boolean {
        s.connect(InetSocketAddress("127.0.0.1", proxyPort), timeoutMs)
        s.soTimeout = timeoutMs
        val out = s.getOutputStream()
        val inp = s.getInputStream()
        out.write(byteArrayOf(5, 1, 0)); out.flush()
        if (inp.read() != 5 || inp.read() != 0) return false
        when {
            ip is Inet6Address -> { out.write(byteArrayOf(5, 1, 0, 4)); out.write(ip.address) }
            ip != null -> { out.write(byteArrayOf(5, 1, 0, 1)); out.write(ip.address) }
            else -> {
                val h = host.toByteArray(Charsets.ISO_8859_1)
                out.write(byteArrayOf(5, 1, 0, 3, h.size.toByte())); out.write(h)
            }
        }
        out.write(byteArrayOf((port shr 8).toByte(), port.toByte())); out.flush()
        // Ответ: VER REP RSV ATYP BND.ADDR BND.PORT — после успеха дочитываем ровно длину адреса, чтобы движок увидел конец чтения.
        val ver = inp.read(); val rep = inp.read()
        if (ver != 5 || rep != 0) return false
        inp.read()
        val len = when (inp.read()) { 1 -> 4; 4 -> 16; 3 -> inp.read(); else -> -1 }
        if (len < 0) return false
        var left = len + 2
        val buf = ByteArray(left)
        while (left > 0) {
            val n = inp.read(buf, 0, left)
            if (n < 0) return false
            left -= n
        }
        return true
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

    private val trustAll: X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }

    /** Контекст без проверки сертификата: диагностике важен только сам факт ответа сервера, данные не передаются. */
    private val diagnosticTls: SSLContext by lazy { SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAll), null) } }

    /** Доверие для проверки подстановкой IP (null — системное хранилище); тесты подставляют свой ключ. */
    var substitutionTrust: X509TrustManager? = null

    /** Контекст с проверкой сертификата, как curl в blockcheck (`curl_with_subst_ip`): сайт на чужом адресе должен предъявить свой сертификат. */
    private fun verifiedTls(): SSLContext = SSLContext.getInstance("TLS").apply { init(null, substitutionTrust?.let { arrayOf(it) }, null) }

    private fun isIpLiteral(host: String): Boolean = host.contains(':') || host.all { it.isDigit() || it == '.' }

    /**
     * Рукопожатие TLS с именем [host] (SNI) — порту 443. Соединение: напрямую с [connectIp] (подстановка адреса — `curl --connect-to
     * host::ip`, `curl_with_subst_ip`, blockcheck.sh:649-664: имя и порт сайта остаются, меняется только адрес) либо через SOCKS5
     * на порту [viaSocks] (движок без приёмов). [version] — принудительная версия протокола (`--tlsv1.x --tls-max 1.x`, 1866-1869);
     * null — версия по договорённости клиента и сервера. [verify] — сертификат проверяется и должен соответствовать [host]
     * (подстановка IP); иначе доверяется любой сертификат.
     *
     * «Открыто» — сервер ответил и рукопожатие завершено (для TLS 1.2 это включает и ответ сервера с сертификатом: «encrypted with
     * server reply risk»). Любая ошибка (таймаут, сброс, alert, отказ прокси) — закрыто, как у curl любой код, кроме 0.
     */
    fun tlsHandshake(host: String, port: Int, connectIp: InetAddress? = null, viaSocks: Int? = null, version: String? = null, timeoutMs: Int, verify: Boolean = false): Verdict {
        if (version != null && version !in tlsVersions) return Verdict.NOT_AVAILABLE
        return try {
            val raw = Socket()
            try {
                if (viaSocks != null) {
                    if (!socksConnect(raw, viaSocks, host, port, connectIp, timeoutMs)) return Verdict.CLOSED
                } else {
                    val addr = connectIp ?: InetSocketAddress(host, port).address ?: return Verdict.CLOSED
                    raw.connect(InetSocketAddress(addr, port), timeoutMs)
                }
                raw.soTimeout = timeoutMs
                val ssl = (if (verify) verifiedTls() else diagnosticTls).socketFactory.createSocket(raw, host, port, true) as SSLSocket
                if (version != null) ssl.enabledProtocols = arrayOf(version)
                if (!isIpLiteral(host)) runCatching {
                    ssl.sslParameters = ssl.sslParameters.apply {
                        serverNames = listOf(SNIHostName(host))
                        if (verify) endpointIdentificationAlgorithm = "HTTPS"
                    }
                }
                ssl.use { it.startHandshake() }
                Verdict.OPEN
            } finally { runCatching { raw.close() } }
        } catch (_: Exception) {
            Verdict.CLOSED
        }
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

    /**
     * A-запись домена из ответа DNS ([packet], первые [len] байт); пусто — ответа нет или он битый. Имена пропускаются
     * вместе со сжатием (указатель `0xC0`), учитываются только записи типа A.
     */
    fun parseDnsA(packet: ByteArray, len: Int = packet.size): List<InetAddress> = runCatching {
        var p = 0
        fun u8(): Int { if (p >= len) throw IllegalStateException("short"); return packet[p++].toInt() and 0xFF }
        fun u16(): Int { val v = u8() shl 8; return v or u8() }
        fun skipName() {
            while (true) {
                val l = u8()
                if (l and 0xC0 == 0xC0) { u8(); return }
                if (l and 0xC0 != 0) throw IllegalStateException("bad label")
                if (l == 0) return
                p += l
                if (p > len) throw IllegalStateException("short")
            }
        }
        fun rdataLen(): Int {
            skipName()
            val type = u16(); u16(); u8(); u8(); u8(); u8()
            return if (type == 1) u16() else -u16()
        }
        u8(); u8()
        u8(); val rcode = u8() and 0x0F
        val qd = u16(); val an = u16(); u16(); u16()
        if (rcode != 0) return@runCatching emptyList<InetAddress>()
        repeat(qd) { skipName(); u16(); u16() }
        val out = mutableListOf<InetAddress>()
        repeat(an) {
            val n = rdataLen()
            if (n < 0) { p += -n } else if (n == 4) {
                if (p + 4 > len) throw IllegalStateException("short")
                out += InetAddress.getByAddress(packet.copyOfRange(p, p + 4)); p += 4
            } else p += n
            if (p > len) throw IllegalStateException("short")
        }
        out
    }.getOrDefault(emptyList())

    /**
     * A-запись [host] напрямую к DNS-серверу [server] (UDP/53), минуя системный резолвер — как `nslookup host server` в
     * blockcheck.sh (`lookup4`). Пусто — сервер не ответил (заблокирован или подменён): вывод из этого не делается.
     */
    fun queryDnsA(host: String, server: String, timeoutMs: Int): List<InetAddress> = try {
        val labels = host.trimEnd('.').split('.').filter { it.isNotEmpty() }
        require(labels.isNotEmpty() && labels.all { l -> l.length in 1..63 && l.all { it.code in 33..126 } })
        val q = java.io.ByteArrayOutputStream()
        q.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (l in labels) { val b = l.toByteArray(Charsets.ISO_8859_1); q.write(b.size); q.write(b, 0, b.size) }
        q.write(byteArrayOf(0, 0, 1, 0, 1))
        val query = q.toByteArray()
        java.net.DatagramSocket().use { s ->
            s.soTimeout = timeoutMs.coerceAtLeast(100)
            s.connect(java.net.InetSocketAddress(server, 53))
            s.send(java.net.DatagramPacket(query, query.size))
            val buf = ByteArray(4096)
            val rp = java.net.DatagramPacket(buf, buf.size)
            s.receive(rp)
            parseDnsA(buf, rp.length)
        }
    } catch (_: Exception) { emptyList() }

    private class Measured(val result: Result, val outcomes: Map<String, Outcome>)

    /** Достижимость всех сайтов групп через уже запущенный прокси на [port]; итог по каждому сайту сохраняется. */
    private suspend fun measure(
        strategy: String, groups: Map<String, List<String>>, port: Int, timeoutMs: Int, concurrency: Int, requests: Int = 1,
        protocol: Protocol = Protocol.AUTO, unresolved: suspend (String) -> Boolean = { false },
    ): Measured = measureGroups(strategy, groups, port, timeoutMs, concurrency, requests, protocol, unresolved)

    /** Итог прямой проверки: результат и то, что показал каждый сайт (нужно диагнозу [diagnoseDirect]). */
    class Direct(val result: Result, val outcomes: Map<String, Outcome>)

    /**
     * (0.8.6-b2) Проверка сайтов напрямую, без прокси ([DIRECT]) — когда перехват делает пакетный движок zapret / zapret2:
     * запрос Hydra проходит через WinDivert точно так же, как трафик остальных программ. Сайт открыт, если ответили
     * все [requests] попыток.
     */
    suspend fun measureDirect(
        strategy: String, groups: Map<String, List<String>>, timeoutMs: Int, concurrency: Int, requests: Int = 1, protocol: Protocol = Protocol.AUTO,
        unresolved: suspend (String) -> Boolean = { false },
    ): Direct = measureGroups(strategy, groups, DIRECT, timeoutMs, concurrency, requests, protocol, unresolved).let { Direct(it.result, it.outcomes) }

    /**
     * (0.8.6-b2) Диагноз мастера пакетного движка (zapret / zapret2) — те же проверки, что в [run], но все соединения прямые
     * (движка в этот момент нет): DNS-заглушки, HTTP-редирект и принудительные TLS 1.2 / 1.3 для сайтов, закрытых без обхода
     * ([base] — проверка «без обхода»), подмена IP.
     */
    suspend fun diagnoseDirect(
        groups: Map<String, List<String>>, base: Direct, timeoutMs: Int, cleanHost: String = CLEAN_HOST,
    ): Diagnostics = coroutineScope {
        val resolver = Resolver(timeoutMs * 2)
        val dnsHijack = dnsHijack(groups, resolver)
        // По обычному HTTP, с принудительными TLS и с чистым адресом проверяем только сайты, закрытые без обхода.
        val closed = groups.mapValues { (_, sites) -> sites.filter { base.outcomes[it] == Outcome.CLOSED }.take(IP_CHECK_SITES) }
        val clean = DpiProbeSettings.normalizeCleanHost(cleanHost)
        val nb = if (closed.values.all { it.isEmpty() }) NoBypass() else runCatching {
            coroutineScope {
                val sem = Semaphore(8)
                val http = closed.map { (g, sites) ->
                    async { g to sites.map { s -> async { sem.withPermit { httpRedirect(s, DIRECT, timeoutMs) } } }.awaitAll().any { it } }
                }.awaitAll().filter { it.second }.map { it.first }.toSet()
                val tls = closed.filter { it.value.isNotEmpty() }.map { (g, sites) ->
                    async { g to sites.map { s -> async { sem.withPermit { tlsPair(s, DIRECT, timeoutMs, resolver) } } }.awaitAll().filterNotNull() }
                }.awaitAll()
                // «Режет TLS 1.3» верно, только если по принудительному TLS 1.3 тот же сайт не открылся (иначе обе строки противоречат друг другу).
                val only12 = tls.filter { (_, v) -> v.any { it.verdicts.getOrElse(0) { Verdict.CLOSED } == Verdict.OPEN } && v.none { it.verdicts.getOrElse(1) { Verdict.CLOSED } == Verdict.OPEN } }.map { it.first }.toSet()
                val only13 = tls.filter { (_, v) -> v.any { it.verdicts.getOrElse(1) { Verdict.CLOSED } == Verdict.OPEN } && v.none { it.verdicts.getOrElse(0) { Verdict.CLOSED } == Verdict.OPEN } }.map { it.first }.toSet()
                NoBypass(redirected = http, tls12 = only12, tls13 = only13)
            }
        }.getOrDefault(NoBypass())
        val substitution = ipSubstitution(closed, clean, resolver, timeoutMs)
        Diagnostics(
            dnsHijack = dnsHijack, dnsMismatch = dnsMismatch(groups, resolver, clean, timeoutMs), httpRedirect = nb.redirected, tls12Opens = nb.tls12, tls13Opens = nb.tls13,
            cleanUnavailable = substitution?.skipped == true, ipSubstituted = substitution?.substituted.orEmpty(), sniBlock = substitution?.sni.orEmpty(),
            unavailable = unavailable,
        )
    }

    /**
     * (0.8.6-b2) Конец диагноза пакетного движка: группы из [failed] не открылись ни с одной стратегией — по каждому адресу
     * домена проверяется TCP (прямой, движок в этот момент не работает): «не отвечает ни один адрес» — блокировка по IP,
     * «домен не разрешается» — проблема с DNS. Как в [run] после перебора.
     */
    suspend fun diagnoseDirectFailed(failed: Set<String>, groups: Map<String, List<String>>, timeoutMs: Int): Pair<Set<String>, Set<String>> =
        if (failed.isEmpty()) emptySet<String>() to emptySet<String>() else portBlockDiagnose(failed, groups, Resolver(timeoutMs * 2), timeoutMs * 2)

    private suspend fun measureGroups(
        strategy: String, groups: Map<String, List<String>>, port: Int, timeoutMs: Int, concurrency: Int, requests: Int = 1,
        protocol: Protocol = Protocol.AUTO, unresolved: suspend (String) -> Boolean = { false },
    ): Measured = coroutineScope {
        val sem = Semaphore(concurrency)
        // Сайт открыт, только если ответили все [requests] попыток (как blockcheck.sh: каждая из REPEATS должна пройти);
        // иначе — самая частая причина отказа.
        val need = requests.coerceAtLeast(1)
        val checks = groups.map { (g, sites) ->
            g to sites.map { s ->
                async {
                    val got = List(requests) { sem.withPermit { outcome(s, port, timeoutMs, protocol, unresolved) } }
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
     * `check_dns_spoof` (blockcheck.sh): «does the system resolver return anything other than public DNS». Адреса сайта из
     * системного резолвера сравниваются с ответом публичного DNS ([PUBLIC_DNS], запрос напрямую). Несовпадение — ни один адрес
     * системного DNS не входит в ответ публичного. Если публичный DNS не отвечает (заблокирован или сам подменён) или «чистый»
     * домен ([cleanHost]) тоже не совпадает (публичный DNS отвечает иначе из-за географии/CDN) — вывод не делается.
     */
    private suspend fun dnsMismatch(groups: Map<String, List<String>>, r: Resolver, cleanHost: String = CLEAN_HOST, timeoutMs: Int): Set<String> = coroutineScope {
        fun host(site: String): String? = target(site)?.host?.takeIf { !isIpLiteral(it) }
        if (host(cleanHost)?.let { mismatch(it, r, timeoutMs) } == true) return@coroutineScope emptySet()
        groups.map { (g, sites) ->
            async { g to sites.take(IP_CHECK_SITES).any { s -> host(s)?.let { mismatch(it, r, timeoutMs) } == true } }
        }.awaitAll().filter { it.second }.map { it.first }.toSet()
    }

    private suspend fun mismatch(host: String, r: Resolver, timeoutMs: Int): Boolean = withContext(Dispatchers.IO) {
        val system = r.ips(host).filterIsInstance<Inet4Address>()
        if (system.isEmpty()) return@withContext false
        val public = PUBLIC_DNS.firstNotNullOfOrNull { dns -> queryDnsA(host, dns, timeoutMs).takeIf { it.isNotEmpty() } } ?: return@withContext false
        system.none { it in public }
    }

    /**
     * Диагноз по группам, где ни один сайт не открылся ни с одной стратегией: по каждому адресу домена — TCP.
     * Все сайты группы не разрешаются → [Diagnostics.unresolved]; адреса есть, но ни один не отвечает → [Diagnostics.ipBlocked].
     */
    private suspend fun portBlockDiagnose(failed: Set<String>, groups: Map<String, List<String>>, r: Resolver, timeoutMs: Int): Pair<Set<String>, Set<String>> = coroutineScope {
        val sem = Semaphore(IP_CONCURRENCY)
        val per = failed.map { g ->
            async {
                val sites = groups[g].orEmpty().take(IP_CHECK_SITES)
                val siteStates = sites.map { s -> async {
                    val t = target(s) ?: return@async null
                    val ips = r.ips(t.host)
                    // Адреса проверяются одновременно: у CDN-доменов их много, по очереди выходило до минуты.
                    if (ips.isEmpty()) null else coroutineScope {
                        ips.map { ip -> async { sem.withPermit { runCatching { tcpOpen(ip, t.port, timeoutMs) }.getOrDefault(false) } } }.awaitAll().any { it }
                    }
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

    /** Что показал сайт, закрытый без обхода, по принудительным версиям TLS (индекс 0 — TLS 1.2, 1 — TLS 1.3). */
    private class TlsPair(val verdicts: List<Verdict>)

    private suspend fun tlsPair(site: String, port: Int, timeoutMs: Int, r: Resolver): TlsPair? = coroutineScope {
        val t = target(site) ?: return@coroutineScope null
        if (r.ips(t.host).isEmpty()) return@coroutineScope null
        TlsPair(listOf(TLS12, TLS13).map { v -> async { tlsHandshake(t.host, t.port, viaSocks = if (port == DIRECT) null else port, version = v, timeoutMs = timeoutMs) } }.awaitAll())
    }

    /** Результат подмены IP ([Diagnostics.ipSubstituted], [Diagnostics.sniBlock]); [skipped] — проверка не состоялась. */
    private class Substitution(val substituted: Set<String> = emptySet(), val sni: Set<String> = emptySet(), val skipped: Boolean = false)

    /**
     * `check_dpi_ip_block` (blockcheck.sh:1697-1727, «IP block tests (requires manual interpretation)») для сайтов, закрытых без обхода:
     *  - «testing $blocked_dom on $unblocked_ip» (1716-1717) — закрытый домен (SNI) на адресе чистого домена. Открывается — блокировка
     *    не по имени, а по IP или через DNS: стратегии, меняющие ClientHello, не помогут → [Substitution.substituted];
     *  - «testing $UNBLOCKED_DOM on $blocked_ip» (1719-1723) — чистый домен на адресах закрытого. Если закрытый домен режется и на
     *    чужом адресе, а чистый до этих адресов доходит — DPI блокирует по имени (SNI) → [Substitution.sniBlock].
     * Первое условие blockcheck2 («testing $UNBLOCKED_DOM on it's original ip», 1708-1714: чистый домен открывается сам и разрешается)
     * проверяет вызывающий код — через движок без приёмов.
     */
    private suspend fun ipSubstitution(closed: Map<String, List<String>>, cleanHost: String, r: Resolver, timeoutMs: Int): Substitution? = coroutineScope {
        val sites = closed.filter { it.value.isNotEmpty() }
        if (sites.isEmpty()) return@coroutineScope null
        // «testing $UNBLOCKED_DOM on it's original ip» (1708-1714): иначе «$UNBLOCKED_DOM is not available. skipping this test.» (1725).
        val clean = target(cleanHost) ?: return@coroutineScope Substitution(skipped = true)
        val cleanIps = r.ips(clean.host)
        // Как blockcheck2 с IPVS=4 по умолчанию: сначала IPv4-адрес чистого домена.
        val cleanIp = cleanIps.firstOrNull { it is Inet4Address } ?: cleanIps.firstOrNull() ?: return@coroutineScope Substitution(skipped = true)
        if (tlsHandshake(clean.host, clean.port, connectIp = cleanIp, timeoutMs = timeoutMs) != Verdict.OPEN) return@coroutineScope Substitution(skipped = true)
        // Два семафора, а не один: закрытый сайт на чужом адресе (внешний пермит) и чистый на адресах закрытого (вложенный)
        // проверяются в одной задаче. С одним семафором 8 внешних задач занимали все пермиты и каждая ждала вложенный —
        // навсегда (0.8.7, живая проверка 0.8.6: «Остановить» и «15 из 15» без завершения).
        val outer = Semaphore(8)
        val inner = Semaphore(8)
        val per = sites.map { (g, list) ->
            async {
                val states = list.map { s ->
                    async {
                        outer.withPermit {
                            val t = target(s) ?: return@withPermit null
                            // Сертификат проверяется (как curl): сервер, отвечающий любым сертификатом на чужое имя, «открытием» не считается.
                            val onClean = tlsHandshake(t.host, t.port, connectIp = cleanIp, timeoutMs = timeoutMs, verify = true) == Verdict.OPEN
                            val ips = r.ips(t.host).take(SUBSTITUTION_IPS)
                            val cleanReaches = coroutineScope {
                                ips.map { ip -> async { inner.withPermit { tlsHandshake(clean.host, clean.port, connectIp = ip, timeoutMs = timeoutMs, verify = true) == Verdict.OPEN } } }.awaitAll().any { it }
                            }
                            onClean to cleanReaches
                        }
                    }
                }.awaitAll().filterNotNull()
                g to states
            }
        }.awaitAll()
        Substitution(
            substituted = per.filter { (_, st) -> st.any { it.first } }.map { it.first }.toSet(),
            sni = per.filter { (_, st) -> st.isNotEmpty() && st.none { it.first } && st.any { it.second } }.map { it.first }.toSet(),
        )
    }

    /** Диагноз без обхода, для которого нужен запущенный движок без приёмов (HTTP-редирект, TLS 1.2/1.3). */
    private class NoBypass(
        val redirected: Set<String> = emptySet(),
        val tls12: Set<String> = emptySet(),
        val tls13: Set<String> = emptySet(),
    )

    /**
     * @param strategies аргументы движка [engine].
     * @param groups группа → сайты (см. [DpiStrategies.SITES]).
     * @param engine движок, которым проверяются стратегии (проверка «без обхода» — тем же движком без приёмов).
     * @param start запускает `ciadpi` с этими аргументами и возвращает то, чем его остановить (бросает, если не поднялся).
     * @param stopAtFull остановиться, как только нашлась стратегия, открывающая всё (уровень [DpiScanLevel.FORCE] не останавливается).
     * @param level уровень скана (blockcheck2 `SCANLEVEL`): quick / standard не проверяют стратегии, если всё открывается без обхода.
     * @param protocol протокол обращений к сайтам ([Protocol.AUTO] — как раньше).
     * @param cleanHost «чистый» домен или адрес для проверки подмены IP.
     * @param onBaseline результат проверки без обхода (приходит первым).
     * @param onResult после каждой стратегии: (номер с 1, всего, результат).
     * @return результаты по убыванию доли открытых (при равенстве — в порядке списка); пусто, если ни один домен не разрешается,
     *  протокол недоступен на платформе или (quick / standard) всё и так открывается без обхода.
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
        level: DpiScanLevel = DpiScanLevel.QUICK,
        protocol: Protocol = Protocol.AUTO,
        cleanHost: String = CLEAN_HOST,
        start: (List<String>) -> AutoCloseable,
        onBaseline: (Result) -> Unit = {},
        onResult: (Int, Int, Result) -> Unit = { _, _, _ -> },
        /** После прогона: группы, где не открылся ни один сайт ни с одной стратегией и которые не отвечают даже по TCP (блокировка по IP). */
        onIpBlocked: (Set<String>) -> Unit = {},
        /**
         * Диагноз мастера: сперва (после проверки «без обхода») — подмена DNS, HTTP-редирект и TLS 1.2/1.3, в конце — блокировка по IP,
         * неразрешающиеся домены и подмена IP. Каждым вызовом приходит полный набор известного на этот момент.
         */
        onDiagnosed: (Diagnostics) -> Unit = {},
    ): List<Result> = withContext(Dispatchers.IO) {
        val resolver = Resolver(timeoutMs * 2)
        val total = groups.values.sumOf { it.size }
        val bare = DpiArgs.bare(port, engine = engine)
        val na = unavailable
        fun diag(d: Diagnostics) = d.copy(unavailable = na + d.unavailable)
        /** Домен не разрешается — по кэшу резолвера мастера (иначе движок ответил бы отказом, неотличимым от DPI). */
        val unresolved: suspend (String) -> Boolean = { resolver.ips(it).isEmpty() }

        // curl: «installed curl version does not support TLS 1.3 / http3 QUIC. tests disabled.»
        if (!supports(protocol)) {
            onDiagnosed(Diagnostics(unavailable = na + protocol))
            return@withContext emptyList()
        }

        var engineError: String? = null
        val (base, baseline) = runCatching { start(bare) }.fold(
            onSuccess = { p ->
                try {
                    // Прогрев: первое соединение в свежем процессе (классы, DNS, TLS) медленнее остальных и ложно «не открывается».
                    groups.values.firstOrNull()?.firstOrNull()?.let { outcome(it, port, timeoutMs * 2, protocol, unresolved) }
                    measure("", groups, port, timeoutMs * 2, concurrency, requests, protocol, unresolved)
                } finally { runCatching { p.close() } }
            },
            onFailure = { e ->
                engineError = e.message ?: e.javaClass.simpleName
                Measured(Result("", 0, total), groups.values.flatten().associateWith { Outcome.CLOSED })
            },
        ).let { it.result to it.outcomes }
        onBaseline(base)
        // Движок не поднялся даже без приёмов — сайты не проверялись; перебирать стратегии бессмысленно.
        if (engineError != null) {
            onIpBlocked(emptySet())
            onDiagnosed(Diagnostics(engineFailed = engineError, unavailable = na))
            return@withContext emptyList()
        }

        val dnsHijack = dnsHijack(groups, resolver)
        val dnsMismatch = dnsMismatch(groups, resolver, cleanHost, timeoutMs)
        // По обычному HTTP, с принудительными TLS и с чистым адресом проверяем только сайты, закрытые без обхода: для открытых это неважно.
        val closed = groups.mapValues { (_, sites) -> sites.filter { baseline[it] == Outcome.CLOSED }.take(IP_CHECK_SITES) }
        val clean = DpiProbeSettings.normalizeCleanHost(cleanHost)
        val nb = if (closed.values.all { it.isEmpty() }) NoBypass() else
            runCatching { start(bare) }.fold(
                onSuccess = { p ->
                    try {
                        coroutineScope {
                            val sem = Semaphore(8)
                            val http = closed.map { (g, sites) ->
                                async { g to sites.map { s -> async { sem.withPermit { httpRedirect(s, port, timeoutMs) } } }.awaitAll().any { it } }
                            }.awaitAll().filter { it.second }.map { it.first }.toSet()
                            // curl_test_https_tls12 / curl_test_https_tls13 без обхода («working without bypass» по каждой проверке).
                            val tls = closed.filter { it.value.isNotEmpty() }.map { (g, sites) ->
                                async { g to sites.map { s -> async { sem.withPermit { tlsPair(s, port, timeoutMs, resolver) } } }.awaitAll().filterNotNull() }
                            }.awaitAll()
                            // «Режет TLS 1.3» верно, только если по принудительному TLS 1.3 тот же сайт не открылся (иначе обе строки противоречат друг другу).
                            val only12 = tls.filter { (_, v) -> v.any { it.verdicts.getOrElse(0) { Verdict.CLOSED } == Verdict.OPEN } && v.none { it.verdicts.getOrElse(1) { Verdict.CLOSED } == Verdict.OPEN } }.map { it.first }.toSet()
                            val only13 = tls.filter { (_, v) -> v.any { it.verdicts.getOrElse(1) { Verdict.CLOSED } == Verdict.OPEN } && v.none { it.verdicts.getOrElse(0) { Verdict.CLOSED } == Verdict.OPEN } }.map { it.first }.toSet()
                            NoBypass(redirected = http, tls12 = only12, tls13 = only13)
                        }
                    } finally { runCatching { p.close() } }
                },
                onFailure = { NoBypass() },
            )
        onDiagnosed(Diagnostics(dnsHijack = dnsHijack, dnsMismatch = dnsMismatch, httpRedirect = nb.redirected, tls12Opens = nb.tls12, tls13Opens = nb.tls13, unavailable = na))

        // blockcheck2: если домены не разрешаются, перебирать стратегии бессмысленно — «no reason to continue».
        val allUnresolved = total > 0 && baseline.values.isNotEmpty() && baseline.values.all { it == Outcome.UNRESOLVED }
        if (allUnresolved) {
            onIpBlocked(emptySet())
            onDiagnosed(Diagnostics(unresolved = groups.keys.toSet(), dnsHijack = dnsHijack, dnsMismatch = dnsMismatch, httpRedirect = nb.redirected, tls12Opens = nb.tls12, tls13Opens = nb.tls13, unavailable = na))
            return@withContext emptyList()
        }

        // Подмена IP — прямые соединения, поэтому идут параллельно перебору стратегий.
        val substitution = async { ipSubstitution(closed, clean, resolver, timeoutMs) }

        // check_domain_prolog (1752-1754): «working without bypass» — стратегии не проверяются, кроме уровня force.
        if (level != DpiScanLevel.FORCE && total > 0 && base.ok == total) {
            val s = substitution.await()
            onIpBlocked(emptySet())
            onDiagnosed(diag(Diagnostics(dnsHijack = dnsHijack, dnsMismatch = dnsMismatch, httpRedirect = nb.redirected, tls12Opens = nb.tls12, tls13Opens = nb.tls13,
                cleanUnavailable = s?.skipped == true, ipSubstituted = s?.substituted.orEmpty(), sniBlock = s?.sni.orEmpty())))
            return@withContext emptyList()
        }

        // `[ "$SCANLEVEL" = force ] || return 0` — все уровни, кроме force, останавливаются на первой стратегии, открывающей всё.
        val stop = stopAtFull && level != DpiScanLevel.FORCE
        val out = mutableListOf<Result>()
        var failedStarts = 0
        for ((i, s) in strategies.withIndex()) {
            ensureActive()
            val r = runCatching { start(DpiArgs.build(s, port, sni = sni, engine = engine)) }.fold(
                onSuccess = { p -> try { measure(s, groups, port, timeoutMs, concurrency, requests, protocol, unresolved).result } finally { runCatching { p.close() } } },
                onFailure = { e ->
                    failedStarts++
                    engineError = e.message ?: e.javaClass.simpleName
                    Result(s, 0, total)
                },
            )
            out += r
            onResult(i + 1, strategies.size, r)
            if (stop && r.total > 0 && r.ok == r.total) break
            if (delayMs > 0 && i < strategies.size - 1) delay(delayMs)
        }
        // Ни одна стратегия не запустилась — сайты не проверялись, это не «сайты закрыты».
        val allFailedToStart = strategies.isNotEmpty() && failedStarts == strategies.size
        // 0.8.5: группа не открылась ни разу — проверяем, доходит ли до серверов хотя бы TCP.
        // 0.8.6 (blockcheck2): по каждому адресу домена, напрямую; «не разрешается» отличается от «не отвечает».
        val failed = groups.keys.filter { g -> (base.groups + out.flatMap { it.groups }).none { it.name == g && it.ok > 0 } }
        val (ipBlocked, unresolvedGroups) = if (failed.isEmpty()) emptySet<String>() to emptySet<String>() else portBlockDiagnose(failed.toSet(), groups, resolver, timeoutMs * 2)
        val s = substitution.await()
        onIpBlocked(ipBlocked)
        onDiagnosed(diag(Diagnostics(
            ipBlocked = ipBlocked, unresolved = unresolvedGroups, dnsHijack = dnsHijack, dnsMismatch = dnsMismatch, httpRedirect = nb.redirected, tls12Opens = nb.tls12, tls13Opens = nb.tls13,
            cleanUnavailable = s?.skipped == true, ipSubstituted = s?.substituted.orEmpty(), sniBlock = s?.sni.orEmpty(),
            engineFailed = if (allFailedToStart) engineError else null,
        )))
        out.sortedByDescending { it.ratio }
    }
}
