package com.vesper.tv

import com.vesper.tv.resumen.Resumen
import com.vesper.tv.resumen.Resumen.Brief
import com.vesper.tv.resumen.Resumen.Ranked
import com.vesper.tv.resumen.Resumen.Summary
import com.vesper.tv.resumen.Story
import com.vesper.tv.ui.ResumenCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** Tu resumen told as a story: its pace, its keys at the ends, and the light under each card. Every title here is invented. */
class StoryTest {
    private val three = Story(listOf(6_500L, 7_500L, 8_000L))

    @Test
    fun itOpensOnTheFirstCardPlayingWithEveryBarEmpty() {
        assertEquals(0, three.card)
        assertTrue(three.running)
        assertFalse(three.paused)
        assertFalse(three.ended)
        assertEquals(listOf(0f, 0f, 0f), (0..2).map(three::fill))
    }

    @Test
    fun theCardsBarFillsOverItsTimeThoseBeforeFullThoseAfterEmpty() {
        val half = three.next().tick(3_750L)
        assertEquals(1, half.card)
        assertEquals(listOf(1f, .5f, 0f), (0..2).map(half::fill))
    }

    @Test
    fun atTheEndOfItsTimeTheNextCardComesFromItsStart() {
        val almost = three.tick(6_400L)
        assertEquals(0, almost.card)
        // What a frame carries past the card's end is not taken into the next one
        val after = almost.tick(250L)
        assertEquals(1, after.card)
        assertEquals(0L, after.elapsed)
        assertTrue(after.running)
    }

    @Test
    fun itStopsOnTheLastCardOnceItsTimeHasRunEveryBarFull() {
        var story = three
        repeat(2_000) { story = story.tick(16L) }
        assertEquals(2, story.card)
        assertTrue(story.ended)
        assertFalse(story.running)
        // No sign of a pause at the end: it has stopped, not waited
        assertFalse(story.paused)
        assertEquals(listOf(1f, 1f, 1f), (0..2).map(story::fill))
        assertSame(story, story.tick(16L))
    }

    @Test
    fun pausedItsTimeStandsAndOkPlaysOn() {
        val paused = three.tick(1_000L).toggle()
        assertTrue(paused.paused)
        assertFalse(paused.running)
        assertEquals(1_000L, paused.tick(5_000L).elapsed)
        val playing = paused.toggle()
        assertTrue(playing.running)
        assertEquals(1_016L, playing.tick(16L).elapsed)
    }

    @Test
    fun anyOtherKeyPausesWhereItIs() {
        val paused = three.next().tick(2_000L).pause()
        assertEquals(1, paused.card)
        assertEquals(2_000L, paused.elapsed)
        assertTrue(paused.paused)
        assertTrue(paused.pause().paused)
    }

    @Test
    fun rightStepsToTheNextCardsStartAndPlaysOnEvenFromAPause() {
        val stepped = three.tick(3_000L).pause().next()
        assertEquals(1, stepped.card)
        assertEquals(0L, stepped.elapsed)
        assertTrue(stepped.running)
    }

    @Test
    fun rightOnTheLastCardEndsTheStory() {
        val last = three.next().next().tick(1_000L)
        val ended = last.next()
        assertEquals(2, ended.card)
        assertTrue(ended.ended)
        assertEquals(1f, ended.fill(2))
    }

    @Test
    fun leftStepsBackToTheCardBeforeAndOnTheFirstStartsItAgain() {
        val back = three.next().next().tick(4_000L).pause().previous()
        assertEquals(1, back.card)
        assertEquals(0L, back.elapsed)
        assertTrue(back.running)
        assertEquals(listOf(1f, 0f, 0f), (0..2).map(back::fill))
        val again = three.tick(5_000L).previous()
        assertEquals(0, again.card)
        assertEquals(0L, again.elapsed)
        assertTrue(again.running)
    }

    @Test
    fun afterTheEndLeftGoesBackAndOkTellsItAgainFromTheFirstCard() {
        val ended = three.next().next().next()
        assertTrue(ended.ended)
        val back = ended.previous()
        assertEquals(1, back.card)
        assertTrue(back.running)
        val again = ended.toggle()
        assertEquals(Story(three.times), again)
        // The remote's play too; its pause leaves the end as it is
        assertEquals(Story(three.times), ended.play())
        assertSame(ended, ended.pause())
    }

    @Test
    fun playPlaysOnWhereItWaited() {
        val paused = three.tick(2_000L).pause()
        val playing = paused.play()
        assertTrue(playing.running)
        assertEquals(2_000L, playing.elapsed)
    }

    @Test
    fun aFrameOfNoTimeChangesNothing() {
        val story = three.tick(500L)
        assertSame(story, story.tick(0L))
        assertSame(story, story.tick(-16L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aStoryNeedsCards() {
        Story(emptyList())
    }

    // ----- the cards' times and light -------------------------------------------------------------------------

    private val salinas = Brief(UUID(0, 9101), "Las Salinas", 2024, true, listOf("Drama"), false)
    private val torre = Brief(UUID(0, 9102), "Torre de Sal", 2021, false, listOf("Mystery"), false)
    private val kumo = Brief(UUID(0, 9103), "Kumo no Ito", 2025, true, listOf("Animation"), true)
    private val ambar = Brief(UUID(0, 9104), "Valle Ámbar", 2019, false, listOf("Drama"), false)
    private val gris = Brief(UUID(0, 9105), "Puerto Gris", 2022, false, listOf("Thriller"), false)

    private fun summary(texts: Map<String, String> = emptyMap(), titles: List<Brief> = listOf(salinas, torre, kumo, ambar, gris)) = Summary(
        kind = Resumen.PeriodKind.MONTH, key = "2026-11", start = LocalDate.of(2026, 11, 1), end = LocalDate.of(2026, 12, 1),
        minutes = 1_500, hours = 25, films = 3, episodes = 14, series = 2, days = listOf(60, 90, 0, 120, 200, 600, 430),
        weekday = 5, weekdayShare = 40, streak = 4, streakFrom = LocalDate.of(2026, 11, 13), streakTo = LocalDate.of(2026, 11, 16),
        activeDays = 12, animeShare = 18, genres = listOf(Resumen.GenreShare("Drama", 52), Resumen.GenreShare("Anime", 18)),
        others = emptyList(), titles = titles.mapIndexed { index, brief -> Ranked(brief, 600 - index * 100, 1, if (brief.series) 6 else 0) },
        genreTitle = salinas.id, animeTitle = kumo.id,
        topSeries = Resumen.TopSeries(salinas, 8, 6, 380), topFilm = Resumen.TopFilm(torre, 2, "again"), texts = texts)

    @Test
    fun aCardTakesAboutSixAndAHalfSecondsAndMoreWithMoreToRead() {
        val plain = summary()
        assertEquals(6_500L, Story.timeOf(Resumen.HOURS, plain))
        assertEquals(6_500L, Story.timeOf(Resumen.CLOSING, plain))
        assertEquals(7_500L, Story.timeOf(Resumen.TOP, plain))
        val lines = summary(mapOf(Resumen.HOURS to "Noviembre fue de «Las Salinas»", Resumen.FAVOURITES to "Volviste a «Torre de Sal»"))
        assertEquals(7_500L, Story.timeOf(Resumen.HOURS, lines))
        assertEquals(8_500L, Story.timeOf(Resumen.FAVOURITES, lines))
        assertEquals(Resumen.cards(lines).map { Story.timeOf(it, lines) }, Story.timesOf(lines))
    }

    @Test
    fun eachCardIsLitByATitleOfItsOwnWhileThereAreEnough() {
        val s = summary()
        val cards = Resumen.cards(s)
        assertEquals(listOf(Resumen.HOURS, Resumen.TOP, Resumen.FAVOURITES, Resumen.GENRES_CARD, Resumen.DAYS, Resumen.ANIME,
            Resumen.CLOSING), cards)
        // Tu tiempo the series of the month; the top five the next of its titles; the favourites and the genres their own,
        // taken already (the series); anime its own; then Tus días and the close the month's titles no card has
        assertEquals(listOf(salinas.id, torre.id, salinas.id, salinas.id, ambar.id, kumo.id, gris.id),
            ResumenCards.grounds(cards, s) { true })
    }

    @Test
    fun aTitleWithNoPictureLightsNothingAndOneIsUsedAgainWhenNoneIsLeft() {
        val s = summary(titles = listOf(salinas, torre))
        val cards = listOf(Resumen.HOURS, Resumen.DAYS, Resumen.CLOSING)
        assertEquals(listOf(salinas.id, torre.id, salinas.id), ResumenCards.grounds(cards, s) { true })
        assertEquals(listOf(torre.id, torre.id, torre.id), ResumenCards.grounds(cards, s) { it == torre.id })
        assertEquals(listOf(null, null, null), ResumenCards.grounds(cards, s) { false })
    }
}
