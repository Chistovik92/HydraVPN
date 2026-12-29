package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.data.routing.chainOf
import ru.gidravpn.hydra.data.routing.viaOf

/**
 * Кодовые имена ZOLA-OS (0.8.7): узел, «две головы» и банки магнитной ленты.
 *
 * **Единственный словарь кодовых имён проекта** (указание владельца 29.12.2026: «слей все словари в один»).
 * Раньше их было два — [ZolaLore] для главной/шапки/карточки и `LoreCodenames` для терминала `/status` — и один
 * и тот же узел получал разные имена в разных местах. Теперь список, хэш и правило выбора живут только здесь,
 * а Swift-зеркало `ZolaLore.swift` сверяется с ним общими векторами (`ZolaLoreTest`, `ZolaLoreTests`).
 *
 * Правило то же, что у [MarvelTimeline]: имя узла — украшение, оно **не меняет** ни маршрут, ни безопасность и ничего
 * не говорит о реальном сервере или протоколе (владелец: «протокол не нужно указывать, отсылки при любом протоколе»).
 * Имя устойчиво: считается от того же ключа («протокол|адрес|порт|учётные данные»), поэтому после перезапуска,
 * повторного импорта и на другой платформе сервер получает то же имя. Случайного в отрисовке нет — ничего не мигает.
 */
object ZolaLore {
    /**
     * Кодовые имена узлов — план 0.8.7 (§3.2), порядок как в плане. Единственный экземпляр списка: наружу отдаётся
     * только через [CODENAMES] (неизменяемая копия), индексировать его при выводе имени нельзя — только через
     * [codeNameOfKey] / [codeNameOf]. Добавление или перестановка имени меняет `% size` и тем самым переименовывает
     * **все** узлы у всех пользователей — такое изменение принимается владельцем, а не делается попутно.
     */
    private val DICTIONARY: List<String> = listOf(
        "TESSERACT-GATE",
        "SECTOR-LEHIGH-NL",
        "BUNKER-KRAUS-DE",
        "SIBERIA-BASE-FI",
        "CAMP-LEHIGH-NJ",
        "OUTPOST-616",
    )

    /** Кодовые имена узлов в порядке словаря — только для чтения (тесты, линтер). */
    val CODENAMES: List<String> = DICTIONARY.toList()

    /**
     * Имена расширенного канона (§3.3) — это **не** словарь узлов. `HELICARRIER` и `TRISKELION` живут в текстах
     * терминала и журнала (`[HEX] ХЕЛИКЕРЬЕР`, `/status`, `/branch`), `QUADJET-CHANNEL` — название канала обновлений
     * в `/branch`. Сюда вынесены одной константой, чтобы тест-сторож мог проверить, что их больше нигде не подают
     * как имена узлов. В присвоении имён не участвуют.
     */
    val CANON_TERMS: List<String> = listOf("HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH")

    /** Имя приложения без выбранного сервера — Земля-616, как `EARTH-616` у [MarvelTimeline]. */
    const val DEFAULT_CODENAME = "OUTPOST-616"

    /** Банки ленты Золы в терминале: подпись строки состояния и заголовок ленты. */
    const val TAPE_TITLE = "ZOLA TAPE BANKS"
    val TAPE_BANKS: List<String> = listOf("BANK-A // TESSERACT", "BANK-B // LEHIGH", "BANK-C // SIBERIA")

    /**
     * Единственная функция «идентификатор → имя»: детерминированный хэш [MarvelTimeline.hash] по модулю размера
     * словаря. Одинаковый ввод — одинаковое имя на всех платформах; без ключа (пустая строка) — [DEFAULT_CODENAME].
     */
    fun codeNameOfKey(key: String): String =
        if (key.isEmpty()) DEFAULT_CODENAME else DICTIONARY[(MarvelTimeline.hash(key) % DICTIONARY.size.toLong()).toInt()]

    /**
     * Кодовое имя сервера — **единственная** точка, через которую узел получает имя. Ключ — устойчивый
     * [MarvelTimeline.keyOf] («протокол|адрес|порт|учётные данные»), один и тот же для шапки, карточки, статус-бара,
     * терминала `/status`, Android, ПК и iOS. Второго входа с другим ключом (например, только по адресу) нет
     * намеренно: на одном словаре, но разных ключах главная и терминал расходились бы на ~83% узлов.
     *
     * Без сервера — [DEFAULT_CODENAME] (одна функция: nullability не меняет JVM-сигнатуру).
     */
    fun codeNameOf(p: ServerProfile?): String = if (p == null) DEFAULT_CODENAME else codeNameOfKey(MarvelTimeline.keyOf(p))

    /** Подпись для строки состояния: `CAMP-LEHIGH-NJ`; без сервера — [DEFAULT_CODENAME]. */
    fun labelOf(p: ServerProfile?): String = codeNameOf(p)

    /**
     * Имя **реально выбранного** узла или `null`, если узла нет. Для мест, которым нужно честное «узел не выбран»
     * вместо [DEFAULT_CODENAME] (терминал `/status`, журнал `[TVA] УЗЕЛ :: НЕ ВЫБРАН`). Имя — то же, что [codeNameOf].
     */
    fun codeNameOfNode(p: ServerProfile?): String? = p?.let(::codeNameOf)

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
