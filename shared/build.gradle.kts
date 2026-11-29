import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform") version "2.0.20"
    id("com.google.devtools.ksp") version "2.0.20-1.0.25"
}

kotlin {
    androidTarget()
    jvm("desktop") {
        compilations.all {
            // 11, а не 17: из этого модуля собирается и Hydra Classic, которая работает на Java 11 (Windows 7, 32-бит).
            kotlinOptions.jvmTarget = "11"
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
                implementation("org.jetbrains.kotlin:kotlin-stdlib-common")
                implementation("org.json:json:20240303")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
                // SSH для «Моих серверов» (0.8.0): форк JSch, BSD; ed25519/curve25519 на Android — через BouncyCastle в app
                implementation("com.github.mwiede:jsch:0.2.20")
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
}

dependencies {
    ksp("androidx.room:room-compiler:2.6.1")
}