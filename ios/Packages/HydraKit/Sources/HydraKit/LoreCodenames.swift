import Foundation

/// Кодовые имена из расширенного канона (0.8.7, слой 3.3) — только новые имена слоя 3.3. Полная копия `LoreCodenames.kt`:
/// имя присваивается только реально существующему серверу/каналу, детерминированно от реального идентификатора.
public enum LoreCodenames {
    public static let NAMES: [String] = [
        "HELICARRIER",
        "TRISKELION",
        "QUADJET-CHANNEL",
        "SECTOR-LEHIGH",
        "CAMP-LEHIGH-NJ",
        "OUTPOST-616",
    ]

    /// `nil` для пустого/пробельного идентификатора — имя присваивается только реальному узлу.
    public static func of(_ realId: String) -> String? {
        let s = realId.trimmingCharacters(in: .whitespaces)
        if s.isEmpty { return nil }
        return NAMES[Int(MarvelTimeline.hash("codename|" + s.lowercased()) % UInt32(NAMES.count))]
    }

    /// Строка для карточки узла: `CAMP-LEHIGH-NJ`; без узла — `nil`.
    public static func line(_ realId: String?) -> String? { realId.flatMap(of) }
}
