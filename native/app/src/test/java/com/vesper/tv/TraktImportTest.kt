package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.trakt.ImportIndex
import com.vesper.tv.trakt.ImportLibrary
import com.vesper.tv.trakt.JItem
import com.vesper.tv.trakt.Ledger
import com.vesper.tv.trakt.Mark
import com.vesper.tv.trakt.Tally
import com.vesper.tv.trakt.TraktIds
import com.vesper.tv.trakt.TraktImport
import com.vesper.tv.trakt.TraktLists
import com.vesper.tv.trakt.TraktRefs
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Trakt to Jellyfin (Kodyfin's test_traktimport): what an import marks, what it leaves and what waits for the server, against
 * a made-up library, index and Trakt account. Titles, ids and dates are invented.
 */
class TraktImportTest {
    private fun id(n: Int) = UUID(0L, n.toLong())

    /** The server's items and its series' episodes; counts the requests. */
    private class Library(items: List<JItem>, val seasons: MutableMap<UUID, List<JItem>>) : ImportLibrary {
        val byId = items.associateBy { it.id }.toMutableMap()
        var asked = 0

        override suspend fun items(ids: List<UUID>): List<JItem> {
            asked++
            return ids.mapNotNull(byId::get)
        }

        override suspend fun episodes(seriesId: UUID): List<JItem> {
            asked++
            return seasons[seriesId].orEmpty()
        }
    }

    /** The daily index: copies by TMDb id, and each series' newest arrival. */
    private class Index(
        val films: MutableMap<String, List<UUID>> = HashMap(),
        val series: MutableMap<String, List<UUID>> = HashMap(),
        val arrivals: MutableMap<UUID, String> = HashMap(),
    ) : ImportIndex {
        override fun byIds(kind: Kind, ids: TraktIds): List<UUID> =
            ids.tmdb?.let { (if (kind == Kind.MOVIE) films else series)[it] }.orEmpty()

        override fun newest(copies: List<UUID>): String = copies.mapNotNull(arrivals::get).maxOrNull().orEmpty()
    }

    private fun film(n: Int, tmdb: String, imdb: String? = null, played: Boolean = false) =
        JItem(id(n), JItem.Type.MOVIE, "Película $n", 2001, TraktIds(tmdb = tmdb, imdb = imdb), played = played)

    private fun ep(n: Int, series: JItem, season: Int, number: Int, tvdb: String? = null, played: Boolean = false, end: Int? = null) =
        JItem(id(n), JItem.Type.EPISODE, "Episodio $n", null, TraktIds(tvdb = tvdb), series.id, season, number, end, played)

    // Films: one with a watched copy beside it, one whose copy is another title, one watched already, one still to come
    private val a1 = film(101, "910001")
    private val a2 = film(102, "910001", played = true)
    private val b1 = film(103, "910002", imdb = "tt9100020")
    private val d1 = film(104, "910004", played = true)
    private val c1 = film(105, "910003")

    // A series numbered as it aired, an anime numbered absolutely, and one the server has not got yet
    private val s1 = JItem(id(200), JItem.Type.SERIES, "Serie inventada", 2010, TraktIds(tmdb = "920001"), displayOrder = "")
    private val e11 = ep(211, s1, 1, 1, "940011")
    private val e12 = ep(212, s1, 1, 2, "940012")
    private val e13 = ep(213, s1, 1, 3)
    private val e14 = ep(214, s1, 1, 4, "940014", played = true)
    private val e17 = ep(217, s1, 1, 7, "940017")
    private val t1 = JItem(id(300), JItem.Type.SERIES, "Anime inventado", 2015, TraktIds(tmdb = "920002"), displayOrder = "absolute")
    private val t11 = ep(311, t1, 1, 1, "960001")
    private val t12 = ep(312, t1, 1, 2)
    private val u1 = JItem(id(400), JItem.Type.SERIES, "Serie que llega", 2020, TraktIds(tmdb = "920003"), displayOrder = "")
    private val u11 = ep(411, u1, 1, 1, "970001")
    private val u12 = ep(412, u1, 1, 2, "970002")

    private val at = 1_790_000_000L

    private fun stamp(at: Long) = TraktRefs.stamp(at)

    private fun movie(trakt: Int, tmdb: Int, imdb: String? = null) = JSONObject().put("title", "Película $trakt").put("year", 2001)
        .put("ids", JSONObject().put("trakt", trakt).put("tmdb", tmdb).apply { imdb?.let { put("imdb", it) } })

    private fun watchedMovie(movie: JSONObject, at: Long) = JSONObject().put("last_watched_at", stamp(at)).put("movie", movie)

    private fun show(trakt: Int, tmdb: Int) = JSONObject().put("title", "Serie $trakt").put("year", 2010)
        .put("ids", JSONObject().put("trakt", trakt).put("tmdb", tmdb))

    private fun episode(trakt: Int, season: Int, number: Int, tvdb: Int) = JSONObject().put("season", season).put("number", number)
        .put("ids", JSONObject().put("trakt", trakt).put("tvdb", tvdb))

    private fun play(show: JSONObject, episode: JSONObject, at: Long) = JSONObject().put("watched_at", stamp(at)).put("action", "watch")
        .put("episode", episode).put("show", show)

    private fun watchedEpisode(episode: JSONObject, at: Long) = JSONObject().put("last_watched_at", stamp(at)).put("episode", episode)

    /** Trakt's watched episodes for these plays: by their own ids, without their show. */
    private fun watchedEpisodes(plays: List<JSONObject>) = JSONArray().apply {
        plays.forEach { put(watchedEpisode(it.getJSONObject("episode"), TraktRefs.epoch(it.getString("watched_at"))!!)) }
    }

    private val showS = show(501, 920001)
    private val showT = show(502, 920002)
    private val showU = show(503, 920003)

    private val movies = JSONArray()
        .put(watchedMovie(movie(601, 910001), at + 1))
        .put(watchedMovie(movie(602, 910002, "tt9999990"), at + 2))
        .put(watchedMovie(movie(603, 910003), at + 3))
        .put(watchedMovie(movie(604, 910004), at + 4))

    private val history = listOf(
        play(showS, episode(7011, 1, 1, 940011), at + 11),
        play(showS, episode(7012, 1, 2, 940012), at + 12),
        play(showS, episode(7013, 1, 3, 940013), at + 13),
        play(showS, episode(7014, 1, 4, 940014), at + 14),
        play(showS, episode(7019, 1, 9, 940019), at + 19),
        play(showT, episode(8001, 1, 1, 960001), at + 21),
        play(showT, episode(8002, 1, 2, 960002), at + 22),
        play(showU, episode(9001, 1, 1, 970001), at + 31),
        play(showU, episode(9002, 1, 2, 970002), at + 32),
    )

    /** One import: Trakt's history is [plays], all of it for null, else that episode's latest play; [asked] keeps what was asked. */
    private fun plan(lists: TraktLists?, seen: JSONObject?, library: Library, index: Index, plays: List<JSONObject>,
                     ledger: Ledger = Ledger(), asked: MutableList<String?> = mutableListOf()): Triple<List<Mark>, JSONObject, Tally> =
        runBlocking {
            TraktImport.plan(lists, seen, library, index, history = { traktId ->
                asked += traktId
                if (traktId == null) JSONArray(plays)
                else JSONArray(plays.filter { it.getJSONObject("episode").getJSONObject("ids").optString("trakt") == traktId }.take(1))
            }, ledger = ledger)
        }

    @Test
    fun importsMarkWhatTheServerSurelyHasAndKeepTheRestWaiting() {
        val library = Library(listOf(a1, a2, b1, d1, s1, t1), mutableMapOf(s1.id to listOf(e11, e12, e13, e14, e17), t1.id to listOf(t11, t12)))
        val index = Index(
            films = mutableMapOf("910001" to listOf(a1.id, a2.id), "910002" to listOf(b1.id), "910004" to listOf(d1.id)),
            series = mutableMapOf("920001" to listOf(s1.id), "920002" to listOf(t1.id)),
            arrivals = mutableMapOf(s1.id to "20261101"),
        )
        // The first import reads Trakt's whole history once
        val asked = mutableListOf<String?>()
        val (marks, snapshot, tally) = plan(TraktLists(movies, JSONArray(), watchedEpisodes(history)), null, library, index, history, asked = asked)
        assertEquals(listOf<String?>(null), asked)
        // The film's unwatched copy alone; episodes by their ids, the one without ids by its numbers; the anime by its ids only
        assertEquals(listOf(a1.id to "ids", e11.id to "ids", e12.id to "ids", e13.id to "numbers", t11.id to "ids"),
            marks.map { it.itemId to it.how })
        assertEquals(listOf(at + 1, at + 11, at + 12, at + 13, at + 21), marks.map { it.at })
        assertEquals(listOf("movie:tmdb:910001"), marks[0].keys)
        assertEquals(listOf("episode:tmdb:920001:1:3"), marks[3].keys)
        assertEquals(mapOf("marked" to 1, "marks" to 1, "played" to 1, "ambiguous" to 1, "missing" to 0, "absent" to 1), tally.films)
        assertEquals(mapOf("marked" to 4, "marks" to 4, "played" to 1, "ambiguous" to 1, "missing" to 1, "absent" to 2), tally.episodes)
        assertEquals("1 films to mark (1 marks), 1 played already, 1 ambiguous, 1 not on the server; " +
            "4 episodes to mark (4 marks), 1 played already, 1 ambiguous, 3 not on the server", tally.line())
        // What waits for the server: the film it lacks, the episodes it lacks or may have, the series it lacks; ids, numbers and dates alone
        assertTrue(TraktImport.waits(snapshot))
        val waiting = snapshot.getJSONObject("waiting")
        assertEquals(1, waiting.getJSONArray("films").length())
        assertEquals(setOf("501", "502", "503"), waiting.getJSONObject("shows").keyNames())
        assertEquals("20261101", waiting.getJSONObject("shows").getJSONObject("501").getString("arrival"))
        assertEquals(1, waiting.getJSONObject("shows").getJSONObject("501").getJSONArray("episodes").length())
        assertFalse(snapshot.toString().contains("Película") || snapshot.toString().contains("Serie"))
        assertEquals(at + 32, snapshot.getJSONObject("episodes").getLong("9002"))

        // Later: one new play, and one Vesper scrobbled itself (the ledger), which needs no look-up
        val later = history + listOf(play(showS, episode(7017, 1, 7, 940017), at + 41), play(showS, episode(7018, 1, 8, 940018), at + 42))
        val ledger = Ledger().apply { add(listOf("ep:tvdb:940018"), at + 40, at + 42) }
        asked.clear()
        library.asked = 0
        val (marks2, snapshot2, _) = plan(TraktLists(movies, JSONArray(), watchedEpisodes(later)), snapshot, library, index, later, ledger, asked)
        assertEquals(listOf<String?>("7017"), asked)
        assertEquals(listOf(e17.id to at + 41), marks2.map { it.itemId to it.at })
        // The series asked once for its items and once for its episodes; what waits with no news asked nothing
        assertEquals(2, library.asked)
        assertEquals(setOf("501", "502", "503"), snapshot2.getJSONObject("waiting").getJSONObject("shows").keyNames())
        assertEquals(1, snapshot2.getJSONObject("waiting").getJSONArray("films").length())

        // Trakt did not move, but the server got the film and the series it lacked
        index.films["910003"] = listOf(c1.id)
        index.series["920003"] = listOf(u1.id)
        index.arrivals[u1.id] = "20261205"
        library.byId[c1.id] = c1
        library.byId[u1.id] = u1
        library.seasons[u1.id] = listOf(u11, u12)
        asked.clear()
        val (marks3, snapshot3, _) = plan(null, snapshot2, library, index, later, asked = asked)
        assertEquals(listOf<String?>(), asked)
        assertEquals(listOf(c1.id to at + 3, u11.id to at + 31, u12.id to at + 32), marks3.map { it.itemId to it.at })
        assertEquals(setOf("501", "502"), snapshot3.getJSONObject("waiting").getJSONObject("shows").keyNames())
        assertEquals(0, snapshot3.getJSONObject("waiting").getJSONArray("films").length())
        assertTrue(snapshot3.getJSONObject("films").same(snapshot2.getJSONObject("films")))
        assertTrue(snapshot3.getJSONObject("episodes").same(snapshot2.getJSONObject("episodes")))
    }

    @Test
    fun aHundredEpisodesAreLookedUpAtATimeAndTheRestNextTime() {
        val library = Library(emptyList(), mutableMapOf())
        val index = Index()
        val watched = JSONArray((1..TraktImport.LOOKUPS + 1).map { n -> watchedEpisode(episode(10_000 + n, 1, n, 990_000 + n), at + n) })
        val seen = JSONObject().put("films", JSONObject()).put("episodes", JSONObject()).put("waiting", JSONObject())
        val asked = mutableListOf<String?>()
        val (_, snapshot, tally) = plan(TraktLists(JSONArray(), JSONArray(), watched), seen, library, index, emptyList(), asked = asked)
        assertEquals(1, tally.later)
        assertEquals(TraktImport.LOOKUPS, asked.size)
        // The latest first; the oldest waits for the next import, its snapshot as it was
        assertFalse("10001" in asked)
        assertEquals(0L, snapshot.getJSONObject("episodes").getLong("10001"))
        assertEquals(at + 2, snapshot.getJSONObject("episodes").getLong("10002"))
        asked.clear()
        val (_, _, again) = plan(TraktLists(JSONArray(), JSONArray(), watched), snapshot, library, index, emptyList(), asked = asked)
        assertEquals(listOf<String?>("10001"), asked)
        assertEquals(0, again.later)
    }

    @Test
    fun episodesGoByTheirIdsAndByNumbersOnlyWhereTheNumberingSurelyAgrees() {
        val series = JItem(id(500), JItem.Type.SERIES, "Serie", 2010, TraktIds(tmdb = "920005"), displayOrder = "")
        val double = ep(501, series, 1, 1, "980001", end = 2)
        val third = ep(503, series, 1, 3, "980003")
        val fourth = ep(504, series, 1, 4)
        val special = ep(507, series, 0, 1)
        fun watched(vararg places: Pair<Pair<Int, Int>, Int>) =
            places.associate { (place, tvdb) -> place to (JSONObject().put("ids", JSONObject().put("tvdb", tvdb)) to at) }
        // A double episode only when Trakt has both its halves watched
        val half = TraktImport.EpisodeMap(watched((1 to 1) to 980001, (1 to 3) to 980003), listOf(double, third, fourth), series)
        assertEquals(null to "ambiguous", half.find(1, 1))
        val whole = TraktImport.EpisodeMap(watched((1 to 1) to 980001, (1 to 2) to 980002, (1 to 3) to 980003),
            listOf(double, third, fourth), series)
        assertEquals(double to "ids", whole.find(1, 1))
        // The ids agree with the numbers: an episode without ids by its numbers; specials never
        val numbered = TraktImport.EpisodeMap(watched((1 to 3) to 980003, (1 to 4) to 980004), listOf(double, third, fourth, special), series)
        assertTrue(numbered.numbering)
        assertEquals(fourth to "numbers", numbered.find(1, 4))
        assertEquals(null to "missing", numbered.find(1, 6))
        assertEquals(null to "ambiguous", numbered.find(0, 1))
        // An episode the ids place elsewhere: no numbers at all
        val moved = ep(505, series, 1, 5, "980003")
        val disagree = TraktImport.EpisodeMap(watched((1 to 3) to 980003, (1 to 4) to 980004), listOf(double, moved, fourth), series)
        assertFalse(disagree.numbering)
        assertEquals(null to "ambiguous", disagree.find(1, 4))
        // Not numbered as it aired: by ids alone
        val absolute = TraktImport.EpisodeMap(watched((1 to 3) to 980003, (1 to 4) to 980004), listOf(third, fourth),
            series.copy(displayOrder = "absolute"))
        assertFalse(absolute.numbering)
        assertEquals(third to "ids", absolute.find(1, 3))
        assertEquals(null to "ambiguous", absolute.find(1, 4))
        // Two of the server's episodes with one id: which one is not sure
        val twice = TraktImport.EpisodeMap(watched((1 to 3) to 980003), listOf(third, ep(506, series, 1, 6, "980003")), series)
        assertEquals(null to "ambiguous", twice.find(1, 3))
    }
}
