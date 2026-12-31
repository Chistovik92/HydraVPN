import Foundation

/// Хотспот-прокси: общие с Android ограничения для безопасного mixed-inbound на всех интерфейсах.
public struct HotspotSettings: Equatable, Sendable {
    public static let portRange = 1024...65535
    public static let minPasswordLength = 6

    public var enabled: Bool
    public var port: Int
    public var username: String
    public var password: String

    public init(enabled: Bool = false, port: Int = 2080, username: String = "hydra", password: String = "") {
        self.enabled = enabled
        self.port = port
        self.username = username
        self.password = password
    }

    public var trimmedUsername: String { username.trimmingCharacters(in: .whitespacesAndNewlines) }
    public var isUsable: Bool {
        enabled && Self.portRange.contains(port) && !trimmedUsername.isEmpty && password.count >= Self.minPasswordLength
    }

    public enum ValidationError: Error, LocalizedError {
        case invalidPort
        case emptyUsername
        case shortPassword

        public var errorDescription: String? {
            switch self {
            case .invalidPort: return LL("hk_hotspot_port", fallback: "порт хотспот-прокси должен быть 1024…65535")
            case .emptyUsername: return LL("hk_hotspot_login", fallback: "логин хотспот-прокси не должен быть пустым")
            case .shortPassword: return LL("hk_hotspot_password", fallback: "пароль хотспот-прокси должен содержать не менее 6 символов")
            }
        }
    }

    /// Выключенный хотспот не требует параметров; включённый либо валиден целиком, либо запрещён.
    public func validate() throws {
        guard enabled else { return }
        guard Self.portRange.contains(port) else { throw ValidationError.invalidPort }
        guard !trimmedUsername.isEmpty else { throw ValidationError.emptyUsername }
        guard password.count >= Self.minPasswordLength else { throw ValidationError.shortPassword }
    }
}
