package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.desktop.core.CoreRunner
import ru.gidravpn.hydra.desktop.core.ProcessLaunchIdentity
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Crash recovery завершает только процесс с совпавшими PID, executable и per-launch identity. */
class CoreKillTest {
    private val windows get() = System.getProperty("os.name").lowercase().contains("win")

    private fun longRunning(executable: File? = null): Process {
        val command = executable?.absolutePath ?: if (windows) "ping" else "sleep"
        val args = if (windows) listOf("-n", "60", "127.0.0.1") else listOf("60")
        return ProcessBuilder(listOf(command) + args).redirectErrorStream(true).start()
    }

    private fun identity(p: Process): ProcessLaunchIdentity {
        val start = p.toHandle().info().startInstant()
        return ProcessLaunchIdentity(p.pid(), if (start.isPresent) start.get().toEpochMilli() else null)
    }

    private fun recover(
        pidFile: File,
        p: Process,
        executable: File,
        ordinary: () -> Unit,
    ) {
        CoreRunner.recoverStaleProcess(
            pidName = "core.pid",
            pidFile = pidFile,
            handle = p.toHandle(),
            os = Os.WINDOWS,
            core = executable,
            privileged = { _, _ -> error("ordinary test process must not use privileged kill") },
            ordinary = { ordinary() },
        )
    }

    @Test fun staleRecoveryDiscoversSidecar24PidFile() {
        val dir = Files.createTempDirectory("hydra-sidecar-24-stale").toFile()
        try {
            File(dir, "sidecar-24.pid").writeText("123 456")
            File(dir, "sidecar-24.pid.tmp").writeText("not a pid file")
            File(dir, "sidecar-x.pid").writeText("not a numeric sidecar")

            val names = CoreRunner.stalePidNames(dir)

            assertTrue("sidecar-24.pid" in names, "recovery must not stop at the old 0..23 bound")
            assertFalse("sidecar-24.pid.tmp" in names)
            assertFalse("sidecar-x.pid" in names)
        } finally { dir.deleteRecursively() }
    }

    @Test fun processIdentityUsesFullExecutablePath() {
        val p = longRunning()
        try {
            val exe = File(p.toHandle().info().command().get())
            assertTrue(CoreRunner.isOwnedProcess(p.toHandle(), listOf(exe)))
            assertFalse(CoreRunner.isOwnedProcess(p.toHandle(), listOf(File(exe.parentFile, "different-name-${exe.name}"))))
        } finally { p.destroyForcibly() }
    }

    @Test fun killTreeEndsProcess() {
        val p = longRunning()
        try {
            CoreRunner.killTree(p)
            assertTrue(p.waitFor(5, TimeUnit.SECONDS))
            assertFalse(p.isAlive)
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test fun staleRecoveryDoesNotKillForeignExecutableAndKeepsPidFile() {
        val p = longRunning()
        val dir = Files.createTempDirectory("hydra-foreign-stale").toFile()
        val pidFile = File(dir, "core.pid").apply { writeText(identity(p).serialize()) }
        val kills = AtomicInteger()
        try {
            val actual = File(p.toHandle().info().command().get())
            val foreign = File(actual.parentFile, "not-the-owned-core-${actual.name}")
            assertFailsWith<IllegalStateException> { recover(pidFile, p, foreign) { kills.incrementAndGet() } }
            assertEquals(0, kills.get(), "foreign executable must not reach either kill path")
            assertTrue(p.isAlive, "foreign executable recovery must not kill the process")
            assertTrue(pidFile.isFile, "unknown ownership remains retryable and fail closed")
            assertTrue(pidFile.readText().isNotBlank())
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    @Test fun staleRecoveryRejectsWrongOrUnknownStartIdentityForSameExecutableWithoutKill() {
        val p = longRunning()
        val dir = Files.createTempDirectory("hydra-wrong-stale").toFile()
        val actualIdentity = identity(p)
        val actualStart = assertNotNull(actualIdentity.startMillis)
        val executable = File(p.toHandle().info().command().get())
        val kills = AtomicInteger()
        try {
            for (wrong in listOf(actualIdentity.copy(startMillis = actualStart + 1_000), actualIdentity.copy(startMillis = null))) {
                val pidFile = File(dir, "core.pid").apply { writeText(wrong.serialize()) }
                assertFailsWith<IllegalStateException> { recover(pidFile, p, executable) { kills.incrementAndGet() } }
                assertEquals(0, kills.get(), "same-path process with wrong identity must not reach the kill path")
                assertTrue(p.isAlive)
                assertTrue(pidFile.isFile, "wrong identity must not be silently discarded")
            }
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    /**
     * 0.8.5-rc1: запись с несовпадающим моментом старта описывает уже завершившийся процесс (PID занят другим).
     * Такая запись убирается без kill — иначе приложение не могло подключиться, отключиться и выйти, пока
     * чужой процесс не завершится сам. Запись без момента старта («unknown») доказательством не считается.
     */
    @Test fun staleRecordWithAnotherStartInstantIsDiscardedWithoutKill() {
        val p = longRunning()
        val dir = Files.createTempDirectory("hydra-reused-stale").toFile()
        val actualStart = assertNotNull(identity(p).startMillis)
        val executable = File(p.toHandle().info().command().get())
        val kills = AtomicInteger()
        try {
            for (recorded in listOf(actualStart + 60_000, actualStart - 60_000)) {
                val pidFile = File(dir, "core.pid").apply { writeText(ProcessLaunchIdentity(p.pid(), recorded).serialize()) }
                recover(pidFile, p, executable) { kills.incrementAndGet() }
                assertEquals(0, kills.get(), "a record of an exited process must not reach the kill path")
                assertTrue(p.isAlive)
                assertFalse(pidFile.exists(), "stale record must be removed, or every cleanup would fail again")
            }
            val unknown = File(dir, "core.pid").apply { writeText(ProcessLaunchIdentity(p.pid(), null).serialize()) }
            assertFailsWith<IllegalStateException> { recover(unknown, p, executable) { kills.incrementAndGet() } }
            assertTrue(unknown.isFile, "unknown start identity is not a proof; the record stays fail closed")
            assertEquals(0, kills.get())
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    /** Соседние секунды — не доказательство (Linux считает момент старта от смещающегося времени загрузки): fail closed. */
    @Test fun nearStartInstantIsNotTreatedAsPidReuse() {
        val p = longRunning()
        val dir = Files.createTempDirectory("hydra-near-stale").toFile()
        val actualStart = assertNotNull(identity(p).startMillis)
        val pidFile = File(dir, "core.pid").apply { writeText(ProcessLaunchIdentity(p.pid(), actualStart + 1_000).serialize()) }
        val kills = AtomicInteger()
        try {
            val foreign = File(p.toHandle().info().command().get()).let { File(it.parentFile, "not-the-owned-core-${it.name}") }
            assertFailsWith<IllegalStateException> { recover(pidFile, p, foreign) { kills.incrementAndGet() } }
            assertEquals(0, kills.get())
            assertTrue(p.isAlive)
            assertTrue(pidFile.isFile)
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    @Test fun verifiedStaleRecoveryKillsOnceAndRemovesPidFile() {
        val p = longRunning()
        val dir = Files.createTempDirectory("hydra-owned-stale").toFile()
        val executable = File(p.toHandle().info().command().get())
        val pidFile = File(dir, "core.pid").apply { writeText(identity(p).serialize()) }
        val kills = AtomicInteger()
        try {
            recover(pidFile, p, executable) {
                kills.incrementAndGet()
                p.destroyForcibly()
                assertTrue(p.waitFor(5, TimeUnit.SECONDS))
            }
            assertFalse(p.isAlive)
            assertFalse(pidFile.exists())
            recover(pidFile, p, executable) { kills.incrementAndGet() }
            assertEquals(1, kills.get(), "missing pid-file must not cause a repeated kill")
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    @Test fun macRootLivenessRejectsPidReusedByAnotherExecutable() {
        val p = longRunning()
        try {
            val actual = File(p.toHandle().info().command().get())
            val other = File(actual.parentFile, "not-the-owned-core-${actual.name}")
            assertTrue(CoreRunner.isOwnedAliveProcess(p.pid(), actual))
            assertFalse(CoreRunner.isOwnedAliveProcess(p.pid(), other))
            assertTrue(p.isAlive, "проверка liveness не должна завершать переиспользованный PID")
        } finally { p.destroyForcibly() }
    }

    @Test fun macStaleRecoveryChecksExecutableBeforePrivilegeOrKill() {
        val p = longRunning()
        try {
            val actual = File(p.toHandle().info().command().get())
            val other = File(actual.parentFile, "reused-pid-core-${actual.name}")
            val start = assertNotNull(identity(p).startMillis)
            var privileged = 0
            var ordinary = 0
            assertFailsWith<IllegalStateException> {
                CoreRunner.stopVerifiedStaleProcess(
                    pidName = "core.pid",
                    identity = ProcessLaunchIdentity(p.pid(), start),
                    handle = p.toHandle(),
                    os = Os.MACOS,
                    core = other,
                    privileged = { _, _ -> privileged++ },
                    ordinary = { ordinary++ },
                )
            }
            assertEquals(0, privileged)
            assertEquals(0, ordinary)
            assertTrue(p.isAlive)
        } finally { p.destroyForcibly() }
    }
}
