package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 0.8.2-a2: подключения в x-ui (alireza0) — установка мастером, затем каждый тип «как кнопкой» ([MyServersManager.createPanelConnection])
 * и трафик по выданной ссылке ядром, которое выберет Hydra. Hysteria 2 — с сертификатом, выписанным на стенде (самоподписанный,
 * проверка у клиента выключается). HYDRA_SSH_TEST, HYDRA_XUIA_LIVE=1, HYDRA_XRAY, HYDRA_SINGBOX.
 */
class XuiAlirezaConnectionsLiveTest {
    @Test fun everyXuiTypeCarriesTraffic() {
        // 0.8.2-b: без пароля стенда — HYDRA_WSL_STAND=<distro> (WslSession), HYDRA_SSH_TEST тогда — «host:port:root:-»
        val wsl = WslSession.install()
        val v = System.getenv("HYDRA_SSH_TEST") ?: if (wsl) "${System.getenv("HYDRA_WSL_TARGET") ?: "172.29.99.250"}:22:root:-" else null
        assumeTrue(v != null && System.getenv("HYDRA_XUIA_LIVE") != null)
        val p = v!!.split(":", limit = 4)
        val login = SshTarget(p[0], p[1].toInt(), p[2], password = p[3])
        val xray = System.getenv("HYDRA_XRAY"); val sb = System.getenv("HYDRA_SINGBOX")
        // вид панели: x-ui (по умолчанию) или s-ui — HYDRA_PANEL=SUI
        val kind = if (System.getenv("HYDRA_PANEL") == "SUI") ServerKind.PANEL_SUI else ServerKind.PANEL_XUI
        var saved = emptyList<MyServer>()
        val m = MyServersManager(CoroutineScope(SupervisorJob() + Dispatchers.IO), { saved }, { saved = it }, { error("") }, MemoryVault()) { _, _ -> }
        fun waitFor(what: String, cond: () -> Boolean) {
            val end = System.currentTimeMillis() + 420_000
            Thread.sleep(200)
            while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(300) }
            fail("таймаут: $what; ${m.ui.value.error}; ${m.ui.value.log.takeLast(12)}")
        }
        SshConnector.connect(login, SshConnector.fingerprint(login)).use { ssh ->
            Installer(ssh) {}.run(ServerOps.wipeSteps())
            ssh.exec("for s in x-ui s-ui; do systemctl disable --now \$s >/dev/null 2>&1; rm -f /etc/systemd/system/\$s.service /usr/bin/\$s; done; rm -rf /usr/local/x-ui /etc/x-ui /usr/local/s-ui; systemctl daemon-reload")
        }
        m.begin(ServerForm("xui", login)); waitFor("отпечаток") { m.ui.value.stage == Stage.CONFIRM_FINGERPRINT }
        m.confirmFingerprint(); waitFor("добавление") { m.ui.value.stage == Stage.DONE }
        val id = saved.single().id
        m.prepareInstall(id, ServiceForm(kind, sslIp = false))
        waitFor("план") { !m.ui.value.busy && m.ui.value.install?.stage == InstallStage.READY }
        m.runInstall()
        waitFor("установка") { !m.ui.value.busy && m.ui.value.install?.stage in setOf(InstallStage.DONE, InstallStage.FAILED) }
        assertEquals(InstallStage.DONE, m.ui.value.install?.stage, "${m.ui.value.error}")
        m.closeInstall()
        // сертификат стенда — чтобы проверить и Hysteria 2 (x-ui берёт его из своих настроек webCertFile)
        SshConnector.connect(login, saved.single().fingerprint).use { ssh ->
            val d = XuiPanel.CERT_DIR
            ssh.exec("mkdir -p $d && openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 2 -subj /CN=${login.host} " +
                "-addext subjectAltName=IP:${login.host} -keyout $d/privkey.pem -out $d/fullchain.pem >/dev/null 2>&1")
            val u = java.net.URL(saved.single().panel!!.baseUrl)
            assertTrue(Installer(ssh) {}.run(XuiPanel.certApplySteps(kind.panel!!, u.port, u.path)))
        }
        saved = saved.map { s -> val pn = s.panel!!; s.copy(panel = pn.copy(baseUrl = XuiPanel.toHttps(pn.baseUrl))) }
        val results = mutableListOf<Pair<String, String>>()
        var port = 26000
        for (type in OtherPanelConnections.typesFor(kind.panel!!).filter { t -> System.getenv("HYDRA_XUI_TYPES")?.split(",")?.contains(t.name) ?: true }) {
            m.hideShown()
            m.createPanelConnection(id, type, port++)
            waitFor("подключение $type") { !m.ui.value.busy && (m.ui.value.shown != null || m.ui.value.error != null) }
            val r = runCatching {
                val link = m.ui.value.shown?.second ?: error("${m.ui.value.error}")
                println("XLINK $type: " + link.lines().first().replace(Regex("(pbk|password|PrivateKey)( = |=)[^&\\s]+"), "$1$2…").take(220))
                System.getenv("HYDRA_XUI_LINKS_OUT")?.let { java.io.File(it).appendText("$kind-${type.name} " + java.util.Base64.getEncoder().encodeToString(link.trim().toByteArray()) + "\n") }
                var prof = LinkParser.parseLine(link.trim()) ?: error("Hydra не разобрала ссылку")
                if (type.needsCert) prof = prof.copy(extra = JSONObject(prof.extra).put("insecure", true).toString())
                fun once() = if (type.udp && wsl)
                        "sing-box: " + XuiTraffic.throughOnServer(WslSession(System.getenv("HYDRA_WSL_STAND")!!, if (login.host == (System.getenv("HYDRA_WSL_HOST") ?: "172.29.99.246")) null else "nodeb"), prof)
                    else if (type.udp && System.getenv("HYDRA_UDP_ON_SERVER") != null)
                        "sing-box: " + SshConnector.connect(login, saved.single().fingerprint).use { XuiTraffic.throughOnServer(it, prof) }
                    else if (EngineToggles().engineFor(prof, true) == EngineToggles.Kind.XRAY && xray != null) "xray: " + XuiTraffic.throughXray(xray, prof)
                    else if (sb != null) "sing-box: " + XuiTraffic.through(sb, prof) else "ядро не задано"
                once().let { x -> if (": ok" in x) x else { Thread.sleep(4000); once() } }
            }.getOrElse { "ОШИБКА ${it.message?.take(300)}" }
            println("XRESULT $type: $r")
            results += type.name to r
        }
        if (System.getenv("HYDRA_XUI_KEEP") == null) { m.wipe(id); waitFor("очистка") { !m.ui.value.busy } }
        val bad = results.filter { ": ok" !in it.second }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }
}
