package com.vesper.tv

import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.ShelfView
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Sort
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.FreeCatalog
import com.vesper.tv.services.FreeTitles
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.DiscoveredTitle
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * The grids' free titles of the household's services: what discover gives, what is read and looked at when, what shows
 * after Jellyfin's titles. Invented titles and TMDb ids, never a real one.
 */
class FreeTitlesTest {
    private val rtve = Services.of("rtve")!!
    private val plex = Services.of("plex")!!
    private val rakuten = Services.of("rakuten")!!
    private val netflix = Services.of("netflix")!!
    private val today = 20_000L

    private fun found(id: Int, name: String, kind: Kind = Kind.MOVIE, genres: List<Int> = listOf(18), language: String = "es",
                      popularity: Double = 10.0, poster: String? = "/p$id.jpg", votes: Int = 40, adult: Boolean = false) =
        DiscoveredTitle(TmdbRef(kind, id), name, 2001, poster, genres, language, 7.2f, votes, popularity, adult)

    @Test
    fun discoverGivesEachTitlesCard() {
        val (titles, pages) = TmdbRead.discoverTitles("""
            {"page": 1, "total_pages": 56, "results": [
              {"id": 9100001, "title": "La casa del faro", "release_date": "1998-03-01", "poster_path": "/a.jpg",
               "genre_ids": [18, 9648], "original_language": "es", "vote_average": 7.1, "vote_count": 33, "popularity": 12.5},
              {"id": 9100002, "title": "", "release_date": "2001-01-01"},
              {"id": 9100003, "title": "Sin cartel", "release_date": "", "poster_path": null, "vote_average": 0, "vote_count": 0}
            ]}
        """.trimIndent(), Kind.MOVIE)!!
        assertEquals(56, pages)
        assertEquals(listOf(9100001, 9100003), titles.map { it.ref.id })
        val first = titles.first()
        assertEquals("La casa del faro", first.name)
        assertEquals(1998, first.year)
        assertEquals(listOf(18, 9648), first.genres)
        assertEquals("es", first.language)
        assertEquals(7.1f, first.rating!!, 0.001f)
        assertNull(titles.last().poster)
        assertNull(titles.last().rating)
        val series = TmdbRead.discoverTitles("""{"results": [{"id": 9100004, "name": "Serie", "first_air_date": "2010-05-05"}]}""",
            Kind.SERIES)!!.first.single()
        assertEquals(TmdbRef(Kind.SERIES, 9100004), series.ref)
        assertEquals(2010, series.year)
    }

    @Test
    fun onlyFreeServicesAreRead() {
        // A subscription's catalogue never: Netflix has no free providers, Mediaset Infinity none on TMDb
        assertEquals(listOf("rtve", "plex"), FreeTitles.services(listOf(netflix, rtve, plex, Services.of("mediaset")!!)).map { it.key })
        assertTrue(Kind.MOVIE in rakuten.looked && Kind.SERIES !in rakuten.looked)
        assertTrue(plex.looked.isEmpty())
        // Every free provider is one of the service's own
        assertTrue(Services.ALL.all { service -> service.free.all { it in service.providers } })
    }

    @Test
    fun aPartIsReadWhenNeverReadOrAWeekOld() {
        val empty = FreeCatalog()
        assertEquals(listOf(rtve to Kind.MOVIE, rtve to Kind.SERIES), FreeTitles.due(empty, listOf(rtve), today))
        val films = FreeTitles.part(rtve, Kind.MOVIE, listOf(found(1, "Uno")), empty, today - 3)
        val series = FreeTitles.part(rtve, Kind.SERIES, emptyList(), empty, today - FreeTitles.REFRESH_DAYS)
        val catalog = FreeTitles.merged(FreeTitles.merged(empty, films), series)
        assertEquals(listOf(rtve to Kind.SERIES), FreeTitles.due(catalog, listOf(rtve), today))
        // A service switched on since is read at once
        assertEquals(listOf(rtve to Kind.SERIES, plex to Kind.MOVIE, plex to Kind.SERIES), FreeTitles.due(catalog, listOf(rtve, plex), today))
    }

    @Test
    fun aPartKeepsWhatAGridCanShow() {
        val part = FreeTitles.part(rtve, Kind.SERIES, listOf(
            found(10, "Una serie", Kind.SERIES),
            found(11, "Sin póster", Kind.SERIES, poster = null),
            found(12, "Para adultos", Kind.SERIES, adult = true),
            found(13, "Dibujos para niños", Kind.SERIES, genres = listOf(16, 10762)),
            found(14, "Telediario", Kind.SERIES, genres = listOf(10763)),
            found(15, "Una película entre series", Kind.MOVIE),
            found(10, "Una serie", Kind.SERIES),
            found(16, "Pocos votos", Kind.SERIES, votes = 3),
        ), FreeCatalog(), today)
        assertEquals(listOf(10, 16), part.titles.map { it.ref.id })
        assertEquals(today, part.titles.first().seen)
        // A rating counts with enough votes
        assertNull(part.titles.last().rating)
        // Read again, a title keeps the day it first came
        val again = FreeTitles.part(rtve, Kind.SERIES, listOf(found(16, "Pocos votos", Kind.SERIES), found(17, "Nueva", Kind.SERIES)),
            FreeTitles.merged(FreeCatalog(), part), today + 8)
        assertEquals(listOf(today, today + 8), again.titles.map { it.seen })
    }

    @Test
    fun whatDiscoverCannotTellIsLookedAtFirst() {
        val films = FreeTitles.part(rakuten, Kind.MOVIE, listOf(found(20, "Popular", popularity = 90.0),
            found(21, "Menos", popularity = 5.0), found(22, "Media", popularity = 40.0)), FreeCatalog(), today)
        val series = FreeTitles.part(rakuten, Kind.SERIES, listOf(found(23, "Serie", Kind.SERIES)), FreeCatalog(), today)
        var catalog = FreeTitles.merged(FreeTitles.merged(FreeCatalog(), films), series)
        // Rakuten's films only (its store rents them), the most popular first; its series as discover says
        assertEquals(listOf(20, 22, 21), FreeTitles.toCheck(catalog, listOf(rakuten), today).map { it.id })
        assertEquals(listOf(23), FreeTitles.shown(catalog, listOf(rakuten)).map { it.ref.id })
        // A look's verdict: free or with ads on a free provider; a rental or a subscription's ads plan never
        assertEquals(setOf("rakuten"), FreeTitles.freeOn(listOf("ads" to 35, "rent" to 10)))
        assertEquals(emptySet<String>(), FreeTitles.freeOn(listOf("rent" to 35, "buy" to 35, "ads" to 1796, "flatrate" to 8)))
        assertEquals(setOf("plex", "rtve"), FreeTitles.freeOn(listOf("ads" to 538, "free" to 541)))
        catalog = FreeTitles.checked(catalog, TmdbRef(Kind.MOVIE, 20), setOf("rakuten"), today)
        catalog = FreeTitles.checked(catalog, TmdbRef(Kind.MOVIE, 22), setOf("plex"), today)
        assertEquals(FreeTitles.CHECKS_A_DAY - 2, FreeTitles.checksLeft(catalog, today))
        assertEquals(FreeTitles.CHECKS_A_DAY, FreeTitles.checksLeft(catalog, today + 1))
        // Free on Rakuten shows; free elsewhere only (to rent on Rakuten) does not; not looked at yet, neither
        assertEquals(listOf(20, 23), FreeTitles.shown(catalog, listOf(rakuten)).map { it.ref.id })
        assertEquals(listOf(21), FreeTitles.toCheck(catalog, listOf(rakuten), today).map { it.id })
        // A look is good for a month
        assertEquals(listOf(20, 22, 21), FreeTitles.toCheck(catalog, listOf(rakuten), today + FreeTitles.CHECK_DAYS).map { it.id })
        // Read again without a title, its look is forgotten
        val again = FreeTitles.part(rakuten, Kind.MOVIE, listOf(found(22, "Media", popularity = 40.0)), catalog, today + 7)
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 22)), FreeTitles.merged(catalog, again).checks.keys)
    }

    @Test
    fun aTitleOnTwoServicesIsOneAndASwitchedOffServicesGo() {
        val onRtve = FreeTitles.part(rtve, Kind.MOVIE, listOf(found(30, "Compartida", popularity = 5.0), found(31, "Solo RTVE")),
            FreeCatalog(), today)
        val onPlex = FreeTitles.part(plex, Kind.MOVIE, listOf(found(30, "Compartida", popularity = 5.0), found(32, "Solo Plex", popularity = 50.0)),
            FreeCatalog(), today)
        val catalog = FreeTitles.merged(FreeTitles.merged(FreeCatalog(), onPlex), onRtve)
        val both = FreeTitles.shown(catalog, listOf(rtve, plex))
        assertEquals(listOf(32, 31, 30), both.map { it.ref.id })
        // The first service in Vesper's order has it (RTVE Play before Plex)
        assertEquals("rtve", both.first { it.ref.id == 30 }.service)
        assertEquals(listOf(32, 30), FreeTitles.shown(catalog, listOf(plex)).map { it.ref.id })
        assertTrue(FreeTitles.shown(catalog, emptyList()).isEmpty())
    }

    @Test
    fun eachGridTakesItsOwn() {
        val anime = FreeTitles.part(plex, Kind.SERIES, listOf(found(40, "Anime", Kind.SERIES, listOf(16, 10759), "ja"),
            found(41, "Dibujos", Kind.SERIES, listOf(16, 35), "en"),
            found(42, "Documental", Kind.SERIES, listOf(99), "es")), FreeCatalog(), today).titles
        fun shelf(shelf: Shelf) = anime.filter { FreeTitles.belongs(it, shelf) }.map { it.ref.id }
        assertEquals(listOf(40, 41, 42), shelf(Shelf.SERIES))
        assertEquals(emptyList<Int>(), shelf(Shelf.MOVIES))
        assertEquals(listOf(40), shelf(Shelf.ANIME))
        assertEquals(listOf(42), shelf(Shelf.DOCUMENTARIES))
        // A library's or a genre's grid is the library's alone
        assertEquals(emptyList<Int>(), shelf(Shelf.Genre("Animación")))
        assertEquals(emptyList<Int>(), shelf(Shelf.Library(UUID.randomUUID(), "Anime", series = true)))
        assertEquals(listOf("Acción", "Animación"), FreeTitles.genreNames(listOf(10759, 16, 999)))
    }

    @Test
    fun jellyfinsTitlesComeFirst() {
        val part = FreeTitles.part(rtve, Kind.MOVIE, listOf(
            found(50, "En la biblioteca por id", popularity = 90.0),
            found(51, "El mismo nombre", popularity = 80.0),
            found(52, "Solo gratis", popularity = 70.0),
            found(53, "Otra gratis", popularity = 60.0)), FreeCatalog(), today)
        val libraryTitle = Title(UUID.randomUUID(), Kind.MOVIE, "El mismo nombre", year = 2001)
        val library = listOf(ShelfTitle(libraryTitle, Shelves.orderKey(libraryTitle.name), 'M', played = false, is4k = false,
            genres = emptyList(), added = 0))
        val block = FreeTitles.block(part.titles, Shelf.MOVIES, library, listOf(rtve), mapOf(541 to "/rtve.png"),
            inLibrary = { it.id == 50 }, tmdbOf = { ServerIndex.tmdbKey(null, it) })
        assertEquals(listOf("Solo gratis", "Otra gratis"), block.map { it.title.name })
        val card = block.first()
        assertEquals("rtve", card.title.elsewhere?.service)
        assertEquals("RTVE Play", card.title.elsewhere?.serviceName)
        assertEquals("/rtve.png", card.title.elsewhere?.logo)
        assertEquals("https://image.tmdb.org/t/p/w342/p52.jpg", card.title.art)
        assertFalse(card.played)
        assertFalse(card.is4k)
        // Recién añadidas: the day it came, the most popular first that day
        assertTrue(block[0].added > block[1].added)
        assertEquals(today * 86_400L, block[0].added / 86_400L * 86_400L)
        // The grid's own order and filters apply within the block
        assertEquals(listOf("Otra gratis", "Solo gratis"), Shelves.apply(block, ShelfView(sort = Sort.TITLE)).map { it.title.name })
        assertTrue(Shelves.apply(block, ShelfView(only4k = true)).isEmpty())
        assertEquals(2, Shelves.apply(block, ShelfView(unwatched = true)).size)
        assertTrue(ShelfView(onlyVesper = true).filtered)
    }

    @Test
    fun theCatalogueIsKept() {
        val films = FreeTitles.part(rakuten, Kind.MOVIE, listOf(found(60, "Película", genres = listOf(28, 12))), FreeCatalog(), today)
        val series = FreeTitles.part(rtve, Kind.SERIES, listOf(found(61, "Serie", Kind.SERIES, language = "ja")), FreeCatalog(), today)
        val catalog = FreeTitles.checked(FreeTitles.merged(FreeTitles.merged(FreeCatalog(), films), series),
            TmdbRef(Kind.MOVIE, 60), setOf("rakuten"), today)
        val read = FreeTitles.read(FreeTitles.write(catalog))!!
        assertEquals(catalog, read)
        assertNull(FreeTitles.read("""{"version": 99}"""))
        assertNull(FreeTitles.read("not json"))
        assertNull(FreeTitles.read(null))
    }
}
