package ru.gidravpn.hydra.vpn.dns

import ru.gidravpn.hydra.data.model.DnsEndpoint

/**
 * Состояние dnsproxy-сайдкара («Полный фильтр (dnsproxy)»). Чистая машина состояний без Android и процессов:
 * драйвер ([DnsProxySidecar]) сообщает события, экран блокировки читает [DnsProxyRuntime.state].
 * Любой сбой не роняет туннель — DNS просто идёт мимо фильтра, а статус честно говорит об этом.
 */
enum class DnsProxyState {
    /** Сайдкар не нужен: режим выключен, движок не PPP или в сборке нет бинаря. */
    OFF,

    /** Запущен, но порт ещё не отвечает (старт, перезапуск после падения). */
    STARTING,

    /** Порт на петле отвечает на DNS — запросы идут через фильтр. */
    READY,

    /** Процесс упал; будет перезапущен (см. [DnsProxyPolicy]). */
    CRASHED,

    /** Перезапуски исчерпаны или бинарь не запустился — фильтр не работает до переподключения. */
    FAILED,
}

/** Решения о перезапуске — отдельно, чтобы проверить их тестами без ожидания. */
object DnsProxyPolicy {
    const val MAX_RESTARTS = 3
    const val RESTART_DELAY_MS = 1_000L
    const val READY_TIMEOUT_MS = 5_000L
    const val PROBE_INTERVAL_MS = 150L

    /** Перезапускать ли после [crash] number (считая с 1). */
    fun shouldRestart(crashNumber: Int): Boolean = crashNumber <= MAX_RESTARTS

    /** Сколько ждать перед перезапуском: линейный бэкофф, максимум 3 с. */
    fun restartDelay(crashNumber: Int): Long = minOf(RESTART_DELAY_MS * crashNumber, 3_000L)
}

/** Какой движок может получить «Полный фильтр (dnsproxy)». */
object DnsProxySupport {
    /** Движки, чей tun читает Kotlin-мост (TunBridge) — только там есть перехват пакетов DNS. */
    val PPP_ENGINES: Set<ru.gidravpn.hydra.data.model.Engine> = setOf(ru.gidravpn.hydra.data.model.Engine.USERSPACE)

    /**
     * Движок с sing-box (rule_set) фильтр dnsproxy не нужен: у него уже есть список в конфиге, а туннель
     * читает sing-box — перехватить его DNS из Kotlin нельзя. AmneziaWG (amneziawg-go) читает tun сам
     * и не имеет хука пакетов — честно «недоступно с этим ядром». [binaryPresent] — есть ли libdnsproxy.so
     * в этой сборке (stub-сборки — нет).
     */
    fun canServe(engine: ru.gidravpn.hydra.data.model.Engine?, binaryPresent: Boolean): Boolean =
        binaryPresent && engine != null && engine in PPP_ENGINES
}

/** Что нужно знать о сайдкаре остальным слоям (ядро PPP, экран). Обновляет только [DnsProxySidecar]. */
object DnsProxyRuntime {
    private val _state = kotlinx.coroutines.flow.MutableStateFlow(DnsProxyState.OFF)

    /** Состояние сайдкара; как Flow — для экрана блокировки, как значение — для ядер. */
    val stateFlow: kotlinx.coroutines.flow.StateFlow<DnsProxyState> = _state
    var state: DnsProxyState
        get() = _state.value
        internal set(value) { _state.value = value }

    /** Порт сайдкара на 127.0.0.1 или null, пока он не [DnsProxyState.READY]. */
    @Volatile var port: Int? = null
        internal set

    /** Число правил в файле списка последнего успешного запуска (0 — файл не прочитан). */
    @Volatile var rules: Int = 0
        internal set

    fun reset() { state = DnsProxyState.OFF; port = null; rules = 0 }

    /**
     * Порт для TunBridge (PPP-движки): только когда сайдкар реально отвечает. Пока он стартует,
     * перезапускается или отказал — null, и DNS идёт в PPP как раньше: фильтр не должен рвать резолв.
     */
    fun tunBridgePort(): Int? = if (state == DnsProxyState.READY) port else null
}

/** Чистая логика готовности: переводы состояний по событиям драйвера. */
class DnsProxyLifecycle {
    var state: DnsProxyState = DnsProxyState.OFF
        private set
    var crashes: Int = 0
        private set

    fun starting() { state = DnsProxyState.STARTING }

    /** Готов. Поздний «готов» после отказа (устаревший пробник) сайдкар не воскрешает — только [off] и новый старт. */
    fun ready() { if (state != DnsProxyState.FAILED) state = DnsProxyState.READY }
    fun crashed(): Boolean {
        crashes++
        state = if (DnsProxyPolicy.shouldRestart(crashes)) DnsProxyState.CRASHED else DnsProxyState.FAILED
        return state == DnsProxyState.CRASHED
    }
    fun failed() { state = DnsProxyState.FAILED }
    fun off() { state = DnsProxyState.OFF; crashes = 0 }
}

/** Аргументы запуска и адрес, который ядро PPP должно получить в tun как DNS-сервер. */
data class DnsProxyPlan(
    val port: Int,
    val filterFile: String,
    val args: List<String>,
    val upstream: DnsEndpoint?,
)
