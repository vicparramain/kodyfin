package com.vesper.tv

import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.Themes
import com.vesper.tv.ai.keyOf
import com.vesper.tv.jellyfin.Kind
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Filas temáticas (ai/Themes): the names Gemini gives, checked against what was sent; every title made up. */
class ThemesTest {
    private fun entry(n: Long, name: String, kind: Kind, genres: List<String>, year: Int = 2015) =
        AiEntry(keyOf(name, year), name, year, kind, genres, 7.5f, id = UUID(0x7E3L, n))

    /** 1 to 20, series of mystery; 21 to 25, comedies. */
    private val offered = (1L..20L).map { entry(it, "Serie $it", Kind.SERIES, listOf("Misterio", "Drama")) } +
        (21L..25L).map { entry(it, "Película $it", Kind.MOVIE, listOf("Comedia")) }
    private val history = listOf(AiEntry(keyOf("Hielo fino", 2019), "Hielo fino", 2019, Kind.MOVIE, listOf("Suspense"), said = Said.UP))

    private val answer = JSONArray("""[
        {"nombre": "«Series de misterio para maratonear».", "titulos": [1,2,3,4,5,6,7,8,9,10,11,12,21,1,99,"3",13.0]},
        {"nombre": "Series de drama", "titulos": [14,15,16,17,18,19,20,13,12,11,10]},
        {"nombre": "Comedias para desconectar", "titulos": [21,22,23,24,25]},
        {"nombre": "Misterios para una noche larga", "titulos": [13,14,15,16,17,18,19,20,1,2,3]}
    ]""")

    private fun ids(vararg numbers: Int) = numbers.map { UUID(0x7E3L, it.toLong()) }

    @Test
    fun aNameSaysWhatItsTitlesAre() {
        val mystery = Themes.claims("Series de misterio para maratonear", 2026)!!
        assertEquals(setOf(Kind.SERIES), mystery.kinds)
        assertEquals(listOf(setOf("Misterio", "Suspense", "Crimen")), mystery.genres)
        assertNull(mystery.years)
        assertTrue(Themes.fits(entry(1, "A", Kind.SERIES, listOf("Crimen", "Drama")), mystery))
        assertFalse(Themes.fits(entry(2, "B", Kind.MOVIE, listOf("Misterio")), mystery))
        assertFalse(Themes.fits(entry(3, "C", Kind.SERIES, listOf("Comedia")), mystery))
        assertEquals(1990..1999, Themes.claims("Thrillers de los noventa", 2026)!!.years)
        assertEquals(1900..2001, Themes.claims("Clásicos para una noche de lluvia", 2026)!!.years)
        // Nothing sent says how long a title is
        assertNull(Themes.claims("Comedias cortas para desconectar", 2026))
        // Genres listed with a conjunction are a choice
        assertEquals(1, Themes.claims("Misterio y terror para no dormir", 2026)!!.genres.size)
    }

    @Test
    fun aNameIsCleanAndSaysMoreThanAGenre() {
        assertEquals("Thrillers que no te dejan respirar", Themes.cleanName("«Thrillers que no te dejan respirar».", emptyList()))
        assertEquals("Para ver en Navidad con calma", Themes.cleanName("Para ver en Navidad con calma", emptyList()))
        assertEquals("", Themes.cleanName("Series de drama", emptyList()))
        assertEquals("", Themes.cleanName("Joyas del cine de terror", emptyList()))
        assertEquals("", Themes.cleanName("Noches de Tokio", emptyList()))
        assertEquals("", Themes.cleanName("Comedias con Ana Torres", emptyList()))
        assertEquals("", Themes.cleanName("Drama", emptyList()))
        assertEquals("", Themes.cleanName("Las joyas de tu servidor", emptyList()))
        // Never that the household saw them: the themes hold titles it has not seen
        assertEquals("", Themes.cleanName("Dramas y misterios que viste", emptyList()))
        assertEquals("", Themes.cleanName("Thrillers como los que has visto", emptyList()))
        assertEquals("", Themes.cleanName("Comedias que os encantaron", emptyList()))
        assertEquals("Misterios para ver sin prisa", Themes.cleanName("Misterios para ver sin prisa", emptyList()))
        // No title the household watched
        assertEquals("", Themes.cleanName("Si te gustó hielo fino", Themes.watchedNames(history)))
        // In the singular
        assertEquals("Para cuando te apetece reír", Themes.cleanName("Para cuando os apetece reír", emptyList()))
    }

    @Test
    fun aThemeKeepsOnlyTheTitlesItsNameIsTrueOf() {
        val themes = Themes.read(answer, offered, history, avoid = emptyList(), year = 2026, taken = emptySet())
        assertEquals(1, themes.size)
        assertEquals("Series de misterio para maratonear", themes.single().name)
        // Not the film, not one twice, nothing outside the list, only whole numbers
        assertEquals(ids(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13), themes.single().ids)
    }

    @Test
    fun aNameOfTheLastDaysOrATitleOfElegidasIsNotRepeated() {
        val again = Themes.read(answer, offered, history, avoid = listOf("Series de misterio para maratonear"), year = 2026,
            taken = emptySet())
        assertEquals(listOf("Misterios para una noche larga"), again.map { it.name })
        assertEquals(ids(13, 14, 15, 16, 17, 18, 19, 20, 1, 2, 3), again.single().ids)
        // Two of the first theme's titles are in Elegidas para ti: it shows without them, and the last, left
        // with seven titles once the first took its own, goes
        val chosen = setOf(offered[0].key, offered[1].key)
        val left = Themes.read(answer, offered, history, avoid = emptyList(), year = 2026, taken = chosen)
        assertEquals(listOf("Series de misterio para maratonear"), left.map { it.name })
        assertEquals(ids(3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13), left.single().ids)
        // With four taken, nine are left: fewer than a row holds
        val more = setOf(offered[0].key, offered[1].key, offered[2].key, offered[3].key)
        assertEquals(emptyList<String>(), Themes.read(answer, offered, history, emptyList(), 2026, more).map { it.name })
    }

    @Test
    fun theNamesToAvoidAreTodaysThenTheLastDays() {
        assertEquals(listOf("Uno", "Dos", "Tres"), Themes.remembered(listOf("Uno", "Dos"), listOf("dos", "Tres", " ")))
        assertEquals(Themes.MEMORY, Themes.remembered((1..20).map { "Nombre $it" }, emptyList()).size)
        assertFalse(Themes.wanted(19))
        assertTrue(Themes.wanted(20))
        val task = Themes.task(25, listOf("Series de misterio para maratonear"))
        assertTrue(task.contains("del 1 al 25"))
        assertTrue(task.contains("«Series de misterio para maratonear»"))
        assertTrue(task.contains("que el nombre no diga que los vio"))
    }
}
