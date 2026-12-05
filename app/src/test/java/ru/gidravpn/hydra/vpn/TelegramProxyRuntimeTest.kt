package ru.gidravpn.hydra.vpn

import ru.gidravpn.hydra.data.tgws.TgWsProxy
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TelegramProxyRuntimeTest {
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    @Test
    fun `socks and mtproto listeners are independent and both are published`() {
        val proxy = TgWsProxy()
        try {
            val endpoints = startTelegramProxyRuntime(proxy, socksPort = 0, mtPort = 0)
            assertNotNull(endpoints.socksPort)
            assertNotNull(endpoints.mtProtoPort)
            val socks = endpoints.socksPort!!
            val mt = endpoints.mtProtoPort!!
            assertNotEquals(socks, mt)
            assertEquals(endpoints, VpnState.telegramProxy.value)

            Socket(loopback, socks).use { client ->
                client.soTimeout = 2_000
                client.getOutputStream().apply { write(byteArrayOf(5, 1, 0)); flush() }
                assertEquals(5, client.getInputStream().read())
                assertEquals(0, client.getInputStream().read())
            }
            Socket(loopback, mt).use { client -> assertTrue(client.isConnected) }
        } finally {
            proxy.stop()
            VpnState.clearTelegramProxy(proxy)
        }
        assertEquals(TelegramProxyEndpoints(), VpnState.telegramProxy.value)
    }

    @Test
    fun `occupied mtproto port does not disable socks`() {
        val occupied = ServerSocket(0, 1, loopback)
        val proxy = TgWsProxy()
        try {
            val endpoints = startTelegramProxyRuntime(proxy, socksPort = 0, mtPort = occupied.localPort)
            assertNotNull(endpoints.socksPort)
            assertNull(endpoints.mtProtoPort)
            assertEquals(endpoints, VpnState.telegramProxy.value)
        } finally {
            proxy.stop()
            VpnState.clearTelegramProxy(proxy)
            occupied.close()
        }
    }

    @Test
    fun `occupied socks port fails closed without an mtproto-only endpoint`() {
        val occupied = ServerSocket(0, 1, loopback)
        val proxy = TgWsProxy()
        try {
            try {
                startTelegramProxyRuntime(proxy, socksPort = occupied.localPort, mtPort = 0)
                fail("Занятый SOCKS5-порт должен дать BindException")
            } catch (_: BindException) {
            }
            assertEquals(TelegramProxyEndpoints(), VpnState.telegramProxy.value)
            assertEquals(false, proxy.running)
        } finally {
            proxy.stop()
            VpnState.clearTelegramProxy()
            occupied.close()
        }
    }

    @Test
    fun `failed tgws start shows its reason until the next session`() {
        // 0.8.5: причина отказа видна в карточке, а не только в журнале.
        VpnState.failTelegramProxy("Прежние TG WS-ресурсы ещё не закрыты")
        assertEquals("Прежние TG WS-ресурсы ещё не закрыты", VpnState.telegramProxyError.value)
        assertEquals(TelegramProxyEndpoints(), VpnState.telegramProxy.value)

        val proxy = TgWsProxy()
        try {
            startTelegramProxyRuntime(proxy, socksPort = 0, mtPort = 0)
            assertEquals(null, VpnState.telegramProxyError.value)
            val live = VpnState.telegramProxy.value

            // Отказ чужого (устаревшего) экземпляра не трогает работающую сессию.
            VpnState.failTelegramProxy("stale")
            assertEquals(null, VpnState.telegramProxyError.value)
            assertEquals(live, VpnState.telegramProxy.value)
        } finally {
            proxy.stop()
        }
        VpnState.clearTelegramProxy(proxy)
        assertEquals(null, VpnState.telegramProxyError.value)
        assertEquals(TelegramProxyEndpoints(), VpnState.telegramProxy.value)
    }

    @Test
    fun `stale session cannot erase endpoints of its replacement`() {
        val old = TgWsProxy()
        val current = TgWsProxy()
        try {
            startTelegramProxyRuntime(old, socksPort = 0, mtPort = 0)
            val replacement = startTelegramProxyRuntime(current, socksPort = 0, mtPort = 0)
            old.stop()
            VpnState.clearTelegramProxy(old)
            assertEquals(replacement, VpnState.telegramProxy.value)

            current.stop()
            VpnState.clearTelegramProxy(current)
            assertEquals(TelegramProxyEndpoints(), VpnState.telegramProxy.value)
        } finally {
            old.stop()
            current.stop()
            VpnState.clearTelegramProxy()
        }
    }
}
