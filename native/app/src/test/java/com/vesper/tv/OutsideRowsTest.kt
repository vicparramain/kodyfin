package com.vesper.tv

import com.vesper.tv.daily.Outside
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.daily.OutsideGatherer
import com.vesper.tv.daily.OutsideLook
import com.vesper.tv.daily.OutsideRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.DetailsAndOffers
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Inicio's rows with titles of the household's services: how many show, which count, what is kept and asked. */
class OutsideRowsTest {
    private val netflix = Services.of("netflix")!!
    private val prime = Services.of("prime")!!
    private val today = 20_000L

    private fun details(name: String, rating: Float? = 7.5f, votes: Int = 900, poster: String? = "/p.jpg", adult: Boolean = false) =
        TitleDetails(listOf("Drama", "Misterio", "Drama"), 118, "Una historia.", null, "/b.jpg", rating, name = name, poster = poster,
            year = 2021, votes = votes, adult = adult)

    private fun library(name: String, year: Int = 2020) = Title(UUID(0x5EED, name.hashCode().toLong()), Kind.MOVIE, name, year = year)

    private fun card(id: Int, service: String = "netflix", rental: Boolean = false) =
        OutsideCard(TmdbRef(Kind.MOVIE, id), "Film $id", 2021, "/$id.jpg", null, "", listOf("Drama"), 100, null, 7f, service, rental)

    @Test
    fun theLibraryComesFirstAndTheServicesTakeAThirdAtMost() {
        // A full row of twenty: fourteen of the library's and six of the services' (Kodyfin's outside.share)
        assertEquals(14 to 6, Outside.share(20, 8, 20, ranked = false))
        // Ten of the library's: half as many of the services'
        assertEquals(10 to 5, Outside.share(10, 8, 20, ranked = false))
        // Never a row of theirs alone, never their first places
        assertEquals(0 to 0, Outside.share(0, 8, 20, ranked = false))
        assertEquals(1 to 0, Outside.share(1, 8, 20, ranked = false))
        // Top 10 takes them only where the library's run out, three at most
        assertEquals(10 to 0, Outside.share(12, 4, 10, ranked = true))
        assertEquals(7 to 3, Outside.share(7, 4, 10, ranked = true))
        assertEquals(4 to 2, Outside.share(4, 4, 10, ranked = true))
        assertEquals(3 to 1, Outside.share(3, 4, 10, ranked = true))
    }

    @Test
    fun aTitleTheLibraryHasIsNeverAServices() {
        val ours = (1..6).map { library("Ours $it") }
        val same = library("Ours 2").copy(id = UUID(0xE15E, 2))
        val theirs = listOf(same, library("Theirs 1"), library("Theirs 2"), library("Theirs 3"))
        val row = Outside.mix(ours, theirs, 20, ranked = false)
        assertEquals(ours.map { it.name } + listOf("Theirs 1", "Theirs 2", "Theirs 3"), row.map { it.name })
        assertEquals(ours, Outside.mix(ours, emptyList(), 20, ranked = false))
    }

    @Test
    fun aSuggestionShouldBeAGoodOneARankingAside() {
        assertTrue(Outside.usable(details("Arena roja"), ranked = false))
        assertFalse(Outside.usable(details("Arena roja", rating = 5.9f), ranked = false))
        assertFalse(Outside.usable(details("Arena roja", votes = 49), ranked = false))
        assertTrue(Outside.usable(details("Arena roja", rating = null, votes = 0), ranked = true))
        assertFalse(Outside.usable(details("Arena roja", poster = null), ranked = true))
        assertFalse(Outside.usable(details("Arena roja", adult = true), ranked = true))
        assertFalse(Outside.usable(details(""), ranked = true))
    }

    @Test
    fun aCardSaysWhetherItIsOnlyToRentThere() {
        val ref = TmdbRef(Kind.MOVIE, 7)
        val plan = Outside.card(ref, OutsideLook(today, listOf("flatrate" to 8), details("Arena roja")), netflix)
        assertFalse(plan.rental)
        assertEquals(listOf("Drama", "Misterio"), plan.genres)
        // Prime Video's store (10) only rents and sells, whatever TMDb files it under
        assertTrue(Outside.card(ref, OutsideLook(today, listOf("flatrate" to 10), details("Arena roja")), prime).rental)
        assertTrue(Outside.card(ref, OutsideLook(today, listOf("rent" to 119), details("Arena roja")), prime).rental)
        assertFalse(Outside.card(ref, OutsideLook(today, listOf("rent" to 10, "flatrate" to 119), details("Arena roja")), prime).rental)
    }

    @Test
    fun aServiceSwitchedOffLosesItsTitlesAtOnce() {
        val cards = listOf(card(1), card(2, "prime"), card(3, "prime", rental = true))
        assertEquals(listOf(1, 2), Outside.kept(cards, setOf("netflix", "prime"), rentals = false).map { it.ref.id })
        assertEquals(listOf(2, 3), Outside.kept(cards, setOf("prime"), rentals = true).map { it.ref.id })
        val rows = OutsideRows(today, setOf("netflix", "prime"), false, listOf(card(1)), mapOf(UUID(0x5EED, 1) to listOf(card(2, "prime"))),
            saga = listOf(card(5), card(6, "prime")))
        val shown = Outside.titles(rows, listOf(netflix), rentals = false, logos = mapOf(8 to "/netflix.png"))!!
        assertEquals(listOf(elsewhereId(TmdbRef(Kind.MOVIE, 5))), shown.saga.map { it.id })
        assertEquals(listOf(elsewhereId(TmdbRef(Kind.MOVIE, 1))), shown.top10.map { it.id })
        assertEquals("https://image.tmdb.org/t/p/w342/1.jpg", shown.top10[0].art)
        assertEquals("/netflix.png", shown.top10[0].elsewhere?.logo)
        assertTrue(shown.because.isEmpty())
        assertNull(Outside.titles(rows, emptyList(), rentals = true, logos = emptyMap()))
    }

    @Test
    fun theRowsAreMadeAgainEachDayAndForAServiceSwitchedOn() {
        val kept = OutsideRows(today, setOf("netflix"), false, emptyList(), emptyMap())
        assertFalse(Outside.remake(kept, today, setOf("netflix"), rentals = false))
        assertFalse(Outside.remake(kept, today, emptySet(), rentals = false))
        assertTrue(Outside.remake(kept, today + 1, setOf("netflix"), rentals = false))
        assertTrue(Outside.remake(kept, today, setOf("netflix", "prime"), rentals = false))
        assertTrue(Outside.remake(kept, today, setOf("netflix"), rentals = true))
        assertTrue(Outside.remake(null, today, emptySet(), rentals = false))
        assertEquals(kept, Outside.current(kept, today + 3))
        assertNull(Outside.current(kept, today + 4))
    }

    @Test
    fun whatIsKeptReadsBack() {
        val source = UUID(0x5EED, 9)
        val rows = OutsideRows(today, setOf("netflix", "prime"), true,
            listOf(card(1), card(2, "prime", rental = true).copy(backdrop = "/b2.jpg", seasons = 3, ref = TmdbRef(Kind.SERIES, 2))),
            mapOf(source to listOf(card(3).copy(year = null, rating = null))), saga = listOf(card(4)),
            themes = listOf(card(5, "prime").copy(overview = "Una mujer vuelve a su pueblo.")))
        assertEquals(rows, Outside.readRows(Outside.writeRows(rows)))
        assertNull(Outside.readRows("not json"))
        val looks = mapOf(
            TmdbRef(Kind.MOVIE, 1) to OutsideLook(today - 2, listOf("flatrate" to 8, "rent" to 10), details("Arena roja")),
            TmdbRef(Kind.SERIES, 2) to OutsideLook(today - 7, emptyList(), details("Too old")),
        )
        val back = Outside.readLooks(Outside.writeLooks(looks, today))
        // A week old, TMDb is asked again
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 1)), back.keys)
        assertEquals(looks[TmdbRef(Kind.MOVIE, 1)], back[TmdbRef(Kind.MOVIE, 1)])
    }

    @Test
    fun theGathererAsksTmdbFewTimesAndKeepsWhatItSaid() = runBlocking {
        val asked = ArrayList<Int>()
        val answers = mapOf(
            1 to DetailsAndOffers(details("On Netflix"), listOf("flatrate" to 8)),
            2 to DetailsAndOffers(details("Nowhere of theirs"), listOf("flatrate" to 337)),
            3 to DetailsAndOffers(details("Weak", rating = 4f), listOf("flatrate" to 8)),
            4 to DetailsAndOffers(details("Rented on Prime"), listOf("rent" to 119)),
            5 to DetailsAndOffers(details("Also on Netflix"), listOf("ads" to 1796)),
        )
        val looks = HashMap<TmdbRef, OutsideLook>()
        looks[TmdbRef(Kind.MOVIE, 6)] = OutsideLook(today - 1, listOf("flatrate" to 8), details("Kept on Netflix"))
        val gatherer = OutsideGatherer(looks, listOf(netflix, prime), rentals = false, today = today, budget = 4) { ref ->
            asked += ref.id
            answers[ref.id]
        }
        val refs = (1..7).map { TmdbRef(Kind.MOVIE, it) }
        val first = gatherer.take(refs, count = 8, ranked = false, tries = 12, skip = setOf(TmdbRef(Kind.MOVIE, 5)))
        // Four asked (the budget), the sixth from what was kept, the seventh past the budget
        assertEquals(listOf(1, 2, 3, 4), asked)
        assertEquals(listOf(1, 6), first.map { it.ref.id })
        assertEquals(listOf("netflix", "netflix"), first.map { it.service })
        assertEquals(5, looks.size)
        // Another row: what was asked is not asked again
        val second = gatherer.take(refs, count = 1, ranked = false, tries = 12)
        assertEquals(listOf(1), second.map { it.ref.id })
        assertEquals(4, gatherer.asked)
        assertFalse(gatherer.failed)
    }

    @Test
    fun tmdbNotAnsweringStopsTheDaysWork() = runBlocking {
        var asked = 0
        val gatherer = OutsideGatherer(HashMap(), listOf(netflix), rentals = false, today = today) { asked++; null }
        assertEquals(emptyList<OutsideCard>(), gatherer.take((1..5).map { TmdbRef(Kind.MOVIE, it) }, 8, ranked = false, tries = 12))
        assertEquals(1, asked)
        assertTrue(gatherer.failed)
    }

    @Test
    fun aRowAsksAFewAtMost() = runBlocking {
        val gatherer = OutsideGatherer(HashMap(), listOf(netflix), rentals = false, today = today) { ref ->
            DetailsAndOffers(details("Elsewhere ${ref.id}"), listOf("flatrate" to 337))
        }
        gatherer.take((1..20).map { TmdbRef(Kind.MOVIE, it) }, 8, ranked = true, tries = Outside.TOP_TRIES)
        assertEquals(Outside.TOP_TRIES, gatherer.asked)
    }

    @Test
    fun recommendationsAndDetailsAreReadForACard() {
        val body = """{"page":1,"results":[
            {"id":11,"title":"Arena roja","release_date":"2021-09-15","poster_path":"/a.jpg","popularity":80.5,"adult":false},
            {"id":12,"title":"Not for here","adult":true,"poster_path":"/b.jpg"},
            {"id":13,"title":"","poster_path":"/c.jpg"},
            {"id":14,"title":"Sin cartel","release_date":"","poster_path":null}
        ]}"""
        val found = TmdbRead.recommendations(body, Kind.MOVIE)!!
        assertEquals(listOf(11, 14), found.map { it.ref.id })
        assertEquals(2021, found[0].year)
        assertNull(found[1].poster)
        val series = TmdbRead.recommendations("""{"results":[{"id":21,"name":"Paper Moons","first_air_date":"2019-02-01","poster_path":"/s.jpg"}]}""",
            Kind.SERIES)!!
        assertEquals(TmdbRef(Kind.SERIES, 21), series.single().ref)
        assertEquals("Paper Moons", series.single().name)

        val film = TmdbRead.details("""{"title":"Arena roja","release_date":"2021-09-15","poster_path":"/a.jpg","vote_average":7.8,
            "vote_count":1200,"adult":false,"runtime":155,"genres":[{"name":"Ciencia ficción"}],"overview":"Un planeta."}""")!!
        assertEquals("Arena roja", film.name)
        assertEquals(2021, film.year)
        assertEquals(1200, film.votes)
        assertEquals(155, film.minutes)
        assertNull(film.seasons)
        val show = TmdbRead.details("""{"name":"Paper Moons","first_air_date":"2019-02-01","poster_path":null,"number_of_seasons":3,
            "episode_run_time":[42],"vote_count":0,"vote_average":0}""")!!
        assertEquals("Paper Moons", show.name)
        assertEquals(3, show.seasons)
        assertNull(show.poster)
        assertNull(show.rating)
    }
}
