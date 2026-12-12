import Foundation
import HydraKit

/// Локальный SOCKS5-движок обхода DPI внутри процесса (0.8.6): подпроцессы iOS запрещает.
/// ByeDPI — пакет CiaDPI (`ByeDpiRunner`), SpoofDPI — Libbox.xcframework, пакет `hydraspoof` (`SpoofDpiRunner`).
/// У обоих одно и то же место в схеме подключения, поэтому вызывающий код выбирает движок по `DpiEngine` и не знает разницы.
/// В процессе один экземпляр каждого движка.
protocol DpiRunning: AnyObject {
    /// Запускает движок с аргументами `args` (без имени программы, `DpiArgs.build`) и ждёт, пока порт начнёт слушать.
    func start(args: [String], port: Int, timeout: TimeInterval) throws
    func stop()
}

extension DpiRunning {
    func start(args: [String], port: Int) throws { try start(args: args, port: port, timeout: 5) }
}

extension DpiEngine {
    /// Экземпляр движка в этом процессе.
    var runner: DpiRunning { self == .spoofdpi ? SpoofDpiRunner.shared : ByeDpiRunner.shared }
}
