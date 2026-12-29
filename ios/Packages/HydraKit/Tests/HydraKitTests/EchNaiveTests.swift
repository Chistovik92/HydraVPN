import XCTest
@testable import HydraKit

/// 0.8.6: ECH в ссылках TLS-протоколов (`ech=`) и Naive (`naive+https://`, `https://user:pass@host:port/`).
/// Порт `EchNaiveLinksTest.kt` / `EchNaiveConfigTest.kt`: те же векторы на Android/ПК и iOS.
final class EchNaiveTests: XCTestCase {
    private let u1 = "b831381d-6324-4d53-ad4f-8cda48b30811"
    private let pbk = "O2onvM62pC1io6jQKm8Nc2UyFXcd4kOmOsBIoYtZ2ik"

    /// Конфиг ECH: в ссылке `+` заменён на `%2B` (в query `+` означал бы пробел).
    private let echValue = "AEX+DQBBpAAgABCByztlAS6oU4H3H9fT9CjL9mJ3EabJ1Zg3aGV5UqGUGyeQBRBLSI4wAEAAEAAQATE2V4YW1wbGUuY29tAAA="
    private var echParam: String { echValue.replacingOccurrences(of: "+", with: "%2B") }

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
    private func extra(_ p: ServerProfile) -> [String: Any] { p.extraObject }

    /// outbound `proxy` полного конфига sing-box.
    private func outbound(_ link: String) throws -> [String: Any]? {
        try SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine(link)!, "proxy")
    }

    func testEchParsedFromLinks() {
        let v = LinkParser.parseLine("vless://\(u1)@127.0.0.1:443?security=tls&sni=example.com&ech=\(echParam)&echq=cloudflare-ech.com#n")!
        XCTAssertEqual(extra(v)["ech"] as? String, echValue)
        XCTAssertEqual(extra(v)["ech_query"] as? String, "cloudflare-ech.com")
        let t = LinkParser.parseLine("trojan://pw@127.0.0.1:443?ech=\(echParam)&ech_query=api.example.com#n")!
        XCTAssertEqual(extra(t)["ech"] as? String, echValue)
        XCTAssertEqual(extra(t)["ech_query"] as? String, "api.example.com")
        let h = LinkParser.parseLine("hysteria2://pw@127.0.0.1:443?ech=\(echParam)#n")!
        XCTAssertEqual(extra(h)["ech"] as? String, echValue)
        XCTAssertNil(extra(h)["ech_query"])
    }

    func testEchRoundTrip() throws {
        let links = [("vless", "vless://\(u1)@127.0.0.1:443?security=tls&sni=example.com"), ("trojan", "trojan://pw@127.0.0.1:443"),
                     ("hysteria2", "hysteria2://pw@127.0.0.1:443"), ("tuic", "tuic://\(u1):pw@127.0.0.1:443"), ("anytls", "anytls://pw@127.0.0.1:443")]
        for (id, link) in links {
            let sep = link.contains("?") ? "&" : "?"
            let p = LinkParser.parseLine("\(link)\(sep)ech=\(echParam)&ech_query=ech.example.com#n")!
            XCTAssertEqual(p.protocolId, id)
            let out = LinkBuilder.link(p)!
            XCTAssertTrue(out.contains("ech=") && out.contains("ech_query=ech.example.com"), "нет ech в ссылке: \(out)")
            let back = LinkParser.parseLine(out)!
            XCTAssertEqual(extra(back)["ech"] as? String, echValue, id)
            XCTAssertEqual(extra(back)["ech_query"] as? String, "ech.example.com", id)
            assertJson(HiddifyLinks.jsonText(try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(p, "proxy"))), try XCTUnwrap(SingBoxConfigBuilder.nodeOutbound(back, "proxy")))
            // hydra://node1/ несёт extra целиком
            let node = HydraNodeLink.build(p)!
            XCTAssertEqual(extra(HydraNodeLink.parse(node)!)["ech"] as? String, echValue, id)
        }
    }

    func testEchBlockAndReality() throws {
        let tls = try outbound("vless://\(u1)@127.0.0.1:443?security=tls&sni=example.com&ech=\(echParam)&ech_query=ech.example.com")!["tls"]!
        assertJson("{\"enabled\":true,\"config\":[\"\(echValue)\"],\"query_server_name\":\"ech.example.com\"}", (tls as! [String: Any])["ech"]!)
        // без ECH в профиле блока нет; с REALITY — тоже (ядро отвергает)
        XCTAssertNil((try outbound("vless://\(u1)@127.0.0.1:443?security=tls")!["tls"] as! [String: Any])["ech"])
        let reality = try outbound("vless://\(u1)@127.0.0.1:443?security=reality&pbk=\(pbk)&sid=ab&ech=\(echParam)")!["tls"] as! [String: Any]
        XCTAssertNotNil(reality["reality"])
        XCTAssertNil(reality["ech"])
    }

    func testNaiveLinks() throws {
        for link in ["naive+https://user:pass@203.0.113.1:443/#n", "https://user:pass@203.0.113.1:443/#n",
                     "https://user:pass@203.0.113.1:443/?padding=/a/b#n", "naive+https://user:p%40ss@203.0.113.1#n"] {
            let p = LinkParser.parseLine(link)!
            XCTAssertEqual(p.serverProtocol, .naive, link)
            XCTAssertEqual(extra(p)["username"] as? String, "user", link)
            XCTAssertEqual(p.uuidOrPassword, link.contains("%") ? "p@ss" : "pass", link)
            XCTAssertEqual(p.port, 443, link)
        }
        // без логина и пароля `https://` — не ссылка на сервер
        XCTAssertNil(LinkParser.parseLine("https://example.com/"))
        XCTAssertNil(LinkParser.parseLine("https://user@203.0.113.1:443/"))
        let q = LinkParser.parseLine("https://u:p@203.0.113.1:8443/?quic=1&sni=front.example.com&insecure=1#q")!
        XCTAssertEqual(q.port, 8443)
        XCTAssertEqual(q.sni, "front.example.com")
        XCTAssertEqual(extra(q)["quic"] as? Bool, true)
        XCTAssertEqual(extra(q)["insecure"] as? Bool, true)
        XCTAssertEqual(LinkBuilder.link(q), "https://u:p@203.0.113.1:8443/?sni=front.example.com&insecure=1&quic=1#q")
        let back = LinkParser.parseLine(LinkBuilder.link(q)!)!
        assertJson(HiddifyLinks.jsonText(HiddifyLinks.outbound(q)!), HiddifyLinks.outbound(back)!)
        // outbound
        assertJson("{\"type\":\"naive\",\"tag\":\"proxy\",\"server\":\"203.0.113.1\",\"server_port\":443,\"username\":\"user\",\"password\":\"pass\"," +
                   "\"tls\":{\"enabled\":true,\"server_name\":\"front.example.com\",\"insecure\":true},\"quic\":true}",
                   try outbound("https://user:pass@203.0.113.1:443/?quic=1&sni=front.example.com&insecure=1#n")!)
        let plain = ServerProfile(name: "n", protocolId: "naive", address: "203.0.113.1", port: 8443, uuidOrPassword: "p", extra: "{\"username\":\"u\"}")
        assertJson("{\"type\":\"naive\",\"server\":\"203.0.113.1\",\"server_port\":8443,\"username\":\"u\",\"password\":\"p\",\"tls\":{\"enabled\":true,\"server_name\":\"203.0.113.1\"}}",
                   HiddifyLinks.outbound(plain)!)
        XCTAssertNil(HiddifyLinks.outbound(ServerProfile(name: "n", protocolId: "naive", address: "203.0.113.1", port: 443, uuidOrPassword: "", extra: "{\"username\":\"u\"}")))
    }

    /// 0.8.7 (аудит, паритет с `incompleteForkProfileFailsInsteadOfDirect` в Kotlin): outbound `proxy` никогда не
    /// собирается как `direct` — иначе при `final: proxy` весь трафик уходит мимо туннеля при статусе «Подключено».
    func testIncompleteForkProfileFailsInsteadOfDirect() {
        // NAIVE без пароля и MIERU без port_bindings: HiddifyLinks.outbound — nil → сборка конфига обязана отказать
        let naive = ServerProfile(name: "n", protocolId: "naive", address: "203.0.113.1", port: 443, uuidOrPassword: "", extra: "{\"username\":\"u\"}")
        let mieru = ServerProfile(name: "m", protocolId: "mieru", address: "example.com", port: 2000, uuidOrPassword: "p", extra: #"{"username":"u"}"#)
        XCTAssertNil(HiddifyLinks.outbound(mieru))
        for p in [naive, mieru] {
            XCTAssertThrowsError(try SingBoxConfigBuilder.build(p, SingBoxConfigBuilder.Options())) { error in
                // текст — как в Kotlin, чтобы пользователь понял причину
                XCTAssertTrue("\(error)".contains("не хватает данных протокола"), "\(error)")
            }
            // и с включённой блокировкой рекламы — тоже отказ (правила не спасают от `direct`)
            var o = SingBoxConfigBuilder.Options(); o.adBlockDomains = ["example.com"]
            XCTAssertThrowsError(try SingBoxConfigBuilder.build(p, o)) { error in
                XCTAssertTrue("\(error)".contains("не хватает данных протокола"), "\(error)")
            }
        }
        // полный профиль по-прежнему собирается, и `proxy` — настоящий outbound протокола
        let full = try! SingBoxConfigBuilder.build(ServerProfile(name: "n", protocolId: "naive", address: "203.0.113.1", port: 443, uuidOrPassword: "p", extra: "{\"username\":\"u\"}"), SingBoxConfigBuilder.Options())
        let outs = try! XCTUnwrap(full["outbounds"] as? [[String: Any]])
        XCTAssertEqual(outs.first { $0["tag"] as? String == "proxy" }?["type"] as? String, "naive")
    }

    func testNaiveIsForkOnlyAndManualForm() {
        XCTAssertTrue(HiddifyLinks.forkOnly.contains(.naive))
        XCTAssertFalse(HiddifyLinks.hydraOnly.contains(.naive))
        XCTAssertEqual(ServerProtocol.naive.shortCode, "NAI")
        XCTAssertTrue(ManualLink.supported.contains("naive"))
        let link = ManualLink.build("naive", name: "N", values: ["address": "203.0.113.1", "port": "443", "username": "user", "password": "p", "quic": "yes"])!
        let p = LinkParser.parseLine(link)!
        XCTAssertEqual(p.serverProtocol, ServerProtocol.naive)
        XCTAssertEqual(extra(p)["username"] as? String, "user")
        XCTAssertEqual(p.uuidOrPassword, "p")
        XCTAssertEqual(extra(p)["quic"] as? Bool, true)
        // ручная форма VLESS с ECH
        let v = LinkParser.parseLine(ManualLink.build("vless", name: "N", values: ["address": "203.0.113.1", "port": "443", "uuid": u1, "security": "tls", "ech": echValue, "ech_query": "ech.example.com"])!)!
        XCTAssertEqual(extra(v)["ech"] as? String, echValue)
        XCTAssertEqual(extra(v)["ech_query"] as? String, "ech.example.com")
    }
}
