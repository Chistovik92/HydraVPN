package ru.gidravpn.hydra.data.subscription

import org.json.JSONArray
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Протоколы и возможности форка hiddify-sing-box (0.8.6): ссылки ↔ профиль ↔ outbound.
 *
 * Форматы ссылок — как в экосистеме Hiddify (сверено с hiddify/ray2sing, коммит d92533c): `mierus://`,
 * `psiphon://`, `gooserelay://`, `soar://`, `dnstt://`, `masterdns://`, `masque://`, `warp://`, а также параметры
 * `extra`/`xdrive`/`fm`/`mux*` ссылки VLESS/Trojan (транспорты xHTTP, XDRIVE, mKCP, finalmask, мультиплексирование).
 *
 * Для Sudoku, Bond, Call tunnel, обратного Tunnel и ShadowTLS общепринятой ссылки в исходниках Hiddify нет —
 * они переносятся общим форматом Hydra `hydra://node1/…` ([HydraNodeLink]); здесь для них только outbound.
 * Naive — `naive+https://` и `https://user:pass@host:port/` (тег сборки `with_naive_outbound`).
 *
 * Параметр `ech=` (и `ech_query=` / `echq=`) ссылок TLS-протоколов — Encrypted Client Hello (extra `ech`, `ech_query`);
 * В ссылках Hiddify имена параметров нечувствительны к регистру и к `_`/`-` (`public_key` = `publickey`).
 */
object HiddifyLinks {

    val SCHEMES: Map<String, Protocol> = mapOf(
        "mierus" to Protocol.MIERU, "mieru" to Protocol.MIERU,
        "psiphon" to Protocol.PSIPHON,
        "gooserelay" to Protocol.GOOSERELAY,
        "soar" to Protocol.SOAR,
        "dnstt" to Protocol.DNSTT,
        "masterdns" to Protocol.MASTERDNS,
        "masque" to Protocol.MASQUE,
        "warp" to Protocol.WARP,
        "naive" to Protocol.NAIVE, "naive+https" to Protocol.NAIVE,
    )

    /** Протоколы без общепринятой ссылки: переносятся как `hydra://node1/…`. */
    val HYDRA_ONLY: Set<Protocol> = setOf(Protocol.SUDOKU, Protocol.BOND, Protocol.CALL, Protocol.TUNNEL, Protocol.SHADOWTLS)

    /** Протоколы, которые на всех платформах обслуживает только форк (в Classic для Windows 7 их нет). */
    val FORK_ONLY: Set<Protocol> = SCHEMES.values.toSet() + HYDRA_ONLY

    val CALL_PLATFORMS = setOf("vk", "telemost", "wbstream", "bitrix", "dion")

    /** Типы, которые в конфиге форка являются endpoint, а не outbound. */
    val ENDPOINT_TYPES = setOf("wireguard", "warp", "tunnel_client")

    // ================================================================ простые ссылки: одна таблица параметров

    /** Параметр ссылки (нормализованный) → ключ extra. Одна таблица и для разбора, и для сборки; повтор ключа
     *  extra означает псевдоним параметра (`region` = `egress_region`). */
    private val PARAMS: Map<Protocol, List<Pair<String, String>>> = mapOf(
        Protocol.PSIPHON to listOf(
            "region" to "egress_region", "egressregion" to "egress_region",
            "remoteserverlisturl" to "remote_server_list_url",
            "remoteserverlistdownloadfilename" to "remote_server_list_download_filename",
            "remoteserverlistsignaturepublickey" to "remote_server_list_signature_public_key",
            "scanner" to "scanner_enabled", "scan" to "scanner_enabled",
            "scancidrs" to "scanner_cidrs", "scansni" to "scanner_server_names", "scansets" to "scanner_sets",
            "scancandidates" to "scanner_candidates",
            "maxrtt" to "scanner_max_rtt", "scanmaxrtt" to "scanner_max_rtt", "scantimeout" to "scanner_timeout", "scancount" to "scanner_count",
            "scanconcurrency" to "scanner_concurrency"),
        Protocol.SOAR to listOf("resolvers" to "resolvers", "resolver" to "resolvers", "dns" to "resolvers", "tcp" to "tcp"),
        Protocol.DNSTT to listOf("resolver" to "resolvers", "recordtype" to "record_type", "mtu" to "mtu",
            "maxstreams" to "max_streams", "pretestdomain" to "pretest_domain", "pretestrecordtype" to "pretest_record_type",
            "utls" to "utls"),
        Protocol.MASTERDNS to listOf("resolvers" to "resolvers", "resolver" to "resolvers", "encryption" to "encryption", "mode" to "mode"),
        Protocol.MASQUE to listOf("publickey" to "endpoint_public_key", "ip" to "ipv4", "address" to "ipv4",
            "sni" to "sni", "license" to "license", "mtu" to "mtu", "transport" to "vhttp",
            "h2" to "use_http2", "insecure" to "insecure"),
        Protocol.WARP to listOf("mode" to "mode", "mtu" to "mtu", "license" to "license",
            "scanner" to "scanner_enabled", "scan" to "scanner_enabled",
            "scanports" to "scanner_ports", "scancidrs" to "scanner_cidrs", "maxrtt" to "scanner_max_rtt", "scanmaxrtt" to "scanner_max_rtt",
            "scantimeout" to "scanner_timeout", "scancount" to "scanner_count", "scanconcurrency" to "scanner_concurrency",
            "noisepresets" to "scanner_noise_presets"),
    )

    /** В каком параметре ссылки лежит ключ (запасной вариант — userinfo). */
    private val KEY_PARAM: Map<Protocol, String> = mapOf(
        Protocol.SOAR to "pk", Protocol.DNSTT to "pubkey", Protocol.MASTERDNS to "key")

    /** Параметр-флаг: `1`/`true`/`on` → true. */
    private val FLAGS = setOf("h2", "insecure", "scanner", "scan")

    /** Ключи extra блока `scanner` (без префикса `scanner_`). */
    private val SCANNER_LISTS = setOf("cidrs", "server_names", "sets", "ports", "noise_presets")
    private val SCANNER_INTS = listOf("count", "concurrency", "candidates")
    private val SCANNER_DURATIONS = listOf("max_rtt", "timeout")

    /** Домен может прийти параметром, а не хостом. */
    private val DOMAIN_PARAM: Map<Protocol, List<String>> = mapOf(
        Protocol.SOAR to listOf("domain", "zone"), Protocol.DNSTT to listOf("domain", "serveraddress", "address"),
        Protocol.MASTERDNS to listOf("domains", "domain"))

    private fun readParams(proto: Protocol, q: Map<String, String>): JSONObject {
        val extra = JSONObject()
        for ((qk, ek) in PARAMS.getValue(proto)) {
            if (extra.has(ek)) continue            // псевдоним уже прочитан
            val v = q[qk]?.takeIf { it.isNotBlank() } ?: continue
            extra.put(ek, if (qk in FLAGS) flag(v) else v)
        }
        return extra
    }

    private fun hasScannerData(extra: JSONObject) =
        (SCANNER_LISTS + SCANNER_INTS + SCANNER_DURATIONS).any { extra.optString("scanner_$it").isNotBlank() }

    private fun parseSimple(uri: UriParser, q: Map<String, String>, tag: String?): ServerProfile? {
        val proto = SCHEMES[uri.scheme] ?: return null
        val extra = readParams(proto, q)
        val key = KEY_PARAM[proto]?.let { q[it] } ?: uri.userInfo
        val address = (DOMAIN_PARAM[proto]?.firstNotNullOfOrNull { q[it] } ?: uri.host).let {
            if (proto in AUTO_ADDRESS && it.lowercase() in AUTO_HOSTS) "" else it
        }
        if ((key.isBlank() && proto != Protocol.PSIPHON) || (address.isBlank() && proto !in AUTO_ADDRESS)) return null
        return ServerProfile(
            name = tag ?: "${proto.displayName} ${address.ifBlank { "auto" }}",
            protocolId = proto.id, address = address,
            port = uri.port.takeIf { it > 0 } ?: if (proto == Protocol.MASQUE) 443 else 0,
            uuidOrPassword = key, extra = extra.toString())
    }

    /**
     * Ссылка по [PARAMS]: псевдонимы и ложные флаги в ссылку не попадают. Для Psiphon/WARP ключ — в userinfo.
     */
    private fun simpleLink(p: ServerProfile, extra: JSONObject): String {
        val proto = p.protocol ?: return ""
        val q = LinkedHashMap<String, String>()
        KEY_PARAM[proto]?.let { q[it] = p.uuidOrPassword }
        q.putAll(tableQuery(proto, extra))
        val user = if (KEY_PARAM[proto] == null && proto != Protocol.PSIPHON && p.uuidOrPassword.isNotBlank()) "${enc(p.uuidOrPassword)}@" else ""
        val address = if (proto in AUTO_ADDRESS && p.address.isBlank()) "auto" else p.address
        return "${schemeOf(proto)}://$user${linkHost(address)}${if (p.port > 0) ":${p.port}" else ""}${queryStr(q)}#${enc(p.name)}"
    }

    private fun tableQuery(proto: Protocol, extra: JSONObject): Map<String, String> {
        val q = LinkedHashMap<String, String>()
        val seen = HashSet<String>()
        for ((qk, ek) in PARAMS.getValue(proto)) {
            // scanner_enabled в ссылку не пишем: сканер включён по умолчанию и у ray2sing
            if (!seen.add(ek) || !extra.has(ek) || ek == "scanner_enabled") continue
            val v = extra.get(ek)
            if (v == false && ek != "scanner_enabled") continue
            q[qk] = linkValue(v)
        }
        return q
    }

    private fun schemeOf(proto: Protocol) = SCHEMES.entries.first { it.value == proto }.key

    private fun linkValue(v: Any): String = if (v is Boolean) (if (v) "1" else "0") else v.toString()

    // ============================================================================================ mieru

    // mierus://user:pass@host:port?protocol=TCP&protocol=UDP&port=2000&port=9998-9999&multiplexing=..&handshake-mode=..#name
    // Число protocol= равно числу port=, либо на одно больше (тогда URL-порт — первый).
    private fun parseMieru(uri: UriParser, q: Map<String, String>, tag: String?): ServerProfile? {
        if (uri.host.isBlank()) return null
        // protocol=/port= повторяются — берём все значения по порядку
        val pairs = uri.queryPairs().map { (k, v) -> normKey(k) to v }
        val protocols = pairs.filter { it.first == "protocol" }.map { it.second }
        var ports = pairs.filter { it.first == "port" }.map { it.second }
        if (protocols.size == ports.size + 1 && uri.port > 0) ports = listOf(uri.port.toString()) + ports
        val bindings = JSONArray()
        if (protocols.isEmpty() || protocols.size != ports.size) {
            bindings.put(JSONObject().put("port", if (uri.port > 0) uri.port else 2000).put("protocol", "tcp"))
        } else {
            for (i in protocols.indices) {
                val b = JSONObject().put("protocol", protocols[i])
                if ('-' in ports[i]) b.put("portRange", ports[i]) else b.put("port", ports[i].toIntOrNull() ?: 0)
                bindings.put(b)
            }
        }
        val extra = JSONObject().apply {
            put("username", uri.userInfo.substringBefore(":"))
            put("port_bindings", bindings.toString())
            q["multiplexing"]?.let { put("multiplexing", it) }
            q["handshakemode"]?.let { put("handshake_mode", it) }
        }
        val first = bindings.getJSONObject(0)
        return ServerProfile(
            name = tag ?: "Mieru ${uri.host}", protocolId = Protocol.MIERU.id, address = uri.host,
            // server_port обязан совпадать с одной из привязок: порт первой, а для диапазона — его начало
            port = first.optString("portRange").substringBefore('-').toIntOrNull() ?: first.optInt("port", 2000),
            uuidOrPassword = uri.userInfo.substringAfter(":", ""), extra = extra.toString())
    }

    private fun mieruLink(p: ServerProfile, extra: JSONObject): String? {
        // `protocol=` и `port=` повторяются по числу привязок — карта не годится
        val q = ArrayList<Pair<String, String>>()
        for (b in jsonObjects(extra.optString("port_bindings"))) {
            q += "protocol" to b.optString("protocol")
            q += "port" to b.optString("portRange").ifBlank { b.optInt("port").toString() }
        }
        if (q.isEmpty()) return null
        extra.optString("multiplexing").takeIf { it.isNotBlank() }?.let { q += "multiplexing" to it }
        extra.optString("handshake_mode").takeIf { it.isNotBlank() }?.let { q += "handshake-mode" to it }
        return "mierus://${enc(extra.optString("username"))}:${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}${queryStr(q)}#${enc(p.name)}"
    }

    // ============================================================================= gooserelay

    // gooserelay://<tunnel key>@host:443?script=id1,id2&sni=a,b#name — ключ так же в key=/tunnel_key=, фронт в google_host=
    private fun parseGooserelay(uri: UriParser, q: Map<String, String>, tag: String?): ServerProfile? {
        val key = q["key"] ?: q["tunnelkey"] ?: uri.userInfo
        if (key.isBlank()) return null
        // фронт: хост и порт ссылки (port= имеет приоритет), либо google_host=host:port
        val gh = UriParser("m://" + (q["googlehost"] ?: ""))
        val address = gh.host.ifBlank { uri.host }
        val port = if (gh.port > 0) gh.port else if (uri.port > 0) uri.port else if (q["port"]?.toIntOrNull()?.let { it > 0 } == true) q["port"]!!.toInt() else 443
        val scripts = list(q["script"] ?: q["scripts"] ?: q["scriptkeys"] ?: q["scriptkey"])
            .map { s -> s.substringAfter("/macros/s/", s).substringBefore('/') }
        if (scripts.isEmpty()) return null
        val extra = JSONObject().apply {
            put("scripts", scripts.joinToString(","))
            q["sni"]?.let { put("sni", it) }
        }
        return ServerProfile(
            name = tag ?: "GooseRelay ${address.ifBlank { "auto" }}", protocolId = Protocol.GOOSERELAY.id,
            address = address, port = port, uuidOrPassword = key, extra = extra.toString())
    }

    /** Список id скриптов GooseRelay: `id1,id2` либо JSON-массив. */
    private fun scripts(extra: JSONObject): List<String> = extra.optString("scripts").trimStart().let {
        if (it.startsWith("[")) JSONArray(it).let { a -> (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf(String::isNotBlank) } }
        else list(it)
    }

    /** Фронт задан — `gooserelay://<key>@host:port?…`, иначе `gooserelay://<key>@?…` (ядро берёт адрес по умолчанию). */
    private fun gooserelayLink(p: ServerProfile, extra: JSONObject): String? {
        val scripts = scripts(extra).joinToString(",")
        if (scripts.isBlank()) return null
        val host = if (p.address.isBlank()) "" else "${linkHost(p.address)}:${p.port}"
        return "gooserelay://${enc(p.uuidOrPassword)}@$host${queryStr(listOf("script" to scripts, "sni" to extra.optString("sni")))}#${enc(p.name)}"
    }

    // ============================================================================================ masque

    // masque://162.159.198.2:443?privateKey=…&publicKey=…&ip=172.16.0.2/32&mtu=1280&sni=…&h2=1&insecure=1#name
    // | masque://<ключ>@162.159.198.2:8095?address=172.16.0.2/32&transport=h3
    // | masque://<id устройства>?key=…&peer=…&endpoint=162.159.198.60:443 — уже зарегистрированное устройство WARP.
    // Хост ссылки — endpoint (адрес MASQUE-сервера), а не адрес внутри туннеля.
    private fun parseMasque(uri: UriParser, q: Map<String, String>, tag: String?): ServerProfile? {
        val extra = readParams(Protocol.MASQUE, q)
        val keyLink = uri.userInfo.isNotBlank() && isAddress(uri.host)
        val key = q["privatekey"] ?: q["key"] ?: if (keyLink) uri.userInfo else null
        val endpoint = q["endpoint"] ?: run {
            val h = uri.host.takeIf { it.isNotBlank() && (keyLink || isAddress(it)) } ?: return null
            // вместе с портом ссылки: masque://<ключ>@162.159.198.2:8095 иначе терял порт (оставался 443)
            if (uri.port > 0) "${linkHost(h)}:${uri.port}" else h
        }
        if (key.isNullOrBlank() || endpoint.isNullOrBlank()) return null
        val e = UriParser("m://$endpoint")
        extra.put("ipv4", extra.optString("ipv4").substringBefore('/').ifBlank { "172.16.0.2" })
        if (!keyLink && uri.userInfo.isNotBlank()) extra.put("id", uri.userInfo)
        return ServerProfile(
            name = tag ?: "MASQUE ${e.host}", protocolId = Protocol.MASQUE.id, address = e.host,
            port = e.port.takeIf { it > 0 } ?: 443, uuidOrPassword = key, extra = extra.toString())
    }

    private fun masqueLink(p: ServerProfile, extra: JSONObject): String {
        val q = LinkedHashMap<String, String>()
        q["privateKey"] = p.uuidOrPassword
        q.putAll(tableQuery(Protocol.MASQUE, extra))
        return "masque://${linkHost(p.address)}:${p.port}${queryStr(q)}#${enc(p.name)}"
    }

    /** «Похоже на адрес, а не на id устройства» (у id нет ни точки, ни двоеточия). */
    private fun isAddress(h: String) = ':' in h || '.' in h || h.all { it.isDigit() }

    /** Ссылка Hiddify → профиль. null — не схема Hiddify или не хватает обязательных данных. */
    fun parse(link: String): ServerProfile? = runCatching {
        val uri = UriParser(link)
        val q = norm(uri.queryMap())
        val tag = uri.fragment.takeIf { it.isNotBlank() }?.let { decode(it) }
        when (uri.scheme) {
            "mierus", "mieru" -> parseMieru(uri, q, tag)
            "gooserelay" -> parseGooserelay(uri, q, tag)
            "masque" -> parseMasque(uri, q, tag)
            // Naive: `naive+https://` и обычное `https://user:pass@host:port/` (обычный `https://` без логина — не ссылка на сервер)
            "naive", "naive+https", "https" -> parseNaive(uri, q, tag)
            else -> parseSimple(uri, q, tag)
        }
    }.getOrNull()

    // naive+https://user:pass@host:port/?quic=1&sni=…#name | https://user:pass@host:port/#name — путь (padding) клиенты игнорируют
    private fun parseNaive(uri: UriParser, q: Map<String, String>, tag: String?): ServerProfile? {
        // userinfo уже percent-декодирован UriParser (с сохранением `+` в пароле)
        val user = uri.userInfo.substringBefore(":")
        val pass = uri.userInfo.substringAfter(":", "")
        if (user.isBlank() || !uri.userInfo.contains(":") || uri.host.isBlank()) return null
        val extra = JSONObject().apply {
            put("username", user)
            if (flag(q["quic"].orEmpty())) put("quic", true)
            if (flag(q["insecure"].orEmpty())) put("insecure", true)
        }
        return ServerProfile(
            name = tag ?: "Naive ${uri.host}", protocolId = Protocol.NAIVE.id, address = uri.host,
            port = uri.port.takeIf { it > 0 } ?: 443, uuidOrPassword = pass, sni = q["sni"].orEmpty(), extra = extra.toString())
    }

    private fun naiveLink(p: ServerProfile, extra: JSONObject): String {
        val q = ArrayList<Pair<String, String>>()
        q += "sni" to p.sni
        if (bool(extra, "insecure")) q += "insecure" to "1"
        if (bool(extra, "quic")) q += "quic" to "1"
        return "https://${enc(extra.optString("username"))}:${enc(p.uuidOrPassword)}@${linkHost(p.address)}:${p.port}/${queryStr(q)}#${enc(p.name)}"
    }

    /** Профиль → ссылка Hiddify. null — у протокола нет ссылки Hiddify (см. [HYDRA_ONLY]). */
    fun toLink(p: ServerProfile): String? {
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        return when (p.protocol) {
            Protocol.MIERU -> mieruLink(p, extra)
            Protocol.NAIVE -> naiveLink(p, extra)
            Protocol.GOOSERELAY -> gooserelayLink(p, extra)
            Protocol.MASQUE -> masqueLink(p, extra)
            in SCHEMES.values -> simpleLink(p, extra)
            else -> null
        }
    }

    // ============================================================== VLESS/Trojan: параметры ссылки

    private val KCP_KEYS = listOf("mtu" to "mtu", "tti" to "tti", "uplinkcapacity" to "uplink_capacity",
        "downlinkcapacity" to "downlink_capacity", "cwndmultiplier" to "cwnd_multiplier", "maxsendingwindow" to "max_sending_window")
    private val MUX_KEYS = listOf(
        "muxtype" to "mux_protocol", "muxmaxc" to "mux_max_connections", "muxsmax" to "mux_max_streams",
        "mux" to "mux_min_streams", "muxpad" to "mux_padding", "muxup" to "mux_up_mbps", "muxdown" to "mux_down_mbps")
    private val XHTTP_MODES = setOf("xhttp", "splithttp")

    /** Параметры ссылки VLESS/Trojan, которые понимает только форк. */
    fun readTransportParams(q: Map<String, String>, extra: JSONObject) {
        val n = norm(q)
        val type = n["type"] ?: "tcp"
        n["encryption"]?.takeIf { it.isNotBlank() && it != "none" }?.let { extra.put("encryption", it) }
        if (type in XHTTP_MODES) {
            n["mode"]?.let { extra.put("xhttp_mode", it) }
            n["extra"]?.takeIf { it.isNotBlank() }?.let { extra.put("xhttp_extra", camelToSnake(it)) }
        }
        if (type == "xdrive") n["xdrive"]?.takeIf { it.isNotBlank() }?.let { extra.put("xdrive", camelToSnake(it)) }
        if (type == "kcp" || type == "mkcp") for ((k, v) in KCP_KEYS) n[k]?.takeIf { it.isNotBlank() }?.let { extra.put("kcp_$v", it) }
        n["fm"]?.takeIf { it.isNotBlank() }?.let { extra.put("finalmask", camelToSnake(it)) }
        for ((k, ek) in MUX_KEYS) n[k]?.takeIf { it.isNotBlank() }?.let { extra.put(ek, it) }
    }

    /** Обратное к [readTransportParams]: параметры для сборки ссылки (без `type`, `path`, `host`). */
    fun transportQuery(p: ServerProfile, extra: JSONObject): List<Pair<String, String>> {
        val q = LinkedHashMap<String, String>()
        if (p.transport in XHTTP_MODES) {
            q["mode"] = extra.optString("xhttp_mode", "auto")
            extra.optString("xhttp_extra").takeIf { it.isNotBlank() }?.let { q["extra"] = it }
        }
        if (p.transport == "xdrive") extra.optString("xdrive").takeIf { it.isNotBlank() }?.let { q["xdrive"] = it }
        if (p.transport == "kcp") for ((k, v) in KCP_KEYS) extra.optString("kcp_$v").takeIf { it.isNotBlank() }?.let { q[k] = it }
        extra.optString("finalmask").takeIf { it.isNotBlank() }?.let { q["fm"] = it }
        for ((k, ek) in MUX_KEYS) extra.optString(ek).takeIf { it.isNotBlank() }?.let { q[k] = it }
        return q.toList()
    }

    /** Транспорт VLESS/Trojan/VMess, который понимает только форк: xHTTP, mKCP, XDRIVE. */
    fun transportBlock(p: ServerProfile, extra: JSONObject): JSONObject? = when {
        p.transport in XHTTP_MODES -> {
            val t = JSONObject().put("type", "xhttp").put("mode", extra.optString("xhttp_mode", "auto"))
            if (p.transportPath.isNotBlank()) t.put("path", p.transportPath)
            extra.optString("ws_host").takeIf { it.isNotBlank() }?.let { t.put("host", it) }
            runCatching { snakeKeys(JSONObject(extra.optString("xhttp_extra"))) }.getOrNull()?.let { e ->
                for (key in e.keys()) {
                    val v = e.get(key)
                    if (key == "download_settings" && v is JSONObject) {
                        // Xray: {address, port, xhttp_settings{…}} → sing-box: download{server, server_port, …плоско}
                        val d = JSONObject()
                        for (k in v.keys()) if (k !in setOf("address", "port", "xhttp_settings")) d.put(k, v.get(k))
                        v.optJSONObject("xhttp_settings")?.let { xs -> for (k in xs.keys()) d.put(k, xs.get(k)) }
                        v.optString("address").takeIf { it.isNotBlank() }?.let { d.put("server", it) }
                        if (v.optInt("port") > 0) d.put("server_port", v.optInt("port"))
                        t.put("download", d)
                    } else t.put(key, v)
                }
            }
            t
        }
        p.transport == "kcp" || p.transport == "mkcp" -> JSONObject().put("type", "kcp").apply {
            for ((_, v) in KCP_KEYS) extra.optString("kcp_$v").toIntOrNull()?.takeIf { it > 0 }?.let { put(v, it) }
        }
        p.transport == "xdrive" -> runCatching { snakeKeys(JSONObject(extra.optString("xdrive"))) }.getOrNull()?.let { x ->
            val t = JSONObject().put("type", "xdrive")
            for (key in x.keys()) when (key) {
                "address" -> x.optString(key).takeIf { it.isNotBlank() }?.let { t.put("fronting_address", it) }
                "port" -> x.optInt(key).takeIf { it > 0 }?.let { t.put("fronting_port", it) }
                else -> t.put(key, x.get(key))
            }
            t
        }
        else -> null
    }

    /** camelCase → snake_case, как Xray → sing-box (ray2sing `snakeKeys`); заголовки под `headers` не трогаются. */
    fun camelToSnake(json: String): String = runCatching { snakeKeys(JSONObject(json)).toString() }.getOrDefault(json)

    private fun snakeKeys(o: JSONObject): JSONObject {
        val out = JSONObject()
        for (key in o.keys()) out.put(snake(key), snakeValue(o.get(key), key == "headers"))
        return out
    }

    private fun snakeValue(v: Any, keep: Boolean = false): Any = when {
        keep -> v
        v is JSONObject -> snakeKeys(v)
        v is JSONArray -> JSONArray().apply { for (i in 0 until v.length()) put(snakeValue(v.get(i))) }
        else -> v
    }

    private fun snake(s: String) = buildString {
        for ((i, c) in s.withIndex()) {
            if (c.isUpperCase() && i > 0 && (s[i - 1].isLowerCase() || s[i - 1].isDigit() ||
                    (s[i - 1].isUpperCase() && i + 1 < s.length && s[i + 1].isLowerCase()))) append('_')
            append(c.lowercaseChar())
        }
    }

    // ===================================================================================== outbound

    /** outbound либо endpoint без тега; null — в профиле не хватает обязательных данных. */
    fun outbound(p: ServerProfile): JSONObject? {
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        fun str(vararg keys: String) = keys.firstNotNullOfOrNull { extra.optString(it).takeIf { s -> s.isNotBlank() } }.orEmpty()
        fun int(key: String) = extra.optString(key).toIntOrNull() ?: 0
        fun csv(key: String) = list(extra.optString(key))
        fun hasKey() = p.uuidOrPassword.isNotBlank()
        val server = p.address.takeUnless { it.lowercase() in AUTO_HOSTS } ?: ""
        return when (p.protocol) {
            // server_port — только при единственной привязке с одним портом: иначе ядро отвергает конфиг
            // («Transport of Server Port is not defined»); как и ray2sing, поле опускаем
            Protocol.MIERU -> jsonObjects(extra.optString("port_bindings")).takeIf { it.isNotEmpty() }?.let { b ->
                val single = b.size == 1 && b[0].has("port")
                JSONObject().put("type", "mieru").put("server", p.address)
                    .putIfNotBlank("server_port", if (single && p.port > 0) p.port else null)
                    .put("portBindings", JSONArray(b))
                    .put("username", extra.optString("username")).put("password", p.uuidOrPassword)
                    .putIfNotBlank("multiplexing", str("multiplexing")).putIfNotBlank("handshake_mode", str("handshake_mode"))
            }
            Protocol.PSIPHON -> JSONObject().put("type", "psiphon").apply {
                for (k in listOf("egress_region", "remote_server_list_url", "remote_server_list_signature_public_key",
                    "remote_server_list_download_filename")) putIfNotBlank(k, str(k))
                if (bool(extra, "scanner_enabled", true) && hasScannerData(extra)) put("scanner", scanner(extra, PSIPHON_LISTS))
            }
            Protocol.GOOSERELAY -> if (!hasKey() || scripts(extra).isEmpty()) null
                else JSONObject().put("type", "gooserelay").put("tunnel_key", p.uuidOrPassword).put("script_keys", JSONArray(scripts(extra)))
                    .putIfNotBlank("google_host", if (p.address.isBlank()) null else "${linkHost(p.address)}:${p.port}")
            Protocol.SOAR -> if (!hasKey()) null else JSONObject().put("type", "soar").put("domain", p.address).put("public_key", p.uuidOrPassword)
                .put("resolvers", JSONArray(csv("resolvers").ifEmpty { DEFAULT_RESOLVERS })).putIfNotBlank("tcp", str("tcp"))
            Protocol.DNSTT -> if (!hasKey()) null else JSONObject().put("type", "dnstt").put("pubkey", p.uuidOrPassword).put("domain", p.address)
                .put("resolvers", JSONArray(csv("resolvers").ifEmpty { DEFAULT_RESOLVERS }))
                .putIfNotBlank("record-type", str("record_type")).putIfNotBlank("utls", str("utls"))
                .putIfNotBlank("pretest-domain", str("pretest_domain")).putIfNotBlank("pretest-record-type", str("pretest_record_type"))
                .apply { if (int("mtu") > 0) put("mtu", int("mtu")); if (int("max_streams") > 0) put("max-streams", int("max_streams")) }
            Protocol.MASTERDNS -> if (!hasKey()) null else JSONObject().put("type", "masterdns").put("domains", JSONArray(listOf(p.address)))
                .put("key", p.uuidOrPassword).put("resolvers", JSONArray(csv("resolvers").ifEmpty { DEFAULT_RESOLVERS }))
                .putIfNotBlank("encryption", str("encryption")).putIfNotBlank("mode", str("mode"))
            Protocol.MASQUE -> if (!hasKey() || p.address.isBlank()) null else {
                val device = JSONObject().put("private_key", p.uuidOrPassword).put("endpoint_v4", "${linkHost(p.address)}:${p.port}")
                    .put("ipv4", str("ipv4").substringBefore('/').ifBlank { "172.16.0.2" })
                    .putIfNotBlank("endpoint_public_key", str("endpoint_public_key")).putIfNotBlank("license", str("license"))
                    .putIfNotBlank("id", str("id"))
                JSONObject().put("type", "masque").put("device", device).putIfNotBlank("server_name", str("sni"))
                    .putIfNotBlank("vhttp", str("vhttp"))
                    .apply { if (bool(extra, "use_http2")) put("use_http2", true); if (int("mtu") > 0) put("mtu", int("mtu")) }
                    .putIfNotBlank("tls", if (bool(extra, "insecure")) JSONObject().put("insecure", true) else null)
            }
            Protocol.WARP -> if (!hasKey()) null else JSONObject().put("type", "warp")
                .put("mode", str("mode").ifBlank { "auto" }).put("unique_identifier", p.uuidOrPassword)
                .putIfNotBlank("server", server).putIfNotBlank("server_port", p.port.takeIf { it > 0 })
                .put("mtu", int("mtu").takeIf { it > 0 } ?: 1280)
                .putIfNotBlank("profile", str("license").let { if (it.isEmpty()) null else JSONObject().put("license", it) })
                .apply { if (bool(extra, "scanner_enabled", true) && hasScannerData(extra)) put("scanner", scanner(extra, WARP_LISTS)) }
            Protocol.SUDOKU -> if (!hasKey()) null else JSONObject().put("type", "sudoku")
                .put("server", p.address).put("server_port", p.port).put("key", p.uuidOrPassword)
                .putIfNotBlank("aead_method", str("aead_method")).putIfNotBlank("table_type", str("table_type")).putIfNotBlank("multiplex", str("multiplex"))
                .apply { for (k in listOf("padding_min", "padding_max")) if (int(k) > 0) put(k, int(k)) }
                .apply {
                    if (bool(extra, "http_mask", false)) put("http_mask", JSONObject().put("enabled", true)
                        .putIfNotBlank("mode", str("http_mask_mode")).putIfNotBlank("host", str("http_mask_host"))
                        .putIfNotBlank("path_root", str("http_mask_path")).putIfNotBlank("multiplex", str("http_mask_multiplex"))
                        .apply {
                            val sni = str("http_mask_sni")
                            if (sni.isNotEmpty()) put("tls", JSONObject().put("enabled", true).put("server_name", sni))
                        })
                }
            Protocol.BOND -> bondMembers(extra).takeIf { it.isNotEmpty() }?.let { bondOutbound(it) }
            Protocol.CALL -> if (p.address.lowercase() !in CALL_PLATFORMS) null
                else JSONObject().put("type", "call").put("platform", p.address.lowercase()).put("join_link", str("join_link"))
                    .putIfNotBlank("mode", str("mode"))
            Protocol.TUNNEL -> if (!hasKey()) null else runCatching { LinkParser.parseLine(str("link")) }.getOrNull()?.let {
                val o = SingBoxConfigBuilder.nodeOutbound(it, "tunnel-out")?.also { o -> o.remove("tag") } ?: return null
                JSONObject().put("type", "tunnel_client").put("uuid", p.uuidOrPassword).put("key", str("key")).put("outbound", o)
            }
            // tls обязателен; ECH сюда не относится (у Naive своя HTTPS-сессия)
            Protocol.NAIVE -> if (p.address.isBlank() || !hasKey()) null
                else JSONObject().put("type", "naive").put("server", p.address).put("server_port", p.port)
                    .put("username", extra.optString("username")).put("password", p.uuidOrPassword)
                    .put("tls", JSONObject().put("enabled", true).put("server_name", p.sni.ifBlank { p.address })
                        .putIfNotBlank("insecure", if (bool(extra, "insecure")) true else null))
                    .apply { if (bool(extra, "quic")) put("quic", true) }
            Protocol.SHADOWTLS -> JSONObject().put("type", "shadowtls").put("server", p.address).put("server_port", p.port)
                .put("version", int("version").takeIf { it > 0 } ?: 3).put("password", p.uuidOrPassword)
                .put("detour", "shadowtls-in").put("tls", tlsBlock(p, bool(extra, "insecure", false)))
            else -> null
        }
    }

    /** «Без адреса» в ссылках WARP — сканер сам ищет endpoint. */
    /** Протоколы без адреса сервера в профиле: WARP (сканер сам ищет endpoint) и Psiphon (ядро не принимает server). */
    private val AUTO_ADDRESS = setOf(Protocol.WARP, Protocol.PSIPHON)
    private val AUTO_HOSTS = setOf("auto", "auto4", "auto6", "default", "random")
    private val DEFAULT_RESOLVERS = listOf("1.1.1.1")

    /** Дополнительный outbound, без которого основной не работает (ShadowTLS: внутренний Shadowsocks). */
    fun companions(p: ServerProfile): List<JSONObject> {
        if (p.protocol != Protocol.SHADOWTLS) return emptyList()
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        return listOf(JSONObject().put("type", "shadowsocks").put("tag", "shadowtls-in")
            .put("server", p.address).put("server_port", p.port)
            .put("method", extra.optString("method", "aes-128-gcm")).put("password", extra.optString("ss_password")))
    }

    private fun tlsBlock(p: ServerProfile, insecure: Boolean) = JSONObject().put("enabled", true)
        .put("server_name", p.sni.ifBlank { p.address })
        .put("utls", JSONObject().put("enabled", true).put("fingerprint", p.fingerprint.ifBlank { "chrome" }))
        .putIfNotBlank("insecure", insecure)
        .also { applyEch(it, runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())) }

    /**
     * ECH (0.8.6): `tls.ech` из extra `ech` (конфиг в DNS-кодировке) и `ech_query` (query_server_name).
     * Вместе с REALITY ядро отвергает конфиг — тогда остаётся REALITY. [enabled] = false — ECH не писать
     * (ядро без этой опции отвергнет незнакомое поле).
     */
    fun applyEch(tls: JSONObject, extra: JSONObject, enabled: Boolean = true) {
        if (!enabled || tls.has("reality")) return
        val raw = extra.opt("ech")
        val configs = (if (raw is JSONArray) (0 until raw.length()).map { raw.optString(it) } else listOf(raw?.toString().orEmpty()))
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (configs.isEmpty()) return
        val ech = JSONObject().put("enabled", true).put("config", JSONArray(configs))
        ech.putIfNotBlank("query_server_name", extra.optString("ech_query").trim())
        tls.put("ech", ech)
    }

    /** Параметры ссылки `ech=` / `ech_query=` (`echq=`) → extra; обратное к [echQuery]. */
    fun readEchParams(q: Map<String, String>, extra: JSONObject) {
        val n = norm(q)
        n["ech"]?.takeIf { it.isNotBlank() }?.let { extra.put("ech", it) }
        (n["echquery"] ?: n["echq"])?.takeIf { it.isNotBlank() }?.let { extra.put("ech_query", it) }
    }

    /** extra `ech`/`ech_query` → параметры ссылки (пусто — ECH не задан). */
    fun echQuery(extra: JSONObject): List<Pair<String, String>> {
        val ech = extra.optString("ech").trim()
        if (ech.isBlank()) return emptyList()
        val q = ArrayList<Pair<String, String>>()
        q += "ech" to ech
        extra.optString("ech_query").trim().takeIf { it.isNotEmpty() }?.let { q += "ech_query" to it }
        return q
    }

    /** Члены Bond из `extra.members`: JSON-массив `[{link, down, up, count}]`. */
    fun bondMembers(extra: JSONObject): List<JSONObject> = jsonObjects(extra.optString("members"))

    private fun bondOutbound(members: List<JSONObject>): JSONObject? {
        val parsed = members.mapNotNull { m ->
            val inner = runCatching { LinkParser.parseLine(m.optString("link")) }.getOrNull() ?: return@mapNotNull null
            val o = SingBoxConfigBuilder.nodeOutbound(inner, "m") ?: return@mapNotNull null
            Triple(o, m.optInt("down", -1), m.optInt("up", -1))
        }
        if (parsed.isEmpty()) return null
        // Ядро отвергает конфиг, если сумма долей ≠ 100: тогда делим поровну (остаток — первому).
        val even = 100 / parsed.size
        val ok = parsed.all { it.second in 1..100 && it.third in 1..100 } &&
            parsed.sumOf { it.second } == 100 && parsed.sumOf { it.third } == 100
        val arr = JSONArray()
        parsed.forEachIndexed { i, (o, down, up) ->
            o.remove("tag")
            val share = even + if (i == 0) 100 - even * parsed.size else 0
            arr.put(JSONObject().put("outbound", o)
                .put("download_ratio", if (ok) down else share).put("upload_ratio", if (ok) up else share)
                .put("count", members[i].optInt("count", 1).coerceAtLeast(1)))
        }
        return JSONObject().put("type", "bond").put("outbounds", arr)
    }

    /**
     * Блок `scanner` (Psiphon/WARP) из ключей extra `scanner_<имя>` — только поля, которые есть у данного
     * типа (ядро отвергает чужие). Длительности — как в ссылке: число = секунды, иначе Go-длительность (`500ms`).
     */
    private fun scanner(extra: JSONObject, lists: Set<String>): JSONObject {
        val s = JSONObject()
        for (k in lists) list(extra.optString("scanner_$k")).takeIf { it.isNotEmpty() }?.let {
            s.put(k, JSONArray(if (k == "ports") it.mapNotNull { v -> v.toIntOrNull() } else it))
        }
        for (k in SCANNER_INTS) extra.optString("scanner_$k").toIntOrNull()?.takeIf { it > 0 }?.let { s.put(k, it) }
        // число в ссылке — секунды (ray2sing `warpDuration`), ядро требует единицу измерения
        for (k in SCANNER_DURATIONS) extra.optString("scanner_$k").takeIf { it.isNotBlank() }
            ?.let { s.put(k, if (it.all { c -> c.isDigit() }) "${it}s" else it) }
        return s
    }

    private val PSIPHON_LISTS = setOf("cidrs", "server_names", "sets")
    private val WARP_LISTS = setOf("cidrs", "ports", "noise_presets")

    /** Мультиплексирование (rmux и др.) и finalmask — в поля outbound VLESS/Trojan. */
    fun applyDialExtras(o: JSONObject, extra: JSONObject) {
        val mux = extra.optString("mux_protocol")
        if (mux.isNotBlank()) {
            val m = JSONObject().put("enabled", true).put("protocol", mux)
            for ((k, ek) in listOf("max_connections" to "mux_max_connections", "max_streams" to "mux_max_streams", "min_streams" to "mux_min_streams"))
                extra.optString(ek).toIntOrNull()?.takeIf { it > 0 }?.let { m.put(k, it) }
            if (bool(extra, "mux_padding")) m.put("padding", true)
            val up = extra.optString("mux_up_mbps").toIntOrNull() ?: 0
            val down = extra.optString("mux_down_mbps").toIntOrNull() ?: 0
            if (up > 0 && down > 0) m.put("brutal", JSONObject().put("enabled", true).put("up_mbps", up).put("down_mbps", down))
            o.put("multiplex", m)
        }
        extra.optString("finalmask").takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull()?.let { o.put("finalmask", it) } }
    }

    // ===================================================================================== helpers

    private fun normKey(k: String) = k.lowercase().replace("_", "").replace("-", "")

    private fun norm(q: Map<String, String>): Map<String, String> = q.entries.associate { (k, v) -> normKey(k) to v }

    private fun list(v: String?) = v.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun flag(v: String) = v == "1" || v.equals("true", true) || v.equals("on", true)

    /** Флаг из extra: `true`, `"true"`, `"1"`, `"on"` (ручная форма хранит строкой, разбор ссылки — boolean). */
    private fun bool(extra: JSONObject, key: String, default: Boolean = false): Boolean {
        val v = extra.opt(key) ?: return default
        return if (v is Boolean) v else flag(v.toString())
    }

    /** Как `JSONObject.putOpt`, но пустые строки не пишет (в JSON конфига попадают только заданные поля). */
    private fun JSONObject.putIfNotBlank(key: String, value: Any?): JSONObject {
        if (value == null || (value is String && value.isBlank())) return this
        return put(key, value)
    }

    private fun jsonObjects(s: String): List<JSONObject> = runCatching { JSONArray(s) }.getOrNull()
        ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
}
