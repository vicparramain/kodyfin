package com.vesper.tv

import com.vesper.tv.daily.ComingDay
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.marathon.Goal
import com.vesper.tv.marathon.Marathon
import com.vesper.tv.marathon.MarathonWords
import com.vesper.tv.marathon.Marathons
import com.vesper.tv.marathon.Plan
import com.vesper.tv.marathon.PlanEpisode
import com.vesper.tv.marathon.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Plan de maratón (marathon/Marathon, Kodyfin's tests/test_marathon.py): goals, where a plan stands, what the page and
 * Inicio say. Invented ids and titles; the days in UTC unless a test says otherwise.
 */
class MarathonTest {
    private val today = LocalDate.of(2026, 12, 2) // a Wednesday
    private val utc: ZoneId = ZoneOffset.UTC
    private val series = UUID(0x0A11, 1)
    private val words = Spanish()

    /** Vesper's Spanish strings (values-es: marathon_*, upcoming_today and mañana), word for word. */
    private class Spanish : MarathonWords {
        private val weekdays = "lunes martes miércoles jueves viernes sábado domingo".split(" ")
        private val months = ("enero febrero marzo abril mayo junio julio agosto septiembre octubre noviembre diciembre").split(" ")
        override fun premiere(season: Int, day: String) = "Estreno de la T$season, $day"
        override fun until(day: String) = "hasta $day"
        override fun perDay(count: Int) = "$count al día"
        override fun minutes(minutes: Int) = "unos $minutes min"
        override fun hours(hours: String) = "unas $hours h"
        override fun left(count: Int) = if (count == 1) "Te queda 1 episodio" else "Te quedan $count episodios"
        override fun pace(count: Int) = if (count == 1) "1 episodio al día" else "$count episodios al día"
        override fun toGo(count: Int, until: String) = "$count por ver $until"
        override fun today(done: Int, share: Int) = "Hoy llevas $done de $share"
        override fun notice(count: Int, title: String) = if (count == 1) "Hoy te toca uno de «$title»" else "Hoy te tocan $count de «$title»"
        override fun finished(title: String) = "Has terminado «$title» a tiempo"
        override val decimal = ","
        override fun day(spoken: ComingDay) = when (spoken) {
            ComingDay.Today -> "hoy"
            ComingDay.Tomorrow -> "mañana"
            is ComingDay.Weekday -> "el ${weekdays[spoken.date.dayOfWeek.value - 1]} ${spoken.date.dayOfMonth}"
            is ComingDay.Date -> "el ${spoken.date.dayOfMonth} de ${months[spoken.date.monthValue - 1]}" +
                if (spoken.withYear) " de ${spoken.date.year}" else ""
            else -> ""
        }
    }

    private fun ticks(minutes: Int) = minutes * 600_000_000L

    private fun episode(number: Int, season: Int = 1, minutes: Int? = 45, played: Boolean = false, last: String? = null,
                        positionMinutes: Int = 0) =
        PlanEpisode(UUID(season.toLong(), number.toLong()), season, minutes?.let(::ticks), played, ticks(positionMinutes),
            last?.let(Instant::parse))

    private fun plan(last: LocalDate = LocalDate.of(2026, 12, 10)) =
        Plan(series, "Orilla Norte", UUID(1, 1), last, 3, today, LocalDate.of(2026, 12, 1))

    @Test
    fun goalsOfferThePremieresEveThenSpansWithAPaceOfTheirOwn() {
        val minutes = Marathon.durations((1..14).map { episode(it) }) // 14 left, 45 min each
        val premiere = Marathon.premiere(Coming(3, 1, LocalDate.of(2026, 12, 11).toEpochDay()), today)
        assertEquals(LocalDate.of(2026, 12, 11) to 3, premiere)
        val goals = Marathon.goals(minutes, today, premiere)
        // The premiere's eve: 9 days from today, both counted, 2 a day
        assertEquals(Goal(LocalDate.of(2026, 12, 10), 9, 2, 90.0, 3), goals[0])
        // Three days (5 a day), a week (2 a day: the premiere's pace, but its own day), two weeks (1 a day): then an
        // episode a day is enough, and nothing longer is offered
        assertEquals(listOf(3 to 5, 7 to 2, 14 to 1), goals.drop(1).map { it.days to it.share })
        assertEquals("Estreno de la T3, el 11 de diciembre", Marathon.goalLabel(goals[0], today, words))
        assertEquals("Hasta el martes 8", Marathon.goalLabel(goals[2], today, words))
        assertEquals("2 al día · unos 90 min", Marathon.goalValue(goals[0], words))
        assertEquals("2 episodios al día, unos 90 min, hasta el 10 de diciembre", Marathon.summary(goals[0], today, words))
        assertEquals("Te quedan 14 episodios, unas 10,5 h", Marathon.leftLine(minutes, words))
    }

    @Test
    fun goalsLeaveOutDaysTooLongAndPacesAlreadyOffered() {
        val minutes = Marathon.durations((1..40).map { episode(it, minutes = 60) }) // 40 hours
        val goals = Marathon.goals(minutes, today)
        // Three days would take 14 hours a day; 21 and 30 days both ask 2 a day: the first of them alone
        assertEquals(listOf(7 to 6, 14 to 3, 21 to 2, 60 to 1), goals.map { it.days to it.share })
        assertTrue(goals.all { it.minutes <= Marathon.LONGEST_DAY })
    }

    @Test
    fun thePremiereIsALaterSeasonsFirstEpisodeFromTomorrowOn() {
        val day = LocalDate.of(2026, 12, 11).toEpochDay()
        assertNull(Marathon.premiere(Coming(3, 2, day), today)) // a season under way
        assertNull(Marathon.premiere(Coming(1, 1, day), today)) // a new series
        assertNull(Marathon.premiere(Coming(3, 1, today.toEpochDay()), today)) // today: no eve left
        assertNull(Marathon.premiere(Coming(3, 1, null), today)) // no day yet
        assertNull(Marathon.premiere(null, today))
        assertEquals(LocalDate.of(2026, 12, 3) to 2, Marathon.premiere(Coming(2, 1, LocalDate.of(2026, 12, 3).toEpochDay()), today))
        // The eve is today: the whole of it today
        val goal = Marathon.goals(Marathon.durations(listOf(episode(1), episode(2))), today, LocalDate.of(2026, 12, 3) to 2)[0]
        assertEquals(1 to 2, goal.days to goal.share)
    }

    @Test
    fun durationsTakeWhatIsLeftOfOneBegunAndTheAverageForOneUnknown() {
        val begun = episode(1, minutes = 50, positionMinutes = 20)
        val unknown = episode(2, minutes = null)
        assertEquals(listOf(30.0, 45.0, 40.0), Marathon.durations(listOf(begun, unknown, episode(3, minutes = 40))))
        assertEquals(listOf(0.0), Marathon.durations(listOf(episode(1, minutes = null))))
    }

    @Test
    fun durationWords() {
        assertEquals("", Marathon.duration(0.0, words))
        assertEquals("unos 5 min", Marathon.duration(2.0, words))
        assertEquals("unos 90 min", Marathon.duration(88.0, words))
        assertEquals("unos 115 min", Marathon.duration(117.0, words))
        assertEquals("unas 2 h", Marathon.duration(120.0, words))
        assertEquals("unas 2,5 h", Marathon.duration(155.0, words))
        // Halves to even, as Kodyfin's
        assertEquals("unos 110 min", Marathon.duration(112.5, words))
    }

    @Test
    fun progressFollowsWhatWasWatchedAndTheShareAdjusts() {
        // Nine days from today to the plan's last day; specials do not count
        val episodes = ((1..18).map { episode(it) } + episode(1, season = 0)).toMutableList()
        var state = Marathon.progress(plan(), episodes, today, utc)
        assertEquals(Progress(18, 0, 2, 9, LocalDate.of(2026, 12, 10)), state)
        assertEquals("Hoy te tocan 2 de «Orilla Norte»", Marathon.notice(state, "Orilla Norte", words))
        // One watched today (and one at 23:30 UTC yesterday, which does not count): one to go today
        episodes[0] = episode(1, played = true, last = "2026-12-02T20:15:00Z")
        episodes[1] = episode(2, played = true, last = "2026-12-01T23:30:00Z")
        state = Marathon.progress(plan(), episodes, today, utc)
        assertEquals(Triple(16, 1, 2), Triple(state.left, state.done, state.share))
        assertEquals("Hoy te toca uno de «Orilla Norte»", Marathon.notice(state, "Orilla Norte", words))
        assertEquals("Hoy llevas 1 de 2 · 16 por ver hasta el 10 de diciembre", Marathon.status(state, today, words))
        // Behind: three days later with nothing more watched, the days left take more
        val behind = Marathon.progress(plan(), episodes, today.plusDays(3), utc)
        assertEquals(listOf(16, 0, 6, 3), listOf(behind.left, behind.done, behind.days, behind.share))
        // Ahead: today's share watched and more, nothing left to say today
        for (number in 3..6) episodes[number - 1] = episode(number, played = true, last = "2026-12-02T21:00:00Z")
        val ahead = Marathon.progress(plan(), episodes, today, utc)
        assertEquals(12 to 5, ahead.left to ahead.done)
        assertEquals("", Marathon.notice(ahead, "Orilla Norte", words))
        assertTrue(Marathon.status(ahead, today, words).startsWith("Hoy llevas 5 de 5"))
        assertEquals(2, Marathon.progress(plan(), episodes, today.plusDays(1), utc).share)
    }

    @Test
    fun theDayWatchedFollowsTheDevicesZone() {
        val late = Instant.parse("2026-12-02T23:30:00Z")
        assertEquals(today, Marathon.localDay(late, utc))
        assertEquals(today.plusDays(1), Marathon.localDay(late, ZoneOffset.ofHours(1)))
        assertNull(Marathon.localDay(null, utc))
    }

    @Test
    fun aPlanEndsDoneOrPastItsDay() {
        val done = (1..3).map { episode(it, played = true, last = "2026-11-30T20:00:00Z") }
        val state = Marathon.progress(plan(), done, today, utc)
        assertTrue(Marathon.over(state) && Marathon.finished(state))
        val late = Marathon.progress(plan(LocalDate.of(2026, 12, 1)), listOf(episode(1)), today, utc)
        assertTrue(Marathon.over(late))
        assertFalse(Marathon.finished(late))
        assertFalse(Marathon.over(Marathon.progress(plan(), listOf(episode(1)), today, utc)))
    }

    @Test
    fun thePlansFileReadsBackAndRefusesAnotherLayout() {
        val goal = Goal(LocalDate.of(2026, 12, 10), 9, 2, 90.0, 3)
        val made = Marathon.make(series, "Orilla Norte", UUID(1, 1), goal, today)
        assertEquals(made, Marathon.decode(Marathon.encode(made)))
        assertEquals(LocalDate.of(2026, 12, 10), made.last)
        // Told as it was made: Inicio's notice waits for tomorrow
        assertFalse(Marathon.noticeDue(made, today))
        assertTrue(Marathon.noticeDue(made, today.plusDays(1)))
        assertFalse(Marathon.noticeDue(null, today))
        assertNull(Marathon.decode(Marathon.encode(made).replace("\"version\":1", "\"version\":99")))
        assertNull(Marathon.decode("not json"))
        assertNull(Marathon.decode(null))
        assertNull(Marathon.decode("""{"version":1,"series":"not an id","start":"${UUID(1, 1)}","last":"2026-12-10","made":"2026-12-02"}"""))
    }

    @Test
    fun leadPutsTheSeriesFirst() {
        val cards = listOf("film-a" to null, "ep-x" to UUID(0x0B, 1), "ep-y" to series, "ep-z" to UUID(0x0B, 2))
        val (led, found) = Marathon.lead(cards, series) { it.second }
        assertTrue(found)
        assertEquals(listOf("ep-y", "film-a", "ep-x", "ep-z"), led.map { it.first })
        val (same, missing) = Marathon.lead(cards, UUID(0x0B, 9)) { it.second }
        assertFalse(missing)
        assertEquals(cards, same)
    }

    @Test
    fun daysAreSaidAsFromToday() {
        fun said(day: LocalDate) = words.day(Marathon.spoken(day, today))
        assertEquals("hoy", said(today))
        assertEquals("mañana", said(today.plusDays(1)))
        assertEquals("el viernes 4", said(LocalDate.of(2026, 12, 4)))
        assertEquals("el 9 de diciembre", said(LocalDate.of(2026, 12, 9)))
        assertEquals("el 2 de enero de 2027", said(LocalDate.of(2027, 1, 2)))
    }

    private fun card(id: Long, series: UUID?) =
        Title(UUID(0x0C, id), if (series == null) Kind.MOVIE else Kind.EPISODE, "Tarjeta $id", seriesId = series)

    @Test
    fun seguirViendoLeadsWithThePlansSeriesAndAsksForItsCardWhenMissing() {
        val other = card(1, null)
        val theirs = card(2, UUID(0x0B, 1))
        val ours = card(3, series)
        val top = Row(InicioRows.TOP10, "Top 10", RowShape.POSTER, listOf(card(9, null)))
        fun data(vararg titles: Title) =
            InicioData(emptyList(), listOf(Row(InicioRows.CONTINUE, "Seguir viendo", RowShape.LANDSCAPE, titles.toList()), top))
        val standing = Marathons.Standing(series, card(4, series), null)
        // In the row: first
        val led = Marathons.lead(data(other, theirs, ours), standing, "Seguir viendo")
        assertEquals(listOf(ours, other, theirs), led.rows[0].titles)
        // Missing: the card asked for comes first
        val asked = Marathons.lead(data(other, theirs), standing, "Seguir viendo")
        assertEquals(listOf(card(4, series), other, theirs), asked.rows[0].titles)
        // No Seguir viendo at all: one made for it
        val none = Marathons.lead(InicioData(emptyList(), listOf(top)), standing, "Seguir viendo")
        assertEquals(listOf(InicioRows.CONTINUE, InicioRows.TOP10), none.rows.map { it.key })
        assertEquals(listOf(card(4, series)), none.rows[0].titles)
        // No plan, or one that ended: as it was
        val plain = data(other, theirs)
        assertSame(plain, Marathons.lead(plain, null, "Seguir viendo"))
        assertSame(plain, Marathons.lead(plain, Marathons.Standing(null, null, null), "Seguir viendo"))
        // No card of the series to ask for: as it was
        assertSame(plain, Marathons.lead(plain, Marathons.Standing(series, null, null), "Seguir viendo"))
    }
}
