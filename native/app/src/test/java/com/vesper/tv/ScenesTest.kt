package com.vesper.tv

import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.Cue
import com.vesper.tv.ai.Scenes
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Buscar una escena on the computer: every line and request made up. */
class ScenesTest {

    private val cues = listOf(
        Cue(10.0, 12.0, "Buenos días, Vera."),
        Cue(65.0, 68.0, "El faro se apaga"),
        Cue(68.5, 70.0, "cada noche a las doce."),
        Cue(310.0, 313.0, "[TRUENOS]"),
        Cue(320.0, 323.0, "¡El faro se apaga cada noche a las doce!"),
        Cue(900.0, 903.0, "Nos vemos en el puerto."),
    )

    @Test
    fun aQuoteIsWhatIsLookedFor() {
        assertEquals("se apaga" to true, Scenes.wanted("cuando dice «se apaga»"))
        assertEquals("nos vemos en el puerto" to true, Scenes.wanted("cuando dicen que nos vemos en el puerto"))
        // Too few words after "dice" to be a quote: the whole request
        assertEquals("cuando dice adiós" to false, Scenes.wanted("cuando dice adiós."))
        assertEquals("la escena del faro" to false, Scenes.wanted("  la escena   del faro "))
    }

    @Test
    fun aPhraseIsFoundAcrossALineSplitInTwo() {
        assertEquals(listOf(1, 4), Scenes.local(cues, "cuando dice «el faro se apaga cada noche»"))
        assertEquals(listOf(0), Scenes.local(cues, "buenos dias vera"))
        assertEquals(emptyList<Int>(), Scenes.local(cues, "la escena de la tormenta"))
        // Too short to look for
        assertEquals(emptyList<Int>(), Scenes.local(cues, "«el»"))
    }

    @Test
    fun theWholeDialogueGoesNumbered() {
        val data = Scenes.described(cues, " la escena  del puerto ")
        assertEquals("la escena del puerto", data.request)
        // The sound alone says nothing: no number for it
        assertEquals(listOf(1, 2, 3, 5, 6), data.numbers)
        assertTrue(data.text.startsWith("[0:00]\n1: Buenos días, Vera."))
        assertTrue("[5:00]\n5: ¡El faro se apaga cada noche a las doce!" in data.text)
        assertTrue("[15:00]\n6: Nos vemos en el puerto." in data.text)
    }

    @Test
    fun onlyNumbersSentComeBack() {
        val data = Scenes.described(cues, "el puerto")
        assertEquals(listOf(5, 0), Scenes.answered(JSONObject("""{"lineas": [6, 4, 6, 99, 1]}"""), data))
        assertEquals(listOf(1, 2, 4), Scenes.answered(JSONObject("""{"lineas": [2, 3, 5, 6]}"""), data))
        try {
            Scenes.answered(JSONObject("""{"otra": 1}"""), data)
            fail("an answer with no list")
        } catch (_: AiError) {
        }
    }

    @Test
    fun aMomentLandsJustBeforeItsLine() {
        val found = Scenes.moments(cues, listOf(4, 0), position = 100.0)
        assertEquals(318.0, found[0].start, 0.0)
        assertTrue(found[0].ahead)
        assertEquals("¡El faro se apaga cada noche a las doce!", found[0].line)
        assertEquals(8.0, found[1].start, 0.0)
        assertFalse(found[1].ahead)
    }
}
