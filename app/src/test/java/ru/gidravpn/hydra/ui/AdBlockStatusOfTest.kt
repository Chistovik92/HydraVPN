package ru.gidravpn.hydra.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.vpn.core.ConnectionState
import ru.gidravpn.hydra.vpn.core.CoreRuleSets
import ru.gidravpn.hydra.vpn.dns.DnsProxyAvailability
import ru.gidravpn.hydra.vpn.dns.DnsProxyState

/**
 * Статус экрана «Блокировка рекламы» по режиму (0.8.7). Ожидания выражены через флаги сборки, поэтому
 * тест честен и в stub, и в native: «работает» — только при готовом сайдкаре и подключённом туннеле.
 */
class AdBlockStatusOfTest {

    private fun profile(id: String) = ServerProfile(
        name = "s", protocolId = id, address = "203.0.113.10", port = 443, uuidOrPassword = "x",
    )

    private val vless = profile("vless")
    private val sstp = profile("sstp")
    private val awg = profile("awg")

    private fun status(
        enabled: Boolean = true, mode: AdBlockMode = AdBlockMode.RULE_SET, conn: ConnectionState = ConnectionState.CONNECTED,
        active: ServerProfile? = vless, activeInConfig: Boolean = true, sidecar: DnsProxyState = DnsProxyState.OFF,
    ) = adBlockStatusOf(enabled, mode, conn, active, active, activeInConfig, sidecar)

    @Test fun disabledIsOffRegardlessOfEverything() {
        assertEquals(AdBlockStatus.OFF, status(enabled = false))
        assertEquals(AdBlockStatus.OFF, status(enabled = false, mode = AdBlockMode.DNSPROXY, sidecar = DnsProxyState.READY))
    }

    @Test fun ruleSetModeUnchanged() {
        if (CoreRuleSets.AVAILABLE) {
            assertEquals(AdBlockStatus.ACTIVE, status())
            assertEquals(AdBlockStatus.PENDING, status(activeInConfig = false))
            assertEquals(AdBlockStatus.NOT_CONNECTED, status(conn = ConnectionState.DISCONNECTED))
            assertEquals("PPP в rule_set недоступен — как раньше", AdBlockStatus.UNSUPPORTED_ENGINE, status(active = sstp))
        } else {
            assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, status())
        }
    }

    @Test fun dnsProxyModeReflectsBuildBinary() {
        val s = status(mode = AdBlockMode.DNSPROXY, active = vless, sidecar = DnsProxyState.READY)
        if (DnsProxyAvailability.BINARY) assertEquals(AdBlockStatus.ACTIVE, s)
        else assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, s)
    }

    @Test fun dnsProxyModeAwgIsUnsupportedEngineOnlyWithBinary() {
        val s = status(mode = AdBlockMode.DNSPROXY, active = awg, sidecar = DnsProxyState.READY)
        if (DnsProxyAvailability.BINARY) assertEquals(AdBlockStatus.UNSUPPORTED_ENGINE, s)
        else assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, s)
    }

    @Test fun dnsProxyModePppWorksOnlyWithBinary() {
        val s = status(mode = AdBlockMode.DNSPROXY, active = sstp, sidecar = DnsProxyState.READY)
        if (DnsProxyAvailability.BINARY) assertEquals(AdBlockStatus.ACTIVE, s)
        else assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, s)
    }

    @Test fun dnsProxyModeNeverClaimsActiveWithoutReadySidecar() {
        if (!DnsProxyAvailability.BINARY) return
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, sidecar = DnsProxyState.STARTING))
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, sidecar = DnsProxyState.CRASHED))
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, sidecar = DnsProxyState.OFF))
        assertEquals(AdBlockStatus.FAILED, status(mode = AdBlockMode.DNSPROXY, sidecar = DnsProxyState.FAILED))
    }

    @Test fun dnsProxyModeReadySidecarIsNotActiveUntilTunnelIsUp() {
        if (!DnsProxyAvailability.BINARY) return
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, conn = ConnectionState.CONNECTING, sidecar = DnsProxyState.READY))
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, conn = ConnectionState.RECONNECTING, sidecar = DnsProxyState.READY))
        assertEquals(AdBlockStatus.ACTIVE, status(mode = AdBlockMode.DNSPROXY, conn = ConnectionState.CONNECTED, sidecar = DnsProxyState.READY))
    }

    @Test fun dnsProxyModeIgnoresActiveInConfig() {
        if (!DnsProxyAvailability.BINARY) return
        // Для dnsproxy факт «правило в конфиге sing-box» не показывается: работает сайдкар, а не rule_set.
        assertEquals(AdBlockStatus.PENDING, status(mode = AdBlockMode.DNSPROXY, activeInConfig = true, sidecar = DnsProxyState.STARTING))
        assertEquals(AdBlockStatus.ACTIVE, status(mode = AdBlockMode.DNSPROXY, activeInConfig = false, sidecar = DnsProxyState.READY))
    }

    @Test fun dnsProxyModeNotConnectedWhenTunnelIsDown() {
        if (!DnsProxyAvailability.BINARY) return
        assertEquals(AdBlockStatus.NOT_CONNECTED, status(mode = AdBlockMode.DNSPROXY, conn = ConnectionState.DISCONNECTED, sidecar = DnsProxyState.READY))
        assertEquals(AdBlockStatus.NOT_CONNECTED, status(mode = AdBlockMode.DNSPROXY, conn = ConnectionState.ERROR))
    }

    @Test fun noServerSelectedIsNotConnectedWhenDown() {
        val s = adBlockStatusOf(true, AdBlockMode.DNSPROXY, ConnectionState.DISCONNECTED, null, null, false, DnsProxyState.OFF)
        if (DnsProxyAvailability.BINARY) assertEquals(AdBlockStatus.NOT_CONNECTED, s) else assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, s)
    }
}
