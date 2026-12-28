import Foundation

/// Единая нормализация текста ссылки перед разбором (0.8.7) — порт `LinkText.kt` (:shared, Android и ПК).
/// Все пути импорта — камера, QR из фото, `onOpenURL`, буфер, поле ввода, файл — проходят через
/// `normalize`, поэтому одна и та же ссылка открывается одинаково на всех платформах.
///
/// Что снимается: пробелы и переносы по краям, BOM, обёртки `<…>`, `«…»`, `"…"`, `'…'` (мессенджеры и
/// почтовые клиенты оборачивают ссылки). Схема приводится к нижнему регистру — `HYDRA://CRYPT1/…`
/// читается как `hydra://crypt1/…`. Регистр остальной части не трогается: base64url-полезная нагрузка
/// `crypt1` и токены подписок регистрозависимы.
public enum LinkText {

    private static let wrapping: [(String, String)] = [("<", ">"), ("«", "»"), ("\"", "\""), ("'", "'")]

    /// Схема до `://` в нижнем регистре; nil — если `://` нет или до него не схема (пробел, `:` и т. п.):
    /// например, в фразе «See HTTPS://a.com» слово See схемой не считается, текст не меняется.
    public static func schemeOf(_ text: String) -> String? {
        guard let sep = text.range(of: "://") else { return nil }
        let s = String(text[..<sep.lowerBound]).lowercased()
        return s.range(of: "^[a-z][a-z0-9+.-]*$", options: .regularExpression) != nil ? s : nil
    }

    public static func normalize(_ raw: String) -> String {
        var t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.hasPrefix("\u{FEFF}") { t.removeFirst(); t = t.trimmingCharacters(in: .whitespacesAndNewlines) }
        var again = true
        while again {
            again = false
            // BOM мог остаться внутри обёртки — `<\u{FEFF}hydra://…>`
            if t.hasPrefix("\u{FEFF}") { t.removeFirst(); t = t.trimmingCharacters(in: .whitespacesAndNewlines) }
            for (open, close) in wrapping where t.count >= 2 && t.hasPrefix(open) && t.hasSuffix(close) {
                t = String(t.dropFirst().dropLast()).trimmingCharacters(in: .whitespacesAndNewlines)
                again = true
            }
        }
        guard let scheme = schemeOf(t), let sep = t.range(of: "://") else { return t }
        let original = String(t[..<sep.lowerBound])
        if original == scheme { return t }
        return scheme + String(t[sep.lowerBound...])
    }

    /// true — после нормализации это ссылка нашей схемы `hydra://`.
    public static func isHydra(_ raw: String) -> Bool { schemeOf(normalize(raw)) == HydraCryptLink.scheme }

    /// Ссылка `hydra://…` из любого внешнего источника (URL из `onOpenURL`, аргумент запуска), или nil.
    public static func hydra(from raw: String) -> String? {
        let t = normalize(raw)
        return schemeOf(t) == HydraCryptLink.scheme ? t : nil
    }
}
