import Foundation
import XCTest
@testable import HydraKit

/// WDTT/qWDTT (0.8.6): те же профиль, ссылки и аргументы клиента, что WdttLink/WdttArgs на Android/ПК.
final class WdttTests: XCTestCase {
    let dk = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="   // 32 нулевых байта, base64url без padding

    func testQueryLinkAndBridge() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(
            "qwdtt://config?name=My%20WDTT&peer=203.0.113.5%3A56000&workers=27&port=9000&pass=p%40ss%20w&dk=\(dk)&raw=56003&direct=56002"))
        XCTAssertEqual(p.serverProtocol, .wdtt)
        XCTAssertEqual(p.serverProtocol?.engine, .socksBridge)
        XCTAssertTrue(p.serverProtocol?.supportedOnIOS == true)
        XCTAssertEqual(p.name, "My WDTT")
        XCTAssertEqual(p.address, "203.0.113.5")
        XCTAssertEqual(p.port, 56000)
        XCTAssertEqual(p.uuidOrPassword, "p@ss w")
        XCTAssertEqual(p.transport, "vkteams")
        XCTAssertEqual((p.extraObject["workers"] as? NSNumber)?.intValue, 27)
        XCTAssertEqual((p.extraObject["listenPort"] as? NSNumber)?.intValue, 9000)
        XCTAssertEqual((p.extraObject["rawPort"] as? NSNumber)?.intValue, 56003)
        XCTAssertEqual((p.extraObject["directPort"] as? NSNumber)?.intValue, 56002)

        var options = SingBoxConfigBuilder.Options()
        options.socksBridgePort = 10812
        let config = try SingBoxConfigBuilder.build(p, options)
        let proxy = try XCTUnwrap((config["outbounds"] as? [[String: Any]])?.first)
        XCTAssertEqual(proxy["type"] as? String, "socks")
        XCTAssertEqual(proxy["server_port"] as? Int, 10812)
    }

    func testBuildIsInverseOfQuery() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(
            "qwdtt://config?name=My%20WDTT&peer=203.0.113.5%3A56000&workers=27&port=9000&pass=p%40ss%20w&dk=\(dk)&raw=56003&direct=56002"))
        let link = try XCTUnwrap(LinkBuilder.link(p))
        // Как в Kotlin: dk и двоеточие в peer кодируются как есть (%3A, %3D).
        XCTAssertEqual(link, "qwdtt://config?name=My%20WDTT&peer=203.0.113.5%3A56000&workers=27&port=9000&pass=p%40ss%20w&dk=\(dk.dropLast())%3D&raw=56003&direct=56002")
        // Порт в peer приоритетнее dtls_port; workers приводится к кратным 9.
        let q = try XCTUnwrap(LinkParser.parseLine("qwdtt:config?peer=vpn.example&dtls_port=56001&workers=20&pass=x"))
        XCTAssertEqual(q.port, 56001)
        XCTAssertEqual(q.name, "WDTT vpn.example")
        XCTAssertEqual((q.extraObject["workers"] as? NSNumber)?.intValue, 18)
    }

    func testLegacyLinkAndIpv6() throws {
        let legacy = try XCTUnwrap(LinkParser.parseLine("wdtt://198.51.100.7:56000:56001:9100:secret:aa:bb"))
        XCTAssertEqual(legacy.protocolId, "wdtt")
        XCTAssertEqual(legacy.address, "198.51.100.7")
        XCTAssertEqual(legacy.port, 56000)
        XCTAssertEqual(legacy.uuidOrPassword, "secret")
        XCTAssertEqual((legacy.extraObject["workers"] as? NSNumber)?.intValue, 9)
        XCTAssertEqual((legacy.extraObject["listenPort"] as? NSNumber)?.intValue, 9100)

        let v6 = try XCTUnwrap(LinkParser.parseLine("qwdtt://config?peer=[2001:db8::1]%3A56000&pass=x"))
        XCTAssertEqual(v6.address, "2001:db8::1")
        XCTAssertEqual(v6.port, 56000)
        XCTAssertEqual(LinkBuilder.link(v6), "qwdtt://config?name=WDTT%202001%3Adb8%3A%3A1&peer=%5B2001%3Adb8%3A%3A1%5D%3A56000&workers=18&port=9000&pass=x")

        let json = try XCTUnwrap(LinkParser.parseLine(#"{"peer":"vpn.example:56000","password":"x","name":"J"}"#))
        XCTAssertEqual(json.name, "J")
        XCTAssertEqual(json.port, 56000)
    }

    func testInvalidLinks() {
        for link in ["wdtt://1.2.3.4:56000:56001", "wdtt://1.2.3.4:56000:56001:9100:", "qwdtt://config?peer=vpn.example",
                     "qwdtt://config?peer=vpn.example&pass=x&workers=abc", "qwdtt://config?peer=vpn.example&pass=x&raw=0",
                     "qwdtt://config?peer=&pass=x", "hello", "{}"] {
            XCTAssertNil(LinkParser.parseLine(link), link)
        }
    }

    func testArgs() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(
            "qwdtt://config?peer=[2001:db8::1]&pass=secret&port=9100&dk=\(dk)&workers=5"))
        XCTAssertEqual(p.port, WdttLink.defaultPort)
        let args = try WdttArgs.build(profile: p, socksPort: 10812, cacheFile: "/tmp/c.json")
        XCTAssertEqual(args, ["-mode", "socks", "-peer", "[2001:db8::1]:56000", "-password", "secret", "-socks", "127.0.0.1:10812",
                              "-n", "9", "-listen", "127.0.0.1:9100", "-diag-key", String(dk.dropLast()), "-teams-cache", "/tmp/c.json"])
        XCTAssertThrowsError(try WdttArgs.build(profile: p, socksPort: 0, cacheFile: nil))
        XCTAssertThrowsError(try WdttArgs.build(profile: ServerProfile(name: "x", protocolId: "wdtt", address: "", port: 56000), socksPort: 10812, cacheFile: nil))
        // dk не из 32 байт — отбрасывается, клиент запускается без него
        let bad = ServerProfile(name: "x", protocolId: "wdtt", address: "vpn.example", port: 56000, uuidOrPassword: "p", extra: #"{"diagKey":"AAAA"}"#)
        XCTAssertNil(WdttArgs.diagKey(bad.extraObject))
        XCTAssertEqual(WdttArgs.normalizeWorkers(1), 9)
        XCTAssertEqual(WdttArgs.normalizeWorkers(1000), 162)
    }
}
