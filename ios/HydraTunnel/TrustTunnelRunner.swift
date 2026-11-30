import Foundation
import HydraKit
import Network
import VpnClientFramework

/// In-process TrustTunnelClient v1.3.0: AutoSetup создаёт только локальный SOCKS5.
/// sing-box владеет системным TUN; этот runner не получает и не читает сетевые пакеты расширения.
final class TrustTunnelRunner {
    private enum RunnerError: LocalizedError {
        case invalidPort
        case physicalInterfaceTimeout
        case invalidConfiguration
        case startRejected
        case disconnectedDuringStart
        case invalidNativeState
        case readinessTimeout
        case stopped

        var errorDescription: String? {
            switch self {
            case .invalidPort: "TrustTunnel: некорректный SOCKS-порт"
            case .physicalInterfaceTimeout: "TrustTunnel: физический wifi/cellular/wired интерфейс не найден"
            case .invalidConfiguration: "TrustTunnel: нативный клиент отклонил конфигурацию"
            case .startRejected: "TrustTunnel: AutoSetup SOCKS не запустился"
            case .disconnectedDuringStart: "TrustTunnel: клиент отключился до готовности SOCKS"
            case .invalidNativeState: "TrustTunnel: неизвестное состояние нативного клиента"
            case .readinessTimeout: "TrustTunnel: таймаут ожидания connected и SOCKS listener"
            case .stopped: "TrustTunnel: запуск отменён"
            }
        }
    }

    private let lock = NSLock()
    private let stateQueue = DispatchQueue(label: "ru.gidravpn.hydra.trusttunnel.state")
    private let networkQueue = DispatchQueue(label: "ru.gidravpn.hydra.trusttunnel.network")
    private let probeQueue = DispatchQueue(label: "ru.gidravpn.hydra.trusttunnel.probe")
    private let log: (String) -> Void
    private let onFailure: (String) -> Void

    private var lifecycle = TrustTunnelLifecycle()
    private var client: VpnClient?
    private var pathMonitor: NWPathMonitor?
    private var lastPath: Network.NWPath?
    private var physicalInterfaceIndex: UInt32 = 0
    private var pathContinuation: CheckedContinuation<UInt32, Error>?
    private var startContinuation: CheckedContinuation<Void, Error>?
    private var pathTimeoutTask: Task<Void, Never>?
    private var startTimeoutTask: Task<Void, Never>?
    private var listenerTask: Task<Void, Never>?

    init(log: @escaping (String) -> Void, onFailure: @escaping (String) -> Void) {
        self.log = log
        self.onFailure = onFailure
    }

    /// Возвращается только после upstream `.connected` И успешного TCP connect к 127.0.0.1:port.
    /// Все ожидания — Swift continuations на независимых callback queue, без semaphore/deadlock.
    func start(profile: ServerProfile, port: Int, timeout: TimeInterval = 30) async throws {
        guard let socksPort = UInt16(exactly: port), socksPort > 0 else { throw RunnerError.invalidPort }
        lock.lock()
        lifecycle.begin()
        lock.unlock()

        do {
            _ = try await waitForPhysicalInterface(timeout: min(10, timeout))
            let config = TrustTunnelArgs.buildToml(profile: profile, socksPort: port)
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                lock.lock()
                // stopTunnel мог завершиться после await интерфейса, но до регистрации continuation.
                guard lifecycle.phase == .starting else {
                    lock.unlock()
                    continuation.resume(throwing: RunnerError.stopped)
                    return
                }
                startContinuation = continuation
                let native = VpnClient(config: config, connectionInfoHandler: { _ in
                    // ConnectionInfo содержит адреса назначения; в журнал Hydra его не копируем.
                }, stateChangeHandler: { [weak self] rawState in
                    guard let self else { return }
                    self.stateQueue.async { self.handleNativeState(Int(rawState)) }
                })
                client = native
                let index = physicalInterfaceIndex
                guard index != 0 else {
                    lock.unlock()
                    failStart(RunnerError.physicalInterfaceTimeout)
                    return
                }
                guard let native else {
                    lock.unlock()
                    failStart(RunnerError.invalidConfiguration)
                    return
                }
                native.setOutboundInterfaceIndex(index)
                log("TrustTunnel: запуск in-process AutoSetup, SOCKS5 127.0.0.1:\(port)")
                // startSocks и stop сериализованы: stopped native нельзя запустить повторно из гонки.
                let accepted = native.startSocks()
                lock.unlock()
                guard accepted else {
                    failStart(RunnerError.startRejected)
                    return
                }
                startReadinessTasks(port: socksPort, timeout: timeout)
            }
            log("TrustTunnel: connected, SOCKS5 listener готов")
        } catch {
            stop()
            throw error
        }
    }

    /// Идемпотентно; безопасно из failed-start defer, stopTunnel и fatal callback.
    func stop() {
        lock.lock()
        lifecycle.stop()
        let native = client
        client = nil
        let monitor = pathMonitor
        pathMonitor = nil
        lastPath = nil
        physicalInterfaceIndex = 0
        let pathWait = pathContinuation
        pathContinuation = nil
        let startWait = startContinuation
        startContinuation = nil
        let pathTimeout = pathTimeoutTask
        pathTimeoutTask = nil
        let startTimeout = startTimeoutTask
        startTimeoutTask = nil
        let listener = listenerTask
        listenerTask = nil
        lock.unlock()

        pathTimeout?.cancel()
        startTimeout?.cancel()
        listener?.cancel()
        monitor?.cancel()
        pathWait?.resume(throwing: RunnerError.stopped)
        startWait?.resume(throwing: RunnerError.stopped)
        if let native, !native.stop() { log("TrustTunnel: нативный disconnect вернул ошибку") }
    }

    func notifySleep() {
        lock.lock()
        let native = client
        lock.unlock()
        native?.notify_sleep()
    }

    func notifyWake() {
        lock.lock()
        let native = client
        lock.unlock()
        native?.notify_wake()
    }

    private func waitForPhysicalInterface(timeout: TimeInterval) async throws -> UInt32 {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<UInt32, Error>) in
            lock.lock()
            guard lifecycle.phase == .starting else {
                lock.unlock()
                continuation.resume(throwing: RunnerError.stopped)
                return
            }
            pathContinuation = continuation
            let monitor = NWPathMonitor()
            pathMonitor = monitor
            lock.unlock()

            monitor.pathUpdateHandler = { [weak self] path in self?.handlePath(path) }
            monitor.start(queue: networkQueue)
            let timeoutTask = Task { [weak self] in
                do { try await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000)) } catch { return }
                self?.failPhysicalInterfaceWait()
            }
            lock.lock()
            pathTimeoutTask = timeoutTask
            lock.unlock()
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
        let index = Self.physicalInterfaceIndex(path)
        lock.lock()
        if path == lastPath {
            lock.unlock()
            return
        }
        lastPath = path
        let changed = physicalInterfaceIndex != index
        physicalInterfaceIndex = index ?? 0
        let native = client
        let wait = pathContinuation
        if index != nil { pathContinuation = nil }
        let pathTimeout = index == nil ? nil : pathTimeoutTask
        if index != nil { pathTimeoutTask = nil }
        let active = lifecycle.phase == .starting || lifecycle.phase == .running
        lock.unlock()

        // Ноль никогда не превращается в success: C++ protect в этом случае делает fail-closed.
        native?.setOutboundInterfaceIndex(index ?? 0)
        if let index {
            pathTimeout?.cancel()
            wait?.resume(returning: index)
        }
        if active, native != nil, changed {
            // Только смена физического интерфейса: прочие NWPath-события не должны инициировать recovery.
            native?.notifyNetworkChange(index != nil)
        }
    }

    /// Только реальный физический транспорт. `.other`, utun, loopback и VPN-интерфейсы не выбираются.
    private static func physicalInterfaceIndex(_ path: Network.NWPath) -> UInt32? {
        guard path.status == .satisfied else { return nil }
        // WMO Swift 5.10 (Xcode 16.4) failed to solve the `first { ... }`
        // closure type in this target in three consecutive runs (46331455847,
        // 46336117423, 46340565668): with an annotated closure parameter, with
        // a bare switch-expression, and with explicit returns. A plain for-in
        // loop leaves the solver nothing to do: no closure, no overload set,
        // no optional chaining.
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

    private func startReadinessTasks(port: UInt16, timeout: TimeInterval) {
        lock.lock()
        guard lifecycle.phase == .starting, startContinuation != nil else {
            lock.unlock()
            return
        }
        let listener = Task { [weak self] in
            guard let self else { return }
            await self.probeListenerUntilReady(port: port)
        }
        listenerTask = listener
        let timeoutTask = Task { [weak self] in
            do { try await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000)) } catch { return }
            self?.startTimedOut()
        }
        startTimeoutTask = timeoutTask
        lock.unlock()
    }

    private func startTimedOut() {
        lock.lock()
        let starting = lifecycle.phase == .starting
        if starting { lifecycle.fail() }
        lock.unlock()
        if starting { completeStart(with: .failure(RunnerError.readinessTimeout)) }
    }

    private func handleNativeState(_ rawState: Int) {
        lock.lock()
        // updateNativeState переводит running в failed: классифицировать вызов нужно до этого перехода.
        let wasRunning = lifecycle.isRunning
        let event = lifecycle.updateNativeState(rawValue: rawState)
        lock.unlock()
        switch event {
        case .none:
            break
        case .becameReady:
            completeStart(with: .success(()))
        case .startDisconnected:
            completeStart(with: .failure(RunnerError.disconnectedDuringStart))
        case .invalidState:
            failStartOrRunning(RunnerError.invalidNativeState, wasRunning: wasRunning)
        case .unexpectedDisconnect:
            onFailure("TrustTunnel: неожиданное отключение нативного клиента")
        }
    }

    private func probeListenerUntilReady(port: UInt16) async {
        while !Task.isCancelled {
            if await probeListenerOnce(port: port) {
                stateQueue.async { [weak self] in
                    guard let self else { return }
                    self.listenerDidBecomeReady()
                }
                return
            }
            do { try await Task.sleep(nanoseconds: 100_000_000) } catch { return }
        }
    }

    private func listenerDidBecomeReady() {
        lock.lock()
        let event = lifecycle.markListenerReady()
        lock.unlock()
        if event == .becameReady {
            completeStart(with: .success(()))
        }
    }

    private func failStart(_ error: RunnerError) {
        lock.lock()
        lifecycle.fail()
        lock.unlock()
        completeStart(with: .failure(error))
    }

    private func failStartOrRunning(_ error: RunnerError, wasRunning: Bool) {
        lock.lock()
        lifecycle.fail()
        lock.unlock()
        if wasRunning { onFailure(error.localizedDescription) }
        else { completeStart(with: .failure(error)) }
    }

    private func completeStart(with result: Result<Void, Error>) {
        lock.lock()
        guard let continuation = startContinuation else {
            lock.unlock()
            return
        }
        startContinuation = nil
        let timeout = startTimeoutTask
        startTimeoutTask = nil
        let listener = listenerTask
        listenerTask = nil
        lock.unlock()
        timeout?.cancel()
        listener?.cancel()
        continuation.resume(with: result)
    }

    /// Один неблокирующий TCP probe. SOCKS handshake не нужен: sing-box выполнит его сам.
    private func probeListenerOnce(port: UInt16) async -> Bool {
        guard let endpoint = NWEndpoint.Port(rawValue: port) else { return false }
        return await withCheckedContinuation { continuation in
            let completion = TrustTunnelProbeCompletion(continuation)
            let connection = NWConnection(host: "127.0.0.1", port: endpoint, using: .tcp)
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    completion.resume(true)
                    connection.cancel()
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
            probeQueue.asyncAfter(deadline: .now() + 0.5) {
                completion.resume(false)
                connection.cancel()
            }
        }
    }
}

/// NWConnection может завершиться одновременно по timeout/failed/cancelled; continuation резюмируется один раз.
private final class TrustTunnelProbeCompletion: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<Bool, Never>?

    init(_ continuation: CheckedContinuation<Bool, Never>) { self.continuation = continuation }

    func resume(_ value: Bool) {
        lock.lock()
        let continuation = continuation
        self.continuation = nil
        lock.unlock()
        continuation?.resume(returning: value)
    }
}
