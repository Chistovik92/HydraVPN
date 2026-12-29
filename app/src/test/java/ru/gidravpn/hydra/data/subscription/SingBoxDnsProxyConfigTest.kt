package ru.gidravpn.hydra.data.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.Protocol

/**
 * «Полный фильтр (dnsproxy)» (0.8.7): в режиме [AdBlockMode.DNSPROXY] sing-box получает адрес сайдкара
 * как единственный DNS-сервер (detour на отдельный direct — петля), а rule_set в конфиге нет. Режим [AdBlockMode.RULE_SET]
 * обязан давать ровно прежний конфиг — параметр `dnsProxyPort` по умолчанию null ничего не меняет.
 */
class SingBoxDnsProxyConfigTest {

    private fun profile(id: String = "vless") = ru.gidravpn.hydra.data.model.ServerProfile(
        name = "test", protocolId = id, address = "203.0.113.10", port = 443,
        uuidOrPassword = "b831381d-6324-4d53-ad4f-8cda48b30811", security = "tls", sni = "example.com",
    )

    private fun servers(cfg: org.json.JSONObject) = cfg.getJSONObject("dns").getJSONArray("servers")

    @Test fun defaultConfigIsUnchanged() {
        val cfg = SingBoxConfigBuilder.build(profile())
        val servers = servers(cfg)
        assertEquals(2, servers.length())
        assertEquals("remote", servers.getJSONObject(0).getString("tag"))
        assertEquals("local", servers.getJSONObject(1).getString("tag"))
        assertEquals("remote", cfg.getJSONObject("dns").getString("final"))
    }

    @Test fun dnsProxyModePointsSingBoxAtTheSidecar() {
        val cfg = SingBoxConfigBuilder.build(profile(), dnsProxyPort = 5353)
        val servers = servers(cfg)
        assertEquals("dnsproxy + local (local нужен sing-box для адреса исходящего)", 2, servers.length())
        val s = servers.getJSONObject(0)
        assertEquals("udp", s.getString("type"))
        assertEquals("dnsproxy", s.getString("tag"))
        assertEquals(AdGuardDnsFilter.DNSPROXY_HOST, s.getString("server"))
        assertEquals(5353, s.getInt("server_port"))
        assertEquals(SingBoxConfigBuilder.DNSPROXY_OUTBOUND, s.getString("detour"))
        assertEquals("local", servers.getJSONObject(1).getString("tag"))
        assertEquals("dnsproxy", cfg.getJSONObject("dns").getString("final"))
        // Detour обязан идти на непустой direct: пустой sing-box отклоняет при старте
        // («detour to an empty direct outbound makes no sense», проверка на эмуляторе 29.12.2026).
        val outbounds = cfg.getJSONArray("outbounds")
        val detour = (0 until outbounds.length()).map(outbounds::getJSONObject).single { it.getString("tag") == SingBoxConfigBuilder.DNSPROXY_OUTBOUND }
        assertEquals("direct", detour.getString("type"))
        assertEquals("local", detour.getString("domain_resolver"))
        assertTrue("обычный direct в конфиге остаётся", (0 until outbounds.length()).map(outbounds::getJSONObject).any { it.getString("tag") == "direct" && !it.has("domain_resolver") })
    }

    @Test fun ruleSetModeAddsNoDnsProxyOutbound() {
        val outbounds = SingBoxConfigBuilder.build(profile()).getJSONArray("outbounds")
        val tags = (0 until outbounds.length()).map { outbounds.getJSONObject(it).getString("tag") }
        assertFalse("режим rule_set не знает про dnsproxy", tags.contains(SingBoxConfigBuilder.DNSPROXY_OUTBOUND))
        assertTrue(tags.contains("direct"))
    }

    @Test fun dnsProxyModeAddsNoRuleSetEvenIfDomainsGiven() {
        val cfg = SingBoxConfigBuilder.build(profile(), dnsProxyPort = 5353, adBlockDomains = listOf("ads.example.com"))
        assertNull("список применяет сайдкар — rule_set не нужен", cfg.getJSONObject("route").opt("rule_set"))
        val rules = cfg.getJSONObject("route").getJSONArray("rules").toString()
        assertFalse("reject-правила быть не должно", rules.contains("reject"))
    }

    @Test fun dnsProxyModeIgnoresThePresetDnsInConfig() {
        // Апстрим сайдкару задаёт DnsProxyArgs, в конфиг sing-box сервер пресета не попадает.
        val cfg = SingBoxConfigBuilder.build(profile(), dns = DnsEndpoint.parse("tls://dot.example"), dnsProxyPort = 5353)
        assertEquals(2, servers(cfg).length())
        assertFalse(cfg.getJSONObject("dns").toString().contains("dot.example"))
        assertFalse(cfg.getJSONObject("dns").toString().contains("remote"))
    }

    @Test fun ruleSetModeStillPutsThePresetIntoConfig() {
        val cfg = SingBoxConfigBuilder.build(profile(), dns = DnsEndpoint.parse("tls://dot.example"), adBlockDomains = listOf("ads.example.com"))
        val servers = servers(cfg)
        assertEquals("remote", servers.getJSONObject(0).getString("tag"))
        assertEquals("tls", servers.getJSONObject(0).getString("type"))
        // Хост пресета — имя: sing-box резолвит его через bootstrap (публичный DoH по IP), как раньше.
        assertEquals("bootstrap", servers.getJSONObject(1).getString("tag"))
        assertEquals("local", servers.getJSONObject(2).getString("tag"))
        assertTrue(cfg.getJSONObject("route").has("rule_set"))
        assertTrue(cfg.getJSONObject("dns").has("rules"))
    }

    @Test fun systemPresetWithDnsProxyStillResolves() {
        // dns == null («Системный») в режиме dnsproxy: сайдкар — первый сервер, local остаётся для адреса исходящего.
        val cfg = SingBoxConfigBuilder.build(profile(), dns = null, dnsProxyPort = 5353)
        assertEquals(2, servers(cfg).length())
        assertEquals("dnsproxy", cfg.getJSONObject("dns").getString("final"))
    }

    @Test fun xrayBridgeAlsoSupportsDnsProxy() {
        val cfg = SingBoxConfigBuilder.buildXrayBridge(10808, dnsProxyPort = 5353)
        val s = servers(cfg).getJSONObject(0)
        assertEquals("dnsproxy", s.getString("tag"))
        assertEquals(5353, s.getInt("server_port"))
        assertEquals("dnsproxy", cfg.getJSONObject("dns").getString("final"))
    }

    @Test fun hijackDnsRuleIsStillThereInBothModes() {
        for (port in listOf(null, 5353)) {
            val rules = SingBoxConfigBuilder.build(profile(), dnsProxyPort = port).getJSONObject("route").getJSONArray("rules").toString()
            assertTrue("hijack-dns (port=$port)", rules.contains("hijack-dns"))
        }
    }
}

/** Режим блокировки: хранение по имени и поддержка движками — оба режима рядом, старый не тронут. */
class AdBlockModeTest {

    @Test fun unknownOrMissingIsRuleSet() {
        assertEquals(AdBlockMode.RULE_SET, AdBlockMode.fromId(null))
        assertEquals(AdBlockMode.RULE_SET, AdBlockMode.fromId(""))
        assertEquals(AdBlockMode.RULE_SET, AdBlockMode.fromId("bogus"))
        assertEquals(AdBlockMode.DNSPROXY, AdBlockMode.fromId("DNSPROXY"))
    }

    @Test fun ruleSetModeMatchesLegacyEngineSupports() {
        for (p in Protocol.entries) {
            assertEquals(
                p.name, AdGuardDnsFilter.engineSupports(p),
                AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, p, ruleSetAvailable = true, dnsProxyBinary = false),
            )
        }
    }

    @Test fun ruleSetModeNeedsSingBoxInBuild() {
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, Protocol.VLESS, ruleSetAvailable = false, dnsProxyBinary = true))
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, null, ruleSetAvailable = false, dnsProxyBinary = true))
    }

    @Test fun dnsProxyModeNeedsBinaryInBuild() {
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, Protocol.SSTP, ruleSetAvailable = true, dnsProxyBinary = false))
        assertTrue(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, Protocol.SSTP, ruleSetAvailable = false, dnsProxyBinary = true))
    }

    @Test fun dnsProxyModeCoversPppAndSingBoxEngines() {
        for (p in listOf(Protocol.SSTP, Protocol.L2TP, Protocol.PPTP, Protocol.VLESS, Protocol.WIREGUARD)) {
            assertTrue(p.name, AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, p, true, true))
        }
        // PPP в режиме rule_set по-прежнему недоступен — старое поведение не менялось.
        assertFalse(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, Protocol.SSTP, true, true))
    }

    @Test fun dnsProxyModeExcludesOnlyAwg() {
        for (p in Protocol.entries) {
            val expected = p.engine != ru.gidravpn.hydra.data.model.Engine.AWG
            assertEquals(p.name, expected, AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, p, true, true))
        }
    }

    @Test fun noServerSelectedIsSupportedInBothModes() {
        assertTrue(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.RULE_SET, null, true, false))
        assertTrue(AdGuardDnsFilter.engineSupportsMode(AdBlockMode.DNSPROXY, null, false, true))
    }

    @Test fun tunDnsAddressIsInsideTheTunSubnet() {
        assertEquals("172.19.0.2", AdGuardDnsFilter.DNSPROXY_TUN_DNS)
        assertEquals("127.0.0.1", AdGuardDnsFilter.DNSPROXY_HOST)
    }
}
