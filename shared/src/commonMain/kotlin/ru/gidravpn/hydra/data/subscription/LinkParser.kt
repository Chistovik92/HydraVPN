package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import org.json.JSONObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Парсер стандартных ссылок-конфигов, которые выдают панели x-ui / 3x-ui /
 * PasarGuard / Remnawave. Форматы соответствуют де-факто стандарту экосистемы
 * v2ray/Xray/sing-box. См. docs/PROTOCOLS.md.
 */
object LinkParser {

    /** Разбирает содержимое подписки: plain-список ссылок ИЛИ base64-блоб. */
    fun parseSubscription(raw: String, subscriptionId: Long? = null): List<ServerProfile> =
        parseSubscriptionDetailed(raw, subscriptionId).profiles

    fun parseSubscriptionDetailed(raw: String, subscriptionId: Long? = null): SubscriptionParseResult {
        val text = maybeBase64Decode(raw.trim())
        var failed = 0
        val profiles = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && "://" in it }
            .mapNotNull {
                val parsed = runCatching { parseLine(it) }.getOrNull()
                if (parsed == null) failed++
                parsed
            }
            .map { it.copy(subscriptionId = subscriptionId) }
            .toList()
        return SubscriptionParseResult(profiles, failed)
    }

    data class SubscriptionParseResult(val profiles: List<ServerProfile>, val failedLines: Int) {
        val complete get() = failedLines == 0
    }

    fun parseLine(link: String): ServerProfile? = parseLineRaw(link)?.let { withDomainFromLink(it, link) }

    /** 0.8.6-b: профиль домена из ссылки (параметр `dp=` или метка Hiddify в имени); метка из имени убирается. */
    private fun withDomainFromLink(p: ServerProfile, link: String): ServerProfile {
        val d = runCatching { DomainProfiles.fromLink(link) }.getOrNull() ?: return p
        return DomainProfiles.with(if (d.name != null) p.copy(name = d.name) else p, d.profile)
    }

    private fun parseLineRaw(link: String): ServerProfile? {
        val scheme = link.substringBefore("://").lowercase()
        return when (scheme) {
            "vless"     -> parseVless(link)
            "trojan"    -> parseTrojan(link)
            "vmess"     -> parseVmess(link)
            "ss"        -> parseShadowsocks(link)
            "hysteria2", "hy2" -> parseHysteria2(link)
            "tuic"      -> parseTuic(link)
            "anytls"    -> parseAnyTls(link)
            "snell"     -> parseSnell(link)
            "ssh"       -> parseSsh(link)
            "wireguard", "wg" -> WireGuardParser.toProfile(link, "WireGuard", isAmnezia = false)
            "awg", "amnezia" -> WireGuardParser.toProfile(link, "AmneziaWG", isAmnezia = true)
            // 3x-ui (0.8.2-a2) отдаёт AmneziaWG как `vpn://` + base64 готового .conf; формат AmneziaVPN (сжатый JSON) сюда не подходит — null
            "vpn" -> WireGuardParser.toProfile(link, "AmneziaWG", isAmnezia = false)
            "sstp"      -> parseUserPass(link, Protocol.SSTP, 443)
            "l2tp"      -> parseUserPass(link, Protocol.L2TP, 1701)
            "pptp"      -> parseUserPass(link, Protocol.PPTP, 1723)
            "olcrtc"    -> OlcRtcLink.parse(link)
            "openflux"  -> OpenFluxLink.parse(link)
            "byedpi"    -> ByeDpiLink.parse(link)
            "trusttunnel", "tt" -> TrustTunnelLink.parse(link)
            // 0.8.6: WDTT/qWDTT (WG поверх TURN ВКонтакте) — устаревшая wdtt:// и qwdtt://config
            "wdtt" -> WdttLink.parseLegacy(link)
            "qwdtt" -> WdttLink.parseQuery(link)
            // 0.8.6: Slipstream — `slipstream://домен@резолвер[:порт]?…` (формат Hydra, у апстрима своей ссылки нет)
            "slipstream" -> SlipstreamLink.parse(link)
            // 0.8.6: сервер без общепринятой ссылки (Sudoku, Bond, Call, ShadowTLS…) — формат Hydra
            "hydra" -> HydraNodeLink.parse(link)
            // 0.8.6: форматы экосистемы Hiddify (только форк hiddify-sing-box) — HiddifyLinks
            in HiddifyLinks.SCHEMES -> HiddifyLinks.parse(link)
            // 0.8.6: Naive — обычный `https://user:pass@host:port/` (без логина и пароля это не ссылка на сервер → null)
            "https" -> HiddifyLinks.parse(link)
            // 0.8.6: `qwdtt:config?…` (псевдоним схемы без «//») и JSON WDTT — сырой или в base64
            else -> if (link.startsWith("qwdtt:config", ignoreCase = true)) WdttLink.parseQuery(link)
            // вставленный целиком .conf (без схемы): AWG-параметры → AmneziaWG, иначе WireGuard
            else if ("[Interface]" in link) {
                // MULTILINE (0.8.0-rc4): без него «^» видел только первую строку, и AmneziaWG-.conf становился обычным WireGuard
                val awg = Regex("^\\s*(Jc|Jmin|Jmax|S[1-4]|H[1-4]|I[1-5]|HeaderProtectionKey|ContentPaddingAddition|RandomTrailers)\\s*=",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
                    .containsMatchIn(link)
                WireGuardParser.toProfile(link, if (awg) "AmneziaWG" else "WireGuard", isAmnezia = awg)
            } else WdttLink.parseJson(link) // JSON профиля WDTT без схемы: сырой или в base64
        }
    }

    // sstp://user:pass@host:port#name | l2tp://… | pptp://… (PPP-семейство, userspace)
    private fun parseUserPass(link: String, protocol: Protocol, defaultPort: Int): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        val userInfo = uri.userInfo.orEmpty()
        val user = decode(userInfo.substringBefore(":"))
        val pass = userInfo.substringAfter(":", "")
        return ServerProfile(
            name = tag(uri) ?: "${protocol.displayName} ${uri.host}",
            protocolId = protocol.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: defaultPort,
            uuidOrPassword = pass,
            sni = q["sni"].orEmpty(),
            extra = JSONObject().apply {
                put("username", user)
                q["allow_insecure"]?.let { put("allow_insecure", it == "1" || it == "true") }
                q["tunnel_secret"]?.let { put("tunnel_secret", it) }  // L2TP tunnel-auth
                q["mppe"]?.let { put("mppe", it) }  // PPTP: mppe=off - без шифрования
            }.toString(),
        )
    }

    // vless://uuid@host:port?type=ws&security=reality&pbk=...&sid=...&sni=...&flow=...#name
    private fun parseVless(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        val extra = JSONObject().apply {
            q["pbk"]?.let { put("reality_pbk", it) }
            q["sid"]?.let { put("reality_sid", it) }
            q["host"]?.takeIf { it.isNotBlank() }?.let { put("ws_host", it) }
            if (insecureFlag(q)) put("insecure", true)
            HiddifyLinks.readEchParams(q, this)   // 0.8.6: ECH
            HiddifyLinks.readTransportParams(q, this)   // 0.8.6: параметры, которые понимает только форк
        }
        return ServerProfile(
            name = tag(uri) ?: "VLESS ${uri.host}",
            protocolId = Protocol.VLESS.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = uri.userInfo.orEmpty(),
            flow = q["flow"].orEmpty(),
            sni = q["sni"] ?: q["host"].orEmpty(),
            transport = q["type"] ?: "tcp",
            transportPath = q["path"] ?: q["serviceName"].orEmpty(),
            security = q["security"] ?: "none",
            alpn = q["alpn"].orEmpty(),
            fingerprint = q["fp"] ?: "chrome",
            extra = extra.toString(),
        )
    }

    // trojan://password@host:port?sni=...&type=...#name
    private fun parseTrojan(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        return ServerProfile(
            name = tag(uri) ?: "Trojan ${uri.host}",
            protocolId = Protocol.TROJAN.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = uri.userInfo.orEmpty(),
            sni = q["sni"] ?: q["peer"].orEmpty(),
            transport = q["type"] ?: "tcp",
            transportPath = q["path"] ?: q["serviceName"].orEmpty(),
            security = q["security"] ?: "tls",
            alpn = q["alpn"].orEmpty(),
            extra = JSONObject().apply {
                q["host"]?.takeIf { it.isNotBlank() }?.let { put("ws_host", it) }
                // Trojan + REALITY (0.8.2-a2, 3x-ui): без ключа REALITY Xray не собирал конфиг («empty password»)
                q["pbk"]?.let { put("reality_pbk", it) }
                q["sid"]?.let { put("reality_sid", it) }
                if (insecureFlag(q)) put("insecure", true)
                HiddifyLinks.readEchParams(q, this)   // 0.8.6: ECH
                HiddifyLinks.readTransportParams(q, this)   // 0.8.6: параметры, которые понимает только форк
            }.toString(),
            fingerprint = q["fp"] ?: "chrome",
        )
    }

    // vmess://<base64 json>
    private fun parseVmess(link: String): ServerProfile {
        val json = JSONObject(String(b64(link.removePrefix("vmess://"))))
        return ServerProfile(
            name = json.optString("ps").ifBlank { "VMess ${json.optString("add")}" },
            protocolId = Protocol.VMESS.id,
            address = json.optString("add"),
            port = json.optInt("port", 443),
            uuidOrPassword = json.optString("id"),
            sni = json.optString("sni").ifBlank { json.optString("host") },
            transport = json.optString("net", "tcp"),
            transportPath = json.optString("path"),
            security = if (json.optString("tls") == "tls") "tls" else "none",
            alpn = json.optString("alpn"),
            extra = JSONObject().put("aid", json.optInt("aid", 0))
                .apply { json.optString("host").takeIf { it.isNotBlank() }?.let { put("ws_host", it) } }.toString(),
        )
    }

    // ss://base64(method:password)@host:port#name   ИЛИ   ss://base64(method:password@host:port)#name
    private fun parseShadowsocks(link: String): ServerProfile {
        val body = link.removePrefix("ss://")
        val name = body.substringAfter("#", "").let { if (it.isEmpty()) "" else decode(it) }
        val core = body.substringBefore("#")
        val (method, password, host, port) = decodeSs(core)
        return ServerProfile(
            name = name.ifBlank { "SS $host" },
            protocolId = Protocol.SHADOWSOCKS.id,
            address = host, port = port,
            uuidOrPassword = password,
            extra = JSONObject().put("method", method).toString(),
        )
    }

    // hysteria2://password@host:port?sni=...&obfs=...#name
    private fun parseHysteria2(link: String): ServerProfile {
        val uri = UriParser.parse(link.replaceFirst("hy2://", "hysteria2://"))
        val q = uri.queryMap()
        return ServerProfile(
            name = tag(uri) ?: "Hysteria2 ${uri.host}",
            protocolId = Protocol.HYSTERIA2.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = uri.userInfo.orEmpty(),
            sni = q["sni"].orEmpty(),
            security = "tls",
            extra = JSONObject().apply {
                q["obfs"]?.let { put("obfs", it) }
                q["obfs-password"]?.let { put("obfs_password", it) }
                if (insecureFlag(q)) put("insecure", true)
                HiddifyLinks.readEchParams(q, this)   // 0.8.6: ECH
            }.toString(),
        )
    }

    // tuic://uuid:password@host:port?sni=...&congestion_control=bbr#name
    private fun parseTuic(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        val userInfo = uri.userInfo.orEmpty()
        val uuid = userInfo.substringBefore(":")
        val pass = userInfo.substringAfter(":", "")
        return ServerProfile(
            name = tag(uri) ?: "TUIC ${uri.host}",
            protocolId = Protocol.TUIC.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = uuid,
            sni = q["sni"].orEmpty(),
            security = "tls",
            alpn = q["alpn"] ?: "h3",
            extra = JSONObject().apply {
                put("password", pass)
                put("congestion_control", q["congestion_control"] ?: "bbr")
                if (insecureFlag(q)) put("insecure", true)
                HiddifyLinks.readEchParams(q, this)   // 0.8.6: ECH
            }.toString(),
        )
    }

    // anytls://password@host:port?sni=...&insecure=1#name
    private fun parseAnyTls(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        return ServerProfile(
            name = tag(uri) ?: "AnyTLS ${uri.host}",
            protocolId = Protocol.ANYTLS.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = decode(uri.userInfo.orEmpty()),
            sni = q["sni"].orEmpty(),
            security = "tls",
            alpn = q["alpn"].orEmpty(),
            fingerprint = q["fp"] ?: "chrome",
            extra = JSONObject().apply {
                if (insecureFlag(q)) put("insecure", true)
                HiddifyLinks.readEchParams(q, this)   // 0.8.6: ECH
            }.toString(),
        )
    }

    // snell://host:port?psk=...&version=4#name
    private fun parseSnell(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        return ServerProfile(
            name = tag(uri) ?: "Snell ${uri.host}",
            protocolId = Protocol.SNELL.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 443,
            uuidOrPassword = q["psk"].orEmpty(),
            sni = q["sni"].orEmpty(),
            extra = JSONObject().apply {
                put("version", q["version"]?.toIntOrNull() ?: 4)
                q["userkey"]?.let { put("userkey", it) }
            }.toString(),
        )
    }

    // ssh://user:password@host:port#name | ssh://user@host:port?private_key=...&host_key=...
    private fun parseSsh(link: String): ServerProfile {
        val uri = UriParser.parse(link)
        val q = uri.queryMap()
        val userInfo = uri.userInfo.orEmpty()
        val user = decode(userInfo.substringBefore(":"))
        val pass = userInfo.substringAfter(":", "")
        return ServerProfile(
            name = tag(uri) ?: "SSH ${uri.host}",
            protocolId = Protocol.SSH.id,
            address = uri.host.orEmpty().removeSurrounding("[", "]"),
            port = uri.port.takeIf { it > 0 } ?: 22,
            uuidOrPassword = pass,
            extra = JSONObject().apply {
                put("username", user)
                q["private_key"]?.let { put("private_key", it) }
                q["private_key_passphrase"]?.let { put("private_key_passphrase", it) }
                q["host_key"]?.let { put("host_key", it) }
            }.toString(),
        )
    }

    // ----- helpers -----
    private fun insecureFlag(q: Map<String, String>) =
        listOf("insecure", "allowInsecure", "allow_insecure").any { q[it] == "1" || q[it].equals("true", true) }

    private fun tag(uri: UriParser): String? = decode(uri.fragment).ifBlank { null }

    @OptIn(ExperimentalEncodingApi::class)
    private fun b64(s: String): ByteArray =
        Base64.decode(s.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').padBase64())

    private fun String.padBase64(): String {
        val m = length % 4
        return if (m == 0) this else this + "=".repeat(4 - m)
    }

    private fun maybeBase64Decode(s: String): String {
        if ("://" in s) return s                    // уже plain-список
        return runCatching { String(b64(s)) }.getOrDefault(s)
    }

    private data class Ss(val method: String, val password: String, val host: String, val port: Int)
    private operator fun Ss.component1() = method
    private operator fun Ss.component2() = password
    private operator fun Ss.component3() = host
    private operator fun Ss.component4() = port

    private fun decodeSs(core0: String): Ss {
        // параметры после порта (`?type=tcp` у 3x-ui) — не часть порта: раньше порт терялся и подставлялся 8388
        val core = core0.substringBefore("?").removeSuffix("/")
        return if ("@" in core) {
            val user = core.substringBeforeLast("@")
            // SIP002 позволяет `метод:пароль` открытым текстом (URL-кодированным) — так их отдаёт 3x-ui для Shadowsocks 2022 (0.8.2-a2)
            val creds = if (':' in user || user.contains("%3A", true)) java.net.URLDecoder.decode(user.replace("+", "%2B"), "UTF-8") else String(b64(user))
            val method = creds.substringBefore(":")
            val password = creds.substringAfter(":")
            val hostPort = core.substringAfterLast("@")
            Ss(method, password, hostPort.substringBeforeLast(":"),
                hostPort.substringAfterLast(":").toIntOrNull() ?: 8388)
        } else {
            val decoded = String(b64(core))       // method:password@host:port целиком в base64
            val method = decoded.substringBefore(":")
            val rest = decoded.substringAfter(":")
            val password = rest.substringBefore("@")
            val hostPort = rest.substringAfter("@")
            Ss(method, password, hostPort.substringBeforeLast(":"),
                hostPort.substringAfterLast(":").toIntOrNull() ?: 8388)
        }
    }
}
