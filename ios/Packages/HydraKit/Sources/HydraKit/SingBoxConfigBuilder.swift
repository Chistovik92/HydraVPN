import Foundation

/// Конфиг sing-box 1.12 для iOS — порт `SingBoxConfigBuilder` с Android. Правила маршрутизации,
/// DNS, outbound-ы, фрагментация TLS — один в один. Отличие только в tun: на Android маршрутами
/// владеет VpnService.Builder (`auto_route: false`), а на iOS sing-box сам сообщает их системе через
/// `openTun` → NEPacketTunnelNetworkSettings, поэтому `auto_route: true`.
public enum SingBoxConfigBuilder {

    public struct GeoCountry: Sendable {
        public var code: String
        public var geoipPath: String
        public var geositePath: String?
        public init(code: String, geoipPath: String, geositePath: String? = nil) {
            self.code = code; self.geoipPath = geoipPath; self.geositePath = geositePath
        }
    }

    public struct Options: Sendable {
        public var routing = RoutingSettings()
        public var geo: [GeoCountry] = []
        public var hotspot: HotspotSettings?
        /// olcRTC / OpenFlux (0.7.10): порт SOCKS5 клиента на 127.0.0.1 — единственный outbound «proxy».
        public var socksBridgePort: Int?
        /// Домены AdGuard DNS Filter, если включена блокировка рекламы (0.8.7); nil — правил нет.
        public var adBlockDomains: [String]?
        public init() {}
    }

    public static func build(_ profile: ServerProfile, _ o: Options) throws -> [String: Any] {
        var root: [String: Any] = [:]
        root["log"] = ["level": "info", "timestamp": true]
        root["experimental"] = ["clash_api": [String: Any]()]

        let dns = o.routing.resolvedDns()
        var servers: [[String: Any]] = []
        if let dns {
            var s: [String: Any] = ["type": dns.type, "tag": "remote", "server": dns.host, "detour": "proxy"]
            if let p = dns.port { s["server_port"] = p }
            if let p = dns.path { s["path"] = p }
            if !dns.isIp { s["domain_resolver"] = "bootstrap" }
            servers.append(s)
            if !dns.isIp {
                servers.append(["type": "https", "tag": "bootstrap", "server": "1.1.1.1", "detour": "proxy"])
            }
        }
        servers.append(["type": "local", "tag": "local"])
        // IPv6 «Блокировать»: DNS отдаёт только A-записи — приложения сразу идут по IPv4.
        let v4only = o.routing.ipv6 == .block
        var dnsDict: [String: Any] = ["servers": servers, "final": dns != nil ? "remote" : "local",
                                      "strategy": v4only ? "ipv4_only" : "prefer_ipv4"]
        // Блокировка рекламы (0.8.7): DNS-запросы к доменам списка отклоняются при любом резолвере.
        let adBlock = o.adBlockDomains.flatMap { $0.isEmpty ? nil : $0 }
        if adBlock != nil { dnsDict["rules"] = [["rule_set": [AdGuardDnsFilter.tag], "action": "reject"]] }
        root["dns"] = dnsDict

        // IPv6-адрес у tun есть всегда: без него система не отдаёт туннелю IPv6-маршруты, и IPv6
        // шёл бы мимо VPN (а NEIPv6Settings без адресов iOS не принимает — трюк Android с «::/0 без
        // адреса» здесь не работает). В режиме «Блокировать» IPv6 отклоняется правилом ниже.
        let tun: [String: Any] = [
            "type": "tun", "tag": "tun-in", "mtu": o.routing.mtu.value,
            "address": ["172.19.0.1/28", "fdfe:dcba:9876::1/126"],
            "auto_route": true, "strict_route": false, "stack": "gvisor",
        ]
        var inbounds: [[String: Any]] = [tun]
        if let h = o.hotspot, h.enabled {
            try h.validate()
            inbounds.append([
                "type": "mixed", "tag": "hotspot-in", "listen": "0.0.0.0", "listen_port": h.port,
                "users": [["username": h.trimmedUsername, "password": h.password]],
            ])
        }
        root["inbounds"] = inbounds
        let proxy: [String: Any] = try o.socksBridgePort.map {
            ["type": "socks", "tag": "proxy", "server": "127.0.0.1", "server_port": $0]
        } ?? outbound(profile, o.routing.tlsFragment)
        root["outbounds"] = [proxy] + HiddifyLinks.companions(profile) + [["type": "direct", "tag": "direct"]]

        let netRules = o.routing.netActive ? o.routing.netRules : []
        let geoActive = o.routing.geoMode != .off && !o.geo.isEmpty
        var geoTags: [(String, String)] = []
        if geoActive {
            for c in o.geo {
                geoTags.append(("geoip-\(c.code)", c.geoipPath))
                if let s = c.geositePath { geoTags.append(("geosite-\(c.code)", s)) }
            }
        }
        var route: [String: Any] = [:]
        if geoActive || adBlock != nil {
            var sets: [[String: Any]] = geoTags.map { ["type": "local", "tag": $0.0, "format": $0.1.hasSuffix(".json") ? "source" : "binary", "path": $0.1] }
            if let adBlock { sets.append(AdGuardDnsFilter.ruleSet(adBlock)) }
            route["rule_set"] = sets
        }
        var rules: [[String: Any]] = [["action": "sniff"], ["protocol": "dns", "action": "hijack-dns"]]
        if v4only { rules.append(["ip_version": 6, "action": "reject"]) }
        if !netRules.isEmpty {
            let target = o.routing.netMode == .exclude ? "direct" : "proxy"
            var grouped: [(NetRuleType, [String])] = []
            for r in netRules {
                if let i = grouped.firstIndex(where: { $0.0 == r.type }) { grouped[i].1.append(r.value) }
                else { grouped.append((r.type, [r.value])) }
            }
            for (type, values) in grouped { rules.append([type.singBoxKey: values, "outbound": target]) }
        }
        // Блокировка рекламы: соединения с доменами списка отклоняются, не начавшись.
        if adBlock != nil { rules.append(["rule_set": [AdGuardDnsFilter.tag], "action": "reject"]) }
        rules.append(["ip_is_private": true, "outbound": "direct"])
        if geoActive {
            rules.append(["rule_set": geoTags.map(\.0), "outbound": o.routing.geoMode == .direct ? "direct" : "proxy"])
        }
        route["rules"] = rules
        let includeOnly = !netRules.isEmpty && o.routing.netMode == .include
        route["final"] = (includeOnly || (geoActive && o.routing.geoMode == .viaProxy)) ? "direct" : "proxy"
        route["auto_detect_interface"] = true
        route["default_domain_resolver"] = "local"
        root["route"] = route
        wireGuardToEndpoints(&root)
        return root
    }

    /// WireGuard — эндпоинт sing-box 1.11+ (как `wireGuardToEndpoints` на Android/ПК, 0.8.2-b), а не устаревший outbound:
    /// форк hiddify-sing-box его отвергает (`outbounds[proxy]: server: json: unknown field "server"`). Тег сохраняется —
    /// правила, группы и цепочки ссылаются на него. Типы форка `warp`, `tunnel_client` — тоже эндпоинты (как есть).
    static func wireGuardToEndpoints(_ root: inout [String: Any]) {
        var outbounds = (root["outbounds"] as? [[String: Any]]) ?? []
        var endpoints = (root["endpoints"] as? [[String: Any]]) ?? []
        var i = 0
        while i < outbounds.count {
            let wg = outbounds[i]
            let type = (wg["type"] as? String) ?? ""
            func s(_ k: String) -> String { (wg[k] as? String) ?? ((wg[k] as? NSNumber)?.stringValue ?? "") }
            if HiddifyLinks.endpointTypes.contains(type) && type != "wireguard" {
                endpoints.append(wg); outbounds.remove(at: i); continue
            }
            guard type == "wireguard" else { i += 1; continue }
            outbounds.remove(at: i)
            var peer: [String: Any] = [
                "address": s("server"), "port": (wg["server_port"] as? NSNumber)?.intValue ?? 0,
                "public_key": s("peer_public_key"), "allowed_ips": ["0.0.0.0/0", "::/0"],
            ]
            if !s("pre_shared_key").isEmpty { peer["pre_shared_key"] = s("pre_shared_key") }
            let keepalive = (wg["keepalive"] as? NSNumber)?.intValue ?? 0
            if keepalive > 0 { peer["persistent_keepalive_interval"] = keepalive }
            // sing-box требует префикс: "10.0.0.2" → "10.0.0.2/32", IPv6 → /128.
            let local = ((wg["local_address"] as? [Any]) ?? []).map { ($0 as? String) ?? "" }.map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }.map { $0.contains("/") ? $0 : ($0.contains(":") ? "\($0)/128" : "\($0)/32") }
            var endpoint: [String: Any] = [
                "type": "wireguard", "tag": s("tag").isEmpty ? "proxy" : s("tag"),
                "address": local.isEmpty ? ["172.19.0.2/32"] : local, "private_key": s("private_key"), "peers": [peer],
            ]
            if let mtu = (wg["mtu"] as? NSNumber)?.intValue { endpoint["mtu"] = mtu }
            endpoints.append(endpoint)
        }
        root["outbounds"] = outbounds
        if !endpoints.isEmpty { root["endpoints"] = endpoints }
    }

    /// Outbound для правил «через другой сервер» и цепочек (0.7.13): протоколы sing-box с тегом `tag`. nil — не sing-box-протокол.
    /// Эндпоинты и ShadowTLS (ему нужен второй outbound — см. `HiddifyLinks.companions`) узлами цепочки быть не могут.
    public static func nodeOutbound(_ p: ServerProfile, _ tag: String, fragment: TlsFragmentMode = .off) -> [String: Any]? {
        if [.shadowtls, .warp, .tunnel].contains(p.serverProtocol ?? .sstp) { return nil }
        guard p.serverProtocol?.engine == .singBox, var o = try? outbound(p, fragment) else { return nil }
        o["tag"] = tag
        return o
    }

    /// Конфиг с планом маршрутизации (0.7.13): правила, группы, цепочки, обход DPI. `geoPath` — база страны/набора (скачанная или вшитая).
    public static func buildJSON(_ profile: ServerProfile, _ o: Options, plan: RoutePlan, geoPath: (RouteKind, String) -> String?) throws -> (json: String, warnings: [String]) {
        var root = try build(profile, o)
        let warnings = try RoutePlanApplier.apply(&root, plan, geoPath: geoPath)
        let data = try JSONSerialization.data(withJSONObject: root, options: [.prettyPrinted, .sortedKeys])
        return (String(data: data, encoding: .utf8) ?? "{}", warnings)
    }

    public static func buildJSON(_ profile: ServerProfile, _ o: Options) throws -> String {
        let data = try JSONSerialization.data(withJSONObject: try build(profile, o), options: [.prettyPrinted, .sortedKeys])
        return String(data: data, encoding: .utf8) ?? "{}"
    }

    public enum BuildError: Error, LocalizedError {
        case unsupported(String)
        public var errorDescription: String? {
            switch self { case .unsupported(let p): LL("hk_sb_proto_unsupported", p, fallback: "%@: протокол пока не поддерживается на iOS") }
        }
    }

    static func outbound(_ p: ServerProfile, _ fragment: TlsFragmentMode) throws -> [String: Any] {
        let extra = p.extraObject
        func str(_ k: String) -> String? {
            if let s = extra[k] as? String { return s }
            if let n = extra[k] as? NSNumber { return n.stringValue }
            return nil
        }
        let proto = p.serverProtocol
        // 0.8.6: протоколы только форка hiddify-sing-box — HiddifyLinks (nil = обязательных данных нет)
        if let proto, HiddifyLinks.forkOnly.contains(proto) {
            // Подставлять сюда `direct` нельзя (0.8.7, аудит, паритет с Kotlin): с `final: proxy` весь трафик ушёл бы
            // мимо туннеля при статусе «Подключено».
            guard var o = HiddifyLinks.outbound(p) else {
                throw BuildError.unsupported(LL("hk_sb_missing_data", proto.rawValue, fallback: "в профиле не хватает данных протокола %@"))
            }
            o["tag"] = "proxy"
            return o
        }
        var o: [String: Any] = ["tag": "proxy", "server": p.address, "server_port": p.port]
        switch proto {
        case .vless:
            o["type"] = "vless"; o["uuid"] = p.uuidOrPassword
            if !p.flow.isEmpty { o["flow"] = p.flow }
            // 0.8.6 (форк): VLESS Encryption `mlkem768x25519plus.…`; `none` = обычный VLESS
            if let enc = str("encryption"), !enc.trimmingCharacters(in: .whitespaces).isEmpty, enc != "none" { o["encryption"] = enc }
            o["tls"] = tls(p, extra, fragment)
            if let t = transport(p, extra) { o["transport"] = t }
        case .vmess:
            o["type"] = "vmess"; o["uuid"] = p.uuidOrPassword; o["security"] = "auto"
            o["alter_id"] = Int(str("aid") ?? "0") ?? 0
            if p.security == "tls" { o["tls"] = tls(p, extra, fragment) }
            if let t = transport(p, extra) { o["transport"] = t }
        case .trojan:
            o["type"] = "trojan"; o["password"] = p.uuidOrPassword
            o["tls"] = tls(p, extra, fragment)
            if let t = transport(p, extra) { o["transport"] = t }
        case .shadowsocks:
            o["type"] = "shadowsocks"; o["method"] = str("method") ?? "aes-256-gcm"; o["password"] = p.uuidOrPassword
        case .hysteria2:
            o["type"] = "hysteria2"; o["password"] = p.uuidOrPassword
            o["tls"] = tls(p, extra, .off)
            if extra["obfs"] != nil { o["obfs"] = ["type": "salamander", "password": str("obfs_password") ?? ""] }
        case .wireguard:
            o["type"] = "wireguard"; o["private_key"] = p.uuidOrPassword
            o["peer_public_key"] = str("public_key") ?? ""
            let local = (str("local_address") ?? "").isEmpty ? "172.19.0.2/32" : str("local_address")!
            o["local_address"] = local.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
            if let psk = str("preshared_key") { o["pre_shared_key"] = psk }
            if let m = str("mtu"), let mtu = Int(m) { o["mtu"] = mtu }
        case .tuic:
            o["type"] = "tuic"; o["uuid"] = p.uuidOrPassword; o["password"] = str("password") ?? ""
            o["congestion_control"] = str("congestion_control") ?? "bbr"
            o["tls"] = tls(p, extra, .off)
        case .anytls:
            o["type"] = "anytls"; o["password"] = p.uuidOrPassword
            o["tls"] = tls(p, extra, fragment)
        case .snell:
            o["type"] = "snell"; o["psk"] = p.uuidOrPassword
            o["version"] = (extra["version"] as? NSNumber)?.intValue ?? 4
            if let v = str("userkey"), !v.isEmpty { o["userkey"] = v }
        case .ssh:
            o["type"] = "ssh"; o["user"] = str("username") ?? ""
            if let key = str("private_key"), !key.isEmpty {
                o["private_key"] = key
                if let v = str("private_key_passphrase"), !v.isEmpty { o["private_key_passphrase"] = v }
            } else {
                o["password"] = p.uuidOrPassword
            }
            if let v = str("host_key"), !v.isEmpty { o["host_key"] = [v] }
        default:
            throw BuildError.unsupported(p.serverProtocol?.displayName ?? p.protocolId)
        }
        // 0.8.6 (форк): мультиплексирование (rmux и др.), finalmask — только у VLESS/VMess/Trojan
        if [.vless, .vmess, .trojan].contains(proto ?? .sstp) { HiddifyLinks.applyDialExtras(&o, extra) }
        return o
    }

    static func tls(_ p: ServerProfile, _ extra: [String: Any], _ fragment: TlsFragmentMode) -> [String: Any] {
        var t: [String: Any] = ["enabled": true, "server_name": p.sni.isEmpty ? p.address : p.sni]
        if !p.alpn.isEmpty { t["alpn"] = p.alpn.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) } }
        t["utls"] = ["enabled": true, "fingerprint": p.fingerprint]
        // insecure=1 в ссылке (самоподписанный сертификат сервера) — как в сборщике Android/ПК.
        if extra["insecure"] as? Bool == true { t["insecure"] = true }
        if p.security == "reality", let pbk = extra["reality_pbk"] as? String {
            t["reality"] = ["enabled": true, "public_key": pbk, "short_id": (extra["reality_sid"] as? String) ?? ""]
        }
        // ECH (0.8.6): после REALITY — вместе с ней блок не пишется (ядро отвергает)
        HiddifyLinks.applyEch(&t, extra)
        switch fragment {
        case .off: break
        case .record: t["record_fragment"] = true
        case .tcp: t["fragment"] = true
        }
        return t
    }

    static func transport(_ p: ServerProfile, _ extra: [String: Any] = [:]) -> [String: Any]? {
        // 0.8.6 (форк): xHTTP, mKCP, XDRIVE
        if let t = HiddifyLinks.transportBlock(p, extra) { return t }
        let wsHost = (extra["ws_host"] as? String) ?? ""
        switch p.transport {
        case "ws":
            var t: [String: Any] = ["type": "ws", "path": p.transportPath.isEmpty ? "/" : p.transportPath]
            // Host (параметр ссылки host=) — за CDN он отличается от SNI; без заголовка соединение уходит не на тот сайт.
            if !wsHost.isEmpty { t["headers"] = ["Host": wsHost] }
            return t
        case "httpupgrade":
            var t: [String: Any] = ["type": "httpupgrade", "path": p.transportPath.isEmpty ? "/" : p.transportPath]
            if !wsHost.isEmpty { t["host"] = wsHost }
            return t
        case "grpc": return ["type": "grpc", "service_name": p.transportPath]
        case "http": return ["type": "http", "path": p.transportPath.isEmpty ? "/" : p.transportPath]
        default: return nil   // tcp — транспорт не указывается
        }
    }
}
