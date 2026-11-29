package ru.gidravpn.hydra.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Закреплённые ресурсы TrustTunnel и обязательные packaging gates для Desktop/Classic. */
class TrustTunnelBuildContractTest {
    private val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "desktop/build.gradle.kts").isFile }
        ?: error("корень проекта не найден")
    private val gradle = File(root, "desktop/build.gradle.kts").readText()

    @Test fun `official v1_3_0 assets are pinned and mirrored`() {
        val assets = mapOf(
            "linux-x86_64.tar.gz" to "99e764bb2c080f7a60c441b51ad75fa7ec00e6c8a80afe36030af37201ba32f7",
            "linux-aarch64.tar.gz" to "837ec64520d546cdf8e7a327614589f64dc6c4f30e408e3788de7bfaef05b52b",
            "linux-armv7.tar.gz" to "19a0c479df4b2bce0ea3ea09777fc78be2918d0f7e8360279e1eee543284ac01",
            "macos-universal.tar.gz" to "2896dd6e0ddeed6b379c5a7be72b26ba1bbc7ad830182ebc2d1f880965925186",
            "windows-x86_64.zip" to "3c149e575fc3614cc184030b6a5188dc57f3d9c5cb91a264de6206d4416e5338",
            "windows-aarch64.zip" to "4e1b0e02c806980e87f21f8d6e2f73da2376eb0cf748369a4e162ced38513571",
            "windows-i686.zip" to "875b1e6e4bd000cb2cbd6db070b6c8ca4845a564ace1ce2cf7f7da627b88b455",
        )
        assertTrue("val trustTunnelVersion = \"1.3.0\"" in gradle)
        assertTrue("https://github.com/TrustTunnel/TrustTunnelClient/releases/download/v\$trustTunnelVersion/\$asset" in gradle)
        assertTrue("\$depsMirror/TrustTunnel-\$trustTunnelVersion-\$asset" in gradle)
        for ((suffix, sha) in assets) {
            assertTrue("trusttunnel_client-v1.3.0-$suffix" in gradle, "нет asset $suffix")
            assertTrue(sha in gradle, "нет SHA-256 для $suffix")
        }
        assertTrue("LICENSE-trusttunnel" in gradle)
        assertTrue("**/LICENSE.txt" in gradle, "pinned v1.3.0 archives contain LICENSE.txt")
        assertTrue("downloadTrustTunnel" in gradle)
        assertTrue(Regex("setOf\\([^)]*\"trusttunnel\"").containsMatchIn(gradle), "prepareAppResources не сохраняет executable bit")
        assertTrue("**/resources/trusttunnel" in gradle)
    }

    @Test fun `classic uses official assets except pinned linux x86 source build`() {
        fun target(id: String): String {
            val start = gradle.indexOf("Classic(\"$id\"")
            assertTrue(start >= 0, "нет Classic $id")
            val next = gradle.indexOf("\n    Classic(\"", start + 1).let { if (it >= 0) it else gradle.indexOf("\n)", start) }
            return gradle.substring(start, next)
        }
        assertTrue("trustTunnel = \"trusttunnel_client-v1.3.0-windows-i686.zip\"" in target("windows-x86"))
        assertTrue("trustTunnel = \"trusttunnel_client-v1.3.0-windows-x86_64.zip\"" in target("windows-x64"))
        assertTrue("trustTunnel = \"trusttunnel_client-v1.3.0-linux-armv7.tar.gz\"" in target("linux-armv7"))
        assertTrue("trustTunnelSource = true" in target("linux-x86"))
        assertFalse("trustTunnel =" in target("linux-x86"), "upstream v1.3.0 не публикует linux-i686")
        assertTrue("dependsOn(buildTrustTunnelLinuxI686)" in gradle)
        assertTrue("checkNotNull(t.trustTunnel)" in gradle, "официальные ассеты остаются обязательными")
        assertTrue("assertLinuxI686TrustTunnel" in gradle, "готовый Classic linux-x86 должен проверять ELF32/i686/static")
        assertTrue("TrustTunnel обязателен для Classic" in gradle)
        assertTrue("LICENSE-trusttunnel" in gradle)
    }

    @Test fun `linux x86 source build is pinned and verifies real binary and socks`() {
        val script = File(root, "scripts/build-trusttunnel-linux-i686.sh").readText()
        assertTrue("CLIENT_COMMIT=\"232f151ea9864849a422666f1ce73ddc1bb4de3a\"" in script)
        assertTrue("CLIENT_VERSION=\"1.3.0\"" in script)
        assertTrue("dfaa8c8381db6c6b697a1fecf020a48bdd6c074319d738072e06f8cf8d922d45" in script)
        assertTrue("PRESET=\"musl-cross-i686-relwithdebinfo\"" in script)
        assertTrue("-target;x86-linux-musl" in script, "Zig 0.17 называет 32-битную архитектуру x86")
        assertTrue("i686-unknown-linux-musl" in script)
        assertTrue("CONAN_HOME=\"\$WORK/conan2\"" in script, "Conan package builds не должны запускать вложенный provider")
        assertTrue(".*-musl(eabi)?(-.*)?$" in script, "target x86-linux-musl должен выбирать musl profile")
        assertTrue("build --locked" in script)
        assertTrue("readelf -h" in script)
        assertTrue("readelf -l" in script)
        assertTrue("Intel 80386" in script)
        assertTrue("INTERP" in script)
        assertTrue("--version" in script)
        assertTrue("SOCKS positive: OK" in script)
        assertTrue("--noproxy \"\" " in script, "SOCKS requests не должны обходиться через NO_PROXY")
        assertTrue("--noproxy '*'" in script, "direct baseline не должен использовать proxy env")
        assertTrue("assert_smoke_processes_alive" in script)
        assertTrue("assert_client_and_http_alive" in script)
        assertTrue("Direct baseline after endpoint loss: OK" in script)
        assertTrue("SOCKS negative (endpoint loss, no direct fallback): OK" in script)
        assertTrue("LICENSE" in script)
        assertTrue("trusttunnel_client-v\${CLIENT_VERSION}-linux-i686-source.tar.gz" in script)
    }

    @Test fun `desktop packages require client and license`() {
        val packaging = File(root, "scripts/package-desktop.sh").readText()
        val linux = File(root, "scripts/check-linux-packages.sh").readText()
        assertTrue("TRUSTTUNNEL=\"trusttunnel.exe\"" in packaging)
        assertTrue("TRUSTTUNNEL=\"trusttunnel\"" in packaging)
        assertTrue("\$RES/\$TRUSTTUNNEL" in packaging)
        assertTrue("LICENSE-trusttunnel" in packaging)
        assertTrue(Regex("for bin in [^;]*trusttunnel").containsMatchIn(linux))
        assertTrue("LICENSE-trusttunnel" in linux)
    }
}
