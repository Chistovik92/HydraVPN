package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.dpi.DpiArgs
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.routing.RouteConfig

/** Движок обхода DPI (0.8.6): один профиль и одна ссылка `byedpi://`, движок — поле `e` / `extra.engine`. */
class DpiEngineTest {

    private fun spoof(strategy: String, port: Int = 10885): List<String> = DpiArgs.build(strategy, port, engine = DpiEngine.SPOOFDPI).drop(6)
    private val spoofBase = listOf("--app-mode", "socks5", "--no-tui", "--clean", "--listen-addr", "127.0.0.1:10885")

    @Test
    fun `unknown or missing engine is ByeDPI`() {
        assertEquals(DpiEngine.BYEDPI, DpiEngine.fromId(null))
        assertEquals(DpiEngine.BYEDPI, DpiEngine.fromId("zapret"))
        assertEquals(DpiEngine.SPOOFDPI, DpiEngine.fromId("spoofdpi"))
    }

    @Test
    fun `default engine is not written to profile extra`() {
        val p = ByeDpiLink.profile("x", "-o 2", DpiEngine.BYEDPI)
        assertFalse(p.extra.contains("engine"))
        assertEquals(DpiEngine.BYEDPI, DpiEngine.of(p))
        val s = ByeDpiLink.profile("x", "--desync-tls-split-mode sni", DpiEngine.SPOOFDPI)
        assertEquals("spoofdpi", JSONObject(s.extra).getString("engine"))
        assertEquals(DpiEngine.SPOOFDPI, DpiEngine.of(s))
        assertEquals(DpiEngine.BYEDPI, DpiEngine.of(DpiEngine.withEngine(s, DpiEngine.BYEDPI)))
    }

    @Test
    fun `link carries engine and round-trips`() {
        val s = ByeDpiLink.profile("Мой обход", "--desync-tls-split-mode sni --desync-tls-disorder", DpiEngine.SPOOFDPI)
        val link = ByeDpiLink.build(s)
        assertTrue(link, link.startsWith("byedpi://?s=") && link.contains("&e=spoofdpi#"))
        val back = ByeDpiLink.parse(link)!!
        assertEquals("Мой обход", back.name)
        assertEquals(DpiEngine.SPOOFDPI, DpiEngine.of(back))
        assertEquals(JSONObject(s.extra).getString("strategy"), JSONObject(back.extra).getString("strategy"))
        assertEquals("127.0.0.1", back.address)
        // Ссылка профиля ByeDPI не изменилась.
        val b = ByeDpiLink.parse(ByeDpiLink.build(ByeDpiLink.profile("B", "-o 2 -d 2", DpiEngine.BYEDPI)))!!
        assertEquals(DpiEngine.BYEDPI, DpiEngine.of(b))
        assertEquals("-o 2 -d 2", JSONObject(b.extra).getString("strategy"))
        // Старые ссылки без движка — ByeDPI со стратегией по умолчанию.
        val old = ByeDpiLink.parse("byedpi://#old")!!
        assertEquals(DpiEngine.BYEDPI, DpiEngine.of(old))
        assertEquals(DpiStrategies.DEFAULT, JSONObject(old.extra).getString("strategy"))
        assertNull(ByeDpiLink.parse("byedpxx://"))
    }

    @Test
    fun `broken or missing strategy takes the default of its own engine`() {
        // Битая кодировка, недопустимый UTF-8 и пустая стратегия — умолчание движка из ссылки, а не всегда ByeDPI.
        for (bad in listOf("%zz", "%FF", "")) {
            val s = ByeDpiLink.parse("byedpi://?s=$bad&e=spoofdpi#x")!!
            assertEquals(DpiEngine.SPOOFDPI, DpiEngine.of(s))
            assertEquals(DpiStrategies.SPOOF_DEFAULT, JSONObject(s.extra).getString("strategy"))
            assertEquals(DpiStrategies.DEFAULT, JSONObject(ByeDpiLink.parse("byedpi://?s=$bad")!!.extra).getString("strategy"))
        }
        assertEquals(DpiStrategies.SPOOF_DEFAULT, JSONObject(ByeDpiLink.parse("byedpi://?e=spoofdpi")!!.extra).getString("strategy"))
        // Экспорт профиля с пустой стратегией — умолчание его движка.
        val blank = ByeDpiLink.build(ByeDpiLink.profile("b", "", DpiEngine.SPOOFDPI))
        assertEquals(ByeDpiLink.build(ByeDpiLink.profile("b", DpiStrategies.SPOOF_DEFAULT, DpiEngine.SPOOFDPI)), blank)
        assertEquals(DpiStrategies.DEFAULT, DpiStrategies.defaultFor(DpiEngine.BYEDPI))
        assertEquals(DpiStrategies.SPOOF_DEFAULT, DpiStrategies.defaultFor(DpiEngine.SPOOFDPI))
    }

    @Test
    fun `spoofdpi args are socks5 on the given port`() {
        val args = spoof("--desync-tls-split-mode chunk:5")
        assertEquals(spoofBase + listOf("--desync-tls-split-mode", "chunk:5"), DpiArgs.build("--desync-tls-split-mode chunk:5", 10885, engine = DpiEngine.SPOOFDPI))
        assertFalse("-p" in DpiArgs.build("--desync-tls-split-mode chunk:5", 10885, engine = DpiEngine.SPOOFDPI))
        assertEquals(listOf("-i", "127.0.0.1", "-p", "10885", "-o", "2", "-d", "2"), DpiArgs.build("", 10885))
    }

    @Test
    fun `spoofdpi strategy cannot change mode, port, config or add flags`() {
        val args = spoof("--app-mode tun --listen-addr 0.0.0.0:1080 -c /etc/x --version --clean --desync-tls-split-mode sni")
        assertEquals(listOf("--desync-tls-split-mode", "sni"), spoof("--app-mode tun --listen-addr 0.0.0.0:1080 -c /etc/x --version --clean --desync-tls-split-mode sni"))
    }

    @Test
    fun `spoofdpi fake packets are removed because they need raw sockets`() {
        // Всё, что требует raw-сокет, SpoofDPI не запускает без прав: из стратегии это уходит.
        assertEquals(listOf("--desync-tls-split-mode", "chunk:1"), spoof("--desync-tls-split-mode chunk:1 --desync-tls-fake-preflight 2 --desync-tls-fake-stutter 2 --desync-udp-fake-preflight 2 --desync-fake-ttl-default 3"))
        // Фейки QUIC → сброс QUIC.
        assertEquals(listOf("--desync-quic-mode", "drop"), spoof("--desync-quic-mode fake --desync-quic-fake-preflight 2"))
        assertEquals(listOf("--desync-quic-mode", "drop"), spoof("--desync-quic-mode=fake"))
    }

    @Test
    fun `spoofdpi flags are deduplicated, validated and never repeated`() {
        // Повтор флага валит запуск SpoofDPI: остаётся последний.
        assertEquals(listOf("--desync-tls-split-mode", "random", "--desync-tls-disorder"), spoof("--desync-tls-split-mode sni --desync-tls-disorder --desync-tls-split-mode random --desync-tls-disorder"))
        // Режим разреза: неизвестное и `custom` (нужен файл конфигурации) → `chunk`, размер за пределами 1..255 → `chunk`.
        assertEquals(listOf("--desync-tls-split-mode", "chunk"), spoof("--desync-tls-split-mode custom"))
        assertEquals(listOf("--desync-tls-split-mode", "chunk"), spoof("--desync-tls-split-mode nonsense"))
        assertEquals(listOf("--desync-tls-split-mode", "chunk"), spoof("--desync-tls-split-mode chunk:999"))
        assertEquals(listOf("--desync-tls-split-mode", "chunk:7"), spoof("--desync-tls-split-mode CHUNK:7"))
        assertEquals(listOf("--desync-tls-split-mode", "chunk:7"), spoof("--desync-tls-split-mode=chunk:7"))
        // Значение не может съесть следующий флаг.
        assertEquals(listOf("--desync-tls-split-mode", "chunk", "--desync-tls-disorder"), spoof("--desync-tls-split-mode --desync-tls-disorder"))
        // Переключатели: `--flag=false` выключает.
        assertEquals(listOf("--desync-tls-split-mode", "sni"), spoof("--desync-tls-split-mode sni --desync-tls-disorder=false"))
        assertEquals(listOf("--desync-tls-split-mode", "sni", "--desync-udp-skip"), spoof("--desync-tls-split-mode sni --desync-udp-skip"))
        assertTrue(spoof("--nope 1 --ipv6").none { it in setOf("--nope", "--ipv6", "1") })
    }

    @Test
    fun `spoofdpi presets and bare proxy`() {
        assertTrue(DpiStrategies.SPOOF_PRESETS.isNotEmpty())
        assertTrue(DpiStrategies.SPOOF_FULL.size > DpiStrategies.SPOOF_PRESETS.size)
        assertEquals(DpiStrategies.SPOOF_PRESETS.size + DpiStrategies.SPOOF_CHUNK_SCAN.size, DpiStrategies.SPOOF_FULL.toSet().size)
        DpiStrategies.SPOOF_FULL.forEach { s ->
            assertTrue(s, DpiArgs.isUsable(s, DpiEngine.SPOOFDPI))
            // Каждый аргумент стратегии — из разрешённых, без повторов: ровно то, с чем SpoofDPI стартует.
            val args = spoof(s)
            assertTrue(s, args.containsAll(s.split(' ').filter { it.startsWith("--") }))
            val keys = args.filter { it.startsWith("--") }
            assertEquals(s, keys.size, keys.toSet().size)
            assertFalse(s, args.any { it.contains("fake") })
        }
        assertEquals(DpiStrategies.PRESETS, DpiStrategies.presets(DpiEngine.BYEDPI))
        assertEquals(DpiStrategies.SPOOF_PRESETS, DpiStrategies.presets(DpiEngine.SPOOFDPI))
        // «Без обхода»: разрез выключен.
        assertEquals(listOf("--desync-tls-skip"), DpiArgs.bare(10885, engine = DpiEngine.SPOOFDPI).drop(6))
        assertFalse(DpiArgs.isUsable("--desync-tls-disorder", DpiEngine.SPOOFDPI))
        assertEquals(listOf("-i", "127.0.0.1", "-p", "10885"), DpiArgs.bare(10885))
    }

    @Test
    fun `settings keep engine in json and default stays compact`() {
        val base = RouteConfig()
        assertFalse(base.toJson().contains("engine"))
        val s = RouteConfig.fromJson(RouteConfig(dpi = base.dpi.copy(engine = DpiEngine.SPOOFDPI, strategy = DpiStrategies.SPOOF_DEFAULT)).toJson())
        assertEquals(DpiEngine.SPOOFDPI, s.dpi.engine)
        assertEquals(DpiStrategies.SPOOF_DEFAULT, s.dpi.strategy)
        assertEquals(DpiEngine.BYEDPI, RouteConfig.fromJson(base.toJson()).dpi.engine)
    }

    @Test
    fun `fake sni placeholder is substituted for ByeDPI`() {
        assertTrue(DpiArgs.build("-n {sni}", 1080, sni = "ya.ru").contains("ya.ru"))
        assertEquals(10883, DpiSettings.PROBE_PORT)
        assertTrue(DpiProbe.QUICK > 0)
    }

    @Test
    fun `scan level picks strategies like blockcheck2 and survives settings`() {
        // blockcheck.sh:2043-2053: quick — первые стратегии, standard — все готовые, force — все подряд.
        for (e in DpiEngine.entries) {
            assertEquals(DpiStrategies.presets(e).take(DpiProbe.QUICK), DpiStrategies.list(e, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK))
            assertEquals(DpiStrategies.presets(e), DpiStrategies.list(e, ru.gidravpn.hydra.data.dpi.DpiScanLevel.STANDARD))
            assertEquals(DpiStrategies.full(e), DpiStrategies.list(e, ru.gidravpn.hydra.data.dpi.DpiScanLevel.FORCE))
        }
        val ps = ru.gidravpn.hydra.data.dpi.DpiProbeSettings(scan = ru.gidravpn.hydra.data.dpi.DpiScanLevel.FORCE, protocol = DpiProbe.Protocol.TLS13, cleanHost = "example.org")
        val back = RouteConfig.fromJson(RouteConfig(dpi = DpiSettings(probe = ps)).toJson()).dpi.probe
        assertEquals(ps, back)
        // Старый переключатель «Тщательно» → force; всё отсутствующее — как раньше (быстро, обычный HTTPS).
        assertEquals(ru.gidravpn.hydra.data.dpi.DpiScanLevel.FORCE, ru.gidravpn.hydra.data.dpi.DpiProbeSettings.fromJson(JSONObject("""{"full":true}""")).scan)
        assertEquals(ru.gidravpn.hydra.data.dpi.DpiProbeSettings(), ru.gidravpn.hydra.data.dpi.DpiProbeSettings.fromJson(JSONObject()))
    }
}
