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
        // JitPack publishes NewPipe Extractor and its JSON parser (YouTube's trailers and music: youtube/), LibretroDroid
        // (Juegos' emulator front end, Lemuroid's), and libadb-android with its SPAKE2 (Vesper's wireless-debugging
        // connection, apps/AdbTls.kt): only their groups come from there
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.teamnewpipe")
                includeGroup("com.github.TeamNewPipe")
                includeGroup("com.github.Swordfish90")
                includeGroup("com.github.MuntashirAkon")
                includeGroup("com.github.MuntashirAkon.spake2-java")
            }
        }
    }
}

rootProject.name = "vesper"
include(":app")
