package com.vesper.tv

import com.vesper.tv.jellyfin.Because
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.Watched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Porque viste: which title it follows each day and what it shows of Jellyfin's suggestions. Invented titles. */
class BecauseTest {
    private fun id(n: Int) = UUID(0L, n.toLong())
    private fun watched(n: Int) = Watched(id(n), "Visto $n")
    private fun title(n: Int, name: String = "Parecida $n", year: Int = 2000 + n, kind: Kind = Kind.MOVIE,
                      rating: Float? = 7f) = Title(id(n), kind, name, year = year, rating = rating)

    @Test
    fun theSourceTurnsDailyThroughTheLastEight() {
        // Two episodes of one series are one source; the ninth title watched is too old to lead
        val played = listOf(watched(1), watched(2), watched(2)) + (3..9).map { watched(it) }
        val today = Because.sources(played, day = 0)
        assertEquals((1..8).map { id(it) }, today.map { it.id })
        assertEquals(id(4), Because.sources(played, day = 3).first().id)
        assertEquals(id(1), Because.sources(played, day = 8).first().id)
        // The rest follow in turn, for a source with too few suggestions
        assertEquals(listOf(4, 5, 6, 7, 8, 1, 2, 3).map { id(it) }, Because.sources(played, day = 3).map { it.id })
        assertTrue(Because.sources(emptyList(), day = 5).isEmpty())
    }

    @Test
    fun suggestionsAreTitlesNotBegunAndNotWeak() {
        val source = Watched(id(100), "La llegada")
        val similar = listOf(
            title(1),
            title(2),                                   // begun
            title(3, rating = 4.2f),                    // weak
            title(4, rating = null),                    // no rating: stays
            title(5, kind = Kind.EPISODE),              // not a film or a series
            title(6, name = "La llegada", year = 2016), // another copy of the source
            title(7, name = "Doble", year = 2010),
            title(8, name = "doble", year = 2010),      // the same title in two libraries
            title(9, kind = Kind.SERIES),
        )
        val shown = Because.suggestions(source, similar, begun = setOf(id(2)))
        assertEquals(listOf(1, 4, 7, 9).map { id(it) }, shown.map { it.id })
    }

    @Test
    fun aRowHoldsTwentyAtMost() {
        val similar = (1..30).map { title(it) }
        assertEquals(Because.LIMIT, Because.suggestions(watched(100), similar, emptySet()).size)
    }
}
