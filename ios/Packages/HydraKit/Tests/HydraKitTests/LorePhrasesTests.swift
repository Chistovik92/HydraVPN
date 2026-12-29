import XCTest
@testable import HydraKit

/// Эталон общий с `LorePhrasesTest`, `ObservationLogTest` в Kotlin.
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
