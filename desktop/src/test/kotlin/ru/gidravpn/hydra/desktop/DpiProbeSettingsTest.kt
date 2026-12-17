package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.data.dpi.CustomSiteList
import ru.gidravpn.hydra.data.dpi.DpiArgs
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.dpi.DpiProbeSettings
import ru.gidravpn.hydra.data.dpi.DpiScanLevel
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.routing.RouteConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DpiProbeSettingsTest {
    @Test fun `settings survive a json round trip`() {
        val ps = DpiProbeSettings(
            delaySec = 3, requests = 3, parallel = 8, timeoutSec = 6, groups = setOf("discord", "mine"),
            custom = listOf(CustomSiteList("mine", listOf("a.example", "b.example"))),
            customStrategiesOn = true, customStrategies = "-o1 -a1\n# comment\n-d1 -a1\n-o1 -a1",
        )
        val cfg = RouteConfig(dpi = DpiSettings(enabled = true, fakeSni = "ya.ru", probe = ps))
        val back = RouteConfig.fromJson(cfg.toJson()).dpi
        assertEquals("ya.ru", back.fakeSni)
        assertEquals(ps, back.probe)
        assertEquals(listOf("-o1 -a1", "-d1 -a1"), back.probe.strategyLines())
    }

    @Test fun `old config without probe keeps the defaults`() {
        val back = RouteConfig.fromJson("""{"dpi":{"enabled":true,"strategy":"-o 2","port":10880}}""").dpi
        assertEquals(DpiProbeSettings(), back.probe)
        assertEquals(DpiStrategies.FAKE_SNI, back.fakeSni)
    }

    @Test fun `values are clamped to sane ranges`() {
        val back = RouteConfig.fromJson("""{"dpi":{"probe":{"delay":999,"requests":0,"parallel":-4,"timeout":0}}}""").dpi.probe
        assertEquals(30, back.delaySec); assertEquals(1, back.requests); assertEquals(1, back.parallel); assertEquals(1, back.timeoutSec)
    }

    @Test fun `selected sites follow the built-in order then custom lists`() {
        val ps = DpiProbeSettings(groups = setOf("youtube", "cloudflare", "mine", "gone"), custom = listOf(CustomSiteList("mine", listOf("x.y"))))
        assertEquals(listOf("cloudflare", "youtube", "mine"), ps.selectedSites().keys.toList())
        assertTrue(DpiStrategies.SITES.keys.containsAll(DpiStrategies.GROUP_ORDER))
    }

    @Test fun `fake sni is substituted into strategies`() {
        assertTrue("ya.ru" in DpiArgs.build("-n {sni} -Qr", 1080, sni = "ya.ru"))
        assertTrue(DpiStrategies.FAKE_SNI in DpiArgs.build("-n {sni} -Qr", 1080))
        assertTrue(DpiStrategies.FAKE_SNI in DpiArgs.build("-n {sni} -Qr", 1080, sni = "  "))
    }

    // ---- 0.8.6: уровни скана blockcheck2 (blockcheck.sh:2043-2053, 1322, 1752-1754) и проверки по протоколам

    @Test fun `scan level chooses the strategy list like blockcheck2`() {
        // quick — первые DpiProbe.QUICK готовых; standard — все готовые; force — все стратегии со сканом.
        for (e in DpiEngine.entries) {
            assertEquals(DpiStrategies.presets(e).take(DpiProbe.QUICK), DpiStrategies.list(e, DpiScanLevel.QUICK))
            assertEquals(DpiStrategies.presets(e), DpiStrategies.list(e, DpiScanLevel.STANDARD))
            assertEquals(DpiStrategies.full(e), DpiStrategies.list(e, DpiScanLevel.FORCE))
            assertTrue(DpiStrategies.list(e, DpiScanLevel.FORCE).containsAll(DpiStrategies.list(e, DpiScanLevel.STANDARD)))
            assertTrue(DpiStrategies.list(e, DpiScanLevel.STANDARD).containsAll(DpiStrategies.list(e, DpiScanLevel.QUICK)))
        }
        assertEquals(DpiScanLevel.QUICK, DpiScanLevel.fromId(null))
        assertEquals(DpiScanLevel.QUICK, DpiScanLevel.fromId("quick"))
        assertEquals(DpiScanLevel.QUICK, DpiScanLevel.fromId("nope"))
        assertEquals(DpiScanLevel.STANDARD, DpiScanLevel.fromId("STANDARD"))
        assertEquals(DpiScanLevel.FORCE, DpiScanLevel.fromId("force"))
        assertEquals(DpiScanLevel.FORCE, DpiScanLevel.fromId("full"))
    }

    @Test fun `scan level, protocol and clean host survive json and old settings keep their meaning`() {
        val ps = DpiProbeSettings(scan = DpiScanLevel.STANDARD, protocol = DpiProbe.Protocol.TLS12, cleanHost = "example.org")
        val back = RouteConfig.fromJson(RouteConfig(dpi = DpiSettings(probe = ps)).toJson()).dpi.probe
        assertEquals(ps, back)
        assertEquals(listOf("standard", "tls12", "example.org"), listOf(back.scan.id, back.protocol.id, back.cleanHost))
        // До 0.8.6 полей не было: быстро, обычный HTTPS, iana.org (UNBLOCKED_DOM, blockcheck.sh:50).
        assertEquals(DpiProbeSettings(), RouteConfig.fromJson("""{"dpi":{"probe":{"delay":2}}}""").dpi.probe.let { it.copy(delaySec = 1) })
        assertEquals(DpiScanLevel.QUICK, DpiProbeSettings.fromJson(org.json.JSONObject("""{"full":false}""")).scan)
        assertEquals(DpiScanLevel.QUICK, DpiProbeSettings.fromJson(org.json.JSONObject("""{"scan":"garbage","full":true}""")).scan)
        // Прежний переключатель «Тщательно» (все стратегии) — принудительный уровень.
        assertEquals(DpiScanLevel.FORCE, DpiProbeSettings.fromJson(org.json.JSONObject("""{"full":true}""")).scan)
        assertEquals(DpiScanLevel.FORCE, DpiProbeSettings.fromJson(org.json.JSONObject("""{"full":"full"}""")).scan)
        assertEquals(DpiProbe.Protocol.AUTO, DpiProbe.Protocol.fromId(null))
        assertEquals(DpiProbe.Protocol.AUTO, DpiProbe.Protocol.fromId("quic"))
        assertEquals(listOf("auto", "tls12", "tls13", "http3"), DpiProbe.Protocol.entries.map { it.id })
    }

    @Test fun `clean host is a bare name or address`() {
        assertEquals("example.org", DpiProbeSettings.normalizeCleanHost(" https://example.org/path "))
        assertEquals("example.org:8443", DpiProbeSettings.normalizeCleanHost("http://example.org:8443/"))
        assertEquals("iana.org", DpiProbeSettings.normalizeCleanHost("iana.org"))
        assertEquals(DpiProbe.CLEAN_HOST, DpiProbeSettings.normalizeCleanHost(" a b "))
        assertEquals(DpiProbe.CLEAN_HOST, DpiProbeSettings.normalizeCleanHost(""))
        assertEquals(DpiProbeSettings(cleanHost = "x.y"), DpiProbeSettings.fromJson(org.json.JSONObject("""{"clean_host":"https://x.y/"}""")).copy(cleanHost = "x.y"))
    }

    @Test fun `protocols the client cannot force are reported as unavailable, never faked`() {
        // HTTP/3: в HTTP-стеке Hydra нет клиента QUIC — «installed curl version does not support http3 QUIC. tests disabled» (2016).
        assertTrue(DpiProbe.Protocol.HTTP3 in DpiProbe.unavailable)
        assertEquals(DpiProbe.Protocol.entries.filter { !DpiProbe.supports(it) }.toSet(), DpiProbe.unavailable)
        assertTrue(DpiProbe.supports(DpiProbe.Protocol.AUTO))
    }
}
