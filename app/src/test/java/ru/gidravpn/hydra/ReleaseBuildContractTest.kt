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
    private val releaseGuard = File("../.github/workflows/release-guard.yml").readText()
    private val trustTunnelBuild = File("../scripts/build-trusttunnel.sh").readText()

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
        assertTrue(
            "Build must write the upstream-fix marker",
            Regex("printf.*UPSTREAM-FIXED.*libbox\\.aar\\.patch").containsMatchIn(workflow),
        )
    }

    @Test fun lintAndRealMigrationTestsBlockCiAndRelease() {
        assertFalse("CI must not discard the lint exit code", Regex("lintStubDebug\\s*\\|\\|\\s*true").containsMatchIn(workflow))
        assertTrue("Release must run lint", ":app:lintStubDebug" in release)
        assertTrue("Release must run migration tests against the release variant", ":app:testStubReleaseUnitTest" in release)
        assertTrue("CI must run migration tests against the release variant", ":app:testStubReleaseUnitTest" in workflow)
    }
}
