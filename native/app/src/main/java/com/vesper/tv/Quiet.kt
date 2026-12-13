package com.vesper.tv

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * Whether the household is busy, for the work done in the background (Kodyfin's QUIET_FOR): a key in the
 * last [QUIET_FOR_MS], or a video playing. MainActivity tells it both; the daily work and the weather wait
 * for it before each request, so a user coming back waits at most one short step.
 */
object Quiet {
    const val QUIET_FOR_MS = 10_000L

    @Volatile
    var playing = false

    @Volatile
    private var lastKey = SystemClock.uptimeMillis()

    fun touch() {
        lastKey = SystemClock.uptimeMillis()
    }

    /** When the last key came (SystemClock.uptimeMillis): Inicio's atmosphere draws less for a moment after one. */
    val lastKeyAt: Long get() = lastKey

    fun now(): Boolean = !playing && SystemClock.uptimeMillis() - lastKey >= QUIET_FOR_MS

    /** Until nobody has pressed a key for a while and nothing plays, looking once a second. */
    suspend fun await() {
        while (!now()) delay(1_000)
    }
}
