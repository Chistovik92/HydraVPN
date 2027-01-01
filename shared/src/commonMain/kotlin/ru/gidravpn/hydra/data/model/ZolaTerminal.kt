package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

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
    val UNKNOWN_HINT = tr("s00744980b8")

    val COMMANDS: List<String> = listOf("/status", "/clearance", "/branch", "/hydra")

    /** Подсказка при неизвестной команде — с тегом, как остальные строки консоли. */
    val UNKNOWN_LINE = "[CORE] ${tr("s00744980b8")}"

    /** Отказ `/hydra` вне уровня 7 — дословно как в «Радаре». */
    val HYDRA_REFUSED: List<String> = listOf(
        tr("s98b9a52bb5"),
        tr("sacb84af213"),
    )

    /** Ответ на запрос канала в режиме Hail Hydra — из реального состояния, без новых включений. */
    val HYDRA_ALREADY: List<String> = listOf(
        tr("s3e60a30160"),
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
    val WINTER_ACCEPTED_LINE = tr("s6ef83c0390")

    /** `[ZOLA] activation phrase accepted :: ПРОЕКТ: ИНСАЙТ :: H.Y.D.R.A. // АССИМИЛЯЦИЯ` — как в «Радаре». */
    val ACTIVATION_ACCEPTED_LINE = tr("s5b65fb78da")

    /** `/status`: реальное состояние + «наблюдение без активации» (Инсайт никогда не означает слежку). */
    fun statusLines(facts: TerminalFacts): List<String> = listOf(
        "[SHIELD] ${facts.edition.uppercase()} ${facts.appVersion} :: ${ShieldClearance.badge(facts.clearanceLevel)} :: ${facts.connectionState}",
        t("s3e105d00d9", "[HEX] ХЕЛИКЕРЬЕР // {0}", nodeLine(facts)),
        tr("s6232a7baad"),
        t("safc8106f5e", "[TVA] ВАРИАНТ HYDRA #{0} :: MULTIVERSE BRANCH ЗАРЕГИСТРИРОВАН", facts.appVersion),
    )

    /** `/clearance`: уровень, метка и включённые реальные факторы. */
    fun clearanceLines(facts: TerminalFacts): List<String> = listOf(
        t("se4833bd41c", "[SHIELD] SHIELD CLEARANCE LEVEL 1..7 :: ТЕКУЩИЙ УРОВЕНЬ {0}", facts.clearanceLevel),
        "[SHIELD] ${ShieldClearance.title(facts.clearanceLevel)}",
        t("s36c70dd75c", "[SHIELD] ВКЛЮЧЕНО :: {0}", ShieldClearance.factorsLine(facts.factors)),
        t("s51749af911", "[TVA] ДОПУСК К АРХИВУ ВЕТОК TVA: {0}", if (facts.clearanceLevel >= 7) tr("s0000000008") else tr("s0000000009")),
    )

    /** `/branch`: вселенная и «Вариант #<версия> :: ветка <branch>» — ветка совпадает с каналом обновлений. */
    fun branchLines(facts: TerminalFacts): List<String> = listOf(
        t("s91df834124", "[TVA] TIMELINE: EARTH-{0} :: ВАРИАНТ HYDRA #{1} :: ВЕТКА {2}", facts.universe, facts.appVersion, facts.updateChannel.uppercase()),
        t("s116d1d95f7", "[TVA] ВЕТКА {0} :: КАНАЛ ОБНОВЛЕНИЙ: {1}", facts.updateChannel.uppercase(), facts.updateChannel),
        t("sb6113950fd", "[QUADJET] КВАДЖЕТ-КАНАЛ :: {0} :: {1}", facts.updateChannel.uppercase(), if (facts.hydraMode) tr("s000000000a") else tr("s000000000b")),
    )

    /** Строка узла: реальное кодовое имя или честное «узел не выбран». */
    private fun nodeLine(facts: TerminalFacts): String =
        if (facts.activeNodeCodename == null) tr("s5b0fa4a37e") else t("s30f9e522a6", "УЗЕЛ {0} :: {1}", facts.activeNodeCodename, facts.connectionState)
}
