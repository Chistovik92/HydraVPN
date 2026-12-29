package ru.gidravpn.hydra.vpn.dns

/** В stub-сборке нет libdnsproxy.so — «Полный фильтр (dnsproxy)» не предлагается. */
object DnsProxyAvailability {
    const val BINARY = false
}
