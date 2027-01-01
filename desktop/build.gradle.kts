import org.jetbrains.kotlin.gradle.dsl.JvmTarget as KJvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.URI
import java.security.MessageDigest
import javax.imageio.ImageIO

// Hydra Desktop (Windows / Linux / macOS): Compose Desktop UI + ядра sing-box и
// Xray-core отдельными процессами. Данные/парсеры/конфиг sing-box — из :shared.
//
// Код лежит в src/main/kotlin и src/test/kotlin. Каталоги src/commonMain,
// src/desktopMain, src/desktopTest — заготовка 1936f1d (консольный «Core Test»,
// ручные маршруты netsh/nftables/pfctl) — этим плагином НЕ компилируются.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

// ---- Версия: один источник — versionName в app/build.gradle.kts ---------------
val appVersion: String = Regex("versionName\\s*=\\s*\"([^\"]+)\"")
    .find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]

// jpackage принимает только MAJOR.MINOR.PATCH (0.6.22.2 → 0.6.22).
val pkgVersion: String = appVersion.substringBefore('-').split('.').take(3)
    .map { part -> part.filter(Char::isDigit).ifEmpty { "0" } }
    .let { it + List(3 - it.size) { "0" } }
    .joinToString(".")

// Windows (MSI/EXE): ProductVersion из трёх чисел, а Windows Installer при той же версии и том же UpgradeCode отвечает
// ошибкой 1638 («Уже установлена другая версия этого продукта») — поэтому 0.8.2-b → 0.8.2-rc1 не ставился поверх.
// Пре-релиз кодируем в третье число: PATCH*100 + ступень (a = 10+n-1, b = 30+n-1, rcN = 60+N, выпуск = 99):
// 0.8.2-b = 0.8.230 < 0.8.2-rc1 = 0.8.261 < 0.8.2 = 0.8.299 < 0.8.3-a = 0.8.310. Ранее выпущенные 0.8.x (PATCH < 100) меньше.
val winPkgVersion: String = run {
    val (major, minor, patch) = pkgVersion.split('.').map(String::toInt)
    val suffix = appVersion.substringAfter('-', "")
    val n = suffix.dropWhile(Char::isLetter).toIntOrNull() ?: 1
    val stage = when {
        suffix.isEmpty() -> 99
        suffix.startsWith("rc") -> 60 + n
        suffix.startsWith("b") -> 30 + n - 1
        suffix.startsWith("a") -> 10 + n - 1
        else -> error("Неизвестный суффикс версии: $appVersion")
    }
    require(patch * 100 + stage <= 65535) { "PATCH слишком велик для MSI: $appVersion" }
    "$major.$minor.${patch * 100 + stage}"
}

// macOS (DMG/CFBundleVersion) требует MAJOR > 0: 0.X.Y → 1.X.Y. Порядок версий
// сохраняется; настоящая версия видна в самом приложении (hydra.version).
val macPkgVersion: String = pkgVersion.split('.').let { (a, b, c) -> "${a.toInt() + 1}.$b.$c" }

// Linux (DEB/RPM): та же беда, что у Windows, — одинаковый NEVR на всех пре-релизах, из-за чего apt/rpm считали
// обновление «не новее» и удаляли приложение (Simply Linux, 0.8.2). Фактические пакеты собирает scripts/package-desktop.sh
// (jpackage из готового образа — чтобы не терялся бит исполнения ядра); там версию кодирует pkg_version() по этой же схеме.
val linuxPkgVersion: String = winPkgVersion

// ---- Ядро sing-box -------------------------------------------------------------
// 0.8.6: вместо исходного sing-box — форк hiddify/hiddify-sing-box (ветка v5), закреплённый коммитом.
// Тот же путь модуля github.com/sagernet/sing-box, база 1.15.0-alpha.16 + протоколы и транспорты Hiddify.
// singBoxVersion — строка, вшитая в ядро (проверяется release.sh в libbox.aar); та же для Android (libbox)
// и iOS (Libbox.xcframework). Архивов у форка нет: scripts/build-core.sh собирает их из исходников и
// scripts/mirror-deps.sh --publish кладёт в релиз `deps`; SHA-256 ниже — этих архивов.
val singBoxVersion = "hiddify-9b9a3c2"
val hiddifyCommit = "9b9a3c25a7160d719ab5a3dae193d5bee946f56c"

data class CoreArchive(val target: String, val archive: String, val sha256: String) {
    val isZip get() = archive.endsWith(".zip")
    val exe get() = if (target.startsWith("windows")) "sing-box.exe" else "sing-box"
}

val coreArchives = listOf(
    CoreArchive("windows-x64", "windows-amd64.zip", "30ee03ab7c1b98623cd6fb80d2b7f3d04abb04bf373b60458b8ff2369a958b17"),
    CoreArchive("windows-arm64", "windows-arm64.zip", "94327326c8952222b652f5fcde4663a98f4af6b2d4b7d54314726f40a9b64102"),
    CoreArchive("linux-x64", "linux-amd64.tar.gz", "e3111d11803664e3bd07935e4c81b1c9cea94956b219fc31177a47eb95841655"),
    CoreArchive("linux-arm64", "linux-arm64.tar.gz", "bb8afa2fcaf3d1c46294d916eea13f2f34f7e52d53cb1bce8b8f23608ecb23ff"),
    CoreArchive("macos-x64", "darwin-amd64.tar.gz", "d0dfdac849ac8852b428b16d815b726dbf80c5191b5ef028bbec0c80d21591cc"),
    CoreArchive("macos-arm64", "darwin-arm64.tar.gz", "9173e79724e8f41d5c8a6eb3ce142e1bc686234ef919179047db417efe6e1e4c"),
)

/** Классический sing-box для Windows 7 (Classic, 32/64 бита): форк требует Go 1.27, а тот на Windows 7 не работает. */
val singBoxClassicVersion = "1.14.7"

/** Цель текущей машины в терминах каталогов ресурсов Compose (<os>-<arch>). */
fun hostTarget(): String {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val o = when {
        "win" in os -> "windows"
        "mac" in os || "darwin" in os -> "macos"
        else -> "linux"
    }
    val a = if (arch == "aarch64" || arch == "arm64") "arm64" else "x64"
    return "$o-$a"
}

val coreCacheDir = layout.buildDirectory.dir("sing-box-cache")
val appResourcesDir = layout.buildDirectory.dir("hydra-app-resources")

/** Апстрим, затем зеркало; битый ответ одного источника не подменяет закреплённый архив. */
fun fetchPinned(urls: List<String>, file: File, sha256: String) {
    var lastError: Exception? = null
    val got = urls.any { url ->
        try {
            logger.lifecycle("Скачиваю $url")
            URI(url).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
            MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } == sha256
        } catch (e: Exception) {
            lastError = e
            logger.lifecycle("  не вышло: ${e.message}")
            false
        }
    }
    if (!got) throw GradleException("Не скачан ${file.name} ни с апстрима, ни с зеркала", lastError)
}

/**
 * Скачивает (с проверкой SHA-256) и распаковывает sing-box для текущей ОС/архитектуры
 * в <appResources>/<os>-<arch>/. Compose Desktop кладёт в пакет только каталог своей
 * платформы, поэтому каждый MSI/DMG/DEB получает ровно одно ядро.
 */
val downloadSingBox by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val core = coreArchives.first { it.target == target }
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("core", core.toString())
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val archiveName = "sing-box-$singBoxVersion-${core.archive}"
        val file = cache.resolve(archiveName)
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
            .joinToString("") { "%02x".format(it) }
        if (!file.exists() || sha(file) != core.sha256) {
            fetchPinned(listOf("$depsMirror/$archiveName"), file, core.sha256)
        }
        val actual = sha(file)
        check(actual == core.sha256) { "SHA-256 $archiveName не совпал: $actual (ожидался ${core.sha256})" }
        val dest = outDir.get().asFile
        project.copy {
            from(if (core.isZip) zipTree(file) else tarTree(resources.gzip(file)))
            include("**/${core.exe}", "**/LICENSE")
            eachFile { path = if (name == "LICENSE") "LICENSE-sing-box" else name }
            includeEmptyDirs = false
            into(dest)
        }
        dest.resolve(core.exe).setExecutable(true, false)
    }
}

// ---- Ядро Xray-core (второй движок, как на Android) ------------------------------
// 26.12.31 (0.8.7-b), коммит b1ed35bdafa1 — тот же, что в libXray v26.12.31 на Android
// (scripts/fetch-libxray.sh), так что на всех платформах один и тот же Xray. Панели выдают настройки под свежий Xray.
// SHA-256 — дайджесты ассетов релиза https://github.com/XTLS/Xray-core/releases/tag/v26.12.31 .
val xrayVersion = "26.12.31"

/** Зеркало сторонних сборок: релиз `deps` в нашем репозитории (scripts/mirror-deps.sh); имена — `Xray-<версия>-<архив>.zip`. */
val depsMirror = (System.getenv("HYDRA_DEPS_MIRROR") ?: "https://github.com/Chistovik92/HydraVPN/releases/download/deps").trimEnd('/')

val xrayArchives = mapOf(
    "windows-x64" to ("windows-64" to "541f954e95784443e84a0fe5fd09d636d139e155273b095cd810adc008bcd4b3"),
    "windows-arm64" to ("windows-arm64-v8a" to "79d7a4c270e22d763a8107d1e69b8d1ead834158650285d83c852f936ae5897d"),
    "linux-x64" to ("linux-64" to "0bbcb82064445b3bac014f36769a5edb0450572648663980b37348c4ecd2b6dd"),
    "linux-arm64" to ("linux-arm64-v8a" to "4ec39fc76592cc756f213157852600e2b973721367f84cae63015ddffa8b3b03"),
    "macos-x64" to ("macos-64" to "b0867179d26375fbb77849e4e55bcd82a153646eb240d462b78cf5d78ba5ad1d"),
    "macos-arm64" to ("macos-arm64-v8a" to "02636a54a2ebc5c2783eff93607c038940eb60105a53ecf94e7fc3501d63a069"),
)

/** Xray-core своей платформы в тот же каталог ресурсов, что и sing-box. */
val downloadXray by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val (suffix, sha256) = xrayArchives.getValue(target)
    val exe = if (target.startsWith("windows")) "xray.exe" else "xray"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("xray", "$xrayVersion-$suffix-$sha256")
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve("Xray-$xrayVersion-$suffix.zip")
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
            .joinToString("") { "%02x".format(it) }
        if (!file.exists() || sha(file) != sha256) {
            // апстрим удаляет релизы (v26.10.10 и v26.10.17 пропали, 0.8.2-rc2): после апстрима — наше зеркало с тем же SHA-256
            val urls = listOf("https://github.com/XTLS/Xray-core/releases/download/v$xrayVersion/Xray-$suffix.zip",
                "$depsMirror/Xray-$xrayVersion-$suffix.zip")
            var lastError: Exception? = null
            val got = urls.any { url ->
                try {
                    logger.lifecycle("Скачиваю $url")
                    URI(url).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
                    sha(file) == sha256
                } catch (e: Exception) { lastError = e; logger.lifecycle("  не вышло: ${e.message}"); false }
            }
            if (!got) throw GradleException("Xray $xrayVersion ($suffix) не скачан ни с апстрима, ни с зеркала $depsMirror", lastError)
        }
        val actual = sha(file)
        check(actual == sha256) { "SHA-256 ${file.name} не совпал: $actual (ожидался $sha256)" }
        val dest = outDir.get().asFile
        project.copy {
            from(zipTree(file))
            include(exe, "LICENSE")
            eachFile { path = if (name == "LICENSE") "LICENSE-xray" else name }
            includeEmptyDirs = false
            into(dest)
        }
        dest.resolve(exe).setExecutable(true, false)
    }
}

/** geoip/geosite .srs — те же базы, что в Android (app/src/main/assets). */
val syncGeoAssets by tasks.registering(Sync::class) {
    group = "hydra"
    from(rootProject.file("app/src/main/assets")) { include("geoip/*.srs", "geosite/*.srs") }
    into(appResourcesDir.map { it.dir("common/geo") })
}


// ---- olcRTC и OpenFlux (0.7.4, BETA): клиенты-подпроцессы -------------------------
// OpenFlux — готовые бинари из релиза апстрима (GPL-3.0), SHA-256 закреплены (релиз v0.17.1, 0.8.2-rc3; коммит f492a1a).
// Android и iOS собираются из того же коммита; нода использует его deploy/node-install.sh.
val openFluxVersion = "0.17.1"
val openFluxBinaries = mapOf(
    "windows-x64" to ("openflux-windows-amd64.exe" to "8dcf3ac44efa32779a4f33dbed69ce2ff9d3f08b2118f3ab607bde4a2abe5a56"),
    "windows-arm64" to ("openflux-windows-arm64.exe" to "9ed874c8738329b3474c1316671c1f5bf60020f1a5b467d1ecf18e7d49649c15"),
    "linux-x64" to ("openflux-linux-amd64" to "c0d00461e8cc59e48429b239fd8044b1c1aaa3769968a7c9160c488f4bd63f3b"),
    "linux-arm64" to ("openflux-linux-arm64" to "053456982e0668d60f7533c91ec4703870553b5022403abfd072dbf1fe57483d"),
    "macos-x64" to ("openflux-darwin-amd64" to "2830230fd0ccdf638f7bd62a67a20aa4a0bebacf1b20ef6fbe9f840565690801"),
    "macos-arm64" to ("openflux-darwin-arm64" to "83af230cf4ecc966bfd1a6668199a19b3c54814962a70dd1c7a0b2a0497bff76"),
)

val downloadOpenFlux by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val (asset, sha256) = openFluxBinaries.getValue(target)
    val exe = if (target.startsWith("windows")) "openflux.exe" else "openflux"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("openflux", "$openFluxVersion-$asset-$sha256")
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve("OpenFlux-$openFluxVersion-$asset")
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (!file.exists() || sha(file) != sha256) {
            fetchPinned(listOf("https://github.com/p1neappleXpress/OpenFlux/releases/download/v$openFluxVersion/$asset", "$depsMirror/OpenFlux-$openFluxVersion-$asset"), file, sha256)
        }
        val actual = sha(file)
        check(actual == sha256) { "SHA-256 ${file.name} не совпал: $actual (ожидался $sha256)" }
        val dest = outDir.get().asFile.apply { mkdirs() }
        file.copyTo(dest.resolve(exe), overwrite = true)
        dest.resolve(exe).setExecutable(true, false)
    }
}

// ---- TrustTunnelClient v1.3.0: обязательный SOCKS5-sidecar ------------------------------------------------
// В архиве `trusttunnel_client`; в пакете — `trusttunnel`. certificate в TOML — inline PEM, см. pinned config.cpp.
val trustTunnelVersion = "1.3.0"
val trustTunnelBinaries = mapOf(
    "windows-x64" to ("trusttunnel_client-v1.3.0-windows-x86_64.zip" to "3c149e575fc3614cc184030b6a5188dc57f3d9c5cb91a264de6206d4416e5338"),
    "windows-arm64" to ("trusttunnel_client-v1.3.0-windows-aarch64.zip" to "4e1b0e02c806980e87f21f8d6e2f73da2376eb0cf748369a4e162ced38513571"),
    "linux-x64" to ("trusttunnel_client-v1.3.0-linux-x86_64.tar.gz" to "99e764bb2c080f7a60c441b51ad75fa7ec00e6c8a80afe36030af37201ba32f7"),
    "linux-arm64" to ("trusttunnel_client-v1.3.0-linux-aarch64.tar.gz" to "837ec64520d546cdf8e7a327614589f64dc6c4f30e408e3788de7bfaef05b52b"),
    "macos-x64" to ("trusttunnel_client-v1.3.0-macos-universal.tar.gz" to "2896dd6e0ddeed6b379c5a7be72b26ba1bbc7ad830182ebc2d1f880965925186"),
    "macos-arm64" to ("trusttunnel_client-v1.3.0-macos-universal.tar.gz" to "2896dd6e0ddeed6b379c5a7be72b26ba1bbc7ad830182ebc2d1f880965925186"),
)

val downloadTrustTunnel by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val (asset, sha256) = trustTunnelBinaries.getValue(target)
    val windows = target.startsWith("windows")
    val clientExe = if (windows) "trusttunnel_client.exe" else "trusttunnel_client"
    val exe = if (windows) "trusttunnel.exe" else "trusttunnel"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("trusttunnel", "$trustTunnelVersion-$asset-$sha256")
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve("TrustTunnel-$trustTunnelVersion-$asset")
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (!file.exists() || sha(file) != sha256) {
            fetchPinned(listOf(
                "https://github.com/TrustTunnel/TrustTunnelClient/releases/download/v$trustTunnelVersion/$asset",
                "$depsMirror/TrustTunnel-$trustTunnelVersion-$asset",
            ), file, sha256)
        }
        val actual = sha(file)
        check(actual == sha256) { "SHA-256 ${file.name} не совпал: $actual (ожидался $sha256)" }
        val dest = outDir.get().asFile.apply { mkdirs() }
        copy {
            from(if (windows) zipTree(file) else tarTree(resources.gzip(file)))
            include("**/$clientExe", "**/LICENSE", "**/LICENSE.txt")
            eachFile { path = if (name == "LICENSE" || name == "LICENSE.txt") "LICENSE-trusttunnel" else exe }
            includeEmptyDirs = false
            into(dest)
        }
        check(dest.resolve(exe).isFile) { "В $asset нет $clientExe — пакет без обязательного TrustTunnel не собирается" }
        check(dest.resolve("LICENSE-trusttunnel").isFile) { "В $asset нет LICENSE — пакет TrustTunnel не собирается" }
        dest.resolve(exe).setExecutable(true, false)
    }
}

// ---- ByeDPI (0.7.13): обход DPI без сервера -----------------------------------------------------------------------
// `ciadpi` (github.com/hufrea/byedpi, MIT) — локальный SOCKS5, режущий и подделывающий первые пакеты соединения.
// Готовые бинари релиза v0.17.3 (SHA-256 закреплены); для macOS релиз бинарей не выпускает — собираем из исходников
// метки (SHA-256 архива тоже закреплён) системным `cc` (на macOS он есть вместе с Xcode Command Line Tools).
val byeDpiVersion = "0.17.3"
val byeDpiSourceSha = "0a9cb8585554c68c3e2be88c33c9bf6f99f8e8c7f54b362285adab99e262566c"
val byeDpiBinaries = mapOf(
    "windows-x64" to ("byedpi-17.3-x86_64-w64.zip" to "70d2c94147193cb915f9c6eb5144b8d404dacbcfa90bda2383b6b211afafa456"),
    "windows-arm64" to ("byedpi-17.3-x86_64-w64.zip" to "70d2c94147193cb915f9c6eb5144b8d404dacbcfa90bda2383b6b211afafa456"),  // эмуляция x64 в Windows 11 ARM
    "linux-x64" to ("byedpi-17.3-x86_64.tar.gz" to "98f73c32eacb571ebd88d790f6376ed9e70f02d44c1fe862472ecea75cd7117d"),
    "linux-arm64" to ("byedpi-17.3-aarch64.tar.gz" to "d5806504e159e8119ede5af1164a609251b0520cd4483a7db611b6d238b9404b"),
)

val downloadByeDpi by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val exe = if (target.startsWith("windows")) "ciadpi.exe" else "ciadpi"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("byedpi", "$byeDpiVersion-$target")
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        fun fetchPinned(url: String, name: String, sha256: String): File {
            val file = cache.resolve(name)
            if (!file.exists() || sha(file) != sha256) {
                logger.lifecycle("Скачиваю $url")
                URI(url).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
            }
            check(sha(file) == sha256) { "SHA-256 $name не совпал: ${sha(file)} (ожидался $sha256)" }
            return file
        }
        val dest = outDir.get().asFile.apply { mkdirs() }
        val prebuilt = byeDpiBinaries[target]
        if (prebuilt != null) {
            val (asset, sha256) = prebuilt
            val file = fetchPinned("https://github.com/hufrea/byedpi/releases/download/v$byeDpiVersion/$asset", "ByeDPI-$byeDpiVersion-$asset", sha256)
            val tree = if (asset.endsWith(".zip")) zipTree(file) else tarTree(resources.gzip(file))
            copy { from(tree); include("**/ciadpi*"); exclude("**/*.bat"); eachFile { path = exe }; includeEmptyDirs = false; into(dest) }
        } else {
            val src = fetchPinned("https://github.com/hufrea/byedpi/archive/refs/tags/v$byeDpiVersion.tar.gz", "ByeDPI-$byeDpiVersion-src.tar.gz", byeDpiSourceSha)
            val work = layout.buildDirectory.dir("byedpi-src").get().asFile.apply { deleteRecursively(); mkdirs() }
            copy { from(tarTree(resources.gzip(src))) { eachFile { path = path.substringAfter('/') } }; includeEmptyDirs = false; into(work) }
            val cmd = listOf("cc", "-D_DEFAULT_SOURCE", "-I.", "-std=c99", "-O2", "-o", dest.resolve(exe).absolutePath,
                "packets.c", "main.c", "conev.c", "proxy.c", "desync.c", "mpool.c", "extend.c")
            val pr = runCatching { ProcessBuilder(cmd).directory(work).redirectErrorStream(true).start() }.getOrNull()
            val out = pr?.inputStream?.bufferedReader()?.readText().orEmpty()
            if (pr == null || pr.waitFor() != 0) {
                logger.warn("downloadByeDpi: не удалось собрать ciadpi (нужен cc) — обход DPI в пакет не войдёт. $out")
                return@doLast
            }
        }
        dest.resolve(exe).setExecutable(true, false)
    }
}

// olcRTC — апстрим заархивирован и релизов не выпускает: клиент (`cmd/olcrtc`, чистый Go, WTFPL) собирается из закреплённого
// коммита. Нужен `go` (и git); без них клиент в пакет не попадает, а в приложении пункт olcRTC неактивен.
val olcRtcCommit = "f3ad8fb7c0d0fa981423f83269526fa94077c23d"
val buildOlcRtc by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val exe = if (target.startsWith("windows")) "olcrtc.exe" else "olcrtc"
    val outDir = appResourcesDir.map { it.dir(target) }
    val workDir = layout.buildDirectory.dir("olcrtc-src")
    outputs.dir(outDir)
    inputs.property("olcrtc", olcRtcCommit)
    doLast {
        fun run(dir: File, vararg cmd: String, env: Map<String, String> = emptyMap()) {
            val pb = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true)
            pb.environment().putAll(env)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "${cmd.joinToString(" ")}: $out" }
        }
        val haveTools = runCatching { run(workDir.get().asFile.apply { mkdirs() }, "go", "version"); run(workDir.get().asFile, "git", "--version") }.isSuccess
        if (!haveTools) {
            logger.warn("buildOlcRtc: нет go или git — клиент olcRTC в пакет не войдёт")
            return@doLast
        }
        val src = workDir.get().asFile
        if (!src.resolve(".git").isDirectory) {
            run(src, "git", "init", "-q")
            run(src, "git", "remote", "add", "origin", "https://github.com/openlibrecommunity/olcrtc.git")
        }
        run(src, "git", "fetch", "-q", "--depth", "1", "origin", olcRtcCommit)
        run(src, "git", "checkout", "-q", "--force", "FETCH_HEAD")
        val dest = outDir.get().asFile.apply { mkdirs() }
        // Сборка под ЭТУ платформу, без cgo — один и тот же результат на любой машине.
        run(src, "go", "build", "-trimpath", "-ldflags=-s -w", "-o", dest.resolve(exe).absolutePath, "./cmd/olcrtc", env = mapOf("CGO_ENABLED" to "0"))
        dest.resolve(exe).setExecutable(true, false)
    }
}

// ---- SpoofDPI (0.8.6): второй движок обхода DPI -----------------------------------------------------------------------
// `spoofdpi` (github.com/xvzc/spoofdpi, Apache-2.0) — локальный SOCKS5 с другим набором приёмов, чем у ByeDPI (разрез ClientHello
// по SNI / первому байту / кусками, перестановка кусков, сброс QUIC). Готовых бинарей апстрим не выпускает, поэтому собирается
// из исходников метки v1.8.2 (коммит закреплён) без cgo: нужен только `go` и git, без компилятора C — тот же результат на любой машине.
// Без cgo исходники не собираются: работа с сокетами написана через unix-константы, а захват пакетов (нужен только фейкам)
// под macOS и Windows ARM64 требует libpcap. scripts/spoofdpi-hydra.patch разносит первые по файлам ОС, а второй там заменяет
// ошибкой при открытии — Hydra запускает движок без прав и фейки не использует (DpiArgs.SPOOF_ALLOWED). Тот же патч добавляет
// вход для запуска сервера внутри процесса (github.com/xvzc/spoofdpi/inprocess) — так движок работает в расширении VPN на iOS
// (ios/Bridge/build.sh); в исполняемый файл ПК эта часть не входит.
// Без `go` движок в пакет не входит, в приложении остаётся ByeDPI.
val spoofDpiCommit = "67caeaaeca61b6ccacd24cccb3d648b85513033e"   // v1.8.2 — тот же, что в scripts/build-spoofdpi.sh и ios/Bridge/build.sh
val spoofDpiPatch = rootProject.file("scripts/spoofdpi-hydra.patch")

val downloadSpoofDpi by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val exe = if (target.startsWith("windows")) "spoofdpi.exe" else "spoofdpi"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("spoofdpi", spoofDpiCommit)
    inputs.files(spoofDpiPatch)
    doLast {
        val goos = target.substringBefore('-').let { if (it == "macos") "darwin" else it }
        val goarch = target.substringAfter('-').let { if (it == "x64") "amd64" else it }
        val dest = outDir.get().asFile.apply { mkdirs() }.resolve(exe)
        buildSpoofDpi(goos, goarch, "", dest)
        dest.setExecutable(true, false)
    }
}

// ---- WDTT (0.8.6): WireGuard поверх TURN-релеев ВКонтакте, клиент-подпроцесс (BETA) ---------------------------
// Клиент upstream (github.com/SpaceNeuroX/proxy-turn-vk-android, GPL-3.0) из исходников метки v1.5.1 (коммит закреплён) с патчем
// scripts/wdtt-hydra.patch: в сборке Hydra оставлен только режим VK Teams — клиент сам регистрирует гостя и создаёт звонок,
// режимы «Ссылки VK»/«Аккаунт VK», решатель капчи и ротация браузерных профилей удалены. Запускается с `-mode socks`
// (локальный SOCKS5, sing-box — мост к tun/прокси). GPL-3.0: распространяется как отдельный исполняемый файл, в код Hydra
// не линкуется (THIRD_PARTY_NOTICES.md).
// Чистый Go без cgo (в отличие от Android, где нужен NDK — scripts/build-wdtt.sh); пакет — `./cmd/wdtt` внутри `go_client` (свой go.mod).
// Без `go` клиент в пакет не входит, в приложении WDTT недоступен.
val wdttCommit = "81179e5476d5a761872479383e82a7404f64beb0"   // v1.5.1 — тот же, что в scripts/build-wdtt.sh
val wdttPatch = rootProject.file("scripts/wdtt-hydra.patch")

val downloadWdtt by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val exe = if (target.startsWith("windows")) "wdtt.exe" else "wdtt"
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("wdtt", wdttCommit)
    inputs.files(wdttPatch)
    inputs.files(wdttLicenseFile)
    doLast {
        val goos = target.substringBefore('-').let { if (it == "macos") "darwin" else it }
        val goarch = target.substringAfter('-').let { if (it == "x64") "amd64" else if (it == "armv7") "arm" else it }
        val dir = outDir.get().asFile.apply { mkdirs() }
        val dest = dir.resolve(exe)
        buildWdtt(goos, goarch, if (goarch == "arm") "5" else "", dest)
        dest.setExecutable(true, false)
        copyWdttLicense(dir, exe)
    }
}

// ---- zapret2 (0.8.6): перехват на уровне пакетов через WinDivert, только Windows ---------------------------------
// Готовые бинари релиза v1.0.9 (github.com/bol-van/zapret2, MIT; SHA-256 архива закреплён): winws2.exe, cygwin1.dll,
// WinDivert.dll + .sys и lua/. В архиве WinDivert 2.2.2 — на Windows 7/8.1 он не работает, поэтому приложение
// предлагает zapret2 только на Windows 10+ (Platform.bundledWinWs2); в пакете он лежит и для более старых систем.
// ARM64 в релизе нет; своих запросов архив не делает — Hydra сама собирает порты перехвата из стратегии.
val zapret2Version = "1.0.9"
val zapret2Asset = "zapret2-v1.0.9.zip"
val zapret2Sha = "e0c9bcc6044e285717bab15a2d32f9cb2ea1c266f51bcea03277d6509e47789f"
val zapret2Binaries = mapOf("windows-x64" to "windows-x86_64", "windows-x86" to "windows-x86")
// Тексты лицензий сторонних компонентов пакета ПК: в zapret2/ — рядом с winws2.exe, WinDivert и cygwin1.dll;
// LICENSE-wdtt (GPL-3.0, клиент WDTT) — рядом с LICENSE-trusttunnel.
val licenseDir = rootProject.file("desktop/packaging/licenses")
val zapret2LicenseFiles = listOf("NOTICE-WinDivert-Cygwin.txt", "LGPL-3.0.txt", "GPL-3.0.txt", "GPL-2.0.txt")
val wdttLicenseFile = File(licenseDir, "LICENSE-wdtt")

/** Раскладка zapret2/<arch> из архива релиза: бинари своей архитектуры, lua/, files/fake/ и лицензия. */
fun unpackZapret2(archive: File, target: String, dest: File) {
    val arch = zapret2Binaries.getValue(target)
    val root = "zapret2-v$zapret2Version/"
    dest.deleteRecursively(); dest.mkdirs()
    val tree = zipTree(archive)
    copy {
        from(tree)
        include("${root}binaries/$arch/*", "${root}lua/*", "${root}files/fake/*")
        eachFile { path = path.removePrefix(root).let { if (it.startsWith("binaries/")) it.substringAfterLast('/') else it } }
        exclude("**/mdig.exe", "**/ip2net.exe", "**/killall.exe")
        includeEmptyDirs = false
        into(dest)
    }
    copy { from(tree); include("${root}docs/LICENSE.txt"); eachFile { path = "LICENSE-zapret2.txt" }; into(dest) }
    // Вместе с архивом распространяются LGPL-библиотеки WinDivert (LGPL-3.0 или GPL-2.0 на выбор) и Cygwin (LGPL-3.0):
    // тексты лицензий и предложение исходников лежат рядом с бинарями (desktop/packaging/licenses).
    copy { from(licenseDir); include(zapret2LicenseFiles); into(dest) }
    check(zapret2LicenseFiles.all { File(dest, it).isFile }) { "не разложены лицензии zapret2 из $licenseDir" }
    File(dest, "winws2.exe").setExecutable(true, false)
    check(File(dest, "cygwin1.dll").isFile && File(dest, "lua/zapret-lib.lua").isFile && File(dest, "files/fake").isDirectory) {
        "в архиве $zapret2Asset нет ожидаемых файлов zapret2"
    }
}

val downloadZapret2 by tasks.registering {
    group = "hydra"
    // На macOS/Linux (CI других платформ) архив не нужен.
    onlyIf { hostTarget() in zapret2Binaries }
    val target = hostTarget()
    val outDir = appResourcesDir.map { it.dir("$target/zapret2") }
    outputs.dir(outDir)
    inputs.property("zapret2", "$zapret2Version-$zapret2Sha")
    inputs.files(licenseDir)
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve(zapret2Asset)
        if (!file.exists() || MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } != zapret2Sha) {
            fetchPinned(listOf("https://github.com/bol-van/zapret2/releases/download/v$zapret2Version/$zapret2Asset", "$depsMirror/$zapret2Asset"), file, zapret2Sha)
        }
        unpackZapret2(file, target, outDir.get().asFile)
    }
}

// ---- zapret (0.8.6-b2): второй пакетный движок, bol-van/zapret v72.13, `winws.exe` — только Windows ------------------
// Готовые бинари релиза v72.13 (github.com/bol-van/zapret, MIT; SHA-256 архива закреплён): winws.exe, cygwin1.dll,
// WinDivert.dll + .sys и files/fake/ (фейк-пакеты для --dpi-desync-fake-*). Тот же WinDivert 2.2.2, что у zapret2, —
// приложение предлагает zapret только на Windows 10+ (Platform.bundledWinWs). ARM64 в релизе нет; tpws, mdig, ip2net
// и killall Hydra не использует — в пакет не кладутся.
val zapretVersion = "72.13"
val zapretAsset = "zapret-v$zapretVersion.zip"
val zapretSha = "c493e33a0dc4eba23a8686efdaba55f59755ad6ade3564aebd9d13f4c65e2e0c"

/** Раскладка zapret/<arch> из архива релиза: бинари своей архитектуры, files/fake/ и лицензия. */
fun unpackZapret(archive: File, target: String, dest: File) {
    val arch = zapret2Binaries.getValue(target)
    val root = "zapret-v$zapretVersion/"
    dest.deleteRecursively(); dest.mkdirs()
    val tree = zipTree(archive)
    copy {
        from(tree)
        include("${root}binaries/$arch/winws.exe", "${root}binaries/$arch/cygwin1.dll", "${root}binaries/$arch/WinDivert.dll", "${root}binaries/$arch/WinDivert*.sys")
        eachFile { path = path.substringAfterLast('/') }
        includeEmptyDirs = false
        into(dest)
    }
    copy { from(tree); include("${root}files/fake/*"); eachFile { path = path.removePrefix(root) }; includeEmptyDirs = false; into(dest) }
    copy { from(tree); include("${root}docs/LICENSE.txt"); eachFile { path = "LICENSE-zapret.txt" }; into(dest) }
    // Те же LGPL-библиотеки WinDivert и Cygwin, что у zapret2: тексты лицензий и предложение исходников лежат рядом с бинарями.
    copy { from(licenseDir); include(zapret2LicenseFiles); into(dest) }
    check(zapret2LicenseFiles.all { File(dest, it).isFile }) { "не разложены лицензии zapret из $licenseDir" }
    File(dest, "winws.exe").setExecutable(true, false)
    check(File(dest, "cygwin1.dll").isFile && (File(dest, "WinDivert64.sys").isFile || File(dest, "WinDivert32.sys").isFile) && File(dest, "files/fake").isDirectory) {
        "в архиве $zapretAsset нет ожидаемых файлов zapret"
    }
}

val downloadZapret by tasks.registering {
    group = "hydra"
    // На macOS/Linux (CI других платформ) архив не нужен.
    onlyIf { hostTarget() in zapret2Binaries }
    val target = hostTarget()
    val outDir = appResourcesDir.map { it.dir("$target/zapret") }
    outputs.dir(outDir)
    inputs.property("zapret", "$zapretVersion-$zapretSha")
    inputs.files(licenseDir)
    doLast {
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve(zapretAsset)
        if (!file.exists() || MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } != zapretSha) {
            fetchPinned(listOf("https://github.com/bol-van/zapret/releases/download/v$zapretVersion/$zapretAsset", "$depsMirror/$zapretAsset"), file, zapretSha)
        }
        unpackZapret(file, target, outDir.get().asFile)
    }
}

// ---- Slipstream (0.8.6): скрытый канал поверх DNS, клиент-подпроцесс (BETA) ------------------------------------
// `slipstream-client` (github.com/EndPositive/slipstream, Apache-2.0 + LGPL-3.0 SPCDNS, тексты в packaging/licenses/LICENSE-slipstream) — готовый бинарь релиза v0.1.1 апстрима, SHA-256 закреплён.
// Апстрим публикует сборки только linux-x86_64 и linux-arm64 (ELF: нужны glibc и libcrypto.so.3), они и берутся готовыми.
// Windows x64 (0.8.7) собирает клиента из исходников того же релиза (buildSlipstream ниже, scripts/build-slipstream.sh).
// Поэтому в пакетах для macOS и Linux на другом процессоре файла нет — там Slipstream в приложении недоступен
// (Platform.bundledSlipstream).
// Текст лицензии — LICENSE-slipstream рядом с бинарем (desktop/packaging/licenses).
val slipstreamVersion = "v0.1.1"
val slipstreamAssets = mapOf(
    "linux-x64" to ("slipstream-client-v0.1.1-linux-x86_64" to "77e8b639e2429cf5f84e35898eb6f06bd43a81e0637eccdfbb28307b60cbcaa3"),
    "linux-arm64" to ("slipstream-client-v0.1.1-linux-arm64" to "bdd74b6d619b82c5da56143b4708ab9aaf9769b8cbd435ec3eaf20c3efd197f5"),
)
val slipstreamLicenseFile = File(licenseDir, "LICENSE-slipstream")

val downloadSlipstream by tasks.registering {
    group = "hydra"
    // На Windows (сборка из исходников — buildSlipstream), macOS и в Linux на другом процессоре готового бинаря нет.
    onlyIf { hostTarget() in slipstreamAssets }
    val target = hostTarget()
    val outDir = appResourcesDir.map { it.dir(target) }
    outputs.dir(outDir)
    inputs.property("slipstream", slipstreamAssets[target]?.second ?: "")
    inputs.files(slipstreamLicenseFile)
    doLast {
        val (asset, sha) = slipstreamAssets.getValue(target)
        val cache = coreCacheDir.get().asFile.apply { mkdirs() }
        val file = cache.resolve(asset)
        if (!file.exists() || sha256(file) != sha) {
            fetchPinned(listOf("https://github.com/EndPositive/slipstream/releases/download/$slipstreamVersion/$asset", "$depsMirror/$asset"), file, sha)
        }
        val dir = outDir.get().asFile.apply { mkdirs() }
        val dest = dir.resolve("slipstream-client")
        file.copyTo(dest, overwrite = true)
        dest.setExecutable(true, false)
        slipstreamLicenseFile.copyTo(File(dir, "LICENSE-slipstream"), overwrite = true)
    }
}

// Windows x64 (0.8.7): готового бинаря у апстрима нет — клиент собирается из исходников того же релиза v0.1.1
// (scripts/build-slipstream.sh: клон коммита + scripts/slipstream-*.patch + MSVC Build Tools). Без git/python/
// Build Tools клиент в пакет не входит, а Slipstream в приложении недоступен — как olcRTC без go.
val slipstreamSourceBuilt = setOf("windows-x64")
val buildSlipstream by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    // На Linux (готовые бинари), macOS и в Windows на другом процессоре клиента так не собирают.
    onlyIf { target in slipstreamSourceBuilt }
    val outDir = appResourcesDir.map { it.dir(target) }
    val workDir = layout.buildDirectory.dir("slipstream-src")
    outputs.dir(outDir)
    inputs.property("slipstream", "$slipstreamVersion-src")
    inputs.files(rootProject.file("scripts/build-slipstream.sh"), rootProject.file("scripts/slipstream-hydra.patch"), rootProject.file("scripts/slipstream-picoquic.patch"), slipstreamLicenseFile)
    doLast {
        val bash = System.getenv("HYDRA_BASH") ?: "C:\\Program Files\\Git\\bin\\bash.exe"
        if (!File(bash).isFile) {
            logger.warn("buildSlipstream: нет Git Bash ($bash) — клиент Slipstream в пакет не войдёт")
            return@doLast
        }
        val script = rootProject.file("scripts/build-slipstream.sh").absolutePath.replace('\\', '/')
        val out = outDir.get().asFile.apply { mkdirs() }
        val work = workDir.get().asFile.apply { mkdirs() }.absolutePath.replace('\\', '/')
        val pb = ProcessBuilder(bash, script, out.absolutePath, work).redirectErrorStream(true).directory(rootProject.projectDir)
        val p = pb.start()
        val log = p.inputStream.bufferedReader().readText()
        val rc = p.waitFor()
        // Код 3 — нет инструментов (python, Build Tools Visual Studio): клиент в пакет не входит, сборка продолжается.
        if (rc == 3) { logger.warn("buildSlipstream: ${log.lines().lastOrNull { it.isNotBlank() } ?: "нет инструментов"} — клиент Slipstream в пакет не войдёт"); return@doLast }
        check(rc == 0) { "build-slipstream.sh:\n$log" }
        logger.lifecycle(log.lines().lastOrNull { it.isNotBlank() } ?: "build-slipstream: готово")
        val exe = out.resolve("slipstream-client.exe")
        check(exe.isFile) { "build-slipstream.sh не создал $exe" }
        exe.setExecutable(true, false)
        slipstreamLicenseFile.copyTo(File(out, "LICENSE-slipstream"), overwrite = true)
    }
}

// ---- dnsproxy (0.8.7): «Полный фильтр (dnsproxy)» — DNS-прокси AdGuard с патчем Hydra (--filter-file) ----------
// github.com/AdguardTeam/dnsproxy, Apache-2.0 (текст — LICENSE-dnsproxy рядом с бинарем). Чистый Go, поэтому на
// всех платформах собирается из исходников закреплённого коммита (scripts/build-dnsproxy.sh, тот же патч, что в
// мобильной сборке scripts/build-dnsproxy-mobile.sh): готовые архивы релиза патча не содержат.
// В Desktop режим блокировки через dnsproxy пока не выбран ни одним движком (все идут через sing-box с rule_set),
// бинарь кладётся в пакет рядом с остальными клиентами. Без git/go файла нет — на работу приложения это не влияет.
val dnsproxyVersion = "v0.87.2"
val dnsproxyCommit = "98aad48380236dec184b7c2be6284e44b4d7eae0"   // тот же, что в scripts/build-dnsproxy*.sh и THIRD_PARTY_NOTICES.md
val dnsproxyPatch = rootProject.file("scripts/dnsproxy-hydra.patch")
val dnsproxyLicenseFile = File(licenseDir, "LICENSE-dnsproxy")

val buildDnsproxy by tasks.registering {
    group = "hydra"
    val target = hostTarget()
    val outDir = appResourcesDir.map { it.dir(target) }
    val workDir = layout.buildDirectory.dir("dnsproxy-src")
    outputs.dir(outDir)
    inputs.property("dnsproxy", "$dnsproxyVersion-$dnsproxyCommit")
    inputs.files(rootProject.file("scripts/build-dnsproxy.sh"), dnsproxyPatch, dnsproxyLicenseFile)
    doLast {
        val bash = System.getenv("HYDRA_BASH") ?: "C:\\Program Files\\Git\\bin\\bash.exe"
        if (!File(bash).isFile) {
            logger.warn("buildDnsproxy: нет Git Bash ($bash) — dnsproxy в пакет не войдёт")
            return@doLast
        }
        val script = rootProject.file("scripts/build-dnsproxy.sh").absolutePath.replace('\\', '/')
        val out = outDir.get().asFile.apply { mkdirs() }
        val work = workDir.get().asFile.apply { mkdirs() }.absolutePath.replace('\\', '/')
        // Кэши Go — внутри дерева проекта, как у остальных клиентов (nothing on C:\ outside the project).
        val goHome = File(rootProject.file(".gradle/hydra/go").absolutePath.replace('\\', '/'))
        listOf("cache", "mod", "path", "tmp").forEach { File(goHome, it).mkdirs() }
        val pb = ProcessBuilder(bash, script, out.absolutePath, work)
            .redirectErrorStream(true).directory(rootProject.projectDir)
        pb.environment().putAll(mapOf(
            "GOCACHE" to "${goHome.absolutePath}/cache", "GOMODCACHE" to "${goHome.absolutePath}/mod",
            "GOPATH" to "${goHome.absolutePath}/path", "GOTMPDIR" to "${goHome.absolutePath}/tmp",
            "GOFLAGS" to "-buildvcs=false",
        ))
        val p = pb.start()
        val log = p.inputStream.bufferedReader().readText()
        val rc = p.waitFor()
        // Код 3 — нет Go: файл в пакет не входит, сборка продолжается (как olcRTC без go).
        if (rc == 3) { logger.warn("buildDnsproxy: ${log.lines().lastOrNull { it.isNotBlank() } ?: "нет Go"} — dnsproxy в пакет не войдёт"); return@doLast }
        check(rc == 0) { "build-dnsproxy.sh:\n$log" }
        logger.lifecycle(log.lines().lastOrNull { it.isNotBlank() } ?: "build-dnsproxy: готово")
        val exe = out.resolve(if (System.getProperty("os.name").startsWith("Windows")) "dnsproxy.exe" else "dnsproxy")
        check(exe.isFile) { "build-dnsproxy.sh не создал $exe" }
        exe.setExecutable(true, false)
        dnsproxyLicenseFile.copyTo(File(out, "LICENSE-dnsproxy"), overwrite = true)
    }
}

val hydraAppResources by tasks.registering {
    group = "hydra"
    dependsOn(downloadSingBox, downloadXray, downloadOpenFlux, downloadTrustTunnel, downloadByeDpi, downloadSpoofDpi, downloadZapret2, downloadZapret, downloadWdtt, downloadSlipstream, buildSlipstream, buildOlcRtc, buildDnsproxy, syncGeoAssets)
}

// ---- Иконки: PNG/ICO/ICNS из одной 1024px-иконки iOS ---------------------------
val iconSource = rootProject.file("ios/Hydra/Assets.xcassets/AppIcon.appiconset/icon-1024.png")
val iconsDir = layout.buildDirectory.dir("icons")

val generateIcons by tasks.registering {
    group = "hydra"
    inputs.file(iconSource)
    outputs.dir(iconsDir)
    doLast {
        val src = ImageIO.read(iconSource)
        fun png(size: Int): ByteArray {
            val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            img.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                drawImage(src, 0, 0, size, size, null)
                dispose()
            }
            return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        }
        val dir = iconsDir.get().asFile.apply { mkdirs() }
        dir.resolve("hydra.png").writeBytes(png(512))

        // ICO с PNG внутри (Vista+): ICONDIR + ICONDIRENTRY на каждый размер.
        val icoSizes = listOf(16, 32, 48, 256)
        val icoImages = icoSizes.map { png(it) }
        val ico = ByteArrayOutputStream()
        fun le16(v: Int) { ico.write(v and 0xff); ico.write((v shr 8) and 0xff) }
        fun le32(v: Int) { le16(v and 0xffff); le16((v shr 16) and 0xffff) }
        le16(0); le16(1); le16(icoSizes.size)
        var offset = 6 + 16 * icoSizes.size
        icoSizes.forEachIndexed { i, s ->
            ico.write(if (s >= 256) 0 else s); ico.write(if (s >= 256) 0 else s)
            ico.write(0); ico.write(0); le16(1); le16(32)
            le32(icoImages[i].size); le32(offset)
            offset += icoImages[i].size
        }
        icoImages.forEach { ico.write(it) }
        dir.resolve("hydra.ico").writeBytes(ico.toByteArray())

        // ICNS с PNG-элементами: ic07=128, ic08=256, ic09=512, ic10=1024.
        val entries = listOf("ic07" to 128, "ic08" to 256, "ic09" to 512, "ic10" to 1024)
            .map { (type, size) -> type to png(size) }
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { out ->
            entries.forEach { (type, data) -> out.writeBytes(type); out.writeInt(data.size + 8); out.write(data) }
        }
        val icns = ByteArrayOutputStream()
        DataOutputStream(icns).use { out -> out.writeBytes("icns"); out.writeInt(body.size() + 8); out.write(body.toByteArray()) }
        dir.resolve("hydra.icns").writeBytes(icns.toByteArray())
    }
}

// ---- JavaFX (сайт панели внутри приложения, 0.8.2-a2) ------------------------------
val javafxVersion = "21.0.5"
// HYDRA_FX_PLATFORM — подменить платформу (проверка ветки linux-aarch64 на другой машине)
val javafxPlatform: String = System.getenv("HYDRA_FX_PLATFORM") ?: run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").lowercase().let { it == "aarch64" || it == "arm64" }
    when {
        os.contains("win") -> "win"
        os.contains("mac") -> if (arm) "mac-aarch64" else "mac"
        else -> if (arm) "linux-aarch64" else "linux"
    }
}

// ---- Издание Desktop: Pro (по умолчанию, полный клиент) и Lite (только клиент, без «Моих серверов» и панелей) ----
// Classic (src/lite) — отдельная Swing-оболочка, не путать с изданием Lite.
val hydraEdition: String = (findProperty("hydraEdition") as String? ?: "pro").lowercase()
require(hydraEdition in setOf("pro", "lite")) { "Неизвестное издание: $hydraEdition (ожидается pro или lite)" }
val isLiteEdition = hydraEdition == "lite"
val desktopAppName = if (isLiteEdition) "HydraLite" else "Hydra"
val desktopDisplayName = if (isLiteEdition) "Hydra Lite" else "Hydra"
val desktopBundleId = if (isLiteEdition) "ru.gidravpn.hydralite.desktop" else "ru.gidravpn.hydra.desktop"
val desktopUpgradeUuid = if (isLiteEdition) "2c9e5b71-8a34-4d6f-b0c3-9e5a7d1f4c82" else "6f1d0c0e-5c7b-4b8e-9a44-2d6f0b9e1a37"

// ---- Зависимости ---------------------------------------------------------------
dependencies {
    implementation(project(":shared"))
    // 0.8.7: «Мои серверы» вынесены в :proservers (общий код Android Pro и Desktop). В Lite не входит.
    if (!isLiteEdition) implementation(project(":proservers"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    // Compose 1.9.3 выдел иконки Material из material-desktop в отдельный артефакт.
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("net.java.dev.jna:jna-platform:5.14.0")
    // Сайт панели внутри Hydra (0.8.2-a2): WebView из JavaFX — встроенного браузера в Compose Desktop нет. В Lite не нужен.
    // Нативная часть — под платформу сборки (как compose.desktop.currentOs: каждый пакет собирается на своей ОС);
    // в Hydra Classic JavaFX не входит.
    // У JavaFX 21 нет сборки под linux-aarch64 (CI 0.8.2-a2: «Could not find javafx-web-21.0.5-linux-aarch64.jar»): там классы — только
    // для компиляции (они одинаковы на всех платформах), в пакет JavaFX не входит, и сайт панели открывается в браузере (PanelWebFx.available).
    if (!isLiteEdition) listOf("base", "graphics", "controls", "media", "web", "swing").forEach {
        if (javafxPlatform == "linux-aarch64") { compileOnly("org.openjfx:javafx-$it:$javafxVersion:linux"); testImplementation("org.openjfx:javafx-$it:$javafxVersion:linux") }
        else implementation("org.openjfx:javafx-$it:$javafxVersion:$javafxPlatform")
    }

    // Тесты панелей/«Моих серверов» проверяют :proservers — в Lite их исходники не компилируются.
    if (!isLiteEdition) {
        testImplementation(project(":proservers"))
        if (javafxPlatform == "linux-aarch64") {
            listOf("base", "graphics", "web", "swing").forEach {
                testImplementation("org.openjfx:javafx-$it:$javafxVersion:linux")
            }
        } else {
            testImplementation("org.openjfx:javafx-base:$javafxVersion:$javafxPlatform")
            testImplementation("org.openjfx:javafx-graphics:$javafxVersion:$javafxPlatform")
            testImplementation("org.openjfx:javafx-web:$javafxVersion:$javafxPlatform")
            testImplementation("org.openjfx:javafx-swing:$javafxVersion:$javafxPlatform")
        }
    }

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Приватный DNS Hydra VPN (DoH с токеном в пути) — только для вошедших через бота. Токен — секрет и в
// публичный репозиторий не попадает: берётся из свойства Gradle `hydraPrivateDns` или переменной
// окружения HYDRA_PRIVATE_DNS (в CI — секрет репозитория). Пусто — пункт DNS в приложении скрыт.
val generateSecrets by tasks.registering {
    val out = layout.buildDirectory.dir("generated/secrets")
    val raw = (findProperty("hydraPrivateDns") as String?) ?: System.getenv("HYDRA_PRIVATE_DNS") ?: ""
    val value = raw.trim().filter { it.isLetterOrDigit() || it in ":/._-?=&%" }
    inputs.property("privateDns", value)
    outputs.dir(out)
    doLast {
        val f = out.get().file("ru/gidravpn/hydra/desktop/HydraSecrets.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package ru.gidravpn.hydra.desktop\n\n/** Сгенерировано сборкой (generateSecrets); не править. */\nobject HydraSecrets {\n    const val PRIVATE_DNS: String = \"$value\"\n}\n")
    }
}
kotlin.sourceSets.getByName("main").kotlin.srcDir(layout.buildDirectory.dir("generated/secrets"))
tasks.matching { it.name.startsWith("compileKotlin") || it.name.endsWith("SourcesJar") }.configureEach { dependsOn(generateSecrets) }

tasks.processResources {
    from(iconSource) { rename { "hydra-icon.png" } }
    // Список блокировки рекламы (0.8.7) — тот же файл, что в Android assets; читает DesktopConfig.adBlockDomains().
    from(rootProject.file("app/src/main/assets/adguard-dns-filter.txt"))
}

tasks.test {
    // Тесты DesktopConfigTest пишут конфиги сюда; sing-box `check` по ним — в CI.
    systemProperty("hydra.configDump", layout.buildDirectory.dir("singbox-configs").get().asFile.absolutePath)
    systemProperty("hydra.geoDir", rootProject.file("app/src/main/assets").absolutePath)
    systemProperty("hydra.edition", hydraEdition)
}

compose.desktop {
    application {
        mainClass = "ru.gidravpn.hydra.desktop.MainKt"
        jvmArgs += listOf("-Dhydra.version=$appVersion", "-Dhydra.edition=$hydraEdition", "-Dfile.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Dmg)
            packageName = desktopAppName
            packageVersion = pkgVersion
            description = "$desktopDisplayName VPN client"
            vendor = "Hydra VPN"
            copyright = "GPL-3.0"
            licenseFile.set(rootProject.file("LICENSE"))
            appResourcesRootDir.set(appResourcesDir)
            // Модули JRE сверх java.base/java.desktop: OkHttp (logging, TLS с EC-шифрами),
            // JNA (jdk.unsupported), Compose (management/naming/accessibility). java.net.http не нужен: всё идёт через OkHttp и HttpURLConnection.
            modules(*(listOf("java.logging", "java.naming", "java.management",
                "jdk.crypto.ec", "jdk.unsupported", "jdk.accessibility") +
                // JavaFX WebView (0.8.2-a2, только Pro): мост JavaScript ↔ Java и DOM
                if (!isLiteEdition) listOf("jdk.jsobject", "jdk.xml.dom", "java.scripting") else emptyList()).toTypedArray())

            windows {
                iconFile.set(iconsDir.map { it.file("hydra.ico") })
                menuGroup = desktopDisplayName
                shortcut = true
                dirChooser = true
                perUserInstall = true
                msiPackageVersion = winPkgVersion
                exePackageVersion = winPkgVersion
                // Постоянный UUID: без него MSI новой версии не заменяет старую. У Lite свой UUID — ставятся рядом.
                upgradeUuid = desktopUpgradeUuid
            }
            linux {
                iconFile.set(iconsDir.map { it.file("hydra.png") })
                packageName = if (isLiteEdition) "hydra-vpn-lite" else "hydra-vpn"
                packageVersion = linuxPkgVersion
                debMaintainer = "Hydra VPN <dev@shadowlink.local>"
                menuGroup = "Network"
                appCategory = "Network"
                rpmLicenseType = "GPL-3.0-or-later"
                shortcut = true
            }
            macOS {
                iconFile.set(iconsDir.map { it.file("hydra.icns") })
                bundleID = desktopBundleId
                packageVersion = macPkgVersion
                dmgPackageVersion = macPkgVersion
            }
        }
    }
}

// Исходники издания подключаются к main: Pro — «Мои серверы»/панели/JavaFX + :proservers, Lite — заглушки без этих возможностей.
kotlin.sourceSets.getByName("main").kotlin.srcDir("src/${if (isLiteEdition) "liteEdition" else "proEdition"}/kotlin")
if (isLiteEdition) {
    // В Lite тесты «Моих серверов»/панелей из :proservers не собираются.
    val proTestFiles = fileTree("src/test/kotlin") { include("**/*.kt") }
        .files.filter { it.readText().contains("ru.gidravpn.hydra.proservers") || it.name == "XuiTraffic.kt" || it.name == "RealityTrafficLiveTest.kt" }
    val excluded = proTestFiles.map { it.relativeTo(file("src/test/kotlin")).path } +
        file("src/test/kotlin/ru/gidravpn/hydra/desktop/SlipstreamTest.kt").relativeTo(file("src/test/kotlin")).path
    kotlin.sourceSets.getByName("test").kotlin.exclude(excluded)
}

// Ресурсы (ядро + geo) и иконки нужны и `run`, и всем задачам упаковки.
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    dependsOn(hydraAppResources)
    // Compose копирует ресурсы без бита исполнения — ядро в пакете было бы «Permission denied».
    (this as? AbstractCopyTask)?.eachFile {
        if (name in setOf("sing-box", "xray", "openflux", "olcrtc", "ciadpi", "spoofdpi", "trusttunnel", "winws.exe", "winws2.exe", "slipstream-client", "slipstream-client.exe", "dnsproxy", "dnsproxy.exe")) permissions { unix("rwxr-xr-x") }
    }
}
tasks.matching { it.name.startsWith("package") || it.name.startsWith("createDistributable") || it.name.startsWith("createReleaseDistributable") }
    .configureEach { dependsOn(generateIcons) }

// jpackage кладёт ресурсы в образ приложения без бита исполнения. Ставим его в готовом
// образе: из него же собираются DEB/RPM (--app-image) и DMG в scripts/package-desktop.sh.
tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach {
    doLast {
        outputs.files.asFileTree.matching { include("**/resources/sing-box", "**/resources/xray", "**/resources/openflux", "**/resources/olcrtc", "**/resources/ciadpi", "**/resources/spoofdpi", "**/resources/trusttunnel", "**/resources/wdtt", "**/resources/slipstream-client", "**/resources/slipstream-client.exe", "**/resources/dnsproxy", "**/resources/dnsproxy.exe", "**/resources/zapret2/winws2.exe", "**/resources/zapret/winws.exe") }.forEach { it.setExecutable(true, false) }
    }
}

// Hydra Classic (0.7.5) — оболочка на Swing для систем, где Compose Desktop не работает:
//   • 32-битные Windows и Linux (x86, armv7) — у Skiko (графика Compose) нет 32-битных библиотек;
//   • Windows 7 (в том числе 64-битная) — Compose и Java 17 требуют новее.
// Это тот же AppController и те же ядра, что у обычной Hydra, только окно другое (src/lite/kotlin).
// Подключается из build.gradle.kts: apply(from = "classic.gradle.kts").
//
// Архивы собираются на любой ОС (Gradle сам скачивает ядра и JRE, jpackage не нужен):
//   gradle :desktop:classicDist            — все четыре
//   gradle :desktop:classicDistWindowsX86  — один
// Результат — build/classic/dist/Hydra-desktop-<версия>-<os>-<arch>-classic.(zip|tar.gz).


// ---- Исходники: весь код приложения, кроме Compose-интерфейса, плюс Swing-оболочка ----------------------------
val javaSourceSets = extensions.getByType<SourceSetContainer>()
val lite = javaSourceSets.create("lite")
extensions.getByType<KotlinJvmProjectExtension>().sourceSets.getByName("lite").kotlin.apply {
    srcDir("src/main/kotlin")
    srcDir("src/${if (isLiteEdition) "liteEdition" else "proEdition"}/kotlin")
    srcDir(layout.buildDirectory.dir("generated/secrets"))
    exclude("ru/gidravpn/hydra/desktop/Main.kt", "ru/gidravpn/hydra/desktop/ui/**")
    // Издание Classic: заглушка «Моих серверов» для Lite, реальная Swing-панель для Pro.
    srcDir("src/lite/${if (isLiteEdition) "liteEdition" else "proEdition"}/kotlin")
}
dependencies {
    add("liteImplementation", project(":shared"))
    // 0.8.7: общий код «Моих серверов» вынесен в :proservers (AppController, Store, DesktopVault и др.).
    // :proservers подключается только в Classic Pro; в Classic Lite панель «Моих серверов» заменена заглушкой.
    if (!isLiteEdition) add("liteImplementation", project(":proservers"))
    add("liteImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    add("liteImplementation", "com.squareup.okhttp3:okhttp:4.12.0")
    add("liteImplementation", "org.json:json:20240303")
    add("liteImplementation", "net.java.dev.jna:jna-platform:5.14.0")
}
// Java 11 — самая новая, которая работает на Windows 7 и есть в 32-битной сборке Windows.
tasks.named<KotlinCompile>("compileLiteKotlin") {
    compilerOptions.jvmTarget.set(KJvmTarget.JVM_11)
    dependsOn("generateSecrets")
    // Плагин Compose-компилятора подключается ко всем компиляциям, а в Classic Compose нет вовсе — отключаем его здесь.
    pluginClasspath.setFrom(pluginClasspath.filter { !it.name.contains("compose", ignoreCase = true) })
}
tasks.named<JavaCompile>("compileLiteJava") {
    sourceCompatibility = "11"
    targetCompatibility = "11"
}
tasks.named<ProcessResources>("processLiteResources") {
    from("src/main/resources/i18n") { into("i18n") }
    from(rootProject.file("ios/Hydra/Assets.xcassets/AppIcon.appiconset/icon-1024.png")) { rename { "hydra-icon.png" } }
    // Иконки тем (0.7.9) — общие с обычной Hydra.
    from("src/main/resources/icons") { into("icons") }
    from(rootProject.file("app/src/main/assets/adguard-dns-filter.txt"))
}

// ---- Загрузки ------------------------------------------------------------------------------------------------
val cacheDir = layout.buildDirectory.dir("classic-cache")

fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

/** Скачивает [url] в кэш и сверяет SHA-256; уже скачанный и совпавший файл не трогает. */
fun fetch(url: String, sha: String, name: String, mirrorName: String = name): File {
    val dir = cacheDir.get().asFile.apply { mkdirs() }
    val file = File(dir, name)
    if (!file.exists() || sha256(file) != sha) {
        var lastError: Exception? = null
        val got = listOf(url, "$depsMirror/$mirrorName").any { source ->
            var attempt = 0
            while (true) {
                try {
                    logger.lifecycle("Скачиваю $source")
                    URI(source).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
                    if (sha256(file) == sha) return@any true
                    break
                } catch (e: java.io.IOException) {
                    lastError = e
                    if (++attempt >= 4) break
                    logger.lifecycle("  не вышло (${e.message}), повтор $attempt…")
                    Thread.sleep(3000L * attempt)
                }
            }
            false
        }
        if (!got) throw GradleException("Не скачан $name ни с апстрима, ни с зеркала", lastError)
    }
    val actual = sha256(file)
    check(actual == sha) { "SHA-256 $name не совпал: $actual (ожидался $sha)" }
    return file
}


/** Один вид сборки Classic: какие ядра и какой JRE в неё входят. */
data class Classic(
    val id: String,                  // windows-x86
    val taskSuffix: String,
    val os: String,                  // windows | linux
    val arch: String,                // x86 | x64 | armv7 (так называется файл релиза)
    val singBoxAsset: String, val singBoxSha: String,
    val xrayAsset: String, val xraySha: String,
    /** Готовый клиент OpenFlux из релиза апстрима; null — для этой цели его нет (или он не запустится). */
    val openFlux: Pair<String, String>? = null,
    /** Сборка olcRTC из исходников: GOOS/GOARCH/GOARM; null — не входит. */
    val olcRtc: Triple<String, String, String>? = null,
    /** Сборка OpenFlux из закреплённого коммита (0.7.10) — там, где апстрим готового бинаря не выпускает. */
    val openFluxSrc: Triple<String, String, String>? = null,
    /** Готовый ciadpi (ByeDPI) из релиза: имя файла релиза и SHA-256 (0.7.13). */
    val byeDpi: Pair<String, String>? = null,
    /** Официальный TrustTunnelClient asset; у linux-x86 вместо него используется trustTunnelSource. */
    val trustTunnel: Pair<String, String>? = null,
    /** Собрать настоящий Linux i686 клиент из закреплённых исходников, а не подменять его другим ELF. */
    val trustTunnelSource: Boolean = false,
    /** JRE, которая кладётся в архив (Windows). Linux берёт Java системы. */
    val jre: Triple<String, String, String>? = null,   // url, имя файла, sha256
    /** Пакетные движки (0.8.6 zapret2, 0.8.6-b2 zapret): каталог в архивах релизов с бинарями (binaries/windows-x86_64, windows-x86); null — не входят. */
    val packetArch: String? = null,
)

val classicTargets = listOf(
    // Windows: ядра «legacy-windows-7» собраны патченым Go, который ещё работает на Windows 7; на новых системах тоже.
    // 0.8.6: на Windows 7 остаётся исходный sing-box 1.14.7 (форк требует Go 1.27, он на Windows 7 не работает),
    // поэтому новых протоколов Hiddify в Classic для Windows 7 нет.
    // olcRTC и OpenFlux (0.7.10) собраны обычным Go и работают только с Windows 8.1/10: на Windows 7 Hydra Classic их
    // не предлагает (Platform.goClientsSupported), на 32-битной Windows 10 — работают.
    Classic("windows-x86", "WindowsX86", "windows", "x86",
        "sing-box-$singBoxClassicVersion-windows-386-legacy-windows-7.zip", "55def80876b7f27a9fd23fc8cf24a7fb1219829feca15a277e37865094a13cd2",
        "Xray-win7-32.zip", "5b57d2612a2654c9f24e8efa140147e60e0f2ca074f8cd36f1669701b2331185",
        olcRtc = Triple("windows", "386", ""), openFluxSrc = Triple("windows", "386", ""),
        byeDpi = "byedpi-17.3-i686-w64.zip" to "3f3d0af999371cfa623bd641738a42785e107a9d829b38480ed3d942dafea28a",
        packetArch = "windows-x86",
        trustTunnel = "trusttunnel_client-v1.3.0-windows-i686.zip" to "875b1e6e4bd000cb2cbd6db070b6c8ca4845a564ace1ce2cf7f7da627b88b455",
        jre = Triple("https://github.com/adoptium/temurin11-binaries/releases/download/jdk-11.0.29%2B7/OpenJDK11U-jre_x86-32_windows_hotspot_11.0.29_7.zip",
            "OpenJDK11U-jre_x86-32_windows_hotspot_11.0.29_7.zip", "b747698a05a39391a58b9caac30310275e4e6bd9fef92d6c149cba310d91d2be")),
    Classic("windows-x64", "WindowsX64", "windows", "x64",
        "sing-box-$singBoxClassicVersion-windows-amd64-legacy-windows-7.zip", "99dd26468b805cdfa735f49d8bdfc762d2ca05c0b2d8e570edd7fb7f94e7e756",
        "Xray-win7-64.zip", "b2576bb75bb5a236426da3bae93f68f3a839c8e5a2acd59481081c7068e8504b",
        olcRtc = Triple("windows", "amd64", ""), openFluxSrc = Triple("windows", "amd64", ""),
        byeDpi = "byedpi-17.3-x86_64-w64.zip" to "70d2c94147193cb915f9c6eb5144b8d404dacbcfa90bda2383b6b211afafa456",
        packetArch = "windows-x86_64",
        trustTunnel = "trusttunnel_client-v1.3.0-windows-x86_64.zip" to "3c149e575fc3614cc184030b6a5188dc57f3d9c5cb91a264de6206d4416e5338",
        jre = Triple("https://github.com/adoptium/temurin11-binaries/releases/download/jdk-11.0.32.1%2B1/OpenJDK11U-jre_x64_windows_hotspot_11.0.32.1_1.zip",
            "OpenJDK11U-jre_x64_windows_hotspot_11.0.32.1_1.zip", "f8c7da672f5dba36b6f870608820b6b598cfae91296929f1b8f21ef2f1e8a0dd")),
    Classic("linux-x86", "LinuxX86", "linux", "x86",
        "sing-box-$singBoxVersion-linux-386.tar.gz", "c04f7bc25184a65c1c13e5a838d9023373900cb1d6ee81f529ee2a09436c8da5",
        "Xray-linux-32.zip", "3182ca8f62f1cdb5e6a9c4739bb007c72159bdd8738f674241e74581fe7e1ff8",
        olcRtc = Triple("linux", "386", ""), openFluxSrc = Triple("linux", "386", ""),
        byeDpi = "byedpi-17.3-i686.tar.gz" to "655452c2f8e1e3a99b021043b0a68f57927c97010efe19b06ac3b9949fd784ed",
        trustTunnelSource = true),
    Classic("linux-armv7", "LinuxArmv7", "linux", "armv7",
        "sing-box-$singBoxVersion-linux-armv7.tar.gz", "ba50e2e606a267e8fa48dfe065815d01c3adedc0af9d217382b8888214b138cd",
        "Xray-linux-arm32-v7a.zip", "b912e3b77a1bced1ed2f5657cd6061eb6982d92ad2ec45cb35abc05b04d42fc5",
        openFlux = "openflux-linux-arm" to "1a6aed5fa8044e758e0a9c542781d2c307af5170d8648b2bd2d336b4d47acf12",
        olcRtc = Triple("linux", "arm", "7"),
        byeDpi = "byedpi-17.3-armv7l.tar.gz" to "d231b95fc130a40994ef593ac87498ad8614e003b263e3a453bd62af096abb0c",
        trustTunnel = "trusttunnel_client-v1.3.0-linux-armv7.tar.gz" to "19a0c479df4b2bce0ea3ea09777fc78be2918d0f7e8360279e1eee543284ac01"),
)

// У upstream v1.3.0 нет Linux i686 asset. Собираем его отдельно из pinned-исходников;
// задача ничего не ставит системно и работает в Linux x86_64 либо через Ubuntu WSL на Windows.
val trustTunnelLinuxI686Artifacts = layout.buildDirectory.dir("trusttunnel-linux-i686/artifacts")
val buildTrustTunnelLinuxI686 = tasks.register<Exec>("buildTrustTunnelLinuxI686") {
    group = "hydra classic"
    description = "TrustTunnelClient v$trustTunnelVersion: настоящий статический Linux i686 source build и SOCKS smoke test"
    val script = rootProject.file("scripts/build-trusttunnel-linux-i686.sh")
    inputs.file(script)
    outputs.files(
        trustTunnelLinuxI686Artifacts.map { it.file("trusttunnel_client") },
        trustTunnelLinuxI686Artifacts.map { it.file("LICENSE-trusttunnel") },
        trustTunnelLinuxI686Artifacts.map { it.file("trusttunnel_client-v$trustTunnelVersion-linux-i686-source.tar.gz") },
    )
    if (System.getProperty("os.name").startsWith("Windows")) {
        val path = script.absolutePath.replace('\\', '/')
        val wslPath = "/mnt/${path.substringBefore(':').lowercase()}/${path.substringAfter(':').trimStart('/')}"
        commandLine("wsl.exe", "-d", "Ubuntu", "--", "bash", "--noprofile", "--norc", wslPath)
    } else {
        commandLine("bash", "--noprofile", "--norc", script.absolutePath)
    }
}

/** Fail-closed ELF gate, работающий и на Windows без внешнего readelf. */
fun assertLinuxI686TrustTunnel(binary: File) {
    val bytes = binary.readBytes()
    fun u16(offset: Int) = (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    fun u32(offset: Int) = (0 until 4).fold(0L) { value, i ->
        value or ((bytes[offset + i].toLong() and 0xff) shl (8 * i))
    }
    check(bytes.size >= 52 && bytes.take(4).toByteArray().contentEquals(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))) {
        "$binary: не ELF"
    }
    check(bytes[4].toInt() == 1) { "$binary: ожидался ELF32" }
    check(bytes[5].toInt() == 1) { "$binary: ожидался little-endian ELF" }
    check(u16(16) == 2 && u16(18) == 3) { "$binary: ожидался ET_EXEC/EM_386, а не подменённая архитектура" }
    val phoff = u32(28)
    val phentsize = u16(42)
    val phnum = u16(44)
    check(phentsize >= 32 && phoff + phentsize.toLong() * phnum <= bytes.size) { "$binary: повреждённая таблица program headers" }
    for (i in 0 until phnum) {
        val type = u32((phoff + i.toLong() * phentsize).toInt())
        check(type != 3L) { "$binary: PT_INTERP найден; требуется статический Linux i686" }
    }
}

// ---- olcRTC, OpenFlux и SpoofDPI: кросс-сборка из закреплённых коммитов (чистый Go, без cgo) -----------------------
fun buildOlcRtc(goos: String, goarch: String, goarm: String, dest: File) =
    buildGoClient("olcrtc-src", "https://github.com/openlibrecommunity/olcrtc.git", olcRtcCommit, "./cmd/olcrtc", goos, goarch, goarm, dest)

/** SpoofDPI собирается только из исходников (готовых бинарей апстрим не выпускает) — и для обычной сборки, и для Classic. */
fun buildSpoofDpi(goos: String, goarch: String, goarm: String, dest: File) =
    buildGoClient("spoofdpi-src", "https://github.com/xvzc/spoofdpi.git", spoofDpiCommit, "./cmd/spoofdpi", goos, goarch, goarm, dest, patch = spoofDpiPatch)

/** WDTT — клиент upstream с патчем Hydra. У upstream два модуля: корневой и `go_client` со своим go.mod, поэтому сборка
 *  идёт внутри `go_client` ([buildGoClient] с рабочим каталогом), а патч применяется от корня клон (пути в нём — go_client/…).
 *  В `go_client` upstream не хранит `go.sum`, поэтому нужен `-mod=mod` (Go сам дописывает недостающие суммы).
 *  Команда — `./cmd/wdtt`; сама логика в пакете `wdtt`, чтобы тот же клиент работал внутри процесса на iOS. */
fun buildWdtt(goos: String, goarch: String, goarm: String, dest: File) =
    buildGoClient("wdtt-src", "https://github.com/SpaceNeuroX/proxy-turn-vk-android.git", wdttCommit, "./cmd/wdtt", goos, goarch, goarm, dest,
        patch = wdttPatch, workDir = "go_client", extraEnv = mapOf("GOFLAGS" to "-mod=mod"))

/** dnsproxy (0.8.7) — модуль у корня, пакет «.»; патч Hydra (--filter-file). GOFLAGS=-buildvcs=false — как в
 *  scripts/build-dnsproxy*.sh: дерево после apply патча «грязное», ревизию в бинарь не зашиваем. */
fun buildDnsproxy(goos: String, goarch: String, goarm: String, dest: File) =
    buildGoClient("dnsproxy-src", "https://github.com/AdguardTeam/dnsproxy.git", dnsproxyCommit, ".", goos, goarch, goarm, dest,
        patch = dnsproxyPatch, extraEnv = mapOf("GOFLAGS" to "-buildvcs=false"))

/** LICENSE-wdtt (GPL-3.0: исходный текст клиента + патч Hydra) кладётся рядом с бинарями — для Desktop и Classic.
 *  Без `go` клиент в пакет не входит — тогда и лицензия не нужна. */
fun copyWdttLicense(dir: File, exe: String) {
    if (!File(dir, exe).isFile) return
    val dest = File(dir, "LICENSE-wdtt")
    dest.writeBytes(wdttLicenseFile.readBytes())
    check(dest.length() > 0) { "не записан $dest" }
}

/** Коммит OpenFlux — тот же, что у готовых бинарей (метка v0.17.1) и у Android/iOS-сборки. */
val openFluxCommit = "f492a1a33b7581ad8f88118f97e0b866adda3cdc"
fun buildOpenFlux(goos: String, goarch: String, goarm: String, dest: File) =
    buildGoClient("openflux-src", "https://github.com/p1neappleXpress/OpenFlux.git", openFluxCommit, ".", goos, goarch, goarm, dest)

/** Кросс-сборка Go-клиента из закреплённого коммита (без cgo). [patch] применяется к исходникам (нужен, когда апстрим без cgo не собирается). */
fun buildGoClient(srcDir: String, repo: String, commit: String, pkg: String, goos: String, goarch: String, goarm: String, dest: File, patch: File? = null,
    workDir: String = "", extraEnv: Map<String, String> = emptyMap()) {
    fun run(dir: File, vararg cmd: String, env: Map<String, String> = emptyMap()) {
        val pb = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "${cmd.joinToString(" ")}: $out" }
    }
    val src = layout.buildDirectory.dir(srcDir).get().asFile.apply { mkdirs() }
    val haveTools = runCatching { run(src, "go", "version"); run(src, "git", "--version") }.isSuccess
    if (!haveTools) { logger.warn("нет go или git — ${dest.name} в архив не войдёт"); return }
    if (!src.resolve(".git").isDirectory) {
        run(src, "git", "init", "-q")
        run(src, "git", "remote", "add", "origin", repo)
    }
    run(src, "git", "fetch", "-q", "--depth", "1", "origin", commit)
    run(src, "git", "checkout", "-q", "--force", "FETCH_HEAD")
    if (patch != null) {
        // Файлы, добавленные прошлым применением патча, не входят в коммит — убираем их, иначе патч не наложится повторно.
        run(src, "git", "clean", "-fdq")
        run(src, "git", "apply", "--whitespace=nowarn", patch.absolutePath)
    }
    val env = mutableMapOf("CGO_ENABLED" to "0", "GOOS" to goos, "GOARCH" to goarch)
    if (goarm.isNotEmpty()) env["GOARM"] = goarm
    env.putAll(extraEnv)
    // -checklinkname=0: обе программы через зависимости ссылаются на внутренности net (так же собирает апстрим).
    run(src.resolve(workDir), "go", "build", "-trimpath", "-ldflags=-s -w -checklinkname=0", "-o", dest.absolutePath, pkg, env = env)
}

// ---- Сборка архива ---------------------------------------------------------------------------------------------
fun launcherVbs(): String = """
' Hydra Classic: запуск без окна консоли. Параметры (например, --minimized) передаются дальше.
Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
root = fso.GetParentFolderName(WScript.ScriptFullName)
q = Chr(34)
java = root & "\jre\bin\javaw.exe"
If Not fso.FileExists(java) Then java = "javaw"
cmd = q & java & q & " -XX:+UseSerialGC -Xms16m -Xmx256m -Dfile.encoding=UTF-8" & _
  " -Dhydra.version=$appVersion -Dhydra.classic=true -Dhydra.edition=$hydraEdition" & _
  " -Dhydra.launcher=" & q & WScript.ScriptFullName & q & _
  " -Dcompose.application.resources.dir=" & q & root & "\resources" & q & _
  " -cp " & q & root & "\lib\*" & q & " ru.gidravpn.hydra.desktop.lite.LiteMainKt"
For Each a In WScript.Arguments
  cmd = cmd & " " & a
Next
sh.Run cmd, 0, False
""".trimIndent().replace("\n", "\r\n") + "\r\n"

fun launcherSh(): String = """
#!/bin/sh
# Hydra Classic: запуск. Нужна Java 11 или новее (sudo apt install default-jre); HYDRA_JAVA — путь к своей java.
SELF="${'$'}(readlink -f "${'$'}0")"
HERE="${'$'}(dirname "${'$'}SELF")"
JAVA="${'$'}{HYDRA_JAVA:-java}"
[ -x "${'$'}HERE/jre/bin/java" ] && JAVA="${'$'}HERE/jre/bin/java"
if ! command -v "${'$'}JAVA" >/dev/null 2>&1; then
  echo "Hydra: не найдена Java. Установите Java 11 или новее (например, sudo apt install default-jre)." >&2
  command -v zenity >/dev/null 2>&1 && zenity --error --text="Hydra: не найдена Java 11+. Установите default-jre." 2>/dev/null
  exit 1
fi
exec "${'$'}JAVA" -XX:+UseSerialGC -Xms16m -Xmx256m -Dfile.encoding=UTF-8 \
  -Dhydra.version=$appVersion -Dhydra.classic=true -Dhydra.edition=$hydraEdition -Dhydra.launcher="${'$'}SELF" \
  -Dcompose.application.resources.dir="${'$'}HERE/resources" \
  -cp "${'$'}HERE/lib/*" ru.gidravpn.hydra.desktop.lite.LiteMainKt "${'$'}@"
""".trimIndent() + "\n"

fun readme(t: Classic): String = """
$desktopDisplayName Classic $appVersion (${t.os}, ${t.arch})
=====================================
Упрощённая оболочка Hydra для 32-битных систем и Windows 7. Те же ядра sing-box и Xray, те же настройки,
подписки и маршрутизация, что у обычной Hydra; отличается только окно.

Запуск: ${if (t.os == "windows") "${desktopAppName}.vbs (двойной щелчок)" else "./hydra.sh"}
${if (t.os == "windows") "Требуется Windows 7 SP1 или новее. Java уже внутри (папка jre)."
else "Требуется Java 11 или новее: sudo apt install default-jre (или свой путь в HYDRA_JAVA)."}

Обновление: Hydra сама скачивает и ставит новую версию (Настройки → «Проверить обновления сейчас»).
Данные (серверы, настройки) лежат вне этой папки и при обновлении сохраняются.
Подробности: docs/LEGACY.md в репозитории проекта.
""".trimIndent().replace("\n", if (t.os == "windows") "\r\n" else "\n") + "\n"

val classicDistTasks = classicTargets.map { t ->
    val root = layout.buildDirectory.dir("classic/${t.id}/$desktopAppName")
    val prepare = tasks.register("classicPrepare${t.taskSuffix}") {
        group = "hydra classic"
        description = "Раскладка Hydra Classic для ${t.id}"
        dependsOn("liteJar")
        if (t.trustTunnelSource) {
            dependsOn(buildTrustTunnelLinuxI686)
            inputs.files(buildTrustTunnelLinuxI686.map { it.outputs.files })
        }
        val liteRuntime = configurations.getByName("liteRuntimeClasspath")
        inputs.files(liteRuntime)
        inputs.files(tasks.named("liteJar").map { it.outputs.files })
        inputs.property("t", t.toString() + singBoxVersion + xrayVersion + trustTunnelVersion + olcRtcCommit + openFluxCommit + spoofDpiCommit + zapretVersion + zapretSha + zapret2Version + zapret2Sha + wdttCommit + dnsproxyCommit)
        inputs.files(spoofDpiPatch, wdttPatch, wdttLicenseFile, *zapret2LicenseFiles.map { File(licenseDir, it) }.toTypedArray())
        outputs.dir(root)
        doLast {
            check(t.trustTunnelSource || t.trustTunnel != null) {
                "TrustTunnel обязателен для Classic ${t.id}: нужен официальный asset или явно реализованный source build"
            }
            val out = root.get().asFile
            out.deleteRecursively()
            val res = File(out, "resources").apply { mkdirs() }
            val lib = File(out, "lib").apply { mkdirs() }

            // Код: собранный jar оболочки и все его зависимости.
            (liteRuntime.files + tasks.getByName("liteJar").outputs.files.files).forEach { it.copyTo(File(lib, it.name), overwrite = true) }

            val exe = if (t.os == "windows") ".exe" else ""
            fun extract(archive: File, wanted: String, outName: String, license: String? = null) {
                val tree = if (archive.name.endsWith(".zip")) zipTree(archive) else tarTree(resources.gzip(archive))
                copy {
                    from(tree)
                    include("**/$wanted", "**/LICENSE", "**/LICENSE.txt")
                    eachFile { path = if (name == "LICENSE" || name == "LICENSE.txt") (license ?: name) else outName }
                    includeEmptyDirs = false
                    into(res)
                }
            }
            // 0.8.6: ядро — сборка форка из релиза `deps`; для Windows 7 — исходный sing-box с того же зеркала.
            // Стандартные архивы sing-box (Windows 7) есть и у апстрима: он запасной источник на случай, если в зеркале
            // файла нет (12.12.2026 зеркала не было, сборка Classic падала). Для сборок форка адрес апстрима не существует —
            // он и не нужен, они есть только в зеркале.
            val singBoxStockVersion = t.singBoxAsset.removePrefix("sing-box-").substringBefore("-linux-").substringBefore("-windows-")
            extract(fetch("$depsMirror/${t.singBoxAsset}", t.singBoxSha, t.singBoxAsset,
                "https://github.com/SagerNet/sing-box/releases/download/v$singBoxStockVersion/${t.singBoxAsset}"),
                "sing-box$exe", "sing-box$exe", "LICENSE-sing-box")
            val xrayFile = fetch("https://github.com/XTLS/Xray-core/releases/download/v$xrayVersion/${t.xrayAsset}", t.xraySha, t.xrayAsset, "Xray-$xrayVersion-${t.xrayAsset.removePrefix("Xray-")}")
            extract(xrayFile, "xray$exe", "xray$exe", "LICENSE-xray")
            if (t.trustTunnelSource) {
                val artifacts = trustTunnelLinuxI686Artifacts.get().asFile
                val client = File(artifacts, "trusttunnel_client")
                val license = File(artifacts, "LICENSE-trusttunnel")
                check(client.isFile && license.length() > 0) { "Linux i686 source build не создал TrustTunnelClient и LICENSE" }
                client.copyTo(File(res, "trusttunnel"), overwrite = true)
                license.copyTo(File(res, "LICENSE-trusttunnel"), overwrite = true)
                assertLinuxI686TrustTunnel(File(res, "trusttunnel"))
            } else {
                val trustTunnel = checkNotNull(t.trustTunnel) { "TrustTunnel обязателен для Classic ${t.id}" }
                trustTunnel.let { (asset, sha) ->
                    val f = fetch("https://github.com/TrustTunnel/TrustTunnelClient/releases/download/v$trustTunnelVersion/$asset", sha,
                        "TrustTunnel-$trustTunnelVersion-$asset", "TrustTunnel-$trustTunnelVersion-$asset")
                    extract(f, "trusttunnel_client$exe", "trusttunnel$exe", "LICENSE-trusttunnel")
                }
            }
            t.openFlux?.let { (asset, sha) ->
                val f = fetch("https://github.com/p1neappleXpress/OpenFlux/releases/download/v$openFluxVersion/$asset", sha, "OpenFlux-$openFluxVersion-$asset", "OpenFlux-$openFluxVersion-$asset")
                f.copyTo(File(res, "openflux$exe"), overwrite = true)
            }
            t.byeDpi?.let { (asset, sha) ->
                val f = fetch("https://github.com/hufrea/byedpi/releases/download/v$byeDpiVersion/$asset", sha, "ByeDPI-$byeDpiVersion-$asset")
                val tree = if (f.name.endsWith(".zip")) zipTree(f) else tarTree(resources.gzip(f))
                copy { from(tree); include("**/ciadpi*"); exclude("**/*.bat"); eachFile { path = "ciadpi$exe" }; includeEmptyDirs = false; into(res) }
            }
            t.olcRtc?.let { (goos, goarch, goarm) -> buildOlcRtc(goos, goarch, goarm, File(res, "olcrtc$exe")) }
            t.openFluxSrc?.let { (goos, goarch, goarm) -> buildOpenFlux(goos, goarch, goarm, File(res, "openflux$exe")) }
            // SpoofDPI (0.8.6) — туда же, куда olcRTC: цель Classic либо собирает оба Go-клиента из исходников, либо ни одного (Windows 7).
            t.olcRtc?.let { (goos, goarch, goarm) -> buildSpoofDpi(goos, goarch, goarm, File(res, "spoofdpi$exe")) }
            // WDTT (0.8.6) — туда же (чистый Go, патч Hydra); на Windows 7 клиент лежит в архиве, но не предлагается (Go 1.27).
            t.olcRtc?.let { (goos, goarch, goarm) -> buildWdtt(goos, goarch, goarm, File(res, "wdtt$exe")) }
            copyWdttLicense(res, "wdtt$exe")
            // dnsproxy (0.8.7) — туда же: чистый Go с патчем Hydra, чтобы архивы Linux/macOS получили тот же
            // --filter-file, что Windows и Android (готовые архивы релиза патча не содержат).
            t.olcRtc?.let { (goos, goarch, goarm) -> buildDnsproxy(goos, goarch, goarm, File(res, "dnsproxy$exe")) }
            if (File(res, "dnsproxy$exe").isFile) File(res, "LICENSE-dnsproxy").writeBytes(dnsproxyLicenseFile.readBytes())
            // Пакетные движки (0.8.6 zapret2, 0.8.6-b2 zapret) — только Windows: ресурсы/zapret2/ и ресурсы/zapret/
            // (winws2.exe / winws.exe ищут cygwin1.dll, WinDivert, lua/ и files/fake/ рядом с собой).
            t.packetArch?.let { arch ->
                val (target) = zapret2Binaries.entries.first { it.value == arch }
                val zip = fetch("https://github.com/bol-van/zapret2/releases/download/v$zapret2Version/$zapret2Asset", zapret2Sha, zapret2Asset)
                unpackZapret2(zip, target, File(res, "zapret2"))
                val zip1 = fetch("https://github.com/bol-van/zapret/releases/download/v$zapretVersion/$zapretAsset", zapretSha, zapretAsset)
                unpackZapret(zip1, target, File(res, "zapret"))
            }

            // Geo-базы — те же, что в Android и в обычной Hydra.
            copy { from(rootProject.file("app/src/main/assets")) { include("geoip/*.srs", "geosite/*.srs") }; into(File(res, "geo")) }

            t.jre?.let { (url, name, sha) ->
                val zip = fetch(url, sha, name)
                copy { from(zipTree(zip)) { eachFile { path = path.substringAfter('/') } }; includeEmptyDirs = false; into(File(out, "jre")) }
            }

            if (t.os == "windows") File(out, "${desktopAppName}.vbs").writeText(launcherVbs())
            else File(out, "hydra.sh").apply { writeText(launcherSh()); setExecutable(true, false) }
            File(out, "README.txt").writeText(readme(t))
            File(rootProject.projectDir, "LICENSE").copyTo(File(out, "LICENSE"), overwrite = true)

            // Бит исполнения: Gradle-архив берёт его из файла.
            res.listFiles()?.filter { it.isFile && !it.name.startsWith("LICENSE") }?.forEach { it.setExecutable(true, false) }
            check(File(res, "sing-box$exe").isFile && File(res, "xray$exe").isFile) { "в раскладке нет ядер" }
            check(File(res, "trusttunnel$exe").isFile && File(res, "LICENSE-trusttunnel").isFile) {
                "в раскладке ${t.id} нет обязательного TrustTunnelClient или его LICENSE"
            }
        }
    }
    val name = "classicDist${t.taskSuffix}"
    val prefix = if (isLiteEdition) "HydraLite" else "Hydra"
    val fileName = "$prefix-desktop-$appVersion-${t.os}-${t.arch}-classic.${if (t.os == "windows") "zip" else "tar.gz"}"
    fun AbstractArchiveTask.configureCommon() {
        group = "hydra classic"
        description = "Архив Hydra Classic для ${t.id}"
        dependsOn(prepare)
        from(layout.buildDirectory.dir("classic/${t.id}")) { include("$desktopAppName/**") }
        destinationDirectory.set(layout.buildDirectory.dir("classic/dist"))
        archiveFileName.set(fileName)
        isReproducibleFileOrder = true
    }
    if (t.os == "windows") tasks.register<Zip>(name) { configureCommon() }
    else tasks.register<Tar>(name) {
        configureCommon()
        compression = Compression.GZIP
        // Бит исполнения задаём явно: на Windows-машине сборки файловая система его не хранит.
        filesMatching(listOf("**/hydra.sh", "**/resources/sing-box", "**/resources/xray", "**/resources/openflux", "**/resources/olcrtc", "**/resources/ciadpi", "**/resources/trusttunnel")) {
            permissions { unix("rwxr-xr-x") }
        }
    }
}

tasks.register("classicDist") {
    group = "hydra classic"
    description = "Все архивы Hydra Classic (Windows x86/x64, Linux x86/armv7)"
    dependsOn(classicDistTasks)
}

// Jar оболочки: код приложения без Compose + Swing-окно. Зависимости кладутся рядом, в lib/.
tasks.register<Jar>("liteJar") {
    group = "hydra classic"
    archiveBaseName.set("hydra-classic")
    from(lite.output)
    manifest { attributes("Main-Class" to "ru.gidravpn.hydra.desktop.lite.LiteMainKt") }
}


tasks.register<JavaExec>("runClassic") {
    group = "hydra classic"
    description = "Запуск Hydra Classic из исходников (для проверки на этой машине)"
    classpath = lite.runtimeClasspath
    mainClass.set("ru.gidravpn.hydra.desktop.lite.LiteMainKt")
    systemProperty("hydra.version", appVersion)
    systemProperty("hydra.classic", "true")
}
