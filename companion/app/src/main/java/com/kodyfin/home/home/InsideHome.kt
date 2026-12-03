package com.kodyfin.home.home

/**
 * The remote's Home inside Kodyfin, caught by the key filter before Google TV's launcher starts (0.8.0):
 * pure, so tests drive it; RedirectService passes each Home key event and whether Kodyfin is in front.
 *
 * The system acts on Home as the key goes up (its long press while it is held), and an accessibility
 * service must answer each key event as it comes: so the press is taken whole or not at all, decided at
 * its first down. A press taken never reaches the system: its up says what it was.
 * - Taken only when Kodi is in front (no other app, no screensaver, no press of the cover in flight):
 *   everywhere else Home stays the system's, and the cover stands in as before.
 * - A short press is Kodyfin's: Inicio, the way Kodyfin moves.
 * - A long one, [longPressMs] or more, is what Google TV does on its own long press, which the companion
 *   then plays itself (Android TV's: all apps, the system's home app asked for them).
 * - A canceled press does nothing; a press begun before the filter was on goes on to the system whole.
 */
class InsideHome(private val longPressMs: Long) {
    enum class Verdict {
        /** Not ours: the system gets it. */
        PASS,

        /** Ours, nothing to do yet (its down, a repeat, a canceled up). */
        TAKE,

        /** Ours, released: Kodyfin's Inicio. */
        SHORT,

        /** Ours, held [longPressMs] or more: Google TV's long press. */
        LONG,
    }

    /** The down time of the press taken, while it is held. */
    private var taken: Long? = null

    /**
     * A press taken is held: the key filter must stay on until its up, or the up alone would reach the
     * system, which goes home on an up.
     */
    val holding: Boolean
        get() = taken != null

    /**
     * One Home key event: [down] (else up), its [repeatCount], [downTimeMs] and [eventTimeMs] (the event's
     * own times, uptime ms), whether it was [canceled], and whether Kodyfin is in front now ([inKodyfin]).
     */
    fun onKey(down: Boolean, repeatCount: Int, downTimeMs: Long, eventTimeMs: Long, canceled: Boolean,
              inKodyfin: Boolean): Verdict {
        if (down) {
            if (repeatCount > 0) return if (taken == downTimeMs) Verdict.TAKE else Verdict.PASS
            if (!inKodyfin) {
                taken = null
                return Verdict.PASS
            }
            taken = downTimeMs
            return Verdict.TAKE
        }
        if (taken != downTimeMs) return Verdict.PASS
        taken = null
        return when {
            canceled -> Verdict.TAKE
            eventTimeMs - downTimeMs >= longPressMs -> Verdict.LONG
            else -> Verdict.SHORT
        }
    }
}
