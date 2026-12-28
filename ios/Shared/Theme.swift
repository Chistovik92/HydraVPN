import SwiftUI

/// Палитры Marvel-HYDRA — аналог Android ui/theme/Color.kt. Ambient повторяет
/// неоновую сетку Арнима Золы; Stealth и AMOLED сохраняют самостоятельные фоны.
enum HydraTheme: String, CaseIterable, Identifiable {
    case ambient = "AMBIENT", stealth = "STEALTH", amoled = "AMOLED"
    var id: String { rawValue }

    var bg: Color {
        switch self {
        case .ambient: Color(red: 3.0 / 255.0, green: 6.0 / 255.0, blue: 4.0 / 255.0) // #030604
        case .stealth: Color(red: 0.035, green: 0.035, blue: 0.039)
        case .amoled: .black
        }
    }
    var card: Color {
        switch self {
        case .ambient: Color(red: 8.0 / 255.0, green: 17.0 / 255.0, blue: 11.0 / 255.0).opacity(0.85) // #08110B
        case .stealth: Color(red: 0.07, green: 0.086, blue: 0.10).opacity(0.85)
        case .amoled: Color(white: 0.06)
        }
    }
    var accent: Color {
        switch self {
        case .ambient, .amoled: Color(red: 0, green: 1, blue: 0.4) // #00FF66
        case .stealth: Color(red: 1, green: 59.0 / 255.0, blue: 86.0 / 255.0) // #FF3B56
        }
    }
    var secondary: Color {
        switch self {
        case .ambient, .amoled: Color(red: 0, green: 229.0 / 255.0, blue: 1) // #00E5FF
        case .stealth: Color(red: 56.0 / 255.0, green: 189.0 / 255.0, blue: 248.0 / 255.0) // #38BDF8
        }
    }
    var border: Color { accent.opacity(0.24) }
    var input: Color {
        switch self {
        case .ambient: Color(red: 3.0 / 255.0, green: 10.0 / 255.0, blue: 6.0 / 255.0)
        case .stealth: Color(white: 0.055)
        case .amoled: Color(white: 0.035)
        }
    }
    var terminalText: Color { Color(red: 0.88, green: 0.95, blue: 0.90) }
    var osName: String {
        switch self {
        case .ambient: "HYDRA // ZOLA-OS"
        case .stealth: "HYDRA // RED-SKULL-OS"
        case .amoled: "HYDRA // WINTER-OS"
        }
    }
    var projectName: String {
        switch self {
        case .ambient: "PROJECT INSIGHT // VPN CORE"
        case .stealth: "PROJECT SCHMIDT // VPN CORE"
        case .amoled: "PROJECT WINTER // VPN CORE"
        }
    }
    var relayName: String {
        switch self {
        case .stealth: "COSMIC CUBE RELAY // TG WS"
        case .ambient, .amoled: "TESSERACT RELAY // TG WS"
        }
    }
    var tickerName: String {
        switch self {
        case .ambient: "TVA // TIMELINE"
        case .stealth: "HYDRA // CRIMSON TIMELINE"
        case .amoled: "WS // TIMELINE"
        }
    }
    var labelKey: String {
        switch self {
        case .ambient: "theme_ambient"
        case .stealth: "theme_stealth"
        case .amoled: "theme_amoled"
        }
    }
    var descriptionKey: String { "\(labelKey)_desc" }

    /// 0.8.7: багровый режим «Hail Hydra» — вариант только Ambient (Zola); остальные темы он не перекрашивает.
    func crimson(_ on: Bool) -> HydraTheme? { on && self == .ambient ? .ambient : nil }
}

/// Палитра багрового режима ZOLA-OS (0.8.7) — те же значения, что `ZolaPalette.CRIMSON_*` в Kotlin.
enum ZolaCrimson {
    static let bg = Color(red: 10.0 / 255.0, green: 3.0 / 255.0, blue: 5.0 / 255.0) // #0A0305
    static let card = Color(red: 26.0 / 255.0, green: 10.0 / 255.0, blue: 14.0 / 255.0).opacity(0.85) // #1A0A0E
    static let accent = Color(red: 1, green: 42.0 / 255.0, blue: 60.0 / 255.0) // #FF2A3C
    static let secondary = Color(red: 0, green: 229.0 / 255.0, blue: 1) // #00E5FF
    static let dim = Color(red: 0, green: 168.0 / 255.0, blue: 67.0 / 255.0) // #00A843
    static let border = accent.opacity(0.28)
    static let input = Color(red: 13.0 / 255.0, green: 4.0 / 255.0, blue: 6.0 / 255.0)
}

extension Color {
    static let hydraMuted = Color(white: 0.55)
    static let hydraDanger = Color(red: 1, green: 42.0 / 255.0, blue: 60.0 / 255.0) // #FF2A3C
    static let hydraWarn = Color(red: 0.98, green: 0.72, blue: 0.2)
}
