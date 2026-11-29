import Foundation
import XCTest
@testable import HydraKit

final class TelegramProxyRuntimeTests: XCTestCase {
    func testRuntimePublishesOnlyActualIndependentListeners() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("hydra-tgws-runtime-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = HydraStore(directory: directory)
        let session = TelegramProxyRuntime.Session()

        XCTAssertEqual(TelegramProxyRuntime.read(store: store), TelegramProxyEndpoints())
        TelegramProxyRuntime.publish(TelegramProxyEndpoints(mtProtoPort: nil, socksPort: 10881), session: session, store: store)
        XCTAssertEqual(TelegramProxyRuntime.read(store: store), TelegramProxyEndpoints(mtProtoPort: nil, socksPort: 10881))

        TelegramProxyRuntime.publish(TelegramProxyEndpoints(mtProtoPort: 10870, socksPort: 10881), session: session, store: store)
        XCTAssertEqual(TelegramProxyRuntime.read(store: store).mtProtoPort, 10870)
        XCTAssertEqual(TelegramProxyRuntime.read(store: store).socksPort, 10881)

        TelegramProxyRuntime.clear(session: session, store: store)
        XCTAssertNil(TelegramProxyRuntime.read(store: store).mtProtoPort)
        XCTAssertNil(TelegramProxyRuntime.read(store: store).socksPort)
    }

    func testPresentationUsesOnlyActualIndependentListeners() {
        let endpoints = TelegramProxyEndpoints(mtProtoPort: 10870, socksPort: 10881)
        let disconnected = TelegramProxyPresentation(isConnected: false, endpoints: endpoints)
        XCTAssertNil(disconnected.mtProto)
        XCTAssertNil(disconnected.socks5)
        XCTAssertFalse(disconnected.isRunning)

        let mtOnly = TelegramProxyPresentation(isConnected: true, endpoints: TelegramProxyEndpoints(mtProtoPort: 10870))
        XCTAssertEqual(mtOnly.mtProto?.port, 10870)
        XCTAssertEqual(mtOnly.mtProto?.link, TgWs.mtProxyLink(port: 10870))
        XCTAssertNil(mtOnly.socks5)

        let socksOnly = TelegramProxyPresentation(isConnected: true, endpoints: TelegramProxyEndpoints(socksPort: 10881))
        XCTAssertNil(socksOnly.mtProto)
        XCTAssertEqual(socksOnly.socks5?.port, 10881)
        XCTAssertEqual(socksOnly.socks5?.link, TgWs.socksLink(port: 10881))

        let unavailable = TelegramProxyPresentation(isConnected: true, endpoints: TelegramProxyEndpoints())
        XCTAssertNil(unavailable.mtProto)
        XCTAssertNil(unavailable.socks5)
        XCTAssertFalse(unavailable.isRunning)
    }

    func testCorruptedRuntimeStateFailsClosed() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("hydra-tgws-runtime-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = HydraStore(directory: directory)
        try Data("not-json".utf8).write(to: directory.appendingPathComponent("tgws-runtime.json"))

        XCTAssertEqual(TelegramProxyRuntime.read(store: store), TelegramProxyEndpoints())
    }

    func testStaleSessionCannotEraseEndpointsOfReplacement() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("hydra-tgws-runtime-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = HydraStore(directory: directory)
        let old = TelegramProxyRuntime.Session()
        let current = TelegramProxyRuntime.Session()
        let replacement = TelegramProxyEndpoints(mtProtoPort: 20870, socksPort: 20881)

        TelegramProxyRuntime.publish(TelegramProxyEndpoints(mtProtoPort: 10870, socksPort: 10881), session: old, store: store)
        TelegramProxyRuntime.publish(replacement, session: current, store: store)
        TelegramProxyRuntime.clear(session: old, store: store)
        TelegramProxyRuntime.clear(session: old, store: store)
        XCTAssertEqual(TelegramProxyRuntime.read(store: store), replacement)

        TelegramProxyRuntime.clear(session: current, store: store)
        TelegramProxyRuntime.clear(session: current, store: store)
        XCTAssertEqual(TelegramProxyRuntime.read(store: store), TelegramProxyEndpoints())
    }
}
