package com.vesper.tv.player

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The player's times as the boards write them (docs/redesign: Reproductor, ReproductorPausa). */
object PlayerTime {
    private val CLOCK = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT)

    /** "1:32", "1:12:40": where it is, or how long something lasts. */
    fun of(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000L
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }

    /** "−22:38": what is left, with a true minus sign. */
    fun left(position: Long, duration: Long) = "−" + of((duration - position).coerceAtLeast(0L))

    /** The clock at [at] (epoch ms), on 24 hours: "21:50". */
    fun clock(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(Instant.ofEpochMilli(at).atZone(zone))

    /** When it ends if it goes on now: the clock plus what is left. */
    fun endsAt(now: Long, position: Long, duration: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        clock(now + (duration - position).coerceAtLeast(0L), zone)
}
