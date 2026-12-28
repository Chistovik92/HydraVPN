import Foundation

/// Журнал наблюдений — чистые сборщики строк из **реальных** событий (0.8.7, слой 3.3). Полная копия `ObservationLog.kt`.
/// Все сборщики детерминированы: одинаковый ввод — одинаковая строка.
public enum ObservationLog {
    public static func stateChanged(old: String, new: String) -> String { "[SHIELD] СОСТОЯНИЕ :: \(old) → \(new)" }
    public static func subscriptionSynced(name: String, count: Int) -> String { "[QUADJET] ПОДПИСКА \"\(name)\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: \(count)" }
    public static func geoUpdated(kind: String, count: Int) -> String { "[INSIGHT] GEO-БАЗА \(kind) :: ОБНОВЛЕНА :: ЗАПИСЕЙ: \(count)" }
    public static func nodeChosen(codename: String?) -> String {
        codename == nil ? "[TVA] УЗЕЛ :: НЕ ВЫБРАН" : "[TVA] УЗЕЛ \(codename!) :: ВЫБРАН"
    }
    public static func updateChecked(channel: String, result: String) -> String { "[QUADJET] КАНАЛ ОБНОВЛЕНИЙ \(channel) :: ПРОВЕРКА :: \(result)" }

    public static func allLoreStrings() -> [String] {
        [stateChanged(old: "a", new: "b"), subscriptionSynced(name: "s", count: 1), geoUpdated(kind: "geoip", count: 1),
         nodeChosen(codename: "X"), nodeChosen(codename: nil), updateChecked(channel: "stable", result: "ok")]
    }
}
