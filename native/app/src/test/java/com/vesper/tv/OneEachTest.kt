package com.vesper.tv

import com.vesper.tv.daily.AiRows
import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.Outside
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.jellyfin.oneEach
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** One entry per title by its name and year or its TMDb id (jellyfin/Titles.kt's OneEach). Invented titles and ids. */
class OneEachTest {
    private fun id(n: Int): UUID = UUID.nameUUIDFromBytes("one-each-$n".toByteArray())
    private fun film(n: Int, name: String, year: Int? = 2019) = Title(id(n), Kind.MOVIE, name, year = year)
    private fun theirs(tmdb: Int, name: String): Title {
        val ref = TmdbRef(Kind.MOVIE, tmdb)
        return Title(elsewhereId(ref), Kind.MOVIE, name, year = 2019, elsewhere = ElsewhereMark(ref, "svc", "Servicio", null))
    }

    private val index = ServerIndex(0, 0, linkedMapOf(
        id(1) to IndexEntry(Kind.MOVIE, "9001"),
        id(2) to IndexEntry(Kind.MOVIE, "9001"),
        id(3) to IndexEntry(Kind.MOVIE, "9002"),
        id(4) to IndexEntry(Kind.SERIES, "9001"),
        id(5) to IndexEntry(Kind.MOVIE, null),
        id(6) to IndexEntry(Kind.MOVIE, "9004"),
        id(7) to IndexEntry(Kind.MOVIE, "9005"),
    ))
    private val keys = { title: Title -> ServerIndex.tmdbKey(index, title) }

    @Test
    fun copiesNamedApartAreOneEntryTheFirst() {
        val row = listOf(film(1, "El faro del norte"), film(2, "The Northern Lighthouse"), film(3, "Bruma"))
        assertEquals(listOf(id(1), id(3)), row.oneEach(keys).map { it.id })
    }

    @Test
    fun copiesOfDifferentYearsAreOneEntry() {
        val row = listOf(film(1, "El faro del norte", 2019), film(2, "El faro del norte", 2020))
        assertEquals(listOf(id(1)), row.oneEach(keys).map { it.id })
    }

    @Test
    fun aFilmAndASeriesOfOneNumberStayTwo() {
        val row = listOf(film(1, "El faro del norte"), Title(id(4), Kind.SERIES, "El faro", year = 2021))
        assertEquals(2, row.oneEach(keys).size)
    }

    @Test
    fun withoutAnIndexNamesAndYearsDecideAsBefore() {
        val none = { title: Title -> ServerIndex.tmdbKey(null, title) }
        val row = listOf(film(1, "El faro del norte"), film(2, "The Northern Lighthouse"), film(5, "El faro del norte"))
        assertEquals(listOf(id(1), id(2)), row.oneEach(none).map { it.id })
    }

    @Test
    fun aServiceTitleTheLibraryHasUnderAnotherNameIsTheLibrarys() {
        val library = listOf(film(1, "El faro del norte"), film(3, "Bruma"), film(6, "Ceniza"), film(7, "Marea"))
        val same = theirs(9001, "Northern Lighthouse")
        val other = theirs(9003, "Otra orilla")
        val mixed = Outside.mix(library, listOf(same, other), 10, ranked = false, tmdbOf = keys)
        assertEquals(library.map { it.id } + other.id, mixed.map { it.id })
    }

    @Test
    fun theAiRowsLeaveOutCopiesTop10Shows() {
        val top = Row("top10", "Top 10", RowShape.POSTER, listOf(film(1, "El faro del norte")))
        val themed = Row(AiRows.themedKey(0), "Tema", RowShape.POSTER,
            listOf(film(2, "The Northern Lighthouse")) + (10..20).map { film(it, "Titulo $it") })
        val kept = AiRows.withoutShown(listOf(top, themed), keys)
        val row = kept.first { it.key == AiRows.themedKey(0) }
        assertTrue(row.titles.none { it.id == id(2) })
        assertEquals(11, row.titles.size)
    }

    @Test
    fun theGridsMergeCopiesByTheirTmdbId() {
        fun shelf(title: Title, is4k: Boolean) = ShelfTitle(title = title, order = title.name.lowercase(),
            letter = title.name.first().uppercaseChar(), played = false, is4k = is4k, genres = emptyList(), added = 0L)
        val merged = Shelves.merge(listOf(shelf(film(1, "El faro del norte"), false),
            shelf(film(2, "The Northern Lighthouse"), true), shelf(film(3, "Bruma"), false)), keys)
        assertEquals(listOf(id(2), id(3)), merged.map { it.title.id })
        assertTrue(merged.first().is4k)
    }
}
