package com.vesper.tv

import com.vesper.tv.anime.AnimeMap
import com.vesper.tv.anime.Filler
import com.vesper.tv.anime.Filler.Mark
import com.vesper.tv.anime.Filler.State
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.UUID

/**
 * The filler and recap marks (anime/Filler.kt, Kodyfin's tests/test_filler.py): Jikan's pages, what is kept of them,
 * the exact match by air date, the runs and the next episode past them. Invented series, dates and ids.
 */
class FillerTest {
    private val now = ZonedDateTime.of(2026, 11, 30, 12, 0, 0, 0, ZoneOffset.UTC).toEpochSecond()
    private val day = 86_400L

    private fun id(name: String) = UUID.nameUUIDFromBytes(("filler-test-" + name).toByteArray())

    private fun weekly(start: String, count: Int, step: Long = 7): List<LocalDate> =
        (0 until count).map { LocalDate.parse(start).plusDays(step * it) }

    /** An entry as Jikan's answers make it: dates by episode number (null for none). */
    private fun malList(dates: List<LocalDate?>, filler: Set<Int> = emptySet(), recap: Set<Int> = emptySet()) =
        Filler.entryOf(State.FOUND, now, dates.mapIndexed { index, date ->
            Filler.JikanEpisode(index + 1, date, index + 1 in filler, index + 1 in recap)
        })

    private fun episode(name: String, season: Int?, number: Int?, date: LocalDate?) =
        Filler.ServerEpisode(id(name), season, number, date)

    /** The server's air dates are often a day before MyAnimeList's (time zones). */
    private fun serverDays(dates: List<LocalDate>, shift: Long = -1) = dates.map { it.plusDays(shift) }

    private fun map(vararg rows: AnimeMap.Row) = AnimeMap(rows.toList())

    private fun row(mal: Int, tvdb: Int?, tvdbSeason: Int?, tmdb: Int? = null, tmdbSeason: Int? = null) =
        AnimeMap.Row(mal, tvdb, tvdbSeason, 0, tmdb, tmdbSeason, 0)

    private fun page(more: Boolean, vararg episodes: JSONObject) =
        JSONObject().put("data", JSONArray(episodes.toList())).put("pagination", JSONObject().put("has_next_page", more))

    private fun jikanEpisode(number: Any, aired: String?, filler: Boolean = false, recap: Boolean = false) =
        JSONObject().put("mal_id", number).put("aired", aired ?: JSONObject.NULL).put("filler", filler).put("recap", recap)

    // ----- Jikan ---------------------------------------------------------------------------------------------------

    @Test
    fun aPageOfEpisodes() {
        val (episodes, more) = Filler.readPage(page(true,
            jikanEpisode(1, "2021-03-03T00:00:00+00:00"),
            jikanEpisode(2, null, filler = true),
            jikanEpisode("x", "2021-03-17T00:00:00+00:00"),
            jikanEpisode(3, "2021-03-17T00:00:00+00:00", recap = true)))
        assertTrue(more)
        assertEquals(listOf(
            Filler.JikanEpisode(1, LocalDate.of(2021, 3, 3), filler = false, recap = false),
            Filler.JikanEpisode(2, null, filler = true, recap = false),
            Filler.JikanEpisode(3, LocalDate.of(2021, 3, 17), filler = false, recap = true)), episodes)
        assertEquals(emptyList<Filler.JikanEpisode>() to false, Filler.readPage(null))
    }

    @Test
    fun jikanIsAskedPageAfterPageAndPaced() {
        val pages = mapOf(
            1 to page(true, jikanEpisode(1, "2020-01-03T00:00:00+00:00"), jikanEpisode(2, "2020-01-10T00:00:00+00:00", filler = true)),
            2 to page(false, jikanEpisode(3, "2020-01-17T00:00:00+00:00", recap = true)))
        val asked = ArrayList<String>()
        var paced = 0
        val (entry, requests) = runBlocking {
            Filler.fetch(77, { url ->
                asked += url
                200 to pages[url.substringAfter("page=").toInt()]
            }, pace = {
                paced++
                false
            }, budget = 150, now = now)
        }
        assertEquals(2, requests)
        assertEquals(2, paced)
        assertEquals(listOf(Filler.jikanUrl(77, 1), Filler.jikanUrl(77, 2)), asked)
        assertEquals(State.FOUND, entry?.state)
        assertEquals(setOf(2), entry?.filler)
        assertEquals(setOf(3), entry?.recap)
        assertEquals(3, entry?.aired?.size)
    }

    @Test
    fun jikansAnswersAndFailures() {
        fun answer(status: Int, body: JSONObject?) = runBlocking {
            Filler.fetch(5, { status to body }, pace = { false }, budget = 150, now = now)
        }
        assertEquals(State.NONE, answer(404, null).first?.state)
        assertEquals(State.LIMITED, answer(429, null).first?.state)
        assertEquals(State.FAILED, answer(500, null).first?.state)
        assertEquals(State.FAILED, answer(200, null).first?.state)
        // An empty list is none
        assertEquals(State.NONE, answer(200, page(false)).first?.state)
        // Unreachable: failed, the request counted
        val (entry, requests) = runBlocking {
            Filler.fetch(5, { throw IOException("down") }, pace = { false }, budget = 150, now = now)
        }
        assertEquals(State.FAILED, entry?.state)
        assertEquals(1, requests)
    }

    @Test
    fun aListCutShortIsNotKept() {
        val more = page(true, jikanEpisode(1, "2020-01-03T00:00:00+00:00"))
        val (entry, requests) = runBlocking { Filler.fetch(5, { 200 to more }, pace = { false }, budget = 1, now = now) }
        assertNull(entry)
        assertEquals(1, requests)
        // Stopped by the pace before asking: nothing asked, nothing kept
        assertEquals(null to 0, runBlocking { Filler.fetch(5, { 200 to more }, pace = { true }, budget = 150, now = now) })
    }

    @Test
    fun anAiringShow() {
        assertTrue(malList(weekly("2026-09-01", 13)).airing)
        assertFalse(malList(weekly("2026-01-01", 12)).airing)
    }

    @Test
    fun theCacheKeepsWhatItFound() {
        assertTrue(Filler.due(null, now))
        val cache = mapOf(
            5 to malList(weekly("2020-01-03", 3), filler = setOf(2)),
            6 to Filler.entryOf(State.NONE, now),
            7 to Filler.entryOf(State.FAILED, now),
            8 to malList(weekly("2026-11-01", 4)), // airing
        )
        val kept = Filler.readCache(Filler.writeCache(cache))
        assertEquals(cache, kept)
        assertEquals(setOf(2), kept[5]?.filler)
        assertNull(kept[6]?.aired)
        assertFalse(Filler.due(kept[5], now + 29 * day))
        assertTrue(Filler.due(kept[5], now + 30 * day))
        assertFalse(Filler.due(kept[6], now + 6 * day))
        assertTrue(Filler.due(kept[6], now + 7 * day))
        assertFalse(Filler.due(kept[7], now + 3000))
        assertTrue(Filler.due(kept[7], now + 3600))
        assertFalse(Filler.due(kept[8], now + 2 * day))
        assertTrue(Filler.due(kept[8], now + 3 * day))
        // Jikan down when it is asked again: the list found stays, and is tried again in an hour
        val again = Filler.kept(kept[5], Filler.entryOf(State.FAILED, now + 31 * day))
        assertEquals(setOf(2), again.filler)
        assertFalse(Filler.due(again, now + 31 * day + 600))
        assertTrue(Filler.due(again, now + 31 * day + 3600))
        assertEquals(again, Filler.readCache(Filler.writeCache(mapOf(5 to again)))[5])
        assertTrue(Filler.readCache(null).isEmpty())
        assertTrue(Filler.readCache("{\"version\": 0, \"mal\": {}}").isEmpty())
    }

    // ----- matching ------------------------------------------------------------------------------------------------

    @Test
    fun numbersAreConfirmedByTheAirDate() {
        // Fribb: TVDb season 1 is MyAnimeList's 11, season 2 is 12
        val anime = map(row(11, 100, 1), row(12, 100, 2))
        val a = weekly("2020-01-03", 4)
        val b = weekly("2020-07-03", 3)
        val lists = mapOf(11 to malList(a, filler = setOf(3)), 12 to malList(b, recap = setOf(2)))
        val ours = serverDays(a).mapIndexed { index, date -> episode("e${index + 1}", 1, index + 1, date) } +
            serverDays(b).mapIndexed { index, date -> episode("f${index + 1}", 2, index + 1, date) }
        val matched = Filler.match(ours, anime, 100, null, lists)
        assertEquals(11 to 1, matched[id("e1")])
        assertEquals(11 to 4, matched[id("e4")])
        assertEquals(12 to 2, matched[id("f2")])
        assertEquals(mapOf(id("e3") to Mark.FILLER, id("f2") to Mark.RECAP), Filler.flags(matched, lists))
    }

    @Test
    fun aNumberTheDateContradictsGoesByTheDate() {
        // TVDb in its absolute order for the first entry, TMDb with season 2 for the sequel, and the server numbering
        // TVDb's seasons: S2E1 would be the sequel's first by TMDb's rows
        val anime = map(row(21, 200, null, 300, 1), row(22, 200, 17, 300, 2))
        val first = weekly("2004-10-05", 6)
        val sequel = weekly("2022-10-11", 2)
        val lists = mapOf(21 to malList(first, filler = setOf(4)), 22 to malList(sequel))
        val days = serverDays(first)
        val ours = listOf(episode("s1e1", 1, 1, days[0]), episode("s1e2", 1, 2, days[1]), episode("s2e1", 2, 1, days[2]),
            episode("s2e2", 2, 2, days[3]), episode("s17e1", 17, 1, serverDays(sequel)[0]))
        val matched = Filler.match(ours, anime, 200, 300, lists)
        assertEquals(21 to 3, matched[id("s2e1")])
        assertEquals(21 to 4, matched[id("s2e2")])
        assertEquals(22 to 1, matched[id("s17e1")])
        assertEquals(mapOf(id("s2e2") to Mark.FILLER), Filler.flags(matched, lists))
    }

    @Test
    fun absoluteEntriesMatchByDateOnAServerWithSeasons() {
        // Fribb maps it in TVDb's absolute order only; the server shows seasons, its numbers going on across them
        val anime = map(row(31, 400, null), row(32, 400, 0))
        val dates = weekly("1999-10-20", 6)
        val lists = mapOf(31 to malList(dates, filler = setOf(5)), 32 to malList(dates)) // 32: a special's, never used
        val ours = serverDays(dates).mapIndexed { index, date -> episode("a${index + 1}", if (index < 3) 1 else 2, index + 1, date) }
        val matched = Filler.match(ours, anime, 400, null, lists)
        assertEquals((1..6).associate { id("a$it") to (31 to it) }, matched)
        // Shown in its absolute order, the numbers name them too, still checked by the date
        assertEquals(matched, Filler.match(ours, anime, 400, null, lists, absolute = true))
    }

    @Test
    fun noMarkWithoutASureMatch() {
        val anime = map(row(41, 500, null))
        // A show airing every day: dates two days apart are near
        val daily = weekly("2021-01-04", 10, step = 1)
        val everyDay = mapOf(41 to malList(daily, filler = (1..10).toSet()))
        assertTrue(Filler.match(listOf(episode("d5", 1, 5, daily[4])), anime, 500, null, everyDay).isEmpty())
        // No date on the server's side, or MyAnimeList's
        val dates = weekly("2021-01-04", 4)
        val lists = mapOf(41 to malList(listOf(dates[0], null, dates[2], dates[3])))
        assertTrue(Filler.match(listOf(episode("w1", 1, 1, null), episode("w2", 1, 2, dates[1])), anime, 500, null, lists).isEmpty())
        // Specials never, and a series Fribb does not know
        assertTrue(Filler.match(listOf(episode("sp", 0, 1, dates[0])), anime, 500, null, lists).isEmpty())
        assertTrue(Filler.match(listOf(episode("w3", 1, 3, dates[2])), anime, 999, null, lists).isEmpty())
    }

    @Test
    fun anEpisodeClaimedTwiceIsNoMatch() {
        val anime = map(row(51, 600, 1))
        val dates = weekly("2018-04-01", 3)
        val lists = mapOf(51 to malList(dates, filler = setOf(2)))
        // The server has the second episode twice (another file, the same numbers)
        val ours = listOf(episode("x1", 1, 1, dates[0]), episode("x2", 1, 2, dates[1]), episode("x2b", 1, 2, dates[1]))
        assertEquals(mapOf(id("x1") to (51 to 1)), Filler.match(ours, anime, 600, null, lists))
    }

    @Test
    fun aRecapFlaggedFillerTooIsARecap() {
        val lists = mapOf(1 to Filler.Entry(State.FOUND, now, listOf(LocalDate.of(2020, 1, 1)), filler = setOf(1), recap = setOf(1)))
        assertEquals(mapOf(id("e") to Mark.RECAP), Filler.flags(mapOf(id("e") to (1 to 1)), lists))
    }

    // ----- runs and the next episode -------------------------------------------------------------------------------

    private val order = (1..8).map { episode("e$it", 3, 40 + it, null) } + episode("n1", 4, 1, null)
    private val marked = mapOf(id("e5") to Mark.FILLER, id("e6") to Mark.FILLER, id("e7") to Mark.RECAP, id("n1") to Mark.FILLER)

    @Test
    fun runsOfMarkedEpisodes() {
        val found = Filler.runs(order, marked)
        assertEquals(Filler.Run(listOf(id("e5"), id("e6"), id("e7")), id("e4"), id("e8"), 3 to 45, 3 to 47, recap = false), found[0])
        assertEquals(Filler.Run(listOf(id("n1")), id("e8"), null, 4 to 1, 4 to 1, recap = false), found[1])
        assertEquals(2, found.size)
        // Specials and unnumbered episodes are not in the order
        assertEquals(listOf(id("e1")), Filler.regular(listOf(episode("sp", 0, 1, null), episode("u", 1, null, null)) + order.take(1))
            .map { it.id })
    }

    @Test
    fun whichRunIsSkipped() {
        val entry = Filler.SeriesMarks(marked, Filler.runs(order, marked))
        // Seguir viendo's next episode: a run's first episode
        assertEquals(id("e8"), Filler.runFrom(entry, id("e5"))?.after)
        // Inside a run: the episode before it was filler, chosen by the viewer
        assertNull(Filler.runFrom(entry, id("e6")))
        // Nothing after it on the server yet: no skip
        assertNull(Filler.runFrom(entry, id("n1")))
        // The next-episode card: the run right after the episode playing
        assertEquals(listOf(id("e5"), id("e6"), id("e7")), Filler.runAfter(entry, id("e4"))?.ids)
        assertNull(Filler.runAfter(entry, id("e5")))
        assertNull(Filler.runAfter(entry, id("e8")))
        assertNull(Filler.runFrom(null, id("e5")))
    }

    @Test
    fun whatTheSkipSays() {
        fun span(first: Pair<Int, Int>, last: Pair<Int, Int>) =
            Filler.span(Filler.Run(listOf(id("x")), null, id("y"), first, last, recap = false), { "E$it" }, { season, number -> "T$season E$number" })
        assertEquals("E45–E47", span(3 to 45, 3 to 47))
        assertEquals("E47", span(3 to 47, 3 to 47))
        assertEquals("T3 E64–T4 E2", span(3 to 64, 4 to 2))
    }

    @Test
    fun theMarksFileIsTheUsersAndADayOld() {
        val series = id("series")
        val entry = Filler.SeriesMarks(marked, Filler.runs(order, marked))
        val text = Filler.writeMarks(mapOf(series to entry), "user-a", now, null)
        assertEquals(mapOf(series to entry), Filler.readMarks(text, "user-a"))
        assertEquals(mapOf(series to entry), Filler.readMarks(text, null))
        assertTrue(Filler.readMarks(text, "user-b").isEmpty())
        assertTrue(Filler.readMarks(null, null).isEmpty())
        val made = Filler.madeOf(text)
        assertEquals(now to null, made)
        assertFalse(Filler.marksDue(made, now + day - 1))
        assertTrue(Filler.marksDue(made, now + day))
        assertTrue(Filler.marksDue(null, now))
        // A list Jikan did not give: made again within the hour
        val retry = Filler.madeOf(Filler.writeMarks(emptyMap(), "user-a", now, now + 3600))
        assertFalse(Filler.marksDue(retry, now + 3599))
        assertTrue(Filler.marksDue(retry, now + 3600))
    }

    // ----- Fribb's map -----------------------------------------------------------------------------------------------

    @Test
    fun fribbsMapNamesTheEntryOfAnEpisode() {
        val rows = listOf(
            row(61, 700, 1),
            AnimeMap.Row(62, 700, 1, 12, null, null, 0), // the same season's second part, from its 13th episode
            row(63, 700, 0), // a special
            row(64, 800, 1, 900, 1),
            row(65, 800, 1), // two entries for one season: ambiguous
        )
        val anime = AnimeMap(rows)
        assertEquals(61 to 12, anime.find(700, null, 1, 12))
        assertEquals(62 to 1, anime.find(700, null, 1, 13))
        assertNull(anime.find(700, null, 0, 1)) // specials never
        assertNull(anime.find(700, null, 2, 1)) // no entry names the season
        assertNull(anime.find(800, 900, 1, 3)) // two entries could hold it
        assertEquals(64 to 3, anime.find(null, 900, 1, 3))
        assertEquals(listOf(61, 62), anime.malIds(700, null))
        assertTrue(anime.isAnime(null, 900))
        assertFalse(anime.isAnime(1, 2))
        // Kept on the device and read back
        val kept = AnimeMap.read(AnimeMap.write(rows))
        assertEquals(5, kept.size)
        assertEquals(62 to 1, kept.find(700, null, 1, 13))
    }

    @Test
    fun onlyFribbsSeriesEntriesAreKept() {
        assertNull(AnimeMap.row("Movie", 1, 2, null, 1, null, 0, null))
        assertNull(AnimeMap.row("TV", null, 2, null, 1, null, 0, null))
        assertNull(AnimeMap.row("TV", 5, null, null, 1, null, 0, null))
        assertEquals(AnimeMap.Row(5, 2, null, 0, 7, 1, 3), AnimeMap.row("ONA", 5, 2, 7, null, 1, null, 3))
    }
}
