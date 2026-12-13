import Foundation

/// Протоколы и возможности форка hiddify-sing-box (0.8.6) — порт `HiddifyLinks.kt`: ссылки ↔ профиль ↔ outbound.
///
/// Форматы ссылок — как в экосистеме Hiddify (сверено с hiddify/ray2sing, коммит d92533c): `mierus://`,
/// `psiphon://`, `gooserelay://`, `soar://`, `dnstt://`, `masterdns://`, `masque://`, `warp://`, а также параметры
/// `extra`/`xdrive`/`fm`/`mux*` ссылки VLESS/Trojan (транспорты xHTTP, XDRIVE, mKCP, finalmask, мультиплексирование).
///
/// Для Sudoku, Bond, Call tunnel, обратного Tunnel и ShadowTLS общепринятой ссылки нет — они переносятся
/// форматом Hydra `hydra://node1/…` ([HydraNodeLink]); здесь для них только outbound.
///
/// В ссылках Hiddify имена параметров нечувствительны к регистру и к `_`/`-` (`public_key` = `publickey`).
public enum HiddifyLinks {

    public static let schemes: [String: ServerProtocol] = [
        "mierus": .mieru, "mieru": .mieru,
        "psiphon": .psiphon,
        "gooserelay": .gooserelay,
        "soar": .soar,
        "dnstt": .dnstt,
        "masterdns": .masterdns,
        "masque": .masque,
        "warp": .warp,
        "naive": .naive, "naive+https": .naive,
    ]

    /// Протоколы без общепринятой ссылки: переносятся как `hydra://node1/…`.
    public static let hydraOnly: Set<ServerProtocol> = [.sudoku, .bond, .call, .tunnel, .shadowtls]

    /// Протоколы, которые на всех платформах обслуживает только форк.
    public static let forkOnly: Set<ServerProtocol> = Set(schemes.values).union(hydraOnly)

    public static let callPlatforms: Set<String> = ["vk", "telemost", "wbstream", "bitrix", "dion"]

    /// Типы, которые в конфиге форка являются endpoint, а не outbound.
    public static let endpointTypes: Set<String> = ["wireguard", "warp", "tunnel_client"]

    // ================================================================ простые ссылки: одна таблица параметров

    /// Параметр ссылки (нормализованный) → ключ extra. Одна таблица и для разбора, и для сборки; повтор ключа
    /// extra означает псевдоним параметра (`region` = `egress_region`).
    private static let params: [ServerProtocol: [(String, String)]] = [
        .psiphon: [
            ("region", "egress_region"), ("egressregion", "egress_region"),
            ("remoteserverlisturl", "remote_server_list_url"),
            ("remoteserverlistdownloadfilename", "remote_server_list_download_filename"),
            ("remoteserverlistsignaturepublickey", "remote_server_list_signature_public_key"),
            ("scanner", "scanner_enabled"), ("scan", "scanner_enabled"),
            ("scancidrs", "scanner_cidrs"), ("scansni", "scanner_server_names"), ("scansets", "scanner_sets"),
            ("scancandidates", "scanner_candidates"),
            ("maxrtt", "scanner_max_rtt"), ("scanmaxrtt", "scanner_max_rtt"), ("scantimeout", "scanner_timeout"),
            ("scancount", "scanner_count"), ("scanconcurrency", "scanner_concurrency"),
        ],
        .soar: [("resolvers", "resolvers"), ("resolver", "resolvers"), ("dns", "resolvers"), ("tcp", "tcp")],
        .dnstt: [("resolver", "resolvers"), ("recordtype", "record_type"), ("mtu", "mtu"), ("maxstreams", "max_streams"),
                 ("pretestdomain", "pretest_domain"), ("pretestrecordtype", "pretest_record_type"), ("utls", "utls")],
        .masterdns: [("resolvers", "resolvers"), ("resolver", "resolvers"), ("encryption", "encryption"), ("mode", "mode")],
        .masque: [("publickey", "endpoint_public_key"), ("ip", "ipv4"), ("address", "ipv4"), ("sni", "sni"),
                  ("license", "license"), ("mtu", "mtu"), ("transport", "vhttp"), ("h2", "use_http2"), ("insecure", "insecure")],
        .warp: [("mode", "mode"), ("mtu", "mtu"), ("license", "license"), ("scanner", "scanner_enabled"), ("scan", "scanner_enabled"),
                ("scanports", "scanner_ports"), ("scancidrs", "scanner_cidrs"), ("maxrtt", "scanner_max_rtt"),
                ("scanmaxrtt", "scanner_max_rtt"), ("scantimeout", "scanner_timeout"), ("scancount", "scanner_count"),
                ("scanconcurrency", "scanner_concurrency"), ("noisepresets", "scanner_noise_presets")],
    ]

    /// В каком параметре ссылки лежит ключ (запасной вариант — userinfo).
    private static let keyParam: [ServerProtocol: String] = [.soar: "pk", .dnstt: "pubkey", .masterdns: "key"]

    /// Параметр-флаг: `1`/`true`/`on` → true.
    private static let flags: Set<String> = ["h2", "insecure", "scanner", "scan"]

    /// Ключи extra блока `scanner` (без префикса `scanner_`).
    private static let scannerLists: Set<String> = ["cidrs", "server_names", "sets", "ports", "noise_presets"]
    private static let scannerInts = ["count", "concurrency", "candidates"]
    private static let scannerDurations = ["max_rtt", "timeout"]
    private static let psiphonLists: Set<String> = ["cidrs", "server_names", "sets"]
    private static let warpLists: Set<String> = ["cidrs", "ports", "noise_presets"]

    /// Домен может прийти параметром, а не хостом.
    private static let domainParam: [ServerProtocol: [String]] = [
        .soar: ["domain", "zone"], .dnstt: ["domain", "serveraddress", "address"], .masterdns: ["domains", "domain"],
    ]

    /// Протоколы без адреса сервера в профиле: WARP (сканер сам ищет endpoint) и Psiphon (ядро не принимает server).
    private static let autoAddress: Set<ServerProtocol> = [.warp, .psiphon]
    private static let autoHosts: Set<String> = ["auto", "auto4", "auto6", "default", "random"]
    private static let defaultResolvers = ["1.1.1.1"]

    private static func readParams(_ proto: ServerProtocol, _ q: [String: String]) -> [String: Any] {
        var extra: [String: Any] = [:]
        for (qk, ek) in params[proto] ?? [] {
            if extra[ek] != nil { continue }            // псевдоним уже прочитан
            guard let v = q[qk], !isBlank(v) else { continue }
            extra[ek] = flags.contains(qk) ? flag(v) : v
        }
        return extra
    }

    private static func hasScannerData(_ e: [String: Any]) -> Bool {
        (scannerLists.union(scannerInts).union(scannerDurations)).contains { !str(e, ["scanner_\($0)"]).isEmpty }
    }

    private static func parseSimple(_ u: URLParts, _ q: [String: String], _ tag: String?) -> ServerProfile? {
        guard let proto = schemes[u.scheme] else { return nil }
        let extra = readParams(proto, q)
        let key = keyParam[proto].flatMap { q[$0] } ?? LinkParser.urlDecode(u.userInfo)
        var address = ""
        for k in domainParam[proto] ?? [] {
            if let v = q[k], !v.isEmpty { address = v; break }
        }
        if address.isEmpty { address = u.host }
        if autoAddress.contains(proto) && autoHosts.contains(address.lowercased()) { address = "" }
        if (key.isEmpty && proto != .psiphon) || (address.isEmpty && !autoAddress.contains(proto)) { return nil }
        return ServerProfile(
            name: tag ?? "\(proto.displayName) \(address.isEmpty ? "auto" : address)",
            protocolId: proto.rawValue, address: address,
            port: u.port ?? (proto == .masque ? 443 : 0),
            uuidOrPassword: key, extra: LinkParser.json(extra))
    }

    /// Ссылка по [params]: псевдонимы и ложные флаги в ссылку не попадают. Для Psiphon/WARP ключ — в userinfo.
    private static func simpleLink(_ p: ServerProfile, _ e: [String: Any]) -> String? {
        guard let proto = p.serverProtocol, schemes.values.contains(proto) else { return nil }
        var q: [(String, String)] = []
        if let kp = keyParam[proto] { q.append((kp, p.uuidOrPassword)) }
        q += tableQuery(proto, e)
        var user = ""
        if keyParam[proto] == nil && proto != .psiphon && !p.uuidOrPassword.isEmpty { user = "\(enc(p.uuidOrPassword))@" }
        let address = autoAddress.contains(proto) && p.address.isEmpty ? "auto" : p.address
        let port = p.port > 0 ? ":\(p.port)" : ""
        return "\(schemeOf(proto))://\(user)\(LinkBuilder.host(address))\(port)\(LinkBuilder.queryStr(q))#\(enc(p.name))"
    }

    private static func tableQuery(_ proto: ServerProtocol, _ e: [String: Any]) -> [(String, String)] {
        var q: [(String, String)] = []
        var seen: Set<String> = []
        for (qk, ek) in params[proto] ?? [] {
            // scanner_enabled в ссылку не пишем: сканер включён по умолчанию и у ray2sing
            if !seen.insert(ek).inserted || e[ek] == nil || ek == "scanner_enabled" { continue }
            let v = e[ek]!
            if jsonIsBool(v), !(v as? Bool ?? false) { continue }
            q.append((qk, linkValue(v)))
        }
        return q
    }

    private static func schemeOf(_ proto: ServerProtocol) -> String {
        switch proto {
        case .mieru: "mierus"
        case .psiphon: "psiphon"
        case .gooserelay: "gooserelay"
        case .soar: "soar"
        case .dnstt: "dnstt"
        case .masterdns: "masterdns"
        case .masque: "masque"
        case .warp: "warp"
        default: ""
        }
    }

    private static func linkValue(_ v: Any) -> String {
        if jsonIsBool(v) { return (v as? Bool ?? false) ? "1" : "0" }
        return text(v) ?? ""
    }

    // ============================================================================================ mieru

    // mierus://user:pass@host:port?protocol=TCP&protocol=UDP&port=2000&port=9998-9999&multiplexing=..&handshake-mode=..#name
    // Число protocol= равно числу port=, либо на одно больше (тогда URL-порт — первый).
    private static func parseMieru(_ u: URLParts, _ q: [String: String], _ tag: String?) -> ServerProfile? {
        guard !u.host.isEmpty else { return nil }
        // protocol=/port= повторяются — берём все значения по порядку
        var protocols: [String] = []
        var ports: [String] = []
        for (k, v) in u.queryPairs {
            let n = normKey(k)
            if n == "protocol" { protocols.append(v) } else if n == "port" { ports.append(v) }
        }
        if protocols.count == ports.count + 1, let urlPort = u.port { ports.insert(String(urlPort), at: 0) }
        var bindings: [[String: Any]] = []
        if protocols.isEmpty || protocols.count != ports.count {
            bindings.append(["port": u.port ?? 2000, "protocol": "tcp"])
        } else {
            for i in protocols.indices {
                var b: [String: Any] = ["protocol": protocols[i]]
                if ports[i].contains("-") { b["portRange"] = ports[i] } else { b["port"] = Int(ports[i]) ?? 0 }
                bindings.append(b)
            }
        }
        var extra: [String: Any] = [
            "username": String(userInfo(u).components(separatedBy: ":").first ?? ""),
            "port_bindings": jsonText(bindings),
        ]
        if let v = q["multiplexing"] { extra["multiplexing"] = v }
        if let v = q["handshakemode"] { extra["handshake_mode"] = v }
        let first = bindings[0]
        let range = (first["portRange"] as? String) ?? ""
        let port = Int(String(range.split(separator: "-").first ?? "")) ?? (first["port"] as? NSNumber)?.intValue ?? 2000
        let info = userInfo(u)
        let password = info.range(of: ":").map { String(info[$0.upperBound...]) } ?? ""
        // server_port обязан совпадать с одной из привязок: порт первой, а для диапазона — его начало
        return ServerProfile(
            name: tag ?? "Mieru \(u.host)", protocolId: ServerProtocol.mieru.rawValue, address: u.host,
            port: port, uuidOrPassword: password, extra: LinkParser.json(extra))
    }

    private static func mieruLink(_ p: ServerProfile, _ e: [String: Any]) -> String? {
        // `protocol=` и `port=` повторяются по числу привязок
        var q: [(String, String)] = []
        for b in jsonObjects(str(e, ["port_bindings"])) {
            q.append(("protocol", str(b, ["protocol"])))
            let range = str(b, ["portRange"])
            q.append(("port", range.isEmpty ? String(int(b, "port")) : range))
        }
        if q.isEmpty { return nil }
        let m = str(e, ["multiplexing"]); if !m.isEmpty { q.append(("multiplexing", m)) }
        let h = str(e, ["handshake_mode"]); if !h.isEmpty { q.append(("handshake-mode", h)) }
        return "mierus://\(enc(str(e, ["username"]))):\(enc(p.uuidOrPassword))@\(LinkBuilder.host(p.address)):\(p.port)"
            + "\(LinkBuilder.queryStr(q))#\(enc(p.name))"
    }

    // ============================================================================= gooserelay

    // gooserelay://<tunnel key>@host:443?script=id1,id2&sni=a,b#name — ключ так же в key=/tunnel_key=, фронт в google_host=
    private static func parseGooserelay(_ u: URLParts, _ q: [String: String], _ tag: String?) -> ServerProfile? {
        let key = q["key"] ?? q["tunnelkey"] ?? userInfo(u)
        if key.isEmpty { return nil }
        // фронт: хост и порт ссылки (port= имеет приоритет), либо google_host=host:port
        let gh = URLParts("m://" + (q["googlehost"] ?? ""))
        var address = u.host
        if let g = gh, !g.host.isEmpty { address = g.host }
        var port = 443
        if let x = gh?.port { port = x } else if let x = u.port { port = x } else if let x = Int(q["port"] ?? ""), x > 0 { port = x }
        let scripts = list(q["script"] ?? q["scripts"] ?? q["scriptkeys"] ?? q["scriptkey"]).map(scriptId)
        if scripts.isEmpty { return nil }
        var extra: [String: Any] = ["scripts": scripts.joined(separator: ",")]
        if let v = q["sni"] { extra["sni"] = v }
        return ServerProfile(
            name: tag ?? "GooseRelay \(address.isEmpty ? "auto" : address)", protocolId: ServerProtocol.gooserelay.rawValue,
            address: address, port: port, uuidOrPassword: key, extra: LinkParser.json(extra))
    }

    /// `https://script.google.com/macros/s/<id>/exec` → `<id>`; без пути — как есть.
    private static func scriptId(_ s: String) -> String {
        guard let r = s.range(of: "/macros/s/") else { return s }
        return String(s[r.upperBound...].prefix(while: { $0 != "/" }))
    }

    /// Список id скриптов GooseRelay: `id1,id2` либо JSON-массив.
    static func scripts(_ e: [String: Any]) -> [String] {
        let raw = str(e, ["scripts"])
        if raw.hasPrefix("["), let a = jsonArray(raw) {
            return a.compactMap { $0 as? String }.filter { !isBlank($0) }
        }
        return list(raw)
    }

    /// Фронт задан — `gooserelay://<key>@host:port?…`, иначе `gooserelay://<key>@?…` (ядро берёт адрес по умолчанию).
    private static func gooserelayLink(_ p: ServerProfile, _ e: [String: Any]) -> String? {
        let scripts = scripts(e).joined(separator: ",")
        if scripts.isEmpty { return nil }
        let host = p.address.isEmpty ? "" : "\(LinkBuilder.host(p.address)):\(p.port)"
        return "gooserelay://\(enc(p.uuidOrPassword))@\(host)"
            + "\(LinkBuilder.queryStr([("script", scripts), ("sni", str(e, ["sni"]))]))#\(enc(p.name))"
    }

    // ============================================================================================ masque

    // masque://162.159.198.2:443?privateKey=…&publicKey=…&ip=172.16.0.2/32&mtu=1280&sni=…&h2=1&insecure=1#name
    // | masque://<ключ>@162.159.198.2:8095?address=172.16.0.2/32&transport=h3
    // | masque://<id устройства>?key=…&peer=…&endpoint=162.159.198.60:443 — уже зарегистрированное устройство WARP.
    // Хост ссылки — endpoint (адрес MASQUE-сервера), а не адрес внутри туннеля.
    private static func parseMasque(_ u: URLParts, _ q: [String: String], _ tag: String?) -> ServerProfile? {
        var extra = readParams(.masque, q)
        let info = userInfo(u)
        let keyLink = !info.isEmpty && isAddress(u.host)
        let key = q["privatekey"] ?? q["key"] ?? (keyLink ? info : nil)
        // хост ссылки — endpoint (адрес MASQUE-сервера) вместе с портом ссылки
        let hostEndpoint = (u.host.isEmpty || !(keyLink || isAddress(u.host))) ? nil : (u.port.map { "\(LinkBuilder.host(u.host)):\($0)" } ?? u.host)
        guard let keyValue = key, !keyValue.isEmpty, let ep = q["endpoint"] ?? hostEndpoint else { return nil }
        let e = URLParts("m://\(ep)")
        var ip = String(str(extra, ["ipv4"]).components(separatedBy: "/").first ?? "")
        if ip.isEmpty { ip = "172.16.0.2" }
        extra["ipv4"] = ip
        if !keyLink && !info.isEmpty { extra["id"] = info }
        return ServerProfile(
            name: tag ?? "MASQUE \(e?.host ?? "")", protocolId: ServerProtocol.masque.rawValue, address: e?.host ?? "",
            port: e?.port ?? 443, uuidOrPassword: keyValue, extra: LinkParser.json(extra))
    }

    private static func masqueLink(_ p: ServerProfile, _ e: [String: Any]) -> String {
        var q: [(String, String)] = [("privateKey", p.uuidOrPassword)]
        q += tableQuery(.masque, e)
        return "masque://\(LinkBuilder.host(p.address)):\(p.port)\(LinkBuilder.queryStr(q))#\(enc(p.name))"
    }

    /// «Похоже на адрес, а не на id устройства» (у id нет ни точки, ни двоеточия; пустой хост — тоже «адрес»,
    /// как `all` по пустой строке в Kotlin).
    private static func isAddress(_ h: String) -> Bool {
        h.contains(":") || h.contains(".") || h.allSatisfy { $0.isNumber }
    }

    /// Ссылка Hiddify → профиль. nil — не схема Hiddify или не хватает обязательных данных.
    public static func parse(_ link: String) -> ServerProfile? {
        guard let u = URLParts(link, allowEmptyHost: true) else { return nil }
        let q = norm(u.queryPairs)
        switch u.scheme {
        case "mierus", "mieru": return parseMieru(u, q, u.fragment)
        case "gooserelay": return parseGooserelay(u, q, u.fragment)
        case "masque": return parseMasque(u, q, u.fragment)
        // Naive: `naive+https://` и обычный `https://user:pass@host:port/` (без логина и пароля `https://` — не ссылка на сервер)
        case "naive", "naive+https", "https": return parseNaive(u, q, u.fragment)
        default: return parseSimple(u, q, u.fragment)
        }
    }

    // ============================================================================================ naive

    // naive+https://user:pass@host:port/?quic=1&sni=…#name | https://user:pass@host:port/#name — путь (padding) клиенты игнорируют
    private static func parseNaive(_ u: URLParts, _ q: [String: String], _ tag: String?) -> ServerProfile? {
        let user = u.user
        guard !user.trimmingCharacters(in: .whitespaces).isEmpty, u.userInfo.contains(":"), !u.host.isEmpty else { return nil }
        var extra: [String: Any] = ["username": user]
        if let v = q["quic"], flag(v) { extra["quic"] = true }
        if let v = q["insecure"], flag(v) { extra["insecure"] = true }
        return ServerProfile(
            name: tag ?? "Naive \(u.host)", protocolId: ServerProtocol.naive.rawValue, address: u.host,
            port: u.port ?? 443, uuidOrPassword: u.password, sni: q["sni"] ?? "", extra: LinkParser.json(extra))
    }

    private static func naiveLink(_ p: ServerProfile, _ e: [String: Any]) -> String? {
        var q: [(String, String)] = [("sni", p.sni)]
        if bool(e, "insecure") { q.append(("insecure", "1")) }
        if bool(e, "quic") { q.append(("quic", "1")) }
        return "https://\(enc(str(e, ["username"]))):\(enc(p.uuidOrPassword))@\(LinkBuilder.host(p.address)):\(p.port)/"
            + "\(LinkBuilder.queryStr(q))#\(enc(p.name))"
    }

    /// Профиль → ссылка Hiddify. nil — у протокола нет ссылки Hiddify (см. [hydraOnly]).
    public static func toLink(_ p: ServerProfile) -> String? {
        let e = p.extraObject
        switch p.serverProtocol {
        case .mieru: return mieruLink(p, e)
        case .naive: return naiveLink(p, e)
        case .gooserelay: return gooserelayLink(p, e)
        case .masque: return masqueLink(p, e)
        case .psiphon, .soar, .dnstt, .masterdns, .warp: return simpleLink(p, e)
        default: return nil
        }
    }

    // ============================================================== VLESS/Trojan: параметры ссылки

    private static let kcpKeys = [("mtu", "mtu"), ("tti", "tti"), ("uplinkcapacity", "uplink_capacity"),
                                  ("downlinkcapacity", "downlink_capacity"), ("cwndmultiplier", "cwnd_multiplier"),
                                  ("maxsendingwindow", "max_sending_window")]
    private static let muxKeys = [("muxtype", "mux_protocol"), ("muxmaxc", "mux_max_connections"), ("muxsmax", "mux_max_streams"),
                                  ("mux", "mux_min_streams"), ("muxpad", "mux_padding"), ("muxup", "mux_up_mbps"), ("muxdown", "mux_down_mbps")]
    private static let xhttpModes: Set<String> = ["xhttp", "splithttp"]

    /// Параметры ссылки VLESS/Trojan, которые понимает только форк.
    public static func readTransportParams(_ raw: [(String, String)], _ extra: inout [String: Any]) {
        let q = norm(raw)
        let type = q["type"] ?? "tcp"
        if let v = q["encryption"], !isBlank(v), v != "none" { extra["encryption"] = v }
        if xhttpModes.contains(type) {
            if let v = q["mode"] { extra["xhttp_mode"] = v }
            if let v = q["extra"], !isBlank(v) { extra["xhttp_extra"] = camelToSnake(v) }
        }
        if type == "xdrive", let v = q["xdrive"], !isBlank(v) { extra["xdrive"] = camelToSnake(v) }
        if type == "kcp" || type == "mkcp" {
            for (k, v) in kcpKeys { if let x = q[k], !isBlank(x) { extra["kcp_\(v)"] = x } }
        }
        if let v = q["fm"], !isBlank(v) { extra["finalmask"] = camelToSnake(v) }
        for (k, ek) in muxKeys { if let x = q[k], !isBlank(x) { extra[ek] = x } }
    }

    /// Обратное к [readTransportParams]: параметры для сборки ссылки (без `type`, `path`, `host`).
    public static func transportQuery(_ p: ServerProfile, _ e: [String: Any]) -> [(String, String)] {
        var q: [(String, String)] = []
        if xhttpModes.contains(p.transport) {
            let m = str(e, ["xhttp_mode"])
            q.append(("mode", m.isEmpty ? "auto" : m))
            let x = str(e, ["xhttp_extra"]); if !x.isEmpty { q.append(("extra", x)) }
        }
        if p.transport == "xdrive" {
            let x = str(e, ["xdrive"]); if !x.isEmpty { q.append(("xdrive", x)) }
        }
        if p.transport == "kcp" {
            for (k, v) in kcpKeys { let x = str(e, ["kcp_\(v)"]); if !x.isEmpty { q.append((k, x)) } }
        }
        let fm = str(e, ["finalmask"]); if !fm.isEmpty { q.append(("fm", fm)) }
        for (k, ek) in muxKeys { let x = str(e, [ek]); if !x.isEmpty { q.append((k, x)) } }
        return q
    }

    /// Транспорт VLESS/Trojan/VMess, который понимает только форк: xHTTP, mKCP, XDRIVE.
    public static func transportBlock(_ p: ServerProfile, _ e: [String: Any]) -> [String: Any]? {
        if xhttpModes.contains(p.transport) {
            let mode = str(e, ["xhttp_mode"])
            var t: [String: Any] = ["type": "xhttp", "mode": mode.isEmpty ? "auto" : mode]
            if !p.transportPath.isEmpty { t["path"] = p.transportPath }
            let h = str(e, ["ws_host"]); if !h.isEmpty { t["host"] = h }
            if let x = jsonObject(str(e, ["xhttp_extra"])) {
                for (key, v) in snakeKeys(x) {
                    if key == "download_settings", let dv = v as? [String: Any] {
                        // Xray: {address, port, xhttp_settings{…}} → sing-box: download{server, server_port, …плоско}
                        var d: [String: Any] = [:]
                        for (k, dvv) in dv where k != "address" && k != "port" && k != "xhttp_settings" { d[k] = dvv }
                        if let xs = dv["xhttp_settings"] as? [String: Any] { for (k, xv) in xs { d[k] = xv } }
                        if let a = dv["address"] as? String, !a.isEmpty { d["server"] = a }
                        let port = (dv["port"] as? NSNumber)?.intValue ?? 0
                        if port > 0 { d["server_port"] = port }
                        t["download"] = d
                    } else {
                        t[key] = v
                    }
                }
            }
            return t
        }
        if p.transport == "kcp" || p.transport == "mkcp" {
            var t: [String: Any] = ["type": "kcp"]
            for (_, v) in kcpKeys { let i = int(e, "kcp_\(v)"); if i > 0 { t[v] = i } }
            return t
        }
        if p.transport == "xdrive", let x = jsonObject(str(e, ["xdrive"])) {
            var t: [String: Any] = ["type": "xdrive"]
            for (key, v) in snakeKeys(x) {
                if key == "address" {
                    if let a = v as? String, !a.isEmpty { t["fronting_address"] = a }
                } else if key == "port" {
                    let i = (v as? NSNumber)?.intValue ?? 0
                    if i > 0 { t["fronting_port"] = i }
                } else {
                    t[key] = v
                }
            }
            return t
        }
        return nil
    }

    /// camelCase → snake_case, как Xray → sing-box (ray2sing `snakeKeys`); заголовки под `headers` не трогает.
    public static func camelToSnake(_ json: String) -> String {
        guard let o = jsonObject(json) else { return json }
        return LinkParser.json(snakeKeys(o))
    }

    static func snakeKeys(_ o: [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:]
        for (k, v) in o { out[snake(k)] = snakeValue(v, keep: k == "headers") }
        return out
    }

    private static func snakeValue(_ v: Any, keep: Bool) -> Any {
        if keep { return v }
        if let o = v as? [String: Any] { return snakeKeys(o) }
        if let a = v as? [Any] { return a.map { snakeValue($0, keep: false) } }
        return v
    }

    private static func snake(_ s: String) -> String {
        let c = Array(s)
        var out = ""
        for (i, ch) in c.enumerated() {
            if ch.isUppercase && i > 0 {
                let prev = c[i - 1]
                if prev.isLowercase || prev.isNumber || (prev.isUppercase && i + 1 < c.count && c[i + 1].isLowercase) { out += "_" }
            }
            out += ch.lowercased()
        }
        return out
    }

    // ===================================================================================== outbound

    /// outbound либо endpoint без тега; nil — в профиле не хватает обязательных данных.
    public static func outbound(_ p: ServerProfile) -> [String: Any]? {
        let e = p.extraObject
        func csv(_ key: String) -> [String] { list(str(e, [key])) }
        let hasKey = !p.uuidOrPassword.isEmpty
        let server = autoHosts.contains(p.address.lowercased()) ? "" : p.address
        guard let proto = p.serverProtocol else { return nil }
        switch proto {
        // server_port — только при единственной привязке с одним портом: иначе ядро отвергает конфиг
        // («Transport of Server Port is not defined»); как и ray2sing, поле опускаем
        case .mieru:
            let b = jsonObjects(str(e, ["port_bindings"]))
            guard !b.isEmpty else { return nil }
            let single = b.count == 1 && b[0]["port"] != nil
            var o: [String: Any] = ["type": "mieru", "server": p.address, "portBindings": b,
                                    "username": str(e, ["username"]), "password": p.uuidOrPassword]
            put(&o, "server_port", single && p.port > 0 ? p.port : nil)
            put(&o, "multiplexing", str(e, ["multiplexing"]))
            put(&o, "handshake_mode", str(e, ["handshake_mode"]))
            return o
        case .psiphon:
            var o: [String: Any] = ["type": "psiphon"]
            for k in ["egress_region", "remote_server_list_url", "remote_server_list_signature_public_key",
                      "remote_server_list_download_filename"] { put(&o, k, str(e, [k])) }
            if bool(e, "scanner_enabled", default: true) && hasScannerData(e) { o["scanner"] = scanner(e, psiphonLists) }
            return o
        case .gooserelay:
            let sc = scripts(e)
            guard hasKey, !sc.isEmpty else { return nil }
            var o: [String: Any] = ["type": "gooserelay", "tunnel_key": p.uuidOrPassword, "script_keys": sc]
            if !p.address.isEmpty { o["google_host"] = "\(LinkBuilder.host(p.address)):\(p.port)" }
            return o
        case .soar:
            guard hasKey else { return nil }
            var o: [String: Any] = ["type": "soar", "domain": p.address, "public_key": p.uuidOrPassword,
                                    "resolvers": csv("resolvers").isEmpty ? defaultResolvers : csv("resolvers")]
            put(&o, "tcp", str(e, ["tcp"]))
            return o
        case .dnstt:
            guard hasKey else { return nil }
            var o: [String: Any] = ["type": "dnstt", "pubkey": p.uuidOrPassword, "domain": p.address,
                                    "resolvers": csv("resolvers").isEmpty ? defaultResolvers : csv("resolvers")]
            put(&o, "record-type", str(e, ["record_type"]))
            put(&o, "utls", str(e, ["utls"]))
            put(&o, "pretest-domain", str(e, ["pretest_domain"]))
            put(&o, "pretest-record-type", str(e, ["pretest_record_type"]))
            if int(e, "mtu") > 0 { o["mtu"] = int(e, "mtu") }
            if int(e, "max_streams") > 0 { o["max-streams"] = int(e, "max_streams") }
            return o
        case .masterdns:
            guard hasKey else { return nil }
            var o: [String: Any] = ["type": "masterdns", "domains": [p.address], "key": p.uuidOrPassword,
                                    "resolvers": csv("resolvers").isEmpty ? defaultResolvers : csv("resolvers")]
            put(&o, "encryption", str(e, ["encryption"]))
            put(&o, "mode", str(e, ["mode"]))
            return o
        case .masque:
            guard hasKey, !p.address.isEmpty else { return nil }
            let ip = String(str(e, ["ipv4"]).components(separatedBy: "/").first ?? "")
            var device: [String: Any] = ["private_key": p.uuidOrPassword,
                                         "endpoint_v4": "\(LinkBuilder.host(p.address)):\(p.port)",
                                         "ipv4": ip.isEmpty ? "172.16.0.2" : ip]
            put(&device, "endpoint_public_key", str(e, ["endpoint_public_key"]))
            put(&device, "license", str(e, ["license"]))
            put(&device, "id", str(e, ["id"]))
            var o: [String: Any] = ["type": "masque", "device": device]
            put(&o, "server_name", str(e, ["sni"]))
            put(&o, "vhttp", str(e, ["vhttp"]))
            if bool(e, "use_http2") { o["use_http2"] = true }
            if int(e, "mtu") > 0 { o["mtu"] = int(e, "mtu") }
            if bool(e, "insecure") { o["tls"] = ["insecure": true] }
            return o
        case .warp:
            guard hasKey else { return nil }
            let mode = str(e, ["mode"])
            let lic = str(e, ["license"])
            var o: [String: Any] = ["type": "warp", "mode": mode.isEmpty ? "auto" : mode,
                                    "unique_identifier": p.uuidOrPassword, "mtu": int(e, "mtu") > 0 ? int(e, "mtu") : 1280]
            if !server.isEmpty { o["server"] = server }
            if p.port > 0 { o["server_port"] = p.port }
            if !lic.isEmpty { o["profile"] = ["license": lic] }
            if bool(e, "scanner_enabled", default: true) && hasScannerData(e) { o["scanner"] = scanner(e, warpLists) }
            return o
        case .sudoku:
            guard hasKey else { return nil }
            var o: [String: Any] = ["type": "sudoku", "server": p.address, "server_port": p.port, "key": p.uuidOrPassword]
            put(&o, "aead_method", str(e, ["aead_method"]))
            put(&o, "table_type", str(e, ["table_type"]))
            put(&o, "multiplex", str(e, ["multiplex"]))
            for k in ["padding_min", "padding_max"] where int(e, k) > 0 { o[k] = int(e, k) }
            if bool(e, "http_mask") {
                var m: [String: Any] = ["enabled": true]
                put(&m, "mode", str(e, ["http_mask_mode"]))
                put(&m, "host", str(e, ["http_mask_host"]))
                put(&m, "path_root", str(e, ["http_mask_path"]))
                put(&m, "multiplex", str(e, ["http_mask_multiplex"]))
                let sni = str(e, ["http_mask_sni"])
                if !sni.isEmpty { m["tls"] = ["enabled": true, "server_name": sni] }
                o["http_mask"] = m
            }
            return o
        case .bond:
            let members = bondMembers(e)
            return members.isEmpty ? nil : bondOutbound(members)
        case .call:
            let platform = p.address.lowercased()
            guard callPlatforms.contains(platform) else { return nil }
            var o: [String: Any] = ["type": "call", "platform": platform, "join_link": str(e, ["join_link"])]
            put(&o, "mode", str(e, ["mode"]))
            return o
        case .tunnel:
            guard hasKey, let inner = LinkParser.parseLine(str(e, ["link"])),
                  var o = SingBoxConfigBuilder.nodeOutbound(inner, "tunnel-out") else { return nil }
            o.removeValue(forKey: "tag")
            return ["type": "tunnel_client", "uuid": p.uuidOrPassword, "key": str(e, ["key"]), "outbound": o]
        case .naive:
            guard hasKey, !p.address.isEmpty else { return nil }
            // tls обязателен; ECH сюда не относится (у Naive своя HTTPS-сессия)
            var tls: [String: Any] = ["enabled": true, "server_name": p.sni.isEmpty ? p.address : p.sni]
            if bool(e, "insecure") { tls["insecure"] = true }
            var o: [String: Any] = ["type": "naive", "server": p.address, "server_port": p.port,
                                    "username": str(e, ["username"]), "password": p.uuidOrPassword, "tls": tls]
            if bool(e, "quic") { o["quic"] = true }
            return o
        case .shadowtls:
            var tls: [String: Any] = ["enabled": true, "server_name": p.sni.isEmpty ? p.address : p.sni,
                                      "utls": ["enabled": true, "fingerprint": p.fingerprint.isEmpty ? "chrome" : p.fingerprint]]
            if bool(e, "insecure") { tls["insecure"] = true }
            let version = int(e, "version")
            return ["type": "shadowtls", "server": p.address, "server_port": p.port,
                    "version": version > 0 ? version : 3, "password": p.uuidOrPassword,
                    "detour": "shadowtls-in", "tls": tls]
        default:
            return nil
        }
    }

    // ============================================================================================ ECH

    /// ECH (0.8.6): `tls.ech` из extra `ech` (конфиг в DNS-кодировке) и `ech_query` (query_server_name).
    /// Вместе с REALITY ядро отвергает конфиг — тогда остаётся REALITY.
    public static func applyEch(_ tls: inout [String: Any], _ e: [String: Any]) {
        if tls["reality"] != nil { return }
        let config = str(e, ["ech"])
        if config.isEmpty { return }
        var ech: [String: Any] = ["enabled": true, "config": [config]]
        put(&ech, "query_server_name", str(e, ["ech_query"]))
        tls["ech"] = ech
    }

    /// Параметры ссылки `ech=` / `ech_query=` (`echq=`) → extra; обратное к [echQuery].
    public static func readEchParams(_ raw: [(String, String)], _ extra: inout [String: Any]) {
        let q = norm(raw)
        if let v = q["ech"], !isBlank(v) { extra["ech"] = v }
        if let v = q["echquery"] ?? q["echq"], !isBlank(v) { extra["ech_query"] = v }
    }

    /// extra `ech`/`ech_query` → параметры ссылки (пусто — ECH не задан).
    public static func echQuery(_ e: [String: Any]) -> [(String, String)] {
        let ech = str(e, ["ech"])
        if ech.isEmpty { return [] }
        var q: [(String, String)] = [("ech", ech)]
        let name = str(e, ["ech_query"])
        if !name.isEmpty { q.append(("ech_query", name)) }
        return q
    }

    /// Дополнительный outbound, без которого основной не работает (ShadowTLS: внутренний Shadowsocks).
    public static func companions(_ p: ServerProfile) -> [[String: Any]] {
        guard p.serverProtocol == .shadowtls else { return [] }
        let e = p.extraObject
        return [["type": "shadowsocks", "tag": "shadowtls-in", "server": p.address, "server_port": p.port,
                 "method": str(e, ["method"]).isEmpty ? "aes-128-gcm" : str(e, ["method"]),
                 "password": str(e, ["ss_password"])]]
    }

    /// Члены Bond из `extra.members`: JSON-массив `[{link, down, up, count}]`.
    public static func bondMembers(_ e: [String: Any]) -> [[String: Any]] { jsonObjects(str(e, ["members"])) }

    private static func bondOutbound(_ members: [[String: Any]]) -> [String: Any]? {
        var parsed: [([String: Any], Int, Int, Int)] = []
        for m in members {
            guard let link = m["link"] as? String, let inner = LinkParser.parseLine(link),
                  var o = SingBoxConfigBuilder.nodeOutbound(inner, "m") else { continue }
            o.removeValue(forKey: "tag")
            func n(_ k: String) -> Int { (m[k] as? NSNumber)?.intValue ?? -1 }
            parsed.append((o, n("down"), n("up"), n("count")))
        }
        guard !parsed.isEmpty else { return nil }
        // Ядро отвергает конфиг, если сумма долей ≠ 100: тогда делим поровну (остаток — первому).
        let even = 100 / parsed.count
        let ok = parsed.allSatisfy { $0.1 >= 1 && $0.1 <= 100 && $0.2 >= 1 && $0.2 <= 100 }
            && parsed.reduce(0) { $0 + $1.1 } == 100 && parsed.reduce(0) { $0 + $1.2 } == 100
        var arr: [[String: Any]] = []
        for (i, item) in parsed.enumerated() {
            let share = even + (i == 0 ? 100 - even * parsed.count : 0)
            arr.append(["outbound": item.0, "download_ratio": ok ? item.1 : share,
                        "upload_ratio": ok ? item.2 : share, "count": max(item.3, 1)])
        }
        return ["type": "bond", "outbounds": arr]
    }

    /// Блок `scanner` (Psiphon/WARP) из ключей extra `scanner_<имя>` — только поля, которые есть у данного
    /// типа (ядро отвергает чужие). Длительности — как в ссылке: число = секунды, иначе Go-длительность (`500ms`).
    private static func scanner(_ e: [String: Any], _ lists: Set<String>) -> [String: Any] {
        var s: [String: Any] = [:]
        for k in lists {
            let v = list(str(e, ["scanner_\(k)"]))
            if !v.isEmpty { s[k] = k == "ports" ? v.compactMap { Int($0) } : v }
        }
        for k in scannerInts { let v = int(e, "scanner_\(k)"); if v > 0 { s[k] = v } }
        // число в ссылке — секунды (ray2sing `warpDuration`), ядро требует единицу измерения
        for k in scannerDurations {
            let v = str(e, ["scanner_\(k)"])
            if !v.isEmpty { s[k] = isDigits(v) ? "\(v)s" : v }
        }
        return s
    }

    /// Мультиплексирование (rmux и др.) и finalmask — в поля outbound VLESS/Trojan.
    public static func applyDialExtras(_ o: inout [String: Any], _ e: [String: Any]) {
        let mux = str(e, ["mux_protocol"])
        if !mux.isEmpty {
            var m: [String: Any] = ["enabled": true, "protocol": mux]
            for (k, ek) in [("max_connections", "mux_max_connections"), ("max_streams", "mux_max_streams"), ("min_streams", "mux_min_streams")] {
                let v = int(e, ek)
                if v > 0 { m[k] = v }
            }
            if bool(e, "mux_padding") { m["padding"] = true }
            let up = int(e, "mux_up_mbps"), down = int(e, "mux_down_mbps")
            if up > 0 && down > 0 { m["brutal"] = ["enabled": true, "up_mbps": up, "down_mbps": down] }
            o["multiplex"] = m
        }
        let fm = str(e, ["finalmask"])
        if !fm.isEmpty, let j = jsonObject(fm) { o["finalmask"] = j }
    }

    // ===================================================================================== helpers

    private static func normKey(_ k: String) -> String { k.lowercased().replacingOccurrences(of: "_", with: "").replacingOccurrences(of: "-", with: "") }

    /// Как `queryMap()` в Kotlin: при повторе ключа побеждает последнее значение.
    private static func norm(_ pairs: [(String, String)]) -> [String: String] {
        var out: [String: String] = [:]
        for (k, v) in pairs { out[normKey(k)] = v }
        return out
    }

    private static func userInfo(_ u: URLParts) -> String { LinkParser.urlDecode(u.userInfo) }

    private static func isBlank(_ s: String) -> Bool { s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private static func isDigits(_ s: String) -> Bool {
        !s.isEmpty && s.unicodeScalars.allSatisfy { $0.value >= 48 && $0.value <= 57 }
    }

    /// Значение extra как строка (`String`, число — как текст, массив/объект — как JSON-текст: как `optString` в Kotlin).
    static func text(_ v: Any) -> String? {
        if let s = v as? String { return s }
        if jsonIsBool(v) { return nil }
        if let n = v as? NSNumber { return n.stringValue }
        if v is [Any] || v is [String: Any] { return jsonText(v) }
        return nil
    }

    /// Первый непустой из ключей.
    static func str(_ e: [String: Any], _ keys: [String]) -> String {
        for k in keys {
            if let v = e[k], let s = text(v), !isBlank(s) { return s }
        }
        return ""
    }

    static func int(_ e: [String: Any], _ key: String) -> Int {
        if let v = e[key], !jsonIsBool(v), let n = v as? NSNumber { return n.intValue }
        if let s = e[key] as? String { return Int(s.trimmingCharacters(in: .whitespaces)) ?? 0 }
        return 0
    }

    static func list(_ v: String?) -> [String] {
        (v ?? "").split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    static func flag(_ v: String) -> Bool { v == "1" || v.lowercased() == "true" || v.lowercased() == "on" }

    /// Флаг из extra: `true`, `"true"`, `"1"`, `"on"` (ручная форма хранит строкой, разбор ссылки — boolean).
    static func bool(_ e: [String: Any], _ key: String, default def: Bool = false) -> Bool {
        guard let v = e[key] else { return def }
        if jsonIsBool(v), let b = v as? Bool { return b }
        return flag(text(v) ?? "")
    }

    /// Это JSON `true`/`false`, а не число 0/1 (в Foundation оба приходят как NSNumber).
    static func jsonIsBool(_ v: Any) -> Bool {
        let name = "\(type(of: v))"
        if name == "Bool" || name.hasSuffix("CFBoolean") { return true }
        guard let n = v as? NSNumber else { return false }
        return String(cString: n.objCType) == "c"
    }

    /// Как `putOpt`, но пустые строки не пишет (в JSON конфига попадают только заданные поля).
    private static func put(_ o: inout [String: Any], _ key: String, _ value: Any?) {
        guard let value = value else { return }
        if let s = value as? String, isBlank(s) { return }
        o[key] = value
    }

    static func jsonObject(_ s: String) -> [String: Any]? {
        guard let d = s.data(using: .utf8), let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
        return o
    }

    static func jsonArray(_ s: String) -> [Any]? {
        guard let d = s.data(using: .utf8), let a = try? JSONSerialization.jsonObject(with: d) as? [Any] else { return nil }
        return a
    }

    static func jsonObjects(_ s: String) -> [[String: Any]] {
        (jsonArray(s) ?? []).compactMap { $0 as? [String: Any] }
    }

    static func jsonText(_ o: Any) -> String {
        guard JSONSerialization.isValidJSONObject(o),
              let d = try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys]) else { return "null" }
        return String(data: d, encoding: .utf8) ?? "null"
    }

    private static func enc(_ s: String) -> String { LinkBuilder.enc(s) }
}
