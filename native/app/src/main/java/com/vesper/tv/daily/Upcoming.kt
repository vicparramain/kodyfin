package com.vesper.tv.daily

import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.tmdb.SeriesNext
import java.time.LocalDate
import java.util.UUID

/** The day's Próximamente as kept: the followed series (the library's ids) in the row's order, each with what comes. */
data class UpcomingList(val day: Long, val series: List<Pair<UUID, Coming>>)

/** How a day to come is said: hoy, mañana, el viernes 4 within the week, el 16 de enero, en 2027, or not at all. */
sealed interface ComingDay {
    data object Today : ComingDay
    data object Tomorrow : ComingDay
    data class Weekday(val date: LocalDate) : ComingDay
    data class Date(val date: LocalDate, val withYear: Boolean) : ComingDay
    data class Year(val year: Int) : ComingDay
    data object Unknown : ComingDay
}

/**
 * Próximamente (docs/redesign: InicioProximamente; Kodyfin's kodyfin.upcoming): what comes next of the
 * series the household follows, those in Mi lista and those played in the last [PLAYED_DAYS] days, by
 * TMDb's next episode, else a season it announces. Made once a day by [DailyKeeper] (a request a series),
 * never as Inicio loads. Pure.
 */
object Upcoming {
    /** Cards the row shows. */
    const val SHOWN = 20
    /** Followed: played this lately, or in Mi lista (Kodyfin's). */
    const val PLAYED_DAYS = 60L
    /** Series asked of TMDb in a day, the latest followed first. */
    const val ASKED = 60
    /** A list made this many days ago still shows while today's is not made yet. */
    const val KEEP_DAYS = 3L
    /** Within this many days a day is said whole; further, TMDb's dates are often placeholders: the year alone. */
    const val NEAR_DAYS = 120L

    /** TMDb's statuses of a series that goes on, whose next season may be announced. */
    private val GOES_ON = setOf("Returning Series", "In Production", "Planned")
    private const val HEAD = "vesper-upcoming 1"

    /**
     * What comes next of a series as of [today] (days since 1970): TMDb's next episode, with its day or
     * none yet; else, for a series that goes on, the first season after the last aired that TMDb lists.
     * Nothing for one that ended, a special, or a next episode whose day has passed (TMDb not moved on yet:
     * a date passed says nothing, as Kodyfin's).
     */
    fun next(found: SeriesNext, today: Long): Coming? {
        found.next?.let { next ->
            if (next.season <= 0) return null
            val day = dayOf(next.date) ?: return Coming(next.season, next.episode, null)
            return if (day >= today) Coming(next.season, next.episode, day) else null
        }
        if (found.status !in GOES_ON) return null
        val last = found.last?.season ?: 0
        val (season, date) = found.seasons.filter { (number, _) -> number > 0 && number > last }.minByOrNull { it.first } ?: return null
        return Coming(season, 1, dayOf(date)?.takeIf { it >= today })
    }

    /** "2027-01-16" as days since 1970; null for none or one unreadable. */
    fun dayOf(date: String): Long? = runCatching { LocalDate.parse(date.trim()).toEpochDay() }.getOrNull()

    /**
     * The row's order: what has a day, the soonest first, then what has none in the order followed (the
     * latest played first); a series in two copies once. At most [SHOWN].
     */
    fun order(found: List<Pair<UUID, Coming>>): List<Pair<UUID, Coming>> =
        found.distinctBy { it.first }.sortedWith(compareBy(nullsLast()) { it.second.day }).take(SHOWN)

    /** How [day] is said as of [today]. */
    fun spoken(day: Long?, today: Long): ComingDay {
        day ?: return ComingDay.Unknown
        val date = LocalDate.ofEpochDay(day)
        return when (day - today) {
            0L -> ComingDay.Today
            1L -> ComingDay.Tomorrow
            in 2L..6L -> ComingDay.Weekday(date)
            in 7L..NEAR_DAYS -> ComingDay.Date(date, date.year != LocalDate.ofEpochDay(today).year)
            else -> if (day > today) ComingDay.Year(date.year) else ComingDay.Unknown
        }
    }

    /** As kept in the app's files: the day it was made, then a series a line (id, season, episode, day or -). */
    fun write(list: UpcomingList): String = buildString {
        append(HEAD).append(' ').append(list.day).append('\n')
        for ((id, coming) in list.series) {
            append(id).append('\t').append(coming.season).append('\t').append(coming.episode).append('\t')
                .append(coming.day?.toString() ?: "-").append('\n')
        }
    }

    fun read(text: String): UpcomingList? {
        val lines = text.lines()
        val head = lines.firstOrNull() ?: return null
        if (!head.startsWith("$HEAD ")) return null
        val day = head.removePrefix("$HEAD ").trim().toLongOrNull() ?: return null
        val series = lines.drop(1).mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 4) return@mapNotNull null
            val id = runCatching { UUID.fromString(parts[0].trim()) }.getOrNull() ?: return@mapNotNull null
            val season = parts[1].toIntOrNull() ?: return@mapNotNull null
            val episode = parts[2].toIntOrNull() ?: return@mapNotNull null
            id to Coming(season, episode, parts[3].trim().takeIf { it != "-" }?.toLongOrNull())
        }
        return UpcomingList(day, series)
    }

    /** What Inicio shows today: the list kept, while at most [KEEP_DAYS] old, without the days passed since. */
    fun current(kept: UpcomingList?, today: Long): UpcomingList? {
        kept ?: return null
        if (today - kept.day !in 0..KEEP_DAYS) return null
        return kept.copy(series = kept.series.filter { (_, coming) -> coming.day == null || coming.day >= today })
    }

    /** The told file's text: today's day, then the series already named under the clock today, one a line. */
    fun writeTold(day: Long, ids: Collection<UUID>): String = buildString {
        append(day).append('\n')
        ids.forEach { append(it).append('\n') }
    }

    /** The series named today, from the told file's text; none when it is of another day. */
    fun readTold(text: String?, today: Long): Set<UUID> {
        val lines = text?.lines() ?: return emptySet()
        if (lines.firstOrNull()?.trim()?.toLongOrNull() != today) return emptySet()
        return lines.drop(1).mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }.toSet()
    }
}
