package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AdGuard Home v1.0.3 (0.8.7, задача 5.1): закреплённый архив с проверкой SHA-256, пароль — файлом 0600, порядок шагов и откат,
 * копия-архив и восстановление с возвратом прежнего состояния, удаление и очистка.
 */
class AdGuardPanelTest {
    private val pw = "p" + "x".repeat(39)
    private val steps = AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw)
    private fun step(id: String) = steps.single { it.id == id }

    @Test fun pinsAreTheReleaseChecksums() {
        assertEquals("v1.0.3", AdGuardPanel.VERSION)
        assertEquals("https://github.com/AdguardTeam/AdGuardHome/releases/download/v1.0.3/AdGuardHome_linux_amd64.tar.gz", AdGuardPanel.releaseUrl("amd64"))
        // checksums.txt выпуска v1.0.3 (сверено 29.12.2026; amd64 совпал при загрузке на стенде)
        assertEquals("a0c599480f511178abec1fe1c05a7a7656a9772611618f1968243bd62ccabd2e", AdGuardPanel.pinnedSha256("amd64"))
        assertEquals("87ccc0d235f4d6b1746ca173d4df9e6badda0a03ff91c499c4bf6d2df78cee45", AdGuardPanel.pinnedSha256("arm64"))
        assertNull(AdGuardPanel.pinnedSha256("armv7"))
    }

    @Test fun archiveIsCheckedBeforeAnythingRuns() {
        val fetch = step("ag-fetch").command!!
        assertTrue(AdGuardPanel.releaseUrl("amd64") in fetch && AdGuardPanel.pinnedSha256("amd64")!! in fetch, fetch)
        assertTrue("sha256sum -c -" in fetch, fetch)
        // никакого `curl | sh`: запускается только сама программа — после проверки и распаковки архива
        val pipeToShell = Regex("""\|\s*(sudo\s+)?(ba)?sh\b""")
        assertFalse(steps.any { it.command.orEmpty().let { c -> pipeToShell.containsMatchIn(c) } })
        assertTrue(step("ag-unpack").command!!.contains("--version"))
    }

    @Test fun orderIsFixedAndMarkIsLast() {
        val ids = steps.map { it.id }
        fun at(id: String) = ids.indexOf(id)
        assertTrue(at("ag-os") == 0 && ids[1] == "ag-arch" && ids[2] == "ag-exists" && ids[3] == "ag-tools", ids.toString())
        for ((a, b) in listOf("ag-fetch" to "ag-unpack", "ag-unpack" to "ag-port53", "ag-port53" to "ag-password", "ag-password" to "ag-service",
            "ag-service" to "ag-configure", "ag-configure" to "ag-login", "ag-login" to "ag-fw-0", "ag-fw-0" to "ag-mark")) {
            assertTrue(at(a) in 0 until at(b), "$a должен идти раньше $b: $ids")
        }
        assertEquals("ag-mark", ids.last(), ids.toString())
    }

    @Test fun credentialsTravelAsAFileAndNeverOnTheCommandLine() {
        val up = step("ag-password").upload!!
        assertEquals(384, up.mode)                                   // 0600
        assertEquals("/tmp/.hydra-adguard-setup.json", up.path)
        val body = JSONObject(String(up.data))
        assertEquals("hyabc123", body.getString("username")); assertEquals(pw, body.getString("password"))
        assertEquals("127.0.0.1", body.getJSONObject("web").getString("ip")); assertEquals(3000, body.getJSONObject("web").getInt("port"))
        assertEquals("0.0.0.0", body.getJSONObject("dns").getString("ip")); assertEquals(53, body.getJSONObject("dns").getInt("port"))
        assertFalse(body.has("dhcp"), "DHCP не настраивается")
        // для проверки входа — отдельный файл только с логином и паролем: `/control/login` с лишними полями отвечает 403
        val lup = step("ag-login-file").upload!!
        assertEquals(384, lup.mode); assertEquals("/tmp/.hydra-adguard-login.json", lup.path)
        val lb = JSONObject(String(lup.data)); assertEquals(setOf("name", "password"), lb.keys().asSequence().toSet())
        assertEquals("hyabc123", lb.getString("name")); assertEquals(pw, lb.getString("password"))
        assertTrue(steps.indexOf(step("ag-password")) < steps.indexOf(step("ag-login-file")) && steps.indexOf(step("ag-login-file")) < steps.indexOf(step("ag-service")))
        assertFalse(steps.any { it.command.orEmpty().contains(pw) || it.command.orEmpty().contains("hyabc123") }, "логин и пароль не должны быть в командной строке")
        // мастер установки обходится API; тело запроса — файлом, вход проверяется отдельным файлом (только name и password)
        val cfg = step("ag-configure").command!!
        assertTrue("--data-binary @/tmp/.hydra-adguard-setup.json" in cfg && "/control/install/configure" in cfg && "rm -f /tmp/.hydra-adguard-setup.json" in cfg, cfg)
        val login = step("ag-login").command!!
        assertTrue("/control/login" in login && "--data-binary @/tmp/.hydra-adguard-login.json" in login && "rm -f /tmp/.hydra-adguard-login.json" in login, login)
        assertTrue(login.contains("--data-binary @/tmp/.hydra-adguard-login.json") && !login.contains("--data-binary @/tmp/.hydra-adguard-setup.json"), "файл настройки для входа не годится — 403")
        // в команде службы закреплены адрес петли и запрет самообновления
        val svc = step("ag-service").command!!
        assertTrue("--no-check-update --web-addr 127.0.0.1:3000 -w /opt/hydra-adguard" in svc && "-s install" in svc, svc)
    }

    @Test fun refusesUnknownArchBadCredentialsAndMissingPin() {
        assertFailsWith<IllegalArgumentException> { AdGuardPanel.installSteps("armv7", "none", "hyabc123", pw) }
        assertFailsWith<IllegalArgumentException> { AdGuardPanel.installSteps("amd64", "none", "hyabc123", "short") }
        assertFailsWith<IllegalArgumentException> { AdGuardPanel.installSteps("amd64", "none", "Bad User", pw) }
        // без закреплённого хеша архив не скачивается совсем
        val f = ScriptPins::class.java.getDeclaredField("SHA256").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val m = f.get(ScriptPins) as MutableMap<String, String>
        val k = "${AdGuardPanel.REPO}@${AdGuardPanel.VERSION}/AdGuardHome_linux_amd64.tar.gz"
        val saved = m.remove(k)
        val msg = try { AdGuardPanel.installSteps("amd64", "none", "hyabc123", pw); null } catch (e: IllegalArgumentException) { e.message } finally { if (saved != null) m[k] = saved }
        assertTrue(msg.orEmpty().startsWith("archive not configured"), msg)
    }

    @Test fun standPortSkipsPort53AndFirewall() {
        val s = AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw, dnsPort = 5353)
        assertTrue(s.none { it.id == "ag-port53" || it.id.startsWith("ag-fw") })
        assertTrue(JSONObject(String(s.single { it.id == "ag-password" }.upload!!.data)).getJSONObject("dns").getInt("port") == 5353)
        assertTrue(s.single { it.id == "ag-login" }.command!!.contains("[:.]5353 '"))
        assertFailsWith<IllegalArgumentException> { AdGuardPanel.installSteps("amd64", "none", "hyabc123", pw, dnsPort = 0) }
        // в приложении — всегда 53: шаг освобождения порта и файрвол на месте
        assertTrue(step("ag-login").command!!.contains("[:.]53 '"))
    }

    @Test fun previewPlanBuildsWithoutRealCredentials() {
        // план до запуска: логин-заглушка должен проходить ту же проверку, что и настоящий логин (раньше — IllegalArgumentException «Неверный логин»)
        val plan = MyServerService { error("no bundle") }.planPreviewAdGuard("amd64", "ufw")
        assertEquals(steps.map { it.id }, plan.map { it.id })
        assertEquals(AdGuardPanel.PREVIEW_USER, JSONObject(String(plan.single { it.id == "ag-password" }.upload!!.data)).getString("username"))
        assertFalse(plan.any { it.command.orEmpty().contains(AdGuardPanel.PREVIEW_PASSWORD) })
    }

    @Test fun port53AndFirewall() {
        val p53 = step("ag-port53").command!!
        assertTrue(p53.contains(AdGuardPanel.RESOLVED_CONF) && "DNSStubListener=no" in p53 && "/run/systemd/resolve/resolv.conf" in p53, p53)
        assertTrue(AdGuardPanel.installSteps("amd64", "none", "hyabc123", pw).none { it.id.startsWith("ag-fw") })
        assertEquals(listOf("ag-fw-0", "ag-fw-1"), steps.filter { it.id.startsWith("ag-fw") }.map { it.id })
        assertTrue(steps.filter { it.id.startsWith("ag-fw") }.all { "ufw allow" in it.command!! })
        assertEquals(listOf("53/udp", "53/tcp"), AdGuardPanel.DNS_PORTS)
    }

    @Test fun port53StepRestoresTheStubListenerItselfWhenPortStaysBusy() {
        // Порт 53 занят другой программой (dnsmasq, bind): шаг обязан сам вернуть слушатель systemd-resolved и ссылку
        // resolv.conf — Installer откатывает только выполненные шаги, а сбойный шаг в их число не входит. Раньше при отказе
        // сервер оставался с выключенным stub и висящей ссылкой на ../run/systemd/resolve/stub-resolv.conf.
        val cmd = step("ag-port53").command!!
        val restore = "if [ -f ${AdGuardPanel.RESOLVED_CONF} ]; then rm -f ${AdGuardPanel.RESOLVED_CONF}; if [ -f ${AdGuardPanel.RESOLV_MARK} ]; then rm -f ${AdGuardPanel.RESOLV_MARK}; " +
            "ln -sf ../run/systemd/resolve/${AdGuardPanel.RESOLV_STUB} /etc/resolv.conf; fi; systemctl try-restart systemd-resolved >/dev/null 2>&1; fi; "
        // проверка порта — после отключения stub; занят — слушатель возвращается на месте и шаг завершается ошибкой
        val busy = "( ss -lunH 2>/dev/null; ss -ltnH 2>/dev/null ) | grep -qE '[:.]53 '"
        assertTrue(cmd.endsWith("if $busy; then $restore" + "false; fi; ! $busy"), cmd)
        assertEquals(1, Regex(Regex.escape(restore)).findAll(cmd).count(), "восстановление встречается в команде один раз: $cmd")
        // на стенде (порт ≠ 53) шага нет вовсе
        assertFalse(AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw, dnsPort = 5353).any { it.id == "ag-port53" })
    }

    /** Сервер для проверки установки: команды выполняются, [failOn] — подстрока команды, которая падает; откаты запоминаются. */
    private class InstallSsh(private val failOn: String? = null) : SshSession {
        val done = mutableListOf<String>(); val undone = mutableListOf<String>(); val files = mutableMapOf<String, ByteArray>()
        override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
            if (command.startsWith("mv -f '/tmp/.hydra-adguard-")) { val p = command.substringAfter("' ").trim('\''); val k = files.keys.firstOrNull { it.removeSuffix(".hydra-new") == p } ?: return ExecResult(1, "no upload for $p: ${files.keys}"); files[p] = files.remove(k)!!; return ExecResult(0, "") }
            val isRollback = command.startsWith("systemctl disable --now AdGuardHome") || command.startsWith("rm -f /tmp/.hydra-adguard-") ||
                command.startsWith("rm -f /tmp/.hydra-adguard.tar.gz") || command.startsWith("rm -rf /opt/hydra-adguard") ||
                command.startsWith("if [ -f ${AdGuardPanel.RESOLVED_CONF} ]") || command.startsWith("ufw delete")
            if (isRollback) { undone += command; return ExecResult(0, "") }
            if (failOn != null && command.contains(failOn)) { onLine("boom"); return ExecResult(1, "boom") }
            done += command
            return ExecResult(0, "active\n")
        }
        override fun upload(data: ByteArray, remotePath: String, mode: Int) { files[remotePath] = data }
        override fun close() {}
    }

    @Test fun failedSetupRollsEverythingBackIncludingTheService() {
        val ssh = InstallSsh(failOn = "/control/install/configure")
        val events = mutableListOf<InstallEvent>()
        assertFalse(Installer(ssh, listOf(pw)) { events += it }.run(steps))
        val failed = events.filterIsInstance<InstallEvent.StepFailed>().single()
        assertEquals("ag-configure", failed.step.id); assertTrue(failed.reason.endsWith("boom"), failed.reason)
        // служба снята штатной командой и каталог удалён, файл с паролем удалён, слушатель systemd-resolved возвращён
        assertTrue(ssh.undone.any { it.startsWith("systemctl disable --now AdGuardHome") && it.contains("-s uninstall") && it.contains("rm -rf /opt/hydra-adguard") }, ssh.undone.toString())
        assertTrue(ssh.undone.any { it.startsWith("rm -f /tmp/.hydra-adguard-setup.json") } && ssh.undone.any { it.startsWith("rm -f /tmp/.hydra-adguard-login.json") }, ssh.undone.toString())
        assertTrue(ssh.undone.any { it.startsWith("if [ -f ${AdGuardPanel.RESOLVED_CONF} ]") }, ssh.undone.toString())
        // метка не ставится, файрвол не открывается
        assertFalse(ssh.done.any { it.contains("adguard.installed") || it.startsWith("ufw allow") }, ssh.done.toString())
        assertFalse(events.any { it is InstallEvent.StepStart && it.step.id == "ag-login" })
    }

    @Test fun installSucceedsAndMarks() {
        val ssh = InstallSsh()
        val events = mutableListOf<InstallEvent>()
        assertTrue(Installer(ssh, listOf(pw)) { events += it }.run(steps))
        assertEquals(setOf("/tmp/.hydra-adguard-setup.json", "/tmp/.hydra-adguard-login.json"), ssh.files.keys)
        assertTrue(ssh.done.last().contains("touch ${AdGuardPanel.MARK}"))
        assertTrue(ssh.done.any { it.startsWith("ufw allow 53/udp") })
        assertFalse(events.filterIsInstance<InstallEvent.Output>().any { it.line.contains(pw) }, "пароль не попадает в журнал")
    }

    /**
     * Сервер AdGuard Home для проверки восстановления: [yaml] и [data] — что лежит в файле настроек и каталоге данных
     * (`OLD` — прежний каталог переименован в страховку), [accepts] — принимает ли служба подменённое состояние.
     * Моделирует только эффекты команд плана по отличительным подстрокам, слева направо.
     */
    private class RestoreSsh(private val accepts: Boolean = true, private val failAt: String? = null) : SshSession {
        var yaml = "CUR"; var data = "CUR"; var running = true; val cmds = mutableListOf<String>()
        private fun fail(onLine: (String) -> Unit): ExecResult { onLine("cp: error writing"); return ExecResult(1, "No space left on device") }
        override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
            cmds += command
            when {
                command == "systemctl stop AdGuardHome" -> running = false
                // restore-copy: копия настроек → временный файл; данные уходят в страховку; настройки — одним mv; данные — переименованием;
                // при сбое шаг сам возвращает прежний каталог (запись `if [ -d … .hydra-old-data ]` — в той же команде)
                command.contains("tmp=/opt/hydra-adguard/AdGuardHome.yaml.hydra-restore && cp") -> {
                    if (failAt == "yaml") return ExecResult(1, "cp: error writing")
                    data = "OLD"
                    if (failAt == "data") {
                        if (command.contains("mv /opt/hydra-adguard/.hydra-old-data /opt/hydra-adguard/data")) data = "CUR"   // самооткат шага
                        onLine("mv: error"); return ExecResult(1, "No space left on device")
                    }
                    yaml = "NEW"; data = "NEW"
                }
                // откат restore-copy: прежний каталог возвращается, только если данные были увезены
                command.startsWith("rm -rf /opt/hydra-adguard/.hydra-restore; if [ -d /opt/hydra-adguard/.hydra-old-data ]") -> if (data == "OLD") data = "CUR"
                // restore-start: служба либо принимает новое состояние, либо шаг сам возвращает прежнее
                command.startsWith("systemctl start AdGuardHome;") -> {
                    running = true
                    val ok = accepts || yaml == "CUR"
                    if (!ok) { yaml = "CUR"; data = "CUR" }
                    val v = if (ok) "restore-ok" else "restore-rolled-back"
                    onLine(v)
                    return ExecResult(if (ok) 0 else 1, v)
                }
                command.startsWith("systemctl start AdGuardHome") -> running = true
            }
            return ExecResult(0, "")
        }
        override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
        override fun close() {}
    }

    @Test fun backupFailsWhenTarFailsEvenIfTheArchiveLooksValid() {
        // tar возвращал ошибку (нет места, файл пропал при чтении), а архив с одним AdGuardHome.yaml считался копией —
        // восстановление из него потеряло бы data/. Код tar проверяется явно.
        val b = AdGuardPanel.backupCommand()
        assertTrue(b.contains("tar -czf") && Regex("rc=\\\$\\?").containsMatchIn(b), b)
        assertTrue(Regex("tar -czf[^;]*;\\s*rc=\\\$\\?;").containsMatchIn(b), "код tar не проверяется: $b")
    }

    @Test fun backupIsAnArchiveOfYamlAndData() {
        assertEquals("adguard", PanelBackups.key(PanelKind.ADGUARD))
        assertTrue(PanelBackups.supports(PanelKind.ADGUARD))
        val b = AdGuardPanel.backupCommand()
        assertTrue("tar -czf" in b && "AdGuardHome.yaml data" in b && "adguard-" in b && ".tgz" in b, b)
        assertTrue("chmod 600" in b && "tar -tzf" in b, b)
        assertEquals(1, Regex("\\$\\(date").findAll(b).count(), "имя копии вычисляется один раз: $b")
        val list = PanelBackups.parse("adguard-20261229-120000.tgz\nx-ui-20261228-100000.db\nadguard-20261228-090000.tgz\nadguard.txt\n", PanelKind.ADGUARD)
        assertEquals(listOf("adguard-20261229-120000.tgz", "adguard-20261228-090000.tgz"), list.map { it.file })
        assertEquals(listOf("x-ui-20261228-100000.db"), PanelBackups.parse("adguard-20261229-120000.tgz\nx-ui-20261228-100000.db", PanelKind.XUI).map { it.file })
        assertFailsWith<IllegalArgumentException> { PanelBackups.restoreSteps(PanelKind.ADGUARD, "x-ui-20261228-100000.db") }
        assertFailsWith<IllegalArgumentException> { PanelBackups.restoreSteps(PanelKind.ADGUARD, "../adguard-20261229-120000.tgz") }
    }

    @Test fun restoreSwapsAtomicallyAfterCheckingAndSavingTheCurrentState() {
        val plan = PanelBackups.restoreSteps(PanelKind.ADGUARD, "adguard-20261229-120000.tgz")
        assertEquals(listOf("restore-check", "restore-safe", "restore-stop", "restore-stage", "restore-copy", "restore-start"), plan.map { it.id })
        assertTrue(plan[0].command!!.contains("tar -tzf") && plan[1].command!!.contains("adguard-before-restore.tgz"))
        assertEquals("systemctl start AdGuardHome; true", plan[2].rollback, "«Остановить» после остановки — служба запускается снова")
        val copy = plan[4].command!!
        assertTrue("tmp=/opt/hydra-adguard/AdGuardHome.yaml.hydra-restore && cp" in copy && "mv -f \$tmp /opt/hydra-adguard/AdGuardHome.yaml" in copy, copy)
        // сбойная команда сама возвращает прежний каталог данных (Installer не откатывает сбойный шаг)
        assertTrue(copy.contains("|| { rm -rf /opt/hydra-adguard/.hydra-restore; if [ -d /opt/hydra-adguard/.hydra-old-data ]") && copy.endsWith("false; }"), copy)
        assertFalse("cp /opt/hydra-adguard/.hydra-restore/AdGuardHome.yaml /opt/hydra-adguard/AdGuardHome.yaml" in copy, "настройки заменяются одним mv, а не cp поверх")
        assertTrue("mv /opt/hydra-adguard/data /opt/hydra-adguard/.hydra-old-data" in copy, copy)

        val ok = RestoreSsh(accepts = true)
        assertTrue(Installer(ok) {}.run(plan)); assertTrue(ok.running); assertEquals("NEW", ok.yaml); assertEquals("NEW", ok.data)
        // служба не приняла копию — прежние настройки и данные на месте, служба запущена
        val bad = RestoreSsh(accepts = false)
        assertFalse(Installer(bad) {}.run(plan)); assertTrue(bad.running, bad.cmds.toString()); assertEquals("CUR", bad.yaml); assertEquals("CUR", bad.data)
        // не хватило места до перемещений — состояние прежнее, служба запущена
        val early = RestoreSsh(accepts = true, failAt = "yaml")
        assertFalse(Installer(early) {}.run(plan)); assertTrue(early.running, early.cmds.toString()); assertEquals("CUR", early.yaml); assertEquals("CUR", early.data)
        // данные уже увезены в страховку, а настройки заменить не удалось — откат шага возвращает прежний каталог
        val late = RestoreSsh(accepts = true, failAt = "data")
        assertFalse(Installer(late) {}.run(plan)); assertTrue(late.running, late.cmds.toString()); assertEquals("CUR", late.yaml); assertEquals("CUR", late.data, late.cmds.toString())
    }

    @Test fun cancelledRestoreLeavesTheServiceRunning() {
        val ssh = RestoreSsh(accepts = true)
        lateinit var inst: Installer
        inst = Installer(ssh) { e -> if (e is InstallEvent.StepStart && e.step.id == "restore-copy") inst.cancelled = true }
        assertFalse(inst.run(PanelBackups.restoreSteps(PanelKind.ADGUARD, "adguard-20261229-120000.tgz")))
        assertTrue(ssh.running, "служба осталась остановленной после «Остановить»; команды: ${ssh.cmds}")
        // шаг, выполнявшийся в момент нажатия, доводится до конца: состояние целое — прежнее или копия
        assertEquals(ssh.data, ssh.yaml, "состояние наполовину подменено; команды: ${ssh.cmds}")
    }

    @Test fun wipeRunsBackupInSubshellSoItsExitDoesNotAbortTheWipe() {
        // backupCommand() содержит `exit 0`/`exit 1`: вне подшелла `exit 0` («нет настроек — копии не нужна») обрывал весь шаг
        // очистки до удаления с кодом 0, а `exit 1` — обрывал без сообщения и оставшихся шагов очистки
        val w = ServerOps.wipeSteps().single { it.id == "wipe-adguard" }.command!!
        assertTrue(w.contains("if ( ${AdGuardPanel.backupCommand()} ); then"), w)
        assertFalse(w.contains("if { ${AdGuardPanel.backupCommand()}; }"), w)
        // и как у Remnawave: копия — до удаления, без копии программа не удаляется
        assertTrue(w.indexOf(AdGuardPanel.backupCommand()) < w.indexOf(AdGuardPanel.uninstallCommand()), w)
    }

    @Test fun uninstallStatusWipeAndKind() {
        val un = AdGuardPanel.uninstallSteps()
        assertEquals("ag-backup", un.first().id, "копия — до удаления")
        assertTrue(un.any { it.id == "ag-remove" && it.command!!.contains(AdGuardPanel.uninstallCommand()) && it.command!!.contains("test ! -e /opt/hydra-adguard") })
        assertEquals(listOf("ag-fw-0", "ag-fw-1"), un.filter { it.id.startsWith("ag-fw") }.map { it.id })
        val cmd = AdGuardPanel.uninstallCommand("dns.example.com")
        assertTrue(cmd.indexOf("-s uninstall") < cmd.indexOf("rm -rf /opt/hydra-adguard"), "штатный uninstall — до удаления каталога")
        assertTrue(cmd.contains(AdGuardPanel.MARK) && cmd.contains(AdGuardPanel.RESOLVED_CONF))
        assertTrue(cmd.contains("systemctl disable --now ${AdGuardTls.TIMER}.timer") && cmd.contains(AdGuardTls.STATE), "удаление панели снимает и настройку «Своего домена»")
        assertTrue(cmd.contains("--remove -d 'dns.example.com'"))
        assertTrue(AdGuardPanel.backupCommand().contains("tls=acme") && AdGuardPanel.backupCommand().contains("AdGuardHome.yaml data"), "копия включает ключи «Своего домена»")
        val st = ServerOps.parseStatus("ADGUARD=1\nADGUARD_MARK=1\nADGUARD_STATE=active\n---END")
        assertTrue(st.adguardInstalled && st.adguardByHydra && st.adguardState == "active")
        assertFalse(ServerOps.parseStatus("ADGUARD=0\nADGUARD_MARK=0\n---END").let { it.adguardInstalled || it.adguardByHydra })
        assertTrue(ServerOps.statusCommand().contains("ADGUARD_STATE="))
        val wipe = ServerOps.wipeSteps()
        val w = wipe.single { it.id == "wipe-adguard" }.command!!
        assertTrue(w.contains(AdGuardPanel.MARK) && w.contains(AdGuardPanel.backupCommand()) && w.indexOf(AdGuardPanel.backupCommand()) < w.indexOf(AdGuardPanel.uninstallCommand()), w)
        assertTrue(AdGuardPanel.uninstallCommand("dns.example.com").contains("systemctl disable --now ${AdGuardTls.TIMER}.timer"), "при удалении панели снимается таймер продления «Своего домена»")
        assertTrue(wipe.last().command!!.contains(AdGuardPanel.BIN))
        assertEquals("systemctl restart AdGuardHome && sleep 2 && systemctl is-active AdGuardHome", AdGuardPanel.restartCommand())
        assertTrue(MyServerService { error("no bundle") }.restartPanel(PanelKind.ADGUARD, Installer(FakeSsh(), onEvent = { })))
    }

    @Test fun kindIsTunnelOnlyWithoutUsersConnectionsNodesOrCertificates() {
        assertTrue(PanelKind.ADGUARD.tunnelOnly); assertFalse(PanelKind.ADGUARD.hydraSiteAccess)
        assertEquals(ServerKind.PANEL_ADGUARD, ServerKind.ofPanel(PanelKind.ADGUARD)); assertEquals(PanelKind.ADGUARD, ServerKind.PANEL_ADGUARD.panel)
        val p = PanelInstance(PanelKind.ADGUARD, "http://h:3000/", "u", "p", "", "v1.0.3")
        val srv = MyServer(id = "s", name = "s", host = "h", fingerprint = "x", panel = p)
        assertFalse(OtherPanelUsers.supported(srv)); assertFalse(OtherPanelConnections.canCreate(srv))
        assertEquals(emptyList(), OtherPanelConnections.typesFor(PanelKind.ADGUARD)); assertFalse(PanelNodes.supports(PanelKind.ADGUARD))
        assertNull(PanelWeb.login(p))
        assertFailsWith<IllegalStateException> { XuiPanel.certApplySteps(PanelKind.ADGUARD) }
        assertNull(OtherPanels.spec(PanelKind.ADGUARD))
        assertEquals("http://[2001:db8::1]:3000/", AdGuardPanel.siteUrl("2001:db8::1"))
        assertEquals("http://203.0.113.5:3000/", AdGuardPanel.siteUrl("203.0.113.5"))
        assertEquals(40, AdGuardPanel.newPassword().length)
        assertTrue(AdGuardPanel.newPassword().all { it in "0123456789abcdef" })
        assertTrue(Regex("hy[a-z0-9]{6}").matches(AdGuardPanel.newUser()))
    }

    private class FakeSsh : SshSession {
        override fun exec(command: String, onLine: (String) -> Unit) = ExecResult(0, "active\n")
        override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
        override fun close() {}
    }
}
