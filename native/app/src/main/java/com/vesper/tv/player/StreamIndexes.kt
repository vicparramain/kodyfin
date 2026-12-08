package com.vesper.tv.player

import java.util.Locale

/**
 * Jellyfin's stream indexes for the tracks Media3 plays: the playback reports' AudioStreamIndex and SubtitleStreamIndex,
 * which Jellyfin keeps as the household's last choice for the title and which other apps then start with, so a wrong
 * one is worse than none. The Audio y subtítulos panel lists Media3's own tracks and never needed them.
 *
 * Media3 names a file's track groups by their place in the file ("0", "1"...; "0:1" once merged with side-loaded files,
 * whose tracks are no stream of the file's), and Jellyfin's embedded streams carry ffprobe's index, in the file's order
 * too. But Media3 leaves out a track whose format it does not know, so the two lists are walked together: each of
 * Media3's tracks takes the next of Jellyfin's that could be it, its language and its format's family agreeing (or one
 * of them unknown). A track nothing fits says null: Jellyfin then forgets the choice rather than keep a wrong one.
 */
object StreamIndexes {
    /** A track of the file as Jellyfin lists it: its index, its language code and title, its codec ("eac3", "subrip", "PGSSUB"). */
    data class ServerTrack(val index: Int, val language: String?, val title: String?, val codec: String?)

    /** A track as Media3 holds it: its place among the file's tracks, its language, label, MIME type and codecs. */
    data class PlayerTrack(val order: Int, val language: String?, val label: String?, val mime: String?, val codecs: String?)

    /** The place in its file of a Media3 track group, by its id; null for a side-loaded file's or an id of another shape. */
    fun orderOf(groupId: String): Int? {
        if (groupId.substringBefore(':', "0") != "0") return null
        return groupId.substringAfterLast(':').toIntOrNull()
    }

    /** Jellyfin's index of each of [player]'s tracks (one kind of track), by their order; a track no stream fits is left out. */
    fun align(server: List<ServerTrack>, player: List<PlayerTrack>): Map<Int, Int> {
        val streams = server.filter { it.codec?.lowercase(Locale.ROOT)?.trim() !in UNLISTED }.sortedBy { it.index }
        val found = HashMap<Int, Int>()
        var next = 0
        for (track in player.sortedBy { it.order }) {
            val at = (next until streams.size).firstOrNull { fits(streams[it], track) } ?: continue
            found[track.order] = streams[at].index
            next = at + 1
        }
        return found
    }

    /**
     * What a report says of one kind of track: Jellyfin's index of [selected] (a place in the file, as [orderOf] reads
     * it), -1 when none plays (subtitles off), null when it cannot be told.
     */
    fun reported(server: List<ServerTrack>, player: List<PlayerTrack>, selected: Int?, anySelected: Boolean): Int? {
        if (!anySelected) return -1
        return selected?.let { align(server, player)[it] }
    }

    private fun fits(stream: ServerTrack, track: PlayerTrack): Boolean {
        val heard = TrackRules.language(TrackInfo(stream.language, stream.title))
        val played = TrackRules.language(TrackInfo(track.language, track.label))
        if (heard != null && played != null && heard != played) return false
        val family = serverFamily(stream.codec)
        val format = playerFamily(track.mime, track.codecs)
        return family == null || format == null || family == format
    }

    /** A codec's family as Jellyfin names it (ffprobe's names, PGSSUB and DVDSUB in capitals). */
    internal fun serverFamily(codec: String?): String? {
        val name = codec?.lowercase(Locale.ROOT)?.trim() ?: return null
        return when {
            name.startsWith("pcm") -> "pcm"
            else -> SERVER[name]
        }
    }

    /** A Media3 format's family: its MIME type, or what it was before Media3 parsed it as it read (x-media3-cues). */
    internal fun playerFamily(mime: String?, codecs: String?): String? {
        val type = if (mime == CUES) codecs else mime
        return PLAYER[type?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()]
    }

    private const val CUES = "application/x-media3-cues"

    /** Streams Media3's extractors never list (teletext, Blu-ray's text subtitles, Kate): no track of Media3's is one. */
    private val UNLISTED = setOf("dvb_teletext", "hdmv_text_subtitle", "kate")

    private val SERVER = mapOf(
        "ac3" to "ac3", "eac3" to "eac3", "dts" to "dts", "dca" to "dts", "truehd" to "truehd", "mlp" to "truehd",
        "aac" to "aac", "flac" to "flac", "opus" to "opus", "vorbis" to "vorbis", "mp3" to "mp3", "mp2" to "mp2",
        "alac" to "alac",
        "subrip" to "srt", "srt" to "srt", "ass" to "ass", "ssa" to "ass", "pgssub" to "pgs", "hdmv_pgs_subtitle" to "pgs",
        "pgs" to "pgs", "dvdsub" to "vobsub", "dvd_subtitle" to "vobsub", "vobsub" to "vobsub", "dvbsub" to "dvb",
        "dvb_subtitle" to "dvb", "webvtt" to "vtt", "vtt" to "vtt", "mov_text" to "tx3g",
    )

    private val PLAYER = mapOf(
        "audio/ac3" to "ac3", "audio/eac3" to "eac3", "audio/eac3-joc" to "eac3", "audio/vnd.dts" to "dts",
        "audio/vnd.dts.hd" to "dts", "audio/vnd.dts.uhd" to "dts", "audio/true-hd" to "truehd", "audio/mp4a-latm" to "aac",
        "audio/aac" to "aac", "audio/flac" to "flac", "audio/opus" to "opus", "audio/vorbis" to "vorbis", "audio/mpeg" to "mp3",
        "audio/mpeg-l2" to "mp2", "audio/alac" to "alac", "audio/raw" to "pcm",
        "application/x-subrip" to "srt", "text/x-ssa" to "ass", "application/pgs" to "pgs", "application/vobsub" to "vobsub",
        "application/dvbsubs" to "dvb", "text/vtt" to "vtt", "application/x-quicktime-tx3g" to "tx3g",
    )
}
