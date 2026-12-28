package ru.gidravpn.hydra.vpn

import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.routing.RouteTarget

class HotspotRuntimeTest {
    private val valid = HotspotSettings(enabled = true, port = 12080, password = "secret")

    @Test fun disabledHotspotNeedsNoListener() {
        assertNull(HotspotRuntime.validate(HotspotSettings()))
    }

    @Test fun enabledInvalidSettingsFailInsteadOfBeingIgnored() {
        listOf(
            valid.copy(port = 80),
            valid.copy(username = "  "),
            valid.copy(password = "12345"),
        ).forEach {
            assertTrue(runCatching { HotspotRuntime.validate(it) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun hotspotCannotCaptureSidecarPorts() {
        HotspotRuntime.RESERVED_PORTS.forEach { port ->
            val error = runCatching { HotspotRuntime.validate(valid.copy(port = port)) }.exceptionOrNull()
            assertTrue("port $port", error is IllegalArgumentException)
        }
    }

    @Test fun probePortNeverCollidesWithRuntimeListeners() {
        // 0.8.5: мастер подбора раньше слушал 10881 — там же, где SOCKS5 TG WS.
        assertEquals(10883, DpiSettings.PROBE_PORT)
        assertFalse(DpiSettings.PROBE_PORT == RouteTarget.TGWS_PORT)
        assertFalse(DpiSettings.PROBE_PORT == RouteTarget.TGWS_MT_PORT)
        assertFalse(DpiSettings.PROBE_PORT == DpiSettings.DEFAULT_PORT)
        assertFalse(DpiSettings.PROBE_PORT == DpiSettings.DEFAULT_PORT + 2)
        assertTrue(HotspotRuntime.RESERVED_PORTS.contains(DpiSettings.PROBE_PORT))
    }

    @Test fun occupiedWildcardPortFailsBeforeVpnStarts() {
        ServerSocket().use { occupied ->
            occupied.reuseAddress = false
            occupied.bind(InetSocketAddress("0.0.0.0", 0), 1)
            val error = runCatching {
                HotspotRuntime.preflight(valid.copy(port = occupied.localPort))
            }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertTrue(error?.message?.contains(occupied.localPort.toString()) == true)
        }
    }

    @Test fun availablePortPassesAndIsReleased() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(valid.copy(port = port), HotspotRuntime.preflight(valid.copy(port = port)))
        ServerSocket().use { it.bind(InetSocketAddress("0.0.0.0", port), 1) }
    }

    @Test fun occupiedLoopbackAlsoBlocksWildcardPreflight() {
        val occupied = ServerSocket()
        occupied.reuseAddress = false
        occupied.bind(InetSocketAddress("127.0.0.1", 0), 1)
        try {
            val error = runCatching {
                HotspotRuntime.preflight(valid.copy(port = occupied.localPort))
            }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
        } finally {
            occupied.close()
        }
    }

    @Test fun proxyUrlPercentEncodesCredentialDelimiters() {
        val settings = valid.copy(username = "user@example.com", password = "p@ss: /?#[]%")
        assertEquals(
            "socks5://user%40example.com:p%40ss%3A%20%2F%3F%23%5B%5D%25@192.0.2.10:12080",
            HotspotRuntime.proxyUrl(settings, "192.0.2.10"),
        )
    }

    @Test fun proxyUrlPercentEncodesUtf8Credentials() {
        val url = HotspotRuntime.proxyUrl(valid.copy(username = "пользователь", password = "пароль"), "192.0.2.10")
        val uri = java.net.URI(url)
        assertEquals("пользователь:пароль", uri.userInfo)
        assertTrue(uri.rawUserInfo.contains("%D0%BF%D0%BE%D0%BB%D1%8C%D0%B7%D0%BE%D0%B2%D0%B0%D1%82%D0%B5%D0%BB%D1%8C"))
    }

    @Test fun supportMatrixMatchesActualCoreBridges() {
        fun profile(protocol: Protocol) = ServerProfile(name = protocol.id, protocolId = protocol.id, address = "192.0.2.1", port = 443)
        listOf(Protocol.SSTP, Protocol.L2TP, Protocol.PPTP, Protocol.AMNEZIAWG).forEach {
            assertFalse(it.id, HotspotRuntime.supports(profile(it), EngineToggles()))
        }
        assertTrue(HotspotRuntime.supports(profile(Protocol.VLESS), EngineToggles()))
        assertTrue(HotspotRuntime.supports(profile(Protocol.OLCRTC), EngineToggles()))
        // WDTT (0.8.6) — SOCKS5-мост, как olcRTC
        assertTrue(HotspotRuntime.supports(profile(Protocol.WDTT), EngineToggles()))
        assertFalse(HotspotRuntime.supports(profile(Protocol.WIREGUARD), EngineToggles()))
        assertTrue(HotspotRuntime.supports(profile(Protocol.WIREGUARD), EngineToggles(amneziaWg = false)))
        // Slipstream (0.8.7) — клиент-подпроцесс + SOCKS5-мост, как WDTT и olcRTC
        assertTrue(HotspotRuntime.supports(profile(Protocol.SLIPSTREAM), EngineToggles()))
    }

    @Test fun hotspotNoteListsUnsupportedProtocolsAndDirectRouting() {
        val xml = File("src/main/res/values/strings.xml").readText()
        val note = Regex("<string name=\"hotspot_apply_note\">(.*?)</string>")
            .find(xml)?.groupValues?.get(1).orEmpty()
        assertTrue("PPTP" in note)
        assertTrue("WDTT" in note)
        assertTrue("DIRECT" in note)
    }
}
