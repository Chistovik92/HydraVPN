package ru.gidravpn.hydra.i18n

/**
 * Каталог переводов Общего ядра (shared) и Desktop для 5 языков: en / ru / uk / fa / zh.
 * Ключ — краткий идентификатор; [RU] — исходный русский текст (fallback), если перевода нет.
 * Файлы `/i18n/<lang>.properties` лежат в ресурсах commonMain и доступны и Desktop, и Android.
 * Подстановки `{0}`, `{1}`, … заменяются в [t] без экранирования кавычек.
 *
 * JVM 11-совместимо (Hydra Classic), без Android-ресурсов и без внешних зависимостей.
 */
object Strings {
    private val langs = listOf("en", "ru", "uk", "fa", "zh")
    private val catalogs: Map<String, Map<String, String>> = langs.associateWith { lang ->
        load("/i18n/$lang.properties")
    }

    @Volatile
    private var overrideLang: String? = null

    /** Текущий язык: явный выбор в настройках или язык системы (`hydra.lang` / `HYDRA_LANG`). */
    val lang: String
        get() = overrideLang
            ?: normalize(System.getProperty("hydra.lang") ?: System.getenv("HYDRA_LANG")
                ?: java.util.Locale.getDefault().language)

    /** null — язык системы. */
    fun setOverride(lang: String?) {
        synchronized(this) { overrideLang = lang?.let(::normalize) }
    }

    fun normalize(tag: String?): String = when (tag.orEmpty().lowercase().substringBefore('-').substringBefore('_')) {
        "ru", "uk", "fa", "zh" -> tag.orEmpty().lowercase().substringBefore('-').substringBefore('_')
        else -> "en"
    }

    fun tr(lang: String, key: String, fallback: String): String =
        catalogs[normalize(lang)]?.get(key) ?: fallback

    fun tr(key: String, fallback: String): String = tr(lang, key, fallback)

    fun t(key: String, fallback: String, vararg args: Any?): String {
        var out = tr(key, fallback)
        args.forEachIndexed { i, v -> out = out.replace("{$i}", v?.toString() ?: "") }
        return out
    }

    fun keys(lang: String): Set<String> = catalogs.getValue(normalize(lang)).keys

    private fun load(resource: String): Map<String, String> {
        val stream = Strings::class.java.getResourceAsStream(resource) ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val k = line.substring(0, eq).trim()
                val v = line.substring(eq + 1).trim().replace("\\n", "\n")
                map[k] = v
            }
        }
        return map
    }
}

/** Короткий алиас: [tr] возвращает перевод по ключу или исходный русский текст из каталога. */
fun tr(key: String, fallback: String): String = Strings.tr(key, fallback)
fun tr(key: String): String = Strings.tr(key, "")
fun t(key: String, fallback: String, vararg args: Any?): String = Strings.t(key, fallback, *args)
