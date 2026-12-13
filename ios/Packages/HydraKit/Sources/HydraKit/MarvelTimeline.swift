import Foundation

/// «TIMELINE: EARTH-…» — подпись выбранного сервера в стиле TVA (0.8.6-a2). Полная копия `MarvelTimeline.kt`:
/// тот же ключ («протокол|адрес|порт|учётные данные») и тот же хэш — сервер получает одну и ту же вселенную на iOS и на Android.
/// Earth-616 остаётся подписью приложения без выбранного сервера.
public enum MarvelTimeline {
    /// Известные вселенные Marvel; серверам достаются по кругу. Порядок — как в Kotlin.
    public static let UNIVERSES: [String] = [
        "1610", "6160", "9997", "928", "295", "982", "712", "1218", "199999", "96283", "58163", "8311", "1048",
    ]
    public static let DEFAULT = "616"

    /// Устойчивый ключ сервера: не зависит от `id`, имени и позиции в списке.
    public static func keyOf(_ p: ServerProfile) -> String {
        "\(p.protocolId.lowercased())|\(p.address.trimmingCharacters(in: .whitespaces).lowercased())|\(p.port)|\(p.uuidOrPassword.trimmingCharacters(in: .whitespaces))"
    }

    /// FNV-1a, 32 бита, по кодовым единицам UTF-16 — как `MarvelTimeline.hash` в Kotlin.
    public static func hash(_ s: String) -> UInt32 {
        var h: UInt32 = 0x811c9dc5
        for unit in s.utf16 {
            h = (h ^ UInt32(unit)) &* 0x01000193
        }
        return h
    }

    /// Номер вселенной сервера.
    public static func earthOf(_ p: ServerProfile) -> String {
        UNIVERSES[Int(hash(keyOf(p)) % UInt32(UNIVERSES.count))]
    }

    /// Номер для строки состояния: `1610`; без сервера — `616`.
    public static func earthOf(_ p: ServerProfile?) -> String { p.map(earthOf) ?? DEFAULT }

    /// Подпись для строки состояния: `EARTH-1610`; без сервера — `EARTH-616`.
    public static func labelOf(_ p: ServerProfile?) -> String { "EARTH-" + earthOf(p) }
}
