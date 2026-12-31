package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Свой домен и сертификат» для AdGuard Home (0.8.7, [AdGuardTls]): lego v5.10.3, DNS-01/HTTP-01, шифрованный DNS и откат. */
class AdGuardTlsTest {
    private val pw = "p" + "x".repeat(39)
    private val token = "C" + "f".repeat(39)
    private val rHttp = AdGuardTlsRequest(listOf("dns.example.com"), AdGuardTls.METHOD_HTTP, doh = true, dot = true)
    private val rCf = AdGuardTlsRequest(listOf("dns.example.com", "dns2.example.com"), AdGuardTls.METHOD_CLOUDFLARE, token, doq = true)
    private val srv = MyServer(id = "s", name = "s", host = "203.0.113.5", fingerprint = "x",
        panel = PanelInstance(PanelKind.ADGUARD, "http://h:3000/", "hyabc123", pw, "", "v1.0.3"))

    @Test fun legoPinsAreReleaseChecksums() {
        assertEquals("v5.10.3", AdGuardTls.LEGO_VERSION)
        assertEquals("go-acme/lego", AdGuardTls.LEGO_REPO)
        assertEquals("https://github.com/go-acme/lego/releases/download/v5.10.3/lego_5.10.3_linux_amd64.tar.gz", AdGuardTls.legoUrl("amd64"))
        assertEquals("7cc659e72831edb002a772269b8c23eddb258f620ab2b3406bda52ea3223aa24", AdGuardTls.pinnedSha256("amd64"))
        assertEquals("0332bfe7917da3799c1d0e0cba9e4720bdcb757cd7bd2d25495580079be42999", AdGuardTls.pinnedSha256("arm64"))
        assertNull(AdGuardTls.pinnedSha256("armv7"))
        assertFalse(AdGuardTls.fetchLegoCommand("amd64").contains(token))
    }

    @Test fun hostAndTokenValidation() {
        assertTrue(AdGuardTls.validHost("dns.example.com"))
        assertTrue(AdGuardTls.validHost("a-b.example.co.uk"))
        assertFalse(AdGuardTls.validHost("*.example.com"))
        assertFalse(AdGuardTls.validHost("http://example.com"))
        assertFalse(AdGuardTls.validHost("localhost"))
        assertFalse(AdGuardTls.validHost("EXAMPLE.COM"))
        assertTrue(AdGuardTls.validToken(token))
        assertFalse(AdGuardTls.validToken("short"))
        assertFalse(AdGuardTls.validToken("bad token with spaces"))
    }

    @Test fun planBuildsWithPinnedLegoAndNoSecretsInCommands() {
        val plan = AdGuardTls.steps("amd64", "ufw", "hyabc123", pw, rCf)
        assertThatPlanIsSane(plan, rCf)
        val tokenStep = plan.single { it.id == "agt-token" }
        assertEquals(384, tokenStep.upload!!.mode)
        assertEquals(AdGuardTls.TOKEN_FILE, tokenStep.upload!!.path)
        assertTrue(String(tokenStep.upload!!.data).trim() == token)
        assertTrue(plan.none { it.command.orEmpty().contains(token) || it.command.orEmpty().contains(pw) })
        assertTrue(plan.single { it.id == "agt-issue" }.command!!.contains("CF_DNS_API_TOKEN_FILE=${AdGuardTls.TOKEN_FILE}"))
        assertTrue(plan.single { it.id == "agt-issue" }.command!!.contains("--dns cloudflare"))
        assertTrue(plan.none { it.id == "agt-fw-80" })
    }

    @Test fun httpPlanOpensPort80AndNoToken() {
        val plan = AdGuardTls.steps("arm64", "firewalld", "hyabc123", pw, rHttp)
        assertThatPlanIsSane(plan, rHttp)
        assertTrue(plan.any { it.id == "agt-fw-80" })
        assertTrue(plan.none { it.id == "agt-token" })
        assertTrue(plan.single { it.id == "agt-issue" }.command!!.contains("--http"))
    }

    private fun assertThatPlanIsSane(plan: List<Step>, r: AdGuardTlsRequest) {
        val ids = plan.map { it.id }
        assertTrue(ids.first() == "agt-os" && ids.last() == "agt-mark", ids.toString())
        for ((a, b) in listOf("agt-os" to "agt-domain", "agt-domain" to "agt-ports", "agt-ports" to "agt-tools",
            "agt-tools" to "agt-lego", "agt-lego" to "agt-issue", "agt-issue" to "agt-install",
            "agt-install" to "agt-safe", "agt-safe" to "agt-configure", "agt-configure" to "agt-verify",
            "agt-verify" to "agt-timer", "agt-timer" to "agt-mark")) {
            assertTrue(ids.indexOf(a) in 0 until ids.indexOf(b), "$a должен идти раньше $b: $ids")
        }
        val lego = plan.single { it.id == "agt-lego" }.command!!
        assertTrue("sha256sum -c" in lego && (AdGuardTls.pinnedSha256("amd64")!! in lego || AdGuardTls.pinnedSha256("arm64")!! in lego), lego)
        assertEquals(384, plan.single { it.id == "agt-login-file" }.upload!!.mode)
        val body = JSONObject(String(plan.single { it.id == "agt-body" }.upload!!.data))
        assertEquals(r.primaryHost, body.getString("server_name"))
        assertEquals(AdGuardTls.CERT, body.getString("certificate_path"))
        assertEquals(AdGuardTls.KEY, body.getString("private_key_path"))
        assertEquals(if (r.doh) 443 else 0, body.getInt("port_https"))
        assertEquals(if (r.dot) 853 else 0, body.getInt("port_dns_over_tls"))
        assertEquals(if (r.doq) 853 else 0, body.getInt("port_dns_over_quic"))
        assertTrue(plan.any { it.rollback != null })
    }

    @Test fun rejectsInvalidRequests() {
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("armv7", "none", "hyabc123", pw, rHttp) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(hosts = emptyList())) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(hosts = List(6) { "h$it.example.com" })) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(hosts = listOf("*.example.com"))) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rCf.copy(cloudflareToken = "")) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(doh = false, dot = false, doq = false)) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(openWeb = true)) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", pw, rHttp.copy(doh = true, openWeb = true)) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "Bad User", pw, rHttp) }
        assertFailsWith<IllegalArgumentException> { AdGuardTls.steps("amd64", "none", "hyabc123", "short", rHttp) }
    }

    @Test fun renewalAndUninstallAreSelfContained() {
        val renew = AdGuardTls.renewScript("amd64", rCf)
        assertTrue(renew.contains("lego run") && renew.contains("--renew-days 30") && renew.contains("CF_DNS_API_TOKEN_FILE="))
        assertTrue(renew.contains(AdGuardTls.pinnedSha256("amd64")!!))
        assertTrue(AdGuardTls.renewTimerUnit().contains("OnCalendar=daily"))
        assertTrue(AdGuardTls.ensureTimerCommand().contains("systemctl enable --now ${AdGuardTls.TIMER}.timer"))
        val un = AdGuardTls.uninstallSteps()
        assertEquals("agt-remove", un.first().id)
        assertTrue(un.first().command!!.contains("systemctl disable --now ${AdGuardTls.TIMER}.timer"))
        assertTrue(un.first().command!!.contains("rm -rf ${AdGuardTls.ACME_DIR}"))
        assertTrue(un.first().command!!.contains("/control/tls/configure") == false)
        val unSaved = AdGuardTls.uninstallSteps("hyabc123", pw)
        assertTrue(unSaved.first().command!!.contains("/control/tls/configure") && unSaved.first().command!!.contains("\"enabled\":false"))
        assertTrue(unSaved.first().upload!!.mode == 384)
        assertTrue(unSaved.first().upload!!.path.startsWith("/tmp/") && unSaved.first().command!!.contains("--data-binary @${unSaved.first().upload!!.path}"))
        assertTrue(un.drop(1).all { step -> step.command!! == ServerOps.closePortCommand(step.id.removePrefix("agt-fw-").replaceFirst('-', '/')) })
        assertEquals(AdGuardTls.ALL_PORTS.size, un.size - 1)
    }

    @Test fun endpointsParsedFromStatusAndForm() {
        val ep = AdGuardTls.parseEndpoints("dns.example.com", "443 853 853")
        assertEquals("dns.example.com", ep!!.host)
        assertTrue(ep.doh && ep.dot && ep.doq && ep.configured)
        assertEquals("https://dns.example.com/dns-query", ep.dohUrl)
        assertEquals("tls://dns.example.com", ep.dotUrl)
        val onlyDot = AdGuardTls.parseEndpoints("dns.example.com", "0 853 0")!!
        assertFalse(onlyDot.doh || onlyDot.doq); assertTrue(onlyDot.dot)
        assertNull(AdGuardTls.parseEndpoints("bad host", "443 853 853"))
        assertNull(ServerOps.parseStatus("---END").adguardTls)
        assertTrue(ServerOps.statusCommand().contains("ADGUARD_TLS="))
        assertTrue(ServerOps.statusCommand().contains("ADGUARD_TLS_PORTS="))
        val st = ServerOps.parseStatus("ADGUARD_TLS=dns.example.com\nADGUARD_TLS_PORTS=443 853 0\n---END")
        assertEquals("dns.example.com", st.adguardTls!!.host)
        assertTrue(st.adguardTls!!.doh && st.adguardTls!!.dot && !st.adguardTls!!.doq)

        val form = ServiceForm(ServerKind.ADGUARD_TLS, tlsHosts = "DNS.Example.COM, dns2.example.com",
            tlsMethod = AdGuardTls.METHOD_CLOUDFLARE, tlsCloudflareToken = token, tlsDoh = true, tlsDot = true)
        val req = form.tlsRequest()
        assertEquals(listOf("dns.example.com", "dns2.example.com"), req.hosts)
        assertEquals(AdGuardTls.METHOD_CLOUDFLARE, req.method)
        assertTrue(req.doh && req.dot && !req.doq)
    }

    @Test fun previewAndDeployUseSavedPanelCredentials() {
        val svc = MyServerService { error("no bundle") }
        val plan = svc.planPreviewAdGuardTls("amd64", "ufw", srv, rHttp)
        assertThatPlanIsSane(plan, rHttp)
        assertTrue(JSONObject(String(plan.single { it.id == "agt-login-file" }.upload!!.data)).getString("name") == "hyabc123")
        assertFailsWith<IllegalArgumentException> { svc.planPreviewAdGuardTls("amd64", "ufw", srv.copy(panel = null), rHttp) }
    }

    @Test fun tlsOnlyRemovalKeepsAdGuardHomeRunning() {
        val upload = mutableListOf<Pair<String, ByteArray>>()
        val steps = mutableListOf<String>()
        val ssh = object : SshSession {
            override fun exec(command: String, onLine: (String) -> Unit): ExecResult { steps += command; return ExecResult(0, "") }
            override fun upload(data: ByteArray, remotePath: String, mode: Int) { upload += remotePath to data }
            override fun close() {}
        }
        val svc = MyServerService { error("no bundle") }
        val res = svc.uninstallAdGuardTls(srv, Installer(ssh, onEvent = { }))
        assertEquals(srv, res)
        assertEquals(AdGuardTls.ALL_PORTS.size + 2, steps.size)
        assertTrue(steps.any { it.contains(AdGuardPanel.uninstallCommand()) == false && it.contains("systemctl disable --now ${AdGuardTls.TIMER}.timer") && it.contains("/control/tls/configure") })
        assertTrue(upload.any { (path, data) -> String(data).contains(pw) && path.startsWith("/tmp/") })
        assertTrue(steps.none { it.contains("systemctl disable --now ${AdGuardPanel.SERVICE}") || it.contains("./${AdGuardPanel.SERVICE} -s uninstall") })
    }

    @Test fun uninstallPanelClosesTlsPortsAndWipeRemovesTimer() {
        val steps = mutableListOf<String>()
        val ssh = object : SshSession {
            override fun exec(command: String, onLine: (String) -> Unit): ExecResult { steps += command; return ExecResult(0, "") }
            override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
            override fun close() {}
        }
        val svc = MyServerService { error("no bundle") }
        val res = svc.uninstallPanel(srv, Installer(ssh, onEvent = { }))
        assertEquals(null, res!!.panel)
        assertTrue(steps.any { it.contains("systemctl disable --now ${AdGuardTls.TIMER}.timer") && it.contains(AdGuardPanel.uninstallCommand("")) })
        assertEquals(AdGuardTls.ALL_PORTS.size, steps.count { p -> AdGuardTls.ALL_PORTS.any { port -> ServerOps.closePortCommand(port) == p } })
    }
}
