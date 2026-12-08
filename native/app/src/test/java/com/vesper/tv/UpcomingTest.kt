package com.vesper.tv

import com.vesper.tv.daily.ComingDay
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.daily.UpcomingList
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.tmdb.EpisodeDate
import com.vesper.tv.tmdb.SeriesNext
import com.vesper.tv.tmdb.TmdbRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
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
}
