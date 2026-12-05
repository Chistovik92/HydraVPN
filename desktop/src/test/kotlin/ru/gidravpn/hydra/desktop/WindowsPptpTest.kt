package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.desktop.core.WindowsPptp
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RAS teardown проверяется без обращения к настоящему системному VPN-подключению. */
class WindowsPptpTest {
    @AfterTest fun resetActiveFlag() {
        WindowsPptp.disconnect { _, cmd ->
            if (cmd.first() == "powershell" && "Get-VpnConnection" in cmd.last() && "Remove-VpnConnection" !in cmd.last())
                WindowsPptp.CommandResult(0, "Absent")
            else WindowsPptp.CommandResult(0, "")
        }
    }

    @Test fun disconnectPropagatesRasAndRemovalFailuresAndKeepsActive() {
        val commands = mutableListOf<List<String>>()
        val error = assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect { _, cmd ->
                commands += cmd
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(1, "RAS 619: still connected")
                    "Remove-VpnConnection" in cmd.last() -> WindowsPptp.CommandResult(1, "access denied")
                    else -> WindowsPptp.CommandResult(0, "Connected")
                }
            }
        }

        assertEquals(3, commands.size, "RAS, удаление профиля и проверка состояния выполняются независимо")
        assertTrue(error.message!!.contains("RAS"))
        assertTrue(error.message!!.contains("access denied"))
        assertTrue(WindowsPptp.active, "пока RAS-подключение остаётся, повторный disconnect обязателен")
    }

    @Test fun rasFailureIsNotHiddenWhenProfileRemovalSucceeds() {
        val error = assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect { _, cmd ->
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(1, "RAS 628")
                    "Remove-VpnConnection" in cmd.last() -> WindowsPptp.CommandResult(0, "")
                    else -> WindowsPptp.CommandResult(0, "Absent")
                }
            }
        }

        assertTrue(error.message!!.contains("628"))
        assertFalse(WindowsPptp.active, "подтверждённо удалённый RAS-профиль не требует бесконечного retry")
    }

    @Test fun successfulDisconnectClearsActive() {
        WindowsPptp.disconnect { _, cmd ->
            if (cmd.first() == "powershell" && "Get-VpnConnection" in cmd.last() && "Remove-VpnConnection" !in cmd.last())
                WindowsPptp.CommandResult(0, "Absent")
            else WindowsPptp.CommandResult(0, "")
        }

        assertFalse(WindowsPptp.active)
    }

    /** 0.8.5-rc1: при старте без RAS-подключения достаточно одной проверки состояния. */
    @Test fun startupCleanupSkipsRasCommandsWhenNoConnectionExists() {
        val commands = mutableListOf<List<String>>()
        var full = 0
        WindowsPptp.cleanupAfterPreviousRun({ _, cmd ->
            commands += cmd
            WindowsPptp.CommandResult(0, "Absent")
        }) { full++ }

        assertEquals(1, commands.size, "только Get-VpnConnection: ${commands}")
        assertTrue("Get-VpnConnection" in commands.single().last())
        assertEquals(0, full)
        assertFalse(WindowsPptp.active)
    }

    /** Windows 7: командлетов VPN нет — подключение Hydra там не могло появиться, очищать нечего. */
    @Test fun startupCleanupSkipsRasCommandsWhereVpnCmdletsAreMissing() {
        var full = 0
        WindowsPptp.cleanupAfterPreviousRun({ _, _ -> WindowsPptp.CommandResult(0, "NoVpnCmdlets") }) { full++ }

        assertEquals(0, full)
        assertFalse(WindowsPptp.active)
    }

    /** Холодный запуск PowerShell дольше таймаута — состояние перечитывается один раз, а не сразу идёт rasdial. */
    @Test fun startupCleanupRetriesUnreadableStateOnce() {
        var reads = 0
        var full = 0
        WindowsPptp.cleanupAfterPreviousRun({ _, _ ->
            reads++
            if (reads == 1) throw java.util.concurrent.TimeoutException("PowerShell is slow")
            WindowsPptp.CommandResult(0, "Absent")
        }) { full++ }

        assertEquals(2, reads)
        assertEquals(0, full)
    }

    @Test fun startupCleanupFallsBackToFullDisconnectWhenStateIsNotAbsent() {
        for (state in listOf("Connected", "Disconnected")) {
            var full = 0
            WindowsPptp.cleanupAfterPreviousRun({ _, _ -> WindowsPptp.CommandResult(0, state) }) { full++ }
            assertEquals(1, full, "состояние $state: профиль существует — нужен полный disconnect")
        }
        var full = 0
        WindowsPptp.cleanupAfterPreviousRun({ _, _ -> throw java.util.concurrent.TimeoutException("PowerShell is slow") }) { full++ }
        assertEquals(1, full, "не прочитанное состояние — не доказательство отсутствия: fail closed")
    }
}
