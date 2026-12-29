import XCTest
@testable import HydraKit

/// Эталон общий с `ZolaLoreTest` в Kotlin: те же серверы — те же имена и те же сценарии на обеих платформах.
final class ZolaLoreTests: XCTestCase {
    private func server(_ id: Int64, _ address: String, port: Int = 443, protocolId: String = "vless", uuid: String? = nil) -> ServerProfile {
        ServerProfile(id: id, name: "Server \(id)", protocolId: protocolId, address: address, port: port,
                      uuidOrPassword: uuid ?? "u-\(id)", extra: "{}", subscriptionId: nil, pingMs: -1, flag: "🌐")
    }

    func testCodeNamesAreThePlannedOnes() {
        XCTAssertEqual(ZolaLore.CODENAMES, ["TESSERACT-GATE", "SECTOR-LEHIGH-NL", "BUNKER-KRAUS-DE", "SIBERIA-BASE-FI", "CAMP-LEHIGH-NJ", "OUTPOST-616"])
        XCTAssertEqual(ZolaLore.codeNameOf(nil), "OUTPOST-616")
        XCTAssertEqual(ZolaLore.codeNameOfKey(""), "OUTPOST-616")
    }

    func testCodeNameIsStableAcrossImport() {
        let first = ZolaLore.codeNameOf(server(1, "node.example.com"))
        XCTAssertEqual(first, ZolaLore.codeNameOf(server(99, "node.example.com", uuid: "u-1")))
        XCTAssertEqual(first, ZolaLore.codeNameOf(server(1, " NODE.example.com ")))
        XCTAssertNotEqual(first, ZolaLore.codeNameOf(server(1, "other.example.com")))
        XCTAssertTrue(ZolaLore.CODENAMES.contains(first))
    }

    /// Общие векторы с Kotlin (`ZolaLoreTest.parityVectors`): те же серверы — те же имена на Swift и Kotlin.
    func testParityVectors() {
        XCTAssertEqual(ZolaLore.codeNameOf(server(1, "node1.example.com")), "CAMP-LEHIGH-NJ")
        XCTAssertEqual(ZolaLore.codeNameOf(server(2, "node2.example.com")), "TESSERACT-GATE")
        XCTAssertEqual(ZolaLore.codeNameOf(server(3, "exit.example.com")), "SECTOR-LEHIGH-NL")
        XCTAssertEqual(ZolaLore.codeNameOf(server(4, "relay.example.com")), "SIBERIA-BASE-FI")
        XCTAssertEqual(ZolaLore.codeNameOf(server(5, "entry.example.com")), "SECTOR-LEHIGH-NL")
        XCTAssertEqual(ZolaLore.codeNameOf(server(6, "edge.example.com")), "SECTOR-LEHIGH-NL")
        XCTAssertEqual(ZolaLore.codeNameOf(server(7, "gw.amsterdam.nl")), "BUNKER-KRAUS-DE")
        XCTAssertEqual(ZolaLore.codeNameOf(server(8, "tokyo-01.hydra.test")), "OUTPOST-616")
        // Ключ — весь `keyOf`: протокол, порт и учётные данные меняют имя, регистр и пробелы — нет.
        XCTAssertEqual(ZolaLore.codeNameOf(server(1, "node1.example.com", protocolId: "trojan")), "SECTOR-LEHIGH-NL")
        XCTAssertEqual(ZolaLore.codeNameOf(server(1, "node1.example.com", port: 80)), "OUTPOST-616")
        XCTAssertEqual(ZolaLore.codeNameOf(server(1, "node1.example.com", uuid: "other")), "SIBERIA-BASE-FI")
        XCTAssertEqual(ZolaLore.codeNameOf(server(1, "  NODE1.Example.COM ", uuid: " u-1 ")), "CAMP-LEHIGH-NJ")
    }

    /// Вход «имя выбранного узла или nil» — то же имя, что `codeNameOf`; без узла — честный `nil`.
    func testNodeNameIsNilWithoutNodeAndOtherwiseMatchesCodeNameOf() {
        XCTAssertNil(ZolaLore.codeNameOfNode(nil))
        let s = server(3, "exit.example.com")
        XCTAssertEqual(ZolaLore.codeNameOfNode(s), ZolaLore.codeNameOf(s))
        XCTAssertEqual(ZolaLore.codeNameOfNode(s), "SECTOR-LEHIGH-NL")
    }

    /// Имена расширенного канона (§3.3) — не словарь узлов: ни одно не выдаётся как имя узла.
    func testCanonTermsAreNotNodeNames() {
        XCTAssertEqual(ZolaLore.CANON_TERMS, ["HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH"])
        for term in ZolaLore.CANON_TERMS { XCTAssertFalse(ZolaLore.CODENAMES.contains(term), "canon term leaked into node names: \(term)") }
    }

    func testSecondHeadIsTheRealChainNode() {
        let exit = withVia(server(3, "exit.example.com"), "node-2")
        let relay = withVia(server(2, "relay.example.com"), "node-1")
        let entry = server(1, "entry.example.com")
        let all = [exit, relay, entry]
        let head = ZolaLore.secondHeadOf(exit, all)
        XCTAssertTrue(head.exists)
        XCTAssertEqual(head.node?.id, 2)
        XCTAssertEqual(head.chainDepth, 2)
        XCTAssertEqual(ZolaLore.viaLabelOf(exit), "node-2")
        XCTAssertNil(ZolaLore.viaLabelOf(entry))
    }

    func testNoChainMeansNoBackup() {
        let a = server(1, "a.example.com"), b = server(2, "b.example.com")
        XCTAssertFalse(ZolaLore.secondHeadOf(a, [a, b]).exists)
        XCTAssertFalse(ZolaLore.secondHeadOf(nil, [a, b]).exists)
        let orphan = withVia(server(1, "a.example.com"), "node-7")
        XCTAssertFalse(ZolaLore.secondHeadOf(orphan, [orphan]).exists, "узел цепочки удалён — резерва нет")
    }
}

final class ZolaConsoleTests: XCTestCase {
    func testStateEventIsTvaMonitor() {
        let lines = ZolaConsole.reduce(.state("CONNECTED", serverName: "node1"))
        XCTAssertEqual(lines, [ZolaConsole.Line(tag: .tvaMonitor, text: "STATUS → CONNECTED · node1")])
        XCTAssertEqual(ZolaConsole.reduce(.state("DISCONNECTED", serverName: nil)).single?.text, "STATUS → DISCONNECTED")
    }

    func testLogIsQuotedVerbatim() {
        let lines = ZolaConsole.reduce(.log("[12:00:00] inbound/tun: started"))
        XCTAssertEqual(lines.count, 1)
        XCTAssertEqual(lines[0].tag, .zolaAi)
        XCTAssertEqual(lines[0].text, "[12:00:00] inbound/tun: started")
        XCTAssertTrue(ZolaConsole.reduce(.log("   ")).isEmpty)
    }

    func testKillSwitchLogProducesInsight() {
        let lines = ZolaConsole.reduce(.log("Kill Switch: трафик заблокирован"))
        XCTAssertEqual(lines.count, 2)
        XCTAssertEqual(lines[1].tag, .insight)
        XCTAssertTrue(lines[1].text.hasPrefix("kill switch"))
        XCTAssertNotNil(ZolaConsole.insightOf("Туннель разорван: сеть недоступна"))
        XCTAssertNil(ZolaConsole.insightOf("inbound/tun: started"))
    }

    func testRegistryAndSelect() {
        XCTAssertEqual(ZolaConsole.reduce(.servers(3)).single?.text, "REGISTRY · 3 node(s)")
        XCTAssertEqual(ZolaConsole.reduce(.selected("exit")).single?.text, "SELECT · exit")
        XCTAssertEqual(ZolaConsole.reduce(.selected(nil)).single?.text, "SELECT · —")
        XCTAssertEqual(ZolaConsole.label(.insight), "[INSIGHT]")
    }
}

final class HailHydraTests: XCTestCase {
    private func taps(_ s: HailHydra.State, _ n: Int) -> HailHydra.State {
        var cur = s
        for _ in 0..<n { cur = HailHydra.reduce(cur, .tap(killSwitchOn: false)).state }
        return cur
    }

    func testFiveTapsOpenDialogButNeverTouchKillSwitch() {
        let s = taps(HailHydra.State(), 5)
        XCTAssertTrue(s.crimson)
        XCTAssertEqual(s.dialog, .askEnable)
        XCTAssertFalse(s.paranoiaOwned)
        let four = taps(HailHydra.State(), 4)
        XCTAssertFalse(four.crimson)
    }

    func testDecliningKeepsCrimsonAndLeavesProtectionAlone() {
        let t = HailHydra.reduce(taps(HailHydra.State(), 5), .decline)
        XCTAssertTrue(t.state.crimson)
        XCTAssertEqual(t.effect, .none)
        XCTAssertEqual(t.state.dialog, .none)
    }

    func testConfirmEnablesKillSwitchExplicitly() {
        let t = HailHydra.reduce(taps(HailHydra.State(), 5), .confirm)
        XCTAssertEqual(t.effect, .enableKillSwitch)
        XCTAssertTrue(t.state.crimson)
        XCTAssertTrue(t.state.paranoiaOwned)
    }

    func testSecondFiveTapsAskBeforeDisablingOwnedParanoia() {
        let on = HailHydra.reduce(taps(HailHydra.State(), 5), .confirm).state
        let asked = taps(on, 5)
        XCTAssertEqual(asked.dialog, .askDisable)
        let declined = HailHydra.reduce(asked, .decline)
        XCTAssertTrue(declined.state.crimson)
        XCTAssertEqual(declined.effect, .none)
        let confirmed = HailHydra.reduce(asked, .confirm)
        XCTAssertFalse(confirmed.state.crimson)
        XCTAssertEqual(confirmed.effect, .disableKillSwitch)
    }

    func testUnownedCrimsonNeverDisablesKillSwitch() {
        let declined = HailHydra.reduce(taps(HailHydra.State(), 5), .decline).state
        let off = HailHydra.reduce(declined, .turnOff)
        XCTAssertFalse(off.state.crimson)
        XCTAssertEqual(off.effect, .none)
    }

    func testTurningOffOwnedCrimsonAsksFirst() {
        let on = HailHydra.reduce(taps(HailHydra.State(), 5), .confirm).state
        let t = HailHydra.reduce(on, .turnOff)
        XCTAssertEqual(t.state.dialog, .askDisable)
        XCTAssertEqual(t.effect, .none)
    }

    func testActivationPhraseOpensTheSameDialogAndNeverTouchesProtection() {
        let off = HailHydra.reduce(HailHydra.State(taps: 2), .activate)
        XCTAssertEqual(off.state, HailHydra.State(crimson: true, dialog: .askEnable))
        XCTAssertEqual(off.effect, .none)
        let on = HailHydra.reduce(HailHydra.State(crimson: true, paranoiaOwned: true), .activate)
        XCTAssertEqual(on.state.dialog, .askDisable)
        XCTAssertTrue(on.state.crimson)
        XCTAssertEqual(on.effect, .none)
        let open = HailHydra.State(crimson: true, dialog: .askEnable)
        XCTAssertEqual(HailHydra.reduce(open, .activate).state, open)
    }

    func testJournalEventIsRealLineWithoutConsecutiveDuplicates() {
        let line = "[QUADJET] ПОДПИСКА \"A\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 3"
        let one = ZolaConsole.reduce([], .journal(" \(line) "))
        XCTAssertEqual(one, [ZolaConsole.Line(tag: .tvaMonitor, text: line)])
        XCTAssertEqual(ZolaConsole.reduce(one, .journal(line)), one)
        XCTAssertEqual(ZolaConsole.reduce(one, .journal("another")).count, 2)
        XCTAssertEqual(ZolaConsole.reduce(one, .journal("   ")), one)
    }
}

private extension Array {
    var single: Element? { count == 1 ? first : nil }
}
