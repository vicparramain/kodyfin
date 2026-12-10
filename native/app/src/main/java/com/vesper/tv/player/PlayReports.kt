package com.vesper.tv.player

import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Which playstate route a report takes: POST /Sessions/Playing, /Sessions/Playing/Progress, /Sessions/Playing/Stopped. */
enum class ReportKind(val label: String) { START("start"), PROGRESS("progress"), STOPPED("stopped") }

/**
 * One report to Jellyfin as it goes (jellyfin/PlayState.kt makes the SDK's body of it): the item and the media source
 * played, the play's own session id, where playback is in ticks, whether it waits paused, and Jellyfin's indexes of the
 * audio and the subtitles playing (-1 for none, null when they cannot be told). [failed]: a Stopped report of a play
 * that broke, whose position Jellyfin then leaves alone.
 */
data class PlayReport(
    val kind: ReportKind,
    val itemId: UUID,
    val mediaSourceId: String?,
    val playSessionId: String,
    val positionTicks: Long,
    val paused: Boolean = false,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val failed: Boolean = false,
    /** Why it went ("tick", "pause", "seek", "tracks"...), for the log alone. */
    val why: String = kind.label,
)

/** What a play is of: the item, its media source, its length as Jellyfin knows it and where its credits begin. */
data class ReportedTitle(val itemId: UUID, val mediaSourceId: String?, val runtimeTicks: Long?, val creditsAtMs: Long?)

/** Where playback is as a report says it, read from the player on its own thread. */
data class Moment(
    val positionMs: Long,
    val durationMs: Long,
    /** Paused by anyone (playWhenReady off); a stall while it should play is no pause. */
    val paused: Boolean,
    /** Jellyfin's index of the audio playing, -1 for none, null when it cannot be told (StreamIndexes). */
    val audio: Int?,
    /** Jellyfin's index of the subtitles on screen, -1 for none (the translation's lines too), null when it cannot be told. */
    val subtitle: Int?,
)

/** The reports' numbers and the two rules they follow, kept pure for the tests. */
object ReportRules {
    /** Jellyfin counts time in ticks of 100 ns: 10 000 a millisecond. */
    const val TICKS_PER_MS = 10_000L

    /** A progress report while it plays, this often (as Jellyfin's own apps). */
    const val EVERY_MS = 10_000L

    /**
     * While the video waits paused, one this often keeps the play alive: the server ends by itself a play it has not
     * heard from in five minutes (SessionManager's idle check), and a pause screen may stay longer.
     */
    const val PAUSED_EVERY_MS = 60_000L

    /** A Stopped report that failed is tried once more, after this pause. */
    const val RETRY_MS = 2_000L

    fun ticks(ms: Long): Long = ms.coerceAtLeast(0L) * TICKS_PER_MS

    /** Whether a tick brings a progress report, [sinceMs] after the last report of the play went. */
    fun progressDue(sinceMs: Long, paused: Boolean): Boolean = sinceMs >= if (paused) PAUSED_EVERY_MS else EVERY_MS

    /**
     * Where a Stopped report says the play ended: where playback is, or the title's end once its credits have begun.
     * Kodyfin's rule: a title past its sure credits mark (SkipPlans.watchedFrom: the file's chapters, the segment
     * databases') is watched, which Kodyfin marked itself (skips.py); Vesper says the end instead, and Jellyfin marks a
     * title played by itself past MaxResumePct (90 % by default). Without such a mark, the card's 30 s before the end is
     * past 90 % already.
     */
    fun stoppedTicks(title: ReportedTitle, moment: Moment): Long {
        val credits = title.creditsAtMs
        if (credits == null || moment.positionMs < credits) return ticks(moment.positionMs)
        return title.runtimeTicks?.takeIf { it > 0 } ?: ticks(maxOf(moment.durationMs, moment.positionMs))
    }
}

/**
 * One title's plays as Jellyfin hears them: Start as it first plays; Progress every 10 s while it plays (every 60 s
 * while it waits paused) and at once on a pause, a resume, a seek or another track; Stopped once as it ends. Vesper asks
 * no PlaybackInfo, so each play gets its own PlaySessionId. Only the app's own plays of Jellyfin's titles have one
 * (PlayerArgs.reports): never live TV, nor the spike's runs from the computer. Called on the player's thread; [offer]
 * hands each report to the queue, which sends.
 */
class PlayReporter(
    private val offer: (PlayReport) -> Unit,
    private val clock: () -> Long,
    private val newSession: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    private class Play(val session: String) {
        var started = false
        var lastAt = 0L
        var audio: Int? = null
        var subtitle: Int? = null
    }

    private var title: ReportedTitle? = null
    private var play: Play? = null

    /** A title begins (the first, or the next episode once the last one's play has ended): its play waits to start. */
    fun begin(title: ReportedTitle) {
        this.title = title
        play = Play(newSession())
    }

    /**
     * Where [itemId]'s credits begin, known only after it began (the segment databases answer in the background): its
     * Stopped report goes by it. Another title's is dropped.
     */
    fun credits(itemId: UUID, atMs: Long?) {
        val title = title?.takeIf { it.itemId == itemId } ?: return
        this.title = title.copy(creditsAtMs = atMs)
    }

    /** It plays: the play's Start, the first time. */
    fun playing(moment: Moment) {
        val title = title ?: return
        val play = play?.takeIf { !it.started } ?: return
        play.started = true
        send(ReportKind.START, title, play, moment, ReportKind.START.label)
    }

    /** A pause, a resume, a seek: Progress at once, once the play has started. */
    fun changed(moment: Moment, why: String) {
        val title = title ?: return
        val play = play?.takeIf { it.started } ?: return
        send(ReportKind.PROGRESS, title, play, moment, why)
    }

    /** The tracks may have changed: Progress at once when Jellyfin's audio or subtitle index differs from the last said. */
    fun tracks(moment: Moment) {
        val play = play?.takeIf { it.started } ?: return
        if (moment.audio == play.audio && moment.subtitle == play.subtitle) return
        changed(moment, "tracks")
    }

    /** Every second: Progress when one is due. */
    fun tick(moment: Moment) {
        val play = play?.takeIf { it.started } ?: return
        if (ReportRules.progressDue(clock() - play.lastAt, moment.paused)) changed(moment, "tick")
    }

    /**
     * The play ends: the end, Back, the next episode, the sleep timer, an error ([failed]), the activity stopping.
     * Stopped once, and only for a play that started; nothing more of it after.
     */
    fun end(moment: Moment, failed: Boolean) {
        val title = title ?: return
        val play = play ?: return
        this.play = null
        if (!play.started) return
        offer(PlayReport(ReportKind.STOPPED, title.itemId, title.mediaSourceId, play.session,
            ReportRules.stoppedTicks(title, moment), failed = failed))
    }

    /** Back in front after the activity stopped: the title's next play waits to start. */
    fun again() {
        if (title != null && play == null) play = Play(newSession())
    }

    private fun send(kind: ReportKind, title: ReportedTitle, play: Play, moment: Moment, why: String) {
        play.lastAt = clock()
        play.audio = moment.audio
        play.subtitle = moment.subtitle
        offer(PlayReport(kind, title.itemId, title.mediaSourceId, play.session, ReportRules.ticks(moment.positionMs),
            moment.paused, moment.audio, moment.subtitle, why = why))
    }
}

/**
 * Jellyfin's reports in the order they were made, one in flight at a time, off the main thread, so a report that
 * fails never stops or holds playback back. Progress reports that pile up behind the one in flight collapse to the
 * latest. A Stopped report that fails is tried once more after a pause, and a play's Stopped is taken once: after it,
 * nothing more of that play goes. The log says kinds, counts and times, never an id, a title, the address or the token.
 */
class ReportQueue(
    private val scope: CoroutineScope,
    private val send: suspend (PlayReport) -> Unit,
    private val clock: () -> Long,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** Hears each report taken, on the caller's thread, as it is taken (Tu resumen's play log, resumen/PlayLog.kt). */
    private val heard: (PlayReport) -> Unit = {},
) {
    private val lock = Any()
    private val pending = ArrayDeque<PlayReport>()
    private var busy = false
    private var folded = 0
    /** The plays whose Stopped was taken (the newest [ENDED_KEPT]). */
    private val ended = LinkedHashSet<String>()

    /** Takes [report] in its turn; false when it was refused (its play has already ended). */
    fun offer(report: PlayReport): Boolean = take(report).also { if (it) heard(report) }

    private fun take(report: PlayReport): Boolean {
        synchronized(lock) {
            if (report.playSessionId in ended) return false
            if (report.kind == ReportKind.STOPPED) {
                ended += report.playSessionId
                if (ended.size > ENDED_KEPT) ended.remove(ended.first())
            }
            val last = pending.lastOrNull()
            if (report.kind == ReportKind.PROGRESS && last != null && last.kind == ReportKind.PROGRESS &&
                last.playSessionId == report.playSessionId) {
                pending.removeAt(pending.lastIndex)
                folded++
            }
            pending.addLast(report)
            if (busy) return true
            busy = true
        }
        scope.launch { drain() }
        return true
    }

    private suspend fun drain() {
        while (true) {
            var collapsed = 0
            val next = synchronized(lock) {
                pending.removeFirstOrNull().also { taken ->
                    if (taken == null) busy = false
                    else if (taken.kind == ReportKind.PROGRESS) {
                        collapsed = folded
                        folded = 0
                    }
                }
            } ?: return
            deliver(next, collapsed)
        }
    }

    private suspend fun deliver(report: PlayReport, collapsed: Int) {
        val tries = if (report.kind == ReportKind.STOPPED) 2 else 1
        val what = report.kind.label + if (report.kind == ReportKind.PROGRESS) " (${report.why})" else ""
        for (attempt in 1..tries) {
            val began = clock()
            try {
                send(report)
                val notes = listOfNotNull(
                    "$collapsed folded in".takeIf { collapsed > 0 },
                    "failed" .takeIf { report.failed },
                    "after a retry".takeIf { attempt > 1 },
                )
                Out.i("report: $what in ${clock() - began} ms" + if (notes.isEmpty()) "" else ", " + notes.joinToString(", "))
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val again = attempt < tries
                Out.w("report: $what failed (${reason(e)})" + if (again) ", tried again" else "")
                if (again) pause(ReportRules.RETRY_MS)
            }
        }
    }

    companion object {
        /** How many ended plays the queue remembers, so none sends its Stopped twice. */
        const val ENDED_KEPT = 64

        /** A failure in the log: its kinds and an HTTP status, never a message (it may hold the address). */
        fun reason(error: Throwable): String = generateSequence(error) { it.cause }.take(3).joinToString(" < ") { e ->
            e.javaClass.simpleName + (statusOf(e)?.let { " $it" } ?: "")
        }

        private fun statusOf(error: Throwable): Int? =
            (error as? org.jellyfin.sdk.api.client.exception.InvalidStatusException)?.status
    }
}
