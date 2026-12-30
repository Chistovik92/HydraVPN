package ru.gidravpn.hydra.vpn.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/** Xray-core 26.12.22: Android-генератор outbound с плоским settings (без vnext/servers). */
class XrayFlatOutboundNativeTest {

    private fun profile(protocol: Protocol, flow: String = "xtls-rprx-vision") = ServerProfile(
        name = "test",
        protocolId = protocol.id,
        address = "203.0.113.7",
        port = 443,
        uuidOrPassword = "aa986b6f-c210-4a31-83e4-3e039c25333c",
        flow = flow,
    )

    @Test fun androidGeneratorAllProtocols() {
        val cases = listOf(
            Protocol.VLESS to mapOf("id" to "aa986b6f-c210-4a31-83e4-3e039c25333c", "encryption" to "none", "flow" to "xtls-rprx-vision"),
            Protocol.VMESS to mapOf("id" to "aa986b6f-c210-4a31-83e4-3e039c25333c", "security" to "auto"),
            Protocol.TROJAN to mapOf("password" to "aa986b6f-c210-4a31-83e4-3e039c25333c"),
            Protocol.SHADOWSOCKS to mapOf("method" to "aes-256-gcm", "password" to "aa986b6f-c210-4a31-83e4-3e039c25333c"),
        )
        for ((protocol, fields) in cases) {
            val json = JSONObject(XrayConfigBuilder.build(profile(protocol)))
            val outbound = json.getJSONArray("outbounds").getJSONObject(0)
            assertEquals(
                when (protocol) {
                    Protocol.SHADOWSOCKS -> "shadowsocks"
                    else -> protocol.id
                },
                outbound.getString("protocol"),
            )
            val settings = outbound.getJSONObject("settings")
            assertFalse("Xray 26.12.22 не принимает settings.vnext", settings.has("vnext"))
            assertFalse("Xray 26.12.22 не принимает settings.servers", settings.has("servers"))
            assertEquals("203.0.113.7", settings.getString("address"))
            assertEquals(443, settings.getInt("port"))
            for ((key, expected) in fields) assertEquals(expected, settings.getString(key))
        }
    }

    @Test fun vlessWithoutFlowOmitsFlow() {
        val json = JSONObject(XrayConfigBuilder.build(profile(Protocol.VLESS, flow = "")))
        val settings = json.getJSONArray("outbounds").getJSONObject(0).getJSONObject("settings")
        assertFalse(settings.has("flow"))
        assertEquals("none", settings.getString("encryption"))
        assertTrue(settings.has("id"))
    }
}
