import Foundation

/// Единый вход для схемы `hydra://` (зарегистрирована на всех платформах с 0.8.4-rc1). Обработчики импорта
/// разбирают ссылку только через него и не знают внутренних префиксов:
///  - [subscription] — `hydra://crypt1/…`, зашифрованный адрес подписки ([HydraCryptLink]);
///  - [server] — `hydra://node1/…`, сервер целиком ([HydraNodeLink]).
public enum HydraLink: Sendable {
    case subscription(url: String, name: String?)
    case server(ServerProfile)

    /// nil — ссылка повреждена, создана другой версией Hydra или это не наша схема.
    public static func decode(_ link: String) -> HydraLink? {
        if let p = HydraNodeLink.parse(link) { return .server(p) }
        if let d = HydraCryptLink.decode(link) { return .subscription(url: d.url, name: d.name) }
        return nil
    }
}

/// Сервер без общепринятой ссылки (Sudoku, Bond, Call tunnel, обратный Tunnel, ShadowTLS — их outbound даёт
/// только форк hiddify-sing-box) — формат Hydra `hydra://node1/<base64url>`.
///
/// Полезная нагрузка — компактный JSON с фиксированным порядком ключей (байты детерминированы — закреплены
/// тест-векторы): `{"v":1,"p":<protocolId>,"n":<имя>,"a":<адрес>,"o":<порт>,"k":<uuid/пароль>,"f":<flow>,
/// "s":<sni>,"t":<транспорт>,"r":<путь>,"e":<security>,"l":<alpn>,"i":<fp>,"x":<extra-объект>}`.
/// Открытый текст, как у всех остальных ссылок (`vless://` и т.п.): спрятать адрес от сканеров можно только
/// для подписок (`hydra://crypt1/`).
public enum HydraNodeLink {
    public static let prefix = "hydra://node1/"
    public static let version = 1
    private static let maxPayload = 64 * 1024

    /// Профиль → ссылка. nil — неизвестный протокол, битый `extra` или профиль слишком большой.
    public static func build(_ p: ServerProfile) -> String? {
        guard p.serverProtocol != nil,
              let data = p.extra.data(using: .utf8),
              let extra = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return nil }
        func j(_ v: String) -> String { HydraCryptLink.jsonString(v) }
        let json = "{\"v\":\(version),\"p\":\(j(p.protocolId)),\"n\":\(j(String(p.name.prefix(256)))),\"a\":\(j(p.address))," +
            "\"o\":\(p.port),\"k\":\(j(p.uuidOrPassword)),\"f\":\(j(p.flow)),\"s\":\(j(p.sni)),\"t\":\(j(p.transport))," +
            "\"r\":\(j(p.transportPath)),\"e\":\(j(p.security)),\"l\":\(j(p.alpn)),\"i\":\(j(p.fingerprint)),\"x\":\(sorted(extra))}"
        // Base64.UrlSafe в Kotlin — с padding `=`; байты совпадают с Android/ПК
        let link = prefix + Data(json.utf8).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
        return link.count - prefix.count <= maxPayload ? link : nil
    }

    /// `hydra://node1/…` → профиль. nil — не наш префикс, payload повреждён или протокол неизвестен.
    public static func parse(_ link: String) -> ServerProfile? {
        let t = link.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix(prefix) else { return nil }
        var payload = String(t.dropFirst(prefix.count))
        if let hash = payload.firstIndex(of: "#") { payload = String(payload[..<hash]) }
        while payload.hasSuffix("/") { payload.removeLast() }
        guard !payload.isEmpty, payload.count <= maxPayload else { return nil }
        var b = payload.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while b.count % 4 != 0 { b += "=" }
        guard let data = Data(base64Encoded: b), let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (obj["v"] as? NSNumber)?.intValue == version,
              let proto = ServerProtocol(rawValue: (obj["p"] as? String) ?? ""),
              let extra = obj["x"] as? [String: Any] else { return nil }
        func s(_ k: String) -> String { (obj[k] as? String) ?? "" }
        let address = s("a")
        let port = min(max((obj["o"] as? NSNumber)?.intValue ?? 0, 0), 65535)
        return ServerProfile(
            name: s("n").isEmpty ? "\(proto.displayName) \(address)" : s("n"), protocolId: proto.rawValue,
            address: address, port: port, uuidOrPassword: s("k"), flow: s("f"), sni: s("s"),
            transport: s("t").isEmpty ? "tcp" : s("t"), transportPath: s("r"),
            security: s("e").isEmpty ? "none" : s("e"), alpn: s("l"),
            fingerprint: s("i").isEmpty ? "chrome" : s("i"), extra: HiddifyLinks.jsonText(extra))
    }

    /// Ключи объекта — по алфавиту (порядок UTF-16, как `sorted()` в Kotlin), рекурсивно: байты ссылки
    /// не зависят от реализации JSON на платформе. Числа и true/false — как `Any.toString()` в Kotlin.
    private static func sorted(_ o: Any) -> String {
        if let dict = o as? [String: Any] {
            return "{" + dict.keys.sorted { $0.utf16.lexicographicallyPrecedes($1.utf16) }
                .map { "\(HydraCryptLink.jsonString($0)):\(sorted(dict[$0]!))" }.joined(separator: ",") + "}"
        }
        if let arr = o as? [Any] { return "[" + arr.map(sorted).joined(separator: ",") + "]" }
        if let str = o as? String { return HydraCryptLink.jsonString(str) }
        if HiddifyLinks.jsonIsBool(o) { return (o as? Bool ?? false) ? "true" : "false" }
        if let n = o as? NSNumber { return n.stringValue }
        return o is NSNull ? "null" : "\(o)"
    }
}
