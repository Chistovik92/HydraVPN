// Корневой build-файл. Версии плагинов задаются здесь, применяются в модулях.
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.2.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.21" apply false
    id("org.jetbrains.compose") version "1.9.3" apply false
    id("com.google.devtools.ksp") version "2.2.21-2.0.5" apply false
}
