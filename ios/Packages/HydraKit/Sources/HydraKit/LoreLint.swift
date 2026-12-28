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

    /// Все строки лора слоя 3.3 — константы и строки, которые терминал собирает из реальных фактов.
    public static func loreSources() -> [String] {
        let facts = ZolaTerminal.TerminalFacts(
            appVersion: "0.8.7", edition: "Pro", connectionState: "Подключено", clearanceLevel: 3,
            universe: "616", activeNodeCodename: "HELICARRIER", updateChannel: "stable", hydraMode: false
        )
        let samples = ZolaTerminal.COMMANDS.flatMap { ZolaTerminal.respond($0, facts).lines } + ZolaTerminal.respond("/nope", facts).lines
        return ShieldClearance.LABELS + [ShieldClearance.CONTROL_LOST, ShieldClearance.badge(1), ShieldClearance.title(1)] +
            LorePhrases.allLoreStrings() + LoreCodenames.NAMES + ObservationLog.allLoreStrings() + samples
    }
}
