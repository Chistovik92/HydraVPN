package ru.gidravpn.hydra.desktop

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ru.gidravpn.hydra.desktop.core.ClashApi
import ru.gidravpn.hydra.desktop.core.DesktopConfig

/** Проверка связи через clash_api ядра (0.8.5): запрос, запасной адрес, разбор ошибки. */
class ClashApiTest {
    private lateinit var server: HttpServer
    private var seenPath = ""
    private var seenQuery = ""
    private var seenAuth = ""
    private var reply = """{"delay":123}"""
    private var code = 200

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/proxies/proxy/delay") { ex ->
            seenPath = ex.requestURI.path
            seenQuery = ex.requestURI.rawQuery.orEmpty()
            seenAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            val bytes = reply.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun api() = ClashApi(DesktopConfig.Api(server.address.port, "s3cr3t"))

    @Test fun `delay request carries the url and the api secret`() {
        assertEquals(123, api().delay("https://www.gstatic.com/generate_204", 5000).getOrThrow())
        assertEquals("/proxies/proxy/delay", seenPath)
        assertEquals("Bearer s3cr3t", seenAuth)
        assertTrue(seenQuery.contains("url=https%3A%2F%2Fwww.gstatic.com%2Fgenerate_204"))
        assertTrue(seenQuery.contains("timeout=5000"))
    }

    @Test fun `alternate check url is passed through unchanged`() {
        api().delay("http://www.gstatic.com/generate_204", 1000).getOrThrow()
        assertTrue(seenQuery.startsWith("url=http%3A%2F%2Fwww.gstatic.com%2Fgenerate_204&timeout=1000"))
    }

    @Test fun `core error message is surfaced`() {
        code = 503
        reply = """{"message":"An error occurred in the delay test"}"""
        val e = api().delay().exceptionOrNull()
        assertEquals("An error occurred in the delay test", e?.message)
    }
}
