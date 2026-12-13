package ru.gidravpn.hydra.data.model

/**
 * «TIMELINE: EARTH-…» — подпись выбранного сервера в стиле TVA (0.8.6-a2).
 *
 * Раньше номер вселенной был одним и тем же для любого сервера. Теперь каждый сервер — своя вселенная.
 * Номер устойчив (тот же сервер — та же вселенная после перезапуска и повторного импорта), потому что считается
 * не от `id` базы и не от позиции в списке, а от «протокол + адрес + порт + учётные данные».
 *
 * Earth-616 (основная вселенная Marvel) серверам не достаётся: это подпись приложения без выбранного сервера.
 */
object MarvelTimeline {
    /** Известные вселенные Marvel; серверам достаются по кругу. */
    val UNIVERSES: List<String> = listOf(
        "1610",   // Ultimate
        "6160",   // Ultimate Universe (2023)
        "9997",   // Earth X
        "928",    // Marvel 2099
        "295",    // Age of Apocalypse
        "982",    // MC2
        "712",    // Squadron Supreme
        "1218",   // New Universe
        "199999", // MCU
        "96283",  // фильмы Сэма Рэйми о Человеке-пауке
        "58163",  // House of M
        "8311",   // Larval Earth
        "1048",   // Spider-Man (игры Insomniac)
    )

    const val DEFAULT = "616"

    /** Устойчивый ключ сервера: не зависит от `id`, имени и позиции в списке. */
    fun keyOf(p: ServerProfile): String =
        "${p.protocolId.lowercase()}|${p.address.trim().lowercase()}|${p.port}|${p.uuidOrPassword.trim()}"

    /** Устойчивый хэш (FNV-1a, 32 бита) — одинаковый на всех платформах. */
    internal fun hash(s: String): Long {
        var h = 0x811c9dc5u
        for (ch in s) {
            h = (h xor ch.code.toUInt()) * 0x01000193u
        }
        return h.toLong()
    }

    /** Номер вселенной сервера. */
    /** Номер вселенной сервера; без сервера — `616` (одна функция: nullability не меняет JVM-сигнатуру). */
    fun earthOf(p: ServerProfile?): String = if (p == null) DEFAULT else UNIVERSES[(hash(keyOf(p)) % UNIVERSES.size.toLong()).toInt()]

    /** Подпись для строки состояния: `EARTH-1610`; без сервера — `EARTH-616`. */
    fun labelOf(p: ServerProfile?): String = "EARTH-" + earthOf(p)
}
