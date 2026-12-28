import Foundation

/// Кодовые слова Зимнего Солдата и активационные фразы Г.И.Д.Р.А. — второй вход в Hail Hydra (0.8.7, слой 3.3).
/// Полная копия `LorePhrases.kt`: те же списки из «Радара» и та же нормализация, что в `ZolaTerminal.tsx`.
/// `isActivationPhrase` только распознаёт ввод и ничего не включает.
public enum LorePhrases {
    public static let ACTIVATION_PHRASE = "тоска ржавый семнадцать рассвет печь девять добросердечный возвращение на родину один грузовой вагон"

    /// Кодовые слова Зимнего Солдата (русский и английский варианты) — как в «Радаре».
    public static let WINTER_SOLDIER_CODES: [String] = [
        "тоска", "ржавый", "семнадцать", "рассвет", "печь", "девять", "добросердечный", "возвращение на родину", "один", "грузовой вагон",
        "longing", "rusted", "seventeen", "daybreak", "furnace", "nine", "benign", "homecoming", "one", "freight car",
        "код 17", "код17", "code 17", "code17", "протокол зимний солдат", "winter soldier",
    ]

    /// Альтернативные фразы активации H.Y.D.R.A. — как в «Радаре».
    public static let HYDRA_ACTIVATION_PHRASES: [String] = [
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
    ]

    /// Нормализация ровно как в `ZolaTerminal.tsx`: trim → lowercase → убрать `,;.!` → схлопнуть пробелы.
    public static func normalize(_ input: String) -> String {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        var stripped = ""
        for ch in trimmed {
            if ch == "," || ch == ";" || ch == "." || ch == "!" { continue }
            stripped.append(ch)
        }
        // Пробельные символы — Unicode (`Character.isWhitespace`), как `\\s+` в Kotlin.
        var parts: [String] = []
        var current = ""
        for ch in stripped {
            if ch.isWhitespace {
                if !current.isEmpty { parts.append(current); current = "" }
            } else {
                current.append(ch)
            }
        }
        if !current.isEmpty { parts.append(current) }
        return parts.joined(separator: " ")
    }

    public static func isWinterSoldierCode(_ input: String) -> Bool {
        let n = normalize(input)
        return WINTER_SOLDIER_CODES.contains { n == $0.lowercased() }
    }

    public static func isHydraActivationPhrase(_ input: String) -> Bool {
        let n = normalize(input)
        return HYDRA_ACTIVATION_PHRASES.contains { n == $0.lowercased() }
    }

    /// Второй вход в Hail Hydra: кодовое слово **или** активационная фраза. Ничего не включает — только сигнал.
    public static func isActivationPhrase(_ input: String) -> Bool {
        isWinterSoldierCode(input) || isHydraActivationPhrase(input)
    }

    public static func allLoreStrings() -> [String] { [ACTIVATION_PHRASE] + WINTER_SOLDIER_CODES + HYDRA_ACTIVATION_PHRASES }
}
