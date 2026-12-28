package ru.gidravpn.hydra.data.model

/**
 * Пресет DNS. [address] — справочный адрес обычного DNS (для подписи в UI); запросы по нему не идут:
 * с 0.8.7 пресет задаётся адресом [endpoint] (DoH по имени), а всё, что без него, — DoH по IP из [address].
 *
 * Идентификаторы хранятся по имени (`dns_provider` в DataStore, резервные копии), поэтому они не меняются:
 * `ADGUARD` у существующих пользователей — тот же пресет AdGuard DNS, но теперь его запросы идут
 * по DoH `https://dns.adguard-dns.com/dns-query` (раньше — по DoH на IP `94.140.14.14`).
 * Адреса сверены с официальной страницей https://adguard-dns.io/en/public-dns.html (29.12.2026).
 */
enum class DnsProvider(val label: String, val address: String?, val endpoint: String? = null) {
    CLOUDFLARE("Cloudflare", "1.1.1.1"), GOOGLE("Google", "8.8.8.8"),
    QUAD9("Quad9", "9.9.9.9"),
    /** AdGuard DNS «Default»: блокирует рекламу и трекеры; запросы уходят серверам AdGuard (сторонний сервис). */
    ADGUARD("AdGuard", "94.140.14.14", "https://dns.adguard-dns.com/dns-query"),
    /** AdGuard DNS «Family»: то же + блокировка сайтов для взрослых. */
    ADGUARD_FAMILY("AdGuard Family", "94.140.14.15", "https://family.adguard-dns.com/dns-query"),
    /** AdGuard DNS «Non-filtering»: ничего не блокирует. */
    ADGUARD_UNFILTERED("AdGuard Non-filtering", "94.140.14.140", "https://unfiltered.adguard-dns.com/dns-query"),
    HYDRA("Hydra VPN", null), SYSTEM("System", null), CUSTOM("Custom", null);

    /** Действующий сервер пресета; null — у пресета нет адреса (приватный, системный, свой). */
    val dnsEndpoint: DnsEndpoint?
        get() = endpoint?.let { DnsEndpoint.parse(it) } ?: address?.let { DnsEndpoint.doh(it) }

    /** Неизвестное или старое значение хранилища не должно ронять приложение. */
    companion object { fun fromId(id: String?) = entries.firstOrNull { it.name == id } ?: CLOUDFLARE }
}
