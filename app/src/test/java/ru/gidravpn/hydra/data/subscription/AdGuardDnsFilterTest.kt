package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.Protocol
import java.io.File
import java.security.MessageDigest

/**
 * 0.8.7, задача 5.2: пресеты AdGuard DNS по DoH и блокировка рекламы правилом внутри туннеля.
 * Векторы те же, что в HydraKitTests/AdGuardDnsFilterTests.swift.
 */
class AdGuardDnsFilterTest {

    // ----- Шаг 1: пресеты -----

    @Test fun adguardPresetsAreEncryptedHostnames() {
        // Адреса — официальная страница AdGuard DNS (adguard-dns.io/en/public-dns.html, проверено 29.12.2026)
        assertEquals("https://dns.adguard-dns.com/dns-query", DnsProvider.ADGUARD.endpoint)
        assertEquals("https://family.adguard-dns.com/dns-query", DnsProvider.ADGUARD_FAMILY.endpoint)
        assertEquals("https://unfiltered.adguard-dns.com/dns-query", DnsProvider.ADGUARD_UNFILTERED.endpoint)
        listOf(DnsProvider.ADGUARD, DnsProvider.ADGUARD_FAMILY, DnsProvider.ADGUARD_UNFILTERED).forEach {
            val e = it.dnsEndpoint!!
            assertEquals("https", e.type)
            assertEquals("/dns-query", e.path)
            assertFalse("имя сервера резолвится через bootstrap, а не по IP", e.isIp)
        }
        assertEquals("dns.adguard-dns.com", DnsProvider.ADGUARD.dnsEndpoint!!.host)
        assertEquals("family.adguard-dns.com", DnsProvider.ADGUARD_FAMILY.dnsEndpoint!!.host)
        assertEquals("unfiltered.adguard-dns.com", DnsProvider.ADGUARD_UNFILTERED.dnsEndpoint!!.host)
    }

    /** До 0.8.7 пресет AdGuard был DoH на IP 94.140.14.14 — остальные пресеты не изменились. */
    @Test fun otherPresetsKeepPlainIpDoh() {
        assertEquals(DnsEndpoint.doh("1.1.1.1"), DnsProvider.CLOUDFLARE.dnsEndpoint)
        assertEquals(DnsEndpoint.doh("8.8.8.8"), DnsProvider.GOOGLE.dnsEndpoint)
        assertEquals(DnsEndpoint.doh("9.9.9.9"), DnsProvider.QUAD9.dnsEndpoint)
        assertNull(DnsProvider.HYDRA.dnsEndpoint)
        assertNull(DnsProvider.SYSTEM.dnsEndpoint)
        assertNull(DnsProvider.CUSTOM.dnsEndpoint)
    }

    /** Идентификатор ADGUARD у существующих пользователей продолжает читаться; неизвестный — Cloudflare. */
    @Test fun storedIdsStayCompatible() {
        assertEquals(DnsProvider.ADGUARD, DnsProvider.fromId("ADGUARD"))
        assertEquals(DnsProvider.ADGUARD_FAMILY, DnsProvider.fromId("ADGUARD_FAMILY"))
        assertEquals(DnsProvider.ADGUARD_UNFILTERED, DnsProvider.fromId("ADGUARD_UNFILTERED"))
        assertEquals(DnsProvider.CLOUDFLARE, DnsProvider.fromId("SOMETHING_OLD"))
        assertEquals(DnsProvider.CLOUDFLARE, DnsProvider.fromId(null))
        assertEquals(DnsProvider.CLOUDFLARE, DnsProvider.fromId(""))
        assertEquals(DnsProvider.SYSTEM, DnsProvider.fromId("SYSTEM"))
    }

    /** DoH/DoT формы AdGuard из документации разбираются и как «свой DNS». */
    @Test fun adguardDnsFormsParse() {
        assertEquals(DnsEndpoint("tls", "dns.adguard-dns.com"), DnsEndpoint.parse("tls://dns.adguard-dns.com"))
        assertEquals(DnsEndpoint("tls", "family.adguard-dns.com"), DnsEndpoint.parse("tls://family.adguard-dns.com"))
        assertEquals(DnsEndpoint("https", "unfiltered.adguard-dns.com", null, "/dns-query"),
            DnsEndpoint.parse("https://unfiltered.adguard-dns.com/dns-query"))
    }

    // ----- Шаг 2: конвертер списка -----

    private val sample = """
        ! Title: sample
        ||ads.example^
        ||Tracker.Example^
        ||sub.ads.example^
        ||important.example^${'$'}important
        @@||safe.example^
        ||safe.example^
        ||safe.example
        ||disabled.example^
        ||disabled.example^${'$'}badfilter
        0.0.0.0 host.example
        /regex.*/
        |https://url.example/
        ||*.wildcard.example^
        ||bad_host.example^
    """.trimIndent()

    @Test fun convertKeepsDomainSuffixesOnly() {
        val out = AdGuardDnsFilter.convert(sample)
        assertEquals(listOf("ads.example", "important.example", "tracker.example"), out)
        assertFalse(out.contains("sub.ads.example"))      // родитель уже заблокирован
        assertFalse(out.contains("safe.example"))         // исключение @@ снимает блокировку
        assertFalse(out.contains("disabled.example"))     // \$badfilter отключает правило
    }

    @Test fun exceptionRemovesOnlyItsSubtree() {
        val out = AdGuardDnsFilter.convert("||a.example^\n||x.a.example^\n@@||a.example^\n||b.example^\n||x.b.example^")
        assertEquals(listOf("b.example"), out)
    }

    @Test fun shippedFileIsThePinnedList() {
        val f = File("src/main/assets/${AdGuardDnsFilter.ASSET}")
        assertTrue("поставляемый файл отсутствует: $f", f.exists())
        val bytes = f.readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(AdGuardDnsFilter.SHA256, sha)
        val domains = AdGuardDnsFilter.parseShipped(String(bytes, Charsets.UTF_8))
        assertEquals(AdGuardDnsFilter.DOMAIN_COUNT, domains.size)
        assertEquals(domains, domains.sorted().distinct())
        assertTrue(domains.none { it.startsWith("!") || ' ' in it || '*' in it })
        // В списке точно есть известные рекламные домены и нет базовых доменов, нужных всему интернету.
        assertTrue(domains.binarySearch("doubleclick.net") >= 0)
        assertTrue(domains.binarySearch("google.com") < 0)
    }

    @Test fun ruleSetIsInlineAndChunked() {
        val rs = AdGuardDnsFilter.ruleSet(listOf("a.example", "b.example", "c.example"), chunk = 2)
        assertEquals("inline", rs.getString("type"))
        assertEquals(AdGuardDnsFilter.TAG, rs.getString("tag"))
        assertFalse("без файла и без удалённой загрузки", rs.has("path"))
        assertFalse(rs.has("url"))
        val rules = rs.getJSONArray("rules")
        assertEquals(2, rules.length())
        assertEquals(listOf("a.example", "b.example"), rules.getJSONObject(0).getJSONArray("domain_suffix").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertEquals(listOf("c.example"), rules.getJSONObject(1).getJSONArray("domain_suffix").let { a -> (0 until a.length()).map { a.getString(it) } })
    }

    // ----- Конфиг: правило есть только при включённом переключателе -----

    private val domains = listOf("ads.example", "tracker.example")

    @Test fun adBlockOffLeavesNoRules() {
        val cfg = SingBoxConfigBuilder.build(profile(), dns = null)
        assertFalse(cfg.getJSONObject("route").has("rule_set"))
        assertFalse(cfg.getJSONObject("dns").has("rules"))
        assertFalse(cfg.toString().contains(AdGuardDnsFilter.TAG))
    }

    @Test fun adBlockOnAddsRuleSetRejectDnsAndRouteRules() {
        val cfg = SingBoxConfigBuilder.build(profile(), dns = null, adBlockDomains = domains)
        val sets = cfg.getJSONObject("route").getJSONArray("rule_set")
        assertEquals(1, sets.length())
        assertEquals("inline", sets.getJSONObject(0).getString("type"))
        assertEquals(AdGuardDnsFilter.TAG, sets.getJSONObject(0).getString("tag"))
        val rules = cfg.getJSONObject("route").getJSONArray("rules")
        val reject = (0 until rules.length()).map { rules.getJSONObject(it) }.single { it.optString("action") == "reject" }
        assertEquals(listOf(AdGuardDnsFilter.TAG), reject.getJSONArray("rule_set").let { a -> (0 until a.length()).map { a.getString(it) } })
        // hijack-dns идёт раньше — иначе DNS-запросы до правила reject не дойдут
        val actions = (0 until rules.length()).map { rules.getJSONObject(it).optString("action") }
        assertTrue(actions.indexOf("hijack-dns") in 0 until actions.indexOf("reject"))
        // DNS-правило отклоняет запросы к доменам списка при любом резолвере (здесь — «Системный», final: local)
        val dns = cfg.getJSONObject("dns")
        val dnsRule = dns.getJSONArray("rules").getJSONObject(0)
        assertEquals("reject", dnsRule.getString("action"))
        assertEquals(listOf(AdGuardDnsFilter.TAG), dnsRule.getJSONArray("rule_set").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertEquals("local", dns.getString("final"))
        // Новых входящих слушателей нет
        val inboundTypes = cfg.getJSONArray("inbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("type") } }
        assertEquals(listOf("tun"), inboundTypes)
    }

    @Test fun adBlockWithAdguardDohPresetAndGeo() {
        val cfg = SingBoxConfigBuilder.build(profile(), dns = DnsProvider.ADGUARD_FAMILY.dnsEndpoint,
            geoRouting = SingBoxConfigBuilder.GeoRouting(ru.gidravpn.hydra.data.model.GeoRoutingMode.DIRECT,
                listOf(SingBoxConfigBuilder.GeoCountry("zz", "zz.json"))),
            adBlockDomains = domains)
        val remote = cfg.getJSONObject("dns").getJSONArray("servers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .single { it.getString("tag") == "remote" }
        assertEquals("https", remote.getString("type"))
        assertEquals("family.adguard-dns.com", remote.getString("server"))
        assertEquals("/dns-query", remote.getString("path"))
        assertEquals("bootstrap", remote.getString("domain_resolver"))
        assertEquals("remote", cfg.getJSONObject("dns").getString("final"))
        val tags = cfg.getJSONObject("route").getJSONArray("rule_set").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("tag") } }
        assertEquals(listOf("geoip-zz", AdGuardDnsFilter.TAG), tags)
    }

    @Test fun xrayBridgeGetsTheSameRules() {
        val cfg = SingBoxConfigBuilder.buildXrayBridge(10808, dns = DnsProvider.ADGUARD.dnsEndpoint, adBlockDomains = domains)
        assertEquals("inline", cfg.getJSONObject("route").getJSONArray("rule_set").getJSONObject(0).getString("type"))
        assertEquals("reject", cfg.getJSONObject("dns").getJSONArray("rules").getJSONObject(0).getString("action"))
        // DoH-пресет Xray понимает; DoT Xray получает тем же сервером в виде DoH
        assertEquals("https://dns.adguard-dns.com/dns-query", DnsProvider.ADGUARD.dnsEndpoint!!.toXrayAddress())
        assertNull("пустой список — правило не добавляется", SingBoxConfigBuilder.build(profile(), adBlockDomains = emptyList()).getJSONObject("route").opt("rule_set"))
    }

    // ----- Экран блокировки и туннель: статус по фактам, а не по переключателю -----

    @Test fun statusNeverClaimsWorkingWithoutTheRule() {
        // 1. включено + туннель подключён + правило в конфиге → работает
        assertEquals(AdBlockStatus.ACTIVE, AdBlockStatus.of(true, true, true, connected = true, activeInConfig = true))
        // 2. включено, туннель выключен → не действует
        assertEquals(AdBlockStatus.NOT_CONNECTED, AdBlockStatus.of(true, true, true, connected = false, activeInConfig = false))
        assertEquals(AdBlockStatus.NOT_CONNECTED, AdBlockStatus.of(true, true, true, connected = false, activeInConfig = true))
        // 3. переключили при подключённом туннеле, переподключение ещё не прошло → правил нет
        assertEquals(AdBlockStatus.PENDING, AdBlockStatus.of(true, true, true, connected = true, activeInConfig = false))
        // 6. ядро не sing-box / сборка без движка
        assertEquals(AdBlockStatus.UNSUPPORTED_ENGINE, AdBlockStatus.of(true, true, false, connected = true, activeInConfig = true))
        assertEquals(AdBlockStatus.UNSUPPORTED_BUILD, AdBlockStatus.of(true, false, true, connected = true, activeInConfig = true))
        // 7. выключенный туннель не выключает переключатель; выключенный переключатель — OFF при любом туннеле
        assertEquals(AdBlockStatus.OFF, AdBlockStatus.of(false, true, false, connected = false, activeInConfig = false))
        assertEquals(AdBlockStatus.OFF, AdBlockStatus.of(false, true, true, connected = true, activeInConfig = true))
    }

    @Test fun bridgesCarryTheRulesLikeSingBox() {
        // Мосты (SocksBridgeCore) собирают туннель тем же sing-box — правило попадает в конфиг, значит
        // и экран обязан говорить «поддерживается». Раньше эти ядра считались «не sing-box», и при
        // включённой блокировке экран писал «Недоступно с этим ядром», хотя правила работали.
        val bridges = listOf(Protocol.WDTT, Protocol.OLCRTC, Protocol.OPENFLUX, Protocol.BYEDPI,
            Protocol.TRUSTTUNNEL, Protocol.SLIPSTREAM)
        bridges.forEach { assertTrue("$it — мост над sing-box", AdGuardDnsFilter.engineSupports(it)) }
        // И правило действительно оказывается в конфиге моста, а не только в статусе.
        val bridge = SingBoxConfigBuilder.buildXrayBridge(1080, adBlockDomains = listOf("ads.example.com"))
        assertNotNull("rule_set в конфиге моста", bridge.getJSONObject("route").optJSONArray("rule_set"))
    }

    @Test fun enginesThatCannotCarryTheRules() {
        listOf(Protocol.VLESS, Protocol.WIREGUARD).forEach { assertTrue("$it — sing-box", AdGuardDnsFilter.engineSupports(it)) }
        // Мосты над sing-box (клиент → SOCKS5 → sing-box): правило реально попадает в конфиг моста —
        // аудит 0.8.7, до этого они ошибочно считались «недоступными» (см. AdBlockBridgeEnginesTest).
        listOf(Protocol.WDTT, Protocol.OLCRTC, Protocol.OPENFLUX, Protocol.BYEDPI, Protocol.TRUSTTUNNEL, Protocol.SLIPSTREAM)
            .forEach { assertTrue("$it — мост над sing-box", AdGuardDnsFilter.engineSupports(it)) }
        // Идут мимо sing-box: amneziawg-go (AmneziaWG) и PPP (SSTP/L2TP/PPTP) — правила вставить некуда.
        listOf(Protocol.AMNEZIAWG, Protocol.SSTP, Protocol.L2TP, Protocol.PPTP)
            .forEach { assertFalse("$it не sing-box", AdGuardDnsFilter.engineSupports(it)) }
        assertTrue("сервер не выбран — переключатель не прячем", AdGuardDnsFilter.engineSupports(null))
    }

    private fun profile() = ru.gidravpn.hydra.data.model.ServerProfile(
        name = "test", protocolId = "vless", address = "203.0.113.10", port = 443,
        uuidOrPassword = "b831381d-6324-4d53-ad4f-8cda48b30811", security = "tls", sni = "example.com",
    )
}
