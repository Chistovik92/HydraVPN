import Foundation
import HydraKit
import Network
import Security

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
    /// `check_dns_spoof` (blockcheck.sh): адреса из системного DNS не совпадают с ответом публичного — провайдер может подменять DNS.
    @Published var dnsMismatch: Set<String> = []
    @Published var httpRedirect: Set<String> = []
    // 0.8.6 (blockcheck2, порт `DpiProbe.Diagnostics` с Android): подмена IP, принудительные TLS 1.2 / 1.3, недоступные проверки.
    /// `check_dpi_ip_block`: закрытый сайт открывается с чужим адресом — блокировка по IP, а не по имени.
    @Published var ipSubstituted: Set<String> = []
    /// `check_dpi_ip_block`: адреса отвечают, чистый домен до них доходит, а закрытый — нет даже с чужим адресом — блокировка по имени (SNI).
    @Published var sniBlock: Set<String> = []
    /// Закрытый без обхода сайт открывается по принудительному TLS 1.2 (`curl_test_https_tls12`) / TLS 1.3 (`…_tls13`).
    @Published var tls12Opens: Set<String> = []
    @Published var tls13Opens: Set<String> = []
    /// «Чистый» домен не открывается — проверка подмены IP пропущена («skipping this test»).
    @Published var cleanUnavailable = false
    /// Проверки, которых iOS не умеет («tests disabled» у blockcheck2).
    @Published var unavailable: Set<DpiProbeProtocol> = []

    private var task: Task<Void, Never>?
    /// Движок, чьи стратегии перебирает запуск: он же записывается в настройки и профиль («Использовать», «Сохранить»).
    private(set) var engine: DpiEngine = .byedpi

    /// Уровень скана и протокол обращений берутся из настроек подбора (`scan`, `protocol`), как на Android.
    func start(settings: DpiProbeSettings, sni: String, extra: String, engine: DpiEngine) {
        guard !running else { return }
        let sites = DpiProbe.sites(settings: settings, extra: extra)
        // Свои стратегии (если включены и не пусты) заменяют встроенный список движка.
        let own = settings.strategyLines()
        let list = (settings.customStrategiesOn && !own.isEmpty) ? own : DpiStrategies.list(for: engine, level: settings.scan)
        self.engine = engine
        running = true; finished = false; error = nil; baseline = nil; results = []; done = 0; total = list.count
        ipBlocked = []; unresolved = []; dnsHijack = []; dnsMismatch = []; httpRedirect = []
        ipSubstituted = []; sniBlock = []; tls12Opens = []; tls13Opens = []; cleanUnavailable = false; unavailable = []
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
        var failedStarts = 0
        var lastStartError: String?
        func probe(_ strategy: String, args: [String], port: Int, timeout: TimeInterval) async -> (result: DpiProbeResult, outcomes: [String: Outcome]) {
            do { try runner.start(args: args, port: port) }
            catch let e { lastStartError = String(describing: e); failedStarts += 1; return (DpiProbeResult(strategy: strategy, ok: 0, total: totalSites), [:]) }
            defer { runner.stop() }
            var groups: [DpiProbeResult.Group] = []
            var outcomes: [String: Outcome] = [:]
            for g in sites {
                let m = await Self.measureGroup(g.sites, port: port, timeout: timeout, requests: settings.requests, parallel: settings.parallel)
                outcomes.merge(m.outcomes) { a, _ in a }
                groups.append(.init(name: g.name, ok: m.ok, total: g.sites.count))
            }
            let result = DpiProbeResult(strategy: strategy, ok: groups.reduce(0) { $0 + $1.ok }, total: totalSites, groups: groups)
            return (result, outcomes)
        }

        // Прогрев: первое соединение в свежем процессе медленнее остальных и ложно «не открывается».
        let bare = DpiArgs.bare(port: basePort, engine: engine)
        var allFailedToStart = false
        var baselineError: String?
        let base: (result: DpiProbeResult, outcomes: [String: Outcome])
        do {
            try runner.start(args: bare, port: basePort)
            var groups: [DpiProbeResult.Group] = []
            var outcomes: [String: Outcome] = [:]
            for g in sites {
                let m = await Self.measureGroup(g.sites, port: basePort, timeout: max(7, timeout), requests: settings.requests, parallel: settings.parallel)
                outcomes.merge(m.outcomes) { a, _ in a }
                groups.append(.init(name: g.name, ok: m.ok, total: g.sites.count))
            }
            runner.stop()
            base = (DpiProbeResult(strategy: "", ok: groups.reduce(0) { $0 + $1.ok }, total: totalSites, groups: groups), outcomes)
        } catch let e {
            // Движок не поднялся даже без приёмов — сайты не проверялись, это не «сайты закрыты».
            allFailedToStart = true
            baselineError = String(describing: e)
            base = (DpiProbeResult(strategy: "", ok: 0, total: totalSites), [:])
        }
        baseline = base.result
        let baselineOutcomes = base.outcomes
        if allFailedToStart {
            error = L("dpi_wiz_engine_failed", baselineError ?? "")
            running = false
            finished = true
            return
        }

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
        // check_dns_spoof: системный DNS против публичного; если «чистый» домен тоже не совпадает — вывод не делается.
        var mismatched: Set<String> = []
        let cleanOk = await !Self.dnsMismatch(host: settings.cleanHost, timeout: timeout)
        if cleanOk {
            await withTaskGroup(of: (String, Bool)?.self) { tg in
                for g in sites {
                    tg.addTask { () -> (String, Bool)? in
                        for s in g.sites.prefix(Self.ipCheckSites) {
                            if let h = Self.host(s), await Self.dnsMismatch(host: h, timeout: timeout) { return (g.name, true) }
                        }
                        return nil
                    }
                }
                for await r in tg { if let r { mismatched.insert(r.0) } }
            }
        }
        dnsMismatch = mismatched
        let closed = sites.map { (name: $0.name, sites: $0.sites.filter { baselineOutcomes[$0] == Outcome.closed }.prefix(Self.ipCheckSites).map { $0 }) }
        if closed.contains(where: { !$0.sites.isEmpty }), (try? runner.start(args: bare, port: basePort)) != nil {
            var redirected: Set<String> = []
            for g in closed where !g.sites.isEmpty {
                for s in g.sites where await Self.httpRedirect(s, port: basePort, timeout: timeout) { redirected.insert(g.name); break }
            }
            runner.stop()
            httpRedirect = redirected
        }

        // curl_test_https_tls12 / curl_test_https_tls13 без обхода («working without bypass», blockcheck.sh:735-752): версии TLS принудительно,
        // напрямую — через SOCKS5 движка версию не выбрать, а эта проверка у blockcheck2 идёт без прокси. Сайты — параллельно.
        let tlsChecks = closed.flatMap { g in g.sites.map { (name: g.name, site: $0) } }
        var t12: Set<String> = [], t13: Set<String> = []
        if !tlsChecks.isEmpty {
            await withTaskGroup(of: (String, Bool, Bool)?.self) { tg in
                for c in tlsChecks {
                    tg.addTask { () -> (String, Bool, Bool)? in
                        guard let h = Self.host(c.site), let dport = Self.port(c.site), !(await Self.resolve(h)).isEmpty else { return nil }
                        let v12 = await Self.tlsDirect(host: h, port: dport, version: .TLSv12, timeout: timeout)
                        let v13 = await Self.tlsDirect(host: h, port: dport, version: .TLSv13, timeout: timeout)
                        return (c.name, v12, v13)
                    }
                }
                for await r in tg {
                    guard let r else { continue }
                    if r.1 { t12.insert(r.0) }
                    if r.2 { t13.insert(r.0) }
                }
            }
        }
        tls12Opens = t12
        tls13Opens = t13

        // Ни один домен не разрешается — перебирать стратегии бессмысленно («no reason to continue»).
        let totalSitesNow = sites.reduce(0) { $0 + $1.sites.count }
        if totalSitesNow > 0 && !baselineOutcomes.isEmpty && baselineOutcomes.values.allSatisfy({ $0 == Outcome.unresolved }) {
            unresolved = Set(sites.map(\.name))
            running = false
            finished = true
            return
        }

        // Выбранного протокола iOS не умеет («installed curl version does not support … tests disabled», blockcheck.sh:1979-2018) —
        // честно показываем это, а не выдумываем результаты.
        if settings.`protocol` != .auto {
            unavailable = Set(DpiProbeProtocol.allCases.filter { !DpiProbe.supported.contains($0) })
            running = false
            finished = true
            return
        }

        var all: [DpiProbeResult] = []
        // check_domain_prolog (blockcheck.sh:1752-1754): «working without bypass» — стратегии не проверяются, кроме уровня force.
        let allOpen = base.result.total > 0 && base.result.ok == base.result.total
        if settings.scan == .force || !allOpen {
            for (i, s) in list.enumerated() {
                if Task.isCancelled { break }
                let port = basePort + 1 + (i % 20)
                let r = await probe(s, args: DpiArgs.build(s, port: port, sni: sni, engine: engine), port: port, timeout: timeout).result
                all.append(r)
                done = i + 1
                // Все результаты: в окне их можно просмотреть целиком (0.7.20, как на Android с 0.7.15).
                results = all.sorted { $0.ratio > $1.ratio }
                // Нашлась стратегия, открывающая всё — стоп, кроме уровня force (`[ "$SCANLEVEL" = force ] || return 0`, blockcheck.sh:1322).
                if r.total > 0 && r.ok == r.total && settings.scan != .force { break }
                if settings.delaySec > 0, i + 1 < list.count { try? await Task.sleep(nanoseconds: UInt64(settings.delaySec) * 1_000_000_000) }
            }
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
                // Адреса проверяются одновременно: у CDN-доменов их много, по очереди выходило до минуты.
                let open = await withTaskGroup(of: Bool.self) { tg in
                    for ip in ips { tg.addTask { await Self.tcpOpen(ip.text, port: dport, timeout: max(3, timeout)) } }
                    var found = false
                    for await r in tg { if r { found = true; break } }
                    return found
                }
                states.append(open)
            }
            if !states.isEmpty && states.allSatisfy({ $0 == nil }) { unres.insert(g.name) }
            else if !states.contains(where: { $0 == true }) { blocked.insert(g.name) }
        }
        ipBlocked = blocked
        unresolved = unres
        // Ни одна стратегия не запустилась — сайты не проверялись, это не «сайты закрыты».
        if !list.isEmpty && failedStarts == list.count { error = L("dpi_wiz_engine_failed", lastStartError ?? "") }
        // check_dpi_ip_block (blockcheck.sh:1697-1727): подмена IP — прямые соединения, без движка.
        let subst = await Self.ipSubstitution(closed, cleanHost: settings.cleanHost, timeout: timeout)
        ipSubstituted = subst.substituted
        sniBlock = subst.sniBlock
        cleanUnavailable = subst.skipped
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

    /// Aдреса сайта из системного DNS сравниваются с ответом публичного (8.8.8.8, 1.1.1.1; запрос напрямую, минуя системный резолвер).
    /// Несовпадение — ни один системный адрес не входит в ответ публичного. Публичный DNS не ответил — вывод не делается.
    nonisolated static func dnsMismatch(host: String, timeout: TimeInterval) async -> Bool {
        if isIpLiteral(host) { return false }
        let system = await resolve(host).map(\.text)
        if system.isEmpty { return false }
        for server in publicDns {
            let pub = await queryDnsA(host: host, server: server, timeout: timeout)
            if pub.isEmpty { continue }
            return !system.contains { pub.contains($0) }
        }
        return false
    }

    /// Публичные DNS для сравнения (`DNSCHECK_DNS` в blockcheck.sh) — по очереди до первого ответившего.
    nonisolated static let publicDns = ["8.8.8.8", "1.1.1.1"]

    /// A-запись домена напрямую к DNS-серверу (UDP/53): пусто — сервер не ответил или ответ битый.
    nonisolated static func queryDnsA(host: String, server: String, timeout: TimeInterval) async -> [String] {
        let labels = host.split(separator: ".", omittingEmptySubsequences: true).map(String.init)
        guard !labels.isEmpty, labels.allSatisfy({ !$0.isEmpty && $0.utf8.count <= 63 && $0.utf8.allSatisfy { (33...126).contains($0) } }) else { return [] }
        var q = Data([0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0])
        for l in labels { q.append(UInt8(l.utf8.count)); q.append(contentsOf: l.utf8) }
        q.append(contentsOf: [0, 0, 1, 0, 1])
        return await withCheckedContinuation { cont in
            let conn = NWConnection(host: NWEndpoint.Host(server), port: 53, using: .udp)
            let once = ResumeOnce()
            conn.stateUpdateHandler = { st in
                guard st == .ready else { return }
                conn.send(content: q, completion: .contentProcessed { _ in
                    conn.receiveMessage { data, _, _, _ in
                        once.run { cont.resume(returning: data.flatMap { parseDnsA($0) } ?? []) }
                        conn.cancel()
                    }
                })
            }
            DispatchQueue.global().asyncAfter(deadline: .now() + timeout) { once.run { cont.resume(returning: []) }; conn.cancel() }
            conn.start(queue: .global())
        }
    }

    /// A-записи из ответа DNS: имена пропускаются вместе со сжатием (указатель `0xC0`), берутся только записи типа A.
    nonisolated static func parseDnsA(_ d: Data) -> [String] {
        let b = [UInt8](d)
        guard b.count >= 12 else { return [] }
        func u16(_ i: Int) -> Int? { guard i + 1 < b.count else { return nil }; return Int(b[i]) << 8 | Int(b[i + 1]) }
        var p = 12
        // Возвращает false, если пакет оборван.
        func skipName() -> Bool {
            while p < b.count {
                let l = Int(b[p]); p += 1
                if l & 0xC0 == 0xC0 { p += 1; return p <= b.count }
                if l & 0xC0 != 0 { return false }
                if l == 0 { return true }
                p += l
            }
            return false
        }
        guard u16(2)! & 0x0F == 0, let qd = u16(4), let an = u16(6) else { return [] }
        for _ in 0..<qd { guard skipName(), u16(p) != nil, u16(p + 2) != nil else { return [] }; p += 4 }
        var out: [String] = []
        for _ in 0..<an {
            guard skipName(), let type = u16(p), let len = u16(p + 8), p + 10 <= b.count else { break }
            p += 10
            if type == 1 && len == 4 {
                guard p + 4 <= b.count else { break }
                out.append("\(b[p]).\(b[p + 1]).\(b[p + 2]).\(b[p + 3])")
            }
            p += len
            guard p <= b.count else { break }
        }
        return out
    }

    /// Сколько адресов домена проверяем (резолвинг, TCP, HTTP-редирект) — как `DpiProbe.IP_CHECK_SITES` на Android.
    nonisolated static let ipCheckSites = 4

    /// Сайт открыт, только если ответили все `requests` попыток (как в blockcheck: каждый из повторов должен пройти).
    nonisolated static func outcomeMajority(_ site: String, port: Int, timeout: TimeInterval, requests: Int) async -> (String, Outcome) {
        var got: [Outcome] = []
        for _ in 0..<max(1, requests) { got.append(await outcome(site, port: port, timeout: timeout)) }
        if got.allSatisfy({ $0 == .open }) { return (site, .open) }
        // Иначе — самая частая причина отказа; при равенстве «не разрешается».
        let closed = got.filter { $0 == .closed }.count, unresolved = got.filter { $0 == .unresolved }.count
        return (site, unresolved >= closed ? .unresolved : .closed)
    }

    /// Сайт открыт, только если ответили все попытки.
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
        // Порт движка — только в настройке прокси; сам сайт открывается на своём порту (80), как curl в blockcheck.
        guard let url = URL(string: "http://\(named)/"), let p = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return false }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = timeout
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

    // MARK: - диагностика 0.8.6 (порт `DpiProbe` с Android: tlsHandshake / ipSubstitution)

    /// Сколько адресов закрытого домена проверяем в подмене IP (у blockcheck2 — все; как `DpiProbe.SUBSTITUTION_IPS`).
    nonisolated static let substitutionIps = 4

    nonisolated static func isIpLiteral(_ host: String) -> Bool { host.contains(":") || host.allSatisfy { $0.isNumber || $0 == "." } }

    /// Рукопожатие TLS напрямую, без движка (`curl` без прокси в blockcheck2). [version] — принудительная версия протокола
    /// (`--tlsv1.2 --tls-max 1.2`, blockcheck.sh:735-752); nil — по договорённости. Ограничение версии — теми же функциями,
    /// что и в `TgWsServer.swift` (имена `*_tls_method` в iOS SDK отсутствуют).
    /// При [connectIp] соединение идёт к этому адресу, а имя сайта (SNI) остаётся [host] — `curl_with_subst_ip`, `--connect-to` (649-664).
    /// «Открыто» — рукопожатие завершено (состояние `ready`); таймаут, сброс или отказ — закрыто.
    nonisolated static func tlsDirect(host: String, port: Int, version: tls_protocol_version_t?, connectIp: String? = nil, timeout: TimeInterval) async -> Bool {
        guard let p = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return false }
        let tcp = NWProtocolTCP.Options()
        tcp.connectionTimeout = Int(max(1, timeout.rounded(.up)))
        let tls = NWProtocolTLS.Options()
        if let version {
            sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, version)
            sec_protocol_options_set_max_tls_protocol_version(tls.securityProtocolOptions, version)
        }
        if connectIp != nil && !isIpLiteral(host) { sec_protocol_options_set_tls_server_name(tls.securityProtocolOptions, host) }
        let conn = NWConnection(host: NWEndpoint.Host(connectIp ?? host), port: p, using: NWParameters(tls: tls, tcp: tcp))
        return await withCheckedContinuation { cont in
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

    /// `check_dpi_ip_block` (blockcheck.sh:1697-1727, «IP block tests (requires manual interpretation)») для сайтов, закрытых без обхода:
    ///  - «testing $blocked_dom on $unblocked_ip» (1716-1717) — закрытый домен (SNI) на адресе чистого. Открывается — блокировка не по имени,
    ///    а по IP или через DNS: стратегии, меняющие ClientHello, не помогут → `substituted`;
    ///  - «testing $UNBLOCKED_DOM on $blocked_ip» (1719-1723) — чистый домен на адресах закрытого. Если закрытый режется и на чужом адресе,
    ///    а чистый до этих адресов доходит — DPI блокирует по имени (SNI) → `sniBlock`.
    /// Первое условие blockcheck2 («testing $UNBLOCKED_DOM on it's original ip», 1708-1714) не выполнено — `skipped`
    /// («$UNBLOCKED_DOM is not available. skipping this test.», 1725).
    nonisolated static func ipSubstitution(_ closed: [(name: String, sites: [String])], cleanHost: String, timeout: TimeInterval) async
        -> (substituted: Set<String>, sniBlock: Set<String>, skipped: Bool) {
        let none: Set<String> = []
        let sites = closed.filter { !$0.sites.isEmpty }
        guard !sites.isEmpty else { return (none, none, false) }
        // Первое условие blockcheck2 — «testing $UNBLOCKED_DOM on it's original ip» (1708-1714); иначе «$UNBLOCKED_DOM is not available. skipping this test.» (1725).
        guard let cleanName = Self.host(cleanHost), let cleanPort = Self.port(cleanHost) else { return (none, none, true) }
        let cleanIps = await Self.resolve(cleanName)
        guard let clean = cleanIps.first,
              await Self.tlsDirect(host: cleanName, port: cleanPort, version: nil, connectIp: clean.text, timeout: timeout) else {
            return (none, none, true)
        }
        var substituted: Set<String> = [], sni: Set<String> = []
        await withTaskGroup(of: (String, [(Bool, Bool)]).self) { tg in
            for g in sites {
                tg.addTask {
                    var states: [(Bool, Bool)] = []
                    for s in g.sites {
                        guard let h = Self.host(s), let dport = Self.port(s) else { continue }
                        let onClean = await Self.tlsDirect(host: h, port: dport, version: nil, connectIp: clean.text, timeout: timeout)
                        let ips = await Self.resolve(h)
                        var reaches = false
                        for ip in ips.prefix(Self.substitutionIps) where !reaches {
                            reaches = await Self.tlsDirect(host: cleanName, port: cleanPort, version: nil, connectIp: ip.text, timeout: timeout)
                        }
                        states.append((onClean, reaches))
                    }
                    return (g.name, states)
                }
            }
            for await (name, states) in tg {
                if states.contains(where: { $0.0 }) { substituted.insert(name) }
                if !states.isEmpty && !states.contains(where: { $0.0 }) && states.contains(where: { $0.1 }) { sni.insert(name) }
            }
        }
        return (substituted, sni, false)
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
