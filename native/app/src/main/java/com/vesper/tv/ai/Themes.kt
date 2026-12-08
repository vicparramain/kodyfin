package com.vesper.tv.ai

import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A themed row as the daily answer gave it, checked: its [name], the library's titles ([ids]) and the
 * household's services' ([cards]), each in the model's order.
 */
data class Theme(val name: String, val ids: List<UUID>, val cards: List<OutsideCard> = emptyList())

/**
 * Filas temáticas: Inicio's themed rows, Netflix's micro-genres, named by Gemini once a day (Kodyfin's
 * kodyfin.themes, kept). In the daily request, beside Elegidas para ti and the carousel's reasons, Gemini
 * proposes 2 or 3 themes for the household, each a short Spanish name ("Thrillers que no te dejan respirar",
 * "Para una noche de lluvia") and 10 to 15 titles, chosen only among the candidates sent: Elegidas para ti's
 * and [POOL] more of the day's scoring, then a few of the household's services' (their premise too). Nothing
 * else is sent but the names of the last days' themes, so today's are new.
 *
 * What the model forgets is checked here:
 * - a name loses its quotes and full stop, speaks in the singular, and goes when it is too short or too
 *   long, holds a banned word, praise, someone's or somewhere's name, names a title the household watched,
 *   says no more than a genre or a kind, or says how many episodes, how long or how short (nothing sent
 *   says it); a name said in the last days, or twice today, goes too;
 * - a number outside the list, a title of Elegidas para ti, of an earlier theme or twice in one goes;
 * - a name that says what its titles are (series, films, anime, a genre, a decade, classic or recent)
 *   keeps only the titles the data sent says so of;
 * - a theme left with fewer than [LEAST] titles goes, and [MOST] are kept at most.
 */
object Themes {
    /** Themed rows at most: Inicio has three places for them. */
    const val COUNT = 3
    /** Gemini is asked for 2 or 3. */
    const val FEWEST = 2
    /** Titles a themed row holds. */
    const val LEAST = 10
    const val MOST = 15
    /** Titles asked for at least, so the checks may drop a few. */
    const val ASKED = 12
    /** The candidates sent for the themes beyond Elegidas para ti's, at most [PER_GENRE] led by one genre. */
    const val POOL = 140
    const val PER_GENRE = 30
    /** Characters of a name (the prompt asks for 15 to 40). */
    const val SHORTEST = 8
    const val LONGEST = 48
    /** Names of the last days the model is told not to say again. */
    const val MEMORY = 9
    /** A themed row shows only with this many titles once the rows above it took theirs. */
    const val SHOWN_FEWEST = 6

    private val ANIME = setOf("Anime")
    private val ANIMATION = setOf("Animación", "Anime")
    /**
     * What a name may say its titles are, in its own words (plain; a word ending in "*" matches as a start),
     * and the genres one of which each title must then have. Series' genres merge fantasy into Ciencia
     * ficción (TMDb's "Sci-Fi & Fantasy"), and a thriller may be filed under crime or mystery.
     */
    private val GENRE_CLAIMS = listOf(
        listOf("comedia*") to setOf("Comedia"),
        listOf("thriller*", "suspense") to setOf("Suspense", "Crimen", "Misterio"),
        listOf("misterio*", "intriga*") to setOf("Misterio", "Suspense", "Crimen"),
        listOf("crimen*", "criminal*", "policiac*", "policial*", "mafia*", "gangster*") to setOf("Crimen"),
        listOf("terror", "horror") to setOf("Terror"),
        listOf("romantic*", "romance*") to setOf("Romance"),
        listOf("accion") to setOf("Acción"),
        listOf("aventura*") to setOf("Aventura"),
        listOf("ciencia ficcion", "sci fi", "scifi") to setOf("Ciencia ficción"),
        listOf("fantasia*", "fantastic*") to setOf("Fantasía", "Ciencia ficción"),
        listOf("drama*", "dramatic*") to setOf("Drama"),
        listOf("documental*") to setOf("Documental"),
        listOf("anime") to ANIME,
        listOf("animacion", "animad*", "dibujos") to ANIMATION,
        listOf("belic*", "guerra*") to setOf("Bélica", "Historia"),
        listOf("historic*", "de epoca") to setOf("Historia", "Bélica"),
        listOf("musical*") to setOf("Música"),
        listOf("western*", "del oeste", "vaquer*") to setOf("Western"),
    )
    private val SERIES_WORDS = listOf("serie", "series", "miniserie*")
    private val MOVIE_WORDS = listOf("peli", "pelis", "pelicula*", "film*", "largometraje*")
    /** How many episodes, how long or how short, which nothing sent tells: such a name goes. */
    private val COUNT_WORDS = listOf("pocos capitulos", "pocos episodios", "una temporada", "una sola temporada",
        "de una sentada", "en una tarde", "largas", "largos", "minutos", "corta", "cortas", "corto", "cortos", "cortit*",
        "breve", "breves")
    private val OLD_WORDS = listOf("clasic*")
    private val NEW_WORDS = listOf("reciente*", "estreno*")
    /** Years: a classic is older, a recent one younger. */
    private const val OLD_AGE = 25
    private const val NEW_AGE = 3
    private val DECADES = mapOf("cincuenta" to 1950, "sesenta" to 1960, "setenta" to 1970, "ochenta" to 1980, "noventa" to 1990)
    private val ERAS = mapOf("sesenter" to 1960, "setenter" to 1970, "ochenter" to 1980, "noventer" to 1990)
    private val DECADE = Regex("""\b(?:los|anos|decada de los)\s+(?:anos\s+)?(50|60|70|80|90|cincuenta|sesenta|setenta|ochenta|noventa)\b""")
    private val ERA = Regex("""\b(sesenter|setenter|ochenter|noventer)\w*""")
    private val PRAISE = Regex("""\b(obras? maestras?|joyas?|imprescindibles?|lo mejor|los mejores|las mejores|top)\b""")
    private val BANNED = Regex("""servidor|catalogo|candidat|\blista\b|\bnumero\b""")
    /**
     * A name that says the household saw its titles, or loved them: a theme holds titles it has not seen
     * ("Dramas y misterios que viste" on the TV, 8 December 2026). Read in the singular (Singular.of).
     */
    private val SEEN = Regex("""\b(viste|visteis|vimos|(?:has|ha|hemos|habeis) visto|ya vist[oa]s?|volver a ver|(?:te|os) (?:gustaron|encantaron))\b""")
    /** Genres a name lists with a conjunction ("Misterio y suspense") are a choice: each title has one of them. */
    private val LISTED = Regex("""\b(y|e|o|u)\b|,""")
    /** Words that say nothing of the titles' own: a name of these and claims alone says only a genre or a kind. */
    private val FILLER = setOf("de", "del", "la", "las", "el", "los", "lo", "y", "e", "o", "u", "con", "en", "un", "una",
        "unos", "unas", "a", "al", "mas", "muy", "otras", "otros", "todo", "toda", "todos", "todas", "buen", "buena",
        "buenas", "buenos", "gran", "grandes", "anos", "ano", "decada")
    private val CODES = Regex("""\[/?[A-Za-z]+[^\]]*\]""")
    private val SPACES = Regex("""\s+""")
    private val WORD = Regex("""[\p{L}][\p{L}\p{N}_'’-]*""")

    /**
     * What a name says its titles are: [kinds], [genres] (one of each set every title has), [years] when it
     * names a decade, classic or recent.
     */
    data class Claim(val kinds: Set<Kind>, val genres: List<Set<String>>, val years: IntRange?)

    private fun has(text: String, words: List<String>): Boolean = matched(text, words).isNotEmpty()

    /** The words of [text] (plain) that [words] match, for what a name says beyond its claims. */
    private fun matched(text: String, words: List<String>): Set<String> {
        val found = HashSet<String>()
        val tokens = text.split(' ')
        for (word in words) {
            if (word.endsWith("*")) found += tokens.filter { it.startsWith(word.dropLast(1)) }
            else if (Plain.hasWords(text, word)) found += word
        }
        return found
    }

    /**
     * What a theme's name says its titles are, or null when it says what nothing sent can show (how many
     * episodes, how long). [year]: this year, for classic and recent. Anime and animation are always claimed
     * whole; other genres listed with a conjunction are a choice.
     */
    fun claims(name: String, year: Int): Claim? {
        val text = Plain.of(name)
        if (has(text, COUNT_WORDS)) return null
        val series = has(text, SERIES_WORDS)
        val movies = has(text, MOVIE_WORDS)
        val kinds = when {
            series && !movies -> setOf(Kind.SERIES)
            movies && !series -> setOf(Kind.MOVIE)
            else -> setOf(Kind.MOVIE, Kind.SERIES)
        }
        val genres = GENRE_CLAIMS.filter { (words, _) -> has(text, words) }.map { it.second }
        val whole = genres.filter { it == ANIME || it == ANIMATION }
        var others = genres.filter { it != ANIME && it != ANIMATION }
        if (others.size > 1 && LISTED.containsMatchIn(text)) others = listOf(others.flatten().toSortedSet())
        val decade = DECADE.find(text)
        val era = ERA.find(text)
        val years = when {
            decade != null -> (DECADES[decade.groupValues[1]] ?: (1900 + decade.groupValues[1].toInt())).let { it..it + 9 }
            era != null -> ERAS.getValue(era.groupValues[1]).let { it..it + 9 }
            has(text, OLD_WORDS) -> 1900..(year - OLD_AGE)
            has(text, NEW_WORDS) -> (year - NEW_AGE)..(year + 1)
            else -> null
        }
        return Claim(kinds, whole + others, years)
    }

    /** Whether a title, as the data sent says it (its kind, first genres and year), is what the name claims. */
    fun fits(entry: AiEntry, claim: Claim): Boolean {
        if (entry.kind !in claim.kinds) return false
        if (claim.genres.any { allowed -> entry.genres.none { it in allowed } }) return false
        val years = claim.years ?: return true
        val year = entry.year ?: return false
        return year in years
    }

    /** Whether a name says more than a genre, a kind or a decade ("Series de drama" does not). */
    fun saysMore(name: String): Boolean {
        val text = Plain.of(name)
        val claimed = HashSet<String>()
        GENRE_CLAIMS.forEach { (words, _) -> claimed += matched(text, words) }
        listOf(SERIES_WORDS, MOVIE_WORDS, OLD_WORDS, NEW_WORDS).forEach { claimed += matched(text, it) }
        claimed += DECADES.keys
        val tokens = text.split(' ')
        claimed += tokens.filter { word -> word.isNotEmpty() && word.all(Char::isDigit) }
        claimed += tokens.filter { word -> ERAS.keys.any { word.startsWith(it) } }
        val rest = claimed.flatMap { it.split(' ') }.toSet()
        return tokens.any { it.isNotEmpty() && it !in FILLER && it !in rest }
    }

    /**
     * The plain names of the history's titles a theme's name may not hold: those of two words or more, or
     * one long word, so a common word that happens to be a title does not count.
     */
    /** Whether a name kept from an earlier day may still show: not one that says its titles were seen ([SEEN]). */
    fun mayShow(name: String): Boolean = !SEEN.containsMatchIn(Plain.of(name))

    fun watchedNames(history: List<AiEntry>): List<String> = history.map { Plain.of(it.name) }
        .filter { it.length >= 8 || (' ' in it && it.length >= 4) }

    /**
     * A theme's name as it may show: one line, no quotes around it nor a full stop after it, its first letter
     * in capitals, in the singular; "" when it is too short or too long, has a banned word, praise, a name
     * in capitals past its first word (someone, somewhere) or a place, says its titles were seen ([SEEN]),
     * names a title the household watched ([watched]: [watchedNames]) or says no more than a genre or a kind.
     */
    fun cleanName(raw: String?, watched: List<String>): String {
        var text = CODES.replace(raw.orEmpty(), " ").replace('[', ' ').replace(']', ' ')
        text = text.split(SPACES).filter { it.isNotEmpty() }.joinToString(" ")
        // «Name». and "Name." alike: the full stop and the quotes, in either order
        do {
            val before = text
            text = Reasons.withoutFullStop(text).trim(' ', '"', '\'', '«', '»', '“', '”')
        } while (text != before)
        text = Singular.of(text)
        val plain = Plain.of(text)
        if (text.length !in SHORTEST..LONGEST || BANNED.containsMatchIn(plain) || SEEN.containsMatchIn(plain)) return ""
        if (PRAISE.containsMatchIn(plain) || !saysMore(text)) return ""
        if (Reasons.PLACES_IN.containsMatchIn(plain)) return ""
        // A capitalised word past the first is someone's or somewhere's name, but a holiday or a genre
        for (match in WORD.findAll(text)) {
            if (match.range.first == 0 || !match.value[0].isUpperCase()) continue
            if (Plain.of(match.value).split(' ').any { it !in Reasons.CAPITALS }) return ""
        }
        if (watched.any { Plain.hasWords(plain, it) }) return ""
        return text.replaceFirstChar { it.uppercase() }
    }

    /**
     * Today's themes from the model's answer ([raw]: [{"nombre", "titulos": [numbers]}]) on the titles
     * offered (numbered 1..), [COUNT] at most, each of [LEAST] to [MOST] titles in the model's order. [taken]:
     * the keys of Elegidas para ti's titles, which no theme repeats; [avoid], the last days' names.
     */
    fun read(raw: JSONArray?, offered: List<AiEntry>, history: List<AiEntry>, avoid: List<String>, year: Int,
             taken: Set<String>): List<Theme> {
        val keys = HashSet(taken)
        val watched = watchedNames(history)
        val said = avoid.mapTo(HashSet()) { Plain.of(it) }
        val kept = ArrayList<Theme>()
        for (index in 0 until (raw?.length() ?: 0)) {
            if (kept.size >= COUNT) break
            val theme = raw!!.optJSONObject(index) ?: continue
            val name = cleanName(theme.opt("nombre") as? String, watched)
            val claim = if (name.isEmpty()) null else claims(name, year)
            if (claim == null || Plain.of(name) in said) continue
            val entries = ArrayList<AiEntry>()
            val inTheme = HashSet<String>()
            val numbers = theme.optJSONArray("titulos")
            for (position in 0 until (numbers?.length() ?: 0)) {
                val number = DailyAi.whole(numbers!!.opt(position)) ?: continue
                if (number < 1 || number > offered.size) continue
                val entry = offered[number - 1]
                if (entry.key in keys || entry.key in inTheme || !fits(entry, claim)) continue
                entries += entry
                inTheme += entry.key
                if (entries.size >= MOST) break
            }
            if (entries.size < LEAST) continue
            keys += inTheme
            said += Plain.of(name)
            kept += Theme(name, entries.mapNotNull { it.id }, entries.mapNotNull { it.card })
        }
        return kept
    }

    /** The names the model is told not to say again: today's first, then the last days', [MEMORY] at most. */
    fun remembered(today: List<String>, before: List<String>): List<String> {
        val kept = ArrayList<String>()
        val seen = HashSet<String>()
        for (name in today + before) if (name.isNotBlank() && seen.add(Plain.of(name))) kept += name
        return kept.take(MEMORY)
    }

    /** Whether the daily request asks for themes: enough titles for two rows. */
    fun wanted(offered: Int): Boolean = offered >= FEWEST * LEAST

    private val TASK = """«Filas temáticas»: $FEWEST o $COUNT temas para quien ve la tele, como las filas temáticas de Netflix, que sigan lo que ha visto y valorado. Para cada tema, un nombre y de $ASKED a $MOST títulos del 1 al %d, el que mejor encaje primero; ninguno de «Elegidas para ti» y ninguno en dos temas.
  El nombre, en español de España, de tú si le habla, y de 15 a 40 caracteres: evocador pero honesto, que diga un plan, un tono o un momento y no solo un género, del estilo de «Thrillers que no te dejan respirar», «Para una noche de lluvia» o «Comedias para desconectar», sin copiarlos.
  Todo lo que diga el nombre tiene que ser cierto para cada uno de sus títulos según los datos que te damos: si dice series, películas, anime, un género, una década, clásicas o recientes, que lo sean todos. Lo comprobamos: un título que no encaje se quita, y un tema que se quede con menos de $LEAST se descarta. Si sus títulos no comparten un género, que el nombre hable de lo que sí compartan.
  No digas cuánto duran, si son cortas o largas, ni cuántos capítulos o temporadas tienen: no lo sabes.
  Son títulos que no ha visto: que el nombre no diga que los vio ni que le gustaron («que viste», «que te encantaron»).
  En el nombre, ni títulos ni personas ni lugares ni premios, y nada de «obra maestra», «joya», «imprescindible» ni «lo mejor».
  Si ha visto anime, uno de los temas puede ser de anime."""
    private const val AVOID = "  Nombres de días anteriores, que no debes repetir: %s."

    /** The themes' part of the daily request's tasks, [last] titles offered. */
    fun task(last: Int, avoid: List<String>): String {
        val text = TASK.format(last)
        val names = avoid.filter { it.isNotBlank() }
        return if (names.isEmpty()) text else text + "\n" + AVOID.format(names.joinToString(", ") { "«$it»" })
    }

    /** The answer's "temas": [{"nombre": text, "titulos": [1..last]}], [COUNT] at most. */
    fun schema(last: Int): JSONObject = JSONObject().put("type", "array").put("maxItems", COUNT)
        .put("items", JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("nombre", JSONObject().put("type", "string"))
                .put("titulos", JSONObject().put("type", "array").put("maxItems", MOST)
                    .put("items", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", maxOf(1, last)))))
            .put("required", JSONArray().put("nombre").put("titulos")))
}
