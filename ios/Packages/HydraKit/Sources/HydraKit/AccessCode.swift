import Foundation

/// «Код доступа Щ.И.Т.» — короткий детерминированный код профиля/устройства в формате досье (0.8.7, слой 3.3).
/// Полная копия `AccessCode.kt`: тот же алфавит без `0/O` и `1/I`, те же соли и тот же FNV-1a по UTF-16 —
/// одинаковый публичный идентификатор даёт одинаковый код на iOS, Android и ПК.
///
/// Это **не** секрет и **не** ключ: на вход подаётся только публичный идентификатор установки (`HydraDevice.hwid`,
/// он же `x-hwid`). Ключи, UUID серверов, токены и пароли сюда передавать нельзя.
public enum AccessCode {
    /// 32 символа без `0`, `O`, `1`, `I`.
    public static let ALPHABET = Array("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
    public static let GROUP = 4
    public static let PREFIX = "SHIELD"
    public static let EMPTY_INPUT_CODE = "SHIELD-XXXX-XXXX"

    private static let SALT_A = "shield-access|a|"
    private static let SALT_B = "shield-access|b|"

    /// Стабильный хэш публичного идентификатора (FNV-1a, 32 бита, по UTF-16 — как `MarvelTimeline.hash`).
    public static func hashOf(_ publicInstallId: String) -> UInt32 {
        MarvelTimeline.hash(publicInstallId.trimmingCharacters(in: .whitespaces))
    }

    private static func group(_ h: UInt32) -> String {
        var v = UInt64(h)
        var out = ""
        for _ in 0..<GROUP {
            out.append(ALPHABET[Int(v % UInt64(ALPHABET.count))])
            v /= UInt64(ALPHABET.count)
        }
        return out
    }

    /// Код доступа: `SHIELD-XXXX-XXXX`. Пустой/пробельный ввод → `EMPTY_INPUT_CODE`.
    public static func of(_ publicInstallId: String) -> String {
        let s = publicInstallId.trimmingCharacters(in: .whitespaces)
        if s.isEmpty { return EMPTY_INPUT_CODE }
        let a = group(MarvelTimeline.hash(SALT_A + s))
        let b = group(MarvelTimeline.hash(SALT_B + s))
        return "\(PREFIX)-\(a)-\(b)"
    }
}
