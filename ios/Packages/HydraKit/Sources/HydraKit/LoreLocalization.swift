import Foundation

/// `%@` и `%1$@` читают из `CVarArg` объектный указатель. Целые значения приходят как скаляры
/// (`Int`, `Int32`, `UInt`, …), поэтому без приведения к `NSNumber` форматирование падает с SIGSEGV.
func hydraObjectArgs(_ args: [CVarArg]) -> [CVarArg] {
    args.map { arg in
        switch arg {
        case let v as Int: return NSNumber(value: v)
        case let v as Int8: return NSNumber(value: v)
        case let v as Int16: return NSNumber(value: v)
        case let v as Int32: return NSNumber(value: v)
        case let v as Int64: return NSNumber(value: v)
        case let v as UInt: return NSNumber(value: v)
        case let v as UInt8: return NSNumber(value: v)
        case let v as UInt16: return NSNumber(value: v)
        case let v as UInt32: return NSNumber(value: v)
        case let v as UInt64: return NSNumber(value: v)
        case let v as Float: return NSNumber(value: v)
        case let v as Double: return NSNumber(value: v)
        case let v as Bool: return NSNumber(value: v)
        default: return arg
        }
    }
}

/// Безопасная подстановка в `%@`/`%1$@ …`: `String(format:arguments:)` на macOS/arm64
/// падает с SIGSEGV на POSIX-позициях при передаче массива `[CVarArg]`.
/// Для 1–5 аргументов вызываем `NSString(format:)` с variadic-параметрами.
func hydraFormat(_ template: String, _ rawArgs: [CVarArg]) -> String? {
    let args = hydraObjectArgs(rawArgs)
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

/// Локализация сюжетных/дисплейных строк HydraKit из Localizable.strings main bundle
/// (в приложении и расширении), с запасным русским текстом для unit-тестов пакета.
public func LL(_ key: String, _ args: CVarArg..., fallback: String = "") -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    let template = fmt == key ? fallback : fmt
    // У unit-тестов пакета нет main bundle с Localizable.strings, поэтому fmt == key
    // и подставляется fallback. В нём либо интерполяция `\(x)` (уже выполнена), либо
    // позиционный `%1$@`/`%2$@`. Форматирование нужно только для реальных каталогов.
    let needsFormat = template.contains("%@") || template.contains("%1$") || template.contains("%2$") || template.contains("%3$")
    guard needsFormat, !args.isEmpty else { return template }
    return hydraFormat(template, args) ?? template
}
