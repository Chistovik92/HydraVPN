import Foundation

/// Фактически забинденные loopback-listeners TG WS. Сохранённый preset без этих портов не означает работающий прокси.
public struct TelegramProxyEndpoints: Codable, Equatable, Sendable {
    public var mtProtoPort: Int?
    public var socksPort: Int?

    public init(mtProtoPort: Int? = nil, socksPort: Int? = nil) {
        self.mtProtoPort = mtProtoPort
        self.socksPort = socksPort
    }
}

/// Ссылки только на фактические listeners подключённой сессии; MTProto и SOCKS5 доступны независимо.
public struct TelegramProxyPresentation: Equatable, Sendable {
    public struct Link: Equatable, Sendable {
        public var port: Int
        public var link: String
    }

    public var mtProto: Link?
    public var socks5: Link?
    public var isRunning: Bool { mtProto != nil || socks5 != nil }

    public init(isConnected: Bool, endpoints: TelegramProxyEndpoints) {
        mtProto = nil
        socks5 = nil
        guard isConnected else { return }
        mtProto = endpoints.mtProtoPort.map { Link(port: $0, link: TgWs.mtProxyLink(port: $0)) }
        socks5 = endpoints.socksPort.map { Link(port: $0, link: TgWs.socksLink(port: $0)) }
    }
}

/// Маленький атомарный runtime-файл в App Group: пишет Network Extension, читает приложение после NE-статуса.
public enum TelegramProxyRuntime {
    /// Владелец одной VPN-сессии. Нужен, чтобы поздняя остановка старого sidecar не стёрла состояние нового.
    public struct Session: Equatable, Sendable {
        fileprivate let id: UUID
        public init() { id = UUID() }
    }

    private struct PublishedState: Codable {
        var sessionID: UUID
        var endpoints: TelegramProxyEndpoints
    }

    private static let lock = NSLock()

    private static func url(_ store: HydraStore) -> URL {
        store.directory.appendingPathComponent("tgws-runtime.json")
    }

    public static func read(store: HydraStore = .shared()) -> TelegramProxyEndpoints {
        lock.lock()
        defer { lock.unlock() }
        if let state = readState(store) { return state.endpoints }
        // Формат первых сборок не содержал владельца: читать его можно, очищать чужой сессией — нельзя.
        guard let data = try? Data(contentsOf: url(store)),
              let value = try? JSONDecoder().decode(TelegramProxyEndpoints.self, from: data)
        else { return TelegramProxyEndpoints() }
        return value
    }

    /// Публикация атомарно передаёт владение runtime-файлом этой сессии, включая начальную пустую публикацию.
    public static func publish(_ value: TelegramProxyEndpoints, session: Session, store: HydraStore = .shared()) {
        lock.lock()
        defer { lock.unlock() }
        write(PublishedState(sessionID: session.id, endpoints: value), store: store)
    }

    /// Очистка идемпотентна и разрешена только текущему владельцу опубликованных endpoints.
    public static func clear(session: Session, store: HydraStore = .shared()) {
        lock.lock()
        defer { lock.unlock() }
        guard let state = readState(store), state.sessionID == session.id else { return }
        write(PublishedState(sessionID: session.id, endpoints: TelegramProxyEndpoints()), store: store)
    }

    private static func readState(_ store: HydraStore) -> PublishedState? {
        guard let data = try? Data(contentsOf: url(store)) else { return nil }
        return try? JSONDecoder().decode(PublishedState.self, from: data)
    }

    private static func write(_ state: PublishedState, store: HydraStore) {
        guard let data = try? JSONEncoder().encode(state) else { return }
        try? data.write(to: url(store), options: .atomic)
    }
}
