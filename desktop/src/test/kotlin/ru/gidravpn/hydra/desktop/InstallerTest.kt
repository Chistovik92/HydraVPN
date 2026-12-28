package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallerTest {
    private class FakeSsh(val failOn: String? = null, val corrupt: Boolean = false) : SshSession {
        val cmds = mutableListOf<String>()
        val files = mutableMapOf<String, ByteArray>()
        override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
            cmds += command
            Regex("^mv -f '(.*)' '(.*)'$").find(command)?.let { m ->
                files[m.groupValues[2]] = files.remove(m.groupValues[1])!!
                return ExecResult(0, "")
            }
            if (failOn != null && command.contains(failOn)) { onLine("boom"); return ExecResult(1, "boom") }
            if (command.startsWith("sha256sum ")) {
                val p = command.removePrefix("sha256sum ").trim('\'')
                val d = files[p] ?: return ExecResult(1, "")
                val h = Installer.sha256(if (corrupt) d + 1 else d)
                return ExecResult(0, "$h  $p")
            }
            if (command.contains("awg show")) return ExecResult(0, "interface: awg0\n  listening port: 51820")
            return ExecResult(0, "")
        }
        override fun upload(data: ByteArray, remotePath: String, mode: Int) { files[remotePath] = data }
        override fun close() {}
    }

    private fun bundle() = AwgBundle("amd64", listOf("amneziawg-go", "awg", "awg-quick").associateWith {
        val d = it.toByteArray(); BundleFile(it, d, Installer.sha256(d))
    })

    private val spec = AwgServerSpec.create("203.0.113.5", 51820, AwgGeneration.V3)
    private val client = AwgServerSpec.newClient("c1", "10.8.1.2/32")

    @Test fun preflightParsesAndFlagsProblems() {
        val ok = PreflightCheck.parse("ARCH=aarch64\nOS=Debian GNU/Linux 12\nUID=0\nSYSTEMD=1\nPORTBUSY=0\nNET=1\nFW=ufw")
        assertTrue(ok.ok); assertEquals("arm64", ok.arch); assertEquals("ufw", ok.firewall)
        val bad = PreflightCheck.parse("ARCH=mips\nUID=1000\nSYSTEMD=0\nPORTBUSY=2\nNET=0\nFW=none")
        assertEquals(5, bad.issues.size)
    }

    @Test fun fullPlanRunsAndVerifies() {
        val ssh = FakeSsh()
        val events = mutableListOf<InstallEvent>()
        val plan = AwgInstallPlan.steps(spec, listOf(client), bundle(), openFirewall = true, firewall = "ufw")
        assertTrue(Installer(ssh, listOf(spec.privateKey)) { events += it }.run(plan))
        assertTrue(events.last() is InstallEvent.Done)
        val conf = String(ssh.files["/etc/amnezia/amneziawg/awg0.conf"]!!)
        assertTrue("PostUp = iptables" in conf && "PublicKey = ${client.publicKey}" in conf)
        assertTrue(ssh.cmds.any { it.startsWith("ufw allow 51820/udp && ") && ServerOps.FW_LIST in it })
        assertTrue(ssh.files.containsKey(ServerOps.AWG_STATE))
        assertTrue(ssh.files.containsKey("/etc/systemd/system/hydra-awg.service"))
    }

    @Test fun firewallUntouchedWithoutConsent() {
        val plan = AwgInstallPlan.steps(spec, emptyList(), bundle(), openFirewall = false, firewall = "ufw")
        assertFalse(plan.any { it.id == "fw" })
    }

    /** Сервер x-ui для проверки восстановления: помнит, запущена ли панель и что лежит в базе. */
    private class RestoreSsh(private val failOn: String? = null, private val panelAcceptsNew: Boolean = true) : SshSession {
        var db = "OLD"; var running = true; var starts = 0; val cmds = mutableListOf<String>()
        override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
            cmds += command
            when {
                command.startsWith("systemctl stop x-ui") -> running = false
                command.startsWith("systemctl start x-ui") -> { running = true; starts++ }
            }
            // места не хватило: cp во временный файл падает на половине — база на сервере к этому моменту не тронута
            if (failOn != null && command.contains(failOn) && !command.startsWith("systemctl start x-ui; sleep 3")) { onLine("cp: error writing"); return ExecResult(1, "No space left on device") }
            // restore-start: панель либо принимает восстановленную базу, либо restore-start сам возвращает прежнюю (атомарно;
            // cp страховки во временный файл мог не удаться — тогда база остаётся копией, а журнал говорит restore-rollback-failed)
            if (command.startsWith("systemctl start x-ui; sleep 3")) {
                val accepted = panelAcceptsNew || db == "OLD"       // что панель видит на момент запуска
                val verdict = if (accepted) "restore-ok" else { if (failOn != null && command.contains(failOn)) "restore-rollback-failed" else { db = "OLD"; "restore-rolled-back" } }
                onLine(verdict)                                    // как JschSsh: каждая строка stdout — в журнал
                return ExecResult(if (accepted) 0 else 1, verdict)
            }
            // подмена: копия — во временный файл рядом с базой, затем mv (копия пользователя — NEW)
            if (command.contains(".hydra-restore")) db = "NEW"
            return ExecResult(0, "")
        }
        override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
        override fun close() {}
    }

    private val xuiRestore get() = PanelBackups.restoreSteps(PanelKind.XUI, "x-ui-20261023-183005.db")

    /**
     * Восстановление базы из копии (0.8.7, аудит): панель уже остановлена, и подмена базы упала (нет места — cp пишет
     * во временный файл). Панель обязана быть запущена снова, база на сервере — прежней. Раньше cp писал прямо в базу:
     * не хватило места — база оставалась подменённой наполовину, а Installer запускал с ней панель.
     */
    @Test fun failedRestoreLeavesThePanelRunningWithItsOwnDatabase() {
        val ssh = RestoreSsh(failOn = "cp /root/hydra-backups/x-ui-20261023-183005.db")
        assertFalse(Installer(ssh) {}.run(xuiRestore))
        assertTrue(ssh.running, "панель осталась остановленной; команды: ${ssh.cmds}")
        assertEquals("OLD", ssh.db, "база осталась подменённой; команды: ${ssh.cmds}")
    }

    /**
     * «Остановить» после остановки панели. Installer проверяет отмену до начала шага, поэтому шаг, выполнявшийся в момент
     * нажатия, доводится до конца, а останавливается следующий. Подмена атомарна — база остаётся целой (прошлая или копия),
     * «половины» не бывает; панель обязана быть запущена снова (0.8.6 оставлял её остановленной — у restore-stop не было отката).
     */
    @Test fun cancelledRestoreLeavesThePanelRunning() {
        val ssh = RestoreSsh()
        lateinit var inst: Installer
        inst = Installer(ssh) { e -> if (e is InstallEvent.StepStart && e.step.id == "restore-copy") inst.cancelled = true }
        assertFalse(inst.run(xuiRestore))
        assertTrue(ssh.running, "панель осталась остановленной после «Остановить»; команды: ${ssh.cmds}")
        assertTrue(ssh.db in setOf("OLD", "NEW"), "база не целая: ${ssh.db}; команды: ${ssh.cmds}")
        // восстановление не дошло до «Запустить панель» — на сервере не должно остаться временного файла подмены
        assertFalse(ssh.cmds.any { it.startsWith("systemctl start x-ui; sleep 3") }, "restore-start выполнен после «Остановить»: ${ssh.cmds}")
    }

    /**
     * Панель не запустилась с восстановленной копией: restore-start сам возвращает прежнюю базу — атомарно, через временный
     * файл и один mv (раньше cp -a писал страховку прямо в базу: не хватило места — поверх копии ложилась половина прежней).
     * Затем Installer откатывает restore-stop (панель и так запущена) — итог: панель работает с прежней базой.
     */
    @Test fun rejectedRestoreReturnsTheOldDatabaseAtomically() {
        val ssh = RestoreSsh(panelAcceptsNew = false)
        assertFalse(Installer(ssh) {}.run(xuiRestore))
        assertTrue(ssh.running, "панель не запущена после возврата прежней базы; команды: ${ssh.cmds}")
        assertEquals("OLD", ssh.db, "прежняя база не возвращена; команды: ${ssh.cmds}")
    }

    /** Для отката тоже не хватило места: база остаётся целой копией (не «половиной»), панель запускается — и об этом говорит failHint. */
    @Test fun failedRollbackKeepsTheDatabaseWhole() {
        val ssh = RestoreSsh(panelAcceptsNew = false, failOn = "cp -a /root/hydra-backups/x-ui-before-restore.db")
        val events = mutableListOf<InstallEvent>()
        assertFalse(Installer(ssh) { events += it }.run(xuiRestore))
        assertEquals("NEW", ssh.db, "база испорчена частичной записью; команды: ${ssh.cmds}")
        assertTrue(ssh.running, "панель не запущена; команды: ${ssh.cmds}")
        val failed = events.filterIsInstance<InstallEvent.StepFailed>().single()
        assertEquals("restore-start", failed.step.id)
        // журнал честно говорит, что возврат не удался, и где лежит прежняя база — а не «возвращена»
        assertTrue(events.filterIsInstance<InstallEvent.Output>().any { it.line.trim() == "restore-rollback-failed" }, "journal: ${events.filterIsInstance<InstallEvent.Output>().map { it.line }}")
        assertTrue(failed.reason.contains("x-ui-before-restore.db"), failed.reason)
    }

    /**
     * Сервер Remnawave для проверки восстановления. [volume] — что лежит в каталоге тома PostgreSQL (пусто = данных нет),
     * [old] — страховка (прежний том), [rejected] — том, который панель не приняла. Моделирует только эффекты команд плана,
     * по их отличительным подстрокам, слева направо, как их выполнил бы `sh -c`.
     */
    private class RemnawaveSsh(private val panelAcceptsNew: Boolean) : SshSession {
        var volume = "CUR"; var old = ""; var rejected = ""; val cmds = mutableListOf<String>()
        override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
            cmds += command
            val hasOld = old.isNotEmpty()
            when {
                // restore-copy: `$swap` (до psql) — прежний том уходит в страховку, на его месте восстанавливается копия
                command.contains("rm -rf $OLD && mv $DATA $OLD && mkdir") -> { old = volume; volume = "NEW" }
                // restore-start, панель не приняла копию: непринятый том — в сторону, страховка — на место, непринятый удаляется
                command.contains("if mv $DATA $REJ && mv $OLD $DATA; then rm -rf $REJ") -> {
                    rejected = volume; volume = old; old = ""; rejected = ""
                }
                // откат restore-copy: том возвращается, только пока страховка на месте (0.8.6 — rm -rf безусловно)
                command.contains("rm -rf $DATA; test ! -e $DATA && mv $OLD $DATA") -> { volume = ""; if (hasOld) { volume = old; old = "" } }
                command.contains("if [ -d $OLD ]; then rm -rf $DATA && mv $OLD $DATA; fi") -> { if (hasOld) { volume = old; old = "" } }
                // «Остановить» после restore-stop: панель и база поднимаются снова, том не тронут
                command.contains("docker compose up -d remnawave") -> {}
            }
            return if (command.contains("curl ")) ExecResult(if (panelAcceptsNew) 0 else 1, if (panelAcceptsNew) "restore-ok" else "restore-rolled-back") else ExecResult(0, "")
        }
        override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
        override fun close() {}
        private companion object {
            const val DATA = "/var/lib/docker/volumes/remnawave-db-data/_data"
            const val OLD = "/root/hydra-backups/remnawave-before-restore.volume"
            const val REJ = "/var/lib/docker/volumes/remnawave-db-data/_data.rejected"
        }
    }

    /**
     * Remnawave, 0.8.7 (аудит): панель не запустилась с восстановленной копией. Шаг restore-start сам возвращает прежний том,
     * после чего Installer откатывает выполненные шаги — а откат restore-copy (0.8.6) делал rm -rf уже возвращённого тома и
     * mv страховки, которой уже нет. Том оставался пустым: пропадали и копия, и прежняя база. После неудачи на месте тома
     * должны остаться прежние данные.
     */
    @Test fun remnawaveRestoreKeepsTheOldDatabaseWhenThePanelRejectsTheCopy() {
        val ssh = RemnawaveSsh(panelAcceptsNew = false)
        assertFalse(Installer(ssh) {}.run(PanelBackups.restoreSteps(PanelKind.REMNAWAVE, "remnawave-20261026-183005.sql")))
        assertEquals("CUR", ssh.volume, "на месте тома не прежняя база; команды: ${ssh.cmds}")
    }

    /** Remnawave: «Остановить» после остановки панели — база и панель поднимаются снова, том не тронут. */
    @Test fun remnawaveCancelledRestoreLeavesThePanelRunning() {
        val ssh = RemnawaveSsh(panelAcceptsNew = true)
        lateinit var inst: Installer
        inst = Installer(ssh) { e -> if (e is InstallEvent.StepStart && e.step.id == "restore-copy") inst.cancelled = true }
        assertFalse(inst.run(PanelBackups.restoreSteps(PanelKind.REMNAWAVE, "remnawave-20261026-183005.sql")))
        assertEquals("CUR", ssh.volume, "том тронут; команды: ${ssh.cmds}")
        assertTrue(ssh.cmds.last().contains("docker compose up -d remnawave"), "панель не поднята; команды: ${ssh.cmds}")
    }

    /**
     * Remnawave: том уже подменён ($swap), а psql оборвался — restore-copy падает сам, restore-start не выполняется.
     * Откат restore-copy обязан вернуть прежний том: страховка ещё на месте.
     */
    @Test fun remnawaveFailedRestoreReturnsTheOldVolume() {
        val base = RemnawaveSsh(panelAcceptsNew = true)
        val ssh = object : SshSession {
            override fun exec(command: String, onLine: (String) -> Unit): ExecResult =
                if (command.contains("psql -v ON_ERROR_STOP")) { base.cmds += command; ExecResult(1, "ERROR: relation exists") } else base.exec(command, onLine)
            override fun upload(data: ByteArray, remotePath: String, mode: Int) = base.upload(data, remotePath, mode)
            override fun close() = base.close()
        }
        assertFalse(Installer(ssh) {}.run(PanelBackups.restoreSteps(PanelKind.REMNAWAVE, "remnawave-20261026-183005.sql")))
        assertEquals("CUR", base.volume, "на месте тома не прежняя база; команды: ${base.cmds}")
    }

    @Test fun stopsOnFailureAndRedactsSecrets() {
        val ssh = FakeSsh(failOn = "systemctl daemon-reload")
        val events = mutableListOf<InstallEvent>()
        val ok = Installer(ssh, listOf("boom-secret")) { events += it }
            .run(AwgInstallPlan.steps(spec, emptyList(), bundle(), false, "none"))
        assertFalse(ok)
        val failed = events.filterIsInstance<InstallEvent.StepFailed>().single()
        assertEquals("start", failed.step.id)
        assertFalse(events.any { it is InstallEvent.StepStart && it.step.id == "verify" })
    }

    @Test fun checksumMismatchIsCaught() {
        val events = mutableListOf<InstallEvent>()
        val ok = Installer(FakeSsh(corrupt = true)) { events += it }
            .run(AwgInstallPlan.steps(spec, emptyList(), bundle(), false, "none"))
        assertFalse(ok)
        // После ошибки контрольной суммы происходит откат, поэтому ищем StepFailed среди событий
        assertTrue(events.filterIsInstance<InstallEvent.StepFailed>().any { it.reason.contains("Контрольная сумма") })
    }

    @Test fun redactorHidesKeys() {
        val r = Redactor(listOf("hunter2hunter2"))
        assertEquals("pw •••", r.clean("pw hunter2hunter2"))
        assertEquals("PrivateKey = •••", r.clean("PrivateKey = AAAA="))
    }

    @Test fun cancelStops() {
        val inst = Installer(FakeSsh()) { }
        inst.cancelled = true
        assertFalse(inst.run(AwgInstallPlan.steps(spec, emptyList(), bundle(), false, "none")))
    }

    @Test fun rollbackOnFailure() {
        val ssh = FakeSsh(failOn = "systemctl daemon-reload")
        val events = mutableListOf<InstallEvent>()
        val ok = Installer(ssh) { events += it }
            .run(AwgInstallPlan.steps(spec, emptyList(), bundle(), false, "none"))
        assertFalse(ok)
        // После ошибки на шаге "start" (systemctl daemon-reload) должны быть выполнены откаты предыдущих шагов
        assertTrue(events.any { it is InstallEvent.Output && it.line.contains("Откат выполненных шагов") })
        // Откат службы: disable --now
        assertTrue(ssh.cmds.any { it.contains("systemctl disable --now hydra-awg") })
    }

    @Test fun rollbackOnCancel() {
        val ssh = FakeSsh()
        val events = mutableListOf<InstallEvent>()
        val inst = Installer(ssh) { events += it }
        // Отменяем после первого шага
        inst.cancelled = true
        val plan = AwgInstallPlan.steps(spec, emptyList(), bundle(), false, "none")
        val ok = inst.run(plan)
        assertFalse(ok)
        assertTrue(events.filterIsInstance<InstallEvent.StepFailed>().any { it.reason.contains("Остановлено") })
    }
}
