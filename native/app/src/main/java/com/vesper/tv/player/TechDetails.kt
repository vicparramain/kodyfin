package com.vesper.tv.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Detalles técnicos (Kodyfin's, from the player's Info): what the picture and the sound are as the TV plays them now, and
 * the screen's mode. Read from Media3's formats, its decoders and the audio track's encoding, never asked of Jellyfin: it
 * is where Dolby Vision, HDR10 and the soundbar's passthrough are checked.
 */
data class TechDetails(
    /** "3840 × 2160 · 23,976 fps" */
    val size: String?,
    /** "HEVC · Main 10" */
    val videoCodec: String?,
    /** The device's own decoder; false Android's software one, null none yet. */
    val hardware: Boolean?,
    val range: Range,
    /** Dolby Vision's profile (5, 7, 8), from the codecs' string. */
    val visionProfile: Int?,
    /** The screen's mode now: "3840 × 2160 · 23,976 Hz". */
    val screen: String?,
    /** "E-AC-3 Atmos · 5.1 · 48 kHz" */
    val audio: String?,
    /** The sound leaves encoded, for the soundbar to decode. */
    val passthrough: Boolean,
    /** How much is loaded ahead, in seconds. */
    val bufferSeconds: Int,
    /** Frames the TV could not show in time since playback started. */
    val dropped: Int,
) {
    enum class Range { SDR, HDR10, HLG, DOLBY_VISION }
}

/** The plain words of [TechDetails], from Media3's names: no Android in them, so the tests read them on the computer. */
object TechWords {
    fun size(width: Int, height: Int, fps: Float, locale: Locale): String =
        "$width × $height" + if (fps > 0f) " · ${number(fps, locale)} fps" else ""

    fun screen(width: Int, height: Int, hz: Float, locale: Locale): String = "$width × $height · ${number(hz, locale)} Hz"

    /** 23.976 as "23,976" in Spanish, 25 as "25", 59.94 as "59,94": three decimals at most, none when whole. */
    fun number(value: Float, locale: Locale): String = DecimalFormat("0.###", DecimalFormatSymbols(locale)).format(value.toDouble())

    fun videoCodec(mime: String?, codecs: String?): String? {
        val codec = codecs.orEmpty().lowercase(Locale.ROOT)
        return when (mime) {
            MimeTypes.VIDEO_H265 -> when {
                codec.startsWith("hvc1.2") || codec.startsWith("hev1.2") -> "HEVC · Main 10"
                codec.startsWith("hvc1.1") || codec.startsWith("hev1.1") -> "HEVC · Main"
                else -> "HEVC"
            }
            MimeTypes.VIDEO_DOLBY_VISION -> if (codec.startsWith("dva") || codec.startsWith("dav1")) "AV1" else "HEVC"
            MimeTypes.VIDEO_H264 -> "H.264"
            MimeTypes.VIDEO_AV1 -> "AV1"
            MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.VIDEO_VP8 -> "VP8"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.VIDEO_MP4V -> "MPEG-4"
            else -> mime?.substringAfter('/')?.uppercase(Locale.ROOT)
        }
    }

    /** What the picture's range is: Dolby Vision by its type or codecs, else HDR10 or HLG by its transfer. */
    fun range(mime: String?, codecs: String?, transfer: Int?): TechDetails.Range {
        val codec = codecs.orEmpty().lowercase(Locale.ROOT)
        return when {
            mime == MimeTypes.VIDEO_DOLBY_VISION || codec.startsWith("dvh") || codec.startsWith("dva") ||
                codec.startsWith("dav1") -> TechDetails.Range.DOLBY_VISION
            transfer == C.COLOR_TRANSFER_ST2084 -> TechDetails.Range.HDR10
            transfer == C.COLOR_TRANSFER_HLG -> TechDetails.Range.HLG
            else -> TechDetails.Range.SDR
        }
    }

    /** Dolby Vision's profile from its codecs ("dvhe.08.06" is 8), else null. */
    fun visionProfile(codecs: String?): Int? {
        val parts = codecs.orEmpty().lowercase(Locale.ROOT).split('.')
        if (parts.size < 2 || !(parts[0].startsWith("dvh") || parts[0].startsWith("dva") || parts[0].startsWith("dav1"))) return null
        return parts[1].toIntOrNull()
    }

    /** Android's software decoders by their names (c2.android, OMX.google): any other is the device's own. */
    fun hardware(decoder: String?): Boolean? {
        val name = decoder?.lowercase(Locale.ROOT) ?: return null
        return !(name.startsWith("c2.android.") || name.startsWith("omx.google.") || name.startsWith("c2.google."))
    }

    fun audioCodec(mime: String?): String? = when (mime) {
        MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3 Atmos"
        MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
        MimeTypes.AUDIO_AC3 -> "AC-3"
        MimeTypes.AUDIO_AC4 -> "AC-4"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
        MimeTypes.AUDIO_DTS_X -> "DTS:X"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_RAW -> "PCM"
        else -> mime?.substringAfter('/')?.uppercase(Locale.ROOT)
    }

    /** 1 mono, 2 stereo (the UI's words), 6 "5.1", 8 "7.1", else the count. */
    fun channels(count: Int, mono: String, stereo: String): String? = when (count) {
        NO_VALUE, 0 -> null
        1 -> mono
        2 -> stereo
        3 -> "2.1"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count ch"
    }

    /** 48000 as "48 kHz", 44100 as "44,1 kHz" in Spanish. */
    fun rate(hz: Int, locale: Locale): String? = if (hz <= 0) null else "${number(hz / 1000f, locale)} kHz"

    fun audio(mime: String?, channels: Int, rate: Int, locale: Locale, mono: String, stereo: String): String? =
        listOfNotNull(audioCodec(mime), channels(channels, mono, stereo), rate(rate, locale)).joinToString(" · ").ifEmpty { null }

    /** Media3's Format.NO_VALUE, kept here so the words need no Format. */
    private const val NO_VALUE = -1
}
