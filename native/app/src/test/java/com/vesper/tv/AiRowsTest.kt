package com.vesper.tv

import com.vesper.tv.ai.Theme
import com.vesper.tv.daily.AiMade
import com.vesper.tv.daily.AiRecord
import com.vesper.tv.daily.AiRows
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Elegidas para ti and the themed rows as the app keeps and shows them (daily/AiRows): every title and id made up. */
class AiRowsTest {
    private val today = 20_000L

    private fun id(n: Long) = UUID(0xA1L, n)

    private fun card(id: Int, service: String = "netflix", rental: Boolean = false) =
        OutsideCard(TmdbRef(Kind.MOVIE, id), "Film $id", 2021, "/$id.jpg", null, "Una historia.", listOf("Drama"), 100, null, 7f, service, rental)

    private val made = AiMade(today, listOf(id(1) to "Si te gustó «Hielo fino», más suspense", id(2) to "Un 7,8 en TMDb"),
        mapOf(id(3) to "Aventuras con un 7,9 en TMDb"),
        listOf(Theme("Series de misterio para maratonear", listOf(id(4), id(5)), listOf(card(9601), card(9602, "prime", rental = true)))),
        id(6) to "Misterio con un 7,5 en TMDb")

    @Test
    fun theRecordReadsBack() {
        val record = AiRecord(made, listOf("Series de misterio para maratonear", "Para una noche de lluvia"), today, 2, false)
        assertEquals(record, AiRows.read(AiRows.write(record)))
        // A record from before Para esta noche reads with none; Inicio is given it as it was made
        val before = AiRecord(made.copy(tonight = null))
        assertEquals(before, AiRows.read(AiRows.write(before)))
        assertEquals(made.tonight, AiRows.shown(made, emptyList(), false, emptyMap()).tonight)
        assertEquals(AiRecord(), AiRows.read(AiRows.write(AiRecord())))
        assertEquals(AiRecord(null, emptyList(), today, 3, true), AiRows.read(AiRows.write(AiRecord(null, emptyList(), today, 3, true))))
        assertNull(AiRows.read("not json"))
        assertNull(AiRows.read("""{"version": 2}"""))
    }

    @Test
    fun theDayIsAskedOnceAndTriedThreeTimesAtMost() {
        assertTrue(AiRows.due(null, today))
        val done = AiRows.succeeded(null, made)
        assertEquals(listOf("Series de misterio para maratonear"), done.names)
        assertFalse(AiRows.due(done, today))
        assertTrue(AiRows.due(done, today + 1))
        var record = AiRows.failed(done, today + 1, final = false)
        assertEquals(1, record.tries)
        assertEquals(made, record.made)
        assertTrue(AiRows.due(record, today + 1))
        record = AiRows.failed(AiRows.failed(record, today + 1, final = false), today + 1, final = false)
        assertEquals(AiRows.TRIES, record.tries)
        assertFalse(AiRows.due(record, today + 1))
        assertTrue(AiRows.due(record, today + 2))
        // Google refused the key, or the day's quota is spent: no more tries today, again tomorrow
        val stopped = AiRows.failed(done, today + 1, final = true)
        assertFalse(AiRows.due(stopped, today + 1))
        assertTrue(AiRows.failed(stopped, today + 1, final = false).stopped)
        assertTrue(AiRows.due(stopped, today + 2))
        assertEquals(1, AiRows.failed(stopped, today + 2, final = false).tries)
    }

    @Test
    fun theLastGoodSetShowsThreeDaysAndItsNamesAreRemembered() {
        val record = AiRecord(made, listOf("Para una noche de lluvia"), today, 1)
        assertEquals(made, AiRows.current(record, today + AiRows.KEEP_DAYS))
        assertNull(AiRows.current(record, today + AiRows.KEEP_DAYS + 1))
        assertNull(AiRows.current(record, today - 1))
        assertNull(AiRows.current(null, today))
        val next = made.copy(day = today + 1, themes = listOf(Theme("Comedias para desconectar", listOf(id(6)))))
        val after = AiRows.succeeded(record, next)
        assertEquals(listOf("Comedias para desconectar", "Para una noche de lluvia"), after.names)
        assertEquals(today + 1 to 1, after.triedDay to after.tries)
        assertEquals(listOf("Comedias para desconectar", "Para una noche de lluvia"), AiRows.avoid(after))
        assertEquals(emptyList<String>(), AiRows.avoid(null))
    }

    @Test
    fun theThemesShowOnlyTheServicesStillTheirsAndNothingPutAside() {
        val netflix = Services.of("netflix")!!
        val set = made.copy(themes = listOf(Theme("Series de misterio para maratonear", listOf(id(4)),
            listOf(card(9601), card(9602, "prime"), card(9603, rental = true), card(9604)))))
        val shown = AiRows.shown(set, listOf(netflix), rentals = false, logos = mapOf(8 to "/netflix.png"),
            putAside = setOf(TmdbRef(Kind.MOVIE, 9604)))
        val theme = shown.themes.single()
        assertEquals("Series de misterio para maratonear", theme.name)
        assertEquals(listOf(id(4)), theme.ids)
        assertEquals(listOf(elsewhereId(TmdbRef(Kind.MOVIE, 9601))), theme.outside.map { it.id })
        assertEquals("/netflix.png", theme.outside.single().elsewhere?.logo)
        assertEquals(set.chosen, shown.chosen)
        assertEquals(set.reasons, shown.reasons)
        // Rentals counted, and nothing put aside: Prime Video's alone stays out
        assertEquals(listOf(9601, 9603, 9604), AiRows.shown(set, listOf(netflix), rentals = true, logos = emptyMap())
            .themes.single().outside.map { it.elsewhere?.ref?.id })
    }

    @Test
    fun aKeptThemeWhoseNameSaysItsTitlesWereSeenNoLongerShows() {
        val set = made.copy(themes = listOf(Theme("Dramas y misterios que viste", listOf(id(4))),
            Theme("Misterios para ver sin prisa", listOf(id(5)))))
        assertEquals(listOf("Misterios para ver sin prisa"),
            AiRows.shown(set, emptyList(), rentals = false, logos = emptyMap()).themes.map { it.name })
    }

    private fun title(n: Long) = Title(id(100 + n), Kind.MOVIE, "Título $n", year = 2020)

    private fun row(key: String, titles: List<Title>) = Row(key, key, RowShape.POSTER, titles)

    @Test
    fun anAiRowShowsNoTitleTheSuggestionsAboveItShow() {
        val top = (1L..2L).map(::title)
        // Another copy of a title of Top 10 is that title
        val picks = listOf(top[0].copy(id = id(999))) + (3L..6L).map(::title)
        val first = listOf(picks[1]) + (8L..13L).map(::title)
        val second = listOf(first[1]) + (14L..18L).map(::title)
        val rows = listOf(row("continue", listOf(top[1])), row("top10", top), row(AiRows.CHOSEN_KEY, picks),
            row("because", listOf(title(7))), row(AiRows.themedKey(0), first), row("movies", listOf(top[0])),
            row(AiRows.themedKey(1), second))
        val shown = AiRows.withoutShown(rows)
        // The second themed row, left with five, goes; Novedades keeps its own
        assertEquals(listOf("continue", "top10", "picks", "because", "themed:0", "movies"), shown.map { it.key })
        assertEquals(picks.drop(1), shown[2].titles)
        assertEquals(first.drop(1), shown[4].titles)
        assertEquals(listOf(top[0]), shown[5].titles)
        // With three left Elegidas para ti goes too
        val few = AiRows.withoutShown(listOf(row("top10", top), row(AiRows.CHOSEN_KEY, top + (3L..5L).map(::title))))
        assertEquals(listOf("top10"), few.map { it.key })
    }

    @Test
    fun kodyfinsRecordsAreRead() {
        val rated = AiRows.rated("""{"0123456789abcdef0123456789abcdef": {"r": "down"},
            "01234567-89ab-cdef-0123-456789abcde0": {"r": "love"}, "0123456789abcdef0123456789abcde1": {"r": "meh"},
            "not an id": {"r": "up"}, "0123456789abcdef0123456789abcde2": "up"}""")
        assertEquals(setOf(UUID(0x0123456789abcdefL, 0x0123456789abcdefL), UUID(0x0123456789abcdefL, 0x0123456789abcde0L)), rated.toSet())
        assertEquals(emptyList<UUID>(), AiRows.rated(null))
        assertEquals(emptyList<UUID>(), AiRows.rated("[]"))
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 9101), TmdbRef(Kind.SERIES, 9202)), AiRows.putAside(
            """{"titles": {"Movie:9101": {"at": 1}, "Series:9202": {}, "Person:9303": {}, "Movie:x": {}, "Movie:0": {}}}"""))
        assertEquals(emptySet<TmdbRef>(), AiRows.putAside("""{"other": 1}"""))
        assertEquals(emptySet<TmdbRef>(), AiRows.putAside(null))
        assertEquals(UUID(0x0123456789abcdefL, 0x0123456789abcdefL), AiRows.idOf("0123456789ABCDEF0123456789abcdef"))
        assertNull(AiRows.idOf("0123456789abcdef0123456789abcde"))
        assertNull(AiRows.idOf("0123456789abcdef0123456789abcdeg"))
    }

    @Test
    fun aChildrensLibraryIsKnownByItsName() {
        assertTrue(AiRows.kids("Infantil"))
        assertTrue(AiRows.kids("Películas para niños"))
        assertTrue(AiRows.kids("Kids"))
        assertFalse(AiRows.kids("Películas"))
        assertFalse(AiRows.kids("Pequeñas historias"))
        assertFalse(AiRows.kids(null))
        assertEquals("themed:1", AiRows.themedKey(1))
    }
}
