package ru.gidravpn.hydra.desktop

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.8.6-a: в пакет ПК вместе с бинарями идут тексты лицензий сторонних компонентов — LGPL-библиотеки архива zapret2
 * (WinDivert, cygwin1.dll) с предложением исходников и GPL-3.0 для клиента WDTT. Файлы раскладывает
 * desktop/build.gradle.kts (unpackZapret2, copyWdttLicense); здесь проверяется, что тексты не испорчены и что
 * сведения о версиях в уведомлении не разошлись с закреплёнными в сборке.
 */
class LicenseFilesTest {
    // Рабочая папка тестов — каталог модуля desktop.
    private val dir = File("packaging/licenses")
    private fun text(name: String): String = File(dir, name).readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n")
    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    @Test fun canonicalLicenceTextsAreIntact() {
        // Канонические тексты с gnu.org (в LGPL-3.0 от Cygwin отличается только адрес http/https в шапке).
        assertEquals("e3a994d82e644b03a792a930f574002658412f62407f5fee083f2555c5f23118", sha(text("LGPL-3.0.txt")), "LGPL-3.0.txt")
        assertEquals("edaef632cbb643e4e7a221717a6c441a4c1a7c918e6e4d56debc3d8739b233f6", sha(text("GPL-2.0.txt")), "GPL-2.0.txt")
        assertEquals("3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986", sha(text("GPL-3.0.txt")), "GPL-3.0.txt")
        assertEquals(File("../LICENSE").readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n"), text("GPL-3.0.txt"), "GPL-3.0 = LICENSE проекта")
        for (f in listOf("LGPL-3.0.txt", "GPL-2.0.txt", "GPL-3.0.txt", "LICENSE-wdtt", "NOTICE-WinDivert-Cygwin.txt")) {
            assertTrue(File(dir, f).length() > 1000, "$f слишком короткий или пустой")
        }
    }

    @Test fun wdttLicenseNamesTheBuiltCommitAndEndsWithGpl() {
        val gradle = File("build.gradle.kts").readText()
        val commit = Regex("""val wdttCommit = "([0-9a-f]{40})"""").find(gradle)!!.groupValues[1]
        val license = text("LICENSE-wdtt")
        assertTrue(commit in license, "в LICENSE-wdtt нет коммита WDTT $commit из build.gradle.kts")
        assertTrue("scripts/wdtt-hydra.patch" in license && "SpaceNeuroX/proxy-turn-vk-android" in license)
        assertTrue(license.endsWith(text("GPL-3.0.txt")), "LICENSE-wdtt должен заканчиваться полным текстом GPL-3.0")
    }

    @Test fun noticeMatchesTheBinariesShippedFromZapret2Archive() {
        val notice = text("NOTICE-WinDivert-Cygwin.txt")
        val gradle = File("build.gradle.kts").readText()
        val zapret2 = Regex("""val zapret2Version = "([^"]+)"""").find(gradle)!!.groupValues[1]
        val zapret = Regex("""val zapretVersion = "([^"]+)"""").find(gradle)!!.groupValues[1]
        // Версии внутри архивов zapret2-v1.0.8 и zapret-v72.13 (сверены по ресурсам DLL/SYS; WinDivert64.sys, WinDivert32.sys и cygwin1.dll
        // в обоих архивах побайтово совпадают): WinDivert 2.2.2, Cygwin 3.4.10-1.x86_64 и 3.3.6-1.i686.
        for (expected in listOf("zapret2 v$zapret2", "zapret v$zapret", "bol-van/zapret/tree/v$zapret", "LICENSE-zapret.txt", "LICENSE-zapret2.txt",
            "WinDivert 2.2.2", "3.4.10-1.x86_64", "3.3.6-1.i686",
            "1789526ecfb9ff5397c94f9f54c1a3dc2fb60440", "89a1e4a573d40b233011402f42630b970ff71291",
            "b612db5b14728214ca09355af5d1490df2fa1c2f", "WRITTEN OFFER", "LGPL-3.0.txt", "GPL-2.0.txt", "GPL-3.0.txt")) {
            assertTrue(expected in notice, "в NOTICE-WinDivert-Cygwin.txt нет «$expected»")
        }
    }
}
