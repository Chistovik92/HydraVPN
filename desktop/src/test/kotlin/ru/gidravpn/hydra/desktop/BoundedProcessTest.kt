package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.desktop.core.awaitProcessBounded
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundedProcessTest {
    private val windows get() = System.getProperty("os.name").lowercase().contains("win")

    @Test fun hungProcessIsForciblyDestroyedWithinBoundedTime() {
        val command = if (windows) listOf("ping", "-n", "60", "127.0.0.1") else listOf("sleep", "60")
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val started = System.nanoTime()
        try {
            assertFailsWith<IllegalStateException> { awaitProcessBounded(process, 1, "hung-test") }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS), "timeout must forcibly destroy the child")
            assertFalse(process.isAlive)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(elapsedMs < 10_000, "bounded wait took ${elapsedMs}ms")
        } finally {
            process.destroyForcibly()
            process.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test fun completedProcessOutputIsDrainedAsynchronously() {
        val command = if (windows) listOf("cmd", "/c", "echo bounded-ok") else listOf("/bin/sh", "-c", "echo bounded-ok")
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val result = awaitProcessBounded(process, 5, "output-test")
        assertEquals(0, result.exitCode)
        assertTrue(result.output.contains("bounded-ok"))
    }
}
