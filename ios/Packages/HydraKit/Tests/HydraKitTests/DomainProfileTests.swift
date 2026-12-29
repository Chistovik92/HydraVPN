import Foundation
import XCTest
@testable import HydraKit

/// Профиль домена сервера — порт `DomainProfileTest` с Android: те же сценарии, тот же результат.
final class DomainProfileTests: XCTestCase {
    private func server(
        address: String = "node.example.com", port: Int = 443, transport: String = "tcp",
        security: String = "none", sni: String = "", extra: String = "{}"
    ) -> ServerProfile {
        ServerProfile(
            id: 1, name: "Node", protocolId: "vless", address: address, port: port, uuidOrPassword: "u-1",
            flow: "", sni: sni, transport: transport, security: security, extra: extra)
    }

    func testRealityAndRelayWinOverEverythingElse() {
        XCTAssertEqual(DomainProfiles.of(server(security: "reality")), .reality)
        XCTAssertEqual(DomainProfiles.of(server(extra: #"{"reality_pbk":"k"}"#)), .reality)
        XCTAssertEqual(DomainProfiles.of(server(address: "edge.workers.dev", security: "reality")), .reality, "REALITY за CDN не бывает")
        XCTAssertEqual(DomainProfiles.of(withVia(server(address: "1.2.3.4"), "node-7")), .relay)
    }

    func testCdnByDomainAndByTransport() {
        XCTAssertEqual(DomainProfiles.of(server(address: "Edge.Workers.Dev.")), .cdn)
        XCTAssertEqual(DomainProfiles.of(server(transport: "ws", sni: "other.example.com")), .cdn)
        XCTAssertEqual(DomainProfiles.of(server(port: 2053, transport: "grpc", extra: #"{"ws_host":"cdn.example.com"}"#)), .cdn)
        XCTAssertEqual(DomainProfiles.of(server()), .direct, "tcp на 443 без признаков CDN — прямой")
        XCTAssertEqual(DomainProfiles.of(server(address: "1.2.3.4", transport: "ws", sni: "other.example.com")), .direct, "голый IP за CDN не стоит")
        XCTAssertEqual(DomainProfiles.of(server(port: 8443 + 1, transport: "ws", sni: "other.example.com")), .direct, "не CDN-порт")
    }

    func testStoredChoiceBeatsInferenceAndCanBeCleared() throws {
        let chosen = DomainProfiles.with(server(address: "edge.workers.dev"), .direct)
        XCTAssertEqual(DomainProfiles.of(chosen), .direct, "ручной выбор сильнее вывода")
        XCTAssertEqual(DomainProfiles.stored(chosen), .direct)
        XCTAssertNil(DomainProfiles.stored(server()))
        let cleared = DomainProfiles.with(chosen, nil)
        XCTAssertEqual(DomainProfiles.of(cleared), .cdn)
        XCTAssertTrue(cleared.extra == "{}" || !cleared.extra.contains(DomainProfiles.key), "запись убрана: \(cleared.extra)")
    }

    func testExtraIsPreservedWhenWritingProfile() throws {
        let out = DomainProfiles.with(server(extra: #"{"via":"node-7","reality_pbk":"k"}"#), .cdn)
        XCTAssertEqual(viaOf(out), "node-7", "прочие ключи extra сохранены")
        XCTAssertTrue(out.extra.contains("reality_pbk"))
        XCTAssertEqual(DomainProfiles.of(out), .cdn, "выбор в extra сильнее REALITY в extra")
    }

    func testHiddifyDomainTypeMapsToProfile() {
        XCTAssertEqual(DomainProfiles.fromHiddify("direct"), .direct)
        XCTAssertEqual(DomainProfiles.fromHiddify("CDN"), .cdn)
        XCTAssertEqual(DomainProfiles.fromHiddify("relay"), .relay)
        XCTAssertEqual(DomainProfiles.fromHiddify("fake"), .reality)
        XCTAssertNil(DomainProfiles.fromHiddify("sub_link_only"))
        XCTAssertNil(DomainProfiles.fromHiddify(nil))
    }

    func testLinkCarriesTheChosenProfile() throws {
        // экспорт: ручной выбор уходит параметром dp=; без записи ссылка не меняется
        let chosen = DomainProfiles.with(server(address: "1.2.3.4"), .cdn)
        let link = try XCTUnwrap(LinkBuilder.link(chosen))
        XCTAssertTrue(link.contains("?dp=cdn&"), link)
        XCTAssertEqual(DomainProfiles.stored(try XCTUnwrap(LinkParser.parseLine(link))), .cdn, "при импорте выбор возвращается")
        XCTAssertFalse(try XCTUnwrap(LinkBuilder.link(server(address: "edge.workers.dev"))).contains("dp="), "выведенный профиль в ссылку не пишется")
        var vmessServer = server(address: "1.2.3.4")
        vmessServer.protocolId = ServerProtocol.vmess.rawValue
        let vmess = try XCTUnwrap(LinkBuilder.link(DomainProfiles.with(vmessServer, .cdn)))
        XCTAssertFalse(vmess.contains("dp=cdn"), "vmess — base64-тело, параметр не дописывается")
        // метка Hiddify в имени: «Сервер | CDN | CHAIN(x)»
        let byTitle = try XCTUnwrap(LinkParser.parseLine("trojan://pw@1.2.3.4:443#Server%20%7C%20CDN%20%7C%20CHAIN%28x%29"))
        XCTAssertEqual(DomainProfiles.stored(byTitle), .cdn)
        XCTAssertEqual(byTitle.name, "Server | CHAIN(x)")
        XCTAssertEqual(DomainProfiles.stored(try XCTUnwrap(LinkParser.parseLine("vless://u@1.2.3.4:443#N%20%7C%20FAKE"))), .reality)
        // параметр сильнее метки; неизвестное значение не записывается
        XCTAssertEqual(DomainProfiles.stored(try XCTUnwrap(LinkParser.parseLine("vless://u@1.2.3.4:443?dp=relay#N%20%7C%20CDN"))), .relay)
        XCTAssertNil(DomainProfiles.stored(try XCTUnwrap(LinkParser.parseLine("vless://u@1.2.3.4:443?dp=zzz"))))
    }

    func testIpAddressDetection() {
        XCTAssertTrue(DomainProfiles.isIpAddress("1.2.3.4"))
        XCTAssertTrue(DomainProfiles.isIpAddress("2400:cb00::1"))
        XCTAssertFalse(DomainProfiles.isIpAddress("1.2.3.4.example.com"))
        XCTAssertFalse(DomainProfiles.isIpAddress("1.2.3.999"))
    }

    // MARK: - сверх тестов Android

    func testFromIdIsCaseAndSpaceInsensitive() {
        XCTAssertEqual(DomainProfile(id: " CDN"), .cdn)
        XCTAssertEqual(DomainProfile(id: "Relay"), .relay)
        XCTAssertNil(DomainProfile(id: "sub_link_only"))
        XCTAssertNil(DomainProfile(id: ""))
        XCTAssertNil(DomainProfile(id: nil))
        XCTAssertEqual(DomainProfile.allCases.map(\.id), ["direct", "cdn", "relay", "reality"])
    }

    func testDecorateOnlyTouchesLinksWithQuery() {
        let p = DomainProfiles.with(server(), .relay)
        XCTAssertEqual(DomainProfiles.decorate(p, "vless://u@h:443?a=1#n"), "vless://u@h:443?dp=relay&a=1#n")
        XCTAssertEqual(DomainProfiles.decorate(p, "vless://u@h:443?dp=cdn"), "vless://u@h:443?dp=cdn", "уже есть — не дублируем")
        XCTAssertEqual(DomainProfiles.decorate(p, "ss://x@h:443#n"), "ss://x@h:443#n", "без параметров не дописывается")
        XCTAssertNil(DomainProfiles.decorate(p, nil))
        XCTAssertEqual(DomainProfiles.decorate(server(), "vless://u@h:443?a=1"), "vless://u@h:443?a=1", "без записи ссылка не меняется")
    }

    func testBadExtraDoesNotBreakProfile() {
        let broken = server(address: "not json", extra: "{broken")
        XCTAssertNil(DomainProfiles.stored(broken))
        XCTAssertEqual(DomainProfiles.of(broken), .direct)
        let fixed = DomainProfiles.with(broken, .cdn)
        XCTAssertEqual(DomainProfiles.stored(fixed), .cdn)
        XCTAssertEqual(DomainProfiles.of(server(extra: #"{"domain_profile":"future"}"#)), .direct, "неизвестное значение — как не записанное")
    }

    /// Сервер с неизвестным id протокола (например, его добавила более новая версия) читается и пишется как прежде —
    /// тем же JSONEncoder/JSONDecoder, что использует HydraStore: `protocolId` — строка, `serverProtocol` — optional.
    func testUnknownProtocolIdDoesNotBreakDecoding() throws {
        var state = HydraState()
        var p = DomainProfiles.with(server(address: "1.2.3.4"), .cdn)
        p.id = 7
        p.name = "X"
        p.protocolId = "nosuchprotocol"
        state.servers = [server(), p]
        let back = try JSONDecoder().decode(HydraState.self, from: JSONEncoder().encode(state))
        XCTAssertEqual(back.servers.count, 2, "весь список читается, а не отбрасывается")
        let unknown = try XCTUnwrap(back.servers.last)
        XCTAssertEqual(unknown.protocolId, "nosuchprotocol")
        XCTAssertNil(unknown.serverProtocol, "неизвестный протокол — nil, а не ошибка декодирования")
        XCTAssertFalse(unknown.serverProtocol?.supportedOnIOS == true)
        XCTAssertEqual(DomainProfiles.of(unknown), .cdn)
        XCTAssertNil(LinkBuilder.link(unknown), "ссылку для неизвестного протокола не строим")
        XCTAssertEqual(unknown.serverProtocol?.shortCode ?? unknown.protocolId.uppercased(), "NOSUCHPROTOCOL")
    }
}
