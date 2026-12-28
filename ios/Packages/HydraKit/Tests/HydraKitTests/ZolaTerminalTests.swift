import XCTest
@testable import HydraKit

/// Эталон общий с `ZolaTerminalTest` в Kotlin: те же команды и факты — те же строки на обеих платформах.
final class ZolaTerminalTests: XCTestCase {
    private let facts = ZolaTerminal.TerminalFacts(
        appVersion: "0.8.7", edition: "Pro", connectionState: "Подключено", clearanceLevel: 3,
        universe: "616", activeNodeCodename: "HELICARRIER", updateChannel: "stable", hydraMode: false,
        factors: ClearanceFactors(killSwitch: true, dnsLocked: true)
    )

    func testStatusIsBuiltFromRealFacts() {
        let reply = ZolaTerminal.respond("/status", facts)
        XCTAssertEqual(reply.lines, [
            "[SHIELD] PRO 0.8.7 :: SHIELD CLEARANCE LEVEL 3 :: Подключено",
            "[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ HELICARRIER :: Подключено",
            "[INSIGHT] ПРОЕКТ: ИНСАЙТ :: НАБЛЮДЕНИЕ БЕЗ АКТИВАЦИИ",
            "[TVA] ВАРИАНТ HYDRA #0.8.7 :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН",
        ])
        XCTAssertFalse(reply.hydraRequest)
    }

    func testStatusWithoutNodeIsHonest() {
        var f = facts; f.activeNodeCodename = nil
        XCTAssertEqual(ZolaTerminal.respond("/status", f).lines[1], "[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ НЕ ВЫБРАН")
    }

    func testClearancePrintsLevelLabelAndRealFactors() {
        XCTAssertEqual(ZolaTerminal.respond("/clearance", facts).lines, [
            "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ 3",
            "[SHIELD] Щ.И.Т. // уровень допуска 3: ОПЕРАТИВНИК",
            "[SHIELD] ВКЛЮЧЕНО :: Kill Switch · DNS закреплён",
            "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОГРАНИЧЕН",
        ])
    }

    func testClearanceAtSevenOpensArchive() {
        var f = facts; f.clearanceLevel = 7
        let lines = ZolaTerminal.respond("/clearance", f).lines
        XCTAssertEqual(lines[3], "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОТКРЫТ")
        XCTAssertEqual(lines[1], "[SHIELD] Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7")
    }

    func testBranchPrintsUniverseVersionAndChannel() {
        XCTAssertEqual(ZolaTerminal.respond("/branch", facts).lines, [
            "[TVA] TIMELINE: EARTH-616 :: ВАРИАНТ HYDRA #0.8.7 :: ВЕТКА STABLE",
            "[TVA] ВЕТКА STABLE :: КАНАЛ ОБНОВЛЕНИЙ: stable",
            "[QUADJET] КВАДЖЕТ-КАНАЛ :: STABLE :: ЗАЩИЩЁН",
        ])
        var f = facts; f.universe = "199999"; f.updateChannel = "dev"
        XCTAssertEqual(ZolaTerminal.respond("/branch", f).lines[0], "[TVA] TIMELINE: EARTH-199999 :: ВАРИАНТ HYDRA #0.8.7 :: ВЕТКА DEV")
    }

    func testHydraBelowSevenIsRefusedAndSignalsRequest() {
        let reply = ZolaTerminal.respond("/hydra", facts)
        XCTAssertEqual(reply.lines, [
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
            "[SHIELD] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ТРЕБУЕТ УРОВЕНЬ 7",
        ])
        XCTAssertTrue(reply.hydraRequest, "хост должен показать явный диалог подтверждения")
        var f = facts; f.clearanceLevel = 6
        XCTAssertTrue(ZolaTerminal.respond("/hydra", f).hydraRequest)
        var inconsistent = facts; inconsistent.clearanceLevel = 7; inconsistent.hydraMode = false
        let incReply = ZolaTerminal.respond("/hydra", inconsistent)
        XCTAssertEqual(incReply.lines, ZolaTerminal.HYDRA_REFUSED)
        XCTAssertTrue(incReply.hydraRequest)
    }

    func testFactsOfDerivesLevelAndModeFromFactors() {
        let hardened = ZolaTerminal.TerminalFacts.of(
            appVersion: "0.8.7", edition: "Pro", connectionState: "Подключено", universe: "616",
            activeNodeCodename: nil, updateChannel: "stable",
            factors: ClearanceFactors(killSwitch: true, dnsLocked: true)
        )
        XCTAssertEqual(hardened.clearanceLevel, 3)
        XCTAssertFalse(hardened.hydraMode)
        XCTAssertEqual(hardened.factors, ClearanceFactors(killSwitch: true, dnsLocked: true))
        let hydra = ZolaTerminal.TerminalFacts.of(
            appVersion: "0.8.7", edition: "Pro", connectionState: "Подключено", universe: "616",
            activeNodeCodename: nil, updateChannel: "stable", factors: ClearanceFactors(hydra: true)
        )
        XCTAssertEqual(hydra.clearanceLevel, 7)
        XCTAssertTrue(hydra.hydraMode)
        XCTAssertEqual(ZolaTerminal.respond("/hydra", hydra).lines, ZolaTerminal.HYDRA_ALREADY)
    }

    func testHydraInHydraModeIsAlreadyActiveAndNoRequest() {
        var f = facts; f.hydraMode = true; f.clearanceLevel = 7
        let reply = ZolaTerminal.respond("/hydra", f)
        XCTAssertEqual(reply.lines, [
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
            "[SHIELD] SHIELD CLEARANCE LEVEL 7 :: КОНТРОЛЬ ПОТЕРЯН",
        ])
        XCTAssertFalse(reply.hydraRequest, "режим уже включён — повторный запрос не нужен")
    }

    func testUnknownCommandGivesHint() {
        let reply = ZolaTerminal.respond("/nope", facts)
        XCTAssertEqual(reply.lines, ["[CORE] неизвестная команда :: /status · /clearance · /branch · /hydra"])
        XCTAssertFalse(reply.hydraRequest)
        XCTAssertEqual(ZolaTerminal.respond("hello", facts).lines, [ZolaTerminal.UNKNOWN_LINE])
    }

    func testCommandsAreCaseAndSpaceInsensitive() {
        XCTAssertEqual(ZolaTerminal.respond("/status", facts).lines, ZolaTerminal.respond("  /STATUS ", facts).lines)
        XCTAssertEqual(ZolaTerminal.respond("/branch", facts).lines, ZolaTerminal.respond("/Branch", facts).lines)
    }

    func testActivationPhraseIsSecondEntryAndOnlySignals() {
        let reply = ZolaTerminal.respond("hail hydra", facts)
        XCTAssertEqual(reply.lines, ["[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"])
        XCTAssertTrue(reply.hydraRequest)
        let winter = ZolaTerminal.respond("ржавый", facts)
        XCTAssertEqual(winter.lines, ["[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"])
        XCTAssertTrue(winter.hydraRequest)
        var f = facts; f.hydraMode = true; f.clearanceLevel = 7
        let again = ZolaTerminal.respond("hail hydra", f)
        XCTAssertFalse(again.hydraRequest)
        XCTAssertEqual(again.lines, ZolaTerminal.HYDRA_ALREADY)
    }

    func testCommandListMatchesRadar() {
        XCTAssertEqual(ZolaTerminal.COMMANDS, ["/status", "/clearance", "/branch", "/hydra"])
        XCTAssertEqual(LorePhrases.normalize("  Hello,  WORLD. "), "hello world")
    }
}
