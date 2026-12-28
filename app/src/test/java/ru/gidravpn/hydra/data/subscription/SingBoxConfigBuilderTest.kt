package ru.gidravpn.hydra.data.subscription

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.NetRuleType
import ru.gidravpn.hydra.data.model.NetworkRule
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import java.io.File

/**
 * Структура конфига sing-box. Каждый сгенерированный конфиг дополнительно
 * пишется в app/build/singbox-configs/ — его можно прогнать настоящим
 * `sing-box check -c <file>` той же версии, что в libbox.aar (1.14.7).
 */
class SingBoxConfigBuilderTest {

    private val profile = ServerProfile(
        name = "test", protocolId = "vless", address = "203.0.113.10", port = 443,
        uuidOrPassword = "b831381d-6324-4d53-ad4f-8cda48b30811", security = "tls", sni = "example.com",
    )

    /** Страна из реальных bundled-ассетов; geosite — если для неё есть доменная база. */
    private fun country(cc: String) = SingBoxConfigBuilder.GeoCountry(
        code = cc,
        geoipPath = File("src/main/assets/geoip/$cc.srs").also { assertTrue(it.exists()) }.absolutePath,
        geositePath = File("src/main/assets/geosite/$cc.srs").takeIf { it.exists() }?.absolutePath,
    )

    private val geo = { mode: GeoRoutingMode -> SingBoxConfigBuilder.GeoRouting(mode, listOf(country("ru"))) }

    @Test fun severalCountriesSomeWithoutDomains() {
        val cfg = dump("geo_ru_by_kz", SingBoxConfigBuilder.build(
            profile, geoRouting = SingBoxConfigBuilder.GeoRouting(
                GeoRoutingMode.DIRECT, listOf(country("ru"), country("by"), country("kz")),
            ),
        ))
        val tags = cfg.getJSONObject("route").getJSONArray("rule_set").objects().map { it.getString("tag") }
        assertEquals(listOf("geoip-ru", "geosite-ru", "geoip-by", "geoip-kz"), tags)
        val geoRule = cfg.rules().objects().single { it.has("rule_set") }
        assertEquals(tags, (0 until geoRule.getJSONArray("rule_set").length()).map { geoRule.getJSONArray("rule_set").getString(it) })
    }

    @Test fun emptyCountryListIsOff() {
        val cfg = SingBoxConfigBuilder.build(profile, geoRouting = SingBoxConfigBuilder.GeoRouting(GeoRoutingMode.VIA_PROXY, emptyList()))
        assertFalse(cfg.getJSONObject("route").has("rule_set"))
        assertEquals("proxy", cfg.getJSONObject("route").getString("final"))
    }

    @Test fun legacyRuModesMigrate() {
        assertEquals(GeoRoutingMode.DIRECT, GeoRoutingMode.fromId("RU_DIRECT"))
        assertEquals(GeoRoutingMode.VIA_PROXY, GeoRoutingMode.fromId("RU_VIA_PROXY"))
        assertEquals(GeoRoutingMode.OFF, GeoRoutingMode.fromId(null))
    }

    /** 0.8.2-b: WireGuard — эндпоинтом sing-box 1.11+, а не устаревшим outbound (со старым на Android ~5 КБ/с). */
    @Test fun wireGuardIsEndpoint() {
        val conf = listOf("[Interface]", "PrivateKey = aOF+LkFG/xbhmh3/o3tcJKAykOxMOaiter3PfEZ7I3E=", "Address = 10.0.0.2/32", "MTU = 1420", "",
            "[Peer]", "PublicKey = Xxflp8apO4k+UMJUn1v3rCESlAIO2NtI4OZDnFY4Sic=", "AllowedIPs = 0.0.0.0/0",
            "Endpoint = 203.0.113.7:25000", "PersistentKeepalive = 25").joinToString("\n")
        val p = WireGuardParser.toProfile(conf, "WireGuard", isAmnezia = false)!!
        assertEquals("wireguard", p.protocolId)
        val cfg = dump("wireguard_endpoint", SingBoxConfigBuilder.build(p))
        assertTrue(cfg.getJSONArray("outbounds").objects().none { it.optString("type") == "wireguard" })
        val ep = cfg.getJSONArray("endpoints").objects().single()
        assertEquals("proxy", ep.getString("tag"))
        assertEquals("10.0.0.2/32", ep.getJSONArray("address").getString(0))
        assertEquals(1420, ep.getInt("mtu"))
        val peer = ep.getJSONArray("peers").getJSONObject(0)
        assertEquals("203.0.113.7", peer.getString("address")); assertEquals(25000, peer.getInt("port"))
        assertEquals(25, peer.getInt("persistent_keepalive_interval"))
    }

    private fun dump(name: String, cfg: JSONObject): JSONObject {
        File("build/singbox-configs").apply { mkdirs() }.resolve("$name.json").writeText(cfg.toString(2))
        return cfg
    }

    private fun JSONObject.rules(): JSONArray = getJSONObject("route").getJSONArray("rules")
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    @Test fun sniffAndHijackDnsComeFirst() {
        val rules = dump("default", SingBoxConfigBuilder.build(profile)).rules()
        assertEquals("sniff", rules.getJSONObject(0).getString("action"))
        assertEquals("hijack-dns", rules.getJSONObject(1).getString("action"))
        assertEquals("dns", rules.getJSONObject(1).getString("protocol"))
    }

    @Test fun noLegacySpecialOutbounds() {
        val cfg = SingBoxConfigBuilder.build(profile)
        val types = cfg.getJSONArray("outbounds").objects().map { it.getString("type") }
        assertFalse("dns" in types)
        assertFalse("block" in types)
        assertFalse(cfg.rules().toString().contains("dns-out"))
    }

    @Test fun geoOffHasNoRuleSet() {
        val cfg = SingBoxConfigBuilder.build(profile, geoRouting = geo(GeoRoutingMode.OFF))
        assertFalse(cfg.getJSONObject("route").has("rule_set"))
        assertEquals("proxy", cfg.getJSONObject("route").getString("final"))
    }

    @Test fun ruDirect() {
        val cfg = dump("ru_direct", SingBoxConfigBuilder.build(profile, geoRouting = geo(GeoRoutingMode.DIRECT)))
        val route = cfg.getJSONObject("route")
        assertEquals(2, route.getJSONArray("rule_set").length())
        val geoRule = cfg.rules().objects().single { it.has("rule_set") }
        assertEquals("direct", geoRule.getString("outbound"))
        assertEquals("proxy", route.getString("final"))
    }

    @Test fun ruViaProxy() {
        val cfg = dump("ru_via_proxy", SingBoxConfigBuilder.build(profile, geoRouting = geo(GeoRoutingMode.VIA_PROXY)))
        val geoRule = cfg.rules().objects().single { it.has("rule_set") }
        assertEquals("proxy", geoRule.getString("outbound"))
        assertEquals("direct", cfg.getJSONObject("route").getString("final"))
    }

    @Test fun systemDnsHasOnlyLocalServer() {
        val dns = dump("system_dns", SingBoxConfigBuilder.build(profile, dns = null)).getJSONObject("dns")
        assertEquals(listOf("local"), dns.getJSONArray("servers").objects().map { it.getString("tag") })
        assertEquals("local", dns.getString("final"))
    }

    @Test fun customDnsAddressIsUsed() {
        val dns = SingBoxConfigBuilder.build(profile, dns = DnsEndpoint.doh("94.140.14.14")).getJSONObject("dns")
        val remote = dns.getJSONArray("servers").objects().single { it.getString("tag") == "remote" }
        assertEquals("94.140.14.14", remote.getString("server"))
        assertEquals("remote", dns.getString("final"))
    }

    @Test fun netIncludeWhitelistBeatsGeoMode() {
        val split = SplitTunnel(
            netMode = SplitTunnelMode.INCLUDE,
            netRules = listOf(NetworkRule(NetRuleType.DOMAIN_SUFFIX, "example.org")),
        )
        val cfg = dump("net_include_geo", SingBoxConfigBuilder.build(
            profile, splitTunnel = split, geoRouting = geo(GeoRoutingMode.DIRECT),
        ))
        val rules = cfg.rules().objects()
        val domainIdx = rules.indexOfFirst { it.has("domain_suffix") }
        assertTrue("доменное правило должно идти после sniff", domainIdx > 0)
        assertEquals("proxy", rules[domainIdx].getString("outbound"))
        assertEquals("direct", cfg.getJSONObject("route").getString("final"))
    }

    /** Приватный DoH с токеном в пути — в 0.6.9 sing-box отвергал: «invalid server address». */
    @Test fun privateDohUrlWithPathAndBootstrap() {
        val endpoint = DnsEndpoint.parse("https://dns.example.net/dns-query/7652f1b8235e4ef9628859b3a8047dc5")!!
        val dns = dump("private_doh", SingBoxConfigBuilder.buildXrayBridge(10808, dns = endpoint)).getJSONObject("dns")
        val servers = dns.getJSONArray("servers").objects()
        val remote = servers.single { it.getString("tag") == "remote" }
        assertEquals("dns.example.net", remote.getString("server"))
        assertEquals("/dns-query/7652f1b8235e4ef9628859b3a8047dc5", remote.getString("path"))
        assertEquals("bootstrap", remote.getString("domain_resolver"))
        assertEquals("1.1.1.1", servers.single { it.getString("tag") == "bootstrap" }.getString("server"))
    }

    /** 0.8.7: пресет AdGuard — DoH по имени (не по IP), пресет без адреса — Cloudflare вместо NPE. */
    @Test fun presetWithoutAddressFallsBackToCloudflare() {
        val r = ru.gidravpn.hydra.data.repository.RoutingRepository
        assertEquals("dns.adguard-dns.com", r.presetEndpoint(ru.gidravpn.hydra.data.model.DnsProvider.ADGUARD).host)
        assertEquals("https", r.presetEndpoint(ru.gidravpn.hydra.data.model.DnsProvider.ADGUARD).type)
        assertEquals("1.1.1.1", r.presetEndpoint(ru.gidravpn.hydra.data.model.DnsProvider.HYDRA).host)
        assertEquals("9.9.9.9", r.presetEndpoint(ru.gidravpn.hydra.data.model.DnsProvider.HYDRA,
            ru.gidravpn.hydra.data.model.DnsEndpoint.doh("9.9.9.9")).host)
    }

    /** Приватный DNS «Hydra VPN» (0.7.0): токен в пути, хост резолвится через bootstrap; без входа в бота — нет. */
    @Test fun hydraPrivateDnsOnlyForBotAccounts() {
        val url = "https://dns.hydravpn.us/dns-query/0123456789abcdef0123456789abcdef"
        assertEquals(null, ru.gidravpn.hydra.data.repository.RoutingRepository.hydraEndpoint(url, botLinked = false))
        assertEquals(null, ru.gidravpn.hydra.data.repository.RoutingRepository.hydraEndpoint("", botLinked = true))
        val endpoint = ru.gidravpn.hydra.data.repository.RoutingRepository.hydraEndpoint(url, botLinked = true)!!
        val dns = dump("hydra_dns", SingBoxConfigBuilder.buildXrayBridge(10808, dns = endpoint)).getJSONObject("dns")
        val remote = dns.getJSONArray("servers").objects().single { it.getString("tag") == "remote" }
        assertEquals("dns.hydravpn.us", remote.getString("server"))
        assertEquals("/dns-query/0123456789abcdef0123456789abcdef", remote.getString("path"))
        assertEquals("bootstrap", remote.getString("domain_resolver"))
    }

    @Test fun dotEndpoint() {
        val endpoint = DnsEndpoint.parse("tls://dns.example.net:853")!!
        val remote = dump("dot", SingBoxConfigBuilder.build(profile, dns = endpoint)).getJSONObject("dns")
            .getJSONArray("servers").objects().single { it.getString("tag") == "remote" }
        assertEquals("tls", remote.getString("type"))
        assertEquals(853, remote.getInt("server_port"))
        assertFalse(remote.has("path"))
    }

    private fun JSONObject.proxyTls(): JSONObject =
        getJSONArray("outbounds").objects().single { it.getString("tag") == "proxy" }.getJSONObject("tls")

    @Test fun recordFragmentOnVlessReality() {
        val reality = profile.copy(
            security = "reality",
            extra = """{"reality_pbk":"Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw","reality_sid":"6ba85179e30d4fc2"}""",
        )
        val tls = dump("reality_record_fragment", SingBoxConfigBuilder.build(
            reality, tlsFragment = ru.gidravpn.hydra.data.model.TlsFragmentMode.RECORD,
        )).proxyTls()
        assertTrue(tls.getBoolean("record_fragment"))
        assertFalse(tls.has("fragment"))
        assertTrue(tls.getJSONObject("reality").getBoolean("enabled"))
    }

    @Test fun tcpFragmentOnTrojan() {
        val trojan = profile.copy(protocolId = "trojan")
        val tls = dump("trojan_tcp_fragment", SingBoxConfigBuilder.build(
            trojan, tlsFragment = ru.gidravpn.hydra.data.model.TlsFragmentMode.TCP,
        )).proxyTls()
        assertTrue(tls.getBoolean("fragment"))
        assertFalse(tls.has("record_fragment"))
    }

    private fun proxyOut(cfg: JSONObject) = cfg.getJSONArray("outbounds").objects().single { it.getString("tag") == "proxy" }

    @Test fun vlessWithoutTlsDoesNotEnableTls() {
        val p = LinkParser.parseLine(
            "vless://11111111-1111-4111-8111-111111111111@10.0.2.2:24443?encryption=none&security=none&type=tcp#LocalSmoke",
        )!!
        assertEquals("none", p.security)
        val o = proxyOut(dump("vless_no_tls", SingBoxConfigBuilder.build(p)))
        assertFalse("VLESS security=none не должен отправлять TLS ClientHello", o.has("tls"))
    }

    @Test fun wsHostHeader() {
        val p = profile.copy(transport = "ws", transportPath = "/ws", sni = "cdn.example.com", extra = JSONObject().put("ws_host", "ws.example.com").toString())
        val o = proxyOut(dump("vless_ws_host", SingBoxConfigBuilder.build(p)))
        assertEquals("ws.example.com", o.getJSONObject("transport").getJSONObject("headers").getString("Host"))
        assertEquals("cdn.example.com", o.getJSONObject("tls").getString("server_name"))
    }

    @Test fun httpUpgradeTransport() {
        val p = profile.copy(transport = "httpupgrade", transportPath = "/u", extra = JSONObject().put("ws_host", "h.example.com").toString())
        val t = proxyOut(dump("vless_httpupgrade", SingBoxConfigBuilder.build(p))).getJSONObject("transport")
        assertEquals("httpupgrade", t.getString("type"))
        assertEquals("h.example.com", t.getString("host"))
    }

    @Test fun quicProtocolsHaveNoUtlsAndKeepInsecure() {
        for (id in listOf("hysteria2", "tuic")) {
            val p = profile.copy(protocolId = id, extra = JSONObject().put("insecure", true).put("password", "pw").toString())
            val tls = proxyOut(dump("${id}_insecure", SingBoxConfigBuilder.build(p))).getJSONObject("tls")
            assertFalse("$id: uTLS в QUIC не поддерживается", tls.has("utls"))
            assertTrue("$id: insecure из ссылки должен дойти до конфига", tls.getBoolean("insecure"))
        }
    }

    @Test fun tcpProtocolsKeepUtls() {
        assertTrue(proxyOut(SingBoxConfigBuilder.build(profile)).getJSONObject("tls").has("utls"))
    }

    @Test fun noFragmentOnQuicProtocols() {
        listOf("hysteria2", "tuic").forEach { id ->
            val tls = SingBoxConfigBuilder.build(
                profile.copy(protocolId = id), tlsFragment = ru.gidravpn.hydra.data.model.TlsFragmentMode.RECORD,
            ).proxyTls()
            assertFalse("$id: фрагментации в QUIC быть не должно", tls.has("record_fragment") || tls.has("fragment"))
        }
    }

    @Test fun mtuReachesTunInbound() {
        val cfg = dump("mtu_1280", SingBoxConfigBuilder.build(profile, mtu = 1280))
        assertEquals(1280, cfg.getJSONArray("inbounds").getJSONObject(0).getInt("mtu"))
        val bridge = SingBoxConfigBuilder.buildXrayBridge(10808, mtu = 1400)
        assertEquals(1400, bridge.getJSONArray("inbounds").getJSONObject(0).getInt("mtu"))
    }

    @Test fun xrayBridgeUsesLocalSocks() {
        val cfg = dump("xray_bridge", SingBoxConfigBuilder.buildXrayBridge(10808, geoRouting = geo(GeoRoutingMode.DIRECT)))
        val proxy = cfg.getJSONArray("outbounds").objects().single { it.getString("tag") == "proxy" }
        assertEquals("socks", proxy.getString("type"))
        assertEquals(10808, proxy.getInt("server_port"))
        assertEquals("sniff", cfg.rules().getJSONObject(0).getString("action"))
    }

    @Test fun xrayBridgePreservesSocksAuthentication() {
        val cfg = SingBoxConfigBuilder.buildXrayBridge(
            10808, socksAuth = XrayConfigBuilder.SocksAuth("hydra", "secret"),
        )
        val proxy = proxyOut(cfg)
        assertEquals("hydra", proxy.getString("username"))
        assertEquals("secret", proxy.getString("password"))
    }

    @Test fun hotspotAddsAuthenticatedMixedInbound() {
        val hs = ru.gidravpn.hydra.data.model.HotspotSettings(enabled = true, port = 2080, username = "hydra", password = "s3cretPw")
        val cfg = dump("hotspot", SingBoxConfigBuilder.build(profile, hotspot = hs))
        val inbounds = cfg.getJSONArray("inbounds").objects()
        assertEquals(listOf("tun", "mixed"), inbounds.map { it.getString("type") })
        val mixed = inbounds.last()
        assertEquals("0.0.0.0", mixed.getString("listen"))
        assertEquals(2080, mixed.getInt("listen_port"))
        assertEquals("s3cretPw", mixed.getJSONArray("users").getJSONObject(0).getString("password"))
    }

    @Test fun hotspotWithoutPasswordOrDisabledIsIgnored() {
        listOf(
            ru.gidravpn.hydra.data.model.HotspotSettings(enabled = true, password = ""),
            ru.gidravpn.hydra.data.model.HotspotSettings(enabled = true, password = "123"),
            ru.gidravpn.hydra.data.model.HotspotSettings(enabled = false, password = "s3cretPw"),
            ru.gidravpn.hydra.data.model.HotspotSettings(enabled = true, port = 80, password = "s3cretPw"),
        ).forEach {
            val cfg = SingBoxConfigBuilder.build(profile, hotspot = it)
            assertEquals("открытый/невалидный прокси не должен попасть в конфиг: $it", 1, cfg.getJSONArray("inbounds").length())
        }
    }

    @Test fun hotspotWorksThroughXrayBridge() {
        val hs = ru.gidravpn.hydra.data.model.HotspotSettings(enabled = true, password = "s3cretPw")
        val cfg = SingBoxConfigBuilder.buildXrayBridge(10808, hotspot = hs)
        assertEquals(2, cfg.getJSONArray("inbounds").length())
    }

    @Test fun domainResolverForProxyServerIsLocal() {
        assertEquals("local", SingBoxConfigBuilder.build(profile).getJSONObject("route").getString("default_domain_resolver"))
    }

    // Фаза 8: IPv6 через туннель — второй адрес tun (тот же, что у VpnService.Builder).
    @Test fun ipv6AddsTunAddressOnlyWhenEnabled() {
        fun addresses(cfg: JSONObject) = cfg.getJSONArray("inbounds").getJSONObject(0).getJSONArray("address")
        assertEquals(1, addresses(SingBoxConfigBuilder.build(profile)).length())
        val v6 = addresses(dump("ipv6", SingBoxConfigBuilder.build(profile, ipv6 = true)))
        assertEquals(listOf("172.19.0.1/28", "fdfe:dcba:9876::1/126"), (0 until v6.length()).map { v6.getString(it) })
        assertEquals(2, addresses(SingBoxConfigBuilder.buildXrayBridge(10808, ipv6 = true)).length())
    }

    // 0.8.7 (аудит): outbound `proxy` никогда не должен собираться как `direct` — иначе при
    // `final: proxy` весь трафик уходит мимо туннеля при статусе «Подключено».
    private fun assertFailsClosed(p: ServerProfile) {
        val e = runCatching { SingBoxConfigBuilder.build(p) }.exceptionOrNull()
        assertTrue("ожидался IllegalStateException, получено $e", e is IllegalStateException)
        val leaked = runCatching { SingBoxConfigBuilder.build(p, socksPort = 1) }.getOrNull()
        assertTrue("конфиг не должен собраться", leaked == null)
    }

    @Test fun incompleteForkProfileFailsInsteadOfDirect() {
        // MIERU без port_bindings: HiddifyLinks.outbound возвращает null
        assertFailsClosed(ServerProfile(name = "m", protocolId = "mieru", address = "example.com", port = 2000, uuidOrPassword = "p", extra = """{"username":"u"}"""))
        // BOND без участников
        assertFailsClosed(ServerProfile(name = "b", protocolId = "bond", address = "example.com", port = 443, uuidOrPassword = "k", extra = "{}"))
    }

    @Test fun nonSingBoxProtocolNeverBecomesProxy() {
        // SSTP идёт своим движком (Userspace); если такой профиль дойдёт до сборки sing-box — отказ, не `direct`
        assertFailsClosed(ServerProfile(name = "s", protocolId = "sstp", address = "vpn.example.com", port = 443, uuidOrPassword = "u"))
    }
}
