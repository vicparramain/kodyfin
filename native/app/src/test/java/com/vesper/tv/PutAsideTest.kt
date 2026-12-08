package com.vesper.tv

import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.services.PutAside
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.ui.ContinueHidden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * What a card's menu keeps on the device: the services' titles put aside with No me interesa (services/PutAside.kt, in
 * Kodyfin's dismissed.json format) and Seguir viendo's cards taken off (ui/ContinueHidden.kt). Invented ids.
 */
class PutAsideTest {
    private fun id(n: Int) = UUID(0L, n.toLong())

    @Test
    fun aTitleIsKeptAsKodyfinKeysIt() {
        assertEquals("Movie:603", PutAside.keyOf(TmdbRef(Kind.MOVIE, 603)))
        assertEquals("Series:1399", PutAside.keyOf(TmdbRef(Kind.SERIES, 1399)))
        assertEquals(TmdbRef(Kind.SERIES, 1399), PutAside.refOf("Series:1399"))
        assertNull(PutAside.refOf("Episode:12"))
        assertNull(PutAside.refOf("Movie:"))
        assertNull(PutAside.refOf("Movie:-4"))
    }

    @Test
    fun kodyfinsFileReadsWhateverWhyItGives() {
        // Kodyfin's own: No me interesa, and Ya la he visto (Trakt's), both put a title aside
        val text = """{"titles": {"Movie:603": {"why": "no", "at": 1764600000}, "Series:1399": {"why": "seen", "at": 1764600100},
            "Person:5": {"why": "no", "at": 1}}}"""
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 603), TmdbRef(Kind.SERIES, 1399)), PutAside.refsOf(text))
        assertTrue(PutAside.refsOf("not json").isEmpty())
        assertTrue(PutAside.refsOf(null).isEmpty())
    }

    @Test
    fun theFileGoesAndComesBackWhole() {
        val entries = linkedMapOf("Movie:603" to PutAside.Entry(PutAside.NOT_FOR_ME, 1764600000),
            "Series:1399" to PutAside.Entry(PutAside.NOT_FOR_ME, 1764600100))
        assertEquals(entries, PutAside.decode(PutAside.encode(entries)))
    }

    @Test
    fun theNewestAreKeptAndATitleAgainMovesOn() {
        var entries = emptyMap<String, PutAside.Entry>()
        for (n in 1..5) entries = PutAside.added(entries, "Movie:$n", PutAside.Entry(PutAside.NOT_FOR_ME, n * 10L), keep = 3)
        assertEquals(setOf("Movie:3", "Movie:4", "Movie:5"), entries.keys)
        entries = PutAside.added(entries, "Movie:3", PutAside.Entry(PutAside.NOT_FOR_ME, 60L), keep = 3)
        assertEquals(60L, entries.getValue("Movie:3").at)
        assertEquals(3, entries.size)
    }

    @Test
    fun aCardTakenOffIsKeptByItsTitleAndWhereTheHouseholdWas() {
        val episode = Title(id(3), Kind.EPISODE, "Bruma", season = 2, episode = 4, resumeSeconds = 1092, seriesId = id(2))
        val film = Title(id(1), Kind.MOVIE, "Polvo de cometa", resumeSeconds = 300)
        val ref = TmdbRef(Kind.SERIES, 990_001)
        val outside = Title(elsewhereId(ref), Kind.SERIES, "Los años de Ébano", progress = .4f,
            elsewhere = ElsewhereMark(ref, "filmin", "Filmin", null))
        // An episode by its series: its next episode is the same card
        assertEquals(id(2).toString(), ContinueHidden.keyOf(episode))
        assertEquals("${id(3)}:1092", ContinueHidden.markerOf(episode))
        assertEquals(id(1).toString(), ContinueHidden.keyOf(film))
        assertEquals("tmdb:Series:990001", ContinueHidden.keyOf(outside))
        assertEquals("p400", ContinueHidden.markerOf(outside))

        val hidden = listOf(ContinueHidden.Mark(ContinueHidden.keyOf(outside), ContinueHidden.markerOf(outside), 10L))
        assertFalse(ContinueHidden.shows(hidden, outside))
        // Back once the service's card says more was watched
        assertTrue(ContinueHidden.shows(hidden, outside.copy(progress = .55f)))
        assertTrue(ContinueHidden.shows(hidden, film))
    }

    @Test
    fun theNewestCardsTakenOffAreKeptOneATitle() {
        var cards = emptyList<ContinueHidden.Mark>()
        for (n in 1..4) cards = ContinueHidden.hidden(cards, ContinueHidden.Mark("k$n", "m", n.toLong()), keep = 3)
        assertEquals(listOf("k2", "k3", "k4"), cards.map { it.key })
        cards = ContinueHidden.hidden(cards, ContinueHidden.Mark("k2", "m2", 9L), keep = 3)
        assertEquals(listOf("k3", "k4", "k2"), cards.map { it.key })
        assertEquals("m2", cards.last().marker)
        assertEquals(cards, ContinueHidden.decode(ContinueHidden.encode(cards)))
        assertTrue(ContinueHidden.decode("{}").isEmpty())
        assertTrue(ContinueHidden.decode("not json").isEmpty())
    }
}
