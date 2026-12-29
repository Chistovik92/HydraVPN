package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.data.model.ZolaConsole

/**
 * Лента «ZOLA TAPE BANKS» на ПК (0.8.7): по снимкам [ru.gidravpn.hydra.desktop.UiState] находит **новые** события и
 * применяет их к ленте тем же редьюсером, что Android и iOS ([ZolaConsole.reduce]).
 *
 * Чистый класс без Compose: раньше поиск новых строк лежал прямо в `LaunchedEffect(ui)` панели, где эффект
 * перезапускался на каждом тике трафика с уже новым журналом в роли «прежнего» — лента не получала ни одной строки.
 * Теперь хост читает поток состояния приложения один раз (как `MainViewModel` на Android), а здесь только
 * сравнение снимков:
 *  — первый снимок журнала — история, а не событие;
 *  — новые строки ищутся по содержимому, а не по размеру: журнал ограничен (кольцо 400 строк, журнал наблюдений — 40),
 *    поэтому после заполнения кольца прежний снимок — уже не префикс нового, а его **хвост**;
 *  — журнал очищен или усечён — новых строк нет;
 *  — повторы подряд (одно и то же состояние, та же строка) не дублируются.
 */
internal class ZolaTapeFeed {
    private var prevLog: List<String>? = null
    private var prevJournal: List<String>? = null
    private var prevStatus: String? = null
    private var prevServer: String? = null

    /** Применить снимок к [tape]; вернуть новую ленту. */
    fun apply(tape: List<ZolaConsole.Line>, status: String, serverName: String?, log: List<String>, journal: List<String>): List<ZolaConsole.Line> {
        var out = tape
        // Состояние: событие только при реальной смене (первый снимок — не событие).
        if (prevStatus != null && (prevStatus != status || prevServer != serverName)) {
            out = ZolaConsole.reduce(out, ZolaConsole.Event.State(status, serverName))
        }
        // Порядок как на Android: журнал ядра, затем журнал наблюдений.
        fresh(prevLog, log).forEach { out = ZolaConsole.reduce(out, ZolaConsole.Event.Log(it)) }
        fresh(prevJournal, journal).forEach { out = ZolaConsole.reduce(out, ZolaConsole.Event.Journal(it)) }
        prevLog = log
        prevJournal = journal
        prevStatus = status
        prevServer = serverName
        return out
    }

    /**
     * Новые строки [next] после [prev]. `prev == null` — первый снимок за жизнь панели (история, не событие). Журнал —
     * кольцо (`(log + line).takeLast(N)`): пока оно не заполнено, прежний снимок — префикс нового; после заполнения каждая
     * новая строка вытесняет старейшую, и прежний снимок становится началом нового со сдвигом k строк:
     * `prev = [a, b, c]`, `next = [b, c, d]` → новые `[d]`. Ищем наименьший сдвиг k, при котором конец [prev] совпадает
     * с началом [next]. Не нашёлся — журнал очищен и заново заполняется (см. конец метода), либо просто усечён.
     */
    private fun fresh(prev: List<String>?, next: List<String>): List<String> {
        if (prev == null) return emptyList()                           // первый снимок за жизнь панели — история, не событие
        if (prev.isEmpty()) return next                                // журнал был пуст (начало подключения, «Очистить») — все строки новые
        if (next.isEmpty()) return emptyList()                         // «Очистить журнал» — новых строк нет
        for (k in 0 until prev.size) {
            val kept = prev.size - k
            if (next.size < kept) continue
            if (next.subList(0, kept) == prev.subList(k, prev.size)) return next.subList(kept, next.size)
        }
        // Конец прежнего снимка не найден в начале нового. Если новый — начало прежнего, журнал просто усечён (новых строк
        // нет). Иначе журнал очищен и в нём уже успели появиться новые строки (connect() очищает журнал и сразу пишет первую):
        // все они новые. Единственный неразличимый случай — кольцо полностью обернулось между двумя снимками (400 строк за
        // один тик); там строки нового снимка тоже настоящие строки журнала, так что показывать их честно.
        return if (next.size < prev.size && prev.subList(0, next.size) == next) emptyList() else next
    }

    companion object {
        /** Сколько строк лента держит (совпадает с [ZolaConsole.MAX_LINES]). */
        const val MAX_LINES: Int = ZolaConsole.MAX_LINES
    }
}
