package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.data.routing.chainOf
import ru.gidravpn.hydra.data.routing.viaOf

/**
 * Кодовые имена ZOLA-OS (0.8.7): узел, «две головы» и банки магнитной ленты.
 *
 * Правило то же, что у [MarvelTimeline]: имя узла — украшение, оно **не меняет** ни маршрут, ни безопасность и ничего
 * не говорит о реальном сервере или протоколе (владелец: «протокол не нужно указывать, отсылки при любом протоколе»).
 * Имя устойчиво: считается от того же ключа («протокол|адрес|порт|учётные данные»), поэтому после перезапуска,
 * повторного импорта и на другой платформе сервер получает то же имя. Случайного в отрисовке нет — ничего не мигает.
 */
object ZolaLore {
    /** Кодовые имена узлов. Порядок — как в плане 0.8.7; серверам достаются по кругу. */
    val CODENAMES: List<String> = listOf(
        "TESSERACT-GATE",
        "SECTOR-LEHIGH-NL",
        "BUNKER-KRAUS-DE",
        "SIBERIA-BASE-FI",
        "CAMP-LEHIGH-NJ",
        "OUTPOST-616",
    )

    /** Имя приложения без выбранного сервера — Земля-616, как `EARTH-616` у [MarvelTimeline]. */
    const val DEFAULT_CODENAME = "OUTPOST-616"

    /** Банки ленты Золы в терминале: подпись строки состояния и заголовок ленты. */
    const val TAPE_TITLE = "ZOLA TAPE BANKS"
    val TAPE_BANKS: List<String> = listOf("BANK-A // TESSERACT", "BANK-B // LEHIGH", "BANK-C // SIBERIA")

    /** Имя узла по его устойчивому ключу; без ключа (пустая строка) — [DEFAULT_CODENAME]. */
    fun codeNameOfKey(key: String): String =
        if (key.isEmpty()) DEFAULT_CODENAME else CODENAMES[(MarvelTimeline.hash(key) % CODENAMES.size.toLong()).toInt()]

    /** Кодовое имя сервера; без сервера — [DEFAULT_CODENAME] (одна функция: nullability не меняет JVM-сигнатуру). */
    fun codeNameOf(p: ServerProfile?): String = if (p == null) DEFAULT_CODENAME else codeNameOfKey(MarvelTimeline.keyOf(p))

    /** Подпись для строки состояния: `CAMP-LEHIGH-NJ`; без сервера — [DEFAULT_CODENAME]. */
    fun labelOf(p: ServerProfile?): String = codeNameOf(p)

    /**
     * «Две головы» ГИДРЫ — честный резерв узла (0.8.7).
     *
     * В клиенте **нет** автоматического перехода на другой сервер при обрыве: автопереподключение повторяет тот же
     * сервер ([ReconnectPolicy] на платформах). Единственное реальное понятие «второй головы» — цепочка профилей
     * (`extra.via = node-<id>`, «Пустить этот сервер через …»): выбранный сервер идёт в интернет через другой узел,
     * и это видно в маршруте. Если цепочки нет — резерва нет, и интерфейс обязан сказать об этом прямо, а не выдумать узел.
     *
     * [chain] — узлы цепочки от первого перехода до выхода ([chainOf]); для выбранного сервера без цепочки — пусто.
     */
    data class SecondHead(val node: ServerProfile?, val chainDepth: Int) {
        /** Резерв есть только если за выбранным сервером стоит реальный узел цепочки. */
        val exists: Boolean get() = node != null

        companion object {
            val NONE = SecondHead(node = null, chainDepth = 0)
        }
    }

    /** Вторая голова выбранного сервера [selected] среди [all]: первый узел его цепочки. */
    fun secondHeadOf(selected: ServerProfile?, all: List<ServerProfile>): SecondHead {
        if (selected == null) return SecondHead.NONE
        val chain = chainOf(selected) { id -> all.firstOrNull { it.id == id } }
        val head = chain.firstOrNull() ?: return SecondHead.NONE
        return SecondHead(node = head, chainDepth = chain.size)
    }

    /** Первая голова — сам выбранный сервер; его цепочка идёт дальше (нужно для подписи в карточке). */
    fun viaLabelOf(selected: ServerProfile?): String? = selected?.let(::viaOf)
}
