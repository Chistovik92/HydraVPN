package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.i18n.tr

/**
 * Темы и иконки — те же, что в Android-приложении (0.7.9): палитры сняты с
 * `app/.../ui/theme/Color.kt`, иконки отрисованы из тех же векторов adaptive-icon
 * (`app/src/main/res/drawable/ic_launcher_*`). Material You на ПК нет — системной
 * палитры обоев здесь не существует, как и на Android до 12-й версии.
 */
enum class AppTheme(val title: String, val description: String) {
    AMBIENT("Hydra Ambient", tr("se33ba15beb")),
    STEALTH("Monochrome Stealth", tr("s30078efcfa")),
    AMOLED("AMOLED", tr("s7ed4f4fd8e"));

    companion object {
        fun of(name: String?): AppTheme = entries.firstOrNull { it.name == name } ?: AMBIENT
    }
}

/** Иконка окна, панели задач и трея — как «Иконка приложения» на Android. */
enum class AppIcon(val title: String) {
    FOLLOW_THEME(tr("s46906d1bde")),
    AMBIENT(tr("s848d8fece1")),
    STEALTH(tr("s4a5b0f6d4e")),
    OCEAN(tr("sfa58852bac")),
    AMBER(tr("s702e03be1e")),
    HYDRA_ONE(tr("secf97f964d")),
    HYDRA_TWO(tr("s7b0b845cd9")),
    HYDRA_THREE(tr("sb017a117de"));

    /** Ресурс PNG; «как у темы»: Stealth → багровая, остальные → изумрудная (так же на Android). */
    fun resource(theme: AppTheme): String {
        val v = if (this == FOLLOW_THEME) (if (theme == AppTheme.STEALTH) STEALTH else AMBIENT) else this
        return "/icons/${v.name.lowercase()}.png"
    }

    /**
     * Походит ли вариант теме (0.8.5): багровые — только Stealth, изумрудные — AMBIENT и AMOLED. Варианты «Гидра»
     * показаны всегда. Показ ничего не навязывает: сохранённый выбор применяется, даже если тема потом сменилась.
     */
    fun match(theme: AppTheme): Boolean = when (this) {
        FOLLOW_THEME, HYDRA_ONE, HYDRA_TWO, HYDRA_THREE -> true
        STEALTH -> theme == AppTheme.STEALTH
        AMBIENT, OCEAN, AMBER -> theme != AppTheme.STEALTH
    }

    companion object {
        fun of(name: String?): AppIcon = entries.firstOrNull { it.name == name } ?: FOLLOW_THEME
    }
}

/** Цвета темы в виде 0xAARRGGBB — общие для Compose-клиента и Hydra Classic (Swing). */
data class ThemeColors(
    val bg: Long, val surface: Long, val surfaceVariant: Long,
    val text: Long, val textSecondary: Long,
    val accent: Long, val onAccent: Long, val accentSecondary: Long,
    val danger: Long, val warn: Long,
)

fun AppTheme.colors(): ThemeColors = when (this) {
    AppTheme.AMBIENT -> ThemeColors(
        bg = 0xFF030604, surface = 0xFF08110B, surfaceVariant = 0xFF0D1B12,
        text = 0xFFE0F2E5, textSecondary = 0xFF94B8A0,
        accent = 0xFF00FF66, onAccent = 0xFF00200B, accentSecondary = 0xFF00E5FF,
        danger = 0xFFEF4444, warn = 0xFFEAB308,
    )
    AppTheme.STEALTH -> ThemeColors(
        bg = 0xFF06080A, surface = 0xFF12161A, surfaceVariant = 0xFF1B2026,
        text = 0xFFF8FAFC, textSecondary = 0xFF94A3B8,
        accent = 0xFFFF3B56, onAccent = 0xFF2A0006, accentSecondary = 0xFF38BDF8,
        danger = 0xFFEF4444, warn = 0xFFEAB308,
    )
    AppTheme.AMOLED -> ThemeColors(
        bg = 0xFF000000, surface = 0xFF000000, surfaceVariant = 0xFF111A1D,
        text = 0xFFFFFFFF, textSecondary = 0xFFCBD5E1,
        accent = 0xFF00E599, onAccent = 0xFF00281A, accentSecondary = 0xFF38BDF8,
        danger = 0xFFEF4444, warn = 0xFFEAB308,
    )
}
