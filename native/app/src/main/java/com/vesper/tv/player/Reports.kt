package com.vesper.tv.player

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** What the Streamer says it can show: its modes, HDR, its decoders (once per player run). */
object DeviceReport {
    private val VIDEO_TYPES = setOf("video/hevc", "video/avc", "video/av01", "video/x-vnd.on2.vp9", "video/dolby-vision")
    private val AUDIO_TYPES = setOf("audio/eac3", "audio/eac3-joc", "audio/ac3", "audio/vnd.dts", "audio/vnd.dts.hd",
        "audio/true-hd", "audio/ac4")

    fun json(activity: Activity): JSONObject {
        val display = activity.display
        val manager = activity.getSystemService(DisplayManager::class.java)
        val out = JSONObject()
            .put("model", Build.MODEL).put("device", Build.DEVICE).put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT).put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        val metrics = activity.resources.displayMetrics
        out.put("ui", "${metrics.widthPixels}x${metrics.heightPixels}@${metrics.densityDpi}dpi")
        if (display != null) {
            out.put("mode", ModeInfo.of(display.mode).json())
            out.put("modes", JSONArray(display.supportedModes.map { ModeInfo.of(it).json() }))
            val hdr = if (Build.VERSION.SDK_INT >= 34) display.mode.supportedHdrTypes.toList()
            else @Suppress("DEPRECATION") display.hdrCapabilities?.supportedHdrTypes?.toList().orEmpty()
            out.put("hdr_types", JSONArray(hdr.map { hdrName(it) }))
            @Suppress("DEPRECATION")
            out.put("is_hdr", display.isHdr)
        }
        out.put("match_content_frame_rate", when (manager.matchContentFrameRateUserPreference) {
            DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER -> "never"
            DisplayManager.MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY -> "seamless only"
            DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS -> "always"
            else -> "unknown"
        })
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { out.put("hdr_conversion", manager.hdrConversionMode.conversionMode) }
        }
        val decoders = JSONObject()
        val tunneled = JSONArray()
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder) continue
            for (type in info.supportedTypes) {
                if (type.lowercase() in VIDEO_TYPES || type.lowercase() in AUDIO_TYPES) {
                    decoders.put(info.name, (decoders.optString(info.name).takeIf { it.isNotEmpty() }?.plus(",") ?: "") + type)
                }
                // The video decoders that play tunneled (Media3's tunneling needs one)
                if (type.lowercase() in VIDEO_TYPES && runCatching {
                        info.getCapabilitiesForType(type).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback)
                    }.getOrDefault(false)) tunneled.put("${info.name} $type")
            }
        }
        out.put("decoders", decoders)
        out.put("tunneled_decoders", tunneled)
        return out
    }

    /** Whether the display takes Dolby Vision (the household's Frame does not: HDR10, HLG, HDR10+). */
    fun dolbyVision(activity: Activity): Boolean {
        val display = activity.display ?: return false
        val types = if (Build.VERSION.SDK_INT >= 34) display.mode.supportedHdrTypes.toList()
        else @Suppress("DEPRECATION") display.hdrCapabilities?.supportedHdrTypes?.toList().orEmpty()
        return Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in types
    }

    fun hdrName(type: Int) = when (type) {
        1 -> "DolbyVision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "type$type"
    }
}

/** What the sound chain takes: the HDMI sink's encodings, Media3's passthrough verdicts, Android's. */
@OptIn(UnstableApi::class)
object AudioReport {
    private val FORMATS = listOf(
        "eac3-joc" to MimeTypes.AUDIO_E_AC3_JOC, "eac3" to MimeTypes.AUDIO_E_AC3, "ac3" to MimeTypes.AUDIO_AC3,
        "truehd" to MimeTypes.AUDIO_TRUEHD, "dts" to MimeTypes.AUDIO_DTS, "dts-hd" to MimeTypes.AUDIO_DTS_HD,
    )
    private val ENCODINGS = listOf(
        "eac3-joc" to AudioFormat.ENCODING_E_AC3_JOC, "eac3" to AudioFormat.ENCODING_E_AC3,
        "ac3" to AudioFormat.ENCODING_AC3, "truehd" to AudioFormat.ENCODING_DOLBY_TRUEHD,
        "dts" to AudioFormat.ENCODING_DTS, "dts-hd" to AudioFormat.ENCODING_DTS_HD,
    )

    fun json(context: Context): JSONObject {
        val manager = context.getSystemService(AudioManager::class.java)
        val out = JSONObject()
        out.put("outputs", JSONArray(manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { device ->
            JSONObject().put("type", deviceType(device.type)).put("name", device.productName?.toString() ?: "")
                .put("encodings", JSONArray(device.encodings.map { encodingName(it) }))
                .put("channels", JSONArray(device.channelCounts.toList()))
        }))
        val capabilities = AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        out.put("media3_passthrough", JSONObject().apply {
            for ((name, mime) in FORMATS) {
                val format = Format.Builder().setSampleMimeType(mime).setChannelCount(6).setSampleRate(48000).build()
                put(name, capabilities.isPassthroughPlaybackSupported(format, AudioAttributes.DEFAULT))
            }
        })
        out.put("media3_max_channels", capabilities.maxChannelCount)
        if (Build.VERSION.SDK_INT >= 33) {
            val attributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build()
            out.put("android_direct", JSONObject().apply {
                for ((name, encoding) in ENCODINGS) {
                    val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1).build()
                    put(name, AudioManager.getDirectPlaybackSupport(format, attributes))
                }
            })
        }
        out.put("surround_enabled", JSONObject().apply {
            for ((name, encoding) in ENCODINGS) runCatching { put(name, manager.isSurroundFormatEnabled(encoding)) }
        })
        return out
    }

    fun encodingName(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "pcm16"
        AudioFormat.ENCODING_PCM_FLOAT -> "pcmfloat"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "pcm24"
        AudioFormat.ENCODING_PCM_32BIT -> "pcm32"
        AudioFormat.ENCODING_AC3 -> "ac3"
        AudioFormat.ENCODING_E_AC3 -> "eac3"
        AudioFormat.ENCODING_E_AC3_JOC -> "eac3-joc"
        AudioFormat.ENCODING_DTS -> "dts"
        AudioFormat.ENCODING_DTS_HD -> "dts-hd"
        AudioFormat.ENCODING_DOLBY_TRUEHD -> "truehd"
        AudioFormat.ENCODING_DOLBY_MAT -> "mat"
        AudioFormat.ENCODING_AC4 -> "ac4"
        else -> "encoding$encoding"
    }

    private fun deviceType(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_HDMI -> "hdmi"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "hdmi-arc"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "hdmi-earc"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bluetooth"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "submix"
        AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
        AudioDeviceInfo.TYPE_IP -> "ip"
        AudioDeviceInfo.TYPE_BUS -> "bus"
        else -> "type$type"
    }
}
