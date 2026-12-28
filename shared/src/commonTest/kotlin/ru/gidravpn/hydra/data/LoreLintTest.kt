package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.LoreLint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Эталон общий с `LoreLintTests` в Swift (HydraKit): те же запретные строки — те же вердикты на обеих платформах. */
class LoreLintTest {
    /** Строки `HYDRA_LOGS` «Радара», которые в HydraVPN не переносятся — линтер обязан их поймать. Лежат только в тесте. */
    private val radarForbidden = listOf(
        "[ZOLA_AI] Scanning Project Insight targets: Banner_B, Strange_S, Iowa_Valedictorian...",
        "[ZOLA_AI] STEVEN_ROGERS :: THREAT_STATUS=SUPER_SOLDIER // NICK_FURY: COMPROMISED",
        "[16.12.1991] WINTER_SOLDIER_PROTOCOL :: CODE_17 // TARGET: STARK_CONVOY",
        "[MEMORIAL_HASH] Ezekiel 25:17 — \"The path of the righteous man...\" [STATUS: DECEASED_OVERRIDE]",
        "[SEC_CHANNEL] Mitchell Carson -> Ten Rings Syndicate: Yellowjacket_Particles_Transfer [ENCRYPTED]",
        "[ZOLA_AI] МАРИЯ ХИЛЛ / ФИЛ КОЛСОН :: досье агента запрошено [EYES_ONLY]",
        "[QUADJET] Кваджет-канал :: зашифрованный отчёт Хеликерьера #17 :: готовность 87%",
        "Shield clearance :: see marvel.com",
    )

    @Test
    fun ownLoreIsClean() {
        val sources = LoreLint.loreSources()
        assertTrue(sources.size > 40, "sources=${sources.size}")
        assertEquals(emptyList(), LoreLint.check(sources), LoreLint.check(sources).joinToString("\n"))
    }

    @Test
    fun everyTerminalBranchIsLinted() {
        // Каждая команда во всех трёх состояниях (обычное, без узла, Hail Hydra) и обе активационные фразы.
        val sources = LoreLint.loreSources()
        val expectedFromEachBranch = listOf(
            "[SHIELD] PRO 0.8.7 :: SHIELD CLEARANCE LEVEL 3 :: Подключено",
            "[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ НЕ ВЫБРАН",
            "[SHIELD] Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7",
            "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОТКРЫТ",
            "[QUADJET] КВАДЖЕТ-КАНАЛ :: STABLE :: ПЕРЕХВАЧЕН",
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
            "[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ",
            "[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ",
            "[CORE] неизвестная команда :: /status · /clearance · /branch · /hydra",
        )
        for (line in expectedFromEachBranch) assertTrue(line in sources, "not linted: $line")
    }

    @Test
    fun lintCatchesEveryRadarHydraLogLine() {
        for (line in radarForbidden) {
            assertTrue(LoreLint.check(listOf(line)).isNotEmpty(), "not caught: $line")
        }
    }

    @Test
    fun lintCatchesHateSymbolsAndForeignRunes() {
        assertTrue(LoreLint.check(listOf("x \u534D y")).isNotEmpty(), "swastika")
        assertTrue(LoreLint.check(listOf("x \u16DF y")).isNotEmpty(), "odal rune")
        assertTrue(LoreLint.check(listOf("sieg heil")).isNotEmpty())
        assertTrue(LoreLint.check(listOf("caf\u00E9")).isNotEmpty(), "iso-8859-1 é")
        assertTrue(LoreLint.check(listOf("обход 100%")).isNotEmpty())
        assertTrue(LoreLint.check(listOf("see disney.com")).isNotEmpty())
    }

    @Test
    fun lintAllowsFilmRunesCyrillicAndTypographicDots() {
        assertEquals(emptyList(), LoreLint.check(listOf("ᚼ · ᚤ · ᛞ · ᚱ · ᚨ", "Щ.И.Т. // уровень допуска", "HAIL HYDRA. INSIGHT IS INEVITABLE.", "a → b")))
    }

    @Test
    fun lintCatchesEachForbiddenMarkerIndividually() {
        for (marker in LoreLint.FORBIDDEN_MARKERS + LoreLint.FORBIDDEN_DOMAINS + LoreLint.FORBIDDEN_HATE) {
            assertTrue(LoreLint.check(listOf("x $marker y")).isNotEmpty(), "marker not caught: $marker")
        }
    }
}
