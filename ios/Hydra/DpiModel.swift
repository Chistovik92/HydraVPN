import Foundation
import HydraKit
import Network

/// Мастер подбора обхода DPI (0.7.13) — порт `DpiProbe` с Android. Для каждой стратегии поднимается движок обхода
/// (ByeDPI или SpoofDPI — `DpiEngine`, в этом же процессе), сайты открываются через него по HTTPS, выигрывает та,
/// где открылось больше. Сначала — проверка «без обхода».
@MainActor
final class DpiWizardModel: ObservableObject {
    @Published var running = false
    @Published var done = 0
    @Published var total = 0
    @Published var baseline: DpiProbeResult?
    @Published var results: [DpiProbeResult] = []
    @Published var finished = false
    @Published var error: String?

    // Диагноз мастера (0.8.6, логика blockcheck2 — порт `DpiProbe.Diagnostics` с Android): группы с проблемами.
    @Published var ipBlocked: Set<String> = []
    @Published var unresolved: Set<String> = []
    @Published var dnsHijack: Set<String> = []
    @Published var httpRedirect: Set<String> = []

    private var task: Task<Void, Never>?
    /// Движок, чьи стратегии перебирает запуск: он же записывается в настройки и профиль («Использовать», «Сохранить»).
    private(set) var engine: DpiEngine = .byedpi

    func start(settings: DpiProbeSettings, sni: String, extra: String, full: Bool, engine: DpiEngine) {
        guard !running else { return }
        let sites = DpiProbe.sites(settings: settings, extra: extra)
        // Свои стратегии (если включены и не пусты) заменяют встроенный список движка.
        let own = settings.strategyLines()
        let list = (settings.customStrategiesOn && !own.isEmpty) ? own : (full ? DpiStrategies.full(for: engine) : Array(DpiStrategies.presets(for: engine).prefix(DpiProbe.quick)))
        self.engine = engine
        running = true; finished = false; error = nil; baseline = nil; results = []; done = 0; total = list.count
        ipBlocked = []; unresolved = []; dnsHijack = []; httpRedirect = []
        task = Task { [weak self] in
            await self?.run(list, sites, settings, sni, engine)
        }
    }

    func cancel() {
        task?.cancel()
        engine.runner.stop()
        running = false
    }

    private func run(_ list: [String], _ sites: [(name: String, sites: [String])], _ settings: DpiProbeSettings, _ sni: String, _ engine: DpiEngine) async {
        let totalSites = sites.reduce(0) { $0 + $1.sites.count }
        let basePort = DpiSettings.probePort
        let timeout = TimeInterval(settings.timeoutSec)
        let runner = engine.runner
        func probe(_ strategy: String, args: [String], port: Int, timeout: TimeInterval) async -> DpiProbeResult {
            do { try runner.start(args: args, port: port) }
            catch { return DpiProbeResult(strategy: strategy, ok: 0, total: totalSites) }
            defer { runner.stop() }
            var groups: [DpiProbeResult.Group] = []
            var outcomes: [String: Outcome] = [:]
            for g in sites {
                let m = await Self.measureGroup(g.sites, port: port, timeout: timeout, requests: settings.requests, parallel: settings.parallel)
                outcomes.merge(m.outcomes) { a, _ in a }
                groups.append(.init(name: g.name, ok: m.ok, total: g.sites.count))
            }
            return (DpiProbeResult(strategy: strategy, ok: groups.reduce(0) { $0 + $1.ok }, total: totalSites, groups: groups), outcomes)
        }

        // Прогрев: первое соединение в свежем процессе медленнее остальных и ложно «не открывается».
        let bare = DpiArgs.bare(port: basePort, engine: engine)
        let base = await probe("", args: bare, port: basePort, timeout: max(7, timeout))
        baseline = base.0.result
        let baselineOutcomes = base.0.outcomes

        // Диагноз (0.8.6, логика blockcheck2): подмена DNS и HTTP-редирект — сразу после проверки «без обхода».
        var hijacked: Set<String> = []
        for g in sites {
            for s in g.sites.prefix(Self.ipCheckSites) {
                if let host = Self.host(s) {
                    let ips = await Self.resolve(host)
                    if !ips.isEmpty && ips.allSatisfy({ Self.isBogus($0.addr) }) { hijacked.insert(g.name); break }
                }
            }
        }
        dnsHijack = hijacked
        let closed = sites.map { (name: $0.name, sites: $0.sites.filter { baselineOutcomes[$0] == .closed }.prefix(Self.ipCheckSites).map { $0 }) }
        if closed.contains(where: { !$0.sites.isEmpty }), (try? runner.start(args: bare, port: basePort)) != nil {
            var redirected: Set<String> = []
            for g in closed where !g.sites.isEmpty {
                for s in g.sites where await Self.httpRedirect(s, port: basePort, timeout: timeout) { redirected.insert(g.name); break }
            }
            runner.stop()
            httpRedirect = redirected
        }

        // Ни один домен не разрешается — перебирать стратегии бессмысленно («no reason to continue»).
        let totalSitesNow = sites.reduce(0) { $0 + $1.sites.count }
        if totalSitesNow > 0 && !baselineOutcomes.isEmpty && baselineOutcomes.values.allSatisfy({ $0 == .unresolved }) {
            unresolved = Set(sites.map(\.name))
            running = false
            finished = true
            return
        }

        var all: [DpiProbeResult] = []
        for (i, s) in list.enumerated() {
            if Task.isCancelled { break }
            let port = basePort + 1 + (i % 20)
            let r = await probe(s, args: DpiArgs.build(s, port: port, sni: sni, engine: engine), port: port, timeout: timeout).0
            all.append(r)
            done = i + 1
            // Все результаты: в окне их можно просмотреть целиком (0.7.20, как на Android с 0.7.15).
            results = all.sorted { $0.ratio > $1.ratio }
            if r.total > 0 && r.ok == r.total { break }   // нашлась стратегия, открывающая всё
            if settings.delaySec > 0, i + 1 < list.count { try? await Task.sleep(nanoseconds: UInt64(settings.delaySec) * 1_000_000_000) }
        }

        // Группы, где не открылся ни один сайт: по каждому адресу домена — TCP (как netcat в blockcheck2).
        var failed: Set<String> = []
        for g in sites {
            let opened = (baseline?.groups ?? []).contains { $0.name == g.name && $0.ok > 0 } || all.contains { r in r.groups.contains { $0.name == g.name && $0.ok > 0 } }
            if !opened { failed.insert(g.name) }
        }
        var blocked: Set<String> = [], unres: Set<String> = []
        for g in sites where failed.contains(g.name) {
            var states: [Bool?] = []
            for s in g.sites.prefix(Self.ipCheckSites) {
                guard let host = Self.host(s), let dport = Self.port(s) else { continue }
                let ips = await Self.resolve(host)
                if ips.isEmpty { states.append(nil); continue }
                var open = false
                for ip in ips { if await Self.tcpOpen(ip.text, port: dport, timeout: max(3, timeout)) { open = true; break } }
                states.append(open)
            }
            if !states.isEmpty && states.allSatisfy({ $0 == nil }) { unres.insert(g.name) }
            else if !states.contains(where: { $0 == true }) { blocked.insert(g.name) }
        }
        ipBlocked = blocked
        unresolved = unres
        running = false
        finished = !Task.isCancelled
    }

    /// Сколько сайтов группы открылось: не больше `parallel` запросов одновременно, каждый сайт спрашивается `requests` раз.
    nonisolated static func measureGroup(_ sites: [String], port: Int, timeout: TimeInterval, requests: Int, parallel: Int) async -> (ok: Int, outcomes: [String: Outcome]) {
        var outcomes: [String: Outcome] = [:]
        let ok = await withTaskGroup(of: (String, Outcome).self) { tg -> Int in
            var next = 0, running = 0, ok = 0
            while next < sites.count || running > 0 {
                while next < sites.count && running < max(1, parallel) {
                    let s = sites[next]; next += 1; running += 1
                    tg.addTask { await Self.outcomeMajority(s, port: port, timeout: timeout, requests: requests) }
                }
                if let r = await tg.next() { running -= 1; outcomes[r.0] = r.1; if r.1 == .open { ok += 1 } }
            }
            return ok
        }
        return (ok, outcomes)
    }

    /// Итог запроса (порт `DpiProbe.Outcome`): сайт открыт / таймаут или сброс / домен не разрешается.
    enum Outcome { case open, closed, unresolved }

    /// Сколько адресов домена проверяем (резолвинг, TCP, HTTP-редирект) — как `DpiProbe.IP_CHECK_SITES` на Android.
    nonisolated static let ipCheckSites = 4

    /// Сайт открыт, если ответило большинство из `requests` попыток.
    nonisolated static func outcomeMajority(_ site: String, port: Int, timeout: TimeInterval, requests: Int) async -> (String, Outcome) {
        var got: [Outcome] = []
        for _ in 0..<max(1, requests) { got.append(await outcome(site, port: port, timeout: timeout)) }
        let need = max(1, requests) / 2 + 1
        if got.filter({ $0 == .open }).count >= need { return (site, .open) }
        // Иначе — самая частая причина отказа; при равенстве «не разрешается».
        let closed = got.filter { $0 == .closed }.count, unresolved = got.filter { $0 == .unresolved }.count
        return (site, unresolved >= closed ? .unresolved : .closed)
    }

    /// Сайт открыт, если ответило большинство из `requests` попыток.
    nonisolated static func reachableMajority(_ site: String, port: Int, timeout: TimeInterval, requests: Int) async -> Bool {
        await outcomeMajority(site, port: port, timeout: timeout, requests: requests).1 == .open
    }

    /// Любой HTTP-ответ (даже 403/404) — сайт достижим: ClientHello дошёл.
    nonisolated static func reachable(_ site: String, port: Int, timeout: TimeInterval) async -> Bool {
        await outcome(site, port: port, timeout: timeout) == .open
    }

    nonisolated static func outcome(_ site: String, port: Int, timeout: TimeInterval) async -> Outcome {
        guard let url = URL(string: site.hasPrefix("http") ? site : "https://\(site)"),
              let p = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return .closed }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = timeout
        cfg.timeoutIntervalForResource = timeout
        cfg.proxyConfigurations = [ProxyConfiguration(socksv5Proxy: .hostPort(host: "127.0.0.1", port: p))]
        let session = URLSession(configuration: cfg)
        defer { session.invalidateAndCancel() }
        var req = URLRequest(url: url)
        req.httpMethod = "HEAD"
        do {
            let (_, resp) = try await session.data(for: req)
            return resp is HTTPURLResponse ? .open : .closed
        } catch {
            let code = (error as? URLError)?.code
            return (code == .cannotFindHost || code == .dnsLookupFailed) ? .unresolved : .closed
        }
    }

    // MARK: - диагностика (порт `DpiProbe`: redirect / DNS / TCP)

    nonisolated static func host(_ site: String) -> String? {
        guard let c = URLComponents(string: site.hasPrefix("http") ? site : "https://\(site)"), let h = c.host, !h.isEmpty else { return nil }
        return h
    }

    nonisolated static func port(_ site: String) -> Int? {
        guard let c = URLComponents(string: site.hasPrefix("http") ? site : "https://\(site)") else { return nil }
        return c.port ?? (c.scheme == "http" ? 80 : 443)
    }

    /// Редирект «в чужой домен» — так blockcheck2 распознаёт подмену ответа (`curl_test_http`).
    nonisolated static func suspiciousRedirect(host: String, location: String?) -> Bool {
        guard let low = location?.trimmingCharacters(in: .whitespaces).lowercased(),
              low.hasPrefix("http://") || low.hasPrefix("https://") else { return false }
        let schemeEnd = low.range(of: "://")!.upperBound
        var a = String(low[schemeEnd...])
        for sep in ["/", "?", "#"] { if let r = a.range(of: sep) { a = String(a[..<r.lowerBound]) } }
        if let at = a.lastIndex(of: "@") { a = String(a[a.index(after: at)...]) }
        let colon = a.range(of: ":")
        let h: String
        if a.hasPrefix("[") { h = String(a.dropFirst().prefix { $0 != "]" }) }
        else if let c = colon { h = String(a[..<c.lowerBound]) }
        else { h = a }
        let site = host.lowercased()
        if h.isEmpty || h == site { return false }
        return !(h.hasSuffix("." + site) || site.hasSuffix("." + h))
    }

    /// Не следуем редиректам — нужен сам ответ 301/302/307/308 и его `Location`.
    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: URLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    /// Отвечает ли сайт по обычному HTTP редиректом на чужой домен (через прокси на `port`) — так DPI провайдера подменяет ответ.
    nonisolated static func httpRedirect(_ site: String, port: Int, timeout: TimeInterval) async -> Bool {
        guard let h = host(site) else { return false }
        let named = h.contains(":") ? "[\(h)]" : h
        guard let url = URL(string: "http://\(named):\(port)/"), let p = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return false }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = timeout
        cfg.timeoutIntervalResource = timeout
        cfg.proxyConfigurations = [ProxyConfiguration(socksv5Proxy: .hostPort(host: "127.0.0.1", port: p))]
        let session = URLSession(configuration: cfg, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let (_, resp) = try await session.data(for: URLRequest(url: url))
            guard let http = resp as? HTTPURLResponse, [301, 302, 307, 308].contains(http.statusCode) else { return false }
            return Self.suspiciousRedirect(host: h, location: http.value(forHTTPHeaderField: "Location"))
        } catch { return false }
    }

    struct Resolved { let addr: in_addr; let text: String }

    /// Все IPv4-адреса домена по системному резолверу (как `mdig_resolve_all`); пусто — не разрешается.
    nonisolated static func resolve(_ host: String) async -> [Resolved] {
        await Task.detached(priority: .userInitiated) { () -> [Resolved] in
            var hints = addrinfo()
            hints.ai_family = AF_INET
            hints.ai_socktype = SOCK_STREAM
            var info: UnsafeMutablePointer<addrinfo>?
            guard getaddrinfo(host, nil, &hints, &info) == 0, let first = info else { return [] }
            defer { freeaddrinfo(info) }
            var out: [Resolved] = []
            var p: UnsafeMutablePointer<addrinfo>? = first
            while let cur = p {
                if let sa = cur.pointee.ai_addr, sa.pointee.sa_family == AF_INET {
                    sa.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { sin in
                        var buf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                        var a = sin.pointee.sin_addr
                        if inet_ntop(AF_INET, &a, &buf, socklen_t(INET_ADDRSTRLEN)) != nil {
                            out.append(Resolved(addr: a, text: String(cString: buf)))
                        }
                    }
                }
                p = cur.pointee.ai_next
            }
            return out
        }.value
    }

    /// «Пустой» адрес, который провайдерские DNS выдают вместо заблокированного домена (заглушка).
    nonisolated static func isBogus(_ a: in_addr) -> Bool {
        let be = a.s_addr.bigEndian
        let b0 = UInt8(truncatingIfNeeded: be >> 24), b1 = UInt8(truncatingIfNeeded: be >> 16)
        if b0 == 0 || b0 == 127 || b0 == 10 || b0 >= 240 { return true }
        if b0 == 172 && (b1 & 0xF0) == 16 { return true }
        if b0 == 192 && b1 == 168 { return true }
        if b0 == 169 && b1 == 254 { return true }
        return b0 == 100 && (b1 & 0xC0) == 64
    }

    private final class ResumeOnce {
        private let lock = NSLock()
        private var done = false
        func run(_ f: () -> Void) { lock.lock(); defer { lock.unlock() }; if !done { done = true; f() } }
    }

    /// Прямое TCP-соединение с адресом (как `netcat -z` в blockcheck2).
    nonisolated static func tcpOpen(_ ip: String, port: Int, timeout: TimeInterval) async -> Bool {
        guard let p = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return false }
        return await withCheckedContinuation { cont in
            let conn = NWConnection(host: NWEndpoint.Host(ip), port: p, using: .tcp)
            let once = ResumeOnce()
            conn.stateUpdateHandler = { st in
                switch st {
                case .ready: once.run { cont.resume(returning: true) }; conn.cancel()
                case .failed, .cancelled: once.run { cont.resume(returning: false) }
                default: break
                }
            }
            let timer = DispatchWorkItem { once.run { cont.resume(returning: false) }; conn.cancel() }
            DispatchQueue.global().asyncAfter(deadline: .now() + timeout, execute: timer)
            conn.start(queue: .global())
        }
    }
}

extension AppModel {
    /// Какие базы нужны сейчас: страны режима geo, правила «страна → выход», дополнительные наборы и свои источники.
    func geoWanted() -> [(GeoKind, String)] {
        let r = state.routing
        var out: [(GeoKind, String)] = []
        if r.geoMode != .off {
            for cc in r.geoCountries {
                out.append((.ip, cc))
                if Bundle.main.url(forResource: cc, withExtension: "srs", subdirectory: "geosite") != nil
                    || GeoStore(directory: store.geoDirectory).resolve(.site, cc) != nil { out.append((.site, cc)) }
            }
        }
        for rule in r.routeConfig.rules {
            if rule.kind == .geoip { out.append((.ip, rule.value.lowercased())) }
            if rule.kind == .geosite { out.append((.site, rule.value.lowercased())) }
        }
        let g = r.geoSettings
        out += g.extraIp.map { (.ip, $0) } + g.extraSite.map { (.site, $0) } + g.custom.map { ($0.kind, $0.name) }
        return out.filter { !$0.1.isEmpty }
    }

    /// Обновить geo-базы. `manual` — по кнопке (всегда); иначе по расписанию. Возвращает краткий итог для показа.
    @discardableResult
    func updateGeo(manual: Bool) async -> String? {
        let g = state.routing.geoSettings
        let geo = GeoStore(directory: store.geoDirectory)
        if !manual && (!g.autoUpdate || Date().timeIntervalSince(geo.lastChecked()) < Double(g.intervalHours) * 3600) { return nil }
        let wanted = geoWanted()
        if wanted.isEmpty { return nil }
        let report = await GeoUpdater(store: geo).update(g, wanted: wanted) { [store] in store.appendLog($0) }
        let text = "+\(report.installed) / =\(report.unchanged) / ✕\(report.failed)"
        store.appendLog("Geo-базы: обновлено \(report.installed), без изменений \(report.unchanged), ошибок \(report.failed)")
        if report.installed > 0 { applyTunnelSettings() }   // sing-box читает базы при запуске — переподключаемся
        geoVersion += 1
        return text
    }
}
