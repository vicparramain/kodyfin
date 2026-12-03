package com.kodyfin.home.sync

/**
 * When the background sync runs (pure, so tests drive it with their own clock): [quietMs] after the
 * last change, so an app's burst of rows (Netflix rewrites several at once) is one sync; never later
 * than [maxWaitMs] after the first change still waiting, so changes that keep coming are not put off
 * for ever; never sooner than [gapMs] after the last sync began, so an app that rewrites its rows over
 * and over costs a sync every [gapMs] at most; and one at a time, what comes meanwhile waiting for the
 * next. A change is in Kodyfin's files within [maxWaitMs] or [gapMs], whichever is longer, and a sync's
 * own time. Milliseconds of one clock (SystemClock.elapsedRealtime).
 */
class SyncSchedule(
    private val quietMs: Long = 3_000,
    private val maxWaitMs: Long = 20_000,
    private val gapMs: Long = 20_000,
) {
    private var firstWaiting: Long? = null
    private var lastChange = 0L
    private var lastStart: Long? = null
    private var appsWaiting = false

    /** A sync in flight: nothing is due until it [finish]es. */
    var running = false
        private set

    /** Something Kodyfin's files show changed at [now]; [apps]: the installed apps, not only TvProvider's rows. */
    fun change(now: Long, apps: Boolean = false) {
        if (firstWaiting == null) firstWaiting = now
        lastChange = now
        appsWaiting = appsWaiting || apps
    }

    /** When the next sync is due, or null: nothing waits, or one is in flight. */
    fun due(): Long? {
        val first = firstWaiting ?: return null
        if (running) return null
        val due = minOf(lastChange + quietMs, first + maxWaitMs)
        return lastStart?.let { maxOf(due, it + gapMs) } ?: due
    }

    /** A sync begins at [now] and takes everything that waited; returns whether it reads the apps again. */
    fun start(now: Long): Boolean {
        running = true
        lastStart = now
        firstWaiting = null
        return appsWaiting.also { appsWaiting = false }
    }

    /** The sync in flight ended: what came meanwhile is due by the same rules. */
    fun finish() {
        running = false
    }
}
