package com.vesper.tv.ai

import com.vesper.tv.jellyfin.Kind
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The reasons Gemini writes for Elegidas para ti and the carousel's picks, checked against what was sent
 * before they show (Kodyfin's kodyfin.reasons, on what Vesper sends: a title's name, year, kind, genres and
 * rating, and the household's history with their ratings). A reason may link the title to one watched that
 * shares a genre with it, or give its rating; it names no one, no place, no length, no award, nothing the
 * data does not hold, and speaks in the singular. A reason that fails gives way to a safe one made of the
 * data, and the forms vary along a row ([settle]).
 */
object Reasons {
    /** Characters a reason keeps at most: one line over the hero's logo. */
    const val LIMIT = 70
    /** Reasons of a row that may name the same watched title. */
    const val SAME_TITLE = 2

    private val BANNED = Regex("""servidor|catalogo|candidat|\blista\b|\bnumero\b""")
    private val PAIRS = mapOf('"' to '"', '“' to '”', '«' to '»', '\'' to '\'')
    private val SPACES = Regex("""\s+""")
    private val ENGLISH_QUOTES = Regex("""["“]([^"“”«»]{2,60})["”]""")
    internal val QUOTED = Regex("""«([^«»]+)»""")

    /**
     * A reason as it may show: one line, no quotes around it nor a full stop after it, titles in «», its
     * first letter in capitals; "" when it holds a banned word or brackets, nothing is left, or it is longer
     * than [limit] (a reason cut loses its point).
     */
    fun clean(raw: String?, limit: Int = LIMIT): String {
        var text = withoutFullStop(raw.orEmpty().split(SPACES).filter { it.isNotEmpty() }.joinToString(" "))
        if (text.length >= 2) {
            val open = text.first()
            val close = PAIRS[open]
            if (close != null && text.last() == close) {
                val count = text.count { it == open } + if (close != open) text.count { it == close } else 0
                if (count == 2) text = text.substring(1, text.length - 1).trim()  // the whole reason in quotes
            }
        }
        text = ENGLISH_QUOTES.replace(text) { "«" + it.groupValues[1] + "»" }
        text = text.trim(' ', '"', '\'', '“', '”')
        if (text.count { it == '«' } != text.count { it == '»' }) text = text.trim('«', '»', ' ')
        text = withoutFullStop(text)
        if (text.isEmpty() || BANNED.containsMatchIn(Plain.of(text)) || text.length > limit || '[' in text || ']' in text) return ""
        return text.replaceFirstChar { it.uppercase() }
    }

    /** [text] without the full stop it ends in (an ellipsis stays). */
    internal fun withoutFullStop(text: String): String {
        var kept = text
        while (kept.endsWith(".") && !kept.endsWith("...")) kept = kept.dropLast(1).trimEnd()
        return kept
    }

    // ----- what may be said, in plain words -----

    /** What was watched, said of a title: in the singular, and the plural Kodyfin spoke in once ("se viste de" is no watching). */
    internal val WATCHED = Regex("""\b(visteis|vistes|habeis visto|has visto|(?<!\bse )viste(?! de\b)|(?:os|te) (?:gusto|encanto|gustaron|encantaron|ha gustado|ha encantado|han gustado|han encantado)|tras ver|despues de ver|igual que)\b""")
    internal val LOVED = Regex("""\b(?:os|te) (?:encanto|encantaron|ha encantado|han encantado)\b""")
    internal val LIKED = Regex("""\b(?:os|te) (?:gusto|gustaron|ha gustado|han gustado)\b""")
    /** How the viewer lived a title: not Vesper's to say (the past only: "te atrapará" is a promise). */
    private val FELT = Regex("""\b(?:os|te) (engancho|engancharon|flipo|fliparon|chiflo|chiflaron|fascino|fascinaron|atrapo|atraparon|emociono|emocionaron|conquisto|conquistaron|marco|marcaron|dejo|dejaron|hizo|hicieron|asusto|asustaron|divirtio|divirtieron|sorprendio|sorprendieron|enamoro|enamoraron|volo|volaron|entusiasmo|entusiasmaron|encandilo|encandilaron)\b|\b(disfrutasteis|adorasteis|flipasteis|llorasteis|reisteis|gozasteis|devorasteis|amasteis|odiasteis|sufristeis|temblasteis|alucinasteis|vibrasteis|saltasteis|gritasteis|disfrutaste|adoraste|flipaste|lloraste|reiste|gozaste|devoraste|amaste|odiaste|sufriste|temblaste|alucinaste|vibraste|saltaste|gritaste)\b""")
    internal val AWARDS = Regex("""\b(oscar|oscars|goya|goyas|emmy|emmys|globos? de oro|cannes|berlinale|sundance|premios?|premiad[ao]s?|galardon\w*|nominad[ao]s?|nominaciones?|la critica|los criticos|criticos|aclamad[ao]s?|rotten|taquiller[ao]s?|de culto|obras? maestras?|joyas?|imprescindibles?|lo mejor|top)\b""")
    private val SUPERLATIVE = Regex("""\b(?:la|el|las|los)\s+(?:mas|mejor|mejores)\s+(\w+)""")
    private val SEQUEL = Regex("""\b(secuela|precuela|continuacion|spin ?off|entrega|segunda parte|tercera parte|universo de|mundo de)\b""")
    /** Who made it or is in it: Vesper sends no one's name, so a reason names no one and no role. */
    private val ROLES = Regex("""\b(dirige|dirigida|dirigido|dirigidas|dirigidos|director|directora|directores|directoras|direccion|realizador|realizadora|cineasta|de la mano de|creada|creado|creador|creadora|creadores|creadoras|showrunner|actor|actriz|actores|actrices|protagonista|protagonistas|protagoniza|protagonizada|protagonizado|reparto|interpreta|interpretada|guionista|guion|productor|productora|productores|autor|autora|novela|libro|basad[ao])\b""")
    /** Where it is from or set: nothing sent says it. */
    internal val PLACES_IN = Regex("""\b(espanol|espanola|espanoles|espanolas|mexican[oa]s?|argentin[oa]s?|colombian[oa]s?|chilen[oa]s?|peruan[oa]s?|venezolan[oa]s?|cuban[oa]s?|uruguay[oa]s?|frances|francesa|franceses|francesas|aleman|alemana|alemanes|alemanas|italian[oa]s?|britanic[oa]s?|ingles|inglesa|ingleses|inglesas|escoces|escocesa|escoceses|escocesas|irlandes|irlandesa|irlandeses|irlandesas|danes|danesa|daneses|danesas|suec[oa]s?|noruego|noruegos|noruegas|finlandes|finlandesa|finlandeses|finlandesas|islandes|islandesa|islandeses|islandesas|nordic[oa]s?|escandinav[oa]s?|belgas?|holandes|holandesa|holandeses|holandesas|polac[oa]s?|rus[oa]s?|ucranian[oa]s?|turc[oa]s?|grieg[oa]s?|portugues|portuguesa|portugueses|portuguesas|japones|japonesa|japoneses|japonesas|nipon|nipona|nipones|niponas|corean[oa]s?|chin[oa]s?|taiwanes[ae]?s?|tailandes[ae]?s?|indi[oa]s?|hindu|bollywood|australian[oa]s?|neozelandes[ae]?s?|canadienses?|estadounidenses?|norteamerican[oa]s?|american[oa]s?|brasilen[oa]s?|latinoamerican[oa]s?|hispan[oa]s?|europe[oa]s?|asiatic[oa]s?|african[oa]s?|espana|francia|alemania|italia|inglaterra|escocia|irlanda|reino unido|mexico|argentina|colombia|chile|peru|brasil|japon|corea|china|india|rusia|suecia|noruega|dinamarca|finlandia|islandia|belgica|holanda|polonia|turquia|grecia|portugal|australia|canada|estados unidos|ee uu|eeuu|europa|asia|africa|hollywood|nueva york|londres|paris|tokio|roma|berlin|madrid|barcelona|los angeles|dorama|doramas|k ?drama|kdrama)\b""")

    internal val NUMBERS = mapOf("uno" to 1, "un" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5,
        "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13,
        "catorce" to 14, "quince" to 15, "dieciseis" to 16, "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19,
        "veinte" to 20, "veintiuno" to 21, "veintiun" to 21, "veintidos" to 22, "veintitres" to 23, "veinticuatro" to 24,
        "veinticinco" to 25, "veintiseis" to 26, "veintisiete" to 27, "veintiocho" to 28, "veintinueve" to 29,
        "treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80,
        "noventa" to 90, "cien" to 100)
    private val COUNT = "(\\d{1,4}|" + NUMBERS.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    /** How long, said in words: no length is sent, so none may be said. */
    private val LENGTHS = Regex("""\b(menos de (?:una )?hora|mas de (?:una |dos |tres )?horas?|casi (?:una |dos |tres )?horas?|(?:una |dos |tres )?horas? y (?:media|cuarto|tres cuartos|pico)|hora larga|media hora|una hora|dos horas|tres horas)\b""")
    private val MINUTES = Regex("""\b$COUNT\s*(?:minutos|min)\b""")
    private val EPISODES = Regex("""\b$COUNT\s+(?:episodios|capitulos|caps|episodio|capitulo)\b""")
    private val SEASONS = Regex("""\b(?:una sola temporada|temporada unica|una temporada|$COUNT\s+temporadas?)\b""")
    private val MINISERIES = Regex("""\bminiseries?\b""")
    private val SHORT_CLAIM = Regex("""\b(cortas?|cortos?|cortitas?|cortitos?|breves?|brevisim[ao]s?|en un rato)\b""")
    private val NOT_SHORT = Regex("""\bcorta (?:la|el) (?:respiracion|aliento)\b""")
    /** Long, said: true only of a film Buscar sent for a request that asked a long one (Wishes.asksLong). */
    private val LONG_CLAIM = Regex("""\b(largas?|largos?|larguisim[ao]s?)\b""")
    private val NOT_LONG = Regex("""\ba lo larg\w*|\blarg\w* plazo\b""")
    private val BINGE = Regex("""\b(de una sentada|en una tarde|en una noche|en un finde|en un fin de semana)\b""")
    private val DECADES = mapOf("cincuenta" to 1950, "sesenta" to 1960, "setenta" to 1970, "ochenta" to 1980, "noventa" to 1990)
    private val ERAS = mapOf("sesenter" to 1960, "setenter" to 1970, "ochenter" to 1980, "noventer" to 1990, "dosmiler" to 2000)
    private val DECADE = Regex("""\b(?:anos|decada de los|los)\s+(?:anos\s+)?(20|30|40|50|60|70|80|90|cincuenta|sesenta|setenta|ochenta|noventa)\b""")
    private val ERA = Regex("""\b(sesenter|setenter|ochenter|noventer|dosmiler)\w*""")
    private val YEAR = Regex("""\b(1[89]\d\d|20\d\d)\b""")
    private val DECIMAL = Regex("""\b(\d{1,2})[,.](\d)\b""")
    private val WHOLE_RATINGS = listOf(Regex("""\b(\d{1,2})\s*(?:/\s*10\s*)?(?:en|de)\s+tmdb\b"""),
        Regex("""\bnota\s+(?:de\s+)?(?:un\s+)?(\d{1,2})\b"""), Regex("""\bun\s+(\d{1,2})\b(?=.*\btmdb\b)"""))
    private val NOT_LINE = Regex("""[^\p{L}\p{N}_,./]+""")
    private val NUMBER_WORDS = Regex("""\b\d+\b|\b[a-z]+\b""")

    private val GENRE_WORDS = ("terror horror miedo comedia comedias drama dramas dramatico dramatica accion aventura " +
        "aventuras misterio misterios suspense thriller thrillers crimen criminal policiaco policiaca romance romantica " +
        "romantico fantasia fantastica fantastico ciencia ficcion documental documentales animacion animada animado anime " +
        "familiar familia historia historica historico belica belico guerra musical musica western oeste").split(' ').toSet()
    /** Words that are never a hook: what any reason may say (Kodyfin's reasons.STOPWORDS, plain). */
    private val STOPWORDS = ("a al algo algun alguna alguno ante antes aqui asi aun bajo bien buen buena bueno buenas buenos cada " +
        "casi como con contra cual cuando de del desde donde dos durante e el ella ellos en entre era es esa ese eso esta " +
        "este esto estos estas fue gran grande grandes ha hace hacia han hasta hay la las le les lo los mas me mi mismo misma " +
        "mucha mucho muchas muchos muy nada ni no nos o os otra otro otras otros para pero poco por porque pues que quien se " +
        "sea ser si sin sobre solo su sus tal tambien tan tanto te tiene tienen todo toda todos todas tras tu tus un una uno " +
        "unos unas va vais van vez y ya vuestro vuestra vuestros vuestras vosotros vosotras juntos juntas pareja tuyo tuya " +
        "tuyos tuyas ti ver veis visteis vereis mirar disfrutar disfrutad pasar pasareis dejar dejara deja hara haran haceros " +
        "tener ves viste vistes veras disfruta pasaras hacerte engancharte tienes encanta encantan encantar encantara " +
        "encantaran gusta gustan gustar gustara gustaran enganchar enganchara engancharos sorprender sorprendera sorprenderan " +
        "atrapar atrapara mantener mantendra mantendran ofrecer ofrecera peli pelis pelicula peliculas serie series miniserie " +
        "film filme cine historia historias plan planazo opcion propuesta dosis toque toques mezcla ritmo tono estilo genero " +
        "generos perfecta perfecto ideal ideales genial geniales buenisima buenisimo increible increibles brutal tremenda " +
        "tremendo potente intensa intenso intensas intensos directa directo pura puro puras puros oscura oscuro ligera ligero " +
        "entretenida entretenido divertida divertido divertidas emocionante emocionantes trepidante inquietante perturbadora " +
        "perturbador original diferente distinta distinto curiosa curioso nueva nuevo nuevas nuevos clasica clasico moderna " +
        "moderno reciente recientes noche noches tarde tardes hoy manana finde semana fin rato momento sofa manta palomitas " +
        "casa tension suspense sustos susto miedo terror risas risa humor drama accion aventura aventuras misterio romance " +
        "amor fantasia magia ciencia ficcion crimen thriller documental animacion anime familia guerra emocion emociones " +
        "adrenalina giros giro sorpresas sorpresa final principio vida mundo").split(' ').toSet()
    /** What a reason may write in capitals beyond the titles watched: holidays, the rating's site, the buttons' words. */
    internal val CAPITALS = ("tmdb me encanta gusta navidad halloween nochevieja nochebuena reyes carnaval san valentin " +
        "semana santa serie series pelicula peliculas peli pelis miniserie").split(' ').toSet() + GENRE_WORDS

    // ----- numbers said in words -----

    private val TENS = listOf("treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")
    private val UNITS = listOf("uno", "una", "un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve")
    private val YEAR_WORDS = Regex("""\b(dos mil|mil novecientos)\b((?: [a-z]+){0,3})""")
    private val HUNDREDS = Regex("""\bciento (?:(${TENS.joinToString("|")}) y (${UNITS.joinToString("|")})|(\w+))\b""")
    private val TENS_AND_UNITS = Regex("""\b(${TENS.joinToString("|")}) y (${UNITS.joinToString("|")})\b""")

    /** A folded text with its years said in words as digits: "dos mil veintitres" -> "2023", "mil novecientos ochenta y cinco" -> "1985". */
    fun yearsInDigits(text: String): String = YEAR_WORDS.replace(text) { match ->
        val base = if (match.groupValues[1] == "dos mil") 2000 else 1900
        val words = match.groupValues[2].split(' ').filter { it.isNotEmpty() }
        val first = words.getOrNull(0)
        when {
            first != null && (NUMBERS[first] ?: 0) >= 10 && words.size >= 3 && words[1] == "y" && (NUMBERS[words[2]] ?: 99) < 10 ->
                (base + NUMBERS.getValue(first) + NUMBERS.getValue(words[2])).toString() + " " + words.drop(3).joinToString(" ")
            first != null && first in NUMBERS && first != "un" && first != "una" ->
                (base + NUMBERS.getValue(first)).toString() + " " + words.drop(1).joinToString(" ")
            else -> "$base " + words.joinToString(" ")
        }
    }

    /** A folded text with its numbers said in words as digits, years too ("ciento veinte" -> "120"); single words stay. */
    fun inDigits(text: String): String {
        var said = yearsInDigits(text)
        said = HUNDREDS.replace(said) { match ->
            val (tens, unit, word) = match.destructured
            when {
                tens.isNotEmpty() -> (100 + NUMBERS.getValue(tens) + NUMBERS.getValue(unit)).toString()
                word in NUMBERS -> (100 + NUMBERS.getValue(word)).toString()
                else -> "100 $word"
            }
        }
        said = TENS_AND_UNITS.replace(said) { (NUMBERS.getValue(it.groupValues[1]) + NUMBERS.getValue(it.groupValues[2])).toString() }
        return said.replace(Regex("""\bcien\b"""), "100")
    }

    /** Every number of a folded text, as digits ("un", "una" and "uno" are articles too). */
    private fun numbersIn(text: String): List<Int> = NUMBER_WORDS.findAll(text).mapNotNull { match ->
        val word = match.value
        when {
            word.all(Char::isDigit) -> word.toIntOrNull()
            word in NUMBERS && word != "un" && word != "una" && word != "uno" -> NUMBERS[word]
            else -> null
        }
    }.toList()

    // ----- one reason -----

    /** A watched title a reason names: the history's entry (null for a title not watched), where, and its words. */
    private class Mention(val seen: AiEntry?, val start: Int, val end: Int, val words: String)

    /**
     * One reason against what was sent of its title ([entry]) and the history: [ok] is the reason to show,
     * or "" when it says what the data does not ([why]). On the way it turns to the singular, a watched
     * title loses the year the model added and goes in «», and a "te encantó" or "te gustó" the ratings do
     * not back says "viste". [kinds]: its hooks, a watched title or the rating; a reason with none goes.
     * With Buscar's [request] (Kodyfin's Check with a request): a title or a name the request says may be
     * named too, and a reason with no hook stays when it says more than genres or the request's own words.
     */
    class Check(raw: String?, private val entry: AiEntry, history: List<AiEntry>, private val request: String? = null) {
        private val history = history.filter { it.name.isNotBlank() }
        private val text = clean(raw)
        private val asked: String = Plain.of(request)
        private val askedWords: Set<String> = asked.split(' ').filter { it.isNotEmpty() }.toSet()
        val kinds = HashSet<String>()
        var why = ""
            private set

        private fun no(reason: String): Boolean {
            why = reason
            return false
        }

        fun ok(): String {
            if (text.isEmpty()) {
                why = "cleaned away"
                return ""
            }
            var said = tidy(text)
            if (said.length > LIMIT) {
                why = "too long"
                return ""
            }
            val mentions = mentions(said)
            val named = ArrayList<AiEntry>()
            for (mention in mentions) {
                val seen = mention.seen
                if (seen == null) {
                    if (request != null && Plain.of(mention.words).let { it.isNotEmpty() && Plain.hasWords(asked, it) }) continue
                    why = "a title not watched: ${mention.words}"
                    return ""
                }
                if (seen !in named) named += seen
            }
            val own = Plain.of(entry.name)
            if (own.length >= 4 && Plain.hasWords(Plain.of(said), own)) {
                why = "names its own title"
                return ""
            }
            if (!namesKnown(said, mentions)) return ""
            val bare = Plain.of(QUOTED.replace(said, " "))
            if (!watched(bare, named) || !people(bare)) return ""
            said = ratings(said, named) ?: return ""
            val after = Plain.of(QUOTED.replace(said, " "))
            if (!counts(said) || !places(after) || !praise(after) || !sequels(after, named) || !alike(named)) return ""
            if (kinds.isEmpty()) {
                if (request == null) {
                    why = "no hook"
                    return ""
                }
                // A title sent without its card: the reason must say more than its genres or the request
                val words = Plain.of(QUOTED.replace(said, " ")).split(' ')
                if (words.none { it.length >= 4 && it.any(Char::isLetter) && it !in STOPWORDS && it !in GENRE_WORDS && it !in askedWords }) {
                    why = "says no more than genres or the request"
                    return ""
                }
            }
            return said
        }

        /** The singular, a watched title without the year the model added, one written bare in «». */
        private fun tidy(raw: String): String {
            var said = Singular.of(raw)
            for (seen in history) {
                val title = Regex.escape(seen.name)
                said = Regex("""(«?$title»?)\s*(?:,\s*)?(?:de\s+|\()(?:19|20)\d\d\)?""", RegexOption.IGNORE_CASE)
                    .replace(said) { it.groupValues[1] }
            }
            for (mention in mentions(said).reversed()) {
                val seen = mention.seen ?: continue
                if (said[mention.start] != '«') said = said.substring(0, mention.start) + "«" + seen.name + "»" + said.substring(mention.end)
            }
            return said.replaceFirstChar { it.uppercase() }
        }

        /** The text's «quoted» spans, and the watched titles written bare as the history writes them (capitalised). */
        private fun mentions(said: String): List<Mention> {
            val found = ArrayList<Mention>()
            val spans = ArrayList<IntRange>()
            for (match in QUOTED.findAll(said)) {
                spans += match.range
                val name = Plain.of(match.groupValues[1])
                val seen = history.firstOrNull { Plain.of(it.name) == name }
                found += Mention(seen, match.range.first, match.range.last + 1, match.groupValues[1])
            }
            val folded = Plain.fold(said)
            if (folded.length == said.length) {  // positions hold
                for (seen in history) {
                    if (Plain.of(seen.name).length < 3) continue
                    val pattern = Regex("""(?<![\p{L}\p{N}_«])""" + Regex.escape(Plain.fold(seen.name)) + """(?![\p{L}\p{N}_»])""")
                    for (match in pattern.findAll(folded)) {
                        val start = match.range.first
                        if (spans.any { start in it }) continue
                        if (!said[start].isUpperCase() || (start == 0 && ' ' !in seen.name.trim())) continue
                        found += Mention(seen, start, match.range.last + 1, said.substring(start, match.range.last + 1))
                    }
                }
            }
            return found.sortedBy { it.start }
        }

        /** Every capitalised word but a sentence's first, outside «», is one the data holds. */
        private fun namesKnown(said: String, mentions: List<Mention>): Boolean {
            val known = HashSet(CAPITALS)
            history.forEach { known += Plain.of(it.name).split(' ') }
            if (request != null) {
                known += askedWords
                entry.premise?.let { known += Plain.of(it).split(' ') }
            }
            for (match in WORD.findAll(said)) {
                val word = match.value
                val start = match.range.first
                if (!word[0].isUpperCase() || mentions.any { start >= it.start && start < it.end }) continue
                val before = said.substring(0, start).trimEnd(' ')
                if (before.isEmpty() || before.last() in OPENERS) continue
                if (Plain.of(word).split(' ').any { it !in known }) return no("an unknown name: $word")
            }
            return true
        }

        private fun watched(bare: String, named: List<AiEntry>): Boolean {
            if (WATCHED.containsMatchIn(bare) && named.isEmpty()) return no("says watched, names nothing watched")
            if (FELT.containsMatchIn(bare)) return no("says how they lived it")
            if (named.isNotEmpty()) kinds += "watched"
            return true
        }

        private fun people(bare: String): Boolean {
            ROLES.find(bare)?.let { return no("a person or a role, none sent: ${it.value}") }
            return true
        }

        /** "te encantó" for a title rated Me encanta, "te gustó" for Me gusta or more: else "viste". Null when it likes nothing named. */
        private fun ratings(said: String, named: List<AiEntry>): String? {
            var text = said
            for ((pattern, needed) in listOf(LOVED to setOf(Said.LOVE), LIKED to setOf(Said.LOVE, Said.UP))) {
                var folded = Plain.fold(text)
                if (folded.length != text.length) {
                    if (pattern.containsMatchIn(folded)) {
                        why = "a liking it cannot place"
                        return null
                    }
                    continue
                }
                for (match in pattern.findAll(folded).toList().reversed()) {
                    val after = named.filter { Plain.fold(it.name) in folded.substring(match.range.last + 1) }
                    val before = named.filter { Plain.fold(it.name) in folded.substring(0, match.range.first) }
                    val target = after.firstOrNull() ?: before.firstOrNull()
                    if (target == null) {
                        why = "a liking of nothing watched"
                        return null
                    }
                    if (target.said !in needed) {
                        val word = if (text[match.range.first].isUpperCase()) "Viste" else "viste"
                        text = text.substring(0, match.range.first) + word + text.substring(match.range.last + 1)
                        folded = Plain.fold(text)
                    }
                }
            }
            return text
        }

        /** The rating as sent, the year, its decade: no other number, no length, episodes or seasons (none is sent). */
        private fun counts(said: String): Boolean {
            var line = " " + inDigits(QUOTED.replace(Plain.fold(said), " ")) + " "  // titles hold numbers of their own
            line = NOT_LINE.replace(line, " ")
            val sent = entry.score?.replace(',', '.')?.toDoubleOrNull()
            for (match in DECIMAL.findAll(line)) {
                val number = (match.groupValues[1] + "." + match.groupValues[2]).toDouble()
                if (sent == null || abs(sent - number) > .051) return no("a rating not sent")
                kinds += "rating"
            }
            line = DECIMAL.replace(line) { " ".repeat(it.value.length) }
            for (pattern in WHOLE_RATINGS) {
                for (match in pattern.findAll(line)) {
                    val number = match.groupValues[1].toInt()
                    if (sent == null || number !in setOf(floor(sent).toInt(), sent.roundToInt())) return no("a rating not sent")
                    kinds += "rating"
                }
                line = pattern.replace(line) { " ".repeat(it.value.length) }
            }
            if (LENGTHS.containsMatchIn(line) || MINUTES.containsMatchIn(line)) return no("a length, none sent")
            if (EPISODES.containsMatchIn(line) || SEASONS.containsMatchIn(line) || MINISERIES.containsMatchIn(line)) {
                return no("episodes or seasons, none sent")
            }
            if ((SHORT_CLAIM.containsMatchIn(line) && !NOT_SHORT.containsMatchIn(line)) || BINGE.containsMatchIn(line)) {
                return no("short, and no length sent")
            }
            if (LONG_CLAIM.containsMatchIn(NOT_LONG.replace(line, " ")) &&
                !(request != null && entry.kind == Kind.MOVIE && Wishes.asksLong(asked))) {
                return no("long, and no length sent")
            }
            for (match in YEAR.findAll(line)) {
                if (match.groupValues[1].toInt() != entry.year) return no("a year not sent")
            }
            line = YEAR.replace(line) { " ".repeat(it.value.length) }
            val decade = DECADE.find(line)
            val era = ERA.find(line)
            val start = when {
                decade != null -> DECADES[decade.groupValues[1]] ?: (1900 + decade.groupValues[1].toInt())
                era != null -> ERAS.getValue(era.groupValues[1])
                else -> null
            }
            if (decade != null) line = line.replaceRange(decade.range, " ".repeat(decade.value.length))
            if (start != null) {
                val year = entry.year ?: 0
                if (year !in start..start + 9) return no("a decade not sent")
            }
            if (numbersIn(line).isNotEmpty()) return no("a number not sent")
            return true
        }

        /** No country, nationality or city (none is sent); anime only of an anime title. */
        private fun places(bare: String): Boolean {
            PLACES_IN.find(bare)?.let { return no("a place, none sent: ${it.value}") }
            if ((Plain.hasWords(bare, "anime") || Plain.hasWords(bare, "animes")) && "Anime" !in entry.genres) return no("not anime")
            return true
        }

        /** No awards, critics, praise or superlatives. */
        private fun praise(bare: String): Boolean {
            AWARDS.find(bare)?.let { return no("awards, critics or praise: ${it.value}") }
            if (SUPERLATIVE.containsMatchIn(bare)) return no("a superlative")
            return true
        }

        /** "La secuela de «X»" only of a title whose name begins as X's does. */
        private fun sequels(bare: String, named: List<AiEntry>): Boolean {
            if (named.isEmpty() || !SEQUEL.containsMatchIn(bare)) return true
            val own = Plain.of(entry.name).split(' ')
            for (seen in named) {
                val theirs = Plain.of(seen.name).split(' ')
                if ((own.size >= 2 && own.take(2) == theirs.take(2)) || (own[0] == theirs[0] && own[0].length >= 6)) return true
            }
            return no("a saga not sent")
        }

        /** A watched title named is like this one, a genre in common, and was not rated No me gusta. */
        private fun alike(named: List<AiEntry>): Boolean {
            for (seen in named) {
                if (seen.said == Said.DOWN) return no("a title they disliked: ${seen.name}")
                if (seen.genres.none { it in entry.genres }) return no("a watched title unlike it: ${seen.name}")
            }
            return true
        }
    }

    private val WORD = Regex("""[\p{L}][\p{L}\p{N}_'’-]*""")
    private const val OPENERS = ".!?¿¡:;—–(\""

    /** The reason as it may show, or "" ([Check]); with Buscar's [request], as Buscar checks it. */
    fun check(reason: String?, entry: AiEntry, history: List<AiEntry>, request: String? = null): String =
        Check(reason, entry, history, request).ok()

    // ----- the forms, and safe reasons -----

    private val SEEN_FIRST = Regex("""^(porque|si|como|tras|despues de|ya que|igual que)\b(\s+\w+){0,2}?\s+(visteis|viste|has visto|(?:os|te) (?:gusto|encanto|gustaron|encantaron)|ver)\b""")
    private val SEEN_OPENING = Regex("""^(visteis|viste|(?:os|te) (?:gusto|encanto))\b""")
    private val LINK = Regex("""\b(sale en|salia en|que dirigio|que creo|dirigio|creo)\b""")
    private val AUTHOR = Regex("""^(del|de la|de los|de las|de quien|mismo|misma)\s+(director|directora|directores|creador|creadora|creadores|guionista|dirigio)\b|^(dirige|dirigida|dirigido|creada|creado)\b""")
    private val ANOTHER = Regex("""^(otra|otro)\b""")

    /**
     * The form a reason takes, for variety: "visto" (Porque viste …, Si te gustó …), "otra" (Otra … como …),
     * "como", "nota" (the rating), the forms Kodyfin's richer data allowed, or null for one of its own.
     */
    fun pattern(reason: String): String? {
        val text = Plain.of(reason)
        return when {
            SEEN_FIRST.containsMatchIn(text) || SEEN_OPENING.containsMatchIn(text) -> "visto"
            LINK.containsMatchIn(text) -> "vinculo"
            text.startsWith("con ") -> "con"
            AUTHOR.containsMatchIn(text) -> "autor"
            ANOTHER.containsMatchIn(text) -> "otra"
            " como " in " $text " -> "como"
            "tmdb" in text.split(' ') -> "nota"
            else -> null
        }
    }

    /** The hooks a form is made of: a reason of that form with another hook says more than the form. */
    private val FORM_KINDS = mapOf("visto" to setOf("watched"), "vinculo" to setOf("watched"), "con" to setOf("watched"),
        "autor" to setOf("watched"), "como" to setOf("watched"), "otra" to emptySet(), "nota" to setOf("rating"))

    /** How many reasons of a row of [count] may take one form: a third, two at least. */
    fun quota(count: Int): Int = max(2, ceil(count / 3.0).toInt())

    /** A genre as a friend names more of it ("Más risas, como en «X»"). */
    private val NOUNS = mapOf("Terror" to "terror", "Suspense" to "suspense", "Misterio" to "misterio", "Comedia" to "risas",
        "Drama" to "drama", "Acción" to "acción", "Aventura" to "aventuras", "Ciencia ficción" to "ciencia ficción",
        "Fantasía" to "fantasía", "Romance" to "romance", "Crimen" to "intriga", "Animación" to "animación",
        "Anime" to "anime", "Familia" to "cine familiar", "Historia" to "historia", "Bélica" to "cine bélico",
        "Western" to "western", "Música" to "música")

    /**
     * Reasons made of the data, each true by [check], the likeliest first: a watched title that shares the
     * title's first genre ("Más suspense, como en «X»"), its rating when it is 7 or more.
     */
    fun safe(entry: AiEntry, history: List<AiEntry>): List<Pair<String?, String>> {
        val found = ArrayList<Pair<String?, String>>()
        val lead = entry.genres.firstOrNull()
        val noun = lead?.let { NOUNS[it] }
        val like = history.firstOrNull { seen -> lead != null && lead in seen.genres && seen.said != Said.DOWN && seen.name.isNotBlank() }
        if (like != null) {
            when {
                lead == "Documental" -> "otra" to "Otro documental, como «${like.name}»"
                noun != null -> "como" to "Más $noun, como en «${like.name}»"
                else -> null
            }?.let { found += it }
        }
        val score = entry.score
        if (score != null && (entry.rating ?: 0f) >= 7f) {
            found += "nota" to (if (noun != null) noun.replaceFirstChar { it.uppercase() } + " con un $score en TMDb" else "Un $score en TMDb")
        }
        return found.filter { (_, text) -> check(text, entry, history).isNotEmpty() }
    }

    /**
     * A row's reasons ([pairs], each title with what the model wrote), each checked and the forms varied:
     * no form in more than [quota] of them (one that says more than its form stays), no watched title in
     * more than [SAME_TITLE], none said twice. A reason that fails gives way to a safe one of the form least
     * used yet; with none left, a true reason of a form used up stays rather than none; "" when the data
     * holds nothing to say.
     */
    fun settle(pairs: List<Pair<AiEntry, String>>, history: List<AiEntry>, count: Int? = null): List<Pair<AiEntry, String>> {
        val limit = quota(count ?: pairs.size)
        val used = HashMap<String, Int>()
        val named = HashMap<String, Int>()
        val said = HashSet<String>()
        val kept = ArrayList<Pair<AiEntry, String>>()
        fun watchedIn(text: String) = history.filter { it.name.isNotBlank() && "«${it.name}»" in text }.map { it.name }
        fun new(text: String) = Plain.of(text) !in said
        fun roomFor(text: String) = watchedIn(text).none { (named[it] ?: 0) >= SAME_TITLE }
        fun free(text: String): Boolean {
            val form = pattern(text)
            return new(text) && !(form != null && (used[form] ?: 0) >= limit) && roomFor(text)
        }
        fun rich(check: Check, text: String): Boolean {
            val form = pattern(text) ?: return false
            return new(text) && (check.kinds - FORM_KINDS[form].orEmpty()).isNotEmpty() && roomFor(text)
        }
        for ((entry, reason) in pairs) {
            val checked = Check(reason, entry, history)
            val truth = if (reason.isNotEmpty()) checked.ok() else ""
            var good = if (truth.isNotEmpty() && (free(truth) || rich(checked, truth))) truth else ""
            if (good.isEmpty()) {
                val safe = safe(entry, history)
                val options = safe.withIndex().filter { free(it.value.second) }
                    .map { Triple(it.value.first?.let { form -> used[form] ?: 0 } ?: 0, it.index, it.value.second) }
                good = options.minWithOrNull(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })?.third
                    ?: truth.takeIf { it.isNotEmpty() && new(it) }
                    ?: safe.firstOrNull { new(it.second) }?.second
                    ?: ""
            }
            if (good.isNotEmpty()) {
                pattern(good)?.let { used[it] = (used[it] ?: 0) + 1 }
                watchedIn(good).forEach { named[it] = (named[it] ?: 0) + 1 }
                said += Plain.of(good)
            }
            kept += entry to good
        }
        return kept
    }
}
