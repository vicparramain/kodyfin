plugins {
    id("com.android.application")
}

android {
    namespace = "com.kodyfin.home"
    compileSdk = 36

    defaultConfig {
        // Provisional name. Pure Kotlin/Java: no native code, so the one APK runs on the
        // Streamer's 32-bit (armeabi-v7a) userland as on any other ABI.
        applicationId = "com.kodyfin.home"
        minSdk = 26
        // Recent target: some Google TV 14 builds refuse old targets at install
        targetSdk = 36
        versionCode = 12
        versionName = "0.9.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloaded over adb, never published: the debug key lets a debug build update it
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    testImplementation("junit:junit:4.13.2")
    // The real org.json for JVM tests (android.jar only has stubs)
    testImplementation("org.json:json:20260814")
}

// The live check against the real Jellyfin (LiveServerTest) reads JELLYFIN_* from a .env file
// whose path comes as -PkodyfinEnv=...; without it that test is skipped. Nothing is printed.
tasks.withType<Test>().configureEach {
    val env = providers.gradleProperty("kodyfinEnv").orNull
    if (env != null) systemProperty("kodyfin.env", env)
    // A live run must reach the network every time, not come from the build cache
    outputs.upToDateWhen { env == null }
}
