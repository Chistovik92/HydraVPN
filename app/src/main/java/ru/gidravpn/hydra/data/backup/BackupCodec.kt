package ru.gidravpn.hydra.data.backup

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.Subscription
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Содержимое резервной копии в памяти. prefs: имя DataStore-файла → ключ → значение. */
data class Backup(
    val appVersion: String,
    val createdAt: Long,
    val prefs: Map<String, Map<String, Any>>,
    val servers: List<ServerProfile>,
    val subscriptions: List<Subscription>,
)

/** Файл не похож на бэкап Hydra или повреждён — [message] показывается пользователю. */
class BackupFormatException(message: String) : Exception(message)

/**
 * JSON-формат резервной копии (Фаза 6d). Без Android-зависимостей —
 * покрыт JVM-тестами (BackupCodecTest). Значения настроек хранятся с тегом
 * типа: DataStore Preferences различает Int/Long/String и т.д., и при
 * восстановлении ключ должен получить ровно тот же тип, иначе репозиторий
 * его не прочитает.
 *
 * Версия 2 шифрует весь JSON версии 1 паролем: PBKDF2-HMAC-SHA256 + AES-256-GCM.
 * Старые открытые копии версии 1 остаются доступными только для импорта.
 */
object BackupCodec {
    const val FORMAT = "hydra-backup"
    const val VERSION = 2
    private const val LEGACY_VERSION = 1
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    fun encode(b: Backup, password: String): String {
        require(password.length >= 8) { "Пароль резервной копии должен содержать не менее 8 символов" }
        val salt = ByteArray(SALT_BYTES)
        val iv = ByteArray(IV_BYTES)
        SecureRandom().nextBytes(salt)
        SecureRandom().nextBytes(iv)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, password, salt, iv, ITERATIONS)
            .doFinal(encodeLegacy(b).toString().toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("kdf", KDF)
            put("iterations", ITERATIONS)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("iv", Base64.getEncoder().encodeToString(iv))
            put("cipher", CIPHER)
            put("data", Base64.getEncoder().encodeToString(encrypted))
        }.toString(2)
    }

    fun decode(text: String, password: String? = null): Backup {
        val root = parseAndCheck(text)
        if (root.optInt("version", -1) == VERSION) return decodeEncrypted(root, password)
        return decodeLegacy(root)
    }

    private fun parseAndCheck(text: String): JSONObject {
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw BackupFormatException("Файл не является резервной копией Hydra (не JSON)")
        }
        if (root.optString("format") != FORMAT) {
            throw BackupFormatException("Файл не является резервной копией Hydra")
        }
        val version = root.optInt("version", -1)
        if (version > VERSION) {
            throw BackupFormatException("Копия сделана более новой версией Hydra — обновите приложение")
        }
        return root
    }

    private fun decodeEncrypted(root: JSONObject, password: String?): Backup {
        if (password.isNullOrEmpty()) {
            throw BackupFormatException("Для восстановления зашифрованной копии введите пароль")
        }
        try {
            if (root.getString("kdf") != KDF || root.getString("cipher") != CIPHER) {
                throw BackupFormatException("Неподдерживаемый способ шифрования резервной копии")
            }
            val iterations = root.getInt("iterations")
            if (iterations != ITERATIONS) throw JSONException("неподдерживаемые параметры KDF")
            val salt = Base64.getDecoder().decode(root.getString("salt"))
            val iv = Base64.getDecoder().decode(root.getString("iv"))
            if (salt.size != SALT_BYTES || iv.size != IV_BYTES) throw JSONException("некорректные параметры шифрования")
            val data = Base64.getDecoder().decode(root.getString("data"))
            val plain = cipher(Cipher.DECRYPT_MODE, password, salt, iv, iterations).doFinal(data)
            val inner = parseAndCheck(String(plain, Charsets.UTF_8))
            if (inner.optInt("version", -1) != LEGACY_VERSION) throw JSONException("некорректная внутренняя версия")
            return decodeLegacy(inner)
        } catch (e: BackupFormatException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw BackupFormatException("Неверный пароль или резервная копия повреждена")
        } catch (e: IllegalArgumentException) {
            throw BackupFormatException("Резервная копия повреждена")
        } catch (e: JSONException) {
            throw BackupFormatException("Резервная копия повреждена")
        }
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray, iterations: Int): Cipher {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        try {
            val key = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            return Cipher.getInstance(CIPHER).apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            }
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun encodeLegacy(b: Backup): JSONObject = JSONObject().apply {
        put("format", FORMAT)
        put("version", LEGACY_VERSION)
        put("appVersion", b.appVersion)
        put("createdAt", b.createdAt)
        put("prefs", JSONObject().apply {
            b.prefs.forEach { (store, values) ->
                put(store, JSONObject().apply { values.forEach { (k, v) -> put(k, encodeValue(v)) } })
            }
        })
        put("servers", JSONArray().apply { b.servers.forEach { put(encodeServer(it)) } })
        put("subscriptions", JSONArray().apply { b.subscriptions.forEach { put(encodeSubscription(it)) } })
    }

    private fun decodeLegacy(root: JSONObject): Backup = try {
        // 0.8.7 (аудит): файл без этих массивов («только формат») иначе импортировался как «пусто»
        // и очищал все серверы и подписки. Открытую копию всегда писали с обоими массивами (Android и iOS).
        fun JSONArray?.required(name: String): List<JSONObject> =
            this?.objects() ?: throw JSONException("в копии нет массива '$name'")
        val prefsJson = root.optJSONObject("prefs") ?: JSONObject()
        Backup(
            appVersion = root.optString("appVersion"),
            createdAt = root.optLong("createdAt"),
            prefs = prefsJson.keys().asSequence().associateWith { store ->
                val values = prefsJson.getJSONObject(store)
                values.keys().asSequence().associateWith { key -> decodeValue(values.getJSONObject(key)) }
            },
            servers = root.optJSONArray("servers").required("servers").map(::decodeServer),
            subscriptions = root.optJSONArray("subscriptions").required("subscriptions").map(::decodeSubscription),
        )
    } catch (e: JSONException) {
        throw BackupFormatException("Резервная копия повреждена: ${e.message}")
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

    internal fun encodeValue(v: Any): JSONObject = JSONObject().apply {
        when (v) {
            is Boolean -> put("t", "b").put("v", v)
            is Int -> put("t", "i").put("v", v)
            is Long -> put("t", "l").put("v", v)
            is Float -> put("t", "f").put("v", v.toDouble())
            is Double -> put("t", "d").put("v", v)
            is String -> put("t", "s").put("v", v)
            is Set<*> -> put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
            else -> throw IllegalArgumentException("Неподдерживаемый тип настройки: ${v::class.java}")
        }
    }

    internal fun decodeValue(o: JSONObject): Any = when (val t = o.getString("t")) {
        "b" -> o.getBoolean("v")
        "i" -> o.getInt("v")
        "l" -> o.getLong("v")
        "f" -> o.getDouble("v").toFloat()
        "d" -> o.getDouble("v")
        "s" -> o.getString("v")
        "ss" -> o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        else -> throw JSONException("неизвестный тип настройки '$t'")
    }

    private fun encodeServer(s: ServerProfile) = JSONObject().apply {
        put("id", s.id); put("name", s.name); put("protocolId", s.protocolId)
        put("address", s.address); put("port", s.port); put("uuidOrPassword", s.uuidOrPassword)
        put("flow", s.flow); put("sni", s.sni); put("transport", s.transport)
        put("transportPath", s.transportPath); put("security", s.security); put("alpn", s.alpn)
        put("fingerprint", s.fingerprint); put("extra", s.extra)
        put("subscriptionId", s.subscriptionId ?: JSONObject.NULL)
        put("pingMs", s.pingMs); put("flag", s.flag); put("sortIndex", s.sortIndex)
    }

    private fun decodeServer(o: JSONObject): ServerProfile {
        val d = ServerProfile(name = "", protocolId = "", address = "", port = 0)
        return ServerProfile(
            id = o.optLong("id", 0),
            name = o.getString("name"),
            protocolId = o.getString("protocolId"),
            address = o.getString("address"),
            port = o.getInt("port"),
            uuidOrPassword = o.optString("uuidOrPassword", d.uuidOrPassword),
            flow = o.optString("flow", d.flow),
            sni = o.optString("sni", d.sni),
            transport = o.optString("transport", d.transport),
            transportPath = o.optString("transportPath", d.transportPath),
            security = o.optString("security", d.security),
            alpn = o.optString("alpn", d.alpn),
            fingerprint = o.optString("fingerprint", d.fingerprint),
            extra = o.optString("extra", d.extra),
            subscriptionId = if (o.isNull("subscriptionId")) null else o.getLong("subscriptionId"),
            pingMs = o.optInt("pingMs", d.pingMs),
            flag = o.optString("flag", d.flag),
            sortIndex = o.optInt("sortIndex", 0),
        )
    }

    private fun encodeSubscription(s: Subscription) = JSONObject().apply {
        put("id", s.id); put("name", s.name); put("url", s.url); put("userAgent", s.userAgent)
        put("lastUpdated", s.lastUpdated); put("autoUpdateHours", s.autoUpdateHours)
        put("serverTitle", s.serverTitle); put("autoUpdate", s.autoUpdate); put("collapsed", s.collapsed)
        // 0.8.7 (аудит): без botPanel карточка «Радар» после восстановления пропадала до следующей синхронки,
        // а планировщик мог добавить вторую копию той же подписки
        if (s.botPanel.isNotEmpty()) put("botPanel", s.botPanel)
    }

    private fun decodeSubscription(o: JSONObject): Subscription {
        val d = Subscription(name = "", url = "")
        return Subscription(
            id = o.optLong("id", 0),
            name = o.getString("name"),
            url = o.getString("url"),
            userAgent = o.optString("userAgent", d.userAgent),
            lastUpdated = o.optLong("lastUpdated", d.lastUpdated),
            autoUpdateHours = o.optInt("autoUpdateHours", d.autoUpdateHours),
            serverTitle = o.optString("serverTitle", d.serverTitle),
            autoUpdate = o.optBoolean("autoUpdate", d.autoUpdate),
            collapsed = o.optBoolean("collapsed", d.collapsed),
            botPanel = o.optString("botPanel", d.botPanel),
        )
    }
}
