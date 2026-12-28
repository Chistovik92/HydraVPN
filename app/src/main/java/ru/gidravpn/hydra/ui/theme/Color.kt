package ru.gidravpn.hydra.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/** Набор цветовых токенов темы — общий для всех экранов. */
data class HydraPalette(
    val bg: Color,
    val surface: Color,
    val surfaceDim: Color,
    val cardBg: Color,
    val inputBg: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentSecondary: Color,
    val betaAccent: Color,
    val success: Color,
    val danger: Color,
)

/**
 * Zola Ambient — основная тема: неоновая сетка цифрового сознания Арнима Золы.
 * Палитра Marvel-HYDRA: #030604, #08110B, #00FF66, #00A843, #FF2A3C, #00E5FF.
 */
val AmbientPalette = HydraPalette(
    bg = Color(0xFF030604),
    surface = Color(0xFF08110B),
    surfaceDim = Color(0xCC08110B),
    cardBg = Color(0x6608110B),
    inputBg = Color(0xCC030604),
    border = Color(0x3800FF66),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    accent = Color(0xFF00FF66),
    accentSecondary = Color(0xFF00E5FF),
    betaAccent = Color(0xFF00A843),
    success = Color(0xFF00FF66),
    danger = Color(0xFFFF2A3C),
)

/**
 * Monochrome Stealth — монохромная тема с багровым ядром. Значения сняты с
 * макета `hydra_vpn_monochrome_all_tabs.html` (crimson-core / crimson-bright).
 * Изумрудный здесь остаётся только как сигнал «всё хорошо» (успех, быстрый пинг).
 */
val StealthPalette = HydraPalette(
    bg = Color(0xFF06080A),
    surface = Color(0xFF12161A),
    surfaceDim = Color(0xCC12161A),
    cardBg = Color(0x6612161A),
    inputBg = Color(0xCC06080A),
    border = Color(0x40C5162E),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    accent = Color(0xFFFF3B56),
    accentSecondary = Color(0xFF38BDF8),
    betaAccent = Color(0xFFFF3B56),
    success = Color(0xFF00E599),
    danger = Color(0xFFEF4444),
)

val LocalHydraPalette = compositionLocalOf { AmbientPalette }

/**
 * ZOLA-OS (0.8.7): в каком режиме рисуется Zola-терминал. `null` — тема не Zola (Red Skull, Winter Soldier,
 * Material You): lore-подписи 0.8.7, «две головы», консоль и Hail Hydra в них не показываются.
 */
data class ZolaMode(val crimson: Boolean)

val LocalZolaMode = compositionLocalOf<ZolaMode?> { null }

// Пороговые цвета пинга — одинаковы в обеих темах (как в макетах).
val PingFast = Color(0xFF00E599)
val PingMed = Color(0xFFEAB308)
val PingSlow = Color(0xFFF97316)

/** Багровое ядро Marvel-Hydra — заливки тревожных плашек и колец. */
val CrimsonCore = Color(0xFFC5162E)

// Ниже — совместимость с существующими экранами: те же имена, что и раньше,
// но теперь читают текущую палитру, поэтому переключение темы подхватывается
// автоматически везде, где эти токены уже используются.
val Bg: Color @Composable get() = LocalHydraPalette.current.bg
val Surface: Color @Composable get() = LocalHydraPalette.current.surface
val SurfaceDim: Color @Composable get() = LocalHydraPalette.current.surfaceDim
val CardBg: Color @Composable get() = LocalHydraPalette.current.cardBg
val InputBg: Color @Composable get() = LocalHydraPalette.current.inputBg
val Border: Color @Composable get() = LocalHydraPalette.current.border

val TextPrimary: Color @Composable get() = LocalHydraPalette.current.textPrimary
val TextSecondary: Color @Composable get() = LocalHydraPalette.current.textSecondary
val TextMuted: Color @Composable get() = LocalHydraPalette.current.textMuted

val AccentCyan: Color @Composable get() = LocalHydraPalette.current.accent
val AccentIndigo: Color @Composable get() = LocalHydraPalette.current.accentSecondary
val AccentViolet: Color @Composable get() = LocalHydraPalette.current.betaAccent

val Success: Color @Composable get() = LocalHydraPalette.current.success
val Danger: Color @Composable get() = LocalHydraPalette.current.danger

/**
 * AMOLED — тот же изумрудный акцент, но фон и поверхности чисто чёрные: на OLED
 * такие пиксели физически выключены (экономия батареи, максимальный контраст).
 */
val AmoledPalette = AmbientPalette.copy(
    bg = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceDim = Color(0xCC000000),
    cardBg = Color(0x660A0F11),
    inputBg = Color(0xFF000000),
)

/**
 * Zola Crimson — багровый режим «Hail Hydra» (0.8.7): тот же Zola Ambient, но с багровым ядром
 * (`#FF2A3C` из палитры Marvel-HYDRA) вместо изумрудного. Только оформление: значения — `ZolaPalette.CRIMSON_*`
 * из общего модуля, чтобы Android, ПК и iOS показывали один и тот же багровый режим.
 */
val CrimsonPalette = AmbientPalette.copy(
    bg = Color(0xFF0A0305),
    surface = Color(0xFF1A0A0E),
    surfaceDim = Color(0xCC1A0A0E),
    cardBg = Color(0x661A0A0E),
    inputBg = Color(0xCC0A0305),
    border = Color(0x47FF2A3C),
    accent = Color(0xFFFF2A3C),
    accentSecondary = Color(0xFF00E5FF),
    betaAccent = Color(0xFF00A843),
    success = Color(0xFF00E599),
    danger = Color(0xFFFF2A3C),
)
