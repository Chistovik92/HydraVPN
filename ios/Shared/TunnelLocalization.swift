import Foundation

/// Локализация сообщений туннельных расширений (нет доступа к L() из Shared/VPNController.swift
/// при сборке appex): читает Localizable.strings из main bundle расширения.
func TL(_ key: String, _ args: CVarArg...) -> String {
    let fmt = NSLocalizedString(key, bundle: .main, comment: "")
    return args.isEmpty ? fmt : String(format: fmt, arguments: args)
}
