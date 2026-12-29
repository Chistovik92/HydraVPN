package ru.gidravpn.hydra.desktop.ui

import org.junit.Test
import ru.gidravpn.hydra.data.model.ZolaConsole
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.8.7, аудит ПК: лента «ZOLA TAPE BANKS» на главной не получала ни одной строки. Эффект панели стоял на самом `ui`
 * (`LaunchedEffect(ui)`) и перезапускался на каждом тике трафика, принимая уже новый журнал за «прежний» снимок.
 * Здесь тот же поток снимков прогоняется через [ZolaTapeFeed] и через модель прежнего поведения.
 */
class ZolaTapeFeedTest {
    private val empty = emptyList<ZolaConsole.Line>()

    @Test fun firstSnapshotIsHistoryNotEvent() {
        val f = ZolaTapeFeed()
        // журнал уже полон истории при открытии окна — лента пуста
        assertEquals(empty, f.apply(empty, "DISCONNECTED", null, listOf("a", "b"), listOf("j1")))
    }

    @Test fun newLogLinesReachTheTape() {
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a"), emptyList())
        val tape = f.apply(empty, "CONNECTED", "node", listOf("a", "started", "Kill Switch: off"), emptyList())
        // STATUS (смена состояния) + две строки журнала; «Kill Switch» в строке даёт отдельное «Озарение»
        assertEquals(
            listOf(
                ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "STATUS → CONNECTED · node"),
                ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "started"),
                ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "Kill Switch: off"),
                ZolaConsole.Line(ZolaConsole.Tag.INSIGHT, "kill switch → Kill Switch: off"),
            ),
            tape,
        )
    }

    @Test fun sameStatusAndLogDoNotDuplicate() {
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a"), emptyList())
        val once = f.apply(empty, "CONNECTED", null, listOf("a"), emptyList())
        // тик трафика: состояние то же, журнал тот же — лента не растёт
        assertEquals(once, f.apply(once, "CONNECTED", null, listOf("a"), emptyList()))
        assertEquals(once, f.apply(once, "CONNECTED", null, listOf("a"), emptyList()))
    }

    @Test fun serverChangeIsAStatusEvent() {
        val f = ZolaTapeFeed()
        f.apply(empty, "CONNECTED", "a", listOf("x"), emptyList())
        val tape = f.apply(empty, "CONNECTED", "b", listOf("x"), emptyList())
        assertEquals(listOf(ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "STATUS → CONNECTED · b")), tape)
    }

    @Test fun journalLinesReachTheTapeWithoutConsecutiveDuplicates() {
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, emptyList(), emptyList())
        val one = f.apply(empty, "DISCONNECTED", null, emptyList(), listOf("[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА"))
        assertEquals(1, one.size)
        // повтор подряд той же строки в журнале наблюдений не дублируется (редьюсер), иная строка — дописывается
        val two = f.apply(one, "DISCONNECTED", null, emptyList(), listOf("[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА", "[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА"))
        assertEquals(1, two.size)
        val three = f.apply(two, "DISCONNECTED", null, emptyList(), listOf("[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА", "[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА", "GEO-БАЗА geoip :: ОБНОВЛЕНА"))
        assertEquals(2, three.size)
    }

    @Test fun ringWrapStillYieldsNewLines() {
        // журнал — кольцо: `(log + line).takeLast(N)`; после заполнения каждая новая строка вытесняет старейшую
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a", "b", "c"), emptyList())
        // одна новая строка: размер не изменился, старейшая вытеснена
        var tape = f.apply(empty, "DISCONNECTED", null, listOf("b", "c", "d"), emptyList())
        assertEquals(listOf(ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "d")), tape)
        // две новые строки между снимками (тики редкие, строки частые)
        tape = f.apply(tape, "DISCONNECTED", null, listOf("d", "e", "f"), emptyList())
        assertEquals(
            listOf(
                ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "d"),
                ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "e"),
                ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "f"),
            ),
            tape,
        )
    }

    @Test fun clearedLogYieldsNothingUntilNewLinesAppear() {
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a", "b"), emptyList())
        // «Очистить журнал» — лента не трогается
        assertEquals(empty, f.apply(empty, "DISCONNECTED", null, emptyList(), emptyList()))
        // после очистки новые строки — снова события (как начало подключения: connect() очищает журнал)
        assertEquals(
            listOf(ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "x")),
            f.apply(empty, "DISCONNECTED", null, listOf("x"), emptyList()),
        )
        // reconnect: журнал очищен и сразу пишется первая строка — между двумя снятиями состояние не успело показаться
        // пустым; она обязана попасть на ленту
        val h = ZolaTapeFeed()
        h.apply(empty, "DISCONNECTED", null, listOf("old1", "old2", "old3"), emptyList())
        assertEquals(
            listOf(ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "Hydra: подключение")),
            h.apply(empty, "CONNECTING", null, listOf("Hydra: подключение"), emptyList()).filter { it.tag == ZolaConsole.Tag.ZOLA_AI },
        )
    }

    @Test fun fullRingBetweenSnapshotsShowsTheRealLines() {
        // кольцо полностью обернулось между снимками — от «очищен и заново заполнен» не отличается; строки настоящего
        // журнала честно показываются (они действительно в журнале), ничего не выдумывается
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a", "b"), emptyList())
        assertEquals(
            listOf(ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "c"), ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "d")),
            f.apply(empty, "DISCONNECTED", null, listOf("c", "d"), emptyList()),
        )
    }

    @Test fun truncationAloneAddsNothing() {
        // журнал только усечён (новый — начало прежнего): новых строк нет
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, listOf("a", "b", "c"), emptyList())
        assertEquals(empty, f.apply(empty, "DISCONNECTED", null, listOf("a", "b"), emptyList()))
    }

    @Test fun tapeStaysBounded() {
        // как в приложении: журнал накапливается кольцом `(log + line).takeLast(N)`
        val cap = 50
        val f = ZolaTapeFeed()
        f.apply(empty, "DISCONNECTED", null, emptyList(), emptyList())
        var tape = empty
        var log = emptyList<String>()
        (1..(ZolaConsole.MAX_LINES * 3)).forEach { n ->
            log = (log + "line $n").takeLast(cap)
            tape = f.apply(tape, "DISCONNECTED", null, log, emptyList())
        }
        assertEquals(ZolaConsole.MAX_LINES, tape.size)
        assertEquals("line ${ZolaConsole.MAX_LINES * 3}", tape.last().text)
        assertEquals("line ${(ZolaConsole.MAX_LINES * 3) - ZolaConsole.MAX_LINES + 1}", tape.first().text)
    }

    /**
     * Модель прежнего поведения панели: эффект перезапускается на каждый снимок `ui` (тики трафика), и «прежним»
     * снимком становится уже новый журнал — новых строк не остаётся. Показывает, почему лента была пустой.
     */
    @Test fun previousEffectModelNeverSeesFreshLines() {
        var tape = empty
        // как в приложении: журнал растёт, состояние то же, ui меняется каждый тик
        val snapshots = listOf(
            Triple("DISCONNECTED", listOf("a"), emptyList<String>()),
            Triple("CONNECTING", listOf("a", "connecting"), emptyList()),
            Triple("CONNECTED", listOf("a", "connecting", "connected"), emptyList()),
            Triple("CONNECTED", listOf("a", "connecting", "connected", "tick"), emptyList()),
        )
        var prevStatus: String? = null
        for ((status, log, _) in snapshots) {
            // LaunchedEffect(ui): prevLog = ui.log — уже новый журнал
            val prevLog = log
            val fresh = if (log.size >= prevLog.size && log.subList(0, prevLog.size) == prevLog) log.subList(prevLog.size, log.size) else emptyList()
            if (status != prevStatus) tape = ZolaConsole.reduce(tape, ZolaConsole.Event.State(status, null))
            fresh.forEach { tape = ZolaConsole.reduce(tape, ZolaConsole.Event.Log(it)) }
            prevStatus = status
        }
        // старая модель: ни одной строки журнала (и статус — только если эффект пережил смену состояния, чего не бывало)
        assertTrue(tape.none { it.tag == ZolaConsole.Tag.ZOLA_AI }, tape.toString())
        // новая — все строки на месте
        val f = ZolaTapeFeed()
        var fixed = empty
        for ((status, log, _) in snapshots) fixed = f.apply(fixed, status, null, log, emptyList())
        assertEquals(
            listOf("connecting", "connected", "tick"),
            fixed.filter { it.tag == ZolaConsole.Tag.ZOLA_AI }.map { it.text },
        )
    }
}
