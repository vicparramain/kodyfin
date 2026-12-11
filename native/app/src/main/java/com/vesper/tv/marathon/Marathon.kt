package com.vesper.tv.marathon

import com.vesper.tv.daily.ComingDay
import com.vesper.tv.jellyfin.Coming
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * An episode as Plan de maratón counts it (Server.planEpisodes): its season (0 the specials), its length in ticks where
 * Jellyfin knows it, and where the household is in it: watched, where it was left, when it was last played.
 */
data class PlanEpisode(val id: UUID, val season: Int?, val runtimeTicks: Long?, val played: Boolean,
                       val positionTicks: Long = 0, val lastPlayed: Instant? = null)

/**
 * A goal a series' page offers: the plan's [last] day, the [days] from today to it (both counted), [share] episodes a
 * day, the [minutes] the first day's share takes, and the premiere's [season] (0 for a span or a day picked).
 */
data class Goal(val last: LocalDate, val days: Int, val share: Int, val minutes: Double, val season: Int = 0)

/** Where a plan stands today: [left] episodes not watched, [done] watched today, today's [share], the [days] left with today. */
data class Progress(val left: Int, val done: Int, val share: Int, val days: Int, val last: LocalDate)

/**
 * The plan as the device keeps it ([Marathon.FILE]): the [series] and its [title], the episode it began at ([start]), its
 * [last] day, the premiere's [season] (0 for a span or a day picked), the day it was [made] and the day Inicio's notice
 * last said the day's share ([noticed]).
 */
data class Plan(val series: UUID, val title: String, val start: UUID, val last: LocalDate, val season: Int,
                val made: LocalDate, val noticed: LocalDate?)

/** What Plan de maratón says, in Vesper's strings (Marathons' PlanWords) or the tests' own. */
interface MarathonWords {
    /** "Estreno de la T3, el 11 de diciembre": [day] already said. */
    fun premiere(season: Int, day: String): String
    /** "hasta el jueves 10". */
    fun until(day: String): String
    /** "2 al día". */
    fun perDay(count: Int): String
    /** "unos 45 min". */
    fun minutes(minutes: Int): String
    /** "unas 2,5 h": [hours] already written. */
    fun hours(hours: String): String
    /** "Te quedan 14 episodios". */
    fun left(count: Int): String
    /** "1 episodio al día", "2 episodios al día". */
    fun pace(count: Int): String
    /** "12 por ver hasta el jueves 10": [until] already said. */
    fun toGo(count: Int, until: String): String
    /** "Hoy llevas 1 de 2". */
    fun today(done: Int, share: Int): String
    /** Inicio's line for the day: "Hoy te toca uno de «Orilla Norte»", "Hoy te tocan 2 de «Orilla Norte»". */
    fun notice(count: Int, title: String): String
    /** Inicio's line as a plan ends in time: "Has terminado «Orilla Norte» a tiempo". */
    fun finished(title: String): String
    /** The decimal mark: ",". */
    val decimal: String
    /** A day as said from today: hoy, mañana, el viernes 4, el 11 de diciembre, el 2 de enero de 2027. */
    fun day(spoken: ComingDay): String
}

/**
 * Plan de maratón (Kodyfin's kodyfin.marathon; Kodyfin's spec: Plan de maratón): a series watched up to a goal day, so many
 * episodes a day. The series' page offers the goals: the eve of the next season's premiere when TMDb dates one, spans
 * from today (three days, a week, two...) and a day picked, each with its pace and about how long a day takes, none over
 * [LONGEST_DAY] but the premiere's.
 *
 * Where a plan stands is worked out each time from Jellyfin's episodes from the one it began at ([progress]): those not
 * watched are left, those watched today (by when they were last played, in the device's zone) count towards today's
 * share. So it follows what is watched anywhere, and the share adjusts by itself: today's is what was left this morning
 * over the days left, today's included, rounded up; behind, the days left take more, ahead, less. One plan at a time.
 * Pure: the callers pass the dates, the episodes and the words.
 */
object Marathon {
    const val VERSION = 1
    /** In the app's files: nothing of a plan goes to Jellyfin, Trakt or Gemini. */
    const val FILE = "marathon.json"
    /** A plan needs this many episodes left. */
    const val MIN_LEFT = 2
    /** The spans offered from today, today counted, up to the first one an episode a day fills: a longer one would offer the same pace. */
    val SPANS = listOf(3, 7, 14, 21, 30, 60, 90)
    /** Minutes: a span whose day would take longer is not offered (the premiere's eve always is). */
    const val LONGEST_DAY = 360
    private const val TICKS_A_MINUTE = 600_000_000.0

    // ----- the plan's file ---------------------------------------------------------------------------

    fun encode(plan: Plan): String = JSONObject()
        .put("version", VERSION)
        .put("series", plan.series.toString())
        .put("title", plan.title)
        .put("start", plan.start.toString())
        .put("last", plan.last.toString())
        .put("season", plan.season)
        .put("made", plan.made.toString())
        .apply { plan.noticed?.let { put("noticed", it.toString()) } }
        .toString()

    /** The plan, or null: none made, unreadable or of another layout. */
    fun decode(text: String?): Plan? = runCatching {
        val json = JSONObject(text ?: return null)
        if (json.optInt("version", -1) != VERSION) return null
        Plan(UUID.fromString(json.getString("series")), json.optString("title"), UUID.fromString(json.getString("start")),
            LocalDate.parse(json.getString("last")), json.optInt("season", 0), LocalDate.parse(json.getString("made")),
            json.optString("noticed").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) })
    }.getOrNull()

    /**
     * A new plan to [goal] from [start], the episode the household is at. Inicio's notice waits for tomorrow: the plan was
     * just told.
     */
    fun make(series: UUID, title: String, start: UUID, goal: Goal, today: LocalDate): Plan =
        Plan(series, title, start, goal.last, goal.season, today, today)

    /** Whether Inicio's notice has yet to say today's share (once a day). */
    fun noticeDue(plan: Plan?, today: LocalDate): Boolean = plan != null && plan.noticed != today

    // ----- the episodes ------------------------------------------------------------------------------

    /** The episodes a plan counts, in Jellyfin's order: the specials (season 0) aside. */
    fun regular(episodes: List<PlanEpisode>): List<PlanEpisode> = episodes.filter { it.season != 0 }

    /** The plan's episodes not watched yet, in order. */
    fun pending(episodes: List<PlanEpisode>): List<PlanEpisode> = regular(episodes).filter { !it.played }

    /**
     * The minutes each episode still takes: its length less where it was left; one of unknown length takes the others'
     * average (nothing when none is known).
     */
    fun durations(episodes: List<PlanEpisode>): List<Double> {
        val known = episodes.mapNotNull { episode -> episode.runtimeTicks?.takeIf { it > 0 } }
        val average = if (known.isEmpty()) 0.0 else known.average()
        return episodes.map { episode ->
            val length = episode.runtimeTicks?.takeIf { it > 0 }?.toDouble() ?: average
            max(0.0, length - episode.positionTicks) / TICKS_A_MINUTE
        }
    }

    /** The day [moment] fell on in [zone]; null for none. */
    fun localDay(moment: Instant?, zone: ZoneId): LocalDate? = moment?.atZone(zone)?.toLocalDate()

    // ----- goals -------------------------------------------------------------------------------------

    /** Episodes a day to watch [left] in [days] (today's counted), rounded up. */
    fun share(left: Int, days: Int): Int = if (days > 0) max(1, ceil(left / days.toDouble()).toInt()) else left

    /**
     * The plan to [last] (today at the earliest) for the episodes left ([minutes]: [durations]'), or null for a day passed
     * or nothing left.
     */
    fun goal(minutes: List<Double>, today: LocalDate, last: LocalDate, season: Int = 0): Goal? {
        val days = ChronoUnit.DAYS.between(today, last).toInt() + 1
        if (days < 1 || minutes.isEmpty()) return null
        val each = share(minutes.size, days)
        return Goal(last, days, each, minutes.take(each).sum(), season)
    }

    /**
     * The next season's premiere, its day and its season, from what TMDb says comes next ([Coming]: Próximamente's): a
     * later season's first episode, from tomorrow on (the plan ends on its eve); null otherwise.
     */
    fun premiere(coming: Coming?, today: LocalDate): Pair<LocalDate, Int>? {
        coming ?: return null
        val day = coming.day?.let { LocalDate.ofEpochDay(it) } ?: return null
        if (coming.episode != 1 || coming.season < 2 || !day.isAfter(today)) return null
        return day to coming.season
    }

    /**
     * The goals a series' page offers for the episodes left ([minutes]: [durations]'): the premiere's eve first when TMDb
     * dates one, then the spans from today, each with a pace of its own, up to the first one an episode a day fills, none
     * whose day takes longer than [LONGEST_DAY].
     */
    fun goals(minutes: List<Double>, today: LocalDate, premiere: Pair<LocalDate, Int>? = null): List<Goal> {
        val out = ArrayList<Goal>()
        premiere?.let { (day, season) -> goal(minutes, today, day.minusDays(1), season)?.let(out::add) }
        val paces = HashSet<Int>()
        for (span in SPANS) {
            val found = goal(minutes, today, today.plusDays(span - 1L)) ?: break
            if (found.share !in paces && found.minutes <= LONGEST_DAY && out.none { it.last == found.last }) {
                out += found
                paces += found.share
            }
            if (found.share <= 1) break
        }
        return out
    }

    // ----- where it stands ---------------------------------------------------------------------------

    /**
     * Where [plan] stands [today], from Jellyfin's episodes from its start on: left, those not watched yet; done, those
     * watched today (in [zone]); today's share, what was left this morning over the days left, today's included; the days
     * left with today's (under 1 once its last day has passed).
     */
    fun progress(plan: Plan, episodes: List<PlanEpisode>, today: LocalDate, zone: ZoneId): Progress {
        val counted = regular(episodes)
        val left = counted.count { !it.played }
        val done = counted.count { it.played && localDay(it.lastPlayed, zone) == today }
        val days = ChronoUnit.DAYS.between(today, plan.last).toInt() + 1
        return Progress(left, done, if (days > 0) share(left + done, days) else 0, days, plan.last)
    }

    /** Every episode watched, by its last day. */
    fun finished(state: Progress): Boolean = state.left == 0 && state.days >= 1

    /** Nothing left, or its last day passed: the plan ends. */
    fun over(state: Progress): Boolean = state.left == 0 || state.days < 1

    /** [items] with the first of [series] ([seriesOf]: the series an item is of) first, the rest in their order; and whether it was there. */
    fun <T> lead(items: List<T>, series: UUID, seriesOf: (T) -> UUID?): Pair<List<T>, Boolean> {
        val at = items.indexOfFirst { seriesOf(it) == series }
        if (at < 0) return items to false
        return (listOf(items[at]) + items.subList(0, at) + items.subList(at + 1, items.size)) to true
    }

    // ----- what the page and Inicio say --------------------------------------------------------------

    /** How [day] is said from [today]: hoy, mañana, the weekday within the week, else its date (the year when another). */
    fun spoken(day: LocalDate, today: LocalDate): ComingDay = when (ChronoUnit.DAYS.between(today, day)) {
        0L -> ComingDay.Today
        1L -> ComingDay.Tomorrow
        in 2L..6L -> ComingDay.Weekday(day)
        else -> ComingDay.Date(day, day.year != today.year)
    }

    /**
     * About how long: "unos 45 min" to five minutes under two hours, else "unas 2,5 h" to the half hour; "" when unknown.
     * Halves round to even, as Kodyfin's.
     */
    fun duration(minutes: Double, words: MarathonWords): String {
        if (minutes <= 0) return ""
        val rounded = max(5, (5 * Math.rint(minutes / 5)).toInt())
        if (rounded < 120) return words.minutes(rounded)
        val halves = Math.rint(minutes / 30).toInt()
        return words.hours((halves / 2).toString() + if (halves % 2 == 1) words.decimal + "5" else "")
    }

    fun until(day: LocalDate, today: LocalDate, words: MarathonWords): String = words.until(words.day(spoken(day, today)))

    /** A goal's choice: "Estreno de la T3, el 11 de diciembre", "Hasta el martes 8". */
    fun goalLabel(goal: Goal, today: LocalDate, words: MarathonWords): String =
        if (goal.season != 0) words.premiere(goal.season, words.day(spoken(goal.last.plusDays(1), today)))
        else until(goal.last, today, words).replaceFirstChar { it.uppercaseChar() }

    /** Its pace beside it: "2 al día · unos 90 min". */
    fun goalValue(goal: Goal, words: MarathonWords): String =
        listOf(words.perDay(goal.share), duration(goal.minutes, words)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** The plan made, as the page says it: "2 episodios al día, unos 90 min, hasta el 10 de diciembre". */
    fun summary(goal: Goal, today: LocalDate, words: MarathonWords): String =
        listOf(words.pace(goal.share), duration(goal.minutes, words), until(goal.last, today, words))
            .filter { it.isNotEmpty() }.joinToString(", ")

    /** What is left: "Te quedan 14 episodios, unas 10,5 h". */
    fun leftLine(minutes: List<Double>, words: MarathonWords): String =
        listOf(words.left(minutes.size), duration(minutes.sum(), words)).filter { it.isNotEmpty() }.joinToString(", ")

    /** A plan under way, on its series' page: "Hoy llevas 1 de 2 · 12 por ver hasta el jueves 10". */
    fun status(state: Progress, today: LocalDate, words: MarathonWords): String =
        words.today(state.done, max(state.share, state.done)) + " · " + words.toGo(state.left, until(state.last, today, words))

    /** Inicio's line for the day, what is still to watch of today's share: "Hoy te tocan 2 de «X»"; "" once it is watched. */
    fun notice(state: Progress, title: String, words: MarathonWords): String {
        val todo = state.share - state.done
        if (todo <= 0 || state.left <= 0) return ""
        return words.notice(min(todo, state.left), title)
    }
}
