package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.services.CareerPick
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Someone's page: how TMDb's credits of them split into the library's, the services' and the rest. Invented titles. */
class CareerTest {
    private fun film(id: Int, date: String, popularity: Double = 1.0, role: String? = "Ana", poster: String? = "/p$id.jpg") =
        CareerCredit(TmdbRef(Kind.MOVIE, id), "Película $id", date, poster, role, popularity, "")

    private fun series(id: Int, date: String, episodes: Int? = 10, popularity: Double = 1.0) =
        CareerCredit(TmdbRef(Kind.SERIES, id), "Serie $id", date, "/s$id.jpg", "Ana", popularity, "", episodes = episodes)

    private val netflix = Services.of("netflix")!!
    private val prime = Services.of("prime")!!
    private val movistar = Services.of("movistar")!!

    @Test
    fun jellyfinFirstThenTheServicesThenTheRest() {
        val shownId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val missingId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val library = mapOf(TmdbRef(Kind.MOVIE, 901) to shownId, TmdbRef(Kind.MOVIE, 902) to missingId)
        val credits = listOf(
            // The library's: on the page already, and one Jellyfin's credits leave out
            film(901, "2020-01-01"), film(902, "2018-05-05"),
            // On a service (901 is on one too, but the library's comes first)
            film(903, "2021-03-03"),
            // Nobody's, newest first, one to come
            film(904, "2019-02-02"), film(905, "2015-06-06"), film(906, "2027-01-15"),
            // No date or no poster: not announced, or nothing to draw
            film(907, ""), film(908, "2012-01-01", poster = null),
            series(950, "2016-09-09"), series(951, "2014-04-04"), series(952, "2013-03-03"),
        )
        val career = CareerPick.pick(credits, library::get, setOf(shownId),
            films = mapOf(903 to netflix, 901 to prime),
            series = mapOf(TmdbRef(Kind.SERIES, 950) to movistar, TmdbRef(Kind.SERIES, 951) to null),
            today = "2026-12-08")
        assertEquals(listOf(missingId), career.library.map { it.first })
        assertEquals(listOf(903 to "netflix", 950 to "movistar"), career.onServices.map { it.credit.ref.id to it.service.key })
        // Series 952 was not asked about: it may be on a service, so it is left out
        assertEquals(listOf(906, 904, 905, 951), career.elsewhere.map { it.ref.id })
    }

    @Test
    fun aTitleOnAServiceStillToComeIsWhatElseTheyDid() {
        val career = CareerPick.pick(listOf(film(910, "2027-03-01"), film(911, "2026-12-08")), { null }, emptySet(),
            films = mapOf(910 to netflix, 911 to netflix), series = emptyMap(), today = "2026-12-08")
        assertEquals(listOf(911), career.onServices.map { it.credit.ref.id })
        assertEquals(listOf(910), career.elsewhere.map { it.ref.id })
    }

    @Test
    fun appearancesAndVisitsAreNotTheirWork() {
        assertTrue(CareerPick.isSelf("Self"))
        assertTrue(CareerPick.isSelf("Herself - Guest"))
        assertTrue(CareerPick.isSelf("Himself (archive footage)"))
        assertTrue(CareerPick.isSelf("Narrator (archive footage)"))
        assertFalse(CareerPick.isSelf("Selfridge"))
        assertFalse(CareerPick.isSelf(null))
        assertFalse(CareerPick.relevant(series(960, "2010-01-01", episodes = 1)))
        assertTrue(CareerPick.relevant(series(961, "2010-01-01", episodes = null)))
        assertFalse(CareerPick.relevant(film(962, "2010-01-01").copy(genres = listOf(10767))))
        assertFalse(CareerPick.relevant(film(963, "2010-01-01").copy(adult = true)))
    }

    @Test
    fun aTitleInTwoPartsIsOne() {
        val merged = CareerPick.merged(listOf(film(970, "2011-01-01", role = "Ana"), film(970, "2011-01-01", 5.0, role = "Eva"),
            film(971, "2012-01-01", role = null)))
        assertEquals(2, merged.size)
        assertEquals("Ana / Eva", merged[0].role)
        assertEquals(5.0, merged[0].popularity, 0.0)
        assertNull(merged[1].role)
    }

    @Test
    fun theMostPopularSeriesAreAsked() {
        val many = (1..15).map { series(1000 + it, "2010-01-01", popularity = it.toDouble()) } +
            series(1100, "2010-01-01", episodes = 2, popularity = 99.0)
        val asked = CareerPick.seriesToCheck(many, { ref -> if (ref.id == 1015) UUID(0, 1) else null })
        assertEquals(CareerPick.SERIES_CHECKED, asked.size)
        assertEquals(1014, asked.first().id)
    }

    @Test
    fun aSeriesServiceIsASubscriptionsUnlessRentalsCount() {
        val offers = listOf("flatrate" to 9999, "rent" to 10, "buy" to 10, "flatrate" to 149)
        assertEquals("movistar", CareerPick.serviceOf(offers, listOf(prime, movistar), rentals = false)?.key)
        assertEquals("prime", CareerPick.serviceOf(offers.filter { it.second != 149 }, listOf(prime, movistar), rentals = true)?.key)
        assertNull(CareerPick.serviceOf(offers.filter { it.second != 149 }, listOf(prime, movistar), rentals = false))
        assertNull(CareerPick.serviceOf(offers, listOf(netflix), rentals = true))
    }

    @Test
    fun aDirectorsCareerIsWhatTheyDirected() {
        assertEquals(setOf("Director"), CareerPick.jobsOf(Part.DIRECTING))
        assertNull(CareerPick.jobsOf(Part.ACTING))
        val body = """{"cast":[{"id":1201,"media_type":"movie","title":"Película A","release_date":"2019-01-01",
            "poster_path":"/a.jpg","character":"Ana","popularity":3.5,"genre_ids":[18]}],
            "crew":[{"id":1202,"media_type":"tv","name":"Serie B","first_air_date":"2020-02-02","poster_path":"/b.jpg",
            "job":"Director","episode_count":4},{"id":1203,"media_type":"movie","title":"Película C","job":"Producer"}]}"""
        val acting = TmdbRead.personCredits(body, null)!!
        assertEquals(listOf(1201), acting.map { it.ref.id })
        assertEquals("Ana", acting[0].role)
        assertEquals(listOf(18), acting[0].genres)
        val directing = TmdbRead.personCredits(body, CareerPick.jobsOf(Part.DIRECTING))!!
        assertEquals(listOf(TmdbRef(Kind.SERIES, 1202)), directing.map { it.ref })
        assertEquals(4, directing[0].episodes)
        assertNull(directing[0].role)
        assertNull(TmdbRead.personCredits("[]", null))
    }

    @Test
    fun tmdbsOtherAnswersAreRead() {
        val found = TmdbRead.discover("""{"page":1,"results":[{"id":1301},{"id":0},{"id":1302}],"total_pages":4}""")!!
        assertEquals(listOf(1301, 1302), found.ids)
        assertEquals(4, found.pages)
        val offers = TmdbRead.watchOffers("""{"id":1,"results":{"ES":{"rent":[{"provider_id":10}],
            "flatrate":[{"provider_id":8},{"provider_id":149}]},"FR":{"flatrate":[{"provider_id":381}]}}}""", "ES")!!
        assertEquals(listOf("flatrate" to 8, "flatrate" to 149, "rent" to 10), offers)
        assertEquals(emptyList<Pair<String, Int>>(), TmdbRead.watchOffers("""{"results":{}}""", "ES"))
        val details = TmdbRead.details("""{"genres":[{"id":18,"name":"Drama"}],"runtime":0,"episode_run_time":[42],
            "overview":" Una historia. ","videos":{"results":[{"site":"YouTube","type":"Teaser","key":"t1","iso_639_1":"es"},
            {"site":"YouTube","type":"Trailer","key":"en1","iso_639_1":"en"},{"site":"YouTube","type":"Trailer","key":"es1","iso_639_1":"es"}]}}""")!!
        assertEquals(listOf("Drama"), details.genres)
        assertEquals(42, details.minutes)
        assertEquals("Una historia.", details.overview)
        assertEquals("es1", details.trailer)
    }

    @Test
    fun aTitleOfNoOnesIsKeptInMiListaAsText() {
        val titles = listOf(SavedTitle(TmdbRef(Kind.MOVIE, 1401), "Película X", "/x.jpg", "2027-01-01", 1765170000000),
            SavedTitle(TmdbRef(Kind.SERIES, 1402), "Serie Y", null, "", 1765170000001))
        assertEquals(titles, SavedTitles.decode(SavedTitles.encode(titles)))
        assertEquals(emptyList<SavedTitle>(), SavedTitles.decode("{}"))
        // One of another kind or with no id is dropped; one twice is one
        val read = SavedTitles.decode("""[{"kind":"person","id":1},{"kind":"movie","id":0},{"kind":"tv","id":5,"name":"a"},
            {"kind":"tv","id":5,"name":"b"}]""")
        assertEquals(listOf("a"), read.map { it.name })
    }

    @Test
    fun theSearchesThatOpenAServicesTitle() {
        assertEquals("nflx://www.netflix.com/search?q=La%20ciudad%20%C3%B1", Services.searchUri(netflix, "La ciudad ñ"))
        assertEquals("https://app.primevideo.com/search?phrase=A%26B", Services.searchUri(prime, "A&B"))
        assertNull(Services.searchUri(movistar, "Algo"))
    }
}
