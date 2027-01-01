import Foundation

/// Локализация сюжетных/дисплейных строк HydraKit из Localizable.strings main bundle
/// (в приложении и расширении), с запасным русским текстом для unit-тестов пакета.
/// Форматы с POSIX-позициями (`%1$@`, `%2$@`, …) требуют `NSString(format:arguments:)`:
/// `String(format:arguments:)` на macOS/arm64 при них падает с SIGSEGV.
public func LL(_ key: String, _ args: CVarArg..., fallback: String = "") -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    let template = fmt == key ? fallback : fmt
    if args.isEmpty { return template }
    let ns = template as NSString
    if ns.range(of: "%1$").location != NSNotFound {
        return withVaList(args) { NSString(format: template, arguments: $0) as String }
    }
    return String(format: template, arguments: args)
}

