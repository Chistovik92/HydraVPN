package ru.gidravpn.hydra.data.model

import org.json.JSONObject
import ru.gidravpn.hydra.data.routing.viaOf

/**
 * Профиль домена сервера (0.8.6-a2) — как в панели Hiddify (`DomainType`): `direct`, `cdn`, `relay`.
 *
 * Это свойство самого сервера — каким способом выдан его домен, — а не маршрут для трафика пользователя.
 * - [DIRECT] — домен указывает прямо на сервер, сертификат свой (или REALITY без домена);
 * - [CDN] — домен обслуживает CDN (Cloudflare и аналоги), трафик до сервера идёт через неё;
 * - [RELAY] — цепочка «переход → выходной узел»: сервер доступен через другой узел Hydra;
 * - [REALITY] — своего домена и сертификата нет, маскировка под чужой SNI.
 *
 * Профиль хранится в `extra.domain_profile`; если подписка его не принесла — выводится по адресу
 * и параметрам подключения ([DomainProfiles.infer]). Ручной выбор всегда сильнее вывода.
 */
enum class DomainProfile(val id: String) {
    DIRECT("direct"), CDN("cdn"), RELAY("relay"), REALITY("reality");

    companion object {
        fun fromId(id: String?): DomainProfile? = id?.trim()?.lowercase()?.let { v -> entries.firstOrNull { it.id == v } }
    }
}

object DomainProfiles {
    /** Ключ профиля в `ServerProfile.extra`. */
    const val KEY = "domain_profile"

    /** Домены, которые всегда обслуживает CDN Cloudflare. */
    private val CDN_SUFFIXES = listOf("workers.dev", "pages.dev", "trycloudflare.com", "workers.cloudflare.com")

    /** Порты, на которых CDN принимает HTTPS/HTTP-трафик. */
    private val CDN_PORTS = setOf(80, 443, 2052, 2053, 2082, 2083, 2086, 2087, 2095, 2096, 8080, 8443, 8880)

    /** Параметры подключения, с которыми домен обычно стоит за CDN. */
    private val CDN_TRANSPORTS = setOf("ws", "grpc", "httpupgrade", "h2", "xhttp", "http", "splithttp")

    /** Профиль сервера: ручной выбор из `extra`, иначе вывод по адресу и параметрам. */
    fun of(p: ServerProfile): DomainProfile = stored(p) ?: infer(p)

    /**
     * Пинг до такого сервера не измеряется (0.8.6-b2): каскад или обход DPI (`via`), профиль CDN или ретранслятора.
     * Задержка до адреса не относится к пути трафика — он идёт через промежуточный узел.
     */
    fun pingNotApplicable(p: ServerProfile): Boolean =
        viaOf(p) != null || of(p) == DomainProfile.CDN || of(p) == DomainProfile.RELAY

    /** Профиль, записанный в `extra` (подпиской или вручную); null — не записан. */
    fun stored(p: ServerProfile): DomainProfile? = DomainProfile.fromId(runCatching { JSONObject(p.extra).optString(KEY) }.getOrNull())

    /** Вывод профиля по тому, что уже известно о сервере. */
    fun infer(p: ServerProfile): DomainProfile {
        if (isReality(p)) return DomainProfile.REALITY
        if (viaOf(p) != null) return DomainProfile.RELAY
        if (isCdn(p)) return DomainProfile.CDN
        return DomainProfile.DIRECT
    }

    /** Профиль домена сервера в стиле Hiddify (`DomainType`): `fake` — REALITY, `sub_link_only` не различается. */
    fun fromHiddify(type: String?): DomainProfile? = when (type?.trim()?.lowercase()) {
        "direct" -> DomainProfile.DIRECT
        "cdn" -> DomainProfile.CDN
        "relay" -> DomainProfile.RELAY
        "fake" -> DomainProfile.REALITY
        else -> null
    }

    /** Параметр ссылки с профилем домена (`?dp=cdn`): Hydra добавляет его при экспорте и читает при импорте. */
    const val LINK_PARAM = "dp"

    /** Ручной выбор профиля из ссылки: параметр [LINK_PARAM] либо метка Hiddify в имени («Имя | CDN | …»). */
    private val LINK_DP = Regex("""[?&]$LINK_PARAM=([a-zA-Z]+)""")

    /** Профиль домена, записанный в ссылке, и имя без метки Hiddify. */
    data class LinkDomain(val profile: DomainProfile?, val name: String?)

    /**
     * Профиль домена из ссылки (0.8.6-b): параметр `dp=` сильнее; иначе метка в имени, как её пишет Hiddify-Manager
     * (`Сервер | CDN |`, `| RELAY |`, `| DIRECT |`, `| FAKE |`). null — в ссылке профиля нет, имя не меняется.
     */
    fun fromLink(link: String): LinkDomain {
        val query = LINK_DP.find(link)?.groupValues?.get(1)?.let { DomainProfile.fromId(it) }
        val fragment = runCatching { java.net.URLDecoder.decode(link.substringAfterLast('#', ""), "UTF-8") }.getOrDefault("").trim()
        // имя «Сервер | CDN | CHAIN(x)» → профиль CDN, имя «Сервер | CHAIN(x)»; нескольких меток — последняя
        val parts = fragment.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        val byTitle = parts.mapNotNull { fromHiddify(it.lowercase()) }.lastOrNull()
        val clean = parts.filterNot { fromHiddify(it.lowercase()) != null }.joinToString(" | ")
        return LinkDomain(query ?: byTitle, clean.takeIf { clean != fragment.trim() && clean.isNotEmpty() })
    }

    /** Дописать ручной выбор профиля в ссылку (`&dp=cdn`), если она уже несёт параметры и профиля в ней нет. */
    fun decorate(p: ServerProfile, link: String?): String? {
        val stored = stored(p) ?: return link
        if (link == null || '?' !in link || LINK_DP.containsMatchIn(link)) return link
        val at = link.indexOf('?')
        return link.substring(0, at + 1) + "$LINK_PARAM=${stored.id}&" + link.substring(at + 1)
    }

    /** Записать выбор профиля; null — убрать запись и снова выводить автоматически. */
    fun with(p: ServerProfile, profile: DomainProfile?): ServerProfile {
        val o = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        if (profile == null) o.remove(KEY) else o.put(KEY, profile.id)
        return p.copy(extra = o.toString())
    }

    /** REALITY: включена в профиле (security или ключ реальности в `extra`). */
    fun isReality(p: ServerProfile): Boolean {
        if (p.security.equals("reality", ignoreCase = true)) return true
        return runCatching { JSONObject(p.extra).has("reality_pbk") && !JSONObject(p.extra).optString("reality_pbk").isNullOrBlank() }.getOrDefault(false)
    }

    /** Домен за CDN: известный домен Cloudflare либо CDN-порт с транспортом, который CDN умеет проксировать. */
    fun isCdn(p: ServerProfile): Boolean {
        val host = p.address.trim().trimEnd('.').lowercase()
        if (host.isEmpty() || isIpAddress(host)) return false
        if (CDN_SUFFIXES.any { host == it || host.endsWith(".$it") }) return true
        val behindCdnHost = runCatching {
            val o = JSONObject(p.extra)
            listOf("ws_host", "host", "http_host").any { o.optString(it).isNotBlank() }
        }.getOrDefault(false)
        val sniDiffers = p.sni.isNotBlank() && !p.sni.equals(host, ignoreCase = true)
        return p.port in CDN_PORTS && (behindCdnHost || sniDiffers) && p.transport.lowercase() in CDN_TRANSPORTS
    }

    /** Адрес — голый IP (IPv4 или IPv6): за CDN такой адрес не используется. */
    fun isIpAddress(host: String): Boolean =
        host.contains(':') || host.split('.').let { parts -> parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) && (it.toIntOrNull() ?: 999) <= 255 } }
}
