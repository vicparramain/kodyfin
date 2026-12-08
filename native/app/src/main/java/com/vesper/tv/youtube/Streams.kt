package com.vesper.tv.youtube

/**
 * One of a YouTube video's streams as NewPipe Extractor gives it, reduced to what the choice reads: its address, its
 * container and codec, a picture's size and rate, a sound's language and kind. Pure, so the choice is tested.
 */
data class StreamFmt(
    val url: String,
    val itag: Int,
    /** "video/mp4", "video/webm", "audio/mp4", "audio/webm". */
    val mime: String,
    /** "avc1.640028", "vp9", "av01.0.08M.08", "mp4a.40.2", "opus". */
    val codec: String,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val bitrate: Int = 0,
    /** A sound's language ("es", "en"), null when YouTube names none (one track only). */
    val language: String? = null,
    val kind: AudioKind = AudioKind.UNKNOWN,
)

/** What a sound track of a video is, as YouTube says: the original voices, a dub, a description for the blind. */
enum class AudioKind { ORIGINAL, DUBBED, DESCRIPTIVE, SECONDARY, UNKNOWN }

/** A video's streams chosen for Media3: a picture (none for music) and its sound, merged in the player. */
data class Chosen(val video: StreamFmt?, val audio: StreamFmt, val title: String, val seconds: Long)

/**
 * Which of a video's streams Vesper plays (the household's choice: the highest quality the Streamer plays well).
 *
 * - **Picture:** the tallest up to 1080 lines (a trailer gains nothing from 4K on the Streamer's 1080 UI, and a 4K
 *   stream costs the network five times as much), at most 60 frames a second; at the same height VP9 first where the
 *   device has a decoder for it (YouTube's VP9 carries more detail than its H.264 at one size), then H.264. Never AV1:
 *   the MediaTek decoder is untried with these files. Ties go to the higher bitrate.
 * - **Sound:** a track in [language] first (a Spanish dub of the video, where YouTube has one), then the original,
 *   never the one that describes the picture; Opus before AAC at about the same bitrate (both decoded on the device),
 *   the higher bitrate first.
 */
object StreamPick {
    const val MAX_HEIGHT = 1080
    const val MIN_HEIGHT = 360

    fun video(formats: List<StreamFmt>, vp9: Boolean, maxHeight: Int = MAX_HEIGHT): StreamFmt? {
        val usable = formats.filter { it.mime.startsWith("video/") && it.height in 1..maxHeight && it.fps <= 60 && codecRank(it, vp9) >= 0 }
        if (usable.isEmpty()) return null
        return usable.sortedWith(compareByDescending<StreamFmt> { it.height }
            .thenByDescending { codecRank(it, vp9) }
            .thenByDescending { it.fps }
            .thenByDescending { it.bitrate }).first()
    }

    /** 2 for VP9 where the device decodes it, 1 for H.264, -1 for what is never played here (AV1, others). */
    private fun codecRank(format: StreamFmt, vp9: Boolean): Int {
        val codec = format.codec.lowercase()
        return when {
            codec.startsWith("vp9") || codec.startsWith("vp09") -> if (vp9) 2 else -1
            codec.startsWith("avc1") || codec.startsWith("avc3") -> 1
            else -> -1
        }
    }

    fun audio(formats: List<StreamFmt>, language: String? = "es"): StreamFmt? {
        val usable = formats.filter { it.mime.startsWith("audio/") && it.kind != AudioKind.DESCRIPTIVE && audioRank(it) >= 0 }
        if (usable.isEmpty()) return null
        val wanted = language?.lowercase()
        val dubbed = if (wanted == null) emptyList() else usable.filter { it.language?.lowercase()?.substringBefore('-') == wanted }
        val original = usable.filter { it.kind == AudioKind.ORIGINAL || it.kind == AudioKind.UNKNOWN }
        val pool = dubbed.ifEmpty { original.ifEmpty { usable } }
        return pool.sortedWith(compareByDescending<StreamFmt> { it.bitrate / 32_000 }.thenByDescending { audioRank(it) }).first()
    }

    /** 1 for Opus, 0 for AAC, -1 for what is not played here. */
    private fun audioRank(format: StreamFmt): Int {
        val codec = format.codec.lowercase()
        return when {
            codec == "opus" || format.mime == "audio/webm" -> 1
            codec.startsWith("mp4a") || format.mime == "audio/mp4" -> 0
            else -> -1
        }
    }
}

/** A YouTube video's id from the links Jellyfin and TMDb keep (watch?v=, youtu.be/, embed/, shorts/), else null. */
object YouTubeIds {
    private val ID = Regex("[A-Za-z0-9_-]{11}")

    fun of(link: String?): String? {
        val text = link?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (ID.matches(text)) return text
        val lower = text.lowercase()
        if ("youtube.com" !in lower && "youtu.be" !in lower && "youtube-nocookie.com" !in lower) return null
        val candidates = buildList {
            Regex("[?&]v=([A-Za-z0-9_-]{11})").find(text)?.let { add(it.groupValues[1]) }
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})").find(text)?.let { add(it.groupValues[1]) }
            Regex("/(?:embed|shorts|v|live)/([A-Za-z0-9_-]{11})").find(text)?.let { add(it.groupValues[1]) }
        }
        return candidates.firstOrNull()
    }
}
