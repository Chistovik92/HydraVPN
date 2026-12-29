package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.subscription.WdttLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Сервер WDTT (0.8.6-b): закреплённый deploy.sh, бинарник из релиза Hydra с проверкой SHA-256, порядок шагов. */
class WdttServerPanelTest {
    private val steps = WdttServerPanel.installSteps("arm64", 2222, "ufw", "p" + "x".repeat(39))
    private fun step(id: String) = steps.single { it.id == id }

    @Test fun pinIsTheRawDeployScriptOfThePinnedUpstreamCommit() {
        assertEquals("7543a6f6b5eed820aa2ace16ecd39d18bf65298f36af24446a6f5ace6fbb176e", WdttServerPanel.pinnedSha256())
        assertEquals("https://raw.githubusercontent.com/SpaceNeuroX/proxy-turn-vk-android/81179e5476d5a761872479383e82a7404f64beb0/app/src/main/assets/deploy.sh", WdttServerPanel.SCRIPT_URL)
        assertEquals("81179e5476d5a761872479383e82a7404f64beb0", WdttServerPanel.UPSTREAM_REF)
        // тот же коммит, что у встроенного клиента (scripts/build-wdtt.sh) — сервер и клиент не расходятся
        val script = java.io.File("scripts/build-wdtt.sh").takeIf { it.isFile }
        if (script != null) assertTrue(script.readText().contains(WdttServerPanel.UPSTREAM_REF), "scripts/build-wdtt.sh: другой коммит апстрима")
    }

    @Test fun binaryComesFromTheHydraReleaseAndIsCheckedBeforeUnpack() {
        assertEquals("https://github.com/${AwgBundleLoader.REPO}/releases/download/v${WdttServerPanel.ASSET_VERSION}/Hydra-wdtt-server-${WdttServerPanel.ASSET_VERSION}-arm64.zip",
            WdttServerPanel.releaseUrl("arm64"))
        val fetch = step("wdtt-fetch").command!!
        assertTrue(WdttServerPanel.releaseUrl("arm64") in fetch && WdttServerPanel.releaseUrl("arm64") + ".sha256" in fetch, fetch)
        assertTrue("sha256sum" in fetch && "[ \"\$expected\" = \"\$got\" ]" in fetch, fetch)
        assertTrue("curl -fL" in fetch && "--retry" in fetch, fetch)
    }

    @Test fun orderIsFixedAndInstallerRunsLast() {
        val ids = steps.map { it.id }
        fun at(id: String) = ids.indexOf(id)
        assertTrue(at("wdtt-os") == 0 && ids[1] == "wdtt-arch" && ids[2] == "wdtt-exists", ids.toString())
        for ((a, b) in listOf("wdtt-fetch" to "wdtt-unpack", "wdtt-unpack" to "wdtt-password", "wdtt-password" to "wdtt-token",
            "wdtt-token" to "wdtt-script", "wdtt-script" to "wdtt-deploy", "wdtt-deploy" to "wdtt-active", "wdtt-active" to "wdtt-mark")) {
            assertTrue(at(a) in 0 until at(b), "$a должен идти раньше $b: $ids")
        }
        assertEquals("wdtt-mark", ids.last(), ids.toString())
    }

    @Test fun installerIsVerifiedBeforeItRunsAndSshPortIsPassed() {
        val sh = step("wdtt-script").command!!
        assertTrue(WdttServerPanel.SCRIPT_URL in sh && "sha256sum -c" in sh && WdttServerPanel.pinnedSha256()!! in sh, sh)
        val run = step("wdtt-deploy").command!!
        assertTrue("WDTT_SSH_PORT=2222 bash ${WdttServerPanel.DEPLOY} install" in run && "WDTT_DEPLOY_OK" in run, run)
        // пароль и токен уходят файлами 0600, не аргументами
        assertEquals(384, step("wdtt-password").upload!!.mode)
        assertTrue(step("wdtt-token").command!!.contains("openssl rand -hex 32"))
        assertFalse(steps.any { it.command.orEmpty().contains("px".repeat(20)) }, "пароль не должен быть в командной строке")
    }

    @Test fun refusesUnknownArchAndMissingPin() {
        assertFailsWith<IllegalArgumentException> { WdttServerPanel.installSteps("armv7", 22, "none", "p") }
        assertFailsWith<IllegalArgumentException> { WdttServerPanel.installSteps("amd64", 0, "none", "p") }
        // без закреплённого хеша установщик не скачивается и не запускается совсем
        val f = ScriptPins::class.java.getDeclaredField("SHA256").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val m = f.get(ScriptPins) as MutableMap<String, String>
        val k = "${WdttServerPanel.REPO}@${WdttServerPanel.UPSTREAM_REF}/${WdttServerPanel.SCRIPT}"
        val saved = m.remove(k)
        val msg = try { WdttServerPanel.installSteps("amd64", 22, "none", "p"); null } catch (e: IllegalArgumentException) { e.message } finally { if (saved != null) m[k] = saved }
        assertTrue(msg.orEmpty().startsWith("installer URL not configured"), msg)
    }

    @Test fun firewallPortsAreOpenedOnlyWhenAsked() {
        assertTrue(WdttServerPanel.installSteps("amd64", 22, "none", "p").none { it.id.startsWith("wdtt-fw") })
        val fw = steps.filter { it.id.startsWith("wdtt-fw") }
        assertEquals(listOf("wdtt-fw-0", "wdtt-fw-1", "wdtt-fw-2"), fw.map { it.id })
        assertTrue(fw.all { "ufw allow" in it.command!! })
        assertEquals(listOf("56000/udp", "56000/tcp", "56002/tcp"), WdttServerPanel.PORTS)
    }

    @Test fun uninstallStatusAndWipe() {
        val cmd = WdttServerPanel.uninstallCommand()
        assertTrue(cmd.contains("bash ${WdttServerPanel.DEPLOY} uninstall") && cmd.contains("rm -rf ${WdttServerPanel.CONFIG_DIR}"), cmd)
        assertTrue(cmd.indexOf(WdttServerPanel.CONFIG_DIR) > cmd.indexOf("uninstall"), "каталог /etc/wdtt снимается после штатного uninstall")
        val st = ServerOps.parseStatus("WDTT=1\nWDTT_MARK=1\nWDTT_STATE=active\n---END")
        assertTrue(st.wdttInstalled && st.wdttByHydra && st.wdttState == "active")
        assertFalse(ServerOps.parseStatus("WDTT=0\nWDTT_MARK=0\n---END").let { it.wdttInstalled || it.wdttByHydra })
        assertTrue(ServerOps.statusCommand().contains("WDTT_STATE="))
        assertTrue(ServerOps.wipeSteps().any { it.id == "wipe-wdtt" && it.command!!.contains(WdttServerPanel.uninstallCommand()) })
        assertTrue(ServerOps.wipeSteps().last().command!!.contains(WdttServerPanel.BIN))
        assertEquals("systemctl restart wdtt && systemctl is-active wdtt", WdttServerPanel.restartCommand())
    }

    @Test fun adminAccessAndClientLink() {
        assertEquals("sha256/abc=", WdttServerPanel.adminPin("noise\nWDTT_ADMIN_PIN|sha256/abc=\nWDTT_DEPLOY_OK"))
        assertNull(WdttServerPanel.adminPin("WDTT_ADMIN_PIN|md5/abc"))
        val tok = "ab".repeat(32)
        assertEquals(tok to "sha256/abc=", WdttServerPanel.parseAdmin("$tok\nabc=\n"))
        assertNull(WdttServerPanel.parseAdmin("short\nabc="))
        assertEquals("https://203.0.113.5:56002/", WdttServerPanel.adminUrl("203.0.113.5"))
        val p = PanelInstance(PanelKind.WDTT, "https://h:56002/", "", "pass", "tok|sha256/pin", WdttServerPanel.ASSET_VERSION)
        assertEquals("tok" to "sha256/pin", WdttServerPanel.adminAccess(p))
        assertEquals("" to "", WdttServerPanel.adminAccess(p.copy(token = "")))
        assertEquals(40, WdttServerPanel.newPassword().length)
        val link = WdttServerPanel.clientLink("Моя звезда", "203.0.113.5", "p" + "x".repeat(39))!!
        assertTrue(link.startsWith("qwdtt://config?") && "pass=" in link && "hashes" !in link, link)
        assertEquals(Protocol.WDTT.id, WdttLink.parse(link)!!.protocolId)
        assertEquals(WdttLink.DEFAULT_PORT, WdttLink.parse(link)!!.port)
    }

    @Test fun wdttIsManageOnlyNotApi() {
        val srv = MyServer(id = "s", name = "s", host = "h", fingerprint = "x", panel = PanelInstance(PanelKind.WDTT, "https://h:56002/", "", "p", "t"))
        assertFalse(OtherPanelUsers.supported(srv))
        assertFalse(OtherPanelConnections.canCreate(srv))
        assertEquals(emptyList(), OtherPanelConnections.typesFor(PanelKind.WDTT))
        assertFalse(PanelNodes.supports(PanelKind.WDTT))
        assertEquals(emptyList(), PanelNodes.planPreview(PanelKind.WDTT, "main"))
        assertFalse(PanelBackups.supports(PanelKind.WDTT))
        assertEquals(emptyList(), PanelBackups.parse("x-ui-20261023-183005.db\nwdtt-20261023-183005.db", PanelKind.WDTT))
        assertFailsWith<IllegalArgumentException> { PanelBackups.restoreSteps(PanelKind.WDTT, "x-ui-20261023-183005.db") }
        assertNull(PanelWeb.login(srv.panel!!, "https://h:56002/"))
        assertFalse(PanelKind.WDTT.hydraSiteAccess)
        assertEquals(ServerKind.PANEL_WDTT, ServerKind.ofPanel(PanelKind.WDTT))
        assertEquals(PanelKind.WDTT, ServerKind.PANEL_WDTT.panel)
        assertFailsWith<IllegalStateException> { XuiPanel.certApplySteps(PanelKind.WDTT) }
    }
}
