package com.vesper.tv

import com.vesper.tv.daily.ComingCard
import com.vesper.tv.daily.ComingDay
import com.vesper.tv.daily.FilmComing
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.daily.UpcomingList
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.Services
import com.vesper.tv.services.Whereabouts
import com.vesper.tv.tmdb.EpisodeDate
import com.vesper.tv.tmdb.FilmRelease
import com.vesper.tv.tmdb.SeriesNext
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Próximamente on the computer: every series, date and id made up. */
class UpcomingTest {

    private val today = LocalDate.of(2026, 12, 8).toEpochDay()
    private fun day(text: String) = LocalDate.parse(text).toEpochDay()
    private fun id(n: Long) = UUID(0x55, n)

    @Test
    fun tmdbsAnswerIsRead() {
        val found = TmdbRead.seriesNext("""{"status": "Returning Series",
            "next_episode_to_air": {"air_date": "2027-01-16", "season_number": 2, "episode_number": 1},
            "last_episode_to_air": {"air_date": null, "season_number": 1, "episode_number": 10},
            "seasons": [{"season_number": 0, "air_date": null}, {"season_number": 1, "air_date": "2025-03-01"},
                        {"season_number": 2, "air_date": "2027-01-16"}]}""")!!
        assertEquals("Returning Series", found.status)
        assertEquals(EpisodeDate(2, 1, "2027-01-16"), found.next)
        // A JSON null is no date, not the word "null"
        assertEquals(EpisodeDate(1, 10, ""), found.last)
        assertEquals(listOf(0 to "", 1 to "2025-03-01", 2 to "2027-01-16"), found.seasons)
        assertNull(TmdbRead.seriesNext("""{"status": "Ended", "next_episode_to_air": null}""")!!.next)
    }

    @Test
    fun theNextEpisodeIsWhatComes() {
        val next = SeriesNext("Returning Series", EpisodeDate(2, 7, "2026-12-11"), EpisodeDate(2, 6, "2026-12-04"), emptyList())
        assertEquals(Coming(2, 7, day("2026-12-11")), Upcoming.next(next, today))
        // No day yet: it comes all the same
        assertEquals(Coming(3, 1, null), Upcoming.next(next.copy(next = EpisodeDate(3, 1, "")), today))
        // A day passed says nothing (TMDb has not moved on yet), nor does a special
        assertNull(Upcoming.next(next.copy(next = EpisodeDate(2, 7, "2026-12-01")), today))
        assertNull(Upcoming.next(next.copy(next = EpisodeDate(0, 3, "2026-12-20")), today))
    }

    @Test
    fun aSeasonAnnouncedComesWhenNoEpisodeIs() {
        val announced = SeriesNext("Returning Series", null, EpisodeDate(2, 8, "2025-05-01"),
            listOf(0 to "", 1 to "2023-01-01", 2 to "2025-03-01", 3 to "", 4 to ""))
        assertEquals(Coming(3, 1, null), Upcoming.next(announced, today))
        assertEquals(Coming(3, 1, day("2027-02-04")), Upcoming.next(announced.copy(seasons = listOf(3 to "2027-02-04")), today))
        // An ended series announces nothing, and one with no season after the last neither
        assertNull(Upcoming.next(announced.copy(status = "Ended"), today))
        assertNull(Upcoming.next(announced.copy(seasons = listOf(1 to "2023-01-01", 2 to "2025-03-01")), today))
    }

    @Test
    fun theRowGoesBySoonestThenTheRest() {
        val found = listOf(
            id(1) to Coming(3, 1, null),
            id(2) to Coming(2, 7, day("2026-12-20")),
            id(3) to Coming(4, 1, day("2027-09-01")),
            id(4) to Coming(2, 1, day("2026-12-09")),
            id(5) to Coming(5, 1, null),
            id(2) to Coming(2, 7, day("2026-12-20")),
        )
        assertEquals(listOf(id(4), id(2), id(3), id(1), id(5)), Upcoming.order(found).map { it.first })
    }

    @Test
    fun aDayIsSaidAsNearAsItIs() {
        assertEquals(ComingDay.Today, Upcoming.spoken(today, today))
        assertEquals(ComingDay.Tomorrow, Upcoming.spoken(today + 1, today))
        assertEquals(ComingDay.Weekday(LocalDate.of(2026, 12, 11)), Upcoming.spoken(day("2026-12-11"), today))
        assertEquals(ComingDay.Date(LocalDate.of(2026, 12, 20), withYear = false), Upcoming.spoken(day("2026-12-20"), today))
        assertEquals(ComingDay.Date(LocalDate.of(2027, 1, 16), withYear = true), Upcoming.spoken(day("2027-01-16"), today))
        // Far off, TMDb's dates are often placeholders: the year alone
        assertEquals(ComingDay.Year(2027), Upcoming.spoken(day("2027-09-01"), today))
        assertEquals(ComingDay.Unknown, Upcoming.spoken(null, today))
    }

    @Test
    fun theListIsKeptAndItsPassedDaysLeave() {
        val list = UpcomingList(today, listOf(id(1) to Coming(2, 7, today + 1), id(2) to Coming(3, 1, null), id(3) to Coming(1, 1, today)))
        val read = Upcoming.read(Upcoming.write(list))
        assertEquals(list, read)
        // Two days on: the episode of tomorrow and the premiere of today are gone, the season with no day stays
        assertEquals(listOf(id(2)), Upcoming.current(read, today + 2)!!.series.map { it.first })
        assertNull(Upcoming.current(read, today + Upcoming.KEEP_DAYS + 1))
        assertNull(Upcoming.read("something else\n"))
    }

    @Test
    fun whatWasToldTodayIsKeptForToday() {
        val text = Upcoming.writeTold(today, listOf(id(1), id(2)))
        assertEquals(setOf(id(1), id(2)), Upcoming.readTold(text, today))
        assertTrue(Upcoming.readTold(text, today + 1).isEmpty())
        assertTrue(Upcoming.readTold(null, today).isEmpty())
    }

    @Test
    fun traktsCalendarSaysTheDayInTheTvsOwnTime() {
        // From yesterday: an episode at 02:00 UTC on the 9th is the 9th in Madrid and still the 8th in New York; one without
        // its show's TMDb id, a special and one with no moment are left out
        val shows = Upcoming.calendar(JSONArray("""[
            {"first_aired": "2026-12-09T02:00:00.000Z", "episode": {"season": 2, "number": 5}, "show": {"ids": {"tmdb": 9404}}},
            {"first_aired": "2026-12-08T20:00:00.000Z", "episode": {"season": 1, "number": 3}, "show": {"ids": {"tmdb": 9303}}},
            {"first_aired": "2026-12-07T20:00:00.000Z", "episode": {"season": 1, "number": 2}, "show": {"ids": {"tmdb": 9303}}},
            {"first_aired": "2026-12-16T02:00:00.000Z", "episode": {"season": 2, "number": 6}, "show": {"ids": {"tmdb": 9404}}},
            {"first_aired": "2026-12-10T20:00:00.000Z", "episode": {"season": 1, "number": 1}, "show": {"ids": {"tmdb": null}}},
            {"first_aired": "2026-12-10T20:00:00.000Z", "episode": {"season": 0, "number": 1}, "show": {"ids": {"tmdb": 9505}}},
            {"first_aired": null, "episode": {"season": 3, "number": 1}, "show": {"ids": {"tmdb": 9606}}}]"""))
        assertEquals(listOf(9303, 9303, 9404, 9404), shows.map { it.tmdb })
        assertEquals(mapOf(9303 to Coming(1, 3, today), 9404 to Coming(2, 5, today + 1)),
            Upcoming.nextAired(shows, today, ZoneId.of("Europe/Madrid")))
        assertEquals(Coming(2, 5, today), Upcoming.nextAired(shows, today, ZoneId.of("America/New_York"))[9404])
        // Kept in Trakt's folder, it serves two days while Trakt fails
        val kept = Upcoming.readCalendar(Upcoming.writeCalendar(today, shows))
        assertEquals(today to shows, kept)
        assertEquals(shows, Upcoming.calendarServes(kept, today + Upcoming.CALENDAR_KEEP))
        assertTrue(Upcoming.calendarServes(kept, today + Upcoming.CALENDAR_KEEP + 1).isEmpty())
        assertNull(Upcoming.readCalendar("not a calendar"))
        // Its day wins over TMDb's for the same episode: TMDb's, the network's, has passed; the TV's is today
        val tmdb = SeriesNext("Returning Series", EpisodeDate(2, 5, "2026-12-07"), null, emptyList())
        assertNull(Upcoming.next(tmdb, today))
        assertEquals(Coming(2, 5, today), Upcoming.next(tmdb, today, Coming(2, 5, today)))
        assertNull(Upcoming.next(tmdb, today, Coming(2, 6, today + 7)))
    }

    @Test
    fun aFilmOfMiListaComesToAServiceOfTheirsByItsSpanishRelease() {
        val chosen = setOf("netflix", "prime", "filmin")
        val releases = TmdbRead.releaseDates("""{"id": 990, "results": [
            {"iso_3166_1": "US", "release_dates": [{"release_date": "2026-12-20T00:00:00.000Z", "type": 4, "note": "Netflix"}]},
            {"iso_3166_1": "ES", "release_dates": [
                {"release_date": "2027-01-15T00:00:00.000Z", "type": 4, "note": "Amazon Prime Video"},
                {"release_date": "2026-11-20T00:00:00.000Z", "type": 3, "note": ""},
                {"release_date": "2026-12-18T00:00:00.000Z", "type": 4, "note": null}]}]}""", "ES")!!
        // Spain's alone, by day
        assertEquals(listOf(FilmRelease("2026-11-20", 3, ""), FilmRelease("2026-12-18", 4, ""),
            FilmRelease("2027-01-15", 4, "Amazon Prime Video")), releases)
        // Its note names Prime Video: that day, noted unless JustWatch has it there too
        assertEquals(FilmComing(day("2027-01-15"), "prime", noted = true), Upcoming.filmRelease(releases, today, chosen, null))
        assertEquals(FilmComing(day("2027-01-15"), "prime", noted = false), Upcoming.filmRelease(releases, today, chosen, "prime"))
        // A note naming none of theirs: on the service of theirs that has it already, its first digital or TV release
        val unnamed = releases.map { it.copy(note = it.note.replace("Amazon Prime Video", "Disney+")) }
        assertEquals(FilmComing(day("2026-12-18"), "filmin", noted = false), Upcoming.filmRelease(unnamed, today, chosen, "filmin"))
        assertNull(Upcoming.filmRelease(unnamed, today, chosen, null))
        // Theatres alone bring it to no service; a release passed says nothing
        assertNull(Upcoming.filmRelease(listOf(FilmRelease("2026-12-20", 3, "")), today, chosen, "filmin"))
        assertNull(Upcoming.filmRelease(releases, day("2027-01-16"), chosen, "prime"))
        assertEquals("max", Upcoming.namedService("HBO Max", setOf("max")))
        assertEquals("movistar", Upcoming.namedService("Movistar+", setOf("movistar")))
        assertNull(Upcoming.namedService("Movistar+", chosen))
        // Within the horizon only, from today
        assertTrue(Upcoming.soon(day("2027-03-08"), today))
        assertFalse(Upcoming.soon(day("2027-03-09"), today))
        assertFalse(Upcoming.soon(today - 1, today))
        // Its card from what Mi lista keeps of it; none without a poster
        val saved = SavedTitle(TmdbRef(Kind.MOVIE, 990), "Cartas desde Ushuaia", "/cartas.jpg", "2026-10-02", 0L)
        val at = Whereabouts("filmin", today, backdrop = "/fondo.jpg", overview = "Una cartógrafa sigue unas cartas.",
            genres = listOf("Drama", "Drama", "Aventura", "Historia"), minutes = 112, rating = 7.0f)
        val card = Upcoming.savedCard(saved, at, "prime")!!
        assertEquals(listOf("Drama", "Aventura"), card.genres)
        assertEquals(2026 to "prime", card.year to card.service)
        assertFalse(card.rental)
        assertNull(Upcoming.savedCard(saved.copy(poster = null), at, "prime"))
    }

    @Test
    fun theServicesCardsComeAfterTheLibrarysAsTheirServicesAreNow() {
        val series = OutsideCard(TmdbRef(Kind.SERIES, 9404), "Los vigías del estrecho", 2025, "/vigias.jpg", "/vigias-fondo.jpg",
            "Dos fareros de orillas opuestas.", listOf("Drama"), null, 1, 7.6f, "netflix", rental = false)
        val film = OutsideCard(TmdbRef(Kind.MOVIE, 990), "Cartas desde Ushuaia", 2026, "/cartas.jpg", null, "", emptyList(), 112,
            null, null, "prime", rental = false)
        val list = UpcomingList(today, listOf(id(1) to Coming(2, 7, today + 1)),
            listOf(ComingCard(series, Coming(2, 1, today + 1)), ComingCard(film, Coming(0, 0, today + 38), noted = true, listed = true)))
        val read = Upcoming.read(Upcoming.write(list))
        assertEquals(list, read)
        // A list kept before them reads with none
        assertTrue(Upcoming.read("vesper-upcoming 1 $today\n${id(1)}\t2\t7\t${today + 1}\n")!!.theirs.isEmpty())
        // Their days passed leave
        assertEquals(listOf(film.ref), Upcoming.current(read, today + 2)!!.theirs.map { it.card.ref })
        // By day, then by name
        assertEquals(listOf(series.ref, film.ref), Upcoming.orderTheirs(list.theirs.reversed()).map { it.card.ref })
        val services = listOf("netflix", "prime").map { key -> Services.ALL.first { it.key == key } }
        val shown = Upcoming.shown(list.theirs, services, rentals = false, logos = emptyMap(), saved = setOf(film.ref), notForMe = emptySet())
        assertEquals(listOf("Los vigías del estrecho", "Cartas desde Ushuaia"), shown.map { it.name })
        assertEquals(listOf(Coming(2, 1, today + 1), Coming(0, 0, today + 38)), shown.map { it.coming })
        assertEquals(listOf(false, true), shown.map { it.elsewhere!!.noted })
        // Put aside, the calendar's series leaves; Mi lista's film stays while saved there, put aside or not
        assertEquals(listOf("Cartas desde Ushuaia"),
            Upcoming.shown(list.theirs, services, false, emptyMap(), setOf(film.ref), setOf(series.ref, film.ref)).map { it.name })
        assertTrue(Upcoming.shown(list.theirs, services, false, emptyMap(), emptySet(), emptySet()).none { it.name == film.name })
        // A service switched off loses its cards; a rental shows only while rentals count
        assertTrue(Upcoming.shown(list.theirs, services.take(1), false, emptyMap(), setOf(film.ref), emptySet()).none { it.name == film.name })
        val rented = listOf(ComingCard(series.copy(rental = true), Coming(2, 1, today + 1)))
        assertTrue(Upcoming.shown(rented, services, false, emptyMap(), emptySet(), emptySet()).isEmpty())
        assertEquals(1, Upcoming.shown(rented, services, true, emptyMap(), emptySet(), emptySet()).size)
    }
}
