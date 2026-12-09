package com.vesper.tv

import com.vesper.tv.dream.ClockGuard
import com.vesper.tv.dream.DreamLine
import com.vesper.tv.dream.DreamOrder
import com.vesper.tv.dream.DreamRows
import com.vesper.tv.dream.DreamSource
import com.vesper.tv.dream.DreamTitle
import com.vesper.tv.dream.LogoTone
import com.vesper.tv.dream.TitleJson
import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The screensaver's pure parts: which titles in what order, their lines, the clock's spots, dark logos. */
class DreamTest {
    private var next = 0

    private fun title(name: String, kind: Kind = Kind.MOVIE, year: Int? = 2020, backdrop: Boolean = true, season: Int? = null,
                      episode: Int? = null, left: Int? = null, added: Long? = null) = Title(
        id = UUID(0x5EED, (++next).toLong()), kind = kind, name = name, year = year, season = season, episode = episode,
        backdrop = if (backdrop) "https://pictures.invalid/$next.jpg" else null, remainingMinutes = left, dateAdded = added)

    @Test
    fun sourcesTakeTurnsEachTitleOnceWithItsFirstSourcesLine() {
        val resumed = title("Lantern Hill", Kind.EPISODE, season = 2, episode = 5, left = 17)
        val listed = title("Lantern Hill", Kind.SERIES)
        val ranked = title("The Copper Fox")
        val rows = DreamRows(
            resume = listOf(resumed, title("Glass Harbour")),
            myList = listOf(listed, title("Quiet Orchard"), title("No Picture", backdrop = false)),
            top10 = listOf(title("Saltmarsh"), ranked),
            movies = listOf(title("The Copper Fox"), title("Night Ferry")),
            series = listOf(title("Paper Moons", Kind.SERIES)),
        )
        val shown = DreamOrder.slides(rows)
        // One from each source in turn; Lantern Hill only as Seguir viendo's episode, The Copper Fox as the Top 10's
        assertEquals(listOf("Lantern Hill", "Quiet Orchard", "Saltmarsh", "Paper Moons", "Glass Harbour", "The Copper Fox", "Night Ferry"),
            shown.map { it.title.name })
        assertEquals(DreamSource.CONTINUE, shown[0].source)
        val fox = shown.single { it.title.name == "The Copper Fox" }
        assertEquals(DreamSource.TOP10, fox.source)
        assertEquals(2, fox.rank)
        assertTrue(shown.none { it.title.backdrop == null })
    }

    @Test
    fun eachStartBeginsAtAnotherTitle() {
        val shown = listOf("a", "b", "c")
        assertEquals(listOf("b", "c", "a"), DreamOrder.rotate(shown, 1))
        assertEquals(listOf("a", "b", "c"), DreamOrder.rotate(shown, 3))
        assertEquals(emptyList<String>(), DreamOrder.rotate(emptyList<String>(), 4))
    }

    @Test
    fun linesSayWhyATitleShows() {
        val now = 1_800_000_000L
        val episode = DreamTitle(title("Lantern Hill", Kind.EPISODE, season = 2, episode = 5, left = 17), DreamSource.CONTINUE)
        assertEquals(DreamLine.Continue(2, 5, 17), DreamOrder.line(episode, now, emptyMap()))
        val film = DreamTitle(title("Night Ferry", left = 64), DreamSource.CONTINUE)
        assertEquals(DreamLine.Continue(null, null, 64), DreamOrder.line(film, now, emptyMap()))
        val series = title("Paper Moons", Kind.SERIES)
        assertEquals(DreamLine.InList(Fresh.SEASON),
            DreamOrder.line(DreamTitle(series, DreamSource.MY_LIST), now, mapOf(series.id to Fresh.SEASON)))
        assertEquals(DreamLine.Ranked(3), DreamOrder.line(DreamTitle(title("Saltmarsh"), DreamSource.TOP10, 3), now, emptyMap()))
        val fresh = DreamTitle(title("Quiet Orchard", added = now - 3 * 86_400), DreamSource.NEW)
        assertEquals(DreamLine.New(series = false, thisWeek = true), DreamOrder.line(fresh, now, emptyMap()))
        val older = DreamTitle(title("Glass Harbour", Kind.SERIES, added = now - 9 * 86_400), DreamSource.NEW)
        assertEquals(DreamLine.New(series = true, thisWeek = false), DreamOrder.line(older, now, emptyMap()))
        val unknown = DreamTitle(title("Saltmarsh"), DreamSource.NEW)
        assertEquals(DreamLine.New(series = false, thisWeek = false), DreamOrder.line(unknown, now, emptyMap()))
    }

    @Test
    fun theClockGoesRoundNineSpotsTwoPixelsApart() {
        assertEquals(0 to 0, ClockGuard.spot(0))
        assertEquals(2 to 0, ClockGuard.spot(1))
        assertEquals(2 to -2, ClockGuard.spot(8))
        assertEquals(0 to 0, ClockGuard.spot(9))
        assertEquals(9, (0 until 9).map(ClockGuard::spot).toSet().size)
    }

    @Test
    fun aDarkLogoGivesWayToTheName() {
        val black = IntArray(100) { 0xFF101010.toInt() }
        val white = IntArray(100) { 0xFFF0F0F0.toInt() }
        assertTrue(LogoTone.dark(black))
        assertFalse(LogoTone.dark(white))
        // Clear pixels count for nothing, half-clear ones for half
        val mostlyClear = IntArray(100) { if (it < 90) 0x00000000 else 0xFFF0F0F0.toInt() }
        assertFalse(LogoTone.dark(mostlyClear))
        assertNull(LogoTone.luma(IntArray(10)))
        assertFalse(LogoTone.dark(IntArray(10)))
    }

    @Test
    fun aKeptTitleReadsBackWithWhatASlideNeeds() {
        val kept = title("Lantern Hill", Kind.EPISODE, season = 2, episode = 5, left = 17, added = 1_799_000_000L)
            .copy(episodeName = "The Long Way", genres = listOf("Drama", "Misterio"), overview = "A plot.", logo = "https://pictures.invalid/logo.png",
                art = "https://pictures.invalid/poster.png")
        val back = TitleJson.read(TitleJson.write(kept))
        assertEquals(kept, back)
        val bare = title("Saltmarsh", year = null, backdrop = false)
        assertEquals(bare, TitleJson.read(TitleJson.write(bare)))
    }
}
