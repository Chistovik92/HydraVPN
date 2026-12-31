import Foundation

/// Движок, который обслуживает протокол на iOS. В отличие от Android, всё, что работает,
/// идёт через одно ядро sing-box в Network Extension: второй Go-рантайм (Xray, amneziawg-go)
/// в том же процессе не уживается, а подпроцессы iOS запрещает. Поэтому olcRTC и OpenFlux (0.7.10)
/// собраны вместе с libbox одной gomobile-библиотекой и работают в том же расширении.
public enum Engine: String, Codable, Sendable {
    case singBox
    /// AmneziaWG — отдельное расширение на amneziawg-go (второй Go-рантайм с Libbox не уживается).
    case amneziaWG
    /// olcRTC и OpenFlux (0.7.10): клиент внутри расширения sing-box открывает SOCKS5 на 127.0.0.1,
    /// sing-box — мост (tun → socks), как на Android и ПК.
    case socksBridge
    /// Есть на Android, на iOS пока нет — показываем честно, с причиной.
    case notYetOnIOS
    /// Обход DPI (0.7.13): ByeDPI внутри расширения, sing-box — мост tun → socks к нему.
    case byeDpi
    /// Невозможно на iOS в принципе (подпроцессы, GRE и т. п.).
    case unavailable
}

/// Семейства протоколов — те же id, что на Android (`Protocol.id`): ссылки, подписки и
/// резервные копии совместимы между платформами.
public enum ServerProtocol: String, Codable, CaseIterable, Sendable {
    case sstp, l2tp, pptp, vless, vmess, trojan
    case shadowsocks = "ss"
    case hysteria2, tuic, wireguard
    case amneziaWG = "awg"
    case wdtt, olcrtc, openflux, trusttunnel
    case byedpi
    /// 0.8.7: туннель поверх DNS на QUIC; на iOS клиент — статическая библиотека в расширении (SlipstreamRuntime).
    case slipstream
    // 0.8.6: протоколы из самого sing-box 1.14.7
    case anytls, ssh, snell
    // 0.8.6: только форк hiddify-sing-box (см. HiddifyLinks / HydraNodeLink)
    case mieru, shadowtls, soar, sudoku, bond, gooserelay, psiphon, dnstt, masterdns, masque, warp, call, tunnel
    case naive

    public var displayName: String {
        switch self {
        case .sstp: "SSTP (TLS/PPP)"
        case .l2tp: "L2TP (PPP/UDP)"
        case .pptp: "PPTP (N/A)"
        case .vless: "VLESS"
        case .vmess: "VMess"
        case .trojan: "Trojan"
        case .shadowsocks: "Shadowsocks"
        case .hysteria2: "Hysteria2"
        case .tuic: "TUIC v5"
        case .wireguard: "WireGuard"
        case .amneziaWG: "AmneziaWG"
        case .wdtt: "WDTT"
        case .olcrtc: "olcRTC"
        case .openflux: "OpenFlux"
        case .trusttunnel: "TrustTunnel"
        case .byedpi: LL("hk_proto_bydpi", fallback: "Обход DPI (ByeDPI)")
        case .slipstream: "Slipstream (DNS/QUIC)"
        case .anytls: "AnyTLS"
        case .ssh: "SSH"
        case .snell: "Snell"
        case .mieru: "Mieru"
        case .shadowtls: "ShadowTLS"
        case .soar: "SOAR (DNS)"
        case .sudoku: "Sudoku"
        case .bond: LL("hk_proto_bond", fallback: "Bond (несколько серверов)")
        case .gooserelay: "GooseRelay"
        case .psiphon: "Psiphon"
        case .dnstt: "DNSTT (DNS)"
        case .masterdns: "MasterDNS (DNS)"
        case .masque: "WARP over MASQUE"
        case .warp: "Cloudflare WARP"
        case .call: "Call tunnel"
        case .tunnel: LL("hk_proto_tunnel", fallback: "Tunnel (обратный)")
        case .naive: "Naive"
        }
    }

    public var shortCode: String {
        switch self {
        case .vless: "VL"
        case .vmess: "VM"
        case .trojan: "TR"
        case .shadowsocks: "SS"
        case .hysteria2: "HY2"
        case .tuic: "TUIC"
        case .wireguard: "WG"
        case .amneziaWG: "AWG"
        case .mieru: "MIE"
        case .shadowtls: "STL"
        case .soar: "SOA"
        case .sudoku: "SUD"
        case .bond: "BND"
        case .gooserelay: "GSR"
        case .psiphon: "PSI"
        case .dnstt: "DNT"
        case .masterdns: "MDN"
        case .masque: "MSQ"
        case .warp: "WARP"
        case .call: "CALL"
        case .tunnel: "TUN"
        case .naive: "NAI"
        case .openflux: "OFX"
        case .trusttunnel: "TT"
        case .byedpi: "DPI"
        case .slipstream: "SLP"
        default: String(rawValue.prefix(3)).uppercased()
        }
    }

    /// Протокол можно поднять на iOS (sing-box, AmneziaWG или клиент-мост внутри расширения).
    public var supportedOnIOS: Bool { engine == .singBox || engine == .amneziaWG || engine == .socksBridge || engine == .byeDpi }

    public var engine: Engine {
        switch self {
        case .vless, .vmess, .trojan, .shadowsocks, .hysteria2, .tuic, .wireguard, .anytls, .ssh, .snell,
             .mieru, .shadowtls, .soar, .sudoku, .bond, .gooserelay, .psiphon, .dnstt, .masterdns, .masque, .warp,
             .call, .tunnel, .naive: .singBox
        case .amneziaWG: .amneziaWG
        // SSTP/L2TP: PPP-стек перенесён (HydraKit/PPP), транспорт MS-SSTP ждёт исправления и проверки на
        // живом сервере — Android-реализация расходится со спецификацией (см. docs/ROADMAP.md, 0.6.25).
        case .sstp, .l2tp: .notYetOnIOS
        case .olcrtc, .openflux, .trusttunnel: .socksBridge
        case .byedpi: .byeDpi
        // 0.8.6: клиент WDTT внутри расширения (пакет hydrawdtt), sing-box — мост tun → socks.
        case .wdtt: .socksBridge
        // 0.8.7: Slipstream — клиент внутри расширения, sing-box ходит к его слушателю мостом. Библиотеки в этой
        // сборке нет (её собирает scripts/build-slipstream-mobile.sh ios) — протокол скрыт, а не «ломает» подключение.
        case .slipstream: SlipstreamRuntime.available ? .socksBridge : .notYetOnIOS
        case .pptp: .unavailable
        }
    }
}

/// Профиль сервера — поле в поле как `ServerProfile` на Android (Room-сущность), чтобы
/// резервная копия переносилась между платформами без преобразований.
public struct ServerProfile: Codable, Identifiable, Hashable, Sendable {
    public var id: Int64
    public var name: String
    public var protocolId: String
    public var address: String
    public var port: Int
    public var uuidOrPassword: String
    public var flow: String
    public var sni: String
    public var transport: String
    public var transportPath: String
    public var security: String
    public var alpn: String
    public var fingerprint: String
    /// JSON-объект с полями протокола (Reality pbk/sid, obfs, WireGuard и т. п.).
    public var extra: String
    public var subscriptionId: Int64?
    public var pingMs: Int
    public var flag: String
    /// Порядок в подписке (Android: `ORDER BY sortIndex`). Optional — старые state.json без поля читаются; в копии — 0.
    public var sortIndex: Int?

    public init(
        id: Int64 = 0, name: String, protocolId: String, address: String, port: Int,
        uuidOrPassword: String = "", flow: String = "", sni: String = "", transport: String = "tcp",
        transportPath: String = "", security: String = "none", alpn: String = "", fingerprint: String = "chrome",
        extra: String = "{}", subscriptionId: Int64? = nil, pingMs: Int = -1, flag: String = "🌐",
        sortIndex: Int? = nil
    ) {
        self.id = id; self.name = name; self.protocolId = protocolId; self.address = address; self.port = port
        self.uuidOrPassword = uuidOrPassword; self.flow = flow; self.sni = sni; self.transport = transport
        self.transportPath = transportPath; self.security = security; self.alpn = alpn
        self.fingerprint = fingerprint; self.extra = extra; self.subscriptionId = subscriptionId
        self.pingMs = pingMs; self.flag = flag; self.sortIndex = sortIndex
    }

    public var serverProtocol: ServerProtocol? { ServerProtocol(rawValue: protocolId) }

    /// Поля `extra` как словарь (пустой, если JSON битый).
    public var extraObject: [String: Any] {
        guard let data = extra.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return obj
    }
}

/// Подписка — как `Subscription` на Android.
public struct Subscription: Codable, Identifiable, Hashable, Sendable {
    public var id: Int64
    public var name: String
    public var url: String
    public var userAgent: String
    public var lastUpdated: Int64
    public var autoUpdateHours: Int
    public var serverTitle: String
    public var uploadBytes: Int64
    public var downloadBytes: Int64
    public var totalBytes: Int64
    public var expireAt: Int64
    public var supportUrl: String
    public var autoUpdate: Bool
    public var collapsed: Bool
    public var lastError: String
    /// Идентификатор панели в боте «Радар» (0.7.0). Optional — старые state.json без этого поля читаются как раньше.
    public var botPanel: String?

    public init(
        id: Int64 = 0, name: String, url: String, userAgent: String = "", lastUpdated: Int64 = 0,
        autoUpdateHours: Int = 12, serverTitle: String = "", uploadBytes: Int64 = 0, downloadBytes: Int64 = 0,
        totalBytes: Int64 = 0, expireAt: Int64 = 0, supportUrl: String = "", autoUpdate: Bool = true,
        collapsed: Bool = false, lastError: String = "", botPanel: String? = nil
    ) {
        self.id = id; self.name = name; self.url = url; self.userAgent = userAgent
        self.lastUpdated = lastUpdated; self.autoUpdateHours = autoUpdateHours; self.serverTitle = serverTitle
        self.uploadBytes = uploadBytes; self.downloadBytes = downloadBytes; self.totalBytes = totalBytes
        self.expireAt = expireAt; self.supportUrl = supportUrl; self.autoUpdate = autoUpdate
        self.collapsed = collapsed; self.lastError = lastError; self.botPanel = botPanel
    }

    public var displayName: String { serverTitle.isEmpty ? name : serverTitle }
    public var usedBytes: Int64 { uploadBytes + downloadBytes }
}

// MARK: - Настройки маршрутизации (как на Android, те же имена значений)

public enum SplitMode: String, Codable, CaseIterable, Sendable { case off = "OFF", include = "INCLUDE", exclude = "EXCLUDE" }

public enum NetRuleType: String, Codable, CaseIterable, Sendable {
    case ipCidr = "IP_CIDR", domain = "DOMAIN", domainSuffix = "DOMAIN_SUFFIX", domainKeyword = "DOMAIN_KEYWORD"
    public var singBoxKey: String {
        switch self {
        case .ipCidr: "ip_cidr"
        case .domain: "domain"
        case .domainSuffix: "domain_suffix"
        case .domainKeyword: "domain_keyword"
        }
    }
}

public struct NetworkRule: Codable, Hashable, Sendable {
    public var type: NetRuleType
    public var value: String
    public init(type: NetRuleType, value: String) { self.type = type; self.value = value }
}

public enum GeoRoutingMode: String, Codable, CaseIterable, Sendable { case off = "OFF", direct = "DIRECT", viaProxy = "VIA_PROXY" }
public enum TlsFragmentMode: String, Codable, CaseIterable, Sendable { case off = "OFF", record = "RECORD", tcp = "TCP" }
public enum Ipv6Mode: String, Codable, CaseIterable, Sendable { case block = "BLOCK", enable = "ENABLE" }

public enum MtuPreset: String, Codable, CaseIterable, Sendable {
    case auto = "AUTO", mtu1500 = "MTU_1500", mtu1400 = "MTU_1400", mtu1280 = "MTU_1280"
    public var value: Int {
        switch self {
        case .auto: 9000
        case .mtu1500: 1500
        case .mtu1400: 1400
        case .mtu1280: 1280
        }
    }
}

public enum DnsProvider: String, Codable, CaseIterable, Sendable {
    case cloudflare = "CLOUDFLARE", google = "GOOGLE", quad9 = "QUAD9", adguard = "ADGUARD"
    /// AdGuard DNS «Family» / «Non-filtering» (0.8.7). Идентификатор `ADGUARD` не менялся: это тот же пресет Default.
    case adguardFamily = "ADGUARD_FAMILY", adguardUnfiltered = "ADGUARD_UNFILTERED"
    case hydra = "HYDRA", system = "SYSTEM", custom = "CUSTOM"
    /// Справочный адрес обычного DNS (только для подписи); запросы идут по [endpoint].
    public var address: String? {
        switch self {
        case .cloudflare: "1.1.1.1"
        case .google: "8.8.8.8"
        case .quad9: "9.9.9.9"
        case .adguard: "94.140.14.14"
        case .adguardFamily: "94.140.14.15"
        case .adguardUnfiltered: "94.140.14.140"
        case .hydra, .system, .custom: nil
        }
    }
    /// DoH-адрес пресета по имени (adguard-dns.io/en/public-dns.html, проверено 29.12.2026).
    public var endpoint: String? {
        switch self {
        case .adguard: "https://dns.adguard-dns.com/dns-query"
        case .adguardFamily: "https://family.adguard-dns.com/dns-query"
        case .adguardUnfiltered: "https://unfiltered.adguard-dns.com/dns-query"
        default: nil
        }
    }
    /// Честная подпись пресетов AdGuard (0.8.7): запросы уходят стороннему сервису.
    public var adguardHintKey: String? {
        switch self {
        case .adguard: "dns_adguard_hint"
        case .adguardFamily: "dns_adguard_family_hint"
        case .adguardUnfiltered: "dns_adguard_unfiltered_hint"
        default: nil
        }
    }

    public var label: String {
        switch self {
        case .cloudflare: "Cloudflare"
        case .google: "Google"
        case .quad9: "Quad9"
        case .adguard: "AdGuard"
        case .adguardFamily: "AdGuard Family"
        case .adguardUnfiltered: "AdGuard Non-filtering"
        case .hydra: "Hydra VPN"
        case .system: "System"
        case .custom: "Custom"
        }
    }
}

/// Всё, что влияет на маршрутизацию, — одна структура. Её же сохраняют профили маршрутизации.
public struct RoutingSettings: Codable, Hashable, Sendable {
    public var dnsProvider: DnsProvider = .cloudflare
    public var dnsCustomAddress: String = ""
    /// Приватный DoH Hydra VPN (с токеном в пути): пишется приложением при входе через бота, читается туннелем.
    /// Optional — см. botPanel. Не входит в резервную копию.
    public var hydraDnsUrl: String?
    public var geoMode: GeoRoutingMode = .off
    public var geoCountries: [String] = ["ru"]
    public var mtu: MtuPreset = .auto
    public var tlsFragment: TlsFragmentMode = .off
    public var ipv6: Ipv6Mode = .block
    /// Блокировка рекламы и трекеров (0.8.7): правила AdGuard DNS Filter в конфиге туннеля. Optional — старое состояние читается.
    public var dnsAdblock: Bool?
    public var adblock: Bool { dnsAdblock ?? false }
    public var netMode: SplitMode = .off
    public var netRules: [NetworkRule] = []
    /// Правила «что → через какой выход», группы и обход DPI (0.7.13). Optional: состояние, сохранённое старой версией, читается.
    public var routes: RouteConfig?
    /// Источники и расписание geo-баз (0.7.13). Optional по той же причине.
    public var geo: GeoSettings?
    public init() {}

    public var routeConfig: RouteConfig { routes ?? RouteConfig() }
    public var geoSettings: GeoSettings { geo ?? GeoSettings() }
    public var netActive: Bool { netMode != .off && !netRules.isEmpty }

    /// Действующий DNS: nil — системный резолвер. Невалидный свой адрес → Cloudflare.
    public func resolvedDns() -> DnsEndpoint? {
        switch dnsProvider {
        case .system: return nil
        case .custom: return DnsEndpoint.parse(dnsCustomAddress) ?? .doh("1.1.1.1")
        case .hydra: return hydraDnsUrl.flatMap { DnsEndpoint.parse($0) } ?? .doh("1.1.1.1")
        default:
            if let e = dnsProvider.endpoint, let parsed = DnsEndpoint.parse(e) { return parsed }
            return .doh(dnsProvider.address ?? "1.1.1.1")
        }
    }
}

/// Настройки безопасности и поведения — аналог vpn_settings на Android.
public struct AppSettings: Codable, Hashable, Sendable {
    /// Kill Switch на iOS — `includeAllNetworks` в конфигурации туннеля.
    public var killSwitch: Bool = false
    /// Автоподключение/переподключение — правила On-Demand системы.
    public var onDemand: Bool = false
    public var appLock: Bool = false
    public var hideSecrets: Bool = true
    public var lastServerId: Int64?
    public var theme: String = "AMBIENT"
    /// Иконка приложения (0.7.9, как на Android): FOLLOW_THEME/AMBIENT/STEALTH/OCEAN/AMBER. Optional — старое
    /// сохранённое состояние без этого ключа должно читаться (синтезированный Codable не знает значений по умолчанию).
    public var appIcon: String?
    public var hotspotEnabled: Bool = false
    public var hotspotPort: Int = 10808
    public var hotspotUser: String = "hydra"
    public var hotspotPassword: String = ""
    /// 0.8.7: «Hail Hydra» — багровый режим ZOLA-OS. Optional: старое сохранённое состояние без ключа должно читаться.
    public var hailHydra: HailHydra.Persistent?
    public init() {}
}

/// Состояние, которое хранится в App Group и читается приложением, туннелем и виджетом.
public struct HydraState: Codable, Sendable {
    public var servers: [ServerProfile] = []
    public var subscriptions: [Subscription] = []
    public var routing = RoutingSettings()
    public var app = AppSettings()
    public var routingProfiles: [RoutingProfile] = []
    /// Аккаунт бота «Радар» (токен — в Keychain, не здесь). nil — не подключено. Optional по той же причине, что botPanel.
    public var bot: BotAccountInfo?
    public init() {}

    public var selectedServer: ServerProfile? {
        servers.first { $0.id == app.lastServerId } ?? servers.first
    }

    public mutating func nextServerId() -> Int64 { (servers.map(\.id).max() ?? 0) + 1 }
    public mutating func nextSubscriptionId() -> Int64 { (subscriptions.map(\.id).max() ?? 0) + 1 }
}

public struct RoutingProfile: Codable, Hashable, Identifiable, Sendable {
    public var name: String
    public var routing: RoutingSettings
    public var id: String { name }
    public init(name: String, routing: RoutingSettings) { self.name = name; self.routing = routing }
}
