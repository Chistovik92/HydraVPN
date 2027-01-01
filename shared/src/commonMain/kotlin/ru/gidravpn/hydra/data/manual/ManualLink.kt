package ru.gidravpn.hydra.data.manual

import ru.gidravpn.hydra.i18n.tr

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.HydraNodeLink
import ru.gidravpn.hydra.data.subscription.SlipstreamLink
import ru.gidravpn.hydra.data.subscription.enc
import ru.gidravpn.hydra.data.subscription.linkHost
import java.util.Base64

/**
 * Ручной ввод сервера любого протокола (0.8.0-rc4), общий для Android и ПК.
 *
 * Форма строится по [fields] протокола, а результат — обычная ссылка (`vless://…`, `openflux://…`, `byedpi://…`) или `.conf`
 * (WireGuard, AmneziaWG), которую дальше разбирает тот же парсер, что и импорт. Так у ручного ввода нет своей логики
 * профилей, которая могла бы разойтись с импортом. До rc4 у OpenFlux, olcRTC и ByeDPI ручной формы не было вовсе,
 * у VLESS не было Reality и транспорта, а на ПК ручного ввода не было ни для одного протокола.
 */
object ManualLink {

    enum class Kind { TEXT, SECRET, NUMBER, CHOICE, MULTILINE }

    /**
     * Поле формы. [showIf] — поле видно, только если поле `first` имеет одно из значений `second`.
     * [required] — без него ссылку не собрать.
     */
    data class Field(
        val key: String,
        val ru: String,
        val en: String,
        val kind: Kind = Kind.TEXT,
        val required: Boolean = false,
        val default: String = "",
        val choices: List<String> = emptyList(),
        val hintRu: String = "",
        val hintEn: String = "",
        val showIf: Pair<String, Set<String>>? = null,
    ) {
        fun label(en: Boolean) = if (en) this.en else ru
        fun hint(en: Boolean) = if (en) hintEn else hintRu
        fun visible(v: Map<String, String>) = showIf?.let { (k, set) -> (v[k] ?: "") in set } ?: true
        /** Подпись варианта выбора: пустой — «—», no/yes — по-человечески. */
        fun choiceLabel(c: String, en: Boolean) = when (c) {
            "" -> "—"
            "no" -> if (en) "no" else tr("sced07fd144")
            "yes" -> if (en) "yes" else tr("sd4f57dba81")
            else -> c
        }
    }

    private fun address(defPort: Int) = listOf(
        Field("address", tr("s42b42e57f4"), "Server address", required = true, hintRu = tr("sa0b92ef86c"), hintEn = "IP or domain"),
        Field("port", tr("s84543ec4ee"), "Port", Kind.NUMBER, required = true, default = defPort.toString()),
    )

    private val TRANSPORT = Field("type", tr("se25d2d0eed"), "Transport", Kind.CHOICE, default = "tcp", choices = listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp", "h2"))
    private val PATH = Field("path", tr("sfa3e77c577"), "Path / serviceName", showIf = "type" to setOf("ws", "grpc", "httpupgrade", "xhttp", "h2"))
    private val HOST = Field("host", tr("se4707ae9de"), "Host header", showIf = "type" to setOf("ws", "httpupgrade", "xhttp", "h2"))
    private val SNI = Field("sni", tr("sd2f870fea9"), "SNI (TLS server name)")
    private val FP = Field("fp", tr("sc9caaaa93e"), "TLS fingerprint (uTLS)", Kind.CHOICE, default = "chrome", choices = listOf("chrome", "firefox", "safari", "ios", "edge", "random"))
    private val INSECURE = Field("insecure", tr("sfb33c96da8"), "Skip certificate check", Kind.CHOICE, default = "no", choices = listOf("no", "yes"))
    private val ECH = Field("ech", tr("s65bc566da5"), "ECH — config from DNS HTTPS record (empty = none)",
        hintRu = tr("saa9471ed71"), hintEn = "Not combined with REALITY: REALITY wins")
    private val ECH_QUERY = Field("ech_query", tr("s304fb39b0f"), "ECH — name to fetch the config (empty = don't query)")
    private val QUIC = Field("quic", tr("sc310b068a6"), "QUIC instead of TCP+TLS", Kind.CHOICE, default = "no", choices = listOf("no", "yes"))

    /** Протоколы, для которых есть ручная форма (WDTT — только ссылкой своего бота). */
    val SUPPORTED = listOf("vless", "vmess", "trojan", "ss", "hysteria2", "tuic", "wireguard", "awg", "sstp", "l2tp", "pptp", "openflux", "olcrtc", "byedpi", "trusttunnel", "anytls", "snell", "ssh", "mieru", "sudoku", "shadowtls", "naive", "slipstream")

    fun fields(protocolId: String): List<Field> = when (protocolId) {
        "vless" -> address(443) + listOf(
            Field("uuid", "UUID", "UUID", required = true),
            Field("security", tr("s72622eda3c"), "Security", Kind.CHOICE, default = "reality", choices = listOf("reality", "tls", "none")),
            SNI.copy(showIf = "security" to setOf("tls", "reality")),
            Field("pbk", tr("s7f679892a1"), "Reality public key (pbk)", required = true, showIf = "security" to setOf("reality")),
            Field("sid", "Short ID Reality (sid)", "Reality short ID (sid)", showIf = "security" to setOf("reality")),
            Field("flow", "Flow", "Flow", Kind.CHOICE, default = "xtls-rprx-vision", choices = listOf("xtls-rprx-vision", "")),
            FP.copy(showIf = "security" to setOf("tls", "reality")),
            TRANSPORT, PATH, HOST,
            INSECURE.copy(showIf = "security" to setOf("tls")),
            ECH.copy(showIf = "security" to setOf("tls")), ECH_QUERY.copy(showIf = "security" to setOf("tls")),
        )
        "vmess" -> address(443) + listOf(
            Field("uuid", "UUID", "UUID", required = true),
            Field("aid", "alterId", "alterId", Kind.NUMBER, default = "0"),
            Field("security", tr("s72622eda3c"), "Security", Kind.CHOICE, default = "tls", choices = listOf("tls", "none")),
            SNI.copy(showIf = "security" to setOf("tls")),
            TRANSPORT.copy(default = "ws"), PATH, HOST,
        )
        "trojan" -> address(443) + listOf(
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI, FP, TRANSPORT, PATH, HOST, INSECURE, ECH, ECH_QUERY,
        )
        "ss" -> address(8388) + listOf(
            Field("method", tr("s1434a25e8b"), "Cipher", Kind.CHOICE, default = "aes-256-gcm",
                choices = listOf("aes-256-gcm", "aes-128-gcm", "chacha20-ietf-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305")),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
        )
        "hysteria2" -> address(443) + listOf(
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI,
            Field("obfs-password", tr("s3976241fca"), "Salamander obfuscation password (if set)", Kind.SECRET),
            INSECURE, ECH, ECH_QUERY,
        )
        "tuic" -> address(443) + listOf(
            Field("uuid", "UUID", "UUID", required = true),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI,
            Field("congestion_control", tr("s38476fb5a4"), "Congestion control", Kind.CHOICE, default = "bbr", choices = listOf("bbr", "cubic", "new_reno")),
            INSECURE, ECH, ECH_QUERY,
        )
        // 0.8.6: протоколы из самого sing-box 1.14.7
        "anytls" -> address(443) + listOf(
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI, FP, INSECURE, ECH, ECH_QUERY,
        )
        "snell" -> address(443) + listOf(
            Field("psk", tr("s5ffa0fbaeb"), "PSK (pre-shared key)", Kind.SECRET, required = true),
            Field("version", tr("s97c248cbe0"), "Version", Kind.CHOICE, default = "4", choices = listOf("4", "6")),
        )
        "ssh" -> address(22) + listOf(
            Field("user", tr("s51aff18539"), "Username", required = true),
            Field("password", tr("sd78752a176"), "Password (if password auth)", Kind.SECRET),
            Field("private_key", tr("s4bcda3d568"), "Private key (if key auth; whole key)", Kind.MULTILINE),
            Field("host_key", tr("s251beedfaf"), "Host key (SHA256:…; empty = no check)"),
        )
        // 0.8.6: форк hiddify-sing-box. Sudoku и ShadowTLS собираются сразу в hydra://node1/ (общей ссылки нет)
        "mieru" -> address(2000) + listOf(
            Field("username", tr("s51aff18539"), "Username", required = true),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
        )
        "sudoku" -> address(2000) + listOf(
            Field("key", tr("scc6ec0f06b"), "Key", Kind.SECRET, required = true),
            Field("aead_method", tr("sf9ff60e291"), "AEAD method (empty = server default)", Kind.CHOICE,
                choices = listOf("", "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305")),
        )
        "shadowtls" -> address(443) + listOf(
            Field("password", tr("sa6e1b7c6d6"), "ShadowTLS password", Kind.SECRET, required = true),
            Field("ss_password", tr("sf6c21baf81"), "Inner Shadowsocks password", Kind.SECRET, required = true),
            Field("method", tr("sb20355370a"), "Shadowsocks method", Kind.CHOICE, default = "aes-128-gcm",
                choices = listOf("aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305")),
            Field("version", tr("s0490bc1e87"), "ShadowTLS version", Kind.CHOICE, default = "3", choices = listOf("3", "2", "1")),
            SNI, FP, INSECURE,
        )
        // 0.8.6: Naive — только форк (тег with_naive_outbound)
        "naive" -> address(443) + listOf(
            Field("username", tr("s51aff18539"), "Username", required = true),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI, INSECURE, QUIC,
        )
        "sstp", "l2tp", "pptp" -> address(when (protocolId) { "sstp" -> 443; "l2tp" -> 1701; else -> 1723 }) + listOf(
            Field("user", tr("s51aff18539"), "User", required = true),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET),
        ) + (if (protocolId == "l2tp") listOf(Field("tunnel_secret", tr("sd05562a289"), "L2TP tunnel secret (if set)", Kind.SECRET)) else emptyList())
        "wireguard", "awg" -> listOf(
            Field("conf", tr("s91d6471e36"), "Whole .conf — or fill in the fields below", Kind.MULTILINE),
            Field("privatekey", tr("sfb14d31092"), "PrivateKey", Kind.SECRET, showIf = "conf" to setOf("")),
            Field("ifaddress", tr("sfe7da5bb01"), "Tunnel address (Address)", default = "10.8.1.2/32", showIf = "conf" to setOf("")),
            Field("dns", "DNS", "DNS", default = "1.1.1.1", showIf = "conf" to setOf("")),
            Field("publickey", tr("s91c0142bec"), "Server PublicKey", showIf = "conf" to setOf("")),
            Field("presharedkey", tr("s4334035257"), "PresharedKey (if any)", Kind.SECRET, showIf = "conf" to setOf("")),
            Field("endpoint", tr("saf9b9a8257"), "Endpoint host:port", showIf = "conf" to setOf("")),
        ) + (if (protocolId == "awg") listOf(
            Field("awgparams", tr("s0500f448dc"),
                "AmneziaWG parameters (Jc, Jmin, Jmax, S1–S4, H1–H4, I1–I5 — one «key = value» per line)", Kind.MULTILINE, showIf = "conf" to setOf("")),
        ) else emptyList())
        "openflux" -> listOf(
            Field("transport", tr("se25d2d0eed"), "Transport", Kind.CHOICE, default = "direct", choices = listOf("direct", "vyandex", "yandex", "mailru", "cupsonline", "avito", "telemost", "oneme")),
            Field("url", tr("s7dd2bf4daa"), "Node host:port / document link", required = true, showIf = "transport" to setOf("direct", "vyandex", "yandex", "mailru", "cupsonline", "avito", "telemost"),
                hintRu = tr("se6a10d32f1"), hintEn = "direct — 203.0.113.5:24680; Yandex — https://docs.yandex.ru/edit/d/…"),
            Field("maxToken", tr("sc0ecaf2971"), "MAX token", Kind.SECRET, required = true, showIf = "transport" to setOf("oneme")),
            Field("maxUid", tr("s440b77393d"), "MAX user ID", required = true, showIf = "transport" to setOf("oneme")),
            Field("key", tr("s78890e8f16"), "Encryption key (64 hex or password)", Kind.SECRET),
        )
        "olcrtc" -> listOf(
            Field("provider", tr("s6f77c34ea5"), "Room provider", Kind.CHOICE, default = "telemost", choices = listOf("telemost", "jazz", "wbstream")),
            Field("transport", tr("se25d2d0eed"), "Transport", Kind.CHOICE, default = "datachannel", choices = listOf("datachannel", "videochannel")),
            Field("room", tr("scd37c71914"), "Room ID", required = true),
            Field("key", tr("s7e2b0910c9"), "Encryption key (64 hex)", Kind.SECRET, required = true),
        )
        "byedpi" -> listOf(
            Field("strategy", tr("s6af7c56098"), "Strategy (ciadpi arguments; empty = default)", Kind.MULTILINE,
                hintRu = tr("s9b733da630"), hintEn = "E.g. -o1 -At,r,s -d1 — tune it in Routing → DPI bypass"),
        )
        // TrustTunnel (AdGuard, Apache-2.0): HTTPS-туннель TCP/UDP/ICMP; username/password (Basic), TLS+SNI.
        "trusttunnel" -> address(443) + listOf(
            Field("username", tr("s51aff18539"), "Username", required = true),
            Field("password", tr("s14f7c63cc1"), "Password", Kind.SECRET, required = true),
            SNI.copy(hintRu = tr("se3106291c9"), hintEn = "TLS server name (SNI); empty = server address. sni|remote_id supported"),
            Field("upstream", tr("se25d2d0eed"), "Transport", Kind.CHOICE, default = "http2", choices = listOf("http2", "http3")),
            Field("tls_profile", tr("s1fff099c4d"), "TLS fingerprint", Kind.CHOICE, default = "chrome", choices = listOf("chrome", "chrome_canary", "safari", "firefox", "okhttp", "openssl", "boringssl")),
            INSECURE,
        )
        // 0.8.6: Slipstream — свой формат Hydra (slipstream://домен@резолвер[:порт]); клиент на ПК с Linux (0.8.6) и в Android (0.8.7)
        "slipstream" -> listOf(
            Field("domain", tr("s46b485092a"), "Tunnel domain", required = true,
                hintRu = tr("sc5d7b242cb"), hintEn = "Name the Slipstream server answers for as DNS, e.g. tunnel.example.com"),
            Field("address", tr("s8bb34b8ca0"), "Resolver", required = true, hintRu = tr("s7afd99df5b"), hintEn = "Server address or a public DNS"),
            Field("port", tr("s84543ec4ee"), "Port", Kind.NUMBER, required = true, default = SlipstreamLink.DEFAULT_PORT.toString()),
            Field("cc", tr("s38476fb5a4"), "Congestion control", Kind.CHOICE, default = SlipstreamLink.DEFAULT_CC, choices = SlipstreamLink.CONGESTION),
            Field("ka", tr("s33fb702c5c"), "Keep-alive, ms (0 = off)", Kind.NUMBER, default = SlipstreamLink.DEFAULT_KA_MS.toString()),
            Field("more", tr("sb9ae460679"), "Extra resolvers (host[:port], one per line)", Kind.MULTILINE),
        )
        else -> emptyList()
    }

    /** Значения по умолчанию для формы. */
    fun defaults(protocolId: String): Map<String, String> = fields(protocolId).associate { it.key to it.default }

    /** Чего не хватает (подписи полей), пусто — можно собирать. */
    fun missing(protocolId: String, v: Map<String, String>, en: Boolean = false): List<String> {
        val fs = fields(protocolId)
        if ((protocolId == "wireguard" || protocolId == "awg") && v["conf"].orEmpty().isNotBlank()) return emptyList()
        val need = fs.filter { it.visible(v) && (it.required || ((protocolId == "wireguard" || protocolId == "awg") && it.key in WG_REQUIRED)) }
        return need.filter { v[it.key].isNullOrBlank() }.map { it.label(en) }
    }

    private val WG_REQUIRED = setOf("privatekey", "ifaddress", "publickey", "endpoint")

    /**
     * Ссылка или `.conf` из полей; null — не хватает обязательного ([missing]).
     * Имя — в «#…» ссылки (или `$…` у olcRTC); у `.conf` имя задаёт вызывающий при импорте.
     */
    fun build(protocolId: String, name: String, values: Map<String, String>): String? {
        val v = defaults(protocolId) + values.mapValues { it.value.trim() }.filterValues { true }
        if (missing(protocolId, v).isNotEmpty()) return null
        val n = name.trim()
        val frag = if (n.isEmpty()) "" else "#" + enc(n)
        fun q(vararg pairs: Pair<String, String?>) = pairs.filter { !it.second.isNullOrBlank() }.joinToString("&") { "${it.first}=${enc(it.second!!)}" }
        val addr = "${linkHost(v["address"].orEmpty())}:${v["port"].orEmpty()}"
        val ins = if (v["insecure"] == "yes") "1" else null
        val tr = v["type"].orEmpty().ifBlank { "tcp" }
        val path = v["path"].takeIf { tr != "tcp" }
        val pathKey = if (tr == "grpc") "serviceName" else "path"
        return when (protocolId) {
            "vless" -> {
                val sec = v["security"].orEmpty()
                "vless://${enc(v["uuid"]!!)}@$addr?" + q("type" to tr, "security" to sec, "sni" to v["sni"].takeIf { sec != "none" },
                    "fp" to v["fp"].takeIf { sec != "none" }, "pbk" to v["pbk"].takeIf { sec == "reality" }, "sid" to v["sid"].takeIf { sec == "reality" },
                    "flow" to v["flow"].takeIf { tr == "tcp" && sec != "none" }, pathKey to path, "host" to v["host"].takeIf { tr != "tcp" && tr != "grpc" },
                    "allowInsecure" to ins.takeIf { sec == "tls" }, "ech" to v["ech"].takeIf { sec == "tls" },
                    "ech_query" to v["ech_query"].takeIf { sec == "tls" && v["ech"].orEmpty().isNotBlank() }) + frag
            }
            "vmess" -> {
                val j = JSONObject().put("v", "2").put("ps", n.ifEmpty { "VMess ${v["address"]}" }).put("add", v["address"]).put("port", v["port"])
                    .put("id", v["uuid"]).put("aid", v["aid"].orEmpty().ifBlank { "0" }).put("net", tr).put("type", "none")
                    .put("host", v["host"].orEmpty()).put("path", path.orEmpty()).put("tls", if (v["security"] == "tls") "tls" else "").put("sni", v["sni"].orEmpty())
                "vmess://" + Base64.getEncoder().encodeToString(j.toString().toByteArray())
            }
            "trojan" -> "trojan://${enc(v["password"]!!)}@$addr?" + q("security" to "tls", "type" to tr, "sni" to v["sni"], "fp" to v["fp"],
                pathKey to path, "host" to v["host"].takeIf { tr != "tcp" && tr != "grpc" }, "allowInsecure" to ins,
                "ech" to v["ech"], "ech_query" to v["ech_query"].takeIf { v["ech"].orEmpty().isNotBlank() }) + frag
            "ss" -> "ss://" + Base64.getUrlEncoder().withoutPadding().encodeToString("${v["method"]}:${v["password"]}".toByteArray()) + "@$addr" + frag
            "hysteria2" -> "hysteria2://${enc(v["password"]!!)}@$addr?" + q("sni" to v["sni"],
                "obfs" to (if (v["obfs-password"].isNullOrBlank()) null else "salamander"), "obfs-password" to v["obfs-password"], "insecure" to ins,
                "ech" to v["ech"], "ech_query" to v["ech_query"].takeIf { v["ech"].orEmpty().isNotBlank() }) + frag
            "tuic" -> "tuic://${enc(v["uuid"]!!)}:${enc(v["password"]!!)}@$addr?" + q("sni" to v["sni"], "congestion_control" to v["congestion_control"],
                "alpn" to "h3", "allow_insecure" to ins, "ech" to v["ech"], "ech_query" to v["ech_query"].takeIf { v["ech"].orEmpty().isNotBlank() }) + frag
            "anytls" -> "anytls://${enc(v["password"]!!)}@$addr?" + q("sni" to v["sni"], "fp" to v["fp"].takeIf { it != "chrome" },
                "allowInsecure" to ins, "ech" to v["ech"], "ech_query" to v["ech_query"].takeIf { v["ech"].orEmpty().isNotBlank() }) + frag
            "snell" -> "snell://$addr?" + q("psk" to v["psk"], "version" to v["version"]) + frag
            "mieru" -> "mierus://${enc(v["username"]!!)}:${enc(v["password"]!!)}@$addr" + frag
            // Naive: ссылка NaiveProxy (https://user:pass@host:port/), путь — заполнение, клиентами игнорируется
            "naive" -> "https://${enc(v["username"]!!)}:${enc(v["password"]!!)}@$addr/?" +
                q("sni" to v["sni"], "insecure" to ins, "quic" to if (v["quic"] == "yes") "1" else null) + frag
            // HydraNodeLink из полей: у Sudoku и ShadowTLS другой ссылки нет
            "sudoku", "shadowtls" -> HydraNodeLink.build(
                ServerProfile(
                    name = n.ifEmpty { "${v["address"]}" }, protocolId = protocolId,
                    address = v["address"]!!, port = v["port"]!!.toInt(),
                    uuidOrPassword = v["key"] ?: v["password"]!!,
                    sni = v["sni"].orEmpty(), fingerprint = v["fp"] ?: "chrome",
                    extra = JSONObject().apply {
                        v["aead_method"]?.let { put("aead_method", it) }
                        v["ss_password"]?.let { put("ss_password", it) }
                        v["method"]?.let { put("method", it) }
                        v["version"]?.let { put("version", it.toInt()) }
                        if (ins != null) put("insecure", true)
                    }.toString(),
                )
            )
            "ssh" -> {
                if (v["password"].isNullOrBlank() && v["private_key"].isNullOrBlank()) null
                else "ssh://${enc(v["user"]!!)}" + (if (v["private_key"].isNullOrBlank()) ":${enc(v["password"]!!)}" else "") + "@$addr?" +
                    q("private_key" to v["private_key"], "host_key" to v["host_key"]) + frag
            }
            "sstp", "l2tp", "pptp" -> "$protocolId://${enc(v["user"]!!)}:${enc(v["password"].orEmpty())}@$addr" +
                (q("tunnel_secret" to v["tunnel_secret"]).let { if (it.isEmpty()) "" else "?$it" }) + frag
            "wireguard", "awg" -> v["conf"].orEmpty().takeIf { it.isNotBlank() } ?: buildString {
                appendLine("[Interface]")
                appendLine("PrivateKey = ${v["privatekey"]}")
                appendLine("Address = ${v["ifaddress"]}")
                v["dns"]?.takeIf { it.isNotBlank() }?.let { appendLine("DNS = $it") }
                if (protocolId == "awg") v["awgparams"].orEmpty().lines().map { it.trim() }.filter { '=' in it }.forEach { appendLine(it) }
                appendLine()
                appendLine("[Peer]")
                appendLine("PublicKey = ${v["publickey"]}")
                v["presharedkey"]?.takeIf { it.isNotBlank() }?.let { appendLine("PresharedKey = $it") }
                appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
                appendLine("Endpoint = ${v["endpoint"]}")
                appendLine("PersistentKeepalive = 25")
            }
            "openflux" -> {
                val t = v["transport"].orEmpty()
                "openflux://$t?" + q("url" to v["url"].takeIf { t != "oneme" }, "maxToken" to v["maxToken"].takeIf { t == "oneme" },
                    "maxUid" to v["maxUid"].takeIf { t == "oneme" }, "key" to v["key"]) + frag
            }
            "olcrtc" -> "olcrtc://${v["provider"]}?${v["transport"]}@${v["room"]}#${v["key"]}" + if (n.isEmpty()) "" else "\$$n"
            "byedpi" -> "byedpi://?s=${enc(v["strategy"].orEmpty().replace('\n', ' ').trim())}" + (if (n.isEmpty()) "#" + enc(tr("s391eb47591")) else frag)
            // trusttunnel://user:pass@host:port?...#name → TrustTunnelLink
            "trusttunnel" -> "trusttunnel://${enc(v["username"]!!)}:${enc(v["password"]!!)}@$addr?" + q(
                "sni" to v["sni"], "hostname" to v["sni"], "upstream" to v["upstream"], "tls_profile" to v["tls_profile"],
                "insecure" to ins,
            ) + frag
            // 0.8.6: Slipstream из полей (SlipstreamLink.build проверяет домен и резолверы)
            "slipstream" -> {
                val more = v["more"].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
                SlipstreamLink.build(ServerProfile(
                    name = n.ifEmpty { "Slipstream ${v["domain"]}" }, protocolId = protocolId, address = v["address"]!!,
                    port = v["port"]!!.toInt(), uuidOrPassword = v["domain"]!!, transport = SlipstreamLink.TRANSPORT,
                    extra = JSONObject().apply {
                        if (more.isNotEmpty()) put("resolvers", org.json.JSONArray(more))
                        v["cc"]?.takeIf { it != SlipstreamLink.DEFAULT_CC }?.let { put("cc", it) }
                        v["ka"]?.toIntOrNull()?.takeIf { it != SlipstreamLink.DEFAULT_KA_MS }?.let { put("ka", it) }
                    }.toString(),
                ))
            }
            else -> null
        }
    }
}
