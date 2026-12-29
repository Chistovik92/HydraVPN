import Foundation
import XCTest
@testable import HydraKit

/// Slipstream (0.8.7): те же векторы, что `SlipstreamLinkTest` в Kotlin (shared/src/commonTest) —
/// `SlipstreamLink` на iOS и на Android/ПК обязан давать одинаковый профиль по одной ссылке.
final class SlipstreamLinkTests: XCTestCase {
    private func parse(_ link: String) throws -> ServerProfile {
        try XCTUnwrap(SlipstreamLink.parse(link), "ссылка должна разбираться: \(link)")
    }

    func testMinimalLinkHasDefaults() throws {
        let p = try parse("  slipstream://tunnel.example.com@192.0.2.53  ")
        XCTAssertEqual(p.name, "Slipstream tunnel.example.com")
        XCTAssertEqual(p.protocolId, "slipstream")
        XCTAssertEqual(p.serverProtocol, .slipstream)
        // С библиотекой клиента протокол подключается (мост tun → socks), без неё — скрыт, а не «сломан».
        XCTAssertEqual(p.serverProtocol?.supportedOnIOS, SlipstreamRuntime.available)
        XCTAssertEqual(p.serverProtocol?.engine, SlipstreamRuntime.available ? .socksBridge : .notYetOnIOS)
        XCTAssertEqual(p.address, "192.0.2.53")
        XCTAssertEqual(p.port, 53)
        XCTAssertEqual(p.uuidOrPassword, "tunnel.example.com")
        XCTAssertEqual(p.transport, "slipstream")
        XCTAssertTrue(p.extraObject.isEmpty)
        XCTAssertEqual(SlipstreamLink.resolvers(p).map { "\($0.host):\($0.port)" }, ["192.0.2.53:53"])
        XCTAssertEqual(SlipstreamLink.congestion(p), "dcubic")
        XCTAssertEqual(SlipstreamLink.keepAliveMs(p), 400)
        XCTAssertNil(SlipstreamLink.socksPort(p))
        XCTAssertEqual(SlipstreamLink.build(p), "slipstream://tunnel.example.com@192.0.2.53#Slipstream%20tunnel.example.com")
        XCTAssertEqual(SlipstreamLink.parse(SlipstreamLink.build(p)!), p)
    }

    func testFullLink() throws {
        let p = try parse("SLIPSTREAM://Tunnel.Example.Com.@1.1.1.1:5353?ka=0&r=[2001:db8::1]:53&cc=bbr&r=8.8.8.8:53&socks=1080#My%20Node")
        XCTAssertEqual(p.name, "My Node")
        XCTAssertEqual(p.uuidOrPassword, "tunnel.example.com")
        XCTAssertEqual(p.address, "1.1.1.1")
        XCTAssertEqual(p.port, 5353)
        XCTAssertEqual(p.extraObject["resolvers"] as? [String], ["[2001:db8::1]:53", "8.8.8.8:53"])
        XCTAssertEqual(p.extraObject["cc"] as? String, "bbr")
        XCTAssertEqual((p.extraObject["ka"] as? NSNumber)?.intValue, 0)
        XCTAssertEqual((p.extraObject["socks"] as? NSNumber)?.intValue, 1080)
        XCTAssertEqual(SlipstreamLink.build(p),
                       "slipstream://tunnel.example.com@1.1.1.1:5353?r=%5B2001%3Adb8%3A%3A1%5D%3A53&r=8.8.8.8%3A53&cc=bbr&ka=0&socks=1080#My%20Node")
        XCTAssertEqual(SlipstreamLink.parse(SlipstreamLink.build(p)!), p)
    }

    func testFirstValueWinsForSingleParameters() throws {
        let p = try parse("slipstream://tunnel.example.com@1.1.1.1?ka=1000&ka=2000&cc=dcubic&cc=bbr")
        XCTAssertEqual((p.extraObject["ka"] as? NSNumber)?.intValue, 1000)
        XCTAssertNil(p.extraObject["cc"])
    }

    func testBrokenLinksAreRejected() {
        let bad = [
            "", "slipstream://", "slipstream://tunnel.example.com@", "slipstream://tunnel.example.com@:53",
            "slipstream://nodot@1.1.1.1", "slipstream://a@1.1.1.1",
            "slipstream://tunnel.example.com@1.1.1.1?cc=reno", "slipstream://tunnel.example.com@1.1.1.1?ka=50",
            "slipstream://tunnel.example.com@1.1.1.1?ka=abc", "slipstream://tunnel.example.com@1.1.1.1?socks=0",
            "slipstream://tunnel.example.com@1.1.1.1?r=bad%2Fhost", "slipstream://tunnel.example.com@1.1.1.1:53?r=1.1.1.1",
            "slipstream://tunnel.example.com@1.1.1.1?r=[2001:db8::1]x:53",
        ]
        for l in bad { XCTAssertNil(SlipstreamLink.parse(l), "ссылка должна быть отброшена: \(l)") }
        XCTAssertNil(SlipstreamLink.parse("wdtt://1.1.1.1:1:2:3:pass"))
    }

    func testDispatchedByLinkParserAndBuilder() throws {
        // 0.8.7: ссылка идёт общим разбором (подписки, буфер, ручной ввод) и возвращается общим сборщиком ссылок.
        let p = try XCTUnwrap(LinkParser.parseLine("slipstream://tunnel.example.com@1.1.1.1:5353?cc=bbr#Node"))
        XCTAssertEqual(p.serverProtocol, .slipstream)
        XCTAssertEqual(p.port, 5353)
        XCTAssertEqual(LinkBuilder.link(p), "slipstream://tunnel.example.com@1.1.1.1:5353?cc=bbr#Node")
        let sub = LinkParser.parseSubscription("vless://uuid@example.com:443?security=tls#x\nslipstream://tunnel.example.com@1.1.1.1#s\n")
        XCTAssertEqual(sub.count, 2)
        XCTAssertEqual(sub.last?.serverProtocol, .slipstream)
    }

    func testResolverForms() {
        func form(_ r: (host: String, port: Int?)?) -> String? { r.map { "\($0.host)|\($0.port.map(String.init) ?? "-")" } }
        XCTAssertEqual(form(SlipstreamLink.splitResolver(" 8.8.8.8 ")), "8.8.8.8|-")
        XCTAssertEqual(form(SlipstreamLink.splitResolver("8.8.8.8:5353")), "8.8.8.8|5353")
        XCTAssertEqual(form(SlipstreamLink.splitResolver("[2001:db8::1]:53")), "2001:db8::1|53")
        XCTAssertEqual(form(SlipstreamLink.splitResolver("2001:db8::1")), "2001:db8::1|-")
        for s in ["", "8.8.8.8:0", "8.8.8.8:abc", "[::1]x:53", "[::1"] {
            XCTAssertNil(SlipstreamLink.splitResolver(s), s)
        }
        XCTAssertEqual(SlipstreamLink.resolverArg(host: "2001:db8::1", port: 53), "[2001:db8::1]:53")
        XCTAssertEqual(SlipstreamLink.resolverArg(host: "[1.1.1.1]", port: 0), "1.1.1.1:53")
    }

    func testBuildRejectsIncompleteProfiles() throws {
        let base = try parse("slipstream://tunnel.example.com@1.1.1.1")
        XCTAssertNil(SlipstreamLink.build(editing(base) { $0.uuidOrPassword = "" }))
        XCTAssertNil(SlipstreamLink.build(editing(base) { $0.address = "" }))
        XCTAssertNil(SlipstreamLink.build(editing(base) { $0.extra = #"{"resolvers":["1.1.1.1:53"]}"# }))
        XCTAssertNil(SlipstreamLink.build(editing(base) { $0.extra = #"{"resolvers":["bad host"]}"# }))
        XCTAssertEqual(SlipstreamLink.build(editing(base) { $0.address = "2001:db8::1" }), "slipstream://tunnel.example.com@[2001:db8::1]#Slipstream%20tunnel.example.com")
    }

    func testUnicodeNameSurvivesRoundTrip() throws {
        let base = try parse("slipstream://tunnel.example.com@1.1.1.1")
        let p = editing(base) { $0.name = "Мой узел" }
        let link = try XCTUnwrap(SlipstreamLink.build(p))
        XCTAssertTrue(link.hasSuffix("#%D0%9C%D0%BE%D0%B9%20%D1%83%D0%B7%D0%B5%D0%BB"), link)
        XCTAssertEqual(SlipstreamLink.parse(link), p)
    }

    private func editing(_ p: ServerProfile, _ body: (inout ServerProfile) -> Void) -> ServerProfile {
        var copy = p
        body(&copy)
        return copy
    }
}
