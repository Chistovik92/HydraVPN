package ru.gidravpn.hydra.desktop

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.dpi.DpiProbe

/**
 * Мастер подбора (0.8.5): вердикт «блокировка по IP» — группа не открылась ни с одной стратегией,
 * и её серверы не отвечают даже на уровне TCP.
 */
class DpiProbeIpBlockTest {

    /**
     * Фейковый `ciadpi`: SOCKS5 без авторизации. На CONNECT хостам вида `blocked*` не отвечает вовсе
     * (так выглядит TCP-таймаут у провайдера), остальным отвечает успехом. TLS не умеет — по HTTPS ничего не открывается.
     */
    private class FakeCiadpi : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        @Volatile private var closed = false
        val port get() = server.localPort

        init {
            Thread {
                while (!closed) {
                    val s = try { server.accept() } catch (_: Exception) { break }
                    Thread {
                        try {
                            s.soTimeout = 15_000
                            val inp = s.getInputStream()
                            val out = s.getOutputStream()
                            // Приветствие: 05 NMETHODS METHODS…
                            if (inp.read() != 5) return@Thread
                            inp.readNBytes(inp.read())
                            out.write(byteArrayOf(5, 0)); out.flush()
                            // Запрос: 05 CMD RSV ATYP АДРЕС ПОРТ
                            if (inp.read() != 5) return@Thread
                            inp.read(); inp.read()
                            val host = when (inp.read()) {
                                1 -> inp.readNBytes(4).joinToString(".")
                                3 -> String(inp.readNBytes(inp.read()))
                                else -> { inp.readNBytes(16); "?" }
                            }
                            inp.readNBytes(2)
                            if (host.startsWith("blocked")) TimeUnit.SECONDS.sleep(30)
                            else { out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush() }
                        } catch (_: Exception) {
                        } finally { runCatching { s.close() } }                    }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }

        override fun close() {
            closed = true
            runCatching { server.close() }
        }
    }

    @Test fun `tcp check sees reachable hosts and silent ones`() {
        FakeCiadpi().use { fake ->
            assertTrue(DpiProbe.tcpReachable("good.example", fake.port, 2_000))
            assertTrue(DpiProbe.tcpReachable("https://good.example/path", fake.port, 2_000))
            assertTrue(DpiProbe.tcpReachable("https://127.0.0.1/", fake.port, 2_000))      // адрес, а не имя
            assertFalse(DpiProbe.tcpReachable("blocked.example", fake.port, 300))
            assertFalse(DpiProbe.tcpReachable("https://", fake.port, 2_000))                // некорректный адрес
        }
    }

    @Test fun `only a group without a single tcp answer is reported as ip-blocked`() {
        FakeCiadpi().use { fake ->
            // 0.8.6: блокировка по IP проверяется напрямую по каждому адресу (как netcat в blockcheck2), поэтому адреса настоящие:
            // порт 1 закрыт, порт фейкового прокси открыт. По HTTPS не открывается ничего — фейк не умеет TLS.
            val groups = linkedMapOf(
                "telegram" to listOf("https://127.0.0.1:1/"),
                "general" to listOf("https://127.0.0.1:${fake.port}/"),   // порт отвечает — не блокировка по IP
            )
            val verdicts = mutableListOf<Set<String>>()
            val all = mutableListOf<DpiProbe.Diagnostics>()
            val results = runBlocking {
                DpiProbe.run(listOf("-o 2 -d 2"), groups, fake.port, timeoutMs = 300, cleanHost = "127.0.0.1",
                    start = { java.io.Closeable { } }, onIpBlocked = { verdicts += it }, onDiagnosed = { all += it })
            }
            assertEquals(listOf(setOf("telegram")), verdicts)
            assertEquals(setOf("telegram"), all.last().ipBlocked)
            assertEquals(emptySet<String>(), all.last().unresolved)
            assertEquals(0, results.single().ok)
            assertEquals(listOf(0, 0), results.single().groups.map { it.ok })
        }
    }

    @Test fun `redirect to a foreign host is suspicious, same-site redirects are not`() {
        // curl_test_http из blockcheck2: код 301/302/307/308 с Location на чужой домен — подмена ответа.
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "http://zapret-info.zsid.ru/answer"))
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "HTTPS://Blocked.Example/"))
        assertTrue(DpiProbe.suspiciousRedirect("rutracker.org", "http://[::1]:8080/x"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "https://rutracker.org/forum/"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "https://www.rutracker.org/"))
        assertFalse(DpiProbe.suspiciousRedirect("www.rutracker.org", "https://rutracker.org/"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", "/forum/index.php"))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", null))
        assertFalse(DpiProbe.suspiciousRedirect("rutracker.org", " "))
    }

    @Test fun `stub addresses are bogus, public ones are fine`() {
        // Системный DNS отдаёт заглушки вместо заблокированного домена — так выглядит подмена DNS.
        for (s in listOf("127.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.0.1", "192.168.1.1", "100.64.0.1", "240.0.0.1", "::1", "fc00::1", "fe80::1"))
            assertTrue(s, DpiProbe.isBogus(java.net.InetAddress.getByName(s)))
        for (s in listOf("8.8.8.8", "1.1.1.1", "104.16.1.1", "2606:4700::1111", "2a02:6b8::feed"))
            assertFalse(s, DpiProbe.isBogus(java.net.InetAddress.getByName(s)))
    }

    @Test fun `redirect check is false when the proxy answers no http`() {
        FakeCiadpi().use { fake -> assertFalse(DpiProbe.httpRedirect("https://127.0.0.1:${fake.port}/", fake.port, 300)) }
    }

    // ---- 0.8.6: уровни скана, принудительные TLS и подмена IP (blockcheck.sh:1322, 1752-1754, 735-752, 1697-1727)

    /** Локальный TLS-сервер с самоподписанным сертификатом: принимает рукопожатия только выбранных [versions]; [refuseSni] — имя, с которым не отвечает. */
    private class TlsServer(vararg versions: String, private val refuseSni: String? = null) : Closeable {
        private val server: javax.net.ssl.SSLServerSocket
        init {
            val ks = java.security.KeyStore.getInstance("PKCS12").apply {
                load(java.util.Base64.getDecoder().decode(LOCALHOST_P12_BASE64).inputStream(), "hydra-test".toCharArray())
            }
            val pw = "hydra-test".toCharArray()
            val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pw) }
            val ctx = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            server = ctx.serverSocketFactory.createServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) as javax.net.ssl.SSLServerSocket
            server.enabledProtocols = versions
            if (refuseSni != null) {
                val params = server.sslParameters
                params.setSNIMatchers(listOf(object : javax.net.ssl.SNIMatcher(0) {           // 0 = host_name
                    override fun matches(serverName: javax.net.ssl.SNIServerName) = String(serverName.encoded) != refuseSni
                }))
                server.setSSLParameters(params)
            }
            Thread {
                while (!server.isClosed) {
                    val s = try { server.accept() } catch (_: Exception) { break }
                    Thread {
                        runCatching {
                            s.soTimeout = 5_000
                            // Сначала дочитываем запрос до конца: если закрыть сокет с непрочитанными данными клиента,
                            // Windows шлёт RST, и клиент теряет ещё не прочитанный ответ (тест падает под нагрузкой).
                            val inp = s.getInputStream()
                            var tail = 0
                            var n = 0
                            while (tail != 0x0d0a0d0a && n < 65536) {
                                val b = inp.read(); if (b < 0) break
                                n++; tail = (tail shl 8) or b
                            }
                            // Первый ответ запускает рукопожатие; с unacceptable SNI сервер рвёт соединение до ответа.
                            val out = s.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush()
                        }
                        runCatching { s.close() }
                    }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }
        val port get() = server.localPort
        override fun close() { runCatching { server.close() } }
    }

    /** Фейковый движок на заданном порту: SOCKS5 без авторизации; с [relay] пересылает всё туда, иначе закрывает соединение («сайт закрыт»). */
    private class FakeEngine(port: Int, private val relay: Int? = null) : Closeable {
        // reuseAddress: мастер запускает движки на одном порту подряд, прежний слушатель закрывается не мгновенно
        private val server = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16) }
        @Volatile private var closed = false
        init {
            Thread {
                while (!closed) {
                    val s = try { server.accept() } catch (_: Exception) { break }
                    Thread {
                        try {
                            s.soTimeout = 15_000
                            val inp = s.getInputStream()
                            val out = s.getOutputStream()
                            if (inp.read() != 5) return@Thread
                            inp.readNBytes(inp.read())
                            out.write(byteArrayOf(5, 0)); out.flush()
                            if (inp.read() != 5) return@Thread
                            inp.read(); inp.read()
                            when (inp.read()) { 1 -> inp.readNBytes(4); 3 -> inp.readNBytes(inp.read()); else -> inp.readNBytes(16) }
                            inp.readNBytes(2)
                            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
                            if (relay != null) {
                                val up = java.net.Socket("127.0.0.1", relay)
                                // Помпа клиента: перед закрытием сокета ждём её, иначе непрочитанные данные клиента вызовут RST
                                val pump = Thread { runCatching { inp.copyTo(up.getOutputStream()) }; runCatching { up.shutdownOutput() } }
                                pump.isDaemon = true; pump.start()
                                runCatching { up.getInputStream().copyTo(out) }
                                pump.join(15_000)
                            }
                        } catch (_: Exception) {
                        } finally { runCatching { s.close() } }
                    }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }
        override fun close() { closed = true; runCatching { server.close() } }
    }

    private fun trustAll(): javax.net.ssl.SSLSocketFactory = javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
        }), null)
    }.socketFactory

    /** Свободный порт: занимаем и сразу отпускаем — движок мастера будет слушать его по очереди. */
    private fun freePort() = ServerSocket(0).use { it.localPort }

    /** Фейковый движок с ожиданием освобождения порта (до 5 с): предыдущий экземпляр мог ещё не закрыться. */
    private fun fakeEngine(port: Int, relay: Int?): FakeEngine {
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            try { return FakeEngine(port, relay) } catch (e: java.net.BindException) {
                if (System.currentTimeMillis() > deadline) throw e
                Thread.sleep(50)
            }
        }
    }

    private suspend fun scan(port: Int, level: ru.gidravpn.hydra.data.dpi.DpiScanLevel, starts: MutableList<List<String>>,
        relay: Int? = null, site: String = "https://localhost/", clean: String = "127.0.0.1:1"): Pair<List<DpiProbe.Result>, List<DpiProbe.Diagnostics>> {
        val diags = mutableListOf<DpiProbe.Diagnostics>()
        val res = DpiProbe.run(listOf("-o 1", "-o 2"), mapOf("general" to listOf(site)), port, timeoutMs = 5_000, cleanHost = clean, level = level,
            start = { args -> starts += args; fakeEngine(port, relay) }, onDiagnosed = { diags += it })
        return res to diags
    }

    @Test fun `tls version is forced in the diagnostic handshake`() {
        // curl_test_https_tls12 / _tls13: `--tlsv1.2 --tls-max 1.2` — рукопожатие только этой версии.
        val ip = InetAddress.getByName("127.0.0.1")
        TlsServer("TLSv1.2").use { srv ->
            assertEquals(DpiProbe.Verdict.OPEN, DpiProbe.tlsHandshake("localhost", srv.port, connectIp = ip, version = "TLSv1.2", timeoutMs = 5_000))
            assertEquals(DpiProbe.Verdict.CLOSED, DpiProbe.tlsHandshake("localhost", srv.port, connectIp = ip, version = "TLSv1.3", timeoutMs = 5_000))
        }
        if (DpiProbe.supports(DpiProbe.Protocol.TLS13)) TlsServer("TLSv1.3").use { srv ->
            assertEquals(DpiProbe.Verdict.OPEN, DpiProbe.tlsHandshake("localhost", srv.port, connectIp = ip, version = "TLSv1.3", timeoutMs = 5_000))
            assertEquals(DpiProbe.Verdict.CLOSED, DpiProbe.tlsHandshake("localhost", srv.port, connectIp = ip, version = "TLSv1.2", timeoutMs = 5_000))
        }
        // Адрес соединения подменяется, имя (SNI) остаётся: сервер, не принимающий это имя, рвёт рукопожатие.
        TlsServer("TLSv1.2", refuseSni = "localhost").use { srv ->
            assertEquals(DpiProbe.Verdict.CLOSED, DpiProbe.tlsHandshake("localhost", srv.port, connectIp = ip, timeoutMs = 5_000))
            assertEquals(DpiProbe.Verdict.OPEN, DpiProbe.tlsHandshake("127.0.0.1", srv.port, connectIp = ip, timeoutMs = 5_000))
        }
    }

    @Test fun `quick and standard skip strategies when everything opens, force does not`() {
        // check_domain_prolog (1752-1754): «working without bypass» → `[ "$SCANLEVEL" = force ] || return 1`.
        val oldFactory = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
        val oldVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(trustAll())
        javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        try {
            TlsServer("TLSv1.2", "TLSv1.3").use { srv ->
                val port = freePort()
                val quick = mutableListOf<List<String>>()
                val standard = mutableListOf<List<String>>()
                val force = mutableListOf<List<String>>()
                assertTrue(runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, quick, relay = srv.port) }.first.isEmpty())
                assertTrue(runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.STANDARD, standard, relay = srv.port) }.first.isEmpty())
                assertEquals(1, quick.size); assertEquals(1, standard.size)                        // только проверка «без обхода»
                val forced = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.FORCE, force, relay = srv.port) }.first
                assertEquals(3, force.size)                                                          // без обхода + обе стратегии
                assertEquals(listOf(1, 1), forced.map { it.ok })
            }
        } finally {
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory)
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(oldVerifier)
        }
    }

    @Test fun `standard stops at the first strategy that opens everything, force scans on`() {
        // 1322: `[ "$SCANLEVEL" = force ] || return 0` — только force не останавливается на первой удачной стратегии.
        val oldFactory = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
        val oldVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(trustAll())
        javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        try {
            TlsServer("TLSv1.2", "TLSv1.3").use { srv ->
                val port = freePort()
                // Первая стратегия открывает сайт, вторая — нет: движок запускается с ретрансляцией ровно один раз.
                fun starts(n: MutableList<List<String>>) = { args: List<String> -> n += args; fakeEngine(port, if (n.count { it.size > 4 } == 1) srv.port else null) }
                val standard = mutableListOf<List<String>>()
                val diags = mutableListOf<DpiProbe.Diagnostics>()
                val res = runBlocking {
                    DpiProbe.run(listOf("-o 1", "-o 2"), mapOf("general" to listOf("https://localhost/")), port, timeoutMs = 5_000, cleanHost = "127.0.0.1:1",
                        level = ru.gidravpn.hydra.data.dpi.DpiScanLevel.STANDARD, start = starts(standard), onDiagnosed = { diags += it })
                }
                assertEquals(listOf("-o 1"), res.map { it.strategy })                              // вторая не проверялась
                assertEquals(1, res.single().ok)
                assertEquals(listOf("-o 1"), standard.filter { it.size > 4 }.map { it.drop(4).joinToString(" ") })
            }
        } finally {
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory)
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(oldVerifier)
        }
    }

    @Test fun `ip substitution tells a block by name from a block by address`() {
        // check_dpi_ip_block (1697-1727): «testing $blocked_dom on $unblocked_ip» и «testing $UNBLOCKED_DOM on $blocked_ip».
        val oldFactory = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
        val oldVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(trustAll())
        javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        // Проверка подстановкой IP сверяет сертификат (как curl); тестовый — самоподписанный CN=localhost.
        val oldTrust = DpiProbe.substitutionTrust
        DpiProbe.substitutionTrust = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
        }
        try {
            val port = freePort()
            // Сайт закрыт без обхода, но его имя открывается с «чистого» адреса — блокировка по IP, а не по имени.
            TlsServer("TLSv1.2").use { srv ->
                val starts = mutableListOf<List<String>>()
                val (res, diags) = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, starts, site = "https://localhost:${srv.port}/", clean = "127.0.0.1:${srv.port}") }
                assertTrue(res.all { it.ok == 0 })
                assertEquals(setOf("general"), diags.last().ipSubstituted)
                assertEquals(emptySet<String>(), diags.last().sniBlock)
                assertFalse(diags.last().cleanUnavailable)
                assertEquals(emptySet<String>(), diags.last().ipBlocked)                             // адреса отвечают — не блокировка по IP
            }
            // Имя режется и на чужом адресе, а чужое имя до того же адреса доходит — DPI блокирует по имени (SNI).
            TlsServer("TLSv1.2", refuseSni = "localhost").use { srv ->
                val starts = mutableListOf<List<String>>()
                val (_, diags) = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, starts, site = "https://localhost:${srv.port}/", clean = "127.0.0.1:${srv.port}") }
                assertEquals(emptySet<String>(), diags.last().ipSubstituted)
                assertEquals(setOf("general"), diags.last().sniBlock)
                assertFalse(diags.last().cleanUnavailable)
            }
            // «$UNBLOCKED_DOM is not available. skipping this test.» (1725): чистый адрес не отвечает.
            TlsServer("TLSv1.2").use { srv ->
                val starts = mutableListOf<List<String>>()
                val (_, diags) = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, starts, site = "https://localhost:${srv.port}/", clean = "127.0.0.1:1") }
                assertTrue(diags.last().cleanUnavailable)
                assertEquals(emptySet<String>(), diags.last().ipSubstituted)
                assertEquals(emptySet<String>(), diags.last().sniBlock)
            }
        } finally {
            DpiProbe.substitutionTrust = oldTrust
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory)
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(oldVerifier)
        }
    }

    /**
     * 0.8.7 (живая проверка 0.8.6 на `hydra35`): при ≥ 8 закрытых без обхода сайтах проверка подмены IP зависала навсегда —
     * внешний `withPermit` и вложенный `withPermit` брали пермиты одного семафора: 8 внешних задач занимали все пермиты
     * и каждая ждала внутренний. Мастер оставался с «Остановить» и «Проверено 15 из 15», до `finished` дело не доходило.
     */
    @Test fun `ip substitution finishes when eight or more sites are closed`() {
        val oldFactory = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
        val oldVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(trustAll())
        javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        val oldTrust = DpiProbe.substitutionTrust
        DpiProbe.substitutionTrust = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
        }
        try {
            val port = freePort()
            // «Чистый» адрес отвечает, адреса закрытых сайтов — нет: подмена IP проверяется, но ничего не открывается.
            TlsServer("TLSv1.2").use { srv ->
                val starts = mutableListOf<List<String>>()
                val diags = mutableListOf<DpiProbe.Diagnostics>()
                // 3 группы × 4 сайта: IP_CHECK_SITES = 4, поэтому закрытых достаточно, чтобы занять все 8 пермитов.
                val groups = linkedMapOf("youtube" to List(4) { "https://127.0.0.1:1/" }, "discord" to List(4) { "https://127.0.0.1:1/" },
                    "telegram" to List(4) { "https://127.0.0.1:1/" })
                val res = runBlocking {
                    kotlinx.coroutines.withTimeout(20_000) {
                        DpiProbe.run(listOf("-o 1"), groups, port, timeoutMs = 300, cleanHost = "127.0.0.1:${srv.port}", level = ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK,
                            start = { args -> starts += args; fakeEngine(port, null) }, onDiagnosed = { diags += it })
                    }
                }
                assertEquals(1, res.size)
                assertFalse(diags.last().cleanUnavailable)
                assertEquals(setOf("youtube", "discord", "telegram"), diags.last().ipBlocked)
            }
        } finally {
            DpiProbe.substitutionTrust = oldTrust
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory)
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(oldVerifier)
        }
    }

    @Test fun `tls 12 and 13 results are reported for sites closed without bypass`() {
        // curl_test_https_tls12 / _tls13 без обхода: сайт, закрытый по обычному HTTPS (здесь — самоподписанный сертификат
        // не проходит проверку у обычного клиента), открывается рукопожатием с принудительной версией TLS (диагностика не проверяет сертификат).
        val port = freePort()
        TlsServer("TLSv1.2").use { srv ->
            val starts = mutableListOf<List<String>>()
            val (_, diags) = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, starts, relay = srv.port, site = "https://localhost:${srv.port}/") }
            assertEquals(setOf("general"), diags.last().tls12Opens)
            assertEquals(emptySet<String>(), diags.last().tls13Opens)
        }
        if (DpiProbe.supports(DpiProbe.Protocol.TLS13)) TlsServer("TLSv1.3").use { srv ->
            val starts = mutableListOf<List<String>>()
            val (_, diags) = runBlocking { scan(port, ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK, starts, relay = srv.port, site = "https://localhost:${srv.port}/") }
            assertEquals(emptySet<String>(), diags.last().tls12Opens)
            assertEquals(setOf("general"), diags.last().tls13Opens)
        }
    }

    @Test fun `unsupported protocol yields no made-up results`() {
        // «installed curl version does not support http3 QUIC. tests disabled.» (2016): движок даже не запускается.
        if (DpiProbe.supports(DpiProbe.Protocol.HTTP3)) return
        val starts = mutableListOf<List<String>>()
        val diags = mutableListOf<DpiProbe.Diagnostics>()
        val res = runBlocking { DpiProbe.run(listOf("-o 2"), mapOf("general" to listOf("https://127.0.0.1:1/")), 1080, timeoutMs = 300, cleanHost = "127.0.0.1",
            protocol = DpiProbe.Protocol.HTTP3, start = { args -> starts += args; java.io.Closeable { } }, onDiagnosed = { diags += it }) }
        assertTrue(res.isEmpty())
        assertEquals(0, starts.size)
        assertEquals(setOf(DpiProbe.Protocol.HTTP3), diags.single().unavailable)
    }
}
