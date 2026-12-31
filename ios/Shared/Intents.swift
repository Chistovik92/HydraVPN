import AppIntents
import HydraKit
import WidgetKit

/// Возвращает LocalizedStringResource по ключу из Localizable.strings — для AppIntents/Shortcuts,
/// где строковые литералы не проходят через L().
func LR(_ key: String) -> LocalizedStringResource { LocalizedStringResource(stringLiteral: key) }

/// Подключить / отключить Hydra — для виджета, Пункта управления и приложения «Команды»
/// (аналог ярлыков на иконке и плитки в шторке на Android).
struct ConnectHydraIntent: AppIntent {
    static var title: LocalizedStringResource = LR("ios_intent_connect_title")
    static var description = IntentDescription(LR("ios_intent_connect_desc"))

    @MainActor
    func perform() async throws -> some IntentResult {
        try await VPNController.connect(HydraStore.shared().load())
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}

struct DisconnectHydraIntent: AppIntent {
    static var title: LocalizedStringResource = LR("ios_intent_disconnect_title")

    @MainActor
    func perform() async throws -> some IntentResult {
        await VPNController.disconnect()
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}

struct ToggleHydraIntent: AppIntent {
    static var title: LocalizedStringResource = LR("ios_intent_toggle_title")

    @MainActor
    func perform() async throws -> some IntentResult {
        if await VPNController.status().isUp {
            await VPNController.disconnect()
        } else {
            try await VPNController.connect(HydraStore.shared().load())
        }
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}
