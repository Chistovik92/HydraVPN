import Foundation
import Libbox

/// SpoofDPI (github.com/xvzc/spoofdpi, Apache-2.0) внутри процесса (0.8.6): на iOS подпроцессы запрещены, поэтому сервер
/// SpoofDPI работает в том же Libbox.xcframework, что и ядро sing-box (пакет `hydraspoof`, ios/Bridge/build.sh).
/// В процессе один сервер: повторный запуск заменяет предыдущий, мастер подбора может подряд проверять стратегии.
/// Готовность сообщает сам сервер — `HydraspoofStart` возвращается, когда создан его прослушиватель, так что опрашивать
/// порт не нужно (подключение к занятому порту ничего не доказывает).
final class SpoofDpiRunner: DpiRunning, @unchecked Sendable {
    static let shared = SpoofDpiRunner()

    enum RunnerError: Error, LocalizedError {
        case failed(String)
        var errorDescription: String? {
            switch self {
            case .failed(let m): m
            }
        }
    }

    private init() {}

    func start(args: [String], port: Int, timeout: TimeInterval = 5) throws {
        // gomobile не переносит срез строк — аргументы уходят JSON-массивом; ошибка приходит через NSError (как у HydraolcStart).
        // Ошибки движка уже начинаются с «spoofdpi: ».
        let data: Data
        do { data = try JSONEncoder().encode(args) }
        catch { throw RunnerError.failed("spoofdpi: не удалось передать аргументы движку") }
        guard let text = String(data: data, encoding: .utf8) else {
            throw RunnerError.failed("spoofdpi: не удалось передать аргументы движку")
        }
        var err: NSError?
        _ = HydraspoofStart(text, Int(timeout * 1000), &err)
        if let err { throw RunnerError.failed(err.localizedDescription) }
    }

    func stop() { HydraspoofStop() }

    /// Сервер запущен и ещё не остановлен.
    var isRunning: Bool { HydraspoofIsRunning() }
}
