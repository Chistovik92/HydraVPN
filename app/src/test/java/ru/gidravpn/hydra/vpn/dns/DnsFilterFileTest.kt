package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.DnsEndpoint

/**
 * «Полный фильтр (dnsproxy)» (0.8.7): файл списка для `--filter-file` и флаги запуска dnsproxy.
 *
 * Поставляемый ассет — домены построчно с заголовками `!`; матчер в патче dnsproxy понимает правила
 * AdGuard, поэтому домен обязан превратиться в `||domain^` (суффикс: сам домен и все поддомены).
 * Всё, что не домен, в файл попадать не должно — иначе движок логирует «skipped» на каждую строку.
 */
class DnsFilterFileTest {

    @Test fun plainDomainBecomesAdGuardSuffixRule() {
        val g = DnsFilterFile.generate("ad.example-test.com\n")
        assertEquals("! Hydra VPN: AdGuard DNS Filter — сгенерировано для dnsproxy (--filter-file)\n||ad.example-test.com^\n", g.text)
        assertEquals(1, g.domains)
        assertEquals(0, g.skipped)
    }

    @Test fun commentsBlankLinesAndHeadersAreIgnored() {
        val g = DnsFilterFile.generate("! Title: AdGuard DNS filter\n# comment\n\n\nexample.com\n")
        assertEquals(1, g.domains)
        assertEquals(0, g.skipped)
        assertTrue(g.text.endsWith("||example.com^\n"))
        assertFalse("заголовок не должен попасть в правила", g.text.contains("Title"))
    }

    @Test fun upperCaseAndWhitespaceAreNormalised() {
        val g = DnsFilterFile.generate("  Ad.Example.COM  \r\n\tTracker.Net\t\n")
        assertEquals(2, g.domains)
        assertTrue(g.text.contains("||ad.example.com^\n"))
        assertTrue(g.text.contains("||tracker.net^\n"))
    }

    @Test fun duplicatesAreDropped() {
        val g = DnsFilterFile.generate("a.com\nb.com\na.com\nA.COM\n")
        assertEquals(2, g.domains)
        assertEquals(g.text.split("||a.com^").size - 1, 1)
    }

    @Test fun nonDomainsAreSkippedAndCounted() {
        val g = DnsFilterFile.generate(
            "||wildcard.example^\n" +
            "@@||exception.example^\n" +
            "/ads/*.js\n" +
            "example.com\$third-party\n" +
            "https://bad.example/path\n" +
            "-leadinghyphen.com\n" +
            "double..dot.com\n" +
            "ok.com\n",
        )
        assertEquals(1, g.domains)
        assertEquals("все остальные строки — не домены", 7, g.skipped)
        assertTrue(g.text.endsWith("||ok.com^\n"))
        assertFalse(g.text.contains("wildcard"))
        assertFalse(g.text.contains("\$third-party"))
    }

    @Test fun emptyAssetGivesOnlyHeader() {
        val g = DnsFilterFile.generate("")
        assertEquals(DnsFilterFile.HEADER + "\n", g.text)
        assertEquals(0, g.domains)
    }

    @Test fun generatedRulesAreExactlyWhatTheDnsproxyMatcherAccepts() {
        // Строка вида `||host^` — единственная форма, которую патч читает без Skipped.
        val g = DnsFilterFile.generate("x.example\ny.z.example\n")
        val rules = g.text.lineSequence().filter { it.isNotEmpty() && !it.startsWith("!") }.toList()
        assertTrue(rules.all { it.startsWith("||") && it.endsWith("^") && it.count { c -> c == '|' } == 2 })
    }
}

/** Флаги запуска dnsproxy: адрес петли, порт, апстрим из DNS-пресета, файл списка. */
class DnsProxyArgsTest {

    @Test fun listenIsLoopbackOnly() {
        val args = DnsProxyArgs.build(5353, "/data/f.txt", DnsEndpoint.doh("1.1.1.1"))
        assertEquals("127.0.0.1", args[args.indexOf("--listen") + 1])
        assertEquals("5353", args[args.indexOf("--port") + 1])
        assertEquals("/data/f.txt", args[args.indexOf("--filter-file") + 1])
    }

    @Test fun dohPresetBecomesHttpsUpstream() {
        assertEquals("https://1.1.1.1/dns-query", DnsProxyArgs.upstream(DnsEndpoint.doh("1.1.1.1")))
        assertEquals("https://dns.adguard-dns.com/dns-query", DnsProxyArgs.upstream(DnsEndpoint.parse("https://dns.adguard-dns.com/dns-query")))
    }

    @Test fun dohWithCustomPortAndPathIsPreserved() {
        assertEquals("https://doh.example:8443/api/v1/dns", DnsProxyArgs.upstream(DnsEndpoint.parse("https://doh.example:8443/api/v1/dns")))
    }

    @Test fun dotPresetBecomesTlsUpstream() {
        assertEquals("tls://dns.adguard-dns.com", DnsProxyArgs.upstream(DnsEndpoint.parse("tls://dns.adguard-dns.com")))
        assertEquals("tls://dot.example:8853", DnsProxyArgs.upstream(DnsEndpoint.parse("tls://dot.example:8853")))
    }

    @Test fun plainUdpPresetBecomesUdpUpstream() {
        assertEquals("udp://9.9.9.9", DnsProxyArgs.upstream(DnsEndpoint.parse("udp://9.9.9.9")))
        assertEquals("udp://dns.example:5353", DnsProxyArgs.upstream(DnsEndpoint.parse("udp://dns.example:5353")))
    }

    @Test fun ipv6HostIsBracketed() {
        val e = DnsEndpoint.parse("2606:4700:4700::1111")!!
        assertEquals("https://[2606:4700:4700::1111]/dns-query", DnsProxyArgs.upstream(e))
    }

    @Test fun systemPresetIsNullButBuildAlwaysPassesAnUpstream() {
        // На Android у dnsproxy нет системного резолвера (/etc/resolv.conf) — без --upstream он бы не резолвил.
        assertNull(DnsProxyArgs.upstream(null))
        val args = DnsProxyArgs.build(5353, "/f", null)
        val i = args.indexOf("--upstream")
        assertTrue("апстрим обязан быть задан явно", i >= 0)
        assertEquals("https://1.1.1.1/dns-query", args[i + 1])
    }

    @Test fun buildRejectsPortOutOfRange() {
        for (bad in listOf(0, 65536, -1)) {
            val rejected = runCatching { DnsProxyArgs.build(bad, "/f", null) }.exceptionOrNull()
            assertTrue("порт $bad должен быть отклонён, а получили $rejected", rejected is IllegalArgumentException)
        }
    }

    @Test fun bootstrapIsAlwaysPlainIpNotHostname() {
        val args = DnsProxyArgs.build(5353, "/f", DnsEndpoint.parse("tls://dot.example"))
        assertEquals("1.1.1.1", args[args.indexOf("--bootstrap") + 1])
    }

    @Test fun http3IsDisabledSoNoQuicOnMobile() {
        val args = DnsProxyArgs.build(5353, "/f", null)
        assertTrue(args.contains("--http3=false"))
    }
}
