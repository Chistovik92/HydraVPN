package ru.gidravpn.hydra.data.model

import java.net.URI

/**
 * DNS-сервер для sing-box/Xray, разобранный из пресета или того, что ввёл
 * пользователь: голый IP/хост (→ DoH), либо URL `https://host[:port]/path`
 * (в т.ч. приватный DoH с токеном в пути), `tls://host[:port]`, `udp://host[:port]`.
 */
data class DnsEndpoint(
    val type: String,
    val host: String,
    val port: Int? = null,
    val path: String? = null,
) {
    /** IP не нужно резолвить; для хоста sing-box 1.12 требует domain_resolver. */
    val isIp: Boolean get() = IPV4.matches(host) || ':' in host

    /** Адрес для внутреннего DNS Xray-core; null — Xray не умеет этот транспорт. */
    fun toXrayAddress(): String? {
        val h = if (':' in host) "[$host]" else host
        val p = port?.let { ":$it" }.orEmpty()
        return when (type) {
            TYPE_HTTPS -> "https://$h$p${path ?: DEFAULT_DOH_PATH}"
            TYPE_UDP -> if (port == null) host else "udp://$h$p"
            // 0.8.7: DoT Xray не умеет. Раньше возвращался null — и DNS молча брал резолвер ОС. Теперь
            // тот же сервер в виде DoH (у AdGuard, Cloudflare, Google имя обслуживает оба транспорта);
            // нестандартный порт сохраняется, 853 (только DoT) — нет.
            TYPE_TLS -> "https://$h${port?.takeIf { it != 853 }?.let { ":$it" }.orEmpty()}${DEFAULT_DOH_PATH}"
            else -> null
        }
    }

    companion object {
        const val TYPE_HTTPS = "https"
        const val TYPE_TLS = "tls"
        const val TYPE_UDP = "udp"
        const val DEFAULT_DOH_PATH = "/dns-query"
        private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val HOST = Regex("^[A-Za-z0-9.-]+$")
        private val IPV6 = Regex("^\\[?[0-9A-Fa-f:.]+]?$")
        /** `[IPv6]:порт` — стандартная запись IPv6 с портом (RFC 3986). */
        private val IPV6_BRACKET_PORT = Regex("^\\[([0-9A-Fa-f:]+)]:(\\d{1,5})$")
        private val IPV6_GROUP = Regex("^[0-9A-Fa-f]{1,4}$")

        /** Настоящий ли IPv6: 8 групп по 1–4 hex-символа, либо `::` не более одного раза и групп меньше 8. */
        internal fun isIpv6(s: String): Boolean {
            if (s.isEmpty() || ':' !in s) return false
            val halves = s.split("::", limit = 2)
            if (halves.size == 2) {
                val left = halves[0].takeIf { it.isNotEmpty() }?.split(':').orEmpty()
                val right = halves[1].takeIf { it.isNotEmpty() }?.split(':').orEmpty()
                return left.size + right.size < 8 && (left + right).all { IPV6_GROUP.matches(it) }
            }
            val groups = s.split(':')
            return groups.size == 8 && groups.all { IPV6_GROUP.matches(it) }
        }

        fun doh(ip: String) = DnsEndpoint(TYPE_HTTPS, ip)

        /** null — строку нельзя превратить в DNS-сервер (показать ошибку в UI). */
        fun parse(raw: String): DnsEndpoint? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if ("://" !in s) {
                // 0.8.7 (аудит): `[IPv6]:порт` раньше не разбирался — порт оставался внутри host (`…::1111]:853`), и ядро
                // отказывалось стартовать; «похожее на IPv6» (`1.1.1.1::`, `1:2:3`) проходило как адрес сервера.
                IPV6_BRACKET_PORT.matchEntire(s)?.let { m ->
                    val port = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                    val host = m.groupValues[1]
                    if (!isIpv6(host)) return null
                    return DnsEndpoint(TYPE_HTTPS, host, port)
                }
                if ((':' in s && s.count { it == ':' } >= 2) || s.startsWith("[")) {
                    val bare = s.removeSurrounding("[", "]")
                    if (!IPV6.matches(s) || !isIpv6(bare)) return null
                    return DnsEndpoint(TYPE_HTTPS, bare)
                }
                val host = s.substringBefore(':')
                val port = s.substringAfter(':', "").takeIf { it.isNotEmpty() }?.toIntOrNull()
                // 0.8.7 (аудит): порт вне 1..65535 раньше проходил в конфиг sing-box как есть (server_port) — ядро
                // отказывалось стартовать с невнятной ошибкой. Теперь такая строка — ошибка ввода, как буквенный порт.
                if (!HOST.matches(host) || (':' in s && (port == null || port !in 1..65535))) return null
                return DnsEndpoint(TYPE_HTTPS, host, port)
            }
            val uri = runCatching { URI(s) }.getOrNull() ?: return null
            val type = uri.scheme?.lowercase()?.takeIf { it in setOf(TYPE_HTTPS, TYPE_TLS, TYPE_UDP) }
                ?: return null
            val host = uri.host?.removeSurrounding("[", "]")?.takeIf { it.isNotEmpty() } ?: return null
            if (':' in host && !isIpv6(host)) return null
            // 0.8.7 (аудит): URI принимает порт 0 и > 65535 молча — проверяем диапазон и здесь (-1 = порт не задан).
            if (uri.port != -1 && uri.port !in 1..65535) return null
            val port = uri.port.takeIf { it in 1..65535 }
            val path = if (type == TYPE_HTTPS) {
                (uri.rawPath.orEmpty() + uri.rawQuery?.let { "?$it" }.orEmpty())
                    .takeIf { it.isNotEmpty() && it != "/" }
            } else null
            return DnsEndpoint(type, host, port, path)
        }
    }
}