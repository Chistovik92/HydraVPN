package ru.gidravpn.hydra.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.tgws.TgWsProxy
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 0.8.7 (аудит): после `stop()` обработчик не должен продолжать начатое подключение до ЦОД. Раньше `openWs`
 * ждал ответа фиксированные timeout + 3 с (до 10 с), не глядя на остановку, и кандидаты, дошедшие до
 * `WebSocket.connect` после отключения, открывали соединение до ЦОД уже после «Отключить».
 *
 * Адрес ЦОДа подменён локальным слушателем на loopback:443, который принимает TCP и держит соединение,
 * не отвечая (TLS не завершится). Клиент говорит настоящим SOCKS5 и «чистым» abridged-транспортом
 * (первый байт 0xEF): прокси узнаёт ЦОД по адресу назначения и открывает WebSocket.
 */
class TgWsStopInterruptsPendingConnectTest {

    @Test(timeout = 60_000)
    fun handlerDoesNotOutliveStopAndOpensNoSocketsAfterIt() {
        val loopback = InetAddress.getLoopbackAddress()
        val dcIp = loopback.hostAddress!!
        // Постоянный адрес Telegram (ЦОД 1, не media) из таблицы прокси: адрес назначения и есть то, по чему прокси узнаёт ЦОД.
        val telegramIp = "149.154.175.50"
        // Порт 443 жёстко зашит в WebSocket.connect(): локальный «ЦОД» слушает его на loopback. Если порт занят
        // другой программой — проверка пропускается (Assume), а не падает.
        val silentDc = try { ServerSocket(443, 16, loopback) } catch (e: java.io.IOException) {
            org.junit.Assume.assumeNoException("порт 443 на loopback занят — проверку пропускаем", e); return
        }
        silentDc.use {
            it.soTimeout = 30_000
            val accepted = AtomicInteger()
            val holders = CopyOnWriteArrayList<Socket>()
            val dcThread = thread(isDaemon = true, name = "tgws-test-silent-dc") {
                while (!it.isClosed) {
                    val s = runCatching { it.accept() }.getOrNull() ?: break
                    holders += s; accepted.incrementAndGet()
                }
            }

            val proxy = TgWsProxy(
                dcIps = mapOf(1 to dcIp),
                // Прямые домены `kws*` идут с запасным адресом из dcIps — DNS не нужен
                resolveIpv4 = { emptyList() },
            )
            val port = proxy.start()
            assertTrue(port > 0)

            Socket().use { client ->
                client.connect(InetSocketAddress(loopback, port), 10_000)
                client.soTimeout = 30_000
                val out = client.getOutputStream()
                val inp = client.getInputStream()
                // SOCKS5 без аутентификации
                out.write(byteArrayOf(5, 1, 0)); out.flush()
                assertTrue("SOCKS5 приветствие не принято", inp.read() == 5 && inp.read() == 0)
                // CONNECT до настоящего адреса Telegram (IPv4), порт 443
                val addr = telegramIp.split('.').map { n -> n.toInt().toByte() }.toByteArray()
                out.write(byteArrayOf(5, 1, 0, 1) + addr + byteArrayOf(0x01, 0xBB.toByte())); out.flush()
                val reply = ByteArray(10)
                var got = 0
                while (got < reply.size) { val n = inp.read(reply, got, reply.size - got); if (n < 0) break; got += n }
                assertTrue("SOCKS5 CONNECT не принят", got == 10 && reply[0] == 5.toByte() && reply[1] == 0.toByte())

                // «Чистый» abridged-транспорт: прокси берёт ЦОД из адреса назначения и идёт в openWs()
                out.write(byteArrayOf(0xEF.toByte())); out.flush()

                // Ждём, пока кандидаты прокси реально начнут подключение к «ЦОДу».
                val deadline = System.currentTimeMillis() + 20_000
                while (accepted.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
                assertTrue("прокси не начал подключение к ЦОДу", accepted.get() > 0)
                val before = accepted.get()

                proxy.stop()
                // Обработчики должны выйти вскоре после stop(): раньше они жили до timeout + 3 с (10 с), а затем
                // ещё до 10 с в запасном прямом TCP до ЦОД. Кандидаты, уже находящиеся в TLS-рукопожатии, доделывают
                // его до своего таймаута — их не считаем: соединение началось до остановки и после неё не открывается.
                val stopDeadline = System.currentTimeMillis() + 3_000
                while (handlerWorkersAlive() > 0 && System.currentTimeMillis() < stopDeadline) Thread.sleep(50)
                val alive = handlerWorkersAlive()
                // Даём «хвосту» шанс проявиться: если кандидаты продолжают подключаться, счётчик вырастет.
                Thread.sleep(1_500)
                val after = accepted.get()
                holders.forEach { s -> runCatching { s.close() } }
                assertTrue("после stop() обработчики должны завершиться, живых: $alive", alive == 0)
                assertEquals("после stop() не должно быть новых подключений к ЦОДу (было $before, стало $after)", before, after)
            }
            runCatching { it.close() }
            dcThread.join(5_000)
        }
    }

    /** Обработчики — потоки пула `tgws`, ожидающие результат `openWs` (CompletableFuture.timedGet). */
    private fun handlerWorkersAlive(): Int = Thread.getAllStackTraces().count { (t, st) ->
        t.isAlive && t.name == "tgws" && st.any { it.className == "java.util.concurrent.CompletableFuture" && it.methodName == "timedGet" }
    }
}
