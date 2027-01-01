package ru.gidravpn.hydra.desktop.i18n

/**
 * Язык интерфейса Hydra на ПК (0.8.7-b): System / en / ru / uk / fa / zh.
 * Хранится в `hydra.json` как `language`; при System берётся язык системы.
 * Названия языков в списке выбора отображаются на их родном языке и не переводятся.
 */
enum class AppLang(val tag: String, val label: String) {
    SYSTEM("system", "System / Системный"),
    EN("en", "English"),
    RU("ru", "Русский"),
    UK("uk", "Українська"),
    FA("fa", "فارسی"),
    ZH("zh", "简体中文");

    /** Код каталога общих строк; при SYSTEM — null, чтобы Strings брал язык системы. */
    val pref: String? get() = if (this == SYSTEM) null else tag

    companion object {
        fun fromPref(value: String?): AppLang = when (value.orEmpty().lowercase().substringBefore('-').substringBefore('_')) {
            "en" -> EN
            "ru" -> RU
            "uk" -> UK
            "fa" -> FA
            "zh" -> ZH
            else -> SYSTEM
        }
    }
}
