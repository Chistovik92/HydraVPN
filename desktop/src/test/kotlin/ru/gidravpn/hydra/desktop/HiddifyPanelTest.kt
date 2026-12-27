package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hiddify-Manager v14.2.0 (0.8.6): закреплённый выпуск, только Ubuntu 22+, честные «не поддерживается». */
class HiddifyPanelTest {
    private fun step(id: String) = HiddifyPanel.installSteps().single { it.id == id }.command!!

    @Test fun releaseIsPinnedAndCheckedBeforeUnpack() {
        assertEquals("31dccba1a6e086d470d1292a85507cdc531672d37b18ac6c756048216a0714fc", HiddifyPanel.pinnedSha256())
        assertEquals("https://github.com/hiddify/Hiddify-Manager/releases/download/v14.2.0/hiddify-manager.zip", HiddifyPanel.releaseUrl())
        val ids = HiddifyPanel.installSteps().map { it.id }
        assertTrue(ids.indexOf("hiddify-fetch") < ids.indexOf("hiddify-unpack") && ids.indexOf("hiddify-unpack") < ids.indexOf("hiddify-install"), ids.toString())
        val fetch = step("hiddify-fetch")
        assertTrue(HiddifyPanel.ZIP_SHA256 in fetch && "sha256sum -c" in fetch && HiddifyPanel.releaseUrl() in fetch, fetch)
        assertTrue(step("hiddify-install").contains("bash scripts/install.sh --no-gui"))
    }

    @Test fun refusesNonUbuntuBeforeChangingAnything() {
        val os = HiddifyPanel.installSteps().first()
        val osCommand = os.command!!
        assertEquals("hiddify-os", os.id)
        assertTrue("VERSION_ID" in osCommand && "-ge 22" in osCommand && "id -u" in osCommand, osCommand)
        // проверка системы — раньше загрузки и установки
        assertTrue(HiddifyPanel.installSteps().zipWithNext().none { (a, b) -> a.id == "hiddify-os" && b.id != "hiddify-exists" })
    }

    @Test fun autoUpdateIsOffAndInstallIsMarked() {
        assertTrue(step("hiddify-no-update").contains("set-setting --key auto_update --val False"))
        assertTrue(step("hiddify-mark").contains(HiddifyPanel.MARK))
        assertEquals("${ServerOps.STATE_DIR}/hiddify.installed", HiddifyPanel.MARK)
        assertTrue(step("hiddify-active").contains("systemctl is-active hiddify-panel"))
    }

    @Test fun uninstallRunsOwnScriptThenRemovesLeftovers() {
        val cmd = HiddifyPanel.uninstallCommand()
        val run = cmd.indexOf("bash scripts/uninstall.sh")
        assertTrue(run >= 0, cmd)
        assertFalse(cmd.contains("uninstall.sh purge") || cmd.contains("uninstall.sh\" purge"), cmd)
        for (f in listOf("/opt/hiddify-manager", "/usr/bin/hiddify", "/etc/sudoers.d/hiddify", HiddifyPanel.MARK)) assertTrue(cmd.lastIndexOf(f) > run, "$f in $cmd")
    }

    @Test fun adminUrlIsOnlyReadFromOutput() {
        assertEquals("https://example.com/abcdef1234/", HiddifyPanel.adminUrl("Admin URL: https://example.com/abcdef1234/, other: http://h/xyz/\n"))
        assertEquals("http://203.0.113.5:9000/secret/", HiddifyPanel.adminUrl("http://203.0.113.5:9000/secret/"))
        assertNull(HiddifyPanel.adminUrl("no urls here"))
    }

    @Test fun hiddifyUsersAndConnectionsStayUnsupported() {
        // REST API пользователей и подключений не проверен — Hydra не выдумывает запросы
        assertFalse(OtherPanelUsers.supported(MyServer(id = "s", name = "s", host = "h", fingerprint = "x", panel = PanelInstance(PanelKind.HIDDIFY, "https://h/", "", "", "", ""))))
        assertEquals(emptyList(), OtherPanelConnections.typesFor(PanelKind.HIDDIFY))
        assertNull(PanelWeb.login(PanelInstance(PanelKind.HIDDIFY, "https://h/", "u", "p", ""), "https://h/"))
        assertFalse(PanelKind.HIDDIFY.hydraSiteAccess)
        assertEquals(ServerKind.PANEL_HIDDIFY, ServerKind.ofPanel(PanelKind.HIDDIFY))
        assertEquals(PanelKind.HIDDIFY, ServerKind.PANEL_HIDDIFY.panel)
    }

    // ---------------------------------------------------------------------------------------------- ноды (0.8.6)

    @Test fun hiddifyNodeIsTheSamePinnedReleaseWithoutThePanelMark() {
        val ids = PanelNodes.hiddifyNodeSteps().map { it.id }
        assertTrue(PanelNodes.supports(PanelKind.HIDDIFY))
        assertFalse("hiddify-mark" in ids, ids.toString())
        assertEquals("hn-mark", ids.last())
        assertTrue(PanelNodes.hiddifyNodeSteps().last().command!!.contains(HiddifyPanel.NODE_MARK))
        assertEquals("${ServerOps.STATE_DIR}/hiddify-node.installed", HiddifyPanel.NODE_MARK)
        // тот же план, что у панели: сверка SHA-256 до распаковки, только Ubuntu 22+, откат при сбое установки
        assertEquals(HiddifyPanel.installSteps().dropLast(1).map { it.id }, ids.dropLast(1))
        val fetch = PanelNodes.hiddifyNodeSteps().single { it.id == "hiddify-fetch" }.command!!
        assertTrue("sha256sum -c" in fetch && HiddifyPanel.ZIP_SHA256 in fetch, fetch)
        assertEquals(HiddifyPanel.uninstallCommand(), PanelNodes.hiddifyNodeSteps().single { it.id == "hiddify-install" }.rollback)
        assertTrue(PanelNodes.planPreview(PanelKind.HIDDIFY, "main").isNotEmpty())
        assertTrue(HiddifyPanel.nodeUninstallCommand().contains(HiddifyPanel.NODE_MARK))
    }

    @Test fun hiddifyRegisterBodyUsesUpstreamSchemaAndNoKeyInCommands() {
        val body = org.json.JSONObject(String(HiddifyPanel.registerBody("https://panel.example.com/secretpath/", "Hydra-node", "0f0e0d0c-0b0a-4988-9776-543210abcdef")))
        assertEquals("https://panel.example.com/secretpath/", body.getString("parent_panel"))
        assertEquals("Hydra-node", body.getString("name"))
        assertEquals("0f0e0d0c-0b0a-4988-9776-543210abcdef", body.getString("apikey"))
        assertEquals(setOf("parent_panel", "name", "apikey"), body.keys().asSequence().toSet())
        assertFailsWith<IllegalArgumentException> { HiddifyPanel.registerBody("http://panel.example.com/p/", "n", "0f0e0d0c-0b0a") }
        assertFailsWith<IllegalArgumentException> { HiddifyPanel.registerBody("https://panel.example.com/p/", "n", "bad key; rm -rf /") }

        val info = HiddifyPanel.parseParentInfo("https://panel.example.com/secretpath/\n0f0e0d0c-0b0a-4988-9776-543210abcdef\n")!!
        assertEquals("https://panel.example.com/secretpath/" to "0f0e0d0c-0b0a-4988-9776-543210abcdef", info)
        assertNull(HiddifyPanel.parseParentInfo("\n0f0e0d0c-0b0a-4988-9776-543210abcdef\n"))   // нет домена — нода не подключится
        assertNull(HiddifyPanel.parseParentInfo("http://1.2.3.4/p/\n0f0e0d0c\n"))
        // jq читает ссылки с доменом (панель даёт две ссылки по IP первыми) и путь так же, как hiddify-http-api в utils.sh
        val cmd = HiddifyPanel.parentInfoCommand()
        assertTrue("panel_links[2:]" in cmd && "api_path" in cmd && "api_key" in cmd && "current.json" in cmd, cmd)
    }

    @Test fun hiddifyLocalApiKeepsTheKeyOutOfArgvAndLog() {
        val cmd = HiddifyPanel.nodeRegisterCommand()
        assertTrue(cmd.startsWith("hapi(){") && "curl -sS -m 60 -K" in cmd && "http://localhost:9000/" in cmd, cmd)
        assertTrue("Hiddify-API-Key" in cmd && ".api_key" in cmd && "current.json" in cmd && "chmod 600" in cmd && "rm -f" in cmd, cmd)
        assertTrue("child/register-parent/" in cmd && "X-Async-Job: 1" in cmd && HiddifyPanel.NODE_BODY in cmd, cmd)
        assertFalse(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").containsMatchIn(cmd), cmd)
        assertEquals(HiddifyPanel.localApi("DELETE", "admin/nodes/7/"), HiddifyPanel.nodeRemoveCommand(7))
        assertFailsWith<IllegalArgumentException> { HiddifyPanel.nodeRemoveCommand(0) }
        assertFailsWith<IllegalArgumentException> { HiddifyPanel.nodeJobCommand("../x") }
        assertTrue(HiddifyPanel.nodeJobCommand("0f0e0d0c0b0a49889776543210abcdef").contains("child/register-parent-job/0f0e0d0c0b0a49889776543210abcdef/"))
    }

    @Test fun hiddifyRegisterJobAnswersAreParsed() {
        val start = HiddifyPanel.parseJobStart("""{"job": "0f0e0d0c0b0a49889776543210abcdef"}""")!!
        assertEquals("running" to "0f0e0d0c0b0a49889776543210abcdef", start.state to start.id)
        val done = HiddifyPanel.parseJobState("""{"state": "done", "result": {"status": 200, "msg": "ok"}}""")!!
        assertTrue(done.done && !done.failed)
        val failed = HiddifyPanel.parseJobState("""{"state": "failed", "error": {"status": 400, "message": "child.register-failed: sending the data to the parent (p.example.com): SSL: CERTIFICATE_VERIFY_FAILED", "detail": {"where": "node", "kind": "parent_connection", "step": "sending", "reason": "SSL"}}}""")!!
        assertTrue(failed.failed && "[parent_connection]" in failed.message, failed.message)
        assertTrue(HiddifyPanel.parseJobStart("""{"message": "Invalid JSON"}""")!!.failed)
        assertNull(HiddifyPanel.parseJobStart("invalid config file"))
        assertEquals(12, HiddifyPanel.nodeId("""{"nodes": [{"id": 3, "name": "other"}, {"id": 12, "name": "Hydra-node"}], "panel_version": "14.2.0"}""", "Hydra-node"))
        assertEquals(0, HiddifyPanel.nodeId("""{"nodes": [{"id": 3, "name": "other"}]}""", "Hydra-node"))
    }

    @Test fun statusReportsHiddifyPresenceAndState() {
        val st = ServerOps.parseStatus("HIDDIFY=1\nHIDDIFY_MARK=1\nHIDDIFY_STATE=active\n---END")
        assertTrue(st.hiddifyInstalled && st.hiddifyByHydra)
        assertEquals("active", st.hiddifyState)
        val none = ServerOps.parseStatus("HIDDIFY=0\nHIDDIFY_MARK=0\n---END")
        assertFalse(none.hiddifyInstalled || none.hiddifyByHydra)
        assertTrue(ServerOps.statusCommand().contains("HIDDIFY_STATE="))
        assertTrue(ServerOps.wipeSteps().any { it.id == "wipe-hiddify" && it.command!!.contains(HiddifyPanel.uninstallCommand()) })
    }
}
