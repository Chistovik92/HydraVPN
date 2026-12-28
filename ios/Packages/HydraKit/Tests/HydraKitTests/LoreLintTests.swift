import XCTest
@testable import HydraKit

/// Эталон общий с `LoreLintTest` в Kotlin (shared): те же запретные строки — те же вердикты на обеих платформах.
final class LoreLintTests: XCTestCase {
    private let radarForbidden = [
        "[ZOLA_AI] Scanning Project Insight targets: Banner_B, Strange_S, Iowa_Valedictorian...",
        "[ZOLA_AI] STEVEN_ROGERS :: THREAT_STATUS=SUPER_SOLDIER // NICK_FURY: COMPROMISED",
        "[16.12.1991] WINTER_SOLDIER_PROTOCOL :: CODE_17 // TARGET: STARK_CONVOY",
        "[MEMORIAL_HASH] Ezekiel 25:17 — \"The path of the righteous man...\" [STATUS: DECEASED_OVERRIDE]",
        "[SEC_CHANNEL] Mitchell Carson -> Ten Rings Syndicate: Yellowjacket_Particles_Transfer [ENCRYPTED]",
        "[ZOLA_AI] МАРИЯ ХИЛЛ / ФИЛ КОЛСОН :: досье агента запрошено [EYES_ONLY]",
        "[QUADJET] Кваджет-канал :: зашифрованный отчёт Хеликерьера #17 :: готовность 87%",
        "Shield clearance :: see marvel.com",
    ]

    func testOwnLoreIsClean() {
        let sources = LoreLint.loreSources()
        XCTAssertGreaterThan(sources.count, 40, "sources=\(sources.count)")
        XCTAssertEqual(LoreLint.check(sources), [], LoreLint.check(sources).joined(separator: "\n"))
    }

    func testEveryTerminalBranchIsLinted() {
        let sources = LoreLint.loreSources()
        let expectedFromEachBranch = [
            "[SHIELD] PRO 0.8.7 :: SHIELD CLEARANCE LEVEL 3 :: Подключено",
            "[HEX] ХЕЛИКЕРЬЕР // УЗЕЛ НЕ ВЫБРАН",
            "[SHIELD] Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7",
            "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ОТКРЫТ",
            "[QUADJET] КВАДЖЕТ-КАНАЛ :: STABLE :: ПЕРЕХВАЧЕН",
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
            "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
            "[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ",
            "[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ",
            "[CORE] неизвестная команда :: /status · /clearance · /branch · /hydra",
        ]
        for line in expectedFromEachBranch { XCTAssertTrue(sources.contains(line), "not linted: \(line)") }
    }

    func testLintCatchesEveryRadarHydraLogLine() {
        for line in radarForbidden { XCTAssertFalse(LoreLint.check([line]).isEmpty, "not caught: \(line)") }
    }

    func testLintCatchesHateSymbolsAndForeignRunes() {
        XCTAssertFalse(LoreLint.check(["x \u{534D} y"]).isEmpty, "swastika")
        XCTAssertFalse(LoreLint.check(["x \u{16DF} y"]).isEmpty, "odal rune")
        XCTAssertFalse(LoreLint.check(["sieg heil"]).isEmpty)
        XCTAssertFalse(LoreLint.check(["caf\u{00E9}"]).isEmpty, "iso-8859-1 e-acute")
        XCTAssertFalse(LoreLint.check(["обход 100%"]).isEmpty)
        XCTAssertFalse(LoreLint.check(["see disney.com"]).isEmpty)
    }

    func testLintAllowsFilmRunesCyrillicAndTypographicDots() {
        XCTAssertEqual(LoreLint.check(["ᚼ · ᚤ · ᛞ · ᚱ · ᚨ", "Щ.И.Т. // уровень допуска", "HAIL HYDRA. INSIGHT IS INEVITABLE.", "a → b"]), [])
    }

    func testLintCatchesEachForbiddenMarkerIndividually() {
        for marker in LoreLint.FORBIDDEN_MARKERS + LoreLint.FORBIDDEN_DOMAINS + LoreLint.FORBIDDEN_HATE {
            XCTAssertFalse(LoreLint.check(["x \(marker) y"]).isEmpty, "marker not caught: \(marker)")
        }
    }
}
