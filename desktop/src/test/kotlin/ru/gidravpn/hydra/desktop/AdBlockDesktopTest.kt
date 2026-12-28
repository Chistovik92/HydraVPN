package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.data.subscription.XrayConfigBuilder
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 0.8.7: блокировка рекламы на ПК — переключатель в routing, список из ресурсов, правило в конфиге. */
class AdBlockDesktopTest {

    private val api = DesktopConfig.Api(9090, "secret")
    private val p: ServerProfile = assertNotNull(LinkParser.parseLine(
        "vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.com:443?encryption=none&security=tls&sni=example.com&type=tcp#t")).copy(id = 1)

    private fun tags(cfg: JSONObject) = cfg.getJSONObject("route").optJSONArray("rule_set")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("tag") } }

    @Test fun offByDefaultAndNoRules() {
        val cfg = DesktopConfig.build(p, DesktopSettings(), Os.WINDOWS, api, null)
        assertNull(tags(cfg))
        assertEquals(false, Store.routingToJson(RoutingSettings()).get("dnsAdblock"))
    }

    @Test fun onAddsInlineRuleSetFromResources() {
        val s = DesktopSettings(routing = RoutingSettings(dnsAdblock = true))
        val cfg = DesktopConfig.build(p, s, Os.WINDOWS, api, null)
        val set = cfg.getJSONObject("route").getJSONArray("rule_set").getJSONObject(0)
        assertEquals("inline", set.getString("type"))
        assertEquals(AdGuardDnsFilter.TAG, set.getString("tag"))
        val domains = assertNotNull(DesktopConfig.adBlockDomains())
        assertEquals(AdGuardDnsFilter.DOMAIN_COUNT, domains.size)
        assertEquals((domains.size + 19999) / 20000, set.getJSONArray("rules").length())
        assertEquals("reject", cfg.getJSONObject("dns").getJSONArray("rules").getJSONObject(0).getString("action"))
    }

    @Test fun xrayBridgeAndAdguardDohPreset() {
        val bridge = DesktopConfig.XrayBridge(10808, XrayConfigBuilder.SocksAuth("u", "p"))
        val s = DesktopSettings(routing = RoutingSettings(dnsAdblock = true, dns = DnsProvider.ADGUARD_FAMILY.endpoint!!))
        val cfg = DesktopConfig.build(p, s, Os.LINUX, api, null, bridge)
        assertEquals(listOf(AdGuardDnsFilter.TAG), tags(cfg))
        val remote = cfg.getJSONObject("dns").getJSONArray("servers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.single { it.getString("tag") == "remote" }
        assertEquals("family.adguard-dns.com", remote.getString("server"))
        // Внутренний DNS Xray получает DoH-форму
        assertTrue(DesktopConfig.xray(p, s, bridge).toString().contains("https://family.adguard-dns.com/dns-query"))
        assertEquals("https://dns.adguard-dns.com/dns-query", DnsEndpoint.parse("tls://dns.adguard-dns.com")!!.toXrayAddress())
    }

    @Test fun settingsJsonKeepsTheSwitchAndOldFilesLoad() {
        val on = Store.fromJson(JSONObject("""{"mode":"PROXY","settings":{"routing":{"dnsAdblock":true}}}"""))
        assertTrue(on.settings.routing.dnsAdblock)
        assertEquals(true, Store.routingToJson(on.settings.routing).get("dnsAdblock"))
        val old = Store.fromJson(JSONObject("""{"mode":"PROXY","settings":{"routing":{"dns":"94.140.14.14"}}}"""))
        assertFalse(old.settings.routing.dnsAdblock)
        assertEquals("94.140.14.14", old.settings.routing.dns)
    }
}
