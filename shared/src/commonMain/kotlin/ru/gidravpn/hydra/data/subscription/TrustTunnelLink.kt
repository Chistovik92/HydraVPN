package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import java.net.InetAddress
import java.net.URLDecoder

/**
 * Импорт TrustTunnel.
 *
 * Поддерживаются два текстовых формата без нативной библиотеки:
 *
 *  1. `trusttunnel://` / `tt://` + `[endpoint]` TOML — разбирается построчно
 *     с quote-aware strings/arrays;
 *  2. `tt://user:pass@host:port?...` / `trusttunnel://user:pass@host:port?...`
 *     (человекочитаемая форма Hydra), query: `sni`/`hostname`, `custom_sni`,
 *     `upstream`/`upstream_protocol`=http2|http3, `insecure`/`skip_verification`,
 *     `tls_profile`, `has_ipv6`, `client_random`, `client_random_auth_key`,
 *     `anti_dpi`, `name`, `certificate`.
 *
 * Официальный binary `tt://` на Android/Desktop пока не импортируется: ссылка отклоняется,
 * а не подменяется другим форматом. Используйте `trusttunnel_client --setup-wizard
 * --mode non-interactive --endpoint_config ...` → `trusttunnel_client.toml`.
 */
object TrustTunnelLink {

    const val SCHEME_TT = "tt"
    const val SCHEME_TRUSTTUNNEL = "trusttunnel"

    private val tomlStringKeys = setOf(
        "hostname", "username", "password", "name", "custom_sni", "upstream_protocol",
        "tls_profile", "client_random", "client_random_auth_key", "certificate",
    )
    private val tomlArrayKeys = setOf("addresses", "dns_upstreams")
    private val tomlBooleanKeys = setOf("skip_verification", "has_ipv6", "anti_dpi")

    /**
     * Официальный binary deep-link: современный `tt://?<base64url>` и legacy
     * `tt://<base64url>`. Не путать с `tt://user:pass@host:port?...`.
     */
    fun isOfficialBinaryDeeplink(link: String): Boolean {
        if (!link.substringBefore("://").lowercase().let { it == SCHEME_TT || it == SCHEME_TRUSTTUNNEL }) return false
        val body = link.substringAfter("://").trim()
        val payload = body.removePrefix("?")
        if (payload.isEmpty() || '@' in body || '=' in payload || payload.length % 4 == 1) return false
        // base64/base64url без паддинга
        return payload.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '+' || it == '/' }
    }

    fun isTrustTunnelLink(link: String): Boolean {
        val s = link.substringBefore("://").lowercase()
        return s == SCHEME_TT || s == SCHEME_TRUSTTUNNEL
    }

    fun parse(link: String): ServerProfile? {
        if (!isTrustTunnelLink(link)) return null
        val body = link.substringAfter("://").trim()
        if (body.isEmpty()) return null
        // Официальные modern/legacy binary deep-link на Android/Desktop не поддержаны.
        // Любой `?payload` отклоняем явно, даже если он не похож на base64.
        if (body.startsWith("?") || isOfficialBinaryDeeplink(link)) return null
        return runCatching {
            if ("[endpoint]" in body || body.startsWith("hostname") || body.startsWith("[endpoint")) {
                fromEndpointToml(body)
            } else {
                fromUri(body)
            }
        }.getOrNull()
    }

    // ---- форма 1: [endpoint] TOML ----
    private fun fromEndpointToml(body: String): ServerProfile? {
        // вырезаем секцию [endpoint] до следующей [..]
        val section = body.substringAfter("[endpoint]", body)
            .let { if (it.startsWith("[endpoint")) it.substringAfter("]", it) else it }
            .substringBefore("\n[")
        val kv = parseTomlKv(section)
        val hostname = kv["hostname"]?.takeIf { it.isNotEmpty() } ?: return null
        // Upstream config drops empty array entries before resolving endpoints.
        val addresses = parseTomlStringArray(kv["addresses"]).filter { it.isNotEmpty() }
        require(addresses.isNotEmpty()) { "TrustTunnel endpoint addresses are required" }
        addresses.forEach(::splitHostPort)
        val (host, port) = splitHostPort(addresses.first())
        val username = kv["username"].orEmpty()
        val password = kv["password"].orEmpty()
        val name = kv["name"]?.ifBlank { null } ?: "TrustTunnel ${kv["hostname"]}"
        return ServerProfile(
            name = name,
            protocolId = Protocol.TRUSTTUNNEL.id,
            address = host,
            port = port,
            uuidOrPassword = if (username.isNotEmpty()) "$username:$password" else password,
            sni = sniOf(kv["hostname"].orEmpty(), kv["custom_sni"]),
            transport = TrustTunnelTransport(kv["upstream_protocol"]).wire,
            security = if (kv["skip_verification"] == "true") "insecure" else "tls",
            extra = JSONObject().apply {
                put("username", username)
                put("password", password)
                put("hostname", hostname)
                put("addresses", org.json.JSONArray(addresses))
                kv["custom_sni"]?.let { put("custom_sni", it) }
                put("upstream_protocol", kv["upstream_protocol"].orEmpty().ifBlank { "http2" })
                put("tls_profile", kv["tls_profile"].orEmpty().ifBlank { "chrome" })
                put("skip_verification", kv["skip_verification"] == "true")
                put("has_ipv6", kv["has_ipv6"] != "false")
                kv["client_random"]?.takeIf { it.isNotEmpty() }?.let { put("client_random", it) }
                kv["client_random_auth_key"]?.takeIf { it.isNotEmpty() }?.let { put("client_random_auth_key", it) }
                put("anti_dpi", kv["anti_dpi"] == "true")
                kv["certificate"]?.takeIf { it.isNotEmpty() }?.let { put("certificate", it) }
                parseTomlStringArray(kv["dns_upstreams"]).filter { it.isNotEmpty() }
                    .takeIf { it.isNotEmpty() }?.let { put("dns_upstreams", org.json.JSONArray(it)) }
            }.toString(),
        )
    }

    // ---- форма 2: tt://user:pass@host:port?... ----
    private fun fromUri(body: String): ServerProfile? {
        // @ в query/fragment не является разделителем user-info; сначала отделяем authority.
        val (authority, queryRaw, fragmentRaw) = splitHostQueryFragment(body)
        val at = authority.lastIndexOf('@')
        val userInfoRaw = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val (host, port) = splitHostPort(hostPort)

        val username = urlDecode(userInfoRaw.substringBefore(":"), plusAsSpace = false)
        val password = if (':' in userInfoRaw) {
            urlDecode(userInfoRaw.substringAfter(":"), plusAsSpace = false)
        } else {
            ""
        }
        val q = parseQuery(queryRaw)

        val sni = q["sni"].orEmpty().ifBlank { q["hostname"].orEmpty().ifBlank { q["custom_sni"].orEmpty() } }
        val hostname = q["hostname"].orEmpty().ifBlank { sni.ifBlank { host } }
        val insecure = truthy(q["insecure"]) || truthy(q["skip_verification"]) || truthy(q["allow_insecure"])
        val name = urlDecode(fragmentRaw, plusAsSpace = false).ifBlank { q["name"].orEmpty() }.ifBlank { "TrustTunnel $host" }

        return ServerProfile(
            name = name,
            protocolId = Protocol.TRUSTTUNNEL.id,
            address = host,
            port = port,
            uuidOrPassword = if (username.isNotEmpty()) "$username:$password" else password,
            sni = sniOf(hostname, q["custom_sni"]),
            transport = TrustTunnelTransport(q["upstream"] ?: q["upstream_protocol"]).wire,
            security = if (insecure) "insecure" else "tls",
            extra = JSONObject().apply {
                put("username", username)
                put("password", password)
                put("hostname", hostname)
                q["custom_sni"]?.let { put("custom_sni", it) }
                put("upstream_protocol", (q["upstream"] ?: q["upstream_protocol"]).orEmpty().ifBlank { "http2" })
                put("tls_profile", q["tls_profile"].orEmpty().ifBlank { "chrome" })
                put("skip_verification", insecure)
                put("has_ipv6", !(q["has_ipv6"] == "0" || q["has_ipv6"] == "false"))
                q["client_random"]?.let { put("client_random", it) }
                q["client_random_auth_key"]?.let { put("client_random_auth_key", it) }
                put("anti_dpi", truthy(q["anti_dpi"]))
                q["certificate"]?.let { put("certificate", it) }
            }.toString(),
        )
    }

    // ---- helpers ----
    private fun TrustTunnelTransport(raw: String?): TrustTunnelTransportResult = TrustTunnelTransportResult(raw)
    private class TrustTunnelTransportResult(raw: String?) {
        val wire: String = when (raw?.trim()?.lowercase()) {
            null, "", "http2", "h2" -> "http2"
            "http3", "h3", "quic" -> "http3"
            else -> throw IllegalArgumentException("Unsupported TrustTunnel upstream protocol")
        }
    }

    private fun sniOf(hostname: String, customSni: String?): String {
        if (!customSni.isNullOrBlank()) return customSni
        return if ('|' in hostname) hostname.substringBefore('|') else hostname.substringAfter('|').ifBlank { hostname }
    }

    private fun splitHostPort(hostPortIn: String): Pair<String, Int> {
        val hp = hostPortIn
        require(hp.isNotEmpty() && hp == hp.trim()) { "Invalid TrustTunnel endpoint address" }
        val host: String
        val portText: String
        if (hp.startsWith("[")) {
            val close = hp.indexOf(']')
            require(close > 1) { "Invalid bracketed TrustTunnel address" }
            host = hp.substring(1, close)
            val rest = hp.substring(close + 1)
            require(rest.startsWith(":")) { "TrustTunnel endpoint port is required" }
            portText = rest.substring(1)
            // Colon excludes DNS names before resolution; JDK parses IPv6 literals locally.
            // IPv4-mapped IPv6 may be represented as Inet4Address, so the input shape defines the family.
            require(':' in host && runCatching { InetAddress.getByName(host) }.isSuccess) {
                "Invalid bracketed IPv6 address"
            }
        } else {
            require(hp.count { it == ':' } == 1) { "IPv6 addresses must be bracketed and include a port" }
            val colon = hp.lastIndexOf(':')
            host = hp.substring(0, colon)
            portText = hp.substring(colon + 1)
        }
        require(host.isNotEmpty() && host.none { it.isWhitespace() || it in "/?#@[]" }) { "Invalid endpoint host" }
        require(portText.isNotEmpty() && portText.all { it in '0'..'9' }) { "Invalid endpoint port" }
        val port = portText.toIntOrNull()
        require(port != null && port in 1..65535) { "Endpoint port is out of range" }
        return host to port
    }

    private fun splitHostQueryFragment(s: String): Triple<String, String, String> {
        var rest = s
        val fragIdx = rest.indexOf('#')
        val fragment = if (fragIdx >= 0) rest.substring(fragIdx + 1).also { rest = rest.substring(0, fragIdx) } else ""
        val qIdx = rest.indexOf('?')
        val query = if (qIdx >= 0) rest.substring(qIdx + 1).also { rest = rest.substring(0, qIdx) } else ""
        return Triple(rest, query, fragment)
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').filter { it.isNotBlank() }.associate { part ->
            val k = part.substringBefore('='); val v = part.substringAfter('=', "")
            urlDecode(k) to urlDecode(v)
        }

    private fun urlDecode(s: String, plusAsSpace: Boolean = true): String =
        URLDecoder.decode(if (plusAsSpace) s else s.replace("+", "%2B"), "UTF-8")

    private fun truthy(s: String?): Boolean = s?.lowercase() in setOf("1", "true", "yes", "on")

    /** Построчный разбор `key = value`: комментарии и разделители учитывают quoted strings. */
    private fun parseTomlKv(section: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        section.lineSequence().forEach { raw ->
            val line = stripTomlComment(raw).trim()
            if (line.isEmpty()) return@forEach
            require(!line.startsWith("[")) { "Unexpected TOML section" }
            val equals = findOutsideTomlStrings(line, '=')
            require(equals > 0) { "Expected key = value" }
            val rawKey = line.substring(0, equals).trim()
            val key = if (rawKey.startsWith("\"") || rawKey.startsWith("'")) {
                tomlUnquote(rawKey)
            } else {
                require(rawKey.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid TOML key" }
                rawKey
            }
            val value = line.substring(equals + 1).trim()
            require(value.isNotEmpty()) { "Missing TOML value" }
            when (key) {
                in tomlArrayKeys -> require(value.startsWith("[")) { "Expected TOML array for $key" }
                in tomlBooleanKeys -> require(value == "true" || value == "false") { "Expected TOML boolean for $key" }
                in tomlStringKeys -> require(value.startsWith("\"") || value.startsWith("'")) {
                    "Expected TOML string for $key"
                }
            }
            val decoded = when {
                value.startsWith("[") -> {
                    parseTomlStringArray(value) // validate now; retain raw text for the second call below
                    value
                }
                value.startsWith("\"") || value.startsWith("'") -> tomlUnquote(value)
                else -> {
                    require(value.matches(Regex("true|false|[+-]?[0-9]+"))) { "Invalid bare TOML value" }
                    value
                }
            }
            require(result.put(key, decoded) == null) { "Duplicate TOML key: $key" }
        }
        return result
    }

    private fun stripTomlComment(raw: String): String {
        var quote = 0.toChar()
        var escaped = false
        raw.forEachIndexed { index, c ->
            when {
                quote == '"' && escaped -> escaped = false
                quote == '"' && c == '\\' -> escaped = true
                quote != 0.toChar() && c == quote -> quote = 0.toChar()
                quote == 0.toChar() && (c == '"' || c == '\'') -> quote = c
                quote == 0.toChar() && c == '#' -> return raw.substring(0, index)
            }
        }
        return raw
    }

    private fun findOutsideTomlStrings(text: String, target: Char): Int {
        var quote = 0.toChar()
        var escaped = false
        text.forEachIndexed { index, c ->
            when {
                quote == '"' && escaped -> escaped = false
                quote == '"' && c == '\\' -> escaped = true
                quote != 0.toChar() && c == quote -> quote = 0.toChar()
                quote == 0.toChar() && (c == '"' || c == '\'') -> quote = c
                quote == 0.toChar() && c == target -> return index
            }
        }
        return -1
    }

    /** Однопроходное декодирование basic/literal TOML string; trailing junk запрещён. */
    private fun tomlUnquote(v: String): String {
        val (value, end) = parseTomlStringAt(v, 0)
        require(end == v.length) { "Trailing characters after TOML string" }
        return value
    }

    private fun parseTomlStringAt(text: String, start: Int): Pair<String, Int> {
        require(start < text.length && (text[start] == '"' || text[start] == '\'')) { "Expected TOML string" }
        val quote = text[start]
        val out = StringBuilder()
        var i = start + 1
        while (i < text.length) {
            val c = text[i++]
            if (c == quote) return out.toString() to i
            if (quote == '\'' || c != '\\') {
                require(c != '\n' && c != '\r' && (c >= ' ' || c == '\t')) { "Control character in TOML string" }
                out.append(c)
                continue
            }
            require(i < text.length) { "Unfinished TOML escape" }
            when (val escape = text[i++]) {
                'b' -> out.append('\b')
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'f' -> out.append('\u000c')
                'r' -> out.append('\r')
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                'u', 'U' -> {
                    val count = if (escape == 'u') 4 else 8
                    require(i + count <= text.length) { "Short TOML Unicode escape" }
                    val digits = text.substring(i, i + count)
                    require(digits.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) { "Invalid TOML Unicode escape" }
                    val codePoint = digits.toLong(16)
                    require(codePoint <= 0x10ffff && codePoint !in 0xd800..0xdfff) { "Invalid Unicode code point" }
                    out.appendCodePoint(codePoint.toInt())
                    i += count
                }
                else -> throw IllegalArgumentException("Unknown TOML escape: \\$escape")
            }
        }
        throw IllegalArgumentException("Unterminated TOML string")
    }

    /** Массив строк TOML; запятые и `]` внутри кавычек не являются разделителями. */
    private fun parseTomlStringArray(v: String?): List<String> {
        if (v == null) return emptyList()
        val text = v.trim()
        require(text.startsWith("[")) { "Expected TOML string array" }
        val result = mutableListOf<String>()
        var i = 1
        fun skipWhitespace() { while (i < text.length && text[i].isWhitespace()) i++ }
        skipWhitespace()
        if (i < text.length && text[i] == ']') {
            require(i + 1 == text.length) { "Trailing characters after TOML array" }
            return result
        }
        while (i < text.length) {
            val (value, end) = parseTomlStringAt(text, i)
            result += value
            i = end
            skipWhitespace()
            require(i < text.length) { "Unterminated TOML array" }
            when (text[i]) {
                ',' -> {
                    i++
                    skipWhitespace()
                    if (i < text.length && text[i] == ']') {
                        i++
                        require(i == text.length) { "Trailing characters after TOML array" }
                        return result
                    }
                }
                ']' -> {
                    i++
                    require(i == text.length) { "Trailing characters after TOML array" }
                    return result
                }
                else -> throw IllegalArgumentException("Expected comma or closing bracket in TOML array")
            }
        }
        throw IllegalArgumentException("Unterminated TOML array")
    }
}
