package com.vesper.tv

import com.vesper.tv.jellyfin.PlotLanguage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which plots a title's page asks TMDb for again in Spanish: invented plots. */
class PlotLanguageTest {
    @Test
    fun anEnglishPlotIsEnglish() {
        assertTrue(PlotLanguage.looksEnglish("In a small harbour town, the son of a ferryman falls for the mayor's wife and is drawn into their quarrel."))
        assertTrue(PlotLanguage.looksEnglish("When her sister vanishes after a storm, a young baker searches the island with the help of an old sailor."))
    }

    @Test
    fun namesWithDeAndLaKeepAnEnglishPlotEnglish() {
        // Le Rouge et le Noir's plot on the TV read as Spanish by its names' particles (9 December 2026)
        assertTrue(PlotLanguage.looksEnglish("Marc Delorme, a gifted but restless young painter, chases fame and love. Torn between shy " +
            "Claire de Rives and bold Agnès de La Motte, his rise leads to a bitter clash of art, pride, and money."))
    }

    @Test
    fun aSpanishPlotIsNot() {
        assertFalse(PlotLanguage.looksEnglish("En un pequeño puerto, el hijo de un barquero se enamora de la mujer del alcalde y se ve envuelto en su disputa."))
        assertFalse(PlotLanguage.looksEnglish("Cuando su hermana desaparece tras una tormenta, una joven panadera recorre la isla con la ayuda de un viejo marinero."))
    }

    @Test
    fun englishNamesInASpanishPlotKeepItSpanish() {
        assertFalse(PlotLanguage.looksEnglish("La banda The Who of London toca en el festival de la ciudad, y el público se vuelve loco con su música."))
    }

    @Test
    fun aShortOrMissingPlotIsNotEnglish() {
        assertFalse(PlotLanguage.looksEnglish(null))
        assertFalse(PlotLanguage.looksEnglish(""))
        assertFalse(PlotLanguage.looksEnglish("The end of it all"))
    }
}
