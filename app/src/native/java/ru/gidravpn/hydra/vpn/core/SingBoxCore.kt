package ru.gidravpn.hydra.vpn.core

import ru.gidravpn.hydra.vpn.VpnState

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import io.nekohasekai.libbox.AutoRedirectHandlerRef
import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.CommandStatus
import io.nekohasekai.libbox.InterfaceTypeOther
import io.nekohasekai.libbox.findConnectionOwner
import io.nekohasekai.libbox.setup
import io.nekohasekai.libbox.version
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptionsRef
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import ru.gidravpn.hydra.AppCtx
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.MtuPreset
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.repository.RoutingRepository
import ru.gidravpn.hydra.data.repository.SplitTunnelRepository
import ru.gidravpn.hydra.data.subscription.GeoAssets
import ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder

/**
 * Интеграция sing-box через libbox.aar (gomobile-биндинг experimental/libbox).
 *
 * Собрано против **libbox 1.14.6** (сигнатуры PlatformInterface сверены с
 * фактическим .aar). При обновлении .aar компилятор укажет расхождения —
 * реф. SagerNet/sing-box-for-android → PlatformInterfaceWrapper.
 */
class SingBoxCore : VpnCore {

    override val name = "sing-box ${version()}"
    private var sidecars: PreparedRoute? = null

    /** Внешняя RPC-команда остановки CommandServer; асинхронный core-death API в libbox 1.14 отсутствует. */
    override fun setDeathListener(listener: (reason: String) -> Unit) {
        SingBoxRuntime.onServiceClosed = listener
    }

    override fun start(
        tun: ParcelFileDescriptor,
        profile: ServerProfile,
        onLog: (String) -> Unit,
        onStats: (TrafficStats) -> Unit,
    ) {
        val ctx = AppCtx.appContext
        val split = ctx?.let { runBlocking { SplitTunnelRepository(it).settings.firstOrNull() } } ?: SplitTunnel()
        val opts = resolveRouting(ctx)
        val config = SingBoxConfigBuilder.build(
            profile, splitTunnel = split, dns = opts.dns, geoRouting = opts.geoRouting,
            mtu = opts.mtu, tlsFragment = opts.tlsFragment, hotspot = resolveHotspot(ctx), ipv6 = opts.ipv6,
            adBlockDomains = opts.adBlockDomains, dnsProxyPort = opts.dnsProxyPort,
        ).toString(2)
        VpnState.adBlockActive.value = opts.adBlockDomains != null || opts.dnsProxyPort != null
        onLog("sing-box: конфиг сгенерирован (${config.length} байт)")
        runConfig(tun, config, onLog, onStats, profile)
    }

    /**
     * Поднимает libbox с уже готовым JSON-конфигом, без привязки к [ServerProfile].
     * Используется мостом Xray → tun (см. `XrayCore` в nativeXrayReal): Xray сам
     * tun не обслуживает, поэтому sing-box берёт эту роль на себя — весь конфиг
     * тут состоит из tun-inbound + одного socks-outbound на локальный порт Xray.
     */
    internal fun runConfig(
        tun: ParcelFileDescriptor,
        config: String,
        onLog: (String) -> Unit,
        onStats: (TrafficStats) -> Unit,
        profile: ServerProfile? = null,
    ) {
        // Правила «что → через какой выход», цепочки и обход DPI (0.7.12): ByeDPI поднимается до ядра, останавливается в stop().
        val prepared = RoutePlanRuntime.prepare(AppCtx.appContext, config, profile, onLog)
        sidecars = prepared
        val config = prepared.config
        try {
        // libbox.setup вызывается один раз за процесс (idempotent guard в SingBoxRuntime)
        SingBoxRuntime.ensureSetup()

        // В libbox 1.14 CommandServer сам владеет сервисом и обслуживает
        // локального клиента статистики (см. SingBoxRuntime).
        val platform = HydraPlatformInterface(existingTun = tun, onLogLine = onLog)
        SingBoxRuntime.startService(config, platform, onLog)
        onLog("sing-box: сервис запущен")

        SingBoxRuntime.startStatsPolling(onStats, onLog)
        } catch (e: Throwable) {
            // ByeDPI и клиенты узлов уже запущены: без ядра они бесполезны и держали бы порты.
            prepared.stop()
            sidecars = null
            throw e
        }
    }

    override fun stop() {
        SingBoxRuntime.shutdown()
        SingBoxRuntime.onServiceClosed = null
        sidecars?.stop()
        sidecars = null
    }
}

/**
 * DNS-адрес и geoip-маршрутизация (Фаза 6c) — общие для native sing-box
 * ([SingBoxCore.start]) и Xray-моста (XrayCore.start в nativeXrayReal,
 * тот же пакет `ru.gidravpn.hydra.vpn.core`): в обоих случаях TUN и
 * `route.rules` держит sing-box, так что настройки одни и те же.
 */
internal data class RoutingOptions(
    val dns: DnsEndpoint?,
    val geoRouting: SingBoxConfigBuilder.GeoRouting?,
    val mtu: Int,
    val tlsFragment: TlsFragmentMode,
    /** IPv6 в туннеле (Ipv6Mode.ENABLE) — адрес tun в конфиге sing-box. */
    val ipv6: Boolean = false,
    /** Домены AdGuard DNS Filter, если включена блокировка рекламы; null — правил в конфиге нет. */
    val adBlockDomains: List<String>? = null,
    /**
     * Порт dnsproxy-сайдкара на петле («Полный фильтр (dnsproxy)», 0.8.7): тогда DNS приложений идёт
     * в него, а [adBlockDomains] — null (список применяет сайдкар, rule_set в конфиге не нужен).
     */
    val dnsProxyPort: Int? = null,
)

/** Список блокировки из assets → домены (см. AdGuardDnsFilter.parseShipped). Пустой/битый файл — null: блокировка не включится молча. */
internal fun loadAdBlockDomains(ctx: android.content.Context): List<String>? = runCatching {
    ctx.assets.open(ru.gidravpn.hydra.data.model.AdGuardDnsFilter.ASSET).bufferedReader().use { r ->
        ru.gidravpn.hydra.data.model.AdGuardDnsFilter.parseShipped(r.readText())
    }
}.getOrNull()?.takeIf { it.isNotEmpty() }

/** Хотспот-прокси (6f): null, если выключен или нет контекста. */
internal fun resolveHotspot(ctx: android.content.Context?): ru.gidravpn.hydra.data.model.HotspotSettings? =
    ctx?.let {
        runBlocking { ru.gidravpn.hydra.data.repository.HotspotRepository(it).settings.firstOrNull() }
    }?.let { ru.gidravpn.hydra.vpn.HotspotRuntime.validate(it) }

internal fun resolveRouting(ctx: android.content.Context?): RoutingOptions {
    if (ctx == null) return RoutingOptions(DnsEndpoint.doh("1.1.1.1"), null, MtuPreset.AUTO.value, TlsFragmentMode.OFF)
    val routing = RoutingRepository(ctx)
    return runBlocking {
        val geoMode = routing.geoRoutingMode.firstOrNull() ?: GeoRoutingMode.OFF
        RoutingOptions(
            dns = routing.resolveDns(),
            geoRouting = if (geoMode == GeoRoutingMode.OFF) null else SingBoxConfigBuilder.GeoRouting(
                mode = geoMode,
                countries = GeoAssets.resolve(ctx, routing.geoCountries.firstOrNull() ?: setOf("ru")),
            ),
            mtu = (routing.mtu.firstOrNull() ?: MtuPreset.AUTO).value,
            tlsFragment = routing.tlsFragment.firstOrNull() ?: TlsFragmentMode.OFF,
            ipv6 = routing.ipv6Mode.firstOrNull() == ru.gidravpn.hydra.data.model.Ipv6Mode.ENABLE,
            adBlockDomains = if (routing.dnsAdblock.firstOrNull() == true &&
                routing.adblockMode.firstOrNull() != ru.gidravpn.hydra.data.model.AdBlockMode.DNSPROXY) {
                loadAdBlockDomains(ctx).also { if (it == null) VpnState.log("Блокировка рекламы: список не читается из этой сборки — правила не добавлены") }
            } else null,
            // «Полный фильтр (dnsproxy)»: сайдкар уже запущен сервисом (порт в DnsProxyRuntime), список — в нём.
            dnsProxyPort = if (routing.dnsAdblock.firstOrNull() == true &&
                routing.adblockMode.firstOrNull() == ru.gidravpn.hydra.data.model.AdBlockMode.DNSPROXY) {
                ru.gidravpn.hydra.vpn.dns.DnsProxyRuntime.port
            } else null,
        )
    }
}

/**
 * Реализация PlatformInterface (libbox 1.14.x) поверх VpnService:
 *  - tun поднят сервисом заранее, openTun отдаёт его fd;
 *  - монитор дефолтного интерфейса — ConnectivityManager.NetworkCallback;
 *  - сокеты sing-box защищаются через autoDetectInterfaceControl → protect(): с 0.8.0-rc3 приложение
 *    может быть внутри своего туннеля (AppTunnelPolicy), исключение addDisallowedApplication — не всегда.
 */
class HydraPlatformInterface(
    private val existingTun: ParcelFileDescriptor,
    private val onLogLine: (String) -> Unit,
) : PlatformInterface {

    private val appContext get() = ru.gidravpn.hydra.AppCtx.appContext
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var monitorThread: HandlerThread? = null
    // Последняя реальная (не-VPN) сеть от монитора — через неё идёт local DNS.
    @Volatile private var underlyingNetwork: Network? = null
    // Б0 (0.8.2-b): монитор ещё не выбрал сеть (старт, окно смены сети) — берём текущую физическую, а не сеть процесса:
    // с 0.8.0-rc3 приложение может быть внутри своего туннеля, и запрос ушёл бы в петлю.
    private val localDns = HydraLocalDns {
        underlyingNetwork ?: appContext?.getSystemService(ConnectivityManager::class.java)?.let { PhysicalNetwork.pick(it) }
    }

    /** libbox запрашивает tun через openTun — отдаём дескриптор нашего VpnService. */
    override fun openTun(options: TunOptionsRef?): Int = existingTun.detachFd()

    /**
     * VpnService.protect(fd) на исходящие сокеты, если libbox сам его запросит.
     * На практике для VLESS/gRPC этот колбэк не вызывается ни разу (реальная
     * причина "no available network interface" была в getInterfaces() —
     * см. флаги ниже), но это официальный Android-механизм именно под эту
     * задачу, и он ничего не стоит держать реализованным на будущее/другие ядра.
     */
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        ru.gidravpn.hydra.vpn.SocketGuard.protect(fd)
    }

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    /** UID и пакеты владельца соединения для package_name-правил маршрутизации. */
    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val ctx = appContext
        if (ctx == null || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            return findConnectionOwner(
                ipProtocol, sourceAddress, sourcePort, destinationAddress, destinationPort,
            )
        }
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
            ?: error("ConnectivityManager недоступен")
        val uid = cm.getConnectionOwnerUid(
            ipProtocol,
            java.net.InetSocketAddress(sourceAddress, sourcePort),
            java.net.InetSocketAddress(destinationAddress, destinationPort),
        )
        if (uid == android.os.Process.INVALID_UID) error("владелец соединения не найден")
        val packages: List<String> = ctx.packageManager.getPackagesForUid(uid)?.asList().orEmpty()
        return ConnectionOwner(
            userId = uid,
            userName = packages.firstOrNull().orEmpty(),
            processPath = "",
            processPaths = emptyList(),
            androidPackageNames = packages,
        )
    }

    /**
     * Монитор дефолтного интерфейса через системный NetworkCallback.
     *
     * Колбэк регистрируется с явным Handler'ом на выделенном HandlerThread,
     * а не на внутреннем потоке ConnectivityManager по умолчанию: вызов
     * listener.updateDefaultInterface() внутри колбэка — это JNI-вызов в Go,
     * и на «чужом», не контролируемом нами потоке он воспроизводимо валил
     * процесс нативным SIGABRT (тумбстоун, поток ConnectivityThread) —
     * такой краш не перехватывается никаким try/catch/runCatching на
     * стороне Kotlin, так как это не JVM-исключение.
     */
    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        val ctx = appContext ?: run {
            onLogLine("sing-box: monitor интерфейса: нет AppCtx.appContext"); return
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: run {
            onLogLine("sing-box: monitor интерфейса: нет ConnectivityManager"); return
        }
        val thread = HandlerThread("Hydra-NetMonitor").apply { start() }
        monitorThread = thread
        val handler = android.os.Handler(thread.looper)
        // 0.7.9: на любое событие заново выбираем лучшую физическую сеть, а не берём ту, о
        // которой колбэк. Раньше обрабатывались только onAvailable/onLinkPropertiesChanged
        // конкретной сети: при уходе из Wi-Fi, когда мобильная уже была поднята («мобильный
        // интернет всегда активен»), onAvailable не приходил вовсе — sing-box оставался
        // привязан к исчезнувшему wlan0, и все новые соединения (в т.ч. мост к Xray) висели
        // до ручного переподключения. Плюс onLinkPropertiesChanged мобильной сети уводил
        // ядро с Wi-Fi на мобильную.
        // В момент onLost система ещё отдаёт уходящую сеть как основную, а следующего события
        // может и не быть (мобильная давно поднята) — поэтому потерянную сеть исключаем явно и
        // после каждого события перепроверяем выбор ещё дважды, когда состояние устоится.
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onEvent(cm, listener, handler, null)
            override fun onLost(network: Network) = onEvent(cm, listener, handler, network)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                onEvent(cm, listener, handler, null)
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) =
                onEvent(cm, listener, handler, null)
        }
        networkCallback = cb
        // registerDefaultNetworkCallback() у владельца VPN воспроизводимо репортит
        // собственный tun как "дефолтную сеть" (onAvailable сразу отдаёт LinkProperties
        // с interfaceName=tun0) — sing-box получает команду биндить исходящий сокет на
        // собственный туннель и падает с "no available network interface" на 100%
        // соединений. NET_CAPABILITY_NOT_VPN в запросе делает такое совпадение
        // структурно невозможным: подходит только реальная подложенная сеть (Wi-Fi/мобильная).
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { cm.registerNetworkCallback(request, cb, handler) }
            .onFailure { onLogLine("sing-box: monitor интерфейса: ошибка регистрации: ${it.message}") }
        // №9: registerNetworkCallback сообщает о сети лишь асинхронно, и первые доли
        // секунды sing-box работал без интерфейса ("no available network interface").
        // Отдаём текущую физическую сеть сразу, не дожидаясь колбэка.
        reevaluate(cm, listener)
    }

    /** Перепроверка выбора сети после события (см. [onEvent]); один токен — повторные события её переносят. */
    private val recheckToken = Any()

    private fun onEvent(cm: ConnectivityManager, listener: InterfaceUpdateListenerRef?, handler: android.os.Handler, lost: Network?) {
        reevaluate(cm, listener, lost)
        handler.removeCallbacksAndMessages(recheckToken)
        for (delayMs in longArrayOf(1_000, 3_000)) {
            handler.postAtTime({ reevaluate(cm, listener, lost) }, recheckToken, android.os.SystemClock.uptimeMillis() + delayMs)
        }
    }

    /** Последний интерфейс, о котором сообщили ядру: повторы не шлём (каждое сообщение сбрасывает соединения). */
    private var lastIface: String? = null
    private var lastIndex = -2

    /**
     * Выбрать лучшую физическую сеть и, если интерфейс сменился, сообщить ядру. Зовётся с потока
     * монитора и один раз синхронно при старте (№9) — отсюда @Synchronized.
     */
    @Synchronized
    private fun reevaluate(cm: ConnectivityManager, listener: InterfaceUpdateListenerRef?, lost: Network? = null) {
        val best = PhysicalNetwork.pick(cm, exclude = lost)
        if (best == null) {
            underlyingNetwork = null
            if (lastIface != "") {
                lastIface = ""; lastIndex = -1
                onLogLine("sing-box: физической сети нет — ждём появления")
                // Так же поступает SagerNet/sing-box-for-android: пустой интерфейс = «сети нет».
                runCatching { listener?.updateDefaultInterface("", -1, false, false) }
                    .onFailure { onLogLine("sing-box: notify: исключение: $it") }
            }
            return
        }
        notify(best, listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        val ctx = appContext ?: return
        networkCallback?.let { cb ->
            runCatching {
                ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            }
            networkCallback = null
        }
        monitorThread?.let { android.os.Handler(it.looper).removeCallbacksAndMessages(recheckToken) }
        monitorThread?.quitSafely()
        monitorThread = null
        underlyingNetwork = null
        synchronized(this) { lastIface = null; lastIndex = -2 }
    }

    private fun notify(network: Network, listener: InterfaceUpdateListenerRef?) {
        runCatching {
            val ctx = appContext ?: run { onLogLine("sing-box: notify: нет appContext"); return }
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
                ?: run { onLogLine("sing-box: notify: нет ConnectivityManager"); return }
            val lp = cm.getLinkProperties(network)
                ?: run { onLogLine("sing-box: notify: нет LinkProperties для $network"); return }
            val caps = cm.getNetworkCapabilities(network)
            val name = lp.interfaceName
                ?: run { onLogLine("sing-box: notify: нет interfaceName в $lp"); return }
            val index = java.net.NetworkInterface.getByName(name)?.index ?: 0
            val isMetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
            underlyingNetwork = network
            if (name == lastIface && index == lastIndex) return
            if (lastIface != null) onLogLine("sing-box: сеть сменилась → $name")
            lastIface = name
            lastIndex = index
            listener?.updateDefaultInterface(name, index, isMetered, false)
        }.onFailure { onLogLine("sing-box: notify: исключение: ${it}") }
    }

    /**
     * Перечисление системных сетевых интерфейсов для libbox.
     *
     * Вызывается синхронно из Go-кода sing-box через JNI-мост gomobile —
     * необработанное исключение здесь всплывает через границу JNI и валит
     * весь процесс (а не просто соединение), поэтому вся логика — под
     * runCatching, как и в остальных методах этого класса.
     */
    override fun getInterfaces(): NetworkInterfaceIterator? {
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { ni ->
                // Go net.Flags: Up=1, Broadcast=2, Loopback=4, PointToPoint=8,
                // Multicast=16, Running=32. Поле не заполнялось вовсе (оставалось 0
                // = "интерфейс не поднят") — вероятная причина, по которой sing-box
                // отбрасывал абсолютно все интерфейсы как непригодные.
                val flags = runCatching {
                    var f = 0
                    if (ni.isUp) f = f or 1 or 32
                    if (ni.isLoopback) f = f or 4
                    if (ni.isPointToPoint) f = f or 8
                    if (ni.supportsMulticast()) f = f or 16
                    f
                }.getOrDefault(0)
                // sing-box парсит каждую строку как netip.ParsePrefix("адрес/длина_маски").
                // Go явно отказывается парсить zone-id внутри префикса ("IPv6 zones cannot
                // be present in a prefix") — воспроизведено на link-local IPv6 rmnet_data0
                // вида "fe80::...%rmnet_data0" (hostAddress для scoped-адресов включает
                // "%zone" в Java) — обрезаем zone перед добавлением "/prefix".
                val addresses = runCatching {
                    ni.interfaceAddresses.mapNotNull { ia ->
                        val host = ia.address?.hostAddress
                            ?.substringBefore('%')
                            ?: return@mapNotNull null
                        "$host/${ia.networkPrefixLength}"
                    }
                }.getOrDefault(emptyList())
                networkInterfaceOf(
                    index = ni.index,
                    mtu = ni.mtu,
                    name = ni.name ?: "",
                    addresses = addresses,
                    flags = flags,
                    type = InterfaceTypeOther,
                    dnsServer = emptyList(),
                    dnsSearchDomain = emptyList(),
                    gateway = emptyList(),
                    metered = false,
                )
            }.let { networkInterfaceIteratorOf(it) }
        }.getOrElse { e ->
            onLogLine("sing-box: getInterfaces: ${e.message}")
            null
        }
    }

    /** Состояние Wi-Fi для маршрутизации policy-based (не используется). */
    override fun readWIFIState(): WIFIState = emptyWifiState()

    /** DNS-сервер `type: local` — на Android sing-box резолвит только через него (см. HydraLocalDns). */
    override fun localDNSTransport(): io.nekohasekai.libbox.LocalDNSTransport = localDns

    /** Уведомления ядра (например, об обновлении geodata) — в лог. */
    override fun sendNotification(notification: Notification?) {
        if (notification == null) return
        onLogLine("sing-box: [${notification.typeName}] ${notification.title}")
    }

    override fun cancelNotification(identifier: String, typeID: Int) {}

    // Neighbor/tailscale/bridge и платформенный shell в Hydra не используются.
    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {}
    override fun registerMyInterface(name: String) {}
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell(): Unit = error("платформенный shell не поддерживается Hydra")
    override fun openShellSession(
        user: PlatformUser?,
        command: String,
        environ: StringIterator?,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession? = error("платформенный shell не поддерживается Hydra")
    override fun lookupUser(username: String): PlatformUser =
        error("платформенный shell не поддерживается Hydra")
    override fun lookupSFTPServer(): String = error("SFTP не поддерживается Hydra")
    override fun readSystemSSHHostKey(): String = error("SSH host key не поддерживается Hydra")
    override fun tailscaleHostname(): String = android.os.Build.MODEL
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions?): BridgeSession? =
        error("платформенный bridge не поддерживается Hydra")

    /** Очистка кэша DNS — системный DNS-резолвер пересоздаётся при следующем запросе. */
    override fun clearDNSCache() {}

    // 0.8.6: три новых метода PlatformInterface форка hiddify-sing-box.

    override fun underAppStore(): Boolean = false

    /** Системные корневые сертификаты: пусто — ядро берёт собственное хранилище (как в исходном sing-box). */
    override fun systemCertificates(): StringIterator? = null

    /** Авто-редирект (Linux, nftables) на Android не используется — туннель открывает VpnService. */
    override fun usePlatformAutoRedirect(): Boolean = false

    override fun createAutoRedirect(options: ByteArray, handler: AutoRedirectHandlerRef?): AutoRedirectSession? =
        error("авто-редирект не поддерживается Hydra")
}
