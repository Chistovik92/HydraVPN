package ru.gidravpn.hydra.vpn.core

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.SlipstreamArgs
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Клиент Slipstream на Android (0.8.7): фабрика, аргументы, готовность туннеля и журнал. */
@RunWith(RobolectricTestRunner::class)
class SlipstreamCoreTest {
    private val profile = ServerProfile(
        name = "slp", protocolId = "slipstream", address = "192.0.2.53", port = 53,
        uuidOrPassword = "tunnel.example.com",
    )

    @Test fun factoryReturnsNewSlipstreamCore() {
        val a = NativeCoreFactory().create(profile)
        val b = NativeCoreFactory().create(profile)
        assertTrue(a is SlipstreamCore)
        assertTrue(a !== b)
        assertEquals("Slipstream (beta)", a.name)
    }

    @Test fun argsBindListenerToLoopbackOnly() {
        val args = SlipstreamCore().buildArgs(profile)
        // Общие с ПК аргументы (SlipstreamArgs.build) + адрес слушателя из патча: без него клиент слушал бы 0.0.0.0.
        assertEquals(SlipstreamArgs.build(profile, 10813) + "--tcp-listen-address=127.0.0.1", args)
        assertTrue("--tcp-listen-port=10813" in args)
        assertTrue("--resolver=192.0.2.53:53" in args)   // резолвер — всегда с портом (SlipstreamLink.resolverArg)
        assertFalse(args.any { it.contains("0.0.0.0") || it == "--gso" })
    }

    @Test fun logKeepsMeaningfulLinesOnly() {
        assertTrue(SlipstreamCore.usefulLine("Listening on 127.0.0.1:10813..."))
        assertTrue(SlipstreamCore.usefulLine("Connection closed."))
        assertFalse(SlipstreamCore.usefulLine("[1234:7] wakeup"))
        assertFalse(SlipstreamCore.usefulLine("Accepted connection from 127.0.0.1:40000 on socket 8"))
        assertFalse(SlipstreamCore.usefulLine("   "))
    }

    @Test fun notReadyWhenClientIsGone() {
        // Порт слушателя открыт с первого мгновения, даже без сервера: процесс вышел — туннеля нет, ждать нечего.
        assertFalse(SlipstreamCore.tunnelReady(1, 300) { false })
    }

    @Test fun readyWhenSocks5AnswersThroughListener() {
        FakeSocks5().use { fake -> assertTrue(SlipstreamCore.tunnelReady(fake.port, 2_000) { true }) }
    }

    @Test fun notReadyWhenPortIsOpenButNobodySpeaksSocks5() {
        // Просто открытый TCP-порт (как слушатель клиента без туннеля) не должен считаться готовым туннелем.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { silent ->
            silent.soTimeout = 2_000
            assertTrue(!SlipstreamCore.tunnelReady(silent.localPort, 500) { true })
        }
    }

    /** SOCKS5-сервер на loopback: отвечает на `05 01 00` выбором метода `05 00`, затем закрывает соединение. */
    private class FakeSocks5 : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        private val done = CountDownLatch(1)
        private val worker = thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val s: Socket = server.accept()
                    s.use {
                        val greeting = ByteArray(3)
                        var n = 0
                        while (n < 3) {
                            val r = it.getInputStream().read(greeting, n, 3 - n)
                            if (r < 0) return@use
                            n += r
                        }
                        if (greeting[0] == 5.toByte()) it.getOutputStream().write(byteArrayOf(5, 0))
                    }
                }
            }
            done.countDown()
        }

        val port: Int get() = server.localPort

        override fun close() {
            server.close()
            done.await(2, TimeUnit.SECONDS)
            worker.join(2_000)
        }
    }
}
