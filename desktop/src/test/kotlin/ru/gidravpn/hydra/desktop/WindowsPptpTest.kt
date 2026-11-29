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
}
