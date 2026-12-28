package ru.gidravpn.hydra.data.model

/**
 * Какая палитра ZOLA-OS показывается (0.8.7). Чистая функция: одна и та же логика на Android, ПК и iOS.
 *
 * Багровый режим «Hail Hydra» — вариант **только** Zola Ambient: остальные темы (Red Skull, Winter Soldier,
 * Material You) — самостоятельные, и режим их не перекрашивает. Если тема сменилась, багровый режим не рисуется,
 * но и не выключается в настройках: вернувшись на Zola, пользователь снова увидит его.
 */
object ZolaPalette {
    /** Идентификаторы тем — те же строки, что хранят платформы (`ThemeMode.name` на Android, `AppSettings.theme` на iOS). */
    const val THEME_ZOLA = "AMBIENT"

    /** Багровый вариант палитры Marvel-HYDRA (crimson-core): фон #0A0305, поверхность #1A0A0E, акцент #FF2A3C, вторичный #00E5FF. */
    const val CRIMSON_BG = 0xFF0A0305
    const val CRIMSON_SURFACE = 0xFF1A0A0E
    const val CRIMSON_ACCENT = 0xFFFF2A3C
    const val CRIMSON_SECONDARY = 0xFF00E5FF
    const val CRIMSON_DIM = 0xFF00A843

    /** Показывать багровый вариант: только тема Zola и включённый режим. */
    fun isCrimson(themeId: String, hailHydraOn: Boolean): Boolean = hailHydraOn && themeId == THEME_ZOLA

    /** Тема Zola (Ambient): только у неё есть lore-подписи и тактический терминал 0.8.7. */
    fun isZola(themeId: String): Boolean = themeId == THEME_ZOLA
}
