package com.vesper.tv.ai

import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.Found
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

/**
 * Buscar con IA (docs/redesign: BuscarIA, Kodyfin's aisearch and ai.ask): one search, and Gemini when the
 * words typed or said read as a request ("una serie como … pero más adulta", "algo de miedo cortito"). A
 * request goes only once the keys rest ([SETTLE_MS]) and only when it is no title: [wantsAi] reads its own
 * words, [knownTitle] what the library found for them, [famousTitle] what TMDb found. What goes to Google:
 * the request, the history's titles and the series under way, and the titles that may fit, the library's
 * as local numbers with their name, year, kind and genres alone, the household's services' with TMDb's
 * premise too. The answer's numbers come back as the library's ids, and each reason is checked against
 * what was sent ([reasons]): one that fails is dropped, its card stays.
 */
object Ask {
    /** Titles of the library sent with a request, and of the household's services after them. */
    const val CANDIDATES = 150
    const val THEIRS_SENT = 12
    /** Titles a request asks for: the dozen that fit best (Más ideas asks again without them)... */
    const val LIMIT = 12
    /** ...and of the household's services, chosen apart. */
    const val THEIRS = 6
    /** The history sent: its latest titles; and the series under way, after it. */
    const val HISTORY = 30
    const val WATCHING = 10
    /** Characters of a request sent. */
    const val REQUEST_LIMIT = 200
    const val OUTPUT = 1536
    /** How long a request may take, its tries and waits included, and one try. */
    const val BUDGET_MS = 12_000L
    const val TIMEOUT_MS = 10_000L
    /** Text the household reads: at Gemini 3's default 1.0 Flash-Lite misspelt Spanish now and then. */
    const val TEMPERATURE = .4

    /**
     * The pause with no key at all (arrows and OK count) before a typed request goes: on the remote a word is
     * typed with a press every third to half a second, so a second with none means the hand stopped (Kodyfin
     * waited 1.5 s). A word left half typed for longer may go: a newer query cancels it, and a last word
     * left hanging ("algo de") never goes ([wantsAi]). Words that came whole (Voz) go almost at once.
     */
    const val SETTLE_MS = 1_000L
    const val SPOKEN_MS = 200L
    /** Buscar's requests are this far apart at least: a request typed with pauses spends a few, not one a word. */
    const val GAP_MS = 3_000L
    /** Más ideas asks this many times after the first answer at most. */
    const val ROUNDS = 2

    // ----- what may go to Google -----

    /** A query of fewer words is a title being typed, or a name; relation words alone count from three words. */
    private const val WORDS_FROM = 2
    private const val RELATION_FROM = 3

    /** Words a request opens with (plain), each a whole word or phrase. */
    private val OPENERS = listOf("algo", "alguna", "alguno", "algun", "algunas", "algunos", "otra", "otro", "otras", "otros",
        "quiero", "queremos", "quisiera", "busco", "buscamos", "dame", "danos", "ponme", "ponnos", "me apetece", "nos apetece",
        "apetece", "recomiendame", "recomiendanos", "recomienda", "sugiereme", "una peli", "una pelicula", "unas pelis",
        "unas peliculas", "un peliculon", "una serie", "unas series", "un documental", "unos documentales", "un anime",
        "un dorama", "una de", "unas de", "peli", "pelis", "pelicula", "peliculas", "serie", "series", "documental",
        "documentales", "docu", "docus")
    /** Genre, mood and form words, anywhere; "*" ends a word's start. */
    private val GENRES = listOf("terror", "miedo", "susto*", "escalofri*", "horror", "comedia*", "romantic*", "romance*",
        "accion", "thriller*", "suspense", "intriga", "misterio*", "drama", "dramas", "dramatic*", "anime", "animes",
        "documental*", "docu", "docus", "animacion", "animad*", "dibujos", "infantil*", "familiar*", "aventura*", "fantasia",
        "fantastic*", "ciencia ficcion", "sci fi", "scifi", "policiac*", "policial*", "crimen*", "criminal*", "mafia*",
        "gangster*", "belic*", "western*", "vaquer*", "musical*", "biografi*", "biopic*", "historic*", "deporte*",
        "deportiv*", "zombi*", "vampir*", "fantasma*", "monstruo*", "superheroe*", "espacial*", "extraterrestre*", "alien*",
        "robot*", "navidad*", "naviden*", "halloween", "risa*", "reir", "divertid*", "gracios*", "humor", "emotiv*",
        "triste*", "llorar", "conmovedor*", "tiern*", "relajante*", "ligerit*", "cortit*", "adolescente*", "juvenil*",
        "coreana*", "coreano*", "japones*", "nordic*", "britanic*", "asiatic*", "dorama*", "sitcom*", "telenovela*",
        "miniserie*", "true crime", "reality*", "monologo*", "distopi*", "apocalipt*", "postapocalipt*", "desastre*",
        "catastrofe*", "atraco*", "robos", "espias", "abogados", "medicos", "policias", "detective*", "brujas",
        "dinosaurios", "tiburones", "nominada*", "premiada*", "oscar*")
    private val ERAS = listOf("de los 50", "de los 60", "de los 70", "de los 80", "de los 90", "de los 2000", "anos 50",
        "anos 60", "anos 70", "anos 80", "anos 90", "de los cincuenta", "de los sesenta", "de los setenta", "de los ochenta",
        "de los noventa", "sesenter*", "setenter*", "ochenter*", "noventer*", "antigu*", "clasic*", "reciente*", "estreno*",
        "de este ano", "del ano pasado", "de siempre", "de mi infancia", "de cuando")
    private val LIKE = listOf("parecid*", "similar*", "del estilo de", "al estilo de", "rollo")
    /** A plot told in its verbs and the phrases that tell one. */
    private val PLOTS = listOf("en la que", "en el que", "en los que", "en las que", "va de", "van de", "trata de",
        "trata sobre", "revive", "reviven", "viaja", "viajan", "enamora", "enamoran", "huye", "huyen", "investiga",
        "investigan", "lucha", "luchan", "roba", "roban", "mata", "matan", "salva", "salvan", "rescata", "rescatan",
        "persigue", "persiguen", "escapa", "escapan", "sobrevive", "sobreviven", "descubre", "descubren", "vuelve",
        "vuelven", "caza", "cazan", "vive", "viven", "trabaja", "trabajan", "encuentra", "encuentran", "despierta",
        "despiertan", "conoce", "conocen", "llega", "llegan", "convierte", "convierten", "enfrenta", "enfrentan",
        "secuestra", "secuestran", "atrapa", "atrapan", "repite", "repiten", "muere", "mueren", "crece", "crecen",
        "regresa", "regresan", "invade", "invaden", "ataca", "atacan", "habla de", "hablan de", "una y otra vez",
        "el mismo dia")
    /** Words that relate a request to something ("como …", "sobre el espacio", "con niños"): weak alone, as titles hold them too. */
    private val RELATIONS = listOf("como", "tipo", "sobre", "donde", "con", "para", "que", "cuando", "sin", "pero")
    /** A last word that leaves the request unfinished: it is still being typed. */
    private val DANGLING = setOf("de", "del", "la", "el", "los", "las", "un", "una", "unos", "unas", "y", "o", "e", "u",
        "con", "sin", "para", "que", "como", "en", "a", "al", "por", "sobre", "pero", "tipo", "mas", "muy", "menos", "su", "sus")

    private fun pattern(words: List<String>): String = words.sortedByDescending { it.length }
        .joinToString("|") { if (it.endsWith("*")) Regex.escape(it.dropLast(1)) + "\\w*" else Regex.escape(it) }

    private val OPENER = Regex("^(?:" + pattern(OPENERS) + ")\\b")
    private val STRONG = Regex("\\b(?:" + pattern(GENRES + ERAS + LIKE + PLOTS) + ")\\b")
    private val RELATION = Regex("\\b(?:" + pattern(RELATIONS) + ")\\b")

    /** Whether a query opens as a request does ("algo …", "una serie …"): enough when TMDb cannot say it is no title. */
    fun opens(text: String): Boolean = OPENER.containsMatchIn(Plain.of(text))

    /**
     * Whether a query may go to Gemini by its own words: two words or more, and a request's cue (a word that
     * opens a request, a genre, mood or form, an era, a plot's verb anywhere, or from three words on a word
     * that relates it to something), and its last word not left hanging ("algo de", "una serie como").
     */
    fun wantsAi(text: String): Boolean {
        val plain = Plain.of(text)
        val words = plain.split(' ').filter { it.isNotEmpty() }
        if (words.size < WORDS_FROM) return false
        val last = words.last()
        if (last.length < 2 && !last[0].isDigit() || last in DANGLING) return false
        return OPENER.containsMatchIn(plain) || STRONG.containsMatchIn(plain) ||
            (RELATION.containsMatchIn(plain) && words.size >= RELATION_FROM)
    }

    /** A name's plain forms: whole and what follows each colon ("Saga 1: Los hombres…" is typed from "los hombres"). */
    private fun parts(name: String): List<String> =
        (listOf(name) + name.split(':').drop(1)).map { Plain.of(it) }.filter { it.isNotEmpty() }

    /** Whether the query is a title or a person the library found for it, or the start of one (being typed). */
    fun knownTitle(text: String, names: List<String>): Boolean {
        val plain = Plain.of(text)
        return plain.isNotEmpty() && names.any { name -> parts(name).any { it.startsWith(plain) } }
    }

    /** TMDb votes a title needs to keep the query here when the query is all of it, and when it is its start. */
    const val FAMOUS_EXACT = 20
    const val FAMOUS_START = 100

    /** Whether the query is a title TMDb knows well (its name or its original one), or the start of one. */
    fun famousTitle(found: List<Found>, text: String): Boolean {
        val plain = Plain.of(text)
        if (plain.isEmpty()) return false
        return found.any { title ->
            listOf(title.name, title.original).any { full ->
                parts(full).any { (it == plain && title.votes >= FAMOUS_EXACT) || (it.startsWith(plain) && title.votes >= FAMOUS_START) }
            }
        }
    }

    /** Two queries the same request: one answer serves both. */
    fun same(one: String, other: String): Boolean = Plain.of(one) == Plain.of(other)

    // ----- how a title meets a request -----

    /**
     * TMDb's series genres lack some film genres, so the library's series never carry them: a series meets a
     * request for one by what TMDb files such series under, counting [STAND_IN] of it, and goes after the
     * titles that carry the genre itself ([STAND_IN_TIER] and, with no premise to read, [UNREAD_TIER]).
     */
    val STAND_INS = mapOf(
        "Romance" to listOf("Drama", "Telenovela"),
        "Terror" to listOf("Misterio", "Ciencia ficción"),
        "Suspense" to listOf("Misterio", "Crimen"),
        "Aventura" to listOf("Acción"),
        "Fantasía" to listOf("Ciencia ficción"),
        "Historia" to listOf("Bélica", "Documental", "Drama"),
        "Música" to listOf("Documental", "Reality"),
    )
    const val STAND_IN = .5
    const val STAND_IN_TIER = 2.5
    const val UNREAD_TIER = 2.5

    /** (how much a title's genres meet [wanted], what its score loses for meeting them through stand-ins alone). */
    fun overlap(kind: Kind, genres: List<String>, wanted: Map<String, Double>): Pair<Double, Double> {
        if (kind != Kind.SERIES) return genres.sumOf { wanted[it] ?: 0.0 } to 0.0
        var sum = 0.0
        var itself = false
        for ((name, weight) in wanted) {
            if (name in genres) {
                sum += weight
                itself = true
            } else if (STAND_INS[name].orEmpty().any { it in genres }) {
                sum += weight * STAND_IN
            }
        }
        return sum to if (itself || wanted.isEmpty()) 0.0 else STAND_IN_TIER + UNREAD_TIER
    }

    /** The genres a title of [kind] must carry one of for a request naming [genres]: a series' stand-ins too. */
    fun must(kind: Kind, genres: List<String>): Set<String> =
        if (kind == Kind.SERIES) genres.toSet() + genres.flatMap { STAND_INS[it].orEmpty() } else genres.toSet()

    /** What a title scores whatever the request: its rating, the household's taste and how new it is (Kodyfin's base_score). */
    fun baseScore(rating: Float?, year: Int?, genres: List<String>, profile: Map<String, Double>, thisYear: Int): Double {
        val quality = (((Taste.credible(rating) ?: 0f) - 5.0) / 3.5).coerceIn(0.0, 1.0)
        val fresh = (1.0 - (thisYear - (year ?: (thisYear - 30))) / 40.0).coerceIn(0.0, 1.0)
        val taste = if (profile.isEmpty()) 0.0 else Taste.match(profile, genres)
        return 1.2 * quality + .6 * taste + .3 * fresh
    }

    /** A title's genres as sent: those the request counts first, three at most. */
    private fun sentGenres(genres: List<String>, first: Set<String>): List<String> =
        (genres.filter { it in first } + genres.filter { it !in first }).take(AiEntry.GENRES_SENT)

    /** A library title as the request names it: its name, year, kind and genres alone. */
    fun entry(title: LibraryTitle, first: Set<String>): AiEntry =
        AiEntry(title.key, AskPool.nameOf(title), title.year, title.kind, sentGenres(title.genres, first), id = title.id)

    /** A title of the household's services as the request names it: its premise too, never its rating. */
    fun entry(card: OutsideCard, first: Set<String>): AiEntry =
        AiEntry.of(card).let { it.copy(genres = sentGenres(Genres.distinct(card.genres), first), rating = null) }

    // ----- the prompt -----

    val SYSTEM = """Recomiendas películas y series en Vesper, la app con la que se ve la tele en una casa de España. Quien ve la tele te pide algo con sus palabras y eliges lo que mejor encaja. Escribes los motivos como un amigo que sabe mucho de cine y series: concretos, variados y honestos.
Reglas:
1. Elige solo entre los títulos numerados que te damos, por su número. En los motivos no nombres ningún título que no esté en lo que te damos, salvo uno que nombre la petición.
2. Escribe en español de España y habla de tú, en singular, a quien ve la tele («te», «tu»), nunca en plural («os», «vuestro»).
3. Cada motivo es una frase corta y natural, de cuatro a ocho palabras y sin punto final: va bajo el póster.
4. De cada título te damos su título, su año, si es película o serie y sus géneros; de los que están en sus plataformas, también de qué va. Cada motivo dice por qué encaja con lo que pide con un gancho concreto: su tono, su tema o su mundo, con tus palabras, o un vínculo con algo que vio y que comparte género con él. Cambia de tipo de gancho de un título a otro.
5. No des datos que no te damos: ni quién sale o la dirige, ni de dónde es o dónde pasa, ni cuánto dura, ni cuántos episodios o temporadas tiene, ni su nota, ni premios ni críticas, y ninguna cifra salvo el año. Nada de «obra maestra», «joya», «imprescindible» ni superlativos.
6. Nunca te limites a nombrar géneros, el tipo o el año («Misterio y ciencia ficción», «Drama de 2021»), ni digas con otras palabras lo que pide, ni prometas sin decir por qué («Te va a encantar», «Perfecta para esta noche»).
7. Varía cómo empiezan los motivos, y no nombres ningún título visto en más de dos.
8. Si nombras algo que vio, escríbelo como en lo que ha visto, entre comillas latinas y sin el año («Hielo fino»), nunca el título que recomiendas, y solo si comparten algún género. Di que lo viste, no si te gustó: no lo sabes. Un título que nombre la petición, escríbelo también entre comillas latinas.
9. No uses las palabras «servidor», «catálogo», «candidato», «lista» ni «número».
Motivos del tipo que buscamos (no los copies):
- Un faro, una tormenta y un secreto de familia
- Si viste «Hielo fino», otra intriga en la nieve
- Humor negro en una oficina que se hunde
- Magia y política en un reino partido en dos"""

    /** The prompt's own examples of a reason, which no reason may copy ([copied]): the rules' four and the task's. */
    val EXAMPLES: List<String> = SYSTEM.substringAfter("(no los copies):").lines().map { it.trim() }
        .filter { it.startsWith("- ") }.map { it.removePrefix("- ") } + TASK_EXAMPLE

    /** The words that carry a reason's sense: outside «», of five letters or more, by their first five. */
    private fun gist(text: String): Set<String> =
        Plain.of(Reasons.QUOTED.replace(text, " ")).split(' ').filter { it.length >= 5 }.mapTo(HashSet()) { it.take(5) }

    /**
     * Whether a reason copies one of the prompt's examples: three of an example's words or more (all of an
     * example of fewer), and most of them (Flash-Lite gave "Un faro, una tormenta y un secreto familiar" to a
     * film of a house on a cliff).
     */
    fun copied(reason: String): Boolean {
        val words = gist(reason)
        return EXAMPLES.any { example ->
            val theirs = gist(example)
            val same = theirs.count { it in words }
            theirs.isNotEmpty() && same >= minOf(3, theirs.size) && same >= .6 * theirs.size
        }
    }

    const val HISTORY_HEADING = "Lo que ha visto hace poco, lo más reciente primero:"
    const val NO_HISTORY = "Aún no ha visto nada."
    const val WATCHING_HEADING = "Lo que está viendo ahora, series a medias:"
    private const val CANDIDATES_HEADING = "Disponibles y sin ver (su título, año, tipo y géneros):"
    private const val CANDIDATES_WITH_PREMISES = "Disponibles y sin ver (su título, año, tipo y géneros; de los que están en sus plataformas, también de qué va):"
    private const val TASK_EXAMPLE = "Una familia y algo que vive en el desván"
    private const val TASK = """Lo que pide: «%s»

Elige de los numerados los %d que mejor encajen con lo que pide (menos solo si no hay tantos que encajen), el que mejor encaje primero. Cada motivo une el título a lo que pide sin repetir ni parafrasear la petición: para «algo de miedo en una casa», «$TASK_EXAMPLE», no «Miedo en casa para esta noche». Si ninguno encaja, no elijas ninguno."""
    private const val THEIRS_TASK = "Los títulos del %d al %d no están aquí: están en sus plataformas. En «titulos» elige solo del 1 al %d, y aparte, en «servicios», hasta %d del %d al %d que encajen tan bien como los de «titulos», el que mejor encaje primero, con su motivo como los demás. Si ninguno encaja, deja «servicios» vacío."
    private const val SERIES_NOTE = "Las series no llevan nunca %s en sus datos: TMDb no %s da a ninguna, y %s. Decide si una serie es de %s por lo que sabes de ella, no por los géneros que lleva, y elige todas las que lo sean y solo esas."

    private fun listed(names: List<String>, last: String = " o "): String {
        val quoted = names.map { "«$it»" }
        return if (quoted.size == 1) quoted[0] else quoted.dropLast(1).joinToString(", ") + last + quoted.last()
    }

    /** The line a request gets when it names genres series never carry and series are among its titles, else "". */
    fun seriesNote(wish: Wish, entries: List<AiEntry>): String {
        val gaps = wish.genres.filter { it in STAND_INS }
        if (gaps.isEmpty() || Kind.SERIES !in wish.kinds || entries.none { it.kind == Kind.SERIES }) return ""
        if (gaps.size == 1) {
            return SERIES_NOTE.format("el género " + listed(gaps), "se lo", "las archiva como " + listed(STAND_INS.getValue(gaps[0])), listed(gaps))
        }
        val filed = gaps.joinToString(", y ") { "las de ${listed(listOf(it))} como ${listed(STAND_INS.getValue(it))}" }
        return SERIES_NOTE.format("los géneros " + listed(gaps, " ni "), "se los", "archiva $filed",
            listed(gaps, " o de ").replace("», «", "», de «"))
    }

    /** A request as sent: one line, its quotes plain, [REQUEST_LIMIT] characters at most. */
    fun clean(request: String): String =
        request.replace('«', '"').replace('»', '"').split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(REQUEST_LIMIT)

    /** The schema of a list of picks: [{"n": first..last, "motivo": text}], [count] at most. */
    private fun picked(first: Int, last: Int, count: Int): JSONObject = JSONObject().put("type", "array").put("maxItems", count)
        .put("items", JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("n", JSONObject().put("type", "integer").put("minimum", first).put("maximum", max(first, last)))
                .put("motivo", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("n").put("motivo")))

    /** (system, prompt, schema) of a request: the library's titles numbered 1.., the services' after them. */
    fun prompt(input: AskInput): Triple<String, String, JSONObject> {
        val parts = ArrayList<String>()
        parts += HISTORY_HEADING + "\n" + if (input.history.isEmpty()) NO_HISTORY
            else input.history.joinToString("\n") { DailyAi.line(it, null, facts = false) }
        if (input.watching.isNotEmpty()) {
            parts += WATCHING_HEADING + "\n" + input.watching.joinToString("\n") { DailyAi.line(it, null, facts = false) }
        }
        val all = input.mine + input.theirs
        parts += (if (input.theirs.isEmpty()) CANDIDATES_HEADING else CANDIDATES_WITH_PREMISES) + "\n" +
            all.mapIndexed { index, entry -> DailyAi.line(entry, index + 1) }.joinToString("\n")
        val mine = input.mine.size
        parts += TASK.format(clean(input.request), minOf(LIMIT, mine))
        val properties = JSONObject().put("titulos", picked(1, mine, LIMIT))
        val required = JSONArray().put("titulos")
        if (input.theirs.isNotEmpty()) {
            val count = minOf(THEIRS, input.theirs.size)
            parts += THEIRS_TASK.format(mine + 1, all.size, mine, count, mine + 1, all.size)
            properties.put("servicios", picked(mine + 1, all.size, count))
            required.put("servicios")
        }
        seriesNote(input.wish, input.mine).takeIf { it.isNotEmpty() }?.let { parts += it }
        return Triple(SYSTEM, parts.joinToString("\n\n"), JSONObject().put("type", "object").put("properties", properties)
            .put("required", required))
    }

    // ----- the answer -----

    /**
     * What the answer picked, checked: the library's titles (in the model's order, [LIMIT] at most) and the
     * household's services' ([THEIRS] at most, from their own numbers), each with its reason ("" for one that
     * failed the checks, [reasons]).
     */
    fun read(answer: JSONObject, input: AskInput): AskPicks {
        val mine = DailyAi.numbered(answer.optJSONArray("titulos"), 1, input.mine).take(LIMIT)
            .map { (place, reason) -> input.mine[place] to reason }
        val theirs = if (input.theirs.isEmpty()) emptyList() else DailyAi.numbered(answer.optJSONArray("servicios"),
            input.mine.size + 1, input.theirs).take(THEIRS).map { (place, reason) -> input.theirs[place] to reason }
        val checked = reasons(mine + theirs, input.history + input.watching, input.request)
        return AskPicks(checked.take(mine.size), checked.drop(mine.size))
    }

    /**
     * Each reason checked against what was sent ([Reasons.Check] with the request: no person, place, length,
     * count, rating, award or praise, no title but those watched or the request's, the singular): one that
     * fails, copies an example of the prompt ([copied]), says what another said or names a watched title a
     * third time is dropped, its card kept.
     */
    fun reasons(pairs: List<Pair<AiEntry, String>>, seen: List<AiEntry>, request: String): List<Pair<AiEntry, String>> {
        val said = HashSet<String>()
        val named = HashMap<String, Int>()
        return pairs.map { (entry, raw) ->
            val checked = Reasons.Check(raw, entry, seen, request).ok()
            val titles = seen.filter { it.name.isNotBlank() && "«${it.name}»" in checked }.map { it.name }.distinct()
            val good = checked.isNotEmpty() && !copied(checked) && titles.none { (named[it] ?: 0) >= Reasons.SAME_TITLE } &&
                said.add(Plain.of(checked))
            if (good) titles.forEach { named[it] = (named[it] ?: 0) + 1 }
            entry to if (good) checked else ""
        }
    }

    /** A request: what it sends, and the answer read. [Answer] for the log (its usage and time). */
    suspend fun ask(client: Gemini, input: AskInput): Pair<AskPicks, Answer> {
        val (system, prompt, schema) = prompt(input)
        val answer = client.generate(system, prompt, schema, OUTPUT, BUDGET_MS, TEMPERATURE)
        return read(answer.data, input) to answer
    }
}

/** What one request sends: the request, the history and the series under way, the library's titles, the services' after them. */
class AskInput(val request: String, val wish: Wish, val history: List<AiEntry>, val watching: List<AiEntry>,
               val mine: List<AiEntry>, val theirs: List<AiEntry>)

/** What one answer picked, each with its reason ("" when it failed the checks): the library's titles, then the services'. */
class AskPicks(val mine: List<Pair<AiEntry, String>>, val theirs: List<Pair<AiEntry, String>>) {
    val ids: List<UUID> get() = mine.mapNotNull { it.first.id }
}

/**
 * Whether Buscar may ask Gemini now: one request every [Ask.GAP_MS] at most; none for the rest of a day whose
 * quota Google said is spent; none with a key Google refused (or from a region it does not serve), until the
 * key changes. [clock]: milliseconds, for tests.
 */
class AskGate(private val clock: () -> Long) {
    private var last: Long? = null
    private var spentDay: Long? = null
    private var refused: Int? = null

    @Synchronized
    fun stopped(key: String, day: Long): Boolean = refused == key.hashCode() || spentDay == day

    /** How long to wait before the next request may go. */
    @Synchronized
    fun waitMs(): Long = last?.let { max(0L, it + Ask.GAP_MS - clock()) } ?: 0L

    @Synchronized
    fun sent() {
        last = clock()
    }

    @Synchronized
    fun failed(error: AiError, key: String, day: Long) {
        if (error.kind == AiKind.QUOTA && error.daily) spentDay = day
        if (error.kind == AiKind.KEY || error.kind == AiKind.REGION || error.kind == AiKind.MODEL) refused = key.hashCode()
    }
}

/** Answers by request ([Plain] words), the newest kept a while: the same request typed again shows at once. */
class AskCache<T>(private val clock: () -> Long, private val keep: Int = 40, private val keepMs: Long = 30 * 60_000L) {
    private val answers = LinkedHashMap<String, Pair<Long, T>>()

    @Synchronized
    fun get(query: String): T? {
        val key = Plain.of(query)
        val (at, value) = answers[key] ?: return null
        if (clock() - at !in 0 until keepMs) {
            answers.remove(key)
            return null
        }
        return value
    }

    @Synchronized
    fun put(query: String, value: T) {
        val key = Plain.of(query)
        answers.remove(key)
        answers[key] = clock() to value
        while (answers.size > keep) answers.remove(answers.keys.first())
    }
}
