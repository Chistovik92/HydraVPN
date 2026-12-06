"""Статические контракты iOS TrustTunnel; запускаются без Xcode на любой ОС."""
from pathlib import Path
import re
import unittest

IOS = Path(__file__).resolve().parents[1]
ROOT = IOS.parent


def read(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


class TrustTunnelIOSContractTests(unittest.TestCase):
    def test_pinned_in_process_build_and_dynamic_framework(self):
        script = read("scripts/build-trusttunnel-ios.sh")
        self.assertIn("232f151ea9864849a422666f1ce73ddc1bb4de3a", script)
        self.assertIn("startSocks", script)
        self.assertIn("TrustTunnelClient::AutoSetup{}", script)
        self.assertIn("_native_client->disconnect() == 0", script, "upstream disconnect() возвращает 0 при успехе, а не bool success")
        self.assertNotIn("add_library(${PROJECT_NAME} STATIC", script)
        self.assertIn("IP_BOUND_IF", script)
        self.assertIn("IPV6_BOUND_IF", script)
        self.assertIn("ios/Frameworks/VpnClientFramework.xcframework", script)
        self.assertIn("-create-xcframework", script)
        self.assertNotIn("posix_spawn", script)

    def test_wrapper_is_dynamic_embedded_and_signed(self):
        project = read("ios/project.yml")
        self.assertRegex(project, r"framework:\s*Frameworks/VpnClientFramework\.xcframework\s*\n\s*embed:\s*true\s*\n\s*codeSign:\s*true")
        self.assertIn("@executable_path/Frameworks", project)
        gate = read("scripts/check-release-assets.sh")
        self.assertIn("grep -Fxq '@rpath/VpnClientFramework.framework/VpnClientFramework'", gate)

    def test_runner_uses_socks_not_packet_flow(self):
        runner = read("ios/HydraTunnel/TrustTunnelRunner.swift")
        self.assertIn("startSocks", runner)
        self.assertIn("setOutboundInterfaceIndex", runner)
        self.assertIn("NWPathMonitor", runner)
        self.assertIn("TrustTunnelArgs.buildToml", runner)
        self.assertIn(".wifi", runner)
        self.assertIn(".cellular", runner)
        self.assertIn(".wiredEthernet", runner)
        self.assertNotRegex(runner, r"\b(packetFlow|Process|posix_spawn)\b")

    def test_provider_starts_runner_before_singbox_and_tears_it_down(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        self.assertIn(".trusttunnel", provider)
        self.assertIn("TrustTunnelRunner", provider)
        self.assertIn("trustTunnel?.stop()", provider)
        self.assertIn("trustTunnel?.notifySleep()", provider)
        self.assertIn("trustTunnel?.notifyWake()", provider)
        self.assertLess(provider.index("try await runner.start"), provider.index("LibboxNewCommandServer"))

    def test_required_dpi_route_is_fail_closed(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        self.assertNotIn("plan = plan.withoutDpi()", provider)
        self.assertIn("обязательный \\(dpi.label)", provider)
        dpi_block = provider[provider.index("if plan.needsDpi"):provider.index("if plan.needsTgWs")]
        self.assertIn("if engine == .byeDpi && DpiEngine.of(server) == dpi", dpi_block)
        self.assertIn("dpi.runner.start(args: DpiArgs.build(plan.dpi.strategy", dpi_block)
        self.assertEqual(dpi_block.count("throw fail"), 2, "обе ошибки обязательного движка DPI должны прерывать подключение")
        self.assertNotIn("продолжаем без", dpi_block)

    def test_profile_dpi_engine_comes_from_profile(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        block = provider[provider.index("if engine == .byeDpi {"):provider.index("if plan.needsDpi")]
        self.assertIn("let dpi = DpiEngine.of(server)", block)
        self.assertIn("try dpi.runner.start(args: DpiArgs.build(strategy", block)
        self.assertNotIn("ByeDpiRunner.shared", block, "движок профиля берётся из extra.engine")
        cleanup = provider[provider.index("func cleanupTunnel"):]
        self.assertIn("ByeDpiRunner.shared.stop()", cleanup)
        self.assertIn("SpoofDpiRunner.shared.stop()", cleanup, "останавливаются оба движка, какой бы ни был запущен")
        for name in ("DpiModel.swift",):
            self.assertNotIn("ByeDpiRunner.shared", read("ios/Hydra/" + name), "мастер подбора использует движок запуска")

    def test_no_subprocess_in_trusttunnel_production_adapter(self):
        sources = "\n".join(p.read_text(encoding="utf-8") for p in (IOS / "HydraTunnel").glob("*TrustTunnel*.swift"))
        self.assertNotRegex(sources, r"\b(Process|posix_spawn|system\s*\()")

    def test_every_explicit_chain_is_fail_closed(self):
        routing = read("ios/Packages/HydraKit/Sources/HydraKit/Routing.swift")
        self.assertIn("explicitChainNotApplied", routing)
        self.assertNotIn("guardCount", routing, "цикл любой длины должен отклоняться, а не приниматься после 16 шагов")
        self.assertRegex(routing, r"if let via = n\.via[\s\S]*?detour.*== via[\s\S]*?throw")
        self.assertRegex(routing, r"if let via = plan\.proxyVia[\s\S]*?detour.*== via[\s\S]*?throw")

    def test_bridge_primary_via_is_rejected_before_native_start(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        guard = "viaOf(server) == nil || engine == .singBox"
        self.assertIn(guard, provider)
        self.assertLess(provider.index(guard), provider.index("TrustTunnelRunner(log:"))

    def test_native_service_stop_is_async_and_session_scoped(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        platform = read("ios/HydraTunnel/TunnelPlatformInterface.swift")
        self.assertIn("private let cleanupLock = NSLock()", provider)
        self.assertNotIn("NSRecursiveLock", provider)
        self.assertIn("private let session: UInt64", platform)
        self.assertIn("tunnel.serviceClosed(session: session)", platform)
        callback = provider[provider.index("func serviceClosed(session: UInt64)"):provider.index("/// Отдельный loopback-порт")]
        synchronous = callback.split("DispatchQueue.global().async", 1)[0]
        self.assertIn("cleanupLock.lock()", synchronous)
        self.assertIn("pendingStopSessionID = session", synchronous)
        self.assertIn("DispatchQueue.global().async", callback)
        self.assertNotIn("cleanupTunnel(", synchronous)
        self.assertNotIn("closeService(", synchronous)
        self.assertNotIn("cancelTunnelWithError(", synchronous)
        active = provider[provider.index("private func isSessionActiveLocked"):provider.index("/// Идемпотентный откат")]
        self.assertIn("pendingStopSessionID != session", active)

    def test_start_uses_monotonic_session_and_waits_for_final_rollback(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        self.assertIn("let session = prepareForStart()", provider)
        self.assertIn("private func prepareForStart() -> UInt64", provider)
        self.assertIn("nextSessionID += 1", provider)
        self.assertIn("private let startGate = DispatchSemaphore(value: 1)", provider)
        rollback = provider[provider.index("defer {", provider.index("let session = prepareForStart()")):provider.index("store.appendLog(\"Туннель: запуск\")")]
        self.assertIn("cleanupTunnel(session: session, final: true)", rollback)
        self.assertIn("startGate.signal()", rollback)
        self.assertLess(provider.index("startGate.signal()"), provider.index("store.appendLog(\"Туннель: запуск\")"))
        publication_unlock = provider.index("cleanupLock.unlock()", provider.index("commandServer = server0"))
        native_block = provider[provider.index("commandServer = server0"):provider.index("override func stopTunnel")]
        operation_lock = native_block.index("cleanupExecutionLock.lock()")
        self.assertIn("defer { cleanupExecutionLock.unlock() }", native_block[operation_lock:])
        native_start = native_block.index("try server0.start()")
        pre_start_check = native_block.index("guard isSessionActive(session)", operation_lock)
        self.assertLess(operation_lock, pre_start_check, "cleanup после publication должен завершиться до проверки/start")
        self.assertLess(pre_start_check, native_start, "уже закрытый commandServer нельзя запускать")
        self.assertLess(publication_unlock, provider.index("try server0.start()"), "cleanupLock нельзя удерживать во время native start")
        cancellation_check = native_block.index("guard isSessionActive(session)", native_start)
        self.assertLess(native_start, cancellation_check)
        self.assertLess(cancellation_check, native_block.index("try server0.startOrReloadService"))

    def test_stale_callbacks_and_defers_cannot_clean_or_cancel_new_session(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        self.assertIn("private func cleanupTunnel(session: UInt64, final: Bool = false) -> Bool", provider)
        cleanup = provider[provider.index("private func cleanupTunnel(session: UInt64"):provider.index("private func trustTunnelFailed")]
        self.assertIn("guard activeSessionID == session else", cleanup)
        self.assertLess(cleanup.index("guard activeSessionID == session else"), cleanup.index("ByeDpiRunner.shared.stop()"))
        self.assertLess(cleanup.index("cleanupExecutionLock.lock()"), cleanup.index("server.closeService()"))
        trust_failure = provider[provider.index("private func trustTunnelFailed"):provider.index("private func handleServiceClosed")]
        self.assertIn("guard cleanupTunnel(session: session) else", trust_failure)
        self.assertLess(trust_failure.index("guard cleanupTunnel(session: session) else"), trust_failure.index("cancelTunnelWithError("))
        service_failure = provider[provider.index("private func handleServiceClosed"):provider.index("private func fail")]
        self.assertIn("cleanupTunnel(session: session)", service_failure)
        self.assertIn("activeSessionID == session && pendingStopSessionID == session", service_failure)
        self.assertIn("pendingStopSessionID = nil", service_failure)
        self.assertLess(service_failure.index("cleanupTunnel(session: session)"), service_failure.index("cancelTunnelWithError("))
        self.assertEqual(service_failure.count("cancelTunnelWithError("), 1)

    def test_tgws_late_start_is_published_only_for_live_session(self):
        provider = read("ios/HydraTunnel/PacketTunnelProvider.swift")
        tgws = provider[provider.index("if plan.needsTgWs"):provider.index("let geoStore = GeoStore")]
        self.assertIn("cleanupLock.lock()", tgws)
        self.assertIn("isSessionActiveLocked(session)", tgws)
        self.assertIn("tgWs = tg", tgws)
        self.assertIn("TelegramProxyRuntime.publish", tgws)
        self.assertRegex(tgws, r"else\s*\{\s*tg\.stop\(\)")

    def test_running_invalid_native_state_is_classified_before_transition(self):
        runner = read("ios/HydraTunnel/TrustTunnelRunner.swift")
        handler = runner[runner.index("private func handleNativeState"):runner.index("private func probeListenerUntilReady")]
        self.assertLess(handler.index("let wasRunning = lifecycle.isRunning"), handler.index("lifecycle.updateNativeState"))
        self.assertIn("failStartOrRunning(RunnerError.invalidNativeState, wasRunning: wasRunning)", handler)
        failure = runner[runner.index("private func failStartOrRunning"):runner.index("private func completeStart")]
        self.assertIn("wasRunning: Bool", failure)
        self.assertIn("if wasRunning", failure)


if __name__ == "__main__":
    unittest.main()
