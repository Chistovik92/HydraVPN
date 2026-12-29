package ru.gidravpn.hydra.vpn.dns

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Проверка готовности dnsproxy — без Android-зависимостей, чтобы проверять юнит-тестом на настоящих сокетах петли
 * ([DnsProbeTest]).
 *
 * Один сокет (IPv4, привязан к петле) живёт до [deadline], запрос повторяется с растущим интервалом. Раньше каждый
 * повтор открывал новый сокет на два интервала (300 мс) — а порт dnsproxy открывается только после загрузки файлов
 * списков (до 2 с на 211 тыс. правил), и все запросы уходили в закрытый порт: на живом устройстве сайдкар «не
 * отвечал» все 5 с и фильтр отключался при работающем dnsproxy (проверка на эмуляторе, 29.12.2026).
 * Годится любой ответ с тем же ID.
 */
internal object DnsProbe {

    /** Интервал повтора растёт от [DnsProxyPolicy.PROBE_INTERVAL_MS] до этого значения. */
    const val MAX_INTERVAL_MS = 500L

    private val ID = byteArrayOf(0x12, 0x34)

    /** Минимальный DNS-запрос A localhost (id 0x1234) — только чтобы услышать любой ответ от слушателя. */
    fun query(): ByteArray = byteArrayOf(
        ID[0], ID[1], 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x09, 'l'.code.toByte(), 'o'.code.toByte(), 'c'.code.toByte(), 'a'.code.toByte(), 'l'.code.toByte(),
        'h'.code.toByte(), 'o'.code.toByte(), 's'.code.toByte(), 't'.code.toByte(), 0x00, 0x00, 0x01, 0x00, 0x01,
    )

    /**
     * Шлёт запрос на [port] и ждёт ответа до [deadline] (мс, [clock]). [stillAlive] — процесс dnsproxy ещё жив:
     * как только он умер, ждать нечего. Любая ошибка сокета — `false`: готовность не бросает исключений.
     */
    fun await(
        port: Int,
        deadline: Long,
        stillAlive: () -> Boolean,
        address: InetAddress = InetAddress.getByName(DnsPackets.LOOPBACK_V4),
        clock: () -> Long = System::currentTimeMillis,
        trace: (String) -> Unit = {},
    ): Boolean = try {
        DnsPackets.ipv4UdpSocket().use { s ->
            val query = query()
            var sends = 0
            while (true) {
                if (!stillAlive()) { trace("процесс умер"); return false }
                val now = clock()
                if (now >= deadline) { trace("deadline, отправок $sends"); return false }
                val remaining = deadline - now
                // Повторяем до самого deadline: dnsproxy сначала читает файлы списков (211 тыс. правил — до 2 с
                // на телефоне) и лишь потом открывает порт. Раньше повторы обрывались через 600 мс — все уходили
                // в закрытый порт, и фильтр отключался при работающем dnsproxy (проверка на эмуляторе, 29.12.2026).
                // Интервал растёт 150→500 мс: пока порт мог вот-вот открыться — часто, дальше — редко.
                val interval = minOf(MAX_INTERVAL_MS, DnsProxyPolicy.PROBE_INTERVAL_MS * (sends + 1))
                s.send(DatagramPacket(query, query.size, address, port))
                sends++
                if (sends == 1) trace("сокет ${s.localAddress}:${s.localPort} → $address:$port")
                s.soTimeout = minOf(interval, remaining).toInt().coerceAtLeast(1)
                val buf = ByteArray(512)
                val p = DatagramPacket(buf, buf.size)
                try {
                    s.receive(p)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                // Чужая датаграмма (другой порт или ID) — не ответ dnsproxy: игнорируем и ждём дальше до deadline.
                if (p.port == port && buf[0] == ID[0] && buf[1] == ID[1]) return true
                trace("чужая датаграмма от ${p.address}:${p.port}")
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
    } catch (e: Exception) {
        trace("ошибка сокета: $e")
        false
    }
}
