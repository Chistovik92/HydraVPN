import Foundation
import XCTest
@testable import HydraKit

/// 0.8.7 (аудит): файл состояния, который не разбирается (например, записан более новой версией),
/// раньше молча заменялся пустым при первом изменении любой настройки.
final class HydraStoreTests: XCTestCase {
    private func makeStore() throws -> HydraStore {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("hydra-store-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return HydraStore(directory: directory)
    }

    private func file(_ store: HydraStore, _ name: String = "state.json") -> URL {
        store.directory.appendingPathComponent(name)
    }

    private func write(_ text: String, to url: URL) throws {
        try Data(text.utf8).write(to: url)
    }

    func testMissingFileIsAFreshStartAndSaves() throws {
        let store = try makeStore()
        defer { try? FileManager.default.removeItem(at: store.directory) }
        XCTAssertNil(store.loadFailure)
        XCTAssertEqual(store.load().servers.count, 0)
        try store.save(HydraState())
        XCTAssertNil(store.loadFailure)
    }

    func testUndecodableFileIsKeptAndNotOverwritten() throws {
        let store = try makeStore()
        defer { try? FileManager.default.removeItem(at: store.directory) }
        let broken = "{\"version\":99,\"servers\":[{\"future\":true}]}"
        try write(broken, to: file(store))

        XCTAssertEqual(store.load().servers.count, 0)
        XCTAssertNotNil(store.loadFailure)
        XCTAssertThrowsError(try store.save(HydraState()))
        XCTAssertEqual(try String(contentsOf: file(store), encoding: .utf8), broken)
        XCTAssertTrue(FileManager.default.fileExists(atPath: file(store, "state.json.broken").path))
        // Повторное чтение не плодит копии
        _ = store.load()
        let copies = try FileManager.default.contentsOfDirectory(atPath: store.directory.path).filter { $0.hasPrefix("state.json.broken") }
        XCTAssertEqual(copies.count, 1)
    }

    func testDiscardUnreadableAllowsSavingAgain() throws {
        let store = try makeStore()
        defer { try? FileManager.default.removeItem(at: store.directory) }
        try write("not json", to: file(store))
        _ = store.load()
        XCTAssertNotNil(store.loadFailure)

        store.discardUnreadable()
        XCTAssertNil(store.loadFailure)
        try store.save(HydraState())
        XCTAssertEqual(store.load().servers.count, 0)
        XCTAssertNil(store.loadFailure)
    }

    func testReadableFileClearsEarlierFailure() throws {
        let store = try makeStore()
        defer { try? FileManager.default.removeItem(at: store.directory) }
        try write("not json", to: file(store))
        _ = store.load()
        XCTAssertNotNil(store.loadFailure)

        // Файл стал читаемым (пользователь обновил приложение) — блокировка снимается, данные возвращаются
        try JSONEncoder().encode(HydraState()).write(to: file(store))
        XCTAssertEqual(store.load().servers.count, 0)
        XCTAssertNil(store.loadFailure)
        try store.save(HydraState())
    }
}
