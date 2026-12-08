package com.vesper.tv.ai

import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Roles

/**
 * Someone of the cast the dialogue names before the moment: [person] as [character], the forms the subtitles
 * use ([said]), how much and how lately ([score]: more, and later, is more) and the last time, in seconds into
 * the title ([last]).
 */
data class Named(val person: Person, val character: String, val said: List<String>, val score: Double, val last: Double)

/** Who the dialogue names before the moment, the most named first, and the seconds it looked back over. */
data class Around(val named: List<Named>, val window: Double)

/**
 * ¿Quién es este? (docs/redesign: QuienEsEste; Kodyfin's kodyfin.xray): the characters whose names the
 * subtitles say in the minutes before the moment, matched to the title's cast by the character's name
 * (Jellyfin's People: the character in Role). Nothing said after the moment counts, and nothing is asked of
 * anyone: what shows is the cast's own names and photos, and when the dialogue named them.
 */
object Xray {
    /** Seconds before the moment in which a name counts... */
    const val WINDOW = 300.0
    /** ...or these, when the first names fewer than two characters. */
    const val WIDER = 600.0
    /** Characters at most: the panel's rows. */
    const val SHOWN = 4
    private const val MIN_LETTERS = 3
    private val WORD = Regex("""\p{L}+""")
    /**
     * Words of a role that are no one's name: titles, kin, trades and the rest of an unnamed part ("Guard 2",
     * "Young Arya", "Dr. Ruiz", "Woman in Bar"), in English (most roles) and Spanish, plain.
     */
    private val NOT_NAMES = (
        "the of and with from for in on at to as an his her their its man men woman women girl girls boy boys guy " +
        "kid kids child children baby old young little big older younger elder junior senior first second third " +
        "voice voices narrator himself herself self themselves guest host extra extras uncredited various " +
        "mr mrs ms miss mister sir madam madame lady lord dame master mistress dr doctor nurse professor teacher " +
        "student officer police policeman policewoman cop detective inspector agent guard guards soldier soldiers " +
        "captain sergeant lieutenant general colonel major commander chief king queen prince princess duke duchess " +
        "emperor priest father mother mom mum dad brother sister son daughter uncle aunt grandma grandpa grandmother " +
        "grandfather wife husband boyfriend girlfriend friend friends neighbor neighbour boss worker waiter waitress " +
        "bartender driver reporter journalist clerk customer patient prisoner thug henchman passenger pilot " +
        // Where an unnamed part is ("Woman in Bar", "Man at Party")
        "bar pub club party street store shop office hospital school restaurant train bus car house hotel park church " +
        "el la los las del de y con en al un una senor senora senorita don dona padre madre hermano hermana hijo " +
        "hija tio tia abuelo abuela esposa esposo marido mujer hombre chico chica nino nina joven viejo vieja amigo " +
        "amiga vecino vecina jefe jefa policia agente guardia soldado camarero camarera medico medica doctora " +
        "enfermero enfermera profesor profesora capitan sargento teniente rey reina principe princesa conductor " +
        "periodista cura monja voz narrador narradora presentador presentadora invitado invitada " +
        "calle tienda oficina escuela restaurante tren autobus coche casa hotel parque iglesia fiesta"
        ).split(" ").filter { it.isNotEmpty() }.toSet()
    /** What may stand before a sentence's first word, and what ends the one before it. */
    private const val OPENERS = " \t\"'«“‘¿¡-—–"
    private const val ENDS = ".!?…:\n"

    /**
     * The plain words of a character's name that may stand for them in the dialogue: capitalised, of three
     * letters or more, and no title, kin or trade ("Dr. Elena Ruiz" -> elena, ruiz).
     */
    fun nameWords(character: String?): List<String> {
        val found = mutableListOf<String>()
        for (match in WORD.findAll(character.orEmpty())) {
            val word = match.value
            val key = Recap.plain(word)
            if (word.first().isUpperCase() && key.length >= MIN_LETTERS && key !in NOT_NAMES && key !in found) found += key
        }
        return found
    }

    /** Someone of the cast with a character whose name can be found, by [words]. */
    class Entry(val person: Person, val character: String, val words: List<String>)

    /**
     * The cast with a character's name that can be found, in the server's order (the billing). A word two
     * characters share (a family name) stands for neither of them.
     */
    fun cast(people: List<Person>): List<Entry> {
        val entries = people.mapNotNull { person ->
            if (person.name.isBlank()) return@mapNotNull null
            val character = Roles.characterName(person.role)
            val words = nameWords(character)
            if (character.isNotEmpty() && words.isNotEmpty()) Entry(person, character, words) else null
        }
        val owners = HashMap<String, MutableSet<Int>>()
        entries.forEachIndexed { place, entry -> entry.words.forEach { owners.getOrPut(it) { mutableSetOf() } += place } }
        return entries.mapNotNull { entry ->
            val own = entry.words.filter { owners.getValue(it).size == 1 }
            if (own.isEmpty()) null else Entry(entry.person, entry.character, own)
        }
    }

    /** Whether the word at [start] opens a sentence or a line: capitalised there whatever it is. */
    private fun sentenceStart(text: String, start: Int): Boolean {
        val before = text.substring(0, start).trimEnd { it in OPENERS }
        return before.isEmpty() || before.last() in ENDS
    }

    /**
     * The plain words written in lower case somewhere in the dialogue up to [end]: a name that is also a word
     * ("Rosa", "Mar", "Luz") counts at a sentence's start only when the text never writes it so.
     */
    private fun lowercaseWords(cues: List<Cue>, end: Double): Set<String> {
        val found = HashSet<String>()
        for (cue in cues) {
            if (cue.start >= end) break
            for (match in WORD.findAll(cue.text)) if (match.value.first().isLowerCase()) found += Recap.plain(match.value)
        }
        return found
    }

    private class Tally(var score: Double = 0.0, val forms: MutableList<String> = mutableListOf(), var last: Double = 0.0)

    /** The characters (by place in [entries]) named in the cues from [start] to [end]. */
    private fun named(cues: List<Cue>, start: Double, end: Double, entries: List<Entry>, common: Set<String>): Map<Int, Tally> {
        val owners = HashMap<String, Int>()
        entries.forEachIndexed { place, entry -> entry.words.forEach { owners[it] = place } }
        val span = maxOf(1.0, end - start)
        val named = HashMap<Int, Tally>()
        for (cue in cues) {
            if (cue.end <= start || cue.start >= end) continue
            // The latest count up to twice the first
            val weight = 1.0 + maxOf(0.0, cue.start - start) / span
            for (match in WORD.findAll(cue.text)) {
                val word = match.value
                val key = Recap.plain(word)
                val place = owners[key] ?: continue
                if (!word.first().isUpperCase()) continue
                if (key in common && sentenceStart(cue.text, match.range.first)) continue
                val tally = named.getOrPut(place) { Tally() }
                tally.score += weight
                if (word !in tally.forms) tally.forms += word
                tally.last = maxOf(tally.last, cue.start)
            }
        }
        return named
    }

    /**
     * The characters the dialogue names in the [window] before [position] (seconds), or in the [wider] one
     * when the first names fewer than two: the most named, and the most lately, first; the billing breaks a
     * tie. Nothing said after [position] counts.
     */
    fun around(cues: List<Cue>, position: Double, people: List<Person>, window: Double = WINDOW, wider: Double = WIDER,
               limit: Int = SHOWN): Around {
        val entries = cast(people)
        if (entries.isEmpty() || cues.isEmpty()) return Around(emptyList(), window)
        val common = lowercaseWords(cues, position)
        var named: Map<Int, Tally> = emptyMap()
        var looked = window
        for (span in listOf(window, wider)) {
            looked = span
            named = named(cues, maxOf(0.0, position - span), position, entries, common)
            if (named.size >= 2) break
        }
        val ranked = named.entries.sortedWith(compareBy({ -it.value.score }, { it.key }))
        return Around(ranked.take(limit).map { (place, tally) ->
            val entry = entries[place]
            Named(entry.person, entry.character, tally.forms.toList(), Math.round(tally.score * 100) / 100.0, tally.last)
        }, looked)
    }
}
