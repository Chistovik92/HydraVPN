import Foundation

/// Кодовые имена ZOLA-OS (0.8.7). Полная копия `ZolaLore.kt`: тот же список, тот же ключ и тот же хэш
/// (`MarvelTimeline.hash`), поэтому сервер получает одно и то же имя на iOS, Android и ПК — общие векторы
/// в `ZolaLoreTests`. Имя — украшение: оно не меняет маршрут и безопасность и ничего не говорит о реальном сервере.
///
/// **Единственный словарь кодовых имён проекта** (указание владельца 29.12.2026: «слей все словари в один»):
/// второй словарь (`LoreCodenames`) удалён, список и правило выбора живут только здесь и в `ZolaLore.kt`.
public enum ZolaLore {
    /// Кодовые имена узлов — план 0.8.7 (§3.2). Порядок как в Kotlin. Добавление или перестановка имени меняет
    /// `% count` и тем самым переименовывает **все** узлы у всех пользователей — такое изменение принимается
    /// владельцем, а не делается попутно.
    private static let DICTIONARY: [String] = [
        "TESSERACT-GATE", "SECTOR-LEHIGH-NL", "BUNKER-KRAUS-DE", "SIBERIA-BASE-FI", "CAMP-LEHIGH-NJ", "OUTPOST-616",
    ]

    /// Кодовые имена узлов в порядке словаря — только для чтения (тесты, линтер).
    public static let CODENAMES: [String] = DICTIONARY

    /// Имена расширенного канона (§3.3) — это **не** словарь узлов: `HELICARRIER`/`TRISKELION` живут в текстах
    /// терминала и журнала, `QUADJET-CHANNEL` — название канала обновлений в `/branch`. В присвоении имён не участвуют.
    public static let CANON_TERMS: [String] = ["HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH"]

    /// Имя приложения без выбранного сервера — Земля-616.
    public static let DEFAULT_CODENAME = "OUTPOST-616"

    public static let TAPE_TITLE = "ZOLA TAPE BANKS"
    public static let TAPE_BANKS: [String] = ["BANK-A // TESSERACT", "BANK-B // LEHIGH", "BANK-C // SIBERIA"]

    /// Единственная функция «идентификатор → имя»: хэш `MarvelTimeline.hash` по модулю размера словаря.
    /// Пустой ключ — `DEFAULT_CODENAME`.
    public static func codeNameOfKey(_ key: String) -> String {
        if key.isEmpty { return DEFAULT_CODENAME }
        return DICTIONARY[Int(MarvelTimeline.hash(key) % UInt32(DICTIONARY.count))]
    }

    /// Кодовое имя сервера — **единственная** точка, через которую узел получает имя (ключ `MarvelTimeline.keyOf`).
    /// Без сервера — `DEFAULT_CODENAME`.
    public static func codeNameOf(_ p: ServerProfile?) -> String {
        p.map { codeNameOfKey(MarvelTimeline.keyOf($0)) } ?? DEFAULT_CODENAME
    }

    public static func labelOf(_ p: ServerProfile?) -> String { codeNameOf(p) }

    /// Имя **реально выбранного** узла или `nil`, если узла нет (честное «узел не выбран»). Имя — то же, что `codeNameOf`.
    public static func codeNameOfNode(_ p: ServerProfile?) -> String? { p.map(codeNameOf) ?? nil }

    /// «Две головы»: резерв есть только если выбранный сервер идёт через реальный узел цепочки (`extra.via`).
    public struct SecondHead: Equatable, Sendable {
        public let node: ServerProfile?
        public let chainDepth: Int
        public var exists: Bool { node != nil }
        public static let none = SecondHead(node: nil, chainDepth: 0)
    }

    public static func secondHeadOf(_ selected: ServerProfile?, _ all: [ServerProfile]) -> SecondHead {
        guard let selected else { return .none }
        let chain = chainOf(selected, all)
        guard let head = chain.first else { return .none }
        return SecondHead(node: head, chainDepth: chain.count)
    }

    public static func viaLabelOf(_ selected: ServerProfile?) -> String? { selected.map(viaOf) ?? nil }

    /// Цепочка профиля от первого перехода до выхода — та же, что `chainOf` в Kotlin (цикл и предел 24 узла).
    static func chainOf(_ p: ServerProfile, _ all: [ServerProfile]) -> [ServerProfile] {
        var out: [ServerProfile] = []
        var seen: Set<Int64> = [p.id]
        var via = viaOf(p)
        while let v = via, out.count < 24 {
            guard let target = nodeId(v), let node = all.first(where: { $0.id == target }) else { break }
            if !seen.insert(node.id).inserted { break }
            out.append(node)
            via = viaOf(node)
        }
        return out
    }

    /// `node-<id>` → id; всё остальное (например `dpi`) — nil.
    private static func nodeId(_ via: String) -> Int64? {
        guard via.hasPrefix("node-") else { return nil }
        return Int64(via.dropFirst(5))
    }
}
