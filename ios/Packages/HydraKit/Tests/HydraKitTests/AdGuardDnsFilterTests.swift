import Foundation
import XCTest
@testable import HydraKit
#if canImport(CryptoKit)
import CryptoKit
#endif

/// 0.8.7, задача 5.2: пресеты AdGuard DNS по DoH и блокировка рекламы правилом внутри туннеля.
/// Векторы те же, что в AdGuardDnsFilterTest (Kotlin, app).
final class AdGuardDnsFilterTests: XCTestCase {

    // ----- Шаг 1: пресеты -----

    func testAdguardPresetsAreEncryptedHostnames() {
        XCTAssertEqual(DnsProvider.adguard.endpoint, "https://dns.adguard-dns.com/dns-query")
        XCTAssertEqual(DnsProvider.adguardFamily.endpoint, "https://family.adguard-dns.com/dns-query")
        XCTAssertEqual(DnsProvider.adguardUnfiltered.endpoint, "https://unfiltered.adguard-dns.com/dns-query")
        for p in [DnsProvider.adguard, .adguardFamily, .adguardUnfiltered] {
            var r = RoutingSettings(); r.dnsProvider = p
            let e = r.resolvedDns()
            XCTAssertEqual(e?.type, "https")
            XCTAssertEqual(e?.path, "/dns-query")
            XCTAssertEqual(e?.isIp, false, "имя сервера резолвится через bootstrap, а не по IP")
        }
        XCTAssertEqual(DnsProvider.adguardFamily.rawValue, "ADGUARD_FAMILY")
    }

    func testOtherPresetsKeepPlainIpDoh() {
        var r = RoutingSettings()
        for (p, ip) in [(DnsProvider.cloudflare, "1.1.1.1"), (.google, "8.8.8.8"), (.quad9, "9.9.9.9")] {
            r.dnsProvider = p
            XCTAssertEqual(r.resolvedDns(), .doh(ip))
        }
        r.dnsProvider = .system
        XCTAssertNil(r.resolvedDns())
    }

    /// Идентификатор ADGUARD у существующих пользователей продолжает читаться; резервная копия без поля — тоже.
    func testStoredIdsStayCompatible() throws {
        XCTAssertEqual(DnsProvider(rawValue: "ADGUARD"), .adguard)
        XCTAssertEqual(DnsProvider(rawValue: "ADGUARD_FAMILY"), .adguardFamily)
        XCTAssertNil(DnsProvider(rawValue: "SOMETHING_OLD"))
        // Старое состояние без ключа dnsAdblock (поле Optional) читается и даёт «выключено».
        let old = try JSONDecoder().decode(RoutingSettings.self, from: JSONEncoder().encode(RoutingSettings()))
        XCTAssertEqual(old.dnsProvider, .cloudflare)   // значение по умолчанию сохранилось
        XCTAssertFalse(old.adblock)
        var on = RoutingSettings(); on.dnsAdblock = true
        let back = try JSONDecoder().decode(RoutingSettings.self, from: JSONEncoder().encode(on))
        XCTAssertTrue(back.adblock)
    }

    func testAdguardDnsFormsParse() {
        XCTAssertEqual(DnsEndpoint.parse("tls://dns.adguard-dns.com")?.type, "tls")
        XCTAssertEqual(DnsEndpoint.parse("tls://family.adguard-dns.com")?.host, "family.adguard-dns.com")
        XCTAssertEqual(DnsEndpoint.parse("https://unfiltered.adguard-dns.com/dns-query")?.host, "unfiltered.adguard-dns.com")
    }

    // ----- Шаг 2: конвертер списка -----

    private let sample = """
        ! Title: sample
        ||ads.example^
        ||Tracker.Example^
        ||sub.ads.example^
        ||important.example^$important
        @@||safe.example^
        ||safe.example^
        ||safe.example
        ||disabled.example^
        ||disabled.example^$badfilter
        0.0.0.0 host.example
        /regex.*/
        |https://url.example/
        ||*.wildcard.example^
        ||bad_host.example^
        """

    func testConvertKeepsDomainSuffixesOnly() {
        let out = AdGuardDnsFilter.convert(sample)
        XCTAssertEqual(out, ["ads.example", "important.example", "tracker.example"])
    }

    func testExceptionRemovesOnlyItsSubtree() {
        let out = AdGuardDnsFilter.convert("||a.example^\n||x.a.example^\n@@||a.example^\n||b.example^\n||x.b.example^")
        XCTAssertEqual(out, ["b.example"])
    }

    func testShippedFileIsThePinnedList() throws {
        #if canImport(CryptoKit)
        // Файл лежит в корне репозитория (app/src/main/assets): поднимаемся до него от этого исходника — на macOS и в CI
        // (глубина путей другая, run 52410409049) и на Windows разбор пути от корня файла даёт разные уровни.
        var dir = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        let relative = "app/src/main/assets/adguard-dns-filter.txt"
        var url = dir.appendingPathComponent(relative)
        while !FileManager.default.fileExists(atPath: url.path), dir.pathComponents.count > 1 {
            dir.deleteLastPathComponent()
            url = dir.appendingPathComponent(relative)
        }
        let data = try Data(contentsOf: url)
        let sha = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(sha, AdGuardDnsFilter.sha256)
        let domains = AdGuardDnsFilter.parseShipped(String(decoding: data, as: UTF8.self))
        XCTAssertEqual(domains.count, AdGuardDnsFilter.domainCount)
        XCTAssertEqual(domains, Array(Set(domains)).sorted())
        XCTAssertFalse(domains.contains { $0.hasPrefix("!") || $0.contains(" ") || $0.contains("*") })
        XCTAssertNotNil(domains.binarySearch("doubleclick.net"))
        XCTAssertNil(domains.binarySearch("google.com"))
        #endif
    }

    func testRuleSetIsInlineAndChunked() {
        let rs = AdGuardDnsFilter.ruleSet(["a.example", "b.example", "c.example"], chunk: 2)
        XCTAssertEqual(rs["type"] as? String, "inline")
        XCTAssertEqual(rs["tag"] as? String, AdGuardDnsFilter.tag)
        XCTAssertNil(rs["path"]); XCTAssertNil(rs["url"])
        let rules = rs["rules"] as! [[String: Any]]
        XCTAssertEqual(rules.count, 2)
        XCTAssertEqual(rules[0]["domain_suffix"] as? [String], ["a.example", "b.example"])
        XCTAssertEqual(rules[1]["domain_suffix"] as? [String], ["c.example"])
    }

    // ----- Конфиг -----

    private func profile() -> ServerProfile {
        ServerProfile(id: 1, name: "test", protocolId: "vless", address: "203.0.113.10", port: 443,
                      uuidOrPassword: "b831381d-6324-4d53-ad4f-8cda48b30811", sni: "example.com", security: "tls")
    }

    func testAdBlockOffLeavesNoRules() throws {
        let cfg = try SingBoxConfigBuilder.build(profile(), .init())
        let route = cfg["route"] as! [String: Any]
        XCTAssertNil(route["rule_set"])
        XCTAssertNil((cfg["dns"] as! [String: Any])["rules"])
    }

    func testAdBlockOnAddsRuleSetRejectDnsAndRouteRules() throws {
        var o = SingBoxConfigBuilder.Options(); o.adBlockDomains = ["ads.example", "tracker.example"]
        o.routing.dnsProvider = .system   // «Системный» DNS — правило всё равно отклоняет запросы через hijack-dns
        let cfg = try SingBoxConfigBuilder.build(profile(), o)
        let route = cfg["route"] as! [String: Any]
        let set = (route["rule_set"] as! [[String: Any]])[0]
        XCTAssertEqual(set["type"] as? String, "inline")
        XCTAssertEqual(set["tag"] as? String, AdGuardDnsFilter.tag)
        let rules = route["rules"] as! [[String: Any]]
        let actions = rules.map { $0["action"] as? String ?? "" }
        let hijack = try XCTUnwrap(actions.firstIndex(of: "hijack-dns")), reject = try XCTUnwrap(actions.firstIndex(of: "reject"))
        XCTAssertLessThan(hijack, reject)
        XCTAssertEqual((cfg["dns"] as! [String: Any])["final"] as? String, "local")
        let dnsRule = ((cfg["dns"] as! [String: Any])["rules"] as! [[String: Any]])[0]
        XCTAssertEqual(dnsRule["action"] as? String, "reject")
        XCTAssertEqual((cfg["inbounds"] as! [[String: Any]]).map { $0["type"] as? String }, ["tun"])
    }

    func testXrayBridgeAndAdguardDohPreset() throws {
        var o = SingBoxConfigBuilder.Options(); o.socksBridgePort = 10808; o.adBlockDomains = ["ads.example"]
        o.routing.dnsProvider = .adguardFamily
        let cfg = try SingBoxConfigBuilder.build(profile(), o)
        let servers = (cfg["dns"] as! [String: Any])["servers"] as! [[String: Any]]
        XCTAssertEqual(servers.first { $0["tag"] as? String == "remote" }?["server"] as? String, "family.adguard-dns.com")
        XCTAssertEqual(((cfg["route"] as! [String: Any])["rule_set"] as! [[String: Any]]).count, 1)
        XCTAssertEqual(DnsProvider.adguard.address, "94.140.14.14", "справочный IP не менялся")
    }

    // ----- Экран блокировки и туннель -----

    func testStatusNeverClaimsWorkingWithoutTheRule() {
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: true, engineSupported: true, connected: true, activeInConfig: true), .active)
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: true, engineSupported: true, connected: false, activeInConfig: false), .notConnected)
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: true, engineSupported: true, connected: false, activeInConfig: true), .notConnected)
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: true, engineSupported: true, connected: true, activeInConfig: false), .pending)
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: true, engineSupported: false, connected: true, activeInConfig: true), .unsupportedEngine)
        XCTAssertEqual(AdBlockStatus.of(enabled: true, coreAvailable: false, engineSupported: true, connected: true, activeInConfig: true), .unsupportedBuild)
        XCTAssertEqual(AdBlockStatus.of(enabled: false, coreAvailable: true, engineSupported: false, connected: false, activeInConfig: false), .off)
        XCTAssertEqual(AdBlockStatus.of(enabled: false, coreAvailable: true, engineSupported: true, connected: true, activeInConfig: true), .off)
    }

    func testEnginesThatCannotCarryTheRules() {
        XCTAssertTrue(AdGuardDnsFilter.engineSupports(nil))
        XCTAssertTrue(AdGuardDnsFilter.engineSupports(.singBox))
        XCTAssertTrue(AdGuardDnsFilter.engineSupports(.socksBridge))
        XCTAssertFalse(AdGuardDnsFilter.engineSupports(.amneziaWG))
        XCTAssertFalse(AdGuardDnsFilter.engineSupports(.unavailable))
    }
}

extension Array where Element: Comparable {
    func binarySearch(_ x: Element) -> Element? {
        var lo = 0, hi = count
        while lo < hi { let m = (lo + hi) / 2; if self[m] < x { lo = m + 1 } else { hi = m } }
        return lo < count && self[lo] == x ? self[lo] : nil
    }
}
