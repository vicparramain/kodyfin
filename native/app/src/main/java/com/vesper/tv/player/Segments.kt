package com.vesper.tv.player

/** A part of a file the player can skip or wait out: its opening song, a recap, its credits, a preview. */
enum class SegmentKind { INTRO, RECAP, OUTRO, PREVIEW }

/**
 * A chapter as Jellyfin gives it: where it starts, in ms, the file's name for it, and the address of its picture where
 * Jellyfin made one (Capítulos' rows; [chaptersOf]), sized for its row.
 */
data class Chapter(val startMs: Long, val name: String?, val picture: String? = null)

data class Segment(val kind: SegmentKind, val startMs: Long, val endMs: Long, val sure: Boolean = true,
                   val source: SegmentSource = SegmentSource.CHAPTERS) {
    operator fun contains(ms: Long) = ms in startMs until endMs
}

/**
 * A file's parts by its chapters' names (Kodyfin's chapters.marks: a chapter named Intro, Recap or
 * Credits is that part). The friend's server has no media segments (no intro-skipper plugin), but 49 of
 * its 80 newest episodes name their credits' chapter and 19 their opening (8 December 2026, counts only).
 */
object Segments {
    private val KINDS = listOf(
        SegmentKind.INTRO to Regex("^\\s*(intro|opening|op(\\s|$|\\d)|openning|apertura|cabecera)", RegexOption.IGNORE_CASE),
        SegmentKind.OUTRO to Regex("^\\s*(ed(\\s|$|\\d)|ending|credits|cr[eé]ditos|outro|end\\s*credits|end\\s*card|endcard)",
            RegexOption.IGNORE_CASE),
        SegmentKind.PREVIEW to Regex("^\\s*(preview|avance|next\\s*episode|pr[oó]ximo\\s*episodio|next\\s*time)", RegexOption.IGNORE_CASE),
        SegmentKind.RECAP to Regex("^\\s*(recap|resumen|previously|anteriormente)", RegexOption.IGNORE_CASE),
    )

    /** A part shorter than this is a chapter mark's slip, not a part. */
    private const val SHORTEST_MS = 5_000L

    /** With no chapter of the credits, an episode's card comes this long before its end. */
    const val CARD_BEFORE_END_MS = 30_000L

    fun kindOf(name: String?): SegmentKind? = name?.let { text -> KINDS.firstOrNull { it.second.containsMatchIn(text) }?.first }

    /**
     * Each named chapter runs to the next one's start (the file's end for the last), and neighbours of one
     * kind join ("ED" then "Credits"). A part shorter than 5 s, or longer than half the file (a chapter
     * misnamed), is none.
     */
    fun of(chapters: List<Chapter>, durationMs: Long): List<Segment> {
        if (durationMs <= 0) return emptyList()
        val sorted = chapters.filter { it.startMs in 0 until durationMs }.sortedBy { it.startMs }
        val parts = mutableListOf<Segment>()
        sorted.forEachIndexed { index, chapter ->
            val kind = kindOf(chapter.name) ?: return@forEachIndexed
            val end = sorted.getOrNull(index + 1)?.startMs ?: durationMs
            val last = parts.lastOrNull()
            if (last != null && last.kind == kind && last.endMs == chapter.startMs) parts[parts.lastIndex] = last.copy(endMs = end)
            else parts += Segment(kind, chapter.startMs, end)
        }
        return parts.filter { it.endMs - it.startMs >= SHORTEST_MS && it.endMs - it.startMs <= durationMs / 2 }
    }

    /**
     * Where the next episode's card comes: the credits' start in the file's last 40 %, else a preview's in its
     * last 20 %, else 30 s before the end.
     */
    fun cardAt(segments: List<Segment>, durationMs: Long): Long {
        creditsAt(segments, durationMs)?.let { return it }
        segments.firstOrNull { it.kind == SegmentKind.PREVIEW && it.startMs >= durationMs * 8 / 10 }?.let { return it.startMs }
        return (durationMs - CARD_BEFORE_END_MS).coerceAtLeast(0L)
    }

    /**
     * Where the credits begin: a credits chapter starting in the file's last 40 %; null when the file names none. Past
     * it a title is watched (Kodyfin's sure credits mark): the playback reports say its end (ReportRules.stoppedTicks).
     */
    fun creditsAt(segments: List<Segment>, durationMs: Long): Long? =
        segments.firstOrNull { it.kind == SegmentKind.OUTRO && it.startMs >= durationMs * 6 / 10 }?.startMs

    /** The part to skip where playback is: an opening or a recap. */
    fun skippable(segments: List<Segment>, positionMs: Long): Segment? =
        segments.firstOrNull { (it.kind == SegmentKind.INTRO || it.kind == SegmentKind.RECAP) && positionMs in it }
}
