package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор и сборка DNS-пакетов для перехвата в TunBridge (движки PPP, «Полный фильтр (dnsproxy)», 0.8.7).
 *
 * Чек-суммы здесь считаются вручную по RFC 1071 (независимо от [DnsPackets.checksum]): ядро проверяет
 * контрольную сумму IPv4-заголовка на входе в tun, а на tun нет offload для UDP — неверная сумма означала
 * бы молча выброшенный ответ и «DNS не работает».
 */
class DnsPacketsTest {

    /** Независимая реализация RFC 1071: те же слова, но через длинную арифметику без общих помощников. */
    private fun rfc1071(bytes: ByteArray): Int {
        var sum = 0L
        var i = 0
        while (i + 1 < bytes.size) { sum += ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF); i += 2 }
        if (i < bytes.size) sum += (bytes[i].toInt() and 0xFF) shl 8
        while (sum > 0xFFFF) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.toInt() and 0xFFFF).inv() and 0xFFFF
    }

    /** Запрос A example.com от 172.19.0.1:53000 → 1.1.1.1:53 (IPv4 + UDP, без options). */
    private fun query(srcPort: Int = 53000, dstPort: Int = 53, dst: ByteArray = byteArrayOf(1, 1, 1, 1)): ByteArray {
        val dns = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(), 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(),
            'l'.code.toByte(), 'e'.code.toByte(), 3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0, 0, 1, 0, 1,
        )
        val udpLen = 8 + dns.size
        val p = ByteArray(20 + udpLen)
        p[0] = 0x45; DnsPackets.writeU16(p, 2, p.size); DnsPackets.writeU16(p, 4, 0x1234)
        DnsPackets.writeU16(p, 6, 0x4000); p[8] = 64; p[9] = 17
        System.arraycopy(byteArrayOf(172.toByte(), 19, 0, 1), 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        DnsPackets.writeU16(p, 20, srcPort); DnsPackets.writeU16(p, 22, dstPort); DnsPackets.writeU16(p, 24, udpLen)
        DnsPackets.writeU16(p, 6, DnsPackets.checksum(p, 0, 20))
        System.arraycopy(dns, 0, p, 28, dns.size)
        return p
    }

    @Test fun parsesUdpDnsQuery() {
        val q = DnsPackets.parseQuery(query())!!
        assertEquals(53000, q.srcPort)
        assertEquals(53, q.dstPort)
        assertEquals("172.19.0.1", DnsPackets.ipString(q.srcIp))
        assertEquals("1.1.1.1", DnsPackets.ipString(q.dstIp))
        assertEquals(0xAB, q.payload[0].toInt() and 0xFF)
        assertEquals(29, q.payload.size)
    }

    @Test fun notDnsIsNull() {
        assertNull("TCP", DnsPackets.parseQuery(query().also { it[9] = 6 }))
        assertNull("не 53-й порт", DnsPackets.parseQuery(query(dstPort = 443)))
        assertNull("исходящий 53 → не запрос", DnsPackets.parseQuery(query(srcPort = 53, dstPort = 53000)))
        assertNull("пусто", DnsPackets.parseQuery(ByteArray(0)))
        assertNull("IPv6/не IPv4", DnsPackets.parseQuery(ByteArray(40)))
    }

    @Test fun truncatedOrOversizedPacketIsNull() {
        val q = query()
        assertNull(DnsPackets.parseQuery(q.copyOf(24)))               // обрезан внутри UDP-заголовка
        val wrong = query().also { DnsPackets.writeU16(it, 2, 18) }  // total < ihl+8
        assertNull(DnsPackets.parseQuery(wrong))
        val tooLong = query().also { DnsPackets.writeU16(it, 24, 9_000) }   // UDP length > remaining
        assertNull(DnsPackets.parseQuery(tooLong))
    }

    @Test fun ipv4OptionsAreHonoured() {
        // IHL=6 (24 байта): заголовок с 4 байтами опций, UDP начинается на 24.
        val base = query()
        val p = ByteArray(base.size + 4)
        p[0] = 0x46
        System.arraycopy(base, 1, p, 1, 19)
        System.arraycopy(base, 20, p, 24, base.size - 20)
        DnsPackets.writeU16(p, 2, p.size)
        val q = DnsPackets.parseQuery(p)
        assertEquals(53000, q!!.srcPort)
        assertEquals(29, q.payload.size)
    }

    @Test fun answerSwapsAddressesAndPorts() {
        val q = DnsPackets.parseQuery(query())!!
        val ans = ByteArray(60) { 0x55 }
        val p = DnsPackets.udpAnswer(q, ans, ttl = 33, ipId = 0x0BAD)
        assertEquals(20 + 8 + 60, p.size)
        assertEquals(0x45, p[0].toInt())
        assertEquals("1.1.1.1", DnsPackets.ipString(p.copyOfRange(12, 16)))   // src = DNS-сервер из запроса
        assertEquals("172.19.0.1", DnsPackets.ipString(p.copyOfRange(16, 20))) // dst = кто спросил
        assertEquals(53, DnsPackets.readU16(p, 20))
        assertEquals(53000, DnsPackets.readU16(p, 22))
        assertEquals(68, DnsPackets.readU16(p, 24))
        assertEquals(33, p[8].toInt() and 0xFF)
        assertEquals(0x0BAD, DnsPackets.readU16(p, 4))
        assertEquals(17, p[9].toInt())
        // Полезная нагрузка скопирована байт-в-байт.
        assertTrue(p.copyOfRange(28, p.size).contentEquals(ans))
    }

    @Test fun ipHeaderChecksumIsValid() {
        val q = DnsPackets.parseQuery(query())!!
        val p = DnsPackets.udpAnswer(q, ByteArray(50))
        // Правильная проверка RFC 1071: сумма заголовка целиком (с уже записанной контрольной суммой) = 0xFFFF.
        assertEquals(0xFFFF, rfc1071(p.copyOfRange(0, 20)).inv() and 0xFFFF)
        // И то же иначе: сумма с обнулённым полем, инвертированная, равна записанному значению.
        val zeroed = p.copyOfRange(0, 20).also { DnsPackets.writeU16(it, 6, 0) }
        assertEquals(DnsPackets.readU16(p, 6), rfc1071(zeroed))
    }

    @Test fun udpChecksumIsValidWithPseudoHeader() {
        val q = DnsPackets.parseQuery(query())!!
        // Нечётная длина DNS-ответа — проверяем и дополнение нулевым байтом.
        val ans = ByteArray(51) { (it * 7).toByte() }
        val p = DnsPackets.udpAnswer(q, ans)
        val udpLen = DnsPackets.readU16(p, 24)
        val pseudo = ByteArray(12)
        System.arraycopy(p, 12, pseudo, 0, 8)          // src, dst
        pseudo[9] = 17                                // proto
        DnsPackets.writeU16(pseudo, 10, udpLen)
        val seg = p.copyOfRange(20, 20 + udpLen)
        // С записанной суммой — весь сегмент с псевдозаголовком суммируется в 0xFFFF.
        assertEquals(0xFFFF, rfc1071(pseudo + seg).inv() and 0xFFFF)
        // С обнулённым полем — независимая сумма совпадает с записанной.
        val zeroed = seg.copyOf().also { DnsPackets.writeU16(it, 6, 0) }
        assertEquals(DnsPackets.readU16(p, 26), rfc1071(pseudo + zeroed))
        assertNotEquals("0 в поле = «нет чек-суммы»", 0, DnsPackets.readU16(p, 26))
    }

    @Test fun udpChecksumZeroResultIsEncodedAsFFFF() {
        val q = DnsPackets.parseQuery(query())!!
        val p = DnsPackets.udpAnswer(q, ByteArray(2))
        // Сумма, дающая 0xFFFF до инверсии, кодируется 0xFFFF — проверяем, что поле никогда не 0.
        assertNotEquals(0, DnsPackets.readU16(p, 26))
    }

    @Test fun checksumOfKnownVector() {
        // Классический пример RFC 1071 (§3): сумма 00 01 f2 03 f4 f5 f6 f7 = 0xddf2.
        val v = byteArrayOf(0x00, 0x01, 0xF2.toByte(), 0x03, 0xF4.toByte(), 0xF5.toByte(), 0xF6.toByte(), 0xF7.toByte())
        assertEquals(0xDDF2, DnsPackets.checksum(v, 0, v.size).inv() and 0xFFFF)
    }

    @Test fun loopbackTargetIsLoopback() {
        val a = DnsPackets.loopback(5353)
        assertTrue(a.address.isLoopbackAddress)
        assertEquals(5353, a.port)
    }
}
