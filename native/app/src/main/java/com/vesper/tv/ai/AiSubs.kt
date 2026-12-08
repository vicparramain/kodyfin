package com.vesper.tv.ai

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/** A run of consecutive cues to ask Gemini for: from [first] (an index into the track's cues), [count] of them. */
data class Run(val first: Int, val count: Int)

/** Why the translation waits or stopped, as the panel's line names it ("Traducción en pausa: …"). */
enum class AiSubsWhy {
    /** Gemini answered 500s after its own tries: asked again after 20 s, 1, 2 and 5 minutes. */
    BUSY,
    NETWORK,
    /** Google asked to wait (a minute's quota). */
    QUOTA,
    /** The day's quota is spent: it looks again in an hour. */
    DAILY,
    /** Google refuses the key: nothing more for this playback. */
    KEY,
    /** Gemini is not offered where the TV is. */
    REGION,
    /** Google refused the request or the model. */
    REFUSED,
    /** The server gave none of the source's text. */
    SOURCE,
    /** Only tracks of the signs on screen: nothing whole to translate. */
    THIN,
}

/**
 * Subtítulos traducidos con IA (Kodyfin's kodyfin.aisubs, approved 30 November 2026): Spanish subtitles
 * translated by Gemini for a film or an episode that has none, from a text track in another language,
 * English first. The cues go in runs of consecutive ones ahead of where playback is ([Translation.run]): a
 * small one first, so the first lines come in seconds, then larger ones, never more than [LEAD] ahead,
 * one request at a time and paced for the free tier ([AiPacer]). Each cue goes with its number and comes
 * back with it; its timing is the original's, exactly, and its line breaks are kept ([fitLines]).
 *
 * What goes to Google: the cues' text and the title's name and year ([titleOf]), nothing else (no id, no
 * server). Pure: the tests run it.
 */
object AiSubs {
    /** What the household reads. */
    const val LANGUAGE = "es"
    /** Cues in a run playback is about to reach: a quick answer (about two minutes of film). */
    const val FIRST = 30
    /** Cues in the others: about 18 minutes of a film, 6,000 tokens out. */
    const val CHUNK = 250
    /** Seconds: a run that starts sooner is a small one. */
    const val URGENT = 90.0
    /** Seconds of film translated ahead of playback at most: what a stop leaves unused. */
    const val LEAD = 30 * 60.0
    /** A cue that began this long before the position is still worth translating. */
    const val BACK = 2.0
    /** Cues before a run go with it, with their translation, to keep the thread. */
    const val CONTEXT = 3
    /** A cue left out of this many answers keeps its original text. */
    const val TRIES = 2
    /** Tokens an answer may take at most (Flash-Lite allows 65,536). */
    const val MAX_OUTPUT = 32768
    /** An answer's room per cue (a cue's JSON is about 25). */
    const val TOKENS_PER_CUE = 64
    /** Between two requests: twelve a minute at most, and one at a time. */
    const val GAP_MS = 5_000L
    /** After Gemini failed even after its own tries. */
    val BUSY_WAITS_MS = listOf(20_000L, 60_000L, 120_000L, 300_000L)
    /** A per-minute 429 without Google's wait. */
    const val QUOTA_WAIT_MS = 60_000L
    /** The day's quota: look again in an hour (it resets at midnight Pacific). */
    const val DAY_WAIT_MS = 3_600_000L
    /** A request's own timeout, and the budget of a request and its tries again. */
    const val TIMEOUT_MS = 45_000L
    const val BUDGET_MS = 90_000L
    /** Text the household reads: at Gemini 3's default 1.0, Flash-Lite misspelt Spanish now and then. */
    const val TEMPERATURE = 0.4
    /** Translations kept, the newest. */
    const val KEEP = 40
    /** Seconds a file's length may differ from the one a translation was made for. */
    const val LENGTH_SLACK = 3.0
    const val VERSION = 1

    // ----- whether to offer it -----------------------------------------------------------------------

    /** A track's title that says it is the full one ("Castellano Completos", "Full"). */
    private val FULL_TITLE = Regex("""\bcomplet|\bfull\b""", RegexOption.IGNORE_CASE)

    /**
     * Whether full subtitles in Spanish are there already: true, false, or null while it rests on a track not
     * read yet. An image track counts (it cannot be read), so does one read full ([fullness]: the server's
     * index to whether its cues were full), one whose title says it is full, and any when there are two or
     * more (a file with two holds its full one); a lone one not read yet leaves the answer open, and one read
     * as only the signs on screen, not flagged forced, does not count. [imageLanguages]: the languages of the
     * server's image subtitle tracks that are not forced.
     */
    fun hasSpanish(texts: List<TextTrack>, imageLanguages: List<String?>, fullness: Map<Int, Boolean>): Boolean? {
        if (LANGUAGE in imageLanguages) return true
        val mine = texts.filter { it.language == LANGUAGE && !it.forced }
        if (mine.isEmpty()) return false
        if (mine.size >= 2 || mine.any { fullness[it.index] == true || FULL_TITLE.containsMatchIn(it.title) }) return true
        return if (mine.all { it.index in fullness }) false else null
    }

    /** The Spanish text tracks [hasSpanish] waits for: read them to know. */
    fun toCheck(texts: List<TextTrack>, fullness: Map<Int, Boolean>): List<TextTrack> =
        texts.filter { it.language == LANGUAGE && !it.forced && it.index !in fullness }

    /**
     * The languages to translate from, best first: English (Gemini translates it best, and most files here
     * have it), then the audio's, then the others in the server's order, then a track whose language is
     * unknown (null: its text tells, [SubtitleText.detectLanguage]).
     */
    fun sourceOrder(texts: List<TextTrack>, audioLanguage: String?): List<String?> {
        val order = mutableListOf<String?>("en")
        if (audioLanguage != null && audioLanguage != LANGUAGE && audioLanguage !in order) order += audioLanguage
        for (track in texts) {
            val language = track.language ?: continue
            if (!track.forced && language != LANGUAGE && language !in order) order += language
        }
        return order + listOf(null)
    }

    /**
     * The text tracks to translate from, in [sourceOrder], never a forced one; within a language the plain
     * one before one for the deaf, the file's default first among equals. The first full one is the source.
     */
    fun sources(texts: List<TextTrack>, audioLanguage: String?): List<TextTrack> =
        sourceOrder(texts, audioLanguage).flatMap { language ->
            texts.filter { !it.forced && it.language == language }.sortedWith(compareBy({ it.impaired }, { !it.default }))
        }

    /**
     * With the subtitles that set themselves, the translation starts as the file does when the audio is known
     * to be in another language (an unknown one is left to the panel, as the rule leaves it).
     */
    fun startsByItself(audioLanguage: String?): Boolean = audioLanguage != null && audioLanguage != LANGUAGE

    /**
     * How the title is named to Gemini, so names, the setting and who speaks come out right (Spanish needs a
     * speaker's gender): "«Agnes», película de 1994" or "«Orilla Norte», serie: episodio 2x6, «La niebla»".
     * Nothing else of the item goes. [name]: the film's or the series' name.
     */
    fun titleOf(name: String, year: Int?, episode: Boolean, season: Int?, number: Int?, episodeName: String?): String {
        if (name.isBlank()) return ""
        if (!episode) return "«${name.trim()}», película" + (year?.let { " de $it" } ?: "")
        var text = "«${name.trim()}», serie"
        if (season != null && number != null) text += ": episodio ${season}x$number"
        if (!episodeName.isNullOrBlank()) text += ", «${episodeName.trim()}»"
        return text
    }

    // ----- the translation ---------------------------------------------------------------------------

    val SYSTEM = """Traduces subtítulos al español de España para una pareja que ve películas y series en casa.
Reglas:
1. Traduce cada subtítulo que te damos con su mismo número «i». Devuelve todos y solo esos números, uno por subtítulo: no juntes, partas, añadas ni quites ninguno, aunque sea muy corto, se repita o no se entienda solo.
2. Español de España, natural y hablado, como el buen doblaje y los subtítulos de aquí: «vosotros» para el plural (nunca «ustedes» en su lugar), «tú» o «usted» según el trato de los personajes, y palabras de España (coche, ordenador, móvil, vale, tío).
3. Mantén el tono y el registro de cada frase. Las palabrotas, los insultos y los tacos se traducen por los de aquí con la misma fuerza: no suavices ni censures nada.
4. Los nombres de personas, lugares, marcas y apodos se quedan como están. En el anime, conserva los honoríficos japoneses (-san, -kun, -chan, -sama, senpai, sensei).
5. Respeta los saltos de línea («\n»): si un subtítulo tiene dos líneas, su traducción también, repartida igual. Si cada línea empieza con un guion porque hablan dos personas, mantén el guion de cada una.
6. Los sonidos entre corchetes o paréntesis se traducen igual, entre corchetes o paréntesis. Las canciones se traducen. Los números y las horas se quedan igual.
7. Sé breve, como un subtítulo: sin explicaciones, notas ni comillas que no estén en el original.
8. Si un subtítulo ya está en español, déjalo como está."""

    const val TITLE_LINE = "Es de: %s"
    const val CONTEXT_HEADING = "Lo anterior, ya traducido, solo para que sigas el hilo (no lo devuelvas):"
    const val TASK_HEADING = "Traduce estos %d subtítulos, del %d al %d:"

    /**
     * {"subtitulos": [{"i": first..last, "t": text}]}: the cues' numbers as sent (from 1), each with its text.
     * No minItems or maxItems: Google compiles them into the answer's grammar, and large ones are refused;
     * what is missing is asked again.
     */
    fun schema(first: Int, last: Int): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("subtitulos", JSONObject()
            .put("type", "array")
            .put("items", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("i", JSONObject().put("type", "integer").put("minimum", first).put("maximum", last))
                    .put("t", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("i").put("t")))))
        .put("required", JSONArray().put("subtitulos"))

    /** A cue as a line of the prompt: {"i":12,"t":"…"} and, before a run, its translation ("es"). */
    internal fun line(number: Int, text: String, translated: String? = null): String =
        "{\"i\":$number,\"t\":${JSONObject.quote(text)}" + (translated?.let { ",\"es\":${JSONObject.quote(it)}" } ?: "") + "}"

    private val DASHES = listOf("-", "–", "—")
    private val QUOTES = listOf("\"", "«", "“", "'")
    private const val CLOSING = "\"»”'"
    private val SPEAKER = Regex("""\s+(?=[-–—]\s?\S)""")
    private val BLANKS = Regex("""\s+""")

    /** [text] in [widths].size lines at spaces, each about as long, in share, as the original's. */
    private fun splitEven(text: String, widths: List<Int>): List<String> {
        val words = text.split(" ")
        if (widths.size <= 1 || words.size < widths.size) return listOf(text)
        val total = widths.sum().toDouble().takeIf { it > 0 } ?: 1.0
        val lines = mutableListOf<String>()
        var start = 0
        for (place in 0 until widths.size - 1) {
            val target = text.length * widths.take(place + 1).sum() / total
            var best = start
            var bestDistance = Double.MAX_VALUE
            for (index in start until words.size - (widths.size - 1 - place)) {
                val distance = abs(words.subList(0, index + 1).joinToString(" ").length - target)
                if (distance < bestDistance) {
                    best = index
                    bestDistance = distance
                }
            }
            lines += words.subList(start, best + 1).joinToString(" ")
            start = best + 1
        }
        lines += words.subList(start, words.size).joinToString(" ")
        return lines.filter { it.isNotEmpty() }
    }

    /**
     * A translation's lines as many as the original's (its line breaks are for reading): the model's own
     * when they match; else, for a dialogue (each original line after a dash), one speaker a line; else the
     * text cut at the spaces nearest the original's proportions.
     */
    fun fitLines(lines: List<String>, original: List<String>): List<String> {
        val wanted = original.filter { it.isNotBlank() }
        if (lines.size == wanted.size || wanted.isEmpty()) return lines
        val joined = lines.joinToString(" ")
        if (wanted.size == 1) return listOf(joined)
        if (wanted.all { line -> DASHES.any { line.trimStart().startsWith(it) } }) {
            val parts = SPEAKER.split(joined).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size == wanted.size) return parts
        }
        return splitEven(joined, wanted.map { it.length })
    }

    /**
     * A cue's translation as it goes on screen: spaces evened, quotes the model put around a line that had
     * none dropped, as many lines as the original.
     */
    fun tidy(text: String, original: String): String {
        var found = text.replace("\r", "").replace("\\n", "\n").trim()
        if (found.length >= 2 && QUOTES.any { found.startsWith(it) } && found.last() in CLOSING &&
            QUOTES.none { original.trim().startsWith(it) }) {
            found = found.substring(1, found.length - 1).trim()
        }
        val lines = found.split("\n").filter { it.isNotBlank() }.map { it.trim().split(BLANKS).joinToString(" ") }
        if (lines.isEmpty()) return ""
        return fitLines(lines, original.split("\n")).joinToString("\n")
    }

    /** What a translation was made from: the cues' count and timing (a track changed on the server starts over). */
    fun fingerprint(cues: List<Cue>): String {
        val digest = MessageDigest.getInstance("SHA-1")
        for (cue in cues) digest.update(String.format(Locale.ROOT, "%.3f-%.3f;", cue.start, cue.end).toByteArray(Charsets.US_ASCII))
        return "${cues.size}:" + digest.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    /** What shows at [position] (seconds) of what is translated ([done]): the cues on screen then, one under another. */
    fun textAt(cues: List<Cue>, done: Map<Int, String>, position: Double): String? {
        var index = SubtitleText.indexAt(cues, position)
        val lines = mutableListOf<String>()
        while (index < cues.size && cues[index].start <= position) {
            if (cues[index].end > position) done[index]?.let { lines += it }
            index++
        }
        return lines.joinToString("\n").ifEmpty { null }
    }

    /** Seconds from [position] to the next time the text on screen may change (a cue starting or ending); null past the last. */
    fun nextChange(cues: List<Cue>, position: Double): Double? {
        var index = SubtitleText.indexAt(cues, position)
        var next: Double? = null
        while (index < cues.size) {
            val cue = cues[index]
            val moment = if (cue.start > position) cue.start else cue.end
            if (next == null || moment < next) next = moment
            if (cue.start > position) break
            index++
        }
        return next?.let { it - position }
    }
}

/**
 * One track's translation: its source cues and what is translated of them ([done]: a cue's index to its
 * text). One worker at a time changes it; the screen reads a copy of [done].
 */
class Translation(
    val cues: List<Cue>,
    val length: Double = 0.0,
    /** The source's language, two letters, when known. */
    val language: String? = null,
    done: Map<Int, String> = emptyMap(),
    tries: Map<Int, Int> = emptyMap(),
) {
    val done = HashMap(done)
    val tries = HashMap(tries)
    /** The longest run the next request may be: halved after a broken answer. */
    var limit = AiSubs.CHUNK
        private set

    fun complete() = done.size >= cues.size

    private fun runFrom(first: Int, size: Int): Run {
        var count = 0
        while (first + count < cues.size && count < size && first + count !in done) count++
        return Run(first, count)
    }

    /**
     * The next cues to ask for, playback at [position] (seconds), or null while what is ahead is done to
     * [lead]: the first untranslated cue from the one on screen on, in a small run when playback is about to
     * reach it; once all to the end is done, what came before the start.
     */
    fun run(position: Double, lead: Double = AiSubs.LEAD): Run? {
        if (complete()) return null
        val start = SubtitleText.indexAt(cues, position - AiSubs.BACK)
        val ahead = (start until cues.size).firstOrNull { it !in done }
        if (ahead != null) {
            val coming = cues[ahead].start - position
            if (coming > lead) return null
            return runFrom(ahead, minOf(if (coming < AiSubs.URGENT) AiSubs.FIRST else AiSubs.CHUNK, limit))
        }
        val behind = (0 until start).firstOrNull { it !in done } ?: return null
        return runFrom(behind, minOf(AiSubs.CHUNK, limit))
    }

    /**
     * One run's request: (system, prompt, schema). The cues go as JSON lines numbered from 1 across the
     * track, after the few before them with their translation; [title] from [AiSubs.titleOf].
     */
    fun prompt(run: Run, title: String): Triple<String, String, JSONObject> {
        val lines = mutableListOf<String>()
        if (title.isNotEmpty()) lines += AiSubs.TITLE_LINE.format(title)
        val before = maxOf(0, run.first - AiSubs.CONTEXT) until run.first
        if (!before.isEmpty()) {
            lines += AiSubs.CONTEXT_HEADING
            for (index in before) lines += AiSubs.line(index + 1, cues[index].text, done[index])
        }
        val first = run.first + 1
        val last = run.first + run.count
        lines += String.format(Locale.ROOT, AiSubs.TASK_HEADING, run.count, first, last)
        for (index in run.first until run.first + run.count) lines += AiSubs.line(index + 1, cues[index].text)
        return Triple(AiSubs.SYSTEM, lines.joinToString("\n"), AiSubs.schema(first, last))
    }

    fun maxOutput(run: Run) = minOf(AiSubs.MAX_OUTPUT, maxOf(1024, run.count * AiSubs.TOKENS_PER_CUE))

    /**
     * What an answer translated of [run] ({"subtitulos": [{"i", "t"}]}); the cues it left out are asked again,
     * and keep their original after [AiSubs.TRIES] answers without them. The indexes left out.
     */
    fun take(data: JSONObject, run: Run): List<Int> {
        val wanted = run.first until run.first + run.count
        val got = LinkedHashMap<Int, String>()
        val list = data.optJSONArray("subtitulos") ?: JSONArray()
        for (k in 0 until list.length()) {
            val entry = list.optJSONObject(k) ?: continue
            val index = when (val number = entry.opt("i")) {
                is Number -> number.toInt()
                is String -> number.trim().toIntOrNull()
                else -> null
            }?.minus(1) ?: continue
            if (index !in wanted || index in got) continue
            val text = entry.opt("t") as? String ?: continue
            AiSubs.tidy(text, cues[index].text).takeIf { it.isNotEmpty() }?.let { got[index] = it }
        }
        done.putAll(got)
        val missing = wanted.filter { it !in got }
        for (index in missing) {
            val tried = (tries[index] ?: 0) + 1
            tries[index] = tried
            if (tried >= AiSubs.TRIES) done[index] = cues[index].text
        }
        if (got.isNotEmpty()) limit = minOf(AiSubs.CHUNK, limit * 2)
        return missing
    }

    /**
     * An answer that was not the JSON asked for (cut short, blocked): the next runs are half as long; a cue
     * alone that breaks [AiSubs.TRIES] times keeps its original.
     */
    fun broke(run: Run) {
        if (run.count <= 1) {
            val tried = (tries[run.first] ?: 0) + 1
            tries[run.first] = tried
            if (tried >= AiSubs.TRIES) done[run.first] = cues[run.first].text
        }
        limit = maxOf(1, run.count / 2)
    }

    /** Seconds of film translated without a gap from [position] on (to the end: the rest's length). */
    fun reach(position: Double): Double {
        var index = SubtitleText.indexAt(cues, position)
        while (index < cues.size && index in done) index++
        if (index >= cues.size) return maxOf(0.0, (if (length > 0) length else cues.lastOrNull()?.end ?: 0.0) - position)
        return maxOf(0.0, cues[index].start - position)
    }

    companion object {
        /** A translation that needs none: the source reads in Spanish already, shown as it is. */
        fun original(cues: List<Cue>, length: Double = 0.0) =
            Translation(cues, length, AiSubs.LANGUAGE, cues.indices.associateWith { cues[it].text })
    }
}

/**
 * When the next request may go, and why it waits: one at a time, [AiSubs.GAP_MS] apart, longer after
 * Gemini failed. [clock] in milliseconds.
 */
class AiPacer(private val clock: () -> Long) {
    private var nextAt = 0L
    private var busy = 0

    /** Why it waits, null while it goes on. */
    var paused: AiSubsWhy? = null
        private set

    /** Why it stopped for this playback: a refused key, another region, a refused request. */
    var stopped: AiSubsWhy? = null
        private set

    /** Milliseconds until the next request may go; null once stopped. */
    fun waitMs(): Long? = if (stopped != null) null else maxOf(0L, nextAt - clock())

    fun went() {
        busy = 0
        paused = null
        nextAt = clock() + AiSubs.GAP_MS
    }

    /** After Gemini gave no answer: wait, or stop. */
    fun failed(error: AiError) {
        val wait = when (error.kind) {
            AiKind.BUSY, AiKind.NETWORK -> {
                paused = if (error.kind == AiKind.BUSY) AiSubsWhy.BUSY else AiSubsWhy.NETWORK
                AiSubs.BUSY_WAITS_MS[minOf(busy++, AiSubs.BUSY_WAITS_MS.lastIndex)]
            }
            AiKind.QUOTA -> if (error.daily) {
                paused = AiSubsWhy.DAILY
                AiSubs.DAY_WAIT_MS
            } else {
                paused = AiSubsWhy.QUOTA
                (error.retryAfter?.let { (it * 1000).toLong() } ?: AiSubs.QUOTA_WAIT_MS) + 1_000L
            }
            // The run is halved (Translation.broke) and asked again
            AiKind.ANSWER, AiKind.BLOCKED -> AiSubs.GAP_MS
            AiKind.KEY -> return stop(AiSubsWhy.KEY)
            AiKind.REGION -> return stop(AiSubsWhy.REGION)
            AiKind.MODEL, AiKind.REQUEST -> return stop(AiSubsWhy.REFUSED)
        }
        nextAt = clock() + wait
    }

    private fun stop(why: AiSubsWhy) {
        stopped = why
        paused = why
    }
}

/**
 * A translation as the device keeps it: one record a track, with the file's length, what it was made from
 * and what is done. A track changed on the server, or a file of another length, starts over.
 */
object AiSubsRecord {
    fun write(translation: Translation, model: String, savedMs: Long): String {
        val done = JSONObject()
        translation.done.toSortedMap().forEach { (index, text) -> done.put(index.toString(), text) }
        return JSONObject()
            .put("version", AiSubs.VERSION)
            .put("saved", savedMs / 1000)
            .put("length", Math.round(translation.length * 1000) / 1000.0)
            .put("language", translation.language ?: JSONObject.NULL)
            .put("model", model)
            .put("source", AiSubs.fingerprint(translation.cues))
            .put("complete", translation.complete())
            .put("done", done)
            .toString()
    }

    /** The kept translation of these [cues] for a file this [length] long; else a new one. */
    fun read(text: String?, cues: List<Cue>, length: Double, language: String?): Translation {
        val fresh = Translation(cues, length, language)
        val record = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return fresh
        if (record.optInt("version") != AiSubs.VERSION || record.optString("source") != AiSubs.fingerprint(cues)) return fresh
        val kept = record.optDouble("length", 0.0)
        if (length > 0 && kept > 0 && abs(kept - length) > AiSubs.LENGTH_SLACK) return fresh
        val list = record.optJSONObject("done") ?: return fresh
        val done = HashMap<Int, String>()
        for (key in list.keys()) {
            val index = key.toIntOrNull() ?: return fresh
            val value = list.opt(key) as? String ?: continue
            if (index in cues.indices) done[index] = value
        }
        val keptLanguage = if (record.isNull("language")) null else record.optString("language").ifEmpty { null }
        return Translation(cues, length, keptLanguage ?: language, done)
    }
}
