package ru.gidravpn.hydra.vpn.core

import ru.gidravpn.hydra.vpn.VpnState

/**
 * «Правило блокировки действительно в работающем туннеле» — флаг для экрана «Блокировка рекламы»
 * (0.8.7). Ядра sing-box выставляют [VpnState.adBlockActive] прямо в `start`; PPP-движки делают это
 * здесь, когда [TunBridge][ru.gidravpn.hydra.vpn.ppp.TunBridge] получил порт dnsproxy-сайдкара.
 */
internal fun markAdBlockActive(dnsProxyPort: Int?) {
    VpnState.adBlockActive.value = dnsProxyPort != null
}
