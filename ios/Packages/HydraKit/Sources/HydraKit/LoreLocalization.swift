import Foundation

/// Локализация сюжетных/дисплейных строк HydraKit из Localizable.strings main bundle
/// (в приложении и расширении), с запасным русским текстом для unit-тестов пакета.
public func LL(_ key: String, _ args: CVarArg..., fallback: String = "") -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    let template = fmt == key ? fallback : fmt
    return args.isEmpty ? template : String(format: template, arguments: args)
}
