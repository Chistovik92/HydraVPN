package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.LoreCodenames
import ru.gidravpn.hydra.data.model.ShieldClearance
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.ZolaTerminal
import ru.gidravpn.hydra.desktop.ui.clearanceFactors
import ru.gidravpn.hydra.desktop.ui.terminalFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZolaTerminalDesktopTest {

    @Test
    fun factorsReflectRealDesktopSettings() {
        assertEquals(
            ClearanceFactors(killSwitch = false, dnsLocked = true, ipv6Blocked = true, strictGuard = false, tlsFragment = false),
            DesktopSettings().clearanceFactors(),
        )
        val hardened = DesktopSettings(
            killSwitch = true,
            routing = RoutingSettings(dns = "system", ipv6 = true, tlsFragment = TlsFragmentMode.TCP),
        )
        assertEquals(
            ClearanceFactors(killSwitch = true, dnsLocked = false, ipv6Blocked = false, strictGuard = false, tlsFragment = true),
            hardened.clearanceFactors(),
        )
    }

    @Test
    fun terminalFactsUseOperationalSettingsWhenPresent() {
        val saved = DesktopSettings(killSwitch = false)
        val operational = DesktopSettings(killSwitch = true, updateChannel = "rc")
        val ui = UiState(data = HydraState(settings = saved), operationalSettings = operational, status = Status.CONNECTED, statusText = "Подключено")
        val facts = ui.terminalFacts(hydraMode = false)
        assertEquals("rc", facts.updateChannel)
        assertEquals(ShieldClearance.levelOf(operational.clearanceFactors()), facts.clearanceLevel)
        assertNull(facts.activeNodeCodename)
        assertFalse(facts.hydraMode)
        assertEquals("Desktop", facts.edition)
    }

    @Test
    fun hydraCommandSignalsRequestThroughPanelHelper() {
        val facts = UiState().terminalFacts(hydraMode = false)
        val reply = ZolaTerminal.respond("/hydra", facts)
        assertTrue(reply.hydraRequest)
        assertEquals(ZolaTerminal.HYDRA_REFUSED, reply.lines)
    }
}
