package com.vesper.tv

import com.vesper.tv.ai.Cue
import com.vesper.tv.ai.Xray
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Roles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** ¿Quién es este? on the computer: every name, role and line made up. */
class XrayTest {

    private fun person(n: Long, name: String, role: String?) = Person(UUID(0x58, n), name, role, photo = null)

    private val cast = listOf(
        person(1, "Ana Prado", "Marta Sol"),
        person(2, "Bruno Calvo", "Pablo Sol"),
        person(3, "Clara Vidal", "Iker Arana"),
        person(4, "Dario Lago", "Rosa"),
        person(5, "Elsa Mora", "Waiter"),
        person(6, "Fermin Roca", "Himself"),
    )

    @Test
    fun rolesNameTheirCharacters() {
        assertEquals("Woody", Roles.characterName("Woody (voice)"))
        assertEquals("Dr. Elena Ruiz", Roles.characterName("Dr. Elena Ruiz (uncredited)"))
        assertEquals("", Roles.characterName("Self - Host"))
        assertEquals("", Roles.characterName("Himself"))
        assertEquals("", Roles.characterName("Narrator (voice)"))
        assertEquals("", Roles.characterName("Guest Star"))
        assertEquals("", Roles.characterName("Ella misma"))
        assertEquals("", Roles.characterName(null))
    }

    @Test
    fun aNameIsItsOwnWords() {
        assertEquals(listOf("elena", "ruiz"), Xray.nameWords("Dr. Elena Ruiz"))
        assertEquals(listOf("arya"), Xray.nameWords("Young Arya"))
        assertEquals(emptyList<String>(), Xray.nameWords("Guard 2"))
        assertEquals(emptyList<String>(), Xray.nameWords("Woman in Bar"))
        assertEquals(listOf("ines"), Xray.nameWords("Inés"))
    }

    @Test
    fun aFamilyNameTwoShareIsNeithers() {
        val found = Xray.cast(cast).associate { it.character to it.words }
        assertEquals(listOf("marta"), found["Marta Sol"])
        assertEquals(listOf("pablo"), found["Pablo Sol"])
        assertEquals(listOf("iker", "arana"), found["Iker Arana"])
        // A trade and someone on their own show name no one
        assertTrue("Waiter" !in found && "Himself" !in found)
    }

    @Test
    fun onlyWhatWasSaidBeforeCounts() {
        val cues = listOf(
            Cue(100.0, 103.0, "Marta, ven aquí."),
            Cue(250.0, 252.0, "¿Dónde está Pablo?"),
            Cue(280.0, 283.0, "Pablo no contesta."),
            Cue(400.0, 402.0, "Iker llega mañana."),
        )
        val found = Xray.around(cues, 300.0, cast)
        assertEquals(listOf("Pablo Sol", "Marta Sol"), found.named.map { it.character })
        assertEquals(280.0, found.named[0].last, 0.0)
        assertEquals(listOf("Pablo"), found.named[0].said)
        assertEquals(Xray.WINDOW, found.window, 0.0)
    }

    @Test
    fun fewNamesLookFurtherBack() {
        val cues = listOf(
            Cue(400.0, 403.0, "Iker, espera."),
            Cue(700.0, 702.0, "Ya voy, Marta."),
        )
        // Five minutes back from 900 s hold one name: ten minutes hold both
        val found = Xray.around(cues, 900.0, cast)
        assertEquals(Xray.WIDER, found.window, 0.0)
        assertEquals(setOf("Iker Arana", "Marta Sol"), found.named.map { it.character }.toSet())
    }

    @Test
    fun aNameThatIsAlsoAWordCountsWhereItCanOnlyBeAName() {
        val cues = listOf(
            Cue(10.0, 12.0, "Le trajo una rosa roja."),
            Cue(20.0, 22.0, "Rosa es el color."),
            Cue(30.0, 32.0, "Marta, mira."),
        )
        // "Rosa" opens a sentence and the text writes it small elsewhere: a word, not her
        assertEquals(listOf("Marta Sol"), Xray.around(cues, 60.0, cast).named.map { it.character })
        val named = Xray.around(cues + Cue(40.0, 42.0, "Ven, Rosa."), 60.0, cast).named.map { it.character }
        assertTrue("Rosa" in named)
    }

    @Test
    fun noCastOrNoLinesNameNoOne() {
        assertTrue(Xray.around(emptyList(), 60.0, cast).named.isEmpty())
        assertTrue(Xray.around(listOf(Cue(1.0, 2.0, "Marta.")), 60.0, emptyList()).named.isEmpty())
    }
}
