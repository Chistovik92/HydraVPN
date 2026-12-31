package ru.gidravpn.hydra.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.update.UpdateFeed

import java.io.File
import java.net.URI

/** Контракт издания Desktop: Pro и Lite ставятся рядом, не делят данные, схему ссылок, TUN и автозапуск. */
class DesktopEditionTest {
    @Test fun `pro identity is unchanged`() {
        if (!Platform.pro) return
        assertEquals("Hydra", Platform.appName)
        assertEquals("Hydra", Platform.appDir)
        assertEquals("hydra-vpn", Platform.pkgName)
        assertEquals("hydra", Platform.urlScheme)
        assertEquals("ru.gidravpn.hydra", Platform.bundleId)
        assertEquals("Hydra", Platform.launcherName)
        assertEquals("Hydra", Platform.tunName)
        assertEquals("hydra0", Platform.tunNameLinux)
        assertEquals("Hydra PPTP", Platform.pptpConnection)
        assertTrue(Platform.pro)
        assertFalse(Platform.lite)
    }

    @Test fun `lite identity is isolated from pro`() {
        if (!Platform.lite) return
        assertEquals("Hydra Lite", Platform.appName)
        assertEquals("HydraLite", Platform.appDir)
        assertEquals("hydra-vpn-lite", Platform.pkgName)
        assertEquals("hydralite", Platform.urlScheme)
        assertEquals("ru.gidravpn.hydralite", Platform.bundleId)
        assertEquals("HydraLite", Platform.launcherName)
        assertEquals("HydraLite", Platform.tunName)
        assertEquals("hydralite0", Platform.tunNameLinux)
        assertEquals("Hydra Lite PPTP", Platform.pptpConnection)
        assertTrue(Platform.dataDir.name == "HydraLite" || Platform.dataDir.name == "hydra-lite")
    }

    @Test fun `update feed selects the desktop artifact of its own edition`() {
        val feed = """
            {"tag_name":"v0.8.7","assets":[{"name":"Hydra-desktop-0.8.7-windows-x64.msi","browser_download_url":"https://github.com/Chistovik92/HydraVPN/releases/download/v0.8.7/Hydra-desktop-0.8.7-windows-x64.msi","size":1},{"name":"HydraLite-desktop-0.8.7-windows-x64.msi","browser_download_url":"https://github.com/Chistovik92/HydraVPN/releases/download/v0.8.7/HydraLite-desktop-0.8.7-windows-x64.msi","size":2}]}
        """.trimIndent()
        val info = UpdateFeed.parse(feed)
        assertEquals("Hydra-desktop-0.8.7-windows-x64.msi", UpdateFeed.pickDesktop(info, "windows", "x64", listOf("msi"), pro = true)?.name)
        assertEquals("HydraLite-desktop-0.8.7-windows-x64.msi", UpdateFeed.pickDesktop(info, "windows", "x64", listOf("msi"), pro = false)?.name)
        val picks = ru.gidravpn.hydra.desktop.core.Updates.pick(info, Os.WINDOWS, "x64", ru.gidravpn.hydra.desktop.core.Updates.InstallKind.INSTALLED, pro = Platform.pro)
        assertEquals(if (Platform.pro) "Hydra-desktop-0.8.7-windows-x64.msi" else "HydraLite-desktop-0.8.7-windows-x64.msi", picks?.name)
    }

    @Test fun `classic source set stays independent from the lite edition`() {
        val root = generateSequence(File(URI(Platform::class.java.protectionDomain.codeSource.location.toURI().toString())).parentFile) { it.parentFile }
            .firstOrNull { File(it, "desktop/build.gradle.kts").isFile }
        checkNotNull(root)
        assertTrue(java.io.File(root, "desktop/src/lite/kotlin").isDirectory)
        assertTrue(java.io.File(root, "desktop/src/proEdition/kotlin").isDirectory)
        assertTrue(java.io.File(root, "desktop/src/liteEdition/kotlin").isDirectory)
        val build = java.io.File(root, "desktop/build.gradle.kts").readText()
        assertTrue("hydraEdition" in build)
        assertTrue("liteJar" in build)
    }
}
