package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.i18n.tr

import org.json.JSONObject
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Ссылка профиля «Обход DPI» (0.7.13): `byedpi://?s=<стратегия, URL-кодированная>&e=<движок>#<имя>`.
 * Стратегия — аргументы движка (см. [DpiStrategies]); пустая или битая — [DpiStrategies.defaultFor] движка из ссылки.
 * Движок `e` (0.8.6): `spoofdpi` для SpoofDPI; отсутствует — ByeDPI (ссылка профилей ByeDPI не изменилась).
 * Профиль: address = 127.0.0.1, порт не используется, стратегия — в extra.strategy, движок — в extra.engine.
 */
object ByeDpiLink {

    private const val PREFIX = "byedpi://"

    fun parse(link: String): ServerProfile? {
        if (!link.startsWith(PREFIX, ignoreCase = true)) return null
        val body = link.substring(PREFIX.length)
        val name = decode(body.substringAfter('#', "")).ifBlank { tr("s391eb47591") }
        val params = body.substringBefore('#').substringAfter('?', "").split('&')
        val engine = DpiEngine.fromId(params.firstOrNull { it.startsWith("e=") }?.substring(2))
        // строгий декодер: битая кодировка → умолчание своего движка, а не сырая строка в аргументы движка.
        // Недопустимый UTF-8 декодер не отклоняет, а заменяет на U+FFFD — это тоже битая кодировка.
        val s = params.firstOrNull { it.startsWith("s=") }?.substring(2)
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()?.takeUnless { c -> c.contains('\uFFFD') } }
            .orEmpty().ifBlank { DpiStrategies.defaultFor(engine) }
        return DpiEngine.withEngine(ServerProfile(name = name, protocolId = Protocol.BYEDPI.id, address = "127.0.0.1", port = DpiSettings.DEFAULT_PORT,
            extra = JSONObject().put("strategy", s).toString(), flag = "🛡️"), engine)
    }

    fun build(p: ServerProfile): String {
        val engine = DpiEngine.of(p)
        val s = runCatching { JSONObject(p.extra).optString("strategy") }.getOrDefault("").ifBlank { DpiStrategies.defaultFor(engine) }
        return "$PREFIX?s=${enc(s)}" + (if (engine == DpiEngine.BYEDPI) "" else "&e=${engine.id}") + "#${enc(p.name)}"
    }

    /** Профиль «Обход DPI» с заданной стратегией и движком. */
    fun profile(name: String, strategy: String, engine: DpiEngine): ServerProfile =
        DpiEngine.withEngine(ServerProfile(name = name, protocolId = Protocol.BYEDPI.id, address = "127.0.0.1", port = DpiSettings.DEFAULT_PORT,
            extra = JSONObject().put("strategy", strategy).toString(), flag = "🛡️"), engine)
}
