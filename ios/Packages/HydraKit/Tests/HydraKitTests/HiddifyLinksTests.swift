import XCTest
@testable import HydraKit

/// 0.8.6: протоколы только форка hiddify-sing-box (порт `HiddifyLinksTest.kt`). Ссылка → профиль → outbound
/// (и обратно в ссылку), `hydra://node1/…` и единый вход `hydra://`. Формы outbound закреплены по `sing-box check`
/// форка (hiddify-8bbc71e) на Android/ПК; здесь те же векторы, чтобы обе платформы собирали одинаковый конфиг.
final class HiddifyLinksTests: XCTestCase {
    private let tunKey = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private let edPub = "O2onvM62pC1io6jQKm8Nc2UyFXcd4kOmOsBIoYtZ2ik"
    private let u1 = "b831381d-6324-4d53-ad4f-8cda48b30811"

    private func p(_ id: String, _ addr: String, _ port: Int, _ key: String, _ extra: String = "{}", tr: String = "tcp", sec: String = "none") -> ServerProfile {
        ServerProfile(name: "n", protocolId: id, address: addr, port: port, uuidOrPassword: key, transport: tr, security: sec, extra: extra)
    }

    private func extra(_ p: ServerProfile) -> [String: Any] { p.extraObject }

    /// Канонический JSON (ключи по алфавиту) — для сравнения по содержимому; в массивах порядок важен.
    private func canon(_ v: Any) -> String {
        if JSONSerialization.isValidJSONObject([v]),
           let d = try? JSONSerialization.data(withJSONObject: v, options: [.sortedKeys]) {
            return String(data: d, encoding: .utf8) ?? "\(v)"
        }
        return "\(v)"
    }
    private func assertJson(_ expected: String, _ actual: Any, file: StaticString = #filePath, line: UInt = #line) {
        let e = (try? JSONSerialization.jsonObject(with: Data(expected.utf8))) ?? []
        XCTAssertEqual(canon(e), canon(actual), file: file, line: line)
    }
    private func num(_ v: Any?) -> Int { (v as? NSNumber)?.intValue ?? -1 }
    private func str(_ o: [String: Any], _ k: String) -> String { (o[k] as? String) ?? ((o[k] as? NSNumber)?.stringValue ?? "") }
    private func isTrue(_ v: Any?) -> Bool { HiddifyLinks.jsonIsBool(v ?? 0) && (v as? Bool ?? false) }

    // ------------------------------------------------------------ разбор ссылок Hiddify

    func testMieruRepeatedParams() throws {
        let m = try XCTUnwrap(LinkParser.parseLine("mierus://baozi:manlianpenfen@1.2.3.4:6666?protocol=TCP&protocol=UDP&port=9998-9999&multiplexing=MULTIPLEXING_HIGH&handshake-mode=HANDSHAKE_NO_WAIT#m"))
        XCTAssertEqual(m.serverProtocol, .mieru)
        XCTAssertEqual(str(extra(m), "username"), "baozi")
        XCTAssertEqual(m.uuidOrPassword, "manlianpenfen")
        XCTAssertEqual(m.port, 6666)
        // URL-порт — первая привязка (protocol= на один больше, чем port=)
        assertJson("[{\"protocol\":\"TCP\",\"port\":6666},{\"protocol\":\"UDP\",\"portRange\":\"9998-9999\"}]", try XCTUnwrap(JSONSerialization.jsonObject(with: Data(str(extra(m), "port_bindings").utf8))))
        XCTAssertEqual(str(extra(m), "multiplexing"), "MULTIPLEXING_HIGH")
        XCTAssertEqual(str(extra(m), "handshake_mode"), "HANDSHAKE_NO_WAIT")
        // без логина — тоже профиль
        XCTAssertEqual(try XCTUnwrap(LinkParser.parseLine("mieru://203.0.113.10:443")).uuidOrPassword, "")
    }

    func testGooserelayLink() throws {
        let g = try XCTUnwrap(LinkParser.parseLine("gooserelay://\(tunKey)@142.250.0.1:443?script=https://script.google.com/macros/s/id1/exec,id2&sni=a.com,b.com#g"))
        XCTAssertEqual(g.serverProtocol, .gooserelay)
        XCTAssertEqual(g.uuidOrPassword, tunKey)
        XCTAssertEqual(str(extra(g), "scripts"), "id1,id2")
        XCTAssertEqual(str(extra(g), "sni"), "a.com,b.com")
        // без ключа — nil, хост может отсутствовать (берётся по умолчанию)
        XCTAssertNil(LinkParser.parseLine("gooserelay://142.250.0.1:443?script=id1"))
        XCTAssertEqual(try XCTUnwrap(LinkParser.parseLine("gooserelay://\(tunKey)@?script=id1")).address, "")
        // фронт параметром google_host=
        let f = try XCTUnwrap(LinkParser.parseLine("gooserelay://\(tunKey)@?script=id1&google_host=142.250.0.9:8443"))
        XCTAssertEqual(f.address, "142.250.0.9")
        XCTAssertEqual(f.port, 8443)
    }

    func testPsiphonAndWarpAutoAddress() throws {
        let ps = try XCTUnwrap(LinkParser.parseLine("psiphon://auto?region=jp&remote_server_list_url=https://e/l&remote_server_list_signature_public_key=kk&scan_cidrs=1.1.1.0/24&scan_max_rtt=500ms&sni=x#p"))
        XCTAssertEqual(ps.serverProtocol, .psiphon)
        XCTAssertEqual(ps.address, "")
        XCTAssertEqual(ps.uuidOrPassword, "")
        let e = extra(ps)
        XCTAssertEqual(str(e, "egress_region"), "jp")
        XCTAssertEqual(str(e, "remote_server_list_url"), "https://e/l")
        XCTAssertEqual(str(e, "remote_server_list_signature_public_key"), "kk")
        XCTAssertEqual(str(e, "scanner_cidrs"), "1.1.1.0/24")
        XCTAssertEqual(str(e, "scanner_max_rtt"), "500ms")
        // чужой параметр в профиль не попадает
        XCTAssertNil(e["sni"])

        let w = try XCTUnwrap(LinkParser.parseLine("warp://reg-id@auto?mode=masque&mtu=1280&scan_ports=2408,500&scan_timeout=3#w"))
        XCTAssertEqual(w.serverProtocol, .warp)
        XCTAssertEqual(w.address, "")
        XCTAssertEqual(w.uuidOrPassword, "reg-id")
        XCTAssertEqual(str(extra(w), "mode"), "masque")
        XCTAssertEqual(str(extra(w), "scanner_timeout"), "3")
        XCTAssertEqual(str(extra(w), "scanner_ports"), "2408,500")
        XCTAssertNil(HiddifyLinks.parse("warp://auto?mode=wg"))
    }

    func testDnsTunnels() throws {
        let soar = try XCTUnwrap(LinkParser.parseLine("soar://t.example.com?pk=\(edPub)&resolvers=1.1.1.1,8.8.8.8&tcp=on#s"))
        XCTAssertEqual(soar.serverProtocol, .soar)
        XCTAssertEqual(soar.uuidOrPassword, edPub)
        XCTAssertEqual(str(extra(soar), "resolvers"), "1.1.1.1,8.8.8.8")
        XCTAssertEqual(str(extra(soar), "tcp"), "on")
        XCTAssertNil(HiddifyLinks.parse("soar://t.example.com"))

        let dnstt = try XCTUnwrap(LinkParser.parseLine("dnstt://t.example.com?pubkey=0000&resolver=1.1.1.1&recordType=TXT#d"))
        XCTAssertEqual(dnstt.serverProtocol, .dnstt)
        XCTAssertEqual(str(extra(dnstt), "record_type"), "TXT")
        XCTAssertNil(HiddifyLinks.parse("dnstt://t.example.com"))

        let md = try XCTUnwrap(LinkParser.parseLine("masterdns://t.example.com?key=k&resolvers=1.1.1.1&encryption=aes#m"))
        XCTAssertEqual(md.serverProtocol, .masterdns)
        XCTAssertEqual(md.uuidOrPassword, "k")
        XCTAssertNil(HiddifyLinks.parse("masterdns://t.example.com?resolvers=1.1.1.1"))
    }

    func testMasqueLink() throws {
        let m = try XCTUnwrap(LinkParser.parseLine("masque://162.159.198.2:443?privateKey=PK&publicKey=PUB&ip=172.16.0.2/32&mtu=1280&sni=example.com&h2=1&insecure=1#m"))
        XCTAssertEqual(m.serverProtocol, .masque)
        XCTAssertEqual(m.uuidOrPassword, "PK")
        XCTAssertEqual(m.address, "162.159.198.2")
        XCTAssertEqual(m.port, 443)
        let e = extra(m)
        XCTAssertEqual(str(e, "endpoint_public_key"), "PUB")
        XCTAssertEqual(str(e, "ipv4"), "172.16.0.2")
        XCTAssertTrue(isTrue(e["use_http2"]))
        XCTAssertTrue(isTrue(e["insecure"]))
        XCTAssertEqual(str(e, "mtu"), "1280")
        // ключ в userinfo, endpoint параметром
        let d = try XCTUnwrap(LinkParser.parseLine("masque://PK@?endpoint=162.159.198.60:443"))
        XCTAssertEqual(d.uuidOrPassword, "PK")
        XCTAssertEqual(d.address, "162.159.198.60")
        // ключ в userinfo, endpoint — хост ссылки вместе с портом
        let k = try XCTUnwrap(LinkParser.parseLine("masque://PK@162.159.198.2:8095?address=172.16.0.2/32&transport=h3"))
        XCTAssertEqual(k.uuidOrPassword, "PK")
        XCTAssertEqual(k.address, "162.159.198.2")
        XCTAssertEqual(k.port, 8095)
        XCTAssertEqual(str(extra(k), "ipv4"), "172.16.0.2")
    }

    // ------------------------------------------------------------ outbound (формы проверены ядром)

    func testOutboundShapes() throws {
        let mieru = try XCTUnwrap(HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p", #"{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low"}"#)))
        XCTAssertEqual(str(mieru, "server"), "example.com")
        // несколько привязок — server_port опускается (иначе ядро: «Transport of Server Port is not defined»)
        XCTAssertNil(mieru["server_port"])
        assertJson("[{\"port\":2000,\"protocol\":\"tcp\"},{\"portRange\":\"3000-3001\",\"protocol\":\"udp\"}]", try XCTUnwrap(mieru["portBindings"]))
        XCTAssertEqual(str(mieru, "multiplexing"), "low")
        let mieru1 = try XCTUnwrap(HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p", #"{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"}]}"#)))
        XCTAssertEqual(num(mieru1["server_port"]), 2000)
        XCTAssertNil(HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p")))

        let gr = try XCTUnwrap(HiddifyLinks.outbound(p("gooserelay", "", 0, tunKey, #"{"scripts":["id1","id2"],"sni":"a.com"}"#)))
        XCTAssertEqual(str(gr, "tunnel_key"), tunKey)
        assertJson("[\"id1\",\"id2\"]", try XCTUnwrap(gr["script_keys"]))
        XCTAssertNil(HiddifyLinks.outbound(p("gooserelay", "", 0, "", #"{"scripts":["id1"]}"#)))

        let ps = try XCTUnwrap(HiddifyLinks.outbound(p("psiphon", "", 0, "", #"{"egress_region":"jp","scanner_cidrs":"1.1.1.0/24","scanner_count":5,"scanner_max_rtt":"500ms","scanner_timeout":"3"}"#)))
        XCTAssertEqual(str(ps, "egress_region"), "jp")
        let sc = try XCTUnwrap(ps["scanner"] as? [String: Any])
        assertJson("[\"1.1.1.0/24\"]", try XCTUnwrap(sc["cidrs"]))
        XCTAssertEqual(num(sc["count"]), 5)
        XCTAssertEqual(str(sc, "max_rtt"), "500ms")
        XCTAssertEqual(str(sc, "timeout"), "3s")
        // выключенный сканер — блока нет
        XCTAssertNil(try XCTUnwrap(HiddifyLinks.outbound(p("psiphon", "", 0, "", #"{"scanner_enabled":false,"scanner_cidrs":"1.1.1.0/24"}"#)))["scanner"])

        for (id, key, x) in [
            ("soar", edPub, #"{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}"#),
            ("dnstt", "0000", #"{"resolvers":"1.1.1.1","record_type":"TXT","mtu":"1200"}"#),
            ("masterdns", "k", #"{"resolvers":"1.1.1.1","encryption":"aes","mode":"tcp"}"#),
        ] {
            let o = try XCTUnwrap(HiddifyLinks.outbound(p(id, "t.example.com", 0, key, x)), id)
            XCTAssertEqual(str(o, "type"), id)
            XCTAssertEqual(((o["resolvers"] as? [Any]) ?? []).count > 0, true, "resolvers не пустой")
            if id == "dnstt" { XCTAssertEqual(str(o, "record-type"), "TXT"); XCTAssertEqual(num(o["mtu"]), 1200) }
            if id == "soar" { XCTAssertEqual(str(o, "tcp"), "on") }
        }

        let mq = try XCTUnwrap(HiddifyLinks.outbound(p("masque", "162.159.197.1", 443, "PK", #"{"endpoint_public_key":"PUB","sni":"example.com","use_http2":true,"mtu":"1280","insecure":true,"vhttp":"h3"}"#)))
        assertJson(#"{"private_key":"PK","endpoint_v4":"162.159.197.1:443","ipv4":"172.16.0.2","endpoint_public_key":"PUB"}"#, try XCTUnwrap(mq["device"]))
        let mqMin = try XCTUnwrap(HiddifyLinks.outbound(p("masque", "162.159.197.1", 443, "PK")))
        XCTAssertNil(mqMin["use_http2"])
        XCTAssertNil(mqMin["tls"])

        let su = try XCTUnwrap(HiddifyLinks.outbound(p("sudoku", "127.0.0.1", 2000, "k", #"{"aead_method":"aes-128-gcm","padding_max":100,"http_mask":true,"http_mask_host":"a.com"}"#)))
        XCTAssertEqual(str(su, "aead_method"), "aes-128-gcm")
        XCTAssertEqual(num(su["padding_max"]), 100)
        XCTAssertEqual(str(try XCTUnwrap(su["http_mask"] as? [String: Any]), "host"), "a.com")
        XCTAssertNil(HiddifyLinks.outbound(p("sudoku", "127.0.0.1", 2000, "")))

        XCTAssertEqual(str(try XCTUnwrap(HiddifyLinks.outbound(p("call", "vk", 0, "", #"{"join_link":"https://vk.me/join/abc"}"#))), "platform"), "vk")
        XCTAssertNil(HiddifyLinks.outbound(p("call", "nope", 0, "", #"{"join_link":"x"}"#)))
    }

    func testWarpEndpoint() throws {
        let e = try XCTUnwrap(HiddifyLinks.outbound(p("warp", "", 0, "reg-id", #"{"mode":"wg","mtu":"1280","license":"l","scanner_ports":"2408,500","scanner_noise_presets":"dns-google","scanner_max_rtt":"1","scanner_count":10}"#)))
        XCTAssertEqual(str(e, "type"), "warp")
        XCTAssertEqual(str(e, "mode"), "wg")
        XCTAssertEqual(str(e, "unique_identifier"), "reg-id")
        XCTAssertEqual(num(e["mtu"]), 1280)
        XCTAssertEqual(str(try XCTUnwrap(e["profile"] as? [String: Any]), "license"), "l")
        XCTAssertNil(e["server"], "адрес auto — сканер сам ищет endpoint")
        let sc = try XCTUnwrap(e["scanner"] as? [String: Any])
        assertJson("[2408,500]", try XCTUnwrap(sc["ports"]))
        XCTAssertEqual(str(sc, "max_rtt"), "1s")
        // адрес и порт заданы — попадают в endpoint
        let e2 = try XCTUnwrap(HiddifyLinks.outbound(p("warp", "162.159.192.1", 2408, "reg-id", #"{"mode":"awg"}"#)))
        XCTAssertEqual(str(e2, "server"), "162.159.192.1")
        XCTAssertEqual(num(e2["server_port"]), 2408)
        XCTAssertNil(HiddifyLinks.outbound(p("warp", "", 0, "")))
    }

    func testShadowtlsCompanion() throws {
        let s = p("shadowtls", "127.0.0.1", 443, "pw", #"{"version":3,"ss_password":"sp","method":"chacha20-ietf-poly1305"}"#, sec: "tls")
        let cfg = try SingBoxConfigBuilder.build(s, .init())
        let outs = try XCTUnwrap((cfg["outbounds"] as? [[String: Any]]) ?? (cfg["outbounds"] as? [Any])?.compactMap { $0 as? [String: Any] })
        let st = try XCTUnwrap(outs.first { str($0, "tag") == "proxy" })
        XCTAssertEqual(str(st, "type"), "shadowtls")
        XCTAssertEqual(str(st, "detour"), "shadowtls-in")
        let ss = try XCTUnwrap(outs.first { str($0, "tag") == "shadowtls-in" })
        XCTAssertEqual(str(ss, "type"), "shadowsocks")
        XCTAssertEqual(str(ss, "password"), "sp")
        XCTAssertEqual(str(ss, "method"), "chacha20-ietf-poly1305")
        XCTAssertNil(SingBoxConfigBuilder.nodeOutbound(s, "x"), "эндпоинты и ShadowTLS узлом цепочки быть не могут")
    }

    func testBondAndTunnel() throws {
        let inner = "vless://\(u1)@127.0.0.1:2000?security=tls&sni=example.com"
        let bond = try XCTUnwrap(HiddifyLinks.outbound(p("bond", "", 0, "", #"{"members":[{"link":"\#(inner)","down":60,"up":60,"count":1},{"link":"\#(inner)","down":40,"up":40}]}"#)))
        XCTAssertEqual(str(bond, "type"), "bond")
        let arr = try XCTUnwrap((bond["outbounds"] as? [Any])?.compactMap { $0 as? [String: Any] })
        XCTAssertEqual(arr.count, 2)
        XCTAssertEqual(num(arr[0]["download_ratio"]), 60)
        XCTAssertEqual(num(arr[1]["upload_ratio"]), 40)
        let first = try XCTUnwrap(arr[0]["outbound"] as? [String: Any])
        XCTAssertEqual(str(first, "type"), "vless")
        XCTAssertNil(first["tag"])
        // сумма долей ≠ 100 — делим поровну
        let even = try XCTUnwrap(HiddifyLinks.outbound(p("bond", "", 0, "", #"{"members":[{"link":"\#(inner)","down":10,"up":10},{"link":"\#(inner)","down":10,"up":10}]}"#)))
        XCTAssertEqual(num(try XCTUnwrap((try XCTUnwrap((even["outbounds"] as? [Any])?.compactMap { $0 as? [String: Any] })[1])["download_ratio"])), 50)
        XCTAssertNil(HiddifyLinks.outbound(p("bond", "", 0, "")))

        let t = try XCTUnwrap(HiddifyLinks.outbound(p("tunnel", "", 0, u1, #"{"key":"b831381d-6324-4d53-ad4f-8cda48b30812","link":"\#(inner)"}"#)))
        XCTAssertEqual(str(t, "type"), "tunnel_client")
        XCTAssertEqual(str(t, "uuid"), u1)
        let to = try XCTUnwrap(t["outbound"] as? [String: Any])
        XCTAssertEqual(str(to, "type"), "vless")
        XCTAssertNil(to["tag"])
        XCTAssertNil(SingBoxConfigBuilder.nodeOutbound(p("tunnel", "", 0, u1), "x"))
    }

    // ------------------------------------------------------------ сборка ссылок (закреплённые строки)

    func testLinkVectors() {
        XCTAssertEqual("mierus://u:p@example.com:2000?protocol=tcp&port=2000&protocol=udp&port=3000-3001&multiplexing=low&handshake-mode=default#n",
                       LinkBuilder.link(p("mieru", "example.com", 2000, "p", #"{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low","handshake_mode":"default"}"#)))
        XCTAssertEqual("gooserelay://\(tunKey)@?script=id1&sni=a.com#n",
                       LinkBuilder.link(p("gooserelay", "", 0, tunKey, #"{"scripts":["id1"],"sni":"a.com"}"#)))
        XCTAssertEqual("gooserelay://\(tunKey)@142.250.0.1:443?script=id1%2Cid2#n",
                       LinkBuilder.link(p("gooserelay", "142.250.0.1", 443, tunKey, #"{"scripts":"id1,id2"}"#)))
        XCTAssertEqual("psiphon://auto?region=jp&scancidrs=1.1.1.1%2F32&maxrtt=500ms#n",
                       LinkBuilder.link(p("psiphon", "", 0, "", #"{"egress_region":"jp","scanner_cidrs":"1.1.1.1/32","scanner_max_rtt":"500ms","scanner_enabled":true}"#)))
        XCTAssertEqual("soar://t.example.com?pk=\(edPub)&resolvers=1.1.1.1%2C8.8.8.8&tcp=on#n",
                       LinkBuilder.link(p("soar", "t.example.com", 0, edPub, #"{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}"#)))
        XCTAssertEqual("warp://reg-id@auto?mode=wg&mtu=1280&license=l#n",
                       LinkBuilder.link(p("warp", "", 0, "reg-id", #"{"mode":"wg","mtu":"1280","license":"l"}"#)))
        XCTAssertEqual("warp://reg-id@engage.cloudflareclient.com:2408?mode=awg#n",
                       LinkBuilder.link(p("warp", "engage.cloudflareclient.com", 2408, "reg-id", #"{"mode":"awg"}"#)))
        XCTAssertEqual("masque://162.159.197.1:443?privateKey=PK&publickey=PUB&ip=172.16.0.2%2F32&sni=example.com&h2=1#n",
                       LinkBuilder.link(p("masque", "162.159.197.1", 443, "PK", #"{"endpoint_public_key":"PUB","ipv4":"172.16.0.2/32","sni":"example.com","use_http2":true}"#)))
        XCTAssertEqual("dnstt://t.example.com?pubkey=0000&resolver=1.1.1.1&recordtype=TXT#n",
                       LinkBuilder.link(p("dnstt", "t.example.com", 0, "0000", #"{"resolvers":"1.1.1.1","record_type":"TXT"}"#)))
        XCTAssertEqual("masterdns://t.example.com?key=k&resolvers=1.1.1.1#n",
                       LinkBuilder.link(p("masterdns", "t.example.com", 0, "k", #"{"resolvers":"1.1.1.1"}"#)))
    }

    func testRoundTripKeepsOutbound() throws {
        let inner = "vless://\(u1)@127.0.0.1:2000?security=tls&sni=example.com"
        let profiles = [
            p("mieru", "example.com", 2000, "p", #"{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low"}"#),
            p("gooserelay", "142.250.0.1", 443, tunKey, #"{"scripts":"id1,id2","sni":"a.com"}"#),
            p("gooserelay", "", 0, tunKey, #"{"scripts":"id1"}"#),
            p("psiphon", "", 0, "", #"{"egress_region":"jp","scanner_cidrs":"1.1.1.1/32","scanner_max_rtt":"500ms"}"#),
            p("soar", "t.example.com", 0, edPub, #"{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}"#),
            p("dnstt", "t.example.com", 0, "0000", #"{"resolvers":"1.1.1.1"}"#),
            p("masterdns", "t.example.com", 0, "k", #"{"resolvers":"1.1.1.1"}"#),
            p("masque", "162.159.197.1", 443, "PK", #"{"endpoint_public_key":"PUB","ipv4":"172.16.0.2/32","sni":"example.com","use_http2":true}"#),
            p("warp", "", 0, "reg-id", #"{"mode":"wg","mtu":"1280","license":"l","scanner_ports":"2408,500"}"#),
            p("warp", "engage.cloudflareclient.com", 2408, "reg-id", #"{"mode":"awg"}"#),
            p("sudoku", "127.0.0.1", 2000, "k", #"{"aead_method":"aes-128-gcm","http_mask":true,"http_mask_host":"a.com"}"#),
            p("bond", "", 0, "", #"{"members":[{"link":"\#(inner)","down":100,"up":100}]}"#),
            p("call", "telemost", 0, "", #"{"join_link":"https://example.com/j"}"#),
            p("tunnel", "", 0, u1, #"{"key":"b831381d-6324-4d53-ad4f-8cda48b30812","link":"\#(inner)"}"#),
            p("shadowtls", "127.0.0.1", 443, "pw", #"{"version":3,"ss_password":"sp"}"#, sec: "tls"),
        ]
        for x in profiles {
            let link = try XCTUnwrap(LinkBuilder.link(x))
            let y = try XCTUnwrap(LinkParser.parseLine(link), "не разбирается обратно: \(link)")
            XCTAssertEqual(outbound(x), outbound(y), "не разбирается обратно: \(link)")
        }
        // без общепринятой ссылки — формат Hydra
        XCTAssertTrue(try XCTUnwrap(LinkBuilder.link(profiles.last!)).hasPrefix("hydra://node1/"))
    }

    private func outbound(_ p: ServerProfile?) -> String? {
        guard let p, let proto = p.serverProtocol else { return nil }
        if proto == .warp || proto == .tunnel { return HiddifyLinks.outbound(p).map(canon) }
        return SingBoxConfigBuilder.nodeOutbound(p, "proxy").map(canon)
    }

    // ------------------------------------------------------------ hydra://: единый вход

    func testHydraDispatch() throws {
        let sudoku = "hydra://node1/eyJ2IjoxLCJwIjoic3Vkb2t1IiwibiI6Im4iLCJhIjoiMTI3LjAuMC4xIiwibyI6MjAwMCwiayI6ImsiLCJmIjoiIiwicyI6IiIsInQiOiJ0Y3AiLCJyIjoiIiwiZSI6Im5vbmUiLCJsIjoiIiwiaSI6ImNocm9tZSIsIngiOnsiYWVhZF9tZXRob2QiOiJhZXMtMTI4LWdjbSIsImh0dHBfbWFzayI6dHJ1ZSwiaHR0cF9tYXNrX2hvc3QiOiJhLmNvbSJ9fQ=="
        guard case .server(let sp)? = HydraLink.decode(sudoku) else { return XCTFail("не HydraLink.server") }
        XCTAssertEqual(sp.protocolId, "sudoku")
        XCTAssertEqual(sp.uuidOrPassword, "k")
        XCTAssertEqual(str(extra(sp), "http_mask_host"), "a.com")
        XCTAssertEqual(HydraNodeLink.build(sp), sudoku)
        XCTAssertEqual(LinkBuilder.link(sp), sudoku)
        XCTAssertEqual(LinkParser.parseLine(sudoku).flatMap { HydraNodeLink.build($0) }, sudoku)

        let call = "hydra://node1/eyJ2IjoxLCJwIjoiY2FsbCIsIm4iOiJuIiwiYSI6InRlbGVtb3N0IiwibyI6MCwiayI6IiIsImYiOiIiLCJzIjoiIiwidCI6InRjcCIsInIiOiIiLCJlIjoibm9uZSIsImwiOiIiLCJpIjoiY2hyb21lIiwieCI6eyJqb2luX2xpbmsiOiJodHRwczovL2V4YW1wbGUuY29tL2oifX0="
        guard case .server(let cp)? = HydraLink.decode(call) else { return XCTFail("не HydraLink.server") }
        XCTAssertEqual(cp.address, "telemost")
        XCTAssertEqual(LinkParser.parseLine(call).flatMap { HydraNodeLink.build($0) }, call)

        // подписка — тот же вход (crypt1 — CryptoKit, на Linux/Windows кодек недоступен)
        #if canImport(CryptoKit)
        if case .subscription? = HydraLink.decode("hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI") {} else {
            XCTFail("crypt1 не распознан")
        }
        #endif
        XCTAssertNil(HydraLink.decode("hydra://node1/"))
        XCTAssertNil(HydraLink.decode("hydra://unknown/abc"))
        XCTAssertNil(HydraLink.decode("vless://u@h:443"))
        XCTAssertNil(HydraLink.decode("hydra://node1/" + String(repeating: "A", count: 9)), "не JSON")  // не JSON
    }

    func testTransportParamsOfFork() throws {
        let x = try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?security=tls&sni=example.com&type=xhttp&mode=packet-up&path=%2Fxh&extra=%7B%22xPaddingBytes%22%3A%22100-1000%22%2C%22noGRPCHeader%22%3Atrue%7D#x"))
        let t = try XCTUnwrap(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(x, "proxy"))["transport"] as? [String: Any])
        XCTAssertEqual(str(t, "type"), "xhttp")
        XCTAssertEqual(str(t, "mode"), "packet-up")
        XCTAssertEqual(str(t, "path"), "/xh")
        XCTAssertEqual(str(t, "x_padding_bytes"), "100-1000")
        XCTAssertTrue(isTrue(t["no_grpc_header"]))

        let kcp = try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:2000?type=kcp&mtu=1350&tti=20&uplinkCapacity=5&downlink_capacity=20#x"))
        assertJson(#"{"type":"kcp","mtu":1350,"tti":20,"uplink_capacity":5,"downlink_capacity":20}"#, try XCTUnwrap(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(kcp, "proxy"))["transport"]))

        let enc = try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?security=tls&encryption=mlkem768x25519plus.native.1rtt.\(edPub)#x"))
        XCTAssertEqual(str(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(enc, "proxy")), "encryption"), "mlkem768x25519plus.native.1rtt.\(edPub)")
        // `none` — обычный VLESS
        let none = try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?encryption=none#x"))
        XCTAssertNil(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(none, "proxy"))["encryption"])

        let mux = try XCTUnwrap(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?muxtype=rmux&muxmaxc=4&muxpad=1&muxup=10&muxdown=50#x")), "proxy"))["multiplex"] as? [String: Any])
        XCTAssertEqual(str(mux, "protocol"), "rmux")
        XCTAssertEqual(num(mux["max_connections"]), 4)
        XCTAssertTrue(isTrue(mux["padding"]))
        assertJson(#"{"enabled":true,"up_mbps":10,"down_mbps":50}"#, try XCTUnwrap(mux["brutal"]))

        let fm = try XCTUnwrap(LinkParser.parseLine("trojan://pw@127.0.0.1:443?security=tls&fm=%7B%22tcp%22%3A%5B%7B%22type%22%3A%22fragment%22%7D%5D%7D#x"))
        assertJson(#"{"tcp":[{"type":"fragment"}]}"#, try XCTUnwrap(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(fm, "proxy"))["finalmask"]))

        let xd = try XCTUnwrap(LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?security=tls&type=xdrive&xdrive=%7B%22service%22%3A%22google-drive%22%2C%22remoteFolder%22%3A%22f%22%2C%22address%22%3A%22front.example.com%22%2C%22port%22%3A8443%7D#x"))
        let xt = try XCTUnwrap(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(xd, "proxy"))["transport"] as? [String: Any])
        XCTAssertEqual(str(xt, "type"), "xdrive")
        XCTAssertEqual(str(xt, "fronting_address"), "front.example.com")
        XCTAssertEqual(num(xt["fronting_port"]), 8443)
        XCTAssertEqual(str(xt, "remote_folder"), "f")
    }

    // ------------------------------------------------------------ общие помощники ссылок

    func testSharedHelpers() {
        XCTAssertEqual(URLParts("m://h?protocol=tcp&port=2000&protocol=udp")?.queryPairs.map { "\($0.0)=\($0.1)" }, ["protocol=tcp", "port=2000", "protocol=udp"])
        XCTAssertEqual(LinkBuilder.queryStr([("a", "1"), ("b", "x y"), ("c", "")]), "?a=1&b=x%20y")
        XCTAssertEqual(LinkBuilder.queryStr([]), "")
        XCTAssertEqual(LinkBuilder.host("2001:db8::1"), "[2001:db8::1]")
        // таблицы «схема → протокол» нет — только разбор ссылки
        XCTAssertNil(LinkParser.parseLine("hinvalid://a@203.0.113.10:443"))
        XCTAssertTrue(HiddifyLinks.forkOnly.isSuperset(of: HiddifyLinks.hydraOnly))
        // протоколы из самого sing-box 1.14.7 остаются в Classic
        XCTAssertFalse(HiddifyLinks.forkOnly.contains(.anytls))
    }

    // ------------------------------------------------------------ конфиг целиком: WireGuard — эндпоинт

    func testWireGuardIsEndpoint() throws {
        let wg = ServerProfile(
            name: "wg", protocolId: "wireguard", address: "162.159.192.1", port: 2408,
            extra: #"{"private_key":"6EJY+eXd2RnMxRwwMqyD4t4VNe/rKa8c7ZyirvKtOAE=","peer_public_key":"bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=","local_address":["172.19.0.2"]}"#)
        let cfg = try SingBoxConfigBuilder.build(wg, .init())
        let outs = try XCTUnwrap((cfg["outbounds"] as? [Any])?.compactMap { $0 as? [String: Any] })
        XCTAssertFalse(outs.contains { str($0, "type") == "wireguard" }, "форк отвергает устаревший outbound wireguard")
        let eps = try XCTUnwrap((cfg["endpoints"] as? [Any])?.compactMap { $0 as? [String: Any] })
        let ep = try XCTUnwrap(eps.first)
        XCTAssertEqual(str(ep, "type"), "wireguard")
        XCTAssertEqual(str(ep, "tag"), "proxy")
        XCTAssertEqual(str(ep, "address").isEmpty ? ((ep["address"] as? [String])?.first ?? "") : "", "172.19.0.2/32")
    }
}
