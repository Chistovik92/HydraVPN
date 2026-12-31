import Foundation

/// Ссылка профиля «Обход DPI» (0.7.13), порт `ByeDpiLink` с Android: `byedpi://?s=<стратегия, URL-кодированная>&e=<движок>#<имя>`.
/// Профиль: address = 127.0.0.1, порт не используется, стратегия — в extra.strategy (пустая или битая — умолчание движка из ссылки),
/// движок — в extra.engine (0.8.6).
/// Движок `e`: `spoofdpi` для SpoofDPI; отсутствует — ByeDPI (ссылка профилей ByeDPI не изменилась).
public enum ByeDpiLink {
    private static let prefix = "byedpi://"

    public static func parse(_ link: String) -> ServerProfile? {
        guard link.lowercased().hasPrefix(prefix) else { return nil }
        let body = String(link.dropFirst(prefix.count))
        let namePart = body.contains("#") ? String(body[body.index(after: body.firstIndex(of: "#")!)...]) : ""
        let name = namePart.removingPercentEncoding.flatMap { $0.isEmpty ? nil : $0 } ?? LL("hk_dpi_bypass", fallback: "Обход DPI")
        let head = body.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        let query = head.contains("?") ? String(head[head.index(after: head.firstIndex(of: "?")!)...]) : ""
        let params = query.split(separator: "&").map(String.init)
        let raw = params.first { $0.hasPrefix("s=") }.map { String($0.dropFirst(2)) } ?? ""
        // строгий декодер: битая кодировка → умолчание своего движка, а не сырая строка в аргументы движка
        let engine = DpiEngine.fromId(params.first { $0.hasPrefix("e=") }.map { String($0.dropFirst(2)) })
        let strategy = raw.removingPercentEncoding.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 } ?? DpiStrategies.defaultFor(engine)
        return profile(name: name, strategy: strategy, engine: engine)
    }

    public static func build(_ p: ServerProfile) -> String {
        let engine = DpiEngine.of(p)
        let s = (p.extraObject["strategy"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? DpiStrategies.defaultFor(engine)
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_.~"))
        let enc = { (x: String) in x.addingPercentEncoding(withAllowedCharacters: allowed) ?? x }
        return "\(prefix)?s=\(enc(s))" + (engine == .byedpi ? "" : "&e=\(engine.id)") + "#\(enc(p.name))"
    }

    /// Профиль «Обход DPI» с заданной стратегией и движком.
    public static func profile(name: String, strategy: String, engine: DpiEngine) -> ServerProfile {
        let extra = (try? JSONSerialization.data(withJSONObject: ["strategy": strategy])).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        let p = ServerProfile(name: name, protocolId: ServerProtocol.byedpi.rawValue, address: "127.0.0.1", port: DpiSettings.defaultPort, extra: extra, flag: "🛡️")
        return DpiEngine.withEngine(p, engine)
    }
}
