import Foundation
import HydraKit
import Libbox
import NetworkExtension

/// Network Extension Hydra (Фаза 12) — аналог HydraVpnService на Android. Конфиг sing-box
/// собирается здесь же, из общего состояния в App Group: выбранный сервер, маршрутизация,
/// geo-базы из бандла. Поднимает Libbox, пишет журнал в App Group для экрана «Логи».
final class PacketTunnelProvider: NEPacketTunnelProvider {
    private let store = HydraStore.shared()
    private var commandServer: LibboxCommandServer?
    /// Telegram через WebSocket (0.7.20): локальный SOCKS5, живёт столько же, сколько туннель.
    private var tgWs: TgWsServer?
    /// Журнал клиента WDTT → общий журнал (0.8.6).
    private var wdttLogTimer: Timer?
    private var wdttLogSeen = 0
    private var wdttLogTail = ""
    private var tgWsSession = TelegramProxyRuntime.Session()
    /// Блокировка рекламы (0.8.7): факт «правило в конфиге сессии» для экрана в приложении.
    private var adBlockSession = AdBlockRuntime.Session()
    /// In-process TrustTunnel (AutoSetup + SOCKS), не использует packetFlow.
    private var trustTunnel: TrustTunnelRunner?
    #if canImport(SlipstreamNative)
    /// In-process Slipstream (0.8.7): статическая библиотека в расширении, sing-box ходит к его слушателю мостом.
    private var slipstream: SlipstreamRunner?
    #endif
    // Native callbacks только ставят async-событие, поэтому reentrant cleanup больше не нужен.
    private let cleanupLock = NSLock()
    // Глобальные sidecar stop не должны пересекаться с final rollback или подготовкой новой сессии.
    private let cleanupExecutionLock = NSLock()
    private let startGate = DispatchSemaphore(value: 1)
    private var nextSessionID: UInt64 = 0
    private var activeSessionID: UInt64?
    private var pendingStopSessionID: UInt64?
    private var tunnelCleanedUp = true
    private var platform: TunnelPlatformInterface?

    override func startTunnel(options: [String: NSObject]?) async throws {
        let session = prepareForStart()
        var started = false
        // Failed start всегда завершается последним snapshot cleanup: ранний stop мог предшествовать поздним sidecar.
        defer {
            if !started { cleanupTunnel(session: session, final: true) }
            startGate.signal()
        }
        store.appendLog("Туннель: запуск")
        var setupError: NSError?
        let setup = LibboxSetupOptions()
        setup.basePath = store.directory.path
        setup.workingPath = store.directory.appendingPathComponent("work", isDirectory: true).path
        setup.tempPath = FileManager.default.temporaryDirectory.path
        setup.logMaxLines = 300
        // На iOS лимит памяти Network Extension теперь обслуживает oom-killer libbox.
        setup.oomKillerEnabled = true
        try? FileManager.default.createDirectory(atPath: setup.workingPath, withIntermediateDirectories: true)
        LibboxSetup(setup, &setupError)
        if let setupError { throw fail("настройка libbox: \(setupError.localizedDescription)") }

        let state = store.load()
        let serverId = (options?["serverId"] as? NSNumber)?.int64Value ?? state.app.lastServerId
        guard let server = state.servers.first(where: { $0.id == serverId }) ?? state.selectedServer else {
            throw fail("сервер не выбран")
        }
        let engine = server.serverProtocol?.engine
        guard engine == .singBox || engine == .socksBridge || engine == .byeDpi else {
            throw fail("\(server.serverProtocol?.displayName ?? server.protocolId): протокол пока не поддерживается на iOS")
        }
        // detour на loopback SOCKS не заставляет независимый native sidecar идти через предыдущий узел.
        // Не запускаем такой sidecar вообще: иначе endpoint успеет выйти напрямую до проверки конфига.
        guard viaOf(server) == nil || engine == .singBox else {
            throw fail("Маршрутизация: цепочка для \(server.serverProtocol?.displayName ?? server.protocolId) не поддерживается на iOS")
        }

        var o = SingBoxConfigBuilder.Options()
        let hotspot = HotspotSettings(enabled: state.app.hotspotEnabled, port: state.app.hotspotPort,
                                      username: state.app.hotspotUser, password: state.app.hotspotPassword)
        do { try hotspot.validate() }
        catch { throw fail("Хотспот-прокси: \(error.localizedDescription)") }
        o.hotspot = hotspot
        if server.serverProtocol == .trusttunnel {
            // Сначала ждём upstream connected И listener; только затем разрешаем sing-box SOCKS outbound.
            let runner = TrustTunnelRunner(log: { [store] in store.appendLog($0) }, onFailure: { [weak self] in
                self?.trustTunnelFailed($0, session: session)
            })
            cleanupLock.lock()
            let publishCancelled = !isSessionActiveLocked(session)
            if !publishCancelled { trustTunnel = runner }
            cleanupLock.unlock()
            guard !publishCancelled else {
                runner.stop()
                throw fail("TrustTunnel: туннель отменён до запуска")
            }
            do {
                try await runner.start(profile: server, port: Self.trustTunnelPort)
            } catch {
                // 0.8.5-rc1: ошибки runner уже начинаются с «TrustTunnel: » — префикс дублировался.
                let reason = error.localizedDescription
                throw fail(reason.hasPrefix("TrustTunnel: ") ? reason : "TrustTunnel: \(reason)")
            }
            guard isSessionActive(session) else {
                throw fail("TrustTunnel: отключён во время запуска")
            }
            o.socksBridgePort = Self.trustTunnelPort
        } else if engine == .socksBridge {
            if server.serverProtocol == .slipstream {
                // 0.8.7: клиент Slipstream — внутри расширения (статическая библиотека SlipstreamNative);
                // до готовности SOCKS5 за туннелем sing-box не стартует.
                o.socksBridgePort = try await startSlipstream(server, session: session)
            } else if server.serverProtocol == .wdtt {
                // 0.8.6: клиент WDTT — внутри расширения (пакет hydrawdtt); до готовности он регистрирует гостя VK Teams.
                try await startWdtt(server, session: session)
                o.socksBridgePort = WdttRunner.port
            } else {
                // 0.7.10: клиент olcRTC / OpenFlux — внутри этого же расширения, sing-box ходит к нему мостом.
                try startBridgeClient(server, port: Self.bridgePort)
                o.socksBridgePort = Self.bridgePort
            }
        }
        if engine == .byeDpi {
            // Профиль «Обход DPI»: движок профиля (extra.engine — ByeDPI или SpoofDPI) — основной клиент,
            // sing-box ходит к нему мостом (tun → socks → интернет напрямую).
            let dpi = DpiEngine.of(server)
            let strategy = (server.extraObject["strategy"] as? String) ?? ""
            do {
                try dpi.runner.start(args: DpiArgs.build(strategy, port: Self.byeDpiPort, sni: state.routing.routes?.dpi.fakeSni ?? DpiStrategies.fakeSni, engine: dpi),
                                     port: Self.byeDpiPort)
            } catch { throw fail(error.localizedDescription) }   // ошибки движка уже начинаются с его имени
            store.appendLog("\(dpi.label): запущен, SOCKS5 127.0.0.1:\(Self.byeDpiPort)")
            o.socksBridgePort = Self.byeDpiPort
        }
        o.routing = state.routing
        o.geo = geoCountries(state.routing)
        let config = try buildConfig(server, o, state: state, engine: engine, session: session)
        store.appendLog("Подключение к \(server.address)… (sing-box \(LibboxVersion()))")

        // Каждая сессия получает собственный handler: поздний serviceStop старого server не отменит новую сессию.
        let sessionPlatform = TunnelPlatformInterface(self, session: session)
        var serverError: NSError?
        let createdServer = LibboxNewCommandServer(sessionPlatform, sessionPlatform, &serverError)
        if let serverError {
            throw fail("создание командного сервера: \(serverError.localizedDescription)")
        }
        guard let server0 = createdServer else {
            throw fail("создание командного сервера: неизвестная ошибка")
        }
        cleanupLock.lock()
        guard isSessionActiveLocked(session) else {
            cleanupLock.unlock()
            server0.close()
            sessionPlatform.reset()
            throw fail("запуск отменён до старта sing-box")
        }
        commandServer = server0
        platform = sessionPlatform
        cleanupLock.unlock()

        // start/reload и close сериализованы operation lock; cleanupLock native start не удерживается.
        cleanupExecutionLock.lock()
        defer { cleanupExecutionLock.unlock() }
        // Cleanup мог закрыть server сразу после publication, до получения operation lock этим запуском.
        guard isSessionActive(session) else {
            throw fail("запуск отменён до старта sing-box")
        }
        do { try server0.start() }
        catch { throw fail("запуск: \(error.localizedDescription)") }
        // serviceClosed синхронно выставляет pending stop, поэтому reload после stop не выполняется.
        guard isSessionActive(session) else {
            throw fail("запуск отменён во время старта sing-box")
        }
        do { try server0.startOrReloadService(config, options: LibboxOverrideOptions()) }
        catch { throw fail("запуск: \(error.localizedDescription)") }
        cleanupLock.lock()
        guard isSessionActiveLocked(session) else {
            cleanupLock.unlock()
            throw fail("запуск отменён во время старта sing-box")
        }
        started = true
        cleanupLock.unlock()
        store.appendLog("Подключено: \(ServerLocation.label(server))")
    }

    override func stopTunnel(with reason: NEProviderStopReason) async {
        store.appendLog("Туннель: остановка (\(reason.rawValue))")
        cleanupLock.lock()
        let session = activeSessionID
        cleanupLock.unlock()
        if let session { cleanupTunnel(session: session) }
    }

    override func sleep() async {
        trustTunnel?.notifySleep()
        commandServer?.pause()
    }
    // Wake() в libbox 1.14 на iOS не снимает pause: wakeNow() сохраняет реальное пробуждение.
    override func wake() {
        trustTunnel?.notifyWake()
        commandServer?.wakeNow()
    }

    /// Сообщения от приложения: пока только «пинг» статистики.
    override func handleAppMessage(_ messageData: Data) async -> Data? { messageData }

    func log(_ line: String) { store.appendLog(line) }

    /// Native callback синхронно фиксирует stop, но close/cancel выполняются только async вне native стека.
    func serviceClosed(session: UInt64) {
        cleanupLock.lock()
        if activeSessionID == session && !tunnelCleanedUp {
            pendingStopSessionID = session
        }
        cleanupLock.unlock()
        DispatchQueue.global().async { [weak self] in
            self?.handleServiceClosed(session: session)
        }
    }

    /// Отдельный loopback-порт, чтобы не конфликтовать с olcRTC/OpenFlux и ByeDPI.
    private static let trustTunnelPort = 10811
    /// Локальный SOCKS5 клиента olcRTC / OpenFlux (тот же, что у OlcRtcCore на Android).
    private static let bridgePort = 10809
    /// SOCKS5 движка профиля «Обход DPI» (ByeDPI или SpoofDPI, как ByeDpiCore на Android).
    private static let byeDpiPort = DpiSettings.defaultPort + 2

    /// Конфиг sing-box с планом маршрутизации (0.7.13): правила, группы, цепочки, обход DPI, скачанные geo-базы.
    private func buildConfig(_ server: ServerProfile, _ o: SingBoxConfigBuilder.Options, state: HydraState, engine: Engine?, session: UInt64) throws -> String {
        let cfg = state.routing.routeConfig
        // На iOS нет правил по приложениям и процессам (система не сообщает, какое приложение открыло соединение).
        let kinds = Set(RouteKind.allCases).subtracting([.app, .process])
        let fragment = state.routing.tlsFragment
        var plan = RoutePlanFactory.build(cfg, profile: server, supported: kinds,
                                          lookup: { id in state.servers.first { $0.id == id } },
                                          nodeOutbound: { p, tag in
                                              let n = SingBoxConfigBuilder.nodeOutbound(p, tag, fragment: fragment)
                                              if n == nil { self.store.appendLog("Маршрутизация: «\(p.name)» нельзя использовать как выход на iOS (нужен протокол sing-box)") }
                                              return n
                                          })
        if plan.needsDpi {
            // Движок маршрутизации — свой (`RouteConfig.dpi.engine`); в процессе один экземпляр каждого движка, поэтому
            // конфликт только с профилем «Обход DPI» на том же движке. Обязательный маршрут нельзя молча исключить.
            let dpi = plan.dpi.engine
            if engine == .byeDpi && DpiEngine.of(server) == dpi {
                throw fail("Маршрутизация: обязательный \(dpi.label) недоступен — профиль «Обход DPI» уже использует этот движок")
            }
            do {
                try dpi.runner.start(args: DpiArgs.build(plan.dpi.strategy, port: plan.dpi.port, sni: plan.dpi.fakeSni, engine: dpi), port: plan.dpi.port)
                store.appendLog("\(dpi.label): запущен (\(plan.dpi.strategy))")
            } catch {
                throw fail("Маршрутизация: обязательный \(dpi.label) не запущен — \(error.localizedDescription)")
            }
        }
        if plan.needsTgWs {
            // 0.7.20: Telegram через WebSocket - внутри расширения (подпроцессы iOS запрещает, как и для ByeDPI).
            let tg = TgWsServer { [store] in store.appendLog($0) }
            var endpoints: TelegramProxyEndpoints?
            do {
                try tg.start(port: UInt16(RouteTarget.tgwsPort))
                // MTProto-прокси рядом со SOCKS5: ошибка порта - не повод отказываться от TG WS.
                var mtProtoPort: Int?
                do {
                    try tg.startMtProto(port: UInt16(RouteTarget.tgwsMtPort))
                    mtProtoPort = RouteTarget.tgwsMtPort
                } catch { store.appendLog("TG WS: MTProto-прокси не запущен (\(error.localizedDescription)) - работает только SOCKS5") }
                endpoints = TelegramProxyEndpoints(mtProtoPort: mtProtoPort, socksPort: RouteTarget.tgwsPort)
            } catch {
                TelegramProxyRuntime.clear(session: tgWsSession, store: store)
                store.appendLog("TG WS: не запущен (\(error.localizedDescription)) - продолжаем без него")
                tg.stop()
                plan = try plan.withoutTgWs()
            }
            if let endpoints {
                // Cleanup мог уже снять старую сессию: listener нельзя опубликовать после её отмены.
                cleanupLock.lock()
                let publish = isSessionActiveLocked(session)
                if publish {
                    tgWs = tg
                    TelegramProxyRuntime.publish(endpoints, session: tgWsSession, store: store)
                }
                cleanupLock.unlock()
                guard publish else {
                    tg.stop()
                    throw fail("запуск отменён во время запуска TG WS")
                }
            }
        }
        let geoStore = GeoStore(directory: store.geoDirectory)
        let geoPath: (RouteKind, String) -> String? = { kind, name in
            let gk: GeoKind = kind == .geosite ? .site : .ip
            return Self.geoFile(gk, name, geoStore)
        }
        do {
            // Блокировка рекламы (0.8.7): правило попадает в конфиг только при включённом переключателе и читаемом списке;
            // факт публикуем приложению, чтобы экран не показывал «работает» по одному переключателю.
            var adBlock = false
            if state.routing.adblock {
                if let d = AdGuardDnsFilter.shippedDomains() { o.adBlockDomains = d; adBlock = true }
                else { store.appendLog("Блокировка рекламы: список не читается из этой сборки — правила не добавлены") }
            }
            AdBlockRuntime.publish(active: adBlock, session: adBlockSession, store: store)
            let r = try SingBoxConfigBuilder.buildJSON(server, o, plan: plan, geoPath: geoPath)
            r.warnings.forEach { store.appendLog("Маршрутизация: \($0)") }
            return r.json
        } catch { throw fail(error.localizedDescription) }
    }

    /// База: сначала скачанная (App Group), потом вшитая в бандл расширения.
    private static func geoFile(_ kind: GeoKind, _ name: String, _ store: GeoStore) -> String? {
        if let u = store.resolve(kind, name) { return u.path }
        let p = Bundle.main.bundleURL.appendingPathComponent("\(kind.rawValue)/\(name).srs").path
        return FileManager.default.fileExists(atPath: p) ? p : nil
    }

    /// Поднимает клиент olcRTC или OpenFlux (Libbox.xcframework, пакеты hydraolc/hydraflux — ios/Bridge).
    private func startBridgeClient(_ s: ServerProfile, port: Int) throws {
        let extra = s.extraObject
        func str(_ k: String) -> String { (extra[k] as? String) ?? "" }
        var err: NSError?
        switch s.serverProtocol {
        case .olcrtc:
            let provider = str("provider").isEmpty ? "telemost" : str("provider")
            let transport = s.transport.isEmpty ? "datachannel" : s.transport
            store.appendLog("olcRTC: подключение к комнате (\(provider), \(transport))…")
            // Как на Android: явный резолвер — системного у Go-клиента в расширении может не оказаться.
            _ = HydraolcStart(provider, transport, s.address, s.uuidOrPassword, "1.1.1.1:53", port, 30_000, &err)
            if let err { throw fail("olcRTC: \(err.localizedDescription)") }
        case .openflux:
            if let specs = OpenFluxSession.specsJSON(extra) {
                // Профиль из официальной ссылки openflux://v1/ — сессия из нескольких транспортов.
                store.appendLog("OpenFlux: сессия, транспортов — \(OpenFluxSession.count(extra))…")
                _ = HydrafluxStartSession(specs, s.uuidOrPassword, port, &err)
            } else {
                store.appendLog("OpenFlux: запуск транспорта \(s.transport)…")
                _ = HydrafluxStart(s.transport, s.address, s.uuidOrPassword, str("codec"), str("maxToken"), str("maxUid"), port, &err)
            }
            if let err {
                let tail = HydrafluxLogs().split(separator: "\n").suffix(3).joined(separator: " · ")
                throw fail("OpenFlux: \(err.localizedDescription)" + (tail.isEmpty ? "" : " (\(tail))"))
            }
        default:
            throw fail("\(s.protocolId): нет клиента-моста")
        }
        store.appendLog("\(s.serverProtocol?.displayName ?? s.protocolId): клиент запущен, SOCKS5 127.0.0.1:\(port)")
    }

    /// Поднимает клиент WDTT: SOCKS5 на петле (Libbox.xcframework, пакет hydrawdtt — ios/Bridge). Остановка или сбой
    /// другой сессии во время запуска не должны оставить клиент висеть.
    private func startWdtt(_ s: ServerProfile, session: UInt64) async throws {
        let cache = store.directory.appendingPathComponent(WdttArgs.cacheFileName).path
        store.appendLog("WDTT: регистрация гостя VK Teams и подключение к \(s.address)…")
        do {
            try await Task.detached(priority: .userInitiated) { try WdttRunner.shared.start(profile: s, cacheFile: cache) }.value
        } catch {
            WdttRunner.shared.stop()
            throw fail(error.localizedDescription)
        }
        guard isSessionActive(session) else {
            WdttRunner.shared.stop()
            throw fail("WDTT: туннель отменён во время запуска")
        }
        startWdttLogPump(session: session)
        store.appendLog("WDTT: клиент запущен, SOCKS5 127.0.0.1:\(WdttRunner.port)")
    }

    /// Журнал клиента — в общий журнал туннеля (вкладка WDTT читает его из App Group): только новые строки.
    private func startWdttLogPump(session: UInt64) {
        wdttLogSeen = 0
        wdttLogTail = ""
        wdttLogTimer?.invalidate()
        let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in
            guard let self, self.isSessionActive(session), WdttRunner.shared.isRunning else { return }
            self.pumpWdttLogs()
        }
        wdttLogTimer = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    /// Журнал клиента держит только последние 32 КБ: если буфер обрезался сверху, продолжением считается место,
    /// где кончается уже записанный хвост (иначе строка задваивается).
    private func pumpWdttLogs() {
        let logs = WdttRunner.shared.logs
        let seen = logs.utf16.index(logs.utf16.startIndex, offsetBy: min(wdttLogSeen, logs.utf16.count))
        var fresh: String = String(decoding: logs.utf16[seen...], as: UTF16.self)
        if wdttLogSeen > 0, fresh.isEmpty || !fresh.hasPrefix("\n") {
            let tail = wdttLogTail
            fresh = tail.isEmpty || !logs.contains(tail) ? logs : Self.textAfterLast(logs, tail)
        }
        for line in fresh.split(separator: "\n", omittingEmptySubsequences: true) { store.appendLog(String(line)) }
        wdttLogSeen = logs.utf16.count
        wdttLogTail = String(logs.suffix(64))
    }

    /// Текст после последнего вхождения `marker` (пусто, если его нет).
    private static func textAfterLast(_ text: String, _ marker: String) -> String {
        guard let r = text.range(of: marker, options: .backwards) else { return "" }
        return String(text[r.upperBound...])
    }

    private func prepareForStart() -> UInt64 {
        startGate.wait()
        // stopTunnel предыдущей сессии может ещё останавливать глобальные sidecar на другом потоке.
        cleanupExecutionLock.lock()
        cleanupLock.lock()
        nextSessionID += 1
        let session = nextSessionID
        activeSessionID = session
        pendingStopSessionID = nil
        tunnelCleanedUp = false
        commandServer = nil
        trustTunnel = nil
        tgWs = nil
        platform = nil
        #if canImport(SlipstreamNative)
        slipstream = nil
        #endif
        tgWsSession = TelegramProxyRuntime.Session()
        adBlockSession = AdBlockRuntime.Session()
        let proxySession = tgWsSession
        let adSession = adBlockSession
        cleanupLock.unlock()
        cleanupExecutionLock.unlock()
        // Новая сессия сразу становится владельцем даже пустого состояния: старая очистка уже не сможет его стереть.
        TelegramProxyRuntime.publish(TelegramProxyEndpoints(), session: proxySession, store: store)
        AdBlockRuntime.publish(active: false, session: adSession, store: store)
        return session
    }

    private func isSessionActive(_ session: UInt64) -> Bool {
        cleanupLock.lock()
        defer { cleanupLock.unlock() }
        return isSessionActiveLocked(session)
    }

    private func isSessionActiveLocked(_ session: UInt64) -> Bool {
        activeSessionID == session && !tunnelCleanedUp && pendingStopSessionID != session
    }

    /// Идемпотентный откат только своей сессии; final повторяет snapshot после раннего cleanup ради поздних sidecar.
    @discardableResult
    private func cleanupTunnel(session: UInt64, final: Bool = false) -> Bool {
        // Дожидаемся предыдущего cleanup целиком: его глобальные stop не должны выполняться уже в новой сессии.
        cleanupExecutionLock.lock()
        defer { cleanupExecutionLock.unlock() }
        cleanupLock.lock()
        guard activeSessionID == session else {
            cleanupLock.unlock()
            return false
        }
        let cancelledActiveSession = !tunnelCleanedUp
        guard cancelledActiveSession || final else {
            cleanupLock.unlock()
            return false
        }
        tunnelCleanedUp = true
        let server = commandServer
        commandServer = nil
        let trustTunnel = self.trustTunnel
        self.trustTunnel = nil
        #if canImport(SlipstreamNative)
        let slipstream = self.slipstream
        self.slipstream = nil
        #endif
        let tg = tgWs
        tgWs = nil
        let proxySession = tgWsSession
        let platform = self.platform
        self.platform = nil
        cleanupLock.unlock()

        if let server {
            do {
                try server.closeService()
            } catch {
                store.appendLog("Ошибка остановки sing-box: \(error.localizedDescription)")
            }
            server.close()
        }
        // Сначала sing-box прекращает новые SOCKS-сессии, затем выгружается нативный клиент.
        trustTunnel?.stop()
        #if canImport(SlipstreamNative)
        slipstream?.stop()
        #endif
        tg?.stop()
        TelegramProxyRuntime.clear(session: proxySession, store: store)
        AdBlockRuntime.clear(session: adBlockSession, store: store)
        HydraolcStop()
        HydrafluxStop()
        wdttLogTimer?.invalidate()
        wdttLogTimer = nil
        HydrawdttStop()
        ByeDpiRunner.shared.stop()
        SpoofDpiRunner.shared.stop()
        platform?.reset()
        return cancelledActiveSession
    }

    private func trustTunnelFailed(_ message: String, session: UInt64) {
        guard cleanupTunnel(session: session) else { return }
        store.appendLog("Ошибка: \(message)")
        cancelTunnelWithError(NSError(domain: "Hydra", code: 3,
            userInfo: [NSLocalizedDescriptionKey: "TrustTunnel disconnected"]))
    }

    #if canImport(SlipstreamNative)
    /// Поднимает клиент Slipstream и ждёт ответа SOCKS5 за туннелем. Остановка или сбой другой сессии во время
    /// запуска не должны оставить клиент висеть (как у TrustTunnel и WDTT). Возвращает порт петлевого слушателя.
    private func startSlipstream(_ s: ServerProfile, session: UInt64) async throws -> Int {
        let runner = SlipstreamRunner(log: { [store] in store.appendLog($0) }, onFailure: { [weak self] in
            self?.slipstreamFailed($0, session: session)
        })
        cleanupLock.lock()
        let publishCancelled = !isSessionActiveLocked(session)
        if !publishCancelled { slipstream = runner }
        cleanupLock.unlock()
        guard !publishCancelled else {
            runner.stop()
            throw fail("Slipstream: туннель отменён до запуска")
        }
        do {
            try await runner.start(profile: s, port: SlipstreamRuntime.port)
        } catch {
            // Ошибки runner уже начинаются с «Slipstream: » — префикс дублировался.
            let reason = error.localizedDescription
            throw fail(reason.hasPrefix("Slipstream: ") ? reason : "Slipstream: \(reason)")
        }
        guard isSessionActive(session) else {
            throw fail("Slipstream: отключён во время запуска")
        }
        return SlipstreamRuntime.port
    }

    private func slipstreamFailed(_ message: String, session: UInt64) {
        guard cleanupTunnel(session: session) else { return }
        store.appendLog("Ошибка: \(message)")
        cancelTunnelWithError(NSError(domain: "Hydra", code: 4,
            userInfo: [NSLocalizedDescriptionKey: "Slipstream disconnected"]))
    }
    #else
    /// Сборка без SlipstreamNative.xcframework: протокол скрыт (ServerProtocol.slipstream.engine == .notYetOnIOS),
    /// сюда попадают только изменённые вручную данные — честная ошибка вместо «нет клиента-моста».
    private func startSlipstream(_ s: ServerProfile, session: UInt64) async throws -> Int {
        throw fail("Slipstream: клиент не включён в эту сборку")
    }
    #endif

    private func handleServiceClosed(session: UInt64) {
        cleanupTunnel(session: session)
        cleanupLock.lock()
        // Final rollback мог выполнить cleanup раньше; pending marker всё равно даёт ровно один fatal cancel.
        let shouldCancel = activeSessionID == session && pendingStopSessionID == session
        if shouldCancel { pendingStopSessionID = nil }
        cleanupLock.unlock()
        guard shouldCancel else { return }
        store.appendLog("Ошибка: ядро sing-box остановилось")
        cancelTunnelWithError(NSError(domain: "Hydra", code: 2, userInfo: [NSLocalizedDescriptionKey: "sing-box stopped"]))
    }

    private func fail(_ message: String) -> NSError {
        store.appendLog("Ошибка: \(message)")
        return NSError(domain: "Hydra", code: 1, userInfo: [NSLocalizedDescriptionKey: message])
    }

    /// geo-базы (.srs) лежат в бандле расширения: папки geoip/ и geosite/ из Android-ассетов.
    private func geoCountries(_ r: RoutingSettings) -> [SingBoxConfigBuilder.GeoCountry] {
        guard r.geoMode != .off else { return [] }
        let geoStore = GeoStore(directory: store.geoDirectory)
        return r.geoCountries.sorted().compactMap { cc in
            guard let ip = Self.geoFile(.ip, cc, geoStore) else { return nil }
            return .init(code: cc, geoipPath: ip, geositePath: Self.geoFile(.site, cc, geoStore))
        }
    }
}
