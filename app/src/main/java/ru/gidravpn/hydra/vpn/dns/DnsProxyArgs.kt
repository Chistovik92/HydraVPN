package ru.gidravpn.hydra.vpn.dns

import ru.gidravpn.hydra.data.model.DnsEndpoint

/**
 * Параметры запуска dnsproxy-сайдкара («Полный фильтр (dnsproxy)», 0.8.7): без Android-зависимостей,
 * чтобы проверять юнит-тестами. Формат адресов — синтаксис флагов dnsproxy (`--help`).
 */
object DnsProxyArgs {

    /** Прослушивает только петлю: приложение обращается к нему с 127.0.0.1, снаружи порт недоступен. */
    const val LISTEN_HOST = "127.0.0.1"

    /** Резолвер имён самих DNS-серверов: обычный DNS Cloudflare (не DoH — иначе нужна была бы загрузка самого себя). */
    const val DEFAULT_BOOTSTRAP = "1.1.1.1"

    /**
     * Апстрим для пресета «Системный резолвер». У dnsproxy нет «системного» резолвера в смысле Android:
     * без `--upstream` он читал бы `/etc/resolv.conf`, которого на Android нет (Go ушёл бы в `localhost:53`).
     * Берём Cloudflare DoH — тот же сервер, что приложение подставляет по умолчанию ([DnsEndpoint.doh]).
     */
    val SYSTEM_FALLBACK: DnsEndpoint = DnsEndpoint.doh("1.1.1.1")

    /** Последняя страховка: Cloudflare DoH литералом (если бы и [SYSTEM_FALLBACK] не разобрался). */
    const val DEFAULT_BOOTSTRAP_URI = "https://1.1.1.1/dns-query"

    /**
     * Адрес апстрима для `--upstream` из DNS-пресета пользователя; null — пресет «Системный», тогда
     * dnsproxy получает [SYSTEM_FALLBACK] (см. выше).
     *
     * https://host[:port]/path → `https://…` (DoH), tls:// → `tls://` (DoT), udp:// → `udp://` (обычный DNS).
     * IPv6-хост — в квадратных скобках, как требует dnsproxy. Порт по умолчанию не подставляем: dnsproxy
     * сам знает 443/853/53 для каждой схемы.
     */
    fun upstream(endpoint: DnsEndpoint?): String? {
        endpoint ?: return null
        val h = if (':' in endpoint.host) "[${endpoint.host}]" else endpoint.host
        val p = endpoint.port?.let { ":$it" }.orEmpty()
        return when (endpoint.type) {
            DnsEndpoint.TYPE_HTTPS -> "https://$h$p${endpoint.path ?: DnsEndpoint.DEFAULT_DOH_PATH}"
            DnsEndpoint.TYPE_TLS -> "tls://$h$p"
            DnsEndpoint.TYPE_UDP -> "udp://$h$p"
            else -> null
        }
    }

    /**
     * Полная командная строка dnsproxy (без имени файла). [port] — петлевой порт, выделенный приложением;
     * [filterFile] — файл списка в синтаксисе AdGuard (см. [DnsFilterFile]); [bootstrap] — резолвер
     * для имён апстримов (Cloudflare, как и загрузчик гео-баз). Апстрим всегда задан явно: «Системный»
     * пресет превращается в [SYSTEM_FALLBACK] — без апстрима dnsproxy на Android не резолвит ничего.
     */
    fun build(port: Int, filterFile: String, endpoint: DnsEndpoint?, bootstrap: String = DEFAULT_BOOTSTRAP): MutableList<String> {
        require(port in 1..65535) { "порт dnsproxy вне диапазона: $port" }
        val up = upstream(endpoint) ?: upstream(SYSTEM_FALLBACK) ?: DEFAULT_BOOTSTRAP_URI
        return mutableListOf(
            "--listen", LISTEN_HOST,
            "--port", port.toString(),
            "--upstream", up,
            "--filter-file", filterFile,
            "--bootstrap", bootstrap,
            "--http3=false",
        )
    }

    /** Пресеты, которые dnsproxy умеет обслужить (всё, что разбирается в [DnsEndpoint]). */
    fun supports(provider: ru.gidravpn.hydra.data.model.DnsProvider): Boolean = provider == ru.gidravpn.hydra.data.model.DnsProvider.SYSTEM || provider.dnsEndpoint != null
}
