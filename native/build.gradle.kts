buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 compiles Kotlin itself (built-in Kotlin). Its own Kotlin (2.2) cannot read what the
        // Jellyfin SDK 1.9 and Compose 1.13 were built with, so the Kotlin on this classpath (2.5)
        // takes its place, as in jellyfin-androidtv.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
