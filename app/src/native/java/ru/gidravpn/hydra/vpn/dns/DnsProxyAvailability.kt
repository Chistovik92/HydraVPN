package ru.gidravpn.hydra.vpn.dns

/**
 * «Полный фильтр (dnsproxy)» доступен, когда в native-сборке есть libdnsproxy.so
 * (app/libs/dnsproxy/<abi>, scripts/build-dnsproxy-mobile.sh). Флаг — BuildConfig.DNSPROXY_AVAILABLE:
 * native-сборка без бинаря честно показывает «недоступно в этой сборке», а не падает при старте.
 */
object DnsProxyAvailability {
    val BINARY: Boolean = ru.gidravpn.hydra.BuildConfig.DNSPROXY_AVAILABLE
}
