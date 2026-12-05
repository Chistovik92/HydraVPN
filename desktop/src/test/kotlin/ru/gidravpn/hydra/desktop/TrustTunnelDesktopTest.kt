package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.routing.RouteKind
import ru.gidravpn.hydra.data.routing.RouteRule
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.routing.withVia
import ru.gidravpn.hydra.data.subscription.TrustTunnelArgs
import ru.gidravpn.hydra.desktop.core.CoreRunner
import ru.gidravpn.hydra.desktop.core.CoreRuntime
import ru.gidravpn.hydra.desktop.core.Sidecar
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Не порт приложения по умолчанию: 2080 занят, пока на машине разработчика подключена настоящая Hydra (0.8.5-rc1). */
private const val TEST_PROXY_PORT = 21080

class TrustTunnelDesktopTest {
    private val certificate = "-----BEGIN CERTIFICATE-----\nMIIB-test\n-----END CERTIFICATE-----\n"
    private val trustTunnel = ServerProfile(
        id = 2, name = "TT", protocolId = Protocol.TRUSTTUNNEL.id, address = "2001:db8::1", port = 443,
        transport = "h3", sni = "sni.example.com", uuidOrPassword = "user:password",
        extra = JSONObject().put("certificate", certificate).put("dns_upstreams", listOf("1.1.1.1")).toString(),
    )

    @Test fun `sidecar embeds escaped pem in protected toml without a separate certificate file`() {
        val dir = Files.createTempDirectory("hydra-tt").toFile()
        val exe = File(dir, "trusttunnel-test").apply { writeText("test") }
        try {
            val sc = TrustTunnelDesktop.sidecar(trustTunnel, 15443, exe, dir)
            val toml = File(dir, "trusttunnel-15443.toml")
            val text = toml.readText()

            assertEquals("TrustTunnel", sc.name)
            assertEquals(exe, sc.exe)
            assertEquals(15443, sc.socksPort)
            assertEquals(60_000, sc.readyTimeoutMs)
            assertEquals(TrustTunnelArgs.processArgs(toml.absolutePath), sc.args)
            assertEquals(listOf(toml), sc.secrets)
            assertEquals(TrustTunnelArgs.buildToml(TrustTunnelArgs.toConfig(trustTunnel), 15443), text)
            assertTrue("address = \"127.0.0.1:15443\"" in text)
            assertTrue("certificate = \"-----BEGIN CERTIFICATE-----\\nMIIB-test\\n-----END CERTIFICATE-----\\n\"" in text)
            assertFalse(File(dir, "trusttunnel-15443.pem").exists())
            assertFalse(dir.absolutePath in text.substringAfter("certificate = ").substringBefore('\n'), "certificate содержит PEM, а не путь")
            if (Platform.os != Os.WINDOWS) {
                assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(toml.toPath()))
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `sidecar without certificate registers only toml`() {
        val dir = Files.createTempDirectory("hydra-tt").toFile()
        try {
            val sc = TrustTunnelDesktop.sidecar(trustTunnel.copy(extra = "{}"), 15444, File(dir, "client"), dir)
            assertEquals(listOf(File(dir, "trusttunnel-15444.toml")), sc.secrets)
            assertFalse(File(dir, "trusttunnel-15444.pem").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun `failed sidecar preparation removes temporary toml and never writes a pem file`() {
        val dir = Files.createTempDirectory("hydra-tt").toFile()
        try {
            File(dir, "trusttunnel-15445.toml").mkdir()
            File(dir, "trusttunnel-15445.toml/blocker").writeText("keep target non-empty")
            assertFailsWith<Exception> { TrustTunnelDesktop.sidecar(trustTunnel, 15445, File(dir, "client"), dir) }
            assertFalse(File(dir, "trusttunnel-15445.toml.tmp").exists())
            assertFalse(File(dir, "trusttunnel-15445.pem").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun `failed sidecar preparation reports an undeleted temporary toml`() {
        val dir = Files.createTempDirectory("hydra-tt-tmp-cleanup").toFile()
        try {
            val tmp = File(dir, "trusttunnel-15446.toml.tmp").apply { mkdir() }
            File(tmp, "blocker").writeText("keep temp non-empty")
            val error = assertFailsWith<Exception> {
                TrustTunnelDesktop.sidecar(trustTunnel, 15446, File(dir, "client"), dir)
            }
            assertTrue(error.message.orEmpty().contains("отключение не завершено"), error.message)
            assertTrue(error.message.orEmpty().contains(tmp.name), error.message)
            assertTrue(tmp.isDirectory)
        } finally { dir.deleteRecursively() }
    }

    @Test fun `crash cleanup removes trusttunnel toml secrets but not unrelated files`() {
        val dir = Files.createTempDirectory("hydra-tt-stale").toFile()
        try {
            val stale = listOf("trusttunnel-1.toml", "trusttunnel-1.toml.tmp")
                .map { File(dir, it).apply { writeText("secret") } }
            val unrelated = File(dir, "trusttunnel-notes.txt").apply { writeText("keep") }

            CoreRunner.cleanupStaleSecrets(dir)

            assertTrue(stale.none { it.exists() })
            assertTrue(unrelated.isFile)
        } finally { dir.deleteRecursively() }
    }

    private class FakeCore : CoreRuntime {
        @Volatile override var isAlive = false
        @Volatile override var hasOwnedProcesses = false
        @Volatile override var hasOwnedListeners = false
        val started = CountDownLatch(1)
        var startCalls = 0
        var config: JSONObject? = null
        var sidecar: Sidecar? = null
        var extras: List<Sidecar> = emptyList()
        @Volatile var stopAction: (() -> CoreRunner.StopResult)? = null
        override fun attachInProcess(c: AutoCloseable) = Unit
        override fun start(session: Int, configJson: String, mode: ConnectionMode, xrayConfig: String?, xraySocksPort: Int, sidecar: Sidecar?, extraSidecars: List<Sidecar>) {
            startCalls++
            config = JSONObject(configJson)
            this.sidecar = sidecar
            extras = extraSidecars
            started.countDown()
        }
        override fun stop() = stopAction?.invoke() ?: CoreRunner.StopResult(emptyList())
        override fun abortStart() = Unit
    }

    private fun controller(
        scope: CoroutineScope,
        core: FakeCore,
        profiles: List<ServerProfile>,
        selected: Long,
        routes: RouteConfig = RouteConfig(),
        runDir: File,
        failFactory: Boolean = false,
        autoReconnect: Boolean = false,
        available: Boolean = true,
        factory: ((ServerProfile, Int) -> Sidecar)? = null,
    ): AppController {
        val base = DesktopSettings(
            selectedServerId = selected, setSystemProxy = false, autoReconnect = autoReconnect, appThroughVpn = false,
            proxyPort = TEST_PROXY_PORT,
            checkUpdates = false, singBoxEnabled = profiles.first { it.id == selected }.protocol != Protocol.TRUSTTUNNEL,
            xrayEnabled = false, olcRtcEnabled = false, openFluxEnabled = false,
        )
        val settings = base.copy(routing = base.routing.copy(routes = routes))
        val file = File(runDir, "state.json")
        Store(file).save(HydraState(servers = profiles, settings = settings))
        return AppController(
            scope = scope, store = Store(file), background = false, coreFactory = { _, _ -> core },
            restoreSystemProxyAction = {},
            trustTunnelAvailability = { available },
            trustTunnelFactory = factory ?: { profile, port ->
                if (failFactory) error("TrustTunnel test binary is mandatory")
                TrustTunnelDesktop.sidecar(profile, port, File(runDir, "trusttunnel-test"), runDir)
            },
        )
    }

    private fun await(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    @Test fun `missing trusttunnel binary blocks selection and connect without affecting other engines`() {
        val dir = Files.createTempDirectory("hydra-tt-unavailable").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val main = ServerProfile(id = 1, name = "main", protocolId = "vless", address = "main.example.com", port = 443,
            uuidOrPassword = "11111111-2222-3333-4444-555555555555")
        try {
            val c = controller(scope, core, listOf(main, trustTunnel), selected = 2, runDir = dir, available = false)
            val settings = c.ui.value.data.settings
            c.setEngine(EngineToggles.Kind.TRUSTTUNNEL, false)
            assertEquals(settings, c.ui.value.data.settings, "TrustTunnel has no independent engine toggle")

            c.connect()
            await { c.ui.value.message != null }
            assertEquals(0, core.startCalls)
            c.select(1)
            assertEquals(1L, c.ui.value.data.settings.selectedServerId, "other engines remain selectable")
            c.select(2)
            assertEquals(1L, c.ui.value.data.settings.selectedServerId, "TrustTunnel cannot be selected without its binary")

            c.updateSettings { it.copy(singBoxEnabled = true) }
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS), c.ui.value.statusText)
            assertEquals(1, core.startCalls)
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `failed trusttunnel secret cleanup blocks reconnect and shutdown retries`() {
        val dir = Files.createTempDirectory("hydra-tt-reconnect-cleanup").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        var secret: File? = null
        core.stopAction = {
            CoreRunner.runCleanupSteps(listOf("stale TrustTunnel secrets" to { CoreRunner.cleanupStaleSecrets(dir) }))
        }
        try {
            val c = controller(scope, core, listOf(trustTunnel), selected = 2, runDir = dir, autoReconnect = true, factory = { _, port ->
                File(dir, "trusttunnel-$port.toml").apply {
                    mkdir()
                    resolve("blocker").writeText("keep the directory non-empty")
                    secret = this
                }.let { directory ->
                    Sidecar("TrustTunnel", File(dir, "trusttunnel-test"), emptyList(), port, secrets = listOf(directory))
                }
            })
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS), c.ui.value.statusText)
            c.previewState { it.copy(status = Status.CONNECTED) }

            c.onCoreExit(sessionId = 1, code = 1, core = "TrustTunnel")
            await { c.ui.value.statusText.contains("Отключение не завершено") }
            assertTrue(c.ui.value.statusText.contains(secret!!.name), c.ui.value.statusText)
            assertEquals(1, core.startCalls, "reconnect must remain blocked after failed secret cleanup")

            c.connect()
            Thread.sleep(100)
            assertEquals(1, core.startCalls, "a new session must remain fail-closed")
            File(secret, "blocker").delete()
            assertTrue(c.shutdown(), c.ui.value.statusText)
            assertFalse(secret!!.exists(), "shutdown must retry the retained stale secret")
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `preparation failure reports undeleted trusttunnel secret and shutdown retries`() {
        val dir = Files.createTempDirectory("hydra-tt-preparation-cleanup").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val second = trustTunnel.copy(id = 3, name = "route TT")
        val routes = RouteConfig(rules = listOf(RouteRule(RouteKind.PROCESS, "example.exe", RouteTarget.node(3))))
        var factoryCalls = 0
        var secret: File? = null
        try {
            val c = controller(scope, core, listOf(trustTunnel, second), selected = 2, routes = routes, runDir = dir, factory = { _, port ->
                factoryCalls++
                if (factoryCalls > 1) error("later route preparation failed")
                File(dir, "trusttunnel-$port.toml").apply {
                    mkdir()
                    resolve("blocker").writeText("keep the directory non-empty")
                    secret = this
                }.let { directory ->
                    Sidecar("TrustTunnel", File(dir, "trusttunnel-test"), emptyList(), port, secrets = listOf(directory))
                }
            })
            c.connect()
            await { c.ui.value.status == Status.ERROR }
            assertTrue(c.ui.value.statusText.contains("Отключение не завершено"), c.ui.value.statusText)
            assertTrue(c.ui.value.statusText.contains(secret!!.name), c.ui.value.statusText)
            assertEquals(0, core.startCalls)

            c.connect()
            Thread.sleep(100)
            assertEquals(2, factoryCalls, "failed prepared-secret cleanup must block another session")
            core.stopAction = {
                CoreRunner.runCleanupSteps(listOf("stale TrustTunnel secrets" to { CoreRunner.cleanupStaleSecrets(dir) }))
            }
            File(secret, "blocker").delete()
            assertTrue(c.shutdown(), c.ui.value.statusText)
            assertFalse(secret!!.exists())
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `controller starts trusttunnel sidecar before sing-box socks bridge`() {
        val dir = Files.createTempDirectory("hydra-tt-controller").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        try {
            val c = controller(scope, core, listOf(trustTunnel), selected = 2, runDir = dir)
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS), c.ui.value.statusText)

            val sc = assertNotNull(core.sidecar)
            assertEquals("TrustTunnel", sc.name)
            assertEquals(TrustTunnelArgs.processArgs(File(dir, "trusttunnel-${sc.socksPort}.toml").absolutePath), sc.args)
            val proxy = core.config!!.getJSONArray("outbounds").let { out ->
                (0 until out.length()).map { out.getJSONObject(it) }.single { it.optString("tag") == "proxy" }
            }
            assertEquals("socks", proxy.getString("type"))
            assertEquals(sc.socksPort, proxy.getInt("server_port"))
            assertEquals("127.0.0.1", proxy.getString("server"))
            assertTrue(sc.secrets.all { it.isFile })
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `trusttunnel route node is a required socks sidecar`() {
        val main = ServerProfile(id = 1, name = "main", protocolId = "vless", address = "main.example.com", port = 443,
            uuidOrPassword = "11111111-2222-3333-4444-555555555555")
        val routes = RouteConfig(rules = listOf(RouteRule(RouteKind.PROCESS, "example.exe", RouteTarget.node(2))))
        val dir = Files.createTempDirectory("hydra-tt-route").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        try {
            val c = controller(scope, core, listOf(main, trustTunnel), selected = 1, routes = routes, runDir = dir)
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS), c.ui.value.statusText)
            val node = assertNotNull(core.extras.singleOrNull())
            assertEquals("TrustTunnel", node.name)
            val outbound = core.config!!.getJSONArray("outbounds").let { out ->
                (0 until out.length()).map { out.getJSONObject(it) }.single { it.optString("tag") == "node-2" }
            }
            assertEquals("socks", outbound.getString("type"))
            assertEquals(node.socksPort, outbound.getInt("server_port"))
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `trusttunnel route node with missing upstream fails closed`() {
        val main = ServerProfile(id = 1, name = "main", protocolId = "vless", address = "main.example.com", port = 443,
            uuidOrPassword = "11111111-2222-3333-4444-555555555555")
        val chained = withVia(trustTunnel, RouteTarget.node(404))
        val routes = RouteConfig(rules = listOf(RouteRule(RouteKind.PROCESS, "example.exe", RouteTarget.node(2))))
        val dir = Files.createTempDirectory("hydra-tt-route-missing-upstream").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        try {
            val c = controller(scope, core, listOf(main, chained), selected = 1, routes = routes, runDir = dir)
            c.connect()
            await { c.ui.value.status == Status.ERROR }
            assertTrue(c.ui.value.statusText.contains("явная цепочка"), c.ui.value.statusText)
            assertEquals(0, core.startCalls, "a missing upstream must not turn into a direct TrustTunnel route")
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `unchainable route node cannot silently bypass trusttunnel upstream`() {
        val main = ServerProfile(id = 1, name = "main", protocolId = "vless", address = "main.example.com", port = 443,
            uuidOrPassword = "11111111-2222-3333-4444-555555555555")
        val unchainable = withVia(ServerProfile(
            id = 3, name = "UDP node", protocolId = Protocol.HYSTERIA2.id, address = "udp.example.com", port = 443,
            uuidOrPassword = "secret", sni = "udp.example.com",
        ), RouteTarget.node(2))
        val routes = RouteConfig(rules = listOf(RouteRule(RouteKind.PROCESS, "example.exe", RouteTarget.node(3))))
        val dir = Files.createTempDirectory("hydra-tt-route-unchainable").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        try {
            val c = controller(scope, core, listOf(main, trustTunnel, unchainable), selected = 1, routes = routes, runDir = dir)
            c.connect()
            await { c.ui.value.status == Status.ERROR }
            assertTrue(c.ui.value.statusText.contains("явная цепочка"), c.ui.value.statusText)
            assertEquals(0, core.startCalls, "an unapplied detour must not bypass the TrustTunnel upstream")
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun `failed trusttunnel route sidecar cannot silently fall back`() {
        val main = ServerProfile(id = 1, name = "main", protocolId = "vless", address = "main.example.com", port = 443,
            uuidOrPassword = "11111111-2222-3333-4444-555555555555")
        val routes = RouteConfig(rules = listOf(RouteRule(RouteKind.PROCESS, "example.exe", RouteTarget.node(2))))
        val dir = Files.createTempDirectory("hydra-tt-route-fail").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        try {
            val c = controller(scope, core, listOf(main, trustTunnel), selected = 1, routes = routes, runDir = dir, failFactory = true)
            c.connect()
            val deadline = System.currentTimeMillis() + 5_000
            while (c.ui.value.status != Status.ERROR && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertEquals(Status.ERROR, c.ui.value.status)
            assertTrue(c.ui.value.statusText.contains("mandatory"), c.ui.value.statusText)
            assertEquals(0, core.startCalls)
        } finally { scope.cancel(); dir.deleteRecursively() }
    }
}
