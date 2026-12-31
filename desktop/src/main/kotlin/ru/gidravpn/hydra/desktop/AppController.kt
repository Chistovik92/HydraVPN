package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import ru.gidravpn.hydra.bot.BotClient
import ru.gidravpn.hydra.bot.BotException
import ru.gidravpn.hydra.bot.BotJson
import ru.gidravpn.hydra.bot.BotSyncPlanner
import ru.gidravpn.hydra.data.dpi.DpiArgs
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.geo.CustomGeoSource
import ru.gidravpn.hydra.data.geo.GeoSettings
import ru.gidravpn.hydra.data.geo.GeoSources
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.routing.RouteGroup
import ru.gidravpn.hydra.data.routing.RouteRule
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.routing.withVia
import ru.gidravpn.hydra.data.geo.GeoKind
import ru.gidravpn.hydra.data.geo.GeoUpdater
import ru.gidravpn.hydra.data.geo.JvmGeoHttp
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.DomainProfile
import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.routing.RouteKind
import ru.gidravpn.hydra.data.routing.RoutePlan
import ru.gidravpn.hydra.data.routing.RoutePlanFactory
import ru.gidravpn.hydra.data.routing.viaOf
import ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.NetRuleType
import ru.gidravpn.hydra.data.model.NetworkRule
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import ru.gidravpn.hydra.data.model.Subscription
import ru.gidravpn.hydra.data.subscription.LinkBuilder
import ru.gidravpn.hydra.data.subscription.HydraLink
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.data.subscription.LinkText
import ru.gidravpn.hydra.data.subscription.OlcRtcConfigBuilder
import ru.gidravpn.hydra.data.subscription.OpenFluxArgs
import ru.gidravpn.hydra.data.subscription.OpenFluxLink
import ru.gidravpn.hydra.data.subscription.WdttArgs
import ru.gidravpn.hydra.data.subscription.XrayConfigBuilder
import ru.gidravpn.hydra.data.subscription.ByeDpiLink
import ru.gidravpn.hydra.desktop.core.AppNet
import ru.gidravpn.hydra.desktop.core.Autostart
import ru.gidravpn.hydra.desktop.core.ClashApi
import ru.gidravpn.hydra.desktop.core.CoreRunner
import ru.gidravpn.hydra.desktop.core.CoreRuntime
import ru.gidravpn.hydra.desktop.core.Sidecar
import ru.gidravpn.hydra.desktop.core.SelfUpdate
import ru.gidravpn.hydra.desktop.core.hasValidEndpoint
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import ru.gidravpn.hydra.desktop.core.NeedsElevation
import ru.gidravpn.hydra.desktop.core.NetWatch
import ru.gidravpn.hydra.desktop.core.Ping
import ru.gidravpn.hydra.desktop.core.Rules
import ru.gidravpn.hydra.desktop.core.Subscriptions
import ru.gidravpn.hydra.desktop.core.SystemProxy
import ru.gidravpn.hydra.desktop.core.WindowsPptp
import ru.gidravpn.hydra.desktop.core.WinWs2Runner
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Settings
import ru.gidravpn.hydra.desktop.core.Updates
import ru.gidravpn.hydra.router.RouterManager
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/** Значение routing.dns для приватного DNS Hydra VPN (адрес с токеном в файл настроек не пишется). */
const val HYDRA_DNS = "hydra"

enum class Status { DISCONNECTED, CONNECTING, CONNECTED, STOPPING, ERROR }

/** Состояние мастера подбора обхода DPI: [baseline] — как открывается всё без обхода, [results] — лучшие на данный момент. */
data class DpiProbeUi(
    val running: Boolean = false, val done: Int = 0, val total: Int = 0,
    val baseline: DpiProbe.Result? = null, val results: List<DpiProbe.Result> = emptyList(),
    val finished: Boolean = false, val error: String? = null,
    /** Группы, заблокированные по IP: не открываются ни с одной стратегией и не отвечают даже по TCP. */
    val ipBlocked: Set<String> = emptySet(),
    /** Группы, чьи домены не разрешаются в IP-адреса. */
    val unresolved: Set<String> = emptySet(),
    /** Группы, где DNS отдаёт только «пустые» адреса — провайдер подменяет DNS. */
    val dnsHijack: Set<String> = emptySet(),
    /** 0.8.6: ни один адрес сайта из системного DNS не совпадает с ответом публичного DNS — провайдер может подменять DNS (`check_dns_spoof`). */
    val dnsMismatch: Set<String> = emptySet(),
    /** Группы, где закрытый по HTTPS сайт по обычному HTTP отвечает редиректом на чужой домен — DPI подменяет ответ. */
    val httpRedirect: Set<String> = emptySet(),
    /** 0.8.6 (blockcheck2): закрытый сайт открывается с чужим адресом — блокировка по IP, а не по имени (`check_dpi_ip_block`). */
    val ipSubstituted: Set<String> = emptySet(),
    /** 0.8.6: адреса отвечают, чистый домен до них доходит, а закрытый — нет даже с чужим адресом — блокировка по имени (SNI). */
    val sniBlock: Set<String> = emptySet(),
    /** 0.8.6: закрытый без обхода сайт открывается по принудительному TLS 1.2 / TLS 1.3. */
    val tls12Opens: Set<String> = emptySet(), val tls13Opens: Set<String> = emptySet(),
    /** 0.8.6: эталонный сайт не открывается без обхода — проверка подмены IP пропущена. */
    val cleanUnavailable: Boolean = false,
    /** 0.8.6: проверки, которых не умеет платформа. */
    val unavailable: Set<DpiProbe.Protocol> = emptySet(),
    /** Движок, на котором найдены [results]: его получают «Использовать» и «Сохранить профилем», даже если движок в настройках уже сменили. */
    val engine: DpiEngine = DpiEngine.BYEDPI,
    /** 0.8.6-b2: результаты найдены пакетным движком (подбор запускал его же, сайты проверялись напрямую); иначе — [engine]. */
    val packetEngine: ru.gidravpn.hydra.desktop.core.ZapretEngine? = null,
)

/** Фактические локальные слушатели текущего сеанса; сохранённый пресет сам по себе прокси не запускает. */
data class TelegramProxyState(
    val tgWsSocksPort: Int? = null,
    val tgWsMtPort: Int? = null,
    val dpiPort: Int? = null,
    val error: String? = null,
) {
    val endpointPort: Int? get() = tgWsMtPort ?: tgWsSocksPort ?: dpiPort
}

data class UiState(
    val data: HydraState = HydraState(),
    /** Настройки, реально использованные активным/заблокированным сеансом; edits в data ждут reconnect. */
    val operationalSettings: DesktopSettings? = null,
    val status: Status = Status.DISCONNECTED,
    /** Блокировка рекламы (0.8.7): правило реально есть в конфиге запущенного соединения (не только переключатель). */
    val adBlockActive: Boolean = false,
    val statusText: String = "Не подключено",
    val connectedId: Long? = null,
    /** Движок текущего/последнего подключения. */
    val engine: EngineToggles.Kind? = null,
    val upSpeed: Long = 0,
    val downSpeed: Long = 0,
    val upTotal: Long = 0,
    val downTotal: Long = 0,
    val delayMs: Int? = null,
    /** Настоящий пинг до сервера (TCP/ICMP), обновляемый пока CONNECTED; показывается на главной вместо туннельной задержки. */
    val serverPingMs: Int? = null,
    /** Растёт после обновления geo-баз: экран «Geo-базы» перечитывает хранилище. */
    val geoTick: Int = 0,
    val log: List<String> = emptyList(),
    /** 0.8.7: «Журнал наблюдений» ZOLA-OS — реальные события (синхронизация подписки, проверка обновлений), кольцо 40 строк. */
    val journal: List<String> = emptyList(),
    val telegramProxy: TelegramProxyState = TelegramProxyState(),
    val updatingSubs: Set<Long> = emptySet(),
    val pinging: Boolean = false,
    val message: String? = null,
    val needsElevation: Boolean = false,
    /** Kill switch сработал: системный прокси оставлен на мёртвый порт, трафик не утекает. */
    val blocked: Boolean = false,
    val update: Updates.Release? = null,
    /** Идёт загрузка обновления: 0..1; null — не идёт. */
    val updateProgress: Float? = null,
    /** Идёт вход или синхронизация с ботом «Радар». */
    val botBusy: Boolean = false,
    /** Пакетный движок (zapret2 / zapret, 0.8.6-b2): winws2 / winws работает и перехватывает пакеты. */
    val zapret2Running: Boolean = false,
    /** Движок запускается или останавливается — кнопка ждёт результата. */
    val zapret2Busy: Boolean = false,
    /** Почему движок не запустился или чем закончился; сбрасывается успешным запуском. */
    val zapret2Error: String? = null,
    /** Какой пакетный движок запущен (или запускался последним): подписи состояния и сообщений. */
    val packetEngine: ru.gidravpn.hydra.desktop.core.ZapretEngine = ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2,
) {
    val selected: ServerProfile? get() = data.servers.firstOrNull { it.id == data.settings.selectedServerId }
    val active get() = status == Status.CONNECTING || status == Status.CONNECTED
}

/** Расписание переподключения — то же, что ReconnectPolicy на Android: 2, 4, 8, 16, 30… с. */
object ReconnectPolicy {
    const val MAX_ATTEMPTS = 10
    fun backoffMs(n: Int): Long = minOf(2_000L shl minOf(n.coerceAtLeast(0), 10), 30_000L)
}

/** Запускает оба локальных входа TG WS. SOCKS5 обязателен для маршрута; MTProto добавляется независимо и не заменяет SOCKS5. */
internal fun startTgWsRuntime(
    proxy: ru.gidravpn.hydra.data.tgws.TgWsProxy,
    socksPort: Int,
    mtPort: Int,
    onLog: (String) -> Unit = {},
): TelegramProxyState {
    val socks = try {
        proxy.start(socksPort)
    } catch (e: Exception) {
        proxy.stop()
        val error = "TG WS: SOCKS5 не запущен (${e.message})"
        onLog(error)
        return TelegramProxyState(error = error)
    }
    var error: String? = null
    val mt = try {
        proxy.startMtProto(mtPort)
    } catch (e: Exception) {
        error = "TG WS: MTProto не запущен (${e.message}) — SOCKS5 продолжает работать"
        onLog(error)
        null
    }
    return TelegramProxyState(tgWsSocksPort = socks, tgWsMtPort = mt, error = error)
}

internal fun pptpLanShareError(settings: DesktopSettings): String? =
    if (settings.lanShare.enabled) "LAN-раздача для PPTP не поддерживается — отключите раздачу в сеть или выберите другой протокол" else null

/** Desktop передаёт в sing-box и process_name, и CIDR (в частности, настоящий пресет TG WS). */
internal fun desktopRoutePlan(
    cfg: RouteConfig,
    profile: ServerProfile,
    servers: List<ServerProfile>,
    nodeOutbound: (ServerProfile, String) -> JSONObject?,
): RoutePlan = RoutePlanFactory.build(
    cfg,
    profile,
    setOf(RouteKind.PROCESS, RouteKind.CIDR),
    { id -> servers.firstOrNull { it.id == id } },
    nodeOutbound,
)

/** Эфемерные порты одного запуска не должны совпасть ни с фиксированными слушателями, ни друг с другом. */
internal class DynamicPortAllocator(
    settings: DesktopSettings,
    private val candidate: () -> Int = {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    },
) {
    private val reserved = mutableSetOf(
        settings.proxyPort,
        settings.lanShare.port,
        settings.routing.routes.dpi.port,
        RouteTarget.TGWS_PORT,
        RouteTarget.TGWS_MT_PORT,
    )

    fun next(): Int {
        repeat(64) {
            val port = candidate()
            if (port in 1..65535 && reserved.add(port)) return port
        }
        error("Не удалось выделить свободный локальный порт — смените фиксированные порты в настройках")
    }
}

/** Общий fail-closed teardown: proxy восстанавливается только после полного успеха всех шагов. */
internal fun runDesktopTeardown(
    stop: () -> CoreRunner.StopResult,
    hasOwnedResources: () -> Boolean,
    disconnectPptp: () -> Unit = {},
    restoreProxy: () -> Unit = {},
): CoreRunner.StopResult {
    val stopResult = try { stop() } catch (e: Exception) {
        CoreRunner.StopResult(listOf("ядра: ${e.message ?: e}"))
    }
    val failures = stopResult.failures.toMutableList()
    runCatching { disconnectPptp() }.onFailure { failures += "PPTP: ${it.message ?: it}" }
    val owned = try { hasOwnedResources() } catch (e: Exception) {
        failures += "проверка owned-ресурсов: ${e.message ?: e}"
        true
    }
    if (owned) failures += "owned-процесс или локальный слушатель ещё жив"
    // Любая ошибка (включая RAS и закрытие listener) запрещает открывать прямой выход в обход VPN.
    if (failures.isEmpty() && !owned) {
        runCatching { restoreProxy() }.onFailure { failures += "системный прокси: ${it.message ?: it}" }
    }
    // staleOnly: не удалась исключительно проверка остатков прошлого запуска, ресурсы этого экземпляра закрыты.
    return CoreRunner.StopResult(failures, staleOnly = stopResult.staleOnly && failures.size == 1)
}

internal inline fun <T> runForCurrentSession(current: Int, expected: Int, block: () -> T): T? =
    if (current == expected) block() else null

internal fun runShutdownBounded(timeoutMs: Long, action: () -> Boolean, onTimeout: () -> Unit): Boolean {
    val succeeded = AtomicBoolean(false)
    val worker = Thread({
        try { succeeded.set(action()) } catch (_: Exception) { /* shutdown уже показал ошибку либо вернёт false */ }
    }, "hydra-shutdown").apply { isDaemon = true; start() }
    worker.join(timeoutMs)
    if (worker.isAlive) {
        onTimeout()
        return false
    }
    return succeeded.get()
}

internal fun runApplicationQuit(shutdown: () -> Boolean, exit: () -> Unit): Boolean {
    if (!shutdown()) return false
    exit()
    return true
}

internal fun verificationEngineName(kind: EngineToggles.Kind): String = when (kind) {
    EngineToggles.Kind.SINGBOX -> "sing-box"
    EngineToggles.Kind.XRAY -> "Xray"
    EngineToggles.Kind.AWG -> "AmneziaWG"
    EngineToggles.Kind.PPP -> "PPP"
    EngineToggles.Kind.OLCRTC -> "olcRTC"
    EngineToggles.Kind.OPENFLUX -> "OpenFlux"
    EngineToggles.Kind.WDTT -> "WDTT"
    EngineToggles.Kind.SLIPSTREAM -> "Slipstream"
    EngineToggles.Kind.TRUSTTUNNEL -> "TrustTunnel"
    EngineToggles.Kind.BYEDPI -> "ByeDPI"
}

/** Endpoint активного proxy, а не отредактированный порт следующего подключения. */
internal fun operationalProxyEndpoint(ui: UiState): String? = ui.operationalSettings
    ?.takeIf { (ui.active || ui.blocked) && it.mode == ConnectionMode.PROXY }
    ?.let { "127.0.0.1:${it.proxyPort}" }

/** LAN credentials активного listener; pending edits не подменяют работающие логин/порт/пароль. */
internal fun operationalLanShare(ui: UiState): HotspotSettings? = ui.operationalSettings
    ?.takeIf { (ui.active || ui.blocked) && it.lanShare.enabled }
    ?.lanShare

internal fun displayProxyEndpoint(ui: UiState): String =
    operationalProxyEndpoint(ui) ?: "127.0.0.1:${ui.data.settings.proxyPort}"

/**
 * Почему zapret2 нельзя запустить сейчас (0.8.6). TUN и PPTP забирают маршрут по умолчанию: WinDivert не держит
 * интерфейс для внедряемых пакетов, и подправленное winws2 ушло бы в туннель. Режим «Системный прокси» не мешает.
 */
internal fun zapret2StartRefusal(available: Boolean, admin: Boolean, tunActive: Boolean, pptpActive: Boolean, name: String = "zapret2"): String? = when {
    !available -> "$name не входит в эту сборку Hydra: нужны Windows 10 или новее (x64, x86)"
    !admin -> "Для $name Hydra должна быть запущена от имени администратора"
    tunActive -> "$name не запускается, пока Hydra подключена в режиме TUN: подменённые пакеты уйдут в туннель. " +
        "Отключите Hydra или выберите режим «Системный прокси»"
    pptpActive -> "$name не запускается при активном PPTP: подменённые пакеты уйдут в туннель. Отключите PPTP"
    else -> null
}

/** После начала сеанса pending LAN-настройки не должны изображать работающий слушатель. */
internal fun displayLanShare(ui: UiState): HotspotSettings? = operationalLanShare(ui)
    ?: ui.data.settings.lanShare.takeIf { !ui.active && !ui.blocked && it.enabled }

/** Stale watcher перепроверяет сеанс только после входа в тот же барьер, что connect/disconnect. */
internal suspend fun recoverLostPptp(
    lock: Mutex,
    current: () -> Boolean,
    connected: () -> Boolean,
    disconnect: () -> Unit,
    onLost: (Throwable?) -> Unit,
): Boolean = lock.withLock {
    if (!current() || connected()) return@withLock false
    onLost(runCatching { disconnect() }.exceptionOrNull())
    true
}

internal interface PptpRuntime {
    val active: Boolean
    fun connect(p: ServerProfile): Result<Unit>
    fun disconnect()
    fun isConnected(): Boolean
    /** Очистка после прежнего запуска; по умолчанию — то же, что [disconnect]. */
    fun cleanupAfterPreviousRun() = disconnect()
}

private object SystemPptpRuntime : PptpRuntime {
    override val active: Boolean get() = WindowsPptp.active
    override fun connect(p: ServerProfile): Result<Unit> = WindowsPptp.connect(p)
    override fun disconnect() = WindowsPptp.disconnect()
    override fun isConnected(): Boolean = WindowsPptp.isConnected()
    override fun cleanupAfterPreviousRun() = WindowsPptp.cleanupAfterPreviousRun()
}

internal fun validateFixedListenerPorts(listeners: List<Pair<String, Int>>) {
    for (i in listeners.indices) for (j in i + 1 until listeners.size) {
        val (a, ap) = listeners[i]
        val (b, bp) = listeners[j]
        require(ap != bp) { "Порт $ap занят одновременно: $a и $b — выберите разные порты" }
    }
}

/**
 * Чистый preflight известных listener-портов: RoutePlanFactory только строит план, node-outbound здесь — заглушка,
 * поэтому ни sidecar, ни TG WS, ни RAS, ни sing-box ещё не запускаются.
 */
internal fun validateLanListenerPorts(settings: DesktopSettings, profile: ServerProfile, servers: List<ServerProfile>) {
    // Только планирование: sidecar/TG WS/RAS/sing-box ещё не запущены.
    val plan = desktopRoutePlan(settings.routing.routes, profile, servers) { _, tag ->
        JSONObject().put("type", "direct").put("tag", tag)
    }
    val listeners = mutableListOf<Pair<String, Int>>()
    if (settings.mode == ConnectionMode.PROXY) listeners += "локальный прокси" to settings.proxyPort
    if (settings.lanShare.enabled) listeners += "раздача в локальную сеть" to settings.lanShare.port
    if (plan.needsDpi) listeners += "ByeDPI" to plan.dpi.port
    if (plan.needsTgWs) {
        listeners += "TG WS SOCKS5" to RouteTarget.TGWS_PORT
        listeners += "TG WS MTProto" to RouteTarget.TGWS_MT_PORT
    }
    validateFixedListenerPorts(listeners)
}

class AppController internal constructor(
    private val scope: CoroutineScope,
    private val store: Store = Store(),
    /** false — без фоновых задач (сети) при создании: для тестов рендера. */
    private val background: Boolean = true,
    /** Минимальные seams для lifecycle-тестов; production получает настоящий CoreRunner и system cleanup. */
    coreFactory: (onLog: (String) -> Unit, onExit: (Int, Int, String) -> Unit) -> CoreRuntime = { log, exit -> CoreRunner(log, exit) },
    private val startupCleanupAction: (() -> Unit)? = null,
    private val restoreSystemProxyAction: (() -> Unit)? = null,
    /** Системный прокси Hydra сейчас стоит в системе. Production смотрит резервную копию в каталоге данных. */
    private val systemProxyEngaged: () -> Boolean = { SystemProxy.engaged },
    private val pptpRuntime: PptpRuntime = SystemPptpRuntime,
    private val trustTunnelAvailability: () -> Boolean = { Platform.bundledTrustTunnel() != null },
    private val trustTunnelFactory: (ServerProfile, Int) -> Sidecar = { profile, port -> TrustTunnelDesktop.sidecar(profile, port) },
) {

    private val _ui = MutableStateFlow(UiState(data = store.load()))
    val ui: StateFlow<UiState> = _ui

    /** Роутеры HydraVPN for Router, которыми управляет приложение (экран «Роутеры»). */
    val routers = RouterManager(
        scope,
        routers = { _ui.value.data.routers },
        saveRouters = { list -> mutate { it.copy(routers = list) } },
        toast = ::toast,
    )

    /**
     * Свои серверы (0.8.0, сервер-сначала с 0.8.0-rc4): доступ к серверу, установка служб и управление по SSH.
     * Пакет с бинарями берётся из релиза Hydra той же версии; данные входа — в зашифрованном хранилище рядом с hydra.json.
     */
    val myServers = ru.gidravpn.hydra.desktop.core.createMyServersManager(
        scope,
        servers = { _ui.value.data.myServers },
        save = { list -> mutate { it.copy(myServers = list) } },
        importConf = { name, conf -> import(conf, name) },
    )
    val myServersAvailable: Boolean get() = Platform.pro

    /** Номер сеанса ядра: колбэки и корутины старого сеанса ничего не меняют. */
    @Volatile private var session = 0
    /** Пользователь сам отключился — выход ядра не ошибка и не повод переподключаться. */
    @Volatile private var userStopped = true
    /** Сеанс, чей выход ядра уже обработан (ядер два — выход второго не считаем заново). */
    @Volatile private var exitHandled = -1
    @Volatile private var reconnectAttempt = 0
    /** Последний teardown не доказан: connect заблокирован, disconnect доступен для повтора. */
    @Volatile private var teardownFailed = false

    /** Подключение и отключение строго по очереди — без осиротевших ядер и «чужих» статусов. */
    private val connLock = Mutex()
    /** Запуск и остановка winws2 — по очереди; остановка перед сеансом TUN/PPTP ждёт незавершённый запуск. */
    private val zapret2Lock = Mutex()
    @Volatile private var winWs2: WinWs2Runner? = null
    /** Начальный cleanup — один наблюдаемый Job; connect ждёт его до входа в connLock. */
    @Volatile private var startupCleanup: Deferred<Unit>? = null
    private val saveLock = Any()

    /** Ядро Xray есть в пакете (проверяется один раз: UI спрашивает на каждой перерисовке). */
    val xrayAvailable: Boolean by lazy { Platform.bundledXray() != null }
    /** Клиенты olcRTC и OpenFlux есть в пакете (0.7.4). */
    val olcRtcAvailable: Boolean by lazy { Platform.bundledOlcRtc() != null }
    val openFluxAvailable: Boolean by lazy { Platform.bundledOpenFlux() != null }

    /** Клиент WDTT есть в паке (0.8.6). */
    val wdttAvailable: Boolean by lazy { Platform.bundledWdtt() != null }
    /** Клиент Slipstream есть в паке (0.8.6): сборки для Linux (готовый бинарь апстрима) и Windows (сборка Hydra, 0.8.7). */
    val slipstreamAvailable: Boolean by lazy { Platform.bundledSlipstream() != null }
    val trustTunnelAvailable: Boolean by lazy { trustTunnelAvailability() }

    private val runner = coreFactory(
        { line -> appendLog(line) },
        { sid, code, core -> onCoreExit(sid, code, core) },
    )

    init {
        if (background || startupCleanupAction != null) {
            startupCleanup = scope.async(Dispatchers.IO) {
                connLock.withLock {
                    try {
                        if (startupCleanupAction != null) startupCleanupAction.invoke()
                        else {
                            val cleaned = CoreRunner.runCleanupSteps(listOf(
                                "системный прокси" to ::restoreSystemProxy,
                                "stale PID" to CoreRunner::killStale,
                                "PPTP после прежнего запуска" to { if (WindowsPptp.available) pptpRuntime.cleanupAfterPreviousRun() },
                            ))
                            check(cleaned.isComplete) { cleaned.errorMessage ?: "неизвестная ошибка cleanup" }
                        }
                    } catch (e: Exception) {
                        failTeardown(
                            "очистка прежнего запуска: ${e.message ?: e}",
                            title = "Не получилось убрать остаток прошлого запуска",
                            advice = staleCleanupAdvice(),
                        )
                    }
                }
            }
        }
        // Остаток winws2 прошлого запуска мешает только новому запуску zapret2 (взаимоисключающий mutex) — выход и
        // подключение он не блокирует, поэтому убирается отдельно и без ошибки.
        if (background) scope.launch(Dispatchers.IO) { killStaleWinWs2() }
        if (background) {
            scope.launch(Dispatchers.IO) {
                // Подписки — сейчас и затем раз в полчаса проверяем, не пора ли.
                while (isActive) {
                    autoUpdateSubscriptions()
                    autoSyncBot()
                    updateGeo(manual = false)
                    delay(30 * 60_000L)
                }
            }
            if (_ui.value.data.settings.checkUpdates) checkForUpdates(manual = false)
        }
    }

    /** Вызывается из main после построения окна: автоподключение при запуске (как на Android). */
    fun onStartup(reconnect: Boolean = false) {
        SelfUpdate.markStarted()
        // reconnect — запуск после «Перезапустить от администратора» (0.7.16): соединение, которое было, поднимается снова.
        if ((reconnect || _ui.value.data.settings.autoConnect) && _ui.value.selected != null) connect()
    }

    // ------------------------------------------------------------------ данные
    private fun mutate(block: (HydraState) -> HydraState) {
        _ui.update { it.copy(data = block(it.data)) }
        persist()
    }

    /** Сохраняет последнее состояние: чтение под той же блокировкой, что и запись. */
    private fun persist() {
        runCatching { synchronized(saveLock) { store.save(_ui.value.data) } }
            .onFailure { toast("Не удалось сохранить настройки: ${it.message}") }
    }

    fun toast(msg: String?) = _ui.update { it.copy(message = msg) }

    /** Для скриншотов и тестов отрисовки: подменяет состояние интерфейса (в самом приложении не используется). */
    internal fun previewState(f: (UiState) -> UiState) {
        _ui.update(f)
        if (_ui.value.active) userStopped = false
    }

    fun updateSettings(block: (DesktopSettings) -> DesktopSettings) =
        mutate { it.copy(settings = block(it.settings)) }

    fun updateRouting(block: (RoutingSettings) -> RoutingSettings) =
        updateSettings { it.copy(routing = block(it.routing)) }

    fun select(id: Long) {
        val profile = _ui.value.data.servers.firstOrNull { it.id == id }
        if (profile?.protocol == Protocol.TRUSTTUNNEL && !trustTunnelAvailable) {
            return toast("TrustTunnel не входит в эту сборку Hydra — выберите другой сервер")
        }
        updateSettings { it.copy(selectedServerId = id) }
    }

    private fun nextId(ids: List<Long>) = (ids.maxOrNull() ?: 0L) + 1

    /**
     * Импорт текста из буфера/поля: ссылка(и) на серверы, base64-список, .conf
     * WireGuard целиком, или http(s)-адрес подписки.
     */
    /** [name] — имя, заданное пользователем (ручной ввод, «Мои серверы»): для одного сервера главнее имени из ссылки/.conf. */
    fun import(text: String, name: String? = null) {
        // Единая нормализация (LinkText) — как в ImportDetector на Android и в HydraKit на iOS: буфер,
        // поле ввода, аргумент hydra:// из ОС и файл LinkHandoff проходят через одни правила.
        val t = LinkText.normalize(text)
        if (t.isEmpty()) return toast("Буфер обмена пуст")
        if (t.length > Subscriptions.MAX_BYTES) return toast("Слишком большой текст для импорта")
        // hydra://… — единый вход (HydraLink): crypt1 — зашифрованная подписка (0.8.4-rc1), node1 — сервер
        // (0.8.6). Повреждённая — отдельное сообщение, а не «нет ссылок».
        var hydraServer: ServerProfile? = null
        if (LinkText.isHydra(t, Platform.urlScheme)) {
            when (val d = HydraLink.decode(t)) {
                is HydraLink.Subscription -> return addSubscription(d.url, name?.takeIf { it.isNotBlank() } ?: d.name.orEmpty())
                is HydraLink.Server -> hydraServer = d.profile
                null -> return toast("Ссылка ${Platform.urlScheme}:// повреждена или создана другой версией ${Platform.appName} — скопируйте её заново целиком.")
            }
        }
        // Lite принимает и общие ссылки hydra:// (например, из чата/QR), но регистрирует в ОС только hydralite://.
        if (Platform.lite && LinkText.isHydra(t)) {
            when (val d = HydraLink.decode(t)) {
                is HydraLink.Subscription -> return addSubscription(d.url, name?.takeIf { it.isNotBlank() } ?: d.name.orEmpty())
                is HydraLink.Server -> hydraServer = d.profile
                null -> return toast("Ссылка hydra:// повреждена или создана другой версией ${Platform.appName} — скопируйте её заново целиком.")
            }
        }
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
            return addSubscription(t.lineSequence().first().trim(), name.orEmpty())
        }
        // olcbox://add?url=<ссылка подписки> — «поделиться» из клиента olcBox: это обычная подписка.
        if (t.startsWith("olcbox://", true)) {
            val u = Regex("[?&]url=([^&#]+)").find(t)?.groupValues?.get(1)?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (u != null && (u.startsWith("https://", true) || u.startsWith("http://", true))) return addSubscription(u, "olcBox")
        }
        val parsed = listOfNotNull(hydraServer).ifEmpty {
            if ("[Interface]" in t) listOfNotNull(runCatching { LinkParser.parseLine(t) }.getOrNull())
            else LinkParser.parseSubscription(t)
        }
        val valid = parsed.filter { it.hasValidEndpoint }
        if (valid.isEmpty()) {
            t.lineSequence().map { it.trim() }.firstNotNullOfOrNull { l ->
                if (l.startsWith("openflux://", true)) OpenFluxLink.errorCode(l) else null
            }?.let { return toast(openFluxErrorText(it)) }
            return toast("Не найдено ни одной поддерживаемой ссылки")
        }
        mutate { s ->
            var id = nextId(s.servers.map { it.id })
            val first = id
            val named = if (valid.size == 1 && !name.isNullOrBlank()) valid.map { it.copy(name = name) } else valid
            val added = named.map { it.copy(id = id++, subscriptionId = null) }
            s.copy(servers = s.servers + added,
                settings = if (s.settings.selectedServerId == null) s.settings.copy(selectedServerId = first) else s.settings)
        }
        val unsupported = valid.count { !DesktopConfig.isSupported(it, trustTunnelAvailable) }
        toast("Добавлено серверов: ${valid.size}" + if (unsupported > 0) " (на ПК недоступно: $unsupported)" else "")
    }

    private fun openFluxErrorText(code: String) = when (code) {
        "damaged", "case_changed", "bad_payload", "too_large", "not_link" ->
            "Ссылка OpenFlux повреждена или обрезана (возможно, изменился регистр букв) — скопируйте её заново целиком."
        "unsupported_version" -> "Эта ссылка OpenFlux создана более новой версией — обновите Hydra."
        "short_secret", "session_secret" -> "Ключ в ссылке OpenFlux короче 16 символов."
        "stream_unsupported" -> "Режим OpenFlux «без сервера» (узел на PHP-хостинге) пока не поддерживается — он запланирован на 0.8.0."
        else -> "Эту ссылку OpenFlux нельзя использовать ($code)."
    }

    fun deleteServer(id: Long) {
        if (_ui.value.active && _ui.value.connectedId == id) return toast("Сначала отключитесь от этого сервера")
        mutate { s ->
            s.copy(servers = s.servers.filterNot { it.id == id },
                settings = if (s.settings.selectedServerId == id) s.settings.copy(selectedServerId = null) else s.settings)
        }
    }

    /** Профиль домена сервера (0.8.6-b): ручной выбор; null — снова выводить автоматически. */
    fun setDomainProfile(id: Long, profile: DomainProfile?) = mutate { s ->
        s.copy(servers = s.servers.map { if (it.id == id) DomainProfiles.with(it, profile) else it })
    }

    /** Ссылка на сервер (vless://… и т.п.) для «Поделиться»; null — у протокола нет формата ссылки. */
    fun shareLink(id: Long): String? =
        _ui.value.data.servers.firstOrNull { it.id == id }?.let { runCatching { LinkBuilder.toLink(it) }.getOrNull() }

    fun addSubscription(url: String, name: String) {
        val u = url.trim()
        if (!(u.startsWith("http://", true) || u.startsWith("https://", true))) return toast("Адрес подписки должен начинаться с https://")
        if (runCatching { java.net.URI(u).host }.getOrNull().isNullOrBlank()) return toast("Некорректный адрес подписки")
        if (_ui.value.data.subscriptions.any { it.url == u }) return toast("Эта подписка уже добавлена")
        var id = 0L
        mutate { s ->
            id = nextId(s.subscriptions.map { it.id })
            s.copy(subscriptions = s.subscriptions + Subscription(id = id, name = name.trim().ifBlank { hostOf(u) }.take(80), url = u))
        }
        refreshSubscription(id)
    }

    fun deleteSubscription(id: Long) {
        val st = _ui.value
        if (st.active && st.data.servers.any { it.id == st.connectedId && it.subscriptionId == id }) {
            return toast("Сначала отключитесь — текущий сервер из этой подписки")
        }
        mutate { s ->
            val removed = s.servers.filter { it.subscriptionId == id }.map { it.id }.toSet()
            s.copy(subscriptions = s.subscriptions.filterNot { it.id == id },
                servers = s.servers.filterNot { it.id in removed },
                settings = if (s.settings.selectedServerId in removed) s.settings.copy(selectedServerId = null) else s.settings)
        }
    }

    fun setSubscriptionAutoUpdate(id: Long, hours: Int) = mutate { s ->
        s.copy(subscriptions = s.subscriptions.map { if (it.id == id) it.copy(autoUpdateHours = hours.coerceIn(0, 168)) else it })
    }

    fun refreshSubscription(id: Long) {
        scope.launch(Dispatchers.IO) { refreshNow(id) }
    }

    /** Блокирующее обновление одной подписки (вызывать из IO); true — серверы получены. */
    private fun refreshNow(id: Long, quiet: Boolean = false): Boolean {
        val sub = _ui.value.data.subscriptions.firstOrNull { it.id == id } ?: return false
        var started = false
        _ui.update { if (id in it.updatingSubs) it else { started = true; it.copy(updatingSubs = it.updatingSubs + id) } }
        if (!started) return false
        try {
            // 0.8.3-b2: панель применяет нового клиента/инбаунд с задержкой (ядра x-ui/s-ui/Remnawave перечитывают
            // конфиг не мгновенно), поэтому первый запрос подписки сразу после добавления часто пустой или с ошибкой.
            // Перечитываем с нарастающей паузой, а не один раз — иначе «подключение заработает позже» зависело бы от
            // 30-минутного фонового цикла.
            var lastError: Throwable? = null
            for (attempt in 0 until 3) {
                val result = runCatching { Subscriptions.fetch(sub.url, id) }
                if (result.isSuccess) {
                    val f = result.getOrThrow()
                    mutate { s -> if (s.subscriptions.none { it.id == id }) s else applySubscription(s, id, f) }
                    // 0.8.7: реальный итог синхронизации — имя подписки и фактическое число её узлов в реестре.
                    journal(ru.gidravpn.hydra.data.model.ObservationLog.subscriptionSynced(
                        sub.displayName, _ui.value.data.servers.count { it.subscriptionId == id },
                    ))
                    return true
                }
                lastError = result.exceptionOrNull()
                if (attempt < 2) Thread.sleep(2500L * (attempt + 1))
            }
            lastError?.let { e ->
                mutate { s -> s.copy(subscriptions = s.subscriptions.map { if (it.id == id) it.copy(lastError = e.message ?: e.toString()) else it }) }
                if (!quiet) toast("Подписка «${sub.displayName}»: ${e.message}")
            }
            return false
        } finally {
            _ui.update { it.copy(updatingSubs = it.updatingSubs - id) }
        }
    }

    // ------------------------------------------------------------------ аккаунт бота «Радар» (0.7.0)

    private val bot = BotClient()
    @Volatile private var lastBotSync = 0L

    private fun botError(e: BotException): String = when (e.code) {
        0 -> "Нет связи с сервером бота."
        401 -> "Код неверен или устарел, либо это устройство отключили в боте. Возьмите новый код."
        -1 -> e.message ?: "Это не сервер бота «Радар»."
        404 -> "На этом сервере API для приложений выключен."
        429 -> "Слишком много попыток. Подождите несколько минут."
        else -> e.message ?: "HTTP ${e.code}"
    }

    /** Код из бота («VPN» → «Подключить приложение») → токен устройства → первая синхронизация. */
    fun linkBot(serverInput: String, code: String) {
        if (_ui.value.botBusy) return
        val server = BotJson.normalizeServer(serverInput)
            ?: return toast("Укажите адрес сервера бота, например radar.example.org. Обычный http — только в своей сети.")
        _ui.update { it.copy(botBusy = true) }
        scope.launch(Dispatchers.IO) {
            try {
                val token = bot.link(server, code, Platform.deviceName())
                val profile = runCatching { bot.profile(server, token) }.getOrNull()
                mutate { it.copy(bot = BotLink(server, token, profile?.username.orEmpty(), profile?.panels)) }
                toast(syncBotNow())
            } catch (e: BotException) {
                toast(botError(e))
            } finally {
                _ui.update { it.copy(botBusy = false) }
            }
        }
    }

    fun syncBot() {
        if (_ui.value.botBusy || _ui.value.data.bot == null) return
        _ui.update { it.copy(botBusy = true) }
        scope.launch(Dispatchers.IO) {
            try { toast(syncBotNow()) } finally { _ui.update { it.copy(botBusy = false) } }
        }
    }

    /** Отключить устройство в боте и забыть токен. Уже заведённые подписки остаются. */
    fun unlinkBot() {
        val link = _ui.value.data.bot ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { bot.logout(link.server, link.token) }
            mutate { it.copy(bot = null, settings = it.settings.copy(routing = it.settings.routing.let { r ->
                if (r.dns == HYDRA_DNS) r.copy(dns = "1.1.1.1") else r })) }
            toast("Отключено. Уже добавленные подписки остались в списке.")
        }
    }

    /** Срок и трафик из ответа бота — запасной источник: заголовки панели при обновлении подписки главнее. */
    private fun applyBotQuota(subId: Long, item: ru.gidravpn.hydra.bot.BotSubscription) = mutate { s ->
        s.copy(subscriptions = s.subscriptions.map {
            if (it.id != subId || it.expireAt != 0L || it.totalBytes != 0L) it
            else it.copy(expireAt = item.expire, totalBytes = item.trafficLimit, downloadBytes = item.trafficUsed, uploadBytes = 0)
        })
    }

    /** Синхронизация: заводит/обновляет подписки бота. Возвращает текст для пользователя. */
    private fun syncBotNow(): String {
        val link = _ui.value.data.bot ?: return ""
        val items = try {
            bot.subscriptions(link.server, link.token)
        } catch (e: BotException) {
            // Токен отозван (устройство отключили в боте) — держать его дальше незачем.
            if (e.code == 401) mutate { it.copy(bot = null) }
            return botError(e)
        }
        runCatching { bot.profile(link.server, link.token) }.getOrNull()?.let { p ->
            mutate { s -> s.copy(bot = s.bot?.copy(username = p.username.ifBlank { s.bot.username }, panels = p.panels)) }
        }
        var subs = 0; var failed = 0
        for (step in BotSyncPlanner.plan(_ui.value.data.subscriptions, items)) {
            when (step) {
                is BotSyncPlanner.Step.Disable -> mutate { s ->
                    s.copy(subscriptions = s.subscriptions.map {
                        if (it.id == step.sub.id) it.copy(autoUpdateHours = 0, lastError = BotSyncPlanner.DISABLED_MARK) else it
                    })
                }
                is BotSyncPlanner.Step.Add -> {
                    var id = 0L
                    mutate { s ->
                        id = nextId(s.subscriptions.map { it.id })
                        s.copy(subscriptions = s.subscriptions + Subscription(id = id, name = step.item.title.take(80), url = step.item.url, botPanel = step.item.panel))
                    }
                    if (refreshNow(id, quiet = true)) { subs++; applyBotQuota(id, step.item) } else failed++
                }
                is BotSyncPlanner.Step.Update -> {
                    mutate { s ->
                        s.copy(subscriptions = s.subscriptions.map {
                            if (it.id != step.sub.id) it else it.copy(
                                url = step.item.url, botPanel = step.item.panel,
                                autoUpdateHours = if (it.autoUpdateHours == 0 && it.lastError == BotSyncPlanner.DISABLED_MARK) 12 else it.autoUpdateHours,
                            )
                        })
                    }
                    if (refreshNow(step.sub.id, quiet = true)) { subs++; applyBotQuota(step.sub.id, step.item) } else failed++
                }
            }
        }
        lastBotSync = System.currentTimeMillis()
        return when {
            items.none { it.importable } -> "В боте пока нет рабочих подписок для вас. Доступ выдаёт администратор."
            failed > 0 -> "Подписок: $subs. Не загрузилось: $failed."
            else -> "Подписок добавлено или обновлено: $subs."
        }
    }

    /** Раз в 6 часов, как BotSyncWorker на Android. */
    private fun autoSyncBot() {
        if (_ui.value.data.bot == null || _ui.value.botBusy) return
        if (System.currentTimeMillis() - lastBotSync < 6 * 3_600_000L) return
        syncBotNow()
    }

    /** Приватный DNS Hydra VPN доступен только вошедшему через бота и только если сборка знает адрес. */
    val hydraDnsAvailable: Boolean get() = _ui.value.data.bot != null && HydraSecrets.PRIVATE_DNS.isNotBlank()

    fun refreshAll() = _ui.value.data.subscriptions.forEach { refreshSubscription(it.id) }

    /** Устойчивый ключ сервера: протокол + адрес + порт + учётные данные (имя панели часто меняет — не участвует). */
    private fun stableKey(p: ServerProfile) =
        listOf(p.protocolId, p.address.lowercase(), p.port, p.uuidOrPassword).joinToString("|")

    private fun applySubscription(s: HydraState, id: Long, f: Subscriptions.Fetched): HydraState {
        val old = s.servers.filter { it.subscriptionId == id }
        val connected = _ui.value.connectedId
        var next = nextId(s.servers.map { it.id })
        // Сохраняем id совпадающих серверов — выбор, пинг и текущее подключение переживают обновление.
        val used = mutableSetOf<Long>()
        val fresh = f.servers.filter { it.hasValidEndpoint }.map { n ->
            // 0.8.3-b2: совпадение по устойчивому ключу, а не по адресу+порту+имени — панель часто меняет имя
            // (флаг, остаток трафика), и прежнее сравнение ломало выбор/подключение после обновления подписки.
            val nKey = stableKey(n)
            val same = old.firstOrNull { it.id !in used && stableKey(it) == nKey }
            same?.let { used += it.id }
            n.copy(id = same?.id ?: next++, subscriptionId = id, pingMs = same?.pingMs ?: -1).let { fresh ->
                // Ручной выбор профиля домена (0.8.6-b) живёт в профиле: обновление подписки его не стирает,
                // если сама ссылка профиля не принесла.
                val kept = same?.let { DomainProfiles.stored(it) }?.takeIf { DomainProfiles.stored(fresh) == null }
                    ?.let { DomainProfiles.with(fresh, it) } ?: fresh
                // «Пустить через …» (0.7.13) хранится в профиле — обновление подписки его не стирает.
                same?.let { viaOf(it) }?.let { v -> withVia(kept, v) } ?: kept
            }
        }
        // Сервер, к которому сейчас подключены, не удаляем из-под туннеля.
        val keepConnected = old.filter { it.id == connected && it.id !in used }
        val selected = s.settings.selectedServerId
        val selectionAlive = selected == null || old.none { it.id == selected } || fresh.any { it.id == selected } || keepConnected.any { it.id == selected }
        return s.copy(
            servers = s.servers.filterNot { it.subscriptionId == id } + fresh + keepConnected,
            subscriptions = s.subscriptions.map {
                if (it.id != id) it else it.copy(
                    lastUpdated = System.currentTimeMillis(), lastError = "",
                    serverTitle = f.info.title, uploadBytes = f.info.upload, downloadBytes = f.info.download,
                    totalBytes = f.info.total, expireAt = f.info.expire, supportUrl = f.info.supportUrl,
                    autoUpdateHours = if (it.autoUpdateHours == 0) 0 else f.info.updateHours?.coerceIn(1, 168) ?: it.autoUpdateHours,
                )
            },
            settings = if (selectionAlive) s.settings else s.settings.copy(selectedServerId = fresh.firstOrNull()?.id),
        )
    }

    private fun autoUpdateSubscriptions() {
        val now = System.currentTimeMillis()
        _ui.value.data.subscriptions
            .filter { it.autoUpdateHours > 0 && now - it.lastUpdated > it.autoUpdateHours * 3_600_000L }
            .forEach { refreshSubscription(it.id) }
    }

    fun pingAll() {
        var started = false
        _ui.update { if (it.pinging) it else { started = true; it.copy(pinging = true) } }
        if (!started) return
        scope.launch(Dispatchers.IO) {
            try {
                val servers = _ui.value.data.servers
                @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                val pool = Dispatchers.IO.limitedParallelism(16)
                val results: Map<Long, Int> = coroutineScope {
                    servers.map { p -> async(pool) { p.id to Ping.route(p) { id -> servers.firstOrNull { it.id == id } } } }.awaitAll().toMap()
                }
                mutate { s -> s.copy(servers = s.servers.map { p -> results[p.id]?.let { p.copy(pingMs = it) } ?: p }) }
            } finally {
                _ui.update { it.copy(pinging = false) }
            }
        }
    }

    // ------------------------------------------------------------------ маршрутизация
    fun setAppMode(mode: SplitTunnelMode) = updateRouting { it.copy(appMode = mode) }

    fun addApps(entries: List<String>) {
        val cur = _ui.value.data.settings.routing.apps
        val merged = Rules.apps(cur + entries)
        if (merged.size == cur.size) return toast("Уже в списке или некорректное имя")
        updateRouting { it.copy(apps = merged) }
    }

    fun removeApp(app: String) = updateRouting { it.copy(apps = it.apps - app) }

    fun setNetMode(mode: SplitTunnelMode) = updateRouting { it.copy(netMode = mode) }

    /** [type] null — определить по виду строки (адрес/подсеть или домен). */
    fun addNetRule(type: NetRuleType?, value: String): Boolean {
        val rule = (if (type == null) Rules.guess(value) else Rules.netRule(type, value))
            ?: return false.also { toast("«${value.trim()}» не подходит для правила этого типа") }
        val cur = _ui.value.data.settings.routing.netRules
        if (rule in cur) return false.also { toast("Такое правило уже есть") }
        if (cur.size >= Rules.MAX_RULES) return false.also { toast("Не больше ${Rules.MAX_RULES} правил") }
        updateRouting { it.copy(netRules = it.netRules + rule) }
        return true
    }

    fun removeNetRule(rule: NetworkRule) = updateRouting { it.copy(netRules = it.netRules - rule) }

    fun setDns(value: String): Boolean {
        val v = value.trim()
        val ok = v.equals("system", true) || (v == HYDRA_DNS && hydraDnsAvailable) || ru.gidravpn.hydra.data.model.DnsEndpoint.parse(v) != null
        if (ok) updateRouting { it.copy(dns = v) }
        return ok
    }

    /** Блокировка рекламы (0.8.7): при активном соединении — переподключение тем же путём, что и правки split tunneling. */
    fun setDnsAdblock(enabled: Boolean) {
        updateRouting { it.copy(dnsAdblock = enabled) }
        if (_ui.value.active) reconnectSoon("Блокировка рекламы: переподключение")
    }

    fun toggleGeoCountry(code: String) = updateRouting { r ->
        val c = code.lowercase()
        r.copy(geoCountries = if (c in r.geoCountries) r.geoCountries - c else Rules.countries(r.geoCountries + c))
    }

    fun saveProfile(name: String) {
        val n = name.trim().take(40)
        if (n.isEmpty()) return
        mutate { s -> s.copy(profiles = s.profiles.filterNot { it.name.equals(n, true) } + RoutingProfile(n, s.settings.routing)) }
        toast("Профиль «$n» сохранён")
    }

    fun applyProfile(name: String) {
        val p = _ui.value.data.profiles.firstOrNull { it.name == name } ?: return
        updateRouting { p.routing }
        toast("Профиль «${p.name}» применён" + if (_ui.value.active) " — переподключитесь, чтобы он заработал" else "")
    }

    fun deleteProfile(name: String) = mutate { s -> s.copy(profiles = s.profiles.filterNot { it.name == name }) }

    // ------------------------------------------------------------------ движки и безопасность
    fun setEngine(kind: EngineToggles.Kind, enabled: Boolean) = updateSettings {
        when (kind) {
            EngineToggles.Kind.SINGBOX -> it.copy(singBoxEnabled = enabled)
            EngineToggles.Kind.XRAY -> it.copy(xrayEnabled = enabled)
            EngineToggles.Kind.OLCRTC -> it.copy(olcRtcEnabled = enabled)
            EngineToggles.Kind.OPENFLUX -> it.copy(openFluxEnabled = enabled)
            EngineToggles.Kind.WDTT -> it.copy(wdttEnabled = enabled)
            EngineToggles.Kind.SLIPSTREAM -> it.copy(slipstreamEnabled = enabled)
            EngineToggles.Kind.TRUSTTUNNEL, EngineToggles.Kind.BYEDPI -> it   // тумблера нет
            else -> it
        }
    }

    fun setLaunchAtLogin(on: Boolean) {
        Autostart.set(on)
            .onSuccess { updateSettings { it.copy(launchAtLogin = on) } }
            .onFailure { toast("Автозапуск: ${it.message}") }
    }

    fun setLanShare(enabled: Boolean) = updateSettings { s ->
        val pass = s.lanShare.password.takeIf { it.length >= HotspotSettings.MIN_PASSWORD } ?: randomPassword()
        s.copy(lanShare = s.lanShare.copy(enabled = enabled, password = pass))
    }

    fun updateLanShare(block: (HotspotSettings) -> HotspotSettings) = updateSettings { it.copy(lanShare = block(it.lanShare)) }

    fun regenerateLanPassword() = updateLanShare { it.copy(password = randomPassword()) }

    // ------------------------------------------------------------------ резервная копия
    fun exportBackup(file: File) = scope.launch(Dispatchers.IO) {
        runCatching { Store.writePrivateAtomic(file, Store.toJson(_ui.value.data.copy(bot = null)).toString(2)) }
            .onSuccess { toast("Резервная копия сохранена: ${file.name}\nВ ней пароли серверов — храните файл в надёжном месте.") }
            .onFailure { toast("Не удалось сохранить: ${it.message}") }
    }

    fun importBackup(file: File) {
        if (_ui.value.active) return toast("Сначала отключитесь")
        scope.launch(Dispatchers.IO) {
            runCatching {
                check(file.length() in 1..Subscriptions.MAX_BYTES) { "файл пуст или слишком большой" }
                val state = Store.fromJson(JSONObject(file.readText()))
                check(state.servers.isNotEmpty() || state.subscriptions.isNotEmpty()) { "в файле нет серверов и подписок Hydra" }
                state
            }.onSuccess { state ->
                // Автозапуск — состояние ОС, а не файла: его копия не включает.
                mutate { cur -> state.copy(settings = state.settings.copy(launchAtLogin = cur.settings.launchAtLogin), bot = cur.bot) }
                toast("Восстановлено: серверов ${state.servers.size}, подписок ${state.subscriptions.size}")
            }.onFailure { toast("Не удалось восстановить: ${it.message}") }
        }
    }

    /** Выставляется из Main: корректный выход (отключить VPN, снять блокировку одного экземпляра, закрыть окно). */
    /** Запрошен «Щелчок» (Настройки → О программе); хозяин анимации — окно в [Main]. null — запрос снят. */
    @Volatile var snapHandler: ((purge: Boolean) -> Unit)? = null

    @Volatile var quitHandler: (() -> Unit)? = null

    /** Скачать обновление напрямую (SHA-256 сверяется) и запустить установщик ОС. */
    fun installUpdate() {
        val r = _ui.value.update ?: return
        if (_ui.value.updateProgress != null) return
        _ui.update { it.copy(updateProgress = 0f) }
        scope.launch(Dispatchers.IO) {
            try {
                val file = Updates.download(r) { done, total ->
                    if (total > 0) _ui.update { it.copy(updateProgress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                    true
                }
                val (quit, text) = Updates.install(file)
                toast(text)
                if (quit && shutdown()) quitHandler?.invoke()
            } catch (e: Exception) {
                toast("Не удалось обновить: ${e.message}")
            } finally {
                _ui.update { it.copy(updateProgress = null) }
            }
        }
    }

    fun checkForUpdates(manual: Boolean) = scope.launch(Dispatchers.IO) {
        val channel = _ui.value.data.settings.updateChannel
        runCatching { Updates.latest(ru.gidravpn.hydra.update.UpdateChannel.fromId(channel)) }
            .onSuccess { r ->
                if (Updates.isNewer(r.version, Platform.version)) {
                    _ui.update { it.copy(update = r) }
                    journal(ru.gidravpn.hydra.data.model.ObservationLog.updateChecked(channel, "доступна ${r.version}"))
                } else {
                    if (manual) toast("Установлена последняя версия (${Platform.version})")
                    journal(ru.gidravpn.hydra.data.model.ObservationLog.updateChecked(channel, "обновлений нет"))
                }
            }
            .onFailure {
                if (manual) toast("Не удалось проверить обновления: ${it.message}")
                journal(ru.gidravpn.hydra.data.model.ObservationLog.updateChecked(channel, "ошибка: ${it.message}"))
            }
    }

    /** 0.8.7: строка «Журнала наблюдений» — только реальное событие хоста; лента ZOLA-OS читает [UiState.journal]. */
    private fun journal(line: String) {
        _ui.update { it.copy(journal = (it.journal + line).takeLast(40)) }
    }

    // ------------------------------------------------------------------ соединение
    fun toggle() {
        val st = _ui.value
        if (st.active || st.blocked || st.status == Status.STOPPING || teardownFailed || hasOwnedResources()) disconnect() else connect()
    }

    fun connect() {
        val st = _ui.value
        if (st.active || st.status == Status.STOPPING) return
        if (teardownFailed) return
        if (hasOwnedResources()) {
            failTeardown("прежний owned-процесс ещё не остановлен")
            return
        }
        val profile = st.selected ?: return toast("Выберите сервер")
        val settings = st.data.settings
        if (!DesktopConfig.isSupported(profile, trustTunnelAvailable)) {
            return toast("«${profile.protocol?.displayName ?: profile.protocolId}» на ПК пока недоступен — выберите другой сервер")
        }
        if (profile.protocol == ru.gidravpn.hydra.data.model.Protocol.PPTP) return connectPptp(profile)
        val engine = DesktopConfig.engineFor(profile, settings, xrayAvailable, trustTunnelAvailable)
            ?: return toast("Для «${profile.protocol?.displayName}» не включено ни одно ядро — Настройки → Движки")
        userStopped = false
        reconnectAttempt = 0
        _ui.update { it.copy(log = emptyList(), upTotal = 0, downTotal = 0) }
        launchSession(profile, settings, engine, "Подключение…")
    }

    /**
     * PPTP (Windows, 0.7.19): системное подключение RAS - ядра Hydra не участвуют. Слежение за обрывом: раз в 5 с
     * проверяется состояние подключения; автопереподключения нет (PPTP на плохом канале рвётся часто - решает пользователь).
     */
    private fun connectPptp(profile: ServerProfile) {
        pptpLanShareError(_ui.value.data.settings)?.let { return toast(it) }
        if (teardownFailed) return
        if (hasOwnedResources()) return failTeardown("прежний owned-процесс ещё не остановлен")
        userStopped = false
        reconnectAttempt = 0
        val sessionId = ++session
        _ui.update {
            it.copy(log = emptyList(), upTotal = 0, downTotal = 0, status = Status.CONNECTING, statusText = "Подключение PPTP (Windows)…",
                connectedId = profile.id, engine = null, upSpeed = 0, downSpeed = 0, delayMs = null, serverPingMs = null, needsElevation = false, blocked = false,
                telegramProxy = TelegramProxyState())
        }
        scope.launch(Dispatchers.IO) {
            startupCleanup?.await()
            connLock.withLock {
                if (session != sessionId || userStopped || teardownFailed) return@withLock
                if (hasOwnedResources()) { failTeardown("прежний owned-ресурс ещё не остановлен", sessionId); return@withLock }
                if (!stopZapret2ForTunnel(sessionId, "PPTP")) return@withLock
                pptpRuntime.connect(profile)
                    .onSuccess {
                        if (session != sessionId) {
                            runCatching { pptpRuntime.disconnect() }
                                .onFailure { failTeardown("устаревший PPTP: ${it.message ?: it}", sessionId) }
                            return@onSuccess
                        }
                        appendLog("PPTP: подключено через встроенный клиент Windows")
                        _ui.update { if (session != sessionId) it else it.copy(status = Status.CONNECTED, statusText = "Подключено · PPTP (Windows, весь трафик ОС)") }
                        if (session == sessionId) watchPptp(sessionId)
                    }
                    .onFailure { e ->
                        val cleanup = runCatching { pptpRuntime.disconnect() }.exceptionOrNull()
                        if (cleanup != null) failTeardown("${e.message ?: e}; PPTP: ${cleanup.message ?: cleanup}", sessionId)
                        else _ui.update {
                            if (session != sessionId) it
                            else it.copy(status = Status.ERROR, statusText = e.message ?: e.toString(), connectedId = null)
                        }
                    }
            }
        }
    }

    private fun watchPptp(sessionId: Int) = scope.launch(Dispatchers.IO) {
        while (isActive && session == sessionId && !userStopped) {
            delay(5_000)
            if (session != sessionId || userStopped) return@launch
            if (!pptpRuntime.isConnected() && recoverLostPptp(
                    connLock,
                    current = { session == sessionId && !userStopped },
                    connected = pptpRuntime::isConnected,
                    disconnect = pptpRuntime::disconnect,
                    onLost = { cleanup ->
                        appendLog("PPTP: соединение потеряно")
                        if (cleanup != null) failTeardown("PPTP: соединение потеряно; ${cleanup.message ?: cleanup}", sessionId)
                        else _ui.update {
                            if (session != sessionId) it
                            else it.copy(status = Status.ERROR, statusText = "PPTP: соединение потеряно", connectedId = null)
                        }
                    },
                )) return@launch
        }
    }

    private fun launchSession(profile: ServerProfile, settings: DesktopSettings, engine: EngineToggles.Kind, text: String) {
        if (userStopped) return
        if (teardownFailed) return
        if (hasOwnedResources()) return failTeardown("прежний owned-ресурс ещё не остановлен")
        val sessionId = ++session
        _ui.update {
            it.copy(status = Status.CONNECTING, statusText = text, connectedId = profile.id, engine = engine,
                upSpeed = 0, downSpeed = 0, delayMs = null, serverPingMs = null, needsElevation = false, telegramProxy = TelegramProxyState())
        }
        val sessionSettings = effectiveSettings(settings)
        _ui.update { if (session != sessionId) it else it.copy(operationalSettings = sessionSettings) }
        scope.launch(Dispatchers.IO) {
            startupCleanup?.await()
            connLock.withLock { startSession(sessionId, profile, sessionSettings, engine) }
        }
    }

    /** Подставляет настоящий адрес вместо метки приватного DNS (адрес с токеном нигде не сохраняется). */
    private fun effectiveSettings(s: DesktopSettings): DesktopSettings =
        if (s.routing.dns != HYDRA_DNS) s
        else s.copy(routing = s.routing.copy(dns = if (hydraDnsAvailable) HydraSecrets.PRIVATE_DNS else "1.1.1.1"))

    private suspend fun startSession(sessionId: Int, profile: ServerProfile, settings: DesktopSettings, engine: EngineToggles.Kind) {
        if (session != sessionId) return
        if (teardownFailed) return
        if (hasOwnedResources()) return failTeardown("прежний owned-ресурс ещё не остановлен", sessionId)
        if (userStopped) return
        if (settings.mode == ConnectionMode.TUN && !stopZapret2ForTunnel(sessionId, "TUN")) return
        // Клиенты пишут приватные конфиги ещё до runner.start; при срыве подготовки чистим их сами.
        var sidecar: Sidecar? = null
        var extras: MutableList<Sidecar> = mutableListOf()
        try {
            DesktopConfig.validateLanShare(settings)
            validateLanListenerPorts(settings, profile, _ui.value.data.servers)
            if (settings.mode == ConnectionMode.PROXY) ensurePortFree(settings.proxyPort, "прокси")
            if (settings.lanShare.isUsable) ensurePortFree(settings.lanShare.port, "раздачи в сеть", any = true)
            val ports = DynamicPortAllocator(settings)
            val api = DesktopConfig.Api(ports.next(), randomSecret())
            sidecar = when {
                profile.protocol == Protocol.TRUSTTUNNEL -> trustTunnelFactory(profile, ports.next())
                engine == EngineToggles.Kind.OLCRTC -> olcRtcSidecar(profile, ports)
                engine == EngineToggles.Kind.OPENFLUX -> openFluxSidecar(profile, ports)
                engine == EngineToggles.Kind.WDTT -> wdttSidecar(profile, ports)
                engine == EngineToggles.Kind.SLIPSTREAM -> slipstreamSidecar(profile, ports)
                engine == EngineToggles.Kind.BYEDPI -> byeDpiSidecar(profile, ports)
                else -> null
            }
            val bridge = when {
                engine == EngineToggles.Kind.XRAY -> DesktopConfig.XrayBridge(ports.next(), XrayConfigBuilder.SocksAuth("hydra", randomSecret()))
                sidecar != null -> DesktopConfig.XrayBridge(sidecar.socksPort, null)   // клиент olcRTC/OpenFlux — SOCKS5 без пароля на 127.0.0.1
                else -> null
            }
            val xrayConfig = bridge?.takeIf { engine == EngineToggles.Kind.XRAY }?.let {
                // В TUN адрес сервера — заранее, пока туннеля нет (см. DesktopConfig.xray).
                val ip = if (settings.mode == ConnectionMode.TUN) resolve(profile.address) else null
                DesktopConfig.xray(profile, settings, it, ip).toString(2)
            }
            // 0.7.13: правила, группы, цепочки, обход DPI — дополнительные клиенты (ByeDPI, узлы на OpenFlux/olcRTC) поднимаются до sing-box.
            extras = mutableListOf()
            val plan = buildPlan(profile, settings, extras, ports, sessionId)
            // 0.8.0-rc3: Hydra идёт в туннель, кроме случая, когда внутри неё живёт TG WS (его сокеты вернулись бы в tun).
            val appInTunnel = settings.appThroughVpn && plan?.needsTgWs != true
            val bypass = listOfNotNull(Platform.processExecutable.takeUnless { appInTunnel }, bridge?.takeIf { engine == EngineToggles.Kind.XRAY }?.let { Platform.bundledXray()?.absolutePath }, sidecar?.exe?.absolutePath) +
                extras.map { it.exe.absolutePath }
            val config = DesktopConfig.build(profile, settings, Platform.os, api, Platform.geoDir(), bridge, bypass, plan, Platform.geoStore,
                trustTunnelAvailable = trustTunnelAvailable) { appendLog("Маршрутизация: $it") }
            runner.start(sessionId, config.toString(2), settings.mode, xrayConfig, bridge?.port ?: 0, sidecar, extras)
            // Блокировка рекламы: true только если правило действительно попало в конфиг (переключатель + sing-box + читаемый список).
            _ui.update { if (session != sessionId) it else it.copy(adBlockActive = settings.routing.dnsAdblock &&
                engine in setOf(EngineToggles.Kind.SINGBOX, EngineToggles.Kind.XRAY) && DesktopConfig.adBlockDomains() != null) }
            if (session != sessionId) {   // пока ядро поднималось, нажали «Отключить»
                val stopped = runner.stop()
                if (!stopped.isComplete || hasOwnedResources()) {
                    // Даже устаревший запуск обязан сохранить fail-closed состояние: новый connect будет заблокирован.
                    failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив", sessionId)
                }
                return
            }
            if (plan?.needsDpi == true) {
                _ui.update { if (session != sessionId) it else it.copy(telegramProxy = it.telegramProxy.copy(dpiPort = plan.dpi.port)) }
            }
            val clash = ClashApi(api)
            clash.streamTraffic({ session == sessionId && runner.isAlive }) { up, down ->
                if (session == sessionId) {
                    _ui.update { it.copy(upSpeed = up, downSpeed = down, upTotal = it.upTotal + up, downTotal = it.downTotal + down) }
                }
            }
            if (session == sessionId && settings.mode == ConnectionMode.PROXY && settings.setSystemProxy) {
                SystemProxy.enable(settings.proxyPort).onFailure { toast("Системный прокси не установлен: ${it.message}") }
            }
            // Режим «прокси»: SSH, подписки и обновления Hydra — в локальный прокси ядра (в TUN отдельно ничего не нужно).
            if (session == sessionId && settings.mode == ConnectionMode.PROXY && appInTunnel) AppNet.use(settings.proxyPort)
            _ui.update { if (session != sessionId) it else it.copy(blocked = false) }
            verify(clash, sessionId, settings, engine)
            if (session == sessionId && runner.isAlive) {
                watchNetwork(sessionId, profile, engine)
                watchServerPing(sessionId, profile, clash)
            }
        } catch (e: NeedsElevation) {
            userStopped = true
            exitHandled = sessionId   // останов ядер после неудачного старта — не авария: onCoreExit не запускает цикл переподключений
            val stopped = stopWithPreparedSecrets(sidecar, extras)
            // Результат нужен и устаревшему сеансу: новый connect не должен начаться поверх неполного cleanup.
            if (!stopped.isComplete || hasOwnedResources()) teardownFailed = true
            if (session == sessionId) {
                if (!stopped.isComplete || hasOwnedResources()) {
                    failTeardown(stopped.errorMessage ?: "owned-процесс ещё жив")
                    _ui.update { it.copy(needsElevation = true) }
                } else {
                    val proxy = runCatching { restoreSystemProxy() }.exceptionOrNull()
                    if (proxy != null) failTeardown("системный прокси: ${proxy.message ?: proxy}", sessionId)
                    else _ui.update { it.copy(status = Status.DISCONNECTED, statusText = "Нужны права администратора", needsElevation = true, connectedId = null, blocked = false, telegramProxy = TelegramProxyState(), adBlockActive = false) }
                }
            }
        } catch (e: Exception) {
            userStopped = true
            exitHandled = sessionId
            val stopped = stopWithPreparedSecrets(sidecar, extras)
            // Результат нужен и устаревшему сеансу: новый connect не должен начаться поверх неполного cleanup.
            if (!stopped.isComplete || hasOwnedResources()) teardownFailed = true
            if (session == sessionId) {
                if (!stopped.isComplete || hasOwnedResources()) {
                    failTeardown("${e.message ?: e}; ${stopped.errorMessage ?: "owned-процесс ещё жив"}")
                } else {
                    val proxy = if (keepBlocked(settings)) null else runCatching { restoreSystemProxy() }.exceptionOrNull()
                    if (proxy != null) failTeardown("${e.message ?: e}; системный прокси: ${proxy.message ?: proxy}", sessionId)
                    else _ui.update { it.copy(status = Status.ERROR, statusText = e.message ?: e.toString(), connectedId = null, blocked = keepBlocked(settings), telegramProxy = TelegramProxyState(), adBlockActive = false) }
                }
            }
        }
    }

    /** До runner.start секреты известны только controller: их удаление тоже входит в fail-closed результат. */
    private fun stopWithPreparedSecrets(sidecar: Sidecar?, extras: List<Sidecar>): CoreRunner.StopResult {
        val stopped = runner.stop()
        val secrets = (listOfNotNull(sidecar) + extras).flatMap { it.secrets }
        val cleaned = CoreRunner.cleanupSecretFiles(secrets)
        return CoreRunner.StopResult((stopped.failures + cleaned.failures).distinct())
    }

    /** Адреса проверки связи: если первый не отвечает, в фоне пробуем следующие по кругу. */
    private val verifyUrls = listOf(
        "https://www.gstatic.com/generate_204",
        "http://www.gstatic.com/generate_204",
        "https://www.google.com/generate_204",
    )

    /** Пауза фоновой перепроверки, когда ядро живо, а сервер не отвечает. */
    internal val verifyRetryMs = 15_000L

    /** Реальная проверка: HTTP-запрос через outbound proxy. Без неё «Подключено» = только «процесс жив». */
    private suspend fun verify(clash: ClashApi, sessionId: Int, settings: DesktopSettings, engine: EngineToggles.Kind) {
        var lastError = ""
        val how = (if (settings.mode == ConnectionMode.TUN) "TUN, весь трафик" else "прокси 127.0.0.1:${settings.proxyPort}") +
            " · ${verificationEngineName(engine)}"
        fun connected(ms: Int) {
            reconnectAttempt = 0
            _ui.update { if (session != sessionId) it else it.copy(status = Status.CONNECTED, delayMs = ms, statusText = "Подключено · $how") }
        }
        repeat(4) { attempt ->
            delay(if (attempt == 0) 1200 else 2000)
            if (session != sessionId || !runner.isAlive) return
            clash.delay().onSuccess { connected(it); return }.onFailure { lastError = it.message.orEmpty() }
        }
        if (session != sessionId || !runner.isAlive) return
        // Ядро живо, но сервер не отвечает: держим соединение и честно показываем проблему.
        // 0.8.5: раньше проверка была одноразовой — за сеанс статус уже не мог стать «Подключено»; теперь перепроверяем в фоне.
        appendLog("Hydra: ядро запущено, проверка связи не прошла ($lastError) — перепроверяю в фоне")
        _ui.update { if (session != sessionId) it else it.copy(status = Status.CONNECTED, delayMs = null, statusText = "Ядро запущено ($how), сервер пока не отвечает — перепроверяю в фоне") }
        var round = 0
        while (session == sessionId && runner.isAlive) {
            delay(verifyRetryMs)
            if (session != sessionId || !runner.isAlive) return
            val url = verifyUrls[round % verifyUrls.size]
            round++
            clash.delay(url).onSuccess {
                appendLog("Hydra: связь восстановилась — $it мс ($url)")
                connected(it)
                return
            }
        }
    }

    /**
     * Настоящий пинг до сервера (TCP/ICMP через [Ping.profile]) — показывается на главной вместо туннельной задержки.
     * Обновляется каждые ~5 с, пока ядро живо и пользователь не отключился; при обрыве сеанса цикл сам завершается.
     *
     * Задержка сервера при живом сеансе. Для каскада, обхода DPI, CDN и ретранслятора (0.8.6-b2) не показывается:
     * задержка до адреса не описывает путь трафика.
     */
    private fun watchServerPing(sessionId: Int, profile: ServerProfile, clash: ClashApi) = scope.launch(Dispatchers.IO) {
        if (ru.gidravpn.hydra.data.model.DomainProfiles.pingNotApplicable(profile)) {
            if (session == sessionId) _ui.update { it.copy(serverPingMs = null) }
            return@launch
        }
        while (isActive && session == sessionId && !userStopped && runner.isAlive) {
            val ms = Ping.route(profile) { id -> _ui.value.data.servers.firstOrNull { it.id == id } }
            if (session == sessionId) _ui.update { it.copy(serverPingMs = if (ms > 0) ms else null) }
            delay(5_000)
        }
    }

    /**
     * Смена физической сети (0.7.9, см. [NetWatch]): соединения ядер к серверу остались на прежнем
     * интерфейсе и умирают молча — переподключаемся сами, как раньше приходилось пользователю.
     * Только при включённом «Переподключаться автоматически».
     */
    private fun watchNetwork(sessionId: Int, profile: ServerProfile, engine: EngineToggles.Kind) = scope.launch(Dispatchers.IO) {
        var base = NetWatch.fingerprint()
        while (isActive && session == sessionId && !userStopped && runner.isAlive) {
            delay(3_000)
            val now = NetWatch.fingerprint()
            if (now == base) continue
            delay(3_000)
            val settled = NetWatch.fingerprint()
            if (settled == base) continue
            base = settled
            if (settled.isEmpty()) continue
            if (session != sessionId || userStopped || !_ui.value.data.settings.autoReconnect) continue
            appendLog("Hydra: сеть сменилась — переподключение")
            connLock.withLock {
                if (session != sessionId || userStopped) return@launch
                val teardownSession = ++session
                val stopped = runner.stop()
                if (!stopped.isComplete || hasOwnedResources()) {
                    userStopped = true
                    failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив", teardownSession)
                    return@launch
                }
            }
            if (userStopped || session != sessionId + 1) return@launch
            val cur = _ui.value
            launchSession(profile, cur.data.settings, engine, "Сеть сменилась — переподключение…")
            return@launch
        }
    }

    /**
     * Смена режима «прокси ↔ TUN» (0.8.6-a2). Раньше выбор режима только сохранялся и применялся при следующем
     * ручном подключении: подключённый в режиме прокси сеанс после перехода на TUN продолжал работать по-старому,
     * системный прокси оставался включённым, и выбранному серверу нужно было вручную нажимать «Отключить» и «Подключить».
     * Теперь при живом сеансе Hydra сама переподключает тот же сервер в новом режиме (как при обновлении geo-баз),
     * снимая системный прокси прежнего сеанса. PPTP от режима не зависит.
     */
    fun setConnectionMode(mode: ConnectionMode) {
        val before = _ui.value.data.settings
        if (before.mode == mode) return
        updateSettings { it.copy(mode = mode) }
        val st = _ui.value
        if (pptpRuntime.active) return toast("PPTP не зависит от режима: режим применится к следующему подключению")
        if (!st.active) {
            // Сеанса нет (в том числе отказ TUN без прав администратора): режим вступает в силу при подключении.
            if (st.needsElevation || st.blocked) {
                // Kill switch прежнего сеанса прокси не нужен поверх туннеля.
                if (mode == ConnectionMode.TUN && systemProxyEngaged()) {
                    val proxy = runCatching { restoreSystemProxy() }.exceptionOrNull()
                    if (proxy != null) return failTeardown("системный прокси: ${proxy.message ?: proxy}")
                }
                connect()
            }
            return
        }
        if (st.status == Status.STOPPING || teardownFailed) return
        val sessionId = session
        val profile = st.data.servers.firstOrNull { it.id == st.connectedId } ?: return
        val engine = DesktopConfig.engineFor(profile, st.data.settings, xrayAvailable, trustTunnelAvailable) ?: return
        scope.launch(Dispatchers.IO) {
            connLock.withLock {
                if (userStopped || session != sessionId) return@launch
                val teardownSession = ++session
                val stopped = runner.stop()
                if (!stopped.isComplete || hasOwnedResources()) {
                    userStopped = true
                    failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив", teardownSession)
                    return@launch
                }
                // Системный прокси прежнего сеанса не должен оставаться включённым поверх нового подключения.
                if (systemProxyEngaged()) {
                    val proxy = runCatching { restoreSystemProxy() }.exceptionOrNull()
                    if (proxy != null) {
                        userStopped = true
                        failTeardown("системный прокси: ${proxy.message ?: proxy}", teardownSession)
                        return@launch
                    }
                }
            }
            if (userStopped || session != sessionId + 1) return@launch
            appendLog("Hydra: режим подключения изменён — переподключение")
            launchSession(profile, _ui.value.data.settings, engine, "Смена режима — переподключение…")
        }
    }

    /** Переподключиться тем же профилем (новые geo-базы, правила): ядро читает их только при запуске. */
    private fun reconnectSoon(text: String) {
        val st = _ui.value
        val sessionId = session
        val profile = st.data.servers.firstOrNull { it.id == st.connectedId } ?: return
        val engine = DesktopConfig.engineFor(profile, st.data.settings, xrayAvailable, trustTunnelAvailable) ?: return
        scope.launch(Dispatchers.IO) {
            connLock.withLock {
                if (userStopped || session != sessionId) return@launch
                val teardownSession = ++session
                val stopped = runner.stop()
                if (!stopped.isComplete || hasOwnedResources()) {
                    userStopped = true
                    failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив", teardownSession)
                    return@launch
                }
            }
            if (userStopped || session != sessionId + 1) return@launch
            launchSession(profile, _ui.value.data.settings, engine, text)
        }
    }

    fun disconnect() {
        val st = _ui.value
        // ERROR после неполного teardown тоже разрешает повтор; живой owned core нельзя оставить без кнопки остановки.
        if (!st.active && !st.blocked && !teardownFailed && !runner.hasOwnedProcesses && !runner.hasOwnedListeners && !systemProxyEngaged() && !pptpRuntime.active) return
        userStopped = true
        val sessionId = ++session
        runner.abortStart()
        _ui.update { it.copy(status = Status.STOPPING, statusText = "Отключение…") }
        scope.launch(Dispatchers.IO) {
            val stopped = connLock.withLock {
                // Новый connect мог сменить session, пока старый disconnect ждал барьер: чужой runner не трогаем.
                runForCurrentSession(session, sessionId) {
                    runDesktopTeardown(
                        stop = runner::stop,
                        hasOwnedResources = ::hasOwnedResources,
                        disconnectPptp = { if (pptpRuntime.active) pptpRuntime.disconnect() },
                        restoreProxy = ::restoreSystemProxy,
                    )
                }
            } ?: return@launch
            if (session != sessionId) {
                // Ошибка старого cleanup глобально блокирует запуск, но его UI не должен заменить новый CONNECTING/CONNECTED.
                if (!stopped.isComplete) teardownFailed = true
                return@launch
            }
            if (stopped.isComplete) completeDisconnect(sessionId)
            else failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив", sessionId)
        }
    }

    private fun hasOwnedResources(): Boolean = runner.hasOwnedProcesses || runner.hasOwnedListeners || pptpRuntime.active

    private fun restoreSystemProxy() {
        if (restoreSystemProxyAction != null) {
            restoreSystemProxyAction.invoke()
            return
        }
        SystemProxy.restore()
        check(!systemProxyEngaged()) { "не удалось восстановить прежние настройки" }
    }

    /** Kill switch в режиме прокси: системный прокси остаётся на мёртвый порт — программы не ходят мимо VPN. */
    private fun keepBlocked(s: DesktopSettings) = s.killSwitch && s.mode == ConnectionMode.PROXY && s.setSystemProxy

    private fun failTeardown(
        error: String,
        sessionId: Int? = null,
        title: String = "Отключение не завершено",
        advice: String = "Повторите отключение.",
    ) {
        teardownFailed = true
        val detail = error.ifBlank { "причина не указана" }
        _ui.update {
            if (sessionId != null && session != sessionId) it
            else it.copy(
                status = Status.ERROR,
                statusText = "$title: $detail. $advice",
                upSpeed = 0, downSpeed = 0, delayMs = null, serverPingMs = null,
                blocked = keepBlocked(it.operationalSettings ?: it.data.settings),
                adBlockActive = false,   // 0.8.7: соединение не работает (сбой/kill switch) — правил в нём нет
            )
        }
    }

    private fun completeDisconnect(sessionId: Int? = null) {
        if (sessionId != null && session != sessionId) return
        teardownFailed = false
        _ui.update {
            if (sessionId != null && session != sessionId) it
            else it.copy(status = Status.DISCONNECTED, statusText = "Не подключено", connectedId = null, operationalSettings = null,
                upSpeed = 0, downSpeed = 0, delayMs = null, serverPingMs = null, blocked = false, telegramProxy = TelegramProxyState(), adBlockActive = false)
        }
    }

    internal fun onCoreExit(sessionId: Int, code: Int, core: String) {
        if (userStopped || sessionId != session || exitHandled == sessionId) return
        exitHandled = sessionId
        val st = _ui.value
        val settings = st.operationalSettings ?: st.data.settings
        val reason = st.log.lastOrNull { "FATAL" in it || "ERROR" in it || "Failed" in it }?.substringAfter("] ")
        val blocked = keepBlocked(settings)
        val died = "Ядро $core остановилось (код $code)" + (reason?.let { ": $it" } ?: "")
        val profile = st.data.servers.firstOrNull { it.id == st.connectedId }
        val engine = profile?.let { DesktopConfig.engineFor(it, settings, xrayAvailable, trustTunnelAvailable) }
        scope.launch(Dispatchers.IO) {
            connLock.withLock {
                if (userStopped || sessionId != session) return@launch
                val stopped = runner.stop()   // второе ядро без первого бесполезно
                if (!stopped.isComplete || hasOwnedResources()) {
                    userStopped = true
                    failTeardown("$died; ${stopped.errorMessage ?: "owned-ресурс ещё жив"}", sessionId)
                    return@launch
                }
                if (userStopped || sessionId != session) return@launch
                if (!blocked) {
                    val proxy = runCatching { restoreSystemProxy() }
                    if (proxy.isFailure) {
                        userStopped = true
                        failTeardown("$died; системный прокси: ${proxy.exceptionOrNull()?.message}", sessionId)
                        return@launch
                    }
                }
                _ui.update { if (sessionId != session) it else it.copy(telegramProxy = TelegramProxyState()) }
            }
            if (userStopped || sessionId != session) return@launch
            if (settings.autoReconnect && profile != null && engine != null && reconnectAttempt < ReconnectPolicy.MAX_ATTEMPTS) {
                val n = reconnectAttempt++
                val wait = ReconnectPolicy.backoffMs(n)
                appendLog("Hydra: $died — переподключение через ${wait / 1000} с (попытка ${n + 1}/${ReconnectPolicy.MAX_ATTEMPTS})")
                _ui.update {
                    if (sessionId != session) it else it.copy(status = Status.CONNECTING, blocked = blocked, upSpeed = 0, downSpeed = 0, delayMs = null, serverPingMs = null,
                        statusText = "Соединение потеряно — переподключение (${n + 1}/${ReconnectPolicy.MAX_ATTEMPTS})…")
                }
                delay(wait)
                // Новый запуск возможен только после подтверждённого stop выше и только если сеанс не сменился.
                if (!userStopped && session == sessionId && !teardownFailed && !hasOwnedResources()) {
                    val cur = _ui.value
                    launchSession(profile, cur.data.settings, engine, cur.statusText)
                }
                return@launch
            }
            _ui.update {
                if (sessionId != session) it else it.copy(status = Status.ERROR, connectedId = null, upSpeed = 0, downSpeed = 0, blocked = blocked, serverPingMs = null,
                    adBlockActive = false,   // 0.8.7: соединения нет — правил «в работающем соединении» тоже нет
                    statusText = if (blocked) "$died. Kill switch: интернет заблокирован до отключения" else died)
            }
        }
    }

    /** Windows: можно перезапустить Hydra от имени администратора (для TUN обязательно, для прокси — по желанию). */
    val elevationAvailable: Boolean get() = ru.gidravpn.hydra.desktop.core.Elevation.canRelaunch
    val isElevated: Boolean get() = ru.gidravpn.hydra.desktop.core.Elevation.admin

    /**
     * Что делать при ошибке очистки прошлого запуска (0.8.5-rc1). «Повторите отключение» здесь не помогало: повтор
     * каждый раз упирается в тот же процесс или pid-файл. Окно при этом можно закрыть — [shutdown] не удерживает выход
     * из-за остатка прошлого запуска, если этот экземпляр ничем не владеет.
     */
    private fun staleCleanupAdvice(): String = when {
        elevationAvailable && !isElevated ->
            "Перезапустите Hydra от имени администратора (Настройки → «Перезапустить от администратора»); " +
                "если не поможет — перезагрузите компьютер."
        else -> "Завершите процесс прошлого запуска вручную или перезагрузите компьютер."
    }

    /**
     * Перезапуск от администратора (0.7.16). Сначала запрос UAC — и только после согласия останавливаем ядра и выходим:
     * отказ (или ошибка запуска) ничего не ломает. Раньше ядра гасились до запроса, а при отказе окно оставалось
     * «Подключено» с мёртвым ядром; к тому же запрос шёл в потоке интерфейса и вешал окно.
     */
    fun relaunchElevated() {
        if (!elevationAvailable) return toast("Перезапуск от администратора есть только в Windows")
        if (isElevated) return toast("Hydra уже запущена от администратора")
        toast("Подтвердите запрос Windows (UAC)…")
        val wasActive = _ui.value.active
        scope.launch(Dispatchers.IO) {
            if (ru.gidravpn.hydra.desktop.core.Elevation.relaunchAsAdmin(wasActive)) {
                if (shutdown()) quitHandler?.invoke()
            } else toast("Запрос прав администратора отклонён")
        }
    }

    /** Пакетные движки (0.8.6-b2): бинарь есть в пакете и подходит этой системе (Windows 10+, x64/x86). */
    fun packetAvailable(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine): Boolean = Platform.bundledWinWs(engine) != null

    /** zapret2 входит в сборку (Windows 10+, x64/x86) — так же решалось, показывать ли бывшую вкладку «zapret2». */
    val zapret2Available: Boolean by lazy { packetAvailable(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2) }

    /** Пакетный движок, выбранный в списке «Движок» вкладки «Обход DPI». */
    val packetEngine: ru.gidravpn.hydra.desktop.core.ZapretEngine
        get() = ru.gidravpn.hydra.desktop.core.ZapretEngine.of(_ui.value.data.settings.dpiEngine)

    private fun packetSettings(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine): Zapret2Settings = when (engine) {
        ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET -> _ui.value.data.settings.zapret
        ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2 -> _ui.value.data.settings.zapret2
    }

    /** Почему пакетный движок [engine] сейчас нельзя запустить; null — можно. */
    private fun packetRefusal(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine): String? = zapret2StartRefusal(
        available = packetAvailable(engine),
        admin = isElevated,
        tunActive = _ui.value.active && _ui.value.operationalSettings?.mode == ConnectionMode.TUN,
        pptpActive = pptpRuntime.active,
        name = engine.title,
    )

    /** Запуск пакетного движка, выбранного в списке «Движок» (0.8.6-b2). */
    fun startZapret() = startPacket(packetEngine)

    /** Запуск zapret2 (как в 0.8.6-b). */
    fun startZapret2() = startPacket(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2)

    /** Остановка пакетного движка (какой бы ни был запущен). */
    fun stopZapret2() = scope.launch(Dispatchers.IO) { zapret2Lock.withLock { stopZapret2Now() } }

    /** Запуск пакетного движка [engine] (0.8.6-b2): проверки прав, сборки и режима — внутри. */
    fun startPacket(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine) {
        if (_ui.value.zapret2Busy) return
        if (_ui.value.zapret2Running) {
            val other = _ui.value.packetEngine
            return toast(if (other == engine) "${engine.title} уже запущен" else "Работает $other: остановите его на его странице движка, затем запускайте ${engine.title}")
        }
        packetRefusal(engine)?.let { return toast(it) }
        val exe = Platform.bundledWinWs(engine) ?: return toast("${engine.title} не входит в эту сборку Hydra")
        val built = Zapret2Args.build(engine, packetSettings(engine))
        if (built.error != null) return _ui.update { it.copy(zapret2Error = built.error) }
        _ui.update { it.copy(zapret2Busy = true, zapret2Error = null, packetEngine = engine) }
        scope.launch(Dispatchers.IO) {
            zapret2Lock.withLock {
                // Пока брали блокировку (после чужого запуска/остановки), мог начаться сеанс TUN или запуститься другой движок — те же проверки.
                val other = winWs2
                val late = if (other != null && _ui.value.packetEngine != engine) "Работает ${_ui.value.packetEngine}: остановите его, затем запускайте ${engine.title}" else packetRefusal(engine)
                if (late != null) {
                    _ui.update { it.copy(zapret2Busy = false, zapret2Error = late) }
                    toast(late)
                    return@withLock
                }
                val runner = WinWs2Runner(exe, ::appendLog, ::onWinWs2Exit)
                winWs2 = runner
                val error = runner.start(built.args)
                _ui.update {
                    it.copy(zapret2Busy = false, zapret2Running = runner.running,
                        zapret2Error = error ?: if (runner.running) null else it.zapret2Error)
                }
            }
        }
    }

    /** true — процесса пакетного движка нет. */
    private fun stopZapret2Now(): Boolean {
        val dead = winWs2?.stop() ?: true
        if (dead) winWs2 = null
        _ui.update { it.copy(zapret2Running = false, zapret2Busy = false) }
        return dead
    }

    /** Рабочий процесс завершился сам (не через stopZapret2): падение или его убили снаружи. */
    private fun onWinWs2Exit(tail: String) {
        winWs2 = null
        _ui.update { it.copy(zapret2Running = false, zapret2Busy = false, zapret2Error = tail) }
    }

    /**
     * TUN и PPTP забирают маршрут по умолчанию, а WinDivert игнорирует интерфейс у внедряемых пакетов — всё, что
     * пакетный движок подправил бы, ушло бы в туннель. Поэтому перед таким сеансом zapret / zapret2 останавливается.
     */
    private suspend fun stopZapret2ForTunnel(sessionId: Int, what: String): Boolean {
        if (winWs2 == null) return true
        val name = _ui.value.packetEngine.title
        val stopped = zapret2Lock.withLock { stopZapret2Now() }
        if (!stopped) {
            failTeardown("пакетный движок $name не остановился", sessionId, title = "$what не запущен",
                advice = "Завершите процесс ${_ui.value.packetEngine.exe} в Диспетчере задач и повторите.")
            return false
        }
        appendLog("Hydra: $name остановлен — режим $what забирает маршрут по умолчанию, и перехваченные пакеты уходили бы в туннель")
        toast("$name остановлен: с режимом $what он не работает")
        return true
    }

    /** Остаток прошлого запуска (запускается только от администратора; опознаётся по полному пути к файлу из пакета). */
    private fun killStaleWinWs2() {
        if (!isElevated) return
        for (e in ru.gidravpn.hydra.desktop.core.ZapretEngine.entries) {
            val exe = Platform.bundledWinWs(e) ?: continue
            runCatching { WinWs2Runner.killStale(exe) }
                .onSuccess { if (!it) appendLog("Hydra: процесс ${e.exe} прошлого запуска ещё жив — перезапустите Hydra ещё раз") }
                .onFailure { appendLog("Hydra: не удалось проверить остаток ${e.exe}: ${it.message}") }
        }
    }

    /** Синхронно: вызывается при выходе из приложения. true — owned-ресурсов больше нет и выход безопасен. */
    fun shutdown(): Boolean {
        userStopped = true
        session++
        // Прерываем ожидание готовности sidecar, если выход запрошен во время запуска.
        runner.abortStart()
        val winWs2Stopped = runBlocking { zapret2Lock.withLock { stopZapret2Now() } }
        val stopped = runBlocking {
            // Тот же барьер, что у connect/disconnect: RAS или ядро не могут появиться уже после безопасного выхода.
            connLock.withLock {
                runDesktopTeardown(
                    stop = runner::stop,
                    hasOwnedResources = ::hasOwnedResources,
                    disconnectPptp = { if (pptpRuntime.active) pptpRuntime.disconnect() },
                    restoreProxy = ::restoreSystemProxy,
                )
            }
        }
        if (stopped.isComplete && winWs2Stopped) {
            teardownFailed = false
            _ui.update { it.copy(telegramProxy = TelegramProxyState(), operationalSettings = null) }
            return true
        }
        // Выход разрешён только без единого owned-ресурса: системный прокси и RAS не снимаются «молча» — их teardown
        // не входил в остановленное ядро, а при незавершённом teardown прокси не восстанавливался.
        if (stopped.staleOnly && !hasOwnedResources() && !systemProxyEngaged() && !pptpRuntime.active) {
            // 0.8.5-rc1: выход не блокируется остатком прошлого запуска. Такой процесс (обычно ядро прошлой сессии,
            // запущенной с правами администратора) существовал ещё до старта этой Hydra и без прав не завершается;
            // выход ничего не ухудшает, а раньше приложение нельзя было закрыть иначе как через Диспетчер задач.
            appendLog("Hydra: выход — остаток прошлого запуска оставлен (${stopped.errorMessage})")
            return true
        }
        if (!winWs2Stopped) return failTeardown("пакетный движок ${_ui.value.packetEngine.title} не остановился").let { false }
        failTeardown(stopped.errorMessage ?: "owned-ресурс ещё жив")
        return false
    }

    /**
     * Выход из приложения: [shutdown] в отдельном потоке и не дольше [timeoutMs]. При ошибке или таймауте окно остаётся
     * открытым, proxy/kill switch не снимаются, а пользователь может повторить выход после завершения зависшего teardown.
     */
    fun shutdownBounded(timeoutMs: Long = 10_000): Boolean = runShutdownBounded(timeoutMs, ::shutdown) {
        failTeardown("отключение не завершилось за ${timeoutMs / 1000} с. Дождитесь завершения и повторите выход")
    }

    // sing-box красит лог ANSI-кодами даже в пайп (опции отключения в 1.12 нет).
    private val ansi = Regex("\u001B\\[[0-9;]*m")

    private fun appendLog(line: String) {
        val clean = line.replace(ansi, "").take(2000)
        _ui.update { it.copy(log = (it.log + clean).takeLast(400)) }
    }

    fun clearLog() = _ui.update { it.copy(log = emptyList()) }

    private fun ensurePortFree(port: Int, what: String, any: Boolean = false) {
        runCatching { ServerSocket(port, 1, InetAddress.getByName(if (any) "0.0.0.0" else "127.0.0.1")).close() }
            .onFailure { error("Порт $port ($what) уже занят другой программой — смените его в настройках") }
    }

    private fun resolve(host: String): String? = runCatching {
        val all = InetAddress.getAllByName(host)
        (all.firstOrNull { it is Inet4Address } ?: all.first()).hostAddress
    }.getOrNull()

    /** Клиент olcRTC: YAML с ключом комнаты лежит только на время работы (0600) и удаляется при остановке. */
    private fun olcRtcSidecar(profile: ServerProfile, ports: DynamicPortAllocator): Sidecar {
        val exe = Platform.bundledOlcRtc() ?: error("olcRTC не входит в эту сборку Hydra (нужен Go при сборке) — выберите другой сервер")
        val port = ports.next()
        val cfg = File(Platform.runDir, "olcrtc-client-$port.yaml")
        Store.writePrivateAtomic(cfg, OlcRtcConfigBuilder.build(profile, port))
        return Sidecar("olcRTC", exe, listOf(cfg.absolutePath), port, secrets = listOf(cfg))
    }

    /** Клиент OpenFlux: ключ шифрования — файл 0600 на время работы. */
    private fun openFluxSidecar(profile: ServerProfile, ports: DynamicPortAllocator): Sidecar {
        val exe = Platform.bundledOpenFlux() ?: error("OpenFlux не входит в эту сборку Hydra — выберите другой сервер")
        val port = ports.next()
        val key = if (profile.uuidOrPassword.isNotEmpty()) File(Platform.runDir, "openflux-$port.key").also { Store.writePrivateAtomic(it, profile.uuidOrPassword) } else null
        return Sidecar("OpenFlux", exe, OpenFluxArgs.build(profile, port, key?.absolutePath), port, secrets = listOfNotNull(key))
    }

    /**
     * Клиент WDTT (0.8.6): режим SOCKS5, авторизация только через VK Teams (гость, без капчи). Кэш кредов лежит
     * в каталоге данных. Сервер недоступен — клиент повторяет подключение бесконечно, поэтому срок ожидания свой.
     */
    private fun wdttSidecar(profile: ServerProfile, ports: DynamicPortAllocator): Sidecar {
        val exe = Platform.bundledWdtt() ?: error("WDTT не входит в эту сборку Hydra — выберите другой сервер")
        val port = ports.next()
        val cache = File(Platform.dataDir, WdttArgs.CACHE_FILE_NAME)
        return Sidecar("WDTT", exe, WdttArgs.build(profile, port, cache.absolutePath), port, readyTimeoutMs = 60_000)
    }

    /**
     * Клиент Slipstream (0.8.6): туннель через DNS, на конце — SOCKS5 сервера. Слушатель клиента апстрим открывает на всех
     * интерфейсах и без пароля, поэтому sing-box ходит в петлевой переходник перед ним; переходник закрыт вместе с сеансом.
     * Сервер недоступен — клиент выходит сам, поэтому готовность ждётся по ответу SOCKS5, а не по открытому порту.
     */
    private fun slipstreamSidecar(profile: ServerProfile, ports: DynamicPortAllocator): Sidecar {
        val exe = Platform.bundledSlipstream() ?: error("Клиент Slipstream не входит в эту сборку Hydra — выберите другой сервер")
        return ru.gidravpn.hydra.desktop.core.slipstreamSidecar(profile, exe, ports.next(), ports.next()) { runner.attachInProcess(it) }.first
    }

    // ----- 0.8.6: вкладка WDTT -----

    /** Сохранён ли гость VK Teams: клиент держит креды гостя в файле кэша ([WdttArgs.CACHE_FILE_NAME]) около 8 часов. */
    fun wdttGuestSaved(): Boolean = File(Platform.dataDir, WdttArgs.CACHE_FILE_NAME).exists()

    fun resetWdttGuest() {
        if (File(Platform.dataDir, WdttArgs.CACHE_FILE_NAME).delete()) appendLog("WDTT: гость VK Teams сброшен — при следующем подключении клиент зарегистрирует нового")
    }

    /**
     * «Подключить / Отключить» вкладки WDTT: тот же туннель, что и с Главной ([connect] с выбранным сервером WDTT).
     * Гостя VK Teams регистрирует сам клиент, от пользователя нужна только ссылка qwdtt://.
     */
    fun wdttToggle() {
        val st = _ui.value
        if (st.active || st.status == Status.STOPPING || st.blocked) return disconnect()
        if (teardownFailed || hasOwnedResources()) return toggle()
        val target = st.data.servers.firstOrNull { it.protocol == Protocol.WDTT && it.id == st.data.settings.selectedServerId }
            ?: return toast("Серверов WDTT нет — добавьте ссылку qwdtt:// на этой вкладке")
        select(target.id)
        connect()
    }

    /** Профиль «Обход DPI» (движок — `extra.engine`): движок как основной клиент, sing-box — мост от tun/прокси к его SOCKS5. */
    private fun byeDpiSidecar(profile: ServerProfile, ports: DynamicPortAllocator): Sidecar {
        val engine = DpiEngine.of(profile)
        val exe = Platform.bundledDpi(engine) ?: error("${engine.label} не входит в эту сборку Hydra — выберите другой сервер")
        val port = ports.next()
        val strategy = runCatching { JSONObject(profile.extra).optString("strategy") }.getOrDefault("")
        return Sidecar(engine.label, exe, DpiArgs.build(strategy, port, sni = _ui.value.data.settings.routing.routes.dpi.fakeSni, engine = engine), port, readyTimeoutMs = 8_000)
    }

    /** Узел маршрутизации на движке-подпроцессе: свой клиент на свободном порту, выход — socks на него. */
    private fun nodeSocks(p: ServerProfile, tag: String, extras: MutableList<Sidecar>, ports: DynamicPortAllocator): JSONObject? {
        if (p.protocol == Protocol.TRUSTTUNNEL) {
            // Обязательный узел нельзя молча заменить direct/proxy: ошибка подготовки отменяет весь запуск.
            check(trustTunnelAvailable) { "TrustTunnel не входит в эту сборку Hydra — выберите другой сервер" }
            val sc = trustTunnelFactory(p, ports.next())
            extras += sc
            return JSONObject().put("type", "socks").put("tag", tag).put("server", "127.0.0.1").put("server_port", sc.socksPort).put("version", "5")
        }
        return runCatching {
            val sc = when (p.protocol?.engine) {
                Engine.OPENFLUX -> openFluxSidecar(p, ports)
                Engine.OLCRTC -> olcRtcSidecar(p, ports)
                Engine.WDTT -> wdttSidecar(p, ports)
                Engine.SLIPSTREAM -> slipstreamSidecar(p, ports)
                else -> null
            } ?: return@runCatching null
            extras += sc
            JSONObject().put("type", "socks").put("tag", tag).put("server", "127.0.0.1").put("server_port", sc.socksPort).put("version", "5")
        }.getOrElse { appendLog("Маршрутизация: узел $tag не подготовлен — ${it.message}"); null }
    }

    /** План маршрутизации для подключения: правила по программам, группы, цепочки, ByeDPI. null — настроек нет. */
    private fun buildPlan(profile: ServerProfile, settings: DesktopSettings, extras: MutableList<Sidecar>, ports: DynamicPortAllocator, sessionId: Int): RoutePlan? {
        val cfg = settings.routing.routes
        if (cfg.rules.isEmpty() && cfg.groups.isEmpty() && !cfg.dpi.enabled && viaOf(profile) == null) return null
        val servers = _ui.value.data.servers
        val nodeOutbound = { p: ServerProfile, tag: String ->
            if (p.protocol?.engine == Engine.SINGBOX) SingBoxConfigBuilder.nodeOutbound(p, tag) else nodeSocks(p, tag, extras, ports)
        }
        var plan = desktopRoutePlan(cfg, profile, servers, nodeOutbound)
        if (plan.needsDpi) {
            val exe = Platform.bundledDpi(plan.dpi.engine)
            if (exe == null) {
                appendLog("${plan.dpi.engine.label}: в этой сборке нет движка обхода DPI — продолжаем без обхода DPI")
                plan = plan.withoutDpi()
            } else if (runCatching { ServerSocket(plan.dpi.port, 1, InetAddress.getByName("127.0.0.1")).close() }.isFailure) {
                // Порт занят (вторая копия Hydra, другая программа): подключение лучше, чем ошибка из-за необязательного обхода.
                appendLog("${plan.dpi.engine.label}: порт ${plan.dpi.port} занят — продолжаем без обхода DPI")
                plan = plan.withoutDpi()
            } else {
                extras += Sidecar(plan.dpi.engine.label, exe, DpiArgs.build(plan.dpi.strategy, plan.dpi.port, sni = plan.dpi.fakeSni, engine = plan.dpi.engine), plan.dpi.port, readyTimeoutMs = 8_000)
            }
        }
        if (plan.needsTgWs) {
            // Два независимых локальных входа: MTProto для ссылки tg://proxy и SOCKS5 для tg://socks и маршрута sing-box.
            val tg = ru.gidravpn.hydra.data.tgws.TgWsProxy(log = { appendLog(it) }, cf = plan.tgws)
            val runtime = startTgWsRuntime(tg, RouteTarget.TGWS_PORT, RouteTarget.TGWS_MT_PORT) { appendLog(it) }
            _ui.update { if (session != sessionId) it else it.copy(telegramProxy = runtime) }
            if (runtime.tgWsSocksPort == null) {
                tg.stop()
                plan = plan.withoutTgWs()
            } else {
                runner.attachInProcess(tg)
            }
        }
        return plan
    }

    // ------------------------------------------------------------------ обход DPI и маршрутизация (0.7.13)
    fun updateRoutes(block: (RouteConfig) -> RouteConfig) = updateRouting { it.copy(routes = block(it.routes)) }
    fun setDpi(block: (DpiSettings) -> DpiSettings) = updateRoutes { it.copy(dpi = block(it.dpi)) }

    /** Настройки zapret2 (0.8.6); применяются при следующем запуске winws2. */
    fun updateZapret2(block: (Zapret2Settings) -> Zapret2Settings) = updatePacket(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2, block)

    /** Настройки пакетного движка (0.8.6-b2): zapret — своя копия настроек, те же пресеты по имени. */
    fun updatePacket(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine, block: (Zapret2Settings) -> Zapret2Settings) = updateSettings { s ->
        when (engine) {
            ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET -> s.copy(zapret = block(s.zapret))
            ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2 -> s.copy(zapret2 = block(s.zapret2))
        }
    }

    /**
     * Смена движка в списке «Движок» вкладки «Обход DPI» (0.8.6-b2): `zapret`, `zapret2` — пакетный движок (своя копия
     * настроек), иначе — прокси-движок профиля «Обход DPI» (ByeDPI / SpoofDPI). У прокси-движков разные аргументы, поэтому
     * при смене прокси-движка стратегия заменяется на его стандартную (как в 0.8.6); если же движок тот же — стратегия
     * и включённость обхода сохраняются (пользователь мог просто посмотреть пакетный движок).
     */
    fun setDpiEngine(id: String) {
        val packet = ru.gidravpn.hydra.desktop.core.ZapretEngine.entries.firstOrNull { it.id == id.trim().lowercase() }
        if (packet != null) return updateSettings { it.copy(dpiEngine = packet.id) }
        // Прокси-движок; неизвестное значение — как ByeDPI ([DpiEngine.fromId]).
        val proxy = DpiEngine.fromId(id)
        updateSettings { s ->
            val dpi = s.routing.routes.dpi
            s.copy(dpiEngine = proxy.id, routing = s.routing.copy(routes = s.routing.routes.copy(
                dpi = if (dpi.engine == proxy) dpi else dpi.copy(engine = proxy, strategy = DpiStrategies.defaultFor(proxy)))))
        }
    }

    /** Выбрать в списке движок профиля «Обход DPI» (ByeDPI / SpoofDPI). */
    fun showProxyEngine(engine: DpiEngine) = setDpiEngine(engine.id)
    /** Настройки подбора стратегии (0.7.15). */
    fun setProbe(block: (ru.gidravpn.hydra.data.dpi.DpiProbeSettings) -> ru.gidravpn.hydra.data.dpi.DpiProbeSettings) = setDpi { it.copy(probe = block(it.probe)) }

    /** Передать Telegram фактически работающий локальный прокси: MTProto, если он поднялся, иначе SOCKS5/ByeDPI. */
    fun telegramProxyPort(): Int? = _ui.value.telegramProxy.endpointPort
    /** TG WS — MTProto-прокси (`tg://proxy` с секретом), SOCKS5 и ByeDPI — `tg://socks`. */
    fun telegramProxyLink(port: Int): String {
        val state = _ui.value.telegramProxy
        return if (state.tgWsMtPort == port) ru.gidravpn.hydra.data.tgws.TgWsProxy.mtProxyLink(port)
        else ru.gidravpn.hydra.data.tgws.TgWsProxy.socksLink(port)
    }

    fun openTelegramProxy(port: Int? = telegramProxyPort()) {
        if (port == null) return toast("Локальный прокси сейчас не запущен — подключитесь к VPN с включённым TG WS или обходом DPI")
        val ok = runCatching {
            java.awt.Desktop.getDesktop().browse(java.net.URI(telegramProxyLink(port)))
        }.isSuccess
        if (!ok) toast("Не удалось открыть Telegram: он не установлен или не принимает ссылки tg://")
    }
    fun addRouteRule(r: RouteRule) = updateRoutes { it.copy(rules = (it.rules + r).distinct().take(Rules.MAX_RULES)) }
    fun removeRouteRule(r: RouteRule) = updateRoutes { it.copy(rules = it.rules - r) }
    fun addRouteGroup(g: RouteGroup) = updateRoutes { it.copy(groups = it.groups.filterNot { x -> x.tag == g.tag } + g) }
    fun removeRouteGroup(g: RouteGroup) = updateRoutes { it.copy(groups = it.groups - g) }
    fun setGeo(block: (GeoSettings) -> GeoSettings) = updateRouting { it.copy(geo = block(it.geo)) }

    /** «Пустить этот сервер через …»: `dpi`, `node-<id>` или null. */
    fun setServerVia(server: ServerProfile, via: String?) = mutate { s ->
        s.copy(servers = s.servers.map { if (it.id == server.id) withVia(it, via) else it })
    }

    /** Профиль «Обход DPI» (без VPN): трафик выходит напрямую, но «порезанным» движком [engine] (по умолчанию — выбранным в настройках). */
    fun addByeDpiProfile(strategy: String, engine: DpiEngine = _ui.value.data.settings.routing.routes.dpi.engine) {
        mutate { s ->
            val p = ByeDpiLink.profile("Обход DPI", strategy, engine).copy(id = nextId(s.servers.map { it.id }))
            s.copy(servers = s.servers + p)
        }
        toast("Добавлен профиль «Обход DPI»")
    }

    /** Применить найденную стратегию: она станет стратегией обхода «напрямую», сам обход включится. [engine] — движок, на котором она найдена; он же выбирается в списке «Движок» (0.8.6-b2). */
    fun useDpiStrategy(strategy: String, engine: DpiEngine = dpiProbe.value.engine) = updateSettings { s ->
        val routes = s.routing.routes
        s.copy(dpiEngine = engine.id, routing = s.routing.copy(routes = routes.copy(dpi = routes.dpi.copy(enabled = true, engine = engine, strategy = strategy))))
    }

    /**
     * Пресет «Заблокированное в РФ → обход DPI»: правила geosite/geoip набора ru-blocked на выход «dpi» и включённый обход.
     * Наборы есть только у runetfreedom — добавляются как свои источники geo-баз и скачиваются сразу.
     */
    fun applyBlockedRuPreset() {
        val src = GeoSources.RUNETFREEDOM
        updateRouting { r ->
            r.copy(
                routes = r.routes.copy(
                    dpi = r.routes.dpi.copy(enabled = true),
                    rules = (r.routes.rules + listOf(
                        RouteRule(RouteKind.GEOSITE, "ru-blocked", RouteTarget.DPI),
                        RouteRule(RouteKind.GEOIP, "ru-blocked", RouteTarget.DPI),
                    )).distinct(),
                ),
                geo = r.geo.copy(custom = r.geo.custom.filterNot { it.name == "ru-blocked" } + listOf(
                    CustomGeoSource(GeoKind.SITE, "ru-blocked", src.site[0].replace("{name}", "ru-blocked")),
                    CustomGeoSource(GeoKind.IP, "ru-blocked", src.ip[0].replace("{name}", "ru-blocked")),
                )),
            )
        }
        updateGeo(manual = true)
    }

    /** Пресет «Telegram через WebSocket» (0.7.14): подсети Telegram → выход «tgws»; повторное нажатие снимает. */
    /** TG WS через Cloudflare (0.8.5): домен CfProxy и домены своих Worker'ов. */
    fun setTgWsCloudflare(cf: ru.gidravpn.hydra.data.tgws.TgWsCloudflare) = updateRoutes { it.copy(tgws = cf) }

    fun toggleTgWsPreset() {
        val rules = ru.gidravpn.hydra.data.tgws.TgWsPreset.rules()
        updateRoutes { c ->
            if (ru.gidravpn.hydra.data.tgws.TgWsPreset.isApplied(c.rules)) c.copy(rules = c.rules - rules.toSet())
            else c.copy(rules = (c.rules + rules).distinct().take(Rules.MAX_RULES))
        }
        if (_ui.value.active) reconnectSoon("TG WS: применение локальных MTProto и SOCKS5…")
    }

    fun rollbackGeo(kind: GeoKind, name: String) {
        Platform.geoStore.rollback(kind, name)
        _ui.update { it.copy(geoTick = it.geoTick + 1) }
        if (_ui.value.active) reconnectSoon("Geo-базы изменены — переподключение")
    }

    fun removeGeo(kind: GeoKind, name: String) {
        Platform.geoStore.remove(kind, name)
        _ui.update { it.copy(geoTick = it.geoTick + 1) }
        if (_ui.value.active) reconnectSoon("Geo-базы изменены — переподключение")
    }

    val dpiProbe = MutableStateFlow(DpiProbeUi())
    private var probeJob: kotlinx.coroutines.Job? = null

    /** Запуск движка обхода DPI с точными аргументами для проверки; бросает, если не поднялся. */
    private fun startCiadpi(name: String, exe: File, args: List<String>, port: Int): AutoCloseable {
        val p = ProcessBuilder(listOf(exe.absolutePath) + args).redirectErrorStream(true).start()
        Thread { runCatching { p.inputStream.readAllBytes() } }.apply { isDaemon = true }.start()   // не даём заполниться буферу вывода
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            check(p.isAlive) { "$name завершился при запуске" }
            if (runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess) {
                return AutoCloseable {
                    p.destroy()
                    if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
                }
            }
            Thread.sleep(100)
        }
        p.destroyForcibly()
        error("$name: порт $port не открылся")
    }

    /**
     * Мастер подбора обхода: [groups] — что разблокировать (ключи [DpiStrategies.SITES]), [extraSite] — свой сайт,
     * [level] — уровень скана (blockcheck2 `SCANLEVEL`, 0.8.6): быстро — первые [DpiProbe.QUICK], стандартно — все готовые,
     * принудительно — все со сканом TTL и без остановки на первой удаче; [protocol] — как обращаться к сайтам.
     */
    fun probeDpi(extraSite: String, level: ru.gidravpn.hydra.data.dpi.DpiScanLevel, protocol: DpiProbe.Protocol, groupsOverride: Set<String>? = null) {
        if (probeJob?.isActive == true) return
        val dpi = _ui.value.data.settings.routing.routes.dpi
        val exe = Platform.bundledDpi(dpi.engine) ?: return toast("${dpi.engine.label} не входит в эту сборку Hydra")
        probeJob = scope.launch(Dispatchers.IO) {
            // Списки и стратегии — из настроек подбора (0.7.15): встроенные и свои списки доменов, свой список стратегий.
            val ps = if (groupsOverride != null) dpi.probe.copy(groups = groupsOverride) else dpi.probe
            val sites = LinkedHashMap(ps.selectedSites())
            extraSite.trim().takeIf { it.isNotEmpty() }?.let { sites["custom"] = listOf(it) }
            if (sites.isEmpty()) sites["general"] = DpiStrategies.SITES.getValue("general")
            val own = ps.strategyLines().takeIf { ps.customStrategiesOn && it.isNotEmpty() }
            val list = own ?: DpiStrategies.list(dpi.engine, level)
            dpiProbe.value = DpiProbeUi(running = true, total = list.size, engine = dpi.engine)
            val port = DynamicPortAllocator(_ui.value.data.settings).next()
            try {
                val res = DpiProbe.run(list, sites, port,
                    timeoutMs = ps.timeoutSec * 1000, concurrency = ps.parallel, requests = ps.requests, delayMs = ps.delaySec * 1000L, sni = dpi.fakeSni,
                    engine = dpi.engine, level = level, protocol = protocol, cleanHost = ps.cleanHost,
                    start = { args -> startCiadpi(dpi.engine.label, exe, args, port) },
                    onBaseline = { b -> dpiProbe.update { it.copy(baseline = b) } },
                    // Копим все результаты, а не только тройку лучших: в окне их можно просмотреть целиком.
                    onResult = { i, n, r -> dpiProbe.update { it.copy(done = i, total = n, results = (it.results + r).sortedByDescending { x -> x.ratio }) } },
                    // Диагноз (0.8.6, логика blockcheck2): DNS, HTTP-редирект, TLS 1.2/1.3, блокировка по IP, неразрешающиеся домены, подмена IP.
                    onDiagnosed = { d -> dpiProbe.update { it.copy(
                        ipBlocked = d.ipBlocked, unresolved = d.unresolved, dnsHijack = d.dnsHijack, dnsMismatch = d.dnsMismatch, httpRedirect = d.httpRedirect,
                        ipSubstituted = d.ipSubstituted, sniBlock = d.sniBlock, tls12Opens = d.tls12Opens, tls13Opens = d.tls13Opens,
                        cleanUnavailable = d.cleanUnavailable, unavailable = d.unavailable,
                        // Движок не запустился — это не «сайты закрыты».
                        error = d.engineFailed?.let { e -> "Движок обхода DPI не запустился, сайты не проверялись: $e" } ?: it.error,
                    ) } })
                dpiProbe.update { it.copy(running = false, finished = true, results = res) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                dpiProbe.value = DpiProbeUi(error = e.message ?: e.javaClass.simpleName, engine = dpi.engine)
            }
        }
    }

    fun cancelProbe() { probeJob?.cancel(); dpiProbe.value = DpiProbeUi() }

    /** Пауза после готовности пакетного движка: WinDivert уже перехватывает, но первому запросу нужно «устаканиться». */
    private val packetSettleMs = 400L

    /**
     * Мастер подбора для пакетного движка (0.8.6-b2): по очереди запускает каждую стратегию-кандидата (`winws` / `winws2`),
     * проверяет выбранные сайты напрямую — без прокси: движок правит пакеты самого запроса Hydra, как и трафик остальных
     * программ, — и останавливает. Сначала — «без обхода»: если всё и так открывается (кроме уровня «принудительно»),
     * перебирать нечего. Как blockcheck / blockcheck2, останавливается на первой стратегии, открывающей всё.
     * Нужны права администратора; TUN и уже работающий движок делают результат бессмысленным — подбор не начинается.
     */
    fun probePacket(
        engine: ru.gidravpn.hydra.desktop.core.ZapretEngine, extraSite: String, level: ru.gidravpn.hydra.data.dpi.DpiScanLevel, protocol: DpiProbe.Protocol,
        /** Группы сайтов, отмеченные в окне (Hydra Classic); null — выбранные в настройках подбора. */
        groupsOverride: Set<String>? = null,
    ) {
        if (probeJob?.isActive == true) return
        val name = engine.title
        val exe = Platform.bundledWinWs(engine) ?: return toast("$name не входит в эту сборку Hydra")
        if (!isElevated) return toast("Для подбора стратегий $name Hydra должна быть запущена от имени администратора")
        if (winWs2 != null) return toast("Остановите ${_ui.value.packetEngine.title}: он уже режет и подменяет пакеты, любая стратегия покажется рабочей")
        if (_ui.value.active && _ui.value.operationalSettings?.mode == ConnectionMode.TUN) return toast("Отключите Hydra: в режиме TUN проверка пойдёт через VPN")
        val ps0 = _ui.value.data.settings.routing.routes.dpi.probe
        val ps = if (groupsOverride != null) ps0.copy(groups = groupsOverride) else ps0
        val force = level == ru.gidravpn.hydra.data.dpi.DpiScanLevel.FORCE
        probeJob = scope.launch(Dispatchers.IO) {
            val sites = LinkedHashMap(ps.selectedSites())
            extraSite.trim().takeIf { it.isNotEmpty() }?.let { sites["custom"] = listOf(it) }
            if (sites.isEmpty()) sites["general"] = DpiStrategies.SITES.getValue("general")
            val list = ru.gidravpn.hydra.desktop.core.PacketWizard.candidates(engine, quick = level == ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK)
            val timeoutMs = ps.timeoutSec * 1000
            val diag: (DpiProbe.Diagnostics) -> Unit = { d -> dpiProbe.update { it.copy(
                ipBlocked = d.ipBlocked, unresolved = d.unresolved, dnsHijack = d.dnsHijack, dnsMismatch = d.dnsMismatch, httpRedirect = d.httpRedirect,
                ipSubstituted = d.ipSubstituted, sniBlock = d.sniBlock, tls12Opens = d.tls12Opens, tls13Opens = d.tls13Opens,
                cleanUnavailable = d.cleanUnavailable, unavailable = d.unavailable,
            ) } }
            dpiProbe.value = DpiProbeUi(running = true, total = list.size, packetEngine = engine)
            try {
                val base = DpiProbe.measureDirect("", sites, timeoutMs * 2, ps.parallel, ps.requests, protocol)
                dpiProbe.update { it.copy(baseline = base.result) }
                // Диагноз без обхода (0.8.6-b2, как в мастере ByeDPI / SpoofDPI): DNS, HTTP-редирект, TLS 1.2/1.3, подмена IP — движка сейчас нет.
                if (!DpiProbe.supports(protocol)) {
                    diag(DpiProbe.Diagnostics(unavailable = DpiProbe.unavailable + protocol))
                    dpiProbe.update { it.copy(running = false, finished = true) }
                    return@launch
                }
                diag(DpiProbe.diagnoseDirect(sites, base, timeoutMs, ps.cleanHost))
                // blockcheck2: если домены не разрешаются, перебирать стратегии бессмысленно — «no reason to continue».
                val allUnresolved = base.result.total > 0 && base.outcomes.values.isNotEmpty() && base.outcomes.values.all { it == DpiProbe.Outcome.UNRESOLVED }
                val bare = !force && base.result.total > 0 && base.result.ok == base.result.total
                if (allUnresolved || bare) {
                    if (allUnresolved) diag(DpiProbe.Diagnostics(unresolved = sites.keys.toSet(), unavailable = DpiProbe.unavailable))
                    dpiProbe.update { it.copy(running = false, finished = true) }
                    return@launch
                }
                var full = false
                val results = mutableListOf<DpiProbe.Result>()
                val notStarted = mutableListOf<Pair<String, String>>()
                for ((i, cand) in list.withIndex()) {
                    // Между кандидатами мог начаться сеанс TUN или пользовательский запуск движка — тогда результат ничего не значит.
                    if (_ui.value.active && _ui.value.operationalSettings?.mode == ConnectionMode.TUN) {
                        dpiProbe.update { it.copy(error = "Hydra подключилась в режиме TUN — подбор остановлен: проверка шла бы через VPN") }
                        break
                    }
                    // Блокировка — на время одного кандидата: подключение в режиме TUN ждёт не дольше его проверки.
                    val r = zapret2Lock.withLock {
                        val other = winWs2
                        if (other != null) {
                            dpiProbe.update { it.copy(error = "${_ui.value.packetEngine.title} запущен — подбор остановлен") }
                            null
                        } else startAndMeasure(engine, exe, cand, sites, timeoutMs, ps, protocol)
                    }
                    // Движок не поднялся — это не «сайты закрыты»: кандидат не проверен.
                    if (r != null && r.notStarted != null) { notStarted += cand.title to r.notStarted!!; continue }
                    val res = r?.result ?: break
                    results += res
                    dpiProbe.update { it.copy(done = i + 1, total = list.size, results = (it.results + res).sortedByDescending { x -> x.ratio }) }
                    if (!force && res.total > 0 && res.ok == res.total) { full = true; dpiProbe.update { it.copy(total = i + 1) }; break }
                    kotlinx.coroutines.delay(ps.delaySec * 1000L)
                }
                if (notStarted.isNotEmpty()) appendLog("Hydra: $name — не запущены кандидаты: " + notStarted.joinToString { "«${it.first}» (${it.second})" })
                if (!full && results.isEmpty() && notStarted.size == list.size) {
                    dpiProbe.update { it.copy(error = "$name не запустился ни с одной стратегией: ${notStarted.firstOrNull()?.second ?: "неизвестно"}") }
                    return@launch
                }
                if (full) appendLog("Hydra: $name — найдена стратегия, открывающая всё, остальные кандидаты не проверялись")
                // Группы, не открывшиеся ни с одной стратегией: блокировка по IP или домены не разрешаются (движка сейчас нет).
                val failed = sites.keys.filter { g -> (base.result.groups + results.flatMap { it.groups }).none { it.name == g && it.ok > 0 } }
                val (ipBlocked, unresolvedGroups) = DpiProbe.diagnoseDirectFailed(failed.toSet(), sites, timeoutMs)
                diag(DpiProbe.Diagnostics(ipBlocked = ipBlocked, unresolved = unresolvedGroups, unavailable = DpiProbe.unavailable))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                dpiProbe.value = DpiProbeUi(error = e.message ?: e.javaClass.simpleName, packetEngine = engine)
                return@launch
            }
            dpiProbe.update { it.copy(running = false, finished = true) }
        }
    }

    /** Итог кандидата пакетного движка: либо [result], либо движок не поднялся — тогда [notStarted] с причиной. */
    private class PacketAttempt(val result: DpiProbe.Result? = null, val notStarted: String? = null)

    /** Один кандидат: запуск пакетного движка (под [zapret2Lock]), проверка сайтов напрямую, остановка. */
    private suspend fun startAndMeasure(
        engine: ru.gidravpn.hydra.desktop.core.ZapretEngine, exe: File, cand: ru.gidravpn.hydra.desktop.core.PacketWizard.Candidate,
        sites: Map<String, List<String>>, timeoutMs: Int, ps: ru.gidravpn.hydra.data.dpi.DpiProbeSettings, protocol: DpiProbe.Protocol,
    ): PacketAttempt {
        val built = Zapret2Args.build(engine, Zapret2Settings(Zapret2Preset.CUSTOM, cand.strategy))
        built.error?.let { return PacketAttempt(notStarted = it) }
        val runner = WinWs2Runner(exe, ::appendLog, ::onWinWs2Exit)
        val started = runner.start(built.args)
        if (started != null) {
            appendLog("Hydra: ${engine.title}: кандидат «${cand.title}» не запущен: $started")
            return PacketAttempt(notStarted = started)
        }
        try {
            kotlinx.coroutines.delay(packetSettleMs)
            return PacketAttempt(DpiProbe.measureDirect(cand.strategy, sites, timeoutMs, ps.parallel, ps.requests, protocol).result)
        } finally {
            runCatching { runner.stop() }
        }
    }

    /**
     * «Использовать» для результата пакетного движка: стратегия сохраняется как «Своя» для [engine], движок [engine]
     * выбирается в списке «Движок». Запуск — отдельной кнопкой (нужны права администратора).
     */
    fun usePacketStrategy(strategy: String, engine: ru.gidravpn.hydra.desktop.core.ZapretEngine = dpiProbe.value.packetEngine ?: packetEngine) {
        val custom = Zapret2Preset.CUSTOM
        updateSettings { s -> s.copy(
            dpiEngine = engine.id,
            zapret = if (engine == ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET) s.zapret.copy(preset = custom, custom = strategy) else s.zapret,
            zapret2 = if (engine == ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2) s.zapret2.copy(preset = custom, custom = strategy) else s.zapret2,
        ) }
        toast("Стратегия сохранена для ${engine.title} как «Своя» — нажмите «Запустить»")
    }

    // ------------------------------------------------------------------ geo-базы (0.7.13)
    @Volatile private var geoBusy = false

    /** Какие базы нужны сейчас: страны режима geo, правила «страна → выход», дополнительные наборы и свои источники. */
    fun geoWanted(r: RoutingSettings): List<Pair<GeoKind, String>> {
        val out = linkedSetOf<Pair<GeoKind, String>>()
        if (r.geoMode != GeoRoutingMode.OFF) r.geoCountries.forEach { cc ->
            out += GeoKind.IP to cc
            val bundledSite = Platform.geoDir()?.let { File(it, "geosite/$cc.srs").isFile } == true
            if (bundledSite || Platform.geoStore.resolve(GeoKind.SITE, cc) != null) out += GeoKind.SITE to cc
        }
        r.routes.rules.forEach {
            when (it.kind) {
                RouteKind.GEOIP -> out += GeoKind.IP to it.value.trim().lowercase()
                RouteKind.GEOSITE -> out += GeoKind.SITE to it.value.trim().lowercase()
                else -> Unit
            }
        }
        r.geo.extraIp.forEach { out += GeoKind.IP to it }
        r.geo.extraSite.forEach { out += GeoKind.SITE to it }
        r.geo.custom.forEach { out += it.kind to it.name }
        return out.filter { it.second.isNotBlank() }
    }

    /**
     * Обновить geo-базы. [manual] — по кнопке (всегда, с сообщением); иначе по расписанию (только если пора и включено).
     * При включённом режиме «прокси» качает через локальный HTTP-вход — так работает и там, где GitHub закрыт, а сервер доступен.
     */
    fun updateGeo(manual: Boolean) {
        if (geoBusy) return
        val st = _ui.value.data.settings
        val g = st.routing.geo
        val store = Platform.geoStore
        if (!manual && (!g.autoUpdate || System.currentTimeMillis() - store.lastChecked() < g.intervalHours * 3_600_000L)) return
        val wanted = geoWanted(st.routing)
        if (wanted.isEmpty()) { if (manual) toast("Нечего обновлять: включите geo-маршрутизацию или добавьте правила/наборы"); return }
        geoBusy = true
        scope.launch(Dispatchers.IO) {
            try {
                val viaProxy = if (_ui.value.status == Status.CONNECTED && st.mode == ConnectionMode.PROXY) st.proxyPort else 0
                val rep = GeoUpdater(store, JvmGeoHttp(viaProxy)).update(g, wanted) { appendLog(it) }
                appendLog("Geo-базы: обновлено ${rep.installed}, без изменений ${rep.unchanged}, ошибок ${rep.failed}")
                if (manual) toast("Geo-базы: +${rep.installed} / =${rep.unchanged} / ✕${rep.failed}")
                if (rep.installed > 0 && _ui.value.active) reconnectSoon("Geo-базы обновлены — переподключение")
                _ui.update { it.copy(geoTick = it.geoTick + 1) }
            } catch (e: Exception) {
                if (manual) toast("Geo-базы: ${e.message}")
            } finally { geoBusy = false }
        }
    }

    private val random = SecureRandom()

    private fun randomSecret(): String = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun randomPassword(): String {
        val abc = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..12).map { abc[random.nextInt(abc.length)] }.joinToString("")
    }

    private fun hostOf(url: String) = runCatching { java.net.URI(url).host }.getOrNull() ?: "Подписка"
}
