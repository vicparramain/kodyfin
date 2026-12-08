package com.vesper.tv

import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.Genres
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Plain
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.Taste
import com.vesper.tv.jellyfin.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The household's taste and the titles that suit it (ai/Taste): every title and id made up. */
class TasteTest {
    private val now = 1_800_000_000L
    private val day = 86_400L

    private fun film(n: Long, name: String, genres: List<String>, rating: Float? = 7.5f, year: Int? = 2020, played: Boolean = false,
                     percent: Double = 0.0, resumed: Boolean = false, lastPlayed: Long? = null, likes: Boolean? = null,
                     favourite: Boolean = false) =
        LibraryTitle(UUID(0xF11L, n), Kind.MOVIE, name, year, rating, genres, played, percent, resumed, lastPlayed, likes, favourite)

    private val anchor = film(1, "Ancla rota", listOf("Suspense", "Drama"), played = true, lastPlayed = now - 10 * day)
    private val show = LibraryTitle(UUID(0x5E1L, 2), Kind.SERIES, "Casa del eco", 2019, 7.9f, listOf("Comedia"), percent = 30.0)
    private val episodes = (1L..3L).map {
        LibraryTitle(UUID(0xE1L, it), Kind.EPISODE, "Episodio $it", 2019, null, emptyList(), played = true,
            lastPlayed = now - 2 * day, seriesId = show.id)
    }
    private val dropped = film(3, "Bruma lenta", listOf("Terror"), percent = 10.0, resumed = true, lastPlayed = now - 30 * day)
    private val loved = film(4, "Cumbre", listOf("Ciencia ficción", "Suspense"), likes = true, favourite = true)
    private val disliked = film(5, "Dunas", listOf("Romance"), likes = false)
    private val saved = film(6, "Eco final", listOf("Suspense"), favourite = true)

    private fun history() = Taste.history(listOf(anchor), episodes, listOf(show), listOf(dropped), listOf(loved, disliked, saved), now)

    @Test
    fun textIsComparedWithoutCaseAccentsOrPunctuation() {
        assertEquals("¡vamonos, pena!", Plain.fold("¡Vámonos, Peña!"))
        assertEquals("vamonos pena", Plain.of("¡Vámonos, Peña!"))
        assertTrue(Plain.hasWords("vamonos pena", "pena"))
        assertFalse(Plain.hasWords("vamonos pena", "pen"))
    }

    @Test
    fun genresGoByOneSpanishName() {
        assertEquals("Acción", Genres.name("Action & Adventure"))
        assertEquals("Ciencia ficción", Genres.name("Sci-Fi & Fantasy"))
        assertEquals("Suspense", Genres.name("Thriller"))
        assertEquals("Drama", Genres.name(" Drama "))
        assertEquals("Anime", Genres.name("anime"))
        assertEquals(listOf("Suspense", "Drama"), Genres.distinct(listOf("Thriller", "Suspense", "Drama", "Crime"), 2))
    }

    @Test
    fun theHistoryKnowsWhatWasBegunFinishedAndSaid() {
        val history = history()
        assertEquals(setOf(anchor.key, show.key, dropped.key), history.started)
        assertEquals(setOf(anchor.key), history.finished.keys)
        assertEquals(mapOf(loved.key to Said.LOVE, disliked.key to Said.DOWN, saved.key to Said.SAVED), history.said)
        assertEquals(setOf(disliked.key), history.disliked)
        assertEquals(Said.UP, Taste.said(film(9, "X", emptyList(), likes = true)))
        assertNull(Taste.said(film(9, "X", emptyList())))
    }

    @Test
    fun theTasteFollowsWhatWasWatchedAndSaid() {
        val profile = Taste.profile(history())
        assertEquals(1.0, profile.getValue("Suspense"), 1e-9)
        // What was dropped or rated No me gusta weighs against its genres
        assertTrue(profile.getValue("Romance") < 0)
        assertTrue(profile.getValue("Terror") < 0)
        assertTrue(profile.getValue("Ciencia ficción") > profile.getValue("Drama"))
        assertEquals(1.0, Taste.recency(now, now), 1e-9)
        assertEquals(.5, Taste.recency(now - 120 * day, now), 1e-9)
        assertEquals(Taste.OLDEST, Taste.recency(null, now), 1e-9)
    }

    @Test
    fun onlyTitlesNeverBegunNorRatedThatSuitTheTasteAreScored() {
        val history = history()
        val profile = Taste.profile(history)
        val candidates = listOf(
            film(10, "Faro sur", listOf("Suspense", "Drama"), rating = 7.6f, year = 2025),
            film(11, "Fuego", listOf("Romance"), rating = 8f),  // a genre they dislike
            film(12, "Ancla rota", listOf("Suspense", "Drama"), rating = 7f),  // another copy of one they finished
            film(13, "Gema", listOf("Suspense"), rating = 9.5f),  // too high to trust
            film(14, "Hoja", listOf("Suspense"), rating = 5.5f),
            film(15, "Isla", listOf("Suspense"), percent = 40.0),  // begun
            film(16, "Jade", emptyList(), rating = 7f),
            film(17, "Dunas", listOf("Romance"), rating = 7.5f),  // rated No me gusta, another copy
            film(18, "Cumbre", listOf("Ciencia ficción", "Suspense"), rating = 8f),  // rated Me encanta: seen
            film(19, "Eco final", listOf("Suspense"), rating = 7.4f),  // only saved in Mi lista: still to see
            film(20, "Kilo", listOf("Suspense"), rating = 7.2f),
            film(21, "Faro sur", listOf("Suspense", "Drama"), rating = 7.6f, year = 2025),  // two copies, one entry
            film(22, "Lince", listOf("Suspense"), rating = 7.2f, likes = true),  // liked from its page
        )
        val scored = Taste.scored(candidates, profile, history, 20_000L, 2026, skip = setOf(UUID(0xF11L, 20)))
        assertEquals(setOf("Faro sur", "Eco final"), scored.map { it.second.name }.toSet())
        assertEquals(scored.sortedByDescending { it.first }, scored)
        // The same all day, another order of the close ones the next
        assertEquals(scored, Taste.scored(candidates, profile, history, 20_000L, 2026, skip = setOf(UUID(0xF11L, 20))))
    }

    @Test
    fun theCandidatesAreVariedByGenreWithSomeSeries() {
        val films = (1L..10L).map { film(100 + it, "Película $it", listOf("Suspense")) }
        val series = (1L..2L).map { LibraryTitle(UUID(0x5E1L, 100 + it), Kind.SERIES, "Serie $it", 2021, 7.5f, listOf("Comedia")) }
        val profile = mapOf("Suspense" to 1.0, "Comedia" to .5)
        val varied = Taste.varied(films + series, 6, profile, perGenre = 3, seriesShare = .3)
        assertEquals(listOf("Película 1", "Película 2", "Película 3", "Serie 1", "Serie 2", "Película 4"), varied.map { it.name })
    }

    @Test
    fun theSampleSendsTheRatedAndTheLatestFinished() {
        val sample = Taste.sample(history(), count = 3, rated = 1)
        assertEquals(listOf("Ancla rota", "Dunas"), sample.map { it.name })
        assertEquals(listOf(null, Said.DOWN), sample.map { it.said })
        // Only a name, year, kind, genres and rating: the id stays for the checks, never for the prompt
        assertEquals(anchor.id, sample.first().id)
        assertNull(sample.first().premise)
    }

    @Test
    fun aPremiseIsItsFirstSentencesWithinTheLimit() {
        assertEquals("Una mujer vuelve a su pueblo.", AiEntry.premiseOf("Una mujer vuelve a su pueblo. Allí descubre un " +
            "secreto que su familia guardó durante décadas y que lo cambia todo para siempre."))
        assertEquals("Un detective jubilado recorre los pueblos de la costa buscando a la mujer que desapareció la noche " +
            "de la gran tormenta…", AiEntry.premiseOf("Un detective jubilado recorre los pueblos de la costa buscando a la " +
            "mujer que desapareció la noche de la gran tormenta sin dejar rastro alguno"))
        assertEquals("Corto.", AiEntry.premiseOf("  Corto.  "))
        assertNull(AiEntry.premiseOf(" "))
    }
}
