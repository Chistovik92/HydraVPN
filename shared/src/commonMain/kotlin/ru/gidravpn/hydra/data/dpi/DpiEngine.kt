package ru.gidravpn.hydra.data.dpi

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Движок обхода DPI (0.8.6). Оба — локальный SOCKS5-прокси-подпроцесс с одним и тем же местом в схеме подключения
 * («клиент → SOCKS5 движка → sing-box → tun»), поэтому движок — это поле настроек/профиля, а не отдельный протокол:
 *  - [BYEDPI] — ByeDPI (`ciadpi`, github.com/hufrea/byedpi, MIT): режет, подделывает и переставляет первые пакеты;
 *  - [SPOOFDPI] — SpoofDPI (github.com/xvzc/spoofdpi, Apache-2.0): другой набор приёмов — разрез ClientHello по SNI,
 *    первому байту, случайно, «заикание» фейков, подмена TTL.
 *
 * Стратегия (`DpiSettings.strategy`) — аргументы выбранного движка; списки — [DpiStrategies.presets].
 */
enum class DpiEngine(val id: String, val label: String) {
    BYEDPI("byedpi", "ByeDPI"),
    SPOOFDPI("spoofdpi", "SpoofDPI");

    companion object {
        /** Неизвестный или отсутствующий id (состояние до 0.8.6) — ByeDPI. */
        fun fromId(id: String?): DpiEngine = entries.firstOrNull { it.id == id } ?: BYEDPI

        /** Движок профиля «Обход DPI»: `extra.engine` (0.8.6). */
        fun of(profile: ServerProfile): DpiEngine =
            fromId(runCatching { JSONObject(profile.extra).optString("engine") }.getOrNull())

        /** Записать движок в `extra` профиля (движок по умолчанию не пишется — профиль и ссылка не меняются). */
        fun withEngine(profile: ServerProfile, engine: DpiEngine): ServerProfile {
            val o = runCatching { JSONObject(profile.extra) }.getOrDefault(JSONObject())
            if (engine == BYEDPI) o.remove("engine") else o.put("engine", engine.id)
            return profile.copy(extra = o.toString())
        }
    }
}
