package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Разбор и сборка ссылок Slipstream. Те же векторы — в `SlipstreamLinkTests` Swift (HydraKit):
 * `SlipstreamLink` на Android/ПК и на iOS обязан давать одинаковый профиль по одной ссылке.
 */
class SlipstreamLinkTest {

    private fun extra(p: ServerProfile) = JSONObject(p.extra)

    @Test
    fun minimalLinkHasDefaults() {
        val p = SlipstreamLink.parse("  slipstream://tunnel.example.com@192.0.2.53  ")!!
        assertEquals("Slipstream tunnel.example.com", p.name)
        assertEquals("slipstream", p.protocolId)
        assertEquals("192.0.2.53", p.address)
        assertEquals(53, p.port)
        assertEquals("tunnel.example.com", p.uuidOrPassword)
        assertEquals("slipstream", p.transport)
        assertEquals(0, extra(p).length())
        assertEquals(listOf("192.0.2.53" to 53), SlipstreamLink.resolvers(p))
        assertEquals("dcubic", SlipstreamLink.congestion(p))
        assertEquals(400, SlipstreamLink.keepAliveMs(p))
        assertNull(SlipstreamLink.socksPort(p))
        assertEquals("slipstream://tunnel.example.com@192.0.2.53#Slipstream%20tunnel.example.com", SlipstreamLink.build(p))
        assertEquals(p, SlipstreamLink.parse(SlipstreamLink.build(p)!!))
    }

    @Test
    fun fullLink() {
        val p = SlipstreamLink.parse("SLIPSTREAM://Tunnel.Example.Com.@1.1.1.1:5353?ka=0&r=[2001:db8::1]:53&cc=bbr&r=8.8.8.8:53&socks=1080#My%20Node")!!
        assertEquals("My Node", p.name)
        assertEquals("tunnel.example.com", p.uuidOrPassword)
        assertEquals("1.1.1.1", p.address)
        assertEquals(5353, p.port)
        val e = extra(p)
        assertEquals(listOf("[2001:db8::1]:53", "8.8.8.8:53"), (0 until e.getJSONArray("resolvers").length()).map { e.getJSONArray("resolvers").getString(it) })
        assertEquals("bbr", e.getString("cc"))
        assertEquals(0, e.getInt("ka"))
        assertEquals(1080, e.getInt("socks"))
        assertEquals("slipstream://tunnel.example.com@1.1.1.1:5353?r=%5B2001%3Adb8%3A%3A1%5D%3A53&r=8.8.8.8%3A53&cc=bbr&ka=0&socks=1080#My%20Node", SlipstreamLink.build(p))
        assertEquals(p, SlipstreamLink.parse(SlipstreamLink.build(p)!!))
    }

    @Test
    fun firstValueWinsForSingleParameters() {
        val p = SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?ka=1000&ka=2000&cc=dcubic&cc=bbr")!!
        assertEquals(1000, extra(p).getInt("ka"))
        assertFalse(extra(p).has("cc"))
    }

    @Test
    fun brokenLinksAreRejected() {
        val bad = listOf(
            "", "slipstream://", "slipstream://tunnel.example.com@", "slipstream://tunnel.example.com@:53",
            "slipstream://nodot@1.1.1.1", "slipstream://a@1.1.1.1",
            "slipstream://tunnel.example.com@1.1.1.1?cc=reno", "slipstream://tunnel.example.com@1.1.1.1?ka=50",
            "slipstream://tunnel.example.com@1.1.1.1?ka=abc", "slipstream://tunnel.example.com@1.1.1.1?socks=0",
            "slipstream://tunnel.example.com@1.1.1.1?r=bad%2Fhost", "slipstream://tunnel.example.com@1.1.1.1:53?r=1.1.1.1",
            "slipstream://tunnel.example.com@1.1.1.1?r=[2001:db8::1]x:53",
        )
        for (l in bad) assertNull(SlipstreamLink.parse(l), "должна быть отброшена: $l")
        assertNull(SlipstreamLink.parse("wdtt://1.1.1.1:1:2:3:pass"))
    }

    @Test
    fun resolverForms() {
        assertEquals("8.8.8.8" to null, SlipstreamLink.splitResolver(" 8.8.8.8 "))
        assertEquals("8.8.8.8" to 5353, SlipstreamLink.splitResolver("8.8.8.8:5353"))
        assertEquals("2001:db8::1" to 53, SlipstreamLink.splitResolver("[2001:db8::1]:53"))
        assertEquals("2001:db8::1" to null, SlipstreamLink.splitResolver("2001:db8::1"))
        assertNull(SlipstreamLink.splitResolver("[2001:db8::1]"), "скобки без порта — битая строка")
        assertNull(SlipstreamLink.splitResolver(""))
        assertNull(SlipstreamLink.splitResolver("8.8.8.8:0"))
        assertNull(SlipstreamLink.splitResolver("8.8.8.8:abc"))
        assertNull(SlipstreamLink.splitResolver("[::1]x:53"))
        assertNull(SlipstreamLink.splitResolver("[::1"))
        assertEquals("[2001:db8::1]:53", SlipstreamLink.resolverArg("2001:db8::1", 53))
        assertEquals("1.1.1.1:53", SlipstreamLink.resolverArg("[1.1.1.1]", 0))
    }

    @Test
    fun buildRejectsIncompleteProfiles() {
        val base = SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1")!!
        assertNull(SlipstreamLink.build(base.copy(uuidOrPassword = "")))
        assertNull(SlipstreamLink.build(base.copy(address = "")))
        assertNull(SlipstreamLink.build(base.copy(extra = """{"resolvers":["1.1.1.1:53"]}""")))
        assertNull(SlipstreamLink.build(base.copy(extra = """{"resolvers":["bad host"]}""")))
        assertEquals("slipstream://tunnel.example.com@[2001:db8::1]#Slipstream%20tunnel.example.com", SlipstreamLink.build(base.copy(address = "2001:db8::1")))
    }

    @Test
    fun unicodeNameSurvivesRoundTrip() {
        val base = SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1")!!
        val p = base.copy(name = "Мой узел")
        val link = SlipstreamLink.build(p)!!
        assertTrue(link.endsWith("#%D0%9C%D0%BE%D0%B9%20%D1%83%D0%B7%D0%B5%D0%BB"), link)
        assertEquals(p, SlipstreamLink.parse(link))
    }
}
