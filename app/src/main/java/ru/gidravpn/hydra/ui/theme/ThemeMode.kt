package ru.gidravpn.hydra.ui.theme

import androidx.annotation.StringRes
import ru.gidravpn.hydra.R

/**
 * Темы оформления. Значения сохраняются в DataStore по имени константы —
 * [ThemeRepository] умеет читать и старое имя EMERALD (до 0.6.1), чтобы у
 * пользователя не сбрасывался выбор при обновлении.
 */
enum class ThemeMode(@StringRes val labelRes: Int, @StringRes val descriptionRes: Int) {
    /** Основная: неоновая сетка Арнима Золы на почти чёрной зелени. */
    AMBIENT(R.string.theme_ambient, R.string.theme_ambient_desc),

    /** Монохромное прикрытие Красного Черепа с багровым ядром. */
    STEALTH(R.string.theme_stealth, R.string.theme_stealth_desc),

    /** Чисто чёрный фон операций Зимнего солдата с неоновым акцентом Золы. */
    AMOLED(R.string.theme_amoled, R.string.theme_amoled_desc),

    /** Ячейка Гидры адаптируется к обоям системы (Android 12+). */
    MATERIAL_YOU(R.string.theme_material_you, R.string.theme_material_you_desc);

    /** Доступна ли тема на этом устройстве. */
    val isSupported: Boolean
        get() = this != MATERIAL_YOU || android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
}

/** Лорные подписи мобильного терминала. Это кодовые имена, поэтому они не переводятся. */
data class MobileThemeIdentity(
    val osName: String,
    val projectName: String,
    val relayName: String,
    val tickerName: String,
)

val ThemeMode.mobileIdentity: MobileThemeIdentity
    get() = when (this) {
        ThemeMode.AMBIENT -> MobileThemeIdentity(
            osName = "HYDRA // ZOLA-OS",
            projectName = "PROJECT INSIGHT // VPN CORE",
            relayName = "TESSERACT RELAY // TG WS",
            tickerName = "TVA // EARTH-616",
        )
        ThemeMode.STEALTH -> MobileThemeIdentity(
            osName = "HYDRA // RED-SKULL-OS",
            projectName = "PROJECT SCHMIDT // VPN CORE",
            relayName = "COSMIC CUBE RELAY // TG WS",
            tickerName = "HYDRA // CRIMSON TIMELINE",
        )
        ThemeMode.AMOLED -> MobileThemeIdentity(
            osName = "HYDRA // WINTER-OS",
            projectName = "PROJECT WINTER // VPN CORE",
            relayName = "TESSERACT RELAY // TG WS",
            tickerName = "WS // EARTH-616",
        )
        ThemeMode.MATERIAL_YOU -> MobileThemeIdentity(
            osName = "HYDRA // ADAPTIVE-OS",
            projectName = "PROJECT INSIGHT // ADAPTIVE CELL",
            relayName = "TESSERACT RELAY // TG WS",
            tickerName = "TVA // ADAPTIVE TIMELINE",
        )
    }
