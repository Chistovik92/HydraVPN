import Foundation

/// «Hail Hydra» (0.8.7) — копия `HailHydra.kt`: пять касаний эмблемы включают багровый режим и **предлагают**
/// включить Kill Switch «Паранойя». Ни один переход не меняет защиту без согласия пользователя.
public enum HailHydra {
    public static let TAPS = 5

    public struct State: Equatable, Sendable {
        public var crimson: Bool
        public var paranoiaOwned: Bool
        public var dialog: Dialog
        public var taps: Int
        public init(crimson: Bool = false, paranoiaOwned: Bool = false, dialog: Dialog = .none, taps: Int = 0) {
            self.crimson = crimson; self.paranoiaOwned = paranoiaOwned; self.dialog = dialog; self.taps = taps
        }
        public var active: Bool { crimson }
        public var persistent: Persistent { Persistent(crimson: crimson, paranoiaOwned: paranoiaOwned) }
    }

    /// То, что платформа хранит между запусками; диалог и счётчик касаний — только в памяти.
    public struct Persistent: Equatable, Hashable, Sendable, Codable {
        public var crimson: Bool
        public var paranoiaOwned: Bool
        public init(crimson: Bool = false, paranoiaOwned: Bool = false) { self.crimson = crimson; self.paranoiaOwned = paranoiaOwned }
        public var state: State { State(crimson: crimson, paranoiaOwned: paranoiaOwned) }
    }

    /// Окно касаний: пять касаний должны уложиться в него.
    public static let TAP_WINDOW_MS: Int64 = 4_000

    public enum Dialog: Equatable, Sendable { case none, askEnable, askDisable }

    public enum Action: Sendable {
        case tap(killSwitchOn: Bool)
        case tapExpired
        case confirm
        case decline
        case turnOff
        /// Активационная фраза или кодовое слово в поле ввода: тот же диалог, что и пять касаний; ничего не включает само.
        case activate
    }

    public enum Effect: Equatable, Sendable { case none, enableKillSwitch, disableKillSwitch }

    public struct Transition: Equatable, Sendable {
        public let state: State
        public let effect: Effect
        public init(state: State, effect: Effect) { self.state = state; self.effect = effect }
    }

    public static func reduce(_ s: State, _ a: Action) -> Transition {
        switch a {
        case .tap:
            guard s.dialog == .none else { return Transition(state: s, effect: .none) }
            let n = s.taps + 1
            if s.crimson {
                guard n >= TAPS else { return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: s.dialog, taps: n), effect: .none) }
                if s.paranoiaOwned { return Transition(state: State(crimson: true, paranoiaOwned: true, dialog: .askDisable, taps: 0), effect: .none) }
                return Transition(state: State(crimson: false), effect: .none)
            }
            if n >= TAPS { return Transition(state: State(crimson: true, dialog: .askEnable), effect: .none) }
            return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: s.dialog, taps: n), effect: .none)
        case .tapExpired:
            if s.dialog == .none && s.taps != 0 { return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: s.dialog, taps: 0), effect: .none) }
            return Transition(state: s, effect: .none)
        case .confirm:
            switch s.dialog {
            case .askEnable: return Transition(state: State(crimson: true, paranoiaOwned: true), effect: .enableKillSwitch)
            case .askDisable: return Transition(state: State(crimson: false), effect: .disableKillSwitch)
            case .none: return Transition(state: s, effect: .none)
            }
        case .decline:
            switch s.dialog {
            case .askEnable: return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: .none, taps: s.taps), effect: .none)
            case .askDisable: return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: .none, taps: 0), effect: .none)
            case .none: return Transition(state: s, effect: .none)
            }
        case .turnOff:
            if s.paranoiaOwned && s.crimson { return Transition(state: State(crimson: s.crimson, paranoiaOwned: s.paranoiaOwned, dialog: .askDisable, taps: s.taps), effect: .none) }
            if s.crimson { return Transition(state: State(crimson: false), effect: .none) }
            return Transition(state: s, effect: .none)
        case .activate:
            guard s.dialog == .none else { return Transition(state: s, effect: .none) }
            if s.crimson { return Transition(state: State(crimson: true, paranoiaOwned: s.paranoiaOwned, dialog: .askDisable), effect: .none) }
            return Transition(state: State(crimson: true, dialog: .askEnable), effect: .none)
        }
    }
}
