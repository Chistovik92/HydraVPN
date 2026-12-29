package ru.gidravpn.hydra.desktop

import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.proservers.DeployResult
import ru.gidravpn.hydra.proservers.InstallEvent
import ru.gidravpn.hydra.proservers.Installer
import ru.gidravpn.hydra.proservers.MyServer
import ru.gidravpn.hydra.proservers.MyServerService
import ru.gidravpn.hydra.proservers.NexoraApi
import ru.gidravpn.hydra.proservers.NexoraPanel
import ru.gidravpn.hydra.proservers.OtherPanels
import ru.gidravpn.hydra.proservers.ServerOps
import ru.gidravpn.hydra.proservers.SshConnector
import ru.gidravpn.hydra.proservers.SshSession
import ru.gidravpn.hydra.proservers.SshTarget
import ru.gidravpn.hydra.proservers.SshXuiTransport
import ru.gidravpn.hydra.proservers.XuiPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Живой прогон NX Panel [NexoraPanel.TAG] на стенде (WSL): HYDRA_WSL_STAND=<distro>, HYDRA_WSL_CONTAINER=<контейнер>, HYDRA_NEXORA_LIVE=1.
 * Установка и первичная настройка — тем же путём, что мастер в приложении ([MyServerService.deployNexora]: официальный установщик
 * со сверкой SHA-256, `migrate`, `ingress reset`, вход и API-токен), затем вход по токену, пользователь с подпиской, чтение подписки,
 * удаление пользователя и удаление панели официальным установщиком. Сертификат на домен на стенде не выдать — только без домена.
 */
class NexoraPanelLiveTest {
    private fun open(): Pair<SshSession, String> {
        assumeTrue(WslSession.install() || System.getenv("HYDRA_SSH_TEST") != null)
        val v = System.getenv("HYDRA_SSH_TEST") ?: "${System.getenv("HYDRA_WSL_NODE") ?: "172.29.99.250"}:22:root:-"
        val t = v.split(":", limit = 4).let { SshTarget(it[0], it[1].toInt(), it[2], password = it[3]) }
        return SshConnector.connect(t, SshConnector.fingerprint(t)) to t.host
    }

    @Test fun deployLoginUserSubscriptionAndUninstall() {
        assumeTrue(System.getenv("HYDRA_NEXORA_LIVE") != null)
        val log = StringBuilder()
        fun ev(e: InstallEvent) { val s = e.toString(); println("NX $s"); log.append(s).append('\n') }
        fun sh(ssh: SshSession, cmd: String) = ssh.exec(cmd) { log.append(it).append('\n') }
        val (ssh, host) = open()
        ssh.use {
            // остатки прежних прогонов в этом контейнере
            sh(ssh, "systemctl disable --now ${NexoraPanel.SERVICE} nx-node >/dev/null 2>&1; rm -rf ${NexoraPanel.HOME} ${NexoraPanel.DATA} /etc/systemd/system/${NexoraPanel.SERVICE}.service; systemctl daemon-reload")
            val pass = XuiPanel.random(16)
            val r = MyServerService { error("не нужен") }.deployNexora(ssh, MyServer("nx", "nx", host, fingerprint = "fp"), Installer(ssh, listOf(pass), ::ev), ::println)
            println("NX deploy: $r")
            assertTrue(r is DeployResult.Ok, "установка не прошла: $r\n$log")
            val panel = r.server.panel!!
            assertEquals(NexoraPanel.TAG, panel.version)
            assertTrue(panel.token.isNotBlank() && panel.local, panel.toString())
            val version = sh(ssh, "${NexoraPanel.BIN} --version 2>&1 | head -2").out.trim()
            println("NX version: $version")
            assertEquals("active", sh(ssh, "systemctl is-active ${NexoraPanel.SERVICE}").out.trim())
            // сайт только на петле
            val listeners = sh(ssh, "ss -ltnH | awk '{print $4}'").out.lines().map { it.trim() }
            assertTrue(listeners.any { it.startsWith("127.0.0.1:") }, "панель не на петле: $listeners")
            try {
                val u = java.net.URL(panel.baseUrl)
                val api = NexoraApi(SshXuiTransport(ssh, "http://127.0.0.1:${u.port}/", panel.token, host))
                val me = api.me()
                println("NX me: $me")
                assertTrue(me.optInt("id") > 0 || me.optString("username").isNotBlank(), "me: $me")
                assertTrue(api.users().isEmpty(), "новая панель не пуста: ${api.users()}")
                // пользователь и его подписка
                val user = api.addUser("hydra-live")
                println("NX user: $user")
                assertTrue(user.id > 0 && user.subUrl.isNotBlank(), user.toString())
                assertTrue(api.users().any { it.name == "hydra-live" && it.subUrl == user.subUrl }, "пользователя нет в списке")
                assertEquals("hydra-live", api.user("hydra-live").name)
                // подписка читается с самого сервера (панель слушает петлю)
                val localSub = user.subUrl.replace(Regex("^https?://[^/]+"), "http://127.0.0.1:${u.port}")
                val sub = sh(ssh, "curl -s -m 15 -w '\\n%{http_code}' -H 'Accept: */*' ${ru.gidravpn.hydra.proservers.Installer.shq(localSub)}").out.trim()
                println("NX sub ${localSub.take(60)}… -> ${sub.take(200)}")
                assertTrue(sub.endsWith("200"), "подписка не отдаётся: ${sub.take(200)}")
                // свежая панель без нод отдаёт подписку кодом 200 с пустым телом — наполнение зависит от нод, которые подключаются позже
                val body = sub.removeSuffix("200").trim()
                println("NX sub body bytes: ${body.length}")
                // токен изнутри контейнера работает и вторым входом: вход по паролю и новый токен
                val token2 = NexoraPanel.createToken(ssh, "http://127.0.0.1:${u.port}", panel.username, panel.password)
                assertTrue(token2.isNotBlank() && token2 != panel.token)
                val api2 = NexoraApi(SshXuiTransport(ssh, "http://127.0.0.1:${u.port}/", token2, host))
                assertEquals(listOf("hydra-live"), api2.users().map { it.name }, "второй токен должен работать")
                // CLI настройки без домена: ключ принят и панель перезапускается (задавать web_domain нельзя — панель начнёт
                // маршрутизировать по Host и перестанет отвечать на 127.0.0.1)
                assertTrue(sh(ssh, "${NexoraPanel.HOME}/nx-panel config set web_tls_mode none >/dev/null && systemctl restart ${NexoraPanel.SERVICE} && sleep 3 && systemctl is-active ${NexoraPanel.SERVICE}").ok, "config set / restart")
                // статус, как его читает приложение
                val st = ServerOps.parseStatus(sh(ssh, ServerOps.statusCommand()).out)
                println("NX status: $st")
                api.deleteUser(user.id)
                assertTrue(api.users().none { it.name == "hydra-live" }, "пользователь не удалён")
                // копия записи панели на сервере — как её пишет приложение
                assertTrue(Installer(ssh, emptyList(), ::ev).run(OtherPanels.stateSteps(panel)), "запись панели не сохранена")
                assertTrue(sh(ssh, "test -s ${OtherPanels.PANEL_STATE} && grep -q '\"${NexoraPanel.TAG}\"' ${OtherPanels.PANEL_STATE}").ok, "в записи нет версии панели")
            } finally {
                val removed = Installer(ssh, emptyList(), ::ev).run(NexoraPanel.uninstallSteps())
                assertTrue(removed, "удаление не прошло:\n$log")
            }
            assertTrue(sh(ssh, "test ! -e ${NexoraPanel.HOME} && test ! -e ${NexoraPanel.DATA} && test ! -e ${NexoraPanel.MARK} && ! systemctl list-unit-files 2>/dev/null | grep -q '^${NexoraPanel.SERVICE}'").ok,
                "после удаления остались файлы или служба NX Panel")
        }
    }
}
