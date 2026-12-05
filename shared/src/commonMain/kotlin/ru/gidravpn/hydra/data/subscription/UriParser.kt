package ru.gidravpn.hydra.data.subscription

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Лёгкий разбор URI вместо android.net.Uri (KMP). Повторяет поведение Android
 * там, где на него опирается LinkParser:
 *  - authority заканчивается на первом '/', '?' или '#' — '@' в пути, query или
 *    имени (#…) не считается разделителем userinfo;
 *  - IPv6-хост в скобках (`[2001:db8::1]:443`) отдаётся без скобок;
 *  - [userInfo] уже percent-декодирован (как Uri.getUserInfo), причём '+'
 *    остаётся '+' — в паролях Trojan/Hysteria2/SS-2022 он встречается постоянно.
 */
class UriParser(private val uri: String) {

    val scheme: String = uri.substringBefore("://", "").lowercase()
    private val rest = uri.substringAfter("://")

    /** Сырой фрагмент (имя профиля) — декодирует вызывающий. */
    val fragment: String = rest.substringAfter('#', "")
    private val beforeFragment = rest.substringBefore('#')
    val query: String = beforeFragment.substringAfter('?', "")
    private val beforeQuery = beforeFragment.substringBefore('?')
    private val authority = beforeQuery.substringBefore('/')
    val path: String = beforeQuery.substringAfter('/', "")

    val userInfo: String =
        if ('@' in authority) percentDecode(authority.substringBeforeLast('@')) else ""

    private val hostPort = authority.substringAfterLast('@')
    val host: String
    val port: Int

    init {
        if (hostPort.startsWith("[")) {
            host = hostPort.substringAfter('[').substringBefore(']')
            port = hostPort.substringAfter("]:", "").toIntOrNull() ?: -1
        } else {
            host = hostPort.substringBefore(':')
            port = hostPort.substringAfter(':', "").toIntOrNull() ?: -1
        }
    }

    /** Все пары query по порядку — параметр может повторяться (`protocol=…&protocol=…` у mierus://). */
    fun queryPairs(): List<Pair<String, String>> =
        query.split('&').filter { '=' in it && it.substringBefore("=").isNotEmpty() }
            .map { decode(it.substringBefore("=")) to decode(it.substringAfter("=")) }

    fun queryMap(): Map<String, String> = queryPairs().toMap()

    companion object {
        fun parse(uri: String): UriParser = UriParser(uri)
    }
}

/** Кодирование строки для URL. */
fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Декодирование query/имени (form-encoding: '+' → пробел, как у Uri.getQueryParameter). */
fun decode(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

/** Percent-декодирование без form-правила '+' → пробел (userinfo, пароли). */
fun percentDecode(s: String): String =
    runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

/** Хост для сборки ссылки: IPv6 — в скобках. Общий для LinkBuilder, ManualLink, HiddifyLinks. */
fun linkHost(h: String): String = h.trim().let { if (':' in it && !it.startsWith("[")) "[$it]" else it }

/** Query-строка из пар (пустые значения пропускаются): `?a=1&b=2`; для пустого списка — пустая строка.
 *  Принимает список пар, а не только карту: в ссылке mierus:// параметр `protocol=` повторяется. */
fun queryStr(pairs: List<Pair<String, String>>): String =
    pairs.filter { it.second.isNotBlank() }.joinToString("&") { "${it.first}=${enc(it.second)}" }.let { if (it.isEmpty()) "" else "?$it" }

fun queryStr(q: Map<String, String>): String = queryStr(q.toList())
