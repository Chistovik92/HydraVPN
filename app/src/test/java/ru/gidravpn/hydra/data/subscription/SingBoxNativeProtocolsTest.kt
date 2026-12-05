package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * 0.8.6: AnyTLS, SSH, Snell — протоколы из самого sing-box 1.14.7 (без новых движков).
 * Ссылка → профиль → конфиг sing-box и обратно в ссылку.
 */
class SingBoxNativeProtocolsTest {

    private fun outbound(p: ServerProfile): JSONObject {
        val cfg = SingBoxConfigBuilder.build(p)
        return (0 until cfg.getJSONArray("outbounds").length()).map { cfg.getJSONArray("outbounds").getJSONObject(it) }
            .single { it.optString("tag") == "proxy" }
    }

    // ----- AnyTLS -----

    @Test fun anytlsLinkToConfig() {
        val p = LinkParser.parseLine("anytls://p%40ss@203.0.113.10:8443?sni=a.example&insecure=1#Node")!!
        assertEquals("anytls", p.protocolId)
        assertEquals("p@ss", p.uuidOrPassword)
        assertEquals(8443, p.port)
        assertEquals("a.example", p.sni)
        assertEquals("Node", p.name)
        val o = outbound(p)
        assertEquals("anytls", o.getString("type"))
        assertEquals("p@ss", o.getString("password"))
        val tls = o.getJSONObject("tls")
        assertTrue(tls.getBoolean("enabled"))
        assertEquals("a.example", tls.getString("server_name"))
        assertTrue(tls.getBoolean("insecure"))
        assertFalse("anytls не mKCP/не транспорт", o.has("transport"))
    }

    @Test fun anytlsRoundTrip() {
        val link = "anytls://pw@203.0.113.10:443?sni=a.example#T"
        assertEquals(link, LinkBuilder.toLink(LinkParser.parseLine(link)!!))
    }

    // ----- Snell -----

    @Test fun snellLinkToConfig() {
        val p = LinkParser.parseLine("snell://203.0.113.10:443?psk=secret&version=6#S")!!
        assertEquals("snell", p.protocolId)
        assertEquals("secret", p.uuidOrPassword)
        val o = outbound(p)
        assertEquals("snell", o.getString("type"))
        assertEquals("secret", o.getString("psk"))
        assertEquals(6, o.getInt("version"))
        assertFalse("snell без TLS-блока", o.has("tls"))
    }

    @Test fun snellVersionDefaultsTo4() {
        val p = LinkParser.parseLine("snell://203.0.113.10:443?psk=secret#S")!!
        assertEquals(4, outbound(p).getInt("version"))
    }

    // ----- SSH -----

    @Test fun sshPasswordLinkToConfig() {
        val p = LinkParser.parseLine("ssh://root:s3cret@203.0.113.10#Box")!!
        assertEquals("ssh", p.protocolId)
        assertEquals(22, p.port)
        val o = outbound(p)
        assertEquals("ssh", o.getString("type"))
        assertEquals("root", o.getString("user"))
        assertEquals("s3cret", o.getString("password"))
        assertFalse(o.has("private_key"))
    }

    @Test fun sshKeyLinkToConfig() {
        val p = LinkParser.parseLine("ssh://root@203.0.113.10:2222?private_key=KEYBODY&host_key=SHA256:abc#Box")!!
        val o = outbound(p)
        assertEquals(2222, o.getInt("server_port"))
        assertEquals("KEYBODY", o.getString("private_key"))
        assertFalse(o.has("password"))
        assertEquals(listOf("SHA256:abc"), o.getJSONArray("host_key").strings())
    }

    @Test fun sshRoundTripKeepsAuthKind() {
        for (link in listOf("ssh://root:s3cret@203.0.113.10:22#Box", "ssh://root@203.0.113.10:2222?private_key=KEYBODY#Box")) {
            val built = LinkBuilder.toLink(LinkParser.parseLine(link)!!)
            assertEquals(link, built)
        }
    }

    @Test fun sshRoundTripHostKey() {
        // «:» в значении параметра уходит как %3A — это корректная URL-кодировка, парсер читает её обратно
        val link = "ssh://root@203.0.113.10:22?private_key=KEYBODY&host_key=SHA256:abc#Box"
        val built = LinkBuilder.toLink(LinkParser.parseLine(link)!!)!!
        assertTrue(built, built.startsWith("ssh://root@203.0.113.10:22?private_key=KEYBODY&host_key=SHA256%3Aabc#"))
        assertEquals(link.substringAfter("host_key="), java.net.URLDecoder.decode(built.substringAfter("host_key="), "UTF-8"))
    }

    // ----- остальное, что обязано знать новый протокол -----

    @Test fun supportedAsSingBoxNodes() {
        for (id in listOf("anytls", "snell", "ssh")) {
            val p = ServerProfile(name = "n", protocolId = id, address = "203.0.113.10", port = 443, uuidOrPassword = "x")
            assertEquals(id, SingBoxConfigBuilder.nodeOutbound(p, "node-$id")!!.getString("type"))
            // Xray их не умеет — конфиг Xray для них не строится
            assertFalse(ru.gidravpn.hydra.data.subscription.XrayConfigBuilder.XRAY_PROTOCOLS.contains(p.protocol))
            // ручная форма есть
            assertTrue(ManualLinkSupport.hasForm(id))
        }
    }

    @Test fun unknownSchemeStillNull() {
        assertNull(LinkParser.parseLine("hinvalid://a@203.0.113.10:443"))
        // mieru:// без логина — допустимый профиль (сервер без авторизации), а не «неизвестная схема»
        assertTrue(HiddifyLinks.parse("mieru://203.0.113.10:443") != null)
        assertNull(HiddifyLinks.parse("hinvalid://a@203.0.113.10:443"))
    }
}

private fun org.json.JSONArray.strings() = (0 until length()).map { getString(it) }

/** Ручная форма (ManualLink) лежит в другом пакете — тонкая обёртка, чтобы тест читался без импорта с alias. */
private object ManualLinkSupport {
    fun hasForm(id: String) = ru.gidravpn.hydra.data.manual.ManualLink.fields(id).isNotEmpty()
}
