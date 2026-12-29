package ru.gidravpn.hydra.vpn

import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.stats.Speed
import ru.gidravpn.hydra.data.tgws.TgWsProxy
import ru.gidravpn.hydra.data.stats.SpeedMeter
import ru.gidravpn.hydra.vpn.core.ConnectionState
import ru.gidravpn.hydra.vpn.core.TrafficStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Фактически забинденные loopback-listeners TG WS текущей VPN-сессии. Пустое значение — endpoint не работает. */
data class TelegramProxyEndpoints(
    val mtProtoPort: Int? = null,
    val socksPort: Int? = null,
)

/** Запускает оба независимых TG WS-входа и публикует только фактически занятые loopback-порты. */
internal fun startTelegramProxyRuntime(
    proxy: TgWsProxy,
    socksPort: Int,
    mtPort: Int,
    onLog: (String) -> Unit = {},
): TelegramProxyEndpoints {
    val socks = proxy.start(socksPort)
    val mt = try {
        proxy.startMtProto(mtPort)
    } catch (e: Exception) {
        onLog("TG WS: MTProto-прокси не запущен (${e.message}) - работает только SOCKS5")
        null
    }
    return TelegramProxyEndpoints(mtProtoPort = mt, socksPort = socks).also {
        VpnState.publishTelegramProxy(proxy, it)
    }
}

/**
 * Глобальная шина состояния между VpnService и UI.
 * Для небольшого приложения этого достаточно; при росте — заменить на Hilt + репозиторий.
 */
object VpnState {
    val state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val activeServer = MutableStateFlow<ServerProfile?>(null)
    val telegramProxy = MutableStateFlow(TelegramProxyEndpoints())
    private var telegramProxyOwner: Any? = null

    /** Почему TG WS не поднялся в текущей сессии (0.8.5): карточка показывает причину, а не только общее «порты появятся позже». */
    val telegramProxyError = MutableStateFlow<String?>(null)

    /**
     * TG WS не запущен. Вызывается, когда экземпляр [TgWsProxy] ещё ничем не владеет; если уже работает прокси новой сессии —
     * её состояние не трогаем (та же логика, что у [clearTelegramProxy]).
     */
    @Synchronized
    fun failTelegramProxy(reason: String) {
        if (telegramProxyOwner != null) return
        telegramProxy.value = TelegramProxyEndpoints()
        telegramProxyError.value = reason
    }

    /** Публикуем только реально занятые порты конкретного экземпляра TG WS. */
    @Synchronized
    fun publishTelegramProxy(owner: Any, endpoints: TelegramProxyEndpoints) {
        telegramProxyOwner = owner
        telegramProxyError.value = null
        telegramProxy.value = endpoints
    }

    /**
     * Остановка старого sidecar не должна стирать endpoints уже запущенной новой VPN-сессии.
     * Вызов без [owner] — полный сброс при останове/ошибке самого VPN-сервиса.
     */
    @Synchronized
    fun clearTelegramProxy(owner: Any? = null) {
        if (owner != null && telegramProxyOwner !== owner) return
        telegramProxyOwner = null
        telegramProxyError.value = null
        telegramProxy.value = TelegramProxyEndpoints()
    }

    val stats = MutableStateFlow(TrafficStats())
    val connectedSince = MutableStateFlow(0L)

    /** Скорость в моменте (0.7.11): по разности накопительных счётчиков за две секунды, для любого ядра. */
    val speed = MutableStateFlow(Speed())
    private val speedMeter = SpeedMeter()

    /** Принять замер счётчиков от ядра: обновляет и [stats], и [speed]. */
    fun onTraffic(s: TrafficStats) {
        speed.value = speedMeter.add(System.currentTimeMillis(), s.downBytes, s.upBytes)
        stats.value = s
    }

    /** Вызывается только на путях остановки туннеля (HydraVpnService) — вместе с ней сбрасывается и факт правила блокировки. */
    fun resetSpeed() { speedMeter.reset(); speed.value = Speed(); adBlockActive.value = false }

    /**
     * Прежнее ядро остановлено ради переподключения (переключение блокировки рекламы / split tunneling при
     * живом туннеле): в tun до подъёма нового ядра правила нет, и экран обязан показать «правил ещё нет»,
     * а не «работает». В отличие от [resetSpeed] счётчики и скорость живой сессии не трогает — tun держится.
     * Аудит Android 0.8.7: до исправления факт сбрасывался только окончательной остановкой, и на всё время
     * переподключения экран показывал «работает» при уже остановленном ядре.
     */
    fun onCoreStopped() { adBlockActive.value = false }

    /**
     * Системный Always-on VPN (Фаза 8): (включён, «Блокировать соединения без VPN»). Узнать это
     * можно только изнутри поднятого VpnService (API 29+), поэтому сервис публикует значения
     * при каждом establish(); null — ещё не подключались в этом процессе или Android < 10.
     */
    val alwaysOn = MutableStateFlow<Pair<Boolean, Boolean>?>(null)

    /**
     * Блокировка рекламы (0.8.7): true — только пока работает туннель, в конфиге которого есть правило
     * списка (выставляет SingBoxCore/мосты после сборки конфига). Сбрасывается вместе с остальным
     * состоянием сессии в [resetSpeed] (пути остановки туннеля) — экран никогда не показывает «работает» без правила.
     */
    val adBlockActive = MutableStateFlow(false)

    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private fun line(msg: String) = "[${fmt.format(Date())}] $msg"

    // Ядро sing-box/xray шлёт строки лога с терминальными цветовыми
    // escape-последовательностями. Compose Text их не интерпретирует и
    // показывает как мусорные символы, поэтому вырезаем перед сохранением.
    //
    // Прошлый регекс начинался с литерала '[' и не захватывал сам символ ESC
    // (0x1B): тот оставался в строке и рисовался в UI «точками» — в живом логе
    // sing-box это выглядело как ".INFO." вместо "INFO". Теперь матчим полную
    // CSI-последовательность (ESC + '[' + параметры + финальный байт) и на
    // всякий случай подчищаем одиночные ESC.
    private const val ESC = "\u001B"
    private val ansiCodes = Regex("$ESC\\[[0-9;?]*[ -/]*[@-~]")
    private fun stripAnsi(msg: String) = ansiCodes.replace(msg, "").replace(ESC, "")

    private val _logs = MutableStateFlow<List<String>>(
        listOf(line("Приложение запущено"))
    )
    val logs = _logs.asStateFlow()

    private const val MAX_LINES = 500
    private val throttle = ru.gidravpn.hydra.data.log.LogThrottle()

    /**
     * Зовётся с любых потоков, в том числе с JNI-потоков sing-box на горячем
     * пути.
     *
     * Фаза 7e, две правки:
     *  - `update {}` вместо `_logs.value = _logs.value + …`: то был
     *    read-modify-write без атомарности, и при параллельных вызовах строки
     *    просто терялись (побеждал тот, кто записал последним);
     *  - [LogThrottle]: всплеск лога ядра больше не превращается в сотни копий
     *    списка на 500 элементов в секунду. WARN/ERROR не режутся никогда.
     */
    fun log(msg: String) {
        val clean = stripAnsi(msg)
        android.util.Log.d("HydraCore", clean)
        val level = ru.gidravpn.hydra.data.log.LogLevel.of(clean)
        val decision = throttle.decide(level)
        if (decision is ru.gidravpn.hydra.data.log.LogThrottle.Decision.Drop) return

        val note = (decision as ru.gidravpn.hydra.data.log.LogThrottle.Decision.Pass).suppressedNote
        val stamped = line(clean)
        val lines = if (note == null) listOf(stamped) else listOf(line(note), stamped)
        _logs.update { (it + lines).takeLast(MAX_LINES) }
        lines.forEach { ru.gidravpn.hydra.data.log.LogStore.append(it, level) }
    }

    fun clearLogs() { _logs.value = listOf(line("Логи очищены")) }
}
