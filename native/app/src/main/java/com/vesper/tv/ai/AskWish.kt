package com.vesper.tv.ai

import com.vesper.tv.jellyfin.Kind

/**
 * What a request typed or said in Buscar wants, read here to choose the titles sent with it (Kodyfin's
 * ai.read_wish): [kinds] films, series or both; [genres] by [Genres]' names; [like] the key of a title named
 * after "como" ("una serie como …"), whose genres count as wanted; [years]; [short] a short one ("cortito");
 * [kids] for children (the children's libraries come in, which otherwise stay out); [words] the stems of
 * its other words, so a title named so comes first ("navideño" finds "Navidad"); [minutes] the longest a
 * film or a series' episode may run, when the request says so ("de menos de una hora"), and [least] the
 * shortest ("de más de dos horas"); [long] a long one ("una peli larga": a film of AskPool.LONG_FILM or more;
 * of a series it says nothing of its episodes). Nothing of it goes to Google: only the request does.
 */
data class Wish(
    val kinds: Set<Kind> = BOTH,
    val genres: List<String> = emptyList(),
    val like: String? = null,
    val years: IntRange? = null,
    val short: Boolean = false,
    val kids: Boolean = false,
    val words: List<String> = emptyList(),
    val minutes: Int? = null,
    val least: Int? = null,
    val long: Boolean = false,
) {
    companion object {
        val BOTH = setOf(Kind.MOVIE, Kind.SERIES)
    }
}

/** Reads a request as a [Wish], on its plain words ([Plain.of]): no case, no accents. */
object Wishes {
    /** The household's words for a genre; a word ending in "*" matches as a start ("miedo*" matches miedosa). */
    private val GENRE_WORDS: List<Pair<List<String>, List<String>>> = listOf(
        listOf("miedo", "terror", "susto*", "asust*", "horror", "escalofri*", "zombi*", "fantasma*") to listOf("Terror"),
        listOf("reir", "risa*", "comedia*", "divertid*", "gracios*", "humor") to listOf("Comedia"),
        listOf("romantic*", "romance", "amor", "enamora*") to listOf("Romance"),
        listOf("accion", "tiros", "peleas", "explosiones") to listOf("Acción"),
        listOf("aventura*") to listOf("Aventura"),
        listOf("ciencia ficcion", "sci fi", "scifi", "espacio", "espacial", "futur*", "extraterrestre*", "alien*",
            "robot*") to listOf("Ciencia ficción"),
        listOf("fantasia", "fantastic*", "magia", "magic*", "dragon*", "hechic*") to listOf("Fantasía"),
        listOf("misterio*", "intriga", "detective*", "enigma*") to listOf("Misterio"),
        listOf("suspense", "thriller", "tension", "angustia") to listOf("Suspense"),
        listOf("crimen*", "policiac*", "policia*", "mafia*", "gangster*", "atraco*") to listOf("Crimen"),
        listOf("drama*", "llorar", "emotiv*", "emocionante*", "lagrima*") to listOf("Drama"),
        listOf("documental*") to listOf("Documental"),
        listOf("animacion", "dibujos", "animad*") to listOf("Animación"),
        // The library files anime under a genre of its own too (Genres keeps "Anime")
        listOf("anime", "animes") to listOf("Animación", "Anime"),
        listOf("familia*", "familiar*", "ninos", "ninas", "crios", "infantil*", "peques") to listOf("Familia"),
        listOf("guerra*", "belic*", "soldado*") to listOf("Bélica"),
        listOf("historic*", "historia real", "epoca") to listOf("Historia"),
        listOf("musica*", "musical*", "canciones", "conciertos") to listOf("Música"),
        listOf("western*", "vaquer*", "oeste") to listOf("Western"),
        // Light: what is neither dense nor heavy, most often a comedy ("algo ligero")
        listOf("ligero", "ligera", "ligeros", "ligeras", "ligerit*", "desenfadad*", "para desconectar") to listOf("Comedia"),
    )
    private val SERIES_WORDS = listOf("serie", "series", "miniserie*", "temporada*", "capitulo*", "episodio*")
    private val MOVIE_WORDS = listOf("peli", "pelis", "pelicula*", "film*", "largometraje*", "peliculon*")
    private val SHORT_WORDS = listOf("corta", "corto", "cortita", "cortito", "cortitas", "cortitos", "rapida", "rapidita",
        "breve", "poco tiempo")
    private val LONG_WORDS = listOf("larga", "largas", "largo", "largos", "larguita", "larguitas", "larguito", "larguitos",
        "larguisima", "larguisimas", "larguisimo", "larguisimos")
    /**
     * Words of a length that ask for none, or for the other: "no muy larga", "ni muy corta", "a lo largo de", "un fin de
     * semana largo", "a largo plazo"; and "una hora larga", a length said ([leastIn]).
     */
    private val NOT_LENGTH = Regex("""\b(?:(?:no|ni|nada)\s+(?:muy\s+|tan\s+|demasiado\s+)?(?:larg|cort)\w*|a lo larg\w*|""" +
        """(?:fin de semana|finde|puente)\s+larg\w*|larg\w*\s+plazo|horas?\s+larg\w*)""")
    private val DECADES = mapOf("cincuenta" to 1950, "sesenta" to 1960, "setenta" to 1970, "ochenta" to 1980, "noventa" to 1990)
    private val ERAS = mapOf("sesenter" to 1960, "setenter" to 1970, "ochenter" to 1980, "noventer" to 1990)
    private val OLD_WORDS = listOf("clasic*", "antigu*", "de siempre")
    private val NEW_WORDS = listOf("reciente*", "nueva*", "nuevo*", "actual*", "estreno*", "de este ano", "ultim*")
    private val KIDS_WORDS = listOf("ninos", "ninas", "nino", "nina", "crios", "infantil*", "peques", "pequenos", "chavales")
    private val DECADE = Regex("""\b(?:los|anos|decada de los)\s+(?:anos\s+)?(50|60|70|80|90|cincuenta|sesenta|setenta|ochenta|noventa)\b""")
    private val ERA = Regex("""\b(sesenter|setenter|ochenter|noventer)\w*""")
    private val LIKE = Regex("""\b(?:como|parecid[oa]s? a|del estilo de|tipo)\s+(.+)$""")

    /** A request's other words name what titles are called by their first [STEM] letters, words of [STEM] or more. */
    const val STEM = 5
    private val COMMON_WORDS = ("pelicula peliculas serie series quiero tenga tengan sobre donde parecida parecido parecidas " +
        "parecidos estilo juntos juntas tarde noche esta ahora bueno buena buenas buenos mucho mucha poder verla verlo " +
        "algun alguna alguno madre padre familia pareja amigos cortito cortita largo larga despues antes nueva nuevo " +
        "antigua antiguo clasica clasico reciente temporada capitulo capitulos episodio episodios hayamos hemos visto " +
        "vista vistos vistas veamos apetece menos minimo maximo").split(' ').toSet()
    private val NAMED = GENRE_WORDS.flatMap { (words, _) -> words.map { it.removeSuffix("*") } }.filter { it.length >= 4 }

    // ----- a length the request sets -----

    private val DURATIONS = listOf("tres cuartos de hora" to 45, "una hora y media" to 90, "una hora y cuarto" to 75,
        "hora y media" to 90, "hora y cuarto" to 75, "media hora" to 30, "una hora" to 60, "1 hora" to 60, "dos horas" to 120,
        "2 horas" to 120, "tres horas" to 180, "3 horas" to 180)
    private val UNDER = listOf("menos de", "como mucho", "como maximo", "maximo", "no mas de", "que no pase de",
        "que no pasen de", "hasta")
    private val UNDER_AFTER = listOf("como mucho", "como maximo", "maximo", "o menos", "a lo sumo", "como tope")
    private val LEAST_BEFORE = listOf("mas de", "mas que", "minimo", "al menos", "por lo menos")
    private val LEAST_AFTER = listOf("o mas", "como minimo", "minimo", "por lo menos", "al menos", "como poco", "larga", "largas")
    private val DURATION = Regex("""(?:\b(""" + UNDER.joinToString("|") { Regex.escape(it) } + """)\s+)?\b(""" +
        DURATIONS.joinToString("|") { Regex.escape(it.first) } + """|(\d{2,3})\s*min(?:uto)?s?)\b""")

    /**
     * The longest a title may run for a request (plain text) that says so, in minutes: "de menos de una hora"
     * 60, "hora y media como mucho" 90; said loosely a tenth more ("algo de media hora" 33); null when it
     * names no length, or only a least ("más de una hora", "dos horas o más").
     */
    fun minutesIn(text: String): Int? {
        for (match in DURATION.findAll(text)) {
            if (least(text, match)) continue
            val minutes = minutesOf(match)
            val bounded = match.groupValues[1].isNotEmpty() ||
                UNDER_AFTER.any { text.substring(match.range.last + 1).trimStart().startsWith(it) }
            return if (bounded) minutes else minutes + minutes / 10
        }
        return null
    }

    /**
     * The shortest a title may run for a request (plain text) that says so, in minutes: "de más de dos horas" 120,
     * "hora y media como mínimo" 90, "dos horas largas" 120; null when it names no length, or only a most.
     */
    fun leastIn(text: String): Int? {
        for (match in DURATION.findAll(text)) {
            if (match.groupValues[1].isEmpty() && least(text, match)) return minutesOf(match)
        }
        return null
    }

    /**
     * Whether plain [text] asks for a long one: "una peli larga", "de más de dos horas" (its films all run
     * AskPool.LONG_FILM or more, so a reason may call them long).
     */
    fun asksLong(text: String): Boolean {
        val lengths = NOT_LENGTH.replace(text, " ")
        return has(lengths, LONG_WORDS) && !has(lengths, SHORT_WORDS) || (leastIn(text) ?: 0) >= AskPool.LONG_FILM
    }

    /** Whether a length found in [text] is a least: "más de" before it, "o más" or "como mínimo" after it. */
    private fun least(text: String, match: MatchResult): Boolean {
        if (match.groupValues[1].isNotEmpty()) return false
        val before = text.substring(0, match.range.first).trimEnd()
        val after = text.substring(match.range.last + 1).trimStart()
        return LEAST_BEFORE.any { before.endsWith(it) } ||
            LEAST_AFTER.any { after.startsWith(it) } && !after.startsWith("o mas o menos")
    }

    private fun minutesOf(match: MatchResult): Int =
        match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt() ?: DURATIONS.first { it.first == match.groupValues[2] }.second

    // ----- the whole request -----

    /** Whether plain [text] has one of [words], whole, or as a start where a word ends in "*". */
    internal fun has(text: String, words: List<String>): Boolean = words.any { word ->
        if (word.endsWith("*")) Regex("""\b""" + Regex.escape(word.dropLast(1))).containsMatchIn(text)
        else Regex("""\b""" + Regex.escape(word) + """\b""").containsMatchIn(text)
    }

    /**
     * What [request] says it wants. [names]: plain title names to their keys, for "como <title>" (the longest
     * run of words after it that names one); [year]: this year, for "reciente" and "clásico".
     */
    fun read(request: String, names: Map<String, String> = emptyMap(), year: Int): Wish {
        val text = Plain.of(request)
        val series = has(text, SERIES_WORDS)
        val movies = has(text, MOVIE_WORDS)
        val kinds = when {
            series && !movies -> setOf(Kind.SERIES)
            movies && !series -> setOf(Kind.MOVIE)
            else -> Wish.BOTH
        }
        val genres = ArrayList<String>()
        for ((words, wanted) in GENRE_WORDS) if (has(text, words)) wanted.forEach { if (it !in genres) genres += it }
        val liked = LIKE.find(text)
        var like: String? = null
        if (liked != null && names.isNotEmpty()) {
            val words = liked.groupValues[1].split(' ')
            for (end in words.size downTo 1) {
                like = names[words.take(end).joinToString(" ")]
                if (like != null) break
            }
        }
        val decade = DECADE.find(text)
        val era = ERA.find(text)
        val years = when {
            decade != null -> (DECADES[decade.groupValues[1]] ?: (1900 + decade.groupValues[1].toInt())).let { it..it + 9 }
            era != null -> ERAS.getValue(era.groupValues[1]).let { it..it + 9 }
            has(text, OLD_WORDS) -> 1900..year - 30
            has(text, NEW_WORDS) -> year - 3..year + 1
            else -> null
        }
        var stems = DURATION.replace(text, " ").split(' ').filter { word ->
            word.length >= STEM && word !in COMMON_WORDS && word !in LONG_WORDS && !Reasons.PLACES_IN.matches(word) &&
                NAMED.none { word.startsWith(it) }
        }.map { it.take(STEM) }.distinct().sorted()
        if (like != null) stems = stems.filter { it !in liked!!.groupValues[1] }  // the words that named it say nothing more
        // A length's words, but those that ask for none; one short and long at once asks for neither
        val lengths = NOT_LENGTH.replace(text, " ")
        val short = has(lengths, SHORT_WORDS)
        val long = has(lengths, LONG_WORDS)
        return Wish(kinds, genres, like, years, short && !long, has(text, KIDS_WORDS), stems, minutesIn(text), leastIn(text),
            long && !short)
    }
}
