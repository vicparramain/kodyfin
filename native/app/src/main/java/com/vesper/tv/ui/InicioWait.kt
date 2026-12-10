package com.vesper.tv.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How Inicio waits for Jellyfin (InicioWaitTest). As Android's home Vesper starts with the TV, often before its network:
 * Inicio's first listing failed, and Jellyfin's error showed on a dark ground until a later try answered (the TV's boot,
 * 9 December 2026). So Vesper's cover (EntryCover) holds while the first listing has not come: [GRACE_MS] from Vesper's
 * start once a try has failed, [SLOW_MS] more while a first try goes on with none failed (a slow listing, as after an
 * install, is no absent Jellyfin). Past it Inicio shows the apps alone with a word of what is missing, and keeps asking:
 * after [FIRST_RETRY_MS], doubling up to [LAST_RETRY_MS], and at once when a network comes (NetworkWake).
 */
internal object InicioWait {
    const val GRACE_MS = 30_000L
    const val SLOW_MS = 30_000L
    const val FIRST_RETRY_MS = 2_000L
    const val LAST_RETRY_MS = 30_000L

    /** The cover's line, what it waits for, comes once the cover has held this long. */
    const val WORDS_MS = 6_000L

    /** What is left of [GRACE_MS] for a first listing that starts [sinceStartMs] after Vesper's start. */
    fun graceLeft(sinceStartMs: Long): Long = (GRACE_MS - sinceStartMs).coerceIn(0L, GRACE_MS)

    /**
     * Asks [attempt] until it answers (not null), and gives the answer to [heard]. A try that fails waits for the next
     * [FIRST_RETRY_MS], doubling up to [LAST_RETRY_MS], or until [wakes] says a network came: then it asks at once, and
     * the waits start again from the shortest. Once [graceMs] has passed with no answer [away] runs, a try under way
     * going on meanwhile, and again after each try that fails from then on; if no try had failed by then, only once one
     * does or [SLOW_MS] more have passed.
     */
    suspend fun <T : Any> untilHeard(attempt: suspend () -> T?, wakes: ReceiveChannel<Unit>, graceMs: Long,
                                     away: suspend () -> Unit, heard: suspend (T) -> Unit) = coroutineScope {
        val failed = CompletableDeferred<Unit>()
        val grace = launch {
            delay(graceMs)
            withTimeoutOrNull(SLOW_MS) { failed.await() }
            away()
        }
        var wait = FIRST_RETRY_MS
        while (true) {
            // Only a network that comes during this try, or after it, asks again at once
            while (wakes.tryReceive().isSuccess) Unit
            val answer = attempt()
            if (answer != null) {
                grace.cancel()
                heard(answer)
                return@coroutineScope
            }
            failed.complete(Unit)
            if (grace.isCompleted) away()
            val woken = withTimeoutOrNull(wait) { wakes.receive() } != null
            wait = if (woken) FIRST_RETRY_MS else (wait * 2).coerceAtMost(LAST_RETRY_MS)
        }
    }
}
