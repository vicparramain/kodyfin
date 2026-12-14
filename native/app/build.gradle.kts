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
        // NewPipe Extractor (youtube/) calls Java APIs newer than Android 12's (Stream.toList, java.nio's files): its
        // README asks for the desugared library with nio below minSdk 33
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // The screenshots (src/test/.../shots, -Pshots) draw with the app's own fonts, strings and drawables;
        // the other tests need none, and go without them as before
        unitTests.isIncludeAndroidResources = providers.gradleProperty("shots").isPresent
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
    // The SDK's own logging, named so VesperApp can turn it off in a release build (the SDK brings it at run time only)
    implementation("io.github.oshai:kotlin-logging:8.0.4")

    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // Live TV's risk check: Pluto TV's stitched HLS (the coordinator's addition, 7 December 2026)
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("io.github.peerless2012:ass-media:0.5.1")
    // ass-media's own types (AssRender, AssTrack) at compile time, not only at run time
    implementation("io.github.peerless2012:ass-kt:0.5.1")
    // Juegos: libretro's cores played inside Vesper (native/docs/retroarch.md's recommendation), with Lemuroid's front end.
    // GPL-3.0, as the cores it loads: Vesper is the household's own sideloaded build, never published
    implementation("com.github.Swordfish90:LibretroDroid:0.14.0")
    // A game sent from the phone as a .7z or .zip, opened on the TV (games/Unpack.kt): the household's own PS1 games come
    // as .7z (12 December 2026), which no core reads. Commons Compress 1.28.0 (Apache-2.0) reads 7z, XZ for Java 1.12
    // (BSD Zero Clause) its LZMA and LZMA2; java.util.zip the zips
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.12")
    // Vesper's own adb connection to the TV it runs on (apps/SelfAdb.kt): Cast's credentials back after a reboot
    // without Google TV (docs/launcher.md). mobile.dev's dadb 2.0.0 (June 2026), Apache-2.0, pure JVM: okio and the
    // Kotlin stdlib, no adb binary, no adb server; it logs nothing unless DADB_LOGGING=true is in the environment
    implementation("dev.mobile:dadb:2.0.0")
    // The same key over wireless debugging when the legacy port is gone after a reboot (apps/AdbTls.kt, docs/launcher.md):
    // ADB's pairing (SPAKE2 over TLS 1.3 and its RFC 5705 exporter) and its TLS connection. libadb-android 3.1.1 (JitPack),
    // App Manager's adb library: GPL-3.0-or-later OR Apache-2.0; its SPAKE2 (spake2-android 2.2.1, LGPL-3.0) BoringSSL's,
    // a 29 KB native library on armeabi-v7a; its HKDF and AES-GCM from BouncyCastle (MIT). Google's Conscrypt as a provider
    // of its own for that connection alone (never installed as the app's default): the exporter pairing needs, without
    // reaching the platform's hidden Conscrypt class. With them the release APK grew by 2.0 MB (Conscrypt's 1.8 MB library)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    // The self-signed certificate around Vesper's adb key that the TLS connection presents (BouncyCastle's PKIX, MIT),
    // the version libadb-android's own BouncyCastle has
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")

    // YouTube inside Vesper (youtube/, trailer/, music/; the household's choice of 8 December 2026): NewPipe Extractor
    // turns a video's id into its streams (GPL-3.0, NewPipe's own library, the most maintained of its kind: v0.27.1 of
    // 10 November 2026 asks YouTube as its visionOS app does, no poToken). Music plays in a MediaSessionService.
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("androidx.media3:media3-session:$media3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")

    // Seeing Vesper on the PC (docs/pc-shots.md): the app's own composables drawn on the JVM by Robolectric's
    // native graphics, with invented titles and painted pictures, captured to PNGs by Roborazzi
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.81.0")
}

// The screenshots render whole screens (seconds each): only `-Pshots` runs them, and then only them
// (tools/shots.py, docs/pc-shots.md). Their PNGs go to native/captures/shots, which git ignores.
// -Pshots.only=inicio,serie picks the suite's screens; -Pshots.screen=<name> with -Pshots.keys="down right*3"
// plays those keys on one screen instead; -Pshots.themes (mono, ember,mono or all) and .settle reach the tests as they are.
// -Pshots.cost with .screen and .keys times what composing costs after each key, piece by piece (shots/PaneCost.kt).
val shots = providers.gradleProperty("shots").isPresent
val shotCost = providers.gradleProperty("shots.cost").isPresent
val shotsDir = rootProject.layout.projectDirectory.dir("captures/shots").asFile.absolutePath
val shotOptions = listOf("themes", "settle", "screen", "keys")
    .associateWith { providers.gradleProperty("shots.$it").orNull }.filterValues { it != null }
val shotScreens = providers.gradleProperty("shots.only").orNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
tasks.withType<Test>().configureEach {
    if (shots) {
        filter {
            when {
                shotCost -> includeTestsMatching("com.vesper.tv.shots.PaneCost")
                "screen" in shotOptions -> includeTestsMatching("com.vesper.tv.shots.Keys")
                shotScreens != null -> shotScreens.forEach { includeTestsMatching("com.vesper.tv.shots.Suite.$it") }
                else -> includeTestsMatching("com.vesper.tv.shots.Suite")
            }
        }
        systemProperty("vesper.shots.dir", shotsDir)
        shotOptions.forEach { (name, value) -> systemProperty("vesper.shots.$name", value!!) }
        systemProperty("roborazzi.test.record", "true")
        // RenderNode-based drawing (Compose's graphics layers), as the device draws
        systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        maxHeapSize = "3g"
        testLogging { events("passed", "failed"); showStandardStreams = true }
        outputs.upToDateWhen { false }
    } else {
        exclude("com/vesper/tv/shots/**")
    }
}
