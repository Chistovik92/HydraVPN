package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.proservers.AdGuardPanel
import ru.gidravpn.hydra.proservers.InstallEvent
import ru.gidravpn.hydra.proservers.Installer
import ru.gidravpn.hydra.proservers.OtherPanels
import ru.gidravpn.hydra.proservers.PanelBackups
import ru.gidravpn.hydra.proservers.PanelInstance
import ru.gidravpn.hydra.proservers.PanelKind
import ru.gidravpn.hydra.proservers.ServerOps
import ru.gidravpn.hydra.proservers.SshConnector
import ru.gidravpn.hydra.proservers.SshSession
import ru.gidravpn.hydra.proservers.SshTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Живой прогон AdGuard Home v1.0.3 (0.8.7) на стенде (WSL): HYDRA_WSL_STAND=<distro>, HYDRA_ADGUARD_LIVE=1.
 * План — тот же, что в приложении (архив с GitHub, сверка SHA-256, служба, настройка без мастера, вход); затем статус,
 * копия-архив, изменение настроек, восстановление из копии, перезапуск и удаление с возвратом слушателя systemd-resolved.
 */
class AdGuardPanelLiveTest {
    private fun open(): SshSession {
        assumeTrue(WslSession.install() || System.getenv("HYDRA_SSH_TEST") != null)
        val v = System.getenv("HYDRA_SSH_TEST") ?: "${System.getenv("HYDRA_WSL_HOST") ?: "172.29.99.246"}:22:root:-"
        val t = v.split(":", limit = 4).let { SshTarget(it[0], it[1].toInt(), it[2], password = it[3]) }
        return SshConnector.connect(t, SshConnector.fingerprint(t))
    }

    @Test fun installBackupRestoreRestartUninstall() {
        assumeTrue(System.getenv("HYDRA_ADGUARD_LIVE") != null)
        val user = AdGuardPanel.newUser(); val password = AdGuardPanel.newPassword()
        val log = StringBuilder()
        fun ev(e: InstallEvent) { val s = e.toString(); println("AGH $s"); log.append(s).append('\n') }
        fun sh(ssh: SshSession, cmd: String) = ssh.exec(cmd) { log.append(it).append('\n') }
        open().use { ssh ->
            // чистый старт (остатки прежних прогонов)
            sh(ssh, AdGuardPanel.uninstallCommand()); sh(ssh, "rm -f /root/hydra-backups/adguard-*")
            try {
                val ok = Installer(ssh, listOf(password), ::ev).run(AdGuardPanel.installSteps("amd64", "none", user, password, dnsPort = 5353))
                assertTrue(ok, "установка не прошла:\n$log")
                assertEquals("active", sh(ssh, "systemctl is-active ${AdGuardPanel.SERVICE}").out.trim())
                val listeners = sh(ssh, "ss -lntuH | awk '{print \$1, \$5}'").out
                assertTrue(listeners.lineSequence().any { it.contains("127.0.0.1:3000") }, "сайт не на петле:\n$listeners")
                assertFalseAny(listeners, ":3000", "127.0.0.1:3000", "сайт слушает не только петлю")
                assertTrue(listeners.lineSequence().any { it.endsWith(":5353") || it.contains(":5353 ") }, "DNS не слушает 5353:\n$listeners")
                assertTrue(sh(ssh, "test -e ${AdGuardPanel.MARK} && grep -q -- '--no-check-update' /etc/systemd/system/${AdGuardPanel.SERVICE}.service && grep -q '127.0.0.1:3000' /etc/systemd/system/${AdGuardPanel.SERVICE}.service && ! grep -q '0.0.0.0' /etc/systemd/system/${AdGuardPanel.SERVICE}.service").ok, "метка или аргументы службы")
                // мастер настройки пройден: /control/status без входа отвечает 401, вход — OK
                assertEquals("401", sh(ssh, "curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:3000/control/status").out.trim())
                assertEquals("OK", login(ssh, user, password).out.trim(), "вход администратора")
                // DNS отвечает на порту 53
                assertTrue(sh(ssh, "command -v dig >/dev/null && dig +short +time=5 +tries=1 -p 5353 @127.0.0.1 example.com | grep -q . || getent ahostsv4 example.com | grep -q .").ok, "DNS не отвечает")
                // статус, как его читает приложение
                val st = ServerOps.parseStatus(sh(ssh, ServerOps.statusCommand()).out)
                assertTrue(st.adguardInstalled && st.adguardByHydra && st.adguardState == "active", "статус: $st")
                // копия-архив
                assertTrue(sh(ssh, AdGuardPanel.backupCommand()).ok, "копия не создана")
                val file = PanelBackups.parse(sh(ssh, PanelBackups.listCommand()).out, PanelKind.ADGUARD).firstOrNull()?.file ?: error("копия не в списке")
                assertTrue(sh(ssh, "tar -tzf ${ServerOps.BACKUP_DIR}/$file | grep -qx AdGuardHome.yaml && tar -tzf ${ServerOps.BACKUP_DIR}/$file | grep -q '^data/'").ok, "в архиве нет настроек или данных")
                // копия записи — как её пишет deployAdGuard
                Installer(ssh, emptyList(), ::ev).run(OtherPanels.stateSteps(PanelInstance(PanelKind.ADGUARD, AdGuardPanel.siteUrl("203.0.113.5"), user, password, "", AdGuardPanel.VERSION)))
                // меняем состояние после копия (служба остановлена: AdGuard Home перезаписывает файл настроек при запуске):
                // заметка в файле настроек и файл в каталоге данных — восстановление обязано убрать оба
                sh(ssh, "systemctl stop ${AdGuardPanel.SERVICE} && echo '# hydra-restore-probe' >> ${AdGuardPanel.CONFIG} && touch ${AdGuardPanel.DATA}/hydra-restore-probe")
                assertTrue(sh(ssh, "grep -q hydra-restore-probe ${AdGuardPanel.CONFIG} && test -e ${AdGuardPanel.DATA}/hydra-restore-probe").ok)
                assertTrue(Installer(ssh, listOf(password), ::ev).run(PanelBackups.restoreSteps(PanelKind.ADGUARD, file)), "восстановление не прошло:\n$log")
                assertTrue(!sh(ssh, "grep -q hydra-restore-probe ${AdGuardPanel.CONFIG} || test -e ${AdGuardPanel.DATA}/hydra-restore-probe").ok, "настройки или данные не восстановлены из копии")
                assertEquals("active", sh(ssh, "systemctl is-active ${AdGuardPanel.SERVICE}").out.trim())
                assertEquals("OK", login(ssh, user, password).out.trim(), "вход после восстановления")
                assertTrue(sh(ssh, "test -s ${ServerOps.BACKUP_DIR}/adguard-before-restore.tgz").ok, "страховка не сохранена")
                assertEquals("active", sh(ssh, AdGuardPanel.restartCommand()).out.trim())
            } finally {
                val removed = Installer(ssh, emptyList(), ::ev).run(AdGuardPanel.uninstallSteps())
                assertTrue(removed, "удаление не прошло:\n$log")
            }
            assertTrue(sh(ssh, "test ! -e ${AdGuardPanel.DIR} && [ ! -e /etc/systemd/system/${AdGuardPanel.SERVICE}.service ] && [ ! -e ${AdGuardPanel.MARK} ] && [ ! -e ${AdGuardPanel.RESOLVED_CONF} ] && ! ss -lntuH | grep -qE '[:.](5353|3000) '").ok,
                "после удаления остались файлы или слушатели AdGuard Home")
            val st = ServerOps.parseStatus(sh(ssh, ServerOps.statusCommand()).out)
            assertTrue(!st.adguardInstalled && !st.adguardByHydra, "статус после удаления: $st")
        }
    }

    /**
     * 0.8.7 (аудит): шаг освобождения порта 53, когда порт занят другой программой (на стенде его держит DNS-слушатель
     * туннеля Windows) — шаг обязан завершиться ошибкой и сам вернуть слушатель systemd-resolved и конфигурацию на место:
     * Installer откатывает только выполненные шаги, а сбойный — нет.
     */
    @Test fun port53BusyStepFailsAndRestoresResolved() {
        assumeTrue(System.getenv("HYDRA_ADGUARD_LIVE") != null)
        val log = StringBuilder()
        fun sh(ssh: SshSession, cmd: String) = ssh.exec(cmd) { log.append(it).append('\n') }
        open().use { ssh ->
            val step = AdGuardPanel.installSteps("amd64", "none", AdGuardPanel.newUser(), AdGuardPanel.newPassword()).single { it.id == "ag-port53" }
            val resolvedBefore = sh(ssh, "systemctl is-active systemd-resolved").out.trim()
            val linkBefore = sh(ssh, "readlink /etc/resolv.conf").out.trim()
            assertTrue(sh(ssh, "( ss -lunH; ss -ltnH ) | grep -qE '[:.]53 '").ok, "на стенде порт 53 свободен — проверка не имеет смысла")
            assertTrue(!sh(ssh, "test -e ${AdGuardPanel.RESOLVED_CONF}").ok, "остался конфиг от прежнего прогона")
            try {
                val r = sh(ssh, step.command!!)
                assertTrue(!r.ok, "порт занят, а шаг завершился с кодом 0 — AdGuard Home не смогла бы слушать 53")
                // конфиг отключения убран, служба снова работает, ссылка resolv.conf не тронута
                assertTrue(!sh(ssh, "test -e ${AdGuardPanel.RESOLVED_CONF}").ok, "конфиг DNSStubListener=no остался на сервере:\n$log")
                assertEquals(resolvedBefore, sh(ssh, "systemctl is-active systemd-resolved").out.trim())
                assertEquals(linkBefore, sh(ssh, "readlink /etc/resolv.conf").out.trim())
                assertTrue(!sh(ssh, "test -e ${AdGuardPanel.RESOLV_MARK}").ok, "метка ссылки осталась")
            } finally {
                sh(ssh, step.rollback!!)
            }
        }
    }

    private fun assertFalseAny(lines: String, needle: String, allowed: String, msg: String) {
        val bad = lines.lines().filter { it.contains(needle) && !it.contains(allowed) }
        assertTrue(bad.isEmpty(), "$msg: ${bad.joinToString()}")
    }

    /** Вход — тем же способом, что и шаг установки: тело запроса файлом 0600, не аргументом. */
    private fun login(ssh: SshSession, user: String, password: String): ru.gidravpn.hydra.proservers.ExecResult {
        val f = "/tmp/.hydra-agh-login.json"
        ssh.upload(JSONObject().put("name", user).put("password", password).toString().toByteArray(), f, 384)
        return ssh.exec("out=\$(curl -fsS -m 10 -c /dev/null -X POST -H 'Content-Type: application/json' --data-binary @$f http://127.0.0.1:3000/control/login 2>&1); rm -f $f; printf '%s' \"\$out\"") {}
    }
}
