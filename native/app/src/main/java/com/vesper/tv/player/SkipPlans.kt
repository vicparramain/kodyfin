package com.vesper.tv.player

import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Where a mark came from, in Kodyfin's order of preference: the server's media segments, the file's chapters, TheIntroDB,
 * IntroDB, AniSkip, and for credits alone the distance from the end the series' other episodes agree on.
 */
enum class SegmentSource { JELLYFIN, CHAPTERS, THEINTRODB, INTRODB, ANISKIP, SERIES }

/**
 * What one playback knows of its parts: the surest mark of each kind, in the file's order; after the credits, a scene
 * nothing covers ([scene]) and the credits that follow it ([tail]), each or null.
 */
data class SkipPlan(val segments: List<Segment> = emptyList(), val scene: Span? = null, val tail: Span? = null)

/**
 * The skips' plan from every source's marks (Kodyfin's kodyfin.segments; spec: Skips and the next episode). Pure: the
 * tests run it.
 *
 * - Trust: a mark is sure from the server's media segments; from chapters in a file with three or more of them; from
 *   TheIntroDB with the release matched (its group's length within 3 s of the file) and two or more submissions; from
 *   AniSkip with the episode's length within 3 s; or when two sources agree (within 2 s at both ends; credits at their
 *   start, keeping the longest end). Anything else is probable, and only sure marks act by themselves: a part skipped
 *   alone, the credits that count a title watched; the card's countdown too, unless probable credits leave no room for
 *   a scene after them ([counts]).
 * - Plausibility: a mark that cannot be right is dropped (an intro under 10 s or over 3 minutes, a recap over 4, either
 *   in the last 40 %, credits under 10 s, anything past the file's end). Credits and previews run to their release's end:
 *   another release a little longer than the file puts their end past it, and they are cut there instead.
 * - A preview right after the credits joins them; more than 20 s of picture after sure credits is a scene, and credits
 *   after it (a source's second piece of them) are the tail, where the next episode's card waits.
 * - A probable mark's end may be another release's (13 December 2026: TheIntroDB's credits from a release 26 s longer,
 *   IntroDB's ten minutes before the end): up to 90 s of picture after it is that release's slack, never a scene; more,
 *   with nothing naming a scene there, and it is not this file's credits.
 */
object SkipPlans {
    /** A source's release this close to the file's length is the file's. */
    const val RELEASE_MATCH_MS = 3_000L
    /** Two sources this close agree. */
    const val AGREE_MS = 2_000L
    /** A mark ending this little past the file's end is cut there; more, dropped. */
    const val PAST_END_MS = 2_000L
    /** Credits or a preview this far past the file's end, as another release a little longer puts them, are cut there. */
    const val RUNS_PAST_END_MS = 90_000L
    /** Picture after probable credits up to this long is another release's slack; more, and they are not this file's. */
    const val PROBABLE_SLACK_MS = 90_000L
    /** The series' other episodes agree on their credits' distance from the end this closely. */
    const val SERIES_AGREE_MS = 5_000L
    /** More picture than this after the credits is a scene, never covered. */
    const val SCENE_MS = 20_000L
    /** A preview this close after the credits is part of them. */
    const val NEXT_TO_MS = 2_000L
    /** A probable mark's skip lands this long before its end (Max lands on the segment's last second). */
    const val PROBABLE_EARLY_MS = 1_000L
    /** No skip lands closer than this to the file's end. */
    const val END_KEEP_MS = 2_000L
    /** The card never counts down earlier than this before the end. */
    const val COUNT_FROM_END_MS = 300_000L
    /** A file of this many chapters keeps the source's whole set: its named parts are sure. */
    const val SURE_CHAPTERS = 3

    private val ORDER = compareBy<Segment>({ !it.sure }, { it.source.ordinal }, { it.startMs })
    private val KINDS = listOf(SegmentKind.RECAP, SegmentKind.INTRO, SegmentKind.PREVIEW, SegmentKind.OUTRO)

    // ----- the sources' answers, as the cache keeps them (SegmentSources) -----

    private val JELLYFIN_KINDS = mapOf("Intro" to SegmentKind.INTRO, "Recap" to SegmentKind.RECAP,
        "Outro" to SegmentKind.OUTRO, "Preview" to SegmentKind.PREVIEW)

    /** The server's media segments ({"segments": [{"type", "start", "end"}]}, in ticks): all sure. */
    fun fromJellyfin(data: JSONObject?): List<Segment> = objects(data?.optJSONArray("segments")).mapNotNull { one ->
        val kind = JELLYFIN_KINDS[one.optString("type")] ?: return@mapNotNull null
        val start = number(one, "start")?.div(10_000L) ?: return@mapNotNull null
        val end = number(one, "end")?.div(10_000L) ?: return@mapNotNull null
        Segment(kind, start, end, sure = true, source = SegmentSource.JELLYFIN).takeIf { end > start }
    }

    /** What the cache keeps of a file's chapters: their parts (Segments.of) and how many chapters it has. */
    fun chaptersKept(parts: List<Segment>, count: Int): JSONObject = JSONObject().put("count", count)
        .put("parts", JSONArray(parts.map { JSONObject().put("kind", it.kind.name).put("start", it.startMs).put("end", it.endMs) }))

    /** The file's chapters' parts: sure in a file of three chapters or more, a full set kept from the source. */
    fun fromChapters(data: JSONObject?): List<Segment> {
        val sure = (data?.optInt("count") ?: 0) >= SURE_CHAPTERS
        return objects(data?.optJSONArray("parts")).mapNotNull { one ->
            val kind = SegmentKind.entries.firstOrNull { it.name == one.optString("kind") } ?: return@mapNotNull null
            val start = number(one, "start") ?: return@mapNotNull null
            val end = number(one, "end") ?: return@mapNotNull null
            Segment(kind, start, end, sure, SegmentSource.CHAPTERS).takeIf { end > start }
        }
    }

    private val THEINTRODB_KINDS = listOf("intro" to SegmentKind.INTRO, "recap" to SegmentKind.RECAP,
        "credits" to SegmentKind.OUTRO, "preview" to SegmentKind.PREVIEW)

    /**
     * TheIntroDB's /v4/media answer (details=true). Its intros and recaps may start at null (the file's start), credits and
     * previews end at null (the file's end); a 0 there means no segment. Sure with the release matched and two or more
     * submissions. Credits in two pieces leave a scene between them ([plan]'s tail).
     */
    fun fromTheIntroDb(data: JSONObject?, lengthMs: Long): List<Segment> {
        data ?: return emptyList()
        val group = number(data, "group_duration_ms")
        val matched = group != null && abs(group - lengthMs) <= RELEASE_MATCH_MS
        val found = mutableListOf<Segment>()
        for ((key, kind) in THEINTRODB_KINDS) {
            for (segment in objects(data.optJSONArray(key))) {
                val start: Long
                val end: Long
                if (kind == SegmentKind.INTRO || kind == SegmentKind.RECAP) {
                    start = number(segment, "start_ms") ?: 0L
                    end = number(segment, "end_ms")?.takeIf { it != 0L } ?: continue
                } else {
                    start = number(segment, "start_ms")?.takeIf { it != 0L } ?: continue
                    end = number(segment, "end_ms") ?: lengthMs
                    if (end == 0L) continue
                }
                val sure = matched && segment.optInt("submission_count", 0) >= 2
                found += Segment(kind, start, end, sure, SegmentSource.THEINTRODB)
            }
        }
        return found
    }

    private val INTRODB_KINDS = listOf("intro" to SegmentKind.INTRO, "recap" to SegmentKind.RECAP, "outro" to SegmentKind.OUTRO)

    /** IntroDB's /segments answer: one intro, recap and outro (the credits) each or null, from any release: probable. */
    fun fromIntroDb(data: JSONObject?): List<Segment> = INTRODB_KINDS.mapNotNull { (key, kind) ->
        val segment = data?.optJSONObject(key) ?: return@mapNotNull null
        val start = number(segment, "start_ms") ?: return@mapNotNull null
        val end = number(segment, "end_ms") ?: return@mapNotNull null
        Segment(kind, start, end, sure = false, source = SegmentSource.INTRODB).takeIf { end > start }
    }

    /** A film's scene after its credits from IntroDB (its post_credits), or null. */
    fun introDbScene(data: JSONObject?): Span? {
        val segment = data?.optJSONObject("post_credits") ?: return null
        val start = number(segment, "start_ms") ?: return null
        val end = number(segment, "end_ms") ?: return null
        return Span(start, end).takeIf { end > start }
    }

    /** AniSkip's kinds: openings and endings sung over the story (mixed-op, mixed-ed) get none, as skipping them skips the story. */
    private val ANISKIP_KINDS = mapOf("op" to SegmentKind.INTRO, "ed" to SegmentKind.OUTRO, "recap" to SegmentKind.RECAP)

    /**
     * AniSkip's /v2/skip-times answer: the best voted mark of each type, each with the length of the release it was taken
     * from, in seconds. Sure when that length is within 3 s of the file's.
     */
    fun fromAniSkip(data: JSONObject?, lengthMs: Long): List<Segment> = objects(data?.optJSONArray("results")).mapNotNull { result ->
        val kind = ANISKIP_KINDS[result.optString("skipType")] ?: return@mapNotNull null
        val interval = result.optJSONObject("interval") ?: return@mapNotNull null
        val start = seconds(interval, "startTime") ?: return@mapNotNull null
        val end = seconds(interval, "endTime") ?: return@mapNotNull null
        val release = seconds(result, "episodeLength") ?: 0L
        val sure = release > 0 && abs(release - lengthMs) <= RELEASE_MATCH_MS
        Segment(kind, start, end, sure, SegmentSource.ANISKIP).takeIf { end > start }
    }

    /**
     * For credits alone: the distance from the end ([distances], ms) that the series' other episodes agree on within 5 s,
     * two of them at least, as a probable mark for this file; else null.
     */
    fun fromSeries(distances: List<Long>, lengthMs: Long): Segment? {
        val sorted = distances.filter { it > 0 }.sorted()
        if (sorted.size < 2 || sorted.last() - sorted.first() > SERIES_AGREE_MS) return null
        val middle = sorted[sorted.size / 2]
        return Segment(SegmentKind.OUTRO, lengthMs - middle, lengthMs, sure = false, source = SegmentSource.SERIES)
    }

    // ----- the rules -----

    /**
     * The mark, cut at the file's end when it ends a little past it, or null when it cannot be right: an intro under 10 s
     * or over 3 minutes, a recap under 5 s or over 4, an intro or recap in the last 40 %, credits under 10 s, a preview
     * under 5 s, anything past the file's end. Credits and previews, which run to their release's end, may end up to 90 s
     * past it (another release, a little longer) and are cut there.
     */
    fun plausible(segment: Segment, lengthMs: Long): Segment? {
        val past = if (segment.kind == SegmentKind.OUTRO || segment.kind == SegmentKind.PREVIEW) RUNS_PAST_END_MS else PAST_END_MS
        if (lengthMs <= 0 || segment.startMs < 0 || segment.startMs >= lengthMs || segment.endMs > lengthMs + past) return null
        val mark = segment.copy(endMs = minOf(segment.endMs, lengthMs))
        val size = mark.endMs - mark.startMs
        val early = mark.startMs * 10 <= lengthMs * 6
        return when (mark.kind) {
            SegmentKind.INTRO -> mark.takeIf { size in 10_000L..180_000L && early }
            SegmentKind.RECAP -> mark.takeIf { size in 5_000L..240_000L && early }
            SegmentKind.OUTRO -> mark.takeIf { size >= 10_000L }
            SegmentKind.PREVIEW -> mark.takeIf { size >= 5_000L }
        }
    }

    private fun agree(one: Segment, other: Segment): Boolean =
        abs(one.startMs - other.startMs) <= AGREE_MS && (one.kind == SegmentKind.OUTRO || abs(one.endMs - other.endMs) <= AGREE_MS)

    /**
     * The plan for a file of [lengthMs] from every source's marks: per kind the surest (sure first, then the sources'
     * order, then the earliest), made sure when another source agrees with it. A preview right after the credits joins
     * them; a source's credits in two pieces (TheIntroDB's, a file's two credits chapters) are the credits and, after a
     * scene, the tail; more than 20 s of picture after sure credits is a scene, or [scene] (a film's post-credits scene
     * from IntroDB). Probable credits leaving more than 90 s after them, with nothing naming a scene, are dropped: the next
     * source's are taken, or none (the card 30 s before the end).
     */
    fun plan(candidates: List<Segment>, lengthMs: Long, scene: Span? = null): SkipPlan {
        if (lengthMs <= 0) return SkipPlan()
        val kept = candidates.mapNotNull { plausible(it, lengthMs) }
        val marks = LinkedHashMap<SegmentKind, Segment>()
        val tails = mutableListOf<Segment>()
        for (kind in KINDS) {
            var mine = kept.filter { it.kind == kind }
            if (kind == SegmentKind.OUTRO) {
                val pieces = mine.groupBy { it.source }.values.map { list -> list.sortedBy { it.startMs } }
                tails += pieces.mapNotNull { it.getOrNull(1) }
                val later = pieces.flatMap { it.drop(1) }
                mine = mine.filter { mark -> later.none { it === mark } }
            }
            if (mine.isEmpty()) continue
            val agreed = mine.map { mark ->
                val peers = mine.filter { it.source != mark.source && agree(mark, it) }
                when {
                    peers.isEmpty() -> mark
                    // Credits agree on their start; the longest of them says whether a scene follows
                    kind == SegmentKind.OUTRO -> mark.copy(sure = true, endMs = (peers + mark).maxOf { it.endMs })
                    else -> mark.copy(sure = true)
                }
            }
            // Probable credits with minutes of picture after them and nothing naming a scene there (their source's tail,
            // IntroDB's scene) are another cut's or a wrong submission's, never a scene that keeps the card away
            val taken = if (kind != SegmentKind.OUTRO || scene != null) agreed else agreed.filter { mark ->
                mark.sure || tails.any { it.source == mark.source } || lengthMs - mark.endMs <= PROBABLE_SLACK_MS
            }
            if (taken.isEmpty()) continue
            marks[kind] = taken.minWith(ORDER)
        }
        var credits = marks[SegmentKind.OUTRO]
        val preview = marks[SegmentKind.PREVIEW]
        if (credits != null && preview != null && preview.startMs in (credits.endMs - NEXT_TO_MS)..(credits.endMs + NEXT_TO_MS)) {
            credits = credits.copy(endMs = maxOf(credits.endMs, preview.endMs))
            marks[SegmentKind.OUTRO] = credits
            marks.remove(SegmentKind.PREVIEW)
        }
        if (credits == null) return SkipPlan(marks.values.sortedBy { it.startMs })
        val tail = (tails.filter { it.source == credits.source } + tails.sortedBy { it.source.ordinal })
            .firstOrNull { it.startMs > credits.endMs }
        val after = scene?.takeIf { it.fromMs >= credits.startMs }?.let { Span(it.fromMs, minOf(it.untilMs, lengthMs)) }
            ?.takeIf { it.untilMs > it.fromMs }
            ?: when {
                tail != null -> Span(credits.endMs, tail.startMs)
                // Where sure credits end is the file's; a probable mark's end may be another release's slack
                credits.sure && lengthMs - credits.endMs > SCENE_MS -> Span(credits.endMs, lengthMs)
                else -> null
            }
        return SkipPlan(marks.values.sortedBy { it.startMs }, after, tail?.let { Span(it.startMs, it.endMs) })
    }

    /** The plan from the answers kept for a file, with the series' other episodes' credits ([distances]) as a last source. */
    fun of(answers: Map<SegmentSource, Answer>, lengthMs: Long, distances: List<Long> = emptyList()): SkipPlan {
        val candidates = mutableListOf<Segment>()
        var scene: Span? = null
        for ((source, answer) in answers) {
            if (answer.state != State.FOUND) continue
            candidates += marksOf(source, answer.data, lengthMs)
            if (source == SegmentSource.INTRODB) scene = introDbScene(answer.data)
        }
        fromSeries(distances, lengthMs)?.let { candidates += it }
        return plan(candidates, lengthMs, scene)
    }

    /** One source's marks, as its answer was kept. */
    fun marksOf(source: SegmentSource, data: JSONObject?, lengthMs: Long): List<Segment> = when (source) {
        SegmentSource.JELLYFIN -> fromJellyfin(data)
        SegmentSource.CHAPTERS -> fromChapters(data)
        SegmentSource.THEINTRODB -> fromTheIntroDb(data, lengthMs)
        SegmentSource.INTRODB -> fromIntroDb(data)
        SegmentSource.ANISKIP -> fromAniSkip(data, lengthMs)
        SegmentSource.SERIES -> emptyList()
    }

    /**
     * Where a skip over [segment] lands: a sure mark's end, a second before a probable one's (never before its start), never
     * closer than 2 s to the end; and never behind [positionMs], past a probable mark's last second already.
     */
    fun landing(segment: Segment, lengthMs: Long, positionMs: Long = 0L): Long {
        val end = if (segment.sure) segment.endMs else maxOf(segment.startMs, segment.endMs - PROBABLE_EARLY_MS)
        val target = if (lengthMs > 0) minOf(end, lengthMs - END_KEEP_MS) else end
        if (target >= positionMs) return target
        return maxOf(positionMs, if (lengthMs > 0) minOf(segment.endMs, lengthMs - END_KEEP_MS) else segment.endMs)
    }

    /** The opening or recap to skip where playback is, until its skip's landing (no button for its last second). */
    fun skippable(segments: List<Segment>, positionMs: Long, lengthMs: Long): Segment? = segments.firstOrNull {
        (it.kind == SegmentKind.INTRO || it.kind == SegmentKind.RECAP) && positionMs >= it.startMs &&
            positionMs < landing(it, lengthMs)
    }

    /** The plan's credits, when they start in the file's last 40 % (as the card has always read them); else null. */
    fun credits(plan: SkipPlan, lengthMs: Long): Segment? =
        plan.segments.firstOrNull { it.kind == SegmentKind.OUTRO && it.startMs >= lengthMs * 6 / 10 }

    /**
     * Where the next episode's card comes: at the credits, but a scene after them is never covered, so it waits for the
     * credits after the scene, or never comes (the next episode follows at the end); without credits, Segments.cardAt's
     * preview or 30 s before the end. Null without a length.
     */
    fun cardAt(plan: SkipPlan, lengthMs: Long): Long? {
        if (lengthMs <= 0) return null
        if (credits(plan, lengthMs) != null && plan.scene != null) return plan.tail?.fromMs
        return Segments.cardAt(plan.segments, lengthMs)
    }

    /**
     * Whether the card counts down: at credits no earlier than 5 minutes before the end (Kodyfin's Session.counting),
     * on a sure mark, or on a probable one of the file's or a database's that leaves no room for a scene after it, 20 s
     * of picture at most, as little as sure credits leave before one (the household, 16 December 2026: the card came with
     * no countdown at another release's credits, cut at the file's end). More picture after probable credits may be that
     * release's slack or an epilogue (an anime's scene after its ending), and the series' guess says nothing of what
     * follows it: there the card only says what comes, and the next episode plays at the end. Without a credits mark
     * Vesper's own card (a preview's, or 30 s before the end) counts as it always has.
     */
    fun counts(plan: SkipPlan, lengthMs: Long): Boolean {
        val at = cardAt(plan, lengthMs) ?: return false
        val credits = credits(plan, lengthMs) ?: return true
        if (at < lengthMs - COUNT_FROM_END_MS) return false
        if (credits.sure) return true
        // The card waits at the credits after a scene where there is one: what follows those matters
        val end = plan.tail?.untilMs ?: credits.endMs
        return credits.source != SegmentSource.SERIES && lengthMs - end <= SCENE_MS
    }

    /** Where a title counts watched: its sure credits' start (the reports then say its end, ReportRules.stoppedTicks). */
    fun watchedFrom(plan: SkipPlan, lengthMs: Long): Long? = credits(plan, lengthMs)?.takeIf { it.sure }?.startMs

    /** How far from the end the plan's credits start, for the series' other episodes; none from the series' own guess. */
    fun creditsDistance(plan: SkipPlan, lengthMs: Long): Long? =
        credits(plan, lengthMs)?.takeIf { it.source != SegmentSource.SERIES }?.let { lengthMs - it.startMs }

    private fun objects(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    /** A whole number of [key], or null when it is missing, null or not a number. */
    private fun number(json: JSONObject, key: String): Long? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() }?.toLong()
    }

    /** Seconds of [key] as ms, or null. */
    private fun seconds(json: JSONObject, key: String): Long? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() }?.let { Math.round(it * 1000.0) }
    }
}
