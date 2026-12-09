package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.services.Ratings
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.trakt.JItem
import com.vesper.tv.trakt.Ledger
import com.vesper.tv.trakt.Scrobble
import com.vesper.tv.trakt.TraktIds
import com.vesper.tv.trakt.TraktRef
import com.vesper.tv.trakt.TraktRefs
import com.vesper.tv.trakt.TraktSync
import com.vesper.tv.trakt.TraktTitle
import com.vesper.tv.trakt.Watched
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/**
 * What Vesper tells Trakt and when, with no device and no network (Kodyfin's test_traktsync): the ids, what Trakt knows a
 * title by, the bodies, the dates, one play's scrobbles, the ledger, Trakt's watched lists, the catch-up's plays and the
 * ratings. Every title, id and date is invented.
 */
class TraktSyncTest {
    private fun id(n: Int) = UUID(0L, n.toLong())

    private val series = JItem(id(1), JItem.Type.SERIES, "Serie inventada", 2010, TraktIds(tmdb = "920001", tvdb = "930001"), displayOrder = "")
    private val anime = JItem(id(2), JItem.Type.SERIES, "Anime inventado", 2015, TraktIds(tmdb = "920002"), displayOrder = "absolute")

    private fun film(n: Int, ids: TraktIds, played: Boolean = true, at: Long? = 1_000L) =
        JItem(id(n), JItem.Type.MOVIE, "Película $n", 2001, ids, played = played, lastPlayed = at)

    private fun episode(n: Int, show: JItem, season: Int?, number: Int?, ids: TraktIds = TraktIds(), at: Long? = 1_000L, end: Int? = null) =
        JItem(id(n), JItem.Type.EPISODE, "Episodio $n", null, ids, show.id, season, number, end, true, at)

    private fun epoch(text: String) = Instant.parse(text).epochSecond

    @Test
    fun idsAreKeptAsTheMatchingComparesThem() {
        assertEquals("910001", TraktIds.clean("tmdb", 910001))
        assertEquals("910001", TraktIds.clean("tmdb", " 910001 "))
        assertNull(TraktIds.clean("tmdb", 0))
        assertNull(TraktIds.clean("tmdb", "abc"))
        assertNull(TraktIds.clean("tvdb", JSONObject.NULL))
        assertNull(TraktIds.clean("tvdb", null))
        assertEquals("tt9100010", TraktIds.clean("imdb", "TT9100010"))
        assertNull(TraktIds.clean("imdb", "9100010"))
        assertNull(TraktIds.clean("imdb", "tt"))
        assertEquals(TraktIds(tmdb = "910001", imdb = "tt9100010"),
            TraktIds.ofJellyfin(mapOf("Tmdb" to "910001", "IMDB" to "tt9100010", "Tvdb" to "", "Zap2It" to "x")))
        assertEquals(TraktIds("910001", "tt9100010", null, "16"),
            TraktIds.ofTrakt(JSONObject("""{"trakt":16,"slug":"x","imdb":"tt9100010","tmdb":910001,"tvdb":null}""")))
        // Another value of the same database: two titles; Trakt's own ids do not count
        assertTrue(TraktIds(tmdb = "1").contradicts(TraktIds(tmdb = "2")))
        assertFalse(TraktIds(tmdb = "1").contradicts(TraktIds(imdb = "tt1")))
        assertFalse(TraktIds(tmdb = "1", trakt = "5").contradicts(TraktIds(tmdb = "1", trakt = "6")))
    }

    @Test
    fun whatTraktKnowsATitleBy() {
        val movie = TraktRefs.media(film(10, TraktIds(tmdb = "910001", trakt = "77")))
        assertEquals(TraktRef.Movie(TraktTitle("Película 10", 2001, TraktIds(tmdb = "910001"))), movie)
        assertNull(TraktRefs.media(film(11, TraktIds())))
        // An episode by its own ids, whatever the numbering
        val own = TraktRefs.media(episode(20, anime, 1, 2, TraktIds(tvdb = "940012")), anime) as TraktRef.Episode
        assertEquals(TraktIds(tvdb = "940012"), own.ids)
        assertFalse(own.aired)
        // Without its own: by its numbers, only in a series numbered as it aired
        assertNull(TraktRefs.media(episode(21, anime, 1, 2), anime))
        val numbered = TraktRefs.media(episode(22, series, 1, 2, end = 3), series) as TraktRef.Episode
        assertNull(numbered.ids)
        assertTrue(numbered.aired)
        assertEquals(3, numbered.numberEnd)
        assertNull((TraktRefs.media(episode(23, series, 1, 2, end = 2), series) as TraktRef.Episode).numberEnd)
        assertNull(TraktRefs.media(episode(24, series, null, 2), series))
        assertNull(TraktRefs.media(episode(25, series, 1, 2, TraktIds(tvdb = "940012")), null))
        assertNull(TraktRefs.media(episode(26, series, 1, 2, TraktIds(tvdb = "940012")), series.copy(ids = TraktIds())))
        // The keys a title is filed under
        assertEquals(listOf("movie:tmdb:910001", "movie:imdb:tt9100010"),
            TraktRef.Movie(TraktTitle("Película", 2001, TraktIds(tmdb = "910001", imdb = "tt9100010"))).keys())
        val both = TraktRefs.media(episode(27, series, 1, 2, TraktIds(tvdb = "940012", tmdb = "950012")), series) as TraktRef.Episode
        assertEquals(listOf("episode:tmdb:920001:1:2", "episode:tvdb:930001:1:2", "ep:tvdb:940012", "ep:tmdb:950012"), both.keys())
        assertEquals(both, TraktRef.read(both.json()))
        assertEquals(numbered, TraktRef.read(numbered.json()))
        // A rating's target: a film or a series
        assertEquals("movies", TraktRefs.ratingTarget(film(12, TraktIds(tmdb = "910002")))!!.first)
        assertEquals("shows", TraktRefs.ratingTarget(series)!!.first)
        assertNull(TraktRefs.ratingTarget(episode(28, series, 1, 2, TraktIds(tvdb = "940012"))))
        assertNull(TraktRefs.ratingTarget(film(13, TraktIds())))
        assertEquals(mapOf(Ratings.DOWN to 3, Ratings.UP to 7, Ratings.LOVE to 10), TraktRefs.RATINGS)
    }

    private val show = TraktTitle("Serie inventada", 2010, TraktIds(tmdb = "920001"))
    private val other = TraktTitle("Otra serie", 2012, TraktIds(tmdb = "920002"))
    private val movie = TraktRef.Movie(TraktTitle("Película inventada", 2001, TraktIds(tmdb = "910001")))

    @Test
    fun theBodiesTraktIsSent() {
        val scrobble = TraktRefs.scrobbleBody(movie, 12.3456)
        assertEquals(12.35, scrobble.getDouble("progress"), 0.0)
        assertEquals(910001, scrobble.getJSONObject("movie").getJSONObject("ids").getInt("tmdb"))
        assertEquals(100.0, TraktRefs.scrobbleBody(movie, 140.0).getDouble("progress"), 0.0)
        assertEquals(0.0, TraktRefs.scrobbleBody(movie, -5.0).getDouble("progress"), 0.0)
        // An episode by its own ids alone; without them, its show and numbers
        val byIds = TraktRefs.scrobbleBody(TraktRef.Episode(show, 1, 2, TraktIds(tvdb = "940012"), aired = true), 50.0)
        assertTrue(JSONObject("""{"episode":{"ids":{"tvdb":940012}},"progress":50.0}""").same(byIds))
        val byNumbers = TraktRefs.scrobbleBody(TraktRef.Episode(show, 1, 2, null, aired = true), 50.0)
        assertTrue(JSONObject("""{"show":{"title":"Serie inventada","year":2010,"ids":{"tmdb":920001}},
            "episode":{"season":1,"number":2},"progress":50.0}""").same(byNumbers))

        val history = TraktRefs.historyBody(listOf(
            movie to 1_000L,
            // A double episode by its ids, its second half by its number in a series numbered as it aired
            TraktRef.Episode(show, 1, 1, TraktIds(tvdb = "940011"), aired = true, numberEnd = 2) to 2_000L,
            TraktRef.Episode(show, 1, 5, null, aired = true) to 3_000L,
            // Not numbered as it aired: by its ids alone, or not at all
            TraktRef.Episode(other, 2, 3, null, aired = false) to 4_000L,
            TraktRef.Episode(other, 2, 4, TraktIds(tmdb = "950024"), aired = false, numberEnd = 5) to 5_000L,
            TraktRef.Show(show) to 6_000L,
        ))
        val stamp = TraktRefs::stamp
        assertTrue(history.toString(), JSONObject().put("movies", JSONArray().put(JSONObject().put("title", "Película inventada")
            .put("year", 2001).put("ids", JSONObject().put("tmdb", 910001)).put("watched_at", stamp(1_000L))))
            .put("episodes", JSONArray()
                .put(JSONObject().put("ids", JSONObject().put("tvdb", 940011)).put("watched_at", stamp(2_000L)))
                .put(JSONObject().put("ids", JSONObject().put("tmdb", 950024)).put("watched_at", stamp(5_000L))))
            .put("shows", JSONArray().put(JSONObject().put("title", "Serie inventada").put("year", 2010)
                .put("ids", JSONObject().put("tmdb", 920001)).put("seasons", JSONArray().put(JSONObject().put("number", 1)
                    .put("episodes", JSONArray()
                        .put(JSONObject().put("number", 2).put("watched_at", stamp(2_000L)))
                        .put(JSONObject().put("number", 5).put("watched_at", stamp(3_000L)))))))).same(history))
        assertEquals(0, TraktRefs.historyBody(emptyList()).length())

        val title = TraktTitle("Película inventada", 2001, TraktIds(tmdb = "910001"))
        assertTrue(JSONObject("""{"movies":[{"title":"Película inventada","year":2001,"ids":{"tmdb":910001},"rating":7,
            "rated_at":"1970-01-01T00:16:40.000Z"}]}""").same(TraktRefs.ratingBody("movies", title, 7, 1_000L)))
        assertTrue(JSONObject("""{"shows":[{"title":"Película inventada","year":2001,"ids":{"tmdb":910001}}]}""")
            .same(TraktRefs.ratingBody("shows", title)))
        // Ya la he visto: a series whole by its show, a film
        assertTrue(JSONObject("""{"shows":[{"ids":{"tmdb":920001},"title":"Serie inventada","year":2010,
            "watched_at":"1970-01-01T00:16:40.000Z"}]}""").same(TraktRefs.seenBody(Kind.SERIES, 920001, "Serie inventada", 2010, 1_000L)))
        assertTrue(JSONObject("""{"movies":[{"ids":{"tmdb":910001}}]}""").same(TraktRefs.seenBody(Kind.MOVIE, 910001, "", null, null)))
    }

    @Test
    fun datesAsTraktWritesThem() {
        assertEquals("1970-01-01T00:00:00.000Z", TraktRefs.stamp(0))
        val at = epoch("2026-11-29T18:21:00Z")
        assertEquals("2026-11-29T18:21:00.000Z", TraktRefs.stamp(at))
        assertEquals(at, TraktRefs.epoch("2026-11-29T18:21:00.0000000Z"))
        assertEquals(at, TraktRefs.epoch("2026-11-29T18:21:00.000Z"))
        assertEquals(at, TraktRefs.epoch("2026-11-29T19:21:00+01:00"))
        assertEquals(at, TraktRefs.epoch("2026-11-29T18:21:00"))
        assertNull(TraktRefs.epoch("ayer"))
        assertNull(TraktRefs.epoch(""))
        assertNull(TraktRefs.epoch(null))
    }

    @Test
    fun onePlayAsTraktHearsIt() {
        val machine = Scrobble()
        val ref = movie
        val wall = 1_796_000_000L
        assertEquals(listOf<Scrobble.Event>(), machine.tick(null, null, false, 0.0, 0.0, 0.0, wall))
        // Not known yet: nothing
        assertEquals(listOf<Scrobble.Event>(), machine.tick("s1", null, false, 5.0, 0.0, 5.0, wall))
        assertEquals(listOf(Scrobble.Event("start", ref, 1.0)), machine.tick("s1", ref, false, 10.0, 1000.0, 10.0, wall + 10))
        assertEquals(listOf<Scrobble.Event>(), machine.tick("s1", ref, false, 20.0, 1000.0, 20.0, wall + 20))
        assertEquals(listOf(Scrobble.Event("pause", ref, 2.5)), machine.tick("s1", ref, true, 25.0, 1000.0, 25.0, wall + 25))
        assertEquals(listOf<Scrobble.Event>(), machine.tick("s1", ref, true, 25.0, 1000.0, 30.0, wall + 30))
        assertEquals(listOf(Scrobble.Event("start", ref, 2.5)), machine.tick("s1", ref, false, 25.0, 1000.0, 35.0, wall + 35))
        // A seek: a new start, once ten seconds have passed since the last
        assertEquals(listOf<Scrobble.Event>(), machine.tick("s1", ref, false, 500.0, 1000.0, 40.0, wall + 40))
        assertEquals(listOf(Scrobble.Event("start", ref, 50.6)), machine.tick("s1", ref, false, 506.0, 1000.0, 46.0, wall + 46))
        // The end: a stop with the progress, when the play began and ended
        assertEquals(listOf(Scrobble.Event("stop", ref, 85.0, wall, wall + 900)), machine.stop(wall + 900, 850.0))
        assertNull(machine.key)
        // Under 1 %: no stop, which Trakt refuses
        assertEquals(listOf(Scrobble.Event("start", ref, 0.5)), machine.tick("s2", ref, false, 5.0, 1000.0, 100.0, wall + 1000))
        assertEquals(listOf<Scrobble.Event>(), machine.stop(wall + 1010))
        // Another play in its place: the first stops, the next starts
        val next = TraktRef.Episode(show, 1, 2, TraktIds(tvdb = "940012"))
        assertEquals(listOf(Scrobble.Event("start", ref, 30.0)), machine.tick("s3", ref, false, 300.0, 1000.0, 200.0, wall + 2000))
        assertEquals(listOf(Scrobble.Event("stop", ref, 30.0, wall + 2000, wall + 3000), Scrobble.Event("start", next, 10.0)),
            machine.tick("s4", next, false, 60.0, 600.0, 210.0, wall + 3000))
        assertEquals("s4", machine.key)
    }

    @Test
    fun theLedgerKeepsWhatWasSentOrBrought() {
        val ledger = Ledger()
        val keys = listOf("movie:tmdb:910001", "movie:imdb:tt9100010")
        ledger.add(keys, 10_000L, 15_000L)
        assertTrue(ledger.covers(listOf("movie:imdb:tt9100010"), 12_000L, 0))
        assertFalse(ledger.covers(keys, 20_000L, 0))
        assertTrue(ledger.covers(keys, 20_000L, TraktSync.SLACK))
        assertFalse(ledger.covers(listOf("movie:tmdb:910002"), 12_000L))
        // The newest four plays a title kept
        for (n in 1..5) ledger.add(listOf("ep:tvdb:940011"), n * 100_000L)
        assertFalse(ledger.covers(listOf("ep:tvdb:940011"), 100_000L, 0))
        assertTrue(ledger.covers(listOf("ep:tvdb:940011"), 200_000L, 0))
        val back = Ledger(ledger.json())
        assertEquals(3, back.size)
        assertTrue(back.covers(keys, 12_000L, 0))
        assertFalse(back.covers(listOf("ep:tvdb:940011"), 100_000L, 0))
    }

    @Test
    fun traktsWatchedListsByEveryKey() {
        val movies = JSONArray().put(JSONObject().put("last_watched_at", "2026-11-01T20:00:00.000Z").put("movie", JSONObject()
            .put("title", "Película inventada").put("year", 2001).put("ids", JSONObject().put("trakt", 77).put("tmdb", 910001).put("imdb", "tt9100010"))))
        val shows = JSONArray().put(JSONObject().put("last_watched_at", "2026-11-02T20:00:00.000Z")
            .put("show", JSONObject().put("title", "Serie inventada").put("year", 2010).put("ids", JSONObject().put("trakt", 88)
                .put("tmdb", 920001).put("tvdb", 930001)))
            .put("seasons", JSONArray().put(JSONObject().put("number", 1).put("episodes", JSONArray()
                .put(JSONObject().put("number", 2).put("last_watched_at", "2026-11-02T19:00:00.000Z"))))))
        val episodes = JSONArray().put(JSONObject().put("last_watched_at", "2026-11-03T20:00:00.000Z").put("episode", JSONObject()
            .put("season", 3).put("number", 4).put("ids", JSONObject().put("trakt", 99).put("tvdb", 940034).put("tmdb", 950034))))
        val watched = Watched.fromTrakt(movies, shows, episodes)
        assertEquals(setOf("movie:tmdb:910001", "movie:imdb:tt9100010", "show:tmdb:920001", "show:tvdb:930001",
            "episode:tmdb:920001:1:2", "episode:tvdb:930001:1:2", "ep:tvdb:940034", "ep:tmdb:950034"), watched.last.keys)
        assertEquals(epoch("2026-11-03T20:00:00Z"), watched.latest(listOf("ep:tmdb:950034", "movie:tmdb:910001")))
        assertNull(watched.latest(listOf("movie:tmdb:1")))
        // The daily rows leave out the films and series Trakt has watched
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 910001), TmdbRef(Kind.SERIES, 920001)), watched.titles())
        assertEquals(watched.last, Watched.read(watched.json()).last)
        assertEquals(emptyMap<String, Long>(), Watched.fromTrakt(null, null, null).last)
    }

    @Test
    fun theCatchUpSendsOnePlayATitleThatTraktLacks() {
        val items = listOf(
            film(10, TraktIds(tmdb = "910001"), at = 1_000L),
            // A copy of the same film, watched later: one play, at the later date, under both copies' keys
            film(11, TraktIds(tmdb = "910001", imdb = "tt9100010"), at = 2_000L),
            film(12, TraktIds(tmdb = "910002"), played = false),
            film(13, TraktIds(), at = 1_500L),
            episode(20, series, 1, 1, TraktIds(tvdb = "940011"), at = 1_500L),
            // No ids of its own: left to its scrobble
            episode(21, series, 1, 2, at = 1_600L),
            episode(22, series, 1, 3, TraktIds(tvdb = "940013"), at = null),
        )
        val (found, left) = TraktSync.plays(items, mapOf(series.id to series))
        assertEquals(3, left)
        assertEquals(listOf("episode:tmdb:920001:1:1" to 1_500L, "movie:tmdb:910001" to 2_000L), found.map { it.key to it.at })
        assertEquals(listOf("movie:tmdb:910001", "movie:imdb:tt9100010"), found[1].keys)
        assertEquals(TraktIds(tmdb = "910001", imdb = "tt9100010"), (found[1].ref as TraktRef.Movie).movie.ids)
        // What Vesper sent or brought goes no more; what Trakt has at that date neither
        val ledger = Ledger().apply { add(listOf("ep:tvdb:940011"), 1_400L, 1_500L) }
        assertEquals(listOf("movie:tmdb:910001"), TraktSync.due(found, ledger, Watched()).map { it.key })
        assertEquals(listOf<String>(), TraktSync.due(found, ledger, Watched(mapOf("movie:imdb:tt9100010" to 2_000L - TraktSync.SLACK))).map { it.key })
        assertEquals(listOf("movie:tmdb:910001"),
            TraktSync.due(found, ledger, Watched(mapOf("movie:imdb:tt9100010" to 2_000L - TraktSync.SLACK - 1))).map { it.key })
        assertEquals(10_000L - 86_400L, TraktSync.since(10_000L))
    }

    @Test
    fun traktsRatingsKeptSmall() {
        val movies = JSONArray()
            .put(JSONObject().put("rated_at", "2026-11-05T10:00:00.000Z").put("rating", 7).put("type", "movie")
                .put("movie", JSONObject().put("title", "Película inventada").put("ids", JSONObject().put("trakt", 77).put("tmdb", 910001))))
            .put(JSONObject().put("rating", 11).put("movie", JSONObject().put("ids", JSONObject().put("tmdb", 910002))))
            .put(JSONObject().put("rating", 8).put("movie", JSONObject().put("ids", JSONObject().put("trakt", 78))))
        val shows = JSONArray().put(JSONObject().put("rated_at", "2026-11-06T10:00:00.000Z").put("rating", 10)
            .put("show", JSONObject().put("ids", JSONObject().put("tvdb", 930001))))
        val rows = TraktSync.rated(movies, shows)
        assertEquals(listOf(TraktSync.Rated(Kind.MOVIE, TraktIds(tmdb = "910001"), 7, epoch("2026-11-05T10:00:00Z")),
            TraktSync.Rated(Kind.SERIES, TraktIds(tvdb = "930001"), 10, epoch("2026-11-06T10:00:00Z"))), rows)
        assertEquals(rows, TraktSync.readRated(TraktSync.writeRated(rows)))
        assertEquals(7, TraktSync.ratingOf(rows, listOf("movie:tmdb:910001")))
        assertEquals(10, TraktSync.ratingOf(rows, listOf("show:tvdb:930001")))
        assertNull(TraktSync.ratingOf(rows, listOf("movie:tvdb:930001")))
        assertEquals(listOf<TraktSync.Rated>(), TraktSync.readRated("no"))
        assertEquals(listOf<TraktSync.Rated>(), TraktSync.readRated(null))
    }

    @Test
    fun traktsActivitiesSayWhatMoved() {
        val before = JSONObject().put("movies", JSONObject().put("watched_at", "2026-11-01T00:00:00.000Z").put("rated_at", "a"))
            .put("episodes", JSONObject().put("watched_at", "2026-11-01T00:00:00.000Z")).put("shows", JSONObject().put("rated_at", "b"))
        assertTrue(TraktSync.activitiesChanged(null, before))
        assertFalse(TraktSync.activitiesChanged(before, JSONObject(before.toString())))
        val watched = JSONObject(before.toString()).apply { getJSONObject("episodes").put("watched_at", "2026-11-02T00:00:00.000Z") }
        assertTrue(TraktSync.activitiesChanged(before, watched))
        assertFalse(TraktSync.activitiesChanged(before, watched, TraktSync.RATED))
        val rated = JSONObject(before.toString()).apply { getJSONObject("shows").put("rated_at", "c") }
        assertTrue(TraktSync.activitiesChanged(before, rated, TraktSync.RATED))
        assertFalse(TraktSync.activitiesChanged(before, rated))
    }
}

/**
 * Whether two JSON values say the same, numbers by their value and names in any order: android.jar's org.json, which
 * the tests compile against, has no similar().
 */
internal fun sameJson(a: Any?, b: Any?): Boolean = when {
    a is JSONObject && b is JSONObject -> a.keyNames() == b.keyNames() && a.keyNames().all { sameJson(a.opt(it), b.opt(it)) }
    a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { sameJson(a.opt(it), b.opt(it)) }
    a is Number && b is Number -> a.toDouble() == b.toDouble()
    else -> a == b
}

internal fun JSONObject.same(other: Any?): Boolean = sameJson(this, other)

/** A JSON object's names (android.jar's org.json has no keySet()). */
internal fun JSONObject.keyNames(): Set<String> = keys().asSequence().toSet()
