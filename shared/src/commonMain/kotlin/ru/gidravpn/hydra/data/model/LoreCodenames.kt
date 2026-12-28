package ru.gidravpn.hydra.data.model

/**
 * Кодовые имена из расширенного канона (0.8.7, слой 3.3) — только новые имена, которых нет в слое 3.2:
 * `HELICARRIER`, `TRISKELION`, `QUADJET-CHANNEL`, `SECTOR-LEHIGH`, `CAMP-LEHIGH-NJ`, `OUTPOST-616`.
 *
 * Имя присваивается **реально существующему** серверу/каналу: детерминированный хэш от реального идентификатора
 * (адрес/идентификатор сервера), без случайности на каждом кадре. Вымышленных узлов нет — без идентификатора
 * имени нет (`null`). Основной агент сверит словарь с `ZolaLore` при слиянии.
 */
object LoreCodenames {
    val NAMES: List<String> = listOf(
        "HELICARRIER",
        "TRISKELION",
        "QUADJET-CHANNEL",
        "SECTOR-LEHIGH",
        "CAMP-LEHIGH-NJ",
        "OUTPOST-616",
    )

    /** `null` для пустого/пробельного идентификатора — имя присваивается только реальному узлу. */
    fun of(realId: String): String? {
        val s = realId.trim()
        if (s.isEmpty()) return null
        return NAMES[(MarvelTimeline.hash("codename|" + s.lowercase()) % NAMES.size.toLong()).toInt()]
    }

    /** Строка для карточки узла: `CAMP-LEHIGH-NJ`; без узла — честное «нет узла». */
    fun line(realId: String?): String? = realId?.let(::of)
}
