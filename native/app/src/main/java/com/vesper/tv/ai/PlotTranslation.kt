package com.vesper.tv.ai

import com.vesper.tv.jellyfin.PlotLanguage
import org.json.JSONArray
import org.json.JSONObject

/**
 * The plots TMDb has in no Spanish (jellyfin/SpanishPlots.kt: neither Spain's nor Latin America's), put into Spain's
 * Spanish by Gemini, the household's choice of 9 December 2026: only those English plots go to Google, numbered and
 * nothing else (no title, no id), [BATCH] a request at [TEMPERATURE], of [MODEL]: Flash-Lite dropped a verb where an
 * idiom stood («dos invitados inesperados patas arriba la velada», twice), Flash did not. Each translation is checked before it shows
 * ([check]): Spanish, about as long as the plot, no number the plot lacks and no note of the model's; one that fails
 * leaves the plot in English, asked again a week later.
 */
object PlotTranslation {
    /** Plots a request: one answer of about 4,000 tokens. */
    const val BATCH = 20
    /** At Gemini 3's default 1.0, Flash-Lite misspelt Spanish now and then (Kodyfin's recaps). */
    const val TEMPERATURE = .4
    /**
     * Flash, which thinks a little (Gemini's THINKING: LOW): ten requests a day at most stay well inside its free tier,
     * shared with the household's own use.
     */
    const val MODEL = "gemini-3.8-flash"
    const val OUTPUT = 8192
    const val BUDGET_MS = 90_000L
    const val TIMEOUT_MS = 60_000L
    /** A translation's length over the plot's: Spanish runs a tenth to a third longer; outside these, a summary or an addition. */
    const val SHORTEST = .7
    const val LONGEST = 1.9

    val SYSTEM = """
        Traduces al español de España las sinopsis de películas, series y episodios que se leen en la tele de una casa.
        Reglas:
        1. Traduce el texto entero, frase a frase: sin resumir, sin añadir nada y sin comentarios ni notas.
        2. Escribe un español de España natural y correcto, como el de las sinopsis de las plataformas de streaming: cada frase completa, con su verbo, y bien construida.
        3. Traduce las expresiones hechas por su sentido, con la expresión española que se diría («break the ice»: «romper el hielo»), nunca palabra por palabra.
        4. Deja como están los nombres de personas, lugares, organizaciones y marcas, y los títulos de obras.
        5. Las cifras escritas con números se quedan con números; las escritas con letras, con letras («three sisters»: «tres hermanas»), y los siglos en romanos («19th century»: «siglo XIX»).
        6. Antes de responder, relee cada traducción y corrige lo que falte o suene raro.
        7. Devuelve solo la traducción de cada texto, con su clave.
    """.trimIndent()

    private fun key(index: Int) = "p${index + 1}"

    /** (system, prompt, schema) of the request for [plots]' translations: the plots alone, by their keys. */
    fun prompt(plots: List<String>): Triple<String, String, JSONObject> {
        val keys = plots.indices.map(::key)
        val text = "Traduce estas sinopsis:\n\n" + plots.mapIndexed { index, plot -> "${keys[index]}: ${plot.trim()}" }.joinToString("\n\n")
        val properties = JSONObject()
        keys.forEach { properties.put(it, JSONObject().put("type", "string")) }
        val schema = JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(keys))
        return Triple(SYSTEM, text, schema)
    }

    private val SPACE = Regex("\\s+")
    private val DIGITS = Regex("\\d+")
    /** What a model adds of its own: a label, another plot's key, markdown, a note. */
    private val NOTE = Regex("""(?i)^(traducci[oó]n|sinopsis|texto)\s*:|(?<![\p{L}\p{N}])p\d+\s*:|\*\*|[(\[]\s*nota|(?<![\p{L}])nota\s*:""")

    /** [english]'s translation as it may show, or null when it says something else, or is not Spanish. */
    fun check(english: String, raw: String?): String? {
        var text = raw.orEmpty().split(SPACE).filter { it.isNotEmpty() }.joinToString(" ")
        if (text.length > 1 && text.first() in "\"“" && text.last() in "\"”") text = text.substring(1, text.length - 1).trim()
        if (text.isEmpty() || PlotLanguage.looksEnglish(text) || NOTE.containsMatchIn(text)) return null
        val ratio = text.length.toDouble() / english.trim().length.coerceAtLeast(1)
        if (ratio < SHORTEST || ratio > LONGEST) return null
        // Every number is the plot's, the decades too (the 1950s: los años 50)
        val numbers = DIGITS.findAll(english).map { it.value }.toMutableSet()
        numbers += numbers.filter { it.length == 4 }.map { it.takeLast(2) }
        if (DIGITS.findAll(text).any { it.value !in numbers }) return null
        return text
    }

    /** Each plot's translation that passes [check], by its place in [plots]; null where none did. */
    fun settle(answer: JSONObject?, plots: List<String>): List<String?> =
        plots.mapIndexed { index, plot -> check(plot, answer?.optString(key(index))) }

    /** Asks Gemini for [plots]' translations: (those that passed, by place; the answer). AiError when none came. */
    suspend fun ask(client: Gemini, plots: List<String>, budgetMs: Long = BUDGET_MS): Pair<List<String?>, Answer> {
        val (system, text, schema) = prompt(plots)
        val answer = client.generate(system, text, schema, OUTPUT, budgetMs, TEMPERATURE)
        return settle(answer.data, plots) to answer
    }
}
