plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.vesper.tv"
    // Coil 3.6 asks for 37 and Compose 1.13 for 37.1 (the portable SDK has platforms/android-37.2)
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        // Vesper: the launcher, Jellyfin client and player that will replace Kodi's Kodyfin and
        // Google TV's home. This is step 0, the spike: it lives beside Kodi and the companion.
        applicationId = "com.vesper.tv"
        // RenderEffect and Surface.setFrameRate's change strategy: Android 12. The Streamer runs 14.
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-spike"
        // The Streamer's userland is 32-bit: libass and FFmpeg ship only their armeabi-v7a copies
        ndk {
            abiFilters += listOf("armeabi-v7a")
        }
    }

    buildTypes {
        release {
            // What the TV measures: R8 as the real app would ship, not debuggable
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloaded over adb, never published: the computer's debug key
            signingConfig = signingConfigs.getByName("debug")
        }
        // The same without R8: nothing on the PC can run the app, so a minified build that misbehaves
        // on the TV has this one to fall back on (tools/tvspike.py install --variant plain)
        create("plain") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

dependencies {
    // Versions as jellyfin-androidtv ships them together (December 2026): Media3 1.11.1 with
    // Jellyfin's FFmpeg decoder 1.9.0+1 and libass's ass-media 0.5.1. The SDK is 1.9.4, the first
    // made for the server's API 12.4.0.
    val media3 = "1.11.1"
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    implementation("org.jellyfin.sdk:jellyfin-core:1.9.4")

    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // Live TV's risk check: Pluto TV's stitched HLS (the coordinator's addition, 7 December 2026)
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("io.github.peerless2012:ass-media:0.5.1")
    // ass-media's own types (AssRender, AssTrack) at compile time, not only at run time
    implementation("io.github.peerless2012:ass-kt:0.5.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}
