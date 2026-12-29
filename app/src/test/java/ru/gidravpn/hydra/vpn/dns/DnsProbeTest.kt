package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Проверка готовности dnsproxy на настоящих сокетах петли (0.8.7).
 *
 * Регресс живой проверки на эмуляторе (29.12.2026): «холодный» ответ DoH-апстрима идёт ~1 с, а каждый повтор
 * проверки жил 300 мс на новом сокете — ответ приходил в уже закрытый сокет, фильтр отключался при работающем
 * dnsproxy («не ответил за 5 с»). Юнит-тесты состояния этого не видели: тут проверяется сам цикл ожидания.
 */
class DnsProbeTest {

    /** «dnsproxy» на петле: считает запросы, [answer] решает, что ответить (номер запроса и готовый ответ теми же байтами). */
    private class Responder(private val answer: (Int, DatagramPacket, DatagramSocket) -> Unit) : AutoCloseable {
        private val socket = DatagramSocket(0, InetAddress.getByName(DnsPackets.LOOPBACK_V4))
        val port: Int get() = socket.localPort

        init {
            socket.soTimeout = 5_000
            kotlin.concurrent.thread(isDaemon = true) {
                var n = 0
                while (true) {
                    val buf = ByteArray(512)
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(p)
                    } catch (_: Exception) {
                        return@thread
                    }
                    n++
                    runCatching { answer(n, DatagramPacket(buf, p.length, p.address, p.port), socket) }
                }
            }
        }

        override fun close() = socket.close()
    }

    private fun deadline(ms: Long) = System.currentTimeMillis() + ms

    /** Ответ идёт дольше, чем жил прежний повтор (300 мс), — и всё равно пойман: сокет один и живёт до deadline. */
    @Test
    fun slowAnswerIsCaughtAfterManyProbeIntervals() {
        Responder { n, p, s -> if (n == 1) { Thread.sleep(700); s.send(p) } }.use { r ->
            val t0 = System.currentTimeMillis()
            assertTrue(DnsProbe.await(r.port, deadline(4_000), { true }))
            assertTrue("ответ должен прийти не раньше, чем через 700 мс", System.currentTimeMillis() - t0 >= 650)
        }
    }

    /** Проба идёт с сокета IPv4: на Android `DatagramSocket()` создаёт IPv6 (::), и датаграмма на 127.0.0.1 не доходит. */
    @Test
    fun probeSocketIsIpv4() {
        DnsPackets.ipv4UdpSocket().use { s ->
            assertTrue("семейство сокета — IPv4, а не ${s.localAddress}", s.localAddress is java.net.Inet4Address)
        }
    }

    /** Слушателя нет — ждём ровно до deadline, не бросаем и не зависаем. */
    @Test
    fun nobodyListeningGivesUpAtDeadline() {
        val port = DatagramSocket(0, InetAddress.getByName(DnsPackets.LOOPBACK_V4)).use { it.localPort }
        val t0 = System.currentTimeMillis()
        assertFalse(DnsProbe.await(port, deadline(600), { true }))
        val elapsed = System.currentTimeMillis() - t0
        assertTrue("ждать до deadline (прошло $elapsed)", elapsed >= 550)
        assertTrue("не дольше deadline с запасом (прошло $elapsed)", elapsed < 2_000)
    }

    /** Процесс умер — ждать нечего, выходим сразу, а не до конца бюджета. */
    @Test
    fun deadProcessStopsWaitingAtOnce() {
        val port = DatagramSocket(0, InetAddress.getByName(DnsPackets.LOOPBACK_V4)).use { it.localPort }
        val t0 = System.currentTimeMillis()
        assertFalse(DnsProbe.await(port, deadline(5_000), { false }))
        assertTrue("сразу (прошло ${System.currentTimeMillis() - t0})", System.currentTimeMillis() - t0 < 500)
    }

    /** Чужая датаграмма (другой ID) не считается ответом и не отключает фильтр: ждём настоящий ответ. */
    @Test
    fun foreignDatagramIsIgnored() {
        Responder { n, p, s ->
            if (n == 1) {
                p.data[0] = 0xFF.toByte() // сразу отвечаем не тем ID
                s.send(p)
            } else if (n == 2) {
                Thread.sleep(400) // настоящий ответ — на первый же повтор, с задержкой
                s.send(p)
            }
        }.use { r ->
            val t0 = System.currentTimeMillis()
            assertTrue(DnsProbe.await(r.port, deadline(4_000), { true }))
            assertTrue("настоящий ответ позже чужого (прошло ${System.currentTimeMillis() - t0})", System.currentTimeMillis() - t0 >= 350)
        }
    }

    /** Повторять до deadline с растущим интервалом: за 2,5 с — несколько запросов, но не десятки в секунду. */
    @Test
    fun queryIsResentWithGrowingInterval() {
        val received = java.util.concurrent.atomic.AtomicInteger(0)
        Responder { _, _, _ -> received.incrementAndGet() }.use { r ->
            assertFalse(DnsProbe.await(r.port, deadline(2_500), { true }))
            Thread.sleep(300) // датаграммы в полёте
            val n = received.get()
            assertTrue("запросы повторяются до deadline (было $n)", n >= 5)
            assertTrue("интервал растёт, поток не спамит (было $n)", n <= 12)
        }
    }

    /** Слушатель открывается с задержкой больше прежнего окна повторов (600 мс) — как dnsproxy после чтения списков. */
    @Test
    fun lateListenerIsStillCaught() {
        val late = java.util.concurrent.CompletableFuture<DatagramSocket>()
        kotlin.concurrent.thread(isDaemon = true) {
            Thread.sleep(1_500) // порт закрыт, пока «читаются файлы списков»
            late.complete(DatagramSocket(0, InetAddress.getByName(DnsPackets.LOOPBACK_V4)).also { s ->
                s.soTimeout = 5_000
                kotlin.concurrent.thread(isDaemon = true) {
                    val buf = ByteArray(512)
                    val p = DatagramPacket(buf, buf.size)
                    runCatching { s.receive(p); s.send(DatagramPacket(buf, p.length, p.address, p.port)) }
                }
            })
        }
        val t0 = System.currentTimeMillis()
        assertTrue(DnsProbe.await(late.get().localPort, deadline(4_000), { true }))
        assertTrue("ответ не раньше открытия слушателя (прошло ${System.currentTimeMillis() - t0})", System.currentTimeMillis() - t0 >= 1_400)
        late.get().close()
    }
}
