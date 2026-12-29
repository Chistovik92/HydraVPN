package ru.gidravpn.hydra.desktop.core

import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.SlipstreamArgs
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Петлевой переходник клиента Slipstream (0.8.6). Готовый клиент апстрима (Linux) принимает TCP на `0.0.0.0`
 * (привязать его к `127.0.0.1` нельзя) и без всякой авторизации, поэтому sing-box ходит не в клиент, а в этот слушатель на `127.0.0.1`: каждое
 * соединение пересылается в слушатель клиента байт в байт, а порт переходника живёт ровно столько же, сколько сеанс.
 *
 * С 0.8.7 клиент сборки Hydra (Windows, macOS; `scripts/slipstream-hydra.patch`) понимает `SLIPSTREAM_LISTEN_ADDRESS`
 * и слушает только петлю — переходник перед ним стоит по-прежнему, чтобы схема была одной для всех платформ.
 * Готовый бинарь апстрима (Linux) переменную не знает, слушает все интерфейсы и остаётся доступным из локальной сети —
 * это ограничение апстрима, закрыть его без прав администратора нельзя (порт клиент получает от Hydra, в журнал он попадает).
 */
internal class LoopbackForwarder(port: Int, private val targetPort: Int) : AutoCloseable {
    private val server: ServerSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(LOOPBACK, port), 64)
    }

    /** Порт на `127.0.0.1`, куда ходит sing-box. */
    val port: Int get() = server.localPort

    /** Адрес слушателя переходника — всегда петля, не `0.0.0.0`. */
    val boundTo: InetAddress? get() = server.inetAddress

    @Volatile private var closed = false

    /** Живые соединения (диагностика и тесты). Инициализируются до потока-приёмщика, который их использует. */
    private val live = AtomicInteger(0)
    val connections: Int get() = live.get()

    private val acceptor: Thread = thread(isDaemon = true, name = "hydra-loopback-forwarder") { acceptLoop() }

    private fun acceptLoop() {
        while (!closed) {
            val from = try { server.accept() } catch (_: IOException) { break } catch (_: RuntimeException) { break }
            val to = runCatching { Socket(Proxy.NO_PROXY).apply { connect(InetSocketAddress(LOOPBACK, targetPort), CONNECT_TIMEOUT_MS) } }.getOrNull()
            if (to == null) { runCatching { from.close() }; continue }
            live.incrementAndGet()
            pump(from, to)
        }
    }

    /** Два потока на соединение. EOF в одну сторону — полузакрытие (обратный поток дойдёт), обрыв — закрытие обоих сокетов. */
    private fun pump(a: Socket, b: Socket) {
        val open = AtomicInteger(2)
        val done = {
            if (open.decrementAndGet() == 0) {
                live.decrementAndGet()
                runCatching { a.close() }
                runCatching { b.close() }
            }
            Unit
        }
        thread(isDaemon = true, name = "hydra-loopback-pump") { copy(a, b, done) }
        thread(isDaemon = true, name = "hydra-loopback-pump") { copy(b, a, done) }
    }

    private fun copy(from: Socket, to: Socket, done: () -> Unit) {
        try {
            from.getInputStream().copyTo(to.getOutputStream(), BUFFER_SIZE)
            runCatching { to.shutdownOutput() }
        } catch (_: IOException) {
            // Обрыв (клиент умер, туннель рассыпался): обратное направление больше никому не нужно.
            runCatching { from.close() }
            runCatching { to.close() }
        } finally {
            done()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { server.close() }
        runCatching { acceptor.join(2_000) }
    }

    companion object {
        val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")
        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 5_000
    }
}

/** Что клиент Slipstream печатает в журнал Hydra: отладку потоков (`[id:fd] …`, приветствия соединений) убираем. */
internal fun slipstreamUsefulLine(line: String): Boolean =
    line.isNotBlank() && !line.startsWith("[") && !line.startsWith("Accepted connection")

/**
 * Туннель Slipstream готов, когда SOCKS5 на том конце (microsocks на сервере) ответил на приветствие. Порт слушателя
 * клиента открыт с первого мгновения, даже если сервер недоступен, — проверка порта о туннеле ничего не говорит.
 * [alive] — жив ли процесс клиента: если он вышел (сервер недоступен), ожидание заканчивается сразу.
 */
internal fun slipstreamTunnelReady(port: Int, timeoutMs: Long, alive: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline && alive()) {
        // Ожидание ответа не выходит за общий срок: иначе ожидание затягивается сверх заданного.
        val left = (deadline - System.currentTimeMillis()).toInt().coerceIn(1, PROBE_READ_TIMEOUT_MS)
        if (socks5Greets(port, left)) return true
        if (!alive()) return false
        runCatching { Thread.sleep(PROBE_INTERVAL_MS) }
    }
    return false
}

/** Приветствие SOCKS5 без авторизации (`05 01 00`): сервер должен ответить выбором метода (`05 xx`). */
private fun socks5Greets(port: Int, readTimeoutMs: Int): Boolean = runCatching {
    Socket(Proxy.NO_PROXY).use { s ->
        s.soTimeout = readTimeoutMs
        s.connect(InetSocketAddress(LoopbackForwarder.LOOPBACK, port), readTimeoutMs)
        s.getOutputStream().write(byteArrayOf(5, 1, 0))
        val reply = ByteArray(2)
        var n = 0
        while (n < 2) {
            val r = s.getInputStream().read(reply, n, 2 - n)
            if (r < 0) break
            n += r
        }
        n == 2 && reply[0] == 5.toByte()
    }
}.getOrDefault(false)

/** Пауза между попытками: каждая — соединение через туннель, частить не нужно. */
private const val PROBE_INTERVAL_MS = 500L
/** Ответ идёт через туннель (несколько обменов DNS): медленный, но рабочий туннель не должен считаться молчанием. */
private const val PROBE_READ_TIMEOUT_MS = 8_000

/**
 * Клиент Slipstream как sidecar: процесс клиента + петлевой переходник перед его слушателем. Аргументы —
 * [SlipstreamArgs.build]; [attach] регистрирует переходник в ядре, чтобы он был закрыт вместе с сеансом.
 */
internal fun slipstreamSidecar(
    profile: ServerProfile,
    exe: java.io.File,
    listenPort: Int,
    forwarderPort: Int,
    attach: (AutoCloseable) -> Unit,
): Pair<Sidecar, LoopbackForwarder> {
    val forwarder = LoopbackForwarder(forwarderPort, listenPort)
    try {
        val args = SlipstreamArgs.build(profile, listenPort)
        attach(forwarder)
        val sidecar = Sidecar(
            name = "Slipstream", exe = exe, args = args, socksPort = forwarder.port,
            readyTimeoutMs = SLIPSTREAM_READY_TIMEOUT_MS,
            readyCheck = { port, timeoutMs, alive -> slipstreamTunnelReady(port, timeoutMs, alive) },
            logLine = { line -> line.takeIf(::slipstreamUsefulLine) },
            // Клиент из сборки Hydra (Windows, macOS) понимает SLIPSTREAM_LISTEN_ADDRESS и слушает только 127.0.0.1:
            // порт не доступен из локальной сети, и брандмауэр Windows о нём не спрашивает. Готовый бинарь апстрима (Linux)
            // переменную не знает и слушает все интерфейсы — форвардер на 127.0.0.1 стоит перед ним в обоих случаях.
            env = mapOf(SLIPSTREAM_LISTEN_ADDRESS_ENV to "127.0.0.1"),
        )
        return sidecar to forwarder
    } catch (e: Exception) {
        // Аргументы не собрались (профиль без домена) — слушатель не должен оставаться открытым.
        forwarder.close()
        throw e
    }
}

/** Сервер недоступен → клиент выходит сам после таймаута рукопожатия; дольше ждём только медленный путь через резолверы. */
internal const val SLIPSTREAM_READY_TIMEOUT_MS = 60_000L

/** Переменная сборки клиента Hydra (scripts/slipstream-hydra.patch): IPv4-адрес слушателя вместо всех интерфейсов. */
internal const val SLIPSTREAM_LISTEN_ADDRESS_ENV = "SLIPSTREAM_LISTEN_ADDRESS"
