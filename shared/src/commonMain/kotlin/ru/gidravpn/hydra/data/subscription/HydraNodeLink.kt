package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Единый вход для схемы `hydra://` (зарегистрирована на всех платформах с 0.8.4-rc1). Обработчики импорта
 * на ПК, Android и iOS разбирают ссылку только через него и не знают внутренних префиксов:
 *  - [Subscription] — `hydra://crypt1/…`, зашифрованный адрес подписки ([HydraCryptLink]);
 *  - [Server] — `hydra://node1/…`, сервер целиком ([HydraNodeLink]).
 */
sealed interface HydraLink {
    data class Subscription(val url: String, val name: String?) : HydraLink
    data class Server(val profile: ServerProfile) : HydraLink

    companion object {
        /** null — ссылка повреждена, создана другой версией Hydra или это не наша схема. */
        fun decode(link: String): HydraLink? =
            HydraNodeLink.parse(link)?.let { Server(it) } ?: HydraCryptLink.decode(link)?.let { Subscription(it.url, it.name) }
    }
}

/**
 * Сервер без общепринятой ссылки (Sudoku, Bond, Call tunnel, обратный Tunnel, ShadowTLS — их outbound даёт
 * только форк hiddify-sing-box) — формат Hydra `hydra://node1/<base64url>`.
 *
 * Полезная нагрузка — компактный JSON с фиксированным порядком ключей (байты детерминированы — закреплены
 * тест-векторы): `{"v":1,"p":<protocolId>,"n":<имя>,"a":<адрес>,"o":<порт>,"k":<uuid/пароль>,"f":<flow>,
 * "s":<sni>,"t":<транспорт>,"r":<путь>,"e":<security>,"l":<alpn>,"i":<fp>,"x":<extra-объект>}`.
 * Открытый текст, как у всех остальных ссылок (`vless://` и т.п.): спрятать адрес от сканеров можно только
 * для подписок (`hydra://crypt1/`).
 */
object HydraNodeLink {
    const val PREFIX = "hydra://node1/"
    const val VERSION = 1
    private const val MAX_PAYLOAD = 64 * 1024

    /** Профиль → ссылка. null — неизвестный протокол или профиль слишком большой. */
    @OptIn(ExperimentalEncodingApi::class)
    fun build(p: ServerProfile): String? {
        if (p.protocol == null) return null
        val extra = runCatching { JSONObject(p.extra) }.getOrNull() ?: return null
        fun j(v: String) = HydraCryptLink.jsonString(v)
        val json = "{\"v\":$VERSION,\"p\":${j(p.protocolId)},\"n\":${j(p.name.take(256))},\"a\":${j(p.address)}," +
            "\"o\":${p.port},\"k\":${j(p.uuidOrPassword)},\"f\":${j(p.flow)},\"s\":${j(p.sni)},\"t\":${j(p.transport)}," +
            "\"r\":${j(p.transportPath)},\"e\":${j(p.security)},\"l\":${j(p.alpn)},\"i\":${j(p.fingerprint)},\"x\":${sorted(extra)}}"
        val link = PREFIX + Base64.UrlSafe.encode(json.toByteArray(Charsets.UTF_8))
        return link.takeIf { it.length - PREFIX.length <= MAX_PAYLOAD }
    }

    /** `hydra://node1/…` → профиль. null — не наш префикс, payload повреждён или протокол неизвестен. */
    @OptIn(ExperimentalEncodingApi::class)
    fun parse(link: String): ServerProfile? {
        val t = link.trim()
        if (!t.lowercase().startsWith(PREFIX)) return null
        val payload = t.substring(PREFIX.length).trimEnd('/').substringBefore('#')
        if (payload.isEmpty() || payload.length > MAX_PAYLOAD) return null
        val json = runCatching { JSONObject(String(Base64.UrlSafe.decode(payload), Charsets.UTF_8)) }.getOrNull() ?: return null
        if (json.optInt("v", 0) != VERSION) return null
        val protocol = Protocol.fromId(json.optString("p")) ?: return null
        val extra = json.optJSONObject("x") ?: return null
        return ServerProfile(
            name = json.optString("n").ifBlank { "${protocol.displayName} ${json.optString("a")}" },
            protocolId = protocol.id,
            address = json.optString("a"),
            port = json.optInt("o").coerceIn(0, 65535),
            uuidOrPassword = json.optString("k"),
            flow = json.optString("f"),
            sni = json.optString("s"),
            transport = json.optString("t").ifBlank { "tcp" },
            transportPath = json.optString("r"),
            security = json.optString("e").ifBlank { "none" },
            alpn = json.optString("l"),
            fingerprint = json.optString("i").ifBlank { "chrome" },
            extra = extra.toString(),
        )
    }

    /** Ключи объекта — по алфавиту, рекурсивно: байты ссылки не зависят от реализации org.json на платформе. */
    private fun sorted(o: Any?): String = when (o) {
        is JSONObject -> o.keys().asSequence().sorted().joinToString(",", "{", "}") { HydraCryptLink.jsonString(it) + ":" + sorted(o.get(it)) }
        is org.json.JSONArray -> (0 until o.length()).joinToString(",", "[", "]") { sorted(o.get(it)) }
        is String -> HydraCryptLink.jsonString(o)
        else -> o.toString()
    }
}
