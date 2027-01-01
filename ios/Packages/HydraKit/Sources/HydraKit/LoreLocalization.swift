import Foundation

/// Локализация сюжетных/дисплейных строк HydraKit из Localizable.strings main bundle
/// (в приложении и расширении), с запасным русским текстом для unit-тестов пакета.
/// Форматы с POSIX-позициями (`%1$@`, `%2$@`, …) требуют `NSString(format:arguments:)`:
/// `String(format:arguments:)` на macOS/arm64 при них падает с SIGSEGV.
public func LL(_ key: String, _ args: CVarArg..., fallback: String = "") -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    let template = fmt == key ? fallback : fmt
    // У unit-тестов пакета нет main bundle с Localizable.strings, поэтому fmt == key
    // и подставляется fallback. В нём либо интерполяция `\(x)` (уже выполнена), либо
    // позиционный `%1$@`/`%2$@`. Форматирование нужно только для реальных каталогов.
    let needsFormat = template.contains("%@") || template.contains("%1$") || template.contains("%2$") || template.contains("%3$")
    guard needsFormat, !args.isEmpty else { return template }
    if template.contains("%1$") {
        return hydraPositionalFormat(template, args) ?? template
    }
    return String(format: template, arguments: args)
}

/// Безопасная подстановка в позиционный `%1$@ …`: `String(format:arguments:)` на macOS/arm64
/// падает с SIGSEGV на POSIX-позициях, когда аргументы передаются массивом `[CVarArg]`.
/// Для 1–5 аргументов вызываем `NSString(format:)` с variadic-параметрами.
func hydraPositionalFormat(_ template: String, _ args: [CVarArg]) -> String? {
    let fmt = template as NSString
    switch args.count {
    case 1: return NSString(format: fmt, args[0]) as String
    case 2: return NSString(format: fmt, args[0], args[1]) as String
    case 3: return NSString(format: fmt, args[0], args[1], args[2]) as String
    case 4: return NSString(format: fmt, args[0], args[1], args[2], args[3]) as String
    case 5: return NSString(format: fmt, args[0], args[1], args[2], args[3], args[4]) as String
    default: return nil
    }
}


