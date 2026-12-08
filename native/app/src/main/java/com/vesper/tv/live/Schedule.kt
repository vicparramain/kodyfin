package com.vesper.tv.live

import kotlin.math.ceil

/** The programmes kept ([LiveKeeper]), by channel key, each channel's in time order with no overlaps ([Schedule.tidy]). */
class Guide(val made: Long, val channels: Map<String, List<Programme>>) {
    operator fun get(key: String): List<Programme> = channels[key].orEmpty()

    companion object {
        val EMPTY = Guide(0, emptyMap())
    }
}

/** What is on, what comes after and how long is left: the strip's "Ahora · … · quedan 32 min", "Después · 22:30 · …". */
object Schedule {
    /** A channel's programmes in time order, those of no length and the repeated gone, one cut where the next starts. */
    fun tidy(programmes: List<Programme>): List<Programme> {
        val sorted = programmes.filter { it.stop > it.start }.sortedWith(compareBy({ it.start }, { it.stop }))
        val out = ArrayList<Programme>(sorted.size)
        for (programme in sorted) {
            val last = out.lastOrNull()
            when {
                last == null -> out.add(programme)
                programme.start == last.start -> out[out.lastIndex] = if (programme.stop > last.stop) programme else last
                programme.start < last.stop -> {
                    // Overlapping: the earlier one ends where this one starts
                    out[out.lastIndex] = last.copy(stop = programme.start)
                    out.add(programme)
                }
                else -> out.add(programme)
            }
        }
        return out
    }

    /** What is on at [at] (seconds): the programme that started and has not ended. */
    fun now(programmes: List<Programme>, at: Long): Programme? = programmes.firstOrNull { it.start <= at && at < it.stop }

    /** What comes after what is on at [at]; with nothing on, the next to start. */
    fun after(programmes: List<Programme>, at: Long): Programme? {
        val current = now(programmes, at)
        val from = current?.stop ?: at
        return programmes.firstOrNull { it.start >= from && it !== current }
    }

    /** How much of [programme] has gone by at [at], 0 to 1. */
    fun progress(programme: Programme, at: Long): Float {
        val length = programme.stop - programme.start
        if (length <= 0) return 0f
        return ((at - programme.start).toFloat() / length).coerceIn(0f, 1f)
    }

    /** Whole minutes left of [programme] at [at], rounded up: a programme still on has at least one. */
    fun minutesLeft(programme: Programme, at: Long): Int = ceil((programme.stop - at).coerceAtLeast(0L) / 60.0).toInt()

    /** The programmes that overlap [from] to [to]. */
    fun window(programmes: List<Programme>, from: Long, to: Long): List<Programme> =
        programmes.filter { it.stop > from && it.start < to }

    /** When the last programme kept ends (0 for none): a guide that ends soon is asked for again. */
    fun until(programmes: List<Programme>): Long = programmes.maxOfOrNull { it.stop } ?: 0L

    /**
     * Programmes asked for again ([fresh]) over those kept: the kept ones before the fresh ones start stay, the rest
     * give way; [from] drops what ended before it.
     */
    fun merge(kept: List<Programme>, fresh: List<Programme>, from: Long): List<Programme> {
        if (fresh.isEmpty()) return kept.filter { it.stop > from }
        val first = fresh.minOf { it.start }
        return tidy(kept.filter { it.stop > from && it.start < first } + fresh.filter { it.stop > from })
    }
}

/**
 * The guide's grid (docs/redesign: Guia): a ruler of five half hours across 1404 px, each programme as wide as it lasts.
 * Times are seconds since the epoch; [offset] is the local zone's offset from UTC (the ruler's half hours are local).
 */
object GuideGrid {
    /** The ruler's marks, every half hour. */
    const val STEP = 30 * 60L
    /** What the ruler shows at once. */
    const val SPAN = 5 * STEP

    /** The half hour at or before [at], local. */
    fun halfHour(at: Long, offset: Long): Long = Math.floorDiv(at + offset, STEP) * STEP - offset

    /**
     * Where the ruler starts so that a programme starting at [start] shows: moved back to its half hour when it starts
     * before the ruler (never before [earliest]), on by half hours while it starts in the ruler's last half hour.
     */
    fun follow(windowStart: Long, start: Long, earliest: Long, offset: Long): Long {
        var window = windowStart
        if (start < window) window = maxOf(earliest, halfHour(start, offset))
        while (start >= window + SPAN - STEP) window += STEP
        return window
    }

    /**
     * Which of a row's programmes the focus takes at [time]: the one on then, else the first after it, else the last
     * before it; -1 for a row with none.
     */
    fun indexAt(programmes: List<Programme>, time: Long): Int {
        if (programmes.isEmpty()) return -1
        val on = programmes.indexOfFirst { it.start <= time && time < it.stop }
        if (on >= 0) return on
        val after = programmes.indexOfFirst { it.start > time }
        return if (after >= 0) after else programmes.lastIndex
    }
}
