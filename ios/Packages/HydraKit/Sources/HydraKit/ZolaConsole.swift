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
        /// Строка «Журнала наблюдений» — реальное событие, собранное хостом (подписка, geo-базы, проверка обновлений).
        case journal(String)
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
            let suffix = serverName.map { " · \($0)" } ?? ""
            return [Line(tag: .tvaMonitor, text: LL("lor_059", state, suffix, fallback: "STATUS → \(state)\(suffix)"))]
        case .servers(let count):
            return [Line(tag: .tvaMonitor, text: LL("lor_060", NSNumber(value: count), fallback: "REGISTRY · %@ node(s)"))]
        case .selected(let serverName):
            return [Line(tag: .tvaMonitor, text: LL("lor_061", serverName ?? "—", fallback: "SELECT · \(serverName ?? "—")"))]
        case .log(let line):
            let clean = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if clean.isEmpty { return [] }
            return [Line(tag: .zolaAi, text: clean)] + (insightOf(clean).map { [$0] } ?? [])
        case .journal(let line):
            let clean = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if clean.isEmpty { return [] }
            return [Line(tag: .tvaMonitor, text: clean)]
        }
    }

    /// Полный шаг ленты (как `ZolaConsole.reduce(lines, event)` в Kotlin): новая лента после события.
    /// Строка журнала повтором подряд не дублируется.
    public static func reduce(_ lines: [Line], _ event: Event) -> [Line] {
        if case .journal = event, let last = lines.last {
            let added = reduce(event)
            if added.count == 1 && added[0] == last { return lines }
        }
        return Array((lines + reduce(event)).suffix(MAX_LINES))
    }

    /// «Озарение»: строка журнала с ключевым словом получает отдельную строку `[INSIGHT]`.
    public static func insightOf(_ logLine: String) -> Line? {
        let lower = logLine.lowercased()
        guard let hit = INSIGHT_KEYWORDS.first(where: { lower.contains($0) }) else { return nil }
        return Line(tag: .insight, text: "\(hit) → \(String(logLine.prefix(80)))")
    }

    public static func label(_ tag: Tag) -> String { "[\(tag.rawValue)]" }
}
