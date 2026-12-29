#if canImport(SlipstreamNative)
import Foundation
import HydraKit
import Network
import SlipstreamNative

/// In-process Slipstream client (0.8.7): статическая библиотека SlipstreamNative (upstream v0.1.1 + патч
/// scripts/slipstream-hydra-mobile.patch) внутри Packet Tunnel — дочерние процессы в расширении запрещены.
/// Как `TrustTunnelRunner`: клиент открывает только петлевой TCP-слушатель `127.0.0.1:<port>`, sing-box
/// говорит SOCKS5 через него с сервером за туннелем; системным TUN владеет sing-box, packetFlow не используется.
///
/// Клиент — прозрачный форвардер: порт слушателя открыт с первого мгновения, даже без сервера, поэтому
/// готовность — ответ SOCKS5 на том конце (`05 01 00` → `05 xx`), до `SlipstreamRuntime.readyTimeout`.
///
/// Весь файл под `canImport`: без подключённого SlipstreamNative.xcframework расширение собирается как раньше.
final class SlipstreamRunner {
    enum RunnerError: LocalizedError {
        case invalidPort
        case physicalInterfaceTimeout
        case startRejected(Int32)
        case stopped
        case readinessTimeout
        case clientLeft

        var errorDescription: String? {
            switch self {
            case .invalidPort: "Slipstream: некорректный порт слушателя"
            case .physicalInterfaceTimeout: "Slipstream: физический wifi/cellular/wired интерфейс не найден"
            case .startRejected(let code): "Slipstream: клиент не запустился (код \(code))"
            case .stopped: "Slipstream: запуск отменён"
            case .readinessTimeout: "Slipstream: туннель не ответил за отведённое время (сервер недоступен?)"
            case .clientLeft: "Slipstream: клиент завершил работу"
            }
        }
    }

    private let lock = NSLock()
    /// Нативные start/stop/state — только здесь и по очереди: библиотека держит одного клиента на процесс.
    private let nativeQueue = DispatchQueue(label: "ru.gidravpn.hydra.slipstream.native")
    private let networkQueue = DispatchQueue(label: "ru.gidravpn.hydra.slipstream.network")
    private let probeQueue = DispatchQueue(label: "ru.gidravpn.hydra.slipstream.probe")
    private let log: (String) -> Void
    private let onFailure: (String) -> Void

    /// true, пока идёт запуск (первый или после смены интерфейса) и ожидается continuation интерфейса.
    private var starting = false
    /// true, когда клиент запущен и SOCKS5 за туннелем ответил.
    private var running = false
    /// Перезапуск после смены физического интерфейса: клиент остановлен, запуск идёт заново.
    private var restarting = false
    private var profile: ServerProfile?
    private var listenPort = 0
    private var interfaceIndex: UInt32 = 0
    private var pathMonitor: NWPathMonitor?
    private var pathContinuation: CheckedContinuation<UInt32, Error>?
    private var pathTimeoutTask: Task<Void, Never>?
    private var watchdogTask: Task<Void, Never>?

    init(log: @escaping (String) -> Void, onFailure: @escaping (String) -> Void) {
        self.log = log
        self.onFailure = onFailure
    }

    /// Возвращается, когда SOCKS5 за туннелем ответил на приветствие.
    func start(profile: ServerProfile, port: Int, timeout: TimeInterval = SlipstreamRuntime.readyTimeout) async throws {
        guard UInt16(exactly: port) != nil, port > 0 else { throw RunnerError.invalidPort }
        _ = try SlipstreamRuntime.args(profile, listenPort: port)
        lock.lock()
        guard !starting, !running else {
            lock.unlock()
            throw RunnerError.stopped
        }
        starting = true
        self.profile = profile
        listenPort = port
        lock.unlock()
        do {
            try await launch(timeout: timeout)
            log("Slipstream: туннель готов, SOCKS5 127.0.0.1:\(port)")
        } catch {
            stop()
            throw error
        }
    }

    /// Идемпотентно; безопасен из failed-start, stopTunnel и fatal callback.
    func stop() {
        lock.lock()
        starting = false
        running = false
        restarting = false
        profile = nil
        let monitor = pathMonitor
        pathMonitor = nil
        let pathWait = pathContinuation
        pathContinuation = nil
        let pathTimeout = pathTimeoutTask
        pathTimeoutTask = nil
        let watchdog = watchdogTask
        watchdogTask = nil
        lock.unlock()

        pathWait?.resume(throwing: RunnerError.stopped)
        pathTimeout?.cancel()
        watchdog?.cancel()
        monitor?.cancel()
        stopNative()
    }

    // MARK: - запуск и перезапуск

    /// Ожидает физический интерфейс, запускает клиент и ждёт SOCKS5-приветствия. Вызывается при старте
    /// и после смены интерфейса (QUIC-сокет привязан к старому — клиент перезапускается на том же порту,
    /// sing-box продолжает ходить к тому же слушателю).
    private func launch(timeout: TimeInterval) async throws {
        let index = try await physicalInterface(timeout: min(10, timeout))
        let args = try launchArgs(interface: index)
        let code = nativeStart(args)
        guard code == 0 else { throw RunnerError.startRejected(code) }
        log("Slipstream: клиент запущен, SOCKS5 127.0.0.1:\(args.listenPort) (интерфейс \(index))")
        try await waitUntilReady(timeout: timeout)
        lock.lock()
        starting = false
        running = true
        restarting = false
        lock.unlock()
        startWatchdog()
    }

    private func launchArgs(interface index: UInt32) throws -> SlipstreamRuntime.Args {
        lock.lock()
        let profile = self.profile
        let port = listenPort
        interfaceIndex = index
        lock.unlock()
        guard let profile else { throw RunnerError.stopped }
        var args = try SlipstreamRuntime.args(profile, listenPort: port)
        args.boundInterfaceIndex = index
        return args
    }

    /// Смена физического интерфейса (wifi ↔ cellular): клиент перезапускается, туннель не рвётся.
    /// Изменение во время уже идущего перезапуска не запускает второй: запускаемый клиент возьмёт индекс
    /// из `currentPath` монитора (physicalInterface читает его заново), поэтому достаточно одного цикла.
    private func scheduleRestart() {
        lock.lock()
        guard running, !restarting else {
            lock.unlock()
            return
        }
        restarting = true
        starting = true
        running = false
        lock.unlock()
        Task.detached(priority: .userInitiated) { [weak self] in
            guard let self else { return }
            self.stopNative()
            do {
                self.log("Slipstream: сменился сетевой интерфейс — клиент перезапускается")
                try await self.launch(timeout: SlipstreamRuntime.readyTimeout)
            } catch {
                self.failRunning(error)
            }
        }
    }

    /// Пока туннель работает, клиент может завершить поток (сервер закрыл соединение): помечаем это как отказ.
    private func startWatchdog() {
        let task = Task.detached(priority: .utility) { [weak self] in
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 5_000_000_000) } catch { return }
                guard let self, self.clientLeft() else { return }
                self.failRunning(RunnerError.clientLeft)
                return
            }
        }
        lock.lock()
        let keep = running
        if keep { watchdogTask = task }
        lock.unlock()
        if !keep { task.cancel() }
    }

    private func clientLeft() -> Bool {
        lock.lock()
        let active = running && !restarting
        lock.unlock()
        return active && nativeState() == HYDRA_SLIPSTREAM_FINISHED
    }

    private func failRunning(_ error: Error) {
        lock.lock()
        let wasRunning = running || restarting
        starting = false
        running = false
        restarting = false
        profile = nil
        let monitor = pathMonitor
        pathMonitor = nil
        let watchdog = watchdogTask
        watchdogTask = nil
        lock.unlock()
        monitor?.cancel()
        watchdog?.cancel()
        stopNative()
        if wasRunning { onFailure(error.localizedDescription) }
    }

    // MARK: - интерфейс

    private func physicalInterface(timeout: TimeInterval) async throws -> UInt32 {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<UInt32, Error>) in
            // Таймаут регистрируется до любого разбора пути: handlePath/currentPath синхронно завершает
            // ожидание и должен увидеть задачу в pathTimeoutTask, иначе поздний таймаут упадёт на чужой continuation.
            let timeoutTask = Task { [weak self] in
                do { try await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000)) } catch { return }
                self?.failPhysicalInterfaceWait()
            }
            lock.lock()
            guard starting, pathContinuation == nil else {
                let stale = pathTimeoutTask
                pathTimeoutTask = nil
                lock.unlock()
                timeoutTask.cancel()
                stale?.cancel()
                continuation.resume(throwing: RunnerError.stopped)
                return
            }
            pathContinuation = continuation
            pathTimeoutTask = timeoutTask
            var monitor = pathMonitor
            if monitor == nil {
                monitor = NWPathMonitor()
                pathMonitor = monitor
            }
            lock.unlock()

            monitor?.pathUpdateHandler = { [weak self] path in self?.handlePath(path) }
            if let monitor {
                monitor.start(queue: networkQueue)
                let current = monitor.currentPath
                if current.status != .requiresConnection { handlePath(current) }
            }
        }
    }

    private func failPhysicalInterfaceWait() {
        lock.lock()
        let continuation = pathContinuation
        pathContinuation = nil
        pathTimeoutTask = nil
        lock.unlock()
        continuation?.resume(throwing: RunnerError.physicalInterfaceTimeout)
    }

    private func handlePath(_ path: Network.NWPath) {
        guard let index = Self.physicalInterfaceIndex(path) else { return }
        lock.lock()
        let changed = interfaceIndex != index
        interfaceIndex = index
        let wait = pathContinuation
        pathContinuation = nil
        let pathTimeout = pathTimeoutTask
        pathTimeoutTask = nil
        // Смена интерфейса во время перезапуска тоже учитывается: иначе клиент поднялся бы на старом индексе.
        let restart = (running || restarting) && changed
        lock.unlock()

        pathTimeout?.cancel()
        wait?.resume(returning: index)
        if restart { scheduleRestart() }
    }

    /// Только реальный физический транспорт. utun, loopback и VPN-интерфейсы не выбираются.
    /// Обычный for-in (без `first { }`): WMO Swift 5.10 не решал тип замыкания в этом таргете (см. TrustTunnelRunner).
    private static func physicalInterfaceIndex(_ path: Network.NWPath) -> UInt32? {
        guard path.status == .satisfied else { return nil }
        for interface in path.availableInterfaces {
            if interface.index > 0 && !interface.name.hasPrefix("utun") && !interface.name.hasPrefix("lo") {
                switch interface.type {
                case .wifi, .cellular, .wiredEthernet:
                    return UInt32(interface.index)
                default:
                    break
                }
            }
        }
        return nil
    }

    // MARK: - готовность

    private func waitUntilReady(timeout: TimeInterval) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            lock.lock()
            let cancelled = !starting
            lock.unlock()
            if cancelled { throw RunnerError.stopped }
            if nativeState() == HYDRA_SLIPSTREAM_FINISHED { throw RunnerError.clientLeft }
            if await probeOnce(port: listenPort) { return }
            do { try await Task.sleep(nanoseconds: 300_000_000) } catch { throw RunnerError.stopped }
        }
        throw RunnerError.readinessTimeout
    }

    /// SOCKS5-приветствие через туннель: `05 01 00` → ответ, начинающийся с `05`. Одна попытка — не дольше
    /// `SlipstreamRuntime.probeReadTimeout`: ответ идёт через DNS-обмены.
    private func probeOnce(port: Int) async -> Bool {
        guard let endpoint = NWEndpoint.Port(rawValue: UInt16(port)) else { return false }
        return await withCheckedContinuation { continuation in
            let completion = SlipstreamProbeCompletion(continuation)
            let connection = NWConnection(host: "127.0.0.1", port: endpoint, using: .tcp)
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    connection.send(content: Data([5, 1, 0]), completion: .contentProcessed { _ in })
                    connection.receive(minimumIncompleteLength: 2, maximumLength: 2) { data, _, _, error in
                        completion.resume(error == nil && data?.first == 5)
                        connection.cancel()
                    }
                case .failed:
                    completion.resume(false)
                    connection.cancel()
                case .cancelled:
                    completion.resume(false)
                default:
                    break
                }
            }
            connection.start(queue: probeQueue)
            probeQueue.asyncAfter(deadline: .now() + SlipstreamRuntime.probeReadTimeout) {
                completion.resume(false)
                connection.cancel()
            }
        }
    }

    // MARK: - нативная библиотека

    /// Обёртка копирует строки (домен, резолверы, cc) до возврата — свои буферы освобождаем сразу.
    private func nativeStart(_ a: SlipstreamRuntime.Args) -> Int32 {
        nativeQueue.sync {
            var resolverBuffers: [UnsafeMutablePointer<CChar>] = []
            var resolvers: [UnsafePointer<CChar>?] = []
            for text in a.resolvers {
                let buffer = strdup(text)
                if let buffer {
                    resolverBuffers.append(buffer)
                    resolvers.append(UnsafePointer(buffer))
                } else {
                    resolvers.append(nil)
                }
            }
            defer { for buffer in resolverBuffers { free(buffer) } }
            guard let domain = strdup(a.domain), let cc = strdup(a.congestionControl) else { return 1 }
            defer { free(domain); free(cc) }
            var params = hydra_slipstream_params()
            params.listen_port = UInt16(a.listenPort)
            params.domain = UnsafePointer(domain)
            params.congestion_control = UnsafePointer(cc)
            params.keep_alive_interval_ms = Int32(a.keepAliveMs)
            params.bound_interface_index = a.boundInterfaceIndex
            params.resolver_count = resolvers.count
            let code: Int32 = resolvers.withUnsafeBufferPointer { buffer -> Int32 in
                params.resolvers = buffer.baseAddress
                return hydra_slipstream_start(&params)
            }
            return code
        }
    }

    private func stopNative() {
        nativeQueue.sync { hydra_slipstream_stop() }
    }

    private func nativeState() -> Int32 {
        nativeQueue.sync { hydra_slipstream_state() }
    }
}

/// NWConnection может завершиться одновременно по timeout/failed/cancelled; continuation резюмируется один раз.
private final class SlipstreamProbeCompletion: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<Bool, Never>?

    init(_ continuation: CheckedContinuation<Bool, Never>) { self.continuation = continuation }

    func resume(_ value: Bool) {
        lock.lock()
        let continuation = self.continuation
        self.continuation = nil
        lock.unlock()
        continuation?.resume(returning: value)
    }
}
#endif
