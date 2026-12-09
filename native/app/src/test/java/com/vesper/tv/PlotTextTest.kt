package com.vesper.tv

import com.vesper.tv.jellyfin.PlotText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Plots as Vesper draws them, without Markdown's emphasis marks: invented plots. */
class PlotTextTest {
    @Test
    fun aBooksTitleInAsterisksLosesThem() {
        // As TMDb's Spanish plot of a film came (the emulator, 9 December 2026)
        assertEquals("Una historia de dos hermanas basada en La casa del faro de Elena Brugal.",
            PlotText.shown("Una historia de dos hermanas basada en *La casa del faro* de Elena Brugal."))
    }

    @Test
    fun doubleAndTripleMarksAndUnderscoresGoToo() {
        assertEquals("Estreno: El último verano llega por fin, y Nadie vuelve también.",
            PlotText.shown("**Estreno**: _El último verano_ llega por fin, y ***Nadie vuelve*** también."))
        assertEquals("Uno y dos.\nTres.", PlotText.shown("*Uno* y __dos__.\n*Tres*."))
    }

    @Test
    fun aLoneMarkOrOneInsideAWordStays() {
        for (text in listOf("Basada en hechos reales*.", "Un juego de 5*3 casillas.", "Su apodo era el_tuerto_ en clave.",
                "Una cuenta * otra cuenta.", "*Empieza aquí y no acaba", "*Uno_ mezclado.")) {
            assertEquals(text, PlotText.shown(text))
        }
    }

    @Test
    fun noneIsNullAndATextWithNoMarksIsOnlyTrimmed() {
        assertNull(PlotText.shown(null))
        assertNull(PlotText.shown("   "))
        assertEquals("", PlotText.plain(""))
        val plain = "Un barquero cruza el río cada noche."
        assertEquals(plain, PlotText.shown(plain))
        assertEquals(plain, PlotText.shown("  $plain\n"))
        // Marks around nothing are no emphasis
        assertEquals("**", PlotText.shown("**"))
    }
}
