package com.vesper.tv.anime

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The filler and recap marks of the anime the household follows (Kodyfin's fetch_filler, [Filler]), made in the daily
 * work, once a day: Fribb's map a week old at most, the series followed (a next episode within the year, or in Mi
 * lista) that it knows as anime, each one's episodes in one request, the lists of their MyAnimeList entries from Jikan
 * when due, and the marks file written whole. One request at a time, each after a pause and only while nobody presses a
 * key and nothing plays ([Quiet]). The player and its Episodios read the marks with no request ([marks]).
 */
object FillerKeeper {
    private const val MAP_FILE = "anime-map.tsv"
    private const val CACHE_FILE = "jikan.json"
    private const val MARKS_FILE = "filler-marks.json"
    /** Fribb's map is fetched again after a week. */
    private const val MAP_EVERY_MS = 7 * 86_400_000L
    /** A page every 1.5 s at most: Jikan allows 3 a second and 60 a minute. */
    private const val PAUSE_MS = 1_500L
    private const val AGENT = "vesper (Android TV)"

    /**
     * Makes the marks again when they are due (a day old, or a list Jikan did not give last time, within the hour).
     * Called by the daily work after its own part.
     */
    suspend fun step(context: Context, server: Server) {
        val now = System.currentTimeMillis() / 1000
        val marksFile = File(context.filesDir, MARKS_FILE)
        if (!Filler.marksDue(Filler.madeOf(read(marksFile)), now)) return
        val http = VesperApp.of(context).http
        val map = map(context, http) ?: return
        pause()
        val followed = server.followedSeries()
        val anime = followed.filter { map.isAnime(it.tvdb, it.tmdb) }
        val cacheFile = File(context.filesDir, CACHE_FILE)
        val cache = Filler.readCache(read(cacheFile))
        var jikan = 0
        var state = "ok"
        val series = LinkedHashMap<UUID, Filler.SeriesMarks>()
        val needed = LinkedHashSet<Int>()
        for (show in anime) {
            pause()
            val episodes = server.seriesEpisodes(show.id)
            val mals = map.malIds(show.tvdb, show.tmdb)
            needed += mals
            for (mal in mals) {
                if (state != "ok" || !Filler.due(cache[mal], now)) continue
                if (jikan >= Filler.MOST_REQUESTS) {
                    state = "partial"
                    continue
                }
                val (entry, asked) = Filler.fetch(mal, { url -> jikanPage(http, url) }, pace = {
                    pause()
                    false
                }, budget = Filler.MOST_REQUESTS - jikan, now = now)
                jikan += asked
                if (entry == null) {
                    state = "partial"
                    break
                }
                cache[mal] = Filler.kept(cache[mal], entry)
                if (entry.state == Filler.State.LIMITED) state = "limited"
                else if (entry.state == Filler.State.FAILED) state = "failed"
            }
            val lists = mals.mapNotNull { mal -> cache[mal]?.takeIf { it.aired != null }?.let { mal to it } }.toMap()
            series[show.id] = Filler.seriesMarks(episodes, map, show.tvdb, show.tmdb, lists, show.absolute)
        }
        cache.keys.retainAll(needed)
        write(cacheFile, Filler.writeCache(cache))
        // A list Jikan did not give, or that waits for the next run: the next look within the hour
        val retry = if (needed.any { Filler.due(cache[it], now + Filler.KEEP_FAILED) }) now + Filler.KEEP_FAILED else null
        write(marksFile, Filler.writeMarks(series, server.userId().toString(), now, retry))
        held = null
        Out.i("filler: ${followed.size} series followed, ${anime.size} anime, ${series.values.sumOf { it.marks.size }} marks " +
            "in ${series.values.sumOf { it.runs.size }} runs, $jikan Jikan pages ($state)")
    }

    @Volatile
    private var held: Pair<Long, Map<UUID, Filler.SeriesMarks>>? = null

    /**
     * A series' marks as the daily work made them (none before it did), read with no request. The marks are the
     * episodes', whoever follows the series, so any user's file serves.
     */
    fun marks(context: Context, series: UUID): Filler.SeriesMarks? {
        val file = File(context.filesDir, MARKS_FILE)
        val stamp = if (file.isFile) file.lastModified() else return null
        val all = held?.takeIf { it.first == stamp }?.second
            ?: Filler.readMarks(read(file), null).also { held = stamp to it }
        return all[series]
    }

    @Volatile
    private var mapHeld: Pair<Long, AnimeMap>? = null

    /**
     * Fribb's map as the daily work last fetched it, read with no request (the skips ask AniSkip by its MyAnimeList ids,
     * player/SegmentLookup.kt); null before the daily work has fetched one.
     */
    fun animeMap(context: Context): AnimeMap? {
        val file = File(context.filesDir, MAP_FILE)
        val stamp = if (file.isFile) file.lastModified() else return null
        mapHeld?.takeIf { it.first == stamp }?.let { return it.second }
        val map = read(file)?.let(AnimeMap::read)?.takeIf { it.size > 0 } ?: return null
        mapHeld = stamp to map
        return map
    }

    /** Fribb's map, fetched again once a week (the one kept stays when GitHub fails); null without one. */
    private suspend fun map(context: Context, http: OkHttpClient): AnimeMap? {
        val file = File(context.filesDir, MAP_FILE)
        val fresh = file.isFile && System.currentTimeMillis() - file.lastModified() < MAP_EVERY_MS
        if (!fresh) {
            pause()
            val rows = try {
                fribbRows(http)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.i("filler: Fribb's map failed (${failed.javaClass.simpleName})")
                null
            }
            if (!rows.isNullOrEmpty()) write(file, AnimeMap.write(rows))
        }
        return read(file)?.let(AnimeMap::read)?.takeIf { it.size > 0 }
    }

    /** Fribb's list read as it comes (about 40,000 entries), keeping only the series' rows ([AnimeMap.row]). */
    private suspend fun fribbRows(http: OkHttpClient): List<AnimeMap.Row> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(AnimeMap.SOURCE).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
            val body = response.body ?: throw IOException("no body")
            val rows = ArrayList<AnimeMap.Row>(8_000)
            JsonReader(body.charStream()).use { reader ->
                reader.beginArray()
                while (reader.hasNext()) entry(reader)?.let { rows += it }
                reader.endArray()
            }
            rows
        }
    }

    /** One entry of Fribb's list: the fields [AnimeMap.row] takes, the rest skipped. */
    private fun entry(reader: JsonReader): AnimeMap.Row? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var type: String? = null
        var mal: Int? = null
        var tvdb: Int? = null
        var tmdb: Int? = null
        var seasons: Map<String, Int?> = emptyMap()
        var offsets: Map<String, Int?> = emptyMap()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "type" -> type = text(reader)
                "mal_id" -> mal = number(reader)
                "tvdb_id" -> tvdb = number(reader)
                "themoviedb_id" -> tmdb = numbers(reader)["tv"]
                "season" -> seasons = numbers(reader)
                "episode_offset" -> offsets = numbers(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return AnimeMap.row(type, mal, tvdb, tmdb, seasons["tvdb"], seasons["tmdb"], offsets["tvdb"], offsets["tmdb"])
    }

    private fun text(reader: JsonReader): String? =
        if (reader.peek() == JsonToken.STRING) reader.nextString() else null.also { reader.skipValue() }

    private fun number(reader: JsonReader): Int? = when (reader.peek()) {
        JsonToken.NUMBER -> reader.nextString().toDoubleOrNull()?.toInt()
        JsonToken.STRING -> reader.nextString().trim().toIntOrNull()
        else -> null.also { reader.skipValue() }
    }

    /** An object of numbers ({"tvdb": 1, "tmdb": 2}); anything else, empty. */
    private fun numbers(reader: JsonReader): Map<String, Int?> {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return emptyMap()
        }
        val found = HashMap<String, Int?>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            found[name] = number(reader)
        }
        reader.endObject()
        return found
    }

    /** One page from Jikan: its status, and its body as JSON (null when it is not). Throws when Jikan cannot be reached. */
    private suspend fun jikanPage(http: OkHttpClient, url: String): Pair<Int, JSONObject?> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string()
            response.code to body?.let { runCatching { JSONObject(it) }.getOrNull() }
        }
    }

    private suspend fun pause() {
        Quiet.await()
        delay(PAUSE_MS)
        Quiet.await()
    }

    private fun read(file: File): String? = file.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    /** Whole or not at all: a new file takes the old one's place only once written. */
    private fun write(file: File, text: String) {
        val incoming = File(file.parentFile, file.name + ".new")
        incoming.writeText(text)
        if (!incoming.renameTo(file)) {
            file.delete()
            incoming.renameTo(file)
        }
    }
}
