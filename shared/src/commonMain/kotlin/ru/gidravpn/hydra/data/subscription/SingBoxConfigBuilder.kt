package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.MtuPreset
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Преобразует [ServerProfile] в полноценный конфиг sing-box (JSON), который
 * скармливается движку libbox. Собирает tun-inbound + один proxy-outbound +
 * маршрутизацию. Формат — схема sing-box 1.12 (новый формат DNS-серверов
 * с полем type; tun без auto_route — маршруты задаёт VpnService.Builder).
 */
object SingBoxConfigBuilder {

    /** Тег отдельного direct-аутбаунда для обёртки DNS в режиме dnsproxy (см. построение `outbounds`). */
    const val DNSPROXY_OUTBOUND = "dnsproxy-out"

    /** Базы одной страны: IP есть всегда, домены — только у некоторых (см. GeoAssets). */
    data class GeoCountry(val code: String, val geoipPath: String, val geositePath: String? = null)

    /**
     * geoip/geosite-маршрутизация (Фаза 6c). null/OFF/пустой список — правило
     * rule_set не добавляется вовсе, поведение как раньше.
     */
    data class GeoRouting(val mode: GeoRoutingMode, val countries: List<GeoCountry>) {
        val active get() = mode != GeoRoutingMode.OFF && countries.isNotEmpty()
    }

    fun build(
        profile: ServerProfile,
        socksPort: Int = 0,
        splitTunnel: SplitTunnel = SplitTunnel(),
        dns: DnsEndpoint? = DnsEndpoint.doh("1.1.1.1"),
        geoRouting: GeoRouting? = null,
        mtu: Int = MtuPreset.AUTO.value,
        tlsFragment: TlsFragmentMode = TlsFragmentMode.OFF,
        hotspot: HotspotSettings? = null,
        ipv6: Boolean = false,
        adBlockDomains: List<String>? = null,
        dnsProxyPort: Int? = null,
    ): JSONObject = baseConfig(outboundFor(profile, tlsFragment), splitTunnel, dns, geoRouting, mtu, hotspot, ipv6,
        companions = HiddifyLinks.companions(profile), adBlockDomains = adBlockDomains, dnsProxyPort = dnsProxyPort)

    /**
     * Мост Xray → tun (см. `XrayCore` в native-flavor): Xray сам tun не
     * обслуживает, поэтому он поднимается headless с локальным socks5-inbound
     * (`127.0.0.1:$socksPort`), а весь TUN/статистику/split tunneling берёт на
     * себя sing-box — единственный outbound здесь указывает на этот же порт.
     */
    fun buildXrayBridge(
        socksPort: Int,
        splitTunnel: SplitTunnel = SplitTunnel(),
        dns: DnsEndpoint? = DnsEndpoint.doh("1.1.1.1"),
        geoRouting: GeoRouting? = null,
        mtu: Int = MtuPreset.AUTO.value,
        hotspot: HotspotSettings? = null,
        ipv6: Boolean = false,
        socksAuth: XrayConfigBuilder.SocksAuth? = null,
        adBlockDomains: List<String>? = null,
        dnsProxyPort: Int? = null,
    ): JSONObject {
        val outbound = JSONObject().put("type", "socks").put("tag", "proxy")
            .put("server", "127.0.0.1").put("server_port", socksPort)
        socksAuth?.let { outbound.put("username", it.user).put("password", it.pass) }
        return baseConfig(outbound, splitTunnel, dns, geoRouting, mtu, hotspot, ipv6, adBlockDomains = adBlockDomains,
            dnsProxyPort = dnsProxyPort)
    }

    private fun baseConfig(
        outbound: JSONObject,
        splitTunnel: SplitTunnel,
        dns: DnsEndpoint?,
        geoRouting: GeoRouting?,
        mtu: Int,
        hotspot: HotspotSettings?,
        ipv6: Boolean = false,
        companions: List<JSONObject> = emptyList(),
        adBlockDomains: List<String>? = null,
        dnsProxyPort: Int? = null,
    ): JSONObject {
        val root = JSONObject()
        // В режиме dnsproxy список применяет сайдкар: домены в конфиг sing-box не попадают вовсе
        // (иначе правило ссылалось бы на rule_set, которого в конфиге нет).
        val adBlock = adBlockDomains?.takeIf { it.isNotEmpty() && dnsProxyPort == null }

        root.put("log", JSONObject().put("level", "warn").put("timestamp", true))

        // Счётчики трафика libbox отдаёт из clash-сервера: без этого блока
        // StatusMessage.trafficAvailable = false и в UI вечные 0,0 MB.
        // external_controller не задаём — HTTP-слушатель наружу не нужен,
        // менеджер трафика работает и без него.
        root.put("experimental", JSONObject().put("clash_api", JSONObject()))

        // DNS (схема 1.12: серверы с явным type). Сюда попадают DNS-запросы
        // приложений — их перехватывает правило hijack-dns ниже. dns == null
        // (пресет "Системный резолвер") — своего сервера нет, остаётся только
        // резолвер платформы (запросы идут мимо туннеля).
        // «Полный фильтр (dnsproxy)» (0.8.7), [dnsProxyPort] != null: все запросы
        // приложений идут в dnsproxy-сайдкар на петле — он применяет список AdGuard и
        // пересылает остальное в DNS-пресет пользователя сам (его апстрим задаёт
        // DnsProxyArgs). В конфиге тогда нет ни rule_set, ни «remote»: detour на [DNSPROXY_OUTBOUND],
        // потому что сайдкар слушает 127.0.0.1, а не за прокси.
        val viaDnsProxy = dnsProxyPort != null
        root.put("dns", JSONObject().apply {
            put("servers", JSONArray().apply {
                if (viaDnsProxy) {
                    put(JSONObject().put("type", "udp").put("tag", "dnsproxy")
                        .put("server", ru.gidravpn.hydra.data.model.AdGuardDnsFilter.DNSPROXY_HOST)
                        .put("server_port", dnsProxyPort).put("detour", DNSPROXY_OUTBOUND))
                }
                if (dns != null && !viaDnsProxy) {
                    put(JSONObject().apply {
                        put("type", dns.type); put("tag", "remote"); put("server", dns.host)
                        dns.port?.let { put("server_port", it) }
                        dns.path?.let { put("path", it) }
                        put("detour", "proxy")
                        // Хост DoH/DoT (например приватный dns.hydravpn.us) sing-box
                        // 1.12 без domain_resolver не принимает вовсе. Резолвим его
                        // через публичный DoH по IP и тоже через прокси — чтобы
                        // провайдер не видел даже имя своего DNS-сервера.
                        if (!dns.isIp) put("domain_resolver", "bootstrap")
                    })
                    if (!dns.isIp) {
                        put(JSONObject().put("type", "https").put("tag", "bootstrap")
                            .put("server", "1.1.1.1").put("detour", "proxy"))
                    }
                }
                put(JSONObject().put("type", "local").put("tag", "local"))
            })
            put("final", if (viaDnsProxy) "dnsproxy" else if (dns != null) "remote" else "local")
            put("strategy", "prefer_ipv4")
            // Блокировка рекламы (0.8.7): запросы к доменам из AdGuard DNS Filter отклоняются здесь,
            // при любом резолвере — в том числе при «Системном» (запросы всё равно перехватывает hijack-dns).
            if (adBlock != null) put("rules", JSONArray().put(
                JSONObject().put("rule_set", JSONArray().put(ru.gidravpn.hydra.data.model.AdGuardDnsFilter.TAG)).put("action", "reject")))
        })

        // inbound: tun (пакеты берёт наш VpnService через файловый дескриптор;
        // auto_route/strict_route выключены — маршрутизацией владеет VpnService.Builder)
        root.put("inbounds", JSONArray().apply {
            put(JSONObject().apply {
                put("type", "tun")
                put("tag", "tun-in")
                put("interface_name", "hydra-tun")
                put("mtu", mtu)
                // IPv6-адрес — только в режиме Ipv6Mode.ENABLE; тот же, что у VpnService.Builder.
                put("address", JSONArray().put("172.19.0.1/28").apply {
                    if (ipv6) put("${ru.gidravpn.hydra.data.model.Ipv6Mode.TUN_ADDRESS}/${ru.gidravpn.hydra.data.model.Ipv6Mode.TUN_PREFIX}")
                })
                put("auto_route", false)
                put("strict_route", false)
                put("stack", "gvisor")
            })
            // Хотспот-прокси (6f): SOCKS+HTTP на всех интерфейсах, только с логином/
            // паролем. Идёт через те же route.rules, что и tun: sniff, DNS, split, geo.
            if (hotspot != null && hotspot.isUsable) {
                put(JSONObject().apply {
                    put("type", "mixed")
                    put("tag", "hotspot-in")
                    put("listen", "0.0.0.0")
                    put("listen_port", hotspot.port)
                    put("users", JSONArray().put(
                        JSONObject().put("username", hotspot.username).put("password", hotspot.password)
                    ))
                })
            }
        })

        // outbounds: proxy + direct. Спецаутбаунды dns/block (устарели в 1.11,
        // удаляются в 1.13) заменены rule actions — см. sniff/hijack-dns ниже.
        root.put("outbounds", JSONArray().apply {
            put(outbound)
            // 0.8.6: outbound, без которого основной не работает (внутренний Shadowsocks у ShadowTLS)
            companions.forEach { put(it) }
            put(JSONObject().put("type", "direct").put("tag", "direct"))
            // Режим dnsproxy: отдельный direct для обёртки DNS. detour на «пустой» direct (без domain_resolver)
            // sing-box отклоняет: «detour to an empty direct outbound makes no sense» (проверка на эмуляторе).
            // Существующий «direct» не трогаем — конфиг режима rule_set остаётся прежним.
            if (dnsProxyPort != null) {
                put(JSONObject().put("type", "direct").put("tag", DNSPROXY_OUTBOUND).put("domain_resolver", "local"))
            }
        })

        // маршрутизация (+ пользовательские правила split tunneling по IP/доменам — Фаза 2)
        val netRules = splitTunnel.netRules.takeIf { splitTunnel.netActive }.orEmpty()
        val geo = geoRouting?.takeIf { it.active }
        // Теги в том же порядке, что и rule_set: geoip-<cc>, затем geosite-<cc>.
        val geoTags = geo?.countries.orEmpty().flatMap { c ->
            listOfNotNull("geoip-${c.code}" to c.geoipPath, c.geositePath?.let { "geosite-${c.code}" to it })
        }
        root.put("route", JSONObject().apply {
            if (geo != null || adBlock != null) {
                put("rule_set", JSONArray().apply {
                    geoTags.forEach { (tag, path) ->
                        put(JSONObject().put("type", "local").put("tag", tag)
                            .put("format", if (path.endsWith(".json")) "source" else "binary").put("path", path))
                    }
                    // Список блокировки — inline, без файла и без новых портов.
                    adBlock?.let { put(ru.gidravpn.hydra.data.model.AdGuardDnsFilter.ruleSet(it)) }
                })
            }
            put("rules", JSONArray().apply {
                // sniff обязан идти первым: без него у соединения нет ни протокола,
                // ни домена. Раньше его не было вовсе — `protocol: dns` не срабатывал
                // (DNS уходил в прокси сырым UDP мимо dns-серверов выше), а доменные
                // правила (netRules DOMAIN*, geosite-ru) не матчились никогда.
                put(JSONObject().put("action", "sniff"))
                put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
                if (netRules.isNotEmpty()) {
                    val ruleOutbound = if (splitTunnel.netMode == SplitTunnelMode.EXCLUDE) "direct" else "proxy"
                    netRules.groupBy({ it.type }, { it.value }).forEach { (type, values) ->
                        put(JSONObject().put(type.singBoxKey, JSONArray(values)).put("outbound", ruleOutbound))
                    }
                }
                // Блокировка рекламы: соединения с доменами из списка тоже отклоняются, не начавшись.
                adBlock?.let { put(JSONObject().put("rule_set", JSONArray().put(ru.gidravpn.hydra.data.model.AdGuardDnsFilter.TAG)).put("action", "reject")) }
                put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
                // Любой из rule_set выбранных стран (OR внутри одного правила —
                // стандартная семантика sing-box для массива в одном поле): DIRECT
                // ведёт их мимо VPN, VIA_PROXY — наоборот, единственное, что идёт в прокси.
                if (geo != null) {
                    val geoOutbound = if (geo.mode == GeoRoutingMode.DIRECT) "direct" else "proxy"
                    put(JSONObject()
                        .put("rule_set", JSONArray(geoTags.map { it.first }))
                        .put("outbound", geoOutbound))
                }
            })
            // Явный whitelist по IP/доменам (INCLUDE) — сильнее geo-режима: то, что
            // не попало под явные правила, идёт мимо VPN независимо от geoRouting.
            val netIncludeActive = netRules.isNotEmpty() && splitTunnel.netMode == SplitTunnelMode.INCLUDE
            put("final", when {
                netIncludeActive -> "direct"
                geo?.mode == GeoRoutingMode.VIA_PROXY -> "direct"
                else -> "proxy"
            })
            put("auto_detect_interface", true)
            // Домен самого прокси-сервера резолвим платформенным резолвером, мимо
            // туннеля и мимо dns.final ("remote" идёт через этот же прокси —
            // резолвить его адрес через него самого = замкнутый круг). Без этого
            // поля sing-box 1.12 предупреждает, а в 1.14 откажется стартовать.
            put("default_domain_resolver", "local")
        })

        wireGuardToEndpoints(root)
        return root
    }

    /**
     * 0.8.2-b: WireGuard — эндпоинтом sing-box 1.11+ (как на ПК, DesktopConfig.convertWireGuard), а не устаревшим outbound
     * `wireguard`. Со старым outbound WG на Android подключался, но качал ~5 КБ/с (эмулятор, WG от x-ui и 3x-ui: 0,3 МБ за
     * минуту против 10 МБ у того же сервера через amneziawg-go). Тег сохраняется — правила, группы и цепочки ссылаются на него.
     */
    internal fun wireGuardToEndpoints(root: JSONObject) {
        val outbounds = root.optJSONArray("outbounds") ?: return
        val endpoints = root.optJSONArray("endpoints") ?: JSONArray()
        var i = 0
        while (i < outbounds.length()) {
            val wg = outbounds.getJSONObject(i)
            // типы форка (warp, tunnel_client) — endpoint как есть
            if (wg.optString("type") in HiddifyLinks.ENDPOINT_TYPES && wg.optString("type") != "wireguard") {
                endpoints.put(wg); outbounds.remove(i); continue
            }
            if (wg.optString("type") != "wireguard") { i++; continue }
            outbounds.remove(i)
            val peer = JSONObject()
                .put("address", wg.getString("server"))
                .put("port", wg.getInt("server_port"))
                .put("public_key", wg.optString("peer_public_key"))
                .put("allowed_ips", JSONArray().put("0.0.0.0/0").put("::/0"))
            wg.optString("pre_shared_key").takeIf { it.isNotEmpty() }?.let { peer.put("pre_shared_key", it) }
            wg.optInt("keepalive", 0).takeIf { it > 0 }?.let { peer.put("persistent_keepalive_interval", it) }
            val endpoint = JSONObject()
                .put("type", "wireguard").put("tag", wg.optString("tag", "proxy"))
                .put("address", JSONArray(wgAddresses(wg.optJSONArray("local_address"))))
                .put("private_key", wg.optString("private_key"))
                .put("peers", JSONArray().put(peer))
            if (wg.has("mtu")) endpoint.put("mtu", wg.getInt("mtu"))
            endpoints.put(endpoint)
        }
        if (endpoints.length() > 0) root.put("endpoints", endpoints)
    }

    /** sing-box требует префикс: "10.0.0.2" → "10.0.0.2/32", IPv6 → /128. */
    private fun wgAddresses(raw: JSONArray?): List<String> {
        val list = raw?.let { a -> (0 until a.length()).map { a.optString(it).trim() } }.orEmpty()
            .filter { it.isNotEmpty() }
            .map { if ('/' in it) it else if (':' in it) "$it/128" else "$it/32" }
        return list.ifEmpty { listOf("172.19.0.2/32") }
    }

    /**
     * Выход для правил «через другой сервер» и цепочек (0.7.12): outbound sing-box с тегом [tag].
     * null — у профиля не sing-box-протокол (AWG, SSTP, OpenFlux… идут своими движками и узлом быть не могут).
     */
    fun nodeOutbound(p: ServerProfile, tag: String): JSONObject? =
        // Эндпоинты и ShadowTLS (ему нужен второй outbound — см. companions) узлами цепочки быть не могут
        if (p.protocol in setOf(Protocol.SHADOWTLS, Protocol.WARP, Protocol.TUNNEL)) null
        else if (p.protocol?.engine == ru.gidravpn.hydra.data.model.Engine.SINGBOX) outboundFor(p).put("tag", tag) else null

    private fun outboundFor(p: ServerProfile, tlsFragment: TlsFragmentMode = TlsFragmentMode.OFF): JSONObject {
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        // 0.8.6: протоколы только форка hiddify-sing-box — HiddifyLinks (null = обязательных данных нет)
        if (p.protocol in HiddifyLinks.FORK_ONLY) {
            // Обязательных данных нет — отказ. Подставлять сюда `direct` нельзя: с `final: proxy` весь
            // трафик ушёл бы мимо туннеля при статусе «Подключено» (0.8.7, аудит).
            val o = HiddifyLinks.outbound(p)
                ?: throw IllegalStateException(t("sa666d8b58e", "В профиле не хватает данных протокола {0} — подключение отменено", p.protocol?.id))
            o.put("tag", "proxy")
            if (p.protocol in DIAL_EXTRAS) HiddifyLinks.applyDialExtras(o, extra)
            return o
        }
        val o = JSONObject().put("tag", "proxy").put("server", p.address).put("server_port", p.port)

        when (p.protocol) {
            Protocol.VLESS -> {
                o.put("type", "vless").put("uuid", p.uuidOrPassword)
                if (p.flow.isNotEmpty()) o.put("flow", p.flow)
                // 0.8.6 (форк): VLESS Encryption `mlkem768x25519plus.…`; `none` = обычный VLESS
                extra.optString("encryption").takeIf { it.isNotBlank() && it != "none" }?.let { o.put("encryption", it) }
                if (p.security != "none") o.put("tls", tlsBlock(p, extra, tlsFragment))
                transportBlock(p, extra)?.let { o.put("transport", it) }
            }
            Protocol.VMESS -> {
                o.put("type", "vmess").put("uuid", p.uuidOrPassword)
                    .put("security", "auto").put("alter_id", extra.optInt("aid", 0))
                if (p.security == "tls") o.put("tls", tlsBlock(p, extra, tlsFragment))
                transportBlock(p, extra)?.let { o.put("transport", it) }
            }
            Protocol.TROJAN -> {
                o.put("type", "trojan").put("password", p.uuidOrPassword)
                o.put("tls", tlsBlock(p, extra, tlsFragment))
                transportBlock(p, extra)?.let { o.put("transport", it) }
            }
            Protocol.SHADOWSOCKS -> {
                o.put("type", "shadowsocks")
                    .put("method", extra.optString("method", "aes-256-gcm"))
                    .put("password", p.uuidOrPassword)
            }
            Protocol.HYSTERIA2 -> {
                o.put("type", "hysteria2").put("password", p.uuidOrPassword)
                o.put("tls", tlsBlock(p, extra, quic = true))
                if (extra.has("obfs")) o.put("obfs", JSONObject()
                    .put("type", "salamander").put("password", extra.optString("obfs_password")))
            }
            Protocol.WIREGUARD -> {
                // Обычный WireGuard через sing-box (для AmneziaWG — отдельный движок amneziawg-go)
                o.put("type", "wireguard")
                    .put("private_key", p.uuidOrPassword)
                    .put("peer_public_key", extra.optString("public_key"))
                    .put("local_address", JSONArray(
                        extra.optString("local_address").ifBlank { "172.19.0.2/32" }
                            .split(",").map { it.trim() }
                    ))
                if (extra.has("preshared_key")) o.put("pre_shared_key", extra.optString("preshared_key"))
                if (extra.has("mtu")) o.put("mtu", extra.optInt("mtu", 1408))
                extra.optString("keepalive").toIntOrNull()?.takeIf { it > 0 }?.let { o.put("keepalive", it) }   // → эндпоинт (wireGuardToEndpoints)
            }
            Protocol.TUIC -> {
                o.put("type", "tuic").put("uuid", p.uuidOrPassword)
                    .put("password", extra.optString("password"))
                    .put("congestion_control", extra.optString("congestion_control", "bbr"))
                o.put("tls", tlsBlock(p, extra, quic = true))
            }
            // 0.8.6: протоколы из самого sing-box 1.14.7
            Protocol.ANYTLS -> {
                o.put("type", "anytls").put("password", p.uuidOrPassword)
                o.put("tls", tlsBlock(p, extra, tlsFragment))
            }
            Protocol.SNELL -> {
                o.put("type", "snell")
                    .put("psk", p.uuidOrPassword)
                    .put("version", extra.optInt("version", 4))
                if (extra.optString("userkey").isNotEmpty()) o.put("userkey", extra.optString("userkey"))
            }
            Protocol.SSH -> {
                o.put("type", "ssh").put("user", extra.optString("username"))
                val privateKey = extra.optString("private_key")
                if (privateKey.isNotEmpty()) {
                    o.put("private_key", privateKey)
                    if (extra.optString("private_key_passphrase").isNotEmpty())
                        o.put("private_key_passphrase", extra.optString("private_key_passphrase"))
                } else {
                    o.put("password", p.uuidOrPassword)
                }
                if (extra.optString("host_key").isNotEmpty()) o.put("host_key", JSONArray(listOf(extra.optString("host_key"))))
            }
            // SSTP/L2TP/PPTP/AWG обрабатываются отдельными движками, не sing-box; сюда им хода нет —
            // и `direct` под видом `proxy` им подставлять нельзя (трафик ушёл бы мимо туннеля)
            else -> throw IllegalStateException(t("sc63788a9ed", "Протокол {0} не собирается для sing-box — подключение отменено", p.protocol?.id))
        }
        if (p.protocol in DIAL_EXTRAS) HiddifyLinks.applyDialExtras(o, extra)   // мультиплексирование, finalmask
        return o
    }

    /** Протоколы, которым в outbound добавляются мультиплексирование и finalmask (ссылка VLESS/Trojan/VMess). */
    private val DIAL_EXTRAS = setOf(Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN)

    private fun tlsBlock(
        p: ServerProfile,
        extra: JSONObject,
        fragment: TlsFragmentMode = TlsFragmentMode.OFF,
        quic: Boolean = false,
    ): JSONObject {
        val tls = JSONObject().put("enabled", true)
            .put("server_name", p.sni.ifBlank { p.address })
        if (p.alpn.isNotBlank()) tls.put("alpn", JSONArray(p.alpn.split(",").map { it.trim() }))
        // uTLS отпечаток — только для TCP: у QUIC-протоколов (Hysteria2, TUIC) sing-box его не поддерживает.
        if (!quic) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", p.fingerprint.ifBlank { "chrome" }))
        // Ссылка с insecure=1 / allowInsecure=1 (самоподписанный сертификат сервера) — раньше флаг терялся.
        if (extra.optBoolean("insecure", false)) tls.put("insecure", true)
        // REALITY
        if (p.security == "reality" && extra.has("reality_pbk")) {
            tls.put("reality", JSONObject()
                .put("enabled", true)
                .put("public_key", extra.optString("reality_pbk"))
                .put("short_id", extra.optString("reality_sid")))
        }
        // ECH (0.8.6): после REALITY — вместе с ней блок не пишется (ядро отвергает)
        HiddifyLinks.applyEch(tls, extra)
        when (fragment) {
            TlsFragmentMode.OFF -> Unit
            TlsFragmentMode.RECORD -> tls.put("record_fragment", true)
            TlsFragmentMode.TCP -> tls.put("fragment", true)
            else -> Unit
        }
        return tls
    }

    private fun transportBlock(p: ServerProfile, extra: JSONObject = JSONObject()): JSONObject? =
        // 0.8.6 (форк): xHTTP, mKCP, XDRIVE
        HiddifyLinks.transportBlock(p, extra) ?: when (p.transport) {
        // Host (параметр ссылки host=) — за CDN он отличается от SNI; без заголовка соединение уходит не на тот сайт.
        "ws" -> JSONObject().put("type", "ws")
            .put("path", p.transportPath.ifBlank { "/" })
            .apply { extra.optString("ws_host").takeIf { it.isNotBlank() }?.let { put("headers", JSONObject().put("Host", it)) } }
        "httpupgrade" -> JSONObject().put("type", "httpupgrade")
            .put("path", p.transportPath.ifBlank { "/" })
            .apply { extra.optString("ws_host").takeIf { it.isNotBlank() }?.let { put("host", it) } }
        "grpc" -> JSONObject().put("type", "grpc")
            .put("service_name", p.transportPath)
        "http" -> JSONObject().put("type", "http").put("path", p.transportPath.ifBlank { "/" })
        else -> null   // tcp — транспорт не указывается
    }
}
