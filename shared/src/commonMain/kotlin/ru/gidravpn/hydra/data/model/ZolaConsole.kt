package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr

/**
 * «Живая консоль» ZOLA-OS (0.8.7): строки `[ZOLA-AI]`, `[INSIGHT]`, `[TVA-MONITOR]`.
 *
 * Это чистый редьюсер без платформенного кода: на вход идут только **реальные** события приложения — смена состояния
 * соединения, настоящая строка журнала ядра, изменение списка серверов. Ничего не выдумывается: консоль не рисует
 * метрики, которых нет, и не показывает «резерв», которого нет. Единственное украшение — «Озарение» ([Insight]):
 * пометка строки журнала, в которой действительно встретилось ключевое слово (kill switch, обрыв, ошибка).
 *
 * Теги:
 *  - `[TVA-MONITOR]` — наблюдение TVA за лентой: состояния соединения и реестр узлов;
 *  - `[ZOLA-AI]`` — цифровое сознание Золы пересказывает строку журнала ядра (строка приводится дословно);
 *  - `[INSIGHT]` — «Озарение»: важная строка журнала (Kill Switch, обрыв, ошибка) выделена отдельной строкой.
 */
object ZolaConsole {
    /** Тег строки консоли. */
    enum class Tag { TVA_MONITOR, ZOLA_AI, INSIGHT }

    /** Одно событие приложения, из которого получается строка консоли. */
    sealed interface Event {
        /** Состояние соединения изменилось: [state] — имя нового состояния (`CONNECTED`, `DISCONNECTED`, …), [serverName] — сервер или null. */
        data class State(val state: String, val serverName: String?) : Event

        /** Настоящая строка журнала (уже без ANSI-кодов и с меткой времени, если платформа её ставит). */
        data class Log(val line: String) : Event

        /** Список серверов изменился: [count] — сколько серверов в реестре. */
        data class Servers(val count: Int) : Event

        /** Пользователь выбрал другой сервер (или сбросил выбор). */
        data class Selected(val serverName: String?) : Event

        /**
         * Строка «Журнала наблюдений» ([ObservationLog] / док-панель): реальное событие, собранное хостом
         * (синхронизация подписки, обновление geo-баз, проверка обновлений). Повтор подряд той же строки не дублируется.
         */
        data class Journal(val line: String) : Event
    }

    /** Строка консоли: [tag] и текст без выдуманных значений. */
    data class Line(val tag: Tag, val text: String)

    /** Ключевые слова «Озарения»: строка журнала с ними получает отдельную строку `[INSIGHT]`. */
    val INSIGHT_KEYWORDS: List<String> = listOf("kill switch", tr("s00fb9a2d38"), tr("s7fed64a9d4"), tr("s8d66150bc6"), tr("s86a9e8499a"))

    /** Максимальное число строк в консоли (платформа держит столько же в журнале). */
    const val MAX_LINES = 40

    /**
     * Применить событие к ленте: возвращает новые строки (0..2) — их платформа дописывает в конец.
     * Чистая функция: одна и та же лента и событие всегда дают тот же результат.
     */
    fun reduce(lines: List<Line>, event: Event): List<Line> {
        val added = when (event) {
            is Event.State -> listOf(
                Line(Tag.TVA_MONITOR, "STATUS → ${event.state}${event.serverName?.let { " · $it" } ?: ""}"),
            )
            is Event.Servers -> listOf(Line(Tag.TVA_MONITOR, "REGISTRY · ${event.count} node(s)"))
            is Event.Selected -> listOf(
                Line(Tag.TVA_MONITOR, "SELECT · ${event.serverName ?: "—"}"),
            )
            is Event.Journal -> {
                val clean = event.line.trim()
                val line = Line(Tag.TVA_MONITOR, clean)
                if (clean.isEmpty() || lines.lastOrNull() == line) emptyList() else listOf(line)
            }
            is Event.Log -> {
                val clean = event.line.trim()
                if (clean.isEmpty()) emptyList()
                else listOf(Line(Tag.ZOLA_AI, clean)) + listOfNotNull(insightOf(clean))
            }
        }
        return (lines + added).takeLast(MAX_LINES)
    }

    /** «Озарение» по строке журнала: null — строка обычная. */
    fun insightOf(logLine: String): Line? {
        val lower = logLine.lowercase()
        val hit = INSIGHT_KEYWORDS.firstOrNull { it in lower } ?: return null
        return Line(Tag.INSIGHT, "$hit → ${logLine.take(80)}")
    }

    /** Подпись тега для отрисовки: `[TVA-MONITOR]`, `[ZOLA-AI]`, `[INSIGHT]`. */
    fun label(tag: Tag): String = when (tag) {
        Tag.TVA_MONITOR -> "[TVA-MONITOR]"
        Tag.ZOLA_AI -> "[ZOLA-AI]"
        Tag.INSIGHT -> "[INSIGHT]"
    }
}
