package com.vesper.tv.trakt

import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * The scrobbles as they come, then the outbox (Kodyfin's traktservice.Live): what plays from Jellyfin, told to Trakt as its
 * playback reports go (player/PlayReports.kt: only the app's own plays of Jellyfin's titles have them, never live TV, the
 * bench's runs, music or games); the ratings and Ya la he visto the household left; the plays past 80 % whose stop did not
 * reach Trakt, to its history. One coroutine, one request at a time (TraktSession); the outbox waits while something plays.
 * The log says what kind of thing went and how far, never a title or an id.
 */
class TraktLive(private val trakt: Trakt, private val server: () -> Server?) {
    /** A report as heard, with the clocks at that moment: the monotonic one in seconds, the wall in epoch seconds. */
    private class Heard(val report: PlayReport, val now: Double, val wall: Long)

    /** What Trakt knows a play's title by, and its length in seconds; none for a title Trakt could not know surely. */
    private class Known(val ref: TraktRef?, val total: Double)

    private val inbox = Channel<Heard>(Channel.UNLIMITED)
    private val machine = Scrobble()
    /** Each play's title, by its session, the newest few. */
    private val known = LinkedHashMap<String, Known>()

    /** A report the queue took (on the player's thread): handed over, nothing more. */
    fun heard(report: PlayReport) {
        inbox.trySend(Heard(report, SystemClock.elapsedRealtime() / 1000.0, System.currentTimeMillis() / 1000))
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            while (true) {
                val heard = withTimeoutOrNull(OUTBOX_EVERY_MS) { inbox.receive() }
                try {
                    if (heard != null) take(heard) else outbox()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    // A bug here must not end the scrobbles
                    Out.failure("trakt: live", failed)
                }
            }
        }
    }

    private suspend fun take(heard: Heard) {
        val report = heard.report
        val key = report.playSessionId
        val position = report.positionTicks / TICKS_PER_SECOND
        if (report.kind == ReportKind.STOPPED) {
            val events = if (key == machine.key) machine.stop(heard.wall, position) else emptyList()
            known.remove(key)
            send(events)
            return
        }
        val title = known[key] ?: lookUp(report.itemId)?.also {
            known[key] = it
            while (known.size > KEPT) known.remove(known.keys.first())
        }
        send(machine.tick(key, title?.ref, report.paused, position, title?.total ?: 0.0, heard.now, heard.wall))
    }

    /**
     * The played title as Trakt knows it (TraktRefs.media: a film by its ids, an episode by its own or, in a series numbered
     * as it aired, by its show's and its numbers), with no account none at all; null when Jellyfin could not be asked, so
     * the next report asks again.
     */
    private suspend fun lookUp(id: UUID): Known? {
        if (!trakt.session.connectedLately()) return null
        val server = server() ?: return null
        return try {
            withContext(Dispatchers.IO) {
                val item = server.traktItems(listOf(id)).firstOrNull()?.let(TraktJellyfin::item) ?: return@withContext Known(null, 0.0)
                val series = if (item.type == JItem.Type.EPISODE) {
                    item.seriesId?.let { seriesId -> server.traktItems(listOf(seriesId)).firstOrNull()?.let(TraktJellyfin::item) }
                } else null
                Known(TraktRefs.media(item, series), (item.runtimeTicks ?: 0L) / TICKS_PER_SECOND)
            }.also { if (it.ref == null) Out.i("trakt: a title Trakt could not know surely plays, not scrobbled") }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.w("trakt: the title playing not looked up (${failed.javaClass.simpleName})")
            null
        }
    }

    /**
     * A play's events to Trakt while an account is connected. A stop past 80 % that cannot reach Trakt waits as a play for
     * its history; one Trakt counted ("scrobble", or "duplicate" for one it had just added) goes in the ledger, so the
     * catch-up never sends it again. The dry run's answers change nothing kept.
     */
    private suspend fun send(events: List<Scrobble.Event>) {
        val session = trakt.session
        val state = trakt.state
        for (event in events) {
            val kind = what(event.ref)
            if (!session.connected() || !state.bind(session.account())) return
            val answer = try {
                session.call("scrobble ${event.action}") { it.scrobble(event.action, TraktRefs.scrobbleBody(event.ref, event.progress)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                if (failed !is TraktError && failed !is TraktUnavailable) throw failed
                if (event.action == "stop" && event.progress >= WATCHED_AT && !DryRun.on) {
                    val ended = event.ended ?: System.currentTimeMillis() / 1000
                    synchronized(state) {
                        state.waiting += TraktState.Waiting(event.ref, ended, event.began ?: ended)
                        state.save(System.currentTimeMillis() / 1000)
                    }
                    Out.i("trakt: ${event.action} of $kind at ${event.progress.toInt()} %: kept for the history (${failed.message})")
                } else {
                    Out.i("trakt: ${event.action} of $kind at ${event.progress.toInt()} %: not sent (${failed.message})")
                }
                continue
            }
            if (DryRun.on) {
                Out.i("trakt: ${event.action} of $kind at ${event.progress.toInt()} %: dry run, not sent")
                continue
            }
            if (event.action == "stop" && answer in setOf("scrobble", "duplicate")) {
                val ended = event.ended ?: System.currentTimeMillis() / 1000
                synchronized(state) {
                    state.ledger.add(event.ref.keys(), event.began ?: ended, ended)
                    state.save(System.currentTimeMillis() / 1000)
                }
            }
            Out.i("trakt: ${event.action} of $kind at ${event.progress.toInt()} %: ${answer?.ifEmpty { "sent" } ?: "ignored"}")
        }
    }

    /**
     * Every few seconds with no report: the oldest rating, else the oldest Ya la he visto, else the plays that waited for
     * the history (one request at most), while an account is connected and nothing plays. With none connected, what the
     * outbox held goes: it is sent only while connected.
     */
    private suspend fun outbox() {
        val session = trakt.session
        val account = withContext(Dispatchers.IO) { session.account() }
        if (account == null || account.lost) {
            // Desconectar, or a renewal Trakt refused: what waited goes (a Client ID missing a moment keeps it)
            if (withContext(Dispatchers.IO) { TraktOutbox.pending(trakt.folder) }) withContext(Dispatchers.IO) { drop() }
            return
        }
        if (!session.connected() || !trakt.state.bind(account)) return
        if (Quiet.playing) return
        rate() || seen() || waiting()
    }

    private fun drop() {
        val folder = trakt.folder
        for ((file, _) in TraktOutbox.ratings(folder) + TraktOutbox.seen(folder)) file.delete()
    }

    /** The oldest rating of the outbox, given or taken back. True when it did something. */
    private suspend fun rate(): Boolean {
        val folder = trakt.folder
        val (file, job) = withContext(Dispatchers.IO) { TraktOutbox.ratings(folder).firstOrNull() } ?: return false
        if (job == null) {
            file.delete()
            return true
        }
        val server = server() ?: return true
        val item = try {
            withContext(Dispatchers.IO) { server.traktItems(listOf(job.item)).firstOrNull()?.let(TraktJellyfin::item) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // Jellyfin not answering: the rating waits for the next look
            return true
        }
        val target = item?.let(TraktRefs::ratingTarget)
        if (target == null) {
            Out.i("trakt: a rating of a title Trakt could not know dropped")
            file.delete()
            return true
        }
        val (kind, title) = target
        val keys = (if (kind == "movies") TraktRef.Movie(title) else TraktRef.Show(title)).keys()
        val state = trakt.state
        val session = trakt.session
        try {
            if (job.rating != null) {
                session.call("rating") { it.addRatings(TraktRefs.ratingBody(kind, title, job.rating, job.at)) }
                if (!DryRun.on) synchronized(state) { state.rated[keys[0]] = job.rating }
            } else {
                // Taken back: only a rating Vesper gave, and only while Trakt still holds that one (one the household gave on
                // Trakt since stays)
                val sent = synchronized(state) { state.rated[keys[0]] }
                val held = withContext(Dispatchers.IO) {
                    TraktSync.ratingOf(TraktSync.readRated(TraktFiles.read(folder, TraktFiles.RATINGS)), keys)
                }
                if (sent != null && (held == null || held == sent)) {
                    session.call("rating taken back") { it.removeRatings(TraktRefs.ratingBody(kind, title)) }
                }
                if (!DryRun.on) synchronized(state) { state.rated.remove(keys[0]) }
            }
            Out.i("trakt: a rating of a ${if (kind == "movies") "film" else "series"}: ${job.rating ?: "taken back"}" +
                if (DryRun.on) " (dry run, not sent)" else "")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: TraktUnavailable) {
            return true
        } catch (failed: TraktError) {
            if (failed.temporary) return true
            Out.w("trakt: a rating dropped (${failed.message})")
        }
        withContext(Dispatchers.IO) {
            synchronized(state) { state.save(System.currentTimeMillis() / 1000) }
            file.delete()
        }
        return true
    }

    /** The oldest title marked Ya la he visto, to the history: a film, or a whole series. True when it did something. */
    private suspend fun seen(): Boolean {
        val (file, job) = withContext(Dispatchers.IO) { TraktOutbox.seen(trakt.folder).firstOrNull() } ?: return false
        if (job == null) {
            file.delete()
            return true
        }
        val kind = if (job.kind == com.vesper.tv.jellyfin.Kind.SERIES) "series" else "film"
        try {
            trakt.session.call("Ya la he visto") { it.addHistory(TraktRefs.seenBody(job.kind, job.tmdb, job.title, job.year, job.at)) }
            Out.i("trakt: Ya la he visto of a $kind: in the history" + if (DryRun.on) " (dry run, not sent)" else "")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: TraktUnavailable) {
            return true
        } catch (failed: TraktError) {
            if (failed.temporary) return true
            Out.w("trakt: Ya la he visto of a $kind dropped (${failed.message})")
        }
        file.delete()
        return true
    }

    /** The plays past 80 % whose stop did not reach Trakt, as plays for its history ([TraktSync.BATCH] a request). */
    private suspend fun waiting(): Boolean {
        if (DryRun.on) return false
        val state = trakt.state
        val waiting = synchronized(state) { state.waiting.take(TraktSync.BATCH).toList() }
        if (waiting.isEmpty()) return false
        try {
            trakt.session.call("history") { it.addHistory(TraktRefs.historyBody(waiting.map { play -> play.ref to play.at })) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: TraktUnavailable) {
            return true
        } catch (failed: TraktError) {
            if (failed.temporary) return true
            Out.w("trakt: ${waiting.size} plays that waited dropped (${failed.message})")
            synchronized(state) {
                state.waiting.removeAll(waiting.toSet())
                state.save(System.currentTimeMillis() / 1000)
            }
            return true
        }
        withContext(Dispatchers.IO) {
            synchronized(state) {
                for (play in waiting) state.ledger.add(play.ref.keys(), play.from, play.at)
                state.waiting.removeAll(waiting.toSet())
                state.save(System.currentTimeMillis() / 1000)
            }
        }
        Out.i("trakt: ${waiting.size} plays that had waited sent to the history")
        return true
    }

    companion object {
        /** Percent: a stop past it is a play on Trakt. */
        const val WATCHED_AT = 80.0
        /** Between two looks at the outbox. */
        const val OUTBOX_EVERY_MS = 5_000L
        /** Plays whose title is kept: one never stopped makes room. */
        private const val KEPT = 8
        private const val TICKS_PER_SECOND = 10_000_000.0

        /** A title as the log names it: its kind alone. */
        fun what(ref: TraktRef): String = when (ref) {
            is TraktRef.Movie -> "a film"
            is TraktRef.Episode -> "an episode"
            is TraktRef.Show -> "a series"
        }
    }
}
