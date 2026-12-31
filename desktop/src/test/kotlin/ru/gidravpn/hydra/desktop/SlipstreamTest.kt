package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.data.subscription.SlipstreamArgs
import ru.gidravpn.hydra.data.subscription.SlipstreamLink
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import ru.gidravpn.hydra.desktop.core.LoopbackForwarder
import ru.gidravpn.hydra.desktop.core.SLIPSTREAM_LISTEN_ADDRESS_ENV
import ru.gidravpn.hydra.desktop.core.slipstreamSidecar
import ru.gidravpn.hydra.desktop.core.slipstreamTunnelReady
import ru.gidravpn.hydra.desktop.core.slipstreamUsefulLine
import ru.gidravpn.hydra.proservers.*
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slipstream (0.8.6): ссылка `slipstream://` и профиль, аргументы клиента и сервера, тумблер, клиент для Linux и Windows
 * (0.8.7 — сборка Hydra, слушатель на 127.0.0.1),
 * план установки на своём сервере, петлевой переходник и проверка готовности туннеля (на фейковых локальных сокетах).
 */
class SlipstreamTest {

    private fun profile(extra: String = "{}", address: String = "203.0.113.7", port: Int = 53, name: String = "My tunnel") = ServerProfile(
        name = name, protocolId = Protocol.SLIPSTREAM.id, address = address, port = port, uuidOrPassword = "tunnel.example.com",
        transport = SlipstreamLink.TRANSPORT, extra = extra,
    )

    private fun extra(p: ServerProfile) = JSONObject(p.extra)

    // --- ссылка и профиль

    @Test
    fun `link maps to profile - resolver, port, domain, transport, extra`() {
        val p = assertNotNull(SlipstreamLink.parse("slipstream://tunnel.example.com@203.0.113.7:5353?r=1.1.1.1&r=[2001:db8::1]:53&cc=bbr&ka=1000&socks=5201#My%20server"))
        assertEquals(Protocol.SLIPSTREAM.id, p.protocolId)
        assertEquals("203.0.113.7", p.address)
        assertEquals(5353, p.port)
        assertEquals("tunnel.example.com", p.uuidOrPassword)
        assertEquals("slipstream", p.transport)
        assertEquals("My server", p.name)
        val e = extra(p)
        assertEquals(listOf("1.1.1.1:53", "[2001:db8::1]:53"), e.getJSONArray("resolvers").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertEquals("bbr", e.getString("cc"))
        assertEquals(1000, e.getInt("ka"))
        assertEquals(5201, e.getInt("socks"))
        assertEquals(listOf("203.0.113.7" to 5353, "1.1.1.1" to 53, "2001:db8::1" to 53), SlipstreamLink.resolvers(p))
    }

    @Test
    fun `profile to link and back gives the same profile`() {
        val p = profile(extra = """{"resolvers":["1.1.1.1:53"],"cc":"bbr","ka":1000,"socks":5201}""", port = 5353, name = "My server")
        val link = assertNotNull(SlipstreamLink.build(p))
        assertTrue(link.startsWith("slipstream://tunnel.example.com@203.0.113.7:5353?"), link)
        assertTrue(link.contains("r=1.1.1.1") && link.contains("cc=bbr") && link.contains("ka=1000") && link.contains("socks=5201"), link)
        assertTrue(link.endsWith("#My%20server"), link)
        val back = assertNotNull(SlipstreamLink.parse(link))
        assertEquals(p.address, back.address)
        assertEquals(p.port, back.port)
        assertEquals(p.uuidOrPassword, back.uuidOrPassword)
        assertEquals(p.transport, back.transport)
        assertEquals(p.name, back.name)
        assertEquals(extra(p).toMap(), extra(back).toMap())
        // сборка — однозначная: повторная сборка даёт ту же строку
        assertEquals(link, SlipstreamLink.build(back))
    }

    @Test
    fun `defaults - port 53, dcubic, keep-alive 400 ms, no socks, defaults stay out of the link`() {
        val p = assertNotNull(SlipstreamLink.parse("slipstream://Tunnel.Example.COM.@ns.example.com#DNS"))
        assertEquals("tunnel.example.com", p.uuidOrPassword, "домен — в нижнем регистре, без завершающей точки")
        assertEquals("ns.example.com", p.address)
        assertEquals(53, p.port)
        assertEquals(SlipstreamLink.DEFAULT_PORT, p.port)
        assertEquals("{}", p.extra)
        assertEquals(SlipstreamLink.DEFAULT_CC, SlipstreamLink.congestion(p))
        assertEquals(SlipstreamLink.DEFAULT_KA_MS, SlipstreamLink.keepAliveMs(p))
        assertNull(SlipstreamLink.socksPort(p))
        assertEquals(listOf("ns.example.com" to 53), SlipstreamLink.resolvers(p))
        val link = assertNotNull(SlipstreamLink.build(p))
        assertTrue(link.startsWith("slipstream://tunnel.example.com@ns.example.com#DNS"), link)
        // порт по умолчанию (53) в ссылку не попадает
        assertFalse(link.substringAfter('@').substringBefore('?').substringBefore('#').contains(':'), "порт по умолчанию в ссылку не попадает: $link")
        assertFalse('?' in link, "значения по умолчанию в ссылку не попадают: $link")
    }

    @Test
    fun `broken links are rejected`() {
        assertNull(SlipstreamLink.parse("vless://example.com"), "чужая схема")
        assertNull(SlipstreamLink.parse("slipstream://tunnel.example.com"), "нет резолвера")
        assertNull(SlipstreamLink.parse("slipstream://localhost@1.1.1.1"), "домен из одной метки")
        assertNull(SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?cc=slowstart"), "неизвестное управление перегрузкой")
        assertNull(SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?ka=50"), "keep-alive вне диапазона")
        assertNull(SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?socks=abc"))
        assertNull(SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?r=1.1.1.1:53"), "дополнительный резолвер совпадает с первым")
        assertNull(SlipstreamLink.build(profile(address = " ")))
        assertNull(SlipstreamLink.build(profile(extra = """{"resolvers":["bad host"]}""")))
    }

    @Test
    fun `general parser knows the scheme`() {
        val p = assertNotNull(LinkParser.parseLine("slipstream://tunnel.example.com@1.1.1.1#DNS%20tunnel"))
        assertEquals(Protocol.SLIPSTREAM, p.protocol)
        assertEquals(Engine.SLIPSTREAM, p.protocol?.engine)
        assertEquals("DNS tunnel", p.name)
        assertEquals("DNS/QUIC", p.protocol?.displayName?.substringAfterLast('(')?.substringBeforeLast(')'))
    }

    // --- аргументы клиента и сервера

    @Test
    fun `client args - listen port, every resolver, domain, congestion control, keep-alive`() {
        val p = profile(extra = """{"resolvers":["1.1.1.1:53","[2001:db8::1]:5353"],"cc":"bbr","ka":0}""", port = 5353)
        assertEquals(listOf(
            "--tcp-listen-port=5202",
            "--resolver=203.0.113.7:5353",
            "--resolver=1.1.1.1:53",
            "--resolver=[2001:db8::1]:5353",
            "--domain=tunnel.example.com",
            "--congestion-control=bbr",
            "--keep-alive-interval=0",
        ), SlipstreamArgs.build(p, 5202))
        // по умолчанию — как у апстрима: dcubic и 400 мс, без --gso
        val d = SlipstreamArgs.build(profile(), 5202)
        assertEquals(listOf("--resolver=203.0.113.7:53", "--domain=tunnel.example.com", "--congestion-control=dcubic", "--keep-alive-interval=400"), d.drop(1))
        assertFalse(d.any { it == "--gso" })
    }

    @Test
    fun `client args refuse a profile without a domain, resolver or valid port`() {
        assertFailsWith<IllegalArgumentException> { SlipstreamArgs.build(profile(name = "x").copy(uuidOrPassword = ""), 5202) }
        assertFailsWith<IllegalArgumentException> { SlipstreamArgs.build(profile(address = ""), 5202) }
        assertFailsWith<IllegalArgumentException> { SlipstreamArgs.build(profile(), 0) }
        assertFailsWith<IllegalArgumentException> { SlipstreamArgs.build(profile(), 65536) }
    }

    @Test
    fun `server args are exactly the flags of the v0_1_1 release`() {
        val args = SlipstreamArgs.serverArgs("tunnel.example.com", 5201, SlipstreamServerPanel.CERT, SlipstreamServerPanel.KEY)
        assertEquals(listOf(
            "--dns-listen-port=53",
            "--target-address=127.0.0.1:5201",
            "--domain=tunnel.example.com",
            "--cert=${SlipstreamServerPanel.CERT}",
            "--key=${SlipstreamServerPanel.KEY}",
        ), args)
        // в релизе v0.1.1 нет --dns-listen-address: слушатель всегда 0.0.0.0
        assertTrue(args.none { it.startsWith("--dns-listen-address") })
        val unit = SlipstreamServerPanel.serverUnit(SlipstreamServerSpec("tunnel.example.com", 5201))
        assertTrue(unit.contains("ExecStart=${SlipstreamServerPanel.BIN} ${args.joinToString(" ")}"), unit)
        assertTrue(unit.contains("Requires=${SlipstreamServerPanel.SOCKS_SERVICE}.service"), unit)
    }

    @Test
    fun `socks unit listens on the loopback only`() {
        val unit = SlipstreamServerPanel.socksUnit(5201)
        assertTrue(unit.contains("ExecStart=${SlipstreamServerPanel.SOCKS_BIN} -i 127.0.0.1 -p 5201\n"), unit)
        assertFalse(unit.contains("0.0.0.0"), unit)
        assertTrue(unit.contains("User=nobody"), unit)
    }

    // --- тумблер и системы

    @Test
    fun `toggle - on by default, off removes the engine`() {
        assertEquals(EngineToggles.Kind.SLIPSTREAM, EngineToggles().engineFor(Protocol.SLIPSTREAM, xrayAvailable = false))
        assertTrue(EngineToggles().isDisabled(Protocol.SLIPSTREAM, xrayAvailable = false).not())
        assertNull(EngineToggles(slipstream = false).engineFor(Protocol.SLIPSTREAM, xrayAvailable = false))
        assertTrue(EngineToggles(slipstream = false).isDisabled(Protocol.SLIPSTREAM, xrayAvailable = false))
    }

    @Test
    fun `client is bundled for Linux and Windows only`() {
        assertTrue(Platform.slipstreamBuiltFor(Os.LINUX))
        assertTrue(Platform.slipstreamBuiltFor(Os.WINDOWS), "0.8.7: сборка из исходников, scripts/build-slipstream.sh")
        assertFalse(Platform.slipstreamBuiltFor(Os.MACOS), "готового бинаря и сборки для macOS нет")
        // на этой машине: клиент либо есть (пакет Linux/Windows), либо его нет и движок недоступен
        val bundled = Platform.bundledSlipstream()
        assertEquals(Platform.slipstreamBuiltFor(Platform.os) && bundled != null, DesktopConfig.isSupported(profile()))
    }

    @Test
    fun `sidecar - the client listens on loopback only (SLIPSTREAM_LISTEN_ADDRESS)`() {
        val fake = fakeListener()
        try {
            val (sc, _) = slipstreamSidecar(profile(), java.io.File("slipstream-client"), fake.localPort, 0) { }
            assertEquals(mapOf("SLIPSTREAM_LISTEN_ADDRESS" to "127.0.0.1"), sc.env)
            assertEquals("127.0.0.1", sc.env[SLIPSTREAM_LISTEN_ADDRESS_ENV])
        } finally {
            fake.close()
        }
    }

    @Test
    fun `build script and patches are in place`() {
        val root = java.io.File(java.io.File(Platform::class.java.protectionDomain.codeSource.location.toURI()).path)
            .let { generateSequence(it) { f -> f?.parentFile } }.firstOrNull { f -> java.io.File(f, "desktop/build.gradle.kts").isFile }
        val scripts = java.io.File(root, "scripts")
        for (name in listOf("build-slipstream.sh", "slipstream-hydra.patch", "slipstream-picoquic.patch")) {
            assertTrue(java.io.File(scripts, name).isFile, "нет scripts/$name")
        }
        val build = java.io.File(root, "desktop/build.gradle.kts").readText()
        assertTrue("windows-x64" in build && "buildSlipstream" in build, "buildSlipstream не подключён к сборке ресурсов")
        // Linux-бинари апстрима остаются закреплёнными (не заменены сборкой из исходников)
        assertTrue(build.contains("\"linux-x64\" to (\"slipstream-client-v0.1.1-linux-x86_64\" to \"77e8b639e2429cf5f84e35898eb6f06bd43a81e0637eccdfbb28307b60cbcaa3\")"))
        assertTrue(build.contains("\"linux-arm64\" to (\"slipstream-client-v0.1.1-linux-arm64\" to \"bdd74b6d619b82c5da56143b4708ab9aaf9769b8cbd435ec3eaf20c3efd197f5\""))
        // Патч не должен содержать машинных путей
        val patch = java.io.File(scripts, "slipstream-hydra.patch").readText()
        assertFalse(patch.contains("E:/Git") || patch.contains("E:\\\\Git"), "в патче остался локальный путь")
        // 0.8.7, аудит ПК: в UI ПК не должно остаться устаревшего «работает только в Hydra для Linux» (Windows поддерживается)
        val myServers = listOf(
            java.io.File(root, "desktop/src/main/kotlin/ru/gidravpn/hydra/desktop/ui/MyServersScreen.kt"),
            java.io.File(root, "desktop/src/proEdition/kotlin/ru/gidravpn/hydra/desktop/ui/MyServersScreen.kt"),
        ).first { it.exists() }.readText()
        assertFalse("только (из |в )?Hydra для Linux".toRegex().containsMatchIn(myServers), "в MyServersScreen.kt осталось утверждение, что Slipstream только для Linux")
    }

    // --- свой сервер

    private val spec = SlipstreamServerSpec("tunnel.example.com", 5201)
    private val steps = SlipstreamServerPanel.installSteps("amd64", 22, "ufw", spec)
    private fun step(id: String) = steps.single { it.id == id }

    @Test
    fun `spec - domain is normalised, port from 1024 to 65535 except 53`() {
        assertEquals("tunnel.example.com", SlipstreamServerSpec.create("  Tunnel.Example.COM. ").domain)
        assertEquals(SlipstreamServerSpec.DEFAULT_SOCKS_PORT, SlipstreamServerSpec.create("tunnel.example.com").socksPort)
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("") }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("localhost") }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("https://tunnel.example.com") }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("tunnel.example.com", 53) }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("tunnel.example.com", 1023) }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerSpec.create("tunnel.example.com", 65536) }
        assertEquals(spec, SlipstreamServerSpec.fromJson(spec.toJson()))
        assertNull(SlipstreamServerSpec.fromJson(JSONObject().put("domain", "bad host")))
    }

    @Test
    fun `install order is fixed - hash first, then first run, services last`() {
        val ids = steps.map { it.id }
        assertEquals(listOf(
            "slip-os", "slip-arch", "slip-exists", "slip-tools", "slip-fetch-server", "slip-install-server", "slip-fetch-microsocks",
            "slip-build-microsocks", "slip-cert", "slip-units", "slip-socks", "slip-resolved", "slip-service", "slip-fw", "slip-dir", "slip-state", "slip-mark",
        ), ids)
        fun at(id: String) = ids.indexOf(id)
        assertTrue(at("slip-fetch-server") < at("slip-install-server"), "бинарник запускается только после сверки SHA-256")
        assertTrue(at("slip-fetch-microsocks") < at("slip-build-microsocks"))
        assertTrue(at("slip-cert") < at("slip-units") && at("slip-units") < at("slip-socks") && at("slip-socks") < at("slip-service"))
        assertTrue(at("slip-service") < at("slip-mark"), "метка «поставила Hydra» — только работающей службы")
        assertEquals("slip-mark", ids.last())
    }

    @Test
    fun `server is downloaded from the pinned release and checked before anything runs`() {
        val sha = assertNotNull(SlipstreamServerPanel.pinnedSha256("amd64"))
        assertEquals(64, sha.length)
        assertEquals("505f1809bc9feb682d2eb5716232c5aed0fcd34344ea1194b684629f1b7cbab8", sha)
        assertEquals("03a7e2b1fba5428f3bfee4b7a0c6ef58b044ea89b221cc8d13d72482a2bb586e", SlipstreamServerPanel.pinnedSha256("arm64"))
        assertNull(SlipstreamServerPanel.pinnedSha256("armv7"))
        assertEquals("slipstream-server-v0.1.1-linux-x86_64", SlipstreamServerPanel.binaryName("amd64"))
        assertEquals("slipstream-server-v0.1.1-linux-arm64", SlipstreamServerPanel.binaryName("arm64"))
        assertEquals("https://github.com/EndPositive/slipstream/releases/download/v0.1.1/slipstream-server-v0.1.1-linux-x86_64", SlipstreamServerPanel.releaseUrl("amd64"))
        assertEquals("https://github.com/EndPositive/slipstream/releases/download/v0.1.1/slipstream-server-v0.1.1-linux-arm64", SlipstreamServerPanel.releaseUrl("arm64"))
        val fetch = step("slip-fetch-server").command!!
        assertTrue(SlipstreamServerPanel.releaseUrl("amd64") in fetch && sha in fetch && "sha256sum" in fetch, fetch)
        // первый запуск (--help) — в следующем шаге, не в шаге загрузки; до сверки хеша бинарник нигде не запускается
        assertFalse("--help" in fetch && fetch.indexOf("--help") < fetch.indexOf("sha256sum"), fetch)
        assertTrue(step("slip-install-server").command!!.contains("${SlipstreamServerPanel.BIN} --help"))
        assertEquals("rm -f /tmp/.hydra-slipstream-server", step("slip-fetch-server").rollback)
    }

    @Test
    fun `microsocks is built from the pinned source archive`() {
        val sha = assertNotNull(SlipstreamServerPanel.microsocksSha256())
        assertEquals(64, sha.length)
        val fetch = step("slip-fetch-microsocks").command!!
        assertTrue(SlipstreamServerPanel.microsocksUrl() in fetch && sha in fetch && "sha256sum" in fetch, fetch)
        assertEquals("https://github.com/rofl0r/microsocks/archive/98421a21c4adc4c77c0cf3a5d650cc28ad3e0107.tar.gz", SlipstreamServerPanel.microsocksUrl())
        val build = step("slip-build-microsocks").command!!
        assertTrue(build.contains("make") && build.contains("install -m 755") && build.contains(SlipstreamServerPanel.SOCKS_BIN), build)
    }

    @Test
    fun `nothing in the plan uses flags missing from the release`() {
        val commands = steps.mapNotNull { it.command }
        assertTrue(commands.none { it.contains("--dns-listen-address") })
        assertTrue(commands.none { it.contains("slipstream-client") }, "сервер ставит только slipstream-server")
    }

    @Test
    fun `installation refuses unknown arch, ssh port clash and missing pins`() {
        assertFailsWith<IllegalArgumentException> { SlipstreamServerPanel.installSteps("armv7", 22, "ufw", spec) }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerPanel.installSteps("amd64", 0, "ufw", spec) }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerPanel.installSteps("amd64", 5201, "ufw", spec) }
        assertFailsWith<IllegalArgumentException> { SlipstreamServerPanel.installSteps("amd64", 22, "ufw", SlipstreamServerSpec("bad", 5201)) }
        // без закреплённого хеша ничего не скачивается и не запускается
        for ((repo, ref, file, expected) in listOf(
            listOf(SlipstreamServerPanel.REPO, SlipstreamServerPanel.VERSION, SlipstreamServerPanel.binaryName("amd64"), "binary SHA-256 not configured"),
            listOf(SlipstreamServerPanel.MICROSOCKS_REPO, SlipstreamServerPanel.MICROSOCKS_REF, SlipstreamServerPanel.MICROSOCKS_ARCHIVE, "source SHA-256 not configured"),
        )) {
            val f = ScriptPins::class.java.getDeclaredField("SHA256").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val m = f.get(ScriptPins) as MutableMap<String, String>
            val k = "$repo@$ref/$file"
            val saved = m.remove(k)
            val msg = try { SlipstreamServerPanel.installSteps("amd64", 22, "ufw", spec); null } catch (e: IllegalArgumentException) { e.message } finally { if (saved != null) m[k] = saved }
            assertTrue(msg.orEmpty().startsWith(expected), msg)
        }
    }

    @Test
    fun `port 53 udp is opened in the firewall only when asked`() {
        assertTrue(SlipstreamServerPanel.installSteps("amd64", 22, "none", spec).none { it.id == "slip-fw" })
        assertTrue(step("slip-fw").command!!.contains("53/udp"))
        assertEquals("slip-service", steps[steps.indexOfFirst { it.id == "slip-fw" } - 1].id, "файрвол открывается после запуска обеих служб")
    }

    @Test
    fun `client link for my servers points at the server itself`() {
        val link = assertNotNull(SlipstreamServerPanel.clientLink("My VPS", "203.0.113.7", spec))
        assertEquals("slipstream://tunnel.example.com@203.0.113.7?cc=bbr&socks=5201#My%20VPS", link)
        val p = assertNotNull(SlipstreamLink.parse(link))
        assertEquals("203.0.113.7", p.address)
        assertEquals(53, p.port)
        assertEquals("tunnel.example.com", p.uuidOrPassword)
    }

    @Test
    fun `uninstall, status and wipe`() {
        val st = ServerOps.parseStatus("SLIPSTREAM=1\nSLIPSTREAM_MARK=1\nSLIPSTREAM_STATE=active\n---END")
        assertTrue(st.slipstreamInstalled && st.slipstreamByHydra && st.slipstreamState == "active")
        assertFalse(ServerOps.parseStatus("SLIPSTREAM=0\nSLIPSTREAM_MARK=0\n---END").let { it.slipstreamInstalled || it.slipstreamByHydra })
        assertTrue(ServerOps.statusCommand().contains("SLIPSTREAM_STATE="))
        val cmd = SlipstreamServerPanel.uninstallCommand()
        assertTrue(cmd.contains("disable --now ${SlipstreamServerPanel.SERVICE}") && cmd.contains("disable --now ${SlipstreamServerPanel.SOCKS_SERVICE}"), cmd)
        assertTrue(cmd.contains("rm -f ${SlipstreamServerPanel.BIN} ${SlipstreamServerPanel.SOCKS_BIN}"), cmd)
        assertTrue(cmd.contains("rm -rf ${SlipstreamServerPanel.CONFIG_DIR}") && cmd.contains("rm -f ${SlipstreamServerPanel.MARK} ${SlipstreamServerPanel.STATE}"), cmd)
        assertTrue(cmd.indexOf(SlipstreamServerPanel.CONFIG_DIR) > cmd.indexOf("disable --now"), "файлы удаляются после остановки служб")
        assertTrue(cmd.contains(SlipstreamServerPanel.RESOLVED_CONF), "слушатель systemd-resolved возвращается")
        assertEquals(listOf("slip-remove", "slip-fw-close"), SlipstreamServerPanel.uninstallSteps().map { it.id })
        assertTrue(ServerOps.wipeSteps().any { it.id == "wipe-slipstream" && it.command!!.contains(cmd) })
        assertEquals("systemctl restart ${SlipstreamServerPanel.SOCKS_SERVICE}; systemctl restart ${SlipstreamServerPanel.SERVICE} && systemctl is-active ${SlipstreamServerPanel.SERVICE}",
            SlipstreamServerPanel.restartCommand())
    }

    // --- петлевой переходник и готовность туннеля (фейковые локальные сокеты)

    /** Фейковый слушатель клиента: на первый байт отвечает [reply] и держит соединение, пока его не закроет клиент ([reply] = null — молчит). */
    private fun fakeListener(reply: ByteArray? = byteArrayOf(5, 0)): ServerSocket {
        val server = ServerSocket(0, 16, LoopbackForwarder.LOOPBACK)
        thread(isDaemon = true, name = "fake-slipstream-listener") {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (_: IOException) { break }
                thread(isDaemon = true, name = "fake-slipstream-conn") {
                    s.use {
                        try {
                            val input = it.getInputStream()
                            if (input.read() >= 0 && reply != null) it.getOutputStream().apply { write(reply); flush() }
                            while (input.read() >= 0) { /* соединение открыто, пока его не закроет клиент */ }
                        } catch (_: IOException) {
                            // соединение закрыл клиент
                        }
                    }
                }
            }
        }
        return server
    }

    /** Приветствие SOCKS5 без авторизации; null — ответа нет. */
    private fun greet(port: Int, timeoutMs: Int = 3_000): ByteArray? = runCatching {
        Socket(Proxy.NO_PROXY).use { s ->
            s.soTimeout = timeoutMs
            s.connect(InetSocketAddress(LoopbackForwarder.LOOPBACK, port), timeoutMs)
            s.getOutputStream().write(byteArrayOf(5, 1, 0))
            val r = ByteArray(2)
            var n = 0
            while (n < 2) {
                val c = s.getInputStream().read(r, n, 2 - n)
                if (c < 0) break
                n += c
            }
            if (n == 2) r else null
        }
    }.getOrNull()

    private fun assertClosed(port: Int) {
        assertFailsWith<IOException> { Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress(LoopbackForwarder.LOOPBACK, port), 1_000) } }
    }

    @Test
    fun `forwarder passes the socks5 greeting to the client listener byte for byte`() {
        val fake = fakeListener()
        LoopbackForwarder(0, fake.localPort).use { f ->
            assertNotEquals(0, f.port)
            assertContentEquals(byteArrayOf(5, 0), greet(f.port))
            assertContentEquals(byteArrayOf(5, 0), greet(f.port), "второе соединение тоже доходит")
        }
        fake.close()
    }

    @Test
    fun `forwarder serves many connections at once - an open one does not block the next`() {
        val fake = fakeListener()
        try {
            LoopbackForwarder(0, fake.localPort).use { f ->
                // первое соединение остаётся открытым: sing-box держит такие открытыми сколько угодно долго
                val held = Socket(Proxy.NO_PROXY).apply { soTimeout = 3_000; connect(InetSocketAddress(LoopbackForwarder.LOOPBACK, f.port), 3_000) }
                try {
                    held.getOutputStream().write(byteArrayOf(5, 1, 0))
                    val r = ByteArray(2)
                    assertEquals(2, held.getInputStream().read(r))
                    assertContentEquals(byteArrayOf(5, 0), r)
                    assertEquals(1, f.connections)
                    // пока первое открыто, второе и третье должны проходить без задержки
                    val t0 = System.nanoTime()
                    assertContentEquals(byteArrayOf(5, 0), greet(f.port), "второе соединение не ждёт первого")
                    assertContentEquals(byteArrayOf(5, 0), greet(f.port))
                    assertTrue(System.nanoTime() - t0 < 2_000_000_000L, "открытое соединение не должно блокировать приём новых")
                    // закрытые greet-соединения уже освобождаются, открытое — на учёте
                    assertTrue(f.connections in 1..3, "открытое соединение должно быть на учёте: ${f.connections}")
                } finally {
                    held.close()
                }
                // закрытые соединения перестают учитываться
                var waited = 0
                while (f.connections != 0 && waited < 5_000) { Thread.sleep(50); waited += 50 }
                assertEquals(0, f.connections)
            }
        } finally {
            fake.close()
        }
    }

    @Test
    fun `forwarder listens on the loopback only and closes with the session`() {
        val fake = fakeListener()
        val f = LoopbackForwarder(0, fake.localPort)
        assertTrue(f.boundTo!!.isLoopbackAddress, "переходник слушает только на петле: ${f.boundTo}")
        val port = f.port
        f.close()
        fake.close()
        assertClosed(port)
        f.close()   // повторное закрытие безопасно
    }

    @Test
    fun `forwarder binds the requested port`() {
        val taken = ServerSocket(0, 1, LoopbackForwarder.LOOPBACK)
        val port = taken.localPort
        taken.close()
        val fake = fakeListener()
        LoopbackForwarder(port, fake.localPort).use { assertEquals(port, it.port) }
        fake.close()
    }

    @Test
    fun `tunnel is ready once socks5 answers through the forwarder`() {
        val fake = fakeListener()
        LoopbackForwarder(0, fake.localPort).use { f ->
            assertTrue(slipstreamTunnelReady(f.port, 5_000) { true })
        }
        fake.close()
    }

    @Test
    fun `tunnel is not ready while the listener accepts but nothing answers`() {
        val fake = fakeListener(reply = null)
        try {
            LoopbackForwarder(0, fake.localPort).use { f ->
                val t0 = System.nanoTime()
                assertFalse(slipstreamTunnelReady(f.port, 800) { true })
                assertTrue(System.nanoTime() - t0 < 4_000_000_000L, "ожидание должно закончиться по таймауту")
            }
        } finally {
            fake.close()
        }
    }

    @Test
    fun `dead client ends the wait at once`() {
        val free = ServerSocket(0, 1, LoopbackForwarder.LOOPBACK)
        val port = free.localPort
        free.close()
        val t0 = System.nanoTime()
        assertFalse(slipstreamTunnelReady(port, 30_000) { false })
        assertTrue(System.nanoTime() - t0 < 1_000_000_000L, "если клиент вышел, ждать нечего")
    }

    @Test
    fun `client journal keeps only useful lines`() {
        assertFalse(slipstreamUsefulLine("[abc123:7] wakeup / activate: stream"))
        assertFalse(slipstreamUsefulLine("Accepted connection from 127.0.0.1"))
        assertFalse(slipstreamUsefulLine("   "))
        assertFalse(slipstreamUsefulLine(""))
        assertTrue(slipstreamUsefulLine("resolver 1.1.1.1:53 connected"))
    }

    @Test
    fun `sidecar - client behind the forwarder, readiness by probe, forwarder attached to the session`() {
        val fake = fakeListener()
        val attached = mutableListOf<AutoCloseable>()
        try {
            val (sc, f) = slipstreamSidecar(profile(), java.io.File("slipstream-client"), fake.localPort, 0) { attached += it }
            assertTrue(attached.single() === f, "переходник закрывается вместе с сеансом")
            assertEquals("Slipstream", sc.name)
            assertEquals(SlipstreamArgs.build(profile(), fake.localPort), sc.args)
            assertEquals(f.port, sc.socksPort, "sing-box ходит в переходник, а не в слушатель клиента")
            assertTrue(sc.secrets.isEmpty())
            assertTrue(sc.readyCheck!!(sc.socksPort, 5_000) { true })
            assertNull(sc.logLine!!("[1:2] wakeup"))
            assertEquals("ready", sc.logLine!!("ready"))
        } finally {
            fake.close()
            attached.forEach { it.close() }
        }
    }

    @Test
    fun `sidecar is not built without a domain and leaves no listener behind`() {
        val attached = mutableListOf<AutoCloseable>()
        assertFailsWith<IllegalArgumentException> {
            slipstreamSidecar(profile().copy(uuidOrPassword = ""), java.io.File("x"), 1, 0) { attached += it }
        }
        assertTrue(attached.isEmpty())
    }
}
