package ru.gidravpn.hydra.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import ru.gidravpn.hydra.MainActivity
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.vpn.core.ConnectionState
import ru.gidravpn.hydra.vpn.core.CoreFactoryProvider
import ru.gidravpn.hydra.vpn.core.PhysicalNetwork
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import ru.gidravpn.hydra.vpn.core.VpnCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Основной туннель для всех движков (sing-box / Xray / amneziawg-go /
 * userspace-PPP: SSTP, L2TP). Поднимает tun-интерфейс и передаёт его
 * дескриптор в ядро, выбранное по протоколу профиля.
 *
 * Транспортные сокеты userspace-ядер (TLS для SSTP, UDP для L2TP)
 * выводятся из-под VPN-маршрутизации через [SocketGuard].
 */
class HydraVpnService : VpnService() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(ru.gidravpn.hydra.LocaleHelper.wrap(base))
    }

    // @Volatile: поля читаются и пишутся с разных потоков — корутины сервиса
    // живут на Dispatchers.IO (это пул, а не один поток), onStartCommand
    // приходит с главного, а колбэк смерти ядра (Фаза 7a) — вообще с потока
    // ядра (ридер SSTP/L2TP, JNI-поток sing-box, binder-поток :xray).
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var core: VpnCore? = null
    // Сырой fd tun-интерфейса, снятый ДО detachFd() (см. releaseTun()).
    @Volatile private var tunFd: Int = -1
    // dnsproxy-сайдкар «Полного фильтра» (0.8.7): запускается до establishTun() и живёт, пока туннель.
    // Один на сервис: новый connect() сначала останавливает прежний (stopDnsProxy()).
    @Volatile private var dnsProxy: ru.gidravpn.hydra.vpn.dns.DnsProxySidecar? = null
    private var connectJob: Job? = null
    // Держит уведомление в актуальном состоянии по мере роста трафика.
    private var notifJob: Job? = null
    // true — tun держится поднятым намеренно, как «чёрная дыра» (Kill Switch),
    // см. enterKillSwitch().
    @Volatile private var killSwitchBlocking = false
    // true — ERROR получен разрывом уже поднятого туннеля, а не неудачным
    // подключением: заголовок уведомления у этих случаев разный.
    @Volatile private var tunnelDropped = false
    // Попытка, чей туннель сейчас реально поднят; null — ничего не поднято.
    // Смерть ядра принимается только от неё (см. onCoreDied()).
    @Volatile private var liveAttempt: Attempt? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ----- Фаза 7b/7c: переподключение и смена сети -----
    // Цикл переподключения после разрыва (null — не идёт).
    @Volatile private var reconnectJob: Job? = null
    // Поколение живой сессии: reconnect наследует токен, явные connect/disconnect выдают новый.
    private val sessions = VpnSessionGuard()
    // Сервер последней попытки — его и поднимаем заново.
    @Volatile private var lastServerId: Long = -1
    // Сеть появилась/сменилась — будит цикл переподключения раньше бэкоффа.
    private val networkSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var netCallback: android.net.ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastUnderlying: android.net.Network? = null

    /**
     * Одна попытка подключения (Фаза 7a). Нужна, чтобы различить три случая,
     * которые иначе выглядят одинаково — «ядро сообщило, что умерло»:
     *  - умерло у живого туннеля  → гасим/блокируем, меняем состояние;
     *  - умерло прямо внутри `start()`, ещё до CONNECTED → это обычная ошибка
     *    подключения, её обрабатывает существующий catch в doConnect();
     *  - эхо уже проигравшей попытки (переключение сервера — это новый
     *    doConnect поверх старого) → трогать текущий туннель нельзя.
     */
    private class Attempt(val generation: Long) {
        @Volatile var died: String? = null
        val handled = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    companion object {
        const val ACTION_CONNECT = "ru.gidravpn.hydra.CONNECT"
        const val ACTION_DISCONNECT = "ru.gidravpn.hydra.DISCONNECT"
        const val EXTRA_SERVER_ID = "server_id"
        private const val CHANNEL_ID = "vpn_status"
        private const val NOTIF_ID = 1
    }

    override fun onCreate() {
super.onCreate()
        SocketGuard.attach(this)
        registerNetworkWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
ACTION_DISCONNECT -> { stopTunnel(); return START_NOT_STICKY }
            else -> {
                // Явное подключение пользователя отменяет идущий цикл переподключения.
                val generation = sessions.connect()
                reconnectJob?.cancel()
                reconnectJob = null
                val serverId = intent?.getLongExtra(EXTRA_SERVER_ID, -1) ?: -1
                // Фаза 7e: startForeground может отказать (на Android 12+ —
                // ForegroundServiceStartNotAllowedException, если сервис
                // подняли из фона без разрешённого повода). Голый вызов ронял
                // процесс; лучше честно отказаться от подключения.
                val foreground = runCatching {
                    startForeground(NOTIF_ID, buildNotification(ConnectionState.CONNECTING, "…"))
                }
                if (foreground.isFailure) {
                    VpnState.log("Ошибка: система не дала поднять сервис в foreground — " +
                        "${foreground.exceptionOrNull()?.javaClass?.simpleName}")
                    VpnState.state.value = ConnectionState.ERROR
                    stopSelf()
                    return START_NOT_STICKY
                }
                connect(serverId, generation)
            }
        }
        return START_STICKY
    }

    private fun connect(serverId: Long, generation: Long) {
        connectJob?.cancel()
        val stopping = stopJob   // быстрое «Отключить → Подключить»: сначала дорабатывает остановка, иначе она погасила бы новое ядро
        connectJob = scope.launch {
            stopping?.join()
            if (!sessions.isCurrent(generation)) return@launch
            doConnect(serverId, generation)
        }
    }

    /**
     * Попытки подключения идут строго по одной. `connectJob.cancel()` не прерывает уже идущий синхронный `vpnCore.start()`
     * (Xray до 10 с, SocksBridge/SSTP до 45 с), и раньше новая попытка стартовала параллельно со старой: проигравшая потом
     * гасила общие объекты победителя (SingBoxRuntime — глобальный) и занимала те же порты. Теперь новая ждёт, пока старая
     * доберётся до ensureActive() и сама приберёт за собой; отменённый ожидающий выходит сразу.
     */
    private val connectMutex = kotlinx.coroutines.sync.Mutex()

    private fun ensureCurrent(generation: Long) {
        if (!sessions.isCurrent(generation)) throw CancellationException("Подключение отменено новой сессией")
    }

    @Volatile private var stopJob: Job? = null

    private suspend fun doConnect(serverId: Long, generation: Long, reconnecting: Boolean = false): Boolean =
        connectMutex.withLock { doConnectLocked(serverId, generation, reconnecting) }

    private suspend fun doConnectLocked(serverId: Long, generation: Long, reconnecting: Boolean = false): Boolean {
        currentCoroutineContext().ensureActive()
        ensureCurrent(generation)
        // Переключение на другой сервер при уже активном соединении вызывает
        // connect() повторно — без явного гашения предыдущих core/tun они
        // просто перезаписываются полями ниже и утекают активными в фоне
// (соединение остаётся поднятым, невидимым для UI/disconnect).
        //
        // Переподключение (7b) — исключение: прежний tun может быть «чёрной дырой»
        // Kill Switch, и закрывать его до появления нового нельзя (окно утечки).
        if (!reconnecting) releaseTun() else {
            runCatching { core?.stop() }
            core = null
            // Аудит 0.8.7: прежнего ядра больше нет — до подъёма нового правила блокировки в tun нет.
            VpnState.onCoreStopped()
            // Сайдкар тоже пересоздаётся: новый порт, тот же список (см. startDnsProxyIfNeeded).
            stopDnsProxy()
        }
        val oldTun = if (reconnecting) tun else null
        val oldTunFd = if (reconnecting) tunFd else -1

        // fd/ядро держим в локальных переменных, пока попытка не подтверждена
        // активной, — иначе гонка с параллельным stopTunnel()/новым connect()
        // (оба просто отдельные scope.launch{} на Dispatchers.IO) может
        // записать их в поля класса уже ПОСЛЕ того, как отключение решило,
        // что core/tun пусты, и просто ничего не остановило. cancel() при этом
        // не прерывает уже идущий синхронный vpnCore.start() — отмена
        // проверяется явно через ensureActive() сразу после него.
        var newTun: ParcelFileDescriptor? = null
        var newTunFd = -1
        var newCore: VpnCore? = null
        val attempt = Attempt(generation)
        try {
            VpnState.state.value = if (reconnecting) ConnectionState.RECONNECTING else ConnectionState.CONNECTING
            val settings = ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
            // serverId < 0 — перезапуск системой по START_STICKY (intent == null):
            // поднимаем то же, что было, а не «Сервер #-1 не найден».
            val id = if (serverId >= 0) serverId else settings.lastServerId.firstOrNull() ?: -1
            val profile = ru.gidravpn.hydra.data.repository.ServerRepository(applicationContext).byId(id)
                ?: throw IllegalStateException("Сервер #$id не найден")

            VpnState.activeServer.value = profile
            VpnState.clearTelegramProxy()
            lastServerId = profile.id
            VpnState.log((if (reconnecting) "Переподключение к " else "Подключение к ") + "${profile.address}…")

            // Тумблеры ядер (0.6.22): выключенное ядро не поднимает туннель — проверяем ДО establish(),
            // чтобы не открывать tun впустую.
            val toggles = ru.gidravpn.hydra.data.repository.EngineRepository(applicationContext).toggles.firstOrNull()
                ?: ru.gidravpn.hydra.data.model.EngineToggles()
            if (toggles.isDisabled(profile.protocol, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE)) {
                throw IllegalStateException("ядро для ${profile.protocol?.displayName} выключено (Настройки → Туннель)")
            }
            val hotspot = ru.gidravpn.hydra.data.repository.HotspotRepository(applicationContext).settings.firstOrNull()
            if (HotspotRuntime.supports(profile, toggles)) hotspot?.let { HotspotRuntime.preflight(it) }
            // «Полный фильтр (dnsproxy)» (0.8.7): сайдкар поднимается ДО establishTun() — PPP-движкам нужен
            // его адрес уже в Builder.addDnsServer, sing-box — в dns-модуле конфига. Решение честное:
            // если движение не поддерживается или бинаря нет — сервис не стартует, статус скажет об этом.
            startDnsProxyIfNeeded(profile, toggles)
            newTun = establishTun(profile)
            // establish() мог ждать репозитории: disconnect за это время обязан остаться окончательным.
            currentCoroutineContext().ensureActive()
            ensureCurrent(generation)
            newTunFd = newTun.fd // снимаем ДО openTun()/detachFd() внутри vpnCore.start()
            if (reconnecting && (oldTun != null || oldTunFd >= 0)) {
                // Система уже заменила прежний интерфейс новым — прежний закрываем, а новый
                // сразу держим как «чёрную дыру»: если ядро не взлетит, утечки не будет.
                closeTun(oldTun, oldTunFd)
                tun = newTun
                tunFd = newTunFd
            }
            val vpnCore = CoreFactoryProvider.factory.create(profile)
            newCore = vpnCore
            VpnState.log("Ядро: ${vpnCore.name}")

            // Фаза 7a: слушатель ставится ДО start() — ядро может развалиться
            // уже внутри него (PPP не согласовался, :xray умер), и этот случай
            // должен попасть в общий catch ниже, а не потеряться.
            vpnCore.setDeathListener { reason -> onCoreDied(attempt, reason) }

            vpnCore.start(
                tun = newTun,
                profile = profile,
                onLog = { VpnState.log(it) },
                onStats = { VpnState.onTraffic(it) },
            )

            currentCoroutineContext().ensureActive()
            ensureCurrent(generation)
            // start() вернулся успешно, но ядро уже успело сообщить о смерти —
            // «поднятым» такой туннель считать нельзя.
            attempt.died?.let { throw IllegalStateException("ядро остановилось сразу после запуска: $it") }

            val committed = sessions.runIfCurrent(generation) {
                // Публикация CONNECTED атомарна с disconnect()/новым connect(): после смены
                // поколения старый start() уже не может объявить себя живой сессией.
                tun = newTun
                tunFd = newTunFd
                core = newCore
                // С этого момента onCoreDied() принимает смерть этой попытки.
                liveAttempt = attempt
                if (reconnecting) {
                    killSwitchBlocking = false
                    tunnelDropped = false
                }
                updateUnderlyingNetwork()
                VpnState.connectedSince.value = System.currentTimeMillis()
                VpnState.state.value = ConnectionState.CONNECTED
                VpnState.log("✓ Соединение установлено")
                updateNotification(ConnectionState.CONNECTED, profile.name)

                // StateFlow не эмитит одинаковые значения, так что при нулевом
                // трафике уведомление не перерисовывается впустую.
                notifJob?.cancel()
                notifJob = scope.launch {
                    VpnState.stats.collect { updateNotification(ConnectionState.CONNECTED, profile.name) }
                }
            }
            if (!committed) throw CancellationException("Подключение отменено новой сессией")
            // Плитка/автозагрузка берут отсюда сервер — в т.ч. когда в UI его явно
            // не выбирали (кнопка «Подключить» берёт первый из списка).
            settings.setLastServerId(profile.id)

            // Ядро могло умереть в окне между проверкой выше и `liveAttempt =
            // attempt`: тогда onCoreDied() отбросил событие как «эхо чужой
            // попытки», и без этой перепроверки туннель остался бы зомби.
            attempt.died?.let { handleCoreDeathLocked(attempt, it) }
            return true
        } catch (t: Throwable) {
            runCatching { newCore?.stop() }
            // Попытка не удалась: сайдкар «Полного фильтра» этому туннелю уже не нужен.
            stopDnsProxy()

            // Отмена (новый connect()/stopTunnel() уже победили гонку за эти же
            // локальные newTun/newCore) — не Kill Switch: закрываем свою половину
            // ресурсов как раньше и уходим, ничего не решая за победившую сторону.
            //
            // Ровно один из двух путей ниже, не оба: если vpnCore.start() успел
            // detachFd() тот же fd (сделает почти любое нативное ядро сразу
            // в openTun()), newTun больше им не владеет — close() на нём
            // безопасный no-op, а закрывать нужно raw fd через adoptFd().
            // Если же ядро упало РАНЬШЕ detachFd() (например, XrayCore на
            // таймауте bindService к процессу :xray) — newTun ещё владеет
            // дескриптором, и adoptFd() того же номера ПОСЛЕ newTun.close()
            // цепляет уже закрытый (и потенциально переиспользованный ядром
            // fd) номер — fdsan валит процесс SIGABRT
            // ("failed to exchange ownership... was expected to be unowned").
            if (t is CancellationException || !sessions.isCurrent(generation)) {
                // Старая попытка прибирает только свои локальные ресурсы. Kill Switch,
                // ERROR и reconnect от её имени создавать нельзя: disconnect/новая сессия уже победили.
                closeAttemptTun(newTun)
                if (t is CancellationException) throw t
                return false
            }

            // У DeadObjectException и части NPE сообщения нет — без имени класса
            // в логе оставалось неразбираемое «Ошибка: null».
            VpnState.log("Ошибка: ${t.message ?: t.javaClass.simpleName}")

// Переподключение (7b): неудачная попытка — не конец. Цикл сам решит, что
            // дальше; здесь только сохраняем «чёрную дыру» (Kill Switch) или закрываем новый tun.
            if (reconnecting) {
                val ks = runCatching {
                    ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
                        .killSwitch.firstOrNull()
                }.getOrNull() == true
                if (!sessions.runIfCurrent(generation) {
                    if (ks && newTun != null) {
                        tun = newTun; tunFd = newTunFd; core = null; killSwitchBlocking = true
                    } else if (newTun == null) {
                        // establish() не дошёл (сервер удалён, ядро выключено, сбой чтения настроек): прежний tun — «чёрная дыра»
                        // Kill Switch — остаётся как есть, иначе ссылка на него терялась, и трафик утекал напрямую до сборки мусора.
                    } else {
                        closeTun(newTun, newTunFd)
                        tun = null; tunFd = -1
                    }
                }) {
                    // Пока читались настройки, появилась новая сессия: старый failure ничего ей не навязывает.
                    closeAttemptTun(newTun)
                }
                return false
            }

            // Kill Switch: только если tun реально поднялся (establishTun()
            // успел отработать) — иначе блокировать нечем, ведём себя как раньше.
            val killSwitch = newTun != null && runCatching {
                ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
                    .killSwitch.firstOrNull()
            }.getOrNull() == true

            if (!sessions.runIfCurrent(generation) {
                if (killSwitch) {
                    enterKillSwitch(newTun, newTunFd, "тоннель не поднялся")
                } else {
                    closeOwnedTun(newTun)
                    VpnState.state.value = ConnectionState.ERROR
                    // Внутри critical section disconnect линеаризуется ДО следующего connect;
                    // если connect уже успел сменить generation, этот старый failure вообще не выполнится.
                    stopTunnel()
                }
            }) {
                closeAttemptTun(newTun)
            }
        }
        return false
    }

    /**
     * Закрывает PFD неудавшейся или устаревшей попытки и, если поля туннеля уже смотрели на него, сбрасывает их.
     * Переподключение публикует новый tun до start() (как «чёрную дыру» Kill Switch); после сбоя start() PFD
     * закрывался, а [tun]/[tunFd] продолжали указывать на закрытый номер — победившее отключение или новый connect()
     * брали его через adoptFd() и могли закрыть уже чужой дескриптор (0.8.5-rc1).
     */
    private fun closeAttemptTun(t: ParcelFileDescriptor?) {
        closeOwnedTun(t)
        if (t != null && tun === t) {
            tun = null
            tunFd = -1
        }
    }

    /** Закрывает только дескриптор, которым ещё владеет PFD. */
    private fun closeOwnedTun(t: ParcelFileDescriptor?) {
        if (t?.fileDescriptor?.valid() == true) runCatching { t.close() }
    }

    /**
     * Закрывает tun одним владельцем: PFD, пока он владеет fd, иначе сырой fd,
     * отданный ядру через detachFd(). Никогда не делает adoptFd() после close()
     * того же PFD — номер уже мог быть переиспользован другим подключением.
     */
    private fun closeTun(t: ParcelFileDescriptor?, fd: Int) {
        if (t?.fileDescriptor?.valid() == true) {
            runCatching { t.close() }
        } else if (fd >= 0) {
            runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
        }
    }

    /**
     * Kill Switch: держим tun поднятым как «чёрную дыру». 0.0.0.0/0 по-прежнему
     * маршрутизируется в этот fd (addRoute в establishTun), но ядро уже
     * остановлено и больше ничего туда не пишет/не читает — трафик молча
     * дропается вместо утечки в открытую сеть напрямую. Гасит это состояние
     * только явный ACTION_DISCONNECT (releaseTun()).
     *
     * Вызывается из двух мест: неудачное подключение (catch в doConnect) и,
     * с Фазы 7a, смерть ядра у уже поднятого туннеля (handleCoreDeath) —
     * до 7a разрыв живого соединения Kill Switch не защищал вообще.
     *
     * Честная оговорка: если ядро успело detachFd() СЕБЕ и упало уже ПОСЛЕ
     * этого (не до), сырой fd мог быть закрыт/переиспользован самим ядром при
     * крахе — в этом редком случае tun фактически не защищает, потому что
     * системе больше нечего держать поднятым. Не проверено на реальном
     * устройстве — см. CHANGELOG.
     */
    private fun enterKillSwitch(blockingTun: ParcelFileDescriptor?, blockingTunFd: Int, reason: String) {
        tun = blockingTun
        tunFd = blockingTunFd
        core = null
        killSwitchBlocking = true
        VpnState.state.value = ConnectionState.ERROR
        VpnState.activeServer.value = null
        VpnState.clearTelegramProxy()
        VpnState.connectedSince.value = 0L; VpnState.resetSpeed()
        VpnState.log("Kill Switch: трафик заблокирован ($reason)")
        updateNotification(ConnectionState.ERROR, getString(R.string.tile_blocked))
    }

    /**
     * Колбэк ядра «я умер» (Фаза 7a). Зовётся с потока ядра — ридера SSTP/L2TP,
     * JNI-потока sing-box, binder-потока `:xray`, — поэтому здесь только
     * отметка и передача работы в scope сервиса.
     *
     * Событие принимается только от попытки, чей туннель сейчас поднят:
     * смерть внутри start() ещё до CONNECTED разбирает catch в doConnect
     * (по [Attempt.died]), а эхо проигравшей попытки трогать живой туннель
     * не должно.
     */
    private fun onCoreDied(attempt: Attempt, reason: String) {
        attempt.died = reason
        if (attempt !== liveAttempt || !sessions.isCurrent(attempt.generation)) return
        scope.launch { handleCoreDeath(attempt, reason) }
    }

    /** Death обрабатывается под тем же замком, что connect/disconnect: stale callback не заденет новую сессию. */
    private suspend fun handleCoreDeath(attempt: Attempt, reason: String) =
        connectMutex.withLock { handleCoreDeathLocked(attempt, reason) }

    /** Разрыв уже поднятого туннеля: гасим ядро и либо блокируем трафик, либо честно отключаемся. */
    private suspend fun handleCoreDeathLocked(attempt: Attempt, reason: String) {
        // Ядро вправе сообщить о смерти и несколько раз (упал ридер, следом
        // закрылся PPP) — обрабатываем ровно один раз.
        if (!attempt.handled.compareAndSet(false, true)) return
        if (attempt !== liveAttempt || !sessions.isCurrent(attempt.generation)) return
        liveAttempt = null

        VpnState.log("Туннель разорван: $reason")
        tunnelDropped = true
        notifJob?.cancel()
        notifJob = null
        val deadTun = tun
        val deadTunFd = tunFd
        runCatching { core?.stop() }
        core = null
        if (!sessions.isCurrent(attempt.generation)) return

        val killSwitch = runCatching {
            ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
                .killSwitch.firstOrNull()
        }.getOrNull() == true
        if (!sessions.isCurrent(attempt.generation)) return

        // Фаза 7b: автопереподключение — сохраняем «чёрную дыру» (Kill Switch) или
        // закрываем мёртвый tun и запускаем цикл; состояние — RECONNECTING, не ERROR.
        val autoReconnect = lastServerId >= 0 && runCatching {
            ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
                .autoReconnect.firstOrNull()
        }.getOrNull() != false
        if (!sessions.isCurrent(attempt.generation)) return
        sessions.runIfCurrent(attempt.generation) {
            if (autoReconnect) {
                if (killSwitch && deadTun != null) {
                    tun = deadTun; tunFd = deadTunFd; killSwitchBlocking = true
                    VpnState.log("Kill Switch: трафик заблокирован на время переподключения")
                } else {
                    tun = null; tunFd = -1
                    closeTun(deadTun, deadTunFd)
                }
                startReconnectLoop(attempt.generation)
                return@runIfCurrent
            }

            if (killSwitch && deadTun != null) {
                enterKillSwitch(deadTun, deadTunFd, "туннель разорван")
            } else {
                // Без Kill Switch держать tun незачем: ядра за ним больше нет,
                // и «чёрная дыра» только маскировала бы разрыв.
                tun = null
                tunFd = -1
                closeTun(deadTun, deadTunFd)
                VpnState.state.value = ConnectionState.ERROR
                VpnState.activeServer.value = null
                VpnState.clearTelegramProxy()
                VpnState.connectedSince.value = 0L; VpnState.resetSpeed()
                updateNotification(ConnectionState.ERROR, getString(R.string.notif_conn_dropped))
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
    }

    /**
     * Гасит текущее ядро/tun. sing-box (openTun -> detachFd()) забирает
     * реальный fd себе — после этого ParcelFileDescriptor.close() с нашей
     * стороны становится no-op, а core.stop() у libbox не всегда надёжно/
     * синхронно закрывает fd на своей стороне: воспроизведено на реальном
     * устройстве — VPN-сеть системы (dumpsys connectivity) оставалась
     * CONNECTED ещё десятки секунд после штатного отключения в UI, пока не
     * убивался процесс целиком (что закрывает вообще все fd процесса).
     * Подстраховываемся, закрывая сырой fd явно через adoptFd(...).close().
     */
    private fun releaseTun() {
        notifJob?.cancel()
        notifJob = null
        killSwitchBlocking = false
        tunnelDropped = false
        // Штатная остановка — не смерть: колбэк уже снятого ядра не должен
        // потом уронить состояние нового подключения.
        liveAttempt = null
        stopDnsProxy()
        runCatching { core?.stop() }
        core = null
        // Аудит 0.8.7: ядро остановлено — экран блокировки рекламы не показывает «работает» без работающего правила.
        VpnState.onCoreStopped()
        // Один раз и одним способом: PFD, если он ещё владеет fd, иначе сырой fd (его отдал ядру detachFd()).
        // Раньше шли оба подряд — второе закрытие попадало на уже закрытый или переиспользованный номер.
        closeTun(tun, tunFd)
        tun = null
        tunFd = -1
    }

    /**
     * «Полный фильтр (dnsproxy)» (0.8.7): поднять сайдкар, если режим выбран, движок умеет и бинарь есть.
     * Работает до establishTun(): [establishTun] смотрит [ru.gidravpn.hydra.vpn.dns.DnsProxyRuntime.port].
     * Сайдкар — дочерний процесс под UID приложения: при остановке сервиса он гарантированно умирает
     * (stop() → destroy + destroyForcibly; см. [ru.gidravpn.hydra.vpn.dns.DnsProxySidecar]).
     */
    private suspend fun startDnsProxyIfNeeded(profile: ServerProfile, toggles: ru.gidravpn.hydra.data.model.EngineToggles) {
        stopDnsProxy()
        val routing = ru.gidravpn.hydra.data.repository.RoutingRepository(applicationContext)
        val enabled = routing.dnsAdblock.firstOrNull() == true
        val mode = routing.adblockMode.firstOrNull() ?: ru.gidravpn.hydra.data.model.AdBlockMode.RULE_SET
        val servedByAwg = toggles.engineFor(profile, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE) == ru.gidravpn.hydra.data.model.EngineToggles.Kind.AWG
        if (!ru.gidravpn.hydra.vpn.dns.DnsProxyDecision.forProfile(enabled, mode, ru.gidravpn.hydra.vpn.dns.DnsProxyAvailability.BINARY, profile, servedByAwg)) {
            if (enabled && mode == ru.gidravpn.hydra.data.model.AdBlockMode.DNSPROXY) {
                VpnState.log("Полный фильтр: недоступен для ${profile.protocol?.displayName} — ядро не позволяет направить DNS в dnsproxy")
            }
            return
        }
        val upstream = routing.resolveDns()
        val sidecar = ru.gidravpn.hydra.vpn.dns.DnsProxySidecar(applicationContext, upstream) { VpnState.log(it) }
        dnsProxy = sidecar
        VpnState.log("Полный фильтр: dnsproxy запускается (апстрим ${ru.gidravpn.hydra.vpn.dns.DnsProxyArgs.upstream(upstream) ?: "Cloudflare DoH"})")
        // start() ждёт готовности до 5 с; отмена — тоже исход: тогда сайдкар остановит stopDnsProxy() в catch.
        withContext(Dispatchers.IO) { sidecar.start() }
    }

    /** Остановить сайдкар, если поднят. Идемпотентно: вызывается из releaseTun(), пути переподключения и catch. */
    private fun stopDnsProxy() {
        val s = dnsProxy ?: return
        dnsProxy = null
        runCatching { s.stop() }
    }

    private suspend fun establishTun(profile: ServerProfile): ParcelFileDescriptor {
        // PPP-движки (SSTP/L2TP): MRU 1400, иначе фрагментация на TLS/UDP-транспорте
        val userspace = profile.protocol?.engine == ru.gidravpn.hydra.data.model.Engine.USERSPACE
        // Должен совпадать с tun-инбаундом sing-box (тот же RoutingRepository.mtu).
        val mtu = (ru.gidravpn.hydra.data.repository.RoutingRepository(applicationContext).mtu.firstOrNull()
            ?: ru.gidravpn.hydra.data.model.MtuPreset.AUTO).value
        // 0.8.2-b: и обычный WireGuard, если его обслужит amneziawg-go (EngineToggles) — tun так же по конфигу
        val awg = profile.protocol == ru.gidravpn.hydra.data.model.Protocol.AMNEZIAWG ||
            (ru.gidravpn.hydra.data.repository.EngineRepository(applicationContext).toggles.firstOrNull() ?: ru.gidravpn.hydra.data.model.EngineToggles())
                .engineFor(profile, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE) == ru.gidravpn.hydra.data.model.EngineToggles.Kind.AWG
        val builder = Builder().setSession("Hydra")
        if (awg) {
            // AmneziaWG: WireGuard не делает NAT — адрес tun обязан быть тем, что сервер знает как
            // Address пира, а маршруты — AllowedIPs. Заглушка 172.19.0.1 тут не годится.
            val cfg = ru.gidravpn.hydra.data.subscription.WireGuardConfigBuilder
            builder.setMtu(cfg.mtu(profile))
            cfg.localAddresses(profile).forEach { (ip, prefix) -> runCatching { builder.addAddress(ip, prefix) } }
            cfg.dnsServers(profile).ifEmpty { listOf("1.1.1.1") }.forEach { runCatching { builder.addDnsServer(it) } }
            cfg.allowedIps(profile).forEach { (ip, prefix) -> runCatching { builder.addRoute(ip, prefix) } }
        } else {
            // «Полный фильтр (dnsproxy)» на PPP (0.8.7): DNS-сервером tun объявлен адрес внутри подсети tun —
            // ОС маршрутизирует запросы приложений в tun, где их перехватывает TunBridge и отдаёт сайдкару.
            // 127.0.0.1 сюда нельзя: петля в tun не идёт. Для sing-box-движков адрес не важен (hijack-dns).
            val dnsProxyPort = ru.gidravpn.hydra.vpn.dns.DnsProxyRuntime.tunBridgePort()
            val tunDns = if (userspace && dnsProxyPort != null) ru.gidravpn.hydra.data.model.AdGuardDnsFilter.DNSPROXY_TUN_DNS else "1.1.1.1"
            builder.setMtu(if (userspace) minOf(1400, mtu) else mtu)
                .addAddress("172.19.0.1", 28)
                .addDnsServer(tunDns)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
            // IPv6 (Фаза 8): без адреса на tun маршрут ::/0 — «чёрная дыра», IPv6 не утекает
            // мимо VPN (режим BLOCK, как было всегда). В режиме ENABLE tun получает ULA-адрес —
            // тот же, что в tun-инбаунде sing-box. У PPP-моста (SSTP/L2TP) только IPv4.
            val ipv6 = ru.gidravpn.hydra.data.repository.RoutingRepository(applicationContext).ipv6Mode.firstOrNull()
            if (!userspace && ipv6 == ru.gidravpn.hydra.data.model.Ipv6Mode.ENABLE) {
                builder.addAddress(ru.gidravpn.hydra.data.model.Ipv6Mode.TUN_ADDRESS, ru.gidravpn.hydra.data.model.Ipv6Mode.TUN_PREFIX)
            }
        }

        // 0.8.0-rc3: собственный трафик Hydra (SSH «Моих серверов», подписки, обновления) идёт через туннель, иначе сервер,
        // недоступный без VPN, не открывался и при включённом VPN. Вне туннеля приложение остаётся, только если без этого петля.
        // Поднимается ли dnsproxy-сайдкар для этого подключения: пока он не OFF/FAILED, его сокеты могут вернуться в tun —
        // исключаем приложение заранее (после перезапуска сайдкара Builder уже не пересобрать).
        val dnsProxyActive = ru.gidravpn.hydra.vpn.dns.DnsProxyRuntime.state.let {
            it != ru.gidravpn.hydra.vpn.dns.DnsProxyState.OFF && it != ru.gidravpn.hydra.vpn.dns.DnsProxyState.FAILED
        }
        val appInTunnel = ru.gidravpn.hydra.data.repository.VpnSettingsRepository(applicationContext)
            .appThroughVpn.firstOrNull() != false && run {
            val routeCfg = ru.gidravpn.hydra.data.repository.RoutingRepository(applicationContext).routeConfig.firstOrNull()
                ?: ru.gidravpn.hydra.data.routing.RouteConfig()
            val serverRepo = ru.gidravpn.hydra.data.repository.ServerRepository(applicationContext)
            val toggles = ru.gidravpn.hydra.data.repository.EngineRepository(applicationContext).toggles.firstOrNull()
                ?: ru.gidravpn.hydra.data.model.EngineToggles()
            val xrayServes = { p: ru.gidravpn.hydra.data.model.ServerProfile ->
                toggles.engineFor(p, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE) in setOf(
                    ru.gidravpn.hydra.data.model.EngineToggles.Kind.XRAY, ru.gidravpn.hydra.data.model.EngineToggles.Kind.AWG)
            }
            !ru.gidravpn.hydra.vpn.core.AppTunnelPolicy.needsAppBypass(profile, routeCfg,
                lookup = { id -> kotlinx.coroutines.runBlocking { serverRepo.byId(id) } }, servedByXray = xrayServes,
                // Поднимается dnsproxy-сайдкар: его апстрим-сокеты — тот же UID без protect(); внутри tun
                // hijack-dns возвращал бы их в тот же dnsproxy. Приложение идёт мимо туннеля, как с ByeDPI.
                dnsProxySidecar = dnsProxyActive,
            )
        }
        VpnState.log(if (appInTunnel) "Трафик самой Hydra (SSH, подписки) идёт через туннель"
            else "Трафик самой Hydra идёт мимо туннеля (настройка выключена или режим с подпроцессами)")

        // Раздельное туннелирование (DataStore → правила VpnService.Builder)
        val split = ru.gidravpn.hydra.data.repository.SplitTunnelRepository(applicationContext)
            .settings.firstOrNull() ?: ru.gidravpn.hydra.data.model.SplitTunnel()
        when (split.mode) {
            ru.gidravpn.hydra.data.model.SplitTunnelMode.INCLUDE -> {
                val added = split.packages.count { pkg -> runCatching { builder.addAllowedApplication(pkg) }.isSuccess }
                // Без разрешённых приложений VpnService заворачивает в туннель ВСЕ — а выбрано «только эти» (пусто или удалены).
                if (added == 0) {
                    VpnState.log("Раздельное туннелирование: в списке нет доступных приложений — в туннель идёт только Hydra")
                    runCatching { builder.addAllowedApplication(packageName) }
                } else if (appInTunnel) runCatching { builder.addAllowedApplication(packageName) }
            }
            ru.gidravpn.hydra.data.model.SplitTunnelMode.EXCLUDE -> {
                split.packages.forEach { pkg -> runCatching { builder.addDisallowedApplication(pkg) } }
                if (!appInTunnel) runCatching { builder.addDisallowedApplication(packageName) } // собственный трафик — мимо VPN
            }
            ru.gidravpn.hydra.data.model.SplitTunnelMode.OFF ->
                if (!appInTunnel) runCatching { builder.addDisallowedApplication(packageName) } // не заворачиваем собственный трафик
        }

        val pfd = builder.establish() ?: error("Не удалось поднять tun (нет разрешения VPN?)")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            VpnState.alwaysOn.value = isAlwaysOn to isLockdownEnabled
        }
        return pfd
    }

    private fun stopTunnel() {
        // Сначала инвалидируем сессию: даже уже поставленный в очередь death/connect станет stale.
        val gen = sessions.disconnect()
        reconnectJob?.cancel()
        reconnectJob = null
        connectJob?.cancel()
        connectJob = null
        stopJob = scope.launch {
            connectMutex.withLock {
                releaseTun()
                sessions.runIfLatest(gen) {
                    // Новый connect/disconnect не может вклиниться между проверкой и stopSelf().
                    VpnState.state.value = ConnectionState.DISCONNECTED
                    VpnState.activeServer.value = null
                    VpnState.clearTelegramProxy()
                    VpnState.connectedSince.value = 0L; VpnState.resetSpeed()
                    VpnState.log("Соединение разорвано")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onRevoke() { stopTunnel() }
    override fun onDestroy() {
        sessions.disconnect()
        reconnectJob?.cancel()
        connectJob?.cancel()
        // Система может уничтожить сервис, не пройдя через stopTunnel(): ядро и tun не должны остаться без владельца.
        // Не на главном потоке без ограничения: core.stop() (libbox, bindService к :xray) может держать секунды — ANR.
        val releasing = Thread {
            kotlinx.coroutines.runBlocking {
                connectMutex.withLock {
                    runCatching { releaseTun() }
                    VpnState.clearTelegramProxy()
                }
            }
        }.apply { isDaemon = true; start() }
        runCatching { releasing.join(3_000) }
        unregisterNetworkWatcher()
        SocketGuard.detach()
        scope.cancel()
        super.onDestroy()
    }

    // ----- Фаза 7b: цикл переподключения -----

    private fun startReconnectLoop(generation: Long) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            if (!sessions.runIfCurrent(generation) {
                VpnState.state.value = ConnectionState.RECONNECTING
                VpnState.connectedSince.value = 0L; VpnState.resetSpeed()
                val name = VpnState.activeServer.value?.name ?: "…"
                updateNotification(ConnectionState.RECONNECTING, name)
            }) return@launch
            var n = 0
            while (isActive && sessions.isCurrent(generation) && n < ReconnectPolicy.MAX_ATTEMPTS) {
                val wait = ReconnectPolicy.backoffMs(n)
                VpnState.log("Переподключение: попытка ${n + 1}/${ReconnectPolicy.MAX_ATTEMPTS} через ${wait / 1000} с")
                // Ждём бэкофф, но раньше, если система сообщила о появившейся сети.
                kotlinx.coroutines.withTimeoutOrNull(wait) { networkSignal.receive() }
                if (!sessions.isCurrent(generation)) return@launch
                if (!hasPhysicalNetwork()) {
                    VpnState.log("Переподключение: нет сети, жду её появления")
                    kotlinx.coroutines.withTimeoutOrNull(60_000) { networkSignal.receive() }
                    if (!sessions.isCurrent(generation)) return@launch
                    if (!hasPhysicalNetwork()) { n++; continue }
                }
                if (doConnect(lastServerId, generation, reconnecting = true)) return@launch
                n++
            }
            if (!isActive || !sessions.isCurrent(generation)) return@launch
            VpnState.log("Переподключение не удалось: попытки исчерпаны")
            giveUpReconnect(generation)
        }
    }

    /** Попытки исчерпаны: Kill Switch (если он держит tun) остаётся, иначе честно отключаемся. */
    private suspend fun giveUpReconnect(generation: Long) = connectMutex.withLock {
        sessions.runIfCurrent(generation) {
            val blackhole = tun != null && killSwitchBlocking
            VpnState.state.value = ConnectionState.ERROR
            if (blackhole) {
                VpnState.activeServer.value = null
                VpnState.clearTelegramProxy()
                VpnState.log("Kill Switch: трафик заблокирован (переподключение не удалось)")
                updateNotification(ConnectionState.ERROR, getString(R.string.tile_blocked))
            } else {
                releaseTun()
                VpnState.activeServer.value = null
                VpnState.clearTelegramProxy()
                updateNotification(ConnectionState.ERROR, getString(R.string.notif_conn_dropped))
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
    }

    private fun hasPhysicalNetwork(): Boolean =
        getSystemService(android.net.ConnectivityManager::class.java)?.let { PhysicalNetwork.pick(it) } != null

    // ----- Фаза 7c: смена сети -----

    /**
     * Следит за физическими сетями: сообщает системе, какая из них подложка VPN
     * (`setUnderlyingNetworks`) — без этого Android продолжает считать подложкой
     * ту сеть, что была при `establish()`, и после Wi-Fi → LTE показывает «нет
     * интернета» и неверно считает трафик, — и будит цикл переподключения.
     */
    private fun registerNetworkWatcher() {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                networkSignal.trySend(Unit)
                updateUnderlyingNetwork()
            }
            override fun onLost(network: android.net.Network) = updateUnderlyingNetwork(exclude = network)
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) =
                updateUnderlyingNetwork()
        }
        netCallback = cb
        val request = android.net.NetworkRequest.Builder()
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    private fun unregisterNetworkWatcher() {
        val cb = netCallback ?: return
        netCallback = null
        runCatching { getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    /** Подложка VPN = лучшая физическая сеть сейчас; зовётся из колбэка и после `establish()`. */
    private fun updateUnderlyingNetwork(exclude: android.net.Network? = null) {
        if (tun == null) return
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        // exclude: в onLost уходящая сеть ещё числится среди живых (см. PhysicalNetwork.pick).
        val best = PhysicalNetwork.pick(cm, exclude)
        runCatching { setUnderlyingNetworks(best?.let { arrayOf(it) }) }
        if (best != lastUnderlying) {
            val changed = lastUnderlying != null
            lastUnderlying = best
            if (changed && best != null) runCatching { core?.onNetworkChanged() }
            val kind = best?.let { cm.getNetworkCapabilities(it) }?.let { c ->
                when {
                    c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "мобильная сеть"
                    c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                    else -> "другая сеть"
                }
            } ?: "нет сети"
            VpnState.log("Сеть: $kind")
        }
    }

    // ----- notification -----
    private fun buildNotification(state: ConnectionState, server: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.vpn_notification_channel),
                    NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val title = when {
            state == ConnectionState.CONNECTED -> getString(R.string.notif_encrypted)
            state == ConnectionState.CONNECTING -> getString(R.string.connecting)
            state == ConnectionState.RECONNECTING -> getString(R.string.notif_reconnecting)
            state == ConnectionState.ERROR && killSwitchBlocking -> getString(R.string.notif_killswitch)
            state == ConnectionState.ERROR && tunnelDropped -> getString(R.string.notif_dropped)
            state == ConnectionState.ERROR -> getString(R.string.notif_error)
            else -> getString(R.string.disconnected)
        }
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setShowWhen(false)

        if (state == ConnectionState.CONNECTED) {
            val s = VpnState.stats.value
            // Строка трафика имеет смысл только когда счётчики ненулевые;
            // иначе показываем один сервер, чтобы не рисовать «0 B / 0 B».
            val sp = VpnState.speed.value
            // Свёрнутое уведомление: сервер и скорость в моменте; развёрнутое — ещё и объём за сеанс.
            val speedLine = "↓ ${humanSpeed(sp.down)}  ↑ ${humanSpeed(sp.up)}"
            if (s.downBytes > 0 || s.upBytes > 0) {
                b.setContentText("$server  ·  $speedLine")
                b.setStyle(NotificationCompat.BigTextStyle().bigText("$server" + "\n$speedLine\n${getString(R.string.notif_total)} ↓ ${humanBytes(s.downBytes)}  ↑ ${humanBytes(s.upBytes)}"))
            } else b.setContentText(server)

            val disconnect = PendingIntent.getService(
                this, 1,
                Intent(this, HydraVpnService::class.java).setAction(ACTION_DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE
            )
            val servers = PendingIntent.getActivity(
                this, 2,
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_SERVERS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(0, getString(R.string.notif_action_disconnect), disconnect)
            b.addAction(0, getString(R.string.notif_action_servers), servers)
} else if ((state == ConnectionState.ERROR || state == ConnectionState.RECONNECTING) && killSwitchBlocking ||
            state == ConnectionState.RECONNECTING) {
            b.setContentText(server)
            val disconnect = PendingIntent.getService(
                this, 1,
                Intent(this, HydraVpnService::class.java).setAction(ACTION_DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(0, getString(R.string.notif_action_disconnect), disconnect)
        } else {
            b.setContentText(server)
        }
        return b.build()
    }

    private fun updateNotification(state: ConnectionState, server: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(state, server))
    }

    /** Байты в человекочитаемый вид: «0,0 MB» для килобайт выглядело как поломка. */
    private fun humanBytes(bytes: Long): String = ru.gidravpn.hydra.ui.components.humanBytes(bytes)
    private fun humanSpeed(bps: Long): String = ru.gidravpn.hydra.ui.components.humanSpeed(bps)
}
