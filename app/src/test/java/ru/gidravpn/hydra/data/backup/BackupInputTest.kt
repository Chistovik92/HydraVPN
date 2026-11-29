package ru.gidravpn.hydra.data.backup

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupInputTest {
    @Test fun emptyInputIsBoundedAndReturnedEmpty() {
        assertArrayEquals(ByteArray(0), readBackupBytes(ByteArrayInputStream(ByteArray(0)), maxBytes = 8))
    }

    @Test fun exactLimitIsAccepted() {
        val bytes = ByteArray(8) { it.toByte() }
        assertArrayEquals(bytes, readBackupBytes(ByteArrayInputStream(bytes), maxBytes = bytes.size))
    }

    @Test fun limitPlusOneIsRejected() {
        assertThrows(BackupFormatException::class.java) {
            readBackupBytes(ByteArrayInputStream(ByteArray(9)), maxBytes = 8)
        }
    }

    @Test fun oversizedStreamIsNotReadToEnd() {
        var reads = 0
        val endless = object : InputStream() {
            override fun read(): Int {
                reads++
                return 1
            }
        }

        assertThrows(BackupFormatException::class.java) { readBackupBytes(endless, maxBytes = 32) }
        assertEquals(33, reads)
    }
}
