import HydraKit
import NetworkExtension
import SwiftUI
import UIKit

/// Мобильный терминал Zola: реальные NE-статус, выбранный профиль, счётчики sing-box и TG WS.
struct HomeView: View {
    @EnvironmentObject private var model: AppModel
    let goServers: () -> Void

    init(goServers: @escaping () -> Void) {
        self.goServers = goServers
    }

    var body: some View {
        HomeContent(model: model, onGoServers: goServers)
    }
}

private struct HomeContent: View {
    @ObservedObject var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var traffic: TrafficClient
    @StateObject private var updates = UpdateModel()
    let onGoServers: () -> Void
    @State private var tgMissing = false

    private var theme: HydraTheme { HydraTheme(rawValue: model.state.app.theme) ?? .ambient }

    init(model: AppModel, onGoServers: @escaping () -> Void) {
        self.model = model
        self.onGoServers = onGoServers
        _traffic = ObservedObject(wrappedValue: model.traffic)
    }

    private var zola: Bool { theme == .ambient }
    private var crimson: Bool { zola && model.hail.crimson }
    private var paletteAccent: Color { crimson ? ZolaCrimson.accent : theme.accent }
    private var paletteSecondary: Color { crimson ? ZolaCrimson.secondary : theme.secondary }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    UpdateBanner(model: updates)
                    AccountStatusCard()
                    coreCard
                    telemetryCard
                    nodeCard
                    telegramCard
                    tickerCard
                    // 0.8.7: ZOLA-OS — плашка багрового режима, «две головы» и живая консоль (только в теме Zola).
                    if zola {
                        crimsonBanner
                        twoHeadsCard
                        consoleCard
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(maxWidth: 720)
                .frame(maxWidth: .infinity)
            }
            .background {
                ZStack {
                    (crimson ? ZolaCrimson.bg : theme.bg).ignoresSafeArea()
                    TacticalGrid(accent: paletteSecondary).allowsHitTesting(false)
                }
            }
            .navigationTitle(theme.osName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if zola {
                    // 0.8.7: бейдж допуска Щ.И.Т. — уровень из реально включённых настроек (теми же факторами, что терминал);
                    // в режиме Hail Hydra — 7 и «контроль потерян». Только отображение.
                    ToolbarItem(placement: .topBarLeading) {
                        let level = ShieldClearance.levelOf(ClearanceFactors.of(app: model.state.app, routing: model.state.routing, hydra: crimson))
                        Text(L("ios_shield_clearance", Int32(level)))
                            .font(.caption2.monospaced().bold())
                            .foregroundStyle(crimson ? ZolaCrimson.accent : theme.secondary)
                            .accessibilityLabel(ShieldClearance.title(level))
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    HStack(spacing: 6) {
                        if zola {
                            // Кодовое имя узла ZOLA-OS (устойчивое, от того же ключа, что Earth-xxx).
                            Text(ZolaLore.codeNameOf(model.selected))
                                .font(.caption2.monospaced().bold())
                                .foregroundStyle(crimson ? ZolaCrimson.accent : theme.secondary)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 4)
                                .background((crimson ? ZolaCrimson.accent : theme.secondary).opacity(0.12), in: RoundedRectangle(cornerRadius: 4))
                                .onTapGesture(count: 5) { model.onZolaEmblemTap() }
                                .accessibilityHidden(true)
                        }
                        // 0.8.6-a2: Earth-616 — только без выбранного сервера; иначе вселенная зависит от сервера.
                        Text(MarvelTimeline.labelOf(model.selected))
                            .font(.caption2.monospaced().bold())
                            .foregroundStyle(theme.secondary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 4)
                            .background(theme.secondary.opacity(0.10), in: RoundedRectangle(cornerRadius: 4))
                            .accessibilityHidden(true)
                    }
                }
            }
            .hailHydraAlert(model)
            .onChange(of: updates.checkResult) { _, line in
                // 0.8.7: реальный итог проверки обновлений — в «Журнал наблюдений» консоли ZOLA-OS.
                if let line { model.feedJournal(line) }
            }
            .task { await updates.checkIfDue() }
        }
    }

    private var coreCard: some View {
        TacticalCard(theme: theme, prominent: model.status == .connected) {
            Text(theme.projectName)
                .font(.caption2.monospaced())
                .foregroundStyle(Color.hydraMuted)
                .multilineTextAlignment(.center)
            ZolaCoreButton(status: model.status, accent: coreColor, reduceMotion: reduceMotion) {
                if model.selected == nil && model.status != .connected && model.status != .connecting && model.status != .reasserting {
                    onGoServers()
                } else {
                    model.toggle()
                }
            }
            .padding(.vertical, 8)
            Text(statusText)
                .font(.caption.monospaced())
                .foregroundStyle(model.status == .connected ? theme.accent : coreColor)
            if model.status == .connected, let server = model.activeServer {
                Text([protocolName(server), pingText(server)].compactMap { $0 }.joined(separator: " • "))
                    .font(.caption2)
                    .foregroundStyle(Color.hydraMuted)
                    .multilineTextAlignment(.center)
                if let since = model.connectedSince {
                    Text(since, style: .timer)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(Color.hydraMuted)
                }
            }
        }
    }

    private var telemetryCard: some View {
        TacticalCard(theme: theme) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("↓ \(speed(traffic.downSpeed))")
                        .font(.subheadline.monospaced().bold())
                        .foregroundStyle(theme.terminalText)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    Text("\(L("info_down")) · \(bytes(traffic.down))")
                        .font(.caption2)
                        .foregroundStyle(Color.hydraMuted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Rectangle().fill(theme.border).frame(width: 1, height: 36)
                VStack(alignment: .trailing, spacing: 3) {
                    Text("↑ \(speed(traffic.upSpeed))")
                        .font(.subheadline.monospaced().bold())
                        .foregroundStyle(theme.secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    Text("\(L("info_up")) · \(bytes(traffic.up))")
                        .font(.caption2)
                        .foregroundStyle(Color.hydraMuted)
                        .multilineTextAlignment(.trailing)
                }
                .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var nodeCard: some View {
        let protocols: [ServerProfile] = model.state.servers.filter { $0.serverProtocol != nil }
            .reduce(into: [String: ServerProfile]()) { result, server in
                if result[server.protocolId] == nil { result[server.protocolId] = server }
            }
            .values.sorted { protocolName($0) < protocolName($1) }
        return TacticalCard(theme: theme) {
            Text(L("main_protocol").uppercased())
                .font(.caption2.monospaced().bold())
                .foregroundStyle(Color.hydraMuted)
            if !protocols.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 7) {
                        ForEach(protocols) { server in
                            Button(protocolName(server)) { model.select(server.id) }
                                .buttonStyle(TacticalChoiceStyle(selected: model.selected?.protocolId == server.protocolId, accent: theme.secondary, input: theme.input))
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
            Button(action: onGoServers) {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(L("info_server").uppercased())
                            .font(.caption2)
                            .foregroundStyle(Color.hydraMuted)
                        Text(model.selected?.name ?? L("main_no_server"))
                            .font(.subheadline.bold())
                            .foregroundStyle(theme.terminalText)
                            .multilineTextAlignment(.leading)
                        if let server = model.selected {
                            Text("\(server.address):\(server.port) · \(protocolName(server))")
                                .font(.caption2.monospaced())
                                .foregroundStyle(Color.hydraMuted)
                                .multilineTextAlignment(.leading)
                            if zola {
                                // 0.8.7: кодовое имя узла ZOLA-OS — только украшение, устойчивое.
                                Text("\(L("zola_node_codename")) · \(ZolaLore.codeNameOf(server))")
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(crimson ? ZolaCrimson.accent : theme.secondary)
                                    .lineLimit(1)
                            }
                        }
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right").foregroundStyle(theme.secondary)
                }
                .padding(12)
                .frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
                .background(theme.input, in: RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9).stroke(theme.border))
            }
            .buttonStyle(.plain)
            .accessibilityHint(L("main_change"))

            HStack(spacing: 9) {
                Image(systemName: "point.3.connected.trianglepath.dotted")
                    .foregroundStyle(theme.secondary)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(L("split_all_traffic"))
                        .font(.caption.bold())
                        .foregroundStyle(theme.terminalText)
                    Text(L("ios_full_route"))
                        .font(.caption2.monospaced())
                        .foregroundStyle(Color.hydraMuted)
                }
                Spacer()
            }
            .padding(11)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.secondary.opacity(0.07), in: RoundedRectangle(cornerRadius: 9))
        }
    }

    // MARK: - 0.8.7: ZOLA-OS

    /// Плашка активного багрового режима: состояние видно; выключение — явная кнопка (Паранойю без диалога не гасим).
    private var crimsonBanner: some View {
        TacticalCard(theme: theme, prominent: true) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(L("zola_hail_crimson_on"))
                        .font(.caption2.monospaced().bold())
                        .foregroundStyle(ZolaCrimson.accent)
                    Text(model.state.app.killSwitch ? "\(L("zola_hail_hint")) · \(L("ios_kill_switch_on"))" : L("zola_hail_hint"))
                        .font(.caption2)
                        .foregroundStyle(Color.hydraMuted)
                        .lineLimit(2)
                }
                Spacer(minLength: 8)
                Button(L("zola_hail_turn_off")) { model.turnOffHail() }
                    .font(.caption.bold())
                    .foregroundStyle(ZolaCrimson.accent)
                    .buttonStyle(.plain)
            }
        }
    }

    /// «Две головы»: только реальная цепочка (`extra.via`), иначе честное «резерва нет».
    private var twoHeadsCard: some View {
        let server = model.status == .connected ? model.activeServer : model.selected
        let head = ZolaLore.secondHeadOf(server, model.state.servers)
        return TacticalCard(theme: theme) {
            Text(L("zola_two_heads_title"))
                .font(.caption2.monospaced().bold())
                .foregroundStyle(Color.hydraMuted)
            if head.exists, let node = head.node {
                Text(String(format: L("zola_two_heads_via"), node.name, head.chainDepth))
                    .font(.caption)
                    .foregroundStyle(theme.terminalText)
                    .lineLimit(3)
                Text("\(ZolaLore.codeNameOf(node)) · \(MarvelTimeline.labelOf(node))")
                    .font(.caption2.monospaced())
                    .foregroundStyle(paletteSecondary)
            } else {
                Text(L("zola_two_heads_none"))
                    .font(.caption)
                    .foregroundStyle(Color.hydraMuted)
            }
        }
    }

    /// «ZOLA TAPE BANKS // LIVE»: лента по реальным событиям (статус NE, реестр, выбор сервера).
    private var consoleCard: some View {
        TacticalCard(theme: theme) {
            HStack {
                Text(L("zola_console_title"))
                    .font(.caption2.monospaced().bold())
                    .foregroundStyle(Color.hydraMuted)
                    .lineLimit(1)
                Spacer()
                Button(action: onGoServers) { Text(L("zola_console_open_log")) }
                    .font(.caption2)
                    .foregroundStyle(paletteSecondary)
                    .buttonStyle(.plain)
            }
            if model.zolaConsole.isEmpty {
                Text(L("zola_console_empty"))
                    .font(.caption2)
                    .foregroundStyle(Color.hydraMuted)
            } else {
                ForEach(Array(model.zolaConsole.suffix(6).enumerated()), id: \.offset) { _, line in
                    Text("> \(ZolaConsole.label(line.tag)) \(line.text)")
                        .font(.caption2.monospaced())
                        .foregroundStyle(line.tag == .insight ? Color.hydraDanger : (line.tag == .tvaMonitor ? paletteSecondary : Color.hydraMuted))
                        .lineLimit(1)
                }
            }
        }
    }

    private var telegramCard: some View {
        let enabled = TgWsPreset.isApplied(model.state.routing.routeConfig.rules)
        let presentation = TelegramProxyPresentation(isConnected: model.status == .connected, endpoints: model.telegramProxy)
        return TacticalCard(theme: theme, prominent: presentation.isRunning) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(theme.relayName)
                        .font(.caption.monospaced().bold())
                        .foregroundStyle(theme.secondary)
                    Text(L("tgws_sub"))
                        .font(.caption)
                        .foregroundStyle(Color.hydraMuted)
                }
                Spacer(minLength: 4)
                Toggle("", isOn: Binding(get: { enabled }, set: { on in
                    model.mutate { state in
                        var r = state.routing.routeConfig
                        let preset = TgWsPreset.rules()
                        if on {
                            for rule in preset where !r.rules.contains(rule) { r.rules.append(rule) }
                        } else {
                            r.rules.removeAll { preset.contains($0) }
                        }
                        state.routing.routes = r
                    }
                    model.applyTunnelSettings()
                }))
                .labelsHidden()
                .tint(theme.secondary)
                .accessibilityLabel(L("tgws_preset"))
            }
            if let endpoint = presentation.mtProto {
                telegramButton("MTProto", port: endpoint.port, link: endpoint.link, accent: theme.accent)
            }
            if let endpoint = presentation.socks5 {
                telegramButton("SOCKS5", port: endpoint.port, link: endpoint.link, accent: theme.secondary)
            }
            if !presentation.isRunning {
                Text(L(enabled ? "tgws_runtime_unavailable" : "tgp_need_on"))
                    .font(.caption2)
                    .foregroundStyle(enabled && model.status == .connected ? Color.hydraDanger : Color.hydraMuted)
            }
            if tgMissing {
                Text(L("tgp_missing")).font(.caption).foregroundStyle(.orange)
            }
        }
    }

    private func telegramButton(_ label: String, port: Int, link: String, accent: Color) -> some View {
        Button("\(label) · 127.0.0.1:\(port)") {
            guard let url = URL(string: link) else { return }
            UIApplication.shared.open(url) { ok in if !ok { tgMissing = true } }
        }
        .buttonStyle(TacticalEndpointStyle(accent: accent, background: theme.bg))
    }

    private var tickerCard: some View {
        TacticalCard(theme: theme) {
            Text("> [\(theme.tickerName)] \(statusText) · \(model.selected.map(protocolName) ?? L("main_no_server"))")
                .font(.caption2.monospaced())
                .foregroundStyle(Color.hydraMuted)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var coreColor: Color {
        switch model.status {
        case .connected: theme.accent
        case .connecting, .reasserting: theme.secondary
        case .invalid: .red
        default: .red
        }
    }

    private var statusText: String {
        switch model.status {
        case .connected: L("connected")
        case .connecting: L("connecting")
        case .reasserting: L("notif_reconnecting")
        case .disconnecting: L("btn_connecting")
        case .invalid: L("status_error")
        default: L("disconnected")
        }
    }
}

private struct TacticalCard<Content: View>: View {
    let theme: HydraTheme
    let prominent: Bool
    let content: Content

    init(theme: HydraTheme, prominent: Bool = false, @ViewBuilder content: () -> Content) {
        self.theme = theme
        self.prominent = prominent
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.card, in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(prominent ? theme.accent.opacity(0.55) : theme.border))
    }
}

private struct TacticalGrid: View {
    let accent: Color
    var body: some View {
        Canvas { context, size in
            let step: CGFloat = 28
            var path = Path()
            stride(from: CGFloat.zero, through: size.width, by: step).forEach { x in
                path.move(to: CGPoint(x: x, y: 0)); path.addLine(to: CGPoint(x: x, y: size.height))
            }
            stride(from: CGFloat.zero, through: size.height, by: step).forEach { y in
                path.move(to: CGPoint(x: 0, y: y)); path.addLine(to: CGPoint(x: size.width, y: y))
            }
            context.stroke(path, with: .color(accent.opacity(0.025)), lineWidth: 0.5)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct ZolaCoreButton: View {
    let status: NEVPNStatus
    let accent: Color
    let reduceMotion: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                Circle().fill(accent.opacity(0.10))
                Circle().stroke(accent, lineWidth: 3)
                if reduceMotion {
                    Oscilloscope(phase: 0, active: status == .connected, accent: accent)
                } else {
                    TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { timeline in
                        Oscilloscope(phase: timeline.date.timeIntervalSinceReferenceDate * 3.5,
                                     active: status == .connected, accent: accent)
                    }
                }
                VStack(spacing: 5) {
                    Image(systemName: "power").font(.title2.bold())
                    Text(buttonLabel)
                        .font(.caption.monospaced().bold())
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 22)
                }
                .foregroundStyle(accent)
            }
            .frame(width: 176, height: 176)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity)
        .accessibilityLabel(buttonLabel)
    }

    private var buttonLabel: String {
        switch status {
        case .connected: L("btn_disconnect")
        case .connecting: L("btn_cancel_connect")
        case .reasserting: L("btn_reconnecting")
        case .invalid: L("btn_error_retry")
        default: L("btn_connect")
        }
    }
}

private struct Oscilloscope: View {
    let phase: Double
    let active: Bool
    let accent: Color

    var body: some View {
        Canvas { context, size in
            guard size.width > 0, size.height > 0 else { return }
            var path = Path()
            let amplitude = active ? size.height * 0.09 : size.height * 0.015
            let mid = size.height / 2
            let phase = CGFloat(phase)
            for x in stride(from: CGFloat.zero, through: size.width, by: 3) {
                let unit = x / size.width
                let envelope = sin(unit * .pi)
                let y = mid + sin(unit * 14 + phase) * amplitude * envelope
                if x == 0 { path.move(to: CGPoint(x: x, y: y)) }
                else { path.addLine(to: CGPoint(x: x, y: y)) }
            }
            context.stroke(path, with: .color(accent.opacity(0.48)), lineWidth: 2)
        }
        .padding(13)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct TacticalChoiceStyle: ButtonStyle {
    let selected: Bool
    let accent: Color
    let input: Color
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.caption.monospaced().bold())
            .foregroundStyle(selected ? accent : Color.hydraMuted)
            .lineLimit(2)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 11)
            .frame(minWidth: 48, minHeight: 44)
            .background(selected ? accent.opacity(0.17) : input, in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(selected ? accent : accent.opacity(0.24)))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

private struct TacticalEndpointStyle: ButtonStyle {
    let accent: Color
    let background: Color
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.caption.bold())
            .foregroundStyle(background)
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .frame(maxWidth: .infinity, minHeight: 46)
            .padding(.horizontal, 8)
            .background(accent, in: RoundedRectangle(cornerRadius: 11))
            .opacity(configuration.isPressed ? 0.72 : 1)
    }
}

private func protocolName(_ server: ServerProfile) -> String {
    server.serverProtocol?.displayName.components(separatedBy: " (").first ?? server.protocolId
}

private func pingText(_ server: ServerProfile) -> String? {
    server.pingMs >= 0 ? String(format: L("servers_ping_ms"), server.pingMs) : nil
}

private func bytes(_ n: Int64) -> String {
    ByteCountFormatter.string(fromByteCount: n, countStyle: .binary)
}

private func speed(_ n: Int64) -> String {
    ByteCountFormatter.string(fromByteCount: n, countStyle: .binary) + "/s"
}

/// Диалоги «Hail Hydra» (0.8.7): включение «Паранойи» и её отключение — только с явного согласия. Один и тот же
/// модификатор висит на каждом экране с полем ввода лора (главный, серверы), чтобы диалог открывался там, где введена фраза.
extension View {
    func hailHydraAlert(_ model: AppModel) -> some View {
        alert(L("zola_hail_title"), isPresented: Binding(get: { model.hail.dialog != .none }, set: { if !$0 { model.declineHail() } })) {
            if model.hail.dialog == .askEnable {
                Button(L("zola_hail_enable")) { model.confirmHail() }
                Button(L("zola_hail_keep_ks"), role: .cancel) { model.declineHail() }
            } else if model.hail.dialog == .askDisable {
                Button(L("zola_hail_disable"), role: .destructive) { model.confirmHail() }
                Button(L("zola_hail_keep_mode"), role: .cancel) { model.declineHail() }
            }
        } message: {
            Text(L(model.hail.dialog == .askDisable ? "zola_hail_ask_disable" : "zola_hail_ask_enable"))
        }
    }
}
