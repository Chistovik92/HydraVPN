package ru.gidravpn.hydra.data.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Блокировка рекламы и трекеров без сервера (0.8.7, задача 5.2 шаг 2): список доменов
 * AdGuard DNS Filter → rule_set для sing-box внутри того же туннеля (см. [ruleSet]).
 * Отдельного «VPN для блокировщика» нет: на Android и iOS один туннель на приложение,
 * и правила живут в конфиге [ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder].
 *
 * Список обновляется только вместе с приложением (ничего не скачивается в рантайме).
 */
object AdGuardDnsFilter {

    const val TAG = "adguard-dns-filter"

    /** Официальный адрес списка (AdGuard DNS filter, id 1 в HostlistsRegistry). */
    const val SOURCE_URL = "https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt"

    /** Версия и дата апстрима, из которой собран поставляемый файл. */
    const val VERSION = "1.0.91.63"
    const val LAST_MODIFIED = "2026-12-28"

    /** Имя поставляемого файла (Android: assets; ПК: ресурсы модуля; iOS: ресурс туннеля). */
    const val ASSET = "adguard-dns-filter.txt"

    /** Число доменов в поставляемом файле — контроль, что во все сборки попал один и тот же список. */
    const val DOMAIN_COUNT = 211177

    /** SHA-256 поставляемого файла (тот же контроль для ПК и Android). */
    const val SHA256 = "9adba8de5fe2cdfd10e9661d484141afbe492dfe1ec9fa60ded25b2b0a2a8589"

    private val HOST = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

    /** `||host^` → `host`; всё остальное (URL, hosts-формат, маски) — null. */
    private fun host(pattern: String): String? {
        if (!pattern.startsWith("||")) return null
        return pattern.removePrefix("||").trimEnd('^').takeIf { it.isNotEmpty() }
    }

    /**
     * Фильтр в синтаксисе AdGuard → отсортированные доменные суффиксы.
     *  - `||host^` (можно с `$important`) → блокируемый суффикс;
     *  - `@@||host^` → исключение: из списка убираются сам домен и его поддомены;
     *  - `…$badfilter` → правило отключено, домен убирается из списка;
     *  - URL-правила, регулярные выражения, hosts-формат и маски (`*`) — пропускаются: в rule_set
     *    sing-box их не выразить (это ~0,3 % строк фильтра).
     * Поддомены уже заблокированного родителя не дублируются.
     */
    fun convert(filterText: String): List<String> {
        val blocked = HashSet<String>()
        val exceptions = HashSet<String>()
        val disabled = HashSet<String>()
        for (raw in filterText.lineSequence()) {
            val line = raw.trim().lowercase()
            if (line.isEmpty() || line.startsWith("!")) continue
            if (line.startsWith("@@")) {
                host(line.substring(2).substringBefore('$'))?.let { exceptions.add(it) }
                continue
            }
            val pattern = line.substringBefore('$')
            if ("${'$'}badfilter" in line) {
                host(pattern)?.let { disabled.add(it) }
                continue
            }
            val h = host(pattern) ?: continue
            if (HOST.matches(h)) blocked.add(h)
        }
        blocked.removeAll(disabled)
        blocked.removeAll { b -> exceptions.any { b == it || b.endsWith(".$it") } }
        val kept = blocked.filter { b ->
            val parts = b.split('.')
            (1 until parts.size - 1).none { i -> blocked.contains(parts.drop(i).joinToString(".")) }
        }
        return kept.sorted()
    }

    /** Поставляемый файл: строки `! …` — заголовок, остальные — по домену. */
    fun parseShipped(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("!") }.toList()

    /**
     * rule_set типа `inline` — прямо в конфиге, без файлов и портов: sing-box сам собирает
     * из него суффиксный матчер. Домены разбиты на части, чтобы парсеру не достался один массив на 200 тысяч строк.
     */
    fun ruleSet(domains: List<String>, chunk: Int = 20000): JSONObject {
        val rules = JSONArray()
        var i = 0
        while (i < domains.size) {
            rules.put(JSONObject().put("domain_suffix", JSONArray(domains.subList(i, minOf(i + chunk, domains.size)))))
            i += chunk
        }
        return JSONObject().put("type", "inline").put("tag", TAG).put("rules", rules)
    }

    /**
     * Ядра, где туннель обслуживает sing-box — сам (SINGBOX) или как мост над другим движком (Xray, клиенты-подпроцессы
     * olcRTC/OpenFlux/ByeDPI/WDTT/TrustTunnel/Slipstream: `SocksBridgeCore` собирает конфиг через
     * `SingBoxConfigBuilder.buildXrayBridge(…, adBlockDomains)` и выставляет `VpnState.adBlockActive`).
     *
     * Аудит 0.8.7: раньше здесь были только `SINGBOX` и `XRAY`, поэтому на остальных мостах экран показывал
     * «недоступно с этим ядром» при реально работающей блокировке (тот же класс ошибки, что в dba5b28 для Xray,
     * только в обратную сторону); на iOS статус уже был честным (`AdGuardDnsFilter.engineSupports(.socksBridge)`).
     * Идут мимо sing-box — правила вставить некуда: AmneziaWG (amneziawg-go) и PPP (SSTP/L2TP/PPTP).
     */
    fun engineSupports(protocol: Protocol?): Boolean =
        protocol == null || protocol.engine in RULE_SET_ENGINES

    /**
     * «Полный фильтр (dnsproxy)» (0.8.7): движки, чей DNS можно направить в dnsproxy-сайдкар. Это все
     * мосты над sing-box (их dns-модуль получает адрес сайдкара как сервер) и PPP (SSTP/L2TP/PPTP:
     * TunBridge перехватывает UDP/53). Не входит только amneziawg-go — он читает tun сам, без хука пакетов.
     */
    val DNSPROXY_ENGINES: Set<Engine> get() = RULE_SET_ENGINES + Engine.USERSPACE

    /**
     * Поддерживает ли движок протокола данный режим блокировки. [ruleSetAvailable] — есть ли sing-box
     * в сборке (CoreRuleSets.AVAILABLE); [dnsProxyBinary] — есть ли libdnsproxy.so (DnsProxyAvailability).
     * Для [AdBlockMode.RULE_SET] совпадает с [engineSupports].
     */
    fun engineSupportsMode(mode: AdBlockMode, protocol: Protocol?, ruleSetAvailable: Boolean, dnsProxyBinary: Boolean): Boolean =
        when (mode) {
            AdBlockMode.RULE_SET -> ruleSetAvailable && engineSupports(protocol)
            AdBlockMode.DNSPROXY -> dnsProxyBinary && (protocol == null || protocol.engine in DNSPROXY_ENGINES)
        }

    /** Хост dnsproxy-сайдкара: только петля, снаружи порт недоступен. */
    const val DNSPROXY_HOST = "127.0.0.1"

    /**
     * Адрес, который PPP-движки отдают VpnService.Builder как DNS-сервер: внутри подсети tun
     * (172.19.0.1/28), поэтому ОС маршрутизирует запросы в tun, где их перехватывает TunBridge.
     */
    const val DNSPROXY_TUN_DNS = "172.19.0.2"

    /** Движки, чей туннель собирает sing-box — в него попадает `rule_set`. */
    val RULE_SET_ENGINES: Set<Engine> = setOf(
        Engine.SINGBOX, Engine.XRAY, Engine.WDTT, Engine.OLCRTC, Engine.OPENFLUX,
        Engine.BYEDPI, Engine.TRUSTTUNNEL, Engine.SLIPSTREAM,
    )
}

/**
 * Режим блокировки рекламы (0.8.7): список AdGuard DNS Filter либо как `rule_set` в конфиге sing-box
 * (как было с 0.8.7 шага 2), либо через dnsproxy-сайдкар — «Полный фильтр (dnsproxy)», который работает
 * и на движках без sing-box (PPP). Хранится по имени (`adblock_mode` в DataStore); неизвестное или
 * отсутствующее значение — [RULE_SET], поэтому у существующих пользователей ничего не меняется.
 */
enum class AdBlockMode {
    /** `rule_set` в конфиге sing-box (движки с sing-box). */
    RULE_SET,

    /** dnsproxy-сайдкар на петле: список AdGuard целиком, движки с sing-box и PPP. */
    DNSPROXY;

    companion object {
        fun fromId(id: String?): AdBlockMode = entries.firstOrNull { it.name == id } ?: RULE_SET
    }
}

/**
 * Честный статус блокировки для экрана «Блокировка рекламы». «Работает» — только когда правило
 * действительно есть в конфиге работающего туннеля ([activeInConfig] выставляет ядро sing-box).
 */
enum class AdBlockStatus {
    OFF, UNSUPPORTED_BUILD, UNSUPPORTED_ENGINE, NOT_CONNECTED, PENDING, ACTIVE,

    /** Сайдкар «Полного фильтра» упал и не восстановился — в этом подключении фильтр не работает. */
    FAILED;

    companion object {
        fun of(enabled: Boolean, coreAvailable: Boolean, engineSupported: Boolean, connected: Boolean, activeInConfig: Boolean): AdBlockStatus {
            if (!enabled) return OFF
            if (!coreAvailable) return UNSUPPORTED_BUILD
            if (!engineSupported) return UNSUPPORTED_ENGINE
            if (!connected) return NOT_CONNECTED
            return if (activeInConfig) ACTIVE else PENDING
        }
    }
}
