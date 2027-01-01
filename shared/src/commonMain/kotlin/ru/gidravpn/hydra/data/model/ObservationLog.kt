package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

/**
 * Журнал наблюдений — чистые сборщики строк из **реальных** событий (0.8.7, слой 3.3). Теги `[SHIELD]`, `[INSIGHT]`,
 * `[TVA]`, `[ZOLA]`, `[HEX]`, `[QUADJET]` — как в «Радаре», но каждая строка собирается из настоящего события хоста
 * (смена состояния, синхронизация подписки, обновление geo-баз, выбор узла, проверка обновлений), а не из готовой
 * выдуманной записи. Все сборщики детерминированы: без случайности, одинаковый ввод — одинаковая строка.
 *
 * Строки «Радара» вида «Scanning … targets», `THREAT_STATUS`, `MEMORIAL_HASH` сюда не переносятся: в VPN-клиенте
 * они читались бы как реальная слежка (правило достоверности, `docs/versions/0.8.7.md` → 3.3).
 */
object ObservationLog {
    /** Смена состояния подключения: `old`/`new` — строки состояния хоста. */
    fun stateChanged(old: String, new: String): String = t("s2e9476e98a", "[SHIELD] СОСТОЯНИЕ :: {0} → {1}", old, new)

    /** Подписка синхронизирована: имя и **реальное** число серверов. */
    fun subscriptionSynced(name: String, count: Int): String = t("sb573a951c4", "[QUADJET] ПОДПИСКА \\\"{0}\\\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: {1}", name, count)

    /** Geo-базы обновлены: вид (`geoip`/`geosite`) и **реальное** число записей. */
    fun geoUpdated(kind: String, count: Int): String = t("s075289035a", "[INSIGHT] GEO-БАЗА {0} :: ОБНОВЛЕНА :: ЗАПИСЕЙ: {1}", kind, count)

    /** Выбран узел: реальное кодовое имя ([ZolaLore.codeNameOfNode]); `null` — узел отключён. */
    fun nodeChosen(codename: String?): String =
        if (codename == null) tr("s168aa922e5") else t("s1c6d6ab1e7", "[TVA] УЗЕЛ {0} :: ВЫБРАН", codename)

    /** Проверка обновлений: канал и результат (`обновлений нет` / `доступна 0.8.8` / `ошибка`). */
    fun updateChecked(channel: String, result: String): String = t("s462d81a72c", "[QUADJET] КАНАЛ ОБНОВЛЕНИЙ {0} :: ПРОВЕРКА :: {1}", channel, result)

    /** Все шаблоны строк этого файла — для линтера ([LoreLint]). */
    fun allLoreStrings(): List<String> = listOf(
        stateChanged("a", "b"), subscriptionSynced("s", 1), geoUpdated("geoip", 1), nodeChosen("X"), nodeChosen(null), updateChecked("stable", "ok"),
    )
}
