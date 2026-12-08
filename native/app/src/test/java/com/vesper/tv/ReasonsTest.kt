package com.vesper.tv

import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.Reasons
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.keyOf
import com.vesper.tv.jellyfin.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The reasons Gemini writes, checked against what was sent before they show (ai/Reasons): every title made up. */
class ReasonsTest {
    private fun entry(name: String, genres: List<String>, rating: Float? = null, year: Int? = 2021, kind: Kind = Kind.MOVIE,
                      said: Said? = null, n: Long = name.hashCode().toLong()) =
        AiEntry(keyOf(name, year), name, year, kind, genres, rating, id = UUID(0xAEL, n), said = said)

    private val history = listOf(
        entry("Hielo fino", listOf("Suspense"), year = 2019, said = Said.UP),
        entry("Orilla Norte", listOf("Comedia"), year = 2022, kind = Kind.SERIES),
        entry("Bruma", listOf("Suspense"), year = 2018, said = Said.DOWN),
    )
    private val tide = entry("Marea alta", listOf("Suspense", "Drama"), rating = 7.8f)

    private fun check(reason: String, title: AiEntry = tide) = Reasons.check(reason, title, history)

    @Test
    fun aReasonIsOneCleanLine() {
        assertEquals("Si te gustó «Hielo fino», más suspense", Reasons.clean("  Si te gustó \"Hielo fino\", más suspense.  "))
        assertEquals("Un 7,8 en TMDb", Reasons.clean("«Un 7,8 en TMDb»"))
        assertEquals("Un 7,8 en TMDb", Reasons.clean("«Un 7,8 en TMDb»."))
        assertEquals("Hasta mañana...", Reasons.clean("Hasta mañana..."))
        assertEquals("", Reasons.clean("Lo mejor de tu servidor"))
        assertEquals("", Reasons.clean("x".repeat(Reasons.LIMIT + 1)))
        assertEquals("", Reasons.clean("Una [nota] rara"))
    }

    @Test
    fun aReasonOfTheDataStays() {
        assertEquals("Si te gustó «Hielo fino», más suspense", check("Si te gustó «Hielo fino», más suspense"))
        assertEquals("Un 7,8 en TMDb para una noche de suspense", check("Un 7,8 en TMDb para una noche de suspense"))
        assertEquals("Suspense de 2021 con un 7,8 en TMDb", check("Suspense de 2021 con un 7,8 en TMDb"))
        // A watched title written bare goes in «», its year out
        assertEquals("Si te gustó «Hielo fino», más suspense", check("Si te gustó Hielo fino (2019), más suspense"))
    }

    @Test
    fun aLikingTheRatingsDoNotBackSaysViste() {
        assertEquals("Si viste «Hielo fino», más suspense", check("Si te encantó «Hielo fino», más suspense"))
    }

    @Test
    fun whatTheDataDoesNotHoldGoes() {
        // A rating or a year not sent
        assertEquals("", check("Un 8,4 en TMDb"))
        assertEquals("", check("Suspense de 2015 con un 7,8 en TMDb"))
        // Somewhere, someone, a length, episodes: nothing sent says them
        assertEquals("", check("Suspense nórdico con un 7,8 en TMDb"))
        assertEquals("", check("Del director de «Hielo fino»"))
        assertEquals("", check("Dos horas de suspense, como «Hielo fino»"))
        assertEquals("", check("Ocho episodios de suspense, como «Hielo fino»"))
        // A title not watched, one rated No me gusta, one unlike this one, its own name
        assertEquals("", check("Como «Niebla roja», pura tensión"))
        assertEquals("", check("Si viste «Bruma», más suspense"))
        assertEquals("", check("Como «Orilla Norte», pura tensión"))
        assertEquals("", check("Marea alta, con un 7,8 en TMDb"))
        // Praise, and a promise with no hook
        assertEquals("", check("Una joya del suspense con un 7,8 en TMDb"))
        assertEquals("", check("Misterio y suspense para esta noche"))
        // How the viewer lived it is not Vesper's to say
        assertEquals("", check("«Hielo fino» te enganchó: más suspense"))
    }

    @Test
    fun safeReasonsAreMadeOfTheData() {
        assertEquals(listOf("Más suspense, como en «Hielo fino»", "Suspense con un 7,8 en TMDb"),
            Reasons.safe(tide, history).map { it.second })
        // No genre watched and a rating under 7: nothing to say
        assertEquals(emptyList<String>(), Reasons.safe(entry("Faro", listOf("Drama"), rating = 6.5f), history).map { it.second })
    }

    @Test
    fun aRowsReasonsVaryAndFailedOnesGiveWayToSafeOnes() {
        val titles = (1..6).map { entry("Prueba $it", listOf("Suspense"), rating = 7f + it / 10f) }
        val settled = Reasons.settle(titles.map { it to "Si te gustó «Hielo fino», más suspense" }, history)
        val reasons = settled.map { it.second }
        assertTrue(reasons.all { it.isNotEmpty() })
        assertEquals(reasons.size, reasons.map { it.lowercase() }.toSet().size)
        // One watched title in two reasons at most
        assertTrue(reasons.count { "«Hielo fino»" in it } <= Reasons.SAME_TITLE)
        settled.forEach { (title, reason) -> assertEquals(reason, Reasons.check(reason, title, history)) }
        // A rating not sent gives way to one made of the data
        assertEquals("Más suspense, como en «Hielo fino»", Reasons.settle(listOf(tide to "Un 9,9 en TMDb"), history).single().second)
        assertEquals("visto", Reasons.pattern("Si te gustó «Hielo fino», más suspense"))
        assertEquals("nota", Reasons.pattern("Suspense con un 7,8 en TMDb"))
        assertEquals(2, Reasons.quota(4))
        assertEquals(5, Reasons.quota(15))
    }
}
