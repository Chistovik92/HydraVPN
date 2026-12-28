package ru.gidravpn.hydra.vpn

import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.tgws.TgWsProxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * 0.8.7 (аудит): `close()` WebSocket не должен ждать поток отправки, застрявший в `write`
 * с переполненным буфером (сервер не читает). Раньше close() висел за `synchronized` до
 * TCP-таймаута, удерживая сокет, поток и слот соединения.
 */
class TgWsWebSocketCloseTest {

    @Test(timeout = 60_000)
    fun closeReturnsWhileSenderIsBlockedOnFullBuffer() {
        ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 30_000
            // Сервер принимает соединение и никогда не читает → буфер отправки переполняется.
            var peer: Socket? = null
            val accepted = CountDownLatch(1)
            val acceptor = thread(isDaemon = true, name = "tgws-test-acceptor") {
                runCatching { server.accept() }.getOrNull()?.also { peer = it; accepted.countDown() }
            }
            val sock = Socket()
            sock.sendBufferSize = 64 * 1024
            sock.connect(server.localSocketAddress, 10_000)
            assertTrue("сервер не принял соединение", accepted.await(10, TimeUnit.SECONDS))
            sock.sendBufferSize = 64 * 1024
            val ws = TgWsProxy.WebSocket.over(sock)

            val sent = AtomicLong()
            val sender = thread(isDaemon = true, name = "tgws-test-sender") {
                runCatching { while (true) { ws.send(ByteArray(256 * 1024)); sent.incrementAndGet() } }
            }

            // Ждём, пока отправитель реально застрянет: счётчик кадров не растёт секунду.
            var last = sent.get()
            var stableMs = 0L
            val deadline = System.currentTimeMillis() + 40_000
            while (stableMs < 1_500 && System.currentTimeMillis() < deadline && sender.isAlive) {
                Thread.sleep(100)
                val now = sent.get()
                stableMs = if (now == last) stableMs + 100 else 0
                last = now
            }
            assertTrue("отправитель должен застрять на полном буфере (отправлено ${sent.get()} кадров)", stableMs >= 1_500)

            val t0 = System.currentTimeMillis()
            ws.close()
            val closeMs = System.currentTimeMillis() - t0
            assertTrue("close() должен вернуться быстро, а занял $closeMs мс", closeMs < 10_000)

            sender.join(10_000)
            assertTrue("поток отправки должен освободиться после close()", !sender.isAlive)
            // Повторный close() и send() после закрытия — без исключений наружу / с честным отказом
            ws.close()
            assertTrue(runCatching { ws.send(ByteArray(16)) }.isFailure)

            runCatching { peer?.close() }
            acceptor.join(5_000)
        }
    }
}
