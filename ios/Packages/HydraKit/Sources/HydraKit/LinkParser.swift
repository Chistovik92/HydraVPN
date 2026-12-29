import Foundation

/// Парсер ссылок-конфигов — порт `LinkParser` с Android. Форматы — де-факто стандарт
/// экосистемы v2ray/Xray/sing-box (x-ui / 3x-ui / PasarGuard / Remnawave).
public enum LinkParser {

    /// Содержимое подписки: plain-список ссылок или base64-блоб.
    public static func parseSubscription(_ raw: String, subscriptionId: Int64? = nil) -> [ServerProfile] {
        let text = maybeBase64Decode(raw.trimmingCharacters(in: .whitespacesAndNewlines))
        return text.split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && $0.contains("://") }
            .compactMap { parseLine($0) }
            .map { var p = $0; p.subscriptionId = subscriptionId; return p }
    }

    public static func parseLine(_ link: String) -> ServerProfile? {
        guard let p = parseLineRaw(link) else { return nil }
        return withDomainFromLink(p, link)
    }

    /// 0.8.6-b: профиль домена из ссылки (параметр `dp=` или метка Hiddify в имени); метка из имени убирается.
    private static func withDomainFromLink(_ p: ServerProfile, _ link: String) -> ServerProfile {
        let d = DomainProfiles.fromLink(link)
        guard d.profile != nil || d.name != nil else { return p }
        var q = p
        if let name = d.name { q.name = name }
        return DomainProfiles.with(q, d.profile)
    }

    private static func parseLineRaw(_ link: String) -> ServerProfile? {
        let scheme = link.components(separatedBy: "://").first?.lowercased() ?? ""
        switch scheme {
        case "vless": return parseVless(link)
        case "trojan": return parseTrojan(link)
        case "vmess": return parseVmess(link)
        case "ss": return parseShadowsocks(link)
        case "hysteria2", "hy2": return parseHysteria2(link)
        case "tuic": return parseTuic(link)
        case "anytls": return parseAnyTls(link)
        case "snell": return parseSnell(link)
        case "ssh": return parseSsh(link)
        case "wireguard", "wg": return WireGuardParser.toProfile(link, fallbackName: "WireGuard", isAmnezia: false)
        case "awg", "amnezia": return WireGuardParser.toProfile(link, fallbackName: "AmneziaWG", isAmnezia: true)
        case "sstp": return parseUserPass(link, .sstp, 443)
        case "l2tp": return parseUserPass(link, .l2tp, 1701)
        case "pptp": return parseUserPass(link, .pptp, 1723)
        case "olcrtc": return parseOlcRtc(link)
        case "openflux": return parseOpenFlux(link)
        case "tt", "trusttunnel": return TrustTunnelLink.parse(link)
        // 0.8.7: Slipstream — формат Hydra `slipstream://домен@резолвер[:порт]?…` (как LinkParser.kt); подключение — только
        // если в сборке есть библиотека клиента (ServerProtocol.slipstream.engine)
        case "slipstream": return SlipstreamLink.parse(link)
        case "byedpi": return ByeDpiLink.parse(link)
        // 0.8.6: WDTT/qWDTT (WG поверх TURN ВКонтакте) — устаревшая wdtt:// и qwdtt://config
        case "wdtt": return WdttLink.parseLegacy(link)
        case "qwdtt": return WdttLink.parseQuery(link)
        case "hydra": return HydraNodeLink.parse(link)
        // 0.8.6: Naive — обычный `https://user:pass@host:port/` (без логина и пароля это не ссылка на сервер → nil)
        case "https": return HiddifyLinks.parse(link)
        default:
            if HiddifyLinks.schemes[scheme] != nil { return HiddifyLinks.parse(link) }
            // 0.8.6: `qwdtt:config?…` (псевдоним схемы без «//») и JSON профиля WDTT — сырой или в base64
            if link.lowercased().hasPrefix("qwdtt:config") { return WdttLink.parseQuery(link) }
            // вставленный целиком .conf: AWG-параметры → AmneziaWG, иначе WireGuard
            let isAwg = link.range(of: #"(?im)^\s*(Jc|Jmin|Jmax|S1|S2|S3|S4|H[1-4]|I[1-5])\s*="#, options: .regularExpression) != nil
            guard link.contains("[Interface]") else { return WdttLink.parseJson(link) }
            return WireGuardParser.toProfile(link, fallbackName: isAwg ? "AmneziaWG" : "WireGuard", isAmnezia: isAwg)
        }
    }

    // MARK: - протоколы

    /// olcRTC (порт `OlcRtcLink` с Android): `olcrtc://<Provider>?<Transport>[<k=v&…>]@<RoomID>#<Key>$<Имя>`.
    /// address = комната, uuidOrPassword = ключ (64 hex), transport, extra = {provider, params}; порт 0.
    static func parseOlcRtc(_ link: String) -> ServerProfile? {
        guard link.lowercased().hasPrefix("olcrtc://") else { return nil }
        let body = String(link.dropFirst("olcrtc://".count)).trimmingCharacters(in: .whitespaces)
        let parts = body.split(separator: "$", maxSplits: 1, omittingEmptySubsequences: false)
        let main = String(parts[0])
        let mimo = parts.count > 1 ? urlDecode(String(parts[1])).trimmingCharacters(in: .whitespaces) : ""
        guard let hash = main.lastIndex(of: "#") else { return nil }
        let key = String(main[main.index(after: hash)...]).trimmingCharacters(in: .whitespaces)
        let withoutKey = String(main[..<hash])
        guard let at = withoutKey.firstIndex(of: "@") else { return nil }
        let head = String(withoutKey[..<at])
        let room = String(withoutKey[withoutKey.index(after: at)...]).trimmingCharacters(in: .whitespaces)
        let provider = (head.split(separator: "?", maxSplits: 1).first.map(String.init) ?? "")
            .trimmingCharacters(in: .whitespaces).lowercased()
        guard !provider.isEmpty, !room.isEmpty, !key.isEmpty else { return nil }
        let transportPart = head.contains("?") ? String(head[head.index(after: head.firstIndex(of: "?")!)...]) : "datachannel"
        var transport = (transportPart.split(separator: "<", maxSplits: 1).first.map(String.init) ?? "")
            .trimmingCharacters(in: .whitespaces)
        if transport.isEmpty { transport = "datachannel" }
        var params: [String: String] = [:]
        if let lt = transportPart.firstIndex(of: "<"), let gt = transportPart.lastIndex(of: ">"), lt < gt {
            for kv in transportPart[transportPart.index(after: lt)..<gt].split(separator: "&") where kv.contains("=") {
                let pair = kv.split(separator: "=", maxSplits: 1)
                params[String(pair[0])] = String(pair[1])
            }
        }
        return ServerProfile(
            name: mimo.isEmpty ? "olcRTC \(provider)" : mimo, protocolId: ServerProtocol.olcrtc.rawValue,
            address: room, port: 0, uuidOrPassword: key, transport: transport,
            extra: json(["provider": provider, "params": params]))
    }

    /// OpenFlux — соглашение Hydra (порт `OpenFluxLink`):
    /// `openflux://<transport>?url=<url>&maxToken=<t>&maxUid=<u>&codec=<batched|legacy>&key=<секрет>#<имя>`.
    static func parseOpenFlux(_ link: String) -> ServerProfile? {
        guard link.trimmingCharacters(in: .whitespaces).lowercased().hasPrefix("openflux://") else { return nil }
        // 0.7.11: официальная ссылка openflux://v1/… (её делают и читают официальные клиенты).
        if OpenFluxShare.isV1(link) {
            guard let c = try? OpenFluxShare.decode(link), c.mode != "stream" else { return nil }
            return openFluxProfile(c)
        }
        let body = String(link.dropFirst("openflux://".count))
        let hashSplit = body.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
        let name = hashSplit.count > 1 ? urlDecode(String(hashSplit[1])).trimmingCharacters(in: .whitespaces) : ""
        let main = String(hashSplit[0])
        let qSplit = main.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        let transport = String(qSplit[0]).trimmingCharacters(in: .whitespaces).lowercased()
        guard ["yandex", "vyandex", "oneme", "cupsonline", "avito", "mailru", "telemost", "direct"].contains(transport) else { return nil }
        var q: [String: String] = [:]
        if qSplit.count > 1 {
            for kv in qSplit[1].split(separator: "&") where kv.contains("=") {
                let pair = kv.split(separator: "=", maxSplits: 1)
                q[String(pair[0])] = urlDecode(String(pair[1]))
            }
        }
        let url = q["url"] ?? "", token = q["maxToken"] ?? "", uid = q["maxUid"] ?? "", key = q["key"] ?? ""
        if transport == "direct" && (url.isEmpty || key.isEmpty) { return nil }
        if transport == "oneme" {
            if token.isEmpty || uid.isEmpty { return nil }
        } else if transport != "cupsonline" && url.isEmpty {
            return nil
        }
        let codec = (q["codec"] ?? "").isEmpty ? "batched" : q["codec"]!
        return ServerProfile(
            name: name.isEmpty ? "OpenFlux \(transport)" : name, protocolId: ServerProtocol.openflux.rawValue,
            address: url, port: 0, uuidOrPassword: key, transport: transport,
            extra: json(["maxToken": token, "maxUid": uid, "codec": codec]))
    }

    /// Код ошибки ядра для ссылки `openflux://v1/…`, которую нельзя использовать (`stream_unsupported` — режим «без сервера»); nil — всё в порядке.
    public static func openFluxErrorCode(_ link: String) -> String? {
        guard OpenFluxShare.isV1(link) else { return nil }
        do {
            let c = try OpenFluxShare.decode(link)
            return c.mode == "stream" ? "stream_unsupported" : nil
        } catch let e as OpenFluxShare.ShareError {
            return e.code
        } catch {
            return "damaged"
        }
    }

    /// Конфигурация ссылки → профиль: сессия в `extra.session`, ключ в `uuidOrPassword`, `transport` — тип единственного транспорта или `session`.
    static func openFluxProfile(_ c: OpenFluxShare.Config) -> ServerProfile {
        let first = c.transports[0]
        let single = c.transports.count == 1 ? first.type : nil
        let ts: [[String: Any]] = c.transports.map {
            ["type": $0.type, "url": $0.url, "priority": $0.priority, "dial": $0.dial, "name": $0.name]
        }
        let session: [String: Any] = ["negotiate": c.negotiate, "codec": c.codec, "context": c.context, "mode": c.mode, "transports": ts]
        return ServerProfile(
            name: c.name.isEmpty ? "OpenFlux \(single ?? "session")" : c.name, protocolId: ServerProtocol.openflux.rawValue,
            address: first.dial.isEmpty ? first.url : first.dial, port: 0, uuidOrPassword: c.secret, transport: single ?? "session",
            extra: json(["session": session, "codec": c.codec.isEmpty ? "batched" : c.codec]))
    }

    private static func parseUserPass(_ link: String, _ proto: ServerProtocol, _ defaultPort: Int) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = ["username": u.user]
        if let v = u.query["allow_insecure"] { extra["allow_insecure"] = (v == "1" || v == "true") }
        if let v = u.query["tunnel_secret"] { extra["tunnel_secret"] = v }
        return ServerProfile(
            name: u.fragment ?? "\(proto.displayName) \(u.host)", protocolId: proto.rawValue,
            address: u.host, port: u.port ?? defaultPort, uuidOrPassword: u.password,
            sni: u.query["sni"] ?? "", extra: json(extra))
    }

    // vless://uuid@host:port?type=ws&security=reality&pbk=...&sid=...&sni=...&flow=...#name
    private static func parseVless(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = [:]
        if let v = u.query["pbk"] { extra["reality_pbk"] = v }
        if let v = u.query["sid"] { extra["reality_sid"] = v }
        if let v = u.query["host"], !v.isEmpty { extra["ws_host"] = v }
        if isInsecure(u.query) { extra["insecure"] = true }
        HiddifyLinks.readEchParams(u.queryPairs, &extra)   // 0.8.6: ECH
        HiddifyLinks.readTransportParams(u.queryPairs, &extra)   // 0.8.6: параметры, которые понимает только форк
        return ServerProfile(
            name: u.fragment ?? "VLESS \(u.host)", protocolId: ServerProtocol.vless.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: urlDecode(u.userInfo),
            flow: u.query["flow"] ?? "", sni: u.query["sni"] ?? u.query["host"] ?? "",
            transport: u.query["type"] ?? "tcp", transportPath: u.query["path"] ?? u.query["serviceName"] ?? "",
            security: u.query["security"] ?? "none", alpn: u.query["alpn"] ?? "",
            fingerprint: u.query["fp"] ?? "chrome", extra: json(extra))
    }

    // trojan://password@host:port?sni=...&type=...#name
    private static func parseTrojan(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = [:]
        if let v = u.query["host"], !v.isEmpty { extra["ws_host"] = v }
        // Trojan + REALITY (0.8.2-a2, 3x-ui): без ключа REALITY конфиг не собирался («empty password»)
        if let v = u.query["pbk"] { extra["reality_pbk"] = v }
        if let v = u.query["sid"] { extra["reality_sid"] = v }
        if isInsecure(u.query) { extra["insecure"] = true }
        HiddifyLinks.readEchParams(u.queryPairs, &extra)   // 0.8.6: ECH
        HiddifyLinks.readTransportParams(u.queryPairs, &extra)   // 0.8.6: параметры, которые понимает только форк
        return ServerProfile(
            name: u.fragment ?? "Trojan \(u.host)", protocolId: ServerProtocol.trojan.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: urlDecode(u.userInfo),
            sni: u.query["sni"] ?? u.query["peer"] ?? "", transport: u.query["type"] ?? "tcp",
            transportPath: u.query["path"] ?? u.query["serviceName"] ?? "",
            security: u.query["security"] ?? "tls", alpn: u.query["alpn"] ?? "",
            fingerprint: u.query["fp"] ?? "chrome", extra: json(extra))
    }

    // vmess://<base64 json>
    private static func parseVmess(_ link: String) -> ServerProfile? {
        let body = String(link.dropFirst("vmess://".count))
        guard let data = base64Decode(body),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        func str(_ k: String) -> String {
            if let s = o[k] as? String { return s }
            if let n = o[k] as? NSNumber { return n.stringValue }
            return ""
        }
        let ps = str("ps")
        return ServerProfile(
            name: ps.isEmpty ? "VMess \(str("add"))" : ps, protocolId: ServerProtocol.vmess.rawValue,
            address: str("add"), port: Int(str("port")) ?? 443, uuidOrPassword: str("id"),
            sni: str("sni").isEmpty ? str("host") : str("sni"),
            transport: str("net").isEmpty ? "tcp" : str("net"), transportPath: str("path"),
            security: str("tls") == "tls" ? "tls" : "none", alpn: str("alpn"),
            extra: json(["aid": Int(str("aid")) ?? 0]))
    }

    // ss://base64(method:password)@host:port#name  ИЛИ  ss://base64(method:password@host:port)#name
    private static func parseShadowsocks(_ link: String) -> ServerProfile? {
        let body = String(link.dropFirst("ss://".count))
        let hashParts = body.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
        let name = hashParts.count > 1 ? urlDecode(String(hashParts[1])) : ""
        var core = String(hashParts[0])
        if let q = core.firstIndex(of: "?") { core = String(core[..<q]) }   // plugin-параметры не поддерживаем
        if core.hasSuffix("/") { core.removeLast() }

        let method: String, password: String, hostPort: String
        if let at = core.lastIndex(of: "@") {
            let credsRaw = String(core[..<at])
            // SIP002: userinfo в base64url либо в открытом виде method:password (percent-encoded)
            let creds = base64Decode(credsRaw).flatMap { String(data: $0, encoding: .utf8) } ?? urlDecode(credsRaw)
            guard let c = creds.firstIndex(of: ":") else { return nil }
            method = String(creds[..<c]); password = String(creds[creds.index(after: c)...])
            hostPort = String(core[core.index(after: at)...])
        } else {
            guard let data = base64Decode(core), let decoded = String(data: data, encoding: .utf8),
                  let c = decoded.firstIndex(of: ":"), let at = decoded.lastIndex(of: "@") else { return nil }
            method = String(decoded[..<c]); password = String(decoded[decoded.index(after: c)..<at])
            hostPort = String(decoded[decoded.index(after: at)...])
        }
        guard let colon = hostPort.lastIndex(of: ":") else { return nil }
        let host = String(hostPort[..<colon]).trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        let port = Int(hostPort[hostPort.index(after: colon)...]) ?? 8388
        return ServerProfile(
            name: name.isEmpty ? "SS \(host)" : name, protocolId: ServerProtocol.shadowsocks.rawValue,
            address: host, port: port, uuidOrPassword: password, extra: json(["method": method]))
    }

    // hysteria2://password@host:port?sni=...&obfs=...#name
    private static func parseHysteria2(_ link: String) -> ServerProfile? {
        let normalized = link.lowercased().hasPrefix("hy2://") ? "hysteria2://" + link.dropFirst("hy2://".count) : link
        guard let u = URLParts(normalized) else { return nil }
        var extra: [String: Any] = [:]
        if let v = u.query["obfs"] { extra["obfs"] = v }
        if let v = u.query["obfs-password"] { extra["obfs_password"] = v }
        HiddifyLinks.readEchParams(u.queryPairs, &extra)   // 0.8.6: ECH
        return ServerProfile(
            name: u.fragment ?? "Hysteria2 \(u.host)", protocolId: ServerProtocol.hysteria2.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: urlDecode(u.userInfo),
            sni: u.query["sni"] ?? "", security: "tls", extra: json(extra))
    }

    // tuic://uuid:password@host:port?sni=...&congestion_control=bbr#name
    private static func parseTuic(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var tuicExtra: [String: Any] = ["password": u.password, "congestion_control": u.query["congestion_control"] ?? "bbr"]
        HiddifyLinks.readEchParams(u.queryPairs, &tuicExtra)   // 0.8.6: ECH
        return ServerProfile(
            name: u.fragment ?? "TUIC \(u.host)", protocolId: ServerProtocol.tuic.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: u.user,
            sni: u.query["sni"] ?? "", security: "tls", alpn: u.query["alpn"] ?? "h3",
            extra: json(tuicExtra))
    }

    // anytls://password@host:port?sni=...&insecure=1#name
    private static func parseAnyTls(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = [:]
        if isInsecure(u.query) { extra["insecure"] = true }
        HiddifyLinks.readEchParams(u.queryPairs, &extra)   // 0.8.6: ECH
        return ServerProfile(
            name: u.fragment ?? "AnyTLS \(u.host)", protocolId: ServerProtocol.anytls.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: urlDecode(u.userInfo),
            sni: u.query["sni"] ?? "", security: "tls", alpn: u.query["alpn"] ?? "",
            fingerprint: u.query["fp"] ?? "chrome", extra: json(extra))
    }

    // snell://host:port?psk=...&version=4#name
    private static func parseSnell(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = ["version": Int(u.query["version"] ?? "") ?? 4]
        if let v = u.query["userkey"] { extra["userkey"] = v }
        return ServerProfile(
            name: u.fragment ?? "Snell \(u.host)", protocolId: ServerProtocol.snell.rawValue,
            address: u.host, port: u.port ?? 443, uuidOrPassword: u.query["psk"] ?? "",
            sni: u.query["sni"] ?? "", extra: json(extra))
    }

    // ssh://user:password@host:port#name | ssh://user@host:port?private_key=...&host_key=...
    private static func parseSsh(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link) else { return nil }
        var extra: [String: Any] = ["username": u.user]
        for k in ["private_key", "private_key_passphrase", "host_key"] { if let v = u.query[k] { extra[k] = v } }
        return ServerProfile(
            name: u.fragment ?? "SSH \(u.host)", protocolId: ServerProtocol.ssh.rawValue,
            address: u.host, port: u.port ?? 22, uuidOrPassword: u.password, extra: json(extra))
    }

    private static func isInsecure(_ q: [String: String]) -> Bool {
        ["insecure", "allowInsecure", "allow_insecure"].contains { q[$0] == "1" || q[$0]?.lowercased() == "true" }
    }

    // MARK: - helpers

    static func json(_ o: [String: Any]) -> String {
        guard let d = try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys]),
              let s = String(data: d, encoding: .utf8) else { return "{}" }
        return s
    }

    static func urlDecode(_ s: String) -> String { s.removingPercentEncoding ?? s }

    /// base64 / base64url с добитым паддингом; nil, если это не base64.
    public static func base64Decode(_ s: String) -> Data? {
        var t = s.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            .replacingOccurrences(of: "\n", with: "").replacingOccurrences(of: "\r", with: "")
        let m = t.count % 4
        if m != 0 { t += String(repeating: "=", count: 4 - m) }
        return Data(base64Encoded: t)
    }

    static func maybeBase64Decode(_ s: String) -> String {
        if s.contains("://") { return s }
        guard let d = base64Decode(s), let t = String(data: d, encoding: .utf8) else { return s }
        return t
    }
}

/// Разбор `scheme://userinfo@host:port?query#fragment` без URLComponents: те пропускают не
/// все символы, которые панели кладут в userinfo и фрагмент (эмодзи-флаги, пробелы, `|`).
struct URLParts {
    let scheme: String
    let userInfo: String
    let host: String
    let port: Int?
    let query: [String: String]
    /// Все пары query по порядку — параметр может повторяться (`protocol=…&protocol=…` у mierus://).
    let queryPairs: [(String, String)]
    let fragment: String?

    /// userinfo до первого «:» (логин / uuid) и после (пароль).
    var user: String { LinkParser.urlDecode(userInfo.components(separatedBy: ":").first ?? "") }
    var password: String {
        guard let c = userInfo.firstIndex(of: ":") else { return "" }
        return LinkParser.urlDecode(String(userInfo[userInfo.index(after: c)...]))
    }

    /// `allowEmptyHost` — для ссылок без адреса сервера (`gooserelay://<key>@?script=…`).
    init?(_ link: String, allowEmptyHost: Bool = false) {
        guard let schemeEnd = link.range(of: "://") else { return nil }
        var rest = String(link[schemeEnd.upperBound...])
        var fragment: String?
        if let h = rest.firstIndex(of: "#") {
            let f = LinkParser.urlDecode(String(rest[rest.index(after: h)...]))
            fragment = f.trimmingCharacters(in: .whitespaces).isEmpty ? nil : f
            rest = String(rest[..<h])
        }
        var queryString = ""
        if let q = rest.firstIndex(of: "?") {
            queryString = String(rest[rest.index(after: q)...])
            rest = String(rest[..<q])
        }
        if rest.hasSuffix("/") { rest.removeLast() }
        if let slash = rest.firstIndex(of: "/") { rest = String(rest[..<slash]) }
        var userInfo = ""
        if let at = rest.lastIndex(of: "@") {
            userInfo = String(rest[..<at])
            rest = String(rest[rest.index(after: at)...])
        }
        var host = rest, port: Int?
        if rest.hasPrefix("["), let close = rest.firstIndex(of: "]") {
            host = String(rest[rest.index(after: rest.startIndex)..<close])
            let after = rest[rest.index(after: close)...]
            if after.hasPrefix(":") { port = Int(after.dropFirst()) }
        } else if let colon = rest.lastIndex(of: ":") {
            host = String(rest[..<colon])
            port = Int(rest[rest.index(after: colon)...])
        }
        var query: [String: String] = [:]
        var pairs: [(String, String)] = []
        for piece in queryString.split(separator: "&") {
            let pair = piece.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let k = LinkParser.urlDecode(String(pair[0]))
            let v = pair.count > 1 ? LinkParser.urlDecode(String(pair[1]).replacingOccurrences(of: "+", with: " ")) : ""
            if k.isEmpty { continue }
            pairs.append((k, v))
            if query[k] == nil { query[k] = v }   // как Uri.getQueryParameter: первое значение
        }
        guard !host.isEmpty || allowEmptyHost else { return nil }
        self.scheme = link[..<schemeEnd.lowerBound].lowercased()
        self.userInfo = userInfo; self.host = host; self.port = (port ?? 0) > 0 ? port : nil
        self.query = query; self.queryPairs = pairs; self.fragment = fragment
    }
}
