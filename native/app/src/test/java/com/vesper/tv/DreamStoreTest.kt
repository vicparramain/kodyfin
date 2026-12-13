package com.vesper.tv

import com.vesper.tv.dream.TitleJson
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.look.LogoTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** What Inicio keeps for the screensaver (Inicio en reposo) and Buscar, and the logos' tone. */
class DreamStoreTest {
    private var next = 0

    private fun title(name: String, kind: Kind = Kind.MOVIE, year: Int? = 2020, backdrop: Boolean = true, season: Int? = null,
                      episode: Int? = null, left: Int? = null, added: Long? = null) = Title(
        id = UUID(0x5EED, (++next).toLong()), kind = kind, name = name, year = year, season = season, episode = episode,
        backdrop = if (backdrop) "https://pictures.invalid/$next.jpg" else null, remainingMinutes = left, dateAdded = added)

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
    fun aKeptTitleReadsBackWithWhatTheSpotlightNeeds() {
        val kept = title("Lantern Hill", Kind.EPISODE, season = 2, episode = 5, left = 17, added = 1_799_000_000L)
            .copy(episodeName = "The Long Way", genres = listOf("Drama", "Misterio"), overview = "A plot.", logo = "https://pictures.invalid/logo.png",
                art = "https://pictures.invalid/poster.png", rating = 7.5f, ageRating = "12", badges = listOf("4K", "HDR"),
                reason = "Porque viste Saltmarsh")
        val back = TitleJson.read(TitleJson.write(kept))
        assertEquals(kept, back)
        val bare = title("Saltmarsh", year = null, backdrop = false)
        assertEquals(bare, TitleJson.read(TitleJson.write(bare)))
    }
}
