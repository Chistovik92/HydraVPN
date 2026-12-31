import Foundation

/// Ручной ввод сервера любого протокола (0.8.0-rc4) — порт `ManualLink` с Android/ПК (shared/…/data/manual/ManualLink.kt).
/// Форма строится по `fields(_:)`, результат — обычная ссылка или `.conf`, которую разбирает тот же `LinkParser`, что и импорт.
/// До rc4 форма iOS спрашивала только имя, адрес и порт — профиль без ключа/пароля не подключался.
public enum ManualLink {
    public enum Kind: Sendable { case text, secret, number, choice, multiline }

    public struct Field: Sendable, Identifiable {
        public let key: String
        /// Ключ локализованной подписи в Localizable.strings (5 языков).
        public let labelKey: String
        public let hintKey: String?
        public var kind: Kind = .text
        public var required = false
        public var defaultValue = ""
        public var choices: [String] = []
        /// Поле видно, только если поле `showIf.0` имеет одно из значений `showIf.1`.
        public var showIf: (String, Set<String>)? = nil
        public var id: String { key }

        public func label() -> String { ML(labelKey) }
        public func hint() -> String { hintKey.map(ML) ?? "" }
        public func visible(_ v: [String: String]) -> Bool {
            guard let (k, set) = showIf else { return true }
            return set.contains(v[k] ?? "")
        }
        public func choiceLabel(_ c: String) -> String {
            switch c {
            case "": return ML("ios_dash")
            case "no": return ML("ios_choice_no")
            case "yes": return ML("ios_choice_yes")
            default: return c
            }
        }
    }

    /// Локализация из main bundle (Localizable.strings), с запасным значением из модуля HydraKit.
    private static func ML(_ key: String) -> String {
        NSLocalizedString(key, bundle: .main, comment: "")
    }

    private static func f(_ key: String, _ label: String, _ kind: Kind = .text, required: Bool = false, def: String = "",
                          choices: [String] = [], hint: String? = nil, showIf: (String, Set<String>)? = nil) -> Field {
        Field(key: key, labelKey: label, hintKey: hint, kind: kind, required: required,
              defaultValue: def, choices: choices, showIf: showIf)
    }

    private static func address(_ port: Int) -> [Field] {
        [f("address", ML("ml_server_address"), required: true, hint: "ml_server_address_hint"),
         f("port", ML("ml_port"), .number, required: true, def: String(port))]
    }
    private static let tlsTransports: Set<String> = ["ws", "grpc", "httpupgrade", "xhttp", "h2"]
    private static let transport = f("type", ML("ml_transport"), .choice, def: "tcp", choices: ["tcp", "ws", "grpc", "httpupgrade", "xhttp", "h2"])
    private static let path = f("path", ML("ml_path"), showIf: ("type", tlsTransports))
    private static let host = f("host", ML("ml_host_header"), showIf: ("type", ["ws", "httpupgrade", "xhttp", "h2"]))
    private static func sni(_ showIf: (String, Set<String>)? = nil) -> Field { f("sni", ML("ml_sni"), showIf: showIf) }
    private static let upstreamTrustTunnel = f("upstream", ML("ml_transport"), .choice, def: "http2", choices: ["http2", "http3"])
    private static let tlsProfileTrustTunnel = f("tls_profile", ML("ml_tls_fingerprint"), .choice, def: "chrome",
        choices: ["chrome", "chrome_canary", "safari", "firefox", "okhttp", "openssl", "boringssl"])
    private static func fp(_ showIf: (String, Set<String>)? = nil) -> Field {
        f("fp", ML("ml_tls_fingerprint_utls"), .choice, def: "chrome", choices: ["chrome", "firefox", "safari", "ios", "edge", "random"], showIf: showIf)
    }
    private static func insecure(_ showIf: (String, Set<String>)? = nil) -> Field {
        f("insecure", ML("ml_skip_cert_check"), .choice, def: "no", choices: ["no", "yes"], showIf: showIf)
    }
    private static func ech(_ showIf: (String, Set<String>)? = nil) -> Field {
        f("ech", ML("ml_ech_config"),
          hint: "ml_ech_config_hint", showIf: showIf)
    }
    private static func echQuery(_ showIf: (String, Set<String>)? = nil) -> Field {
        f("ech_query", ML("ml_ech_query"), showIf: showIf)
    }
    private static let quic = f("quic", ML("ml_quic"), .choice, def: "no", choices: ["no", "yes"])

    public static let supported = ["vless", "vmess", "trojan", "ss", "hysteria2", "tuic", "wireguard", "awg", "sstp", "l2tp", "pptp", "openflux", "olcrtc", "byedpi", "trusttunnel", "anytls", "snell", "ssh", "mieru", "sudoku", "shadowtls", "naive", "slipstream"]

    public static func fields(_ id: String) -> [Field] {
        switch id {
        case "vless":
            return address(443) + [
                f("uuid", ML("ml_uuid"), required: true),
                f("security", ML("ml_security"), .choice, def: "reality", choices: ["reality", "tls", "none"]),
                sni(("security", ["tls", "reality"])),
                f("pbk", ML("ml_reality_pbk"), required: true, showIf: ("security", ["reality"])),
                f("sid", ML("ml_reality_sid"), showIf: ("security", ["reality"])),
                f("flow", ML("ml_flow"), .choice, def: "xtls-rprx-vision", choices: ["xtls-rprx-vision", ""]),
                fp(("security", ["tls", "reality"])), transport, path, host, insecure(("security", ["tls"])),
                ech(("security", ["tls"])), echQuery(("security", ["tls"])),
            ]
        case "vmess":
            var t = transport; t.defaultValue = "ws"
            return address(443) + [
                f("uuid", ML("ml_uuid"), required: true), f("aid", ML("ml_alterid"), .number, def: "0"),
                f("security", ML("ml_security"), .choice, def: "tls", choices: ["tls", "none"]),
                sni(("security", ["tls"])), t, path, host,
            ]
        case "trojan":
            return address(443) + [f("password", ML("ml_password"), .secret, required: true), sni(), fp(), transport, path, host, insecure(), ech(), echQuery()]
        case "ss":
            return address(8388) + [
                f("method", ML("ml_cipher"), .choice, def: "aes-256-gcm", choices: ["aes-256-gcm", "aes-128-gcm", "chacha20-ietf-poly1305",
                                                                                  "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305"]),
                f("password", ML("ml_password"), .secret, required: true),
            ]
        case "hysteria2":
            return address(443) + [f("password", ML("ml_password"), .secret, required: true), sni(),
                                   f("obfs-password", ML("ml_salamander_password"), .secret), insecure(), ech(), echQuery()]
        case "tuic":
            return address(443) + [f("uuid", ML("ml_uuid"), required: true), f("password", ML("ml_password"), .secret, required: true), sni(),
                                   f("congestion_control", ML("ml_congestion_control"), .choice, def: "bbr", choices: ["bbr", "cubic", "new_reno"]), insecure(), ech(), echQuery()]
        // 0.8.6: протоколы из самого sing-box 1.14.7
        case "anytls":
            return address(443) + [f("password", ML("ml_password"), .secret, required: true), sni(), fp(), insecure(), ech(), echQuery()]
        // 0.8.6: Naive — только форк (тег with_naive_outbound)
        case "naive":
            return address(443) + [f("username", ML("ml_username"), required: true),
                                   f("password", ML("ml_password"), .secret, required: true), sni(), insecure(), quic]
        case "snell":
            return address(443) + [f("psk", ML("ml_psk"), .secret, required: true),
                                    f("version", ML("ml_version"), .choice, def: "4", choices: ["4", "6"])]
        case "ssh":
            return address(22) + [
                f("user", ML("ml_username"), required: true),
                f("password", ML("ml_password_auth"), .secret),
                f("private_key", ML("ml_private_key_auth"), .multiline),
                f("host_key", ML("ml_host_key")),
            ]
        // 0.8.6: только форк hiddify-sing-box. Sudoku и ShadowTLS собираются сразу в hydra://node1/ (общей ссылки нет)
        case "mieru":
            return address(2000) + [
                f("username", ML("ml_username"), required: true),
                f("password", ML("ml_password"), .secret, required: true),
            ]
        case "sudoku":
            return address(2000) + [
                f("key", ML("ml_key"), .secret, required: true),
                f("aead_method", ML("ml_aead_method"), .choice,
                  choices: ["", "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305"]),
            ]
        case "shadowtls":
            return address(443) + [
                f("password", ML("ml_shadowtls_password"), .secret, required: true),
                f("ss_password", ML("ml_inner_ss_password"), .secret, required: true),
                f("method", ML("ml_shadowsocks_method"), .choice, def: "aes-128-gcm",
                  choices: ["aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305"]),
                f("version", ML("ml_shadowtls_version"), .choice, def: "3", choices: ["3", "2", "1"]),
                sni(), fp(), insecure(),
            ]
        case "sstp", "l2tp", "pptp":
            var r = address(id == "sstp" ? 443 : id == "l2tp" ? 1701 : 1723) +
                [f("user", ML("ml_user"), required: true), f("password", ML("ml_password"), .secret)]
            if id == "l2tp" { r.append(f("tunnel_secret", ML("ml_l2tp_secret"), .secret)) }
            return r
        case "wireguard", "awg":
            let byFields: (String, Set<String>) = ("conf", [""])
            var r = [
                f("conf", ML("ml_whole_conf"), .multiline),
                f("privatekey", ML("ml_private_key"), .secret, showIf: byFields),
                f("ifaddress", ML("ml_tunnel_address"), def: "10.8.1.2/32", showIf: byFields),
                f("dns", ML("ml_dns"), def: "1.1.1.1", showIf: byFields),
                f("publickey", ML("ml_server_public_key"), showIf: byFields),
                f("presharedkey", ML("ml_preshared_key"), .secret, showIf: byFields),
                f("endpoint", ML("ml_endpoint"), showIf: byFields),
            ]
            if id == "awg" {
                r.append(f("awgparams", ML("ml_awg_params"), .multiline, showIf: byFields))
            }
            return r
        case "openflux":
            return [
                f("transport", ML("ml_transport"), .choice, def: "direct", choices: ["direct", "vyandex", "yandex", "mailru", "cupsonline", "avito", "telemost", "oneme"]),
                f("url", ML("ml_node_url"), required: true,
                  hint: "ml_node_url_hint",
                  showIf: ("transport", ["direct", "vyandex", "yandex", "mailru", "cupsonline", "avito", "telemost"])),
                f("maxToken", ML("ml_max_token"), .secret, required: true, showIf: ("transport", ["oneme"])),
                f("maxUid", ML("ml_max_uid"), required: true, showIf: ("transport", ["oneme"])),
                f("key", ML("ml_encryption_key_any"), .secret),
            ]
        case "olcrtc":
            return [
                f("provider", ML("ml_room_provider"), .choice, def: "telemost", choices: ["telemost", "jazz", "wbstream"]),
                f("transport", ML("ml_transport"), .choice, def: "datachannel", choices: ["datachannel", "videochannel"]),
                f("room", ML("ml_room_id"), required: true),
                f("key", ML("ml_encryption_key_hex"), .secret, required: true),
            ]
        case "byedpi":
            return [f("strategy", ML("ml_ciadpi_strategy"), .multiline,
                      hint: "ml_ciadpi_strategy_hint")]
        case "trusttunnel":
            return address(443) + [
                f("username", ML("ml_username"), required: true),
                f("password", ML("ml_password"), .secret, required: true),
                sni(), upstreamTrustTunnel, tlsProfileTrustTunnel, insecure(),
            ]
        // 0.8.7: Slipstream — те же поля, что ManualLink.kt (slipstream://домен@резолвер[:порт])
        case "slipstream":
            return [
                f("domain", ML("ml_tunnel_domain"), required: true,
                  hint: "ml_tunnel_domain_hint"),
                f("address", ML("ml_resolver"), required: true,
                  hint: "ml_resolver_hint"),
                f("port", ML("ml_port"), .number, required: true, def: String(SlipstreamLink.defaultPort)),
                f("cc", ML("ml_congestion_control"), .choice, def: SlipstreamLink.defaultCc, choices: SlipstreamLink.congestion),
                f("ka", ML("ml_keepalive"), .number, def: String(SlipstreamLink.defaultKaMs)),
                f("more", ML("ml_extra_resolvers"), .multiline),
            ]
        default:
            return []
        }
    }

    public static func defaults(_ id: String) -> [String: String] {
        Dictionary(fields(id).map { ($0.key, $0.defaultValue) }, uniquingKeysWith: { a, _ in a })
    }

    private static let wgRequired: Set<String> = ["privatekey", "ifaddress", "publickey", "endpoint"]

    /// Подписи незаполненных обязательных полей; пусто — можно собирать.
    public static func missing(_ id: String, _ v: [String: String], en: Bool = false) -> [String] {
        let wg = id == "wireguard" || id == "awg"
        if wg, !(v["conf"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return [] }
        return fields(id).filter { $0.visible(v) && ($0.required || (wg && wgRequired.contains($0.key))) }
            .filter { (v[$0.key] ?? "").trimmingCharacters(in: .whitespaces).isEmpty }
            .map { $0.label() }
    }

    /// Ссылка или `.conf` из полей; nil — не хватает обязательного.
    public static func build(_ id: String, name: String, values: [String: String]) -> String? {
        var v = defaults(id)
        for (k, x) in values { v[k] = x.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard missing(id, v).isEmpty else { return nil }
        let n = name.trimmingCharacters(in: .whitespaces)
        let frag = n.isEmpty ? "" : "#" + LinkBuilder.enc(n)
        func s(_ k: String) -> String { v[k] ?? "" }
        func q(_ pairs: [(String, String?)]) -> String {
            pairs.compactMap { p in p.1.flatMap { $0.isEmpty ? nil : "\(p.0)=\(LinkBuilder.enc($0))" } }.joined(separator: "&")
        }
        let addr = "\(LinkBuilder.host(s("address"))):\(s("port"))"
        let ins: String? = s("insecure") == "yes" ? "1" : nil
        let tr = s("type").isEmpty ? "tcp" : s("type")
        let pth: String? = tr == "tcp" ? nil : s("path")
        let pathKey = tr == "grpc" ? "serviceName" : "path"
        let hdr: String? = (tr == "tcp" || tr == "grpc") ? nil : s("host")
        switch id {
        case "vless":
            let sec = s("security")
            return "vless://\(LinkBuilder.enc(s("uuid")))@\(addr)?" + q([("type", tr), ("security", sec), ("sni", sec == "none" ? nil : s("sni")),
                ("fp", sec == "none" ? nil : s("fp")), ("pbk", sec == "reality" ? s("pbk") : nil), ("sid", sec == "reality" ? s("sid") : nil),
                ("flow", tr == "tcp" && sec != "none" ? s("flow") : nil), (pathKey, pth), ("host", hdr), ("allowInsecure", sec == "tls" ? ins : nil),
                ("ech", sec == "tls" ? s("ech") : nil), ("ech_query", sec == "tls" ? s("ech_query") : nil)]) + frag
        case "vmess":
            let o: [String: Any] = ["v": "2", "ps": n.isEmpty ? "VMess \(s("address"))" : n, "add": s("address"), "port": s("port"), "id": s("uuid"),
                                    "aid": s("aid").isEmpty ? "0" : s("aid"), "net": tr, "type": "none", "host": s("host"), "path": pth ?? "",
                                    "tls": s("security") == "tls" ? "tls" : "", "sni": s("sni")]
            guard let data = try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys]) else { return nil }
            return "vmess://" + data.base64EncodedString()
        case "trojan":
            return "trojan://\(LinkBuilder.enc(s("password")))@\(addr)?" + q([("security", "tls"), ("type", tr), ("sni", s("sni")), ("fp", s("fp")),
                (pathKey, pth), ("host", hdr), ("allowInsecure", ins), ("ech", s("ech")), ("ech_query", s("ech_query"))]) + frag
        case "ss":
            let b = Data("\(s("method")):\(s("password"))".utf8).base64EncodedString()
                .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
            return "ss://\(b)@\(addr)" + frag
        case "hysteria2":
            let obfs = s("obfs-password")
            return "hysteria2://\(LinkBuilder.enc(s("password")))@\(addr)?" + q([("sni", s("sni")), ("obfs", obfs.isEmpty ? nil : "salamander"),
                ("obfs-password", obfs), ("insecure", ins), ("ech", s("ech")), ("ech_query", s("ech_query"))]) + frag
        case "tuic":
            return "tuic://\(LinkBuilder.enc(s("uuid"))):\(LinkBuilder.enc(s("password")))@\(addr)?" + q([("sni", s("sni")), ("congestion_control", s("congestion_control")),
                ("alpn", "h3"), ("allow_insecure", ins), ("ech", s("ech")), ("ech_query", s("ech_query"))]) + frag
        case "anytls":
            return "anytls://\(LinkBuilder.enc(s("password")))@\(addr)?" + q([("sni", s("sni")), ("fp", s("fp") == "chrome" ? nil : s("fp")), ("allowInsecure", ins),
                ("ech", s("ech")), ("ech_query", s("ech_query"))]) + frag
        case "snell":
            return "snell://\(addr)?" + q([("psk", s("psk")), ("version", s("version"))]) + frag
        case "mieru":
            return "mierus://\(LinkBuilder.enc(s("username"))):\(LinkBuilder.enc(s("password")))@\(addr)" + frag
        // Naive: ссылка NaiveProxy (https://user:pass@host:port/), путь — заполнение, клиентами игнорируется
        case "naive":
            return "https://\(LinkBuilder.enc(s("username"))):\(LinkBuilder.enc(s("password")))@\(addr)/?" + q([("sni", s("sni")), ("insecure", ins), ("quic", s("quic") == "yes" ? "1" : nil)]) + frag
        case "sudoku", "shadowtls":
            // HydraNodeLink из полей: у Sudoku и ShadowTLS другой ссылки нет
            var extra: [String: Any] = [:]
            if !s("aead_method").isEmpty { extra["aead_method"] = s("aead_method") }
            if !s("ss_password").isEmpty { extra["ss_password"] = s("ss_password") }
            if !s("method").isEmpty { extra["method"] = s("method") }
            if let ver = Int(s("version")) { extra["version"] = ver }
            if ins != nil { extra["insecure"] = true }
            return HydraNodeLink.build(ServerProfile(
                name: n.isEmpty ? s("address") : n, protocolId: id, address: s("address"), port: Int(s("port")) ?? 0,
                uuidOrPassword: id == "sudoku" ? s("key") : s("password"), sni: s("sni"), fingerprint: s("fp"),
                extra: LinkParser.json(extra)))
        case "ssh":
            let key = s("private_key")
            guard !key.isEmpty || !s("password").isEmpty else { return nil }
            let userInfo = key.isEmpty ? "\(LinkBuilder.enc(s("user"))):\(LinkBuilder.enc(s("password")))" : LinkBuilder.enc(s("user"))
            return "ssh://\(userInfo)@\(addr)?" + q([("private_key", key), ("host_key", s("host_key"))]) + frag
        case "sstp", "l2tp", "pptp":
            let extra = q([("tunnel_secret", v["tunnel_secret"])])
            return "\(id)://\(LinkBuilder.enc(s("user"))):\(LinkBuilder.enc(s("password")))@\(addr)" + (extra.isEmpty ? "" : "?" + extra) + frag
        case "wireguard", "awg":
            if !s("conf").isEmpty { return s("conf") }
            var c = "[Interface]\nPrivateKey = \(s("privatekey"))\nAddress = \(s("ifaddress"))\n"
            if !s("dns").isEmpty { c += "DNS = \(s("dns"))\n" }
            if id == "awg" {
                for line in s("awgparams").split(whereSeparator: \.isNewline) where line.contains("=") {
                    c += line.trimmingCharacters(in: .whitespaces) + "\n"
                }
            }
            c += "\n[Peer]\nPublicKey = \(s("publickey"))\n"
            if !s("presharedkey").isEmpty { c += "PresharedKey = \(s("presharedkey"))\n" }
            c += "AllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = \(s("endpoint"))\nPersistentKeepalive = 25\n"
            return c
        case "openflux":
            let t = s("transport")
            return "openflux://\(t)?" + q([("url", t == "oneme" ? nil : s("url")), ("maxToken", t == "oneme" ? s("maxToken") : nil),
                ("maxUid", t == "oneme" ? s("maxUid") : nil), ("key", s("key"))]) + frag
        case "olcrtc":
            return "olcrtc://\(s("provider"))?\(s("transport"))@\(s("room"))#\(s("key"))" + (n.isEmpty ? "" : "$" + n)
        case "byedpi":
            let strat = s("strategy").replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces)
            return "byedpi://?s=\(LinkBuilder.enc(strat))" + (n.isEmpty ? "#" + LinkBuilder.enc(ML("ios_dpi_default_name")) : frag)
        case "trusttunnel":
            return "trusttunnel://\(LinkBuilder.enc(s("username"))):\(LinkBuilder.enc(s("password")))@\(addr)?" + q([
                ("sni", s("sni")), ("hostname", s("sni")), ("upstream", s("upstream")),
                ("tls_profile", s("tls_profile")), ("insecure", ins),
            ]) + frag
        case "slipstream":
            // SlipstreamLink.build проверяет домен и резолверы; значения по умолчанию в ссылку не попадают
            let more = s("more").split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            var extra: [String: Any] = [:]
            if !more.isEmpty { extra["resolvers"] = more }
            if s("cc") != SlipstreamLink.defaultCc { extra["cc"] = s("cc") }
            if let ka = Int(s("ka")), ka != SlipstreamLink.defaultKaMs { extra["ka"] = ka }
            return SlipstreamLink.build(ServerProfile(
                name: n.isEmpty ? "Slipstream \(s("domain"))" : n, protocolId: id, address: s("address"),
                port: Int(s("port")) ?? SlipstreamLink.defaultPort, uuidOrPassword: s("domain"), transport: SlipstreamLink.transport,
                extra: LinkParser.json(extra)))
        default:
            return nil
        }
    }
}
