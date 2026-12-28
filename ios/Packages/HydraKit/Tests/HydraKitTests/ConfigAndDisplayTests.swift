import XCTest
@testable import HydraKit

final class SingBoxConfigBuilderTests: XCTestCase {
    let reality = ServerProfile(
        name: "R", protocolId: "vless", address: "203.0.113.10", port: 443,
        uuidOrPassword: "b831381d-6324-4d53-ad4f-8cda48b30811", flow: "xtls-rprx-vision",
        sni: "www.microsoft.com", security: "reality", extra: #"{"reality_pbk":"PBK","reality_sid":"ab"}"#)

    private func cfg(_ p: ServerProfile, _ tweak: (inout SingBoxConfigBuilder.Options) -> Void = { _ in }) throws -> [String: Any] {
        var o = SingBoxConfigBuilder.Options()
        tweak(&o)
        return try SingBoxConfigBuilder.build(p, o)
    }

    private func rules(_ c: [String: Any]) -> [[String: Any]] { (c["route"] as? [String: Any])?["rules"] as? [[String: Any]] ?? [] }

    func testRealityOutbound() throws {
        let c = try cfg(reality)
        let proxy = try XCTUnwrap((c["outbounds"] as? [[String: Any]])?.first)
        XCTAssertEqual(proxy["type"] as? String, "vless")
        XCTAssertEqual(proxy["flow"] as? String, "xtls-rprx-vision")
        let tls = try XCTUnwrap(proxy["tls"] as? [String: Any])
        let r = try XCTUnwrap(tls["reality"] as? [String: Any])
        XCTAssertEqual(r["public_key"] as? String, "PBK")
        XCTAssertEqual(tls["server_name"] as? String, "www.microsoft.com")
    }

    func testTunOwnsRoutesOnIOS() throws {
        let tun = try XCTUnwrap((try cfg(reality)["inbounds"] as? [[String: Any]])?.first)
        XCTAssertEqual(tun["auto_route"] as? Bool, true)
        XCTAssertEqual((tun["address"] as? [String])?.count, 2, "IPv6-адрес нужен всегда, иначе IPv6 идёт мимо туннеля")
    }

    func testIpv6BlockRejectsAndDnsIpv4Only() throws {
        let block = try cfg(reality)
        XCTAssertEqual((block["dns"] as? [String: Any])?["strategy"] as? String, "ipv4_only")
        XCTAssertTrue(rules(block).contains { ($0["ip_version"] as? Int) == 6 && ($0["action"] as? String) == "reject" })
        let open = try cfg(reality) { $0.routing.ipv6 = .enable }
        XCTAssertFalse(rules(open).contains { $0["ip_version"] != nil })
        XCTAssertEqual((open["dns"] as? [String: Any])?["strategy"] as? String, "prefer_ipv4")
    }

    func testSplitIncludeMakesFinalDirect() throws {
        let c = try cfg(reality) {
            $0.routing.netMode = .include
            $0.routing.netRules = [NetworkRule(type: .domainSuffix, value: "example.com")]
        }
        XCTAssertEqual((c["route"] as? [String: Any])?["final"] as? String, "direct")
        XCTAssertTrue(rules(c).contains { ($0["domain_suffix"] as? [String]) == ["example.com"] && ($0["outbound"] as? String) == "proxy" })
    }

    func testGeoViaProxy() throws {
        let c = try cfg(reality) {
            $0.routing.geoMode = .viaProxy
            $0.geo = [.init(code: "ru", geoipPath: "/g/ru.srs", geositePath: "/s/ru.srs")]
        }
        let route = try XCTUnwrap(c["route"] as? [String: Any])
        XCTAssertEqual((route["rule_set"] as? [[String: Any]])?.count, 2)
        XCTAssertEqual(route["final"] as? String, "direct")
    }

    func testPrivateDohNeedsBootstrap() throws {
        let c = try cfg(reality) { $0.routing.dnsProvider = .custom; $0.routing.dnsCustomAddress = "https://dns.hydravpn.us/q" }
        let servers = try XCTUnwrap((c["dns"] as? [String: Any])?["servers"] as? [[String: Any]])
        XCTAssertEqual(servers.first?["domain_resolver"] as? String, "bootstrap")
        XCTAssertTrue(servers.contains { $0["tag"] as? String == "bootstrap" })
    }

    func testUnsupportedProtocolThrows() {
        let sstp = ServerProfile(name: "S", protocolId: "sstp", address: "s", port: 443)
        XCTAssertThrowsError(try cfg(sstp))
    }

    func testHotspotPolicyValidatesOnlyEnabledConfiguration() throws {
        var hotspot = HotspotSettings(enabled: false, port: 1, username: " ", password: "")
        XCTAssertFalse(hotspot.isUsable)
        XCTAssertNoThrow(try hotspot.validate())

        hotspot.enabled = true
        XCTAssertThrowsError(try hotspot.validate())
        hotspot.port = 1024
        hotspot.username = " hydra "
        hotspot.password = "123456"
        XCTAssertTrue(hotspot.isUsable)
        XCTAssertEqual(hotspot.trimmedUsername, "hydra")
        XCTAssertNoThrow(try hotspot.validate())

        hotspot.port = 65535
        XCTAssertNoThrow(try hotspot.validate())
        hotspot.port = 65536
        XCTAssertThrowsError(try hotspot.validate())
        hotspot.port = 1024
        hotspot.username = " \t\n"
        XCTAssertThrowsError(try hotspot.validate())
        hotspot.username = "hydra"
        hotspot.password = "12345"
        XCTAssertThrowsError(try hotspot.validate())
    }

    func testHotspotBuilderAddsOnlyValidEnabledInbound() throws {
        let enabled = HotspotSettings(enabled: true, port: 2080, username: " hydra ", password: "secret")
        let c = try cfg(reality) { $0.hotspot = enabled }
        let inbounds = try XCTUnwrap(c["inbounds"] as? [[String: Any]])
        XCTAssertEqual(inbounds.count, 2)
        XCTAssertEqual(inbounds[1]["tag"] as? String, "hotspot-in")
        let users = try XCTUnwrap(inbounds[1]["users"] as? [[String: Any]])
        XCTAssertEqual(users.first?["username"] as? String, "hydra")

        let disabled = HotspotSettings(enabled: false, port: 1, username: "", password: "")
        let off = try cfg(reality) { $0.hotspot = disabled }
        XCTAssertEqual((off["inbounds"] as? [[String: Any]])?.count, 1)
    }

    func testHotspotBuilderRejectsInvalidEnabledConfiguration() {
        let invalid = [
            HotspotSettings(enabled: true, port: 1023, username: "hydra", password: "secret"),
            HotspotSettings(enabled: true, port: 65536, username: "hydra", password: "secret"),
            HotspotSettings(enabled: true, port: 2080, username: "  ", password: "secret"),
            HotspotSettings(enabled: true, port: 2080, username: "hydra", password: "short"),
        ]
        for hotspot in invalid {
            XCTAssertThrowsError(try cfg(reality) { $0.hotspot = hotspot })
        }
    }

    func testJSONSerializes() throws {
        let json = try SingBoxConfigBuilder.buildJSON(reality, .init())
        XCTAssertTrue(json.contains("\"hijack-dns\""))
    }
}

final class DisplayTests: XCTestCase {
    func testMask() {
        XCTAssertEqual(
            SecretMask.mask("vless://0f3c1a2b-aaaa-bbbb-cccc-123456789abc@de.example:443?security=reality&pbk=AbC&sid=1a&sni=w.example#DE"),
            "vless://••••@de.example:443?security=reality&pbk=••••&sid=••••&sni=w.example#DE")
        XCTAssertEqual(SecretMask.mask("https://panel.example/sub/Zx81kQpLmN0w"), "https://panel.example/sub/••••")
        XCTAssertEqual(SecretMask.mask("vmess://eyJhZGQiOiIxLjIuMy40IiwicG9ydCI6NDQzfQ=="), "vmess://••••")
    }

    func testLocation() {
        let names = ["de": "Германия", "nl": "Нидерланды"]
        func label(_ n: String, flag: String = "🌐") -> String {
            ServerLocation.label(ServerProfile(name: n, protocolId: "vless", address: "1.2.3.4", port: 1, flag: flag)) { names[$0] ?? $0 }
        }
        XCTAssertEqual(label("🇩🇪 Frankfurt-1"), "🇩🇪 Германия · Frankfurt-1")
        XCTAssertEqual(label("🇳🇱 Нидерланды"), "🇳🇱 Нидерланды")
        XCTAssertEqual(label("DE-1", flag: "🇩🇪"), "🇩🇪 Германия · DE-1")
        XCTAssertEqual(label("My server"), "My server")
        XCTAssertEqual(ServerLocation.isoCode("🇩🇪"), "de")
    }
}

final class BackupTests: XCTestCase {
    /// Копия, сделанная Android-версией (формат BackupCodec.kt): должна открываться на iOS.
    let androidBackup = #"""
    {"format":"hydra-backup","version":1,"appVersion":"0.6.23","createdAt":1,
     "prefs":{"routing_settings":{"dns_provider":{"t":"s","v":"ADGUARD"},"ipv6_mode":{"t":"s","v":"ENABLE"},
                                   "geo_routing_mode":{"t":"s","v":"RU_DIRECT"}},
              "settings":{"split_net_mode":{"t":"s","v":"EXCLUDE"},
                          "split_net_rules":{"t":"s","v":"[{\"type\":\"DOMAIN\",\"value\":\"bank.ru\"}]"},
                          "split_mode":{"t":"s","v":"INCLUDE"}},
              "vpn_settings":{"kill_switch":{"t":"b","v":true},"last_server_id":{"t":"l","v":5}},
              "theme_settings":{"theme_mode":{"t":"s","v":"STEALTH"}}},
     "servers":[{"id":5,"name":"🇩🇪 DE","protocolId":"vless","address":"de.example","port":443,
                 "uuidOrPassword":"u","extra":"{}","subscriptionId":null,"pingMs":12,"flag":"🌐"}],
     "subscriptions":[{"id":2,"name":"S","url":"https://p.example/s","autoUpdateHours":6}]}
    """#

    func testReadsAndroidBackup() throws {
        let s = try BackupCodec.import(Data(androidBackup.utf8), into: HydraState())
        XCTAssertEqual(s.servers.first?.id, 5)
        XCTAssertNil(s.servers.first?.subscriptionId)
        XCTAssertEqual(s.subscriptions.first?.autoUpdateHours, 6)
        XCTAssertEqual(s.routing.dnsProvider, .adguard)
        XCTAssertEqual(s.routing.ipv6, .enable)
        XCTAssertEqual(s.routing.geoMode, .direct, "старое значение Android RU_DIRECT")
        XCTAssertEqual(s.routing.netRules, [NetworkRule(type: .domain, value: "bank.ru")])
        XCTAssertTrue(s.app.killSwitch)
        XCTAssertEqual(s.app.lastServerId, 5)
    }

    func testRoundTrip() throws {
        var s = try BackupCodec.import(Data(androidBackup.utf8), into: HydraState())
        s.routing.tlsFragment = .record
        let again = try BackupCodec.import(try BackupCodec.export(s, appVersion: "ios-test"), into: HydraState())
        XCTAssertEqual(again.servers, s.servers)
        XCTAssertEqual(again.routing, s.routing)
        XCTAssertEqual(again.app.lastServerId, 5)
    }

    func testRejectsForeignFile() {
        XCTAssertThrowsError(try BackupCodec.import(Data("{}".utf8), into: HydraState()))
        XCTAssertThrowsError(try BackupCodec.import(Data(#"{"format":"hydra-backup","version":99,"servers":[]}"#.utf8), into: HydraState()))
    }

    // MARK: 0.8.7 (аудит): поля, которые Android переносил, а iOS теряла

    /// Блокировка приложения и порядок серверов в подписке — читаются и пишутся, как в BackupCodec.kt.
    func testAppLockAndSortIndexRoundTrip() throws {
        let json = #"""
        {"format":"hydra-backup","version":1,"appVersion":"0.8.6","createdAt":1,
         "prefs":{"vpn_settings":{"app_lock":{"t":"b","v":true},"hide_secrets":{"t":"b","v":true}}},
         "servers":[{"id":7,"name":"B","protocolId":"vless","address":"b.example","port":443,"sortIndex":2},
                    {"id":8,"name":"A","protocolId":"vless","address":"a.example","port":443,"sortIndex":1}],
         "subscriptions":[]}
        """#
        let s = try BackupCodec.import(Data(json.utf8), into: HydraState())
        XCTAssertTrue(s.app.appLock, "app_lock с Android должен переноситься")
        XCTAssertEqual(s.app.hideSecrets, true)
        XCTAssertEqual(s.servers.map(\.sortIndex), [2, 1])

        let out = try JSONSerialization.jsonObject(with: BackupCodec.export(s, appVersion: "t")) as? [String: Any]
        let vpn = ((out?["prefs"] as? [String: Any])?["vpn_settings"] as? [String: Any])
        XCTAssertEqual(((vpn?["app_lock"] as? [String: Any])?["v"] as? Bool), true, "экспорт пишет app_lock, как Android")
        let servers = out?["servers"] as? [[String: Any]] ?? []
        XCTAssertEqual(servers.map { ($0["sortIndex"] as? NSNumber)?.intValue }, [2, 1], "Kotlin пишет sortIndex всегда (по умолчанию 0)")
    }

    /// Копия без списка подписок — повреждена, а не «подписок нет» (иначе iOS молча вычищала бы их у пользователя).
    func testMissingSubscriptionsArrayIsCorrupted() {
        let json = #"{"format":"hydra-backup","version":1,"servers":[]}"#
        XCTAssertThrowsError(try BackupCodec.import(Data(json.utf8), into: HydraState())) { e in
            XCTAssertEqual(e as? BackupCodec.BackupError, .corrupted("нет списка подписок"))
        }
        let withBroken = #"{"format":"hydra-backup","version":1,"servers":[],"subscriptions":[{"id":1}]}"#
        XCTAssertThrowsError(try BackupCodec.import(Data(withBroken.utf8), into: HydraState()))
    }

    /// Подписка с карточкой бота (botPanel) и трафиком панели проходит через iOS и возвращается на Android целой.
    func testSubscriptionBotPanelAndTrafficSurviveRoundTrip() throws {
        let json = #"""
        {"format":"hydra-backup","version":1,"servers":[],
         "subscriptions":[{"id":3,"name":"Radar","url":"https://sub.example/s","uploadBytes":10,"downloadBytes":20,
                           "totalBytes":100,"expireAt":1700000000000,"supportUrl":"https://t.me/radar","botPanel":"radar"}]}
        """#
        let s = try BackupCodec.import(Data(json.utf8), into: HydraState())
        XCTAssertEqual(s.subscriptions.first?.botPanel, "radar")
        XCTAssertEqual(s.subscriptions.first?.usedBytes, 30)
        XCTAssertEqual(s.subscriptions.first?.totalBytes, 100)

        let again = try BackupCodec.import(try BackupCodec.export(s, appVersion: "t"), into: HydraState())
        XCTAssertEqual(again.subscriptions.first?.botPanel, "radar")
        XCTAssertEqual(again.subscriptions.first?.supportUrl, "https://t.me/radar")
        XCTAssertEqual(again.subscriptions.first?.expireAt, 1700000000000)
    }

    /// Блок `tgws` Android (на iOS его нет) не должен теряться, когда копия проходит через iOS.
    func testAndroidOnlyKeysInRouteConfigSurviveRoundTrip() throws {
        // Копию строим как Android: route_config — JSON-строка внутри DataStore-значения
        let routeConfig: [String: Any] = ["rules": [[String: Any]](), "groups": [[String: Any]](),
                                          "dpi": ["enabled": false], "tgws": ["enabled": true, "worker": "w.example"]]
        let root: [String: Any] = ["format": BackupCodec.format, "version": 1, "servers": [[String: Any]](), "subscriptions": [[String: Any]](),
                                    "prefs": ["routing_settings": ["route_config": ["t": "s", "v": String(data: try JSONSerialization.data(withJSONObject: routeConfig), encoding: .utf8)!]]]]
        /// Разобрать значение JSON (порядок ключей в строке не гарантирован — сравниваем как объект)
        func object(_ json: String?) throws -> [String: Any] {
            try JSONSerialization.jsonObject(with: Data((json ?? "").utf8)) as? [String: Any] ?? [:]
        }
        let s = try BackupCodec.import(try JSONSerialization.data(withJSONObject: root), into: HydraState())
        let tgws = try object(s.routing.routes?.androidExtras["tgws"])
        XCTAssertEqual(tgws["enabled"] as? Bool, true, "чужой ключ запомнен")
        XCTAssertEqual(tgws["worker"] as? String, "w.example")

        let out = try JSONSerialization.jsonObject(with: BackupCodec.export(s, appVersion: "t")) as? [String: Any]
        let rp = (out?["prefs"] as? [String: Any])?["routing_settings"] as? [String: Any]
        let written = RouteConfig(androidJSON: ((rp?["route_config"] as? [String: Any])?["v"] as? String) ?? "")
        let back = try object(written.androidExtras["tgws"])
        XCTAssertEqual(back["enabled"] as? Bool, true, "блок tgws вернулся в копию")
        XCTAssertEqual(back["worker"] as? String, "w.example")
        XCTAssertNil(written.androidExtras["dpi"], "известные ключи не попадают в extras")
    }
}
