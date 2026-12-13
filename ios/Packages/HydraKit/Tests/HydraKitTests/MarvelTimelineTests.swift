import XCTest
@testable import HydraKit

final class MarvelTimelineTests: XCTestCase {
    private func server(_ id: Int64, _ address: String, port: Int = 443, protocolId: String = "vless", uuid: String? = nil) -> ServerProfile {
        ServerProfile(id: id, name: "Server \(id)", protocolId: protocolId, address: address, port: port,
                      uuidOrPassword: uuid ?? "u-\(id)", extra: "{}", subscriptionId: nil, pingMs: -1, flag: "🌐")
    }

    /// Эталон общий с `MarvelTimelineTest` в Kotlin: те же ключи — те же номера на обеих платформах.
    func testKnownTimelines() {
        XCTAssertEqual(MarvelTimeline.earthOf(server(1, "node1.example.com")), "9997")
        XCTAssertEqual(MarvelTimeline.earthOf(server(2, "node2.example.com")), "199999")
        XCTAssertEqual(MarvelTimeline.earthOf(server(3, "exit.example.com", protocolId: "hysteria2", uuid: "")), "982")
        XCTAssertEqual(MarvelTimeline.labelOf(server(1, "node1.example.com")), "EARTH-9997")
    }

    func testFnv1aKnownValues() {
        // FNV-1a 32-бит: "" → 0x811c9dc5, "a" → 0xe40c292c.
        XCTAssertEqual(MarvelTimeline.hash(""), 0x811c9dc5)
        XCTAssertEqual(MarvelTimeline.hash("a"), 0xe40c292c)
    }
    func testTimelineIsStableAcrossImport() {
        // тот же логин/пароль у обоих профилей: ключ зависит от адреса, порта и учётных данных, но не от `id`
        XCTAssertEqual(MarvelTimeline.earthOf(server(1, "node.example.com", uuid: "u-1")),
                       MarvelTimeline.earthOf(server(99, "NODE.example.com", uuid: "u-1")))
    }

    func testDifferentServersGetDifferentTimelines() {
        let set = Set((1...40).map { MarvelTimeline.earthOf(server(Int64($0), "node\($0).example.com")) })
        XCTAssertGreaterThanOrEqual(set.count, 10)
    }

    func testNoServerIsEarth616() {
        XCTAssertEqual(MarvelTimeline.earthOf(nil), "616")
        XCTAssertEqual(MarvelTimeline.labelOf(nil), "EARTH-616")
        XCTAssertFalse(MarvelTimeline.UNIVERSES.contains("616"))
        XCTAssertEqual(Set(MarvelTimeline.UNIVERSES).count, MarvelTimeline.UNIVERSES.count)
    }

    func testKeyIsTrimmedAndCaseInsensitive() {
        XCTAssertEqual(MarvelTimeline.keyOf(server(1, " Example.com ")), MarvelTimeline.keyOf(server(1, "example.com")))
        XCTAssertNotEqual(MarvelTimeline.keyOf(server(1, "a.com", port: 443)), MarvelTimeline.keyOf(server(1, "a.com", port: 8443)))
    }
}
