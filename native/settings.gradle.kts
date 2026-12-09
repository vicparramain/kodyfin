pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // LibretroDroid (Juegos' emulator front end, Lemuroid's), published on JitPack alone: only its group comes from there.
        // libadb-android and its SPAKE2 (Vesper's wireless-debugging connection, apps/AdbTls.kt) too: JitPack alone
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.Swordfish90")
                includeGroup("com.github.MuntashirAkon")
                includeGroup("com.github.MuntashirAkon.spake2-java")
            }
        }
    }
}

rootProject.name = "vesper"
include(":app")
