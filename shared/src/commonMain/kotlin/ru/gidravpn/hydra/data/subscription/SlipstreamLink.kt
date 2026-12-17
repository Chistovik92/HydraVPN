package ru.gidravpn.hydra.data.subscription

import org.json.JSONArray
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Slipstream (github.com/EndPositive/slipstream, Apache-2.0; в бинарник входит SPCDNS под LGPL-3.0) — скрытый канал поверх DNS на QUIC multipath (0.8.6).
 * У апстрима своей ссылки нет, поэтому Hydra пользуется собственным форматом:
 *
 *   slipstream://<домен>@<резолвер>[:<порт>][?r=<резолвер>][&r=<резолвер>…]…[&cc=bbr|dcubic][&ka=<мс>][&socks=<порт>]#<имя>
 *
 *  - `<домен>` — имя, для которого сервер Slipstream является авторитетным NS (обязателен и у клиента, и у сервера);
 *  - `<резолвер>` — первый резолвер (публичный DNS, через который идёт туннель, либо адрес самого сервера); порт по
 *    умолчанию 53; `r=` — дополнительные резолверы, клиент идёт по ним параллельно;
 *  - `cc` — управление перегрузкой (по умолчанию `dcubic`; `bbr` быстрее при прямом соединении с сервером), `ka` —
 *    интервал keep-alive в миллисекундах (по умолчанию 400, `0` — выключено);
 *  - `socks` — порт SOCKS5-сервера на сервере, куда переносит туннель (справочно: клиенту он не нужен — его слушатель
 *    это прозрачный TCP-форвардер, а SOCKS5 говорит уже sing-box).
 *
 * Соответствие профилю: address — первый резолвер, port — его порт, uuidOrPassword — домен, transport — [TRANSPORT],
 * extra — {resolvers: [«хост:порт»…], cc, ka, socks}. Разбор обратен сборке: профиль → ссылка → тот же профиль.
 */
object SlipstreamLink {

    const val TRANSPORT = "slipstream"
    /** Порт резолвера, когда в ссылке его нет. */
    const val DEFAULT_PORT = 53
    const val DEFAULT_CC = "dcubic"
    const val DEFAULT_KA_MS = 400
    val CONGESTION = listOf("bbr", "dcubic")
    private const val MAX_TEXT = 253

    private val LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")

    /** Домен туннеля: имя нижнего регистра из ≥ 2 меток, без схемы, пути, порта и завершающей точки. */
    fun validDomain(d: String): Boolean {
        val s = d.trim().lowercase().removeSuffix(".")
        return s.length in 4..MAX_TEXT && s.split('.').size >= 2 && s.split('.').all { LABEL.matches(it) }
    }

    /** Домен или лишённый скобок IP (v4/v6); без пробелов и разделителей URI. */
    fun validHost(h: String): Boolean {
        val s = h.trim()
        return s.isNotEmpty() && s.length <= MAX_TEXT && s.none { it.isWhitespace() || it in "/@?#[]" }
    }

    /** `хост`, `хост:порт`, `[v6]:порт` → хост без скобок и порт (null — порт не указан); null — строка битая. */
    fun splitResolver(s: String): Pair<String, Int?>? {
        val p = s.trim()
        if (p.isEmpty()) return null
        if (p.startsWith("[")) {
            val host = p.substringAfter('[').substringBefore(']')
            if (!p.substringAfter(']', "x").startsWith(":") || !validHost(host)) return null
            return host to port(p.substringAfter("]:"))
        }
        val i = p.lastIndexOf(':')
        // Несколько двоеточий без скобок — голый IPv6, а не порт.
        if (i < 0 || ':' in p.substring(0, i)) return (p.takeIf(::validHost) ?: return null) to null
        val host = p.substring(0, i)
        if (!validHost(host)) return null
        return host to (port(p.substring(i + 1)) ?: return null)
    }

    private fun port(s: String): Int? = s.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    /** `хост:порт` для аргумента `--resolver` (IPv6 — в скобках). */
    fun resolverArg(host: String, port: Int): String = "${linkHost(host.removeSurrounding("[", "]"))}:${port.takeIf { it in 1..65535 } ?: DEFAULT_PORT}"

    /** Все резолверы профиля: первый (адрес и порт) + `extra.resolvers`. */
    fun resolvers(p: ServerProfile): List<Pair<String, Int>> {
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        val first = p.address.trim().removeSurrounding("[", "]") to (p.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT)
        val rest = extra.optJSONArray("resolvers")?.let { a -> (0 until a.length()).mapNotNull { splitResolver(a.optString(it))?.let { (h, q) -> h to (q ?: DEFAULT_PORT) } } }.orEmpty()
        return listOf(first) + rest
    }

    /** Управление перегрузкой профиля: `bbr` или `dcubic` (неизвестное — по умолчанию). */
    fun congestion(p: ServerProfile): String {
        val cc = runCatching { JSONObject(p.extra).optString("cc") }.getOrDefault("").trim().lowercase()
        return cc.takeIf { it in CONGESTION } ?: DEFAULT_CC
    }

    /** Интервал keep-alive, мс: 0 — выключен; иначе 100..60000, вне диапазона — по умолчанию. */
    fun keepAliveMs(p: ServerProfile): Int {
        val ka = runCatching { JSONObject(p.extra).optInt("ka", -1) }.getOrDefault(-1)
        return ka.takeIf { it == 0 || it in 100..60000 } ?: DEFAULT_KA_MS
    }

    /** Порт SOCKS5-сервера на сервере (справочный) или null. */
    fun socksPort(p: ServerProfile): Int? = runCatching { JSONObject(p.extra).optInt("socks") }.getOrDefault(0).takeIf { it in 1..65535 }

    /** null — это не ссылка Slipstream либо она битая (нет домена, нет резолвера, неизвестный cc). */
    fun parse(link: String): ServerProfile? {
        val t = link.trim()
        if (!t.startsWith("slipstream://", ignoreCase = true)) return null
        val uri = UriParser.parse(t)
        val domain = uri.userInfo.trim().lowercase().removeSuffix(".")
        val first = splitResolver(linkHost(uri.host) + (if (uri.port > 0) ":${uri.port}" else "")) ?: return null
        if (!validDomain(domain)) return null
        val q = uri.queryPairs()
        val extra = JSONObject()
        // повторяющийся r= — дополнительные резолверы (в любом порядке с остальными параметрами)
        val extraResolvers = q.filter { it.first == "r" }.map { it.second }
            .map { s -> splitResolver(s)?.let { (h, p) -> resolverArg(h, p ?: DEFAULT_PORT) } ?: return null }
        if (extraResolvers.any { it.equals(resolverArg(first.first, first.second ?: DEFAULT_PORT), true) }) return null
        if (extraResolvers.isNotEmpty()) extra.put("resolvers", JSONArray(extraResolvers))
        q.firstOrNull { it.first == "cc" }?.let { (_, v) ->
            val cc = v.trim().lowercase()
            if (cc !in CONGESTION) return null
            if (cc != DEFAULT_CC) extra.put("cc", cc)
        }
        q.firstOrNull { it.first == "ka" }?.let { (_, v) ->
            val ka = v.trim().toIntOrNull() ?: return null
            if (ka != 0 && ka !in 100..60000) return null
            if (ka != DEFAULT_KA_MS) extra.put("ka", ka)
        }
        q.firstOrNull { it.first == "socks" }?.let { (_, v) -> extra.put("socks", port(v) ?: return null) }
        val name = decode(uri.fragment).trim()
        return ServerProfile(
            name = name.ifBlank { "Slipstream $domain" }.take(256),
            protocolId = Protocol.SLIPSTREAM.id,
            address = first.first,
            port = first.second ?: DEFAULT_PORT,
            uuidOrPassword = domain,
            transport = TRANSPORT,
            extra = extra.toString(),
        )
    }

    /** Профиль → ссылка; null — нет домена, адреса или хотя бы одного резолвера. Значения по умолчанию в ссылку не попадают. */
    fun build(p: ServerProfile): String? {
        val domain = p.uuidOrPassword.trim().lowercase().removeSuffix(".")
        val host = p.address.trim().removeSurrounding("[", "]")
        if (!validDomain(domain) || !validHost(host)) return null
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        val extraResolvers = extra.optJSONArray("resolvers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            .map { splitResolver(it)?.let { (h, q) -> resolverArg(h, q ?: DEFAULT_PORT) } ?: return null }
        if (extraResolvers.any { it.equals(resolverArg(host, p.port), true) }) return null
        val q = mutableListOf<Pair<String, String>>()
        extraResolvers.forEach { q += "r" to it }
        congestion(p).takeIf { it != DEFAULT_CC }?.let { q += "cc" to it }
        keepAliveMs(p).takeIf { it != DEFAULT_KA_MS }?.let { q += "ka" to it.toString() }
        socksPort(p)?.let { q += "socks" to it.toString() }
        val port = p.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT
        return "slipstream://${enc(domain)}@${linkHost(host)}" + (if (port == DEFAULT_PORT) "" else ":$port") +
            queryStr(q) + if (p.name.isBlank()) "" else "#" + enc(p.name)
    }
}
