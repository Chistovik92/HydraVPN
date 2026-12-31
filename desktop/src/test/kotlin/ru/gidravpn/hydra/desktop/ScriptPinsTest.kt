package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 0.8.2-rc2 (R1): установщики панелей закреплены «тегом + SHA-256»; смена тега без нового хеша ловится здесь. */
class ScriptPinsTest {
    @Test fun everyPinnedTagHasItsHash() {
        assertNotNull(ScriptPins.sha256("MHSanaei/3x-ui", XuiPanel.latestTag(), "install.sh"), "3x-ui ${XuiPanel.latestTag()}")
        assertNotNull(ScriptPins.sha256("alireza0/s-ui", OtherPanels.latestTag(OtherPanels.SUI), "install.sh"), "s-ui")
        assertNotNull(ScriptPins.sha256("alireza0/x-ui", OtherPanels.latestTag(OtherPanels.XUI), "install.sh"), "x-ui")
        assertNotNull(ScriptPins.sha256(NexoraPanel.REPO, NexoraPanel.TAG, "install.sh"), "Nexora")
        for (f in listOf("pasarguard.sh", "pg-node.sh")) assertNotNull(ScriptPins.sha256("PasarGuard/scripts", PasarGuardPanel.SCRIPTS_TAG, f), f)
        for (f in listOf("docker-compose-prod.yml", ".env.sample")) assertNotNull(ScriptPins.sha256("remnawave/backend", RemnawavePanel.TAG, f), f)
    }

    @Test fun installStepsCheckTheHashBeforeRunning() {
        val x = XuiPanel.installSteps(XuiPanel.InstallParams(XuiPanel.latestTag()), false, "none")
        val fetch = x.first { it.id == "xui-fetch" }.command!!
        assertTrue("sha256sum -c" in fetch && ScriptPins.sha256("MHSanaei/3x-ui", XuiPanel.latestTag(), "install.sh")!! in fetch)
        val s = OtherPanels.installSteps(OtherPanels.SUI, OtherPanels.Params(OtherPanels.latestTag(OtherPanels.SUI)), false, "none")
        assertTrue("sha256sum -c" in s.first { it.id == "panel-fetch" }.command!!)
        assertEquals(3, PasarGuardPanel.installSteps("key").first { it.id == "pg-fetch" }.command!!.split("sha256sum -c").size)
        val remoteNode = PanelNodes.pgNodeSteps("key", "203.0.113.5").first { it.id == "pgn-fetch" }.command!!
        assertTrue("sha256sum -c" in remoteNode && ScriptPins.sha256("PasarGuard/scripts", PasarGuardPanel.SCRIPTS_TAG, "pg-node.sh")!! in remoteNode)
        assertEquals(3, RemnawavePanel.installSteps("203.0.113.5").first { it.id == "rw-fetch" }.command!!.split("sha256sum -c").size)
        val nexora = NexoraPanel.installSteps().first { it.id == "nexora-fetch" }.command!!
        assertTrue("sha256sum -c" in nexora && ScriptPins.sha256(NexoraPanel.REPO, NexoraPanel.TAG, "install.sh")!! in nexora)
        val hiddify = HiddifyPanel.installSteps().first { it.id == "hiddify-fetch" }.command!!
        assertTrue("sha256sum -c" in hiddify && ScriptPins.sha256(HiddifyPanel.REPO, HiddifyPanel.TAG, HiddifyPanel.FILE)!! in hiddify)
        assertNotNull(ScriptPins.sha256(HiddifyPanel.REPO, HiddifyPanel.TAG, HiddifyPanel.FILE), "Hiddify-Manager ${HiddifyPanel.TAG}")
        val wdtt = WdttServerPanel.installSteps("amd64", 22, "none", WdttServerPanel.PREVIEW_PASSWORD).first { it.id == "wdtt-script" }.command!!
        assertTrue("sha256sum -c" in wdtt && ScriptPins.sha256(WdttServerPanel.REPO, WdttServerPanel.UPSTREAM_REF, WdttServerPanel.SCRIPT)!! in wdtt, wdtt)
        assertNotNull(ScriptPins.sha256(WdttServerPanel.REPO, WdttServerPanel.UPSTREAM_REF, WdttServerPanel.SCRIPT), "deploy.sh WDTT")
        val ag = AdGuardPanel.installSteps("amd64", "none", "hyabc123", "p" + "x".repeat(39)).first { it.id == "ag-fetch" }.command!!
        assertTrue("sha256sum -c" in ag && AdGuardPanel.pinnedSha256("amd64")!! in ag, ag)
        assertNotNull(ScriptPins.sha256(AdGuardPanel.REPO, AdGuardPanel.VERSION, "AdGuardHome_linux_arm64.tar.gz"), "AdGuard Home arm64")
        for (arch in listOf("amd64", "arm64")) assertNotNull(AdGuardTls.pinnedSha256(arch), "lego ${AdGuardTls.LEGO_VERSION} $arch")
    }

    @Test fun pinsAreSha256HexOfRawFileNotGitBlobSha() {
        // 0.8.4-rc1: пин NX был git-blob SHA-1 (40 симв.) из поля sha GitHub API — никогда не совпал бы с SHA-256 файла.
        for (h in ScriptPins.pinnedHashes) {
            assertEquals(64, h.length, h)
            assertTrue(h.all { it in "0123456789abcdef" }, h)
        }
    }

    @Test fun unknownTagHasNoPinAndNoCheck() {
        assertNull(ScriptPins.sha256("MHSanaei/3x-ui", "v0.0.1", "install.sh"))
        assertEquals("", ScriptPins.verify("MHSanaei/3x-ui", "v0.0.1", "install.sh", "/tmp/x"))
    }
}
