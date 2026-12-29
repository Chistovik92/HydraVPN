import Combine
import Foundation
import HydraKit
import NetworkExtension
import SwiftUI
import WidgetKit

/// Состояние и действия приложения — аналог MainViewModel на Android. Источник правды —
/// HydraStore в App Group: туннель и виджет читают тот же файл.
@MainActor
final class AppModel: ObservableObject {
    let store = HydraStore.shared()
    @Published private(set) var state: HydraState
    @Published private(set) var status: NEVPNStatus = .disconnected
    @Published var message: String?
    @Published var refreshing: Set<Int64> = []
    @Published var measuring: Set<Int64> = []
    @Published var connectedSince: Date?
    @Published private(set) var activeServer: ServerProfile?
    @Published private(set) var telegramProxy = TelegramProxyEndpoints()
    /// Блокировка рекламы (0.8.7): правило реально есть в конфиге работающего туннеля (пишет расширение).
    @Published private(set) var adBlockActive = false
    private var telegramRuntimeTask: Task<Void, Never>?
    private var cancellables = Set<AnyCancellable>()
    /// Растёт после обновления geo-баз: экран «Geo-базы» перечитывает хранилище.
    @Published var geoVersion = 0
    let traffic = TrafficClient()

    init() {
        state = store.load()
        // 0.8.7: файл состояния не прочитался — он сохранён рядом (state.json.broken), запись заблокирована
        if store.loadFailure != nil { message = L("msg_state_unreadable") }
        loadHail()
        observeZolaEvents()
        NotificationCenter.default.addObserver(forName: .NEVPNStatusDidChange, object: nil, queue: .main) { [weak self] n in
            guard let conn = n.object as? NEVPNConnection else { return }
            Task { @MainActor in self?.apply(status: conn.status, since: conn.connectedDate) }
        }
        Task { await refreshStatus() }
    }

    func refreshStatus() async {
        let m = await VPNController.load()
        apply(status: m?.connection.status ?? .disconnected, since: m?.connection.connectedDate)
    }

    private func apply(status: NEVPNStatus, since: Date?) {
        let wasConnected = self.status == .connected
        self.status = status
        connectedSince = status == .connected ? since : nil
        if status == .connected {
            if !wasConnected || activeServer == nil { activeServer = selected }
        } else if status == .disconnected || status == .invalid {
            activeServer = nil
        }

        telegramRuntimeTask?.cancel()
        telegramProxy = status == .connected ? TelegramProxyRuntime.read(store: store) : TelegramProxyEndpoints()
        adBlockActive = status == .connected && AdBlockRuntime.read(store: store)
        if status == .connected {
            // NE может сообщить .connected раньше, чем расширение забиндит TG WS и атомарно запишет порты.
            // Читаем фактический runtime-файл до остановки, не подменяя отсутствующий listener сохранённым preset.
            telegramRuntimeTask = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 1_000_000_000)
                    guard let self, self.status == .connected else { return }
                    let current = TelegramProxyRuntime.read(store: self.store)
                    if self.telegramProxy != current { self.telegramProxy = current }
                    let ad = AdBlockRuntime.read(store: self.store)
                    if self.adBlockActive != ad { self.adBlockActive = ad }
                }
            }
        }
        if status == .connected { traffic.connect() } else if status == .disconnected { traffic.disconnect() }
        WidgetCenter.shared.reloadAllTimelines()
    }

    // MARK: - сохранение

    func mutate(_ body: (inout HydraState) -> Void) {
        var s = state
        body(&s)
        state = s
        do { try store.save(s) } catch { message = L("msg_backup_save_failed", error.localizedDescription) }
        WidgetCenter.shared.reloadAllTimelines()
    }

    var selected: ServerProfile? { state.selectedServer }

    // MARK: - 0.8.7: «Hail Hydra» и живая консоль ZOLA-OS

    /// Состояние автомата «Hail Hydra»: crimson/paranoiaOwned — из хранилища, диалог и счётчик — в памяти.
    @Published var hail = HailHydra.State()
    @Published private(set) var zolaConsole: [ZolaConsole.Line] = []
    private var tapExpiry: Task<Void, Never>?

    private func loadHail() {
        hail = (state.app.hailHydra ?? .init()).state
    }

    /// Пять касаний эмблемы: багровый режим включается сразу (оформление), Kill Switch — только после согласия.
    func onZolaEmblemTap() {
        let t = HailHydra.reduce(hail, .tap(killSwitchOn: state.app.killSwitch))
        applyHail(t)
        tapExpiry?.cancel()
        if t.state.taps > 0 && t.state.dialog == .none {
            tapExpiry = Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(HailHydra.TAP_WINDOW_MS) * 1_000_000)
                guard let self else { return }
                self.applyHail(HailHydra.reduce(self.hail, .tapExpired))
            }
        }
    }

    func confirmHail() {
        let t = HailHydra.reduce(hail, .confirm)
        applyHail(t)
        switch t.effect {
        case .enableKillSwitch: mutate { $0.app.killSwitch = true; $0.app.hailHydra = t.state.persistent }; applyTunnelSettings()
        case .disableKillSwitch: mutate { $0.app.killSwitch = false; $0.app.hailHydra = t.state.persistent }; applyTunnelSettings()
        case .none: break
        }
    }

    func declineHail() { applyHail(HailHydra.reduce(hail, .decline)) }

    /// Явное выключение из настроек: Паранойю, включённую режимом, без диалога не гасим.
    func turnOffHail() { applyHail(HailHydra.reduce(hail, .turnOff)) }

    /// Второй вход (0.8.7): активационная фраза или кодовое слово в поле ввода. Только распознаёт ввод и открывает
    /// **тот же явный диалог**, что и пять касаний; вне темы Zola сигнал игнорируется. Ничего не включает.
    func onLoreInput(_ text: String) {
        guard LorePhrases.isActivationPhrase(text), HydraTheme(rawValue: state.app.theme) == .ambient else { return }
        applyHail(HailHydra.reduce(hail, .activate))
    }

    /// Строка «Журнала наблюдений» — только реальное событие (синхронизация подписки, проверка обновлений).
    func feedJournal(_ line: String) { feedConsole(.journal(line)) }

    private func applyHail(_ t: HailHydra.Transition) {
        hail = t.state
        if state.app.hailHydra != t.state.persistent {
            mutate { $0.app.hailHydra = t.state.persistent }
        }
    }

    /// Лента консоли — только реальные события: статус NE, реестр серверов, выбор сервера.
    private func feedConsole(_ event: ZolaConsole.Event) {
        zolaConsole = ZolaConsole.reduce(zolaConsole, event)
    }

    private func observeZolaEvents() {
        // Смена статуса NE — реальное событие.
        $status.dropFirst().removeDuplicates().sink { [weak self] s in
            guard let self else { return }
            self.feedConsole(.state(Self.zolaStatusName(s), serverName: self.activeServer?.name ?? self.selected?.name))
        }.store(in: &cancellables)
        // Реестр серверов: только когда число узлов действительно изменилось.
        $state.map(\.servers.count).removeDuplicates().dropFirst().sink { [weak self] n in
            self?.feedConsole(.servers(n))
        }.store(in: &cancellables)
        // Выбор сервера пользователем.
        $state.map(\.app.lastServerId).removeDuplicates().dropFirst().sink { [weak self] id in
            guard let self else { return }
            self.feedConsole(.selected(id.flatMap { i in self.state.servers.first { $0.id == i }?.name }))
        }.store(in: &cancellables)
        // Пользователь сам выключил Kill Switch в настройках — режим больше им не «владеет».
        $state.map(\.app.killSwitch).removeDuplicates().dropFirst().sink { [weak self] on in
            guard let self, !on, self.hail.paranoiaOwned else { return }
            self.applyHail(HailHydra.Transition(state: HailHydra.State(crimson: self.hail.crimson, paranoiaOwned: false), effect: .none))
        }.store(in: &cancellables)
    }

    private static func zolaStatusName(_ s: NEVPNStatus) -> String {
        switch s {
        case .connected: "CONNECTED"
        case .connecting: "CONNECTING"
        case .disconnecting: "DISCONNECTING"
        case .reasserting: "RECONNECTING"
        case .invalid: "ERROR"
        default: "DISCONNECTED"
        }
    }

    // MARK: - подключение

    func toggle() {
        if status.isUp { disconnect() } else { connect() }
    }

    func connect() {
        guard let server = selected else { message = L("main_no_server"); return }
        if server.serverProtocol?.supportedOnIOS != true {
            message = L("ios_protocol_not_on_ios", server.serverProtocol?.displayName ?? server.protocolId)
            return
        }
        Task {
            do { try await VPNController.connect(state) } catch { message = error.localizedDescription }
        }
    }

    func disconnect() { Task { await VPNController.disconnect() } }

    /// Выбор сервера; при поднятом туннеле — сразу переключение (как на Android).
    func select(_ id: Int64) {
        mutate { $0.app.lastServerId = id }
        if status.isUp { Task { await VPNController.disconnect(); try? await Task.sleep(nanoseconds: 700_000_000); connect() } }
    }

    /// Настройки, влияющие на конфигурацию туннеля: переустановить её и, если туннель поднят, переподключиться.
    func applyTunnelSettings(reconnect: Bool = true) {
        let s = state
        Task {
            _ = try? await VPNController.install(s)
            if reconnect && status == .connected {
                await VPNController.disconnect()
                try? await Task.sleep(nanoseconds: 700_000_000)
                connect()
            }
        }
    }

    // MARK: - импорт

    func importText(_ text: String, subscriptionName: String? = nil) {
        switch ImportDetector.classify(text) {
        case .empty: message = L("srv_clipboard_empty")
        case .unsupportedJSON: message = L("import_json_unsupported")
        case .hydraLinkError: message = L("import_hydra_link")
        case .openFluxError(let code):
            switch code {
            case "damaged", "case_changed", "bad_payload", "too_large", "not_link": message = L("import_of_damaged")
            case "unsupported_version": message = L("import_of_version")
            case "short_secret", "session_secret": message = L("import_of_secret")
            case "stream_unsupported": message = L("import_of_stream")
            default: message = L("import_of_other", code)
            }
        case .unknown: message = L("import_unknown")
        case .subscriptionURL(let url, let hint): addSubscription(name: subscriptionName ?? hint, url: url)
        case .servers(let profiles):
            mutate { s in
                for var p in profiles { p.id = s.nextServerId(); s.servers.append(p) }
            }
            message = profiles.count == 1 ? L("import_done_one", profiles[0].name) : L("import_done_servers", profiles.count)
        }
    }

    func addServer(_ p: ServerProfile) {
        mutate { s in var n = p; n.id = s.nextServerId(); s.servers.append(n) }
    }

    func deleteServer(_ p: ServerProfile) { mutate { $0.servers.removeAll { $0.id == p.id } } }

    /// Профиль домена сервера (0.8.6-b): ручной выбор; nil — снова выводить автоматически.
    func setDomainProfile(_ p: ServerProfile, _ profile: DomainProfile?) {
        mutate { s in
            guard let i = s.servers.firstIndex(where: { $0.id == p.id }) else { return }
            s.servers[i] = DomainProfiles.with(s.servers[i], profile)
        }
    }

    // MARK: - подписки

    /// `import Combine` (нужен для AnyCancellable в observeZolaEvents) делает видимым и `Combine.Subscription` —
    /// поэтому тип подписки здесь квалифицируется явно.
    func addSubscription(name: String, url: String) {
        let clean = url.trimmingCharacters(in: .whitespaces)
        var id: Int64 = 0
        mutate { s in
            if let existing = s.subscriptions.first(where: { $0.url.trimmingCharacters(in: .whitespaces) == clean }) {
                id = existing.id
            } else {
                id = s.nextSubscriptionId()
                s.subscriptions.append(HydraKit.Subscription(id: id, name: name, url: clean))
            }
        }
        refresh(subscriptionId: id)
    }

    func refresh(subscriptionId id: Int64) { Task { await refreshNow(id) } }

    func refreshNow(_ id: Int64) async {
        guard !refreshing.contains(id), let sub = state.subscriptions.first(where: { $0.id == id }) else { return }
        refreshing.insert(id)
        do {
            defer { refreshing.remove(id) }
            do {
                let result = try await SubscriptionClient.fetch(sub.url, headers: HydraDevice.headers, subscriptionId: id)
                let before = Set(state.servers.filter { $0.subscriptionId == id }.map(SubscriptionSync.key))
                var failure: Error?
                mutate { s in
                    do { try SubscriptionClient.apply(result, subscriptionId: id, to: &s) } catch { failure = error }
                }
                if let failure { throw failure }
                let after = Set(result.profiles.map(SubscriptionSync.key))
                let synced = L("sub_refreshed", state.subscriptions.first { $0.id == id }?.displayName ?? sub.name,
                               result.profiles.count, after.subtracting(before).count, before.subtracting(after).count)
                message = synced
                feedJournal(synced) // 0.8.7: тот же реальный итог — в «Журнал наблюдений» консоли
            } catch {
                mutate { s in
                    if let i = s.subscriptions.firstIndex(where: { $0.id == id }) { s.subscriptions[i].lastError = error.localizedDescription }
                }
                message = L("import_fail_sub", sub.displayName, error.localizedDescription)
            }
        }
    }

    func refreshAllSubscriptions() { state.subscriptions.forEach { refresh(subscriptionId: $0.id) } }

    /// Автообновление: подписки, у которых прошло autoUpdateHours (при запуске и из фоновой задачи).
    func refreshDueSubscriptions() { Task { await refreshDueNow() } }

    func refreshDueNow(now: Date = Date()) async {
        let ms = Int64(now.timeIntervalSince1970 * 1000)
        for s in state.subscriptions where s.autoUpdate && ms - s.lastUpdated >= Int64(max(1, s.autoUpdateHours)) * 3_600_000 {
            await refreshNow(s.id)
        }
    }

    func deleteSubscription(_ sub: HydraKit.Subscription) {
        mutate { s in
            s.servers.removeAll { $0.subscriptionId == sub.id }
            s.subscriptions.removeAll { $0.id == sub.id }
        }
    }

    func updateSubscription(_ sub: HydraKit.Subscription) {
        mutate { s in if let i = s.subscriptions.firstIndex(where: { $0.id == sub.id }) { s.subscriptions[i] = sub } }
    }

    // MARK: - пинг

    func ping(_ p: ServerProfile) { Task { await measure(p) } }

    private func measure(_ p: ServerProfile) async {
        guard !measuring.contains(p.id) else { return }
        measuring.insert(p.id)
        defer { measuring.remove(p.id) }
        // Каскад (0.8.6-a2): раньше мерился только первый переход, и сервер показывал пинг при мёртвом выходном узле.
        // Недоступный переход цепочки (в том числе последний) — «недоступно» целиком.
        var ms = await Ping.measure(host: p.address, port: p.port)
        var via = viaOf(p)
        var visited = Set<Int64>()
        while let target = via, let id = RouteTarget.nodeId(target), !visited.contains(id),
              let node = state.servers.first(where: { $0.id == id }) {
            visited.insert(id)
            if await Ping.measure(host: node.address, port: node.port) < 0 { ms = -1 }
            via = viaOf(node)
        }
        mutate { s in if let i = s.servers.firstIndex(where: { $0.id == p.id }) { s.servers[i].pingMs = ms } }
    }

    /// Не больше восьми замеров одновременно (как на Android).
    func pingAll(_ list: [ServerProfile]? = nil) {
        let targets = list ?? state.servers
        Task {
            await withTaskGroup(of: Void.self) { group in
                var inFlight = 0
                for p in targets {
                    if inFlight >= 8 { await group.next(); inFlight -= 1 }
                    group.addTask { await self.measure(p) }
                    inFlight += 1
                }
            }
        }
    }

    // MARK: - профили маршрутизации

    func saveRoutingProfile(_ name: String) {
        let n = name.trimmingCharacters(in: .whitespaces)
        guard !n.isEmpty else { return }
        mutate { s in
            s.routingProfiles.removeAll { $0.name.caseInsensitiveCompare(n) == .orderedSame }
            s.routingProfiles.append(RoutingProfile(name: n, routing: s.routing))
        }
    }

    func applyRoutingProfile(_ p: RoutingProfile) {
        mutate { $0.routing = p.routing }
        applyTunnelSettings()
    }

    func deleteRoutingProfile(_ p: RoutingProfile) { mutate { $0.routingProfiles.removeAll { $0.name == p.name } } }

    // MARK: - резервная копия

    func exportBackup() -> Data? {
        do { return try BackupCodec.export(state, appVersion: "ios-" + HydraDevice.version) } catch {
            message = L("msg_backup_save_failed", error.localizedDescription); return nil
        }
    }

    func importBackup(_ data: Data) {
        guard !status.isUp else { message = L("msg_backup_disconnect_first"); return }
        do {
            let restored = try BackupCodec.import(data, into: state)
            mutate { $0 = restored }
            message = L("msg_backup_restored", restored.servers.count, restored.subscriptions.count, 0)
        } catch {
            message = L("msg_backup_restore_failed", error.localizedDescription)
        }
    }

    func resetSettings() {
        // Не читаемый файл настроек убирается (копия уже рядом) — иначе сброс не смог бы сохраниться
        store.discardUnreadable()
        mutate { s in
            s.routing = RoutingSettings()
            let last = s.app.lastServerId
            s.app = AppSettings()
            s.app.lastServerId = last
        }
        message = L("msg_reset_done")
    }
}
