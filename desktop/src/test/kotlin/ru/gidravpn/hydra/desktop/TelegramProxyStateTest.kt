package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import ru.gidravpn.hydra.data.tgws.TgWsProxy
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelegramProxyStateTest {
    private fun controller(scope: CoroutineScope, file: File) = AppController(scope, Store(file), background = false)

    @Test fun `saved preset does not pretend that a listener is running`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File.createTempFile("hydra-tg-state", ".json").apply { deleteOnExit(); delete() }
        val c = controller(scope, file)
        try {
            c.toggleTgWsPreset()
            assertNull(c.telegramProxyPort())
        } finally { scope.cancel() }
    }

    @Test fun `actual mtproto endpoint is preferred and socks remains a valid fallback`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File.createTempFile("hydra-tg-state", ".json").apply { deleteOnExit(); delete() }
        val c = controller(scope, file)
        try {
            c.previewState { it.copy(telegramProxy = TelegramProxyState(tgWsSocksPort = 21081, tgWsMtPort = 21070)) }
            assertEquals(21070, c.telegramProxyPort())
            assertTrue(c.telegramProxyLink(21070).startsWith("tg://proxy?"))
            assertTrue(c.telegramProxyLink(21070).contains("port=21070"))

            c.previewState { it.copy(telegramProxy = it.telegramProxy.copy(tgWsMtPort = null)) }
            assertEquals(21081, c.telegramProxyPort())
            assertTrue(c.telegramProxyLink(21081).startsWith("tg://socks?"))
            assertTrue(c.telegramProxyLink(21081).contains("port=21081"))
        } finally { scope.cancel() }
    }

    @Test fun `both local listeners accept Telegram clients at the same time`() {
        val proxy = TgWsProxy()
        try {
            val state = startTgWsRuntime(proxy, socksPort = 0, mtPort = 0)
            val socks = assertNotNull(state.tgWsSocksPort)
            val mt = assertNotNull(state.tgWsMtPort)
            assertTrue(socks != mt)
            java.net.Socket(InetAddress.getByName("127.0.0.1"), socks).use { client ->
                client.soTimeout = 2_000
                client.getOutputStream().write(byteArrayOf(5, 1, 0))
                client.getOutputStream().flush()
                assertEquals(5, client.getInputStream().read())
                assertEquals(0, client.getInputStream().read())
            }
            java.net.Socket(InetAddress.getByName("127.0.0.1"), mt).use { client ->
                assertTrue(client.isConnected)
            }
            assertEquals(mt, state.endpointPort)
        } finally { proxy.stop() }
    }

    @Test fun `occupied mtproto port leaves a real socks endpoint`() {
        val occupied = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val proxy = TgWsProxy()
        try {
            val state = startTgWsRuntime(proxy, socksPort = 0, mtPort = occupied.localPort)
            assertNotNull(state.tgWsSocksPort)
            assertNull(state.tgWsMtPort)
            assertNotNull(state.error)
            assertEquals(state.tgWsSocksPort, state.endpointPort)
        } finally { proxy.stop(); occupied.close() }
    }

    @Test fun `occupied socks port exposes failure instead of a dead link`() {
        val occupied = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val proxy = TgWsProxy()
        try {
            val state = startTgWsRuntime(proxy, socksPort = occupied.localPort, mtPort = 0)
            assertNull(state.tgWsSocksPort)
            assertNull(state.tgWsMtPort)
            assertNull(state.endpointPort)
            assertNotNull(state.error)
            assertTrue(!proxy.running)
        } finally { proxy.stop(); occupied.close() }
    }
}
