import Foundation

/// Движок обхода DPI (0.8.6) — поле настроек и профиля «Обход DPI», а не отдельный протокол (`DpiEngine.kt` на Android).
/// Оба движка — локальный SOCKS5 с одним и тем же местом в схеме подключения; стратегия — аргументы выбранного движка.
public enum DpiEngine: String, Codable, Hashable, Sendable, CaseIterable {
    /// ByeDPI (`ciadpi`, github.com/hufrea/byedpi, MIT).
    case byedpi
    /// SpoofDPI (github.com/xvzc/spoofdpi, Apache-2.0): разрез ClientHello, перестановка кусков, сброс QUIC.
    case spoofdpi

    public var id: String { rawValue }
    /// Имя движка в интерфейсе и журнале (`DpiEngine.label` на Android).
    public var label: String { self == .spoofdpi ? "SpoofDPI" : "ByeDPI" }
    /// Неизвестный или отсутствующий id (состояние до 0.8.6) — ByeDPI.
    public static func fromId(_ id: String?) -> DpiEngine { DpiEngine(rawValue: id ?? "") ?? .byedpi }

    /// Движок профиля «Обход DPI»: `extra.engine`.
    public static func of(_ profile: ServerProfile) -> DpiEngine { fromId(profile.extraObject["engine"] as? String) }

    /// Записать движок в `extra` профиля (движок по умолчанию не пишется — профиль и ссылка не меняются).
    public static func withEngine(_ profile: ServerProfile, _ engine: DpiEngine) -> ServerProfile {
        var p = profile
        var o = profile.extraObject
        if engine == .byedpi { o.removeValue(forKey: "engine") } else { o["engine"] = engine.id }
        p.extra = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return p
    }
}

/// Настройки обхода DPI (0.7.13) — порт `DpiSettings`/`DpiArgs` с Android. Движок (`engine`, 0.8.6) — ByeDPI (`ciadpi`, MIT)
/// или SpoofDPI: локальный SOCKS5, который режет и подделывает первые пакеты соединения так, что DPI провайдера
/// не узнаёт запрещённый хост (SNI).
public struct DpiSettings: Codable, Hashable, Sendable {
    /// Порт локального SOCKS5 ByeDPI (OpenFlux/olcRTC - 10810/10809).
    public static let defaultPort = 10880
    /// Порт мастера подбора стратегий. 10881 занят SOCKS5 «Telegram по WebSocket» (`RouteTarget.tgwsPort`), 10882 — туннелем
    /// профиля «Обход DPI», поэтому пробы идут с 10883 (0.8.5, как `DpiSettings.PROBE_PORT` на Android).
    public static let probePort = 10883

    public var enabled: Bool
    public var strategy: String
    public var port: Int
    /// Трафик «напрямую» идёт через обход DPI.
    public var directViaDpi: Bool
    /// SNI «фейковых» пакетов: подставляется вместо `{sni}` в стратегии (0.7.15 на Android, 0.7.20 на iOS).
    public var fakeSni: String
    /// Настройки мастера подбора (0.7.15 на Android, 0.7.20 на iOS).
    public var probe: DpiProbeSettings
    /// Движок обхода (0.8.6). В состоянии до 0.8.6 поля нет — ByeDPI.
    public var engine: DpiEngine

    public init(enabled: Bool = false, strategy: String = DpiStrategies.defaultStrategy, port: Int = DpiSettings.defaultPort,
                directViaDpi: Bool = true, fakeSni: String = DpiStrategies.fakeSni, probe: DpiProbeSettings = DpiProbeSettings(),
                engine: DpiEngine = .byedpi) {
        self.enabled = enabled; self.strategy = strategy; self.port = port; self.directViaDpi = directViaDpi
        self.fakeSni = fakeSni; self.probe = probe; self.engine = engine
    }

    // Состояние, сохранённое до 0.7.20, не содержит новых полей - читаем их с умолчаниями.
    private enum CodingKeys: String, CodingKey { case enabled, strategy, port, directViaDpi, fakeSni, probe, engine }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(enabled: try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false,
                  strategy: try c.decodeIfPresent(String.self, forKey: .strategy) ?? DpiStrategies.defaultStrategy,
                  port: try c.decodeIfPresent(Int.self, forKey: .port) ?? DpiSettings.defaultPort,
                  directViaDpi: try c.decodeIfPresent(Bool.self, forKey: .directViaDpi) ?? true,
                  fakeSni: try c.decodeIfPresent(String.self, forKey: .fakeSni) ?? DpiStrategies.fakeSni,
                  probe: try c.decodeIfPresent(DpiProbeSettings.self, forKey: .probe) ?? DpiProbeSettings(),
                  engine: DpiEngine.fromId(try c.decodeIfPresent(String.self, forKey: .engine)))
    }

    /// Движок по умолчанию в JSON не пишется — как в `RouteConfig.toJson` на Android.
    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(enabled, forKey: .enabled)
        try c.encode(strategy, forKey: .strategy)
        try c.encode(port, forKey: .port)
        try c.encode(directViaDpi, forKey: .directViaDpi)
        try c.encode(fakeSni, forKey: .fakeSni)
        try c.encode(probe, forKey: .probe)
        if engine != .byedpi { try c.encode(engine.rawValue, forKey: .engine) }
    }
}

public enum DpiArgs {
    private static let banned: Set<String> = ["-h", "--help", "-v", "--version", "-D", "--daemon", "-w", "--pidfile", "-P"]
    private static let own: Set<String> = ["-i", "--ip", "-p", "--port"]

    /// Разбор строки как в командной оболочке: пробелы разделяют, кавычки группируют.
    public static func shellSplit(_ s: String) -> [String] {
        var out: [String] = []
        var cur = ""
        var quote: Character?
        var has = false
        for c in s {
            if let q = quote {
                if c == q { quote = nil } else { cur.append(c) }
            } else if c == "\"" || c == "'" {
                quote = c; has = true
            } else if c.isWhitespace {
                if has || !cur.isEmpty { out.append(cur); cur = ""; has = false }
            } else {
                cur.append(c)
            }
        }
        if has || !cur.isEmpty { out.append(cur) }
        return out
    }

    /// Строка стратегии без служебного: `{sni}` подставлен, опасные и «наши» ключи убраны.
    public static func sanitize(_ strategy: String, sni: String = DpiStrategies.fakeSni) -> [String] {
        let fake = sni.trimmingCharacters(in: .whitespaces)
        let replaced = strategy.replacingOccurrences(of: "{sni}", with: fake.isEmpty ? DpiStrategies.fakeSni : fake)
        let toks = Array(shellSplit(replaced).drop(while: { !$0.hasPrefix("-") }))
        var out: [String] = []
        var i = 0
        while i < toks.count {
            let t = toks[i]
            let key = String(t.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
            if banned.contains(key) {
                if ["-w", "--pidfile", "-P"].contains(key), !t.contains("=") { i += 1 }
            } else if own.contains(key) {
                if !t.contains("=") { i += 1 }
            } else if t.count > 2, t.hasPrefix("-"), !t.hasPrefix("--"), ["i", "p"].contains(String(t.dropFirst().prefix(1))),
                      t.dropFirst(2).allSatisfy({ $0.isNumber || $0 == "." || $0 == ":" }) {
                // «слитные» формы -i127.0.0.1 / -p1080 — тоже наши
            } else {
                out.append(t)
            }
            i += 1
        }
        return out
    }

    /// Полный список аргументов для движка `engine` (без имени программы).
    public static func build(_ strategy: String, port: Int = DpiSettings.defaultPort, ip: String = "127.0.0.1", sni: String = DpiStrategies.fakeSni,
                              engine: DpiEngine = .byedpi) -> [String] {
        switch engine {
        case .byedpi:
            let s = strategy.trimmingCharacters(in: .whitespaces).isEmpty ? DpiStrategies.defaultStrategy : strategy
            return ["-i", ip, "-p", String(port)] + sanitize(s, sni: sni)
        case .spoofdpi:
            let s = strategy.trimmingCharacters(in: .whitespaces).isEmpty ? DpiStrategies.spoofDefault : strategy
            return spoofBase(port, ip: ip) + spoofSanitize(s, sni: sni)
        }
    }

    /// «Просто прокси, без обхода» — для проверки «без обхода» в мастере подбора.
    public static func bare(port: Int = DpiSettings.defaultPort, ip: String = "127.0.0.1", engine: DpiEngine = .byedpi) -> [String] {
        switch engine {
        case .byedpi: return ["-i", ip, "-p", String(port)]
        case .spoofdpi: return spoofBase(port, ip: ip) + ["--desync-tls-skip"]
        }
    }

    public static func isUsable(_ strategy: String, engine: DpiEngine = .byedpi) -> Bool {
        switch engine {
        case .byedpi: return !sanitize(strategy).isEmpty
        // В стратегии SpoofDPI обязателен разрез: без него остались бы только сброс QUIC и отключения, то есть не обход.
        case .spoofdpi: return spoofSanitize(strategy).contains("--desync-tls-split-mode")
        }
    }

    // ---- SpoofDPI 1.7.0 ----

    /// Флаги SpoofDPI, разрешённые в стратегии, → число значений. Поддельные пакеты требуют raw-сокет (права root), а на Windows
    /// в 1.7.0 не работают вовсе, поэтому Hydra их не использует: только разрез ClientHello, перестановка кусков, сброс QUIC и отключения.
    private static let spoofAllowed: [String: Int] = [
        "--desync-tls-split-mode": 1, "--desync-tls-disorder": 0,
        "--desync-quic-mode": 1, "--desync-quic-skip": 0, "--desync-udp-skip": 0,
    ]

    /// socks5-режим без терминала и без чтения файлов конфигурации (`--clean`).
    public static func spoofBase(_ port: Int, ip: String = "127.0.0.1") -> [String] {
        ["--app-mode", "socks5", "--no-tui", "--clean", "--listen-addr", "\(ip):\(port)"]
    }

    /// Значение `--desync-tls-split-mode`: только то, что задаётся флагом (`custom` требует файл конфигурации — заменяется на `chunk`).
    public static func spoofSplitMode(_ v: String) -> String {
        let m = v.lowercased()
        if ["sni", "random", "chunk", "first-byte"].contains(m) { return m }
        if m.hasPrefix("chunk:"), let n = Int(m.dropFirst(6)), (1...255).contains(n) { return "chunk:\(n)" }
        return "chunk"
    }

    /// Аргументы SpoofDPI без служебных и без того, что не работает без прав; `{sni}` подставлен; повтор флага — последний.
    /// Флаг без значения оставляет умолчание самого SpoofDPI.
    public static func spoofSanitize(_ strategy: String, sni: String = DpiStrategies.fakeSni) -> [String] {
        let fake = sni.trimmingCharacters(in: .whitespaces)
        let toks = shellSplit(strategy.replacingOccurrences(of: "{sni}", with: fake.isEmpty ? DpiStrategies.fakeSni : fake))
        var kept: [String: String] = [:]
        var order: [String] = []   // как LinkedHashMap: флаг → значение, порядок первого появления
        func put(_ k: String, _ v: String) { if kept[k] == nil { order.append(k) }; kept[k] = v }
        var i = 0
        while i < toks.count {
            let t = toks[i]
            let key = String(t.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false).first ?? "").lowercased()
            let values = spoofAllowed[key]
            if values == nil || !t.hasPrefix("-") { i += 1; continue }
            let takesValue = values == 1 && !t.contains("=")
            let next: String? = i + 1 < toks.count ? toks[i + 1].lowercased() : nil
            var value: String? = nil
            if !takesValue {
                let eq = t.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                value = eq.count > 1 ? String(eq[1]).lowercased() : "true"
            } else if let n = next, !n.hasPrefix("--") {
                value = n
            }
            put(key, value ?? "")   // флаг без значения → значение по умолчанию самого SpoofDPI
            if takesValue, value != nil, next == value { i += 2 } else { i += 1 }
        }
        var out: [String] = []
        for k in order {
            let v = kept[k] ?? ""
            let on = spoofAllowed[k] == 0 && !(v == "false" || v == "0")
            var value: String? = nil
            if k == "--desync-tls-split-mode" { value = spoofSplitMode(v) }
            else if k == "--desync-quic-mode" { value = "drop" }
            if on { out.append(k) }
            if let value { out += [k, value] }
        }
        return out
    }
}

/// Итог проверки стратегии: сколько сайтов открылось (порт `DpiProbe.Result` с Android).
public struct DpiProbeResult: Hashable, Sendable, Identifiable {
    public struct Group: Hashable, Sendable {
        public var name: String
        public var ok: Int
        public var total: Int
        public init(name: String, ok: Int, total: Int) { self.name = name; self.ok = ok; self.total = total }
    }
    public var strategy: String
    public var ok: Int
    public var total: Int
    public var groups: [Group]
    public var id: String { strategy }
    public var ratio: Double { total == 0 ? 0 : Double(ok) / Double(total) }
    public var percent: Int { Int(ratio * 100) }
    public init(strategy: String, ok: Int, total: Int, groups: [Group] = []) {
        self.strategy = strategy; self.ok = ok; self.total = total; self.groups = groups
    }
}

public enum DpiProbe {
    /// Быстрый режим — первые стратегии списка, полный — все.
    public static let quick = 15

    /// «Чистый» домен для проверки подмены IP (`UNBLOCKED_DOM`, `blockcheck.sh`:50) — как `DpiProbe.CLEAN_HOST` на Android.
    public static let cleanHost = "iana.org"

    /// Протоколы, по которым мастер на этой платформе умеет проверять стратегии (см. `DpiProbeProtocol.supported`).
    /// На iOS это только `auto`: через SOCKS5 движка нельзя принудить версию TLS или HTTP/3.
    public static let supported: Set<DpiProbeProtocol> = [.auto]

    /// «Чистый» адрес: домен или IP без схемы, пути и пробелов; пустой — `cleanHost` (как `DpiProbeSettings.normalizeCleanHost`).
    public static func normalizeCleanHost(_ s: String) -> String {
        var v = s.trimmingCharacters(in: .whitespacesAndNewlines)
        for p in ["https://", "http://"] where v.hasPrefix(p) { v = String(v.dropFirst(p.count)) }
        v = v.split(separator: "/", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        if v.count > 255 { v = String(v.prefix(255)) }
        return (!v.isEmpty && v.allSatisfy { !$0.isWhitespace }) ? v : cleanHost
    }

    /// Сайты по настройкам подбора (0.7.20): выбранные встроенные списки, свои списки и один свой сайт.
    public static func sites(settings: DpiProbeSettings, extra: String) -> [(name: String, sites: [String])] {
        var out = settings.selectedSites()
        let e = extra.trimmingCharacters(in: .whitespaces)
        if !e.isEmpty { out.append((name: "custom", sites: [e])) }
        if out.isEmpty, let g = DpiStrategies.sites["general"] { out.append((name: "general", sites: g)) }
        return out
    }

    /// Сайты по группам для проверки: выбранные группы + свой сайт.
    public static func sites(groups: Set<String>, extra: String) -> [(name: String, sites: [String])] {
        var out: [(String, [String])] = []
        for g in ["youtube", "discord", "telegram", "general"] where groups.contains(g) {
            if let s = DpiStrategies.sites[g] { out.append((g, s)) }
        }
        let e = extra.trimmingCharacters(in: .whitespaces)
        if !e.isEmpty { out.append(("custom", [e])) }
        if out.isEmpty, let g = DpiStrategies.sites["general"] { out.append(("general", g)) }
        return out.map { (name: $0.0, sites: $0.1) }
    }
}
