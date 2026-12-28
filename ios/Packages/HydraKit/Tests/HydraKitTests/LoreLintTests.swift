import XCTest
@testable import HydraKit

/// Эталон общий с `LorePhrasesTest`, `ObservationLogTest`, `LoreCodenamesTest`, `LoreLintTest` в Kotlin.
final class LorePhrasesTests: XCTestCase {
    func testEveryRadarCodeIsAccepted() {
        for code in LorePhrases.WINTER_SOLDIER_CODES {
            XCTAssertTrue(LorePhrases.isWinterSoldierCode(code), "code=\(code)")
            XCTAssertTrue(LorePhrases.isActivationPhrase(code), "code=\(code)")
        }
        for phrase in LorePhrases.HYDRA_ACTIVATION_PHRASES {
            XCTAssertTrue(LorePhrases.isHydraActivationPhrase(phrase), "phrase=\(phrase)")
            XCTAssertTrue(LorePhrases.isActivationPhrase(phrase), "phrase=\(phrase)")
        }
        XCTAssertEqual(LorePhrases.WINTER_SOLDIER_CODES.count, 26)
        XCTAssertEqual(LorePhrases.HYDRA_ACTIVATION_PHRASES.count, 13)
    }

    func testUppercaseAndPunctuationVariantsAreAccepted() {
        XCTAssertTrue(LorePhrases.isActivationPhrase("  HAIL   HYDRA "))
        XCTAssertTrue(LorePhrases.isActivationPhrase("Hail, Hydra!"))
        XCTAssertTrue(LorePhrases.isActivationPhrase("РЖАВЫЙ;"))
        XCTAssertTrue(LorePhrases.isActivationPhrase("Код 17."))
        XCTAssertTrue(LorePhrases.isActivationPhrase("КОД17"))
        XCTAssertTrue(LorePhrases.isActivationPhrase("Code 17!"))
        XCTAssertTrue(LorePhrases.isActivationPhrase(LorePhrases.ACTIVATION_PHRASE))
    }

    func testNonPhrasesAreRejected() {
        for s in ["", "   ", "hydra", "hail", "shield", "тоска ржавый", "winter", "soldier", "семнадцать код", "/hydra"] {
            XCTAssertFalse(LorePhrases.isActivationPhrase(s), "rejected: '\(s)'")
        }
    }

    func testNormalizeIsExactlyRadar() {
        XCTAssertEqual(LorePhrases.normalize("  Hello,  WORLD. "), "hello world")
        XCTAssertEqual(LorePhrases.normalize(" Код; 17! "), "код 17")
        XCTAssertEqual(LorePhrases.normalize("TRISKELION"), "triskelion")
    }
}

final class ObservationLogTests: XCTestCase {
    func testLinesCarryRealValues() {
        XCTAssertEqual(ObservationLog.stateChanged(old: "Не подключено", new: "Подключено"), "[SHIELD] СОСТОЯНИЕ :: Не подключено → Подключено")
        XCTAssertEqual(ObservationLog.subscriptionSynced(name: "Мой тариф", count: 42), "[QUADJET] ПОДПИСКА \"Мой тариф\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 42")
        XCTAssertEqual(ObservationLog.geoUpdated(kind: "geoip", count: 120000), "[INSIGHT] GEO-БАЗА geoip :: ОБНОВЛЕНА :: ЗАПИСЕЙ: 120000")
        XCTAssertEqual(ObservationLog.nodeChosen(codename: "HELICARRIER"), "[TVA] УЗЕЛ HELICARRIER :: ВЫБРАН")
        XCTAssertEqual(ObservationLog.nodeChosen(codename: nil), "[TVA] УЗЕЛ :: НЕ ВЫБРАН")
        XCTAssertEqual(ObservationLog.updateChecked(channel: "stable", result: "обновлений нет"), "[QUADJET] КАНАЛ ОБНОВЛЕНИЙ stable :: ПРОВЕРКА :: обновлений нет")
    }

    func testDeterministic() {
        XCTAssertEqual(ObservationLog.geoUpdated(kind: "geosite", count: 5), ObservationLog.geoUpdated(kind: "geosite", count: 5))
    }
}

final class LoreCodenamesTests: XCTestCase {
    private let names = ["HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH", "CAMP-LEHIGH-NJ", "OUTPOST-616"]

    func testNamesAreExactlyTheExtendedCanon() {
        XCTAssertEqual(LoreCodenames.NAMES, names)
        XCTAssertEqual(LoreCodenames.of("node1.example.com"), "OUTPOST-616")
        XCTAssertEqual(LoreCodenames.of("node2.example.com"), "HELICARRIER")
        XCTAssertEqual(LoreCodenames.of("exit.example.com"), "HELICARRIER")
    }

    func testStableForSameInputAndCaseInsensitive() {
        XCTAssertEqual(LoreCodenames.of("node1.example.com"), LoreCodenames.of("node1.example.com"))
        XCTAssertEqual(LoreCodenames.of("node1.example.com"), LoreCodenames.of("  NODE1.Example.COM "))
        XCTAssertTrue(names.contains(LoreCodenames.of("node1.example.com")!))
    }

    func testNoIdGivesNoName() {
        XCTAssertNil(LoreCodenames.of(""))
        XCTAssertNil(LoreCodenames.of("  "))
        XCTAssertNil(LoreCodenames.line(nil))
    }

    func testHundredIdsUseAllSixNames() {
        let assigned = (1...100).map { LoreCodenames.of("server-\($0).example.com")! }
        XCTAssertEqual(assigned.count, 100)
        XCTAssertEqual(Set(assigned), Set(names), "все шесть имён заняты: \(Set(assigned))")
    }
}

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
}
