import HydraKit
import SwiftUI

/// WDTT (0.8.6) — подключение гостем VK Teams без профиля, статус и журнал, сброс гостя, список серверов WDTT.
/// Аналог вкладки WdttScreen на Android. Туннель — тот же, что с «Главной» (AppModel.connect).
struct WdttView: View {
    @EnvironmentObject var model: AppModel
    @State private var link = ""
    @State private var guestSaved = false
    @State private var lines: [String] = []
    var theme: HydraTheme { HydraTheme(rawValue: model.state.app.theme) ?? .ambient }

    private var wdtt: [ServerProfile] { model.state.servers.filter { $0.serverProtocol == .wdtt } }
    private var up: Bool { model.status.isUp }
    private var target: ServerProfile? {
        if up { return model.activeServer }
        return wdtt.first { $0.id == model.state.app.lastServerId } ?? (wdtt.count == 1 ? wdtt.first : nil)
    }

    var body: some View {
        NavigationStack {
            List {
                connectSection
                statusSection
                guestSection
                serversSection
            }
            .scrollContentBackground(.hidden)
            .background(theme.bg.ignoresSafeArea())
            .navigationTitle(L("tab_wdtt"))
            .onAppear(perform: refresh)
            .onChange(of: model.status) { _, _ in
                refresh()
                // Файл кэша гостя появляется во время подключения.
                guestSaved = model.wdttGuestSaved()
            }
            .refreshable { lines = model.store.readLog() }
        }
    }

    /// Подключение без профиля и импорт ссылки.
    private var connectSection: some View {
        Section {
            Text(L("wdtt_connect_about")).font(.footnote).foregroundStyle(Color.hydraMuted)
            LabeledContent(L("info_server"), value: target?.name ?? "—")
            Button {
                if up { model.disconnect() } else { model.wdttToggle() }
            } label: {
                Text(up ? L("btn_disconnect") : L("btn_connect")).frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).tint(theme.accent)
            .disabled(!up && target == nil)
            HStack {
                TextField(L("wdtt_add_hint"), text: $link)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button(L("import_action")) {
                    model.importText(link)
                    link = ""
                }
                .disabled(link.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        } header: { Text(L("wdtt_connect_title")) }
    }

    /// Статус и журнал туннеля.
    private var statusSection: some View {
        Section(L("wdtt_status_title")) {
            Text(L("info_status") + ": " + statusText).font(.subheadline.weight(.semibold))
            if lines.isEmpty {
                Text(L("wdtt_log_empty")).font(.footnote).foregroundStyle(.secondary)
            } else {
                ForEach(Array(lines.suffix(40).enumerated()), id: \.offset) { _, l in
                    logLine(l)
                }
            }
        }
    }

    /// Одна строка журнала: ошибки — цветом опасности.
    private func logLine(_ l: String) -> some View {
        let bad = l.contains(L("ios_log_error_marker")) || l.contains("ERROR")
        return Text(l).font(.caption2.monospaced()).foregroundStyle(bad ? Color.hydraDanger : Color.primary)
    }

    /// Гостевой аккаунт VK Teams.
    private var guestSection: some View {
        Section {
            Text(L("wdtt_guest_about")).font(.footnote).foregroundStyle(Color.hydraMuted)
            LabeledContent(L("wdtt_guest_title"), value: L(guestSaved ? "wdtt_guest_saved" : "wdtt_guest_none"))
            Button(L("wdtt_guest_reset"), role: .destructive) {
                guestSaved = model.resetWdttGuest()
            }
            .disabled(!guestSaved || up)
        }
    }

    /// Свои серверы WDTT.
    private var serversSection: some View {
        Section(L("wdtt_servers_title")) {
            if wdtt.isEmpty { Text(L("wdtt_no_servers")).font(.footnote).foregroundStyle(.secondary) }
            ForEach(wdtt) { s in serverRow(s) }
        }
    }

    /// Строка сервера: выбор, имя и адрес, замер скорости.
    private func serverRow(_ s: ServerProfile) -> some View {
        Button { model.select(s.id) } label: { serverRowLabel(s) }
    }

    private func serverRowLabel(_ s: ServerProfile) -> some View {
        HStack {
            Image(systemName: s.id == model.state.app.lastServerId ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(theme.accent)
            VStack(alignment: .leading) {
                Text(s.name).foregroundStyle(.primary)
                Text(s.address).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if model.measuring.contains(s.id) { ProgressView() }
            else { Button(L("sub_ping")) { model.ping(s) }.buttonStyle(.borderless) }
        }
    }

    private var statusText: String {
        switch model.status {
        case .connected: return L("connected")
        case .connecting, .reasserting: return L("btn_connecting")
        case .disconnecting: return L("btn_disconnect")
        case .invalid: return L("status_error")
        default: return L("disconnected")
        }
    }

    private func refresh() {
        guestSaved = model.wdttGuestSaved()
        lines = model.store.readLog()
    }
}

extension AppModel {
    /// «Подключить» на вкладке WDTT: выбирает сервер WDTT и поднимает тот же туннель, что и «Главная».
    func wdttToggle() {
        let list = state.servers.filter { $0.serverProtocol == .wdtt }
        guard let s = list.first(where: { $0.id == state.app.lastServerId }) ?? (list.count == 1 ? list.first : nil) else {
            message = L("wdtt_no_servers")
            return
        }
        mutate { $0.app.lastServerId = s.id }
        connect()
    }

    /// Гость VK Teams хранится клиентом в файле кэша в контейнере расширения.
    func wdttGuestSaved() -> Bool {
        FileManager.default.fileExists(atPath: store.directory.appendingPathComponent(WdttArgs.cacheFileName).path)
    }

    /// Возвращает, остался ли файл кэша после сброса.
    @discardableResult
    func resetWdttGuest() -> Bool {
        let url = store.directory.appendingPathComponent(WdttArgs.cacheFileName)
        try? FileManager.default.removeItem(at: url)
        store.appendLog(L("wdtt_guest_done"))
        return wdttGuestSaved()
    }
}
