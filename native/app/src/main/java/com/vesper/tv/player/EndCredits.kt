package com.vesper.tv.player

import com.vesper.tv.ai.Cue
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import java.text.Normalizer
import kotlin.math.roundToLong

/** A stretch of playback, in ms: from [fromMs] until [untilMs]. */
data class Span(val fromMs: Long, val untilMs: Long)

/**
 * Where a title's credits start when no chapter says it near its end (Kodyfin's kodyfin.endcredits, kept; spec:
 * When a film ends, Where the credits start): the file's own credits chapter in its last 12 %, else 5 s after
 * its last line of dialogue, read from its text subtitles, else 7 % of a film's length before its end, at least
 * 3 minutes (early rather than late), or an episode's last minute.
 *
 * - Lines: the cues that are speech. Left out: sounds ("[Música]"), song lyrics (a credits song is written
 *   between ♪ or #), signs (a line in capitals: a place's name, "FIN", read from pictures as "FlN" too; the
 *   title itself, the title card) and the subtitles' and the dub's own credits ("Subtítulos: …", "Supervisión
 *   creativa …").
 * - The film's end: its last line. A group of lines after a silence of 2 minutes or more that ends in the
 *   file's last minute plays after the credits (a scene after them): the panel steps aside for it, and the line
 *   before the silence is the film's last. Further from the end such a group may as well be the film's last
 *   scene after a long wordless one, so it counts as the film: the panel comes late rather than over it.
 * - A mark or a last line further than 12 % from the end is not where credits are (another cut, a track that
 *   stops short, an ending of five wordless minutes, which the panel must not cover).
 *
 * Measured by Kodyfin on the friend's films with known credits: on 11 of 13 they came 1 to 88 s after the last
 * line. Pure: the tests run it.
 */
object EndCredits {
    /** After the last line, where the credits are taken to start. */
    const val OFFSET_MS = 5_000L
    /** Silence that parts two groups of lines. */
    const val SPLIT_MS = 30_000L
    /** A group of lines after this long a silence... */
    const val CREDITS_SILENCE_MS = 120_000L
    /** ...ending this close to the end plays after the credits. */
    const val POST_END_MS = 60_000L
    /** The panel steps aside this long before such a scene's first line... */
    const val SCENE_LEAD_MS = 10_000L
    /** ...and comes back this long after its last. */
    const val SCENE_TAIL_MS = 5_000L
    /** Credits start within a file's last 12 % (the longest Kodyfin measured: 10.3 %). */
    const val REACH = 0.12
    /** Of a film's length before its end, without lines or a mark... */
    const val SHARE = 0.07
    /** ...and at least 3 minutes. */
    const val SHORTEST_MS = 180_000L
    /** An episode's last minute, without lines or a mark. */
    const val EPISODE_LAST_MS = 60_000L
    /** Picture after a credits chapter this long or more is a scene after the credits (spec: Skips, the next episode). */
    const val SCENE_PICTURE_MS = 20_000L
    /** A window of the panel shorter than this (left by a scene) is none. */
    const val WINDOW_SHORTEST_MS = 5_000L
    /** A probable credits mark of the segment databases this soon after the last line is taken (Kodyfin's MARK_AFTER). */
    const val MARK_AFTER_MS = 120_000L
    /** A line of this many letters or more, all capitals, is a sign ("FIN")... */
    private const val SIGN_LETTERS = 3
    /** ...unless the track writes this share of its cues so (old captions). */
    private const val CAPITAL_TRACK = 0.5

    /** Where the credits start and the scenes after them the panel steps aside for, and what says so. */
    enum class Source { MARK, DIALOGUE, LENGTH }

    data class Ending(val startMs: Long, val scenes: List<Span>, val source: Source)

    // Python's \w, \W and \b written out: the JVM's and Android's regex engines read those apart
    private const val WORD = "\\p{L}\\p{N}_"
    private const val NOT_BEFORE = "(?<![$WORD])"
    private const val NOT_AFTER = "(?![$WORD])"
    private val LYRIC = Regex("^[\\s\\u00A0\\-–—]*[♪♫#]|[♪♫#][\\s\\u00A0]*$")
    private val CREDIT = Regex(
        "^[^$WORD]*(?:subt[ií]tul[$WORD]*|traduc[$WORD]*|subtitle[$WORD]*|translat[$WORD]*|sincroni[$WORD]*|" +
            "sync[$WORD]*|ripped|adaptaci[oó]n)$NOT_AFTER.*?(?::|${NOT_BEFORE}por$NOT_AFTER|${NOT_BEFORE}by$NOT_AFTER)|" +
            "www\\.|https?://|opensubtitles|addic7ed|subdivx|doblaje|supervisi[oó]n creativa|dubbing",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    /** A line that only names a sound or music, as tracks for the deaf do ("[Gaviotas]", "(Risas)", "♪ … ♪"). */
    private val SOUND = Regex("[\\s\\u00A0]*(?:\\[[^\\]]*\\]|\\([^)]*\\)|[♪♫#].*)[\\s\\u00A0]*")
    private val WORDS = Regex("[\\p{L}\\p{N}]+")

    /** The cue only names sounds: every line of it does; "[Ana] ¿Vienes?" is said. */
    private fun sound(text: String): Boolean {
        val lines = text.split("\n").filter { it.isNotBlank() }
        return lines.isNotEmpty() && lines.all { SOUND.matches(it) }
    }

    /** A line of the cue is in capitals, an l or i read for I or ¡ aside ("FlN", "iNOS VEMOS"). */
    private fun capitals(text: String): Boolean = text.split("\n").any { line ->
        val letters = line.filter { it.isLetter() }
        val sure = letters.filter { it != 'i' && it != 'l' }
        letters.length >= SIGN_LETTERS && sure.length >= 2 && sure.none { it.isLowerCase() }
    }

    /** Lower case, accents and punctuation off: a title card read as the title. */
    private fun plain(text: String): String {
        val bare = Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase().filter {
            val type = Character.getType(it)
            type != Character.NON_SPACING_MARK.toInt() && type != Character.COMBINING_SPACING_MARK.toInt() &&
                type != Character.ENCLOSING_MARK.toInt()
        }
        return WORDS.findAll(bare).joinToString(" ") { it.value }
    }

    /** The cues that are speech, in order; [titles]: the title's names (a cue that only says one is its title card). */
    fun lines(cues: List<Cue>, titles: List<String> = emptyList()): List<Span> {
        val signs = cues.count { capitals(it.text) } <= CAPITAL_TRACK * cues.size
        val names = titles.map(::plain).filter { it.isNotEmpty() }.toSet()
        return cues.mapNotNull { cue ->
            val text = cue.text.trim()
            if (text.isEmpty() || sound(text) || LYRIC.containsMatchIn(text) || CREDIT.containsMatchIn(text)) return@mapNotNull null
            if ((signs && capitals(text)) || plain(text) in names) return@mapNotNull null
            Span((cue.start * 1000).roundToLong(), (cue.end * 1000).roundToLong())
        }.sortedWith(compareBy({ it.fromMs }, { it.untilMs }))
    }

    private fun groups(found: List<Span>): List<Span> {
        val groups = mutableListOf<Span>()
        for (line in found) {
            val last = groups.lastOrNull()
            if (last != null && line.fromMs - last.untilMs < SPLIT_MS) groups[groups.lastIndex] = Span(last.fromMs, maxOf(last.untilMs, line.untilMs))
            else groups += line
        }
        return groups
    }

    /**
     * The end of the film's last line and the scenes after the credits the panel steps aside for; null without
     * lines, or when they stop short of the end.
     */
    fun filmEnd(found: List<Span>?, lengthMs: Long): Pair<Long, List<Span>>? {
        var parts = groups(found.orEmpty())
        if (parts.isEmpty() || lengthMs <= 0) return null
        val scenes = mutableListOf<Span>()
        val last = parts.last()
        if (parts.size > 1 && lengthMs - last.untilMs <= POST_END_MS && last.fromMs - parts[parts.size - 2].untilMs >= CREDITS_SILENCE_MS) {
            scenes += Span(last.fromMs - SCENE_LEAD_MS, minOf(lengthMs, last.untilMs + SCENE_TAIL_MS))
            parts = parts.dropLast(1)
        }
        val end = parts.last().untilMs
        if (end > lengthMs || lengthMs - end > REACH * lengthMs) return null
        return end to scenes
    }

    /** A credits chapter's start when it is where credits can be (the file's last 12 %). */
    fun within(markMs: Long?, lengthMs: Long): Long? =
        markMs?.takeIf { lengthMs > 0 && lengthMs - REACH * lengthMs <= it && it < lengthMs }

    /** The file's own credits chapter says where they start: the dialogue need not be read (its first request is slow). */
    fun decided(markMs: Long?, lengthMs: Long): Boolean = within(markMs, lengthMs) != null

    /**
     * The credits by the file's chapters: a credits chapter in the file's last 40 % (as the next episode's card
     * reads it), and the picture after it, from 20 s on, as a scene after the credits, up to the next credits
     * chapter or the end.
     */
    fun chapterMark(segments: List<Segment>, lengthMs: Long): Pair<Long?, Span?> {
        val start = Segments.creditsAt(segments, lengthMs) ?: return null to null
        val credits = segments.first { it.kind == SegmentKind.OUTRO && it.startMs == start }
        if (lengthMs - credits.endMs < SCENE_PICTURE_MS) return start to null
        val more = segments.firstOrNull { it.kind == SegmentKind.OUTRO && it.startMs >= credits.endMs }
        return start to Span(credits.endMs, more?.startMs ?: lengthMs)
    }

    /**
     * The ending of a file of [lengthMs]: [markMs] its credits chapter, [scene] the picture after it, [found] the
     * speech lines ([lines]; null while unknown); [film], else an episode. Null without a length.
     */
    fun guess(lengthMs: Long, markMs: Long?, scene: Span?, found: List<Span>?, film: Boolean): Ending? {
        if (lengthMs <= 0) return null
        val at = within(markMs, lengthMs)
        val ended = filmEnd(found, lengthMs)
        val after = ended?.second.orEmpty()
        val start: Long
        val source: Source
        val steps: List<Span>
        when {
            // The file's own chapter, near the end: its word
            at != null -> {
                start = at
                source = Source.MARK
                steps = listOfNotNull(scene) + after
            }
            ended != null -> {
                start = minOf(ended.first + OFFSET_MS, lengthMs)
                source = Source.DIALOGUE
                steps = after
            }
            else -> {
                start = (lengthMs - if (film) maxOf(SHORTEST_MS, (SHARE * lengthMs).toLong()) else EPISODE_LAST_MS).coerceAtLeast(0L)
                source = Source.LENGTH
                steps = emptyList()
            }
        }
        val scenes = mutableListOf<Span>()
        for (step in steps.sortedWith(compareBy({ it.fromMs }, { it.untilMs }))) {
            val begin = maxOf(step.fromMs, start)
            if (step.untilMs <= begin) continue
            val last = scenes.lastOrNull()
            if (last != null && begin <= last.untilMs) scenes[scenes.lastIndex] = Span(last.fromMs, maxOf(last.untilMs, step.untilMs))
            else scenes += Span(begin, step.untilMs)
        }
        return Ending(start, scenes, source)
    }

    /**
     * Whether the skips' plan's credits mark ([credits], SkipPlans.credits) says where they start whatever the dialogue
     * says: a sure one, or the file's own chapter in its last 12 %. The dialogue is read only when it does not.
     */
    fun settles(credits: Segment?, lengthMs: Long): Boolean = credits != null &&
        (credits.sure || (credits.source == SegmentSource.CHAPTERS && within(credits.startMs, lengthMs) != null))

    /**
     * The ending by the skips' plan (Kodyfin's Session.credits_start and endcredits.guess): a sure credits mark's start,
     * with the plan's [scene] after it; else [guess], where the file's own chapter counts anywhere in the last 12 % and a
     * probable mark of the databases only near the dialogue's last line (from a second before it to 2 minutes after; with
     * no dialogue, anywhere in the last 12 %).
     */
    fun ending(lengthMs: Long, credits: Segment?, scene: Span?, found: List<Span>?, film: Boolean): Ending? {
        if (lengthMs <= 0) return null
        if (credits != null && credits.sure) return Ending(credits.startMs, listOfNotNull(scene), Source.MARK)
        val last = filmEnd(found, lengthMs)?.first
        val taken = credits?.takeIf {
            it.source == SegmentSource.CHAPTERS || last == null || it.startMs in (last - 1_000L)..(last + MARK_AFTER_MS)
        }
        return guess(lengthMs, taken?.startMs, scene.takeIf { taken != null }, found, film)
    }

    /**
     * When the panel shows, at most two windows: from the credits to the end (a second past it), stepping aside
     * while a scene after the credits plays and back for the credits after it; a window under 5 s is none
     * (Kodyfin's Session.end_windows).
     */
    fun windows(ending: Ending, lengthMs: Long): List<Span> {
        val end = lengthMs + 1_000L
        var start = ending.startMs
        val windows = mutableListOf<Span>()
        for (scene in ending.scenes) {
            windows += Span(start, minOf(scene.fromMs, end))
            start = maxOf(scene.untilMs, start)
        }
        windows += Span(start, end)
        return windows.filter { it.untilMs - it.fromMs >= WINDOW_SHORTEST_MS }.take(2)
    }
}

/** What the end panel is for: a film, or a series whose last episode on the server plays. */
enum class EndFor { FILM, SERIES }

/**
 * The end panel's rules (spec: When a film ends): which titles get it, when it reads what it shows and the
 * dialogue, when it shows and when Back's hiding ends, and what Más como esta offers. Pure: the tests run it.
 */
object EndRules {
    /** Más como esta's cards at most (Kodyfin's filmend). */
    const val CARDS = 8
    /** The dialogue is read this far into playback, where no chapter says where the credits start. */
    const val DIALOGUE_AFTER_MS = 45_000L
    /** The cards' pictures load this long before the panel first opens. */
    const val PRELOAD_MS = 90_000L

    /**
     * A film gets the panel, and an episode the series' look-up found none after (its last on the server); never
     * an episode while the look-up has not answered, nor anything with Al acabar una película off (Ajustes).
     */
    fun endFor(kind: Kind, nextKnown: Boolean, hasNext: Boolean, on: Boolean): EndFor? = when {
        !on -> null
        kind == Kind.MOVIE -> EndFor.FILM
        kind == Kind.EPISODE && nextKnown && !hasNext -> EndFor.SERIES
        else -> null
    }

    /** What it shows is read ahead, never at the credits: half way through, or at once when playback starts later. */
    fun readNow(positionMs: Long, durationMs: Long): Boolean = durationMs > 0 && positionMs >= durationMs / 2

    /** The dialogue is read once 45 s have played from where playback began ([fromMs]). */
    fun dialogueNow(fromMs: Long, positionMs: Long): Boolean = positionMs - fromMs >= DIALOGUE_AFTER_MS

    /** The panel is due while playback is in one of its windows. */
    fun due(windows: List<Span>, positionMs: Long): Boolean = windows.any { positionMs >= it.fromMs && positionMs < it.untilMs }

    /** Back hid it until playback goes back before it begins, where it comes again. */
    fun hiddenEnds(windows: List<Span>, positionMs: Long): Boolean = windows.isNotEmpty() && positionMs < windows.first().fromMs

    /**
     * Más como esta: the page's similar titles without the one that played and its other copies, nor those rated
     * No me gusta ([disliked]: the ratings record's keys), one card a title, those not watched first ([seen]: as the
     * cards show it, ui/Seen.kt), eight at most.
     */
    fun picks(similar: List<Title>, playing: Title, disliked: Set<String>,
              seen: (Title) -> Boolean = { it.played }): List<Title> =
        similar.asSequence()
            .filter { it.id != playing.id && it.sameTitle() != playing.sameTitle() }
            .filter { recordKey(it) !in disliked }
            .distinctBy { it.sameTitle() }
            .sortedBy(seen)
            .take(CARDS)
            .toList()

    /** A title's key in the ratings record (MyListDates.key): its id without dashes. */
    fun recordKey(title: Title): String = title.id.toString().replace("-", "").lowercase()
}
