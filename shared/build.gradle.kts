import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("com.google.devtools.ksp")
}

kotlin {
    androidTarget()
    jvm("desktop") {
        compilations.all {
            // 11, а не 17: из этого модуля собирается и Hydra Classic, которая работает на Java 11 (Windows 7, 32-бит).
            compileTaskProvider.configure { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
        }
    }

    // Kotlin 2.2 проверяет совпадение JVM-target между Kotlin и Java-компиляцией.
    // Desktop-цель намеренно остаётся на Java 11 (Hydra Classic / Windows 7), поэтому
    // выравниваем Java-задачи desktop-компиляции и KSP-задачи (KSP1 по умолчанию берёт 17),
    // иначе падает с Inconsistent JVM Target Compatibility Between Java and Kotlin Tasks.
    tasks.matching { it.name == "compileDesktopMainJava" || it.name == "compileDesktopTestJava" }.configureEach {
        this as JavaCompile
        sourceCompatibility = JavaVersion.VERSION_11.toString()
        targetCompatibility = JavaVersion.VERSION_11.toString()
        options.release.set(11)
    }
    tasks.matching { it.name == "kspKotlinDesktop" || it.name == "kspTestKotlinDesktop" }.configureEach {
        (this as org.jetbrains.kotlin.gradle.tasks.KotlinCompile).compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
                implementation("org.jetbrains.kotlin:kotlin-stdlib-common")
                implementation("org.json:json:20240303")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
                // 0.8.7: JSch и код «Моих серверов» вынесены в :proservers (только Hydra-Pro / Desktop).
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        val androidMain by getting {
            dependencies {
                implementation("androidx.room:room-runtime:2.6.1")
                implementation("androidx.room:room-ktx:2.6.1")
                implementation("androidx.datastore:datastore-preferences:1.1.1")
            }
        }
        val desktopMain by getting {
            dependencies {
                // Desktop/JVM specific dependencies
                implementation("org.slf4j:slf4j-api:2.0.13")
                implementation("ch.qos.logback:logback-classic:1.5.6")
                implementation("org.json:json:20240303")
            }
        }
    }
}

android {
    namespace = "ru.gidravpn.hydra.shared"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        targetSdk = 35
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // 0.8.7-b: общий каталог /i18n/*.properties из commonMain/resources нужен и в APK/ библиотеке,
    // и в JVM-юнит-тестах Android (Strings.load читает ресурсы через classpath).
    sourceSets {
        getByName("main") {
            resources.srcDirs("src/commonMain/resources")
        }
        getByName("test") {
            resources.srcDirs("src/commonMain/resources")
        }
    }
}

// Эталонные тесты лора (`LorePhrasesTest`, `LoreLintTest`, `ZolaTerminalTest`, `ShieldClearanceTest`)
// сверяют строки с русским каноном 0.8.7. На CI-раннерах Locale.getDefault() = en, поэтому без
// фиксации языка тесты получали бы английские/транслитерированные варианты из /i18n/*.properties.
// Фиксируем язык во всех test-задачах shared (Android CI запускает :shared:testDebugUnitTest,
// а не только :shared:desktopTest). Затрагивает только тестовые JVM-процессы, не UI приложения.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("hydra.lang", "ru")
}

// Домен CfProxy для «Telegram через WebSocket» (0.8.5): `kws<N>.<домен>` ведёт на адрес ЦОДа N. Сам домен
// в публичный репозиторий не попадает — берётся из свойства Gradle `hydraTgWsCfDomain` или переменной окружения
// HYDRA_TGWS_CF_DOMAIN (в CI — секрет репозитория). Пусто — режим выключен по умолчанию, домен вводится в настройках.
val generateTgWsDomain by tasks.registering {
    val out = layout.buildDirectory.dir("generated/tgws")
    val raw = (findProperty("hydraTgWsCfDomain") as String?) ?: System.getenv("HYDRA_TGWS_CF_DOMAIN") ?: ""
    val value = raw.trim().lowercase().filter { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' }
    inputs.property("cfProxyDomain", value)
    outputs.dir(out)
    doLast {
        val f = out.get().file("ru/gidravpn/hydra/data/tgws/TgWsBuild.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            "package ru.gidravpn.hydra.data.tgws\n\n" +
                "/** Сгенерировано сборкой (generateTgWsDomain); не править. */\n" +
                "object TgWsBuild {\n    const val CF_PROXY_DOMAIN: String = \"$value\"\n}\n"
        )
    }
}
kotlin.sourceSets.getByName("commonMain").kotlin.srcDir(layout.buildDirectory.dir("generated/tgws"))
tasks.matching { it.name.startsWith("compile") && it.name.contains("Kotlin") || it.name.startsWith("ksp") }.configureEach { dependsOn(generateTgWsDomain) }

dependencies {
    ksp("androidx.room:room-compiler:2.6.1")
}