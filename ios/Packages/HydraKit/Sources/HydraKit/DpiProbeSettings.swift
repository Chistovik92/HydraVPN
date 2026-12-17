import Foundation

/// Свой список доменов для проверки (как «Добавить список» в ByeByeDPI).
public struct CustomSiteList: Codable, Hashable, Sendable {
    public var name: String
    public var domains: [String]
    public init(name: String, domains: [String]) { self.name = name; self.domains = domains }
}

/// Настройки подбора стратегии — порт `DpiProbeSettings` с Android (0.7.15), на iOS с 0.7.20. Те же, что в ByeByeDPI:
///  - `delaySec` — пауза между проверками стратегий; `requests` — сколько раз спрашивать домен (сайт открыт, если ответило большинство);
///  - `parallel` — сколько запросов одновременно; `timeoutSec` — сколько ждать ответа домена;
///  - `groups` — какие встроенные списки проверять (ключи `DpiStrategies.sites`), `custom` — свои списки;
///  - `customStrategiesOn` + `customStrategies` — проверять не встроенные 60 стратегий, а свой список (по одной в строке);
///  - `scan` — уровень скана: быстро / стандартно / принудительно (`DpiScanLevel`, blockcheck2 `SCANLEVEL`; 0.8.6);
///  - `protocol` — протокол обращений к сайтам: авто, TLS 1.2, TLS 1.3 или HTTP/3 (`DpiProbeProtocol`; 0.8.6);
///  - `cleanHost` — «чистый» домен или адрес для проверки подмены IP (blockcheck2 `UNBLOCKED_DOM`; 0.8.6).
public struct DpiProbeSettings: Codable, Hashable, Sendable {
    public var delaySec: Int
    public var requests: Int
    public var parallel: Int
    public var timeoutSec: Int
    public var groups: Set<String>
    public var custom: [CustomSiteList]
    public var customStrategiesOn: Bool
    public var customStrategies: String
    public var scan: DpiScanLevel
    public var `protocol`: DpiProbeProtocol
    public var cleanHost: String

    public init(delaySec: Int = 1, requests: Int = 1, parallel: Int = 16, timeoutSec: Int = 4,
                groups: Set<String> = ["youtube", "discord", "telegram"], custom: [CustomSiteList] = [],
                customStrategiesOn: Bool = false, customStrategies: String = "",
                scan: DpiScanLevel = .quick, `protocol` proto: DpiProbeProtocol = .auto, cleanHost: String = DpiProbe.cleanHost) {
        self.delaySec = delaySec; self.requests = requests; self.parallel = parallel; self.timeoutSec = timeoutSec
        self.groups = groups; self.custom = custom
        self.customStrategiesOn = customStrategiesOn; self.customStrategies = customStrategies
        self.scan = scan; self.`protocol` = proto; self.cleanHost = cleanHost
    }

    // Состояние до 0.8.6 не содержит `scan`, `protocol` и `clean_host` — читаем их с умолчаниями.
    private enum CodingKeys: String, CodingKey {
        case delaySec = "delay", requests, parallel, timeoutSec = "timeout", groups, custom
        case customStrategiesOn = "custom_strategies_on", customStrategies = "custom_strategies"
        case scan, proto = "protocol", cleanHost = "clean_host"
    }

    /// Собственный формат состояния (App Group, резервная копия iOS). Разбор идёт через тот же словарь, что и в формате Android.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let delay = try c.decodeIfPresent(Int.self, forKey: .delaySec)
        let req = try c.decodeIfPresent(Int.self, forKey: .requests)
        let par = try c.decodeIfPresent(Int.self, forKey: .parallel)
        let tmo = try c.decodeIfPresent(Int.self, forKey: .timeoutSec)
        let grp = try c.decodeIfPresent([String].self, forKey: .groups)
        let cst = try c.decodeIfPresent([CustomSiteList].self, forKey: .custom)
        let own = try c.decodeIfPresent(Bool.self, forKey: .customStrategiesOn)
        let ownLines = try c.decodeIfPresent(String.self, forKey: .customStrategies)
        let scanId = try c.decodeIfPresent(String.self, forKey: .scan)
        let protoId = try c.decodeIfPresent(String.self, forKey: .proto)
        let clean = try c.decodeIfPresent(String.self, forKey: .cleanHost)
        // Только реально присутствующие ключи; отсутствующие в `init(androidObject:)` берут умолчания.
        var o: [String: Any] = [:]
        if let delay { o["delay"] = delay }
        if let req { o["requests"] = req }
        if let par { o["parallel"] = par }
        if let tmo { o["timeout"] = tmo }
        if let grp { o["groups"] = grp }
        if let cst { o["custom"] = cst.map { ["name": $0.name, "domains": $0.domains] as [String: Any] } }
        if let own { o["custom_strategies_on"] = own }
        if let ownLines { o["custom_strategies"] = ownLines }
        if let scanId { o["scan"] = scanId }
        if let protoId { o["protocol"] = protoId }
        if let clean { o["clean_host"] = clean }
        self.init(androidObject: o)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(delaySec, forKey: .delaySec); try c.encode(requests, forKey: .requests)
        try c.encode(parallel, forKey: .parallel); try c.encode(timeoutSec, forKey: .timeoutSec)
        try c.encode(groups.sorted(), forKey: .groups); try c.encode(custom, forKey: .custom)
        try c.encode(customStrategiesOn, forKey: .customStrategiesOn); try c.encode(customStrategies, forKey: .customStrategies)
        try c.encode(scan, forKey: .scan); try c.encode(`protocol`, forKey: .proto); try c.encode(cleanHost, forKey: .cleanHost)
    }

    /// Выбранные списки: название → домены (порядок как в `DpiStrategies.groupOrder`, потом свои).
    public func selectedSites() -> [(name: String, sites: [String])] {
        var out: [(name: String, sites: [String])] = []
        for g in DpiStrategies.groupOrder where groups.contains(g) {
            if let s = DpiStrategies.sites[g] { out.append((name: g, sites: s)) }
        }
        for c in custom where groups.contains(c.name) && !c.domains.isEmpty { out.append((name: c.name, sites: c.domains)) }
        return out
    }

    /// Свои стратегии: непустые строки без комментариев и повторов.
    public func strategyLines() -> [String] {
        var seen = Set<String>()
        return customStrategies.split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && !$0.hasPrefix("#") }
            .filter { seen.insert($0).inserted }
    }

    // MARK: JSON в формате Android (`DpiProbeSettings.toJson`) — резервная копия переносится между платформами.

    public func androidObject() -> [String: Any] {
        [
            "delay": delaySec, "requests": requests, "parallel": parallel, "timeout": timeoutSec,
            "groups": groups.sorted(),
            "custom": custom.map { ["name": $0.name, "domains": $0.domains] as [String: Any] },
            "custom_strategies_on": customStrategiesOn, "custom_strategies": customStrategies,
            "scan": scan.rawValue, "protocol": `protocol`.rawValue, "clean_host": cleanHost,
        ]
    }

    public init(androidObject o: [String: Any]?) {
        self.init()
        guard let o else { return }
        func int(_ k: String, _ d: Int, _ r: ClosedRange<Int>) -> Int { min(max((o[k] as? NSNumber)?.intValue ?? d, r.lowerBound), r.upperBound) }
        delaySec = int("delay", delaySec, 0...30)
        requests = int("requests", requests, 1...5)
        parallel = int("parallel", parallel, 1...50)
        timeoutSec = int("timeout", timeoutSec, 1...20)
        if let g = o["groups"] as? [String] { groups = Set(g) }
        custom = (o["custom"] as? [[String: Any]] ?? []).compactMap { x in
            guard let name = x["name"] as? String, !name.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
            return CustomSiteList(name: name, domains: x["domains"] as? [String] ?? [])
        }
        customStrategiesOn = o["custom_strategies_on"] as? Bool ?? false
        customStrategies = o["custom_strategies"] as? String ?? ""
        // Уровень скана: нового поля нет — смотрим старое `full` (true / "full"), оно означало все стратегии.
        scan = (o["scan"] as? String).map { DpiScanLevel.fromId($0) }
            ?? DpiScanLevel.fromId(((o["full"] as? NSNumber)?.boolValue == true || (o["full"] as? String) == "full") ? "full" : nil)
        `protocol` = DpiProbeProtocol.fromId(o["protocol"] as? String)
        cleanHost = DpiProbe.normalizeCleanHost(o["clean_host"] as? String ?? "")
    }
}
