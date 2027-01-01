package ru.gidravpn.hydra.desktop.i18n

import ru.gidravpn.hydra.i18n.Strings as SharedStrings

/** Обёртка над общим каталогом [SharedStrings]: language из настроек или язык системы. */
object Strings {
    val lang: String get() = SharedStrings.lang

    fun setOverride(lang: String?) = SharedStrings.setOverride(lang)

    fun tr(lang: String, key: String, fallback: String): String = SharedStrings.tr(lang, key, fallback)

    fun tr(key: String, fallback: String): String = SharedStrings.tr(key, fallback)

    fun t(key: String, fallback: String, vararg args: Any?): String = SharedStrings.t(key, fallback, *args)

    fun keys(lang: String): Set<String> = SharedStrings.keys(lang)
}
