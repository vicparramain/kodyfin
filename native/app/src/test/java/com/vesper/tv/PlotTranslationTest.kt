package com.vesper.tv

import com.vesper.tv.ai.PlotTranslation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gemini's translations of the plots TMDb has in no Spanish (ai/PlotTranslation.kt): what goes out, what may show. Invented plots. */
class PlotTranslationTest {
    private val plot = "When a retired lighthouse keeper finds a stranded whale calf on the shore of his remote island, he must " +
        "convince the suspicious villagers to help him return it to the sea before the winter storm of 1987 arrives."
    private val spanish = "Cuando un farero jubilado encuentra una cría de ballena varada en la orilla de su remota isla, debe " +
        "convencer a los recelosos vecinos para que le ayuden a devolverla al mar antes de que llegue la tormenta invernal de 1987."
    private val bakery = "Two friends open a small bakery in Lisbon in the 1950s and fight to keep it alive."

    @Test
    fun theRequestSendsThePlotsAloneByTheirKeys() {
        val (system, text, schema) = PlotTranslation.prompt(listOf(plot, "  $bakery  "))
        assertTrue(system, system.startsWith("Traduces al español de España"))
        assertEquals("Traduce estas sinopsis:\n\np1: $plot\n\np2: $bakery", text)
        val required = schema.getJSONArray("required")
        assertEquals(listOf("p1", "p2"), (0 until required.length()).map { required.getString(it) })
        assertEquals(setOf("p1", "p2"), schema.getJSONObject("properties").keys().asSequence().toSet())
    }

    @Test
    fun aTranslationShowsOnlyWhenItIsSpanishWholeAndSaysNothingNew() {
        assertEquals(spanish, PlotTranslation.check(plot, spanish))
        // Quotes round it and broken lines go
        assertEquals(spanish, PlotTranslation.check(plot, "\"$spanish\""))
        assertEquals(spanish, PlotTranslation.check(plot, spanish.replace(" ", "\n ")))
        // The decades: «los años 50» for the 1950s
        val panaderia = "Dos amigas abren una pequeña panadería en la Lisboa de los años 50 y luchan por mantenerla a flote."
        assertEquals(panaderia, PlotTranslation.check(bakery, panaderia))
        assertNull(PlotTranslation.check(plot, plot)) // still English
        assertNull(PlotTranslation.check(plot, ""))
        assertNull(PlotTranslation.check(plot, null))
        assertNull(PlotTranslation.check(plot, "Un farero salva a una ballena varada.")) // a summary, not a translation
        assertNull(PlotTranslation.check(plot, spanish.replace("1987", "1988"))) // a number the plot lacks
        assertNull(PlotTranslation.check(plot, "Traducción: $spanish"))
        assertNull(PlotTranslation.check(plot, "$spanish (Nota: es una cría)"))
        assertNull(PlotTranslation.check(plot, "**$spanish**"))
        assertNull(PlotTranslation.check(plot, "$spanish p2: Dos amigas abren una panadería.")) // another plot's key
    }

    /**
     * Flash's answer to four invented plots (9 December 2026, the rule on numbers as it stands): the years and the
     * decade stay as numbers, «cuatro» and «dos» as words, the century in Roman numerals, and every one shows.
     * Before that rule it wrote «4 ingenieros» and «2 invitados», which the check drops as numbers the plot lacks.
     */
    @Test
    fun flashsAnswerToFourInventedPlotsShowsWhole() {
        val plots = listOf(
            plot,
            "Detective Mara Quill returns to Port Ashby to investigate the disappearance of her estranged brother, only to " +
                "discover that the small fishing town is hiding a secret that dates back to the 1950s.",
            "In the 22nd century, a crew of four engineers aboard the cargo ship Halcyon must repair a failing reactor while a " +
                "mysterious signal pulls them toward an uncharted moon.",
            "Tom and Priya try to plan the perfect anniversary dinner, but a power cut, a lost dog and two unexpected guests " +
                "turn the evening upside down.",
        )
        val answer = JSONObject()
            .put("p1", "Cuando un farero jubilado encuentra una cría de ballena varada en la orilla de su remota isla, debe " +
                "convencer a los desconfiados lugareños para que le ayuden a devolverla al mar antes de que llegue la tormenta " +
                "de invierno de 1987.")
            .put("p2", "La detective Mara Quill regresa a Port Ashby para investigar la desaparición de su hermano, con el que " +
                "no se hablaba, solo para descubrir que este pequeño pueblo pesquero esconde un secreto que se remonta a los " +
                "años 50.")
            .put("p3", "En el siglo XXII, una tripulación de cuatro ingenieros a bordo del carguero Halcyon debe reparar un " +
                "reactor averiado mientras una misteriosa señal los arrastra hacia una luna desconocida.")
            .put("p4", "Tom y Priya intentan planear la cena de aniversario perfecta, pero un corte de luz, un perro perdido y " +
                "dos invitados inesperados pondrán la velada patas arriba.")
        val settled = PlotTranslation.settle(answer, plots)
        assertEquals((1..4).map { answer.getString("p$it") }, settled)
        assertNull(PlotTranslation.check(plots[2], answer.getString("p3").replace("cuatro", "4")))
        assertNull(PlotTranslation.check(plots[3], answer.getString("p4").replace("dos invitados", "2 invitados")))
    }

    @Test
    fun eachPlotTakesItsOwnKeysAnswer() {
        val answer = JSONObject().put("p1", spanish).put("p2", "Still English text that the model did not translate at all.")
        assertEquals(listOf(spanish, null, null), PlotTranslation.settle(answer, listOf(plot, bakery, plot)))
        assertEquals(listOf<String?>(null), PlotTranslation.settle(null, listOf(plot)))
    }
}
