package com.kodyfin.home.jellyfin

import com.kodyfin.home.jellyfin.ContinueWatching.merge
import com.kodyfin.home.jellyfin.ContinueWatching.moment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kodyfin's own cases for Seguir viendo (tests/test_rows.py), run against the Kotlin port. */
class ContinueWatchingTest {
    private val minute = 60L * 10_000_000

    private fun at(hour: Int, minute: Int = 0, day: Int = 29) =
        "2026-11-%02dT%02d:%02d:00.0000000Z".format(day, hour, minute)

    private fun film(id: String, played: String?, minutes: Int = 10, watched: Boolean = false, length: Int = 95) =
        MediaItem(id, "Movie", runTimeTicks = length * minute, user = UserData(watched, minutes * minute, played))

    private fun show(
        id: String, series: String, number: Int, played: String? = null, minutes: Int = 0,
        watched: Boolean = false, season: Int = 1, length: Int = 45,
    ) = MediaItem(id, "Episode", seriesId = series, season = season, number = number, runTimeTicks = length * minute,
        user = UserData(watched, minutes * minute, played))

    private fun episode(id: String, series: String, ticks: Long = 0) =
        MediaItem(id, "Episode", seriesId = series, user = UserData(positionTicks = ticks))

    private fun arrived(item: MediaItem, created: String) = item.copy(dateCreated = created)

    private fun ids(entries: List<ContinueWatching.Entry>) = entries.map { it.item.id to it.nextUp }

    @Test
    fun oneCardPerSeriesTheEpisodeInProgressBeforeItsNextOne() {
        val resume = listOf(episode("e1", "A", 40), MediaItem("m1", "Movie"), episode("e2", "A", 10))
        val nextUp = listOf(episode("n1", "A"), episode("n2", "B"))
        assertEquals(listOf("e1" to false, "m1" to false, "n2" to true), ids(merge(resume, nextUp)))
    }

    @Test
    fun limit() {
        val nextUp = (0 until 30).map { episode("n$it", "S$it") }
        assertEquals(20, merge(emptyList(), nextUp, limit = 20).size)
    }

    @Test
    fun aSeriesWhoseEpisodeJustEndedComesFirst() {
        val resume = listOf(film("talk", at(13, 47)), show("re5", "re", 5, at(21, 23), minutes = 27))
        val nextUp = listOf(show("inst5", "inst", 5), show("bru3", "bru", 3))
        val played = listOf(show("inst4", "inst", 4, at(21, 53), watched = true), show("bru2", "bru", 2, at(9), watched = true))
        assertEquals(listOf("inst5" to true, "re5" to false, "talk" to false, "bru3" to true),
            ids(merge(resume, nextUp, played = played)))
    }

    @Test
    fun anEpisodeBegunForAFewSecondsCountsAsActivity() {
        val resume = listOf(film("smile", at(14, 12)))
        val nextUp = listOf(show("inst5", "inst", 5, at(21, 53)))
        assertEquals(listOf("inst5" to true, "smile" to false), ids(merge(resume, nextUp)))
    }

    @Test
    fun playsElsewhereCountByTheirDate() {
        val resume = listOf(film("smile", at(14, 12)))
        val nextUp = listOf(show("x2", "x", 2))
        val played = listOf(show("x1", "x", 1, at(20, day = 20), watched = true))
        assertEquals(listOf("smile" to false, "x2" to true), ids(merge(resume, nextUp, played = played)))
    }

    @Test
    fun tiesKeepTheServersOrdersInProgressFirst() {
        val same = at(20)
        val resume = listOf(film("m1", same), film("m2", same))
        val nextUp = listOf(show("a2", "a", 2, same), show("b2", "b", 2, same))
        assertEquals(listOf("m1" to false, "m2" to false, "a2" to true, "b2" to true), ids(merge(resume, nextUp)))
    }

    @Test
    fun aNextEpisodeTheWindowMissesStaysInTheServersOrder() {
        val resume = listOf(film("new", at(22)), film("mid", at(12)), film("old", at(8)))
        val nextUp = listOf(show("a5", "a", 5, at(20)), show("b2", "b", 2), show("c7", "c", 7, at(10)))
        assertEquals(listOf("new" to false, "a5" to true, "mid" to false, "b2" to true, "c7" to true, "old" to false),
            ids(merge(resume, nextUp)))
        assertEquals(listOf("old" to false, "b2" to true), ids(merge(listOf(film("old", at(8))), listOf(show("b2", "b", 2)))))
    }

    @Test
    fun aFilmWatchedToItsCreditsLeavesTheRow() {
        val ended = film("ended", at(21), minutes = 88, watched = true, length = 95)
        val other = film("other", at(20))
        assertEquals(listOf("other" to false), ids(merge(listOf(ended, other), emptyList(), credits = mapOf("ended" to 87.0 * 60))))
        val late = film("late", at(21), minutes = 86, watched = true, length = 95)
        assertEquals(listOf("other" to false), ids(merge(listOf(late, other), emptyList())))
    }

    @Test
    fun aRewatchInProgressStaysWithItsProgress() {
        val again = film("talk", at(13, 47), minutes = 81, watched = true, length = 95)
        assertEquals(listOf("talk" to false), ids(merge(listOf(again), emptyList(), credits = mapOf("talk" to 90.0 * 60))))
        assertEquals(listOf("talk" to false), ids(merge(listOf(again), emptyList())))
        val left = film("left", at(13), minutes = 92, watched = false, length = 95)
        assertEquals(listOf("left" to false), ids(merge(listOf(left), emptyList(), credits = mapOf("left" to 90.0 * 60))))
    }

    @Test
    fun anEpisodeWatchedToItsCreditsMovesItsSeriesOn() {
        val ended = show("e4", "s", 4, at(21, 53), minutes = 56, watched = true, length = 59)
        val entries = merge(listOf(ended, film("m", at(20))), listOf(show("e5", "s", 5)), credits = mapOf("e4" to 55.0 * 60))
        assertEquals(listOf("e5" to true, "m" to false), ids(entries))
        assertEquals(0L, entries[0].item.user.positionTicks)
    }

    @Test
    fun afterASeasonsLastEpisodeItsNextSeasonAndAfterTheLastNone() {
        val played = listOf(show("s1e10", "s", 10, at(21), watched = true))
        assertEquals(listOf("s2e1" to true), ids(merge(emptyList(), listOf(show("s2e1", "s", 1, season = 2)), played = played)))
        assertTrue(merge(emptyList(), emptyList(), played = played).isEmpty())
    }

    @Test
    fun aNewEpisodeOfASeriesCaughtUpOnComesBackAtTheFront() {
        val played = listOf(show("e8", "s", 8, at(22, day = 20), watched = true))
        val resume = listOf(film("new", at(20)), film("old", at(15)))
        assertEquals(listOf("new" to false, "e9" to true, "old" to false),
            ids(merge(resume, listOf(arrived(show("e9", "s", 9), at(18))), played = played)))
        assertEquals(listOf("new" to false, "old" to false, "e9" to true),
            ids(merge(resume, listOf(arrived(show("e9", "s", 9), at(10, day = 1))), played = played)))
    }

    @Test
    fun anArrivalForASeriesTheWindowMisses() {
        val window = (0 until 3).map { show("w$it", "other", it, at(12, day = 25 + it % 3), watched = true) }
        val resume = listOf(film("new", at(20)), film("old", at(15)))
        assertEquals(listOf("new" to false, "e9" to true, "old" to false),
            ids(merge(resume, listOf(arrived(show("e9", "s", 9), at(18))), played = window, window = 3)))
        assertEquals(listOf("new" to false, "old" to false, "e9" to true),
            ids(merge(resume, listOf(arrived(show("e9", "s", 9), at(18))), played = window, window = 4)))
        assertEquals(listOf("new" to false, "old" to false, "e1" to true),
            ids(merge(resume, listOf(arrived(show("e1", "s", 1), at(18))), played = window, window = 3)))
    }

    @Test
    fun anArrivalBringsBackNoSeriesAbandonedPastTheCutoff() {
        val since = moment("2025-11-29T00:00:00Z")
        val played = listOf(show("e8", "s", 8, "2025-01-10T21:00:00.0000000Z", watched = true))
        assertEquals(listOf("m" to false), ids(merge(listOf(film("m", at(20))),
            listOf(arrived(show("e9", "s", 9), at(18))), played = played, since = since)))
    }

    @Test
    fun anEpisodeLeftBehindGivesWayToItsSeriesNextOne() {
        val left = show("e3", "s", 3, at(21, day = 20), minutes = 12)
        assertEquals(listOf("e5" to true), ids(merge(listOf(left), listOf(show("e5", "s", 5)),
            played = listOf(show("e4", "s", 4, at(22, day = 25), watched = true)))))
        assertEquals(listOf("e3" to false), ids(merge(listOf(left), listOf(show("e5", "s", 5)),
            played = listOf(show("e1", "s", 1, at(22, day = 25), watched = true)))))
        assertEquals(listOf("e3" to false), ids(merge(listOf(left), emptyList(),
            played = listOf(show("e4", "s", 4, at(22, day = 25), watched = true)))))
    }

    @Test
    fun titlesUntouchedForALongTimeAreLetGo() {
        val since = moment("2025-11-29T00:00:00Z")
        val entries = merge(
            listOf(film("old", "2025-06-01T10:00:00.0000000Z"), film("new", at(20))),
            listOf(show("o2", "o", 2, "2025-05-01T10:00:00.0000000Z"), show("u2", "u", 2)), since = since,
        )
        assertEquals(listOf("new" to false, "u2" to true), ids(entries))
    }

    @Test
    fun momentsSortAsTheDatesDo() {
        assertEquals("2026-11-16T21:31:19.4341860", moment("2026-11-16T21:31:19.434186Z"))
        assertEquals(moment("2026-11-16T21:31:19.434186Z"), moment("2026-11-16T21:31:19.4341860Z"))
        assertTrue(moment("2026-11-16T21:31:19Z") < moment("2026-11-16T21:31:19.0000001Z"))
        assertEquals("2026-11-16T00:00:00.0000000", moment("2026-11-16"))
        assertEquals("", moment(null))
        assertEquals("", moment(""))
    }

    @Test
    fun finishedTakesTheCreditsMarkElseNinetyPercent() {
        assertTrue(ContinueWatching.finished(film("f", at(20), minutes = 80, watched = true), creditsAt = 80.0 * 60))
        assertFalse(ContinueWatching.finished(film("f", at(20), minutes = 80, watched = true)))
        assertTrue(ContinueWatching.finished(film("f", at(20), minutes = 86, watched = true)))
        assertFalse(ContinueWatching.finished(film("f", at(20), minutes = 0, watched = true)))
        assertFalse(ContinueWatching.finished(film("f", at(20), minutes = 94, watched = false)))
    }

    @Test
    fun hiddenCardsStayOutUntilSomethingChanges() {
        val film = MediaItem("m1", "Movie", user = UserData(positionTicks = 500))
        val inProgress = episode("e5", "s1", 900)
        val nextOne = episode("e3", "s2")
        val hidden = mapOf(ContinueWatching.hideKey(film), ContinueWatching.hideKey(inProgress), ContinueWatching.hideKey(nextOne))
        assertTrue(merge(listOf(film, inProgress), listOf(episode("e6", "s1"), nextOne), hidden = hidden).isEmpty())
        val moved = merge(listOf(MediaItem("m1", "Movie", user = UserData(positionTicks = 800))), listOf(episode("e4", "s2")), hidden = hidden)
        assertEquals(listOf("m1" to false, "e4" to true), ids(moved))
    }

    @Test
    fun entriesCarryTheirActivityForAMergedRow() {
        val entries = merge(listOf(film("m", at(20))), listOf(show("e5", "s", 5, at(21))))
        assertEquals(listOf(at(21), at(20)).map { moment(it) }, entries.map { it.activity })
        assertEquals(1_795_982_400_000L, ContinueWatching.epochMillis(moment(at(20)))) // 2026-11-29 20:00 UTC
        assertEquals(0L, ContinueWatching.epochMillis(""))
    }

    /** The recorded row (Kodyfin's sanitised fixture): the same cards in the same order as Kodyfin's Python. */
    @Test
    fun recordedRowMatchesKodyfin() {
        val text = javaClass.classLoader!!.getResource("fixtures/seguir_viendo.json")!!.readText()
        val recorded = JSONObject(text)
        val resume = MediaItem.list(recorded.getJSONArray("resume"))
        val nextUp = MediaItem.list(recorded.getJSONArray("next_up"))
        val played = MediaItem.list(recorded.getJSONArray("played"))
        val expected = listOf("0e" to false, "3c" to true, "13" to false, "42" to true, "17" to false, "1a" to false,
            "1d" to false, "22" to false, "28" to false, "2e" to false, "47" to true, "33" to false, "38" to false,
            "4d" to true, "53" to true).map { (tail, next) -> tail.padStart(32, '0') to next }
        assertEquals(expected, ids(merge(resume, nextUp, played = played)))
        val since = merge(resume, nextUp, played = played, since = moment("2026-06-01T00:00:00Z"))
        assertEquals(listOf("4d" to true, "53" to true).map { (t, n) -> t.padStart(32, '0') to n }, ids(since))
    }
}
