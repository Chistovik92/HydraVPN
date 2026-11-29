package ru.gidravpn.hydra.desktop

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingleInstanceTest {
    @Test fun openFailureFailsClosedAndReachesUiError() {
        val file = File.createTempFile("hydra-single-open", ".lock").apply { deleteOnExit() }
        try {
            val acquired = SingleInstance.acquire(
                file = file,
                openChannel = { throw IOException("lock directory is unavailable") },
                tryLock = { error("lock must not be attempted after open failure") },
                timeoutMs = 0,
                sleep = {},
            )
            assertFalse(acquired)
            assertTrue(assertNotNull(SingleInstance.lastError).contains("unavailable"))
        } finally { SingleInstance.release() }
    }

    @Test fun lockFailureClosesPartialChannelAndFailsClosed() {
        val file = File.createTempFile("hydra-single-lock", ".lock").apply { deleteOnExit() }
        var channel: java.nio.channels.FileChannel? = null
        try {
            val acquired = SingleInstance.acquire(
                file = file,
                openChannel = { RandomAccessFile(it, "rw").channel.also { ch -> channel = ch } },
                tryLock = { throw IOException("locking failed") },
                timeoutMs = 0,
                sleep = {},
            )
            assertFalse(acquired)
            assertFalse(assertNotNull(channel).isOpen, "partial channel must not leak after lock failure")
            assertTrue(assertNotNull(SingleInstance.lastError).contains("locking failed"))
        } finally { SingleInstance.release() }
    }

    @Test fun ordinaryConflictClosesChannelWithoutBeingReportedAsIoFailure() {
        val file = File.createTempFile("hydra-single-conflict", ".lock").apply { deleteOnExit() }
        var channel: java.nio.channels.FileChannel? = null
        try {
            val acquired = SingleInstance.acquire(
                file = file,
                openChannel = { RandomAccessFile(it, "rw").channel.also { ch -> channel = ch } },
                tryLock = { null },
                timeoutMs = 0,
                sleep = {},
            )
            assertFalse(acquired)
            assertFalse(assertNotNull(channel).isOpen)
            assertNull(SingleInstance.lastError)
        } finally { SingleInstance.release() }
    }
}
