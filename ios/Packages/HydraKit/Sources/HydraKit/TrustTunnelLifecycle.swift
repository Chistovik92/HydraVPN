import Foundation

/// Состояние in-process TrustTunnel и его локального SOCKS listener.
/// Готовность нельзя выводить только из `connected` или только из открытого порта.
public struct TrustTunnelLifecycle: Equatable, Sendable {
    public enum Phase: Equatable, Sendable { case idle, starting, running, stopping, stopped, failed }
    public enum Event: Equatable, Sendable {
        case none, becameReady, startDisconnected, unexpectedDisconnect, invalidState
    }

    public private(set) var phase: Phase = .idle
    private var nativeConnected = false
    private var listenerReady = false
    public var isRunning: Bool { phase == .running }

    public init() {}

    public mutating func begin() {
        self = TrustTunnelLifecycle()
        phase = .starting
    }

    /// Значения синхронизированы с upstream VpnSessionState: 0=disconnected … 5=waiting_network.
    @discardableResult
    public mutating func updateNativeState(rawValue: Int) -> Event {
        guard phase == .starting || phase == .running else { return .none }
        switch rawValue {
        case 0:
            nativeConnected = false
            listenerReady = false
            if phase == .running {
                phase = .failed
                return .unexpectedDisconnect
            }
            phase = .failed
            return .startDisconnected
        case 1, 3, 4, 5:
            nativeConnected = false
            return .none
        case 2:
            nativeConnected = true
            return becomeReadyIfPossible()
        default:
            phase = .failed
            return .invalidState
        }
    }

    @discardableResult
    public mutating func markListenerReady() -> Event {
        guard phase == .starting || phase == .running else { return .none }
        listenerReady = true
        return becomeReadyIfPossible()
    }

    @discardableResult
    public mutating func fail() -> Bool {
        guard phase == .starting || phase == .running else { return false }
        phase = .failed
        nativeConnected = false
        listenerReady = false
        return true
    }

    /// true только при переходе в stopped из idle/starting/running;
    /// из stopping/stopped/failed — безопасный no-op: failed-сессия уже завершилась сама.
    @discardableResult
    public mutating func stop() -> Bool {
        switch phase {
        case .stopped, .stopping, .failed:
            return false
        case .idle, .starting, .running:
            phase = .stopped
            nativeConnected = false
            listenerReady = false
            return true
        }
    }

    private mutating func becomeReadyIfPossible() -> Event {
        guard phase == .starting, nativeConnected, listenerReady else { return .none }
        phase = .running
        return .becameReady
    }
}
