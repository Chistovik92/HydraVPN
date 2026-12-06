package ru.gidravpn.hydra.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.cancel
import java.io.File
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Settings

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
}
