package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.manual.ManualLink
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 0.8.6: ECH в ссылках TLS-протоколов (параметр `ech=`) и Naive (`naive+https://`, `https://user:pass@host:port/`).
 * Ссылка → профиль → outbound → ссылка → профиль.
 */
class EchNaiveLinksTest {
    /** Конфиг ECH в том виде, в каком он кодируется в ссылке (`+` → `%2B`: в query `+` означал бы пробел). */
    private val ECH = "AEX%2BDQBBpAAgABCByztlAS6oU4H3H9fT9CjL9mJ3EabJ1Zg3aGV5UqGUGyeQBRBLSI4wAEAAEAAQATE2V4YW1wbGUuY29tAAA%3D"
    private val ECH_VALUE = "AEX+DQBBpAAgABCByztlAS6oU4H3H9fT9CjL9mJ3EabJ1Zg3aGV5UqGUGyeQBRBLSI4wAEAAEAAQATE2V4YW1wbGUuY29tAAA="
    private val u1 = "b831381d-6324-4d53-ad4f-8cda48b30811"

    private fun extra(p: ServerProfile) = JSONObject(p.extra)

    @Test fun echParsedFromLinks() {
        val v = LinkParser.parseLine("vless://$u1@127.0.0.1:443?security=tls&sni=example.com&ech=$ECH&echq=cloudflare-ech.com#n")!!
        assertEquals(ECH_VALUE, extra(v).getString("ech"))
        assertEquals("cloudflare-ech.com", extra(v).getString("ech_query"))
        val t = LinkParser.parseLine("trojan://pw@127.0.0.1:443?ech=$ECH&ech_query=api.example.com#n")!!
        assertEquals(ECH_VALUE, extra(t).getString("ech"))
        assertEquals("api.example.com", extra(t).getString("ech_query"))
        val h = LinkParser.parseLine("hysteria2://pw@127.0.0.1:443?ech=$ECH#n")!!
        assertEquals(ECH_VALUE, extra(h).getString("ech"))
        assertFalse(extra(h).has("ech_query"))
    }

    @Test fun echRoundTrip() {
        for ((id, link) in listOf(
            "vless" to "vless://$u1@127.0.0.1:443?security=tls&sni=example.com",
            "trojan" to "trojan://pw@127.0.0.1:443",
            "hysteria2" to "hysteria2://pw@127.0.0.1:443",
            "tuic" to "tuic://$u1:pw@127.0.0.1:443",
            "anytls" to "anytls://pw@127.0.0.1:443",
        )) {
            val sep = if ("?" in link) "&" else "?"
            val p = LinkParser.parseLine("$link${sep}ech=$ECH&ech_query=ech.example.com#n")!!
            assertEquals(id, p.protocolId)
            val out = LinkBuilder.toLink(p)!!
            assertTrue("ech=" in out && "ech_query=ech.example.com" in out, "нет ech в ссылке: $out")
            val back = LinkParser.parseLine(out)!!
            assertEquals(ECH_VALUE, extra(back).getString("ech"), id)
            assertEquals("ech.example.com", extra(back).getString("ech_query"), id)
            assertEquals(SingBoxConfigBuilder.nodeOutbound(p, "proxy").toString(), SingBoxConfigBuilder.nodeOutbound(back, "proxy").toString())
            // hydra://node1/ несёт extra целиком
            val node = HydraNodeLink.build(p)!!
            assertEquals(ECH_VALUE, extra(HydraNodeLink.parse(node)!!).getString("ech"), id)
        }
    }

    @Test fun naiveLinks() {
        for (link in listOf("naive+https://user:pass@203.0.113.1:443/#n", "https://user:pass@203.0.113.1:443/#n",
            "https://user:pass@203.0.113.1:443/?padding=/a/b#n", "naive+https://user:p%40ss@203.0.113.1#n")) {
            val p = LinkParser.parseLine(link)!!
            assertEquals(Protocol.NAIVE, p.protocol, link)
            assertEquals("user", extra(p).getString("username"), link)
            assertEquals(if ('%' in link) "p@ss" else "pass", p.uuidOrPassword, link)
            assertEquals(443, p.port, link)
        }
        // без логина и пароля `https://` — не ссылка на сервер
        assertNull(LinkParser.parseLine("https://example.com/"))
        assertNull(LinkParser.parseLine("https://user@203.0.113.1:443/"))
        val q = LinkParser.parseLine("https://u:p@203.0.113.1:8443/?quic=1&sni=front.example.com&insecure=1#q")!!
        assertEquals(8443, q.port)
        assertEquals("front.example.com", q.sni)
        assertTrue(extra(q).getBoolean("quic"))
        assertTrue(extra(q).getBoolean("insecure"))
        // обмен: обычная ссылка Naive, обратно разбирается тем же парсером
        assertEquals("https://u:p@203.0.113.1:8443/?sni=front.example.com&insecure=1&quic=1#q", LinkBuilder.toLink(q))
        val back = LinkParser.parseLine(LinkBuilder.toLink(q)!!)!!
        assertEquals(HiddifyLinks.outbound(q).toString(), HiddifyLinks.outbound(back).toString())
    }

    @Test fun naiveIsForkOnlyAndNotChainable() {
        assertTrue(Protocol.NAIVE in HiddifyLinks.FORK_ONLY)
        assertFalse(Protocol.NAIVE in HiddifyLinks.HYDRA_ONLY)
        assertEquals("NAI", Protocol.NAIVE.shortCode)
        assertEquals("naive", Protocol.NAIVE.id)
        // ручная форма → ссылка → профиль
        val link = ManualLink.build("naive", "N", mapOf("address" to "203.0.113.1", "port" to "443", "username" to "user", "password" to "p", "quic" to "yes"))!!
        val mp = LinkParser.parseLine(link)!!
        assertEquals("user", extra(mp).getString("username"))
        assertEquals("p", mp.uuidOrPassword)
        assertTrue(extra(mp).getBoolean("quic"))
        assertEquals(Protocol.NAIVE, mp.protocol)
    }
}
