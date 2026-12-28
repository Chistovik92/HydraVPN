package ru.gidravpn.hydra.data.model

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
    const val ACTIVATION_PHRASE = "тоска ржавый семнадцать рассвет печь девять добросердечный возвращение на родину один грузовой вагон"

    /** Кодовые слова Зимнего Солдата (русский и английский варианты) — как в «Радаре». */
    val WINTER_SOLDIER_CODES: List<String> = listOf(
        "тоска", "ржавый", "семнадцать", "рассвет", "печь", "девять", "добросердечный", "возвращение на родину", "один", "грузовой вагон",
        "longing", "rusted", "seventeen", "daybreak", "furnace", "nine", "benign", "homecoming", "one", "freight car",
        "код 17", "код17", "code 17", "code17", "протокол зимний солдат", "winter soldier",
    )

    /** Альтернативные фразы активации H.Y.D.R.A. — как в «Радаре». */
    val HYDRA_ACTIVATION_PHRASES: List<String> = listOf(
        "hail hydra",
        "хайль гидра",
        "слава гидра",
        "гидра",
        "архив гидра",
        "архив г.и.д.р.а.",
        "проект инсайт",
        "project insight",
        "трискелион",
        "triskelion",
        "уровень допуска 7",
        "хеликерьер",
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
