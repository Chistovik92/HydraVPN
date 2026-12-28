package ru.gidravpn.hydra.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.SlipstreamLink
import ru.gidravpn.hydra.desktop.core.SLIPSTREAM_LISTEN_ADDRESS_ENV
import ru.gidravpn.hydra.desktop.core.slipstreamSidecar
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Живая проверка клиента Slipstream (0.8.7): настоящий `slipstream-client` (сборка Hydra для Windows или бинарь апстрима
 * для Linux) запускается так же, как его запускает [ru.gidravpn.hydra.desktop.core.CoreRunner] — аргументы и окружение
 * из sidecar, — туннель проверяется пробросом SOCKS5 через петлевой переходник. Запускается только с переменными:
 *   HYDRA_SLIPSTREAM_EXE=<путь к slipstream-client>, HYDRA_SLIPSTREAM_LIVE=<резолвер Slipstream-сервера, ip:порт>
 *   (стенд — docs/STAND.md, scripts-рецепт в docs/versions/0.8.7.md). Без них тест пропускается.
 */
class SlipstreamClientLiveTest {

    @Test
    fun `real client - tunnel through the forwarder, listener bound to loopback`() {
        assumeTrue(System.getenv("HYDRA_SLIPSTREAM_LIVE") != null)
        val exe = File(System.getenv("HYDRA_SLIPSTREAM_EXE") ?: error("HYDRA_SLIPSTREAM_EXE не задан"))
        assumeTrue(exe.isFile)
        val resolver = System.getenv("HYDRA_SLIPSTREAM_LIVE")!!.split(":")
        val host = resolver[0]
        val port = resolver.getOrNull(1)?.toIntOrNull() ?: 53
        val listen = freePort()
        val forward = freePort()
        val profile = ServerProfile(
            name = "stand", protocolId = Protocol.SLIPSTREAM.id, address = host, port = port, uuidOrPassword = "tunnel.hydra.test",
            transport = SlipstreamLink.TRANSPORT, extra = "{}",
        )
        val (sc, fwd) = slipstreamSidecar(profile, exe, listen, forward) { }
        val lines = StringBuilder()
        val pb = ProcessBuilder(listOf(exe.absolutePath) + sc.args).redirectErrorStream(true)
        // как CoreRunner.spawn: окружение sidecar добавляется к окружению Hydra
        pb.environment()[SLIPSTREAM_LISTEN_ADDRESS_ENV] = sc.env.getValue(SLIPSTREAM_LISTEN_ADDRESS_ENV)
        val p = pb.start()
        thread(isDaemon = true, name = "slip-live-log") { p.inputStream.bufferedReader().forEachLine { lines.append(it).append('\n') } }
        try {
            assertTrue("туннель не поднялся:\n$lines", sc.readyCheck!!(sc.socksPort, 60_000) { p.isAlive })
            val page = socksGet(sc.socksPort, "example.com", "/")
            assertTrue("ответ через туннель не получен:\n$lines\n$page", page.startsWith("HTTP/1."))
            assertTrue(lines.contains("Connection confirmed"))
        } finally {
            p.destroyForcibly()
            fwd.close()
        }
    }

    /** Минимальный SOCKS5-клиент (без авторизации, домен передаётся как есть) + HTTP/1.1 GET; возвращает статусную строку. */
    private fun socksGet(proxyPort: Int, host: String, path: String): String {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", proxyPort), 5_000)
            s.soTimeout = 30_000
            val out = s.getOutputStream()
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            assertEquals(5, s.getInputStream().read()); assertEquals(0, s.getInputStream().read())
            val h = host.toByteArray(Charsets.US_ASCII)
            out.write(byteArrayOf(5, 1, 0, 3, h.size.toByte()) + h + byteArrayOf(0, 80)); out.flush()
            val inn = s.getInputStream()
            val rep = ByteArray(10)
            var n = 0
            while (n < rep.size) { val r = inn.read(rep, n, rep.size - n); if (r < 0) break; n += r }
            assertEquals("SOCKS5-ответ", 0, rep[1].toInt())
            out.write("GET $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)); out.flush()
            val text = inn.bufferedReader(Charsets.ISO_8859_1).readText()
            return text.lineSequence().firstOrNull() ?: ""
        }
    }

    private fun freePort(): Int = java.net.ServerSocket(0).use { it.localPort }
}
