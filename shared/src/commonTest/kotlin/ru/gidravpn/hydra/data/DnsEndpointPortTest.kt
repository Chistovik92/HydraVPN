package ru.gidravpn.hydra.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    }
}
