// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so there is no kotlin-android plugin.
// The Compose compiler plugin version also selects the Kotlin Gradle plugin version AGP uses.
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
