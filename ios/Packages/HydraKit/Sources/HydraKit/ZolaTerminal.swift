import Foundation

/// Терминал Золы — чистый обработчик команд (0.8.7, слой 3.3). Полная копия `ZolaTerminal.kt`: команды `/status`,
/// `/clearance`, `/branch`, `/hydra` собираются из реальных данных хоста (`TerminalFacts`); `/hydra` вне уровня 7
/// отвечает отказом «Радара» и возвращает `hydraRequest = true` — сигнал показать тот же явный диалог, что и после 5 тапов.
public enum ZolaTerminal {
    public static let UNKNOWN_HINT = LL("lor_014", fallback: "неизвестная команда :: /status · /clearance · /branch · /hydra")
    public static let COMMANDS: [String] = ["/status", "/clearance", "/branch", "/hydra"]
    public static let UNKNOWN_LINE = "[CORE] \(UNKNOWN_HINT)"

    public static let HYDRA_REFUSED: [String] = [
        LL("lor_015", fallback: "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН"),
        LL("lor_016", fallback: "[SHIELD] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ТРЕБУЕТ УРОВЕНЬ 7"),
    ]
    public static let HYDRA_ALREADY: [String] = [
        LL("lor_017", fallback: "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН"),
        "[SHIELD] SHIELD CLEARANCE LEVEL 7 :: \(ShieldClearance.CONTROL_LOST)",
    ]
    public static let WINTER_ACCEPTED_LINE = LL("lor_018", fallback: "[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ")
    public static let ACTIVATION_ACCEPTED_LINE = LL("lor_019", fallback: "[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ")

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
            LL("lor_020", nodeLine(facts), fallback: "[HEX] ХЕЛИКЕРЬЕР // %@"),
            LL("lor_021", fallback: "[INSIGHT] ПРОЕКТ: ИНСАЙТ :: НАБЛЮДЕНИЕ БЕЗ АКТИВАЦИИ"),
            LL("lor_022", facts.appVersion, fallback: "[TVA] ВАРИАНТ HYDRA #%@ :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН"),
        ]
    }

    public static func clearanceLines(_ facts: TerminalFacts) -> [String] {
        [
            LL("lor_023", NSNumber(value: facts.clearanceLevel), fallback: "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ %@"),
            "[SHIELD] \(ShieldClearance.title(facts.clearanceLevel))",
            LL("lor_024", ShieldClearance.factorsLine(facts.factors), fallback: "[SHIELD] ВКЛЮЧЕНО :: %@"),
            LL("lor_025", facts.clearanceLevel >= 7 ? LL("lor_063", fallback: "ОТКРЫТ") : LL("lor_064", fallback: "ОГРАНИЧЕН"), fallback: "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: %@"),
        ]
    }

    public static func branchLines(_ facts: TerminalFacts) -> [String] {
        let branch = facts.updateChannel.uppercased()
        return [
            LL("ios_tva_timeline", facts.universe, facts.appVersion, branch, fallback: "[TVA] TIMELINE: EARTH-%1$@ :: ВАРИАНТ HYDRA #%2$@ :: ВЕТКА %3$@"),
            LL("lor_027", branch, facts.updateChannel, fallback: "[TVA] ВЕТКА %@ :: КАНАЛ ОБНОВЛЕНИЙ: %@"),
            LL("lor_028", branch, facts.hydraMode ? LL("lor_065", fallback: "ПЕРЕХВАЧЕН") : LL("lor_066", fallback: "ЗАЩИЩЁН"), fallback: "[QUADJET] КВАДЖЕТ-КАНАЛ :: %@ :: %@"),
        ]
    }

    private static func nodeLine(_ facts: TerminalFacts) -> String {
        facts.activeNodeCodename.map { LL("lor_029", $0, facts.connectionState, fallback: "УЗЕЛ %@ :: %@") } ?? LL("lor_030", fallback: "УЗЕЛ НЕ ВЫБРАН")
    }
}
