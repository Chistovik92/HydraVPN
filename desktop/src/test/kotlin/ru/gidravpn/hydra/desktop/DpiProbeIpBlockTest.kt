package ru.gidravpn.hydra.desktop

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.dpi.DpiProbe

/**
 * Мастер подбора (0.8.5): вердикт «блокировка по IP» — группа не открылась ни с одной стратегией,
 * и её серверы не отвечают даже на уровне TCP.
 */
class DpiProbeIpBlockTest {

    /**
     * Фейковый `ciadpi`: SOCKS5 без авторизации. На CONNECT хостам вида `blocked*` не отвечает вовсе
     * (так выглядит TCP-таймаут у провайдера), остальным отвечает успехом. TLS не умеет — по HTTPS ничего не открывается.
     */
    private class FakeCiadpi : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        @Volatile private var closed = false
        val port get() = server.localPort

        init {
            Thread {
                while (!closed) {
                    val s = try { server.accept() } catch (_: Exception) { break }
                    Thread {
                        try {
                            s.soTimeout = 15_000
                            val inp = s.getInputStream()
                            val out = s.getOutputStream()
                            // Приветствие: 05 NMETHODS METHODS…
                            if (inp.read() != 5) return@Thread
                            inp.readNBytes(inp.read())
                            out.write(byteArrayOf(5, 0)); out.flush()
                            // Запрос: 05 CMD RSV ATYP АДРЕС ПОРТ
                            if (inp.read() != 5) return@Thread
                            inp.read(); inp.read()
                            val host = when (inp.read()) {
                                1 -> inp.readNBytes(4).joinToString(".")
                                3 -> String(inp.readNBytes(inp.read()))
                                else -> { inp.readNBytes(16); "?" }
                            }
                            inp.readNBytes(2)
                            if (host.startsWith("blocked")) TimeUnit.SECONDS.sleep(30)
                            else { out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush() }
                        } catch (_: Exception) {
                        } finally { runCatching { s.close() } }                    }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }

        override fun close() {
            closed = true
            runCatching { server.close() }
        }
    }

    @Test fun `tcp check sees reachable hosts and silent ones`() {
        FakeCiadpi().use { fake ->
            assertTrue(DpiProbe.tcpReachable("good.example", fake.port, 2_000))
            assertTrue(DpiProbe.tcpReachable("https://good.example/path", fake.port, 2_000))
            assertTrue(DpiProbe.tcpReachable("https://127.0.0.1/", fake.port, 2_000))      // адрес, а не имя
            assertFalse(DpiProbe.tcpReachable("blocked.example", fake.port, 300))
            assertFalse(DpiProbe.tcpReachable("https://", fake.port, 2_000))                // некорректный адрес
        }
    }

    @Test fun `only a group without a single tcp answer is reported as ip-blocked`() {
        FakeCiadpi().use { fake ->
            val groups = linkedMapOf(
                "telegram" to listOf("blocked.example", "blocked2.example"),
                "general" to listOf("good.example", "blocked.example"),   // один сервер отвечает — не блокировка по IP
            )
            val verdicts = mutableListOf<Set<String>>()
            val results = runBlocking {
                DpiProbe.run(listOf("-o 2 -d 2"), groups, fake.port, timeoutMs = 300,
                    start = { java.io.Closeable { } }, onIpBlocked = { verdicts += it })
            }
            assertEquals(listOf(setOf("telegram")), verdicts)
            assertEquals(0, results.single().ok)
            assertEquals(listOf(0, 0), results.single().groups.map { it.ok })
        }
    }
}
