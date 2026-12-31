import BackgroundTasks
import HydraKit
import LocalAuthentication
import SwiftUI

@main
struct HydraApp: App {
    @StateObject private var model = AppModel()
    @StateObject private var routers = RouterModel()
    @Environment(\.scenePhase) private var phase
    @State private var unlocked = false
    @State private var backgroundedAt: Date?
    /** Ссылка, пришедшая пока включена блокировка; выполняется после разблокировки (как pendingIntent на Android). */
    @State private var pendingURL: URL?
    static let refreshTask: String = {
        let urlTypes = Bundle.main.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]]
        let urlName = urlTypes?.first?["CFBundleURLName"] as? String
        if let urlName, urlName.hasSuffix(".import") {
            return "\(urlName.dropLast(".import".count)).subscriptions"
        }
        return (Bundle.main.bundleIdentifier ?? "ru.gidravpn.hydra") + ".subscriptions"
    }()

    init() {
        TrafficClient.setupLibbox()
        // Автообновление подписок в фоне (как WorkManager на Android): iOS сама выбирает момент.
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.refreshTask, using: nil) { task in
            Task { @MainActor in
                await AppModel().refreshDueNow()
                HydraApp.scheduleRefresh()
                task.setTaskCompleted(success: true)
            }
        }
    }

    static func scheduleRefresh() {
        let r = BGAppRefreshTaskRequest(identifier: refreshTask)
        r.earliestBeginDate = Date(timeIntervalSinceNow: 3600)
        try? BGTaskScheduler.shared.submit(r)
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if model.state.app.appLock && !unlocked {
                    LockView(onUnlock: authenticate)
                } else {
                    RootView()
                        // Ссылка, ждавшая разблокировки, обрабатывается один раз — когда RootView уже показан.
                        .onAppear { flushPendingURL() }
                }
            }
            .environmentObject(model)
            .environmentObject(routers)
            .preferredColorScheme(.dark)
            // hydra://open — тап по виджету: просто открыть приложение; остальное — импорт ссылки.
            // hydravpn-router://… — ссылка сопряжения роутера: добавить его на вкладку «Роутеры».
            .onOpenURL { url in
                // Как на Android (MainActivity.pendingIntent): при включённой блокировке ссылка ждёт
                // разблокировки, а не импортируется поверх LockScreen (0.8.7 — раньше импортировалась сразу).
                guard !(model.state.app.appLock && !unlocked) else { pendingURL = url; return }
                openURL(url)
            }
            // При включённой блокировке содержимое не показывается в переключателе приложений.
            .overlay { if model.state.app.appLock && phase != .active { LockView(onUnlock: nil) } }
        }
        .onChange(of: phase) { _, p in
            switch p {
            case .background:
                backgroundedAt = Date()
                HydraApp.scheduleRefresh()
            case .active:
                Task { await model.updateGeo(manual: false) }
                if let t = backgroundedAt, Date().timeIntervalSince(t) > 30 { unlocked = false }
                backgroundedAt = nil
                model.refreshDueSubscriptions()
                Task { await BotSync.syncIfDue(model) }
                Task { await model.refreshStatus() }
            default: break
            }
        }
    }

    private func authenticate() {
        let ctx = LAContext()
        var error: NSError?
        // .deviceOwnerAuthentication — Face ID / Touch ID с запасным вариантом кода-пароля.
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
            unlocked = true   // на устройстве нет ни биометрии, ни кода — не запираем владельца
            return
        }
        ctx.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: L("lock_prompt_subtitle")) { ok, _ in
            DispatchQueue.main.async { if ok { unlocked = true } }
        }
    }

    // MARK: - ссылки извне

    /// Ссылка, принятая через `onOpenURL`. Текст проходит через ту же нормализацию (LinkText), что камера,
    /// QR из фото и буфер: обёртки/кавычки и `HYDRA://CRYPT1/…` открываются так же, как чистая ссылка.
    private func openURL(_ url: URL) {
        // hydravpn-router://… — ссылка сопряжения роутера: добавить его на вкладку «Роутеры».
        if url.scheme?.lowercased() == RouterLink.scheme { routers.add(link: url.absoluteString, token: "", name: ""); return }
        // hydra://open (хост — без учёта регистра: виджет может отдать и `hydra://OPEN`) — просто открыть.
        if url.scheme?.lowercased() == HydraCryptLink.scheme, url.host?.lowercased() == "open" { return }
        model.importText(url.absoluteString)
    }

    private func flushPendingURL() {
        guard !(model.state.app.appLock && !unlocked), let url = pendingURL else { return }
        pendingURL = nil
        openURL(url)
    }
}

struct LockView: View {
    let onUnlock: (() -> Void)?
    var body: some View {
        ZStack {
            HydraTheme.ambient.bg.ignoresSafeArea()
            if let onUnlock {
                VStack(spacing: 14) {
                    Image(systemName: "lock.shield").font(.system(size: 56)).foregroundStyle(HydraTheme.ambient.accent)
                    Text(L("lock_title")).font(.title2.weight(.semibold))
                    Text(L("lock_hint")).font(.footnote).foregroundStyle(Color.hydraMuted).multilineTextAlignment(.center)
                    Button(L("lock_unlock"), action: onUnlock).buttonStyle(.borderedProminent).tint(HydraTheme.ambient.accent)
                }
                .padding(32)
                .onAppear(perform: onUnlock)
            }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @State private var tab = 0
    var theme: HydraTheme { HydraTheme(rawValue: model.state.app.theme) ?? .ambient }

    var body: some View {
        TabView(selection: $tab) {
            HomeView(goServers: { tab = 1 }).tabItem { Label(L("tab_main"), systemImage: "house.fill") }.tag(0)
            ServersView(onSelected: { tab = 0 }).tabItem { Label(L("tab_servers"), systemImage: "server.rack") }.tag(1)
            WdttView().tabItem { Label(L("tab_wdtt"), systemImage: "bolt.fill") }.tag(5)
            ProfileView().tabItem { Label(L("tab_profile"), systemImage: "person.fill") }.tag(2)
            RoutersView().tabItem { Label(L("tab_routers"), systemImage: "wifi.router") }.tag(3)
            SettingsView().tabItem { Label(L("tab_settings"), systemImage: "gearshape.fill") }.tag(4)
        }
        .tint(theme.accent)
        .background(theme.bg.ignoresSafeArea())
        .toolbarBackground(theme.card, for: .tabBar)
        .toolbarBackground(.visible, for: .tabBar)
        .alert(model.message ?? "", isPresented: Binding(get: { model.message != nil }, set: { if !$0 { model.message = nil } })) {
            Button(L("action_ok"), role: .cancel) {}
        }
    }
}
