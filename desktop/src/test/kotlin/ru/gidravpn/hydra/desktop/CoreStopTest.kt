package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import ru.gidravpn.hydra.desktop.core.CoreRunner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Регрессии fail-closed остановки: ошибки не теряются, а живой owned-процесс нельзя считать teardown. */
class CoreStopTest {
    @Test fun cleanupAggregatesFailuresAndRunsEveryStep() {
        var lastStepRan = false
        val result = CoreRunner.runCleanupSteps(listOf(
            "sing-box" to { throw IllegalStateException("process is still alive") },
            "local listener" to { lastStepRan = true },
            "secrets" to { throw IllegalArgumentException("delete failed") },
        ))

        assertTrue(lastStepRan, "сбой первого шага не должен отменять остальные cleanup-шаги")
        assertFalse(result.isComplete)
        assertEquals(2, result.failures.size)
        assertTrue(result.failures[0].contains("sing-box"))
        assertTrue(result.failures[0].contains("process is still alive"))
        assertTrue(result.failures[1].contains("secrets"))
        assertTrue(result.errorMessage!!.contains("delete failed"))
    }

    @Test fun staleTrustTunnelDirectoryFailsCleanupAndCanBeRetried() {
        val dir = Files.createTempDirectory("hydra-tt-stale-directory").toFile()
        try {
            val secret = File(dir, "trusttunnel-15443.toml").apply { mkdir() }
            File(secret, "blocker").writeText("File.delete cannot remove a non-empty directory")

            val error = assertFailsWith<IllegalStateException> { CoreRunner.cleanupStaleSecrets(dir) }
            assertTrue(error.message!!.contains("trusttunnel-15443.toml"))
            assertTrue(secret.isDirectory)

            File(secret, "blocker").delete()
            CoreRunner.cleanupStaleSecrets(dir)
            assertFalse(secret.exists(), "retry must remove the stale secret after the blocker is gone")
        } finally { dir.deleteRecursively() }
    }

    @Test fun successfulCleanupHasNoError() {
        val result = CoreRunner.runCleanupSteps(listOf("listener" to {}))

        assertTrue(result.isComplete)
        assertNull(result.errorMessage)
    }

    @Test fun liveOwnedProcessFailsStopVerification() {
        val p = if (System.getProperty("os.name").lowercase().contains("win"))
            ProcessBuilder("ping", "-n", "60", "127.0.0.1").redirectErrorStream(true).start()
        else ProcessBuilder("sleep", "60").redirectErrorStream(true).start()
        try {
            val error = assertFailsWith<IllegalStateException> { CoreRunner.verifyStopped(listOf(p)) }
            assertTrue(error.message!!.contains(p.pid().toString()))

            CoreRunner.killTree(p)
            CoreRunner.verifyStopped(listOf(p))
            assertFalse(p.isAlive)
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test fun ordinaryPidPersistenceFailureKillsSpawnedProcessBeforeLoggerStarts() {
        val dir = Files.createTempDirectory("hydra-pid-write-failure").toFile()
        val logs = AtomicInteger()
        val exits = AtomicInteger()
        val runner = CoreRunner(onLog = { logs.incrementAndGet() }, onExit = { _, _, _ -> exits.incrementAndGet() })
        var spawnedPid: Long? = null
        try {
            val blockedPidFile = File(dir, "core.pid").apply { mkdir() }
            File(blockedPidFile, "blocker").writeText("keep the target non-empty")
            val windows = System.getProperty("os.name").lowercase().contains("win")
            val command = if (windows) listOf("ping", "-n", "60", "127.0.0.1")
            else listOf("sh", "-c", "echo ordinary-core-log; sleep 60")
            val spawn = CoreRunner::class.java.declaredMethods.single { it.name == "spawn" }.apply { isAccessible = true }

            val failure = runCatching {
                spawn.invoke(runner, 7, "ordinary-test", command, "core.pid", dir, { line: String -> line })
            }.exceptionOrNull()
            val identityFile = File(dir, "core.pid.tmp")
            if (identityFile.isFile) spawnedPid = identityFile.readText().substringBefore(' ').toLongOrNull()

            assertTrue(failure is java.lang.reflect.InvocationTargetException, "PID persistence failure must abort spawn")
            val pid = assertNotNull(spawnedPid, "the process identity must remain available for test cleanup")
            assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "the new process must be dead before spawn fails")
            assertFalse(runner.hasOwnedProcesses, "a dead process must not remain registered as owned")
            assertEquals(0, logs.get(), "the logger must not start after PID persistence failed")
            assertEquals(0, exits.get(), "a failed spawn must not emit an asynchronous exit callback")
        } finally {
            spawnedPid?.let { pid ->
                ProcessHandle.of(pid).ifPresent { handle ->
                    if (handle.isAlive) {
                        handle.destroyForcibly()
                        runCatching { handle.onExit().get(5, TimeUnit.SECONDS) }
                    }
                }
            }
            dir.deleteRecursively()
        }
    }

    @Test fun failedListenerCleanupKeepsProxyEngaged() {
        var restored = false
        val result = runDesktopTeardown(
            stop = { CoreRunner.StopResult(listOf("local listener: close failed")) },
            hasOwnedResources = { false },
            restoreProxy = { restored = true },
        )

        assertFalse(result.isComplete)
        assertFalse(restored, "неполный teardown не должен открывать прямой выход в обход VPN")
        assertTrue(result.errorMessage!!.contains("local listener"))
    }

    @Test fun liveOwnedResourceKeepsProxyEngagedEvenWithoutExplicitError() {
        var restored = false
        val result = runDesktopTeardown(
            stop = { CoreRunner.StopResult(emptyList()) },
            hasOwnedResources = { true },
            restoreProxy = { restored = true },
        )

        assertFalse(result.isComplete)
        assertFalse(restored)
        assertTrue(result.errorMessage!!.contains("owned"))
    }

    @Test fun pptpFailureAlsoBlocksProxyRestore() {
        var restored = false
        val result = runDesktopTeardown(
            stop = { CoreRunner.StopResult(emptyList()) },
            hasOwnedResources = { false },
            disconnectPptp = { error("RAS is still connected") },
            restoreProxy = { restored = true },
        )

        assertFalse(result.isComplete)
        assertFalse(restored)
        assertTrue(result.errorMessage!!.contains("PPTP"))
    }

    @Test fun completeTeardownRestoresProxy() {
        var restored = false
        val result = runDesktopTeardown(
            stop = { CoreRunner.StopResult(emptyList()) },
            hasOwnedResources = { false },
            restoreProxy = { restored = true },
        )

        assertTrue(result.isComplete)
        assertTrue(restored)
    }

    /** 0.8.5-rc1: «только остаток прошлого запуска» — отдельный исход: он не должен удерживать выход из приложения. */
    @Test fun staleLeftoverIsToldApartFromResourcesOfThisInstance() {
        val stale = { CoreRunner.StopResult(listOf("проверка stale PID: core.pid: PID 7 не завершился"), staleOnly = true) }

        assertTrue(runDesktopTeardown(stop = stale, hasOwnedResources = { false }).staleOnly)
        assertFalse(runDesktopTeardown(stop = stale, hasOwnedResources = { true }).staleOnly, "own resource keeps quit blocked")
        assertFalse(
            runDesktopTeardown(stop = stale, hasOwnedResources = { false }, disconnectPptp = { error("RAS is still connected") }).staleOnly,
            "PPTP failure keeps quit blocked",
        )
        assertFalse(runDesktopTeardown(stop = { CoreRunner.StopResult(listOf("listener close failed")) }, hasOwnedResources = { false }).staleOnly)
    }

    @Test fun staleSessionCannotRunTeardownSideEffects() {
        var calls = 0
        val skipped = runForCurrentSession(current = 3, expected = 2) { calls++ }
        val executed = runForCurrentSession(current = 3, expected = 3) { ++calls }

        assertNull(skipped)
        assertEquals(1, executed)
        assertEquals(1, calls)
    }

    @Test fun boundedShutdownReportsTimeoutAndAllowsRetry() {
        val release = CountDownLatch(1)
        var timedOut = false
        try {
            val result = runShutdownBounded(
                timeoutMs = 25,
                action = { release.await(2, TimeUnit.SECONDS); true },
                onTimeout = { timedOut = true },
            )
            assertFalse(result)
            assertTrue(timedOut)
        } finally {
            release.countDown()
        }
    }

    @Test fun boundedShutdownPropagatesFailureWithoutTimeout() {
        var timedOut = false
        val result = runShutdownBounded(
            timeoutMs = 1_000,
            action = { false },
            onTimeout = { timedOut = true },
        )

        assertFalse(result, "ошибка teardown запрещает quit даже когда worker завершился вовремя")
        assertFalse(timedOut)
    }

    @Test fun macStaleCoreUsesPrivilegedRecovery() {
        var privilegedPid = -1L
        var privilegedCore: File? = null
        CoreRunner.stopOwnedStaleProcess(
            pidName = "core.pid",
            pid = 321,
            handle = ProcessHandle.current(),
            os = Os.MACOS,
            core = File("sing-box"),
            privileged = { pid, core -> privilegedPid = pid; privilegedCore = core },
            ordinary = { error("ordinary kill must not be used for a stale macOS root core") },
        )

        assertEquals(321, privilegedPid)
        assertEquals(File("sing-box"), privilegedCore)
    }

    @Test fun applicationQuitRunsCleanupOnlyAfterSuccessfulShutdown() {
        var exits = 0
        assertFalse(runApplicationQuit(shutdown = { false }, exit = { exits++ }))
        assertEquals(0, exits, "failed shutdown must not release/dispose/exit")

        assertTrue(runApplicationQuit(shutdown = { true }, exit = { exits++ }))
        assertEquals(1, exits)
    }

    @Test fun failedListenerCloseRemainsOwnedAndSecondStopRetriesIt() {
        val runner = CoreRunner(onLog = {}, onExit = { _, _, _ -> })
        val attempts = AtomicInteger()
        val listener = AutoCloseable {
            if (attempts.incrementAndGet() == 1) throw IOException("close blocked")
        }
        runner.attachInProcess(listener)

        val first = runner.stopInProcess()
        assertFalse(first.isComplete)
        assertTrue(first.errorMessage!!.contains("close blocked"))
        assertTrue(runner.hasOwnedListeners)

        val second = runner.stopInProcess()
        assertTrue(second.isComplete)
        assertFalse(runner.hasOwnedListeners)
        assertEquals(2, attempts.get())
    }

    @Test fun stalePptpWatcherRechecksSessionAfterWaitingForConnectionLock() = runBlocking {
        val lock = Mutex()
        val holderEntered = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        var current = true
        var disconnects = 0
        var losses = 0
        val holder = launch(Dispatchers.IO) {
            lock.withLock {
                holderEntered.countDown()
                releaseHolder.await(2, TimeUnit.SECONDS)
                current = false
            }
        }
        assertTrue(holderEntered.await(2, TimeUnit.SECONDS))
        val watcher = async(Dispatchers.IO) {
            recoverLostPptp(
                lock = lock,
                current = { current },
                connected = { false },
                disconnect = { disconnects++ },
                onLost = { losses++ },
            )
        }
        try {
            delay(100)
            assertFalse(watcher.isCompleted, "watcher must wait for the same lock as connect/disconnect")
            releaseHolder.countDown()
            assertFalse(withTimeout(2_000) { watcher.await() })
            assertEquals(0, disconnects)
            assertEquals(0, losses)
            withTimeout(2_000) { holder.join() }
        } finally {
            releaseHolder.countDown()
            watcher.cancel()
            holder.cancel()
        }
    }
}
