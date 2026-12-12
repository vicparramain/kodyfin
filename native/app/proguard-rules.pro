# Components named in the manifest are kept by AAPT's rules. What else R8 must not rename or drop:

# ass-media reads two private fields of Media3's MatroskaExtractor by name (AssMatroskaExtractor)
-keepclassmembers class androidx.media3.extractor.mkv.MatroskaExtractor {
    ** extractorOutput;
    ** subtitleSample;
}

# FFmpeg's renderer and decoder: named in VesperRenderers, called back from JNI (the AAR keeps its
# native methods); kept whole so nothing reflective breaks on a device nobody can debug from here
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# libass: JNI on both sides (the AAR keeps its own classes); the media glue too
-keep class io.github.peerless2012.ass.** { *; }

# The Jellyfin SDK's models go through kotlinx.serialization; kept whole for the spike
-keep class org.jellyfin.sdk.model.** { *; }
-keep class org.jellyfin.sdk.api.** { *; }

# LibretroDroid: JNI both ways (its native code calls GLRetroView back by name) and lifecycle callbacks found by
# reflection (@OnLifecycleEvent): kept whole
-keep class com.swordfish.libretrodroid.** { *; }

# NewPipe Extractor (youtube/), as NewPipe's own app keeps it: Rhino runs YouTube's player code by reflection, the
# extractor's date patterns load by name, protobuf-lite reads its messages' fields by name
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
-dontwarn javax.annotation.**
-dontwarn com.google.re2j.**

-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# libadb-android (apps/AdbTls.kt), Vesper's adb by wireless debugging: its TLS context emptied by reflection after a key is
# forgotten (AdbTls.forget), and its pairing's SPAKE2. Both small: kept whole, so nothing reflective breaks on the TV.
# Conscrypt keeps its own classes (its AAR's rules); libadb-android finds it by name (org.conscrypt.OpenSSLProvider).
-keep class io.github.muntashirakon.adb.** { *; }
-keep class io.github.muntashirakon.crypto.** { *; }

# Commons Compress (games/Unpack.kt) reads 7z alone here: its optional codecs and their libraries (Brotli,
# Zstandard, Pack200's ASM, OSGi) are not in the app, and nothing reaches them.
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.objectweb.asm.**
-dontwarn org.osgi.**
