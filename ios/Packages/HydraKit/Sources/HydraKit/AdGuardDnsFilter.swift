import Foundation

/// Блокировка рекламы и трекеров без сервера (0.8.7, задача 5.2 шаг 2): список доменов AdGuard DNS Filter →
/// rule_set для sing-box внутри того же туннеля. Зеркало `AdGuardDnsFilter` в shared (Kotlin).
/// Список обновляется только вместе с приложением (ничего не скачивается в рантайме).
public enum AdGuardDnsFilter {
    public static let tag = "adguard-dns-filter"
    /// Официальный адрес списка (AdGuard DNS filter, id 1 в HostlistsRegistry).
    public static let sourceURL = "https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt"
    public static let version = "1.0.91.63"
    public static let lastModified = "2026-12-28"
    public static let asset = "adguard-dns-filter"
    public static let domainCount = 211177
    public static let sha256 = "9adba8de5fe2cdfd10e9661d484141afbe492dfe1ec9fa60ded25b2b0a2a8589"

    private static let hostRegex = try! NSRegularExpression(pattern: "^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

    private static func host(_ pattern: Substring) -> String? {
        guard pattern.hasPrefix("||") else { return nil }
        let h = pattern.dropFirst(2)
        let t = h.hasSuffix("^") ? h.dropLast() : h
        return t.isEmpty ? nil : String(t)
    }

    /// Фильтр в синтаксисе AdGuard → отсортированные доменные суффиксы (те же правила, что в Kotlin-версии).
    public static func convert(_ filterText: String) -> [String] {
        var blocked: Set<String> = [], exceptions: Set<String> = [], disabled: Set<String> = []
        for raw in filterText.split(separator: "\n", omittingEmptySubsequences: false) {
            let line = raw.trimmingCharacters(in: .whitespaces).lowercased()
            if line.isEmpty || line.hasPrefix("!") { continue }
            if line.hasPrefix("@@") {
                if let h = host(line.dropFirst(2).prefix { $0 != "$" }) { exceptions.insert(h) }
                continue
            }
            let pattern = line.prefix { $0 != "$" }
            if line.contains("$badfilter") {
                if let h = host(pattern) { disabled.insert(h) }
                continue
            }
            guard let h = host(pattern) else { continue }
            let range = NSRange(h.startIndex..., in: h)
            if hostRegex.firstMatch(in: h, range: range) != nil { blocked.insert(h) }
        }
        blocked.subtract(disabled)
        blocked = blocked.filter { b in !exceptions.contains { b == $0 || b.hasSuffix("." + $0) } }
        return blocked.filter { b in
            let parts = b.split(separator: ".").map(String.init)
            return !(1..<max(parts.count - 1, 1)).contains { blocked.contains(parts[$0...].joined(separator: ".")) }
        }.sorted()
    }

    /// Поставляемый файл: строки `! …` — заголовок, остальные — по домену.
    public static func parseShipped(_ text: String) -> [String] {
        text.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && !$0.hasPrefix("!") }
    }

    /// rule_set типа `inline`, кусками по [chunk] доменов.
    public static func ruleSet(_ domains: [String], chunk: Int = 20000) -> [String: Any] {
        var rules: [[String: Any]] = []
        var i = 0
        while i < domains.count {
            rules.append(["domain_suffix": Array(domains[i..<min(i + chunk, domains.count)])])
            i += chunk
        }
        return ["type": "inline", "tag": tag, "rules": rules]
    }

    /// Список из ресурса туннеля/приложения; nil — файл не читается (блокировка не включится молча).
    public static func shippedDomains(bundle: Bundle = .main) -> [String]? {
        guard let url = bundle.url(forResource: asset, withExtension: "txt"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
        let d = parseShipped(text)
        return d.isEmpty ? nil : d
    }
    /// Ядра, где туннель обслуживает sing-box (сам или как мост над sidecar) — только там правила применимы.
    public static func engineSupports(_ engine: Engine?) -> Bool {
        switch engine {
        case nil, .singBox?, .socksBridge?, .byeDpi?: true
        default: false
        }
    }
}

/// Факт «правило блокировки есть в конфиге работающего туннеля» — пишет расширение при старте сессии,
/// читает приложение (как TelegramProxyRuntime). Файл — в общем каталоге App Group.
public enum AdBlockRuntime {
    public struct Session { public let id = UUID(); public init() {} }
    private struct PublishedState: Codable { var sessionID: UUID; var active: Bool }
    private static let lock = NSLock()
    private static func url(_ store: HydraStore) -> URL { store.directory.appendingPathComponent("adblock-runtime.json") }
    private static func readState(_ store: HydraStore) -> PublishedState? {
        guard let data = try? Data(contentsOf: url(store)) else { return nil }
        return try? JSONDecoder().decode(PublishedState.self, from: data)
    }
    private static func write(_ state: PublishedState, _ store: HydraStore) {
        if let d = try? JSONEncoder().encode(state) { try? d.write(to: url(store), options: .atomic) }
    }
    public static func read(store: HydraStore = .shared()) -> Bool {
        lock.lock(); defer { lock.unlock() }
        return readState(store)?.active ?? false
    }
    public static func publish(active: Bool, session: Session, store: HydraStore = .shared()) {
        lock.lock(); defer { lock.unlock() }
        write(PublishedState(sessionID: session.id, active: active), store)
    }
    public static func clear(session: Session, store: HydraStore = .shared()) {
        lock.lock(); defer { lock.unlock() }
        guard let s = readState(store), s.sessionID == session.id else { return }
        write(PublishedState(sessionID: session.id, active: false), store)
    }
}

/// Честный статус блокировки для экрана «Блокировка рекламы» (зеркало AdBlockStatus в Kotlin).
public enum AdBlockStatus: Equatable, Sendable {
    case off, unsupportedBuild, unsupportedEngine, notConnected, pending, active

    public static func of(enabled: Bool, coreAvailable: Bool, engineSupported: Bool, connected: Bool, activeInConfig: Bool) -> AdBlockStatus {
        if !enabled { return .off }
        if !coreAvailable { return .unsupportedBuild }
        if !engineSupported { return .unsupportedEngine }
        if !connected { return .notConnected }
        return activeInConfig ? .active : .pending
    }
}
