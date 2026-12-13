package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.HiddifyLinks
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 0.8.6: блок `tls.ech` и outbound Naive в конфиге sing-box (ПК). */
class EchNaiveConfigTest {
    private val u1 = "b831381d-6324-4d53-ad4f-8cda48b30811"
    private val pbk = "O2onvM62pC1io6jQKm8Nc2UyFXcd4kOmOsBIoYtZ2ik"

    /** Конфиг ECH: в ссылке `+` заменён на `%2B` (в query `+` означал бы пробел). */
    private val echValue = "AEX+DQBBpAAgABCByztlAS6oU4H3H9fT9CjL9mJ3EabJ1Zg3aGV5UqGUGyeQBRBLSI4wAEAAEAAQATE2V4YW1wbGUuY29tAAA="
    private val echParam = echValue.replace("+", "%2B")

    /** outbound `proxy` полного конфига sing-box. */
    private fun outbound(link: String): JSONObject {
        val root = SingBoxConfigBuilder.build(LinkParser.parseLine(link)!!, socksPort = 1080)
        val outbounds = root.getJSONArray("outbounds")
        return (0 until outbounds.length()).map { outbounds.getJSONObject(it) }.first { it.optString("tag") == "proxy" }
    }

    private fun assertJson(expected: String, actual: JSONObject) =
        assertTrue(JSONObject(expected).similar(actual), "expected=$expected actual=$actual")

    @Test fun echBlockWritten() {
        val tls = outbound("vless://$u1@127.0.0.1:443?security=tls&sni=example.com&ech=$echParam&ech_query=ech.example.com").getJSONObject("tls")
        assertJson("""{"enabled":true,"config":["$echValue"],"query_server_name":"ech.example.com"}""", tls.getJSONObject("ech"))
        assertFalse(tls.has("reality"))

        // без имени для запроса — только конфиг
        val trojan = outbound("trojan://pw@127.0.0.1:443?ech=$echParam").getJSONObject("tls")
        assertJson("""{"enabled":true,"config":["$echValue"]}""", trojan.getJSONObject("ech"))
        // QUIC-протоколы — тот же блок
        assertTrue(outbound("hysteria2://pw@127.0.0.1:443?ech=$echParam").getJSONObject("tls").has("ech"))
    }

    @Test fun echDroppedWhenRealityPresent() {
        val tls = outbound("vless://$u1@127.0.0.1:443?security=reality&pbk=$pbk&sid=ab&ech=$echParam").getJSONObject("tls")
        assertTrue(tls.has("reality"))
        assertFalse(tls.has("ech"), "ECH вместе с REALITY ядро отвергает")
        // без ECH в профиле блока нет
        assertFalse(outbound("vless://$u1@127.0.0.1:443?security=tls").getJSONObject("tls").has("ech"))
    }

    @Test fun naiveOutboundShape() {
        assertEquals(Protocol.NAIVE, LinkParser.parseLine("https://user:pass@203.0.113.1:443/#n")!!.protocol)
        assertJson("""{"type":"naive","tag":"proxy","server":"203.0.113.1","server_port":443,"username":"user","password":"pass",
            "tls":{"enabled":true,"server_name":"front.example.com","insecure":true},"quic":true}""",
            outbound("https://user:pass@203.0.113.1:443/?quic=1&sni=front.example.com&insecure=1#n"))

        // без QUIC и insecure поля опущены; SNI пуст — имя сервера
        val plain = ServerProfile(name = "n", protocolId = "naive", address = "203.0.113.1", port = 8443, uuidOrPassword = "p",
            extra = """{"username":"u"}""")
        assertJson("""{"type":"naive","server":"203.0.113.1","server_port":8443,"username":"u","password":"p",
            "tls":{"enabled":true,"server_name":"203.0.113.1"}}""", HiddifyLinks.outbound(plain)!!)
        // без пароля или адреса outbound не собрать
        assertNull(HiddifyLinks.outbound(plain.copy(uuidOrPassword = "")))
        assertNull(HiddifyLinks.outbound(plain.copy(address = "")))
        // Naive — только форк: в наборе FORK_ONLY (форма на Classic его скрывает)
        assertTrue(Protocol.NAIVE in HiddifyLinks.FORK_ONLY)
        assertTrue(DesktopConfig.isSupported(plain))
    }
}
