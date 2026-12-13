package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.servers.*
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test fun hiddifyIsManageOnlyNotApi() {
        // публичный REST API не проверен — Hydra не выдумывает запросы
        assertFalse(OtherPanelUsers.supported(MyServer(id = "s", name = "s", host = "h", fingerprint = "x", panel = PanelInstance(PanelKind.HIDDIFY, "https://h/", "", "", "", ""))))
        assertEquals(emptyList(), OtherPanelConnections.typesFor(PanelKind.HIDDIFY))
        assertFalse(PanelNodes.supports(PanelKind.HIDDIFY))
        assertEquals(emptyList(), PanelNodes.planPreview(PanelKind.HIDDIFY, "main"))
        assertFalse(PanelBackups.supports(PanelKind.HIDDIFY))
        assertNull(PanelWeb.login(PanelInstance(PanelKind.HIDDIFY, "https://h/", "u", "p", ""), "https://h/"))
        assertFalse(PanelKind.HIDDIFY.hydraSiteAccess)
        assertEquals(ServerKind.PANEL_HIDDIFY, ServerKind.ofPanel(PanelKind.HIDDIFY))
        assertEquals(PanelKind.HIDDIFY, ServerKind.PANEL_HIDDIFY.panel)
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
