package ru.gidravpn.hydra.desktop

import org.junit.Assume.assumeTrue
import ru.gidravpn.hydra.proservers.InstallEvent
import ru.gidravpn.hydra.proservers.Installer
import ru.gidravpn.hydra.proservers.ServerOps
import ru.gidravpn.hydra.proservers.SshConnector
import ru.gidravpn.hydra.proservers.SshSession
import ru.gidravpn.hydra.proservers.SshTarget
import ru.gidravpn.hydra.proservers.Step
import ru.gidravpn.hydra.proservers.WdttServerPanel
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Живой прогон сервера WDTT (0.8.6-b) на стенде (WSL): HYDRA_WSL_STAND=<distro> либо HYDRA_SSH_TEST=host:port:root:пароль,
 * HYDRA_WDTT_LIVE=1, HYDRA_WDTT_ZIP=<локальный `Hydra-wdtt-server-<версия>-amd64.zip`>.
 * Шаг загрузки из релиза заменён загрузкой локального архива (в черновике релиза его ещё нет) с той же проверкой SHA-256;
 * всё остальное — план установки как в приложении, затем статус, перезапуск и удаление.
 */
class WdttServerLiveTest {
    private fun open(): SshSession {
        assumeTrue(WslSession.install() || System.getenv("HYDRA_SSH_TEST") != null)
        val v = System.getenv("HYDRA_SSH_TEST") ?: "${System.getenv("HYDRA_WSL_HOST") ?: "172.29.99.246"}:22:root:-"
        val t = v.split(":", limit = 4).let { SshTarget(it[0], it[1].toInt(), it[2], password = it[3]) }
        return SshConnector.connect(t, SshConnector.fingerprint(t))
    }

    private fun sha256(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun installStatusRestartUninstall() {
        assumeTrue(System.getenv("HYDRA_WDTT_LIVE") != null)
        val zip = File(System.getenv("HYDRA_WDTT_ZIP") ?: error("HYDRA_WDTT_ZIP не задан"))
        assertTrue(zip.isFile && zip.length() > 1_000_000, "архив сервера WDTT не найден: $zip")
        val remote = "/tmp/.hydra-wdtt-server.zip"
        val password = WdttServerPanel.newPassword()
        // как в приложении: шаг загрузки из релиза -> архив и его .sha256, сверка хеша до распаковки
        val plan = WdttServerPanel.installSteps("amd64", 22, "none", password).flatMap { step ->
            if (step.id != "wdtt-fetch") listOf(step) else listOf(
                Step("wdtt-zip", "Загрузить архив сервера WDTT (локальная сборка)", upload = Step.Upload(remote, zip.readBytes(), 384)),
                Step("wdtt-zip-sha", "Загрузить SHA-256 архива", upload = Step.Upload("$remote.sha256", "${sha256(zip)}  ${zip.name}\n".toByteArray(), 420)),
                Step("wdtt-verify", "Сверить SHA-256 архива",
                    "expected=\$(cut -d' ' -f1 $remote.sha256 | tr -d '*') && got=\$(sha256sum $remote | cut -d' ' -f1) && " +
                        "[ \${#expected} -eq 64 ] && [ \"\$expected\" = \"\$got\" ]",
                    rollback = "rm -f $remote $remote.sha256", failHint = "SHA-256 архива не совпал"),
            )
        }
        open().use { ssh ->
            val log = StringBuilder()
            fun ev(e: InstallEvent) { val s = e.toString(); println("WDTT $s"); log.append(s).append('\n') }
            // чистый старт
            ssh.exec("${WdttServerPanel.uninstallCommand()}") { }
            try {
                val ok = Installer(ssh, listOf(password), ::ev).run(plan)
                assertTrue(ok, "установка не прошла:\n$log")
                assertEquals("active", ssh.exec("systemctl is-active ${WdttServerPanel.SERVICE}") { }.out.trim())
                val admin = WdttServerPanel.parseAdmin(ssh.exec(WdttServerPanel.adminCommand()) { }.out)
                assertNotNull(admin, "токен админа или отпечаток сертификата не прочитались")
                val ports = ssh.exec("ss -lntuH") { }.out.lines()
                for (p in listOf("56000", "56002")) assertTrue(ports.any { it.contains(":$p ") || it.endsWith(":$p") }, "порт $p не слушается:\n${ports.joinToString()}")
                assertTrue(ssh.exec("test -e ${WdttServerPanel.MARK}") { }.ok, "метка установки не поставлена")
                val link = WdttServerPanel.clientLink("stand", "127.0.0.1", password)!!
                assertTrue(link.startsWith("qwdtt://"), link)
                // перезапуск
                assertEquals("active", ssh.exec(WdttServerPanel.restartCommand()) { }.out.trim())
            } finally {
                val removed = Installer(ssh, emptyList(), ::ev).run(WdttServerPanel.uninstallSteps())
                assertTrue(removed, "удаление не прошло:\n$log")
            }
            assertTrue(ssh.exec("test ! -e ${WdttServerPanel.BIN} && [ ! -e /etc/systemd/system/${WdttServerPanel.SERVICE}.service ] && [ ! -e ${ServerOps.STATE_DIR}/wdtt.installed ]") { }.ok,
                "после удаления остались файлы WDTT")
        }
    }
}
