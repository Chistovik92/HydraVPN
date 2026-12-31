import AppIntents

/// Быстрые команды Hydra в приложении «Команды» и Spotlight — аналог App Shortcuts на Android.
/// Фразы локализуются через Localizable.strings (5 языков), чтобы не было жёстко заданных en/ru.
struct HydraShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: ConnectHydraIntent(),
                    phrases: ["\(LocalizedStringResource(stringLiteral: "Connect")) \(.applicationName)"],
                    shortTitle: LocalizedStringResource(stringLiteral: "Connect"),
                    systemImageName: "lock.shield")
        AppShortcut(intent: DisconnectHydraIntent(),
                    phrases: ["\(LocalizedStringResource(stringLiteral: "Disconnect")) \(.applicationName)"],
                    shortTitle: LocalizedStringResource(stringLiteral: "Disconnect"),
                    systemImageName: "lock.open")
    }
}
