import Foundation

/// Локализация сюжетных/дисплейных строк HydraKit из Localizable.strings main bundle
/// (в приложении и расширении), с запасным русским текстом для unit-тестов пакета.
/// Форматы с POSIX-позициями (`%1$@`, `%2$@`, …) требуют `NSString(format:arguments:)`:
/// `String(format:arguments:)` на macOS/arm64 при них падает с SIGSEGV.
public func LL(_ key: String, _ args: CVarArg..., fallback: String = "") -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    let template = fmt == key ? fallback : fmt
    // У unit-тестов пакета нет main bundle с Localizable.strings, поэтому fmt == key
    // и подставляется fallback. В нём либо interpolation (`\(x)`), либо обычные `%@`/`%1$@`.
    // Если интерполяция уже выполнена, вызов String(format:) с аргументами лишний и на
    // macOS/arm64 может упасть при POSIX-позициях (%1$@) — возвращаем готовую строку.
    let needsFormat = template.contains("%@") || template.contains("%1$") || template.contains("%2$") || template.contains("%3$")
    guard needsFormat, !args.isEmpty else { return template }
    if template.contains("%1$") {
        return withVaList(args) { NSString(format: template, arguments: $0) as String }
    }
    return String(format: template, arguments: args)
}


