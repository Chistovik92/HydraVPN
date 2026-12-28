package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.LorePhrases
import ru.gidravpn.hydra.data.model.ObservationLog
import ru.gidravpn.hydra.data.model.ZolaTerminal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Эталон общий с `ZolaTerminalTests` в Swift (HydraKit): те же команды и факты — те же строки на обеих платформах. */
class ZolaTerminalTest {

    /** Общий вектор фактов для Kotlin и Swift. */
    private val facts = ZolaTerminal.TerminalFacts(
        appVersion = "0.8.7", edition = "Pro", connectionState = "Подключено", clearanceLevel = 3,
        universe = "616", activeNodeCodename = "HELICARRIER", updateChannel = "stable", hydraMode = false,
        factors = ClearanceFactors(killSwitch = true, dnsLocked = true),
    )

    @Test
    fun statusIsBuiltFromRealFacts() {
        assertEquals(
            listOf(
                "[SHIELD] PRO 0.8.7 :: SHIELD CLEARANCE LEVEL 3 :: Подключено",
                "[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ HELICARRIER :: Подключено",
                "[INSIGHT] ПРОЕКТ: ИНСАЙТ :: НАБЛЮДЕНИЕ БЕЗ АКТИВАЦИИ",
                "[TVA] ВАРИАНТ HYDRA #0.8.7 :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН",
            ),
            ZolaTerminal.respond("/status", facts).lines,
        )
        assertFalse(ZolaTerminal.respond("/status", facts).hydraRequest)
    }

    @Test
    fun statusWithoutNodeIsHonest() {
        val none = ZolaTerminal.respond("/status", facts.copy(activeNodeCodename = null)).lines
        assertEquals("[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ НЕ ВЫБРАН", none[1])
    }

    @Test
    fun clearancePrintsLevelLabelAndRealFactors() {
        assertEquals(
            listOf(
                "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ 3",
                "[SHIELD] Щ.И.Т. // уровень допуска 3: ОПЕРАТИВНИК",
                "[SHIELD] ВКЛЮЧЕНО :: Kill Switch · DNS закреплён",
                "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОГРАНИЧЕН",
            ),
            ZolaTerminal.respond("/clearance", facts).lines,
        )
    }

    @Test
    fun clearanceAtSevenOpensArchive() {
        val lines = ZolaTerminal.respond("/clearance", facts.copy(clearanceLevel = 7)).lines
        assertEquals("[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОТКРЫТ", lines[3])
        assertEquals("[SHIELD] Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7", lines[1])
    }

    @Test
    fun branchPrintsUniverseVersionAndChannel() {
        assertEquals(
            listOf(
                "[TVA] TIMELINE: EARTH-616 :: ВАРИАНТ HYDRA #0.8.7 :: ВЕТКА STABLE",
                "[TVA] ВЕТКА STABLE :: КАНАЛ ОБНОВЛЕНИЙ: stable",
                "[QUADJET] КВАДЖЕТ-КАНАЛ :: STABLE :: ЗАЩИЩЁН",
            ),
            ZolaTerminal.respond("/branch", facts).lines,
        )
        val dev = ZolaTerminal.respond("/branch", facts.copy(universe = "199999", updateChannel = "dev")).lines
        assertEquals("[TVA] TIMELINE: EARTH-199999 :: ВАРИАНТ HYDRA #0.8.7 :: ВЕТКА DEV", dev[0])
    }

    @Test
    fun hydraBelowSevenIsRefusedAndSignalsRequest() {
        val reply = ZolaTerminal.respond("/hydra", facts)
        assertEquals(
            listOf(
                "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
                "[SHIELD] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ТРЕБУЕТ УРОВЕНЬ 7",
            ),
            reply.lines,
        )
        assertTrue(reply.hydraRequest, "хост должен показать явный диалог подтверждения")
        // Уровень 6 — всё ещё отказ.
        assertTrue(ZolaTerminal.respond("/hydra", facts.copy(clearanceLevel = 6)).hydraRequest)
        // Уровень 7 в HydraVPN даёт только Hail Hydra; если хост передал 7 без режима — всё равно отказ и запрос,
        // а не «уже активен»: терминал не может «увидеть» режим, которого нет.
        val inconsistent = ZolaTerminal.respond("/hydra", facts.copy(clearanceLevel = 7, hydraMode = false))
        assertEquals(ZolaTerminal.HYDRA_REFUSED, inconsistent.lines)
        assertTrue(inconsistent.hydraRequest)
    }

    @Test
    fun factsOfDerivesLevelAndModeFromFactors() {
        val hardened = ZolaTerminal.TerminalFacts.of(
            appVersion = "0.8.7", edition = "Pro", connectionState = "Подключено", universe = "616",
            activeNodeCodename = null, updateChannel = "stable",
            factors = ClearanceFactors(killSwitch = true, dnsLocked = true),
        )
        assertEquals(3, hardened.clearanceLevel)
        assertFalse(hardened.hydraMode)
        assertEquals(ClearanceFactors(killSwitch = true, dnsLocked = true), hardened.factors)
        val hydra = ZolaTerminal.TerminalFacts.of(
            appVersion = "0.8.7", edition = "Pro", connectionState = "Подключено", universe = "616",
            activeNodeCodename = null, updateChannel = "stable", factors = ClearanceFactors(hydra = true),
        )
        assertEquals(7, hydra.clearanceLevel)
        assertTrue(hydra.hydraMode)
        assertEquals(ZolaTerminal.HYDRA_ALREADY, ZolaTerminal.respond("/hydra", hydra).lines)
    }

    @Test
    fun hydraInHydraModeIsAlreadyActiveAndNoRequest() {
        val reply = ZolaTerminal.respond("/hydra", facts.copy(hydraMode = true, clearanceLevel = 7))
        assertEquals(
            listOf(
                "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
                "[SHIELD] SHIELD CLEARANCE LEVEL 7 :: КОНТРОЛЬ ПОТЕРЯН",
            ),
            reply.lines,
        )
        assertFalse(reply.hydraRequest, "режим уже включён — повторный запрос не нужен")
    }

    @Test
    fun unknownCommandGivesHint() {
        val reply = ZolaTerminal.respond("/nope", facts)
        assertEquals(listOf("[CORE] неизвестная команда :: /status · /clearance · /branch · /hydra"), reply.lines)
        assertFalse(reply.hydraRequest)
        assertEquals(ZolaTerminal.UNKNOWN_LINE, ZolaTerminal.respond("hello", facts).lines.single())
    }

    @Test
    fun commandsAreCaseAndSpaceInsensitive() {
        assertEquals(ZolaTerminal.respond("/status", facts).lines, ZolaTerminal.respond("  /STATUS ", facts).lines)
        assertEquals(ZolaTerminal.respond("/branch", facts).lines, ZolaTerminal.respond("/Branch", facts).lines)
    }

    @Test
    fun activationPhraseIsSecondEntryAndOnlySignals() {
        val reply = ZolaTerminal.respond("hail hydra", facts)
        assertEquals(listOf("[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"), reply.lines)
        assertTrue(reply.hydraRequest)
        val winter = ZolaTerminal.respond("ржавый", facts)
        assertEquals(listOf("[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"), winter.lines)
        assertTrue(winter.hydraRequest)
        // Уже в режиме — только отчёт, без повторного запроса.
        val again = ZolaTerminal.respond("hail hydra", facts.copy(hydraMode = true, clearanceLevel = 7))
        assertFalse(again.hydraRequest)
        assertEquals(ZolaTerminal.HYDRA_ALREADY, again.lines)
    }

    @Test
    fun commandListMatchesRadar() {
        assertEquals(listOf("/status", "/clearance", "/branch", "/hydra"), ZolaTerminal.COMMANDS)
        assertTrue(LorePhrases.normalize("  Hello,  WORLD. ") == "hello world")
    }
}
