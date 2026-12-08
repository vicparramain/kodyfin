package com.vesper.tv.ai

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.floor

/** A moment found: its cue ([index]), where a jump lands ([start], seconds), its line, and whether it comes after the point. */
data class Moment(val index: Int, val start: Double, val line: String, val ahead: Boolean)

/** What goes to Gemini for a scene: the request and the whole dialogue numbered by cue (only [numbers] may come back). */
class Described(val request: String, val text: String, val numbers: List<Int>)

/**
 * Buscar una escena (Kodyfin's kodyfin.scenes): a moment of what plays, found in its subtitles by a quote or a
 * description, said to the TV's recogniser ("cuando dicen «se acerca el invierno»", "la escena del
 * restaurante"). Local first: the quote (between quotes, or after "dice", "dicen"...), else the whole request,
 * is looked for as a phrase in the cues, case, accents and punctuation aside, a cue read with the next (a line
 * split in two); found, nothing is asked. Only a request no cue holds goes to Gemini, with the dialogue
 * numbered by cue and the request, and comes back as numbers alone, kept to those sent. What shows is each
 * moment's time and its own subtitle line, never a word of the model's.
 */
object Scenes {
    /** Moments offered at most... */
    const val SHOWN = 5
    /** ...and those Gemini may give. */
    const val ASKED = 3
    /** Seconds before its line that a jump lands. */
    const val LEAD = 2.0
    /** A moment that starts this far past the point is ahead of it. */
    const val AHEAD = 5.0
    private const val MAX_REQUEST = 200
    /** Words after "dice" that read as a quote ("cuando dice que se va" is a scene). */
    private const val SAID_WORDS = 3
    const val OUTPUT = 256
    const val BUDGET_MS = 20_000L

    private val QUOTED = Regex("""[«"“”„]([^«»"“”„]{2,})[»"“”]|(?:^|\s)['‘]([^'‘’]{2,})['’](?=\s|$|[.,;:!?])""")
    /** A quote said: what follows "dice", "dicen que"... (the rest of the request). */
    private val SAID = Regex("""(?<![\p{L}\p{N}])(?:dice|dicen|dicho|digo|dijo|dijeron|decía|decia|decian|decían|grita|gritan|gritó|""" +
        """pregunta|preguntan|preguntó|responde|contesta|says|say|said)(?![\p{L}\p{N}])[\s:,]*(?:que\s+)?(.+)$""",
        RegexOption.IGNORE_CASE)
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val MARKS = Regex("""\p{Mn}+""")
    private val SPACES = Regex("""\s+""")

    /** Text as compared: no case, accents or punctuation, one space between words. */
    fun normal(text: String): String =
        NOT_WORD.replace(MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT), " ")
            .split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    private fun oneLine(text: String?) = text.orEmpty().split(SPACES).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * The words looked for in the cues, and whether the request quotes them (between quotes, or after
     * "dice"...); otherwise the whole request, tried as a phrase all the same.
     */
    fun wanted(request: String?): Pair<String, Boolean> {
        val text = oneLine(request).take(MAX_REQUEST)
        QUOTED.find(text)?.let { match ->
            val quote = match.groups[1]?.value ?: match.groups[2]?.value.orEmpty()
            return quote.trim(' ', '.', ',', ';', ':') to true
        }
        SAID.find(text)?.let { match ->
            val said = match.groupValues[1]
            if (normal(said).split(' ').count { it.isNotEmpty() } >= SAID_WORDS) {
                return said.trim(' ', '.', ',', ';', ':', '"', '\'', '«', '»') to true
            }
        }
        return text.trim(' ', '.', ',', ';', ':') to false
    }

    /** A cue as one line of dialogue: its lines joined, sounds and songs out. */
    fun lineOf(cue: Cue): String = Recap.dialogue(listOf(cue), 0.0, null, marks = 1_000_000_000).split("\n").last()

    /**
     * The indexes of the cues where the request's phrase is said (a cue, or a cue and the next together), in
     * their order, at most [limit]; none when no cue holds it.
     */
    fun local(cues: List<Cue>, request: String?, limit: Int = SHOWN): List<Int> {
        val phrase = normal(wanted(request).first)
        if (phrase.replace(" ", "").length < 3) return emptyList()
        val texts = cues.map { normal(it.text) }
        val needle = " $phrase "
        val hits = mutableListOf<Int>()
        for ((index, text) in texts.withIndex()) {
            if (needle in " $text ") hits += index
            else if (index + 1 < texts.size && needle in " $text ${texts[index + 1]} " && needle !in " ${texts[index + 1]} ") hits += index
            if (hits.size >= limit) break
        }
        return hits
    }

    // ----- Gemini, for what no cue holds --------------------------------------------------------------

    private val SYSTEM = """Eres «Buscar una escena», de Vesper, la app con la que se ven series y películas en una casa de España. Te damos los subtítulos de un vídeo, uno por línea con su número delante (y entre corchetes el minuto, cada cinco minutos), y lo que busca alguien: una frase, quizá con otras palabras o en otro idioma, o una escena contada con sus palabras.
Reglas:
1. Devuelve los números de las líneas donde empieza lo que busca, la que mejor encaje primero: como mucho tres, y solo las que de verdad encajen. Si no está, ninguna.
2. Solo números de las líneas que te damos.
3. Busca por lo que se dice y por lo que pasa según los subtítulos; no uses lo que sepas del vídeo por otras fuentes."""

    fun schema(): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("lineas", JSONObject().put("type", "array").put("maxItems", ASKED)
            .put("items", JSONObject().put("type", "integer"))))
        .put("required", JSONArray().put("lineas"))

    /**
     * What is sent: the request, and every cue said as "number: line" (its index + 1), a minute mark every
     * five minutes. The whole track: what is looked for may come later.
     */
    fun described(cues: List<Cue>, request: String?): Described {
        val lines = mutableListOf<String>()
        val numbers = mutableListOf<Int>()
        var mark: Int? = null
        for ((index, cue) in cues.withIndex()) {
            val text = lineOf(cue)
            if (text.isEmpty() || (text.startsWith("[") && text.endsWith("]"))) continue
            val step = (floor(cue.start / Recap.MARK_EVERY) * Recap.MARK_EVERY).toInt()
            if (step != mark) {
                lines += "[${step / 60}:00]"
                mark = step
            }
            lines += "${index + 1}: $text"
            numbers += index + 1
        }
        return Described(oneLine(request).take(MAX_REQUEST), lines.joinToString("\n"), numbers)
    }

    /** (system, prompt) of a request. */
    fun prompt(data: Described): Pair<String, String> =
        SYSTEM to "Los subtítulos:\n${data.text}\n\nLo que busca: ${data.request}\n\nTarea: di en qué líneas está."

    /**
     * The cue indexes of Gemini's answer ({"lineas": [numbers]}): only numbers sent, each once, at most
     * [ASKED], in the answer's order. [AiError] when the answer holds no list.
     */
    fun answered(data: JSONObject, sent: Described): List<Int> {
        val found = data.optJSONArray("lineas") ?: throw AiError(AiKind.ANSWER, "no lines")
        val numbers = sent.numbers.toSet()
        val indexes = mutableListOf<Int>()
        for (i in 0 until found.length()) {
            val value = found.opt(i)
            val number = when (value) {
                is Int -> value
                is Long -> value.toInt()
                is Double -> value.toInt().takeIf { it.toDouble() == value }
                else -> null
            } ?: continue
            if (number in numbers && number - 1 !in indexes) indexes += number - 1
        }
        return indexes.take(ASKED)
    }

    /** Where Gemini says the request is: cue indexes. */
    suspend fun ask(client: Gemini, data: Described, budgetMs: Long = BUDGET_MS): Pair<List<Int>, Answer> {
        val (system, prompt) = prompt(data)
        val answer = client.generate(system, prompt, schema(), OUTPUT, budgetMs, Recap.TEMPERATURE)
        return answered(answer.data, data) to answer
    }

    // ----- what is offered ----------------------------------------------------------------------------

    /** The moments of the cues found, in the order given: a jump lands [LEAD] seconds before the line. */
    fun moments(cues: List<Cue>, indexes: List<Int>, position: Double): List<Moment> = indexes.mapNotNull { index ->
        cues.getOrNull(index)?.let { cue -> Moment(index, maxOf(0.0, cue.start - LEAD), lineOf(cue), cue.start > position + AHEAD) }
    }
}
