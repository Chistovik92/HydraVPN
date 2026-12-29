import Foundation

/// DNS-сервер для sing-box — порт `DnsEndpoint` с Android: голый IP/хост (→ DoH), либо
/// `https://host[:port]/path` (приватный DoH с токеном в пути), `tls://host[:port]`, `udp://host[:port]`.
public struct DnsEndpoint: Hashable, Sendable {
    public static let typeHTTPS = "https"
    public static let typeTLS = "tls"
    public static let typeUDP = "udp"

    public var type: String
    public var host: String
    public var port: Int?
    public var path: String?

    public init(type: String, host: String, port: Int? = nil, path: String? = nil) {
        self.type = type; self.host = host; self.port = port; self.path = path
    }

    public static func doh(_ ip: String) -> DnsEndpoint { DnsEndpoint(type: typeHTTPS, host: ip) }

    /// IP не нужно резолвить; для хоста sing-box 1.12 требует domain_resolver.
    public var isIp: Bool { host.range(of: #"^\d{1,3}(\.\d{1,3}){3}$"#, options: .regularExpression) != nil || host.contains(":") }

    /// nil — строку нельзя превратить в DNS-сервер (показать ошибку в UI).
    public static func parse(_ raw: String) -> DnsEndpoint? {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return nil }
        if !s.contains("://") {
            // 0.8.7 (аудит, паритет с Kotlin): `[IPv6]:порт` — стандартная запись (RFC 3986); раньше порт оставался внутри host.
            if let m = s.range(of: #"^\[([0-9A-Fa-f:]+)]:(\d{1,5})$"#, options: .regularExpression) {
                let g = s.substring(with: m)
                let inner = g.dropFirst().prefix(while: { $0 != "]" })
                let digits = g[g.index(after: inner.endIndex)...].dropFirst()
                guard let port = Int(digits), (1...65535).contains(port), isIpv6(String(inner)) else { return nil }
                return DnsEndpoint(type: typeHTTPS, host: String(inner), port: port)
            }
            // «похожее на IPv6» (`1.1.1.1::`, `1:2:3`, `:::`, непарные скобки) — не адрес сервера
            if s.filter({ $0 == ":" }).count >= 2 || s.hasPrefix("[") {
                if s.range(of: #"^\[?[0-9A-Fa-f:.]+\]?$"#, options: .regularExpression) == nil { return nil }
                // скобки — только парные снаружи (как removeSurrounding в Kotlin): `[a::b` и `a::b]` не проходят
                var bare = s
                if bare.hasPrefix("["), bare.hasSuffix("]") { bare = String(bare.dropFirst().dropLast()) }
                guard isIpv6(bare) else { return nil }
                return DnsEndpoint(type: typeHTTPS, host: bare)
            }
            let parts = s.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
            let host = String(parts[0])
            let port: Int? = parts.count > 1 ? Int(parts[1]) : nil
            guard host.range(of: #"^[A-Za-z0-9.-]+$"#, options: .regularExpression) != nil else { return nil }
            // 0.8.7 (аудит, паритет с Kotlin): порт вне 1...65535 — ошибка ввода, а не «порт не задан».
            if parts.count > 1 && !(port.map { (1...65535).contains($0) } ?? false) { return nil }
            return DnsEndpoint(type: typeHTTPS, host: host, port: port)
        }
        guard let comps = URLComponents(string: s),
              let scheme = comps.scheme?.lowercased(), [typeHTTPS, typeTLS, typeUDP].contains(scheme),
              let rawHost = comps.host, !rawHost.isEmpty else { return nil }
        let host = rawHost.trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        if host.contains(":"), !isIpv6(host) { return nil }
        var path: String?
        if scheme == typeHTTPS {
            var p = comps.percentEncodedPath
            if let q = comps.percentEncodedQuery { p += "?" + q }
            if !p.isEmpty && p != "/" { path = p }
        }
        // 0.8.7 (аудит, паритет с Kotlin): URLComponents отдаёт порт 0 и > 65535 молча — проверяем диапазон.
        if let p = comps.port, !(1...65535).contains(p) { return nil }
        return DnsEndpoint(type: scheme, host: host, port: comps.port, path: path)
    }

    /// Настоящий ли IPv6: 8 групп по 1–4 hex-символа, либо `::` не более одного раза и групп меньше 8.
    static func isIpv6(_ s: String) -> Bool {
        guard !s.isEmpty, s.contains(":") else { return false }
        let group = #"^[0-9A-Fa-f]{1,4}$"#
        // пустые части сохраняются (как split в Kotlin): `1:::2`, `:1::2`, `1:2:3:` не проходят
        func ok(_ parts: [String]) -> Bool { !parts.contains { $0.isEmpty } && parts.allSatisfy { $0.range(of: group, options: .regularExpression) != nil } }
        let halves = s.components(separatedBy: "::")
        if halves.count == 2 {
            let left = halves[0].isEmpty ? [] : halves[0].components(separatedBy: ":")
            let right = halves[1].isEmpty ? [] : halves[1].components(separatedBy: ":")
            return left.count + right.count < 8 && ok(left + right)
        }
        let groups = s.components(separatedBy: ":")
        return groups.count == 8 && ok(groups)
    }
}
