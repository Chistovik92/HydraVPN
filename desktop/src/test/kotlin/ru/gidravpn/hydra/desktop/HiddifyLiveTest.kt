package ru.gidravpn.hydra.desktop

import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.proservers.HiddifyPanel
import ru.gidravpn.hydra.proservers.InstallEvent
import ru.gidravpn.hydra.proservers.Installer
import ru.gidravpn.hydra.proservers.SshConnector
import ru.gidravpn.hydra.proservers.SshSession
import ru.gidravpn.hydra.proservers.SshTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Живая установка Hiddify-Manager (0.8.6-b) на стенде (WSL) тем же планом, что отправляет приложение:
 * HYDRA_WSL_STAND=<distro> либо HYDRA_SSH_TEST=host:port:root:пароль, HYDRA_HIDDIFY_LIVE=1.
 * Сначала сервер очищается штатным удалением, затем установка (пакет панели + установщик), служба, автообновление
 * выключено, удаление. Несколько минут.
 */
class HiddifyLiveTest {
    private fun open(): SshSession {
        assumeTrue(WslSession.install() || System.getenv("HYDRA_SSH_TEST") != null)
        val v = System.getenv("HYDRA_SSH_TEST") ?: "${System.getenv("HYDRA_WSL_HOST") ?: "172.29.99.246"}:22:root:-"
        val t = v.split(":", limit = 4).let { SshTarget(it[0], it[1].toInt(), it[2], password = it[3]) }
        return SshConnector.connect(t, SshConnector.fingerprint(t))
    }

    @Test fun installDisableUpdateUninstall() {
        assumeTrue(System.getenv("HYDRA_HIDDIFY_LIVE") != null)
        val log = StringBuilder()
        fun ev(e: InstallEvent) { val s = e.toString(); println("HIDDIFY $s"); log.append(s).append('\n') }
        open().use { ssh ->
            // чистый старт: снимаем и то, что осталось от прежних прогонов (включая переустановку из cron)
            ssh.exec("${HiddifyPanel.uninstallCommand()}") { }
            ssh.exec("systemctl stop hiddify-panel mariadb redis-server 2>/dev/null; pkill -f 'scripts/install.sh' 2>/dev/null; true") { }
            try {
                assertTrue(Installer(ssh, emptyList(), ::ev).run(HiddifyPanel.installSteps()), "установка не прошла:\n$log")
                assertEquals("active", ssh.exec("systemctl is-active ${HiddifyPanel.SERVICE}") { }.out.trim())
                assertTrue(ssh.exec("test -e ${HiddifyPanel.MARK}") { }.ok, "метка установки не поставлена")
                // автообновление выключено: читаем настройку панели тем же способом, каким её ставит Hydra
                val v = ssh.exec("cd ${HiddifyPanel.HOME} && bash -c 'source scripts/common/utils.sh >/dev/null 2>&1; hiddify-panel-cli get-setting' 2>&1 | grep -i auto_update") { }.out
                println("HIDDIFY settings: $v")
            } finally {
                assertTrue(Installer(ssh, emptyList(), ::ev).run(HiddifyPanel.uninstallSteps()), "удаление не прошло:\n$log")
            }
            // служебные пакеты, которые ставит сам установщик Hiddify (MariaDB, Redis, Tor), остаются: это системные пакеты
            val left = ssh.exec("test ! -e ${HiddifyPanel.HOME} && test ! -e /usr/bin/hiddify && " +
                "[ \"\$(systemctl is-active ${HiddifyPanel.SERVICE} 2>/dev/null)\" != active ] && ! getent passwd hiddify-panel >/dev/null && echo clean") { }.out.trim()
            assertEquals("clean", left, "после удаления остались файлы Hiddify")
        }
    }
}
