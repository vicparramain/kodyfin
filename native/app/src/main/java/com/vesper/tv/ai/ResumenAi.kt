package com.vesper.tv.ai

import com.vesper.tv.resumen.Resumen
import com.vesper.tv.resumen.Resumen.PeriodKind
import com.vesper.tv.resumen.Resumen.Summary
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tu resumen's lines (Kodyfin's kodyfin.wrapped): one short line from Gemini for six of its cards, asked once per
 * summary in the daily pass. Only titles, years, genres, types (film or series) and the summary's numbers go to
 * Google (the user's choice, 2 December 2026), at [TEMPERATURE]. Each line is checked against those data before it
 * shows ([check]): the numbers, «titles», weekdays, months and genres it names must be the summary's, it speaks in
 * the singular, it fits its card and it says things plainly (Flash-Lite wrote «El peso gordo ha sido para Ciencia
 * ficción con el 25 %»: [IDIOMS]); one that fails is left out, and the card keeps its own words. A genre named in mid
 * sentence goes in lower case, as Spanish writes it ([lowerGenres]), and the data name them so.
 */
object ResumenAi {
    /** At Gemini 3's default 1.0, Flash-Lite misspelt Spanish now and then (Kodyfin's recaps). */
    const val TEMPERATURE = .4
    /** Tokens the answer may take: six short lines. */
    const val OUTPUT = 1024
    const val BUDGET_MS = 60_000L
    const val TIMEOUT_MS = 45_000L
    /** Characters of a card's line: two lines of the card. */
    const val TEXT_LIMIT = 90

    private val WEEKDAYS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre",
        "noviembre", "diciembre")

    val SYSTEM = """
        Escribes las frases de «Tu resumen» de Vesper (el del mes, o el del año en diciembre), el resumen de lo que se vio en la tele de una casa de España, al estilo de Spotify Wrapped: cercanas, claras y concretas.
        Reglas:
        1. Escribe en español de España y habla de tú, en singular, a quien ve la tele («has visto», «tu»), nunca en plural («habéis», «vuestro»).
        2. Cada frase es corta, de 40 a 90 caracteres, natural y sin punto final.
        3. Usa solo los datos que te doy. No inventes ni deduzcas nada: ni cifras nuevas, ni cuentas, ni equivalencias («casi dos días», «una de cada tres»), ni comparaciones con otros meses, ni gustos, ni nada de lo que pasa en los títulos.
        4. Las cifras van con números y tal como vienen en los datos. Los títulos van entre «» y tal como vienen.
        5. Escribe como le hablarías a un amigo: palabras de todos los días, sin frases hechas, metáforas ni giros rebuscados, sin superlativos vacíos («obra maestra», «increíble») y sin emojis.
        6. Los géneros van en minúscula, como en los datos («el drama», «la ciencia ficción»).
        7. Cada frase habla de lo suyo y no repite lo que dice otra.
        8. Cada tarjeta ya muestra en grande su cifra principal: la frase no la repite sin más, la cuenta desde otro ángulo con otro dato (un título, un género, el día).
        Así suenan, en otro resumen: «Los domingos fueron tu día, con el 40 % de las horas»; «Mucha comedia este mes, sobre todo con «Barrio Alto»».
    """.trimIndent()

    private val TASKS = mapOf(
        Resumen.HOURS to "las horas vistas, con lo que más horas se llevó",
        Resumen.FAVOURITES to "la serie y la película del mes, con sus datos (episodios, horas, veces vista)",
        Resumen.GENRES_CARD to "cómo se reparten los géneros, con un título del primero",
        Resumen.DAYS to "el día de la semana que más ve y su racha",
        Resumen.ANIME to "el anime frente al resto, con un título de anime",
        Resumen.CLOSING to "una despedida cálida que recoja algo de los datos, sin repetir las horas, las películas ni los episodios, y diga hasta {next}",
    )

    private fun line(brief: Resumen.Brief): String {
        val parts = listOfNotNull(brief.year?.toString(), (if (brief.series) "serie" else "película") + if (brief.anime) " de anime" else "",
            brief.genres.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.lowercase() })
        return "«${brief.name}» (${parts.joinToString("; ")})"
    }

    private fun periodName(summary: Summary) =
        if (summary.kind == PeriodKind.YEAR) "${summary.start.year} (de enero a noviembre)" else "${MONTHS[summary.start.monthValue - 1]} de ${summary.start.year}"

    /** What the closing card says goodbye until: the next month, or the next year. */
    fun nextName(summary: Summary) = if (summary.kind == PeriodKind.YEAR) "${summary.start.year + 1}" else MONTHS[summary.start.monthValue % 12]

    /** The cards of a summary that take a line of Gemini's. */
    fun written(summary: Summary): List<String> = Resumen.cards(summary).filter { it in TASKS }

    /** (system, prompt, schema) of the request for a summary's lines: no id, no address, no play's time. */
    fun prompt(summary: Summary): Triple<String, String, JSONObject> {
        val shown = Resumen.cards(summary)
        val lines = mutableListOf("Resumen de ${periodName(summary)}:", "- Horas vistas: ${summary.hours}",
            "- Películas: ${summary.films}; episodios: ${summary.episodes} de ${summary.series} series")
        summary.topSeries?.let { lines += "- La serie del mes: ${line(it.brief)}: ${it.episodes} episodios, ${it.hours} horas" }
        summary.topFilm?.let { top ->
            val note = when (top.why) {
                "again" -> ", vista ${top.plays} veces"
                "loved" -> ", le encanta"
                "liked" -> ", le gusta"
                else -> ""
            }
            lines += "- La película del mes: ${line(top.brief)}$note"
        }
        if (summary.genres.isNotEmpty()) lines += "- Géneros: " + summary.genres.joinToString(", ") { "${it.name.lowercase()} ${it.share} %" }
        lines += "- El día que más ve: ${WEEKDAYS[summary.weekday]} (${summary.weekdayShare} % de las horas); su racha más larga: " +
            "${summary.streak} días seguidos; ${summary.activeDays} días con algo visto"
        if (Resumen.ANIME in shown) lines += "- Anime: ${summary.animeShare} % de las horas; el resto: ${100 - summary.animeShare} %"
        if (summary.others.isNotEmpty()) lines += "- Más títulos que vio: " + summary.others.joinToString("; ") { line(it) }
        val written = written(summary)
        val tasks = written.map { "- $it: " + TASKS.getValue(it).replace("{next}", nextName(summary)) }
        val text = lines.joinToString("\n") + "\n\nEscribe una frase para cada tarjeta, sobre:\n" + tasks.joinToString("\n")
        val properties = JSONObject()
        written.forEach { properties.put(it, JSONObject().put("type", "string")) }
        val schema = JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(written))
        return Triple(SYSTEM, text, schema)
    }

    /** Every number a line may give: the summary's, the years of the titles sent and of the period. */
    fun allowedNumbers(summary: Summary): Set<String> {
        val numbers = mutableSetOf(summary.hours, summary.films, summary.episodes, summary.series, summary.weekdayShare, summary.streak,
            summary.activeDays)
        if (Resumen.ANIME in Resumen.cards(summary)) numbers += listOf(summary.animeShare, 100 - summary.animeShare)
        summary.genres.forEach { numbers += it.share }
        summary.topSeries?.let { numbers += listOfNotNull(it.episodes, it.hours, it.brief.year) }
        summary.topFilm?.let { numbers += listOfNotNull(it.plays, it.brief.year) }
        summary.others.forEach { it.year?.let(numbers::add) }
        numbers += summary.start.year
        if (summary.kind == PeriodKind.YEAR) numbers += summary.start.year + 1
        return numbers.mapTo(HashSet()) { it.toString() }
    }

    private fun sent(summary: Summary): List<Resumen.Brief> = listOfNotNull(summary.topSeries?.brief, summary.topFilm?.brief) + summary.others

    /** A phrase in folded text (no accents, lower case) as a whole word, a plural s allowed when [plural]. */
    private fun word(phrase: String, plural: Boolean = true) =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + (if (plural) "s?" else "") + "(?![\\p{L}\\p{N}])")

    private val NUMBER = Regex("\\d+(?:[.,]\\d+)?")
    private val QUOTED = Regex("«([^»]*)»")
    private val PLURAL = Regex("(?<![\\p{L}\\p{N}])(os|vosotr\\p{L}*|vuestr\\p{L}*|teneis|habeis|visteis|veis|sois|estais)(?![\\p{L}\\p{N}])")
    private val BANNED = Regex("""servidor|catalogo|candidat|\blista\b|\bnumero\b""")
    /**
     * Set phrases a line may not use outside its titles: Flash-Lite's «el peso gordo» for the first genre, and their kin.
     * Words of every day say it better.
     */
    private val IDIOMS = Regex("""\bpeso (gordo|pesado)\b|\bla palma\b|\bindiscutibl|\bla guinda\b|\bcorona\b|\bpodio\b|\bmedalla\b|\b(rey|reina)s? de""")
    /** The genres a line may not claim unless the summary has them; words used for other things too (historia) left out. */
    private val GENRE_WORDS = listOf("accion", "animacion", "aventura", "belica", "ciencia ficcion", "comedia", "documental", "drama",
        "fantasia", "romance", "romantica", "suspense", "thriller", "terror", "western", "misterio", "crimen")

    /** A line of Gemini's as it may show, or "" when it says something the summary does not. */
    fun check(raw: String?, summary: Summary): String {
        var text = raw.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").trim(' ', '"', '\'', '“', '”')
        if (text.endsWith(".") && !text.endsWith("...")) text = text.dropLast(1).trimEnd()
        val folded = Plain.fold(text)
        if (text.isEmpty() || text.length > TEXT_LIMIT || BANNED.containsMatchIn(Plain.of(text)) || PLURAL.containsMatchIn(folded)) return ""
        if (text.count { it == '«' } != text.count { it == '»' }) return ""
        if (IDIOMS.containsMatchIn(Plain.of(QUOTED.replace(text, " ")))) return ""
        val titles = sent(summary).associateBy { Plain.of(it.name) }
        val quoted = QUOTED.findAll(text).map { it.groupValues[1] }.toList()
        if (quoted.any { Plain.of(it) !in titles }) return ""
        // Numbers outside the titles' names: a title may hold one of its own
        val allowed = allowedNumbers(summary)
        if (NUMBER.findAll(QUOTED.replace(text, "«»")).any { it.value !in allowed }) return ""
        if (!unitsAgree(Plain.fold(QUOTED.replace(text, "«»")), summary)) return ""
        val weekday = Plain.fold(WEEKDAYS[summary.weekday])
        if (WEEKDAYS.map(Plain::fold).any { it != weekday && word(it).containsMatchIn(folded) }) return ""
        val months = setOf(nextName(summary)) + if (summary.kind == PeriodKind.MONTH) setOf(MONTHS[summary.start.monthValue - 1]) else emptySet()
        if (MONTHS.any { it !in months && word(it, plural = false).containsMatchIn(folded) }) return ""
        val genres = (summary.genres.map { it.name } + sent(summary).flatMap { it.genres }).mapTo(HashSet()) { Plain.fold(it) }
        val named = GENRE_WORDS.filter { word(it).containsMatchIn(folded) }
        if (named.any { name -> genres.none { name in it } }) return ""
        val anime = word("anime").containsMatchIn(folded)
        if (anime && Resumen.ANIME !in Resumen.cards(summary)) return ""
        // A genre named beside titles is said of them: each must be of a genre named (Flash-Lite put a science-fiction
        // film under "El drama domina, con títulos como…"), or anime when anime is named
        val said = quoted.mapNotNull { titles[Plain.of(it)] }
        if (named.isNotEmpty() && said.any { title -> named.none { name -> title.genres.any { name in Plain.fold(it) } } }) return ""
        if (anime && named.isEmpty() && said.any { !it.anime }) return ""
        return lowerGenres(text, summary.genres.map { it.name } + sent(summary).flatMap { it.genres }).replaceFirstChar { it.uppercase() }
    }

    /**
     * Whether each number said with its unit is that unit's in the summary: a number may be the summary's and still be
     * another's (Flash-Lite called the 9 days with something watched «una racha de 9 días», 9 December 2026). [folded]:
     * the line without its titles, folded.
     */
    private fun unitsAgree(folded: String, summary: Summary): Boolean {
        val shares = summary.genres.map { it.share }.toMutableSet()
        shares += summary.weekdayShare
        if (Resumen.ANIME in Resumen.cards(summary)) shares += listOf(summary.animeShare, 100 - summary.animeShare)
        val rules = listOf(
            STREAK to setOf(summary.streak),
            DAYS_RUNNING to setOf(summary.streak),
            DAYS to setOf(summary.streak, summary.activeDays),
            HOURS to setOfNotNull(summary.hours, summary.topSeries?.hours),
            EPISODES to setOfNotNull(summary.episodes, summary.topSeries?.episodes),
            FILMS to setOf(summary.films),
            SERIES to setOf(summary.series),
            TIMES to setOfNotNull(summary.topFilm?.plays),
            SHARE to shares,
        )
        return rules.all { (pattern, wanted) -> pattern.findAll(folded).all { it.groupValues[1].toIntOrNull() in wanted } }
    }

    private val STREAK = Regex("""racha\D{0,24}?(\d+)""")
    private val DAYS_RUNNING = Regex("""(\d+) dias (?:seguid|sin parar|de racha)""")
    private val DAYS = Regex("""(\d+) dias\b""")
    private val HOURS = Regex("""(\d+) horas?\b""")
    private val EPISODES = Regex("""(\d+) (?:episodios?|capitulos?)\b""")
    private val FILMS = Regex("""(\d+) (?:peliculas?|pelis?)\b""")
    private val SERIES = Regex("""(\d+) series\b""")
    private val TIMES = Regex("""(\d+) veces\b""")
    private val SHARE = Regex("""(\d+) ?(?:%|por ciento)""")

    /**
     * [text] with each of [genres] named in mid sentence in lower case («para Ciencia ficción»: «para ciencia ficción»),
     * as Spanish writes them; at a sentence's start, and inside a «title», as it is.
     */
    internal fun lowerGenres(text: String, genres: Collection<String>): String {
        var out = text
        for (genre in genres.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }) {
            val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(genre) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            val before = out
            out = pattern.replace(before) { match ->
                val head = before.substring(0, match.range.first)
                val inTitle = head.count { it == '«' } > head.count { it == '»' }
                val opening = head.trimEnd().let { it.isEmpty() || it.last() in ".!?¡¿" }
                if (inTitle || opening) match.value else match.value.lowercase()
            }
        }
        return out
    }

    /** {card: line} of the answer's lines that pass [check]. */
    fun settle(answer: JSONObject?, summary: Summary): Map<String, String> =
        written(summary).mapNotNull { card -> check(answer?.optString(card), summary).takeIf { it.isNotEmpty() }?.let { card to it } }.toMap()

    /** Asks Gemini for a summary's lines: (those that passed, the answer). AiError when none came. */
    suspend fun ask(client: Gemini, summary: Summary, budgetMs: Long = BUDGET_MS): Pair<Map<String, String>, Answer> {
        val (system, text, schema) = prompt(summary)
        val answer = client.generate(system, text, schema, OUTPUT, budgetMs, TEMPERATURE)
        return settle(answer.data, summary) to answer
    }
}
