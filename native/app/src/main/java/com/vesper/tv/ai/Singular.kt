package com.vesper.tv.ai

/**
 * Vesper speaks to the viewer in the singular, tú, never vosotros (Kodyfin's rule, the user's): a text
 * Gemini wrote in the plural turned to the singular (Kodyfin's kodyfin.reasons.singular, kept).
 * "Lo dejasteis cuando…" -> "Lo dejaste cuando…", "Si os gustó" -> "Si te gustó", "con vosotros" ->
 * "contigo". Whole words, outside «» and quotes; a capitalised word mid-sentence is a name and stays. A
 * text with a verb of the plural not known here stays whole rather than half turned.
 */
object Singular {
    private val WORDS = mapOf(
        "os" to "te", "vosotros" to "tú", "vosotras" to "tú", "vuestro" to "tu", "vuestra" to "tu", "vuestros" to "tus",
        "vuestras" to "tus",
        "habéis" to "has", "hayáis" to "hayas", "sois" to "eres", "seáis" to "seas", "estáis" to "estás", "estéis" to "estés",
        "tenéis" to "tienes", "tengáis" to "tengas", "podéis" to "puedes", "podáis" to "puedas", "queréis" to "quieres",
        "queráis" to "quieras", "sabéis" to "sabes", "vais" to "vas", "vayáis" to "vayas", "veis" to "ves", "veáis" to "veas",
        "hacéis" to "haces", "dais" to "das", "decís" to "dices", "venís" to "vienes", "seguís" to "sigues", "volvéis" to "vuelves",
        "buscáis" to "buscas", "miráis" to "miras", "dejáis" to "dejas", "quedáis" to "quedas", "pasáis" to "pasas",
        "disfrutáis" to "disfrutas", "recordáis" to "recuerdas", "conocéis" to "conoces",
        "veréis" to "verás", "tendréis" to "tendrás", "podréis" to "podrás", "querréis" to "querrás", "sabréis" to "sabrás",
        "habréis" to "habrás", "haréis" to "harás", "diréis" to "dirás", "pasaréis" to "pasarás", "disfrutaréis" to "disfrutarás",
        "reiréis" to "reirás", "recordaréis" to "recordarás",
        "haceros" to "hacerte", "engancharos" to "engancharte", "encantaros" to "encantarte", "gustaros" to "gustarte",
        "sorprenderos" to "sorprenderte", "dejaros" to "dejarte", "atraparos" to "atraparte", "recordaros" to "recordarte",
    )
    /** The preterite, the imperfect and the conditional turn by their ending: visteis, estabais, habíais. */
    private val ENDINGS = listOf("steis" to "ste", "abais" to "abas", "íais" to "ías")
    /** Words that end as a plural verb but are none. */
    private val NOT_VERBS = setOf("samuráis", "bonsáis", "jerséis", "espráis", "país", "parís", "anís")
    private val QUOTED = Regex("«[^«»]*»|\"[^\"]*\"|“[^”]*”")
    private val LETTERS = Regex("\\p{L}+")
    private const val OPENERS = ".!?¿¡…:;—–(\"«“"
    private val WITH_YOU = Regex("\\b([Cc])on vosotr(?:os|as)\\b")
    private val TO_YOU = Regex("\\b(para|a|de|en|sin|por|sobre|hacia|desde|hasta|ante|tras) vosotr(?:os|as)\\b",
        RegexOption.IGNORE_CASE)
    private val THE_YOURS = Regex("\\b(el|la|lo|los|las) vuestr(o|a|os|as)\\b", RegexOption.IGNORE_CASE)
    private val WORD_AFTER = Regex("^\\s+\\p{L}")

    private fun cased(old: String, new: String) = if (old.firstOrNull()?.isUpperCase() == true) new.replaceFirstChar { it.uppercase() } else new

    /** A stretch outside quotes in the singular, or null when it holds a verb of the plural not known here. */
    private fun stretch(text: String, opens: Boolean): String? {
        var found = WITH_YOU.replace(text) { it.groupValues[1] + "ontigo" }
        found = TO_YOU.replace(found) { it.groupValues[1] + " ti" }
        found = THE_YOURS.replace(found) { it.groupValues[1] + " tuy" + it.groupValues[2].lowercase() }
        val stretch = found
        var unknown = false
        val turned = LETTERS.replace(stretch) { match ->
            val word = match.value
            val lower = word.lowercase()
            val before = stretch.substring(0, match.range.first).trimEnd()
            val startsSentence = if (before.isNotEmpty()) before.last() in OPENERS else opens
            when {
                word.length > 1 && word.all { it.isUpperCase() } -> word // an acronym ("OS")
                word.first().isUpperCase() && !startsSentence -> word // a name mid-sentence
                else -> {
                    val new = if (lower in WORDS && lower.startsWith("vuestr") && !WORD_AFTER.containsMatchIn(stretch.substring(match.range.last + 1))) {
                        "tuy" + lower.substring(6) // "es vuestra": "es tuya"
                    } else WORDS[lower] ?: ENDINGS.firstOrNull { (old, _) -> lower.endsWith(old) && lower.length > old.length + 1 }
                        ?.let { (old, ending) -> lower.dropLast(old.length) + ending }
                    if (new == null) {
                        if ((lower.endsWith("áis") || lower.endsWith("éis") || lower.endsWith("ís")) && lower !in NOT_VERBS) unknown = true
                        word
                    } else cased(word, new)
                }
            }
        }
        return if (unknown) null else turned
    }

    fun of(text: String): String {
        val parts = mutableListOf<Pair<String, Boolean>>()
        var last = 0
        for (match in QUOTED.findAll(text)) {
            parts += text.substring(last, match.range.first) to false
            parts += match.value to true
            last = match.range.last + 1
        }
        parts += text.substring(last) to false
        val said = StringBuilder()
        for ((part, quoted) in parts) {
            var shown = part
            if (part.isNotEmpty() && !quoted) {
                val before = said.toString().trimEnd()
                shown = stretch(part, before.isEmpty() || before.last() in OPENERS) ?: return text
            }
            said.append(shown)
        }
        return said.toString()
    }
}
