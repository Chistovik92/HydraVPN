package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.ShieldClearance
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.ZolaLore
import ru.gidravpn.hydra.data.model.ZolaTerminal
import ru.gidravpn.hydra.desktop.ui.clearanceFactors
import ru.gidravpn.hydra.desktop.ui.terminalFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZolaTerminalDesktopTest {

    private fun server(id: Long, address: String) =
        ServerProfile(id = id, name = "Server $id", protocolId = "vless", address = address, port = 443, uuidOrPassword = "u-$id")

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

    /**
     * Главная и терминал называют один узел одинаково (указание владельца 29.12.2026: «слей все словари в один»).
     * Раньше `/status` брал имя из второго словаря (`LoreCodenames.of(address)`) и расходился с главной
     * (`ZolaLore.codeNameOf(server)`); теперь оба идут через единый словарь — сравниваем имя, которое пишет
     * карточка «CODENAME · …» на главной, с именем в фактах терминала и в самой строке `/status`.
     */
    @Test
    fun homeCardAndTerminalStatusNameTheSameNodeIdentically() {
        val servers = listOf(
            server(1, "node1.example.com"), server(2, "node2.example.com"), server(3, "exit.example.com"),
            server(4, "relay.example.com"), server(5, "gw.amsterdam.nl"), server(6, "tokyo-01.hydra.test"),
        )
        for (s in servers) {
            val ui = UiState(
                data = HydraState(servers = servers, settings = DesktopSettings(selectedServerId = s.id)),
                status = Status.CONNECTED,
                statusText = "Подключено",
            )
            assertEquals(s, ui.selected, "выбран не тот сервер — тест настроен неверно")
            val homeName = ZolaLore.codeNameOf(ui.selected) // то, что пишет карточка «CODENAME · …» на главной
            val facts = ui.terminalFacts()
            assertEquals(homeName, facts.activeNodeCodename, "факты терминала расходятся с главной для ${s.address}")
            assertEquals("[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ $homeName :: Подключено", ZolaTerminal.statusLines(facts)[1], "строка /status для ${s.address}")
        }
    }

    /** Без выбранного узла терминал честно говорит «узел не выбран», а не имя по умолчанию. */
    @Test
    fun noNodeMeansNoNameInTerminal() {
        val facts = UiState(statusText = "Не подключено").terminalFacts()
        assertNull(facts.activeNodeCodename)
        assertEquals("[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ НЕ ВЫБРАН", ZolaTerminal.statusLines(facts)[1])
        // Главная в той же ситуации показывает имя приложения — так было и остаётся (это не «узел»).
        assertEquals(ZolaLore.DEFAULT_CODENAME, ZolaLore.codeNameOf(null))
    }
}
