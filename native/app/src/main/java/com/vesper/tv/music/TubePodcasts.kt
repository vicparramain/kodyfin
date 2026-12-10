package com.vesper.tv.music

import android.content.Context
import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * YouTube's pódcasts as YouTube Music lists them (the household's wish of 10 December 2026: "suelo escucharlos y verlos
 * en YouTube", where Apple's chart for Spain interested them little): a show is a YouTube playlist, its page
 * MPSP<playlist>; an episode is a video of it (MUSIC_VIDEO_TYPE_PODCAST_EPISODE), heard as a song is (SongStreams) or
 * watched. Asked through Música's InnerTube, so where Música is signed in they are the household's: YouTube's
 * suggestions from what they watch, the shows their library keeps, how far they got along an episode. Nothing is written
 * to the account. The readers are pure, tested on invented answers of the shapes YouTube Music gave on 10 December 2026.
 */
object TubePodcasts {
    /** A YouTube show among Vesper's podcasts: "yt:" and its playlist, apart from Apple's ids (digits alone). */
    const val PREFIX = "yt:"
    private const val SHOW_PAGE = "MPSP"
    private const val EPISODE_PAGE = "MPED"

    /**
     * YouTube Music's Pódcasts (Explorar › Pódcasts): its rows, the household's where Música is signed in, else anyone's
     * in Spain ([pageOf]).
     */
    const val PAGE = "FEmusic_non_music_audio"
    /** The shows the account's library keeps, and the new episodes of the shows it follows (signed in). */
    const val LIBRARY = "FEmusic_library_non_music_audio_list"
    const val NEW_EPISODES = "VLRDPN"

    /** YouTube Music's search chips for shows and for episodes (December 2026). */
    const val SEARCH_SHOWS = "EgWKAQJQAWoQEAQQEBADEAkQBRAKEBUQEQ%3D%3D"
    const val SEARCH_EPISODES = "EgWKAQJIAWoQEAQQEBADEAkQBRAKEBUQEQ%3D%3D"

    private const val SHOW_TYPE = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
    private const val EPISODE_TYPE = "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE"
    private const val EPISODE_VIDEO = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"

    /** The clock and the zone the days are read in ("hace 2 d", "22 ago"): the device's; the tests set their own. */
    @Volatile internal var now: () -> Long = System::currentTimeMillis
    @Volatile internal var zone: () -> ZoneId = ZoneId::systemDefault

    /** A show's page for [podcast] (one of YouTube's). */
    fun page(podcast: Podcast): String? = podcast.playlist?.let { SHOW_PAGE + it }

    /** The playlist a show's page names; null for any other page. */
    fun playlistOf(browseId: String?): String? =
        browseId?.takeIf { it.startsWith(SHOW_PAGE) && it.length > SHOW_PAGE.length + 2 }?.substring(SHOW_PAGE.length)

    /** A show as Vesper holds it: its playlist, its name, who makes it, its square artwork; null for another page. */
    fun show(browseId: String?, title: String, author: String, cover: String?): Podcast? {
        val playlist = playlistOf(browseId) ?: return null
        val name = title.trim().takeIf { it.isNotEmpty() } ?: return null
        return Podcast(PREFIX + playlist, name, author.trim(), cover, feed = "", playlist = playlist)
    }

    /**
     * Who makes a show, from a card's line: "Pódcast • Xataka" (a search's, its kind first) or the channel's name alone;
     * the kind and counts left out.
     */
    fun authorOf(line: String): String = line.split(" • ").map { it.trim() }
        .firstOrNull { it.isNotEmpty() && it.lowercase() !in KIND_WORDS && !it.first().isDigit() }.orEmpty()

    private val KIND_WORDS = setOf("pódcast", "podcast", "programa", "show")

    /** Whether a page type, or a page's id, is a show's. */
    internal fun isShow(pageType: String?, browseId: String?): Boolean =
        pageType == SHOW_TYPE || (pageType == null && browseId?.startsWith(SHOW_PAGE) == true)

    /** Whether a list item (a search's, a list's) is an episode: its name links an episode's page, or it plays as one. */
    internal fun isEpisode(item: JSONObject): Boolean {
        val first = MusicParse.obj(item, "flexColumns", 0, "musicResponsiveListItemFlexColumnRenderer", "text", "runs", 0,
            "navigationEndpoint")
        val page = MusicParse.str(first, "browseEndpoint", "browseId")
        val play = MusicParse.obj(item, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
            "playNavigationEndpoint", "watchEndpoint")
        return MusicParse.pageType(first) == EPISODE_TYPE || page?.startsWith(EPISODE_PAGE) == true || videoType(play) == EPISODE_VIDEO
    }

    /** Whether a watch endpoint plays an episode. */
    internal fun playsEpisode(endpoint: JSONObject?): Boolean = videoType(endpoint?.optJSONObject("watchEndpoint") ?: endpoint) == EPISODE_VIDEO

    private fun videoType(watch: JSONObject?): String? =
        MusicParse.str(watch, "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType")

    /** The show a line names (a run that links a show's page): its name and playlist, no more. */
    private fun showOfRuns(line: JSONObject?): Podcast? {
        val runs = line?.optJSONArray("runs") ?: return null
        for (index in 0 until runs.length()) {
            val run = runs.optJSONObject(index) ?: continue
            val endpoint = run.optJSONObject("navigationEndpoint") ?: continue
            val browse = MusicParse.str(endpoint, "browseEndpoint", "browseId")
            if (isShow(MusicParse.pageType(endpoint), browse)) show(browse, run.optString("text"), "", null)?.let { return it }
        }
        return null
    }

    /**
     * An episode of a row or of a show's page (musicMultiRowListItemRenderer): its video, its name, its day, its length,
     * its notes, its picture and how far the account got along it; its show [show] (its page's) or the one its second
     * line names. Null for one still to come (a premiere, "Programado para el 10 dic, 13:30") or with no show.
     */
    internal fun episodeRow(row: JSONObject, show: Podcast?): PodcastEpisode? {
        val videoId = MusicParse.str(row, "onTap", "watchEndpoint", "videoId")
            ?: MusicParse.str(row, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
                "playNavigationEndpoint", "watchEndpoint", "videoId") ?: return null
        val title = MusicParse.text(row.optJSONObject("title")).trim().takeIf { it.isNotEmpty() } ?: return null
        val podcast = show ?: showOfRuns(row.optJSONObject("secondTitle")) ?: return null
        val day = MusicParse.text(row.optJSONObject("subtitle")).split(" • ").last().trim()
        if (upcoming(day)) return null
        val progress = MusicParse.obj(row, "playbackProgress", "musicPlaybackProgressRenderer")
        val percent = progress?.optInt("playbackProgressPercentage", 0) ?: 0
        val summary = MusicParse.text(row.optJSONObject("description")).trim().take(PodcastFeeds.SUMMARY_CHARS)
        return PodcastEpisode(podcast, episode(videoId, title, publishedOf(day), lengthOf(MusicParse.text(progress?.optJSONObject("durationText"))),
            summary, wideCover(MusicParse.arr(row, "thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails")),
            percent.takeIf { it in 1..100 }?.let { it / 100f }))
    }

    /** An episode as a card (musicTwoRowItemRenderer): its video, its name, its picture and the show its line names. */
    internal fun episodeCard(item: JSONObject): PodcastEpisode? {
        val videoId = MusicParse.str(item, "navigationEndpoint", "watchEndpoint", "videoId") ?: return null
        val title = MusicParse.text(item.optJSONObject("title")).trim().takeIf { it.isNotEmpty() } ?: return null
        val podcast = showOfRuns(item.optJSONObject("subtitle")) ?: return null
        val parts = MusicParse.text(item.optJSONObject("subtitle")).split(" • ").map { it.trim() }
        if (parts.any(::upcoming)) return null
        val published = parts.firstNotNullOfOrNull { part -> publishedOf(part).takeIf { it > 0 } } ?: 0L
        return PodcastEpisode(podcast, episode(videoId, title, published, parts.firstNotNullOfOrNull(::lengthOf), "",
            wideCover(MusicParse.arr(item, "thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails")), null))
    }

    /**
     * An episode of a search or a list (musicResponsiveListItemRenderer): its name linking its page, and under it its day
     * and its show ("hace 1 d • <show>"). No length nor notes there: its show's page has them.
     */
    internal fun episodeItem(item: JSONObject): PodcastEpisode? {
        val columns = MusicParse.objects(item.optJSONArray("flexColumns"))
            .map { MusicParse.obj(it, "musicResponsiveListItemFlexColumnRenderer", "text") }
        val title = MusicParse.text(columns.firstOrNull()).trim().takeIf { it.isNotEmpty() } ?: return null
        val videoId = MusicParse.str(item, "playlistItemData", "videoId")
            ?: MusicParse.str(item, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
                "playNavigationEndpoint", "watchEndpoint", "videoId") ?: return null
        val lines = columns.drop(1)
        val podcast = lines.firstNotNullOfOrNull { showOfRuns(it) } ?: return null
        val parts = lines.flatMap { MusicParse.text(it).split(" • ") }.map { it.trim() }
        if (parts.any(::upcoming)) return null
        val published = parts.firstNotNullOfOrNull { part -> publishedOf(part).takeIf { it > 0 } } ?: 0L
        val seconds = parts.firstNotNullOfOrNull { lengthOf(it) ?: MusicParse.seconds(it) }
        return PodcastEpisode(podcast, episode(videoId, title, published, seconds, "",
            wideCover(MusicParse.arr(item, "thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails")), null))
    }

    private fun episode(videoId: String, title: String, published: Long, seconds: Int?, summary: String, cover: String?,
                        watched: Float?) =
        Episode(videoId, title, published, seconds, summary, cover, "${SongStreams.SCHEME}://$videoId", video = videoId, watched = watched)

    /** A video's picture for a wide card: the largest up to 900 wide (they come at 400, 800 and 853), else the largest. */
    internal fun wideCover(thumbnails: JSONArray?): String? {
        val all = MusicParse.objects(thumbnails).filter { it.optString("url").isNotEmpty() }
        val pick = all.filter { it.optInt("width", 0) in 1..900 }.maxByOrNull { it.optInt("width", 0) }
            ?: all.maxByOrNull { it.optInt("width", 0) }
        return pick?.optString("url")
    }

    /**
     * A show's page: the show as its header tells it ([podcast]'s parts where the header lacks one), its own words, its
     * episodes as the page lists them (the newest first) and the token for more of them.
     */
    fun showPage(podcast: Podcast, answer: JSONObject): PodcastFeed {
        val header = MusicParse.find(answer, "musicResponsiveHeaderRenderer")
        val title = MusicParse.text(header?.optJSONObject("title")).trim()
        val author = MusicParse.text(header?.optJSONObject("straplineTextOne")).trim()
        val cover = MusicParse.cover(MusicParse.arr(header, "thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
        val words = MusicParse.find(header, "musicDescriptionShelfRenderer")?.optJSONObject("description")
            ?.let(MusicParse::text)?.trim().orEmpty()
        val show = podcast.copy(title = title.ifEmpty { podcast.title }, author = author.ifEmpty { podcast.author }, cover = cover ?: podcast.cover)
        val shelf = MusicParse.find(answer, "musicShelfRenderer")
        return PodcastFeed(show.title, show.author, words.take(PodcastFeeds.SUMMARY_CHARS), show.cover,
            rows(shelf?.optJSONArray("contents"), show), shelf?.let(::shelfMore))
    }

    /** More of a show's episodes (a continuation's answer): its episodes, and the token for the next ones. */
    fun moreEpisodes(podcast: Podcast, answer: JSONObject): Pair<List<Episode>, String?> {
        val shelf = MusicParse.obj(answer, "continuationContents", "musicShelfContinuation")
        if (shelf != null) return rows(shelf.optJSONArray("contents"), podcast) to shelfMore(shelf)
        val appended = MusicParse.arr(answer, "onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
        return rows(appended, podcast) to appended?.let(MusicParse::more)
    }

    private fun rows(contents: JSONArray?, show: Podcast): List<Episode> = MusicParse.objects(contents)
        .mapNotNull { it.optJSONObject("musicMultiRowListItemRenderer") }
        .mapNotNull { episodeRow(it, show)?.episode }
        .distinctBy { it.id }

    /** A shelf's own token for more: its old continuations' next, or a continuation item at its end. */
    private fun shelfMore(shelf: JSONObject): String? =
        MusicParse.str(shelf, "continuations", 0, "nextContinuationData", "continuation")
            ?: MusicParse.objects(shelf.optJSONArray("contents")).lastOrNull()?.let { last ->
                MusicParse.str(last, "continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token")
            }

    // ----- days and lengths, as YouTube Music writes them in Spanish ---------------------------------------------

    /** A premiere still to come: "Programado para el 10 dic, 13:30" (or its English). */
    private fun upcoming(words: String): Boolean = words.startsWith("Programado", ignoreCase = true) ||
        words.startsWith("Scheduled", ignoreCase = true) || words.startsWith("Premiere", ignoreCase = true)

    private val AGO = Regex("^hace (\\d+) ?([a-záéíóúñ.]+)$")
    private val DAY = Regex("^(\\d{1,2}) ([a-z]{3,5})\\.?(?: (\\d{4}))?$")
    private val MONTHS = mapOf("ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "ago" to 8,
        "sept" to 9, "sep" to 9, "set" to 9, "oct" to 10, "nov" to 11, "dic" to 12)

    /**
     * When an episode came out, as its line says it: "hace 3 h", "hace 2 d", "hace 1 sem.", "22 ago" (this year, or the
     * last where that is still to come), "28 oct 2025"; 0 for anything else.
     */
    fun publishedOf(words: String): Long {
        val said = words.trim().lowercase()
        val now = now()
        AGO.matchEntire(said)?.let { match ->
            val count = match.groupValues[1].toLongOrNull() ?: return 0L
            val unit = match.groupValues[2].trimEnd('.')
            val ms = when {
                unit == "s" || unit.startsWith("seg") -> 1_000L
                unit.startsWith("min") -> 60_000L
                unit == "h" || unit.startsWith("hora") -> 3_600_000L
                unit == "d" || unit.startsWith("día") || unit.startsWith("dia") -> 86_400_000L
                unit.startsWith("sem") -> 7 * 86_400_000L
                unit.startsWith("mes") -> 30 * 86_400_000L
                unit.startsWith("a") -> 365 * 86_400_000L
                else -> return 0L
            }
            return now - count * ms
        }
        val match = DAY.matchEntire(said) ?: return 0L
        val day = match.groupValues[1].toInt()
        val month = MONTHS[match.groupValues[2]] ?: return 0L
        val zone = zone()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val year = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()
        val date = runCatching {
            if (year != null) LocalDate.of(year, month, day)
            else LocalDate.of(today.year, month, day).let { if (it.isAfter(today.plusDays(1))) it.minusYears(1) else it }
        }.getOrNull() ?: return 0L
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private val PART = Regex("(\\d+)\\s*(h|min|s)\\b")

    /** "1 h 13 min", "2 h", "24 min", "10 min 13 s" in seconds; null for anything else. */
    fun lengthOf(words: String): Int? {
        val said = words.replace("•", " ").trim()
        if (said.isEmpty() || !said.all { it.isDigit() || it.isWhitespace() || it in "hmins" }) return null
        val parts = PART.findAll(said).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf { part ->
            val count = part.groupValues[1].toInt()
            when (part.groupValues[2]) {
                "h" -> count * 3600
                "min" -> count * 60
                else -> count
            }
        }
    }

    // ----- asked --------------------------------------------------------------------------------------------------

    /**
     * Música's Pódcasts: the shows the account's library keeps and the podcasts followed in Vesper ([followed]) first as
     * Tus pódcasts, the new episodes of the shows it follows, then YouTube Music's own rows (its suggestions: shows and
     * episodes, by topic), each kept only with something Vesper can open. Signed out, YouTube Music's rows for anyone in
     * Spain. Asked at once; a row that does not come is left out, and none at all throws.
     */
    suspend fun tab(context: Context, followed: List<Podcast>, titles: Titles): List<Shelf> = coroutineScope {
        val tube = MusicHub.tube(context)
        val signed = MusicStore.load(context) != null
        val page = async { runCatching { MusicParse.home(pageOf(tube)) } }
        val library = async {
            if (!signed) emptyList() else runCatching { MusicParse.library(tube.browse(LIBRARY)).first.filterIsInstance<Podcast>() }
                .onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        }
        val fresh = async {
            if (!signed) emptyList() else runCatching { listEpisodes(tube.browse(NEW_EPISODES)) }
                .onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        }
        val answer = page.await()
        answer.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val yours = (followed + library.await()).distinctBy { it.id }
        val newest = fresh.await()
        val shelves = ArrayList<Shelf>()
        if (yours.isNotEmpty()) shelves += Shelf(titles.yours, yours)
        if (newest.isNotEmpty()) shelves += Shelf(titles.newest, newest)
        answer.getOrNull()?.shelves.orEmpty().forEach { shelf ->
            val open = shelf.items.filter { it is Podcast || it is PodcastEpisode }.distinctBy { it.key }
            if (open.isNotEmpty()) shelves += Shelf(shelf.title, open, shelf.subtitle)
        }
        if (answer.isFailure && shelves.isEmpty()) throw (answer.exceptionOrNull() ?: MusicException(0))
        Out.i("podcasts: youtube's, ${shelves.size} rows (${yours.size} yours, ${newest.size} new)")
        shelves
    }

    /** The names of Pódcasts' own rows, in the household's language. */
    data class Titles(val yours: String, val newest: String)

    /** The episodes of a list of them (the account's Episodios nuevos), each with its show. */
    internal fun listEpisodes(answer: JSONObject): List<PodcastEpisode> =
        MusicParse.shelves(answer).flatMap { it.items }.filterIsInstance<PodcastEpisode>().distinctBy { it.key }

    /**
     * The Pódcasts page: the account's, else anyone's in Spain where the account gets none (a 404: the household's, on
     * 10 December 2026), remembered for the process so the account is asked once.
     */
    internal suspend fun pageOf(tube: InnerTube): JSONObject {
        if (!accountHasNoPage) {
            try {
                return tube.browse(PAGE)
            } catch (e: MusicException) {
                if (e.code != 404) throw e
                accountHasNoPage = true
                Out.i("podcasts: the account has no pódcasts page, anyone's read")
            }
        }
        return tube.browseAsAnyone(PAGE)
    }

    /** Whether the account got a 404 for the page in this process (the tests set it back). */
    @Volatile internal var accountHasNoPage = false

    /** YouTube Music's suggested shows for Música's own Pódcasts row (Para ti's): the page's first row of shows. */
    suspend fun suggested(context: Context): List<Podcast> {
        val page = MusicParse.home(pageOf(MusicHub.tube(context)))
        return page.shelves.firstNotNullOfOrNull { shelf -> shelf.items.filterIsInstance<Podcast>().takeIf { it.size >= 4 } }.orEmpty()
    }

    /** A show's page read: its header and its first episodes, and the token for more. */
    suspend fun feed(context: Context, podcast: Podcast): PodcastFeed {
        val page = page(podcast) ?: throw IllegalArgumentException("not one of YouTube's")
        val started = System.currentTimeMillis()
        val feed = showPage(podcast, MusicHub.tube(context).browse(page))
        Out.i("podcasts: a youtube show of ${feed.episodes.size} episodes read in ${System.currentTimeMillis() - started} ms")
        return feed
    }

    /** More of a show's episodes after [feed]'s: the feed with them, and the token for the next ones. */
    suspend fun more(context: Context, podcast: Podcast, feed: PodcastFeed): PodcastFeed {
        val token = feed.more ?: return feed
        val (episodes, next) = moreEpisodes(podcast, MusicHub.tube(context).more(token))
        return feed.copy(episodes = (feed.episodes + episodes).distinctBy { it.id }, more = next)
    }

    /** Shows and episodes found for [words] (YouTube Music's own search chips), asked at once. */
    suspend fun search(context: Context, words: String): Pair<List<Podcast>, List<PodcastEpisode>> = coroutineScope {
        val tube = MusicHub.tube(context)
        fun ask(params: String) = async {
            runCatching { MusicParse.search(tube.search(words, params)) }.onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyList())
        }
        val shows = ask(SEARCH_SHOWS)
        val episodes = ask(SEARCH_EPISODES)
        shows.await().filterIsInstance<Podcast>() to episodes.await().filterIsInstance<PodcastEpisode>()
    }
}
