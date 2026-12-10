package com.vesper.tv.music

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A podcast: one of Apple's directory (Apple Podcasts' public search, lookup and Spain's top chart: no key, no account),
 * its id there, its feed (HTTPS alone) and its genre as the directory names it in Spanish; or one of YouTube's
 * ([playlist], its show's playlist: [TubePodcasts]), its id "yt:" and that playlist, no feed. Its name, who makes it and its
 * artwork (Apple's any size asked, [PodcastArt]; YouTube's square one) either way. Música's Pódcasts, its page and Mi
 * lista hold it.
 */
data class Podcast(
    val id: String,
    override val title: String,
    val author: String,
    override val cover: String?,
    val feed: String,
    val genre: String? = null,
    val playlist: String? = null,
) : MusicItem {
    override val key get() = "podcast:$id"

    /** One of YouTube's: its episodes are videos, heard or watched. */
    val onYouTube: Boolean get() = playlist != null
}

/**
 * An episode as its podcast's feed gives it: its id there (its guid, else its sound's address), its name, when it came out
 * (ms since 1970, 0 where the feed gives no date), its length in seconds where the feed says it, what it is about as plain
 * text, its own picture (null: the podcast's), its sound's HTTPS address and its kind ("audio/mpeg"). One of YouTube's:
 * its id is its video's, which [video] names too (it can be watched), its sound "ytm://<video>" (a song's way,
 * SongStreams), its picture the video's (wide), and [watched] how far the account got along it on YouTube (0 to 1) where
 * YouTube says it.
 */
data class Episode(
    val id: String,
    val title: String,
    val published: Long,
    val seconds: Int?,
    val summary: String,
    val cover: String?,
    val audio: String,
    val type: String? = null,
    val video: String? = null,
    val watched: Float? = null,
)

/** The episode that plays, with its podcast (Sonando ahora, the capsule, the podcast's page). */
data class PlayingEpisode(val podcast: Podcast, val episode: Episode)

/**
 * An episode on a row of its own (YouTube's Episodios populares, a topic's row, Episodios nuevos, a search's Episodios),
 * with its podcast (from a row, only its name and playlist: its page tells the rest). OK hears it, as an episode of its
 * page does.
 */
data class PodcastEpisode(val podcast: Podcast, val episode: Episode) : MusicItem {
    override val key get() = "episode:${podcast.id}|${episode.id}"
    override val title get() = episode.title
    override val cover get() = episode.cover ?: podcast.cover
}

/**
 * A podcast's feed as read: its own name, author, what it is about, its picture, and its episodes newest first; a YouTube
 * show's page as read the same way, with the token for more of its episodes ([more]).
 */
data class PodcastFeed(val title: String?, val author: String?, val summary: String, val cover: String?, val episodes: List<Episode>,
                       val more: String? = null)

/**
 * Apple's podcast directory as Vesper asks it (9 December 2026, checked live, read only): Spain's top chart
 * (rss.marketingtools.apple.com: ids, names, makers, artwork and genre, no feed), the lookup by ids and the search
 * (itunes.apple.com: each podcast with its feed). Nothing in them is the household's: no key, no account, no cookie.
 */
object PodcastDirectory {
    /** How many of Spain's top podcasts the row shows, and how many a search brings. */
    const val TOP = 25
    const val SEARCH_LIMIT = 20

    fun chartUrl(count: Int = TOP): String = "https://rss.marketingtools.apple.com/api/v2/es/podcasts/top/$count/podcasts.json"

    fun lookupUrl(ids: List<String>): String =
        "https://itunes.apple.com/lookup?id=${ids.joinToString(",")}&country=ES&entity=podcast"

    fun searchUrl(words: String): String = "https://itunes.apple.com/search?media=podcast&entity=podcast&country=ES" +
        "&limit=$SEARCH_LIMIT&term=" + URLEncoder.encode(words.trim(), "UTF-8")

    /**
     * The chart's podcasts in its order: an id of digits, a name, who makes it, its artwork and its first genre. No feed:
     * [merge] takes each one's from the lookup.
     */
    fun chart(json: JSONObject): List<ChartEntry> {
        val results = json.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val o = results.optJSONObject(index) ?: return@mapNotNull null
            val id = o.value("id")?.takeIf { DIGITS.matches(it) } ?: return@mapNotNull null
            val name = o.value("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val genre = o.optJSONArray("genres")?.let(::firstGenre)
            ChartEntry(id, name, o.value("artistName")?.trim().orEmpty(), https(o.value("artworkUrl100")), genre)
        }.distinctBy { it.id }
    }

    /** A chart's line before its feed is known. */
    data class ChartEntry(val id: String, val title: String, val author: String, val cover: String?, val genre: String?)

    /**
     * The podcasts of a lookup's or a search's answer: those with an HTTPS feed alone (a feed by plain http, or none, can
     * never be read), each once.
     */
    fun results(json: JSONObject): List<Podcast> {
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val o = results.optJSONObject(index) ?: return@mapNotNull null
            val kind = o.value("kind")
            if (kind != null && kind != "podcast") return@mapNotNull null
            val id = (o.value("collectionId") ?: o.value("trackId"))?.takeIf { DIGITS.matches(it) } ?: return@mapNotNull null
            val name = (o.value("collectionName") ?: o.value("trackName"))?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val feed = https(o.value("feedUrl")) ?: return@mapNotNull null
            val genre = o.value("primaryGenreName")?.trim()?.takeIf { it.isNotEmpty() && it != GENERIC }
            Podcast(id, name, o.value("artistName")?.trim().orEmpty(),
                https(o.value("artworkUrl600")) ?: https(o.value("artworkUrl100")), feed, genre)
        }.distinctBy { it.id }
    }

    /** The chart in its order, each podcast as the lookup gave it (its genre the chart's where the lookup has none); one the lookup lacks is left out. */
    fun merge(chart: List<ChartEntry>, looked: List<Podcast>): List<Podcast> {
        val byId = looked.associateBy { it.id }
        return chart.mapNotNull { entry ->
            val found = byId[entry.id] ?: return@mapNotNull null
            found.copy(cover = found.cover ?: entry.cover, genre = found.genre ?: entry.genre)
        }
    }

    private fun firstGenre(genres: JSONArray): String? = (0 until genres.length())
        .mapNotNull { genres.optJSONObject(it)?.value("name")?.trim() }
        .firstOrNull { it.isNotEmpty() && it != GENERIC }

    /** The directory's genre of every podcast, which says nothing of one. */
    private const val GENERIC = "Podcasts"
    private val DIGITS = Regex("\\d{1,15}")
}

/** An address kept only where it is HTTPS. */
internal fun https(url: String?): String? = url?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length > 8 }

/** A value as text (a number too), or null where the key is missing or null (Android's org.json reads a null as "null"). */
private fun JSONObject.value(key: String): String? = if (!has(key) || isNull(key)) null else opt(key)?.toString()

/** Apple's podcast artwork (mzstatic.com): its address ends in its size ("…/600x600bb.jpg") and any square size is served. */
object PodcastArt {
    fun handles(url: String): Boolean = url.contains(".mzstatic.com/image/thumb/", ignoreCase = true) && SIZE.containsMatchIn(url)

    fun sized(url: String, side: Int): String = url.replace(SIZE, "${side.coerceIn(60, 1200)}x${side.coerceIn(60, 1200)}bb.jpg")

    private val SIZE = Regex("\\d{2,4}x\\d{2,4}bb\\.(?:jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE)
}

/** When an episode came out, as its line says it: today, yesterday, a day of this year, or a day of another. */
sealed interface EpisodeDay {
    data object Today : EpisodeDay
    data object Yesterday : EpisodeDay
    data class Day(val day: Int, val month: Int, val year: Int?) : EpisodeDay

    companion object {
        /** [published] (ms) seen from [now] in [zone]; null for no date, or one ahead of now by more than a day. */
        fun of(published: Long, now: Long, zone: ZoneId): EpisodeDay? {
            if (published <= 0L) return null
            val day = Instant.ofEpochMilli(published).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            if (day.isAfter(today.plusDays(1))) return null
            return when {
                day == today || day == today.plusDays(1) -> Today
                day == today.minusDays(1) -> Yesterday
                else -> Day(day.dayOfMonth, day.monthValue, day.year.takeIf { it != today.year })
            }
        }

        /** A day's start in [zone] (ms), for the shots and the tests. */
        internal fun start(year: Int, month: Int, day: Int, zone: ZoneId): Long =
            LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

/** A podcast as the device keeps it (Mi lista, the podcasts followed, the top chart): JSON both ways. */
internal object PodcastJson {
    fun write(podcast: Podcast): JSONObject = JSONObject().put("id", podcast.id).put("name", podcast.title)
        .put("author", podcast.author).put("feed", podcast.feed)
        .apply {
            podcast.cover?.let { put("cover", it) }
            podcast.genre?.let { put("genre", it) }
            podcast.playlist?.let { put("playlist", it) }
        }

    /** As [write] wrote it; null for anything else, or one of Apple's whose feed is not HTTPS. */
    fun read(o: JSONObject?): Podcast? {
        o ?: return null
        val id = o.value("id")?.takeIf { it.isNotEmpty() } ?: return null
        val name = o.value("name")?.takeIf { it.isNotEmpty() } ?: return null
        val genre = o.value("genre")?.takeIf { it.isNotEmpty() }
        // One of YouTube's: its playlist, and its id made of it
        o.value("playlist")?.takeIf { it.isNotEmpty() && id == TubePodcasts.PREFIX + it }?.let { playlist ->
            return Podcast(id, name, o.value("author").orEmpty(), https(o.value("cover")), "", genre, playlist)
        }
        val feed = https(o.value("feed")) ?: return null
        return Podcast(id, name, o.value("author").orEmpty(), https(o.value("cover")), feed, genre)
    }
}
