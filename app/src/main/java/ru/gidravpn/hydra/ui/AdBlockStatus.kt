package ru.gidravpn.hydra.ui

import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.vpn.core.ConnectionState
import ru.gidravpn.hydra.vpn.core.CoreRuleSets
import ru.gidravpn.hydra.vpn.dns.DnsProxyAvailability
import ru.gidravpn.hydra.vpn.dns.DnsProxyState

/**
 * Честный статус блокировки для экрана «Блокировка рекламы» с учётом режима (0.8.7). Чистая функция:
 * экран, ViewModel и тесты считают её одинаково.
 *
 * - RULE_SET — как раньше: доступность sing-box, [AdGuardDnsFilter.engineSupports], факт правила в конфиге.
 * - DNSPROXY: «в этой сборке» — нет libdnsproxy.so; «с этим ядром» — только amneziawg-go; «работает» —
 *   лишь при готовом сайдкаре в работающем туннеле; упавший (FAILED) — «не работает в этом подключении».
 */
internal fun adBlockStatusOf(
    enabled: Boolean,
    mode: AdBlockMode,
    conn: ConnectionState,
    active: ServerProfile?,
    selected: ServerProfile?,
    activeInConfig: Boolean,
    sidecar: DnsProxyState,
): AdBlockStatus {
    if (!enabled) return AdBlockStatus.OFF
    val connected = conn == ConnectionState.CONNECTED || conn == ConnectionState.CONNECTING || conn == ConnectionState.RECONNECTING
    val protocol = (if (connected) active else selected)?.protocol
    val dnsProxyAvailable = DnsProxyAvailability.BINARY
    val ruleSetAvailable = CoreRuleSets.AVAILABLE
    if (!AdGuardDnsFilter.engineSupportsMode(mode, protocol, ruleSetAvailable, dnsProxyAvailable)) {
        // «Нет бинаря в сборке» отличаем от «движок не умеет» по флагам сборки.
        val missingInBuild = when (mode) {
            AdBlockMode.RULE_SET -> !ruleSetAvailable
            AdBlockMode.DNSPROXY -> !dnsProxyAvailable
        }
        return if (missingInBuild) AdBlockStatus.UNSUPPORTED_BUILD else AdBlockStatus.UNSUPPORTED_ENGINE
    }
    if (!connected) return AdBlockStatus.NOT_CONNECTED
    if (mode == AdBlockMode.DNSPROXY) {
        if (sidecar == DnsProxyState.FAILED) return AdBlockStatus.FAILED
        // «Работает» — только когда и туннель уже подключён, и сайдкар готов на петле.
        return if (conn == ConnectionState.CONNECTED && sidecar == DnsProxyState.READY) AdBlockStatus.ACTIVE
        else AdBlockStatus.PENDING
    }
    return if (activeInConfig) AdBlockStatus.ACTIVE else AdBlockStatus.PENDING
}
