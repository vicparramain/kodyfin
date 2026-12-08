package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.OutsidePick
import com.vesper.tv.tmdb.Found
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** Buscar's titles of the household's services: TMDb's search read, and what is asked where it is. */
class OutsideSearchTest {
    @Test
    fun searchKeepsFilmsAndSeriesInItsOrder() {
        val body = """{"page":1,"results":[
            {"id":101,"media_type":"movie","title":"Arena roja","release_date":"2021-09-15","poster_path":"/a.jpg","popularity":80.5},
            {"id":7,"media_type":"person","name":"Someone"},
            {"id":202,"media_type":"tv","name":"Arena roja: la orden","first_air_date":"2024-11-17","poster_path":null,"popularity":40},
            {"id":303,"media_type":"movie","title":"Not for here","adult":true,"poster_path":"/b.jpg"},
            {"id":404,"media_type":"movie","title":"Arena roja 3","release_date":"","poster_path":"/c.jpg"}
        ]}"""
        val found = TmdbRead.search(body)!!
        assertEquals(listOf(TmdbRef(Kind.MOVIE, 101), TmdbRef(Kind.SERIES, 202), TmdbRef(Kind.MOVIE, 404)), found.map { it.ref })
        assertEquals(2021, found[0].year)
        assertEquals("/a.jpg", found[0].poster)
        assertEquals("Arena roja: la orden", found[1].name)
        assertNull(found[1].poster)
        assertNull(found[2].year)
        assertNull(TmdbRead.search("not json"))
    }

    @Test
    fun onlyTitlesTheLibraryLacksAreAskedAboutAndAFewAtMost() {
        val inIndex = TmdbRef(Kind.MOVIE, 1)
        val library = listOf(Title(UUID(0x5EED, 1), Kind.SERIES, "Lantern Hill", year = 2019))
        val found = listOf(
            Found(inIndex, "Arena roja", 2021, "/1.jpg", 9.0),
            Found(TmdbRef(Kind.SERIES, 2), "Lantern Hill", 2019, "/2.jpg", 8.0),
            Found(TmdbRef(Kind.MOVIE, 3), "No Poster", 2020, null, 7.0),
        ) + (4..12).map { Found(TmdbRef(Kind.MOVIE, it), "Title $it", 2000 + it, "/$it.jpg", 1.0) }
        val asked = OutsidePick.toAsk(found, { ref -> if (ref == inIndex) UUID(0x5EED, 9) else null }, library)
        assertEquals((4 until 4 + OutsidePick.ASKED).toList(), asked.map { it.ref.id })
    }
}
