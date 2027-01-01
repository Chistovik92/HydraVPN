import java.io.FileInputStream
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

/**
 * Ключ подписи не хранится в репозитории. Положите keystore.properties в корень
 * проекта (он в .gitignore) — см. docs/BUILD.md, раздел «Подпись релиза»:
 *   storeFile=... storePassword=... keyAlias=... keyPassword=...
 * Если файла нет, release собирается как раньше (debug-подпись) — чтобы сборка
 * не ломалась у того, у кого ключа нет.
 *
 * 0.8.7: у изданий свои ключи. Hydra-Pro (ru.gidravpn.hydra) продолжает подписываться
 * ключом 0.8.6 (четыре свойства без префикса) — иначе обновление установленного приложения
 * станет невозможным. Hydra (ru.gidravpn.hydralite) подписывается своим ключом: те же
 * четыре свойства с префиксом `lite.` (lite.storeFile, lite.storePassword, lite.keyAlias,
 * lite.keyPassword). Без `lite.*` Lite подписывается ключом Pro, как раньше.
 */
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) FileInputStream(keystorePropsFile).use { load(it) }
}
val hasReleaseKeystore = keystorePropsFile.exists() &&
    keystoreProps.getProperty("storeFile")?.isNotBlank() == true
val hasLiteKeystore = keystorePropsFile.exists() &&
    keystoreProps.getProperty("lite.storeFile")?.isNotBlank() == true

android {
    namespace = "ru.gidravpn.hydra"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.gidravpn.hydra"
        minSdk = 26            // Android 8.0. VpnService доступен с API 14
        targetSdk = 35
        versionCode = 102
        versionName = "0.8.7"
        // Приватный DNS (DoH с токеном в пути) для вошедших через бота: секрет, в репозитории его нет.
        // Свойство Gradle `hydraPrivateDns` или переменная окружения HYDRA_PRIVATE_DNS; пусто — пункт скрыт.
        val privateDns = ((project.findProperty("hydraPrivateDns") as String?) ?: System.getenv("HYDRA_PRIVATE_DNS") ?: "")
            .trim().filter { it.isLetterOrDigit() || it in ":/._-?=&%" }
        buildConfigField("String", "HYDRA_PRIVATE_DNS", "\"$privateDns\"")

        // Языки интерфейса (Фаза 8). Без фильтра библиотеки (AppCompat и др.) тащат строки ~90
        // языков: APK толще, а на, скажем, немецком телефоне системные диалоги библиотек
        // были бы по-немецки посреди английского интерфейса.
        resourceConfigurations += listOf("en", "ru", "uk", "fa", "zh-rCN")
    }

    // 0.7.2: релизная сборка — отдельный APK на каждую архитектуру (ядра libbox/AmneziaWG/olcRTC занимают почти весь
    // вес). Телефону нужен один: arm64-v8a ~ втрое легче универсального. Отладочные сборки и IDE — одним APK.
    // Приложение само выбирает свой файл при обновлении (data/update/UpdateChecker, UpdateFeed.pickAndroid).
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { it.contains("Release") }
            reset()
            // 0.7.5: 32-битные — armeabi-v7a (ARM) и x86 (Intel: старые планшеты, ТВ-приставки, Chromebook).
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
        // 0.8.7: ключ Hydra (Lite) — отдельный, чтобы издания не могли подписать друг друга.
        if (hasLiteKeystore) {
            create("releaseLite") {
                storeFile = rootProject.file(keystoreProps.getProperty("lite.storeFile"))
                storePassword = keystoreProps.getProperty("lite.storePassword")
                keyAlias = keystoreProps.getProperty("lite.keyAlias")
                keyPassword = keystoreProps.getProperty("lite.keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKeystore) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
    }


    flavorDimensions += "edition"
    flavorDimensions += "engine"
    productFlavors {
        // 0.8.7: Hydra-Pro (ru.gidravpn.hydra) — преемственное обновление с 0.8.6,
        // все данные сохраняются; доступны «Мои серверы» и установка панелей.
        create("pro") {
            dimension = "edition"
            applicationId = "ru.gidravpn.hydra"
            buildConfigField("boolean", "HYDRA_PRO", "true")
        }
        // 0.8.7: Hydra (ru.gidravpn.hydralite) — бесплатный клиент без панелей,
        // ставится рядом с Pro. Новая размерность идёт первой, поэтому имена
        // вариантов: proStub / proNative / liteStub / liteNative.
        create("lite") {
            dimension = "edition"
            applicationId = "ru.gidravpn.hydralite"
            buildConfigField("boolean", "HYDRA_PRO", "false")
        }
        // Собирается без нативных .aar. Ядра — заглушки (симуляция соединения),
        // удобно для разработки UI и CI без тяжёлых бинарников.
        create("stub") {
            dimension = "engine"
            versionNameSuffix = "-stub"
            buildConfigField("boolean", "XRAY_AVAILABLE", "false")
            // Slipstream (0.8.7): в stub клиента нет — тумблер скрыт, ядро всегда выключено.
            buildConfigField("boolean", "SLIPSTREAM_AVAILABLE", "false")
            buildConfigField("boolean", "DNSPROXY_AVAILABLE", "false")
        }
        // Реальная интеграция с libbox.aar (sing-box) и libXray.aar (Xray).
        // Требует положить .aar в app/libs (см. docs/BUILD.md).
        create("native") {
            dimension = "engine"
            buildConfigField("boolean", "XRAY_AVAILABLE", file("libs/libXray.aar").exists().toString())
            // Slipstream (0.8.7): клиент есть только когда собран (app/libs/slipstream, scripts/build-slipstream-mobile.sh).
            buildConfigField("boolean", "SLIPSTREAM_AVAILABLE", file("libs/slipstream").isDirectory.toString())
            // dnsproxy (0.8.7): «Полный фильтр» есть только когда libdnsproxy.so собран (app/libs/dnsproxy, scripts/build-dnsproxy-mobile.sh).
            buildConfigField("boolean", "DNSPROXY_AVAILABLE", file("libs/dnsproxy").isDirectory.toString())
        }
    }

    // Общие исходники подключены через :shared, без Sync-копий.
    // XrayCore.kt существует в двух вариантах (см. docs/BUILD.md, раздел 2.2):
    // заглушка (nativeXrayStub) и рабочая реализация на libXray.aar (nativeXrayReal).
    // Какая из них попадает в сборку flavor `native` — решает наличие .aar —
    // так `assembleNativeDebug` не ломается, если libXray.aar ещё не собран.
    // .so и classes.dex для процесса :xray подключаются НЕ как Gradle-зависимость
    // (см. extractLibXrayNativeLibs/libXrayToDex ниже и комментарий там же).
    // Платформонезависимые пакеты подключаются через :shared.
    sourceSets {
        getByName("native") {
            val hasLibXray = file("libs/libXray.aar").exists()
            java.srcDir(if (hasLibXray) "src/nativeXrayReal/java" else "src/nativeXrayStub/java")
            if (hasLibXray) {
                jniLibs.srcDir(layout.buildDirectory.dir("libXrayJni"))
                assets.srcDir(layout.buildDirectory.dir("libXrayDexAsset"))
            }
            // AmneziaWG: libwg-go.so по ABI лежит отдельно для Hydra-Pro и Hydra (app/libs/awg и app/libs/awg-lite,
            // каталог UAPI-сокета прошит в .so под конкретный пакет) — подключается в androidComponents ниже.
            // olcRTC: исполняемый libolcrtc.so по ABI лежит в app/libs/olcrtc/<abi>/ (scripts/build-olcrtc.sh).
            if (file("libs/olcrtc").isDirectory) jniLibs.srcDir("libs/olcrtc")
            // OpenFlux: исполняемый libopenflux.so по ABI — app/libs/openflux/<abi>/ (scripts/build-openflux.sh).
            if (file("libs/openflux").isDirectory) jniLibs.srcDir("libs/openflux")
            // ByeDPI (обход DPI, 0.7.12): исполняемый libciadpi.so по ABI — app/libs/byedpi/<abi>/ (scripts/build-byedpi.sh).
            if (file("libs/byedpi").isDirectory) jniLibs.srcDir("libs/byedpi")
            // SpoofDPI (второй движок обхода DPI, 0.8.6): исполняемый libspoofdpi.so по ABI — app/libs/spoofdpi/<abi>/ (scripts/build-spoofdpi.sh).
            if (file("libs/spoofdpi").isDirectory) jniLibs.srcDir("libs/spoofdpi")
            // WDTT (0.8.6): исполняемый libwdtt.so по ABI — app/libs/wdtt/<abi>/ (scripts/build-wdtt.sh).
            if (file("libs/wdtt").isDirectory) jniLibs.srcDir("libs/wdtt")
            // TrustTunnel: исполняемый libtrusttunnel.so по ABI — app/libs/trusttunnel/<abi>/.
            if (file("libs/trusttunnel").isDirectory) jniLibs.srcDir("libs/trusttunnel")
            // Slipstream (0.8.7): libslipstream.so по ABI - app/libs/slipstream/<abi>/ (scripts/build-slipstream-mobile.sh android).
            if (file("libs/slipstream").isDirectory) jniLibs.srcDir("libs/slipstream")
            // dnsproxy (0.8.7): libdnsproxy.so по ABI - app/libs/dnsproxy/<abi>/ (scripts/build-dnsproxy-mobile.sh); запускает
            // отдельный процесс DnsProxySidecar, как libslipstream.so. Копируется через задачу dnsproxyJni: в корне
            // app/libs/dnsproxy лежит SHA256SUMS, а jniLibs берёт каталог целиком (файл попадал бы в APK как ресурс).
            if (file("libs/dnsproxy").isDirectory) jniLibs.srcDir(layout.buildDirectory.dir("dnsproxyJni"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin.compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

    // Robolectric (0.6.23): тест миграций Room и прочие тесты, которым нужен настоящий
    // Context, гоняются на JVM — без устройства и эмулятора, в том числе в CI.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    // Схемы Room (app/schemas) нужны MigrationTestHelper. Robolectric берёт ассеты
    // из сборки приложения, а не из test source set. Подключаем оба build type:
    // иначе testStubReleaseUnitTest падает с FileNotFoundException на 1.json–4.json.
    // Это несколько КБ публичных JSON-схем, без пользовательских данных.
    sourceSets.getByName("debug").assets.srcDir("$projectDir/schemas")
    sourceSets.getByName("release").assets.srcDir("$projectDir/schemas")

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true   // IXrayEngine/IXraySocketProtector — мост к процессу :xray
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // jsch и bcprov (0.8.0) оба кладут OSGi-манифесты — в APK они не нужны
        resources.excludes += "/META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        // Требование AGP при android:extractNativeLibs="true" (см. AndroidManifest.xml).
        jniLibs.useLegacyPackaging = true
    }
}

// AmneziaWG по изданиям (0.8.7). В libwg-go.so линкером прошит каталог UAPI-сокета —
// /data/data/<пакет>/cache/amneziawg, — и awgTurnOn обязан его создать. К каталогу чужого
// пакета процесс доступа не получит (EACCES), туннель не поднимется, поэтому один .so
// не годится для двух приложений: app/libs/awg/ — Hydra-Pro, app/libs/awg-lite/ — Hydra
// (scripts/build-awg.sh, EDITION=lite). Подключается только к вариантам *Native; CI
// собирается без AmneziaWG (протокол отказывает при подключении), жёсткий гейт — в
// scripts/release.sh. android.sourceSets вариантных наборов не знает (proNative появляется
// позже), поэтому здесь — androidComponents.
//
// .so попадают в APK не напрямую из libs/<awg>/, а через задачу prepareAwgJni<Edition>,
// копирующую их в свой выходной каталог (AGP назначает его сам: build/generated/jniLibs/<задача>/);
// выход подключается к варианту addGeneratedSourceDirectory. Добавление каталога из libs как
// static source (addStaticSourceDirectory) не отслеживается up-to-date-проверкой
// MergeSourceSetFolders: появившиеся после сборки .so не попадали в APK, задача оставалась
// UP-TO-DATE, пока не удалить её выход (воспроизведено 28.12.2026 на liteNativeDebug; контроль
// с тем же сценарием на libs/byedpi из sourceSets перезапускался).
// Задача одна на издание (Debug и Release делят один выход), поэтому регистрируется до onVariants:
// колбэк вызывается для каждого варианта, и повторная регистрация с тем же именем падает.
fun prepareAwgJni(edition: String, srcName: String): TaskProvider<PrepareAwgJni> =
    tasks.register<PrepareAwgJni>("prepareAwgJni$edition") {
        group = "hydra"
        description = "Копирует libwg-go.so AmneziaWG (${edition.lowercase()}) из libs/$srcName для упаковки в APK"
        sourceLibs.from(fileTree(layout.projectDirectory.dir("libs/$srcName")) { include("**/*.so") })
    }
val prepareAwgJniPro = prepareAwgJni("Pro", "awg")
val prepareAwgJniLite = prepareAwgJni("Lite", "awg-lite")

androidComponents {
    onVariants(selector().withFlavor("engine" to "native")) { variant ->
        val isLite = variant.flavorName?.contains("lite", ignoreCase = true) == true
        variant.sources.jniLibs?.addGeneratedSourceDirectory(if (isLite) prepareAwgJniLite else prepareAwgJniPro, PrepareAwgJni::outputDir)
    }
    // 0.8.7: Hydra (Lite) в release подписывается своим ключом (signingConfig releaseLite), если он
    // описан в keystore.properties (lite.*). Pro остаётся на ключе 0.8.6: buildType.release уже назначил его.
    // Вариантный SigningConfig — val с одними только флагами версий; сам ключ подключается через setConfig.
    if (hasLiteKeystore) {
        onVariants(selector().withBuildType("release")) { variant ->
            if (variant.flavorName?.contains("lite", ignoreCase = true) == true) {
                variant.signingConfig.setConfig(android.signingConfigs.getByName("releaseLite"))
            }
        }
    }
}

/**
 * Копия libwg-go.so по ABI из app/libs/<awg> в выходной каталог. Вход — файлы, а не каталог:
 * каталога может не быть (CI без AmneziaWG), а @InputDirectory на несуществующий путь падает
 * на валидации. Пустой вход — пустой выход с предупреждением, не ошибка.
 * [outputDir] назначает AGP при подключении через addGeneratedSourceDirectory.
 */
abstract class PrepareAwgJni : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val sourceLibs: ConfigurableFileCollection = project.objects.fileCollection()

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copyLibs() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val libs = sourceLibs.files.filter { it.isFile && it.extension == "so" }
        if (libs.isEmpty()) {
            logger.warn("${sourceLibs.files.firstOrNull()?.parentFile?.parentFile?.name ?: "libs/<awg>"}: нет .so — AmneziaWG в APK не попадёт (scripts/build-awg.sh)")
            return
        }
        libs.forEach { f -> f.copyTo(File(out, "${f.parentFile.name}/${f.name}"), overwrite = true) }
    }
}

// ReleaseBuildContractTest читает конфигурацию релиза прямо с диска (этот файл, скрипты, workflows).
// Gradle об этих чтениях не знает, поэтому после правки build.gradle.kts задача теста оставалась UP-TO-DATE
// и «зелёный» прогон подтверждал старый файл. Объявляем эти файлы входами unit-тестов.
val releaseContractInputs = listOf(
    "build.gradle.kts", "../proservers/build.gradle.kts",
    "../scripts/release.sh", "../scripts/build-awg.sh", "../scripts/build-trusttunnel.sh", "../scripts/build-libbox.sh",
    "../scripts/package-desktop.sh", "../scripts/check-linux-packages.sh",
    "../.github/workflows/android.yml", "../.github/workflows/release.yml", "../.github/workflows/desktop.yml",
    "../.github/workflows/ios.yml", "../.github/workflows/release-guard.yml",
)
tasks.withType<Test>().configureEach {
    // Тесты лора (LoreInputPolicyTest и др.) сверяют строки с русским каноном 0.8.7 через Strings.tr:
    // на CI-раннерах Locale.getDefault() = en, поэтому фиксируем язык и для unit-тестов app.
    // Затрагивает только тестовые JVM-процессы, не UI приложения (аналогично shared/build.gradle.kts).
    systemProperty("hydra.lang", "ru")
    inputs.files(releaseContractInputs.map { file(it) }).withPropertyName("releaseContractInputs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // flavor-ресурсы читает flavorStringResourcesDeclareTranslatability
    inputs.files(fileTree("src/pro/res") { include("**/strings*.xml") }, fileTree("src/lite/res") { include("**/strings*.xml") })
        .withPropertyName("releaseContractFlavorStrings").withPathSensitivity(PathSensitivity.RELATIVE)
}

/**
 * Предохранитель от «пустых» сборок.
 *
 * Без `app/libs/libbox.aar` flavor `native` падает невнятной ошибкой резолва
 * зависимости `:libbox@aar`, которую легко принять за «native собрать нельзя» —
 * именно так в 0.6.0 релиз чуть не уехал с одной stub-сборкой (симуляция
 * соединения вместо VPN). Здесь ошибка становится объяснением, что положить.
 * Подробности — docs/HANDOFF.md, «Честные оговорки» (0.6.0).
 */
val checkNativeCores = tasks.register("checkNativeCores") {
    group = "verification"
    description = "Проверяет наличие нативных ядер (.aar) перед сборкой flavor `native`"
    val libbox = layout.projectDirectory.file("libs/libbox.aar").asFile
    doLast {
        if (!libbox.exists()) throw GradleException(
            """
            |
            |Нет app/libs/libbox.aar — flavor `native` собрать нельзя.
            |
            |Это ядро sing-box; без него приложение не умеет поднимать туннель.
            |Что делать:
            |  • положить готовый libbox.aar в app/libs/, либо
            |  • собрать его самому — docs/BUILD.md, раздел 2.1, либо
            |  • для работы над UI/CI собрать stub:  gradlew :app:assembleProStubDebug
            |
            |ВАЖНО: stub-сборка симулирует соединение и не годится для релиза.
            |Релиз выпускается только через scripts/release.sh.
            |
            """.trimMargin()
        )
    }
}

// dnsproxy (0.8.7): app/libs/dnsproxy/<abi>/libdnsproxy.so → build/dnsproxyJni/<abi>/ (только .so). В корне
// app/libs/dnsproxy лежит SHA256SUMS — если отдать каталог jniLibs целиком, файл попадает в APK как ресурс
// и сборка падает с «Duplicate resources». Задача подключается к тем же pre*-Build, что и AmneziaWG.
val dnsproxyLibsDir = layout.projectDirectory.dir("libs/dnsproxy").asFile
val dnsproxyJniDir = layout.buildDirectory.dir("dnsproxyJni")
val syncDnsproxyJni = tasks.register("syncDnsproxyJni") {
    inputs.dir(dnsproxyLibsDir)
    outputs.dir(dnsproxyJniDir)
    onlyIf { dnsproxyLibsDir.isDirectory }
    doLast {
        val outDir = dnsproxyJniDir.get().asFile
        outDir.deleteRecursively()
        var copied = 0
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            val src = File(dnsproxyLibsDir, "$abi/libdnsproxy.so")
            if (!src.isFile) continue
            val dest = File(outDir, "$abi/libdnsproxy.so")
            dest.parentFile.mkdirs()
            src.copyTo(dest, overwrite = true)
            copied++
        }
        logger.lifecycle("dnsproxy: .so скопированы в $outDir ($copied ABI)")
    }
}
tasks.matching { it.name.matches(Regex("^pre(Pro|Lite)Native\\w*Build\$")) }.configureEach { dependsOn(syncDnsproxyJni) }

// 0.8.7: AmneziaWG — свой libwg-go.so на каждое издание (каталог UAPI-сокета прошит в .so под пакет
// приложения). В CI сборка без него допустима (протокол честно отказывает при подключении), поэтому
// здесь не ошибка, а заметное предупреждение; жёсткий гейт — в scripts/release.sh.
//
// Имена задач AGP включают издание: preProNativeDebugBuild / preLiteNativeReleaseBuild.
tasks.matching { it.name.matches(Regex("^pre(Pro|Lite)Native\\w*Build\$")) }.configureEach {
    val edition = name.substringAfter("pre").substringBefore("Native")
    dependsOn(checkNativeCores)
    doFirst {
        val dir = layout.projectDirectory.dir(if (edition == "Lite") "libs/awg-lite" else "libs/awg").asFile
        if (!File(dir, "arm64-v8a/libwg-go.so").exists()) {
            logger.warn(
                "Нет ${dir.name}/<abi>/libwg-go.so — AmneziaWG и WireGuard в ${edition.lowercase()}Native не поднимутся. " +
                    "Соберите: " + if (edition == "Lite") "EDITION=lite scripts/build-awg.sh" else "scripts/build-awg.sh",
            )
        }
    }
}

/**
 * libbox.aar и libXray.aar собраны двумя независимыми `gomobile bind` —
 * каждый несёт свою копию обвязки gobind (пакет `go.*`: Seq/Universe/error).
 *
 * Она не взаимозаменяема между сборками (у каждой свой
 * `System.loadLibrary(...)` — "box" vs "gojni" — зашитый в `go.Seq.<clinit>`)
 * И НЕ ПЕРЕИМЕНОВЫВАЕТСЯ: JNI у gomobile — implicit-linking, символы в
 * `libgojni.so` жёстко экспортированы как `Java_go_Seq_init` и т.п.
 * (по исходному имени класса). Проверено на практике (0.6.6):
 *   1. Оставить одну копию (от libbox) — процесс `:xray` грузит `libbox.so`
 *      вместо `libgojni.so` → `UnsatisfiedLinkError` на `LibXray._init()`.
 *   2. Переименовать пакет `go`→`xraygo` (ASM) — грузится уже правильный
 *      `.so`, но JNI ищет `Java_xraygo_Seq_init`, а .so экспортирует только
 *      `Java_go_Seq_init` → тот же `UnsatisfiedLinkError`, другая точка.
 *
 * Единственный работающий вариант — НЕ подключать классы libXray.aar в общий
 * classpath приложения вообще. Java/нативный код Xray грузится в рантайме
 * (в процессе `:xray`, см. `XrayEngineService`) через ИЗОЛИРОВАННЫЙ
 * `DexClassLoader` со своим `classes.dex` и своим native library search
 * path — тогда его `go.Seq` живёт в отдельном classloader'е, не пересекаясь
 * с libbox'овским, и грузит именно свою `.so` по своим же JNI-символам.
 * `XrayEngineService` обращается к загруженным классам через reflection —
 * компилировать `libXray.*` напрямую (значит, и включать как обычную Gradle
 * зависимость) не нужно вовсе.
 */
val libXrayRaw = layout.projectDirectory.file("libs/libXray.aar").asFile
val libXrayJniDir = layout.buildDirectory.dir("libXrayJni")
val libXrayDexAssetDir = layout.buildDirectory.dir("libXrayDexAsset")

/** .so для процесса :xray — обычные jniLibs, распаковка АPK делает всё сама. */
val extractLibXrayNativeLibs = tasks.register("extractLibXrayNativeLibs") {
    inputs.file(libXrayRaw)
    outputs.dir(libXrayJniDir)
    onlyIf { libXrayRaw.exists() }
    doLast {
        val outDir = libXrayJniDir.get().asFile
        outDir.deleteRecursively()
        ZipFile(libXrayRaw).use { srcAar ->
            val entries = srcAar.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (!e.name.startsWith("jni/") || e.isDirectory) continue
                val dest = File(outDir, e.name.removePrefix("jni/"))
                dest.parentFile.mkdirs()
                srcAar.getInputStream(e).use { input -> dest.outputStream().use { input.copyTo(it) } }
            }
        }
        logger.lifecycle("libXray.aar: .so извлечены в $outDir")
    }
}

// classes.jar (нетронутый, оригинальные имена go.* и libXray.*) -> classes.dex через d8, как asset.
val libXrayToDex = tasks.register("libXrayToDex") {
    inputs.file(libXrayRaw)
    val extractedJar = layout.buildDirectory.file("libXrayDex/classes.jar")
    val outAsset = libXrayDexAssetDir.map { it.file("libxray.dex") }
    outputs.file(outAsset)
    onlyIf { libXrayRaw.exists() }
    doLast {
        val jarFile = extractedJar.get().asFile
        jarFile.parentFile.mkdirs()
        ZipFile(libXrayRaw).use { srcAar ->
            val classesEntry = srcAar.getEntry("classes.jar")
                ?: throw GradleException("libXray.aar: classes.jar не найден внутри архива")
            srcAar.getInputStream(classesEntry).use { input -> jarFile.outputStream().use { input.copyTo(it) } }
        }

        val d8 = fileTree(android.sdkDirectory)
            .matching { include("build-tools/*/d8.bat", "build-tools/*/d8") }
            .files.maxByOrNull { it.parentFile.name }
            ?: throw GradleException("d8 не найден в \$ANDROID_HOME/build-tools/*/")

        val outDir = outAsset.get().asFile.parentFile
        outDir.mkdirs()
        // Project.exec{} убран в Gradle 9 (был deprecated с 7.x) — CI генерирует
        // wrapper системным Gradle ДО того, как появляется закреплённая версия
        // (gradle-wrapper.jar сознательно не в репозитории, см. docs/BUILD.md),
        // так что скрипт должен компилироваться и под 9.x. providers.exec{} —
        // текущая замена, доступна уже в 7.5+, так что работает и под локальный
        // портативный Gradle 8.9.
        providers.exec {
            commandLine(d8.absolutePath, "--release", "--min-api", "26", "--output", outDir.absolutePath, jarFile.absolutePath)
        }.result.get()
        val produced = File(outDir, "classes.dex")
        produced.copyTo(outAsset.get().asFile, overwrite = true)
        produced.delete()
        logger.lifecycle("libXray.aar: classes.jar -> ${outAsset.get().asFile} (через d8)")
    }
}

// Множество задач читает assets/jniLibs сгенерированного сорсета (merge,
// packaging, lint-vital и т.д.) — гонять regex по каждой из них хрупко (уже
// не совпало один раз с lint-задачей). Вместо этого — тот же хук
// `preNative*Build`, что и у checkNativeCores выше: он гарантированно стоит
// в графе ДО всех остальных задач flavor `native`, так что достаточно
// одной явной связи здесь.
// 0.8.7: издание входит в имя варианта — preProNativeDebugBuild / preLiteNativeReleaseBuild.
tasks.matching { it.name.matches(Regex("^pre(Pro|Lite)Native\\w*Build\$")) }.configureEach {
    dependsOn(extractLibXrayNativeLibs, libXrayToDex)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)

    // Общие модели, парсеры, конфиги и PPP. Android-only адаптеры находятся в androidMain.
    implementation(project(":shared"))
    // «Мои серверы» и панели — только Hydra-Pro; в Lite модуль не включается.
    "proImplementation"(project(":proservers"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    // Jetpack Compose
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.1")

    // Room (хранение серверов / подписок)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore (настройки протоколов)
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // SSH для «Моих серверов» (только Pro): BouncyCastle нужен JSch на Android: ed25519/curve25519/chacha20 там не встроены.
    "proImplementation"("com.github.mwiede:jsch:0.2.20")
    "proImplementation"("org.bouncycastle:bcprov-jdk18on:1.78.1")

    // Сеть (загрузка подписок)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Автообновление подписок по расписанию (0.6.21)
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // QR-импорт (0.6.18): сканер камеры + разбор QR на фото. Без Google Play Services —
    // ZXing работает офлайн и на устройствах без GMS.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")

    // Блокировка приложения отпечатком/лицом/PIN (Фаза 8).
    implementation("androidx.biometric:biometric:1.1.0")
    // biometric 1.1.0 тянет androidx.fragment 1.2.x, а там registerForActivityResult во
    // FragmentActivity не работает (запрос VPN-согласия, уведомлений) — lintVital это ловит.
    implementation("androidx.fragment:fragment-ktx:1.8.3")

    // JVM unit-тесты. org.json из android.jar в unit-тестах — заглушки
    // ("Method ... not mocked"), поэтому настоящая реализация отдельно.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // === Нативные ядра. Файлы .aar кладутся в app/libs вручную (см. docs/BUILD.md) ===
    // sing-box: github.com/SagerNet/sing-box (experimental/libbox), собран через gomobile.
    // Проверено против libbox 1.14.6 (docs/BUILD.md: сборка с -checklinkname=0).
    "nativeImplementation"(":libbox@aar")
    // Xray-core: github.com/XTLS/libXray — опционален (XrayCore честно откажет
    // при подключении, пока .aar не собран). НЕ подключаем как обычную
    // Gradle-зависимость (`libXray@aar`) — её classes.jar конфликтует с
    // libbox'овским go.* на уровне JNI (см. комментарий у
    // extractLibXrayNativeLibs/libXrayToDex выше). .so и classes.dex для
    // изолированного рантайм-загрузчика (XrayEngineService) подключены
    // через jniLibs.srcDir/assets.srcDir в sourceSets["native"] выше.
}

// Схемы Room экспортируются в app/schemas (0.6.23): по ним MigrationTestHelper
// проверяет каждую миграцию на реальной старой схеме, а не на воображаемой.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}


