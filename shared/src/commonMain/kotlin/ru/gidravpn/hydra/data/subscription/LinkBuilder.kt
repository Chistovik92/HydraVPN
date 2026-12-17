package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import java.util.Base64

/**
 * Профиль → ссылка для обмена (0.6.18+): обратное к [LinkParser]. Получившуюся
 * строку принимает любой клиент экосистемы (v2rayNG, Hiddify, Streisand…) и сама
 * Hydra через «умный импорт».
 *
 * Поля, которых у профиля нет (или они равны значению по умолчанию), в ссылку не
 * попадают — она остаётся короткой, а короткая ссылка помещается в QR.
 * Возвращает null для протоколов без общепринятого формата ссылки (PPTP недоступен; olcRTC — compact URI из docs/uri.md).
 */
object LinkBuilder {

    fun toLink(p: ServerProfile): String? {
        val protocol = p.protocol ?: return null
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        return when (protocol) {
            Protocol.VLESS -> vless(p, extra)
            Protocol.TROJAN -> trojan(p, extra)
            Protocol.VMESS -> vmess(p, extra)
            Protocol.SHADOWSOCKS -> shadowsocks(p, extra)
            Protocol.HYSTERIA2 -> hysteria2(p, extra)
            Protocol.TUIC -> tuic(p, extra)
            Protocol.ANYTLS -> anytls(p, extra)
            Protocol.SNELL -> snell(p, extra)
            Protocol.SSH -> ssh(p, extra)
            Protocol.SSTP, Protocol.L2TP -> userPass(p, extra, protocol.id)
            Protocol.WIREGUARD -> wireguard(p, "wireguard")
            Protocol.AMNEZIAWG -> wireguard(p, "awg")
            Protocol.OLCRTC -> OlcRtcLink.build(p)
            Protocol.OPENFLUX -> OpenFluxLink.build(p)
            Protocol.BYEDPI -> ByeDpiLink.build(p)
            // 0.8.6: WDTT — основная ссылка upstream qwdtt://config (только VK Teams, без hashes); без адреса — hydra://node1/
            Protocol.WDTT -> WdttLink.build(p) ?: HydraNodeLink.build(p)
            // 0.8.6: Slipstream — формат Hydra `slipstream://домен@резолвер[:порт]?…` (у апстрима своей ссылки нет)
            Protocol.SLIPSTREAM -> SlipstreamLink.build(p)
            // 0.8.6: форматы Hiddify (mierus://, psiphon://, …); без общей ссылки (Sudoku, Bond…) — hydra://node1/
            in HiddifyLinks.FORK_ONLY -> HiddifyLinks.toLink(p) ?: HydraNodeLink.build(p)
            else -> null
        }?.let { decorateDomain(p, it) }
    }

    /** 0.8.6-b: ручной выбор профиля домена уходит в ссылку параметром `dp=` (кроме ссылок без параметров: base64-тело). */
    private fun decorateDomain(p: ServerProfile, link: String): String? =
        if (p.protocol == Protocol.VMESS || p.protocol == Protocol.WIREGUARD || p.protocol == Protocol.AMNEZIAWG) link
        else DomainProfiles.decorate(p, link)

    private fun vless(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        q["encryption"] = extra.optString("encryption").ifBlank { "none" }
        q["type"] = p.transport
        q["security"] = p.security
        if (p.flow.isNotEmpty()) q["flow"] = p.flow
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        if (p.alpn.isNotEmpty()) q["alpn"] = p.alpn
        if (p.fingerprint.isNotEmpty() && p.security != "none") q["fp"] = p.fingerprint
        transportPath(p)?.let { (k, v) -> q[k] = v }
        extra.optString("reality_pbk").takeIf { it.isNotEmpty() }?.let { q["pbk"] = it }
        extra.optString("reality_sid").takeIf { it.isNotEmpty() }?.let { q["sid"] = it }
        HiddifyLinks.echQuery(extra).forEach { (k, v) -> if (k !in q) q[k] = v }
        forkParams(p, extra, q)
        return "vless://${p.uuidOrPassword}@${linkHost(p.address)}:${p.port}${queryStr(q)}#${enc(p.name)}"
    }

    private fun trojan(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        q["security"] = p.security
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        q["type"] = p.transport
        if (p.alpn.isNotEmpty()) q["alpn"] = p.alpn
        transportPath(p)?.let { (k, v) -> q[k] = v }
        HiddifyLinks.echQuery(extra).forEach { (k, v) -> if (k !in q) q[k] = v }
        forkParams(p, extra, q)
        return "trojan://${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}${queryStr(q)}#${enc(p.name)}"
    }

    /** Параметры, которые понимает только форк (xHTTP, XDRIVE, mKCP, finalmask, мультиплексирование). */
    private fun forkParams(p: ServerProfile, extra: JSONObject, q: LinkedHashMap<String, String>) {
        HiddifyLinks.transportQuery(p, extra).forEach { (k, v) -> if (k !in q) q[k] = v }
    }

    private fun vmess(p: ServerProfile, extra: JSONObject): String {
        val json = JSONObject().apply {
            put("v", "2")
            put("ps", p.name)
            put("add", p.address)
            put("port", p.port.toString())
            put("id", p.uuidOrPassword)
            put("aid", extra.optInt("aid", 0).toString())
            put("scy", "auto")
            put("net", p.transport)
            put("type", "none")
            put("host", p.sni)
            put("path", p.transportPath)
            put("tls", if (p.security == "tls") "tls" else "")
            put("sni", p.sni)
            put("alpn", p.alpn)
        }
        return "vmess://" + Base64.getEncoder().encodeToString(json.toString().toByteArray())
    }

    private fun shadowsocks(p: ServerProfile, extra: JSONObject): String {
        val method = extra.optString("method", "aes-256-gcm")
        val userInfo = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("$method:${p.uuidOrPassword}".toByteArray())
        return "ss://$userInfo@${linkHost(p.address)}:${p.port}#${enc(p.name)}"
    }

    private fun hysteria2(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        HiddifyLinks.echQuery(extra).forEach { (k, v) -> q[k] = v }
        extra.optString("obfs").takeIf { it.isNotEmpty() }?.let { q["obfs"] = it }
        extra.optString("obfs_password").takeIf { it.isNotEmpty() }?.let { q["obfs-password"] = it }
        val qs = queryStr(q)
        return "hysteria2://${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}$qs#${enc(p.name)}"
    }

    private fun tuic(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        if (p.alpn.isNotEmpty()) q["alpn"] = p.alpn
        HiddifyLinks.echQuery(extra).forEach { (k, v) -> q[k] = v }
        extra.optString("congestion_control").takeIf { it.isNotEmpty() }?.let { q["congestion_control"] = it }
        val qs = queryStr(q)
        val pass = extra.optString("password")
        return "tuic://${p.uuidOrPassword}:${enc(pass)}@${linkHost(p.address)}:${p.port}$qs#${enc(p.name)}"
    }

    // anytls://password@host:port?sni=...#name
    private fun anytls(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        if (p.alpn.isNotEmpty()) q["alpn"] = p.alpn
        if (extra.optBoolean("insecure", false)) q["insecure"] = "1"
        HiddifyLinks.echQuery(extra).forEach { (k, v) -> q[k] = v }
        extra.optString("fingerprint").takeIf { it.isNotEmpty() && it != "chrome" }?.let { q["fp"] = it }
        val qs = queryStr(q)
        return "anytls://${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}$qs#${enc(p.name)}"
    }

    // snell://host:port?psk=...&version=4#name
    private fun snell(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        q["psk"] = p.uuidOrPassword
        q["version"] = extra.optInt("version", 4).toString()
        extra.optString("userkey").takeIf { it.isNotEmpty() }?.let { q["userkey"] = it }
        return "snell://${linkHost(p.address)}:${p.port}?${queryStr(q)}#${enc(p.name)}"
    }

    // ssh://user:password@host:port#name | ssh://user@host:port?private_key=...&host_key=...
    private fun ssh(p: ServerProfile, extra: JSONObject): String {
        val q = linkedMapOf<String, String>()
        extra.optString("private_key").takeIf { it.isNotEmpty() }?.let {
            q["private_key"] = it
            extra.optString("private_key_passphrase").takeIf { p -> p.isNotEmpty() }?.let { p -> q["private_key_passphrase"] = p }
        }
        extra.optString("host_key").takeIf { it.isNotEmpty() }?.let { q["host_key"] = it }
        val qs = queryStr(q)
        val user = enc(extra.optString("username"))
        val userInfo = if (extra.optString("private_key").isEmpty() && p.uuidOrPassword.isNotEmpty())
            "$user:${enc(p.uuidOrPassword)}" else user
        return "ssh://$userInfo@${linkHost(p.address)}:${p.port}$qs#${enc(p.name)}"
    }

    private fun userPass(p: ServerProfile, extra: JSONObject, scheme: String): String {
        val q = linkedMapOf<String, String>()
        if (p.sni.isNotEmpty()) q["sni"] = p.sni
        if (extra.has("allow_insecure")) q["allow_insecure"] = if (extra.optBoolean("allow_insecure")) "1" else "0"
        extra.optString("tunnel_secret").takeIf { it.isNotEmpty() }?.let { q["tunnel_secret"] = it }
        val qs = queryStr(q)
        val user = enc(extra.optString("username"))
        return "$scheme://$user:${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}$qs#${enc(p.name)}"
    }

    /** wireguard://<base64 .conf> — как принимает [WireGuardParser]. */
    private fun wireguard(p: ServerProfile, scheme: String): String {
        val conf = WireGuardConfigBuilder.buildConf(p)
        val body = Base64.getUrlEncoder().withoutPadding().encodeToString(conf.toByteArray())
        return "$scheme://$body#${enc(p.name)}"
    }

    // ----- helpers -----

    /** ws/http → path, grpc → serviceName; для tcp пути нет. */
    private fun transportPath(p: ServerProfile): Pair<String, String>? {
        if (p.transportPath.isEmpty()) return null
        return (if (p.transport == "grpc") "serviceName" else "path") to p.transportPath
    }
}