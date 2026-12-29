package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.tgws.TgWsPreset
import ru.gidravpn.hydra.desktop.core.CoreRunner
import ru.gidravpn.hydra.desktop.core.CoreRuntime
import ru.gidravpn.hydra.desktop.core.Sidecar
import ru.gidravpn.hydra.desktop.core.WindowsPptp
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Не порт приложения по умолчанию: 2080 занят, пока на машине разработчика подключена настоящая Hydra (0.8.5-rc1). */
private const val TEST_PROXY_PORT = 21080

class DesktopControllerLifecycleTest {
    private class FakeCore : CoreRuntime {
        @Volatile override var isAlive: Boolean = false
        @Volatile override var hasOwnedProcesses: Boolean = false
        @Volatile override var hasOwnedListeners: Boolean = false
        @Volatile var stopResult = CoreRunner.StopResult(emptyList())
        val started = CountDownLatch(1)
        val startCalls = AtomicInteger()
        val stopCalls = AtomicInteger()
        @Volatile var lastMode: ConnectionMode? = null
        @Volatile var startAction: (() -> Unit)? = null
        @Volatile var exitCallback: ((Int, Int, String) -> Unit)? = null

        override fun attachInProcess(c: AutoCloseable) = error("unexpected in-process listener in this test")

        override fun start(
            session: Int,
            configJson: String,
            mode: ConnectionMode,
            xrayConfig: String?,
            xraySocksPort: Int,
            sidecar: Sidecar?,
            extraSidecars: List<Sidecar>,
        ) {
            lastMode = mode
            startCalls.incrementAndGet()
            started.countDown()
            startAction?.invoke()
        }

        override fun stop(): CoreRunner.StopResult {
            stopCalls.incrementAndGet()
            return stopResult
        }

        override fun abortStart() = Unit
    }

    private class FakePptp : PptpRuntime {
        @Volatile override var active: Boolean = false
        @Volatile var connected: Boolean = false
        val connectStarted = CountDownLatch(1)
        val releaseConnect = CountDownLatch(1)
        val connectCalls = AtomicInteger()
        val disconnectCalls = AtomicInteger()
        @Volatile var blockConnect: Boolean = false

        override fun connect(p: ServerProfile): Result<Unit> = runCatching {
            connectCalls.incrementAndGet()
            connectStarted.countDown()
            if (blockConnect) check(releaseConnect.await(5, TimeUnit.SECONDS)) { "test connect was not released" }
            active = true
            connected = true
        }

        override fun disconnect() {
            disconnectCalls.incrementAndGet()
            connected = false
            active = false
        }

        override fun isConnected(): Boolean = connected
    }

    private val vless = ServerProfile(
        id = 1,
        name = "test",
        protocolId = "vless",
        address = "example.com",
        port = 443,
        uuidOrPassword = "11111111-2222-3333-4444-555555555555",
    )

    private fun settings() = DesktopSettings(
        selectedServerId = 1,
        proxyPort = TEST_PROXY_PORT,
        setSystemProxy = false,
        autoReconnect = false,
        appThroughVpn = false,
        checkUpdates = false,
    )

    private fun controller(
        scope: CoroutineScope,
        core: FakeCore,
        profile: ServerProfile = vless,
        settings: DesktopSettings = settings(),
        startupCleanup: (() -> Unit)? = null,
        restoreProxy: () -> Unit = {},
        pptp: PptpRuntime = FakePptp(),
        proxyEngaged: () -> Boolean = { false },
    ): AppController {
        val file = File.createTempFile("hydra-controller-lifecycle", ".json").apply { deleteOnExit(); delete() }
        Store(file).save(HydraState(servers = listOf(profile), settings = settings))
        return AppController(
            scope = scope,
            store = Store(file),
            background = false,
            coreFactory = { _, exit -> core.apply { exitCallback = exit } },
            startupCleanupAction = startupCleanup,
            restoreSystemProxyAction = restoreProxy,
            systemProxyEngaged = proxyEngaged,
            pptpRuntime = pptp,
        )
    }

    private fun await(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    @Test fun connectWaitsForStartupCleanupAndKeepsPendingEditsForNextSession() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val cleanupStarted = CountDownLatch(1)
        val releaseCleanup = CountDownLatch(1)
        val c = controller(scope, core, startupCleanup = {
            cleanupStarted.countDown()
            check(releaseCleanup.await(5, TimeUnit.SECONDS))
        })
        try {
            c.connect()
            assertTrue(cleanupStarted.await(2, TimeUnit.SECONDS))
            assertFalse(core.started.await(150, TimeUnit.MILLISECONDS), "core started before startup cleanup completed")
            c.updateSettings { it.copy(mode = ConnectionMode.TUN, proxyPort = 22080) }
            releaseCleanup.countDown()
            assertTrue(core.started.await(5, TimeUnit.SECONDS))
            assertEquals(ConnectionMode.PROXY, core.lastMode, "active session must use its settings snapshot")
            assertEquals(TEST_PROXY_PORT, c.ui.value.operationalSettings?.proxyPort)
            assertEquals(22080, c.ui.value.data.settings.proxyPort)
        } finally {
            releaseCleanup.countDown()
            scope.cancel()
        }
    }

    /**
     * 0.8.5-rc1: остаток прошлого запуска (ядро прошлой сессии с правами администратора) не удерживал выход —
     * окно нельзя было закрыть иначе как через Диспетчер задач, а «Перезапустить от администратора» не срабатывал.
     */
    @Test fun staleLeftoverAloneDoesNotBlockQuit() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore().apply {
            stopResult = CoreRunner.StopResult(listOf("проверка stale PID: core.pid: PID 7 не завершился после force kill"), staleOnly = true)
        }
        var proxyEngaged = false
        val c = controller(scope, core, proxyEngaged = { proxyEngaged })
        try {
            assertTrue(c.shutdown(), c.ui.value.statusText)

            core.hasOwnedProcesses = true
            assertFalse(c.shutdown(), "живой процесс этого экземпляра по-прежнему запрещает выход")
            assertTrue(c.ui.value.statusText.contains("Отключение не завершено"), c.ui.value.statusText)
            core.hasOwnedProcesses = false

            // Прокси этого экземпляра не восстановлен (kill switch): его teardown не входил в остановку ядра.
            proxyEngaged = true
            assertFalse(c.shutdown(), "включённый системный прокси по-прежнему запрещает выход")
        } finally { scope.cancel() }
    }

    @Test fun startupCleanupErrorBlocksStartButDisconnectCanRetryTeardown() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val c = controller(scope, core, startupCleanup = { error("stale listener is still open") })
        try {
            c.connect()
            await { c.ui.value.status == Status.ERROR }
            assertEquals(0, core.startCalls.get())
            assertTrue(c.ui.value.statusText.contains("stale listener"))

            c.disconnect()
            await { c.ui.value.status == Status.DISCONNECTED }
            assertTrue(core.stopCalls.get() >= 1)
        } finally { scope.cancel() }
    }

    @Test fun coreExitUsesOperationalProxyKillSwitchInsteadOfPendingTunEdits() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val restores = AtomicInteger()
        val active = settings().copy(mode = ConnectionMode.PROXY, killSwitch = true, setSystemProxy = true)
        val pending = settings().copy(mode = ConnectionMode.TUN, killSwitch = false, setSystemProxy = false)
        val c = controller(scope, core, settings = active.copy(setSystemProxy = false), restoreProxy = { restores.incrementAndGet() })
        try {
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS))
            c.updateSettings { pending }
            c.previewState { it.copy(status = Status.CONNECTED, connectedId = 1, operationalSettings = active) }
            c.onCoreExit(sessionId = 1, code = 1, core = "sing-box")
            await { c.ui.value.status == Status.ERROR }
            assertTrue(c.ui.value.blocked)
            assertEquals(0, restores.get(), "pending setSystemProxy=false must not release the active kill switch")
        } finally { scope.cancel() }
    }

    /**
     * 0.8.7, аудит ПК: `adBlockActive` — «правило реально есть в конфиге запущенного соединения». После падения ядра
     * соединения нет (ERROR, возможно kill switch), а флаг оставался `true`: сбрасывался только штатный disconnect.
     */
    @Test fun coreExitClearsAdBlockActive() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val c = controller(scope, core)
        try {
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS))
            // правило блокировки попало в конфиг работающего сеанса (как выставляет launchSession)
            c.previewState { it.copy(status = Status.CONNECTED, connectedId = 1, adBlockActive = true) }
            c.onCoreExit(sessionId = 1, code = 1, core = "sing-box")
            await { c.ui.value.status == Status.ERROR }
            assertFalse(c.ui.value.adBlockActive, "adBlockActive остался true без работающего соединения")
            // повторное подключение снова выставляет флаг по факту конфига — не «помнит» старое
            assertFalse(c.ui.value.active)
        } finally { scope.cancel() }
    }

    @Test fun failedCoreExitTeardownKeepsOperationalBlockAndAllowsDisconnectRetry() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore().apply { stopResult = CoreRunner.StopResult(listOf("listener close failed")) }
        val restores = AtomicInteger()
        val active = settings().copy(mode = ConnectionMode.PROXY, killSwitch = true, setSystemProxy = true)
        val pending = settings().copy(mode = ConnectionMode.TUN, killSwitch = false, setSystemProxy = false)
        val c = controller(scope, core, settings = active.copy(setSystemProxy = false), restoreProxy = { restores.incrementAndGet() })
        try {
            c.connect()
            assertTrue(core.started.await(5, TimeUnit.SECONDS))
            c.updateSettings { pending }
            c.previewState { it.copy(status = Status.CONNECTED, connectedId = 1, operationalSettings = active) }
            c.onCoreExit(sessionId = 1, code = 1, core = "sing-box")
            await { c.ui.value.statusText.contains("Отключение не завершено") }
            assertTrue(c.ui.value.blocked)
            assertEquals(0, restores.get())

            core.stopResult = CoreRunner.StopResult(emptyList())
            c.disconnect()
            await { c.ui.value.status == Status.DISCONNECTED }
            assertEquals(1, restores.get())
            assertFalse(c.ui.value.blocked)
        } finally { scope.cancel() }
    }

    @Test fun rasDisconnectWaitsForBlockedConnectUnderTheSameLock() {
        if (!WindowsPptp.available) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val pptp = FakePptp().apply { blockConnect = true }
        val profile = ServerProfile(
            id = 1,
            name = "pptp",
            protocolId = "pptp",
            address = "192.0.2.1",
            port = 1723,
            uuidOrPassword = "secret",
            extra = JSONObject().put("username", "user").toString(),
        )
        val c = controller(scope, core, profile = profile, pptp = pptp)
        try {
            c.connect()
            assertTrue(pptp.connectStarted.await(2, TimeUnit.SECONDS))
            c.disconnect()
            assertEquals(0, pptp.disconnectCalls.get(), "disconnect bypassed the RAS connect lock")
            pptp.releaseConnect.countDown()
            await { c.ui.value.status == Status.DISCONNECTED }
            assertEquals(1, pptp.connectCalls.get())
            assertEquals(1, pptp.disconnectCalls.get())
            assertFalse(pptp.active)
        } finally {
            pptp.releaseConnect.countDown()
            scope.cancel()
        }
    }

    @Test fun startupFailureAfterCoreExitDoesNotAutoReconnect() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        core.startAction = {
            core.exitCallback?.invoke(1, 1, "sing-box")
            error("start failed after core exit")
        }
        val c = controller(scope, core, settings = settings().copy(autoReconnect = true))
        try {
            c.connect()
            await { c.ui.value.status == Status.ERROR && c.ui.value.statusText.contains("start failed after core exit") }
            Thread.sleep(ReconnectPolicy.backoffMs(0) + 500)
            assertEquals(1, core.startCalls.get(), "startup failure must be terminal even when onExit arrived first")
            assertEquals(Status.ERROR, c.ui.value.status)
        } finally { scope.cancel() }
    }

    @Test fun listenerCollisionStartsNeitherCoreNorTgWsListeners() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val core = FakeCore()
        val base = settings().copy(proxyPort = RouteTarget.TGWS_PORT)
        val collision = base.copy(routing = base.routing.copy(
            routes = base.routing.routes.copy(rules = TgWsPreset.rules()),
        ))
        val c = controller(scope, core, settings = collision)
        try {
            c.connect()
            await { c.ui.value.status == Status.ERROR }
            assertEquals(0, core.startCalls.get())
            assertTrue(c.ui.value.statusText.contains(RouteTarget.TGWS_PORT.toString()))
            for (port in listOf(RouteTarget.TGWS_PORT, RouteTarget.TGWS_MT_PORT)) {
                ServerSocket().use { socket ->
                    socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                }
            }
        } finally { scope.cancel() }
    }
}
