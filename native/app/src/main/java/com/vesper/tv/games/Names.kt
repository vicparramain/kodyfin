package com.vesper.tv.games

/**
 * Games' names as Kodyfin tidied them (kodyfin.games): a title from a file's or a dump's name, its tags in
 * brackets (regions, languages, revisions), which version stands for a game, and what tells the others apart.
 */
object Names {
    private val TAG = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val TAG_TEXT = Regex("""[(\[]([^)\]]*)[)\]]""")
    val DISC = Regex("""\s*\((?:Disc|Disk|CD)\s*(\d+)(?:\s*of\s*\d+)?\)""", RegexOption.IGNORE_CASE)
    private val ARTICLES = listOf("The", "A", "An", "El", "La", "Los", "Las", "Le", "Les", "L'", "Der", "Die", "Das", "Il",
        "Lo", "Gli", "Un", "Una", "Une", "Ein", "Eine", "Os", "As")
    private val ARTICLE = Regex("^(.*?),\\s*(" + ARTICLES.joinToString("|") { Regex.escape(it) } + ")$", RegexOption.IGNORE_CASE)
    private val DASHES = Regex("""\s+-\s+""")
    private val SPACES = Regex("""\s+""")

    /** A file's extension, lower case; PICO-8's carts keep their double one (.p8.png). */
    fun extension(name: String): String {
        val lower = name.lowercase()
        if (lower.endsWith(".p8.png")) return ".p8.png"
        val dot = lower.lastIndexOf('.')
        return if (dot <= 0 || dot < lower.lastIndexOf('/')) "" else lower.substring(dot)
    }

    fun stem(name: String): String {
        val ext = extension(name)
        return if (ext.isEmpty()) name else name.substring(0, name.length - ext.length)
    }

    /**
     * A title as a person writes it from a file's or a dump's name: no tags in brackets, no underscores,
     * No-Intro's moved articles and subtitles put back ("Legend of Zelda, The - A Link to the Past (Europe)"
     * is "The Legend of Zelda: A Link to the Past"), an arcade set's other names dropped.
     */
    fun clean(text: String): String {
        val bare = TAG.replace(text.replace('_', ' '), "").split(" / ").first()
        val parts = DASHES.split(bare).mapNotNull { piece ->
            val part = piece.trim().replace(SPACES, " ").trim(' ', '-')
            if (part.isEmpty()) return@mapNotNull null
            val moved = ARTICLE.matchEntire(part)
            if (moved != null) {
                val article = moved.groupValues[2]
                article + (if (article.endsWith("'")) "" else " ") + moved.groupValues[1]
            } else part
        }
        val title = parts.joinToString(": ")
        return if (title.isEmpty()) bare.trim() else title.replaceFirstChar { it.uppercaseChar() }
    }

    /** A game's title from its file's name: its tags and its disc number aside. */
    fun titleOf(fileName: String): String = clean(DISC.replace(stem(fileName), "")).ifEmpty { fileName }

    fun tags(name: String): List<String> = TAG_TEXT.findAll(name).map { it.groupValues[1].trim() }.toList()

    // Regions by how the household is served best: Spain's or Europe's first, then the USA's, then Japan's
    private val REGION_RANKS = mapOf("spain" to 0, "es" to 0, "s" to 0, "europe" to 1, "world" to 1, "e" to 1, "w" to 1,
        "ue" to 1, "jue" to 1, "eu" to 1, "usa" to 2, "us" to 2, "u" to 2, "ju" to 2, "japan" to 3, "j" to 3, "jp" to 3)
    private val OTHER_REGIONS = setOf("germany", "france", "italy", "brazil", "korea", "china", "asia", "australia", "canada",
        "netherlands", "sweden", "russia", "taiwan", "hong kong", "scandinavia", "portugal", "g", "f", "i", "k", "b", "c",
        "a", "nl", "sw", "unk")
    private val FLAWS = setOf("beta", "proto", "prototype", "demo", "sample", "pirate", "hack", "unl", "aftermarket",
        "kiosk", "program", "alt", "bootleg", "test")
    private val BAD_FLAGS = Regex("""^[bhtoafp]\d*\b""", RegexOption.IGNORE_CASE)
    private val REVISION = Regex("""^(?:rev|v)\s*\.?\s*([0-9a-z.]+)$""")

    /**
     * How good a version is to stand for its game, lower first (Kodyfin's preference): no beta, prototype,
     * hack or bad dump; Spain's or Europe's, then the USA's, then Japan's; Spanish among its languages; a good
     * dump's [!]; the latest revision; the shorter name.
     */
    fun preference(name: String): Preference {
        var flaws = 0
        var revision = 0.0
        var spanish = false
        var good = false
        val regions = mutableListOf<Int>()
        for (tag in tags(name)) {
            val lowered = tag.lowercase()
            if (BAD_FLAGS.containsMatchIn(lowered) && lowered.length < 6) {
                flaws++
                continue
            }
            if (lowered == "!") {
                good = true
                continue
            }
            for (token in lowered.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                val first = token.split(' ').first()
                when {
                    token in REGION_RANKS -> regions += REGION_RANKS.getValue(token)
                    first in REGION_RANKS -> regions += REGION_RANKS.getValue(first)
                    token in OTHER_REGIONS || first in OTHER_REGIONS -> regions += 4
                }
                if (token in FLAWS || first in FLAWS) flaws++
                if (first == "es") spanish = true
                REVISION.matchEntire(token)?.let { found ->
                    val value = found.groupValues[1]
                    val number = if (value.first().isDigit()) value.toDoubleOrNull() else (value.first() - 'a' + 1).toDouble()
                    if (number != null) revision = maxOf(revision, number)
                }
            }
        }
        val region = if (regions.isEmpty()) 1.5 else regions.min().toDouble()
        return Preference(flaws, region - if (spanish) 0.5 else 0.0, if (good) -1 else 0, -revision, name.length)
    }

    /** What tells a version from its game's others: its tags (its disc's aside), or its file's name. */
    fun variantLabel(name: String): String {
        val kept = tags(name).filter { !DISC.matches("($it)") }
        return if (kept.isEmpty()) stem(name) else kept.joinToString(", ")
    }

    // ----- Spanish titles' accents ------------------------------------------------------------------------

    /** A brand's own spelling, which No-Intro's plain names leave out: always given back. */
    private val BRANDS = mapOf("pokemon" to "pokémon")
    /** Words only Spanish writes so: given back wherever they are, and a title holding one is Spanish. */
    private val SPANISH_ONLY = mapOf("edicion" to "edición", "mision" to "misión", "accion" to "acción",
        "coleccion" to "colección", "pelicula" to "película")
    /** Words other languages write so too (English's and French's Version, Portuguese's rubi, Catalan's futbol): given back only in a Spanish title. */
    private val SPANISH = mapOf("version" to "versión", "rubi" to "rubí", "futbol" to "fútbol")
    private val WORD = Regex("[A-Za-z]+")
    /** The languages No-Intro tags a dump with ("(En,Fr,De,Es,It)"), as told apart from its regions and flags. */
    private val LANGUAGE_CODES = setOf("en", "ja", "fr", "de", "es", "it", "nl", "pt", "sv", "no", "da", "fi", "zh", "ko", "pl",
        "ru", "ca", "eu", "gl", "el", "cs", "hu", "tr", "ar", "he", "hr", "sk", "sl", "sr", "ro", "bg", "uk", "et", "lv", "lt",
        "is", "ga", "cy", "id", "ms", "th", "vi", "hi")
    private val SPANISH_REGIONS = setOf("spain", "s", "mexico", "argentina", "latin america")

    /**
     * A title with the accents No-Intro's plain names leave out (Juegos showed "Pokemon: Edicion Verde Hoja"): a brand's
     * always (Pokémon); a Spanish word of a short list only in a Spanish title, one whose tags in [name] say so (its
     * languages Spanish and not English; Spain's or Latin America's with no languages told) or that holds a word only
     * Spanish writes so (Edicion). An English title keeps its words ("Emerald Version"), a French one too ("Version Rubis").
     * Whole words only, so "Versionado" stays.
     */
    fun accented(title: String, name: String): String {
        val words = WORD.findAll(title).map { it.value.lowercase() }.toList()
        if (words.none { it in BRANDS || it in SPANISH_ONLY || it in SPANISH }) return title
        val spanish = words.any { it in SPANISH_ONLY } || spanishTags(name)
        return WORD.replace(title) { match ->
            val plain = match.value.lowercase()
            val accents = BRANDS[plain] ?: SPANISH_ONLY[plain] ?: SPANISH[plain]?.takeIf { spanish }
            if (accents == null) match.value else sameCase(match.value, accents)
        }
    }

    /** Whether a name's tags say it is Spanish: its languages Spanish and not English; or, none told, its region Spanish. */
    private fun spanishTags(name: String): Boolean {
        var region = false
        var languages: List<String>? = null
        for (tag in tags(name)) {
            val tokens = tag.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            if (tokens.all { it in LANGUAGE_CODES }) languages = tokens
            else if (tokens.any { it in SPANISH_REGIONS }) region = true
        }
        val told = languages ?: return region
        return "es" in told && "en" !in told
    }

    /** [accents] with [original]'s capitals, letter by letter (the two are as long). */
    private fun sameCase(original: String, accents: String): String = buildString(accents.length) {
        accents.forEachIndexed { index, char -> append(if (original.getOrNull(index)?.isUpperCase() == true) char.uppercaseChar() else char) }
    }
}

/** [Names.preference]'s ranks, compared in order. */
data class Preference(val flaws: Int, val region: Double, val good: Int, val revision: Double, val length: Int) :
    Comparable<Preference> {
    override fun compareTo(other: Preference): Int = compareValuesBy(this, other, { it.flaws }, { it.region }, { it.good },
        { it.revision }, { it.length })
}
