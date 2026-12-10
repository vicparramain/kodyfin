package com.vesper.tv.ai

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/** An episode as the recaps read it: its numbers, name and summary, and how far it was seen (seconds). */
data class RecapEpisode(
    val id: String,
    val season: Int?,
    val number: Int?,
    val name: String = "",
    val overview: String = "",
    val played: Boolean = false,
    val position: Double = 0.0,
    val runtime: Double = 0.0,
    /** When it was last played, ISO as the server writes it, "" never. */
    val lastPlayed: String = "",
)

/**
 * Where a title was left. [title]: the film's or the series' id; [item]: the film, or the episode whose
 * text closes the recap; [position]: seconds into it where it was left (0 when finished: whole);
 * [next]: the episode after a finished one.
 */
data class Point(
    val film: Boolean,
    val title: String,
    val item: String,
    val position: Double,
    val finished: Boolean,
    val season: Int? = null,
    val episode: Int? = null,
    val name: String = "",
    val runtime: Double = 0.0,
    val lastPlayed: String = "",
    val next: String? = null,
)

/** An earlier episode's summary, as Ponme al día sends it. */
data class Older(val ref: String, val name: String, val overview: String)

/** What closes a recap: its episode ("T1 · E2", "" for a film) and the minute it stops at, null when seen whole. */
data class Last(val ref: String, val name: String, val season: Int?, val episode: Int?, val until: Int?)

/** What Ponme al día sends: the older episodes' summaries, the subtitles up to the point, or its summary. */
data class RecapInput(val film: Boolean, val older: List<Older>, val last: Last, val text: String, val summary: String)

/** What ¿Qué me he perdido? sends: the minutes [from]..[to] (seconds) and those before them. */
data class MissedInput(val from: Int, val to: Int, val context: String, val text: String)

class Recapped(val paragraphs: List<String>, val dropped: Int, val answer: Answer)

/**
 * Ponme al día and ¿Qué me he perdido?, written by Gemini (Kodyfin's kodyfin.recap, kept): what the
 * household saw of a title up to where they left it, and the last minutes of what plays.
 *
 * Never anything after the point. The prompt only ever holds text from before it: an overview tells
 * more than the start of what it sums up, so the overview of a film or an episode not finished never
 * goes, and subtitles stop at the point. The model is told to add nothing (no names, facts or what it
 * knows of the title elsewhere, which is why the title's name is not given it) and to end where the
 * text ends; a sentence naming someone the text never names is dropped here (invented, or known from
 * elsewhere), as is one that talks about the subtitles or the server. What is sent: subtitle text, the
 * summaries, the episodes' numbers and names; never the server, the user or an id. Pure: the tests run it.
 */
object Recap {
    // ----- where they left it ---------------------------------------------------------------------------

    /** An episode begun counts once this much of it was seen (seconds); less, and the one before is the point. */
    const val MIN_PART = 120.0
    /** A film counts as in progress from this far in, and not past its end. */
    const val MOVIE_MIN = 120.0

    /** Where a film was left: in progress (begun [MOVIE_MIN] in, not finished), or null. */
    fun moviePoint(id: String, position: Double, runtime: Double, played: Boolean, lastPlayed: String): Point? {
        if (position < MOVIE_MIN || (runtime > 0 && position >= runtime) || played) return null
        return Point(film = true, title = id, item = id, position = position, finished = false, runtime = runtime,
            lastPlayed = lastPlayed)
    }

    /** A series' episodes in its order, the specials (season 0) and the unnumbered left out. */
    fun regular(episodes: List<RecapEpisode>): List<RecapEpisode> =
        episodes.filter { (it.season ?: 0) > 0 && it.number != null }.sortedWith(compareBy({ it.season }, { it.number }))

    /** The latest of the episodes' last plays, "" for none. */
    fun lastPlayed(episodes: List<RecapEpisode>): String = episodes.maxOfOrNull { it.lastPlayed } ?: ""

    /**
     * Where a series was left: the furthest point reached in its order, an episode seen whole or one left
     * part way ([MIN_PART] in at least). Null when nothing was seen.
     */
    fun seriesPoint(episodes: List<RecapEpisode>, seriesId: String): Point? {
        val ordered = regular(episodes)
        var place = -1
        var position = 0.0
        for ((index, episode) in ordered.withIndex()) {
            if (episode.played) {
                place = index
                position = 0.0
            } else if (episode.position >= MIN_PART) {
                place = index
                position = episode.position
            }
        }
        if (place < 0) return null
        val episode = ordered[place]
        val finished = position == 0.0
        val following = if (finished && place + 1 < ordered.size) ordered[place + 1].id else null
        return Point(film = false, title = seriesId, item = episode.id, position = position, finished = finished,
            season = episode.season, episode = episode.number, name = episode.name, runtime = episode.runtime,
            lastPlayed = lastPlayed(episodes), next = following)
    }

    /** What a recap is made for: the item and where in it ("end" when seen whole). A new point makes it again. */
    fun pointKey(point: Point): String = point.item + "@" + if (point.finished) "end" else point.position.toInt().toString()

    /** The point that closes before the point's own episode: the one before it, seen whole for this purpose. */
    fun earlier(point: Point, episodes: List<RecapEpisode>): Point? {
        val ordered = regular(episodes)
        val at = ordered.indexOfFirst { it.id == point.item }
        if (at <= 0) return null
        val before = ordered[at - 1]
        return point.copy(item = before.id, position = 0.0, finished = true, season = before.season, episode = before.number,
            name = before.name, runtime = before.runtime, next = point.item)
    }

    // ----- the text sent --------------------------------------------------------------------------------

    /** A time mark in the dialogue every five minutes. */
    const val MARK_EVERY = 300
    /** Characters of dialogue at most (a film of three hours has about 70,000). */
    const val MAX_DIALOGUE = 100_000
    /** Characters of the older episodes' summaries at most, the most recent kept. */
    const val OVERVIEWS = 12_000

    private val SOUND_PARTS = Regex("""\[[^\]]*]|♪[^♪]*♪?|#[^#]*#""")
    private val SPACE = Regex("\\s+")

    private fun clock(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

    private fun words(text: String) = text.split(SPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * The cues on screen from [start] to [end] (seconds; null: to the last) as plain lines: one a cue,
     * sounds and songs out, a cue said again at once said once, and a time mark ("[35:00]") before the
     * first cue of each [marks] seconds. A cue still on screen at [end] counts (it was read), one starting
     * at [end] does not.
     */
    fun dialogue(cues: List<Cue>, start: Double = 0.0, end: Double? = null, marks: Int = MARK_EVERY): String {
        val lines = mutableListOf<String>()
        var last: String? = null
        var mark: Int? = null
        for (cue in cues) {
            if (cue.end <= start || (end != null && cue.start >= end)) continue
            val text = words(SOUND_PARTS.replace(cue.text.split("\n").joinToString(" "), " ")).trim(' ', '-')
            if (text.isEmpty() || text == last) continue
            val step = floor(maxOf(cue.start, start) / marks).toInt() * marks
            if (step != mark) {
                lines += "[${clock(step)}]"
                mark = step
            }
            lines += text
            last = text
        }
        return lines.joinToString("\n")
    }

    /** Characters of dialogue in [dialogue]'s text, its time marks left out. */
    fun spoken(text: String): Int = text.split("\n").filterNot { it.startsWith("[") && it.endsWith("]") }.sumOf { it.length }

    /** The last [limit] characters of [text] from a line's start, marked as cut. */
    fun cutStart(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val cut = text.takeLast(limit)
        return if ('\n' in cut) "[…]\n" + cut.substring(cut.indexOf('\n') + 1) else cut
    }

    private fun ref(episode: RecapEpisode) = "T${episode.season} · E${episode.number}"

    /**
     * What Ponme al día sends for a point. [cues]: the point's item's, or null without subtitles. An
     * episode left part way without subtitles closes at the end of the one before it ([RecapInput.last]
     * names that one). Null when nothing can be told: a film without subtitles, or nothing seen before.
     */
    fun recapInput(point: Point, episodes: List<RecapEpisode> = emptyList(), cues: List<Cue>? = null): RecapInput? {
        val text = if (!cues.isNullOrEmpty()) dialogue(cues, 0.0, if (point.finished) null else point.position) else ""
        if (point.film) {
            if (text.isEmpty()) return null
            return RecapInput(true, emptyList(), Last("", "", null, null, (point.position / 60).toInt()),
                cutStart(text, MAX_DIALOGUE), "")
        }
        val ordered = regular(episodes)
        val place = ordered.indexOfFirst { it.id == point.item }
        if (place < 0) return null
        val episode = ordered[place]
        var summary = ""
        if (text.isEmpty()) {
            if (!point.finished) { // its overview tells what comes after the point
                val closer = earlier(point, episodes) ?: return null
                return recapInput(closer, episodes, null)
            }
            summary = episode.overview.trim()
        }
        val older = mutableListOf<Older>()
        var used = 0
        for (before in ordered.subList(0, place).asReversed()) {
            val overview = words(before.overview)
            if (overview.isEmpty()) continue
            if (used + overview.length > OVERVIEWS) break
            older += Older(ref(before), before.name, overview)
            used += overview.length
        }
        older.reverse()
        if (text.isEmpty() && summary.isEmpty() && older.isEmpty()) return null
        return RecapInput(false, older, Last(ref(episode), episode.name, episode.season, episode.number,
            if (point.finished) null else (point.position / 60).toInt()), cutStart(text, MAX_DIALOGUE), summary)
    }

    /** ¿Qué me he perdido?: the last ten minutes... */
    const val WINDOW = 600.0
    /** ...and the ten before them, only to know who is who. */
    const val CONTEXT = 600.0
    /** Characters of dialogue below which the minutes are told as quiet, with no request. */
    const val QUIET = 80

    /**
     * What ¿Qué me he perdido? sends: the minutes from [position] - [window] to [position] and those before
     * them; null without cues. Its text is "" when the minutes hold almost no dialogue ([QUIET]).
     */
    fun missedInput(cues: List<Cue>?, position: Double, window: Double = WINDOW, context: Double = CONTEXT): MissedInput? {
        if (cues.isNullOrEmpty()) return null
        val start = maxOf(0.0, position - window)
        var text = dialogue(cues, start, position)
        if (spoken(text) < QUIET) text = ""
        return MissedInput(start.toInt(), position.toInt(), dialogue(cues, maxOf(0.0, start - context), start), text)
    }

    // ----- the prompts ----------------------------------------------------------------------------------

    val RECAP_SYSTEM = """Eres «Ponme al día», de Vesper, la app con la que se ven series y películas en una casa de España. A quien vuelve a una serie o a una película tras días o semanas le recuerdas lo que ya vio, para que la retome sin perderse.
Reglas:
1. Cuenta solo lo que dice el texto que te damos: los resúmenes de los capítulos y los subtítulos de lo que vio. No añadas nada: ni nombres, ni hechos, ni motivos, ni lo que sepas de la serie o la película por otras fuentes, aunque la reconozcas. Si algo no queda claro en el texto, no lo cuentes.
2. No deduzcas: ni causas, ni culpables, ni qué tiene que ver una cosa con otra, ni quién dice algo si el texto no lo deja claro.
3. Nada de lo que viene después: ni lo que pasará, ni pistas, ni suposiciones, ni preguntas sobre lo que vendrá. Termina justo donde termina el texto.
4. Escribe en español de España, en pasado, con frases claras y bien escritas. La última frase dice dónde lo dejó, hablándole de tú, en singular («Lo dejaste cuando…»), y no repite lo ya dicho.
5. Como mucho tres párrafos cortos, de 60 palabras como máximo cada uno: lo de antes, en pocas pinceladas; lo último que vio, con más detalle.
6. Los subtítulos pueden estar en otro idioma, cortados o con errores: cuéntalo en español y con tus palabras, sin citas largas. Ignora las canciones, los carteles y los ruidos.
7. Llama a los personajes como los llama el texto. No hables del título, de los actores, de los subtítulos, de los resúmenes ni de ti."""

    val MISSED_SYSTEM = """Eres «¿Qué me he perdido?», de Vesper, la app con la que se ven series y películas en una casa de España. Alguien se ha perdido los últimos minutos de lo que están viendo (ha ido a la cocina o se ha quedado dormido) y te pide que se los cuentes.
Reglas:
1. Cuenta solo lo que dicen los subtítulos de esos minutos. No añadas nada: ni nombres, ni hechos, ni motivos, ni lo que sepas de la serie o la película por otras fuentes, aunque la reconozcas.
2. No deduzcas lo que los subtítulos no dicen: ni causas, ni qué tiene que ver una cosa con otra, ni quién habla si no está claro (cuenta lo que se dice, sin atribuirlo).
3. El vídeo está parado justo después del último subtítulo: no cuentes ni insinúes nada posterior.
4. Cuéntalo como un narrador, en tercera persona y con tus palabras: quién está, qué dicen y qué hacen. No copies las frases de los subtítulos.
5. Escribe en español de España, en presente, con frases cortas, claras y bien escritas.
6. Dos o tres párrafos cortos, de 40 palabras como máximo cada uno, en orden. El último cuenta lo que está pasando justo ahora.
7. Lo de «Antes» solo sirve para saber quién es quién: no lo cuentes.
8. Los subtítulos pueden estar en otro idioma, cortados o con errores: cuéntalo en español. Ignora las canciones, los carteles y los ruidos.
9. Llama a los personajes como los llaman los subtítulos. No hables de los subtítulos, del título ni de ti."""

    const val RECAP_TASK = "Tarea: ponle al día de lo que vio hasta ese punto."
    const val MISSED_TASK = "Tarea: cuéntale lo que se ha perdido."

    /** The answer's shape: up to three paragraphs. */
    fun paragraphsSchema(): JSONObject = JSONObject().put("type", "object")
        .put("properties", JSONObject().put("parrafos", JSONObject().put("type", "array").put("maxItems", 3)
            .put("items", JSONObject().put("type", "string"))))
        .put("required", JSONArray().put("parrafos"))

    /** (system, prompt) of a Ponme al día request. */
    fun recapPrompt(data: RecapInput): Pair<String, String> {
        val last = data.last
        val parts = mutableListOf<String>()
        if (data.film) {
            parts += "Una película. La dejó en el minuto ${last.until}. Sus subtítulos hasta ahí:\n${data.text}"
        } else {
            parts += if (data.older.isNotEmpty()) "Una serie. Los capítulos de antes, en orden:\n" + data.older.joinToString("\n") {
                if (it.name.isNotEmpty()) "${it.ref} «${it.name}»: ${it.overview}" else "${it.ref}: ${it.overview}"
            } else "Una serie."
            val title = if (last.name.isNotEmpty()) "${last.ref} «${last.name}»" else last.ref
            when {
                data.text.isNotEmpty() && last.until != null ->
                    parts += "El último capítulo que vio: $title. Lo dejó en el minuto ${last.until}. Sus subtítulos hasta ahí:\n${data.text}"
                data.text.isNotEmpty() -> parts += "El último capítulo que vio, entero: $title. Sus subtítulos:\n${data.text}"
                data.summary.isNotEmpty() -> parts += "El último capítulo que vio, entero: $title: ${data.summary}"
            }
        }
        parts += RECAP_TASK
        return RECAP_SYSTEM to parts.joinToString("\n\n")
    }

    /** (system, prompt) of a ¿Qué me he perdido? request. */
    fun missedPrompt(data: MissedInput): Pair<String, String> {
        val parts = mutableListOf<String>()
        if (data.context.isNotEmpty()) parts += "Antes (solo para saber quién es quién):\n" + data.context
        parts += "Lo que se ha perdido, del minuto ${data.from / 60} al ${data.to / 60}, hasta ahora:\n${data.text}"
        parts += MISSED_TASK
        return MISSED_SYSTEM to parts.joinToString("\n\n")
    }

    // ----- the answer -----------------------------------------------------------------------------------

    /** Characters a paragraph keeps at most (60 words are about 380). */
    const val PARAGRAPH_LIMIT = 480
    /** Sentences that talk about how the text was made, never shown: the UI never says "servidor". */
    private val META = Regex("""servidor|subt[ií]tul|transcrip|\bresúmenes\b|\bel texto\b|gemini|\bla ia\b""", RegexOption.IGNORE_CASE)
    private val SENTENCES = Regex("""(?<=[.!?…])\s+(?=[«"¿¡A-ZÁÉÍÓÚÑÜ0-9])""")
    private val WORDS = Regex("""\p{L}+(?:['’]\p{L}+)?""")
    /** Capitalised words a sentence may hold though the text never wrote them so. */
    private val COMMON_NAMES = setOf("dios", "navidad", "nochebuena", "nochevieja", "senor", "senora", "don", "dona", "san",
        "santa", "papa", "mama", "doctor", "doctora", "capitan", "sargento", "agente", "inspector", "inspectora", "detective",
        "profesor", "profesora", "rey", "reina", "principe", "princesa")
    /** Punctuation after which a word starts a sentence of its own (a quote, a question, a clause). */
    private const val OPENERS = "«\"“‘(¿¡:—–-"
    private val MARKS = Regex("\\p{Mn}+")
    private val MARKDOWN = Regex("[*_#`]+")
    private val BULLET = Regex("""^\s*[-•·]\s+""")

    /** No case or accents: "Inés" and "ines" read the same. */
    fun plain(text: String): String = MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT)

    /** The plain words of the text sent, for [unknownNames]. */
    fun sourceWords(vararg texts: String): Set<String> = texts.flatMap { text -> WORDS.findAll(text).map { plain(it.value) } }.toSet()

    /** Levenshtein's distance of [a] and [b], or [limit] + 1 once it is sure to be over. */
    private fun distance(a: String, b: String, limit: Int): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] != b[j - 1]) 1 else 0)
            }
            if (current.min() > limit) return limit + 1
            previous = current
        }
        return previous[b.length]
    }

    /** A known word one letter off (two for longer words): a name the model spelt as Spanish does ("Tokio"). */
    private fun near(word: String, known: Set<String>): Boolean {
        val limit = if (word.length >= 8) 2 else 1
        return known.any { other ->
            kotlin.math.abs(other.length - word.length) <= limit && other.firstOrNull() == word.firstOrNull() &&
                distance(word, other, limit) <= limit
        }
    }

    /**
     * The capitalised words of a sentence that the text sent never holds ([known]: [sourceWords]): names
     * the model invented, or knows from elsewhere. A word that starts the sentence, a quote or a clause is
     * not counted, nor one a letter off a known word.
     */
    fun unknownNames(sentence: String, known: Set<String>): List<String> {
        val unknown = mutableListOf<String>()
        for (match in WORDS.findAll(sentence)) {
            val word = match.value
            val before = sentence.substring(0, match.range.first).trimEnd()
            if (before.isEmpty() || before.last() in OPENERS || !word.first().isUpperCase()) continue
            val key = plain(word)
            if (key.length < 3 || key in known || key in COMMON_NAMES) continue
            if (key.length >= 5 && near(key, known)) continue
            unknown += word
        }
        return unknown
    }

    /**
     * A paragraph as it may show: one line of plain text, no markdown, no quotes around it, and no HTML
     * entities (Flash-Lite wrote "In&eacute;s" for Inés in a JSON answer).
     */
    fun clean(text: String): String {
        var found = MARKDOWN.replace(Entities.unescape(text), "")
        found = BULLET.replace(found, "")
        return words(found).trim(' ', '"', '\'', '“', '”')
    }

    fun sentences(paragraph: String): List<String> = paragraph.split(SENTENCES).filter { it.isNotBlank() }

    /**
     * The model's paragraphs cleaned and in the singular, without the sentences that name what the text
     * never names or talk about how it was made, each cut to [limit] characters at a sentence's end; with
     * how many sentences were left out.
     */
    fun checked(paragraphs: List<String>, known: Set<String>, limit: Int = PARAGRAPH_LIMIT): Pair<List<String>, Int> {
        val kept = mutableListOf<String>()
        var dropped = 0
        for (paragraph in paragraphs) {
            var text = Singular.of(clean(paragraph))
            if (text.isEmpty()) continue
            val good = mutableListOf<String>()
            for (sentence in sentences(text)) {
                if (META.containsMatchIn(sentence) || unknownNames(sentence, known).isNotEmpty()) {
                    dropped++
                    continue
                }
                good += sentence
            }
            text = good.joinToString(" ")
            while (text.length > limit && good.size > 1) {
                good.removeAt(good.lastIndex)
                text = good.joinToString(" ")
            }
            if (text.length > limit) text = text.take(limit).substringBeforeLast(' ').trimEnd(' ', ',', ';', ':') + "…"
            if (text.isNotEmpty()) {
                if (text.last() !in ".!?…»\"") text += "."
                kept += text
            }
        }
        return kept to dropped
    }

    /**
     * The paragraphs cut until [fits] takes them, keeping how they end (where it was left, what happens
     * now): the earlier paragraphs lose their last sentences first, the longest first, then whole; the
     * last one then loses its first sentences. One sentence that still does not fit is left to the view,
     * which ends it with an ellipsis.
     */
    fun fitted(paragraphs: List<String>, fits: (List<String>) -> Boolean): List<String> {
        val found = paragraphs.toMutableList()
        while (found.isNotEmpty() && !fits(found)) {
            if (found.size > 1) {
                val place = (0 until found.size - 1).maxByOrNull { found[it].length } ?: 0
                val parts = sentences(found[place])
                if (parts.size > 1) found[place] = parts.dropLast(1).joinToString(" ") else found.removeAt(place)
                continue
            }
            val parts = sentences(found[0])
            if (parts.size <= 1) break
            found[0] = parts.drop(1).joinToString(" ")
        }
        return found
    }

    /** The paragraphs of a Gemini answer ({"parrafos": [...]}), checked and fitted, and the sentences dropped. */
    fun answered(data: JSONObject, known: Set<String>, fits: (List<String>) -> Boolean): Pair<List<String>, Int> {
        val found = data.optJSONArray("parrafos") ?: throw AiError(AiKind.ANSWER, "no paragraphs")
        val texts = (0 until found.length()).mapNotNull { found.opt(it) as? String }
        val (paragraphs, dropped) = checked(texts, known)
        if (paragraphs.isEmpty()) throw AiError(AiKind.ANSWER, "nothing left of ${found.length()} paragraphs ($dropped sentences dropped)")
        return fitted(paragraphs, fits) to dropped
    }

    /** Seconds Ponme al día may wait for Gemini, retries included (its view shows meanwhile). */
    const val RECAP_BUDGET_MS = 25_000L
    const val MISSED_BUDGET_MS = 12_000L
    const val RECAP_OUTPUT = 1024
    const val MISSED_OUTPUT = 768
    /** Lower than Gemini 3's own 1.0: at 1.0 Flash-Lite misspelt words now and then and guessed links. */
    const val TEMPERATURE = 0.4

    /** The words of what a recap sends, which a sentence's names must come from. */
    fun recapKnown(data: RecapInput): Set<String> =
        sourceWords(data.text, data.summary, data.last.name, *data.older.map { it.name + " " + it.overview }.toTypedArray())

    suspend fun recap(client: Gemini, data: RecapInput, fits: (List<String>) -> Boolean, budgetMs: Long = RECAP_BUDGET_MS): Recapped {
        val (system, prompt) = recapPrompt(data)
        val answer = client.generate(system, prompt, paragraphsSchema(), RECAP_OUTPUT, budgetMs, TEMPERATURE)
        val (paragraphs, dropped) = answered(answer.data, recapKnown(data), fits)
        return Recapped(paragraphs, dropped, answer)
    }

    suspend fun missed(client: Gemini, data: MissedInput, fits: (List<String>) -> Boolean, budgetMs: Long = MISSED_BUDGET_MS): Recapped {
        val (system, prompt) = missedPrompt(data)
        val answer = client.generate(system, prompt, paragraphsSchema(), MISSED_OUTPUT, budgetMs, TEMPERATURE)
        val (paragraphs, dropped) = answered(answer.data, sourceWords(data.text, data.context), fits)
        return Recapped(paragraphs, dropped, answer)
    }

    // ----- how long ago -------------------------------------------------------------------------------

    enum class Ago { TODAY, YESTERDAY, DAYS, WEEKS, MONTHS }

    /** The server's ISO date ("2026-11-15T00:55:12.3456789Z", or the SDK's without the Z) as an instant, UTC. */
    fun instant(iso: String): Instant? = runCatching {
        LocalDateTime.parse(iso.take(19)).toInstant(ZoneOffset.UTC)
    }.getOrNull()

    /** How long ago a title was last played: days under two weeks, then weeks, then months. */
    fun ago(lastPlayed: String, now: Instant): Pair<Ago, Int>? {
        val played = instant(lastPlayed) ?: return null
        val days = maxOf(0L, Duration.between(played, now).toDays()).toInt()
        return when {
            days == 0 -> Ago.TODAY to 0
            days == 1 -> Ago.YESTERDAY to 1
            days < 14 -> Ago.DAYS to days
            days < 60 -> Ago.WEEKS to (days / 7.0).roundToInt()
            else -> Ago.MONTHS to (days / 30.0).roundToInt()
        }
    }

    /** Ponme al día's offer at playback waits this many days since the title's last play (Kodyfin's week). */
    const val OFFER_DAYS = 7L
    /** How near the point a playback starts to go on from it, in seconds (Kodyfin's minute). */
    const val OFFER_NEAR = 60.0

    /**
     * Whether a playback of [playing] from [startS] (seconds) goes on where [point] left the title, last played
     * [OFFER_DAYS] days or more before [now]: the same film or episode resumed within [OFFER_NEAR] of the point, or the
     * episode after one seen whole, from its start (Kodyfin's offer at playback).
     */
    fun offers(point: Point, playing: String, startS: Double, now: Instant): Boolean {
        val played = instant(point.lastPlayed) ?: return false
        if (Duration.between(played, now).toDays() < OFFER_DAYS) return false
        return if (point.finished) point.next == playing && startS < OFFER_NEAR
        else point.item == playing && kotlin.math.abs(startS - point.position) <= OFFER_NEAR
    }
}

/** HTML's entities as a model or a subtitle file may write them: the common named ones and any number. */
object Entities {
    private val ENTITY = Regex("&(#\\d+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "aacute" to "á", "eacute" to "é", "iacute" to "í", "oacute" to "ó", "uacute" to "ú", "ntilde" to "ñ", "uuml" to "ü",
        "Aacute" to "Á", "Eacute" to "É", "Iacute" to "Í", "Oacute" to "Ó", "Uacute" to "Ú", "Ntilde" to "Ñ", "Uuml" to "Ü",
        "agrave" to "à", "egrave" to "è", "ograve" to "ò", "ccedil" to "ç", "Ccedil" to "Ç", "iuml" to "ï",
        "iexcl" to "¡", "iquest" to "¿", "laquo" to "«", "raquo" to "»", "hellip" to "…", "mdash" to "—", "ndash" to "–",
        "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "ordf" to "ª", "ordm" to "º", "middot" to "·",
    )

    fun unescape(text: String): String = ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        if (name.startsWith("#")) {
            val code = if (name.length > 1 && (name[1] == 'x' || name[1] == 'X')) name.substring(2).toIntOrNull(16)
            else name.substring(1).toIntOrNull()
            code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: match.value
        } else NAMED[name] ?: match.value
    }
}
