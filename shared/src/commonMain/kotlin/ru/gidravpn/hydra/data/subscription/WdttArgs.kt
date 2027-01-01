package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Профиль WDTT → аргументы Go-клиента upstream (`go_client`, [WdttLink]) — одни и те же на Android и ПК.
 *
 * Клиент запускается в режиме SOCKS5 (`-mode socks`): он сам получает TURN-креды через VK Teams, забирает у своего
 * сервера конфигурацию WireGuard и поднимает userspace-WireGuard + SOCKS5 на `127.0.0.1:<socksPort>`; tun,
 * маршрутизацию и DNS ведёт sing-box. Ссылки на звонок, режимы «Ссылки VK»/«Аккаунт VK» и капча в сборку Hydra
 * не входят (scripts/wdtt-hydra.patch), поэтому флаги `-vk`, `-vk-auth`, `-captcha-mode` не передаются.
 *
 * [cacheFile] — файл кэша кредов VK Teams (`-teams-cache`, живёт около 8 часов и экономит повторные регистрации
 * гостя); null — без кэша. Пароль передаётся аргументом командной строки: у клиента другого способа нет.
 */
object WdttArgs {

    /** Имя исполняемого файла: на Android — в nativeLibraryDir, на ПК — в resources. */
    const val BINARY_NAME = "libwdtt.so"
    const val WINDOWS_BINARY_NAME = "wdtt.exe"
    const val UNIX_BINARY_NAME = "wdtt"
    /** Файл кэша кредов гостя VK Teams (`-teams-cache`): Android — filesDir, ПК — каталог данных, iOS — контейнер расширения. */
    const val CACHE_FILE_NAME = "wdtt-teams-cache.json"

    /** Потоки: клиент приводит их к кратным 9 в пределах 9..162 (group.go, main.go upstream). */
    const val MIN_WORKERS = 9
    const val DEFAULT_WORKERS = 18
    const val MAX_WORKERS = 162

    fun normalizeWorkers(requested: Int): Int = ((requested.coerceIn(MIN_WORKERS, MAX_WORKERS)) / MIN_WORKERS) * MIN_WORKERS

    /** `extra.workers`, если задан, иначе 18. */
    fun workers(extra: JSONObject): Int = extra.optInt("workers").takeIf { it > 0 }?.let(::normalizeWorkers) ?: DEFAULT_WORKERS

    /** `dk=` — base64url ровно 32 байт (netdiag.go `parseDiagToken`); иначе клиент не запускается, значение отбрасывается. */
    @OptIn(ExperimentalEncodingApi::class)
    fun diagKey(extra: JSONObject): String? {
        val k = extra.optString("diagKey").trim().trimEnd('=')
        if (k.isEmpty() || k.length > 128 || k.any { it !in BASE64URL }) return null
        val padded = k + "=".repeat((4 - k.length % 4) % 4)
        val bytes = runCatching { Base64.UrlSafe.decode(padded) }.getOrNull() ?: return null
        // Клиенту ключ передаётся так, как в ссылке upstream, — без padding.
        return k.takeIf { bytes.size == 32 }
    }

    private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun build(profile: ServerProfile, socksPort: Int, cacheFile: String?): List<String> {
        require(socksPort in 1..65535) { t("s2b4a1a567a", "SOCKS-порт вне диапазона: {0}", socksPort) }
        val host = profile.address.trim().removeSurrounding("[", "]")
        require(host.isNotEmpty()) { tr("sbc5659b9d8") }
        require(profile.uuidOrPassword.isNotEmpty()) { tr("sa2b895c3a5") }
        val extra = runCatching { JSONObject(profile.extra) }.getOrDefault(JSONObject())
        val port = profile.port.takeIf { it in 1..65535 } ?: WdttLink.DEFAULT_PORT
        val localPort = extra.optInt("listenPort").takeIf { it in 1..65535 }
        return buildList {
            add("-mode"); add("socks")
            add("-peer"); add("${linkHost(host)}:$port")
            add("-password"); add(profile.uuidOrPassword)
            add("-socks"); add("127.0.0.1:$socksPort")
            add("-n"); add(workers(extra).toString())
            if (localPort != null) { add("-listen"); add("127.0.0.1:$localPort") }
            if (extra.optString("obfs").trim().equals("video", ignoreCase = true)) { add("-obfs"); add("video") }
            if (extra.optString("turnTransport").trim().equals("tcp", ignoreCase = true)) { add("-turn-transport"); add("tcp") }
            diagKey(extra)?.let { add("-diag-key"); add(it) }
            cacheFile?.let { add("-teams-cache"); add(it) }
        }
    }
}
