package ru.gidravpn.hydra

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Статический контракт release gate: сам релиз и публикация в тестах не запускаются. */
class ReleaseBuildContractTest {
    private val gradle = File("build.gradle.kts").readText()
    private val release = File("../scripts/release.sh").readText()
    private val workflow = File("../.github/workflows/android.yml").readText()
    private val releaseWorkflow = File("../.github/workflows/release.yml").readText()
    private val desktopWorkflow = File("../.github/workflows/desktop.yml").readText()
    private val iosWorkflow = File("../.github/workflows/ios.yml").readText()
    private val releaseGuard = File("../.github/workflows/release-guard.yml").readText()
    private val trustTunnelBuild = File("../scripts/build-trusttunnel.sh").readText()
    private val buildLibbox = File("../scripts/build-libbox.sh").readText()
    private val packageDesktop = File("../scripts/package-desktop.sh").readText()
    private val linuxPackages = File("../scripts/check-linux-packages.sh").readText()

    @Test fun trustTunnelAndroidBuildUsesCliWithoutSetupWizard() {
        assertTrue("Android adapter must build the CLI target", "targets += \"trusttunnel_client\"" in trustTunnelBuild)
        assertTrue(
            "The desktop-only client FFI header must be excluded on Android",
            "#ifndef __ANDROID__\n#include \"trusttunnel_client_ffi.h\"\n#endif" in trustTunnelBuild,
        )
        assertTrue("The setup-wizard patch must be idempotent", "if new not in text:" in trustTunnelBuild)
        assertTrue(
            "The CLI must receive the Android deep-link includes and Rust library",
            "if (ANDROID)\n    target_link_libraries(trusttunnel_client trusttunnel_deeplink_ffi)" in trustTunnelBuild,
        )
        assertTrue(
            "Cargo must be able to fetch Git dependencies through the system Git configuration",
            "CARGO_NET_GIT_FETCH_WITH_CLI" in trustTunnelBuild,
        )
        assertTrue("Release payload must not contain unnecessary debug symbols", "--strip-unneeded" in trustTunnelBuild)
        assertFalse("Unsafe duplicate-symbol linking is forbidden", "--allow-multiple-definition" in trustTunnelBuild)
        assertFalse("Unresolved symbols must not be ignored", "--ignore-unresolved-symbol" in trustTunnelBuild)
    }

    @Test fun trustTunnelIsPackagedAndRequiredInEveryReleaseApk() {
        assertTrue("TrustTunnel jniLibs source set is missing", gradle.contains("jniLibs.srcDir(\"libs/trusttunnel\")"))
        assertTrue("TrustTunnel preflight must check the current ABI", release.contains("app/libs/trusttunnel/\$abi/libtrusttunnel.so"))
        val packagedLibs = Regex("for lib in ([^\\n]+)").find(release)?.groupValues?.get(1).orEmpty()
        assertTrue("TrustTunnel is missing from the APK content gate", "libtrusttunnel.so" in packagedLibs)
        val elfGate = "bash scripts/check-trusttunnel-elf.sh \"\$abi\""
        assertTrue("Local release must reject a JNI library instead of the CLI", elfGate in release)
        assertTrue("Release workflow must reject a JNI library instead of the CLI", elfGate in releaseWorkflow)
        assertTrue("Published-asset guard must reject a JNI library instead of the CLI", elfGate in releaseGuard)
    }

    @Test fun libboxCachePreservesReleaseMarkers() {
        val cache = workflow.substringAfter("name: Cache libbox.aar").substringBefore("uses: actions/setup-go")
        assertTrue("Cache must preserve libbox version", cache.contains("app/libs/libbox.aar.version"))
        assertTrue("Cache must preserve REALITY patch marker", cache.contains("app/libs/libbox.aar.patch"))
        // 0.8.6: CI собирает ядро тем же scripts/build-libbox.sh (форк hiddify-sing-box), что и локальная сборка.
        assertTrue("CI must build libbox through scripts/build-libbox.sh", Regex("bash scripts/build-libbox\\.sh").containsMatchIn(workflow))
        assertTrue(
            "Build script must write the upstream-fix marker",
            Regex("printf.*UPSTREAM-FIXED.*libbox\\.aar\\.patch").containsMatchIn(buildLibbox),
        )
    }

    @Test fun desktopPackagesRequireByeDpi() {
        assertTrue(
            "Every desktop image must reject a missing ByeDPI binary",
            Regex("BYEDPI=\"ciadpi(?:\\.exe)?\"").containsMatchIn(packageDesktop) &&
                packageDesktop.contains("[[ -f \"\$RES/\$BYEDPI\" ]]"),
        )
        assertTrue(
            "DEB/RPM payload checks must include ByeDPI",
            Regex("for bin in [^\\n]*ciadpi").containsMatchIn(linuxPackages),
        )
    }

    @Test fun trustTunnelDesktopAndIosAssetsAreVerifiedBeforePublication() {
        assertTrue(
            "Release must independently verify packaged Desktop/iOS payloads",
            "verify-payloads:" in releaseWorkflow && "scripts/check-release-assets.sh" in releaseWorkflow,
        )
        assertTrue("scripts/check-release-assets.sh classic" in desktopWorkflow)
        assertTrue(
            "iOS CI must build and inspect TrustTunnel inside the final IPA",
            "scripts/build-trusttunnel-ios.sh" in iosWorkflow && "scripts/check-release-assets.sh ios" in iosWorkflow,
        )
        assertTrue("scripts/check-release-assets.sh" in releaseGuard)
    }

    @Test fun prereleaseGuardUsesNumericBaseForVersionThresholds() {
        assertTrue(
            "Every release-guard step must derive the numeric base without dropping the full asset version",
            releaseGuard.split("base=\"\${v%%-*}\"").size - 1 >= 3,
        )
        for (threshold in listOf("0.6.25", "0.8.5", "0.8.7")) {
            assertTrue(
                "Prereleases such as 0.8.5-b must not disable the $threshold gate",
                "printf '%s\\n$threshold\\n' \"\$base\"" in releaseGuard,
            )
            assertFalse(
                "The full prerelease string must not be passed to the $threshold sort -V threshold",
                "printf '%s\\n$threshold\\n' \"\$v\"" in releaseGuard,
            )
        }
        assertTrue("Asset names must retain the complete prerelease version", "Hydra-full-\$v-\$abi.apk" in releaseGuard)
        assertTrue("Split release must check both editions", "\$prefix-full-\$v-\$abi.apk" in releaseGuard)
    }

    @Test fun draftTagReissueIsExplicitLeaseProtectedAndNeverTouchesPublishedReleases() {
        assertTrue("Moving an existing tag needs a separate explicit option", "--reissue-draft-tag)" in release)
        assertTrue("The option must set a dedicated reissue flag", "REISSUE_DRAFT=1" in release)
        assertTrue("A moved remote tag requires the expected remote object", "--force-with-lease=" in release)
        assertTrue("Existing releases must be checked for draft state", "--json isDraft" in release)
        assertTrue("Published releases must be rejected", "уже опубликован" in release)
        assertFalse("Unconditional tag creation breaks safe reissue", "\ngit tag -a \"\$TAG\"" in release)
        assertFalse("Unconditional force push is forbidden", Regex("git push[^\\n]*--force(?!-with-lease)").containsMatchIn(release))
    }

    @Test fun lintAndRealMigrationTestsBlockCiAndRelease() {
        assertFalse("CI must not discard the lint exit code", Regex("lintProStubDebug\\s*\\|\\|\\s*true").containsMatchIn(workflow))
        assertTrue("Release must run lint", ":app:lintProStubDebug" in release)
        assertTrue("Release must run migration tests against the release variant", ":app:testProStubReleaseUnitTest" in release)
        assertTrue("CI must run migration tests against the release variant", ":app:testProStubReleaseUnitTest" in workflow)
    }
}
