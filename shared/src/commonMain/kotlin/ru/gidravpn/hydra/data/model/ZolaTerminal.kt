package ru.gidravpn.hydra.data.model

/**
 * Терминал Золы — чистый обработчик команд (0.8.7, слой 3.3). Команды `/status`, `/clearance`, `/branch`, `/hydra`
 * собраны по словарю «Радара» (`ZolaTerminal.tsx`: `EXTRA_COMMANDS`, `HYDRA_STATUS_LINES`), но каждая строка
 * строится из **реальных** данных, которые передаёт хост ([TerminalFacts]): версии, состояния, уровня допуска,
 * вселенной `MarvelTimeline`, кодового имени активного узла и канала обновлений.
 *
 * Ничего не включает и не выключает: `/hydra` вне уровня 7 отвечает отказом («запрос канала отклонён — требуется
 * уровень 7», как в «Радаре») и возвращает `hydraRequest = true` — сигнал хосту показать тот же явный диалог
 * подтверждения, что и после 5 тапов. Активационная фраза — второй вход: тоже только сигнал.
 */
object ZolaTerminal {
    const val UNKNOWN_HINT = "неизвестная команда :: /status · /clearance · /branch · /hydra"

    val COMMANDS: List<String> = listOf("/status", "/clearance", "/branch", "/hydra")

    /** Подсказка при неизвестной команде — с тегом, как остальные строки консоли. */
    const val UNKNOWN_LINE = "[CORE] $UNKNOWN_HINT"

    /** Отказ `/hydra` вне уровня 7 — дословно как в «Радаре». */
    val HYDRA_REFUSED: List<String> = listOf(
        "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: ЗАПРОС КАНАЛА ОТКЛОНЁН",
        "[SHIELD] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ТРЕБУЕТ УРОВЕНЬ 7",
    )

    /** Ответ на запрос канала в режиме Hail Hydra — из реального состояния, без новых включений. */
    val HYDRA_ALREADY: List<String> = listOf(
        "[ZOLA] H.Y.D.R.A. // АССИМИЛЯЦИЯ :: КАНАЛ УЖЕ АКТИВЕН",
        "[SHIELD] SHIELD CLEARANCE LEVEL 7 :: ${ShieldClearance.CONTROL_LOST}",
    )

    /** Ответ терминала: строки консоли и сигнал `hydraRequest` для хоста (показать диалог подтверждения). */
    data class Reply(val lines: List<String>, val hydraRequest: Boolean = false)

    /** Реальные данные, которые хост передаёт терминалу. Ничего не выдумывается — всё берётся из состояния приложения. */
    data class TerminalFacts(
        /** Версия приложения, например `0.8.7`. */
        val appVersion: String,
        /** Издание: `Pro` / `Hydra`. */
        val edition: String,
        /** Строка состояния подключения — как её показывает хост («Подключено», «Не подключено»). */
        val connectionState: String,
        /** Уровень допуска 1..7 из [ShieldClearance.levelOf]. */
        val clearanceLevel: Int,
        /** Вселенная `MarvelTimeline` (`EARTH-…` без префикса, например `616`). */
        val universe: String,
        /** Кодовое имя активного узла ([ZolaLore.codeNameOfNode], единый словарь), `null` — узла нет. */
        val activeNodeCodename: String?,
        /** Имя канала обновлений (`stable` / `rc` / `dev`). */
        val updateChannel: String,
        /** Режим Hail Hydra включён (явное действие пользователя). */
        val hydraMode: Boolean,
        /** Реальные факторы уровня допуска — для `/clearance`. По умолчанию — только по уровню. */
        val factors: ClearanceFactors = ClearanceFactors(),
    ) {
        /** Сборка фактов из [ClearanceFactors]: уровень и `hydraMode` вычисляются автоматически, без рассинхрона. */
        companion object {
            fun of(
                appVersion: String,
                edition: String,
                connectionState: String,
                universe: String,
                activeNodeCodename: String?,
                updateChannel: String,
                factors: ClearanceFactors,
            ): TerminalFacts = TerminalFacts(
                appVersion = appVersion,
                edition = edition,
                connectionState = connectionState,
                clearanceLevel = ShieldClearance.levelOf(factors),
                universe = universe,
                activeNodeCodename = activeNodeCodename,
                updateChannel = updateChannel,
                hydraMode = factors.hydra,
                factors = factors,
            )
        }
    }

    /** Обработать команду: строки для консоли + `hydraRequest`. Чистая функция. */
    fun respond(command: String, facts: TerminalFacts): Reply {
        val normalized = LorePhrases.normalize(command)
        if (LorePhrases.isActivationPhrase(command)) {
            // Второй вход в Hail Hydra: только сигнал, ничего не включается здесь.
            val winter = LorePhrases.isWinterSoldierCode(command)
            return Reply(
                if (facts.hydraMode) HYDRA_ALREADY
                else listOf(if (winter) WINTER_ACCEPTED_LINE else ACTIVATION_ACCEPTED_LINE),
                hydraRequest = !facts.hydraMode,
            )
        }
        return when (normalized) {
            "/status" -> Reply(statusLines(facts))
            "/clearance" -> Reply(clearanceLines(facts))
            "/branch" -> Reply(branchLines(facts))
            "/hydra" -> if (facts.hydraMode) {
                Reply(HYDRA_ALREADY)
            } else {
                Reply(HYDRA_REFUSED, hydraRequest = true)
            }
            else -> Reply(listOf(UNKNOWN_LINE))
        }
    }

    /** `[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ` — как в «Радаре». */
    const val WINTER_ACCEPTED_LINE = "[ZOLA] ПРОТОКОЛ ЗИМНИЙ СОЛДАТ :: КОД_17 ПОДТВЕРЖДЁН :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"

    /** `[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ` — как в «Радаре». */
    const val ACTIVATION_ACCEPTED_LINE = "[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ"

    /** `/status`: реальное состояние + «наблюдение без активации» (Инсайт никогда не означает слежку). */
    fun statusLines(facts: TerminalFacts): List<String> = listOf(
        "[SHIELD] ${facts.edition.uppercase()} ${facts.appVersion} :: ${ShieldClearance.badge(facts.clearanceLevel)} :: ${facts.connectionState}",
        "[HEX] ХЕЛИКЕРЬЕР // ${nodeLine(facts)}",
        "[INSIGHT] ПРОЕКТ: ИНСАЙТ :: НАБЛЮДЕНИЕ БЕЗ АКТИВАЦИИ",
        "[TVA] ВАРИАНТ HYDRA #${facts.appVersion} :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН",
    )

    /** `/clearance`: уровень, метка и включённые реальные факторы. */
    fun clearanceLines(facts: TerminalFacts): List<String> = listOf(
        "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ ${facts.clearanceLevel}",
        "[SHIELD] ${ShieldClearance.title(facts.clearanceLevel)}",
        "[SHIELD] ВКЛЮЧЕНО :: ${ShieldClearance.factorsLine(facts.factors)}",
        "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: ${if (facts.clearanceLevel >= 7) "ОТКРЫТ" else "ОГРАНИЧЕН"}",
    )

    /** `/branch`: вселенная и «Вариант #<версия> :: ветка <branch>» — ветка совпадает с каналом обновлений. */
    fun branchLines(facts: TerminalFacts): List<String> = listOf(
        "[TVA] TIMELINE: EARTH-${facts.universe} :: ВАРИАНТ HYDRA #${facts.appVersion} :: ВЕТКА ${facts.updateChannel.uppercase()}",
        "[TVA] ВЕТКА ${facts.updateChannel.uppercase()} :: КАНАЛ ОБНОВЛЕНИЙ: ${facts.updateChannel}",
        "[QUADJET] КВАДЖЕТ-КАНАЛ :: ${facts.updateChannel.uppercase()} :: ${if (facts.hydraMode) "ПЕРЕХВАЧЕН" else "ЗАЩИЩЁН"}",
    )

    /** Строка узла: реальное кодовое имя или честное «узел не выбран». */
    private fun nodeLine(facts: TerminalFacts): String =
        if (facts.activeNodeCodename == null) "УЗЕЛ НЕ ВЫБРАН" else "УЗЕЛ ${facts.activeNodeCodename} :: ${facts.connectionState}"
}
