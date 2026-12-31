import Foundation

/// WDTT / qWDTT (0.8.6) — порт `WdttLink` с Android/ПК (shared/…/subscription/WdttLink.kt).
///
/// Профиль: address — хост сервера, port — порт DTLS (по умолчанию 56000), uuidOrPassword — пароль подключения,
/// transport — [authMode], extra = {workers, listenPort, diagKey, rawPort, directPort, obfs, turnTransport}.
/// Авторизация в Hydra — только гостевой режим VK Teams: клиент сам регистрирует гостя и создаёт звонок,
/// поэтому ссылки на звонок (`hashes`, хвост `wdtt://…`) Hydra не хранит. Экспорт — [build] (`qwdtt://config`).
public enum WdttLink {
    public static let authMode = "vkteams"
    public static let defaultPort = 56000
    public static let defaultLocalPort = 9000
    private static let maxText = 1024

    /// Любая из форм (`wdtt://ip:port:…`, `qwdtt://config?…`, JSON); nil — это не ссылка WDTT либо она битая.
    public static func parse(_ link: String) -> ServerProfile? {
        parseLegacy(link) ?? parseQuery(link) ?? parseJson(link)
    }

    /// `host`, `host:port`, `[v6]:port` → хост и порт (nil — порт не указан); nil — адрес пустой или битый.
    public static func splitPeer(_ peer: String) -> (host: String, port: Int?)? {
        let p = peer.trimmingCharacters(in: .whitespacesAndNewlines)
        if p.isEmpty || p.contains(where: { $0.isWhitespace || $0 == "/" || $0 == "@" }) { return nil }
        if p.hasPrefix("[") {
            guard let close = p.firstIndex(of: "]") else { return nil }
            let host = String(p[p.index(after: p.startIndex)..<close])
            let after = String(p[p.index(after: close)...])
            if host.isEmpty || (!after.hasPrefix(":") && !after.isEmpty) { return nil }
        if after.isEmpty { return (host, nil) }
            return (host, port(String(after.dropFirst())))
        }
        guard let i = p.lastIndex(of: ":"), i != p.startIndex else { return p.isEmpty ? nil : (p, nil) }
        let head = String(p[..<i])
        // Несколько двоеточий без скобок — голый IPv6, а не порт.
        if head.contains(":") || head.isEmpty { return (p, nil) }
        guard let n = port(String(p[p.index(after: i)...])) else { return nil }
        return (head, n)
    }

    private static func port(_ s: String) -> Int? {
        guard let n = Int(s.trimmingCharacters(in: .whitespaces)), (1...65535).contains(n) else { return nil }
        return n
    }

    // wdtt://<ip>:<dtls_port>:<wg_port>:<local_port>:<password>[:<hash>…]
    static func parseLegacy(_ link: String) -> ServerProfile? {
        let t = link.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix("wdtt://") else { return nil }
        let parts = t.dropFirst(7).split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 5, let hp = splitPeer("\(parts[0]):\(parts[1])"), port(parts[2]) != nil else { return nil }
        let pass = parts[4]
        guard !pass.isEmpty, pass.count <= maxText else { return nil }
        return profile("WDTT \(hp.host)", hp.host, hp.port ?? defaultPort, pass,
                       ["workers": WdttArgs.minWorkers, "listenPort": port(parts[3]) ?? defaultLocalPort] as [String: Any])
    }

    // qwdtt://config?name=&peer=&workers=&port=&pass=&dk=&raw=&direct=   (hashes игнорируются)
    static func parseQuery(_ link: String) -> ServerProfile? {
        let t = link.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = t.lowercased()
        let prefix: String
        if lower.hasPrefix("qwdtt://config") { prefix = "qwdtt://config" }
        else if lower.hasPrefix("qwdtt:config") { prefix = "qwdtt:config" }
        else { return nil }
        var q: [String: String] = [:]
        let rest = String(t.dropFirst(prefix.count))
        if let i = rest.firstIndex(of: "?") {
            for piece in rest[rest.index(after: i)...].split(separator: "&") {
                let kv = piece.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                if kv.isEmpty { continue }
                // Как UriParser.decode на Android: «+» — обычный символ, а не пробел.
                q[String(kv[0])] = kv.count > 1 ? LinkParser.urlDecode(String(kv[1])) : ""
            }
        }
        func s(_ k: String) -> String { (q[k] ?? "").trimmingCharacters(in: .whitespaces) }
        let dtls = s("dtls_port").isEmpty ? s("server_port") : s("dtls_port")
        return fromFields(s("name"), s("peer"), dtls, s("workers"), s("port"), s("pass"), s("dk"), s("raw"), s("direct"))
    }

    /// JSON (сырой или base64) с полями `peer` и `password|pass`; nil — не JSON WDTT.
    static func parseJson(_ link: String) -> ServerProfile? {
        let t = link.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, t.count <= 64 * 1024 else { return nil }
        var text = t
        if !t.hasPrefix("{") {
            guard let d = LinkParser.base64Decode(t), let s = String(data: d, encoding: .utf8) else { return nil }
            text = s.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        guard text.hasPrefix("{"), let data = text.data(using: .utf8),
              let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return nil }
        let peer = ((o["peer"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        guard o["peer"] != nil, !(o["peer"] is NSNull), !peer.isEmpty else { return nil }
        func s(_ keys: String...) -> String {
            for k in keys {
                if let v = o[k], !(v is NSNull) { return ((v as? String) ?? (v as? NSNumber)?.stringValue ?? "").trimmingCharacters(in: .whitespaces) }
            }
            return ""
        }
        return fromFields(s("name"), peer, "", s("workers", "workersPerHash"), s("port", "listenPort"), s("password", "pass"), s("diagKey", "dk"), "", "")
    }

    private static func fromFields(_ name: String, _ peer: String, _ dtlsPort: String, _ workers: String, _ localPort: String,
                                   _ password: String, _ diagKey: String, _ raw: String, _ direct: String) -> ServerProfile? {
        guard let hp = splitPeer(peer) else { return nil }
        // Порт в peer имеет приоритет; dtls_port/server_port — только дополнение.
        let prt: Int
        if let p = hp.port { prt = p }
        else if !dtlsPort.isEmpty { guard let p = port(dtlsPort) else { return nil }; prt = p }
        else { prt = defaultPort }
        guard !password.isEmpty, password.count <= maxText else { return nil }
        var extra: [String: Any] = [:]
        if !workers.isEmpty {
            guard let n = Int(workers) else { return nil }
            extra["workers"] = WdttArgs.normalizeWorkers(n)
        }
        if !localPort.isEmpty { guard let p = port(localPort) else { return nil }; extra["listenPort"] = p }
        if !diagKey.isEmpty {
            guard diagKey.count <= maxText else { return nil }
            extra["diagKey"] = diagKey
        }
        if !raw.isEmpty { guard let p = port(raw) else { return nil }; extra["rawPort"] = p }
        if !direct.isEmpty { guard let p = port(direct) else { return nil }; extra["directPort"] = p }
        return profile(name.isEmpty ? "WDTT \(hp.host)" : name, hp.host, prt, password, extra)
    }

    private static func profile(_ name: String, _ host: String, _ port: Int, _ password: String, _ extra: [String: Any]) -> ServerProfile {
        ServerProfile(name: String(name.prefix(256)), protocolId: ServerProtocol.wdtt.rawValue, address: host, port: port,
                      uuidOrPassword: password, transport: authMode, extra: LinkParser.json(extra))
    }

    /// Профиль → `qwdtt://config` без `hashes`. nil — нет адреса или пароля.
    public static func build(_ p: ServerProfile) -> String? {
        var host = p.address.trimmingCharacters(in: .whitespaces)
        if host.hasPrefix("["), host.hasSuffix("]") { host = String(host.dropFirst().dropLast()) }
        guard !host.isEmpty, !p.uuidOrPassword.isEmpty else { return nil }
        let prt = (1...65535).contains(p.port) ? p.port : defaultPort
        let extra = p.extraObject
        func positive(_ k: String) -> String? {
            guard let n = (extra[k] as? NSNumber)?.intValue, (1...65535).contains(n) else { return nil }
            return String(n)
        }
        var q: [(String, String)] = [
            ("name", p.name), ("peer", "\(LinkBuilder.host(host)):\(prt)"),
            ("workers", String(WdttArgs.workers(extra))), ("port", positive("listenPort") ?? String(defaultLocalPort)),
            ("pass", p.uuidOrPassword),
        ]
        let dk = ((extra["diagKey"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        if !dk.isEmpty { q.append(("dk", dk)) }
        if let v = positive("rawPort") { q.append(("raw", v)) }
        if let v = positive("directPort") { q.append(("direct", v)) }
        return "qwdtt://config" + LinkBuilder.queryStr(q)
    }
}

/// Профиль WDTT → аргументы Go-клиента upstream (порт `WdttArgs` с Android/ПК). На iOS клиент работает внутри
/// расширения (пакет hydrawdtt в Libbox.xcframework), на остальных платформах — подпроцессом; аргументы одни.
public enum WdttArgs {
    public static let minWorkers = 9
    public static let defaultWorkers = 18
    public static let maxWorkers = 162
    /** Файл кэша кредов гостя VK Teams (`-teams-cache`); на iOS лежит в контейнере расширения. */
    public static let cacheFileName = "wdtt-teams-cache.json"

    public static func normalizeWorkers(_ requested: Int) -> Int {
        (max(minWorkers, min(maxWorkers, requested)) / minWorkers) * minWorkers
    }

    /// `extra.workers`, если задан, иначе 18.
    public static func workers(_ extra: [String: Any]) -> Int {
        if let n = (extra["workers"] as? NSNumber)?.intValue, n > 0 { return normalizeWorkers(n) }
        return defaultWorkers
    }

    /// `dk=` — base64url ровно 32 байта; иначе клиент не запускается, значение отбрасывается.
    public static func diagKey(_ extra: [String: Any]) -> String? {
        let k = ((extra["diagKey"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        var s = k
        while s.hasSuffix("=") { s.removeLast() }
        let alphabet = Set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")
        guard !s.isEmpty, s.count <= 128, s.allSatisfy({ alphabet.contains($0) }) else { return nil }
        return LinkParser.base64Decode(s)?.count == 32 ? s : nil
    }

    /// [cacheFile] — файл кэша кредов VK Teams (`-teams-cache`); nil — без кэша.
    public static func build(profile p: ServerProfile, socksPort: Int, cacheFile: String?) throws -> [String] {
        guard (1...65535).contains(socksPort) else { throw WdttError(LL("hk_wdtt_socks_port", socksPort, fallback: "SOCKS-порт вне диапазона: %@")) }
        var host = p.address.trimmingCharacters(in: .whitespaces)
        if host.hasPrefix("["), host.hasSuffix("]") { host = String(host.dropFirst().dropLast()) }
        guard !host.isEmpty else { throw WdttError(LL("hk_wdtt_no_server", fallback: "WDTT: не задан адрес сервера")) }
        guard !p.uuidOrPassword.isEmpty else { throw WdttError(LL("hk_wdtt_no_password", fallback: "WDTT: не задан пароль подключения")) }
        let extra = p.extraObject
        let prt = (1...65535).contains(p.port) ? p.port : WdttLink.defaultPort
        let localPort = ((extra["listenPort"] as? NSNumber)?.intValue).flatMap { (1...65535).contains($0) ? $0 : nil }
        var args = ["-mode", "socks", "-peer", "\(LinkBuilder.host(host)):\(prt)", "-password", p.uuidOrPassword,
                    "-socks", "127.0.0.1:\(socksPort)", "-n", String(workers(extra))]
        if let l = localPort { args += ["-listen", "127.0.0.1:\(l)"] }
        if ((extra["obfs"] as? String) ?? "").trimmingCharacters(in: .whitespaces).lowercased() == "video" { args += ["-obfs", "video"] }
        if ((extra["turnTransport"] as? String) ?? "").trimmingCharacters(in: .whitespaces).lowercased() == "tcp" { args += ["-turn-transport", "tcp"] }
        if let k = diagKey(extra) { args += ["-diag-key", k] }
        if let c = cacheFile { args += ["-teams-cache", c] }
        return args
    }
}

public struct WdttError: Error, LocalizedError, Sendable {
    public let message: String
    public init(_ message: String) { self.message = message }
    public var errorDescription: String? { message }
}
