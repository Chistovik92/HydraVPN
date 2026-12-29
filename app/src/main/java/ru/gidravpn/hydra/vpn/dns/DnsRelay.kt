package ru.gidravpn.hydra.vpn.dns

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Реле́ DNS между tun и dnsproxy-сайдкаром на петле (0.8.7, движки PPP). [intercept] вызывается из потока
 * чтения tun и не блокирует его: запрос ставится в очередь, рабочий поток отправляет его сайдкару,
 * собирает ответ ([DnsPackets.udpAnswer]) и отдаёт обратно в tun через [writeToTun].
 *
 * Если сайдкар не ответил ([TIMEOUT_MS]), запрос молча отбрасывается — резолвер повторит сам; в PPP
 * он при этом не идёт, чтобы заблокированное имя не просачивалось через повтор. Пока сайдкар
 * недоступен (перезапуск), [intercept] возвращает false, и DNS идёт в PPP напрямую.
 */
class DnsRelay(
    private val port: Int,
    private val writeToTun: (ByteArray) -> Unit,
    private val onLog: (String) -> Unit,
    private val timeoutMs: Int = TIMEOUT_MS,
    /** Сайдкар готов сейчас (DnsProxyRuntime.state == READY). null — не проверять. */
    private val sidecarReady: (() -> Boolean)? = null,
) {
    private val running = AtomicBoolean(false)
    // Именно 127.0.0.1: dnsproxy слушает --listen 127.0.0.1 (только IPv4), а getLoopbackAddress()
    // на части устройств отдаёт ::1.
    private val target = InetSocketAddress(InetAddress.getByName(DnsPackets.LOOPBACK_V4), port)
    private val dropped = AtomicInteger()
    private var pool: ThreadPoolExecutor? = null

    /** Один worker: DNS-запросы короткие, а очередь ограничена — потокам не дают расти бесконечно. */
    private val workers = 2

    fun start() {
        if (!running.compareAndSet(false, true)) return
        pool = ThreadPoolExecutor(workers, workers, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(QUEUE),
            { r -> Thread(r, "dns-relay").apply { isDaemon = true } },
            { _, _ -> dropped.incrementAndGet() })   // очередь переполнена — запрос отброшен, резолвер повторит
    }

    /**
     * Перехватить ли пакет. true — пакет обработан (или отброшен) и в PPP идти не должен;
     * false — пропустить как обычно (не DNS, реле остановлено или сайдкар сейчас не готов — тогда
     * DNS идёт в PPP напрямую, чтобы резолв не обрывался на время перезапуска или после отказа).
     */
    fun intercept(packet: ByteArray): Boolean {
        if (!running.get()) return false
        if (sidecarReady != null && !sidecarReady()) return false
        val q = DnsPackets.parseQuery(packet) ?: return false
        val p = pool ?: return false
        p.execute {
            if (!running.get()) return@execute
            try {
                DnsPackets.ipv4UdpSocket().use { s ->
                    s.soTimeout = timeoutMs
                    s.connect(target)
                    s.send(DatagramPacket(q.payload, q.payload.size))
                    val buf = ByteArray(4096)
                    val resp = DatagramPacket(buf, buf.size)
                    s.receive(resp)
                    writeToTun(DnsPackets.udpAnswer(q, buf.copyOf(resp.length)))
                    down.addAndGet(resp.length.toLong() + 28)
                }
            } catch (_: SocketTimeoutException) {
                dropped.incrementAndGet()
            } catch (_: SocketException) {
                // Сайдкар перезапускается или закрыт: резолвер повторит запрос позже.
            } catch (t: Throwable) {
                onLog("dnsproxy: ошибка релея DNS — ${t.message ?: t.javaClass.simpleName}")
            }
        }
        return true
    }

    /** Байт ответов, возвращённых в tun (для статистики; вызывается из TunBridge). */
    fun takeDownBytes(): Long = down.getAndSet(0)

    fun stop() {
        running.set(false)
        pool?.shutdownNow()
        pool = null
    }

    private val down = java.util.concurrent.atomic.AtomicLong()

    companion object {
        const val TIMEOUT_MS = 3_000
        const val QUEUE = 64
    }
}
