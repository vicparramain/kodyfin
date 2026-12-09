package com.vesper.tv.player

import java.util.Locale

/**
 * A track as the player's panel names it and the subtitle rule reads it: what Media3's Format says,
 * kept plain so the tests make their own. [language] is Media3's code (already two letters where one
 * exists: "es", "ja", "es-419"), [label] the file's own title for it ("Castellano [Forzado]").
 */
data class TrackInfo(
    val language: String?,
    val label: String?,
    val channels: Int = 0,
    val mime: String? = null,
    val forcedFlag: Boolean = false,
)

/**
 * The words a track's name takes, from the strings (Spanish on the TV): [captions] names a channel's closed captions
 * when nothing says their language, and [captionsNote] goes under those the stream never declared.
 */
data class TrackWords(
    val mono: String,
    val stereo: String,
    val forced: String,
    val forcedNote: String,
    val full: String,
    val unknown: String,
    val captions: String,
    val captionsNote: String,
)

/** A row of the Audio y subtítulos panel: its name and, under it, a smaller line. */
data class TrackName(val name: String, val note: String? = null)

/**
 * The player's tracks by language (Kodyfin's kodyfin.tracks, kept): many files carry no language code
 * on a track, only a title ("español", "1.[Eng].srt", "Forzados Castellano"), so a title's words count
 * too; a track of only the signs on screen is a forced one by its flag or its title, and never the
 * subtitles of a film in another language.
 */
object TrackRules {
    /** The household's language: the subtitles' and the one whose audio needs none. */
    const val HOUSEHOLD = "es"

    private val FORCED_WORDS = Regex("forzad|forced|signs|carteles|letreros", RegexOption.IGNORE_CASE)
    private val WORDS = listOf(
        "es" to "castellano|español|espanol|spanish|latino|latam|spa|esp",
        "en" to "english|inglés|ingles|eng",
        "ja" to "japanese|japonés|japones|jpn|jap",
        "fr" to "français|francais|french|francés|frances|fre|fra",
        "de" to "deutsch|german|alemán|aleman|ger|deu",
        "it" to "italiano|italian|ita",
        "pt" to "português|portugues|portuguese",
        "ca" to "català|catala|catalan|catalán",
        "ko" to "korean|coreano|kor",
        "zh" to "chinese|chino|mandarin|cantonese|zho",
    ).map { (code, words) -> code to whole(words) }

    /**
     * What a title may hold that says nothing more than the language: its plain names and a file's
     * extension. A variant ("Castellano", "Latino") and anything else is worth its line.
     */
    private val PLAIN = whole("español|espanol|spanish|spa|esp|english|inglés|ingles|eng|japanese|japonés|japones|jpn|jap|" +
        "français|francais|french|francés|frances|fre|fra|deutsch|german|alemán|aleman|ger|deu|italiano|italian|ita|" +
        "português|portugues|portuguese|català|catala|catalan|catalán|korean|coreano|kor|chinese|chino|zho|" +
        "srt|ass|ssa|sup|pgs|vobsub|sub|subs|subtitles|subtítulos|subtitulos|audio|track|pista")

    private fun whole(words: String) = Regex("(?<![\\p{L}])($words)(?![\\p{L}])", RegexOption.IGNORE_CASE)

    /** Three-letter codes to two (ISO 639-2 to 639-1), for a code Media3 left long. */
    private val SHORT: Map<String, String> by lazy {
        Locale.getISOLanguages().associateBy { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrDefault(it) } +
            mapOf("fre" to "fr", "ger" to "de", "chi" to "zh", "dut" to "nl", "gre" to "el", "per" to "fa", "cze" to "cs")
    }

    fun forced(track: TrackInfo) = track.forcedFlag || FORCED_WORDS.containsMatchIn(track.label.orEmpty())

    /** Closed captions carried in the picture's stream (a channel's CEA-608 or 708), not a subtitle file's lines. */
    fun captions(track: TrackInfo) = track.mime?.lowercase(Locale.ROOT) in CAPTIONS

    private val CAPTIONS = setOf("application/cea-608", "application/cea-708", "application/x-mp4-cea-608")

    /**
     * Whether Audio y subtítulos has anything to choose among [audios] sounds and [texts] subtitles: another sound, or
     * subtitles to put on. A channel with one sound and none opens no panel (En directo's Right only shows its strip).
     */
    fun offersChoice(audios: Int, texts: Int) = audios > 1 || texts > 0

    /** The track's language, two letters: its code, else its title's words; null when neither says. */
    fun language(track: TrackInfo): String? {
        val code = track.language?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
            ?.takeIf { it.length in 2..3 && it !in UNDETERMINED }
        if (code != null) return if (code.length == 3) SHORT[code] ?: code else code
        val label = track.label ?: return null
        return WORDS.firstOrNull { (_, words) -> words.containsMatchIn(label) }?.first
    }

    private val UNDETERMINED = setOf("und", "mul", "zxx", "mis", "qaa")

    /** A language's name in [locale], capitalised as a row starts: "Japonés". */
    fun languageName(code: String?, locale: Locale, words: TrackWords): String {
        if (code == null) return words.unknown
        val name = Locale.forLanguageTag(code).getDisplayLanguage(locale).takeIf { it.isNotEmpty() && it != code }
            ?: return code.uppercase(locale)
        return name.replaceFirstChar { it.titlecase(locale) }
    }

    /** "Español · 5.1 · Dolby Digital+": the language, the channels, the format. */
    fun audioName(track: TrackInfo, locale: Locale, words: TrackWords): TrackName {
        val channels = when (track.channels) {
            0 -> null
            1 -> words.mono
            2 -> words.stereo
            3 -> "2.1"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${track.channels - 1}.1"
        }
        val parts = listOfNotNull(languageName(language(track), locale, words), channels, format(track.mime))
        return TrackName(parts.joinToString(" · "), extra(track, locale, words))
    }

    /**
     * A subtitle row: "Español (forzados)" over what it holds; a full track beside a forced one of its
     * language is "Español completos"; the file's title under it when it says more than the language.
     * A channel's closed captions are "Español (CC)", or "Subtítulos (CC)" when nothing says their
     * language; those its stream never declared (Media3 supposes them in any HLS stream of MPEG-TS pieces
     * that names none) say under them that they show if the channel sends them.
     */
    fun subtitleName(track: TrackInfo, all: List<TrackInfo>, locale: Locale, words: TrackWords): TrackName {
        val code = language(track)
        if (captions(track)) {
            val name = if (code != null) languageName(code, locale, words) else words.captions
            return TrackName("$name (CC)", words.captionsNote.takeIf { code == null && track.label.isNullOrBlank() })
        }
        val name = languageName(code, locale, words)
        if (forced(track)) return TrackName("$name ${words.forced}", words.forcedNote)
        val besideForced = code != null && all.any { it !== track && forced(it) && language(it) == code }
        return TrackName(if (besideForced) "$name ${words.full}" else name, extra(track, locale, words))
    }

    /** The file's title for a track when it is more than its language's name ("Latino", "SDH"). */
    private fun extra(track: TrackInfo, locale: Locale, words: TrackWords): String? {
        val label = track.label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val name = languageName(language(track), locale, words)
        if (label.equals(name, ignoreCase = true)) return null
        // A title that only names the language again ("Spanish", "jpn", "1.[Eng].srt") says nothing more
        val rest = PLAIN.replace(label, "").replace(Regex("[\\p{P}\\p{S}\\s\\d]+"), "")
        return label.takeIf { rest.isNotEmpty() }
    }

    /** The sound's format as its maker names it. */
    fun format(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
        "audio/ac3" -> "Dolby Digital"
        "audio/eac3" -> "Dolby Digital+"
        "audio/eac3-joc" -> "Dolby Atmos"
        "audio/ac4" -> "Dolby AC-4"
        "audio/true-hd" -> "Dolby TrueHD"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        "audio/vnd.dts.hd;profile=lbr" -> "DTS Express"
        "audio/vnd.dts.uhd;profile=p2" -> "DTS:X"
        "audio/mp4a-latm", "audio/aac" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/flac" -> "FLAC"
        "audio/mpeg" -> "MP3"
        "audio/vorbis" -> "Vorbis"
        "audio/raw" -> "PCM"
        else -> null
    }

    /**
     * Subtitles that set themselves (Kodyfin's rule, the household's): Spanish when the audio is in another
     * language (a full track before a forced one), and with Spanish audio only the forced ones, the signs
     * and other languages on screen. An audio track of no known language counts as another. The index in
     * [texts], or null for none.
     */
    fun subtitleFor(audio: TrackInfo?, texts: List<TrackInfo>): Int? {
        val ours = texts.indices.filter { language(texts[it]) == HOUSEHOLD }
        val forcedOnes = ours.filter { forced(texts[it]) }
        return if (audio != null && language(audio) == HOUSEHOLD) forcedOnes.firstOrNull()
        else ours.firstOrNull { it !in forcedOnes } ?: forcedOnes.firstOrNull()
    }

    /**
     * Ajustes' Subtítulos: the rule; Solo forzados (the Spanish forced ones, else the audio language's);
     * Español siempre (a full Spanish track, else the forced one); Ninguno. The index in [texts], or null.
     */
    fun subtitleFor(mode: SubtitleMode, audio: TrackInfo?, texts: List<TrackInfo>): Int? {
        val forcedOnes = texts.indices.filter { forced(texts[it]) }
        return when (mode) {
            SubtitleMode.RULE -> subtitleFor(audio, texts)
            SubtitleMode.FORCED -> forcedOnes.firstOrNull { language(texts[it]) == HOUSEHOLD }
                ?: audio?.let { language(it) }?.let { heard -> forcedOnes.firstOrNull { language(texts[it]) == heard } }
            SubtitleMode.ALWAYS -> texts.indices.filter { language(texts[it]) == HOUSEHOLD }.let { ours ->
                ours.firstOrNull { it !in forcedOnes } ?: ours.firstOrNull()
            }
            SubtitleMode.NONE -> null
        }
    }

    /** What an audio track holds besides the film: a commentary, or a description for the blind. */
    private val ASIDE = whole("comentarios?|commentary|commentaries|audiodescripci[oó]n|descripci[oó]n|description|described|ad")

    /**
     * Ajustes' Audio: the first track in [language] that is not a commentary or a description (else the first
     * in it); null for Original, or when the file has none in it, and the file's own plays.
     */
    fun audioFor(language: String?, audios: List<TrackInfo>): Int? {
        if (language == null) return null
        val heard = audios.indices.filter { language(audios[it]) == language }
        return heard.firstOrNull { !ASIDE.containsMatchIn(audios[it].label.orEmpty()) } ?: heard.firstOrNull()
    }
}
