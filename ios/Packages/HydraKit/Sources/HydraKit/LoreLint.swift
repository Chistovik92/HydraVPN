import Foundation

/// Линтер лора (0.8.7, слой 3.3). Полная копия `LoreLint.kt`: запрет вымышленных метрик/слежки из `HYDRA_LOGS`
/// «Радара», процентов, чужих доменов, символов ненависти и чужих рун; разрешены кириллица, руны-декор «Радара», `·` и `→`.
public enum LoreLint {
    public static let FORBIDDEN_MARKERS: [String] = [
        "Scanning", "THREAT_STATUS", "TARGET:", "MEMORIAL", "DECEASED", "[ENCRYPTED", "ENCRYPTED]", "COMPROMISED", "EYES_ONLY",
    ]
    public static let FORBIDDEN_DOMAINS: [String] = ["marvel.com", "cdn.marvel.com", "disney.com", "marvelstatic.com"]
    public static let FORBIDDEN_HATE: [String] = [
        "sieg heil", "heil hitler", "blood and soil", "blood & soil", "white power", "rahowa", "14 words", "14words",
        "\u{5350}", "\u{534D}",
        "\u{16DF}",
        "\u{16CB}\u{16CB}",
    ]
    /// Руны-декор из «Радара» (`ᚼ ᚤ ᛞ ᚱ ᚨ`).
    public static let ALLOWED_RUNES = "\u{16BC}\u{16A4}\u{16DE}\u{16B1}\u{16A8}"
    public static let ALLOWED_PUNCT = "\u{00B7}\u{2192}"

    private static let percentRegex = try! NSRegularExpression(pattern: "\\d+%")

    public static func check(_ lines: [String]) -> [String] {
        var bad: [String] = []
        for line in lines {
            let lower = line.lowercased()
            if FORBIDDEN_MARKERS.contains(where: { lower.contains($0.lowercased()) }) { bad.append("вымышленная метрика/слежка: \(line)") }
            if FORBIDDEN_DOMAINS.contains(where: { lower.contains($0.lowercased()) }) { bad.append("чужой бренд: \(line)") }
            if FORBIDDEN_HATE.contains(where: { lower.contains($0.lowercased()) }) { bad.append("символ/лозунг ненависти: \(line)") }
            let range = NSRange(line.startIndex..., in: line)
            if percentRegex.firstMatch(in: line, range: range) != nil { bad.append("фиктивный процент: \(line)") }
            if let ch = line.first(where: { !isAllowed($0) }) {
                let hex = String(ch.unicodeScalars.first!.value, radix: 16, uppercase: true)
                bad.append("запрещённый символ U+\(hex.count < 4 ? String(repeating: "0", count: 4 - hex.count) : "")\(hex): \(line)")
            }
        }
        return Array(Set(bad)).sorted()
    }

    private static func isAllowed(_ ch: Character) -> Bool {
        guard let c = ch.unicodeScalars.first?.value else { return false }
        return c < 0x80 || (0x0400...0x04FF).contains(c) || ALLOWED_RUNES.contains(ch) || ALLOWED_PUNCT.contains(ch)
    }

    /// Все строки лора слоя 3.3 — константы и каждая ветка строк, которые терминал собирает из реальных фактов.
    public static func loreSources() -> [String] {
        func facts(_ level: Int, _ hydra: Bool, _ node: String?) -> ZolaTerminal.TerminalFacts {
            ZolaTerminal.TerminalFacts(appVersion: "0.8.7", edition: "Pro", connectionState: "Подключено", clearanceLevel: level,
                                       universe: "616", activeNodeCodename: node, updateChannel: "stable", hydraMode: hydra)
        }
        let states = [facts(3, false, "HELICARRIER"), facts(1, false, nil), facts(7, true, "TRISKELION")]
        var inputs: [String] = ZolaTerminal.COMMANDS
        inputs += ["/nope", "hello", "hail hydra", "ржавый"]
        var samples: [String] = []
        for f in states {
            for input in inputs { samples += ZolaTerminal.respond(input, f).lines }
        }
        // Явные типы и поэтапные append: одна цепочка `+` из десяти массивов не выводится компилятором
        // Swift 5.10 на macos-13 за разумное время ("unable to type-check this expression in reasonable time").
        var sources: [String] = ShieldClearance.LABELS
        sources += [
            ShieldClearance.CONTROL_LOST, ShieldClearance.badge(1), ShieldClearance.title(1),
            ShieldClearance.titleWithControl(ClearanceFactors(hydra: true)),
        ]
        sources += LorePhrases.allLoreStrings()
        sources += ZolaLore.CODENAMES
        sources += ZolaLore.CANON_TERMS
        sources += ObservationLog.allLoreStrings()
        sources += samples
        // Хуки 0.8.7: строка консоли из «Журнала наблюдений» и код доступа.
        sources += ZolaConsole.reduce(.journal(ObservationLog.subscriptionSynced(name: "s", count: 1))).map(\.text)
        sources += [AccessCode.of("install-id"), AccessCode.EMPTY_INPUT_CODE]
        return sources
    }
}
