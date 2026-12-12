import Foundation
import HydraKit
import Libbox

/// Клиент WDTT (github.com/SpaceNeuroX/proxy-turn-vk-android, GPL-3.0) внутри процесса (0.8.6): на iOS подпроцессы
/// запрещены, поэтому клиент работает в том же Libbox.xcframework, что и ядро sing-box (пакет `hydrawdtt`,
/// ios/Bridge). Он сам регистрирует гостя VK Teams, создаёт звонок, получает конфигурацию WireGuard и открывает
/// SOCKS5 на 127.0.0.1; sing-box — мост tun → socks. В процессе один клиент.
/// Готовность сообщает сам клиент строкой журнала — `HydrawdttStart` возвращается, когда SOCKS5 открыт.
final class WdttRunner: @unchecked Sendable {
    static let shared = WdttRunner()
    /// Порт клиента WDTT в расширении (на Android — 10812 у WdttCore).
    static let port = 10812

    enum RunnerError: Error, LocalizedError {
        case failed(String)
        var errorDescription: String? {
            switch self {
            case .failed(let m): m
            }
        }
    }

    private init() {}

    /// Запуск; ждать [timeout] секунд, пока клиент откроет SOCKS5. Вызывать не из главного потока.
    /// [cacheFile] — кэш кредов гостя VK Teams ( `-teams-cache`), nil — без кэша.
    func start(profile: ServerProfile, cacheFile: String? = nil, timeout: TimeInterval = 90) throws {
        let args: [String]
        do { args = try WdttArgs.build(profile: profile, socksPort: Self.port, cacheFile: cacheFile) }
        catch { throw RunnerError.failed("WDTT: \(error.localizedDescription)") }
        // gomobile не переносит срез строк — аргументы уходят JSON-массивом; ошибка приходит через NSError (как у HydraolcStart).
        // Ошибки пакета начинаются с «wdtt: ».
        let data: Data
        do { data = try JSONEncoder().encode(args) }
        catch { throw RunnerError.failed("wdtt: не удалось передать аргументы клиенту") }
        guard let text = String(data: data, encoding: .utf8) else {
            throw RunnerError.failed("wdtt: не удалось передать аргументы клиенту")
        }
        var err: NSError?
        _ = HydrawdttStart(text, Int(timeout * 1000), &err)
        if let err { throw RunnerError.failed(err.localizedDescription) }
    }

    func stop() { HydrawdttStop() }

    /// Клиент запущен и ещё не остановлен.
    var isRunning: Bool { HydrawdttIsRunning() }

    /// Клиент открыл SOCKS5 и работает.
    var isReady: Bool { HydrawdttIsReady() }

    /// Последние строки журнала клиента (не больше 32 КБ).
    var logs: String { HydrawdttLogs() }
}
