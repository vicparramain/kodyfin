package com.vesper.tv.music

import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** LRC's timed lines ("[01:23.45] words"), the format LRCLIB keeps synced lyrics in. Pure, tested. */
object Lrc {
    private val STAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")

    fun parse(text: String): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (raw in text.lines()) {
            val stamps = STAMP.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val words = raw.substring(stamps.last().range.last + 1).trim()
            for (stamp in stamps) {
                val (minutes, seconds, fraction) = stamp.destructured
                val ms = fraction.takeIf { it.isNotEmpty() }?.let { it.padEnd(3, '0').take(3).toLong() } ?: 0L
                lines += LyricLine(minutes.toLong() * 60_000 + seconds.toLong() * 1000 + ms, words)
            }
        }
        return lines.sortedBy { it.ms }
    }

    /** The line playing at [ms]: the last that started by then; -1 before the first. */
    fun at(lines: List<LyricLine>, ms: Long): Int {
        var found = -1
        for ((index, line) in lines.withIndex()) {
            if (line.ms in 0..ms) found = index else if (line.ms > ms) break
        }
        return found
    }
}

/**
 * A song's lyrics (the household's wish: synced where there are some): YouTube Music's own first, line by line in time
 * where it has them (its Android app's answer), else LRCLIB's synced lines by the song's name, artist, album and length
 * (lrclib.net's open API, read only), else YouTube Music's plain text, else LRCLIB's. Kept for the app's life by song.
 */
class MusicLyrics(private val http: OkHttpClient, private val tube: InnerTube) {
    private val kept = object : LinkedHashMap<String, Lyrics?>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics?>?) = size > 60
    }

    /** A song's lyrics as known, none included; null where they were never asked. */
    class Known(val lyrics: Lyrics?)

    fun cached(id: String): Known? {
        MusicTube.pending[id]?.let { return Known(it) }
        return synchronized(kept) { if (kept.containsKey(id)) Known(kept[id]) else null }
    }

    suspend fun of(song: Song, lyricsPage: String?): Lyrics? {
        synchronized(kept) { if (kept.containsKey(song.id)) return kept[song.id] }
        val youtubeTimed = lyricsPage?.let { page -> safely("youtube timed") { MusicParse.lyrics(tube.lyrics(page, timed = true)) } }
        val found = if (youtubeTimed?.synced == true) youtubeTimed else {
            val plain = youtubeTimed ?: lyricsPage?.let { page -> safely("youtube") { MusicParse.lyrics(tube.lyrics(page, timed = false)) } }
            val lrclib = safely("lrclib") { lrclib(song) }
            when {
                lrclib?.synced == true -> lrclib
                plain != null -> plain
                else -> lrclib
            }
        }
        synchronized(kept) { kept[song.id] = found }
        Out.i("music: lyrics ${if (found == null) "none" else if (found.synced) "synced" else "plain"}")
        return found
    }

    private suspend fun <T> safely(what: String, block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Out.i("music: $what lyrics failed (${e.javaClass.simpleName})")
        null
    }

    /** LRCLIB's lyrics for the song (its get, the length within its two seconds), else the closest its search finds. */
    private suspend fun lrclib(song: Song): Lyrics? = withContext(Dispatchers.IO) {
        val artist = song.artists.firstOrNull()?.name ?: return@withContext null
        val get = "$LRCLIB/api/get".toHttpUrl().newBuilder().addQueryParameter("track_name", song.title)
            .addQueryParameter("artist_name", artist).apply {
                song.album?.name?.let { addQueryParameter("album_name", it) }
                song.seconds?.let { addQueryParameter("duration", it.toString()) }
            }.build()
        ask(get)?.let { body -> LrcLibRead.one(JSONObject(body))?.let { return@withContext it } }
        val search = "$LRCLIB/api/search".toHttpUrl().newBuilder().addQueryParameter("track_name", song.title)
            .addQueryParameter("artist_name", artist).build()
        ask(search)?.let { body -> LrcLibRead.best(JSONArray(body), song.seconds) }
    }

    private fun ask(url: okhttp3.HttpUrl): String? {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            return if (response.isSuccessful) response.body?.string() else null
        }
    }

    companion object {
        const val LRCLIB = "https://lrclib.net"
        /** LRCLIB asks every client to name itself. */
        const val AGENT = "Vesper 0.0.1 (Android TV)"
    }
}

/** LRCLIB's answers as Vesper reads them. Pure, tested. */
object LrcLibRead {
    fun one(entry: JSONObject): Lyrics? {
        if (entry.optBoolean("instrumental")) return null
        val synced = entry.optString("syncedLyrics").takeIf { !entry.isNull("syncedLyrics") && it.isNotBlank() }
        if (synced != null) {
            val lines = Lrc.parse(synced)
            if (lines.isNotEmpty()) return Lyrics(lines, synced = true, source = SOURCE)
        }
        val plain = entry.optString("plainLyrics").takeIf { !entry.isNull("plainLyrics") && it.isNotBlank() } ?: return null
        return Lyrics(plain.lines().map { LyricLine(-1, it.trim()) }, synced = false, source = SOURCE)
    }

    /** Of a search's entries, the synced one nearest in length (within 3 s where the song's is known), else any. */
    fun best(entries: JSONArray, seconds: Int?): Lyrics? {
        val all = (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
        val near = if (seconds == null) all else all.filter { kotlin.math.abs(it.optDouble("duration", 0.0) - seconds) <= 3.0 }
        return near.sortedByDescending { !it.isNull("syncedLyrics") && it.optString("syncedLyrics").isNotBlank() }
            .firstNotNullOfOrNull(::one)
    }

    const val SOURCE = "LRCLIB"
}
