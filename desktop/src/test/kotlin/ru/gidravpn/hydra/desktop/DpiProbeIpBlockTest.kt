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
            // 0.8.6: блокировка по IP проверяется напрямую по каждому адресу (как netcat в blockcheck2), поэтому адреса настоящие:
            // порт 1 закрыт, порт фейкового прокси открыт. По HTTPS не открывается ничего — фейк не умеет TLS.
            val groups = linkedMapOf(
                "telegram" to listOf("https://127.0.0.1:1/"),
                "general" to listOf("https://127.0.0.1:${fake.port}/"),   // порт отвечает — не блокировка по IP
            )
            val verdicts = mutableListOf<Set<String>>()
            val all = mutableListOf<DpiProbe.Diagnostics>()
            val results = runBlocking {
                DpiProbe.run(listOf("-o 2 -d 2"), groups, fake.port, timeoutMs = 300,
                    start = { java.io.Closeable { } }, onIpBlocked = { verdicts += it }, onDiagnosed = { all += it })
            }
            assertEquals(listOf(setOf("telegram")), verdicts)
            assertEquals(setOf("telegram"), all.last().ipBlocked)
            assertEquals(emptySet<String>(), all.last().unresolved)
            assertEquals(0, results.single().ok)
            assertEquals(listOf(0, 0), results.single().groups.map { it.ok })
        }
    }

    @Test fun `redirect to a foreign host is suspicious, same-site redirects are not`() {
        // curl_test_http из blockcheck2: код 301/302/307/308 с Location на чужой домен — подмена ответа.
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "http://zapret-info.zsid.ru/answer"))
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "HTTPS://Blocked.Example/"))
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "http://[::1]:8080/x"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "https://rutracker.org/forum/"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "https://www.rutracker.org/"))
        assertFalse(DpiProbe.suspiciousRedirect("www.rutracker.org", "https://rutracker.org/"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "/forum/index.php"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", null))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", " "))
    }

    @Test fun `stub addresses are bogus, public ones are fine`() {
        // Системный DNS отдаёт заглушки вместо заблокированного домена — так выглядит подмена DNS.
        for (s in listOf("127.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.0.1", "192.168.1.1", "100.64.0.1", "240.0.0.1", "::1", "fc00::1", "fe80::1"))
            assertTrue(s, DpiProbe.isBogus(java.net.InetAddress.getByName(s)))
        for (s in listOf("8.8.8.8", "1.1.1.1", "104.16.1.1", "2606:4700::1111", "2a02:6b8::feed"))
            assertFalse(s, DpiProbe.isBogus(java.net.InetAddress.getByName(s)))
    }

    @Test fun `redirect check is false when the proxy answers no http`() {
        FakeCiadpi().use { fake -> assertFalse(DpiProbe.httpRedirect("https://127.0.0.1:${fake.port}/", fake.port, 300)) }
    }
}
