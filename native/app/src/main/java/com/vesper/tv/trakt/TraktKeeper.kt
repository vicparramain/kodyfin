package com.vesper.tv.trakt

import android.content.Context
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Server
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.UUID

/**
 * Trakt's look, by the background work's rules (Kodyfin's traktservice.daily; Kodyfin's spec: Trakt): while an account is
 * connected, a while after Vesper comes to the front and then every few hours (at once after an account is connected or
 * the switch turned on), each request after a pause, only while nobody presses a key and nothing plays ([Quiet]):
 *
 * - Trakt's activities, then its watched lists and ratings when they moved: what Trakt has watched, kept for the catch-up
 *   (watched.json) and, by TMDb id, for the rows to leave out (titles.json, which PutAside reads); its ratings, for taking
 *   back only what Vesper gave (ratings.json).
 * - With Sincronizar lo visto con Trakt on, both ways, Trakt's first: what Trakt watched since the last import, marked
 *   watched in Jellyfin at Trakt's date in every copy ([TraktImport]: never an unmark, never a guess); then what Jellyfin
 *   watched since the last catch-up that Trakt lacks, in batches ([TraktSync]). A play brought from Trakt is in the ledger at
 *   its date: it never goes back.
 *
 * The dry run plans both ways and says what it would do: the import marks nothing, the catch-up's batches stop at the
 * Guard, and nothing of either is kept. The log counts; it never names a title.
 */
object TraktKeeper {
    /** After Inicio's own requests, the weather's and the daily work's start. */
    private const val START_AFTER_MS = 75_000L
    /** Between two looks that got to their end... */
    private const val EVERY_MS = 3 * 3_600_000L
    /** ...and after one that did not. */
    private const val RETRY_MS = 3_600_000L

    suspend fun run(context: Context) {
        val trakt = VesperApp.of(context).trakt
        // The scrobbles' and the outbox's turn, for as long as the process lives
        trakt.start()
        withTimeoutOrNull(START_AFTER_MS) { trakt.nudges.receive() }
        while (true) {
            val done = try {
                // Off the main thread: Trakt's lists and the import's plan are thousands of entries
                withContext(Dispatchers.Default) { Look(context).run() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("trakt: the look failed", failed)
                false
            }
            withTimeoutOrNull(if (done) EVERY_MS else RETRY_MS) { trakt.nudges.receive() }
        }
    }
}

/** Work given up halfway: the account went meanwhile. */
private class Stopped(message: String) : Exception(message)

/** One look, for the account connected as it began. */
private class Look(private val context: Context) {
    private val app = VesperApp.of(context)
    private val trakt = app.trakt
    private val session = trakt.session
    private val state = trakt.state
    private val folder = trakt.folder
    private var owner: String? = null

    private fun now() = System.currentTimeMillis() / 1000

    private suspend fun pause() {
        Quiet.await()
        delay(PAUSE_MS)
        Quiet.await()
    }

    /** The account the look began for is still the one connected: Desconectar stops it, and it writes nothing after. */
    private fun stillConnected() = TraktAccount.read(TraktFiles.readObject(folder, TraktFiles.ACCOUNT))?.owner == owner

    /** One request to Trakt, after the pause; none once the account is gone. */
    private suspend fun <T> ask(name: String, block: (TraktClient) -> T): T {
        pause()
        if (!stillConnected()) throw Stopped("disconnected meanwhile")
        return session.call(name, block)
    }

    /** Every page of a paged list, a request each after the pause. */
    private suspend fun pages(name: String, path: String): JSONArray {
        val found = JSONArray()
        for (page in 1..TraktClient.MAX_PAGES) {
            val (entries, more) = ask(name) { it.page(path, page) }
            for (index in 0 until entries.length()) found.put(entries.opt(index))
            if (!more) break
        }
        return found
    }

    /** A file of the account's folder, written only while the account is still the one connected. */
    private suspend fun keep(name: String, text: String) = withContext(Dispatchers.IO) {
        if (stillConnected()) TraktFiles.write(folder, name, text)
    }

    private suspend fun save() = withContext(Dispatchers.IO) { synchronized(state) { state.save(now()) } }

    /** True when it got to its end (nothing to do counts). */
    suspend fun run(): Boolean {
        if (!withContext(Dispatchers.IO) { session.connected() && state.bind(session.account()) }) return true
        owner = state.owner
        try {
            val activities = ask("activities") { it.lastActivities() }
            val stored = withContext(Dispatchers.IO) { TraktFiles.readObject(folder, TraktFiles.WATCHED) }
            val sync = withContext(Dispatchers.IO) { TraktFiles.syncOn(folder) }
            val pulling = sync && TraktSync.activitiesChanged(state.pulledAt, activities)
            var lists: TraktLists? = null
            val watched = if (TraktSync.activitiesChanged(state.activities, activities) || stored == null || pulling) {
                val movies = ask("watched films") { it.watched("movies") }
                val shows = ask("watched series") { it.watched("shows") }
                val episodes = pages("watched episodes", TraktClient.WATCHED_EPISODES)
                lists = TraktLists(movies, shows, episodes)
                Watched.fromTrakt(movies, shows, episodes).also { read ->
                    keep(TraktFiles.WATCHED, read.json().toString())
                    Out.i("trakt: watched lists read, ${movies.length()} films, ${shows.length()} series, ${episodes.length()} episodes")
                }
            } else Watched.read(stored)
            // The films and series watched, small, for the rows that suggest titles of the household's services
            if (lists != null || withContext(Dispatchers.IO) { TraktFiles.read(folder, TraktFiles.TITLES) == null }) {
                keep(TraktFiles.TITLES, TraktFiles.titlesText(watched.titles()))
            }
            if (TraktSync.activitiesChanged(state.activities, activities, TraktSync.RATED) ||
                withContext(Dispatchers.IO) { TraktFiles.read(folder, TraktFiles.RATINGS) == null }) {
                val rated = TraktSync.rated(pages("rated films", TraktClient.RATINGS_MOVIES),
                    pages("rated series", TraktClient.RATINGS_SHOWS))
                keep(TraktFiles.RATINGS, TraktSync.writeRated(rated))
                Out.i("trakt: ratings read, ${rated.size}")
            }
            synchronized(state) { state.activities = activities }
            save()
            if (!sync) return true
            val server = app.server() ?: return false
            // Trakt moved: what is new on it; else what waits for the server, if anything does
            if (pulling || TraktImport.waits(state.pulled)) {
                val marked = pull(server, if (pulling) lists else null)
                if (marked != null && pulling && !DryRun.on) {
                    synchronized(state) { state.pulledAt = activities }
                    save()
                }
            }
            catchUp(server, watched)
            return true
        } catch (stopped: Stopped) {
            Out.i("trakt: the look stopped (${stopped.message})")
            return false
        } catch (unavailable: TraktUnavailable) {
            Out.i("trakt: the look waits (${unavailable.message})")
            return false
        } catch (failed: TraktError) {
            Out.w("trakt: the look failed (${failed.message})")
            return false
        }
    }

    /**
     * Trakt to Jellyfin ([TraktImport]): what Trakt watched since the last import, marked watched in Jellyfin at Trakt's
     * date, each mark in the ledger at once under every key of its title. [lists] null: Trakt did not move, and only what
     * waits for the server is looked at again. How many items were marked; null without the daily index yet (the import
     * waits for the next look). The dry run marks nothing and keeps nothing.
     */
    private suspend fun pull(server: Server, lists: TraktLists?): Int? {
        val index = withContext(Dispatchers.IO) { DailyKeeper.index(context) }
        if (index == null) {
            Out.i("trakt: the import waits for the library's index")
            return null
        }
        val started = SystemClock.uptimeMillis()
        val (marks, snapshot, tally) = TraktImport.plan(lists, state.pulled, TraktLibrary(server) { pause() }, TraktIndex(index),
            history = { id ->
                if (id == null) pages("history", TraktClient.HISTORY_EPISODES)
                else ask("an episode's play") { it.history("episodes", id) }
            },
            ledger = synchronized(state) { Ledger(state.ledger.json()) })
        if (DryRun.on) {
            Out.i("trakt: import (dry run, nothing marked), ${tally.line()}; ${marks.size} items to mark")
            return 0
        }
        var marked = 0
        try {
            for (mark in marks) {
                pause()
                if (!stillConnected()) throw Stopped("disconnected meanwhile")
                withContext(Dispatchers.IO) { server.playedOn(mark.itemId, mark.at) }
                synchronized(state) { if (mark.keys.isNotEmpty()) state.ledger.add(mark.keys, mark.at) }
                marked++
                if (marked % SAVE_EVERY == 0) save()
            }
        } finally {
            // Stopped halfway: the marks made stay known
            save()
            // What Jellyfin now has as watched shows on the pages and in Inicio (ui/Seen.kt reads again)
            if (marked > 0) app.changed.update { it + 1 }
        }
        synchronized(state) { state.pulled = snapshot }
        save()
        if (lists != null || marked > 0) {
            Out.i("trakt: import, ${tally.line()}; $marked items marked in ${(SystemClock.uptimeMillis() - started) / 1000} s")
        }
        return marked
    }

    /**
     * Jellyfin to Trakt ([TraktSync]): Jellyfin's plays since the last catch-up that Trakt lacks, [TraktSync.BATCH] a
     * request, each at its date. The first one reads everything Jellyfin has as watched; another server or user starts
     * from nothing. In the dry run each batch stops at the Guard, and nothing is kept.
     */
    private suspend fun catchUp(server: Server, watched: Watched) {
        pause()
        val source = TraktJellyfin.source(server.config.server, withContext(Dispatchers.IO) { server.userId() })
        synchronized(state) {
            if (state.source != source) {
                state.source = source
                state.since = null
            }
        }
        val started = now()
        val since = synchronized(state) { state.since }?.let(TraktJellyfin::date)
        val items = ArrayList<JItem>()
        for (episodes in listOf(false, true)) {
            var start = 0
            while (true) {
                pause()
                val page = withContext(Dispatchers.IO) { server.traktPlayed(episodes, start, PAGE, since) }
                items += page.map(TraktJellyfin::item)
                if (page.size < PAGE) break
                start += PAGE
            }
        }
        val seriesIds = items.filter { it.type == JItem.Type.EPISODE }.mapNotNull { it.seriesId }.distinct()
        val series = HashMap<UUID, JItem>()
        for (chunk in seriesIds.chunked(CHUNK)) {
            pause()
            withContext(Dispatchers.IO) { server.traktItems(chunk) }.map(TraktJellyfin::item).forEach { series[it.id] = it }
        }
        val (found, left) = TraktSync.plays(items, series)
        val wanted = synchronized(state) { TraktSync.due(found, state.ledger, watched) }
        var sent = 0
        var missing = 0
        for (batch in wanted.chunked(TraktSync.BATCH)) {
            val answer = ask("history") { it.addHistory(TraktRefs.historyBody(batch.map { play -> play.ref to play.at })) }
            answer.optJSONObject("not_found")?.let { notFound ->
                notFound.keys().forEach { key -> missing += notFound.optJSONArray(key)?.length() ?: 0 }
            }
            if (!DryRun.on) {
                synchronized(state) { for (play in batch) state.ledger.add(play.keys, play.at) }
                save()
            }
            sent += batch.size
        }
        if (!DryRun.on) {
            synchronized(state) { state.since = TraktSync.since(started) }
            save()
        }
        Out.i("trakt: catch-up, ${items.size} watched on Jellyfin as ${found.size} titles, ${found.size - wanted.size} already on " +
            "Trakt, $sent sent" + (if (DryRun.on) " (dry run, not sent)" else "") +
            (if (missing > 0) ", $missing unknown to Trakt" else "") + (if (left > 0) ", $left without ids or a date" else ""))
    }

    companion object {
        private const val PAUSE_MS = 1_500L
        /** Jellyfin's played items per request, and the series asked for at once (Kodyfin's PAGE and CHUNK). */
        private const val PAGE = 500
        private const val CHUNK = 100
        /** The state is written every so many marks while the import marks. */
        private const val SAVE_EVERY = 20
    }
}
