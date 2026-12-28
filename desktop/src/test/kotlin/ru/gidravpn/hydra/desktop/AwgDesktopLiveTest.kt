package ru.gidravpn.hydra.desktop

import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.8.7, AmneziaWG на ПК — вживую: .conf клиента (HYDRA_AWG_LIVE_CONF) → Hydra разбирает и собирает конфиг
 * ([DesktopConfig.build], режим «прокси») → им запускается настоящее ядро из пакета (HYDRA_SINGBOX) → HTTP-запрос
 * через локальный прокси проходит туннелем AmneziaWG. Сервер — стенд (scripts: amneziawg-go в WSL).
 * Файлы — в `desktop/build/awg-live` (конфиг, журнал ядра).
 */
class AwgDesktopLiveTest {
    @Test fun amneziaWgCarriesTrafficOnDesktop() {
        val confPath = System.getenv("HYDRA_AWG_LIVE_CONF"); val corePath = System.getenv("HYDRA_SINGBOX")
        assumeTrue(confPath != null && corePath != null)
        val conf = File(confPath!!).readText()
        val profile: ServerProfile = LinkParser.parseLine(conf) ?: error("conf не разобрался")
        val gen = org.json.JSONObject(profile.extra).optString("awg_version")
        assertEquals("awg", profile.protocolId)
        assertTrue(DesktopConfig.isSupported(profile))

        val dir = File("build/awg-live").apply { mkdirs() }
        val port = 18190
        val settings = DesktopSettings(mode = ConnectionMode.PROXY, proxyPort = port)
        val cfg = DesktopConfig.build(profile, settings, Platform.os, DesktopConfig.Api(port + 1, "hydra"), null)
        File(dir, "hydra-$gen.json").writeText(cfg.toString(2))
        assertEquals("awg", cfg.getJSONArray("endpoints").getJSONObject(0).getString("type"))

        val log = File(dir, "core-$gen.log")
        val proc = ProcessBuilder(corePath!!, "run", "-c", File(dir, "hydra-$gen.json").absolutePath)
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.to(log)).start()
        try {
            val code = pollHttp(port, 45_000)
            println("AWG DESKTOP LIVE: generation=$gen http=$code log=${log.absolutePath}")
            assertTrue(code in 200..399, "через туннель AmneziaWG $gen нет ответа (HTTP $code); журнал: ${log.readText().take(3000)}")
        } finally {
            proc.destroyForcibly()
            proc.waitFor()
        }
    }

    /** Ждёт ядро и повторяет запрос, пока не пройдёт (рукопожатие AmneziaWG) или не истечёт срок. */
    private fun pollHttp(port: Int, timeoutMs: Long): Int {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = -1
        while (System.currentTimeMillis() < deadline) {
            last = try {
                val c = URL("http://www.gstatic.com/generate_204").openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))) as HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 6000
                c.responseCode.also { c.disconnect() }
            } catch (e: Exception) { -1 }
            if (last in 200..399) return last
            Thread.sleep(1000)
        }
        return last
    }
}
