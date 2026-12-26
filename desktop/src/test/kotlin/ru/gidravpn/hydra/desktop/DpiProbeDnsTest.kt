package ru.gidravpn.hydra.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.dpi.DpiProbe

/** 0.8.6: сравнение системного DNS с публичным (`check_dns_spoof` из blockcheck.sh) — разбор ответа и запрос к серверу. */
class DpiProbeDnsTest {

    /** Ответ на A-запись example.com: имя сжато указателем, затем две записи — CNAME и A. */
    private fun response(ips: List<String>, rcode: Int = 0): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun w(v: Int) = out.write(byteArrayOf(v.toByte()))
        fun text(s: String) { val b = s.toByteArray(); w(b.size); out.write(b, 0, b.size) }
        w(0x12); w(0x34); w(0x81); w(rcode and 0x0F)
        w(0); w(1); w(0); w(3); w(0); w(0); w(0); w(0) // 1 вопрос, 3 ответа (CNAME + 2×A)
        text("example"); text("com")
        w(0); w(0); w(1); w(0); w(1)
        // CNAME example.com -> a.iana-servers.net (указатель 0xC00C на имя вопроса)
        for (v in listOf(0xC0, 0x0C, 0, 5, 0, 1, 0, 0, 0x0E, 0x10, 0, 20)) w(v)
        text("a"); text("iana-servers"); text("net"); w(0)
        // A example.com — по записи на адрес
        for (ip in ips) {
            for (v in listOf(0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0x0E, 0x10, 0, 4)) w(v)
            for (p in ip.split('.')) w(p.toInt())
        }
        return out.toByteArray()
    }

    @Test fun parsesARecordsAndSkipsOtherTypes() {
        val ips = DpiProbe.parseDnsA(response(listOf("93.184.215.14", "1.2.3.4")))
        assertEquals(listOf("93.184.215.14", "1.2.3.4"), ips.map { it.hostAddress })
    }

    @Test fun truncatedOrNegativeAnswerGivesNothing() {
        val full = response(listOf("93.184.215.14"))
        assertTrue(DpiProbe.parseDnsA(full, full.size - 3).isEmpty())
        assertTrue(DpiProbe.parseDnsA(response(emptyList(), rcode = 3)).isEmpty())
    }

    @Test fun queryToUnreachableServerGivesNothingQuickly() {
        val t = System.currentTimeMillis()
        val r = DpiProbe.queryDnsA("example.com", "127.0.0.1", 300)
        assertTrue(r.isEmpty())
        assertTrue("timeout is respected", System.currentTimeMillis() - t < 5000)
    }
}
