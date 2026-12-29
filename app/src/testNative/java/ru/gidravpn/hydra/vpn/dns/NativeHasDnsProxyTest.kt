package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.vpn.core.CoreFactoryProvider

/**
 * Flavor `native`: libdnsproxy.so в сборке — «Полный фильтр (dnsproxy)» предлагается (0.8.7), причём
 * на PPP-движках тоже, а amneziawg-go честно не умеет.
 */
class NativeHasDnsProxyTest {
    @Test fun binaryIsAvailableInNative() {
        assertTrue(DnsProxyAvailability.BINARY)
    }

    @Test fun dnsProxyModeIsSupportedOnPppAndSingBoxEngines() {
        for (p in listOf(Protocol.SSTP, Protocol.L2TP, Protocol.VLESS, Protocol.VMESS)) {
            assertTrue(p.name, AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, p, ruleSetAvailable = true, dnsProxyBinary = true))
        }
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, Protocol.AMNEZIAWG, true, true))
    }

    @Test fun decisionStartsTheSidecarOnPpp() {
        val profile = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "sstp", protocolId = "sstp", address = "192.0.2.1", port = 443, uuidOrPassword = "tunnel.example.com",
        )
        assertTrue(DnsProxyDecision.forProfile(enabled = true, mode = AdBlockMode.DNSPROXY, binaryPresent = true, profile, servedByAwg = false))
    }

    @Test fun awgCoreIsNotDnsProxyCapableWhileFactoryCoreForPppIs() {
        val sstp = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "sstp", protocolId = "sstp", address = "192.0.2.1", port = 443, uuidOrPassword = "tunnel.example.com",
        )
        assertTrue(CoreFactoryProvider.factory.create(sstp).dnsProxyCapable)
        assertFalse(ru.gidravpn.hydra.vpn.core.AmneziaWgCore().dnsProxyCapable)
    }
}
