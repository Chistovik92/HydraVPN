package ru.gidravpn.hydra.data.dpi

/**
 * Уровень скана мастера подбора — порт `SCANLEVEL` из blockcheck2 (zapret2, `blockcheck.sh`, master `5fa754d`):
 *
 *  - [QUICK] — «scan as fast as possible to reveal any working strategy» (blockcheck.sh:2047): первые [DpiProbe.QUICK] готовых
 *    стратегий движка, остановка на первой, открывающей всё (`[ "$SCANLEVEL" = force ] || return 0`, 1322/1328);
 *  - [STANDARD] — «do investigation what works on your DPI» (2048; умолчание blockcheck2, 2044): все готовые стратегии;
 *  - [FORCE] — «scan maximum despite of result» (2049): готовые + скан TTL (`25-fake.sh`: `MIN_TTL=1`, `MAX_TTL=12`, 42-43), без
 *    остановки на первой удаче (1322, 1374, 1407) и даже тогда, когда сайт открывается без обхода (`check_domain_prolog`, 1752-1754:
 *    «working without bypass» → `[ "$SCANLEVEL" = force ] || return 1`).
 *
 * До этого в мастере был переключатель «быстро / тщательно» (в настройках не сохранялся, уровень передавался как `full: Boolean`).
 * Соответствие: «быстро» (`full=false`) → [QUICK] — тот же список и та же остановка; «тщательно» (`full=true`) → [FORCE] — тот же
 * список (все стратегии со сканом TTL): уровень, который проверяет все стратегии, blockcheck2 называет именно force. Умолчание —
 * как раньше, быстрый режим.
 */
enum class DpiScanLevel(val id: String) {
    QUICK("quick"),
    STANDARD("standard"),
    FORCE("force");

    companion object {
        /** Значение из JSON настроек; отсутствующее, пустое и неизвестное — [QUICK] (как раньше: `full=false`). Старое `full` — [FORCE]. */
        fun fromId(s: String?): DpiScanLevel = when (s?.trim()?.lowercase()) {
            STANDARD.id -> STANDARD
            FORCE.id, "full" -> FORCE
            else -> QUICK
        }
    }
}
