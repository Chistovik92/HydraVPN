package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

/**
 * Линтер лора (0.8.7, слой 3.3) — те же запреты, что `tools/lint_lore.py` в «Радаре», плюс правило достоверности
 * HydraVPN: в строках лора не должно быть вымышленных метрик и «следящих» формулировок.
 *
 * Чистая функция над списком строк: [check] возвращает список нарушений (пусто — чисто). Ей передаются все строковые
 * константы лора ([loreSources]); тест `LoreLintTest` гоняет её на каждом прогоне, а строки из `HYDRA_LOGS` «Радара»
 * (они лежат только в тесте, не в сборке) — контроль, что линтер действительно ловит запретное.
 */
object LoreLint {
    /** Слова-маркеры вымышленных метрик/слежки из `HYDRA_LOGS` «Радара» — в VPN-клиенте не переносятся. */
    val FORBIDDEN_MARKERS: List<String> = listOf(
        "Scanning", "THREAT_STATUS", "TARGET:", "MEMORIAL", "DECEASED", "[ENCRYPTED", "ENCRYPTED]", "COMPROMISED", "EYES_ONLY",
    )

    /** Чужие бренды/домены — как в «Радаре». */
    val FORBIDDEN_DOMAINS: List<String> = listOf("marvel.com", "cdn.marvel.com", "disney.com", "marvelstatic.com")

    /** Реальные лозунги и символы ненависти — в каноне «Радара» запрещены; фраза фильмов «Hail Hydra» и руны-декор — не они. */
    val FORBIDDEN_HATE: List<String> = listOf(
        "sieg heil", "heil hitler", "blood and soil", "blood & soil", "white power", "rahowa", "14 words", "14words",
        "\u5350", "\u534D", // 卐 卍
        "\u16DF",           // ᛟ — руна Одаль, используется неонацистами
        "\u16CB\u16CB",     // ᛋᛋ — сдвоенная руна зиг, эмблема СС
    )

    /** Руны-декор из «Радара» (`ᚼ ᚤ ᛞ ᚱ ᚨ`) — единственные разрешённые руны; прочие не-ASCII символы вне кириллицы запрещены. */
    const val ALLOWED_RUNES = "\u16BC\u16A4\u16DE\u16B1\u16A8"

    /** Типографика, разрешённая в строках лора: `·` и `→`. */
    const val ALLOWED_PUNCT = "\u00B7\u2192"

    /** Проценты в строках лора — фиктивные метрики. */
    val PERCENT: Regex = Regex("\\d+%")

    fun check(lines: List<String>): List<String> {
        val bad = mutableListOf<String>()
        for (line in lines) {
            if (FORBIDDEN_MARKERS.any { line.contains(it, ignoreCase = true) }) bad += t("sd445767e8c", "вымышленная метрика/слежка: {0}", line)
            if (FORBIDDEN_DOMAINS.any { line.contains(it, ignoreCase = true) }) bad += t("s551cdedd0b", "чужой бренд: {0}", line)
            if (FORBIDDEN_HATE.any { line.contains(it, ignoreCase = true) }) bad += t("s4ae501ec87", "символ/лозунг ненависти: {0}", line)
            if (PERCENT.containsMatchIn(line)) bad += t("sc054a5ad86", "фиктивный процент: {0}", line)
            val forbiddenChar = line.firstOrNull { ch ->
                val c = ch.code
                !(c < 0x80 || c in 0x0400..0x04FF || ALLOWED_RUNES.contains(ch) || ALLOWED_PUNCT.contains(ch))
            }
            if (forbiddenChar != null) {
                bad += t("sd71cae18b0", "запрещённый символ U+{0}: {1}", forbiddenChar.code.toString(16).uppercase().padStart(4, '0'), line)
            }
        }
        return bad.distinct()
    }

    /**
     * Все строки лора слоя 3.3 — константы и каждая ветка строк, которые терминал собирает из реальных фактов:
     * обычное состояние, без узла, уровень 7, режим Hail Hydra, отказ `/hydra`, активационные фразы.
     */
    fun loreSources(): List<String> {
        fun facts(level: Int, hydra: Boolean, node: String?) = ZolaTerminal.TerminalFacts(
            appVersion = "0.8.7", edition = "Pro", connectionState = tr("s20bebc0c62"), clearanceLevel = level,
            universe = "616", activeNodeCodename = node, updateChannel = "stable", hydraMode = hydra,
        )
        val states = listOf(facts(3, false, "HELICARRIER"), facts(1, false, null), facts(7, true, "TRISKELION"))
        val samples = states.flatMap { f ->
            (ZolaTerminal.COMMANDS + listOf("/nope", "hello", "hail hydra", tr("sa330cad892"))).flatMap { ZolaTerminal.respond(it, f).lines }
        }
        return ShieldClearance.LABELS + listOf(
            ShieldClearance.CONTROL_LOST, ShieldClearance.badge(1), ShieldClearance.title(1),
            ShieldClearance.titleWithControl(ClearanceFactors(hydra = true)),
        ) + LorePhrases.allLoreStrings() + ZolaLore.CODENAMES + ZolaLore.CANON_TERMS + ObservationLog.allLoreStrings() + samples +
            // Хуки 0.8.7: строки консоли из «Журнала наблюдений» и пояснение кода доступа.
            ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Journal(ObservationLog.subscriptionSynced("s", 1))).map { it.text } +
            listOf(AccessCode.of("install-id"), AccessCode.EMPTY_INPUT_CODE)
    }
}
