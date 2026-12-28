import Foundation

/// «Живая консоль» ZOLA-OS (0.8.7) — копия `ZolaConsole.kt`: `[ZOLA-AI]`, `[INSIGHT]`, `[TVA-MONITOR]`.
/// На вход идут только реальные события (смена состояния, настоящая строка журнала, реестр узлов); метрики не выдумываются.
public enum ZolaConsole {
    public enum Tag: String, Sendable { case tvaMonitor = "TVA-MONITOR", zolaAi = "ZOLA-AI", insight = "INSIGHT" }

    public enum Event: Sendable {
        case state(String, serverName: String?)
        case log(String)
        case servers(Int)
        case selected(String?)
    }

    public struct Line: Equatable, Sendable {
        public let tag: Tag
        public let text: String
        public init(tag: Tag, text: String) { self.tag = tag; self.text = text }
    }

    public static let INSIGHT_KEYWORDS: [String] = ["kill switch", "разорв", "ошибк", "переподключение не удалось", "блокирован"]
    public static let MAX_LINES = 40

    /// Новые строки события (0..2) — платформа дописывает их в конец ленты.
    public static func reduce(_ event: Event) -> [Line] {
        switch event {
        case .state(let state, let serverName):
            return [Line(tag: .tvaMonitor, text: "STATUS → \(state)\(serverName.map { " · \($0)" } ?? "")")]
        case .servers(let count):
            return [Line(tag: .tvaMonitor, text: "REGISTRY · \(count) node(s)")]
        case .selected(let serverName):
            return [Line(tag: .tvaMonitor, text: "SELECT · \(serverName ?? "—")")]
        case .log(let line):
            let clean = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if clean.isEmpty { return [] }
            return [Line(tag: .zolaAi, text: clean)] + (insightOf(clean).map { [$0] } ?? [])
        }
    }

    /// «Озарение»: строка журнала с ключевым словом получает отдельную строку `[INSIGHT]`.
    public static func insightOf(_ logLine: String) -> Line? {
        let lower = logLine.lowercased()
        guard let hit = INSIGHT_KEYWORDS.first(where: { lower.contains($0) }) else { return nil }
        return Line(tag: .insight, text: "\(hit) → \(String(logLine.prefix(80)))")
    }

    public static func label(_ tag: Tag) -> String { "[\(tag.rawValue)]" }
}
