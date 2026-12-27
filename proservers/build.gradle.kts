plugins {
    id("java-library")
    id("org.jetbrains.kotlin.jvm") version "2.0.20"
}

// 0.8.7: код «Моих серверов» и установки панелей выделен из :shared в отдельный модуль,
// чтобы Hydra (ru.gidravpn.hydralite) физически не включал его в APK.
// JVM 11 — совместимость с Hydra Classic (Windows 7, 32-бит).
kotlin { jvmToolchain(17) }
tasks.withType<JavaCompile>().configureEach { options.release.set(11) }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "11"
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    api("org.json:json:20240303")
    api("com.github.mwiede:jsch:0.2.20")
    implementation(project(":shared"))
}
