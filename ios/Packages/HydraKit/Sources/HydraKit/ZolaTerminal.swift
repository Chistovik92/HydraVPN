import Foundation

/// Терминал Золы — чистый обработчик команд (0.8.7, слой 3.3). Полная копия `ZolaTerminal.kt`: команды `/status`,
/// `/clearance`, `/branch`, `/hydra` собираются из реальных данных хоста (`TerminalFacts`); `/hydra` вне уровня 7
/// отвечает отказом «Радара» и возвращает `hydraRequest = true` — сигнал показать тот же явный диалог, что и после 5 тапов.
public enum ZolaTerminal {
    public static let UNKNOWN_HINT = "неизвестная команда :: /status · /clearance · /branch · /hydra"
    public static let COMMANDS: [String] = ["/status", "/clearance", "/branch", "/hydra"]
    public static let UNKNOWN_LINE = "[CORE] \(UNKNOWN_HINT)"

    public static let HYDRA_REFUSED: [String] = [
        "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
        "[SHIELD] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ТРЕБУЕТ УРОВЕНЬ 7",
    ]
    public static let HYDRA_ALREADY: [String] = [
        "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
        "[SHIELD] SHIELD CLEARANCE LEVEL 7 :: \(ShieldClearance.CONTROL_LOST)",
    ]
    public static let WINTER_ACCEPTED_LINE = "[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"
    public static let ACTIVATION_ACCEPTED_LINE = "[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"

    /// Ответ терминала: строки консоли и сигнал `hydraRequest` для хоста.
    public struct Reply: Equatable, Sendable {
        public let lines: [String]
        public let hydraRequest: Bool
        public init(lines: [String], hydraRequest: Bool = false) { self.lines = lines; self.hydraRequest = hydraRequest }
    }

    /// Реальные данные, которые хост передаёт терминалу. Ничего не выдумывается.
    public struct TerminalFacts: Hashable, Sendable {
        public var appVersion: String
        public var edition: String
        public var connectionState: String
        public var clearanceLevel: Int
        /// Вселенная `MarvelTimeline` без префикса (`616`).
        public var universe: String
        /// Кодовое имя активного узла (`ZolaLore.codeNameOfNode`, единый словарь); `nil` — узла нет.
        public var activeNodeCodename: String?
        public var updateChannel: String
        public var hydraMode: Bool
        public var factors: ClearanceFactors

        public init(appVersion: String, edition: String, connectionState: String, clearanceLevel: Int, universe: String,
                    activeNodeCodename: String?, updateChannel: String, hydraMode: Bool, factors: ClearanceFactors = ClearanceFactors()) {
            self.appVersion = appVersion
            self.edition = edition
            self.connectionState = connectionState
            self.clearanceLevel = clearanceLevel
            self.universe = universe
            self.activeNodeCodename = activeNodeCodename
            self.updateChannel = updateChannel
            self.hydraMode = hydraMode
            self.factors = factors
        }

        /// Сборка фактов из `ClearanceFactors`: уровень и `hydraMode` вычисляются автоматически, без рассинхрона.
        public static func of(appVersion: String, edition: String, connectionState: String, universe: String,
                              activeNodeCodename: String?, updateChannel: String, factors: ClearanceFactors) -> TerminalFacts {
            TerminalFacts(appVersion: appVersion, edition: edition, connectionState: connectionState,
                          clearanceLevel: ShieldClearance.levelOf(factors), universe: universe,
                          activeNodeCodename: activeNodeCodename, updateChannel: updateChannel,
                          hydraMode: factors.hydra, factors: factors)
        }
    }

    /// Обработать команду: строки для консоли + `hydraRequest`. Чистая функция.
    public static func respond(_ command: String, _ facts: TerminalFacts) -> Reply {
        let normalized = LorePhrases.normalize(command)
        if LorePhrases.isActivationPhrase(command) {
            let winter = LorePhrases.isWinterSoldierCode(command)
            return Reply(lines: facts.hydraMode ? HYDRA_ALREADY : [winter ? WINTER_ACCEPTED_LINE : ACTIVATION_ACCEPTED_LINE],
                         hydraRequest: !facts.hydraMode)
        }
        switch normalized {
        case "/status": return Reply(lines: statusLines(facts))
        case "/clearance": return Reply(lines: clearanceLines(facts))
        case "/branch": return Reply(lines: branchLines(facts))
        case "/hydra":
            if facts.hydraMode { return Reply(lines: HYDRA_ALREADY) }
            return Reply(lines: HYDRA_REFUSED, hydraRequest: true)
        default: return Reply(lines: [UNKNOWN_LINE])
        }
    }

    public static func statusLines(_ facts: TerminalFacts) -> [String] {
        [
            "[SHIELD] \(facts.edition.uppercased()) \(facts.appVersion) :: \(ShieldClearance.badge(facts.clearanceLevel)) :: \(facts.connectionState)",
            "[HEX] ХЕЛИКЕРЬЕР // \(nodeLine(facts))",
            "[INSIGHT] ПРОЕКТ: ИНСАЙТ :: НАБЛЮДЕНИЕ БЕЗ АКТИВАЦИИ",
            "[TVA] ВАРИАНТ HYDRA #\(facts.appVersion) :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН",
        ]
    }

    public static func clearanceLines(_ facts: TerminalFacts) -> [String] {
        [
            "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ \(facts.clearanceLevel)",
            "[SHIELD] \(ShieldClearance.title(facts.clearanceLevel))",
            "[SHIELD] ВКЛЮЧЕНО :: \(ShieldClearance.factorsLine(facts.factors))",
            "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: \(facts.clearanceLevel >= 7 ? "ОТКРЫТ" : "ОГРАНИЧЕН")",
        ]
    }

    public static func branchLines(_ facts: TerminalFacts) -> [String] {
        let branch = facts.updateChannel.uppercased()
        return [
            "[TVA] TIMELINE: EARTH-\(facts.universe) :: ВАРИАНТ HYDRA #\(facts.appVersion) :: ВЕТКА \(branch)",
            "[TVA] ВЕТКА \(branch) :: КАНАЛ ОБНОВЛЕНИЙ: \(facts.updateChannel)",
            "[QUADJET] КВАДЖЕТ-КАНАЛ :: \(branch) :: \(facts.hydraMode ? "ПЕРЕХВАЧЕН" : "ЗАЩИЩЁН")",
        ]
    }

    private static func nodeLine(_ facts: TerminalFacts) -> String {
        facts.activeNodeCodename.map { "УЗЕЛ \($0) :: \(facts.connectionState)" } ?? "УЗЕЛ НЕ ВЫБРАН"
    }
}
