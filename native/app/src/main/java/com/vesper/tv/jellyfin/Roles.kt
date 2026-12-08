package com.vesper.tv.jellyfin

import java.text.Normalizer
import java.util.Locale

/**
 * What a cast member's role says (Kodyfin's kodyfin.roles). Jellyfin and TMDb give roles in English for most
 * titles: a character's name ("Columbus", "Woody (voice)"), or what someone does on a show of their own
 * ("Self - Host", "Himself", "Narrator (voice)"). ¿Quién es este? finds characters by their names.
 */
object Roles {
    /** Notes in brackets: those that say it is a voice role, and those that say nothing worth keeping. */
    private val NOTE = Regex("""\s*\(([^()]*)\)""")
    private val VOICE_NOTES = setOf("voice", "voices", "singing voice", "speaking voice", "v o", "vo", "voz")
    private val EMPTY_NOTES = setOf("uncredited", "archive footage", "archival footage", "credit only", "unconfirmed",
        "rumored", "rumoured", "scenes deleted", "sin acreditar", "imagenes de archivo")
    private val EMPTY_NOTE_STARTS = listOf("segment ", "as ", "episode ", "episodes ")
    /** Parts of a role: "Self - Host", "Himself / Narrator". */
    private val PARTS = Regex("""\s+[-–—/|]\s+""")
    /** Appearing as oneself. */
    private val SELF = setOf("self", "themselves", "themself", "yourself", "himself", "herself", "el mismo", "ella misma",
        "si mismo", "si misma")
    /** What someone does on a show, in TMDb's words and the Spanish ones it may give. */
    private val FUNCTIONS = setOf("host", "presenter", "presentador", "presentadora", "co host", "cohost", "co presenter",
        "narrator", "the narrator", "narration", "storyteller", "narrador", "narradora", "voice", "voices", "voz",
        "additional voices", "additional voice", "voces adicionales", "judge", "jurado", "contestant", "concursante",
        "various", "various characters", "various roles")
    /** Taking part in someone else's show. */
    private val LEFT_OUT = setOf("guest", "special guest", "musical guest", "guest star", "panelist", "panellist",
        "interviewee", "participant", "audience member", "uncredited", "invitado", "invitada")
    private val MARKS = Regex("""\p{Mn}+""")
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val SPACES = Regex("""\s+""")

    /** "Él mismo" -> "el mismo", "Co-Host" -> "co host": no case, accents or punctuation. */
    private fun plain(text: String): String =
        MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT)
            .split(NOT_WORD).filter { it.isNotEmpty() }.joinToString(" ")

    /** The role without the notes that say nothing (a voice note included). */
    private fun clean(raw: String): String {
        val text = NOTE.replace(raw.trim()) { match ->
            val key = plain(match.groupValues[1])
            if (key in VOICE_NOTES || key.isEmpty() || key in EMPTY_NOTES || EMPTY_NOTE_STARTS.any { key.startsWith(it) }) ""
            else match.value
        }
        return text.split(SPACES).filter { it.isNotEmpty() }.joinToString(" ").trim(' ', '-', '–', '—', '/', ',', ';', ':')
    }

    /** The character a role names, without its notes ("Woody (voice)" -> "Woody"); "" when it names none. */
    fun characterName(raw: String?): String {
        val role = clean(raw ?: return "")
        if (role.isEmpty()) return ""
        val parts = role.split(PARTS).filter { it.isNotEmpty() }
        if (plain(parts.first()) in SELF) return ""
        val whole = plain(role)
        if (whole in FUNCTIONS || whole in LEFT_OUT) return ""
        return role
    }
}
