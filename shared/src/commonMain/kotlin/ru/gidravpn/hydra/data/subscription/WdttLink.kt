package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * WDTT / qWDTT (github.com/SpaceNeuroX/proxy-turn-vk-android, GPL-3.0) — WireGuard поверх TURN-релеев
 * облака VK. Читаются три формы, которые выдаёт upstream-клиент:
 *  - `wdtt://<ip>:<dtls_port>:<wg_port>:<local_port>:<password>[:<hash>…]` — устаревшая (после пароля
 *    через `:` идёт ссылка на звонок);
 *  - `qwdtt://config?name=&peer=<host:port>&hashes=&workers=&port=&pass=&dk=&raw=&direct=` (псевдоним
 *    `qwdtt:config`; `dtls_port`/`server_port` задают порт, только если в `peer` его нет);
 *  - JSON `{name, peer, hashes|vkHashes, workers|workersPerHash, port|listenPort, password|pass, diagKey|dk}`
 *    сырой или в base64.
 *
 * Соответствие профилю: address — хост сервера, port — порт DTLS (по умолчанию 56000), uuidOrPassword — пароль
 * подключения (из него выводится ключ обёртки), transport — [AUTH_MODE], extra — {workers, listenPort, diagKey,
 * rawPort, directPort, obfs, turnTransport}.
 *
 * Ссылки на звонок (`hashes` и хвост `wdtt://`) Hydra не использует и не хранит: единственный способ
 * авторизации в Hydra — VK Teams, клиент сам регистрирует гостя и создаёт звонок. Режимы «Ссылки VK» и
 * «Аккаунт VK» upstream в сборку Hydra не входят. Экспорт — [build] (`qwdtt://config` без `hashes`).
 */
object WdttLink {

    const val AUTH_MODE = "vkteams"
    /** Порт сервера (DTLS), когда в ссылке его нет. */
    const val DEFAULT_PORT = 56000
    const val DEFAULT_LOCAL_PORT = 9000
    private const val MAX_TEXT = 1024

    /** `host`, `host:port`, `[v6]:port` → хост и порт (null — порт не указан); null — адрес пустой или битый. */
    fun splitPeer(peer: String): Pair<String, Int?>? {
        val p = peer.trim()
        if (p.isEmpty() || p.any { it.isWhitespace() || it == '/' || it == '@' }) return null
        if (p.startsWith("[")) {
            val host = p.substringAfter('[').substringBefore(']')
            if (host.isEmpty() || !p.substringAfter(']').startsWith(":")) return null
            return host to port(p.substringAfter("]:"))
        }
        val i = p.lastIndexOf(':')
        if (i < 0) return p to null
        val head = p.substring(0, i)
        // Несколько двоеточий без скобок — голый IPv6, а не порт.
        if (':' in head || head.isEmpty()) return p to null
        return head to (port(p.substring(i + 1)) ?: return null)
    }

    private fun port(s: String): Int? = s.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    private fun hostPort(host: String, port: Int) = "${linkHost(host)}:$port"

    /** Любая из форм; null — это не ссылка WDTT либо она битая (нет адреса или пароля). */
    fun parse(link: String): ServerProfile? = parseLegacy(link) ?: parseQuery(link) ?: parseJson(link)

    // wdtt://<ip>:<dtls_port>:<wg_port>:<local_port>:<password>[:<hash>…]
    fun parseLegacy(link: String): ServerProfile? {
        val t = link.trim()
        if (!t.startsWith("wdtt://", ignoreCase = true)) return null
        val parts = t.substring(7).split(':')
        if (parts.size < 5) return null
        val (host, dtlsPort) = splitPeer("${parts[0]}:${parts[1]}") ?: return null
        val wgPort = port(parts[2]) ?: return null
        val localPort = port(parts[3]) ?: DEFAULT_LOCAL_PORT
        val pass = parts[4]
        if (pass.isEmpty() || pass.length > MAX_TEXT) return null
        // У upstream у устаревшей ссылки 9 потоков и нет имени; wg-порт клиент не использует (конфигурацию WireGuard он
        // получает у сервера), поэтому в профиль не попадает — иначе экспорт не был бы обратным разбору.
        return profile("WDTT $host", host, dtlsPort ?: DEFAULT_PORT, pass,
            JSONObject().put("workers", WdttArgs.MIN_WORKERS).put("listenPort", localPort))
    }

    // qwdtt://config?name=&peer=&workers=&port=&pass=&dk=&raw=&direct=   (hashes игнорируются)
    fun parseQuery(link: String): ServerProfile? {
        val t = link.trim()
        val lower = t.lowercase()
        val prefix = when {
            lower.startsWith("qwdtt://config") -> "qwdtt://config"
            lower.startsWith("qwdtt:config") -> "qwdtt:config"
            else -> return null
        }
        val q = UriParser.parse("qwdtt://config" + t.substring(prefix.length)).queryMap()
        fun s(k: String) = q[k]?.trim().orEmpty()
        return fromFields(s("name"), s("peer"), s("dtls_port").ifEmpty { s("server_port") }, s("workers"), s("port"),
            s("pass"), s("dk"), s("raw"), s("direct"))
    }

    /** JSON (сырой или base64) с полями `peer` и `password|pass`; null — не JSON WDTT. */
    @OptIn(ExperimentalEncodingApi::class)
    fun parseJson(link: String): ServerProfile? {
        val t = link.trim()
        if (t.isEmpty() || t.length > 64 * 1024) return null
        val jsonText = if (t.startsWith("{")) t else runCatching { String(Base64.Mime.decode(t), Charsets.UTF_8) }
            .getOrNull()?.trim()?.takeIf { it.startsWith("{") } ?: return null
        val o = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        fun s(vararg keys: String): String = keys.firstOrNull { o.has(it) && !o.isNull(it) }?.let { o.optString(it) }?.trim().orEmpty()
        val peer = o.optString("peer").trim()
        if (!o.has("peer") || o.isNull("peer") || peer.isEmpty()) return null
        return fromFields(s("name"), peer, "", s("workers", "workersPerHash"), s("port", "listenPort"),
            s("password", "pass"), s("diagKey", "dk"), "", "")
    }

    private fun fromFields(
        name: String, peer: String, dtlsPort: String, workers: String, localPort: String,
        password: String, diagKey: String, raw: String, direct: String,
    ): ServerProfile? {
        val (host, portInPeer) = splitPeer(peer) ?: return null
        // Порт в peer имеет приоритет; dtls_port/server_port — только дополнение (как у upstream: ensurePort).
        val port = portInPeer ?: dtlsPort.takeIf { it.isNotEmpty() }?.let { port(it) ?: return null } ?: DEFAULT_PORT
        if (password.isEmpty() || password.length > MAX_TEXT) return null
        val extra = JSONObject()
        if (workers.isNotEmpty()) extra.put("workers", WdttArgs.normalizeWorkers(workers.toIntOrNull() ?: return null))
        if (localPort.isNotEmpty()) extra.put("listenPort", port(localPort) ?: return null)
        if (diagKey.isNotEmpty()) {
            if (diagKey.length > MAX_TEXT) return null
            extra.put("diagKey", diagKey)
        }
        if (raw.isNotEmpty()) extra.put("rawPort", port(raw) ?: return null)
        if (direct.isNotEmpty()) extra.put("directPort", port(direct) ?: return null)
        return profile(name.ifBlank { "WDTT $host" }, host, port, password, extra)
    }

    private fun profile(name: String, host: String, port: Int, password: String, extra: JSONObject) = ServerProfile(
        name = name.take(256),
        protocolId = Protocol.WDTT.id,
        address = host,
        port = port,
        uuidOrPassword = password,
        transport = AUTH_MODE,
        extra = extra.toString(),
    )

    /** Профиль → `qwdtt://config` без `hashes`. null — нет адреса или пароля. */
    fun build(p: ServerProfile): String? {
        val host = p.address.trim().removeSurrounding("[", "]")
        if (host.isEmpty() || p.uuidOrPassword.isEmpty()) return null
        val port = p.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        fun positive(k: String) = extra.optInt(k).takeIf { it in 1..65535 }?.toString()
        val q = linkedMapOf(
            "name" to p.name,
            "peer" to hostPort(host, port),
            "workers" to WdttArgs.workers(extra).toString(),
            "port" to (positive("listenPort") ?: DEFAULT_LOCAL_PORT.toString()),
            "pass" to p.uuidOrPassword,
        )
        extra.optString("diagKey").trim().takeIf { it.isNotEmpty() }?.let { q["dk"] = it }
        positive("rawPort")?.let { q["raw"] = it }
        positive("directPort")?.let { q["direct"] = it }
        return "qwdtt://config" + queryStr(q)
    }
}
