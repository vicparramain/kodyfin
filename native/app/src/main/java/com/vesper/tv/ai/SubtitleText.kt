package com.vesper.tv.ai

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** A cue on screen from [start] to [end] (seconds, to the millisecond), its text in lines ("\n"). */
data class Cue(val start: Double, val end: Double, val text: String)

/**
 * A text subtitle track of a media source as Jellyfin lists it. [index]: the server's (the route's);
 * [language]: two letters (TrackRules.language), null when neither its code nor its title says.
 */
data class TextTrack(
    val index: Int,
    val language: String?,
    val codec: String,
    val title: String = "",
    val forced: Boolean = false,
    val impaired: Boolean = false,
    val default: Boolean = false,
)

/**
 * The dialogue of a title from its subtitles (Kodyfin's kodyfin.subtitletext, kept): which text track
 * to read, how to ask the server for it, and its cues as plain lines. Pure: the tests run it.
 */
object SubtitleText {
    /** Codecs as ffprobe names them, and Jellyfin reports them. */
    val TEXT_CODECS = setOf("subrip", "srt", "ass", "ssa", "webvtt", "vtt", "mov_text", "text", "ttml", "smi", "sami",
        "microdvd", "subviewer", "jacosub", "realtext", "pjs", "mpl2", "vplayer", "stl")
    val IMAGE_CODECS = setOf("pgssub", "hdmv_pgs_subtitle", "pgs", "dvdsub", "dvd_subtitle", "vobsub", "dvbsub",
        "dvb_subtitle", "xsub", "dvb_teletext")

    /**
     * A full track has at least this many cues, or this many a minute of the title: fewer are only the
     * signs on screen, in a track the file does not flag as forced (measured on the friend's server).
     */
    const val FULL_MIN = 20
    const val FULL_PER_MINUTE = 1.5

    /** The household's reading order: Spanish, then English, then any other language, then one unknown. */
    val LANGUAGES: List<String?> = listOf("es", "en")

    private val IMPAIRED = setOf("sdh", "cc", "hoh", "sordos")
    private val TITLE_WORDS = Regex("\\p{L}+")

    /** Whether a stream holds text: its own flag when the server gives one, else its codec. */
    fun isText(codec: String?, textFlag: Boolean?): Boolean {
        val name = codec.orEmpty().lowercase()
        if (name in IMAGE_CODECS) return false
        return textFlag ?: (name in TEXT_CODECS)
    }

    /** A track for the deaf by its flag or its title's words. */
    fun impaired(flag: Boolean?, title: String?): Boolean =
        flag == true || TITLE_WORDS.findAll(title.orEmpty()).any { it.value.lowercase() in IMPAIRED }

    /**
     * The tracks to read, best first: Spanish, then English, then any other language, then those whose
     * language is unknown; never a forced one (signs only); within a language the plain one before one
     * for the deaf, the file's default first among equals.
     */
    fun ranked(tracks: List<TextTrack>): List<TextTrack> =
        tracks.filter { !it.forced }.sortedWith(compareBy<TextTrack>(
            { track -> LANGUAGES.indexOf(track.language).takeIf { it >= 0 } ?: if (track.language != null) LANGUAGES.size else LANGUAGES.size + 1 },
            { it.impaired },
            { !it.default },
        ))

    /** Whether cues are a title's dialogue, not only the signs on screen ([minutes]: its length, 0 unknown). */
    fun full(cues: List<Cue>, minutes: Double): Boolean = cues.size >= maxOf(FULL_MIN.toDouble(), FULL_PER_MINUTE * minutes)

    /** How to ask the server for a track: ASS and SSA as they are (their styles tell signs apart), the rest as SRT. */
    fun fetchFormat(track: TextTrack): String = if (track.codec.lowercase() in setOf("ass", "ssa")) "ass" else "srt"

    /** The index of the first cue that ends after [position] (seconds): the one on screen, or the next to come; the count past the last. */
    fun indexAt(cues: List<Cue>, position: Double): Int {
        var low = 0
        var high = cues.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (cues[middle].end <= position) low = middle + 1 else high = middle
        }
        return low
    }

    /** Common words of the languages a track of unknown language may be in here (Kodyfin's), two-letter codes. */
    private val STOPWORDS: Map<String, Set<String>> = mapOf(
        "es" to "que de no el la y a en lo los las un una por qué es se con para pero yo eso está esto muy ya " +
            "sí aquí ahora tengo vamos bien hay nada usted también cómo dónde porque señor gracias quiero " +
            "puedo estoy eres soy sé bueno siempre nunca algo todo del al le me te mi tu su",
        "en" to "the you i to and it of that is what this we don't i'm it's your have be are know for on do " +
            "not with he was can just get all my me so there here right well oh yeah go come like want " +
            "now out up if think she they but him her will about how who why where got good",
        "ca" to "que de no el la i en els les un una per és amb això aquí ara tinc molt doncs perquè gràcies " +
            "senyor vull puc estic ets sóc també com on res tot del al em et meu teu seu som són",
        "gl" to "que de non o a e en os as un unha por é con para pero eu iso isto moi xa si aquí agora teño " +
            "imos ben hai nada vostede tamén como onde porque señor grazas quero podo estou es son sei " +
            "bo sempre nunca algo todo do da ao me te meu",
        "pt" to "que de não o a e em os as um uma por é com para mas eu isso isto muito já sim aqui agora " +
            "tenho vamos bem há nada você também como onde porque senhor obrigado quero posso estou " +
            "sou sei bom sempre nunca algo tudo do da ao me te meu",
        "fr" to "que de ne pas le la et en les un une pour est c'est avec mais je ça ici maintenant très oui " +
            "non bien rien vous aussi comment où parce merci veux peux suis es sais bon toujours jamais " +
            "quelque tout du au me te mon ton son",
        "it" to "che di non il la e in lo gli le un una per è con ma io questo qui adesso molto già sì bene " +
            "niente lei anche come dove perché signore grazie voglio posso sono sei so buono sempre mai " +
            "qualcosa tutto del al mi ti mio tuo suo",
        "de" to "der die das und ist nicht ich du er sie es wir ihr was wie wo warum ein eine zu mit auf für " +
            "aber ja nein hier jetzt sehr gut nichts auch danke bin bist kann will weiß immer nie etwas " +
            "alles mein dein sein",
        "eu" to "eta da ez bai zer hau hori ni zu gu bat dago egin naiz zara duzu nire zure baina orain hemen " +
            "oso ondo ezer eskerrik asko nahi dut daki beti inoiz",
    ).mapValues { (_, words) -> words.split(" ").toSet() }
    private val TOKENS = Regex("""\p{L}+(?:'\p{L}+)?""")

    /**
     * The language cues read in, two letters, or null when none stands out (too little text, or a language
     * this does not know: Japanese, Korean...). A track of unknown language that reads in Spanish is shown as
     * it is (the AI subtitles).
     */
    fun detectLanguage(cues: List<Cue>, sample: Int = 400): String? {
        val words = cues.take(sample).flatMap { cue -> TOKENS.findAll(cue.text).map { it.value.lowercase() }.toList() }
        if (words.size < 30) return null
        val scores = STOPWORDS.map { (language, set) -> words.count { it in set }.toDouble() / words.size to language }
            .sortedByDescending { it.first }
        val (best, language) = scores[0]
        val second = scores[1].first
        if (best < 0.15 || best < second * 1.25) return null
        return language
    }

    // ----- parsing --------------------------------------------------------------------------------------

    private const val TIME = """(?:(\d+):)?(\d{1,2}):(\d{1,2})(?:[,.](\d{1,3}))?"""
    private val TIMING = Regex("""^\s*$TIME\s*-->\s*$TIME""")
    private val ASS_TIME = Regex("""^\s*(\d+):(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?\s*$""")
    private val TAGS = Regex("<[^>]*>")
    private val OVERRIDES = Regex("""\{[^}]*\}""")
    private val SPACES = Regex("[ \\t\\u00a0\\u2000-\\u200b\\u202f]+")
    private val INVISIBLE = Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]")
    private val VTT_BLOCK = Regex("""^(WEBVTT|NOTE|STYLE|REGION)(\s|$)""")

    private fun ms(hours: String, minutes: String, seconds: String, fraction: String): Long {
        val part = fraction.ifEmpty { "0" }.padEnd(3, '0').take(3)
        return (((hours.toLongOrNull() ?: 0L) * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1000 + part.toLong()
    }

    /**
     * A subtitle's text as plain lines: tags ({\an8}, <i>, <font>) and entities gone, \N a new line,
     * spaces evened, empty lines dropped.
     */
    fun clean(text: String, ass: Boolean = false): String {
        var found = text.replace("\\N", "\n").replace("\\h", " ")
        found = found.replace("\\n", if (ass) " " else "\n")
        found = OVERRIDES.replace(found, "")
        if (!ass) found = Entities.unescape(TAGS.replace(found, ""))
        found = INVISIBLE.replace(found, "")
        return found.replace("\r", "").split("\n").map { SPACES.replace(it, " ").trim() }.filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /** Cues in order, empty ones out, and the same text twice at once (an ASS track's layers) made one. */
    private fun tidy(found: List<Triple<Long, Long, String>>): List<Cue> {
        val sorted = found.filter { it.third.isNotEmpty() && it.second > it.first }.sortedWith(compareBy({ it.first }, { it.second }))
        val kept = mutableListOf<Triple<Long, Long, String>>()
        for ((start, end, text) in sorted) {
            val same = (kept.lastIndex downTo maxOf(0, kept.size - 3)).firstOrNull { kept[it].third == text && start <= kept[it].second }
            if (same != null) {
                kept[same] = Triple(kept[same].first, maxOf(kept[same].second, end), text)
                continue
            }
            kept += Triple(start, end, text)
        }
        return kept.map { Cue(it.first / 1000.0, it.second / 1000.0, it.third) }
    }

    /**
     * SRT or WebVTT: each timing line and the lines under it, until the next timing line. The line just
     * above a timing line is that cue's name, not text, when it is a number (SRT's) or a block of its own
     * (a WebVTT cue's id). WebVTT's header and its NOTE, STYLE and REGION blocks are left out.
     */
    fun parseSrt(text: String): List<Cue> {
        val found = mutableListOf<Triple<Long, Long, MutableList<String>>>()
        var current: Triple<Long, Long, MutableList<String>>? = null
        var block = mutableListOf<String>()
        var afterBlank = false
        var skipping = false
        for (line in text.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
            val stripped = line.trim()
            val match = TIMING.find(stripped)
            if (match != null) {
                current?.let { cue ->
                    val last = block.lastOrNull()
                    val named = last != null && cue.third.isNotEmpty() && cue.third.last() == last
                    if (named && (last!!.all(Char::isDigit) || (afterBlank && block.size == 1))) cue.third.removeAt(cue.third.lastIndex)
                    found += cue
                }
                val g = match.groupValues
                current = Triple(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), mutableListOf())
                block = mutableListOf()
                afterBlank = false
                skipping = false
                continue
            }
            if (stripped.isEmpty()) {
                block = mutableListOf()
                afterBlank = true
                skipping = false
                continue
            }
            if (block.isEmpty() && VTT_BLOCK.containsMatchIn(stripped)) skipping = true
            block += stripped
            if (!skipping) current?.third?.add(stripped)
        }
        current?.let { found += it }
        return tidy(found.map { Triple(it.first, it.second, clean(it.third.joinToString("\n"))) })
    }

    /** ASS styles of what is not dialogue: signs, typesetting, karaoke, song titles, credits. */
    private val SIGN_STYLES = Regex("""sign|typeset|^ts\b|\bts$|note|karaoke|\bkara|romaji|kanji|lyric|song|insert|credit|""" +
        """staff|logo|eyecatch|^op\b|^ed\b|^op[\W_\d]|^ed[\W_\d]|\btitle""", RegexOption.IGNORE_CASE)
    private val DRAWING = Regex("""\\p[1-9]""")
    private val KARAOKE = Regex("""\\[kK][fo]?\d""")
    private val PLACED = Regex("""\\(?:pos|move)\s*\(""")
    private val ASS_FIELDS = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")

    /**
     * ASS or SSA: the Dialogue lines of [Events] by its Format line, without what is not said: drawings,
     * karaoke, lines with an Effect, lines in styles named as signs, songs or credits, and lines placed on
     * the picture in any style but the one most lines use.
     */
    fun parseAss(text: String): List<Cue> {
        var events = false
        var fields: List<String>? = null
        val rows = mutableListOf<Map<String, String>>()
        for (raw in text.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
            val line = raw.trim()
            if (line.startsWith("[")) {
                events = line.lowercase() == "[events]"
                continue
            }
            if (!events) continue
            if (line.lowercase().startsWith("format:")) {
                fields = line.substringAfter(":").split(",").map { it.trim().lowercase() }
                continue
            }
            if (!line.lowercase().startsWith("dialogue:")) continue
            val names = fields ?: ASS_FIELDS
            val values = line.substringAfter(":").split(",", limit = names.size)
            if (values.size < names.size) continue
            rows += names.zip(values).associate { (name, value) -> name to if (name == "text") value else value.trim() }
        }
        val counts = LinkedHashMap<String, Int>()
        for (row in rows) counts.merge(row["style"].orEmpty(), 1, Int::plus)
        val main = counts.maxByOrNull { it.value }?.key.orEmpty()
        val found = mutableListOf<Triple<Long, Long, String>>()
        for (row in rows) {
            val start = ASS_TIME.find(row["start"].orEmpty())
            val end = ASS_TIME.find(row["end"].orEmpty())
            val body = row["text"].orEmpty()
            val style = row["style"].orEmpty()
            if (start == null || end == null || row["effect"].orEmpty().isNotEmpty()) continue
            if (DRAWING.containsMatchIn(body) || KARAOKE.containsMatchIn(body)) continue
            if (style != main && (SIGN_STYLES.containsMatchIn(style) || PLACED.containsMatchIn(body))) continue
            val a = start.groupValues
            val b = end.groupValues
            found += Triple(ms(a[1], a[2], a[3], a[4]), ms(b[1], b[2], b[3], b[4]), clean(body, ass = true))
        }
        return tidy(found)
    }

    /** "ass", "vtt" or "srt": what the text is. */
    fun sniff(text: String): String {
        val head = text.trimStart('\ufeff', ' ', '\t', '\r', '\n').take(2000)
        if (head.startsWith("[Script Info]") || Regex("^\\[Events]", RegexOption.MULTILINE).containsMatchIn(head) ||
            "\nDialogue:" in head) return "ass"
        return if (head.startsWith("WEBVTT")) "vtt" else "srt"
    }

    /** The cues of a subtitle text ([format]: "srt", "vtt", "ass" or "ssa"; null: seen from the text). */
    fun parse(text: String, format: String? = null): List<Cue> =
        if ((format ?: sniff(text)).lowercase() in setOf("ass", "ssa")) parseAss(text) else parseSrt(text)

    /** A subtitle file's bytes as text: UTF-8 (the server's), UTF-16 with its mark, else Windows' Western codepage. */
    fun decode(data: ByteArray): String {
        if (data.size >= 2 && ((data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte()) ||
                (data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte()))) return String(data, Charsets.UTF_16)
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString().removePrefix("\ufeff")
        } catch (e: CharacterCodingException) {
            String(data, Charset.forName("windows-1252"))
        }
    }
}
