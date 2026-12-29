package ru.gidravpn.hydra.vpn.dns

import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Разбор и сборка IPv4/UDP-пакетов DNS для перехвата в [ru.gidravpn.hydra.vpn.ppp.TunBridge] (движки PPP:
 * SSTP/L2TP/PPTP — их tun читает Kotlin, а не sing-box). Чистые функции над [ByteArray]: юнит-тесты
 * проверяют их без tun-дескриптора. Чек-суммы считаются полностью (RFC 1071): ядро проверяет
 * контрольную сумму IPv4-заголовка на входе в tun, а на tun нет аппаратного offload для UDP.
 *
 * Перехватывается только UDP/53 — системный резолвер Android ходит по UDP, dnsproxy отвечает с EDNS,
 * поэтому усечения, при которых резолвер перешёл бы на TCP, практически не бывает. TCP/53 пропускается
 * в PPP как есть (работает, но без фильтра) — честная обработка TCP потребовала бы полноценного
 * состояния соединения (handshake, порядковые номера, ретрансмиссии).
 */
object DnsPackets {

    const val DNS_PORT = 53
    private const val PROTO_UDP = 17

    /** Исходящий DNS-запрос, вычитанный из tun: кто спросил, у кого, и полезная нагрузка DNS. */
    class Query(val srcIp: ByteArray, val srcPort: Int, val dstIp: ByteArray, val dstPort: Int, val payload: ByteArray)

    /** Запрос ли это DNS по UDP/53 внутри IPv4; null — не DNS или битый пакет. */
    fun parseQuery(packet: ByteArray): Query? {
        if (!isIpv4(packet)) return null
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || packet.size < ihl) return null
        val total = readU16(packet, 2)
        if (total < ihl + 8 || total > packet.size) return null
        if ((packet[9].toInt() and 0xFF) != PROTO_UDP) return null
        val sport = readU16(packet, ihl)
        val dport = readU16(packet, ihl + 2)
        if (dport != DNS_PORT) return null
        val len = readU16(packet, ihl + 4)
        if (len < 8 || len > total - ihl) return null
        return Query(
            srcIp = packet.copyOfRange(12, 16), srcPort = sport,
            dstIp = packet.copyOfRange(16, 20), dstPort = dport,
            payload = packet.copyOfRange(ihl + 8, ihl + len),
        )
    }

    /**
     * UDP-ответ в tun: источник — тот DNS-сервер, о котором спросило приложение, получатель — оно само.
     * [q] — разобранный запрос, [answer] — ответ dnsproxy. Идентификатор DNS-сообщения внутри [answer]
     * тот же, что в запросе (dnsproxy его сохраняет), поэтому резолвер сопоставляет ответ с запросом.
     */
    fun udpAnswer(q: Query, answer: ByteArray, ttl: Int = 64, ipId: Int = 0): ByteArray {
        val udpLen = 8 + answer.size
        val total = 20 + udpLen
        val p = ByteArray(total)
        p[0] = 0x45
        writeU16(p, 2, total)
        writeU16(p, 4, ipId and 0xFFFF)
        p[8] = ttl.toByte()
        p[9] = PROTO_UDP.toByte()
        System.arraycopy(q.dstIp, 0, p, 12, 4)   // src = DNS-сервер из запроса
        System.arraycopy(q.srcIp, 0, p, 16, 4)   // dst = кто спросил
        writeU16(p, 20, q.dstPort)
        writeU16(p, 22, q.srcPort)
        writeU16(p, 24, udpLen)
        writeU16(p, 6, checksum(p, 0, 20))
        System.arraycopy(answer, 0, p, 28, answer.size)
        writeU16(p, 26, 0)
        writeU16(p, 26, udpChecksum(p))
        return p
    }

    /** Адрес, на котором слушает сайдкар (`--listen 127.0.0.1` в [DnsProxyArgs]); только IPv4. */
    const val LOOPBACK_V4 = "127.0.0.1"

    /**
     * UDP-сокет IPv4, привязанный к петле ([LOOPBACK_V4], свободный порт). Сайдкар слушает только `127.0.0.1`
     * (`--listen` в [DnsProxyArgs]), поэтому и проба готовности, и релей DNS говорят с ним с явно IPv4-сокета —
     * не завися от того, какое семейство выберет `DatagramSocket()` по умолчанию на конкретной прошивке.
     */
    fun ipv4UdpSocket(): DatagramSocket = DatagramSocket(null).also { it.bind(loopback(0)) }

    /** Куда переслать запрос: адрес dnsproxy на петле (именно IPv4 — см. [LOOPBACK_V4]). */
    fun loopback(port: Int): InetSocketAddress = InetSocketAddress(InetAddress.getByName(LOOPBACK_V4), port)

    // ----- низкоуровневые помощники -----

    fun isIpv4(p: ByteArray) = p.size >= 20 && (p[0].toInt() and 0xF0) == 0x40

    fun readU16(p: ByteArray, off: Int) = ((p[off].toInt() and 0xFF) shl 8) or (p[off + 1].toInt() and 0xFF)

    fun writeU16(p: ByteArray, off: Int, v: Int) {
        p[off] = ((v ushr 8) and 0xFF).toByte()
        p[off + 1] = (v and 0xFF).toByte()
    }

    /** RFC 1071: сумма 16-битных слов с переносом; нечётный хвост дополняется нулевым байтом. */
    fun checksum(p: ByteArray, off: Int, len: Int): Int {
        var sum = 0
        var i = off
        val end = off + len
        while (i + 1 < end) {
            sum += readU16(p, i)
            i += 2
        }
        if (i < end) sum += (p[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }

    /** UDP-чек-сумма с псевдозаголовком (src, dst, протокол, длина UDP); поле 26–27 в расчёт не входит. */
    private fun udpChecksum(p: ByteArray): Int {
        val udpLen = readU16(p, 24)
        var sum = readU16(p, 12) + readU16(p, 14) + readU16(p, 16) + readU16(p, 18) + PROTO_UDP + udpLen
        var i = 20
        val end = 20 + udpLen
        while (i + 1 < end) {
            if (i != 26) sum += readU16(p, i)
            i += 2
        }
        if (i < end) sum += (p[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        val cs = sum.inv() and 0xFFFF
        return if (cs == 0) 0xFFFF else cs   // 0 в поле означает «нет чек-суммы» — нулевая сумма кодируется 0xFFFF
    }

    /** Читаемый адрес — для журнала. */
    fun ipString(b: ByteArray) = "${b[0].toInt() and 0xFF}.${b[1].toInt() and 0xFF}.${b[2].toInt() and 0xFF}.${b[3].toInt() and 0xFF}"
}
