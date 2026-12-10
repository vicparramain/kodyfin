package com.vesper.tv

import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.Podcast
import com.vesper.tv.ui.LinkLines
import com.vesper.tv.ui.LinkLines.Placed
import com.vesper.tv.ui.MusicView
import com.vesper.tv.ui.openedFromPlaying
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Sonando ahora's names (ui/MusicLinks.kt): the song's artists and album, an episode's podcast, laid along two lines as
 * the plain line was, and the page each opens over Sonando ahora, back to the one under it where it is the same.
 * Widths in board pixels, ids invented.
 */
class SonandoLinksTest {
    private val between = 36f

    @Test
    fun namesThatFitShareALine() {
        assertEquals(listOf(listOf(Placed(0), Placed(1), Placed(2))), LinkLines.plan(listOf(80f, 90f, 120f), between, 480f, 2))
        // Exactly to the edge still fits
        assertEquals(listOf(listOf(Placed(0), Placed(1))), LinkLines.plan(listOf(222f, 222f), between, 480f, 2))
    }

    @Test
    fun aNameThatDoesNotFitGoesToTheNextLine() {
        assertEquals(listOf(listOf(Placed(0), Placed(1)), listOf(Placed(2))),
            LinkLines.plan(listOf(200f, 200f, 150f), between, 480f, 2))
    }

    @Test
    fun theLastLineCutsTheNameThatReachesPastItAndLeavesOutTheRest() {
        // Line 2 holds 300; 480 - 300 - 36 = 144 left for the third name, cut to it; the fourth left out
        assertEquals(listOf(listOf(Placed(0)), listOf(Placed(1), Placed(2, 144f))),
            LinkLines.plan(listOf(400f, 300f, 250f, 60f), between, 480f, 2))
        // Too little left to say anything: the name and those after it left out
        assertEquals(listOf(listOf(Placed(0)), listOf(Placed(1))), LinkLines.plan(listOf(400f, 400f, 100f), between, 480f, 2))
    }

    @Test
    fun aNameWiderThanALineIsCutToIt() {
        assertEquals(listOf(listOf(Placed(0, 480f)), listOf(Placed(1))), LinkLines.plan(listOf(700f, 100f), between, 480f, 2))
        assertEquals(listOf(listOf(Placed(0, 480f))), LinkLines.plan(listOf(700f, 100f), between, 480f, 1))
    }

    @Test
    fun nothingToLay() {
        assertEquals(emptyList<List<Placed>>(), LinkLines.plan(emptyList(), between, 480f, 2))
        assertEquals(emptyList<List<Placed>>(), LinkLines.plan(listOf(100f), between, 480f, 0))
    }

    private val sonando = MusicView.Playing
    private val artist = MusicView.ArtistOpen(Artist("UCinventedArtist", "Laria", "Artista", "https://pictures.invalid/a.jpg"))
    private val album = MusicView.Page(Collection("MPREb_invented", "OLAK5uy_invented", "El faro", "Álbum", null, CollectionKind.ALBUM))
    private val podcast = MusicView.PodcastOpen(Podcast("1000000001", "Pódcast inventado", "Nadie", null, "https://feeds.invalid/a.xml"))

    @Test
    fun aNameOpensItsPageOverSonandoAhora() {
        val link = MusicView.ArtistOpen(Artist("UCinventedOther", "Coral", "", null))
        assertEquals(listOf(MusicView.Tabs, sonando, link), openedFromPlaying(listOf(MusicView.Tabs, sonando), link))
        assertEquals(listOf(sonando, album), openedFromPlaying(listOf(sonando), album))
    }

    @Test
    fun thePageUnderSonandoAhoraIsGoneBackTo() {
        // The artist's page, then Sonando ahora from it: the artist's name goes back to the page, not to a second one
        val link = MusicView.ArtistOpen(Artist("UCinventedArtist", "Laria", "", null))
        assertEquals(listOf(MusicView.Tabs, artist), openedFromPlaying(listOf(MusicView.Tabs, artist, sonando), link))
        val albumLink = MusicView.Page(Collection("MPREb_invented", null, "El faro", "", null, CollectionKind.ALBUM))
        assertEquals(listOf(MusicView.Tabs, album), openedFromPlaying(listOf(MusicView.Tabs, album, sonando), albumLink))
        assertEquals(listOf(podcast), openedFromPlaying(listOf(podcast, sonando), podcast))
        // Another page under it: over Sonando ahora
        assertEquals(listOf(MusicView.Tabs, album, sonando, artist), openedFromPlaying(listOf(MusicView.Tabs, album, sonando), artist))
    }
}
