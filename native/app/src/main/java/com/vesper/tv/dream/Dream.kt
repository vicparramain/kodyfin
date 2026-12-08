package com.vesper.tv.dream

import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import java.util.UUID

/**
 * The screensaver's sources, in the order they take turns (Kodyfin's): Seguir viendo, Mi lista, Top 10 de
 * la semana, then the new films and series alternately.
 */
enum class DreamSource { CONTINUE, MY_LIST, TOP10, NEW }

/** A title the screensaver shows, with the source whose line it carries ([rank] in the Top 10). */
data class DreamTitle(val title: Title, val source: DreamSource, val rank: Int? = null)

/** What the screensaver keeps of Inicio's rows and Mi lista ([DreamStore]); [myListSaved] in ms, null never. */
data class DreamRows(
    val resume: List<Title> = emptyList(),
    val myList: List<Title> = emptyList(),
    val myListSaved: Long? = null,
    val top10: List<Title> = emptyList(),
    val movies: List<Title> = emptyList(),
    val series: List<Title> = emptyList(),
    /** Mosaico's posters: Inicio's rows of posters and Mi lista's, each title once. */
    val posters: List<KeptPoster> = emptyList(),
    /** Reloj y agenda: what Próximamente last said comes of the followed series. */
    val upcoming: List<KeptComing> = emptyList(),
)

/** A title's poster as Mosaico keeps it: its name, and its picture's address at the cards' size. */
data class KeptPoster(val name: String, val art: String)

/** What comes next of a followed series (Próximamente's card): its name, season, episode and day (days since 1970). */
data class KeptComing(val name: String, val season: Int, val episode: Int, val day: Long?)

/**
 * The line over a title that says why it shows (Kodyfin's): "Seguir viendo · T2 E5 · quedan 17 min" (the
 * next episode without the time), "En tu lista" (and what is new in a series), "N.º 2 de la semana", "Nueva
 * esta semana" or "Nuevos episodios esta semana", else the row's name once older than a week.
 */
sealed interface DreamLine {
    data class Continue(val season: Int?, val episode: Int?, val leftMinutes: Int?) : DreamLine
    data class InList(val fresh: Fresh?) : DreamLine
    data class Ranked(val rank: Int) : DreamLine
    data class New(val series: Boolean, val thisWeek: Boolean) : DreamLine
}

object DreamOrder {
    /** "This week" for a new title, in seconds. */
    const val NEW_WITHIN_S = 7 * 24 * 3600L

    /**
     * The titles to show, in order: one from each source in turn, each title once (a series once, whatever
     * episode), with the line of the first source that has it wherever it comes in the turns. Titles
     * without a backdrop stay out.
     */
    fun slides(rows: DreamRows): List<DreamTitle> {
        val queues = listOf(
            rows.resume.map { DreamTitle(it, DreamSource.CONTINUE) },
            rows.myList.map { DreamTitle(it, DreamSource.MY_LIST) },
            rows.top10.mapIndexed { place, title -> DreamTitle(title, DreamSource.TOP10, place + 1) },
            alternate(rows.movies, rows.series).map { DreamTitle(it, DreamSource.NEW) },
        ).map { queue -> queue.filter { it.title.backdrop != null } }
        val owner = HashMap<String, DreamTitle>()
        for (queue in queues) for (entry in queue) owner.putIfAbsent(key(entry.title), entry)
        val pending = queues.map { ArrayDeque(it) }
        val shown = ArrayList<DreamTitle>()
        val seen = HashSet<String>()
        while (pending.any { it.isNotEmpty() }) {
            for (queue in pending) {
                while (queue.isNotEmpty()) {
                    val entry = queue.removeFirst()
                    val key = key(entry.title)
                    if (key in seen || owner[key] !== entry) continue
                    seen += key
                    shown += entry
                    break
                }
            }
        }
        return shown
    }

    /** The same titles from another one on: each time the screensaver starts, another first. */
    fun <T> rotate(shown: List<T>, start: Int): List<T> {
        if (shown.isEmpty()) return shown
        val from = start.mod(shown.size)
        return shown.drop(from) + shown.take(from)
    }

    /** What makes two entries one title here: a series and its episodes are one; a film is its name and year. */
    fun key(title: Title): String = when (title.kind) {
        Kind.EPISODE, Kind.SERIES -> "series|" + title.name.lowercase().trim()
        else -> "title|" + title.sameTitle()
    }

    /** [nowS] in seconds; [fresh] what is new in the series the household watches, when Vesper has heard it. */
    fun line(entry: DreamTitle, nowS: Long, fresh: Map<UUID, Fresh>): DreamLine {
        val title = entry.title
        return when (entry.source) {
            DreamSource.CONTINUE -> DreamLine.Continue(
                title.season.takeIf { title.kind == Kind.EPISODE }, title.episode.takeIf { title.kind == Kind.EPISODE },
                title.remainingMinutes)
            DreamSource.MY_LIST -> DreamLine.InList(if (title.kind == Kind.SERIES) fresh[title.id] else null)
            DreamSource.TOP10 -> DreamLine.Ranked(entry.rank ?: 0)
            DreamSource.NEW -> DreamLine.New(series = title.kind == Kind.SERIES,
                thisWeek = title.dateAdded?.let { nowS - it in 0..NEW_WITHIN_S } == true)
        }
    }

    fun <T> alternate(first: List<T>, second: List<T>): List<T> {
        val mixed = ArrayList<T>(first.size + second.size)
        for (at in 0 until maxOf(first.size, second.size)) {
            first.getOrNull(at)?.let { mixed += it }
            second.getOrNull(at)?.let { mixed += it }
        }
        return mixed
    }
}

/**
 * The screensaver's pace (Kodyfin's): the window fades in over a second and the first backdrop after it;
 * each backdrop stays still 20 s and crossfades into the next in 1.5 s, which starts loading 17 s before it
 * shows; the text fades out in 0.6 s as a crossfade starts and the next title's in as it ends.
 */
object DreamTiming {
    const val OPEN_MS = 1000
    const val STILL_MS = 20_000L
    const val CROSSFADE_MS = 1500
    const val TEXT_FADE_MS = 600
    const val PRELOAD_BEFORE_MS = 17_000L
    /** Mi lista asked by the screensaver itself, when no copy of a day is kept: once a day at most, 5 s at most. */
    const val LIST_KEEP_MS = 24 * 3600_000L
    const val LIST_WAIT_MS = 5_000L
}

/**
 * The burn-in guard of what never changes (the time, the date, the mark), all but invisible: every two
 * minutes, and only under a crossfade, they take the next of nine spots 2 px apart (where they show first,
 * then round it), as two copies trade places in 0.75 s each.
 */
object ClockGuard {
    const val MOVE_EVERY_MS = 120_000L
    const val TRADE_MS = 750
    const val STEP = 2
    private val SPOTS = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1)

    /** The offset of the [turn]th spot, in board px. */
    fun spot(turn: Int): Pair<Int, Int> = SPOTS[turn.mod(SPOTS.size)].let { (x, y) -> x * STEP to y * STEP }
}

/**
 * Whether a clear logo vanishes on the dark scrim (Kodyfin's logo.is_dark): the mean luma of its pixels
 * weighted by their alpha, under [DARK]. A dark one gives way to the name.
 */
object LogoTone {
    const val DARK = 0.30

    /** Non-premultiplied ARGB pixels; null when every pixel is clear. */
    fun luma(pixels: IntArray): Double? {
        var total = 0.0
        var weight = 0.0
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha == 0) continue
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            total += (0.2126 * red + 0.7152 * green + 0.0722 * blue) * alpha
            weight += alpha
        }
        return if (weight == 0.0) null else total / weight / 255.0
    }

    fun dark(pixels: IntArray): Boolean = luma(pixels)?.let { it < DARK } == true
}
