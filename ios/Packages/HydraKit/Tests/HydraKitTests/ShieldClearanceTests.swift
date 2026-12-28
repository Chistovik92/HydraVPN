import XCTest
@testable import HydraKit

/// Эталон общий с `ShieldClearanceTest` в Kotlin: те же векторы — те же уровни на обеих платформах.
final class ShieldClearanceTests: XCTestCase {
    func testLabelsAreExactlyRadarSeven() {
        XCTAssertEqual(ShieldClearance.LABELS, ["КУРЬЕР", "АГЕНТ", "ОПЕРАТИВНИК", "АНАЛИТИК", "РУКОВОДИТЕЛЬ СТАНЦИИ", "ДИРЕКТОРАТ", "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7"])
        XCTAssertEqual(ShieldClearance.LABELS.count, 7)
        XCTAssertEqual(ShieldClearance.MAX_LEVEL, 7)
    }

    func testNoFactorsIsLevelOne() {
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors()), 1)
        XCTAssertEqual(ShieldClearance.badge(1), "SHIELD CLEARANCE LEVEL 1")
        XCTAssertEqual(ShieldClearance.label(1), "КУРЬЕР")
        XCTAssertEqual(ShieldClearance.title(1), "Щ.И.Т. // уровень допуска 1: КУРЬЕР")
    }

    func testEachFactorAddsOneLevel() {
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(killSwitch: true)), 2)
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(dnsLocked: true)), 2)
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(ipv6Blocked: true)), 2)
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(strictGuard: true)), 2)
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(tlsFragment: true)), 2)
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(killSwitch: true, dnsLocked: true, ipv6Blocked: true)), 4)
    }

    func testAllHardeningOnIsSix() {
        let all = ClearanceFactors(killSwitch: true, dnsLocked: true, ipv6Blocked: true, strictGuard: true, tlsFragment: true)
        XCTAssertEqual(ShieldClearance.levelOf(all), 6)
        XCTAssertEqual(ShieldClearance.badge(6), "SHIELD CLEARANCE LEVEL 6")
        XCTAssertEqual(ShieldClearance.label(6), "ДИРЕКТОРАТ")
        XCTAssertFalse(ShieldClearance.controlLost(all))
    }

    func testHydraIsSevenAndControlLost() {
        let h = ClearanceFactors(hydra: true)
        XCTAssertEqual(ShieldClearance.levelOf(h), 7)
        XCTAssertTrue(ShieldClearance.controlLost(h))
        XCTAssertEqual(ShieldClearance.label(7), "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7")
        XCTAssertEqual(ShieldClearance.badge(7), "SHIELD CLEARANCE LEVEL 7")
        XCTAssertEqual(ShieldClearance.titleWithControl(h), "Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7 :: КОНТРОЛЬ ПОТЕРЯН")
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors(killSwitch: true, hydra: true)), 7)
    }

    func testAddingAFactorNeverLowersTheLevel() {
        let setters: [(ClearanceFactors) -> ClearanceFactors] = [
            { var f = $0; f.killSwitch = true; return f },
            { var f = $0; f.dnsLocked = true; return f },
            { var f = $0; f.ipv6Blocked = true; return f },
            { var f = $0; f.strictGuard = true; return f },
            { var f = $0; f.tlsFragment = true; return f },
        ]
        for mask in 0..<32 {
            let base = ClearanceFactors(killSwitch: mask & 1 != 0, dnsLocked: mask & 2 != 0, ipv6Blocked: mask & 4 != 0,
                                        strictGuard: mask & 8 != 0, tlsFragment: mask & 16 != 0)
            let level = ShieldClearance.levelOf(base)
            for set in setters { XCTAssertGreaterThanOrEqual(ShieldClearance.levelOf(set(base)), level, "mask=\(mask)") }
        }
    }

    func testBadgeAndTitleClampOutOfRange() {
        XCTAssertEqual(ShieldClearance.badge(0), "SHIELD CLEARANCE LEVEL 1")
        XCTAssertEqual(ShieldClearance.badge(99), "SHIELD CLEARANCE LEVEL 7")
        XCTAssertEqual(ShieldClearance.label(0), "КУРЬЕР")
        XCTAssertEqual(ShieldClearance.label(99), "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7")
    }

    func testFactorsLineListsOnlyRealEnabledSettings() {
        XCTAssertEqual(ShieldClearance.factorsLine(ClearanceFactors()), "базовая защита")
        XCTAssertEqual(ShieldClearance.factorsLine(ClearanceFactors(killSwitch: true, ipv6Blocked: true)), "Kill Switch · IPv6 заблокирован")
        XCTAssertEqual(ClearanceFactors(killSwitch: true, dnsLocked: true, ipv6Blocked: true, strictGuard: true, tlsFragment: true).enabledNames().count, 5)
    }

    func testFactoryReadsRealIosSettings() {
        XCTAssertEqual(ClearanceFactors(), ClearanceFactors.of(killSwitch: false, dnsProvider: .system, ipv6Mode: .enable, strictGuard: false, tlsFragment: .off))
        let app = AppSettings()
        let routing = RoutingSettings()
        // По умолчанию на iOS: dns = cloudflare (закреплён), ipv6 = block (заблокирован), killSwitch/onDemand/tlsFragment = off → уровень 3.
        XCTAssertEqual(ClearanceFactors.of(app: app, routing: routing),
                       ClearanceFactors(killSwitch: false, dnsLocked: true, ipv6Blocked: true, strictGuard: false, tlsFragment: false))
        XCTAssertEqual(ShieldClearance.levelOf(ClearanceFactors.of(app: app, routing: routing)), 3)
        var customApp = app; customApp.killSwitch = true; customApp.onDemand = true
        var customRouting = routing; customRouting.dnsProvider = .system; customRouting.ipv6 = .enable; customRouting.tlsFragment = .tcp
        XCTAssertEqual(ClearanceFactors.of(app: customApp, routing: customRouting),
                       ClearanceFactors(killSwitch: true, dnsLocked: false, ipv6Blocked: false, strictGuard: true, tlsFragment: true))
    }
}

/// Эталон общий с `AccessCodeTest` в Kotlin: те же идентификаторы — те же коды на обеих платформах.
final class AccessCodeTests: XCTestCase {
    private let samples = [
        "A1B2C3D4-E5F6-7890-ABCD-EF0123456789",
        "00000000-0000-0000-0000-000000000000",
        "0B7C3C1E-7A3F-4C7A-9C2E-1A2B3C4D5E6F",
        "FEDCBA98-7654-3210-FEDC-BA9876543210",
    ]

    func testKnownVectorsSharedWithKotlin() {
        XCTAssertEqual(AccessCode.of("A1B2C3D4-E5F6-7890-ABCD-EF0123456789"), "SHIELD-Q24Y-3VZX")
        XCTAssertEqual(AccessCode.of("00000000-0000-0000-0000-000000000000"), "SHIELD-CVGF-BRZP")
        XCTAssertEqual(AccessCode.of("0B7C3C1E-7A3F-4C7A-9C2E-1A2B3C4D5E6F"), "SHIELD-33XZ-UK9V")
        XCTAssertEqual(AccessCode.of("FEDCBA98-7654-3210-FEDC-BA9876543210"), "SHIELD-USBE-TNFU")
        XCTAssertEqual(Set(samples.map(AccessCode.of)).count, 4)
        XCTAssertEqual(AccessCode.EMPTY_INPUT_CODE, "SHIELD-XXXX-XXXX")
    }

    func testFormatIsShieldTwoGroupsOfFour() {
        for s in samples + ["x"] {
            let code = AccessCode.of(s)
            XCTAssertTrue(code.range(of: "^SHIELD-[A-Z0-9]{4}-[A-Z0-9]{4}$", options: .regularExpression) != nil, "code=\(code)")
        }
    }

    func testCharsetHasNoAmbiguousCharacters() {
        XCTAssertEqual(AccessCode.ALPHABET.count, 32)
        for ch in "01OI".map({ $0 }) { XCTAssertFalse(AccessCode.ALPHABET.contains(ch), "ambiguous \(ch)") }
        for s in samples + ["x", "y"] {
            for ch in AccessCode.of(s).replacingOccurrences(of: "SHIELD-", with: "") where ch != "-" {
                XCTAssertTrue(AccessCode.ALPHABET.contains(ch), "char \(ch) not in alphabet")
            }
        }
    }

    func testStableForSameInput() {
        XCTAssertEqual(AccessCode.of(samples[0]), AccessCode.of(samples[0]))
        XCTAssertEqual(AccessCode.of(samples[0]), AccessCode.of("  \(samples[0])  "))
    }

    func testDifferentInputsSpread() {
        let codes = (1...200).map { AccessCode.of("install-\($0)") }
        XCTAssertGreaterThanOrEqual(Set(codes).count, 190, "unique=\(Set(codes).count)")
        XCTAssertNotEqual(AccessCode.of(samples[0]), AccessCode.of(samples[1]))
    }

    func testEmptyInputGoesToPlaceholder() {
        XCTAssertEqual(AccessCode.of(""), "SHIELD-XXXX-XXXX")
        XCTAssertEqual(AccessCode.of("   "), "SHIELD-XXXX-XXXX")
    }
}
