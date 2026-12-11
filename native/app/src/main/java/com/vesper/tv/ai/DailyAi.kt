package com.vesper.tv.ai

import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.floor
import kotlin.math.min

/**
 * What the daily request knows before it asks (Kodyfin's daily_input): the history sample, Elegidas para
 * ti's [candidates] (numbered 1..N), the themed rows' further ones ([more], the library's and then the
 * household's services'), today's carousel [picks] (numbered after them) and the last days' theme names.
 */
class DailyInput(
    val day: Long,
    val year: Int,
    val history: List<AiEntry>,
    val candidates: List<AiEntry>,
    val more: List<AiEntry>,
    val picks: List<AiEntry>,
    val avoid: List<String>,
) {
    val offered: List<AiEntry> get() = candidates + more
    val themed: Boolean get() = Themes.wanted(offered.size)
}

/**
 * What the daily answer gives Inicio, checked: Elegidas para ti's titles with their reasons, the carousel's reasons, the
 * themed rows, and Para esta noche's title with its reason ([tonight]), which leads the carousel in the evening.
 */
class DailyResult(val chosen: List<Pair<UUID, String>>, val reasons: Map<UUID, String>, val themes: List<Theme>,
                  val tonight: Pair<UUID, String>? = null) {
    val empty: Boolean get() = chosen.isEmpty() && reasons.isEmpty() && themes.isEmpty() && tonight == null
}

/**
 * Elegidas para ti, Para esta noche, the carousel's reasons and the themed rows, in one request to Gemini a
 * day (Kodyfin's daily AI pass, kodyfin.ai): the library's titles never begun that suit the household's
 * taste ([Taste]) go as local numbers with only their name, year, kind, genres and rating, and the
 * household's history with their ratings; Gemini picks by number and writes the reasons and the rows'
 * names, and every one is checked against what was sent before it shows ([Reasons], [Themes]). Text the
 * household reads asks at [TEMPERATURE].
 */
object DailyAi {
    /** Titles of the history sent, the rated ones (up to [HISTORY_RATED]) sure to go. */
    const val HISTORY = 50
    const val HISTORY_RATED = 20
    /** Elegidas para ti chooses among these... */
    const val CANDIDATES = 60
    /** ...about this many, and three more stand in for those begun before Inicio shows them. */
    const val CHOSEN = 15
    const val SPARE = 3
    /** Elegidas para ti shows with this many titles at least. */
    const val SHOWN_FEWEST = 4
    /** Candidates led by one genre, and the share of series when there are. */
    const val PER_GENRE = 8
    const val SERIES_SHARE = .3
    /** The household's services' titles among the themes' candidates (Kodyfin's outside.THEMES). */
    const val THEIRS = 12
    /** Tokens the answer may take: the reasons and the themes' numbers. */
    const val OUTPUT = 4096
    const val BUDGET_MS = 60_000L
    const val TIMEOUT_MS = 45_000L
    /** Text the household reads: at Gemini 3's default 1.0 Flash-Lite misspelt Spanish now and then. */
    const val TEMPERATURE = .4

    /**
     * The day's input: the taste from [history], the candidates from [library] (the library's films and
     * series not watched, which [Taste.scored] sorts; none of [skip], none of today's [picks]), the themes'
     * more and then the services' titles ([outside], [THEIRS] at most, none the history holds or the
     * library's offer), the last days' names ([avoid]).
     */
    fun input(day: Long, year: Int, history: History, library: List<LibraryTitle>, outside: List<OutsideCard>,
              picks: List<AiEntry>, avoid: List<String>, skip: Set<UUID> = emptySet()): DailyInput {
        val profile = Taste.profile(history)
        val scored = Taste.scored(library, profile, history, day, year, skip + picks.mapNotNull { it.id }).map { it.second }
        val first = Taste.varied(scored, CANDIDATES, profile, PER_GENRE, SERIES_SHARE)
        val chosen = first.toHashSet()
        val pool = Taste.varied(scored.filter { it !in chosen }, Themes.POOL, profile, Themes.PER_GENRE, SERIES_SHARE)
        val keys = (first + pool).mapTo(HashSet()) { it.key }
        keys += history.started
        keys += history.finished.keys
        keys += history.said.filterValues { it != Said.SAVED }.keys
        keys += picks.map { it.key }
        val theirs = outside.map { AiEntry.of(it) }.filter { keys.add(it.key) }.take(THEIRS)
        return DailyInput(day, year, Taste.sample(history, HISTORY, HISTORY_RATED), first.map { AiEntry.of(it) },
            pool.map { AiEntry.of(it) } + theirs, picks, avoid)
    }

    // ----- the prompt -----

    val SYSTEM = """Recomiendas películas y series en Vesper, la app con la que se ve la tele en una casa de España. Escribes los motivos como un amigo que sabe mucho de cine y series: concretos, variados y honestos.
Reglas:
1. Elige solo entre los títulos numerados que te damos, por su número. No nombres ningún título que no esté en lo que te damos.
2. Escribe en español de España y habla de tú, en singular, a quien ve la tele («te», «tu»), nunca en plural («os», «vuestro»).
3. Cada motivo es una frase corta y natural, sin punto final, del largo que pide cada tarea.
4. De cada título sabes solo lo que te damos: su título, su año, si es película o serie, sus géneros y su nota de TMDb. Cada motivo da un gancho de esos datos: el mejor, un vínculo con algo que vio y que comparte género con él; si no, su nota de TMDb. Puedes acompañarlo del tono o del género, con tus palabras. Cambia de tipo de gancho de un título a otro.
5. No inventes nada ni digas lo que no está en los datos: ni de qué va, ni quién sale o la dirige, ni de dónde es o dónde pasa, ni cuánto dura o cuántos episodios tiene, ni premios, ni críticas. Nada de «obra maestra», «joya», «imprescindible» ni superlativos.
6. Nunca te limites a nombrar géneros, el tipo o el año («Misterio y ciencia ficción», «Drama de 2021»), ni a prometer sin decir por qué («Te va a encantar», «Perfecta para esta noche»).
7. Varía la forma: ninguna, como «Porque viste …», «Si te gustó …» u «Otra … como …», en más de un tercio de los motivos de una tarea, y ningún título visto en más de dos.
8. Si nombras algo que vio, escríbelo como en lo que ha visto, entre comillas latinas y sin el año («Hielo fino»), nunca el título que recomiendas, y solo si comparten algún género. Nunca nombres lo que valoró con No me gusta. Di «te encantó» solo si lo valoró con Me encanta, «te gustó» con Me gusta, y si no, «viste». No digas cómo lo vivió.
9. La nota, como en los datos, en cifras y con su decimal («un 7,8 en TMDb»); el año, en cifras («de 2019»). No escribas ninguna otra cifra.
10. No uses las palabras «servidor», «catálogo», «candidato», «lista» ni «número».
Motivos del tipo que buscamos (no los copies):
- Si te gustó «Hielo fino», más suspense
- Otra comedia negra, como «Orilla Norte»
- Un 8,1 en TMDb para una noche de misterio
- Ciencia ficción de 2019 con un 7,6 en TMDb"""

    private const val HISTORY_HEADING = "Lo que ha visto o valorado hace poco, lo más reciente primero:"
    private const val NO_HISTORY = "Aún no ha visto ni valorado nada."
    private const val CANDIDATES_HEADING = "Disponibles y sin ver (su título, año, tipo, géneros y nota de TMDb):"
    private const val CANDIDATES_WITH_PREMISES = "Disponibles y sin ver (su título, año, tipo, géneros y nota de TMDb; de algunos, también de qué va):"
    private const val PICKS_HEADING = "Hoy, en el carrusel de Inicio:"
    private const val CHOSEN_TASK = "«Elegidas para ti»: elige unos %d títulos del 1 al %d que le vayan a encantar, el mejor primero, variados en géneros y con películas y series si las hay. Para cada uno, un motivo de 25 a 60 caracteres (una línea sobre su título cuando lo mira) con su gancho."
    /** Para esta noche (Kodyfin's idea, 8 December 2026): one of the same titles, the one that best follows what was watched lately. */
    private const val TONIGHT_TASK = "«Para esta noche»: elige del 1 al %d el título que mejor siga a lo que ha visto estos días, sobre todo a lo último, para verlo esta noche; puede ser uno de «Elegidas para ti». Su motivo, de 25 a 60 caracteres (una línea sobre su título), con su gancho y sin la palabra «noche», que ya va delante."
    private const val PICKS_TASK = "«Carrusel»: un motivo para cada título del %d al %d, de 25 a 60 caracteres (una línea sobre su título), con su gancho."
    private val SAID_WORDS = mapOf(Said.LOVE to "Me encanta", Said.UP to "Me gusta", Said.DOWN to "No me gusta")

    /**
     * One title as the prompt names it: "12. Hielo fino (2024) · película · Drama, Suspense · nota 7,3 en
     * TMDb", a service's with its premise; a history line ("- …") with what the household said of it.
     */
    fun line(entry: AiEntry, number: Int?, facts: Boolean = true): String {
        val parts = mutableListOf(entry.name + (entry.year?.let { " ($it)" } ?: ""), if (entry.kind == Kind.SERIES) "serie" else "película")
        if (entry.genres.isNotEmpty()) parts += entry.genres.joinToString(", ")
        entry.said?.let { SAID_WORDS[it] }?.let { parts += it }
        if (facts) {
            entry.score?.let { parts += "nota $it en TMDb" }
            entry.premise?.let { parts += "de qué va: $it" }
        }
        return (if (number != null) "$number. " else "- ") + parts.joinToString(" · ")
    }

    /** The schema of one pick: {"n": first..last, "motivo": text}. */
    private fun one(first: Int, last: Int): JSONObject = JSONObject().put("type", "object")
        .put("properties", JSONObject()
            .put("n", JSONObject().put("type", "integer").put("minimum", first).put("maximum", maxOf(first, last)))
            .put("motivo", JSONObject().put("type", "string")))
        .put("required", JSONArray().put("n").put("motivo"))

    /** The schema of a list of picks: [{"n": first..last, "motivo": text}], [count] at most. */
    private fun picked(first: Int, last: Int, count: Int): JSONObject =
        JSONObject().put("type", "array").put("maxItems", count).put("items", one(first, last))

    /** (system, prompt, schema) of the daily request: the candidates numbered 1.., the picks after them. */
    fun prompt(input: DailyInput): Triple<String, String, JSONObject> {
        val parts = ArrayList<String>()
        parts += HISTORY_HEADING + "\n" + (if (input.history.isEmpty()) NO_HISTORY
            else input.history.joinToString("\n") { line(it, null, facts = false) })
        val offered = input.offered
        val heading = if (offered.any { it.premise != null }) CANDIDATES_WITH_PREMISES else CANDIDATES_HEADING
        parts += heading + "\n" + offered.mapIndexed { index, entry -> line(entry, index + 1) }.joinToString("\n")
        val properties = JSONObject()
        val required = JSONArray()
        val tasks = ArrayList<String>()
        if (input.candidates.isNotEmpty()) {
            tasks += CHOSEN_TASK.format(min(CHOSEN, input.candidates.size), input.candidates.size)
            properties.put("elegidas", picked(1, input.candidates.size, CHOSEN + SPARE))
            required.put("elegidas")
            // Para esta noche: one of the same titles, which Inicio puts first in the carousel in the evening
            tasks += TONIGHT_TASK.format(input.candidates.size)
            properties.put("noche", one(1, input.candidates.size))
            required.put("noche")
        }
        if (input.picks.isNotEmpty()) {
            val first = offered.size + 1
            val last = first + input.picks.size - 1
            parts += PICKS_HEADING + "\n" + input.picks.mapIndexed { index, entry -> line(entry, first + index) }.joinToString("\n")
            tasks += PICKS_TASK.format(first, last)
            properties.put("motivos", picked(first, last, input.picks.size))
            required.put("motivos")
        }
        if (input.themed) {
            tasks += Themes.task(offered.size, input.avoid)
            properties.put("temas", Themes.schema(offered.size))
            required.put("temas")
        }
        parts += if (tasks.size == 1) "Tarea: " + tasks.single() else "Tareas:\n" + tasks.joinToString("\n") { "- $it" }
        val schema = JSONObject().put("type", "object").put("properties", properties).put("required", required)
        return Triple(SYSTEM, parts.joinToString("\n\n"), schema)
    }

    /** Whether there is anything to ask: candidates for Elegidas para ti or picks for their reasons. */
    fun worthAsking(input: DailyInput): Boolean = input.candidates.size >= SHOWN_FEWEST || input.picks.isNotEmpty()

    // ----- the answer -----

    /** A title named in a reason, between Spanish quotes. */
    private val QUOTED = Regex("«[^»]*»")

    /** A whole number of the model's JSON, or null (a string, a fraction, a boolean). */
    internal fun whole(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Number -> value.toDouble().takeIf { it == floor(it) && !it.isInfinite() }?.toInt()
        else -> null
    }

    /**
     * The model's picks ([{"n", "motivo"}]) whose number names one of [entries] (numbered from [first]), each
     * once and in the model's order: (place in [entries], the reason as written); anything else is dropped.
     */
    fun numbered(list: JSONArray?, first: Int, entries: List<AiEntry>): List<Pair<Int, String>> {
        val kept = ArrayList<Pair<Int, String>>()
        val taken = HashSet<Int>()
        for (index in 0 until (list?.length() ?: 0)) {
            val pick = list!!.optJSONObject(index) ?: continue
            val number = whole(pick.opt("n")) ?: continue
            val place = number - first
            if (place < 0 || place >= entries.size || !taken.add(place)) continue
            kept += place to (pick.opt("motivo") as? String ?: "")
        }
        return kept
    }

    /**
     * What the answer gives Inicio: Elegidas para ti's titles with their reasons, checked and varied
     * ([Reasons.settle]: one that fails gives way to one made of the data), a title left without one left
     * out; Para esta noche's title, one of the same candidates, its reason checked alone (none without
     * one); a reason for each carousel pick that has one; the themed rows ([Themes.read]), none repeating a
     * title of Elegidas para ti or Para esta noche's.
     */
    fun result(answer: JSONObject, input: DailyInput): DailyResult {
        val history = input.history
        val given = numbered(answer.optJSONArray("elegidas"), 1, input.candidates).map { (place, reason) -> input.candidates[place] to reason }
        val found = Reasons.settle(given, history, count = min(CHOSEN, input.candidates.size))
            .filter { it.second.isNotEmpty() }.take(CHOSEN + SPARE)
        val chosen = found.mapNotNull { (entry, reason) -> entry.id?.let { it to reason } }
        val night = answer.optJSONObject("noche")?.let { pick ->
            val place = whole(pick.opt("n"))?.minus(1)?.takeIf { it in input.candidates.indices } ?: return@let null
            // "Para esta noche" goes before it: a reason that says the night again gives way to one made of the data
            val said = (pick.opt("motivo") as? String ?: "").takeUnless { "noche" in it.replace(QUOTED, "").lowercase() } ?: ""
            Reasons.settle(listOf(input.candidates[place] to said), history).single().takeIf { it.second.isNotEmpty() }
        }
        val tonight = night?.let { (entry, reason) -> entry.id?.let { it to reason } }
        val lines = numbered(answer.optJSONArray("motivos"), input.offered.size + 1, input.picks).toMap()
        val reasons = Reasons.settle(input.picks.mapIndexed { place, entry -> entry to (lines[place] ?: "") }, history)
            .filter { it.second.isNotEmpty() }.mapNotNull { (entry, reason) -> entry.id?.let { it to reason } }.toMap()
        val themes = if (!input.themed) emptyList() else Themes.read(answer.optJSONArray("temas"), input.offered, history,
            input.avoid, input.year, (found.map { it.first.key } + listOfNotNull(night?.first?.key)).toSet())
        return DailyResult(chosen, reasons, themes, tonight)
    }

    /** The daily request: what it gives Inicio, and Gemini's answer (its usage and time) for the log. */
    suspend fun ask(client: Gemini, input: DailyInput, budgetMs: Long = BUDGET_MS): Pair<DailyResult, Answer> {
        val (system, prompt, schema) = prompt(input)
        val answer = client.generate(system, prompt, schema, OUTPUT, budgetMs, TEMPERATURE)
        return result(answer.data, input) to answer
    }
}
