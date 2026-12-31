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

    @Test fun liteDesktopIsBuiltAndVerifiedAlongsideProWithoutLeakingProOnlyCode() {
        val desktopGradle = File("../desktop/build.gradle.kts").readText()
        assertTrue("Desktop must expose the edition switch", "-PhydraEdition" in packageDesktop || "hydraEdition" in desktopGradle)
        assertTrue("Lite must have its own MSI UpgradeCode", "2c9e5b71-8a34-4d6f-b0c3-9e5a7d1f4c82" in desktopGradle)
        assertTrue("Pro must keep its MSI UpgradeCode", "6f1d0c0e-5c7b-4b8e-9a44-2d6f0b9e1a37" in desktopGradle)
        assertTrue("Lite must not depend on :proservers", "if (!isLiteEdition) implementation(project(\":proservers\"))" in desktopGradle)
        assertTrue("Lite must not include JavaFX WebView", "if (!isLiteEdition) listOf(\"base\"" in desktopGradle)
        assertTrue("Release workflow must build both desktop editions", "desktop-lite:" in releaseWorkflow && "edition: lite" in releaseWorkflow)
        assertTrue("Desktop CI must accept an edition input", "edition:" in desktopWorkflow && "hydraEdition=" in desktopWorkflow)
        assertTrue("Package script must accept pro and lite", "HYDRA_EDITION=pro|lite" in packageDesktop && "HydraLite" in packageDesktop)
        assertTrue("Asset checker must accept the edition", "[pro|lite]" in File("../scripts/check-release-assets.sh").readText())
        assertTrue("Release notes must include desktop Lite downloads", "HydraLite-desktop-\$VERSION-windows-x64.msi" in release)
        assertTrue("Release guard must check desktop Lite assets", "HydraLite" in releaseGuard)
        val liteSources = File("../desktop/src/liteEdition/kotlin")
        assertTrue("Lite edition sources must exist", liteSources.isDirectory)
        val myServers = File(liteSources, "ru/gidravpn/hydra/desktop/ui/MyServersScreen.kt")
        assertTrue("Lite must stub MyServersScreen", myServers.isFile)
        assertTrue("Lite stub must not render the Pro UI", "Unit" in myServers.readText())
        assertFalse("Lite must not contain panel installation or JSch", liteSources.walkTopDown().filter { it.isFile }.any {
            it.readText().contains("com.jcraft.jsch") || it.readText().contains("/opt/remnawave") || it.readText().contains("PanelWebWindow")
        })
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

    @Test fun flavorStringResourcesDeclareTranslatability() {
        // app_name и заглушка ms_open живут в flavor-ресурсах только в values/. Lint (MissingTranslation — ошибка,
        // release.sh запускает lintProStubDebug) требует перевод во все resourceConfigurations либо
        // translatable="false". Имена собственные и невидимые заглушки переводить нечего — поэтому false.
        val locales = Regex("resourceConfigurations \\+= listOf\\(([^)]+)\\)").find(gradle)?.groupValues?.get(1).orEmpty()
        val required = Regex("\"([^\"]+)\"").findAll(locales).map { it.groupValues[1] }.filter { it != "en" }.toList()
        assertTrue("resourceConfigurations must be declared", required.isNotEmpty())
        for (flavor in listOf("pro", "lite")) {
            val base = File("src/$flavor/res/values")
            val files = base.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty()
            for (file in files) {
                val text = file.readText()
                for (match in Regex("<string name=\"([^\"]+)\"([^>]*)>").findAll(text)) {
                    val (name, attrs) = match.destructured
                    if ("translatable=\"false\"" in attrs) continue
                    for (locale in required) {
                        val translated = File("src/$flavor/res/values-$locale/${file.name}")
                        assertTrue(
                            "$flavor/${file.name}: '$name' must be translated into $locale or marked translatable=\"false\"",
                            translated.exists() && "name=\"$name\"" in translated.readText(),
                        )
                    }
                }
            }
        }
    }

    @Test fun proserversModuleDoesNotLeakItsDependenciesToConsumers() {
        val build = File("../proservers/build.gradle.kts").readText()
        // api("org.json") через proImplementation попадал в runtime-classpath unit-тестов flavor pro; у настоящего
        // org.json.JSONObject есть член toMap(): Map, который перебивал extension в RoutingProfilesRepository
        // (RoutingProfilesCodecTest). На Android системный org.json такого члена не имеет — релиз не ломался бы,
        // падали бы только тесты Pro. Расширение переименовано, но и зависимостям модуля лучше оставаться implementation.
        assertTrue(
            ":proservers must only declare implementation dependencies",
            build.lineSequence().filter { it.isNotBlank() && !it.trimStart().startsWith("//") }.none { Regex("\\bapi\\s*\\(").containsMatchIn(it) },
        )
    }

    @Test fun nativeVariantHooksMatchRealAgpTaskNames() {
        // AGP называет задачи с изданием: preProNativeDebugBuild / preLiteNativeReleaseBuild. Шаблон ^preNative.*Build$
        // не совпадал ни с одной из них — checkNativeCores и extractLibXrayNativeLibs/libXrayToDex не выполнялись,
        // и full-APK остался бы без .so и dex для Xray.
        val hooks = Regex("tasks\\.matching \\{ it\\.name\\.matches\\(Regex\\(\"([^\"]+)\"\\)\\) \\}").findAll(gradle).map { it.groupValues[1] }.toList()
        assertTrue("Both native hooks must exist", hooks.size >= 2)
        // В файле шаблон записан как Kotlin-строку: "\\w" и "\$" — при чтении получаем \\w и \$; возвращаем к \w и $.
        for (raw in hooks) {
            val pattern = raw.replace("\\\\", "\\").replace("\\$", "$")
            val regex = Regex(pattern)
            for (task in listOf("preProNativeDebugBuild", "preLiteNativeReleaseBuild", "preProNativeReleaseUnitTestBuild")) {
                assertTrue("$task must match $pattern", regex.matches(task))
            }
            for (task in listOf("preProStubDebugBuild", "preLiteStubReleaseBuild")) {
                assertTrue("stub task $task must not match $pattern", !regex.matches(task))
            }
        }
    }
}
