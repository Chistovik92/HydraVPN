package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.vpn.core.CoreFactoryProvider
import ru.gidravpn.hydra.vpn.core.NoopCore

/**
 * Flavor `stub`: libdnsproxy.so в сборке нет — «Полный фильтр (dnsproxy)» не предлагается (0.8.7).
 * Решение о запуске сайдкара тоже отрицательное, даже если режим сохранён в настройках.
 */
class StubHasNoDnsProxyTest {
    @Test fun binaryIsNotAvailableInStub() {
        assertFalse(DnsProxyAvailability.BINARY)
    }

    @Test fun dnsProxyModeIsUnsupportedForEveryEngine() {
        for (p in Protocol.entries) {
            assertFalse(p.name, AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, p, ruleSetAvailable = false, dnsProxyBinary = DnsProxyAvailability.BINARY))
        }
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, null, false, DnsProxyAvailability.BINARY))
    }

    @Test fun ruleSetModeIsAlsoUnsupportedBecauseThereIsNoSingBox() {
        // В stub нет и sing-box: правило применять некуда. Это прежнее поведение — не менялось.
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, Protocol.VLESS, ruleSetAvailable = false, dnsProxyBinary = false))
    }

    @Test fun decisionNeverStartsTheSidecarInStub() {
        val profile = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "sstp", protocolId = "sstp", address = "192.0.2.1", port = 443, uuidOrPassword = "tunnel.example.com",
        )
        assertFalse(DnsProxyDecision.forProfile(enabled = true, mode = AdBlockMode.DNSPROXY, binaryPresent = DnsProxyAvailability.BINARY, profile, servedByAwg = false))
    }

    @Test fun stubCoreIsNotDnsProxyCapable() {
        val profile = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "sstp", protocolId = "sstp", address = "192.0.2.1", port = 443, uuidOrPassword = "tunnel.example.com",
        )
        val core = CoreFactoryProvider.factory.create(profile)
        assertTrue(core is NoopCore)
        assertFalse("заглушка туннеля не умеет направлять DNS в сайдкар", core.dnsProxyCapable)
    }
}
