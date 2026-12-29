package ru.gidravpn.hydra.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.DnsEndpoint

/** Проверка диапазона порта в DnsEndpoint.parse (0.8.7, аудит). */
class DnsEndpointPortTest {
    private fun port(raw: String) = DnsEndpoint.parse(raw)?.port

    @Test fun plainHostAndDefaultPortsParse() {
        assertEquals(null, port("1.1.1.1"))
        assertEquals(853, port("dns.adguard-dns.com:853"))
        assertEquals(65535, port("1.1.1.1:65535"))
        assertEquals(1, port("1.1.1.1:1"))
    }

    @Test fun zeroNegativeAndOutOfRangeBareHostPortsAreRejected() {
        assertNull(DnsEndpoint.parse("1.1.1.1:0"))
        assertNull(DnsEndpoint.parse("1.1.1.1:65536"))
        assertNull(DnsEndpoint.parse("1.1.1.1:99999"))
        assertNull(DnsEndpoint.parse("1.1.1.1:-1"))
        assertNull(DnsEndpoint.parse("1.1.1.1:abc"))
    }

    @Test fun urlFormsRejectOutOfRangePortAndKeepValid() {
        assertEquals(853, DnsEndpoint.parse("tls://dns.adguard-dns.com:853")?.port)
        assertNull(DnsEndpoint.parse("https://1.1.1.1:70000/dns-query"))
        assertNull(DnsEndpoint.parse("tls://1.1.1.1:0"))
        assertNull(DnsEndpoint.parse("udp://1.1.1.1:99999"))
    }

    @Test fun ipv6StillParses() {
        assertEquals("2606:4700:4700::1111", DnsEndpoint.parse("2606:4700:4700::1111")?.host)
        assertEquals("2606:4700:4700::1111", DnsEndpoint.parse("[2606:4700:4700::1111]")?.host)
    }

    /** 0.8.7 (аудит): `[IPv6]:порт` — стандартная запись (RFC 3986); раньше порт оставался внутри host (`…::1111]:853`) и ядро отказывалось стартовать. */
    @Test fun bracketedIpv6WithPortParsesAndMalformedIpv6IsRejected() {
        val v6 = DnsEndpoint.parse("[2606:4700:4700::1111]:853")
        assertEquals("2606:4700:4700::1111", v6?.host); assertEquals(853, v6?.port); assertTrue(v6!!.isIp)
        assertNull(DnsEndpoint.parse("[2606:4700:4700::1111]:0"))
        assertNull(DnsEndpoint.parse("[2606:4700:4700::1111]:65536"))
        assertNull(DnsEndpoint.parse("[2606:4700:4700::1111]:abc"))
        // IPv6 требует порта в 1..65535, как и остальное
        assertEquals("2606:4700:4700::1111", DnsEndpoint.parse("https://[2606:4700:4700::1111]:853/dns-query")?.host)
        assertEquals(853, DnsEndpoint.parse("tls://[2606:4700:4700::1111]:853")?.port)
        // «похоже на IPv6» — не IPv6: такие строки раньше проходили как адрес сервера
        assertNull(DnsEndpoint.parse("1.1.1.1::"))
        assertNull(DnsEndpoint.parse(":::"))
        assertNull(DnsEndpoint.parse("1:2:3"))
        assertNull(DnsEndpoint.parse("2606:4700:4700::1111]"))
        assertNull(DnsEndpoint.parse("[2606:4700:4700::1111"))
    }
}
