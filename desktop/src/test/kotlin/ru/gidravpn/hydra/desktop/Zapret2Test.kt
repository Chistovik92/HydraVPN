package ru.gidravpn.hydra.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.cancel
import java.io.File
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.desktop.core.DpiEngineChoice
import ru.gidravpn.hydra.desktop.core.PacketWizard
import ru.gidravpn.hydra.desktop.core.Zapret1Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Settings
import ru.gidravpn.hydra.desktop.core.ZapretEngine
import ru.gidravpn.hydra.desktop.core.dpiEngineChoice
import ru.gidravpn.hydra.desktop.core.packetStrategy

class Zapret2Test {

    private fun ok(settings: Zapret2Settings) = Zapret2Args.build(settings).let { assertNull("ожидалась готовая командная строка: ${it.error}", it.error); it.args }

    @Test fun `built-in presets build and capture the ports they name`() {
        Zapret2Preset.entries.filter { it != Zapret2Preset.CUSTOM }.forEach { p ->
            val args = ok(Zapret2Settings(preset = p))
            assertEquals("--wf-tcp-out=80,443", args[0])
            // ipv4+ipv6 — режим winws2 по умолчанию (--wf-l3 не нужен)
            assertTrue(args.none { it.startsWith("--wf-l3") })
            assertEquals(if (p == Zapret2Preset.SPLIT) 2 else 3, args.count { it == "--new" } + 1)
            assertFalse("--wf-tcp-empty только у своей стратегии", "--wf-tcp-empty=1" in args)
            assertFalse("стратегия не содержит --wf-*", p.strategy.contains("--wf-"))
        }
        // QUIC есть в пресетах с фейком; «Только разрез» UDP не трогает.
        assertTrue("--wf-udp-out=443" in ok(Zapret2Settings()))
        assertFalse("--wf-udp-out=443" in ok(Zapret2Settings(preset = Zapret2Preset.SPLIT)))
    }

    @Test fun `lua init is relative to the resource dir and debug flag follows settings`() {
        val args = ok(Zapret2Settings(debug = true))
        val lib = args.indexOf("--lua-init=@lua/zapret-lib.lua")
        assertTrue(lib > 0)
        assertEquals("--lua-init=@lua/zapret-antidpi.lua", args[lib + 1])
        assertEquals("--debug=1", args[lib + 2])
        assertTrue("--debug=1" !in ok(Zapret2Settings()))
    }

    @Test fun `custom strategy keeps arguments verbatim and its ports are deduplicated`() {
        val custom = "  --filter-tcp=443-444,8080  --filter-l7=tls --payload=tls_client_hello --lua-desync=multisplit:pos=2,midsld --new " +
            "--filter-udp=53,443 --lua-desync=fake:blob=fake_default_quic:repeats=6 "
        val args = ok(Zapret2Settings(Zapret2Preset.CUSTOM, custom))
        assertEquals(listOf("--wf-tcp-out=443-444,8080", "--wf-udp-out=53,443", "--wf-tcp-empty=1",
            "--lua-init=@lua/zapret-lib.lua", "--lua-init=@lua/zapret-antidpi.lua"), args.take(5))
        assertEquals(custom.trim().split(Regex("\\s+")), args.drop(5))
    }

    @Test fun `custom strategy cannot smuggle other options`() {
        listOf(
            "--filter-tcp=443 --lua-init=@x.lua",
            "--filter-tcp=443 --wf-raw-filter=ip",
            "--filter-tcp=443 --writable",
            "--filter-tcp=443 --debug=1",
            "--filter-tcp=443 --daemon",
            "--filter-tcp=443 --filter-tcp=\"80 90\"",
            "--filter-tcp=443 --lua-desync=\"a b\"",
            "--filter-tcp=443 --lua-desync=a;calc",
            "--filter-tcp=443 --lua-desync=a\$b",
            "--filter-tcp=443 --lua-desync=a`b`",
            "--filter-tcp=443 --lua-desync=a|b",
            "--filter-tcp=443 --lua-desync=a&b",
            "--filter-tcp=443 --new @config",
            "--filter-tcp=443 --lua-desync=a\\..\\x",
            "--filter-tcp=443 --filter-icmp",
            "--filter-tcp=443 --ipset=1",
            "--filter-tcp=443 --hostlist=a",
        ).forEach { assertEquals("должно быть отклонено: $it", "reject", rejected(it)) }
    }

    @Test fun `custom strategy needs explicit valid ports`() {
        listOf("", "   ", "--filter-l7=tls --lua-desync=multisplit:pos=2", "--filter-tcp=*", "--filter-tcp=~80", "--filter-tcp=0",
            "--filter-tcp=70000", "--filter-tcp=443-80", "--filter-udp=0-65535", "--filter-tcp=80,,443", "--filter-tcp=80-").forEach {
            assertEquals("должно быть отклонено: «$it»", "reject", rejected(it))
        }
        assertNull(Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=1-65535 --filter-udp=65535")).error)
        // Не больше 400 аргументов и 4096 символов.
        assertNull(Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "--new ".repeat(395) + "--filter-tcp=443")).error)
        assertNotNull("слишком много аргументов", Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "--new ".repeat(401) + "--filter-tcp=443")).error)
        // 241 × 17 − 1 = 4096 символов — помещается, 242 × 17 − 1 = 4113 — уже нет.
        assertNull(Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 ".repeat(241).trim())).error)
        assertNotNull("слишком длинная", Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 ".repeat(242).trim())).error)
        assertNotNull(Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, "a".repeat(Zapret2Settings.MAX_CUSTOM_LENGTH + 1))).error)
    }

    private fun rejected(custom: String) = Zapret2Args.build(Zapret2Settings(Zapret2Preset.CUSTOM, custom)).error?.let { "reject" }

    @Test fun `settings round trip and unknown preset falls back`() {
        val s = Zapret2Settings(Zapret2Preset.SPLIT, "--filter-tcp=1", true)
        assertEquals(s, Zapret2Settings.fromJson(s.toJson()))
        assertEquals(Zapret2Preset.DEFAULT, Zapret2Settings.fromJson(null).preset)
        assertEquals(Zapret2Preset.DEFAULT, Zapret2Settings.fromJson(org.json.JSONObject().put("preset", "nope")).preset)
        assertEquals(Zapret2Preset.FAKE_SPLIT, Zapret2Preset.of("FAKE_SPLIT"))
        assertEquals(Zapret2Preset.DEFAULT, Zapret2Preset.of(null))
    }

    @Test fun `start refusal reasons in order`() {
        assertNull(zapret2StartRefusal(available = true, admin = true, tunActive = false, pptpActive = false))
        assertEquals("zapret2 не входит в эту сборку Hydra: нужны Windows 10 или новее (x64, x86)", zapret2StartRefusal(false, true, true, true))
        assertTrue(zapret2StartRefusal(true, false, false, false)!!.contains("администратора"))
        assertTrue(zapret2StartRefusal(true, true, true, false)!!.contains("TUN"))
        assertTrue(zapret2StartRefusal(true, true, false, true)!!.contains("PPTP"))
    }

    @Test fun `start without the bundled binary is refused and state stays idle`() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val store = Store(File.createTempFile("hydra-zapret2", ".json").apply { deleteOnExit(); delete() })
        val c = AppController(scope, store, background = false)
        c.startZapret2()
        val ui = c.ui.value
        assertNotNull("должно быть объяснение", ui.message)
        assertFalse(ui.zapret2Busy)
        assertFalse(ui.zapret2Running)
        assertNull(ui.zapret2Error)
        // Настройки — часть DesktopSettings: сохраняются вместе с остальными и читаются обратно.
        assertEquals(Zapret2Settings(), c.ui.value.data.settings.zapret2)
        c.updateZapret2 { it.copy(preset = Zapret2Preset.FAKE_SPLIT, debug = true) }
        assertEquals(Zapret2Settings(Zapret2Preset.FAKE_SPLIT, debug = true), store.load().settings.zapret2)
        scope.cancel()
    }

    // ---- zapret (0.8.6-b2): второй пакетный движок, winws -----------------------------------------------------

    private fun ok1(settings: Zapret2Settings) = Zapret2Args.build(ZapretEngine.ZAPRET, settings)
        .let { assertNull("ожидалась готовая командная строка: ${it.error}", it.error); it.args }

    @Test fun `zapret presets build with plain wf-tcp and no lua`() {
        val ports = listOf("80", "443")
        Zapret1Preset.entries.filter { it != Zapret1Preset.CUSTOM }.forEach { p ->
            val args = ok1(Zapret2Settings(Zapret2Preset.of(p.name)))
            // Порты перехвата выводятся из профилей стратегии; для SPLIT (без UDP) одного --wf-tcp достаточно.
            val ports = listOfNotNull("--wf-tcp=80,443", "--wf-udp=443".takeIf { p != Zapret1Preset.SPLIT })
            assertEquals(ports, args.take(ports.size))
            assertEquals(p.strategy.trim().split(Regex("\\s+")), args.drop(ports.size))
            // В zapret перехват задаётся как --wf-tcp= / --wf-udp= (без «-out»), Lua нет.
            assertTrue(args.none { it.startsWith("--lua-init") || it.startsWith("--wf-tcp-out") || it.startsWith("--wf-udp-out") || it == "--wf-tcp-empty=1" })
        }
        assertFalse("--wf-udp=443" in ok1(Zapret2Settings(Zapret2Preset.SPLIT)))
        assertEquals(listOf("--wf-tcp=80,443", "--wf-udp=443", "--debug"), ok1(Zapret2Settings(debug = true)).take(3))
        assertTrue("--debug" !in ok1(Zapret2Settings()))
    }

    @Test fun `zapret custom strategy is validated and fake files come only from the package`() {
        val custom = "  --filter-tcp=443  --dpi-desync=fake,multisplit --dpi-desync-split-pos=2,midsld --dpi-desync-fooling=md5sig --new --filter-udp=443 --dpi-desync=fake "
        val args = ok1(Zapret2Settings(Zapret2Preset.CUSTOM, custom))
        assertEquals(listOf("--wf-tcp=443", "--wf-udp=443"), args.take(2))
        assertEquals(custom.trim().split(Regex("\\s+")), args.drop(2))
        // Параметры перехвата, файлы вне пакета и чужие опции в стратегию не проходят.
        listOf(
            "--filter-tcp=443 --wf-tcp=80",
            "--filter-tcp=443 --dpi-desync-fake-tls=@C:\\Windows\\win.ini",
            "--filter-tcp=443 --dpi-desync-fake-tls=@../secret.bin",
            "--filter-tcp=443 --ip2-hostlist=a",
            "--filter-tcp=443 --hostlist=a",
            "--filter-tcp=443 --debug=1",
            "--filter-tcp=443 --lua-init=@lua/x.lua",
            "--filter-tcp=*",
            "--dpi-desync=fake",
        ).forEach { assertNotNull("должно быть отклонено: $it", Zapret2Args.build(ZapretEngine.ZAPRET, Zapret2Settings(Zapret2Preset.CUSTOM, it)).error) }
        assertNull(Zapret2Args.build(ZapretEngine.ZAPRET, Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 --dpi-desync=fake --dpi-desync-fake-tls=@files/fake/tls_clienthello_iana_org.bin")).error)
        // Аргументы zapret2 в zapret не понимаются, и наоборот.
        assertNotNull(Zapret2Args.build(ZapretEngine.ZAPRET, Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 --lua-desync=multisplit:pos=2,midsld")).error)
        assertNotNull(Zapret2Args.build(ZapretEngine.ZAPRET2, Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 --dpi-desync=fake,multisplit")).error)
    }

    @Test fun `packet strategy and engine choice follow settings`() {
        val custom = "--filter-tcp=443 --dpi-desync=fake,multisplit"
        assertEquals(custom, packetStrategy(ZapretEngine.ZAPRET, Zapret2Settings(Zapret2Preset.CUSTOM, custom)))
        assertEquals(Zapret1Preset.DEFAULT.strategy, packetStrategy(ZapretEngine.ZAPRET, Zapret2Settings()))
        assertEquals(Zapret1Preset.SPLIT.strategy, packetStrategy(ZapretEngine.ZAPRET, Zapret2Settings(Zapret2Preset.SPLIT)))
        assertEquals(Zapret2Preset.SPLIT.strategy, packetStrategy(ZapretEngine.ZAPRET2, Zapret2Settings(Zapret2Preset.SPLIT, custom)))
        assertEquals(Zapret2Preset.SPLIT.strategy, packetStrategy(ZapretEngine.ZAPRET2, Zapret2Settings(Zapret2Preset.SPLIT, custom)))
        // Выбор в списке «Движок»: пакетный движок — по dpiEngine, иначе — движок профиля «Обход DPI».
        assertEquals(DpiEngineChoice.Packet(ZapretEngine.ZAPRET), dpiEngineChoice("zapret", DpiEngine.BYEDPI))
        assertEquals(DpiEngineChoice.Packet(ZapretEngine.ZAPRET2), dpiEngineChoice(" ZAPRET2 ", DpiEngine.BYEDPI))
        assertEquals(DpiEngineChoice.Proxy(DpiEngine.SPOOFDPI), dpiEngineChoice("", DpiEngine.SPOOFDPI))
        assertEquals(DpiEngineChoice.Proxy(DpiEngine.BYEDPI), dpiEngineChoice("nope", DpiEngine.BYEDPI))
        assertEquals(ZapretEngine.ZAPRET2, ZapretEngine.of(null))
        assertEquals(ZapretEngine.ZAPRET, ZapretEngine.of("zapret"))
    }

    @Test fun `every wizard candidate starts a valid command line`() {
        ZapretEngine.entries.forEach { e ->
            val all = PacketWizard.candidates(e)
            assertTrue("у $e должно быть несколько кандидатов", all.size > PacketWizard.QUICK)
            assertEquals(PacketWizard.QUICK, PacketWizard.candidates(e, quick = true).size)
            assertEquals(all.take(PacketWizard.QUICK), PacketWizard.candidates(e, quick = true))
            all.forEach { cand ->
                val built = Zapret2Args.build(e, Zapret2Settings(Zapret2Preset.CUSTOM, cand.strategy))
                assertNull("${e.title}: «${cand.title}»: ${built.error}", built.error)
                assertTrue("${e.title}: «${cand.title}» без перехвата", built.args.any { it.startsWith(if (e == ZapretEngine.ZAPRET) "--wf-tcp=" else "--wf-tcp-out=") })
            }
        }
    }

    @Test fun `engine dropdown keeps the proxy strategy unless the proxy engine really changes`() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val store = Store(File.createTempFile("hydra-zapret1", ".json").apply { deleteOnExit(); delete() })
        val c = AppController(scope, store, background = false)
        val tuned = DpiStrategies.presets(DpiEngine.BYEDPI).last()
        c.setDpiEngine(DpiEngine.BYEDPI.id)
        c.setDpi { it.copy(enabled = true, strategy = tuned) }
        // Пользователь посмотрел пакетный движок и вернулся: стратегия и включённость на месте.
        c.setDpiEngine("zapret")
        assertEquals(DpiEngineChoice.Packet(ZapretEngine.ZAPRET), dpiEngineChoice(c.ui.value.data.settings.dpiEngine, c.ui.value.data.settings.routing.routes.dpi.engine))
        assertEquals(tuned, c.ui.value.data.settings.routing.routes.dpi.strategy)
        c.setDpiEngine(DpiEngine.BYEDPI.id)
        assertEquals(DpiEngineChoice.Proxy(DpiEngine.BYEDPI), dpiEngineChoice(c.ui.value.data.settings.dpiEngine, c.ui.value.data.settings.routing.routes.dpi.engine))
        assertEquals(tuned, c.ui.value.data.settings.routing.routes.dpi.strategy)
        assertTrue(c.ui.value.data.settings.routing.routes.dpi.enabled)
        // Другой прокси-движок — другие аргументы: стратегия заменяется на его стандартную.
        c.setDpiEngine(DpiEngine.SPOOFDPI.id)
        assertEquals(DpiEngine.SPOOFDPI, c.ui.value.data.settings.routing.routes.dpi.engine)
        assertEquals(DpiStrategies.defaultFor(DpiEngine.SPOOFDPI), c.ui.value.data.settings.routing.routes.dpi.strategy)
        // Результат пакетного движка сохраняется как «Своя» для него и выбирает его в списке.
        c.usePacketStrategy("--filter-tcp=443 --dpi-desync=fake,multisplit", ZapretEngine.ZAPRET)
        val s = c.ui.value.data.settings
        assertEquals(Zapret2Settings(Zapret2Preset.CUSTOM, "--filter-tcp=443 --dpi-desync=fake,multisplit"), s.zapret)
        assertEquals(Zapret2Settings(), s.zapret2)
        assertEquals("zapret", s.dpiEngine)
        assertEquals(s, store.load().settings)
        scope.cancel()
    }
}
