package com.vesper.tv.daily

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import java.time.LocalDate
import java.util.UUID

/** A film the household finished: its TMDb id and the collection the server names for it, when trusted (Sagas.ownCollection). */
data class FinishedFilm(val tmdb: String, val collection: String?)

/**
 * The day's Termina la saga as kept: the next films in order, and the sagas' other films not seen, which
 * Porque viste leaves out; and the next films the library lacks (their TMDb ids, the same order), which a
 * service of the household's may have (daily/Outside.kt).
 */
data class SagaPicks(val day: Long, val next: List<UUID>, val rest: Set<UUID>, val gaps: List<Int> = emptyList())

/**
 * Termina la saga (Kodyfin's discovery.sagas): the next film of each saga the household began, the saga
 * continued most lately first. Made once a day by [DailyKeeper] from the films finished, their TMDb
 * collections and the collections' films (Sagas' cache), never as Inicio loads.
 */
object FinishSagas {
    /** Cards the row shows, and those kept to stand in for films begun later the same day. */
    const val SHOWN = 20
    const val SPARE = 6
    /** Films whose collection TMDb is asked for in a day, the latest finished first (Kodyfin's FILMS_A_DAY). */
    const val FILMS_A_DAY = 100
    /** The films finished it reads, the latest first. */
    const val FINISHED_LIMIT = 1000
    /** A list made this many days ago still shows while today's is not made yet. */
    const val KEEP_DAYS = 3

    private const val HEAD = "vesper-sagas 1"

    /**
     * The film to watch next in a saga, [parts] its released films' TMDb ids in order: the first not finished
     * after the last finished one, else one left out before it. None when the saga is done, not begun, or its
     * next film is not in the library: a film is never skipped to offer a later one.
     */
    fun nextPart(parts: List<String>, finished: Set<String>, inLibrary: (String) -> Boolean): String? {
        val last = parts.indexOfLast { it in finished }
        if (last < 0) return null
        for (film in parts.drop(last + 1) + parts.take(last)) {
            if (!inLibrary(film)) return null
            if (film !in finished) return film
        }
        return null
    }

    /**
     * The film to watch next in a saga when the library lacks it ([nextPart]'s walk, which stops there): its
     * TMDb id, for the household's services (Kodyfin's outside.gaps); none when the library has the next one.
     * A film finished is never offered again, whether the library still has it or not.
     */
    fun gapPart(parts: List<String>, finished: Set<String>, inLibrary: (String) -> Boolean): String? {
        val last = parts.indexOfLast { it in finished }
        if (last < 0) return null
        val next = (parts.drop(last + 1) + parts.take(last)).firstOrNull { it !in finished } ?: return null
        return next.takeIf { !inLibrary(it) }
    }

    /**
     * The next film of each saga begun ([finished]: the latest first, so a saga's place is its latest film's),
     * as the library's ids, and the sagas' other films the household has not seen. [collectionOf] holds each
     * finished film's collection ("" for none); [parts] each collection's films with their release dates, in
     * order; [day] today (days since 1970), as a film not out yet is no next film.
     */
    fun pick(finished: List<FinishedFilm>, collectionOf: Map<String, String>, parts: Map<String, List<Pair<String, String>>>,
             day: Long, index: ServerIndex): SagaPicks {
        val today = LocalDate.ofEpochDay(day).toString()
        val seen = finished.map { it.tmdb }.toSet()
        val find = { film: String -> film.toIntOrNull()?.let { index.find(TmdbRef(Kind.MOVIE, it)) } }
        val next = ArrayList<UUID>()
        val rest = LinkedHashSet<UUID>()
        val gaps = ArrayList<Int>()
        for (collection in finished.mapNotNull { collectionOf[it.tmdb]?.takeIf(String::isNotEmpty) }.distinct()) {
            val released = parts[collection]?.filter { (_, date) -> date.isNotEmpty() && date <= today }?.map { it.first } ?: continue
            val chosen = nextPart(released, seen) { find(it) != null }
            released.filter { it != chosen && it !in seen }.mapNotNullTo(rest) { find(it) }
            chosen?.let(find)?.takeIf { it !in next }?.let { next += it }
            gapPart(released, seen) { find(it) != null }?.toIntOrNull()?.takeIf { it !in gaps }?.let { gaps += it }
        }
        return SagaPicks(day, next.take(SHOWN + SPARE), rest - next.toSet(), gaps.take(SHOWN))
    }

    /**
     * The day's picks as kept: the day (days since 1970), then "n <id>" for a next film, "r <id>" for the rest
     * and "g <TMDb id>" for a next film the library lacks.
     */
    fun write(picks: SagaPicks): String = buildString {
        append(HEAD).append(' ').append(picks.day).append('\n')
        picks.next.forEach { append("n ").append(it).append('\n') }
        picks.rest.forEach { append("r ").append(it).append('\n') }
        picks.gaps.forEach { append("g ").append(it).append('\n') }
    }

    fun read(text: String): SagaPicks? {
        val lines = text.lines()
        val head = lines.firstOrNull() ?: return null
        if (!head.startsWith("$HEAD ")) return null
        val day = head.removePrefix("$HEAD ").trim().toLongOrNull() ?: return null
        val next = ArrayList<UUID>()
        val rest = LinkedHashSet<UUID>()
        val gaps = ArrayList<Int>()
        for (line in lines.drop(1)) {
            if (line.startsWith("g ")) {
                line.drop(2).trim().toIntOrNull()?.let { gaps += it }
                continue
            }
            val id = runCatching { UUID.fromString(line.drop(2).trim()) }.getOrNull() ?: continue
            when {
                line.startsWith("n ") -> next += id
                line.startsWith("r ") -> rest += id
            }
        }
        return SagaPicks(day, next, rest, gaps)
    }

    /** The picks Inicio shows today: those kept, while at most [KEEP_DAYS] old. */
    fun current(kept: SagaPicks?, today: Long): SagaPicks? = kept?.takeIf { today - it.day in 0..KEEP_DAYS }
}
