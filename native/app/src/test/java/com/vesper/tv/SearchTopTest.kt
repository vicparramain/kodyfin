package com.vesper.tv

import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.ui.SearchTop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** Buscar with nothing typed: this week's Top 10, Jellyfin's titles alone, and the light behind them. */
class SearchTopTest {
    private val sharp = "https://media.invalid/Items/5eed/Images/Backdrop?quality=90&fillWidth=1920&fillHeight=1080&tag=v1"

    private fun title(seed: Long, backdrop: String? = null, blurred: String? = null, elsewhere: Boolean = false) = Title(
        id = UUID(0x70B, seed), kind = Kind.MOVIE, name = "Invented $seed", backdrop = backdrop, blurred = blurred,
        art = "https://media.invalid/poster/$seed.jpg",
        elsewhere = if (elsewhere) ElsewhereMark(TmdbRef(Kind.MOVIE, 990_000 + seed.toInt()), "netflix", "Netflix", null) else null)

    @Test
    fun aBackdropIsAskedSmallAndBlurredKeepingItsPictureAndVersion() {
        assertEquals("https://media.invalid/Items/5eed/Images/Backdrop?quality=90&fillWidth=480&fillHeight=270&tag=v1&blur=14",
            Server.blurred(sharp))
        // Asked again, the same address
        assertEquals(Server.blurred(sharp), Server.blurred(Server.blurred(sharp)))
        // Without a size, the light's own
        assertEquals("https://media.invalid/b.jpg?fillWidth=480&fillHeight=270&blur=14", Server.blurred("https://media.invalid/b.jpg"))
    }

    @Test
    fun theTopTenKeepsJellyfinsTitlesInTheirOrderAndTheFirstBackdropForItsLight() {
        val noBackdrop = title(1)
        val withBackdrop = title(2, backdrop = sharp)
        val theirs = title(3, backdrop = "https://media.invalid/theirs.jpg", elsewhere = true)
        val later = title(4, blurred = "https://media.invalid/later-blurred.jpg")
        val top = SearchTop.of(listOf(theirs, noBackdrop, withBackdrop, later))!!
        assertEquals(listOf(noBackdrop, withBackdrop, later), top.titles)
        assertEquals(Server.blurred(sharp), top.ambient)
        // A title whose blurred backdrop is known gives it as it is
        assertEquals("https://media.invalid/later-blurred.jpg", SearchTop.of(listOf(later, withBackdrop))!!.ambient)
        // Nothing of Jellyfin's: no row
        assertNull(SearchTop.of(listOf(theirs)))
        assertNull(SearchTop.of(emptyList()))
        // No backdrop at all: the row with no light
        assertNull(SearchTop.of(listOf(noBackdrop))!!.ambient)
    }
}
