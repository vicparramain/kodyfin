package com.vesper.tv.sonos

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * The night's hours of the automatic switches: from [from] o'clock (22, 23, 0 or 1; 23 by default, Kodyfin's NIGHT_FROM)
 * until 7:00 (NIGHT_UNTIL), local time in [zone].
 */
class SoundbarHours(val from: Int, private val zone: ZoneId) {
    /** Whether the hours hold at [wall] (epoch ms). */
    fun hold(wall: Long): Boolean {
        val time = Instant.ofEpochMilli(wall).atZone(zone)
        val minutes = time.hour * 60 + time.minute
        val start = from * 60
        val end = UNTIL * 60
        return if (start > end) minutes >= start || minutes < end else minutes in start until end
    }

    /** The next 7:00 after [wall]: until then a switch turned off at night stays off. */
    fun nextMorning(wall: Long): Long = next(wall, UNTIL)

    /** How long from [wall] until the hours begin or end, whichever comes first. */
    fun untilChange(wall: Long): Long = minOf(next(wall, from), next(wall, UNTIL)) - wall

    private fun next(wall: Long, hour: Int): Long {
        val time = Instant.ofEpochMilli(wall).atZone(zone)
        var at = time.toLocalDate().atTime(hour, 0).atZone(zone)
        if (!at.isAfter(time)) at = time.toLocalDate().plusDays(1).atTime(hour, 0).atZone(zone)
        return at.toInstant().toEpochMilli()
    }

    companion object {
        /** The starts Ajustes offers, as the screensaver's night offers its own. */
        val CHOICES = listOf(22, 23, 0, 1)
        const val DEFAULT = 23
        const val UNTIL = 7

        fun valid(from: Int) = if (from in CHOICES) from else DEFAULT
    }
}

/**
 * One switch's automatic memory (Kodyfin's sonos.Nights, for each of the two: Modo noche automático and Mejora de diálogos
 * automática), apart from the speaker: the soundbar reads and sets, and tells it what it found and did.
 *
 * A play that starts in the night's hours turns the switch on when it is off, and Vesper puts it back [PUT_BACK_AFTER_MS]
 * after the play ends (another starting meanwhile keeps it), at once as Vesper leaves the front, or as a play starts by
 * day: Sonos keeps the switch on for the TV's other apps and the next day, so what the night turned on is put back. Never
 * what the household set: a switch found on already is never put back, and one turned off at night, in Vesper or in
 * Sonos's own app (found off by the next play or by the put back), stays off until the morning.
 *
 * Kept: [auto], Vesper turned the switch on itself and puts it back; [held], until when (wall clock, epoch ms) a switch
 * turned off by hand keeps the night from turning it on again. [backAt] (the device's uptime, not kept): when to put back
 * what the night turned on.
 */
class Auto(var auto: Boolean = false, var held: Long = 0L) {
    var backAt: Long? = null
        private set

    enum class Start {
        /** Read the switch, then [found]. */
        READ,

        /** Put back what the night turned on (a play starts by day), then [putBack]. */
        BACK,
    }

    /** A play starts at [wall]: what to do, or nothing. [enabled]: the household's automatic switch in Ajustes. */
    fun started(wall: Long, hours: SoundbarHours, enabled: Boolean): Start? {
        // What was due waits for this play's end
        backAt = null
        return if (hours.hold(wall)) {
            if (enabled && wall >= held) Start.READ else null
        } else {
            if (auto) Start.BACK else null
        }
    }

    /** What the read said as a play starts in the night's hours: true to turn the switch on. */
    fun found(on: Boolean, wall: Long, hours: SoundbarHours): Boolean {
        if (on) return false
        if (auto) {
            // Vesper turned it on, and it is off: the household turned it off meanwhile (Sonos's app)
            touched(false, wall, hours)
            return false
        }
        return true
    }

    fun turnedOn() {
        auto = true
    }

    /** The play ended at [now] (uptime): what the night turned on goes after [PUT_BACK_AFTER_MS]. */
    fun stopped(now: Long) {
        if (auto) backAt = now + PUT_BACK_AFTER_MS
    }

    fun due(now: Long): Boolean = auto && backAt?.let { now >= it } == true

    fun putBack() {
        auto = false
        backAt = null
    }

    /** The speaker did not take the put back: again after [RETRY_MS]. */
    fun retry(now: Long) {
        backAt = now + RETRY_MS
    }

    /** The household flipped the switch: theirs from then on. Turned off at night, the night leaves it off until the morning. */
    fun touched(on: Boolean, wall: Long, hours: SoundbarHours) {
        auto = false
        backAt = null
        held = if (!on && hours.hold(wall)) hours.nextMorning(wall) else 0L
    }

    fun json(): JSONObject = JSONObject().put("auto", auto).put("held", held)

    companion object {
        /** After the play ends: the next episode or film starting meanwhile keeps it on. */
        const val PUT_BACK_AFTER_MS = 60_000L

        /** Before a put back the speaker did not take is tried again. */
        const val RETRY_MS = 10 * 60_000L

        fun of(json: JSONObject?): Auto = Auto(json?.optBoolean("auto") == true, json?.optLong("held") ?: 0L)
    }
}
