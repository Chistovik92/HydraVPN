import Foundation

/// Уровень допуска Щ.И.Т. — бейдж `SHIELD CLEARANCE LEVEL N` в статус-баре Zola (0.8.7, слой 3.3). Полная копия `ShieldClearance.kt`:
/// те же семь меток, что в «Радаре», та же формула (1 + факторы, не больше 6; hydra → 7 и «КОНТРОЛЬ ПОТЕРЯН»).
public enum ShieldClearance {
    /// Метки уровней 1..7 — по порядку, как в «Радаре» и в Kotlin.
    public static let LABELS: [String] = [
        LL("lor_000", fallback: "КУРЬЕР"),
        LL("lor_001", fallback: "АГЕНТ"),
        LL("lor_002", fallback: "ОПЕРАТИВНИК"),
        LL("lor_003", fallback: "АНАЛИТИК"),
        LL("lor_004", fallback: "РУКОВОДИТЕЛЬ СТАНЦИИ"),
        LL("lor_005", fallback: "ДИРЕКТОРАТ"),
        LL("lor_006", fallback: "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7"),
    ]

    public static let MAX_LEVEL = 7
    public static let MAX_HARDENED = 6
    public static let CONTROL_LOST = LL("lor_007", fallback: "КОНТРОЛЬ ПОТЕРЯН")

    /// Формула уровня: чистая, детерминированная, монотонная.
    public static func levelOf(_ f: ClearanceFactors) -> Int {
        f.hydra ? MAX_LEVEL : min(1 + f.enabledCount(), MAX_HARDENED)
    }

    /// В Hail Hydra уровень 7 присваивается поверх формулы — контроль «потерян» (как в «Радаре»).
    public static func controlLost(_ f: ClearanceFactors) -> Bool { f.hydra }

    /// Бейдж статус-бара: `SHIELD CLEARANCE LEVEL 3`.
    public static func badge(_ level: Int) -> String { "SHIELD CLEARANCE LEVEL \(clamped(level))" }

    /// Метка уровня: `ОПЕРАТИВНИК`. Вне 1..7 — ближайшая.
    public static func label(_ level: Int) -> String { LABELS[max(0, min(LABELS.count - 1, level - 1))] }

    /// Всплывающая подпись бейджа: `Щ.И.Т. // уровень допуска 3: ОПЕРАТИВНИК`.
    public static func title(_ level: Int) -> String { LL("lor_008", NSNumber(value: clamped(level)), label(level), fallback: "Щ.И.Т. // уровень допуска \(clamped(level)): \(label(level))") }

    /// Подпись с пометкой режима Hail Hydra.
    public static func titleWithControl(_ f: ClearanceFactors) -> String {
        controlLost(f) ? "\(title(levelOf(f))) :: \(CONTROL_LOST)" : title(levelOf(f))
    }

    /// Строка для `/clearance`: какие реальные факторы включены. Пусто — «базовая защита».
    public static func factorsLine(_ f: ClearanceFactors) -> String {
        let on = f.enabledNames()
        return on.isEmpty ? LL("lor_009", fallback: "базовая защита") : on.joined(separator: " · ")
    }

    private static func clamped(_ level: Int) -> Int { max(1, min(MAX_LEVEL, level)) }
}

/// Реальные настройки защиты — по одному булеву на каждую; имена совпадают с Kotlin.
/// Настройки «Паранойя» в коде пока нет — это будущее состояние Hail Hydra, поэтому отдельного поля тут нет.
public struct ClearanceFactors: Hashable, Sendable {
    /// `AppSettings.killSwitch` (iOS), `VpnSettingsRepository.killSwitch` (Android), `DesktopSettings.killSwitch`.
    public var killSwitch: Bool
    /// DNS не системный: `RoutingSettings.dnsProvider != .system`.
    public var dnsLocked: Bool
    /// `RoutingSettings.ipv6 == .block`.
    public var ipv6Blocked: Bool
    /// `AppSettings.onDemand` (iOS); системный Always-on VPN + «Блокировать соединения без VPN» на Android; на ПК — `false`.
    public var strictGuard: Bool
    /// `RoutingSettings.tlsFragment != .off` — дополнительное упрочнение.
    public var tlsFragment: Bool
    /// Режим Hail Hydra (явное действие пользователя; даёт уровень 7 и «контроль потерян»).
    public var hydra: Bool

    public init(killSwitch: Bool = false, dnsLocked: Bool = false, ipv6Blocked: Bool = false,
                strictGuard: Bool = false, tlsFragment: Bool = false, hydra: Bool = false) {
        self.killSwitch = killSwitch
        self.dnsLocked = dnsLocked
        self.ipv6Blocked = ipv6Blocked
        self.strictGuard = strictGuard
        self.tlsFragment = tlsFragment
        self.hydra = hydra
    }

    /// Число включённых факторов упрочения (без `hydra`).
    public func enabledCount() -> Int {
        [killSwitch, dnsLocked, ipv6Blocked, strictGuard, tlsFragment].filter { $0 }.count
    }

    /// Названия включённых факторов — реальные настройки, без «hydra». Порядок — как в Kotlin.
    public func enabledNames() -> [String] {
        var out: [String] = []
        if killSwitch { out.append("Kill Switch") }
        if dnsLocked { out.append(LL("lor_010", fallback: "DNS закреплён")) }
        if ipv6Blocked { out.append(LL("lor_011", fallback: "IPv6 заблокирован")) }
        if strictGuard { out.append(LL("lor_012", fallback: "Always-on / строгая защита")) }
        if tlsFragment { out.append(LL("lor_013", fallback: "Фрагментация TLS")) }
        return out
    }

    /// Сборка из реальных типов настроек iOS (`RoutingSettings` / `AppSettings`) без ручных сравнений с enum.
    public static func of(killSwitch: Bool, dnsProvider: DnsProvider, ipv6Mode: Ipv6Mode, strictGuard: Bool,
                          tlsFragment: TlsFragmentMode, hydra: Bool = false) -> ClearanceFactors {
        ClearanceFactors(killSwitch: killSwitch,
                         dnsLocked: dnsProvider != .system,
                         ipv6Blocked: ipv6Mode == .block,
                         strictGuard: strictGuard,
                         tlsFragment: tlsFragment != .off,
                         hydra: hydra)
    }

    /// Из сохранённого состояния iOS: `app` — `AppSettings` (`killSwitch`, `onDemand` → `strictGuard`), `routing` — `RoutingSettings`.
    public static func of(app: AppSettings, routing: RoutingSettings, hydra: Bool = false) -> ClearanceFactors {
        of(killSwitch: app.killSwitch, dnsProvider: routing.dnsProvider, ipv6Mode: routing.ipv6,
           strictGuard: app.onDemand, tlsFragment: routing.tlsFragment, hydra: hydra)
    }
}
