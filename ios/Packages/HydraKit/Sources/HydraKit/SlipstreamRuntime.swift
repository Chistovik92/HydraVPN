import Foundation

/// Slipstream (0.8.7) на iOS: параметры запуска клиента в расширении — переносимая часть, общая
/// для runner'а (`SlipstreamRunner` в HydraTunnel) и тестов. То же, что `SlipstreamArgs.build`
/// на Android/ПК, но клиент — библиотека, а не процесс: аргументы уходят в `hydra_slipstream_start`.
///
/// Клиент — прозрачный TCP-форвардер: sing-box говорит SOCKS5 через него с SOCKS5-сервером за туннелем
/// («Мои серверы»). Слушатель привязан к `127.0.0.1` (обёртка `ios/SlipstreamNative`).
public enum SlipstreamRuntime {
    /// В этой сборке есть статическая библиотека SlipstreamNative.xcframework (флаг `HYDRA_SLIPSTREAM`
    /// из Package.swift ставится по наличию файла). Без неё протокол скрыт — как движок без бинарника на Android.
    public static let available: Bool = {
        #if HYDRA_SLIPSTREAM
        return true
        #else
        return false
        #endif
    }()

    /// Петлевой порт слушателя — тот же, что у `SlipstreamCore` на Android; на iOS не занят
    /// (TrustTunnel — 10811, olcRTC/OpenFlux — 10809, движки DPI — `DpiSettings`).
    public static let port = 10813

    /// Ответ идёт через туннель (несколько обменов DNS), рукопожатие QUIC — тоже не мгновенно: как на Android и ПК.
    public static let readyTimeout: TimeInterval = 60
    /// Одна попытка: SOCKS5-приветствие через туннель может занять несколько секунд.
    public static let probeReadTimeout: TimeInterval = 8

    /// Аргументы клиента для одного запуска.
    public struct Args: Equatable, Sendable {
        public var listenPort: Int
        /// Домен туннеля — имя, для которого сервер Slipstream отвечает как DNS.
        public var domain: String
        /// Резолверы `host:port` (IPv6 — в скобках), первый — первым в профиле.
        public var resolvers: [String]
        /// `dcubic` (как у апстрима по умолчанию) или `bbr`.
        public var congestionControl: String
        /// Keep-alive, мс; 0 — выключен.
        public var keepAliveMs: Int
        /// Индекс физического интерфейса для QUIC-сокета (IP_BOUND_IF): пакеты самого клиента не должны
        /// уходить в туннель, который он обслуживает. 0 — маршрут по умолчанию.
        public var boundInterfaceIndex: UInt32
    }

    public enum ArgsError: LocalizedError, Equatable {
        case port(Int)
        case domain(String)
        case resolvers
        case tooManyResolvers(Int)

        public var errorDescription: String? {
            switch self {
            case .port(let p): LL("hk_slip_port", p, fallback: "Slipstream: порт слушателя вне диапазона: %@")
            case .domain: LL("hk_slip_no_domain", fallback: "Slipstream: не задан домен туннеля (например, tunnel.example.com)")
            case .resolvers: LL("hk_slip_no_resolver", fallback: "Slipstream: не задан резолвер")
            case .tooManyResolvers(let n): LL("hk_slip_too_many", NSNumber(value: n), NSNumber(value: maxResolvers), fallback: "Slipstream: резолверов слишком много (%1$@, максимум %2$@)")
            }
        }
    }

    /// Лимит обёртки `ios/SlipstreamNative` (hydra_args.resolvers).
    public static let maxResolvers = 16

    /// Профиль → аргументы. `listenPort` — порт петлевого слушателя; `boundInterfaceIndex` задаёт runner.
    public static func args(_ p: ServerProfile, listenPort: Int) throws -> Args {
        guard (1...65535).contains(listenPort), UInt16(exactly: listenPort) != nil else { throw ArgsError.port(listenPort) }
        let domain = p.uuidOrPassword.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().droppingTrailingDot
        guard SlipstreamLink.validDomain(domain) else { throw ArgsError.domain(domain) }
        let resolvers = SlipstreamLink.resolvers(p).map { SlipstreamLink.resolverArg(host: $0.host, port: $0.port) }
        guard !resolvers.isEmpty, resolvers.allSatisfy({ SlipstreamLink.splitResolver($0) != nil }) else {
            throw ArgsError.resolvers
        }
        guard resolvers.count <= maxResolvers else { throw ArgsError.tooManyResolvers(resolvers.count) }
        return Args(
            listenPort: listenPort, domain: domain, resolvers: resolvers,
            congestionControl: SlipstreamLink.congestion(p), keepAliveMs: SlipstreamLink.keepAliveMs(p),
            boundInterfaceIndex: 0)
    }

    /// Исходящий sing-box к слушателю клиента — тот же мост tun → socks, что у olcRTC/OpenFlux, WDTT и TrustTunnel.
    public static func outbound(port: Int) -> [String: Any] {
        ["type": "socks", "tag": "proxy", "server": "127.0.0.1", "server_port": port]
    }
}

private extension String {
    var droppingTrailingDot: String { hasSuffix(".") ? String(dropLast()) : String(self) }
}
