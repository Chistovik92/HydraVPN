import Foundation
import XCTest
@testable import HydraKit

/// Slipstream на iOS (0.8.7): ссылка → аргументы клиента (библиотека в расширении) и конфиг sing-box.
/// Ссылка одна и та же с Android/ПК (`SlipstreamArgs` в Kotlin): профиль → те же резолверы, cc и keep-alive.
final class SlipstreamRuntimeTests: XCTestCase {
    private func profile(_ link: String = "slipstream://tunnel.example.com@1.1.1.1:5353?r=[2001:db8::1]:53&cc=bbr&ka=0#x") throws -> ServerProfile {
        try XCTUnwrap(LinkParser.parseLine(link))
    }

    func testArgsFromLink() throws {
        let a = try SlipstreamRuntime.args(try profile(), listenPort: SlipstreamRuntime.port)
        XCTAssertEqual(a.listenPort, 10813)
        XCTAssertEqual(a.domain, "tunnel.example.com")
        XCTAssertEqual(a.resolvers, ["1.1.1.1:5353", "[2001:db8::1]:53"], "первый резолвер — из адреса и порта, остальные — из r=")
        XCTAssertEqual(a.congestionControl, "bbr")
        XCTAssertEqual(a.keepAliveMs, 0)
        XCTAssertEqual(a.boundInterfaceIndex, 0, "индекс интерфейса задаёт runner, когда узнает его у системы")
    }

    func testDefaultsAndNormalisation() throws {
        let a = try SlipstreamRuntime.args(try profile("slipstream://Tunnel.Example.Com.@8.8.8.8"), listenPort: 10813)
        XCTAssertEqual(a.domain, "tunnel.example.com", "домен — в нижнем регистре, без завершающей точки")
        XCTAssertEqual(a.resolvers, ["8.8.8.8:53"])
        XCTAssertEqual(a.congestionControl, "dcubic")
        XCTAssertEqual(a.keepAliveMs, 400)
    }

    func testPortHandling() throws {
        let p = try profile("slipstream://tunnel.example.com@1.1.1.1")
        // Порт в ссылке — порт резолвера (53 по умолчанию); слушатель клиента всегда на своём, петлевом.
        XCTAssertEqual(SlipstreamRuntime.port, 10813, "тот же порт, что у SlipstreamCore на Android")
        XCTAssertNotEqual(SlipstreamRuntime.port, 10811, "не пересекается с TrustTunnel")
        XCTAssertNotEqual(SlipstreamRuntime.port, 10809, "не пересекается с olcRTC/OpenFlux")
        for bad in [0, -1, 65536] {
            XCTAssertThrowsError(try SlipstreamRuntime.args(p, listenPort: bad), "порт \(bad)")
        }
        XCTAssertNoThrow(try SlipstreamRuntime.args(p, listenPort: 1))
        XCTAssertNoThrow(try SlipstreamRuntime.args(p, listenPort: 65535))
    }

    func testResolverLimitOfTheNativeWrapper() throws {
        // Обёртка ios/SlipstreamNative держит до 16 резолверов: лишние отбрасываются до вызова нативного клиента.
        var p = try profile()
        p.extra = LinkParser.json(["resolvers": (1...16).map { "10.0.\($0 / 250).\($0 % 250 + 1):53" }])
        XCTAssertThrowsError(try SlipstreamRuntime.args(p, listenPort: 10813)) {
            XCTAssertEqual($0 as? SlipstreamRuntime.ArgsError, .tooManyResolvers(17))
        }
        p.extra = LinkParser.json(["resolvers": (1...15).map { "10.0.0.\($0 + 1)" }])
        XCTAssertEqual(try SlipstreamRuntime.args(p, listenPort: 10813).resolvers.count, 16)
        XCTAssertEqual(SlipstreamRuntime.maxResolvers, 16)
    }

    func testBadProfilesAreRejectedBeforeTheNativeClientSeesThem() throws {
        let p = try profile()
        func args(_ edit: (inout ServerProfile) -> Void, port: Int = 10813) throws -> SlipstreamRuntime.Args {
            var q = p; edit(&q); return try SlipstreamRuntime.args(q, listenPort: port)
        }
        XCTAssertThrowsError(try args { $0.uuidOrPassword = "" })
        XCTAssertThrowsError(try args { $0.uuidOrPassword = "nodot" })
        XCTAssertThrowsError(try args { $0.address = "" })
    }

    /// Первый outbound конфига — мост tun → socks (сравнение через NSDictionary: значения разных типов).
    private func firstOutbound(_ cfg: [String: Any]) throws -> NSDictionary {
        let outbounds = try XCTUnwrap(cfg["outbounds"] as? [[String: Any]])
        return try XCTUnwrap(outbounds.first) as NSDictionary
    }

    func testLinkToOutboundConfig() throws {
        // Ссылка → профиль → конфиг sing-box: единственный outbound «proxy» — SOCKS5 на слушатель клиента.
        let p = try profile()
        var o = SingBoxConfigBuilder.Options()
        o.socksBridgePort = SlipstreamRuntime.port
        let cfg = try SingBoxConfigBuilder.build(p, o)
        let expected: NSDictionary = ["type": "socks", "tag": "proxy", "server": "127.0.0.1", "server_port": 10813]
        XCTAssertEqual(try firstOutbound(cfg), expected)
        XCTAssertEqual(SlipstreamRuntime.outbound(port: SlipstreamRuntime.port) as NSDictionary, expected)
        XCTAssertEqual(try XCTUnwrap(cfg["outbounds"] as? [[String: Any]]).last?["type"] as? String, "direct")
        let route = try XCTUnwrap(cfg["route"] as? [String: Any])
        XCTAssertEqual(route["final"] as? String, "proxy")
        XCTAssertEqual(route["auto_detect_interface"] as? Bool, true, "прямой трафик sing-box уходит физическим интерфейсом, не туннелем")
        XCTAssertNil(cfg["endpoints"], "у Slipstream нет эндпоинта — только мост tun → socks")
    }

    func testSocksBridgeOfTheOtherEnginesIsUnchanged() throws {
        // Порт моста задаёт вызывающий (у olcRTC/OpenFlux — 10809, у TrustTunnel — 10811): Slipstream в билдер ничего не добавляет.
        var o = SingBoxConfigBuilder.Options()
        o.socksBridgePort = 10809
        let a = try SingBoxConfigBuilder.build(try profile(), o)
        let expected: NSDictionary = ["type": "socks", "tag": "proxy", "server": "127.0.0.1", "server_port": 10809]
        XCTAssertEqual(try firstOutbound(a), expected)
        XCTAssertEqual(SlipstreamRuntime.outbound(port: 10809) as NSDictionary, expected)
        XCTAssertEqual((SlipstreamRuntime.outbound(port: 10811) as NSDictionary)["server_port"] as? Int, 10811)
    }

    func testManualFormBuildsTheSameLink() throws {
        XCTAssertTrue(ManualLink.supported.contains("slipstream"))
        XCTAssertEqual(ManualLink.missing("slipstream", ManualLink.defaults("slipstream")).count, 2, "домен и резолвер — обязательные")
        let link = try XCTUnwrap(ManualLink.build("slipstream", name: "Мой", values: [
            "domain": "tunnel.example.com", "address": "1.1.1.1", "port": "5353", "cc": "bbr", "ka": "0",
            "more": "8.8.8.8\n[2001:db8::1]:53\n",
        ]))
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        XCTAssertEqual(p.name, "Мой")
        XCTAssertEqual(p.port, 5353)
        XCTAssertEqual(p.extraObject["resolvers"] as? [String], ["8.8.8.8:53", "[2001:db8::1]:53"])
        XCTAssertEqual(p.extraObject["cc"] as? String, "bbr")
        XCTAssertEqual((p.extraObject["ka"] as? NSNumber)?.intValue, 0)
        XCTAssertEqual(SlipstreamLink.build(p), link)
        // Значения по умолчанию в ссылку не попадают
        let minimal = try XCTUnwrap(ManualLink.build("slipstream", name: "", values: ["domain": "tunnel.example.com", "address": "192.0.2.53"]))
        XCTAssertEqual(minimal, "slipstream://tunnel.example.com@192.0.2.53#Slipstream%20tunnel.example.com")
        XCTAssertNil(ManualLink.build("slipstream", name: "", values: ["domain": "", "address": "192.0.2.53"]))
    }

    func testAvailabilityFollowsTheLibrary() {
        // В сборке с xcframework протокол подключается, без неё — «пока нет на iOS»; в обоих случаях ссылка читается.
        let engine = ServerProtocol.slipstream.engine
        if SlipstreamRuntime.available {
            XCTAssertEqual(engine, .socksBridge)
            XCTAssertTrue(ServerProtocol.slipstream.supportedOnIOS)
        } else {
            XCTAssertEqual(engine, .notYetOnIOS)
            XCTAssertFalse(ServerProtocol.slipstream.supportedOnIOS)
        }
        XCTAssertTrue(AdGuardDnsFilter.engineSupports(.socksBridge), "блокировка рекламы применима к мосту, как у других SOCKS-движков")
        XCTAssertEqual(ServerProtocol.slipstream.displayName, "Slipstream (DNS/QUIC)")
        XCTAssertEqual(ServerProtocol.slipstream.shortCode, "SLP")
    }
}
