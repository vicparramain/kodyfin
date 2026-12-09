package com.vesper.tv

import com.vesper.tv.jellyfin.PlotLanguage
import com.vesper.tv.jellyfin.SpanishPlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The Spanish plots kept on the device, and when a title TMDb had none for is asked again: invented ids and plots. */
class SpanishPlotsTest {
    private val film = UUID.fromString("0f0e0d0c-0b0a-4909-8807-060504030201")
    private val series = UUID.fromString("11111111-2222-4333-8444-555555555555")

    @Test
    fun whatIsKeptReadsBack() {
        val plots = mapOf(film to "Un barquero cruza el río cada noche con un pasajero que nunca habla.")
        val missed = mapOf(series to 20_400L)
        val (readPlots, readMissed) = SpanishPlots.decode(SpanishPlots.encode(plots, missed))!!
        assertEquals(plots, readPlots)
        assertEquals(missed, readMissed)
    }

    @Test
    fun aBrokenFileOrStrangeEntriesReadAsNothing() {
        assertNull(SpanishPlots.decode("not json"))
        val (plots, missed) = SpanishPlots.decode("""{"plots": {"not-an-id": "x", "$film": "  "}, "missed": {"$series": -3}}""")!!
        assertTrue(plots.isEmpty())
        assertTrue(missed.isEmpty())
    }

    @Test
    fun aTitleWithNoSpanishPlotIsAskedAgainAfterAWeek() {
        assertTrue(SpanishPlots.lately(100, 100))
        assertTrue(SpanishPlots.lately(100, 100 + SpanishPlots.RETRY_DAYS - 1))
        assertFalse(SpanishPlots.lately(100, 100 + SpanishPlots.RETRY_DAYS))
        // A day ahead of today (a clock put back) is not kept
        assertFalse(SpanishPlots.lately(101, 100))
    }

    @Test
    fun theWalkReadsAsTheWordsDo() {
        // Apostrophes stay in a word, digits and signs split them, long words only count
        assertTrue(PlotLanguage.looksEnglish("It's 1999: the twins' father, a retired boxer, returns to their town with a debt and a secret."))
        assertFalse(PlotLanguage.looksEnglish("the the the"))
        assertFalse(PlotLanguage.looksEnglish(""))
        assertFalse(PlotLanguage.looksEnglish(null))
    }
}
