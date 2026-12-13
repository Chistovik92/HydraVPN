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
        WindowsPptp.disconnect({ _: Long, cmd: List<String> ->
            if (cmd.first() == "powershell" && "Get-VpnConnection" in cmd.last() && "Remove-VpnConnection" !in cmd.last())
                WindowsPptp.CommandResult(0, "Absent")
            else WindowsPptp.CommandResult(0, "")
        }, pause = { })
    }

    @Test fun disconnectPropagatesRasAndRemovalFailuresAndKeepsActive() {
        val commands = mutableListOf<List<String>>()
        val error = assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect({ _, cmd ->
                commands += cmd
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(1, "RAS 619: still connected")
                    "Remove-VpnConnection" in cmd.last() -> WindowsPptp.CommandResult(1, "access denied")
                    else -> WindowsPptp.CommandResult(0, "Connected")
                }
            }, pause = { })
        }

        assertEquals(8, commands.size, "rasdial; на каждую попытку — состояние и удаление; в конце — состояние: ${commands.size}")
        assertEquals(3, commands.count { "Remove-VpnConnection" in it.last() })
        assertTrue(error.message!!.contains("RAS"))
        assertTrue(error.message!!.contains("access denied"))
        assertTrue(WindowsPptp.active, "пока RAS-подключение остаётся, повторный disconnect обязателен")
    }

    /** 0.8.6-a2: Remove-VpnConnection с кодом 1 и пустым выводом — не приговор, пока профиль подтверждённо отсутствует. */
    @Test fun blankRemovalFailureIsRetriedAndForgivenWhenProfileIsGone() {
        val commands = mutableListOf<List<String>>()
        var removals = 0
        WindowsPptp.disconnect({ _, cmd ->
            commands += cmd
            when {
                cmd.first() == "rasdial" -> WindowsPptp.CommandResult(0, "Команда успешно выполнена.")
                "Remove-VpnConnection" in cmd.last() -> { removals++; WindowsPptp.CommandResult(1, "") }
                else -> WindowsPptp.CommandResult(0, if (removals == 0) "Disconnected" else "Absent")
            }
        }, pause = { })

        assertEquals(1, removals, "профиль исчез после первой неудачи — вторая попытка не нужна")
        assertFalse(WindowsPptp.active)
    }

    /** Профиль остаётся после всех попыток: ошибка видна, последняя попытка идёт в общий phonebook. */
    @Test fun lastRemovalAttemptUsesAllUserPhonebook() {
        val removals = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect({ _, cmd ->
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(0, "")
                    "Remove-VpnConnection" in cmd.last() -> { removals += cmd.last(); WindowsPptp.CommandResult(1, "access denied") }
                    else -> WindowsPptp.CommandResult(0, "Disconnected")
                }
            }, pause = { })
        }
        assertEquals(3, removals.size)
        assertTrue("-AllUserConnection" !in removals[0])
        assertTrue("-AllUserConnection" in removals.last())
        assertTrue(WindowsPptp.active)
    }

    @Test fun rasFailureIsNotHiddenWhenProfileRemovalSucceeds() {
        val error = assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect({ _, cmd ->
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(1, "RAS 628")
                    "Remove-VpnConnection" in cmd.last() -> WindowsPptp.CommandResult(0, "")
                    else -> WindowsPptp.CommandResult(0, "Absent")
                }
            }, pause = { })
        }

        assertTrue(error.message!!.contains("628"))
        assertFalse(WindowsPptp.active, "подтверждённо удалённый RAS-профиль не требует бесконечного retry")
    }

    /** Код 0 без удаления профиля — не успех: ошибка rasdial не прячется, профиль остаётся «активным». */
    @Test fun successfulExitWithoutRemovalIsAFailure() {
        val error = assertFailsWith<IllegalStateException> {
            WindowsPptp.disconnect({ _, cmd ->
                when {
                    cmd.first() == "rasdial" -> WindowsPptp.CommandResult(0, "")
                    "Remove-VpnConnection" in cmd.last() -> WindowsPptp.CommandResult(0, "")
                    else -> WindowsPptp.CommandResult(0, "Disconnected")
                }
            }, pause = { })
        }
        assertTrue(error.message!!.contains("остался"), error.message)
        assertTrue(WindowsPptp.active)
    }

    @Test fun successfulDisconnectClearsActive() {
        WindowsPptp.disconnect({ _: Long, cmd: List<String> ->
            if (cmd.first() == "powershell" && "Get-VpnConnection" in cmd.last() && "Remove-VpnConnection" !in cmd.last())
                WindowsPptp.CommandResult(0, "Absent")
            else WindowsPptp.CommandResult(0, "")
        }, pause = { })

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
