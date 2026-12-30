plugins {
    id("java-library")
    id("org.jetbrains.kotlin.jvm")
}

// 0.8.7: код «Моих серверов» и установки панелей выделен из :shared в отдельный модуль,
// чтобы Hydra (ru.gidravpn.hydralite) физически не включал его в APK.
// JVM 11 — совместимость с Hydra Classic (Windows 7, 32-бит).
kotlin { jvmToolchain(17) }
tasks.withType<JavaCompile>().configureEach { options.release.set(11) }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
}

// Зависимости — только implementation (как было в :shared до выделения модуля): api("org.json") через
// proImplementation попадал в runtime-classpath unit-тестов flavor pro, и у настоящего org.json.JSONObject
// есть член toMap(): Map — он перебивал extension JSONObject?.toMap() в RoutingProfilesRepository
// (на Android системный org.json члена toMap не имеет). См. RoutingProfilesCodecTest.
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.json:json:20240303")
    // JSch нужен и Android-приложению (proImplementation), и Desktop — там он объявлен явно,
    // наружу из модуля не отдаётся.
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation(project(":shared"))
}
