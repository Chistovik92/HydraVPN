package ru.gidravpn.hydra.data.model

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
    fun stateChanged(old: String, new: String): String = "[SHIELD] СОСТОЯНИЕ :: $old → $new"

    /** Подписка синхронизирована: имя и **реальное** число серверов. */
    fun subscriptionSynced(name: String, count: Int): String = "[QUADJET] ПОДПИСКА \"$name\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: $count"

    /** Geo-базы обновлены: вид (`geoip`/`geosite`) и **реальное** число записей. */
    fun geoUpdated(kind: String, count: Int): String = "[INSIGHT] GEO-БАЗА $kind :: ОБНОВЛЕНА :: ЗАПИСЕЙ: $count"

    /** Выбран узел: реальное кодовое имя ([ZolaLore.codeNameOfNode]); `null` — узел отключён. */
    fun nodeChosen(codename: String?): String =
        if (codename == null) "[TVA] УЗЕЛ :: НЕ ВЫБРАН" else "[TVA] УЗЕЛ $codename :: ВЫБРАН"

    /** Проверка обновлений: канал и результат (`обновлений нет` / `доступна 0.8.8` / `ошибка`). */
    fun updateChecked(channel: String, result: String): String = "[QUADJET] КАНАЛ ОБНОВЛЕНИЙ $channel :: ПРОВЕРКА :: $result"

    /** Все шаблоны строк этого файла — для линтера ([LoreLint]). */
    fun allLoreStrings(): List<String> = listOf(
        stateChanged("a", "b"), subscriptionSynced("s", 1), geoUpdated("geoip", 1), nodeChosen("X"), nodeChosen(null), updateChecked("stable", "ok"),
    )
}
