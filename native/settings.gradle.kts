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
        // JitPack publishes NewPipe Extractor and its JSON parser (YouTube's trailers and music: youtube/) and LibretroDroid
        // (Juegos' emulator front end, Lemuroid's): only their groups come from there
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.teamnewpipe")
                includeGroup("com.github.TeamNewPipe")
                includeGroup("com.github.Swordfish90")
            }
        }
    }
}

rootProject.name = "vesper"
include(":app")
