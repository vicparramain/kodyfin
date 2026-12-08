package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.Whereabouts
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mi lista para todo: where a saved title is, and when its arrival is news for Inicio. Invented titles. */
class ElsewhereTest {
    private val details = TitleDetails(listOf("Drama", "Romance"), 112, "Una historia.", null, "/b.jpg", 7.4f)

    @Test
    fun anArrivalFromNowhereIsNewsUntilTold() {
        val saved = Elsewhere.next(null, "", 20430, details)
        assertFalse(saved.news)
        val still = Elsewhere.next(saved, "", 20431, null)
        assertFalse(still.news)
        // Its details stay from the last look that had them
        assertEquals("/b.jpg", still.backdrop)
        val arrived = Elsewhere.next(still, "netflix", 20432, null)
        assertTrue(arrived.news)
        // News stays news while it is there, until Inicio tells it
        assertTrue(Elsewhere.next(arrived, "netflix", 20433, null).news)
        assertFalse(Elsewhere.next(arrived, "", 20433, null).news)
        assertFalse(Elsewhere.next(arrived.copy(news = false), "netflix", 20434, null).news)
        // From one service to another, or into the library, is no news
        assertFalse(Elsewhere.next(arrived.copy(news = false), Elsewhere.VESPER, 20435, null).news)
        // A title never looked at before is no news either: it was not known to be nowhere
        assertFalse(Elsewhere.next(null, "max", 20436, null).news)
    }

    @Test
    fun whereTheyAreIsKeptAsText() {
        val all = mapOf(TmdbRef(Kind.MOVIE, 1501) to Whereabouts("netflix", 20432, "/b.jpg", "Una historia.", listOf("Drama"), 112, 7.4f, true),
            TmdbRef(Kind.SERIES, 1502) to Whereabouts("", 20431))
        assertEquals(all, Elsewhere.decode(Elsewhere.encode(all)))
        assertTrue(Elsewhere.decode("not json").isEmpty())
    }

    @Test
    fun aTitlesDetailsComeWithItsOffers() {
        val found = TmdbRead.detailsAndOffers("""{"genres":[{"name":"Drama"}],"runtime":98,"overview":"Algo.",
            "backdrop_path":"/c.jpg","vote_average":6.8,"vote_count":120,
            "watch/providers":{"results":{"ES":{"flatrate":[{"provider_id":337}],"rent":[{"provider_id":10}]}}}}""", "ES")!!
        assertEquals(listOf("flatrate" to 337, "rent" to 10), found.offers)
        assertEquals("/c.jpg", found.details.backdrop)
        assertEquals(6.8f, found.details.rating!!, .001f)
        assertEquals(98, found.details.minutes)
        val unrated = TmdbRead.detailsAndOffers("""{"vote_average":0,"vote_count":0}""", "ES")!!
        assertNull(unrated.details.rating)
        assertTrue(unrated.offers.isEmpty())
    }
}
