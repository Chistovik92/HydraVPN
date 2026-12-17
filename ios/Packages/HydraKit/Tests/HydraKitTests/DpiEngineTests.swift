import XCTest
@testable import HydraKit

/// 0.8.6: движок обхода DPI — порт `DpiEngineTest.kt` с Android. Один профиль и одна ссылка `byedpi://`,
/// движок — поле `e` / `extra.engine`; аргументы SpoofDPI проходят по allow-list (точно то, с чем SpoofDPI 1.7.0 стартует).
final class DpiEngineTests: XCTestCase {

    private func spoof(_ strategy: String, port: Int = 10885) -> [String] { Array(DpiArgs.build(strategy, port: port, engine: .spoofdpi).dropFirst(6)) }
    private let spoofBase = ["--app-mode", "socks5", "--no-tui", "--clean", "--listen-addr", "127.0.0.1:10885"]

    func testUnknownOrMissingEngineIsByeDpi() {
        XCTAssertEqual(DpiEngine.fromId(nil), .byedpi)
        XCTAssertEqual(DpiEngine.fromId("zapret"), .byedpi)
        XCTAssertEqual(DpiEngine.fromId("spoofdpi"), .spoofdpi)
    }

    func testDefaultEngineIsNotWrittenToProfileExtra() {
        let p = ByeDpiLink.profile(name: "x", strategy: "-o 2", engine: .byedpi)
        XCTAssertFalse(p.extra.contains("engine"))
        XCTAssertEqual(DpiEngine.of(p), .byedpi)
        let s = ByeDpiLink.profile(name: "x", strategy: "--desync-tls-split-mode sni", engine: .spoofdpi)
        XCTAssertEqual(s.extraObject["engine"] as? String, "spoofdpi")
        XCTAssertEqual(DpiEngine.of(s), .spoofdpi)
        XCTAssertEqual(DpiEngine.of(DpiEngine.withEngine(s, .byedpi)), .byedpi)
        XCTAssertFalse(DpiEngine.withEngine(s, .byedpi).extra.contains("engine"))
    }

    func testLinkCarriesEngineAndRoundTrips() throws {
        let s = ByeDpiLink.profile(name: "Мой обход", strategy: "--desync-tls-split-mode sni --desync-tls-disorder", engine: .spoofdpi)
        let link = ByeDpiLink.build(s)
        XCTAssertTrue(link.hasPrefix("byedpi://?s=") && link.contains("&e=spoofdpi#"), link)
        let back = try XCTUnwrap(ByeDpiLink.parse(link))
        XCTAssertEqual(back.name, "Мой обход")
        XCTAssertEqual(DpiEngine.of(back), .spoofdpi)
        XCTAssertEqual(back.extraObject["strategy"] as? String, s.extraObject["strategy"] as? String)
        XCTAssertEqual(back.address, "127.0.0.1")
        // Ссылка профиля ByeDPI не изменилась.
        let b = try XCTUnwrap(ByeDpiLink.parse(ByeDpiLink.build(ByeDpiLink.profile(name: "B", strategy: "-o 2 -d 2", engine: .byedpi))))
        XCTAssertEqual(DpiEngine.of(b), .byedpi)
        XCTAssertEqual(b.extraObject["strategy"] as? String, "-o 2 -d 2")
        XCTAssertFalse(ByeDpiLink.build(b).contains("&e="))
        // Старые ссылки без движка — ByeDPI со стратегией по умолчанию.
        let old = try XCTUnwrap(ByeDpiLink.parse("byedpi://#old"))
        XCTAssertEqual(DpiEngine.of(old), .byedpi)
        XCTAssertEqual(old.extraObject["strategy"] as? String, DpiStrategies.defaultStrategy)
        XCTAssertNil(ByeDpiLink.parse("byedpxx://"))
        // Неизвестный движок в ссылке — ByeDPI.
        XCTAssertEqual(DpiEngine.of(try XCTUnwrap(ByeDpiLink.parse("byedpi://?s=-o1&e=zapret"))), .byedpi)
    }

    func testBrokenOrMissingStrategyTakesTheDefaultOfItsOwnEngine() throws {
        // Битая кодировка, недопустимый UTF-8 и пустая стратегия — умолчание движка из ссылки, а не всегда ByeDPI.
        for bad in ["%zz", "%FF", ""] {
            let s = try XCTUnwrap(ByeDpiLink.parse("byedpi://?s=\(bad)&e=spoofdpi#x"), bad)
            XCTAssertEqual(DpiEngine.of(s), .spoofdpi)
            XCTAssertEqual(s.extraObject["strategy"] as? String, DpiStrategies.spoofDefault, bad)
            XCTAssertEqual(ByeDpiLink.parse("byedpi://?s=\(bad)")?.extraObject["strategy"] as? String, DpiStrategies.defaultStrategy, bad)
        }
        XCTAssertEqual(ByeDpiLink.parse("byedpi://?e=spoofdpi")?.extraObject["strategy"] as? String, DpiStrategies.spoofDefault)
        // Экспорт профиля с пустой стратегией — умолчание его движка.
        XCTAssertEqual(ByeDpiLink.build(ByeDpiLink.profile(name: "b", strategy: "", engine: .spoofdpi)),
                       ByeDpiLink.build(ByeDpiLink.profile(name: "b", strategy: DpiStrategies.spoofDefault, engine: .spoofdpi)))
        XCTAssertEqual(DpiStrategies.defaultFor(.byedpi), DpiStrategies.defaultStrategy)
        XCTAssertEqual(DpiStrategies.defaultFor(.spoofdpi), DpiStrategies.spoofDefault)
    }

    func testSpoofdpiArgsAreSocks5OnTheGivenPort() {
        XCTAssertEqual(DpiArgs.build("--desync-tls-split-mode chunk:5", port: 10885, engine: .spoofdpi), spoofBase + ["--desync-tls-split-mode", "chunk:5"])
        XCTAssertFalse(DpiArgs.build("--desync-tls-split-mode chunk:5", port: 10885, engine: .spoofdpi).contains("-p"))
        XCTAssertEqual(DpiArgs.build("", port: 10885), ["-i", "127.0.0.1", "-p", "10885", "-o", "2", "-d", "2"])
        // Пустая стратегия SpoofDPI — разрез по умолчанию.
        XCTAssertEqual(DpiArgs.build("", port: 10885, engine: .spoofdpi), spoofBase + ["--desync-tls-split-mode", "chunk:10", "--desync-tls-disorder"])
    }

    func testSpoofdpiStrategyCannotChangeModePortConfigOrAddFlags() {
        let s = "--app-mode tun --listen-addr 0.0.0.0:1080 -c /etc/x --version --clean --desync-tls-split-mode sni"
        XCTAssertEqual(spoof(s), ["--desync-tls-split-mode", "sni"])
    }

    func testSpoofdpiFakePacketsAreRemovedBecauseTheyNeedRawSockets() {
        // Всё, что требует raw-сокет, SpoofDPI не запускает без прав: из стратегии это уходит.
        XCTAssertEqual(spoof("--desync-tls-split-mode chunk:1 --desync-tls-fake-preflight 2 --desync-tls-fake-stutter 2 --desync-udp-fake-preflight 2 --desync-fake-ttl-default 3"),
                       ["--desync-tls-split-mode", "chunk:1"])
        // Фейки QUIC → сброс QUIC.
        XCTAssertEqual(spoof("--desync-quic-mode fake --desync-quic-fake-preflight 2"), ["--desync-quic-mode", "drop"])
        XCTAssertEqual(spoof("--desync-quic-mode=fake"), ["--desync-quic-mode", "drop"])
    }

    func testSpoofdpiFlagsAreDeduplicatedValidatedAndNeverRepeated() {
        // Повтор флага валит запуск SpoofDPI: остаётся последний.
        XCTAssertEqual(spoof("--desync-tls-split-mode sni --desync-tls-disorder --desync-tls-split-mode random --desync-tls-disorder"),
                       ["--desync-tls-split-mode", "random", "--desync-tls-disorder"])
        // Режим разреза: неизвестное и `custom` (нужен файл конфигурации) → `chunk`, размер за пределами 1..255 → `chunk`.
        XCTAssertEqual(spoof("--desync-tls-split-mode custom"), ["--desync-tls-split-mode", "chunk"])
        XCTAssertEqual(spoof("--desync-tls-split-mode nonsense"), ["--desync-tls-split-mode", "chunk"])
        XCTAssertEqual(spoof("--desync-tls-split-mode chunk:999"), ["--desync-tls-split-mode", "chunk"])
        XCTAssertEqual(spoof("--desync-tls-split-mode CHUNK:7"), ["--desync-tls-split-mode", "chunk:7"])
        XCTAssertEqual(spoof("--desync-tls-split-mode=chunk:7"), ["--desync-tls-split-mode", "chunk:7"])
        // Значение не может съесть следующий флаг.
        XCTAssertEqual(spoof("--desync-tls-split-mode --desync-tls-disorder"), ["--desync-tls-split-mode", "chunk", "--desync-tls-disorder"])
        // Переключатели: `--flag=false` выключает.
        XCTAssertEqual(spoof("--desync-tls-split-mode sni --desync-tls-disorder=false"), ["--desync-tls-split-mode", "sni"])
        XCTAssertEqual(spoof("--desync-tls-split-mode sni --desync-udp-skip"), ["--desync-tls-split-mode", "sni", "--desync-udp-skip"])
        XCTAssertFalse(spoof("--nope 1 --ipv6").contains { ["--nope", "--ipv6", "1"].contains($0) })
        // Одиночный `-x` тоже съедается как значение и нормализуется в `chunk` — в процесс не попадает (как на Android).
        XCTAssertEqual(spoof("--desync-tls-split-mode -x --desync-tls-disorder"), ["--desync-tls-split-mode", "chunk", "--desync-tls-disorder"])
    }

    func testSpoofdpiPresetsAndBareProxy() {
        XCTAssertFalse(DpiStrategies.spoofPresets.isEmpty)
        XCTAssertGreaterThan(DpiStrategies.spoofFull.count, DpiStrategies.spoofPresets.count)
        XCTAssertEqual(Set(DpiStrategies.spoofFull).count, DpiStrategies.spoofPresets.count + DpiStrategies.spoofChunkScan.count)
        for s in DpiStrategies.spoofFull {
            XCTAssertTrue(DpiArgs.isUsable(s, engine: .spoofdpi), s)
            // Каждый аргумент стратегии — из разрешённых, без повторов: ровно то, с чем SpoofDPI стартует.
            let args = spoof(s)
            for f in s.split(separator: " ").map(String.init) where f.hasPrefix("--") { XCTAssertTrue(args.contains(f), s) }
            let keys = args.filter { $0.hasPrefix("--") }
            XCTAssertEqual(keys.count, Set(keys).count, s)
            XCTAssertFalse(args.contains { $0.contains("fake") }, s)
        }
        XCTAssertEqual(DpiStrategies.presets(for: .byedpi), DpiStrategies.presets)
        XCTAssertEqual(DpiStrategies.presets(for: .spoofdpi), DpiStrategies.spoofPresets)
        XCTAssertEqual(DpiStrategies.full(for: .byedpi), DpiStrategies.full)
        XCTAssertEqual(DpiStrategies.full(for: .spoofdpi), DpiStrategies.spoofFull)
        // «Без обхода»: разрез выключен.
        XCTAssertEqual(Array(DpiArgs.bare(port: 10885, engine: .spoofdpi).dropFirst(6)), ["--desync-tls-skip"])
        XCTAssertFalse(DpiArgs.isUsable("--desync-tls-disorder", engine: .spoofdpi))
        XCTAssertEqual(DpiArgs.bare(port: 10885), ["-i", "127.0.0.1", "-p", "10885"])
    }

    func testSettingsKeepEngineInJsonAndDefaultStaysCompact() throws {
        let base = RouteConfig()
        XCTAssertFalse(base.androidJSON().contains("engine"))
        var cfg = base
        cfg.dpi = DpiSettings(enabled: true, strategy: DpiStrategies.spoofDefault, engine: .spoofdpi)
        let s = RouteConfig(androidJSON: cfg.androidJSON())
        XCTAssertEqual(s.dpi.engine, .spoofdpi)
        XCTAssertEqual(s.dpi.strategy, DpiStrategies.spoofDefault)
        XCTAssertEqual(s, cfg)
        XCTAssertEqual(RouteConfig(androidJSON: base.androidJSON()).dpi.engine, .byedpi)
        // Неизвестный движок в состоянии — ByeDPI.
        let alien = RouteConfig(androidJSON: #"{"dpi":{"enabled":true,"engine":"zapret","strategy":"-o 1"}}"#)
        XCTAssertEqual(alien.dpi.engine, .byedpi)
        XCTAssertEqual(alien.dpi.strategy, "-o 1")
        // Собственный формат состояния (App Group, резервная копия iOS): движок по умолчанию не пишется.
        let enc = try JSONEncoder().encode(cfg)
        XCTAssertTrue(String(decoding: enc, as: UTF8.self).contains(#""engine":"spoofdpi""#))
        XCTAssertFalse(String(decoding: try JSONEncoder().encode(base), as: UTF8.self).contains("engine"))
        XCTAssertEqual(try JSONDecoder().decode(RouteConfig.self, from: enc), cfg)
        XCTAssertEqual(try JSONDecoder().decode(DpiSettings.self, from: Data(#"{"enabled":true,"engine":"nope"}"#.utf8)).engine, .byedpi)
    }

    func testFakeSniPlaceholderIsSubstituted() {
        XCTAssertTrue(DpiArgs.build("-n {sni}", port: 1080, sni: "ya.ru").contains("ya.ru"))
        XCTAssertEqual(DpiSettings.probePort, 10883)
        XCTAssertGreaterThan(DpiProbe.quick, 0)
    }

    func testScanLevelListsStrategiesLikeBlockcheck2() {
        // blockcheck.sh:2043-2053: quick — первые стратегии, standard — все готовые, force — все подряд.
        XCTAssertEqual(DpiScanLevel.fromId(nil), .quick)
        XCTAssertEqual(DpiScanLevel.fromId("standard"), .standard)
        XCTAssertEqual(DpiScanLevel.fromId("force"), .force)
        XCTAssertEqual(DpiScanLevel.fromId("FULL"), .force)
        XCTAssertEqual(DpiScanLevel.fromId("nope"), .quick)
        for e in DpiEngine.allCases {
            XCTAssertEqual(DpiStrategies.list(for: e, level: .quick), Array(DpiStrategies.presets(for: e).prefix(DpiProbe.quick)))
            XCTAssertEqual(DpiStrategies.list(for: e, level: .standard), DpiStrategies.presets(for: e))
            XCTAssertEqual(DpiStrategies.list(for: e, level: .force), DpiStrategies.full(for: e))
        }
        XCTAssertEqual(DpiProbeProtocol.fromId(nil), .auto)
        XCTAssertEqual(DpiProbeProtocol.fromId("tls12"), .tls12)
        XCTAssertEqual(DpiProbeProtocol.fromId("tls13"), .tls13)
        XCTAssertEqual(DpiProbeProtocol.fromId("http3"), .http3)
        XCTAssertEqual(DpiProbeProtocol.fromId("nope"), .auto)
        // На iOS мастер умеет только обычный HTTPS: через SOCKS5 движка нельзя выбрать версию TLS или только HTTP/3.
        XCTAssertEqual(DpiProbe.supported, [.auto])
        XCTAssertEqual(DpiProbeProtocol.allCases.count, 4)
        XCTAssertEqual(DpiProbe.cleanHost, "iana.org")
        XCTAssertEqual(DpiProbe.normalizeCleanHost("https://example.org/path"), "example.org")
        XCTAssertEqual(DpiProbe.normalizeCleanHost("example.org:8443"), "example.org:8443")
        XCTAssertEqual(DpiProbe.normalizeCleanHost(" a b "), DpiProbe.cleanHost)
        XCTAssertEqual(DpiProbe.normalizeCleanHost(""), DpiProbe.cleanHost)
    }
}
