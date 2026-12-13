package com.vesper.tv

import com.vesper.tv.ui.HourOrder
import com.vesper.tv.ui.Moment
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/** Inicio según la hora: the same rows, risen by the time of day and the week's rhythm; those placed by hand stay. */
class HourOrderTest {
    // Inicio's rows in the household's order (keys as Inicio's rows have them)
    private val rows = listOf("continue", "top10", "picks", "because", "themed:0", "live", "recommended", "movies", "series",
        "listening", "themed:1", "genres", "unwatched", "upcoming", "games", "themed:2", "saga", "libraries", "library:anime",
        "library:films", "library:kids")
    private val family = setOf("library:anime", "library:kids")

    private fun arrange(moment: Moment, pinned: Set<String> = emptySet(), listening: Boolean = false) =
        HourOrder.arrange(rows, { it }, pinned, moment, listening) { it in family }

    @Test
    fun theMomentsOfTheDayAndTheWeek() {
        // Monday 8 December 2026
        assertEquals(Moment.LATE, HourOrder.moment(LocalDateTime.of(2026, 12, 8, 1, 30)))
        assertEquals(Moment.DAY, HourOrder.moment(LocalDateTime.of(2026, 12, 8, 10, 0)))
        assertEquals(Moment.EVENING, HourOrder.moment(LocalDateTime.of(2026, 12, 8, 21, 0)))
        // Saturday 12 and Sunday 13 December
        assertEquals(Moment.WEEKEND_MORNING, HourOrder.moment(LocalDateTime.of(2026, 12, 12, 9, 0)))
        assertEquals(Moment.WEEKEND_MORNING, HourOrder.moment(LocalDateTime.of(2026, 12, 13, 13, 59)))
        assertEquals(Moment.DAY, HourOrder.moment(LocalDateTime.of(2026, 12, 13, 16, 0)))
        assertEquals(Moment.EVENING, HourOrder.moment(LocalDateTime.of(2026, 12, 12, 20, 0)))
    }

    @Test
    fun inTheDayTheHouseholdsOrderHoldsTop10RightAfterSeguirViendo() {
        assertEquals(rows, arrange(Moment.DAY))
        val withYoutube = listOf("continue", "youtube", "top10", "picks", "because")
        assertEquals(listOf("continue", "top10", "youtube", "picks", "because"),
            HourOrder.arrange(withYoutube, { it }, emptySet(), Moment.DAY, listening = false))
    }

    @Test
    fun inTheEveningTop10ThenTheFilmSuggestionsRise() {
        assertEquals(listOf("continue", "top10", "picks", "recommended", "because", "themed:0", "live"), arrange(Moment.EVENING).take(7))
    }

    @Test
    fun onWeekendMorningsTheAnimeAndFamilyRowsRise() {
        assertEquals(listOf("continue", "library:anime", "library:kids", "top10", "picks"), arrange(Moment.WEEKEND_MORNING).take(5))
    }

    @Test
    fun lateAtNightSeguirViendoAndShortThingsFirst() {
        assertEquals(listOf("continue", "series", "top10", "picks"), arrange(Moment.LATE).take(4))
    }

    @Test
    fun withMusicPlayingSeguirEscuchandoComesFirst() {
        assertEquals(listOf("listening", "continue", "top10"), arrange(Moment.EVENING, listening = true).take(3))
        assertEquals(listOf("listening", "continue", "top10"), arrange(Moment.DAY, listening = true).take(3))
    }

    @Test
    fun aRowPlacedByHandStaysWhereTheHouseholdPutIt() {
        // Termina la saga and Top 10 moved by hand: their places hold, the others rise around them
        val pinnedRows = setOf("saga", "top10")
        val evening = arrange(Moment.EVENING, pinned = pinnedRows)
        assertEquals(rows.indexOf("saga"), evening.indexOf("saga"))
        assertEquals(rows.indexOf("top10"), evening.indexOf("top10"))
        assertEquals(listOf("continue", "top10", "picks", "recommended", "because"), evening.take(5))
        // A kind's every row goes by its stem: the library rows moved by hand all stay
        val morning = arrange(Moment.WEEKEND_MORNING, pinned = setOf("library"))
        assertEquals(rows.takeLast(3), morning.takeLast(3))
    }

    @Test
    fun noMomentHidesARow() {
        for (moment in Moment.entries) for (listening in listOf(false, true)) {
            assertEquals(rows.sorted(), arrange(moment, setOf("saga"), listening).sorted())
        }
    }
}
