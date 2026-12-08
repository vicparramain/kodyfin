package com.vesper.tv

import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Taste
import com.vesper.tv.daily.Discovery
import com.vesper.tv.daily.DiscoveryMade
import com.vesper.tv.daily.GenreTile
import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.daily.TileDraft
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Recomendado para ti, De tus géneros sin ver and Explorar por género (Kodyfin's discovery), on invented titles: the seeds,
 * the rows' rules, the tiles and their counts, the files.
 */
class DiscoveryTest {
    private val day = 20_430L
    private val now = day * 86_400L
    private fun id(n: Long) = UUID(0xD15CL, n)
    private fun movie(n: Int) = TmdbRef(Kind.MOVIE, 900_000 + n)

    private fun title(n: Long, name: String, genres: List<String>, rating: Float? = 7.5f, kind: Kind = Kind.MOVIE,
                      year: Int = 2020, played: Boolean = false, lastPlayed: Long? = null, likes: Boolean? = null,
                      favourite: Boolean = false, percent: Double = 0.0) =
        LibraryTitle(id(n), kind, name, year, rating, genres, played = played, percent = percent, lastPlayed = lastPlayed,
            likes = likes, favourite = favourite)

    // The household: two films finished lately (one loved), an old one, one rated No me gusta
    private val faro = title(1, "El faro del norte", listOf("Drama", "Misterio"), 7.8f, played = true, lastPlayed = now - 2 * 86_400,
        likes = true, favourite = true)
    private val cometa = title(2, "Cometa de invierno", listOf("Ciencia ficción"), 7.0f, played = true, lastPlayed = now - 30 * 86_400)
    private val antigua = title(3, "La casa antigua", listOf("Drama"), 7.2f, played = true, lastPlayed = now - 400 * 86_400)
    private val rechazo = title(4, "Puerto gris", listOf("Suspense"), 6.8f, played = true, lastPlayed = now - 86_400, likes = false)
    private val history = Taste.history(listOf(faro, cometa, antigua, rechazo), emptyList(), emptyList(), emptyList(), emptyList(), now)
    private val refs = mapOf(faro.id to movie(1), cometa.id to movie(2), antigua.id to movie(3), rechazo.id to movie(4))

    @Test
    fun theSeedsAreTheYearsFinishedTitlesTheLovedFirstNoneDisliked() {
        val seeds = Discovery.seeds(history, { refs[it.id] }, emptySet(), day, now)
        val chosen = seeds.map { it.ref }
        // Within the year, not rated No me gusta: the old one and the disliked one never lead
        assertEquals(setOf(movie(1), movie(2)), chosen.toSet())
        // The loved one weighs more: recent, well rated and liked
        assertTrue(seeds.first { it.ref == movie(1) }.weight > seeds.first { it.ref == movie(2) }.weight)
        // The same all day
        assertEquals(seeds, Discovery.seeds(history, { refs[it.id] }, emptySet(), day, now))
        // The children's only when nothing else gives a seed
        val kids = setOf(faro.id, cometa.id)
        assertEquals(setOf(movie(1), movie(2)), Discovery.seeds(history, { refs[it.id] }, kids, day, now).map { it.ref }.toSet())
    }

    @Test
    fun theRecommendationsRankByTheirSeedsAndPlaces() {
        val ranked = Discovery.rank(listOf(2.0 to listOf(movie(10), movie(11), movie(12)), 1.0 to listOf(movie(12), movie(13))))
        // movie(12) is third for the best seed and first for the other: 2 x .9 + 1 x 1
        assertEquals(listOf(movie(12), movie(10), movie(11), movie(13)), ranked)
    }

    @Test
    fun recomendadoTakesTheLibrarysNeverBegunNorRatedNorWeakNorTaken() {
        val ranked = (10..17).map(::movie)
        val library = mapOf(
            movie(10) to title(10, "Sal y viento", listOf("Drama")),
            movie(11) to title(11, "Ya empezada", listOf("Drama"), percent = 20.0),
            movie(12) to title(12, "Valorada", listOf("Drama"), likes = true),
            movie(13) to title(13, "Floja", listOf("Drama"), rating = 4.1f),
            movie(14) to title(14, "De Top 10", listOf("Drama")),
            movie(15) to title(15, "Sin nota", listOf("Drama"), rating = null),
            movie(16) to title(16, "De una biblioteca apagada", listOf("Drama")),
        )
        val looked = library.values.associateBy { it.id }
        val kept = Discovery.recommended(ranked, { library[it]?.id }, looked, history, skip = setOf(id(14)), kids = emptySet()) {
            it == id(16)
        }
        // movie(17) the library lacks: the services' (Outside), not this row's
        assertEquals(listOf(id(10), id(15)), kept)
    }

    @Test
    fun deTusGenerosFollowsTheTasteVariedAndLeavesTheTakenOut() {
        val dramas = (20L..29L).map { title(it, "Drama $it", listOf("Drama"), 7.6f, year = 2024) }
        val scifi = title(30, "Órbita baja", listOf("Ciencia ficción"), 8.0f, year = 2023)
        val western = title(31, "Polvo rojo", listOf("Western"), 8.4f, year = 2023)
        val taken = title(32, "Ya en otra fila", listOf("Drama"), 8.0f, year = 2024)
        val kid = title(33, "Dibujos del bosque", listOf("Drama"), 8.0f, year = 2024)
        val profile = Taste.profile(history)
        val rows = Discovery.unwatched(dramas + scifi + western + taken + kid, profile, history, day, 2026, boosted = emptySet(),
            skip = setOf(taken.id), kids = setOf(kid.id))
        // At most five led by Drama, the household's genre; the western matches nothing of their taste
        assertEquals(5, rows.count { it in dramas.map(LibraryTitle::id) })
        assertTrue(scifi.id in rows)
        assertFalse(western.id in rows)
        assertFalse(taken.id in rows)
        assertFalse(kid.id in rows)
        // What TMDb also recommends rises
        val boosted = Discovery.unwatched(dramas + scifi, profile, history, day, 2026, boosted = setOf(dramas.last().key),
            skip = emptySet(), kids = emptySet())
        assertEquals(dramas.last().id, boosted.first())
        // With the children's titles alone, they are the row
        assertEquals(listOf(kid.id), Discovery.unwatched(listOf(kid), profile, history, day, 2026, emptySet(), emptySet(), setOf(kid.id)))
    }

    private fun index(vararg entries: Pair<Long, IndexEntry>) = ServerIndex(0, 0, linkedMapOf(*entries.map { id(it.first) to it.second }.toTypedArray()))

    @Test
    fun aGenreMakesATileWithTwelveTitlesOnePerTitle() {
        val entries = ArrayList<Pair<Long, IndexEntry>>()
        // Twelve dramas, two of them one film in two copies: eleven titles, no tile
        (0L until 11L).forEach { entries += (100 + it) to IndexEntry(Kind.MOVIE, "${800_100 + it}", listOf("Drama"), 7.5f, 20_000 + it.toInt()) }
        entries += 111L to IndexEntry(Kind.MOVIE, "800100", listOf("Drama"), 7.5f, 20_400)
        // Fourteen comedies, films and series, the newest last
        (0L until 14L).forEach {
            entries += (200 + it) to IndexEntry(if (it < 10) Kind.MOVIE else Kind.SERIES, "${800_200 + it}", listOf("Comedia"),
                if (it < 3) 8.1f else 6.0f, 20_000 + it.toInt())
        }
        val drafts = Discovery.tiles(index(*entries.toTypedArray()), emptyMap(), day)
        assertEquals(listOf("Comedia"), drafts.map { it.name })
        val comedia = drafts.single()
        // The three newest, the newest first
        assertEquals(listOf(id(213), id(212), id(211)), comedia.latest)
        // Its backdrops from the three rated 7 or more, turned each day
        assertEquals(setOf(id(200), id(201), id(202)), comedia.choices.toSet())
        // Counted one per title, films and series apart
        val counts = Discovery.counts(index(*entries.toTypedArray()), Any()) { false }
        assertEquals(11 to 0, counts["Drama"])
        assertEquals(10 to 4, counts["Comedia"])
        // A library switched off: its titles count no more
        val off = setOf(id(200), id(201), id(202))
        assertEquals(7 to 4, Discovery.counts(index(*entries.toTypedArray()), Any()) { it in off }["Comedia"])
    }

    @Test
    fun theHouseholdsGenresComeFirstThenTheLargest() {
        val entries = ArrayList<Pair<Long, IndexEntry>>()
        listOf("Terror" to 12, "Comedia" to 20, "Drama" to 15).forEachIndexed { g, (genre, count) ->
            (0 until count).forEach { n -> entries += (1_000L * (g + 1) + n) to IndexEntry(Kind.MOVIE, null, listOf(genre), 7f, 20_000) }
        }
        val names = Discovery.tiles(index(*entries.toTypedArray()), mapOf("Terror" to 1.0, "Drama" to .2), day).map { it.name }
        assertEquals(listOf("Terror", "Drama", "Comedia"), names)
    }

    @Test
    fun eachTileTakesABackdropNoTileBeforeItTook() {
        val drafts = listOf(TileDraft("Drama", listOf(id(1), id(2)), listOf(id(3))), TileDraft("Misterio", listOf(id(1), id(4)), emptyList()))
        val facts = mapOf(id(1) to ("Uno" to "tag1"), id(2) to ("Dos" to null), id(3) to ("Tres" to "tag3"), id(4) to ("Cuatro" to "tag4"))
        val tiles = Discovery.tileArt(drafts, facts)
        assertEquals(id(1), tiles[0].backdrops.first().first)
        assertEquals(listOf(id(3) to "Tres"), tiles[0].latest)
        // The first is taken: the next of its own first, the taken one after it
        assertEquals(listOf(id(4) to "tag4", id(1) to "tag1"), tiles[1].backdrops)
    }

    @Test
    fun theHouseholdsFavouriteGenresAskTmdbByItsIds() {
        val profile = mapOf("Drama" to 1.0, "Terror" to .8, "Romance" to .5, "Western" to -.3, "Ciencia ficción" to .4)
        assertEquals(listOf(18, 27, 10749), Discovery.genreIds(profile, Kind.MOVIE))
        // TMDb's series have no Terror nor Romance: the next ones stand in
        assertEquals(listOf(18, 10765), Discovery.genreIds(profile, Kind.SERIES))
        assertEquals(listOf(movie(1), TmdbRef(Kind.SERIES, 5), movie(2)), Discovery.interleave(listOf(movie(1), movie(2)), listOf(TmdbRef(Kind.SERIES, 5))))
    }

    @Test
    fun theServicesTitlesOfDeTusGenerosFollowTheTaste() {
        fun card(n: Int, genres: List<String>, rating: Float) = OutsideCard(movie(n), "Fuera $n", 2022, "/$n.jpg", null, "", genres, 100,
            null, rating, "netflix", rental = false)
        val profile = mapOf("Drama" to 1.0, "Comedia" to .1)
        val sorted = Discovery.scoredCards(listOf(card(1, listOf("Comedy"), 8f), card(2, listOf("Drama"), 7f)), profile, day)
        assertEquals(movie(2), sorted.first().ref)
    }

    @Test
    fun theDaysRowsReadBackAndShowThreeDays() {
        val made = DiscoveryMade(day, listOf(id(1), id(2)), listOf(id(3)),
            listOf(GenreTile("Drama", listOf(id(4) to "tag"), listOf(id(5) to "Cinco"))), mapOf("Drama" to 1.0),
            listOf(movie(7), TmdbRef(Kind.SERIES, 8)), complete = false, tries = 2)
        assertEquals(made, Discovery.read(Discovery.write(made)))
        assertNull(Discovery.read("{}"))
        assertNotNull(Discovery.current(made, day + 3))
        assertNull(Discovery.current(made, day + 4))
        // Made today but TMDb left a seed unanswered: again within the day, three tries at most
        assertTrue(Discovery.due(made, day))
        assertFalse(Discovery.due(made.copy(tries = 3), day))
        assertFalse(Discovery.due(made.copy(complete = true), day))
        assertTrue(Discovery.due(made.copy(complete = true), day + 1))
        assertTrue(Discovery.due(null, day))
    }

    @Test
    fun aSeedsRecommendationsAreKeptAWeek() {
        val cache = Discovery.RecsCache(null)
        cache.put(movie(1), day, listOf(movie(2), TmdbRef(Kind.SERIES, 3)))
        val again = Discovery.RecsCache(cache.write(day))
        assertEquals(listOf(movie(2), TmdbRef(Kind.SERIES, 3)), again.get(movie(1), day + 6))
        assertNull(again.get(movie(1), day + 7))
        assertNull(Discovery.RecsCache("not json").get(movie(1), day))
    }

    @Test
    fun theIndexKeepsGenresRatingsAndDaysAndReadsItsFormerSelf() {
        val index = ServerIndex(10, 20, linkedMapOf(id(1) to IndexEntry(Kind.MOVIE, "603", listOf("Acción", "Ciencia ficción"), 8.2f, 19_000),
            id(2) to IndexEntry(Kind.SERIES, null)))
        val read = ServerIndex.read(ServerIndex.write(index))!!
        assertEquals(index.entries, read.entries)
        assertTrue(read.detailed)
        // The index of before the genres still serves, and asks to be read whole
        val former = ServerIndex.read("vesper-index 2 10 20\nm\t603\t${id(1)}\n")!!
        assertFalse(former.detailed)
        assertEquals(IndexEntry(Kind.MOVIE, "603"), former.entries[id(1)])
    }
}
