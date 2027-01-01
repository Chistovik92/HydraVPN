package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr

/**
 * Кодовые слова Зимнего Солдата и активационные фразы Г.И.Д.Р.А. — второй (после 5 тапов) вход в Hail Hydra
 * (0.8.7, слой 3.3). Списки перенесены из «Радара» (`landing/src/data.ts`: `WINTER_SOLDIER_CODES`,
 * `HYDRA_ACTIVATION_PHRASES`) один в один, чтобы бот и клиент понимали одни и те же слова.
 *
 * [isActivationPhrase] только **распознаёт** ввод и возвращает `true`: она ничего не включает и не отключает.
 * Хост-приложение по этому сигналу показывает тот же явный диалог подтверждения «Паранойя», что и после 5 тапов.
 */
object LorePhrases {
    /** Полная фраза активации из фильма — тоже в списке «Радара». */
    val ACTIVATION_PHRASE = tr("sd779109352")

    /** Кодовые слова Зимнего Солдата (русский и английский варианты) — как в «Радаре». */
    val WINTER_SOLDIER_CODES: List<String> = listOf(
        tr("se3f517e638"), tr("sa330cad892"), tr("s4997d2cf5d"), tr("s6768be7202"), tr("s69005e89f9"), tr("sd2c2965815"), tr("sa65b9764b6"), tr("sbc3b25779e"), tr("sec47b933d9"), tr("s5b6dc141ba"),
        "longing", "rusted", "seventeen", "daybreak", "furnace", "nine", "benign", "homecoming", "one", "freight car",
        tr("sf9bf482648"), tr("s2691af8247"), "code 17", "code17", tr("s173adbc203"), "winter soldier",
    )

    /** Альтернативные фразы активации H.Y.D.R.A. — как в «Радаре». */
    val HYDRA_ACTIVATION_PHRASES: List<String> = listOf(
        "hail hydra",
        tr("s3280897884"),
        tr("s95ead4c93c"),
        tr("sf54eef2d2e"),
        tr("scc1ebb71ca"),
        tr("s3dbfbfeeb0"),
        tr("sf9d316e3b1"),
        "project insight",
        tr("s72fcfd96a4"),
        "triskelion",
        tr("s907e82b800"),
        tr("s3ce5325851"),
        ACTIVATION_PHRASE,
    )

    /** Нормализация ровно как в `ZolaTerminal.tsx`: trim → lowercase → убрать `,;.!` → схлопнуть пробелы. */
    fun normalize(input: String): String =
        input.trim().lowercase().replace(",", "").replace(";", "").replace(".", "").replace("!", "")
            .replace(Regex("\\s+"), " ")

    /** Распознать ввод как кодовое слово Зимнего Солдата. */
    fun isWinterSoldierCode(input: String): Boolean {
        val n = normalize(input)
        return WINTER_SOLDIER_CODES.any { n == it.lowercase() }
    }

    /** Распознать ввод как активационную фразу Г.И.Д.Р.А. */
    fun isHydraActivationPhrase(input: String): Boolean {
        val n = normalize(input)
        return HYDRA_ACTIVATION_PHRASES.any { n == it.lowercase() }
    }

    /** Второй вход в Hail Hydra: кодовое слово **или** активационная фраза. Ничего не включает — только сигнал. */
    fun isActivationPhrase(input: String): Boolean = isWinterSoldierCode(input) || isHydraActivationPhrase(input)

    /** Все строковые константы лора этого файла — для линтера ([LoreLint]). */
    fun allLoreStrings(): List<String> = listOf(ACTIVATION_PHRASE) + WINTER_SOLDIER_CODES + HYDRA_ACTIVATION_PHRASES
}
