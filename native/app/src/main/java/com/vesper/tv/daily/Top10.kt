package com.vesper.tv.daily

import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

/**
 * Top 10 de la semana (Kodyfin's discovery.top_ten): TMDb's trending films and series this week that the
 * library has and the household has not finished, ranked as TMDb ranks them, and a few more to stand in
 * for those finished later the same day. Made once a day by [DailyKeeper], never as Inicio loads.
 */
object Top10 {
    const val SHOWN = 10
    /** Titles kept beyond the ten (Kodyfin's TOP_SPARE). */
    const val SPARE = 4
    /** TMDb's pages read at most: two usually give the ten. */
    const val PAGES = 5
    /** Fewer than this and Inicio shows no Top 10: a ranking of two says little. */
    const val FEWEST = 3
    /** A list made this many days ago still shows while today's is not made yet. */
    const val KEEP_DAYS = 3

    private const val HEAD = "vesper-top10 1"

    /** The library's titles among [trending], in its order, one per title, none in [finished]. */
    fun rank(trending: List<TmdbRef>, index: ServerIndex, finished: Set<UUID>): List<UUID> =
        trending.mapNotNull { index.find(it) }.distinct().filter { it !in finished }.take(SHOWN + SPARE)

    /** The day's list as kept: the day it was made (days since 1970), then an id a line. */
    fun write(day: Long, ids: List<UUID>): String = buildString {
        append(HEAD).append(' ').append(day).append('\n')
        ids.forEach { append(it).append('\n') }
    }

    fun read(text: String): Pair<Long, List<UUID>>? {
        val lines = text.lines()
        val head = lines.firstOrNull() ?: return null
        if (!head.startsWith("$HEAD ")) return null
        val day = head.removePrefix("$HEAD ").trim().toLongOrNull() ?: return null
        val ids = lines.drop(1).mapNotNull { line -> line.trim().takeIf { it.isNotEmpty() }?.let { runCatching { UUID.fromString(it) }.getOrNull() } }
        return day to ids
    }

    /** The ids Inicio ranks today: the list kept, while it is at most [KEEP_DAYS] old. */
    fun current(kept: Pair<Long, List<UUID>>?, today: Long): List<UUID> =
        kept?.takeIf { (day, _) -> today - day in 0..KEEP_DAYS }?.second.orEmpty()
}
