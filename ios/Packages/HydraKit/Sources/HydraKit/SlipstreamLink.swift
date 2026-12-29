import Foundation

/// Slipstream (0.8.7) — порт `SlipstreamLink` с Android/ПК (shared/…/subscription/SlipstreamLink.kt).
///
/// `slipstream://<домен>@<резолвер>[:<порт>][?r=<резолвер>][&r=<резолвер>…]…[&cc=bbr|dcubic][&ka=<мс>][&socks=<порт>]#<имя>`
///
/// Профиль: address — первый резолвер, port — его порт (по умолчанию 53), uuidOrPassword — домен туннеля,
/// transport — "slipstream", extra = {resolvers: ["host:port"…], cc, ka, socks}.
/// Разбор и сборка — те же правила, что в Kotlin: профиль → ссылка → тот же профиль.
/// Ссылка включена в `LinkParser` (0.8.7); подключается профиль только в сборке с библиотекой клиента
/// (`SlipstreamRuntime.available`), иначе протокол скрыт — как движок без бинарника на Android.
public enum SlipstreamLink {
    public static let transport = "slipstream"
    public static let defaultPort = 53
    public static let defaultCc = "dcubic"
    public static let defaultKaMs = 400
    public static let congestion = ["bbr", "dcubic"]
    private static let maxText = 253

    private static let label = try! NSRegularExpression(pattern: "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    /// Незарезервированные символы URL и `-._*` (как java.net.URLEncoder).
    private static let unreserved = CharacterSet(charactersIn:
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._*")

    /// Домен туннеля: имя нижнего регистра из ≥ 2 меток, без схемы, пути, порта и завершающей точки.
    public static func validDomain(_ d: String) -> Bool {
        let s = d.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().droppingTrailingDot
        let parts = s.split(separator: ".", omittingEmptySubsequences: false)
        return s.count >= 4 && s.count <= maxText && parts.count >= 2 &&
            parts.allSatisfy { label.firstMatch(in: String($0), range: NSRange(String($0).startIndex..., in: String($0))) != nil }
    }

    /// Домен или лишённый скобок IP (v4/v6); без пробелов и разделителей URI.
    public static func validHost(_ h: String) -> Bool {
        let s = h.trimmingCharacters(in: .whitespacesAndNewlines)
        return !s.isEmpty && s.count <= maxText && !s.contains { $0.isWhitespace || "/@?#[]".contains($0) }
    }

    /// `host`, `host:port`, `[v6]:port` → хост без скобок и порт (nil — порт не указан; только для `host` и голого IPv6 —
    /// как в Kotlin, `[v6]` без порта считается битой строкой); nil — строка битая.
    public static func splitResolver(_ text: String) -> (host: String, port: Int?)? {
        let p = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if p.isEmpty { return nil }
        if p.hasPrefix("[") {
            let host = String(p.dropFirst().prefix { $0 != "]" })
            let afterBracket = p.firstIndex(of: "]").map { String(p[$0...].dropFirst()) } ?? "x"
            guard afterBracket.hasPrefix(":"), validHost(host) else { return nil }
            return (host, port(String(afterBracket.dropFirst())))
        }
        guard let i = p.lastIndex(of: ":"), !p[..<i].contains(":") else {
            return validHost(p) ? (p, nil) : nil
        }
        let host = String(p[..<i])
        guard validHost(host), let n = port(String(p[p.index(after: i)...])) else { return nil }
        return (host, n)
    }

    /// `host:port` для аргумента `--resolver` (IPv6 — в скобках).
    public static func resolverArg(host: String, port: Int) -> String {
        "\(linkHost(host.droppingBrackets)):\((1...65535).contains(port) ? port : defaultPort)"
    }

    /// Все резолверы профиля: первый (адрес и порт) + `extra.resolvers`.
    public static func resolvers(_ p: ServerProfile) -> [(host: String, port: Int)] {
        let first = (p.address.trimmingCharacters(in: .whitespacesAndNewlines).droppingBrackets,
                     (1...65535).contains(p.port) ? p.port : defaultPort)
        var out = [first]
        for item in (p.extraObject["resolvers"] as? [Any]) ?? [] {
            if let s = item as? String, let r = splitResolver(s) { out.append((r.host, r.port ?? defaultPort)) }
        }
        return out
    }

    /// Управление перегрузкой профиля: `bbr` или `dcubic` (неизвестное — по умолчанию).
    public static func congestion(_ p: ServerProfile) -> String {
        let cc = ((p.extraObject["cc"] as? String) ?? "").trimmingCharacters(in: .whitespaces).lowercased()
        return congestion.contains(cc) ? cc : defaultCc
    }

    /// Интервал keep-alive, мс: 0 — выключен; иначе 100..60000, вне диапазона — по умолчанию.
    public static func keepAliveMs(_ p: ServerProfile) -> Int {
        guard let ka = (p.extraObject["ka"] as? NSNumber)?.intValue else { return defaultKaMs }
        return (ka == 0 || (100...60000).contains(ka)) ? ka : defaultKaMs
    }

    /// Порт SOCKS5-сервера на сервере (справочный) или nil.
    public static func socksPort(_ p: ServerProfile) -> Int? {
        guard let n = (p.extraObject["socks"] as? NSNumber)?.intValue, (1...65535).contains(n) else { return nil }
        return n
    }

    /// nil — это не ссылка Slipstream либо она битая (нет домена, нет резолвера, неизвестный cc).
    public static func parse(_ link: String) -> ServerProfile? {
        let t = link.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix("slipstream://") else { return nil }
        let uri = Uri(t)
        let domain = uri.userInfo.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().droppingTrailingDot
        // Как в Kotlin (`splitResolver(linkHost(uri.host) + …)`): хост из Uri без скобок, поэтому IPv6 первого
        // резолвера заворачивается обратно — иначе `[2001:db8::1]:5353` читался бы как голый адрес с портом 53.
        guard let first = splitResolver(linkHost(uri.host) + (uri.port > 0 ? ":\(uri.port)" : "")), validDomain(domain) else { return nil }
        let q = uri.queryPairs
        var extra: [String: Any] = [:]
        // повторяющийся r= — дополнительные резолверы (в любом порядке с остальными параметрами)
        var extraResolvers: [String] = []
        for pair in q where pair.0 == "r" {
            guard let r = splitResolver(pair.1) else { return nil }
            extraResolvers.append(resolverArg(host: r.host, port: r.port ?? defaultPort))
        }
        let firstArg = resolverArg(host: first.host, port: first.port ?? defaultPort)
        if extraResolvers.contains(where: { $0.caseInsensitiveCompare(firstArg) == .orderedSame }) { return nil }
        if !extraResolvers.isEmpty { extra["resolvers"] = extraResolvers }
        if let v = q.first(where: { $0.0 == "cc" })?.1 {
            let cc = v.trimmingCharacters(in: .whitespaces).lowercased()
            guard congestion.contains(cc) else { return nil }
            if cc != defaultCc { extra["cc"] = cc }
        }
        if let v = q.first(where: { $0.0 == "ka" })?.1 {
            guard let ka = Int(v.trimmingCharacters(in: .whitespaces)), ka == 0 || (100...60000).contains(ka) else { return nil }
            if ka != defaultKaMs { extra["ka"] = ka }
        }
        if let v = q.first(where: { $0.0 == "socks" })?.1 {
            guard let n = port(v) else { return nil }
            extra["socks"] = n
        }
        let name = formDecode(uri.fragment).trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            name: String((name.isEmpty ? "Slipstream \(domain)" : name).prefix(256)),
            protocolId: transport, address: first.host, port: first.port ?? defaultPort,
            uuidOrPassword: domain, transport: transport, extra: LinkParser.json(extra))
    }

    /// Профиль → ссылка; nil — нет домена, адреса или хотя бы одного резолвера. Значения по умолчанию в ссылку не попадают.
    public static func build(_ p: ServerProfile) -> String? {
        let domain = p.uuidOrPassword.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().droppingTrailingDot
        let host = p.address.trimmingCharacters(in: .whitespacesAndNewlines).droppingBrackets
        guard validDomain(domain), validHost(host) else { return nil }
        var extraResolvers: [String] = []
        for item in (p.extraObject["resolvers"] as? [Any]) ?? [] {
            guard let s = item as? String, let r = splitResolver(s) else { return nil }
            extraResolvers.append(resolverArg(host: r.host, port: r.port ?? defaultPort))
        }
        let own = resolverArg(host: host, port: p.port)
        if extraResolvers.contains(where: { $0.caseInsensitiveCompare(own) == .orderedSame }) { return nil }
        var q: [(String, String)] = extraResolvers.map { ("r", $0) }
        if congestion(p) != defaultCc { q.append(("cc", congestion(p))) }
        if keepAliveMs(p) != defaultKaMs { q.append(("ka", String(keepAliveMs(p)))) }
        if let s = socksPort(p) { q.append(("socks", String(s))) }
        let prt = (1...65535).contains(p.port) ? p.port : defaultPort
        let query = q.filter { !$0.1.trimmingCharacters(in: .whitespaces).isEmpty }.map { "\($0.0)=\(enc($0.1))" }.joined(separator: "&")
        let name = p.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return "slipstream://\(enc(domain))@\(linkHost(host))" + (prt == defaultPort ? "" : ":\(prt)") +
            (query.isEmpty ? "" : "?\(query)") + (name.isEmpty ? "" : "#" + enc(p.name))
    }

    // MARK: - Примитивы (те же, что в UriParser.kt)

    private static func port(_ s: String) -> Int? {
        guard let n = Int(s.trimmingCharacters(in: .whitespaces)), (1...65535).contains(n) else { return nil }
        return n
    }

    /// Хост для сборки ссылки: IPv6 — в скобках.
    private static func linkHost(_ h: String) -> String {
        h.contains(":") && !h.hasPrefix("[") ? "[\(h)]" : h
    }

    /// Кодирование строки для URL (java.net.URLEncoder, пробел — `%20`, не `+`).
    private static func enc(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: unreserved) ?? s
    }

    /// Декодирование query/имени (form-encoding: '+' → пробел, как Uri.getQueryParameter); битое — как есть.
    private static func formDecode(_ s: String) -> String {
        s.replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? s
    }

    /// Лёгкий разбор URI (как `UriParser` в Kotlin): authority заканчивается на первом '/', '?' или '#';
    /// userinfo — до последнего '@' внутри authority, percent-декодирован, '+' остаётся '+'.
    private struct Uri {
        let userInfo: String
        let host: String
        let port: Int
        let fragment: String
        let query: String

        init(_ uri: String) {
            let rest = uri.range(of: "://").map { uri[$0.upperBound...] } ?? Substring("")
            let beforeFragment = rest.firstIndex(of: "#").map { rest[..<$0] } ?? rest
            fragment = rest.firstIndex(of: "#").map { String(rest[$0...].dropFirst()) } ?? ""
            query = beforeFragment.firstIndex(of: "?").map { String(beforeFragment[$0...].dropFirst()) } ?? ""
            let beforeQuery = beforeFragment.firstIndex(of: "?").map { beforeFragment[..<$0] } ?? beforeFragment
            let authority = beforeQuery.firstIndex(of: "/").map { beforeQuery[..<$0] } ?? beforeQuery
            let at = authority.lastIndex(of: "@")
            userInfo = at.map { authority[..<$0].replacingOccurrences(of: "+", with: "%2B").removingPercentEncoding ?? String(authority[..<$0]) } ?? ""
            let hostPort = at.map { authority[$0...].dropFirst() } ?? authority
            if hostPort.hasPrefix("["), let close = hostPort.firstIndex(of: "]") {
                host = String(hostPort.dropFirst()[..<close])
                let after = hostPort[close...].dropFirst()
                port = after.hasPrefix(":") ? (Int(after.dropFirst()).map { $0 > 0 ? $0 : -1 } ?? -1) : -1
            } else if let colon = hostPort.firstIndex(of: ":") {
                host = String(hostPort[..<colon])
                port = Int(hostPort[hostPort.index(after: colon)...]) ?? -1
            } else {
                host = String(hostPort)
                port = -1
            }
        }

        /// Все пары query по порядку — параметр может повторяться (`r=…&r=…`).
        var queryPairs: [(String, String)] {
            query.split(separator: "&", omittingEmptySubsequences: false).compactMap { piece in
                let kv = piece.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                guard kv.count == 2, !kv[0].isEmpty else { return nil }
                return (formDecode(String(kv[0])), formDecode(String(kv[1])))
            }
        }
    }
}

private extension StringProtocol {
    var droppingTrailingDot: String { hasSuffix(".") ? String(dropLast()) : String(self) }
    var droppingBrackets: String { hasPrefix("[") && hasSuffix("]") ? String(dropFirst().dropLast()) : String(self) }
}
