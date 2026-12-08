package com.vesper.tv.resumen

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * One play of a Jellyfin title as the log keeps it (Kodyfin's kodyfin.playlog entry): the item, when it began and
 * ended (epoch seconds) and the minutes it was watched, pauses left out.
 */
data class LoggedPlay(val id: UUID, val start: Long, val stop: Long, val minutes: Double)

/**
 * The plays as the playback reports tell them (player/PlayReports.kt), folded into [LoggedPlay]s: a play's Start
 * opens it, each Progress adds the time since the last report while it was not paused, and its Stopped closes it.
 * Only the app's own plays of Jellyfin's titles have reports (never live TV, nor the bench's runs from the computer),
 * so only those are logged. Reports come every 10 s while a title plays and at once on a pause, a resume or a seek:
 * a gap longer than [STEP_MOST_MS] (the player's thread held up) adds no more than that. Pure, for the tests.
 */
class PlayWatch(private val clock: () -> Long, private val wall: () -> Long) {
    private class Running(val id: UUID, val start: Long, var at: Long, var paused: Boolean) {
        var watched = 0L
    }

    /** The plays under way by their session, the newest few: one never stopped makes room. */
    private val running = LinkedHashMap<String, Running>()

    /** Takes a report the queue took; the play it ends, when it was watched [LEAST_MS] or more. */
    fun heard(report: PlayReport): LoggedPlay? {
        val now = clock()
        when (report.kind) {
            ReportKind.START -> {
                running[report.playSessionId] = Running(report.itemId, wall(), now, report.paused)
                while (running.size > KEPT) running.remove(running.keys.first())
            }
            ReportKind.PROGRESS -> running[report.playSessionId]?.let {
                step(it, now)
                it.paused = report.paused
            }
            ReportKind.STOPPED -> {
                val play = running.remove(report.playSessionId) ?: return null
                step(play, now)
                if (play.watched < LEAST_MS) return null
                val stop = wall()
                return LoggedPlay(play.id, play.start / 1000, maxOf(stop, play.start) / 1000,
                    Math.round(play.watched / 6_000.0) / 10.0)
            }
        }
        return null
    }

    private fun step(play: Running, now: Long) {
        if (!play.paused) play.watched += (now - play.at).coerceIn(0L, STEP_MOST_MS)
        play.at = now
    }

    companion object {
        /** A play watched less is not logged (a title opened by mistake, a peek), as Kodyfin's. */
        const val LEAST_MS = 60_000L
        /** What one gap between two reports may add: they come every 10 s while it plays. */
        const val STEP_MOST_MS = 15_000L
        private const val KEPT = 8
    }
}

/** The log's file: one JSON object a line, Kodyfin's playlog.jsonl format ({"id", "start", "stop", "minutes"}). Pure. */
object PlayLogFile {
    const val NAME = "playlog.jsonl"
    /** Plays kept: a year's summary and the month before it (Kodyfin's KEEP_DAYS). */
    const val KEEP_DAYS = 400L
    /** And at most this many, the newest. */
    const val KEEP = 6000

    /** A Jellyfin id with or without its dashes (Kodyfin's are bare), or null. */
    fun idOf(text: String?): UUID? {
        val bare = text?.trim()?.replace("-", "") ?: return null
        if (bare.length != 32 || !bare.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return UUID(java.lang.Long.parseUnsignedLong(bare.substring(0, 16), 16), java.lang.Long.parseUnsignedLong(bare.substring(16), 16))
    }

    /** One line as a play, or null when it is not one (a line cut short by a power cut, another shape). */
    fun entry(line: String): LoggedPlay? = try {
        val json = JSONObject(line)
        val id = idOf(json.optString("id"))
        val start = json.optLong("start", -1L)
        val minutes = json.optDouble("minutes", Double.NaN)
        if (id == null || start <= 0L || minutes.isNaN() || minutes < 0.0) null
        else LoggedPlay(id, start, json.optLong("stop", start).coerceAtLeast(start), minutes)
    } catch (e: JSONException) {
        null
    }

    /** The plays of a file, oldest first; lines that are no play are passed over, as Kodyfin's reader does. */
    fun read(text: String?): List<LoggedPlay> =
        text.orEmpty().lineSequence().filter { it.isNotBlank() }.mapNotNull(::entry).sortedBy { it.start }.toList()

    /** How many plays a file of Kodyfin's holds; null when no line of it is one (not Kodyfin's log). */
    fun count(text: String): Int? {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val plays = lines.count { entry(it) != null }
        return if (plays == 0 && lines.isNotEmpty()) null else plays
    }

    fun write(plays: List<LoggedPlay>): String = plays.joinToString("") { play ->
        JSONObject().put("id", play.id.toString()).put("start", play.start).put("stop", play.stop)
            .put("minutes", play.minutes).toString() + "\n"
    }

    /**
     * [old] with [new] added, oldest first: a play already there (the same item and start) is not added twice, and
     * those older than [KEEP_DAYS] before [now] (epoch seconds) go, the newest [KEEP] kept.
     */
    fun merged(old: List<LoggedPlay>, new: List<LoggedPlay>, now: Long): List<LoggedPlay> {
        val seen = old.mapTo(HashSet()) { it.id to it.start }
        val from = now - KEEP_DAYS * 86_400L
        return (old + new.filter { seen.add(it.id to it.start) }).filter { it.start >= from }.sortedBy { it.start }.takeLast(KEEP)
    }
}

/**
 * Tu resumen's play log (Kodyfin's kodyfin.playlog): each household play of a Jellyfin title, kept in the app's
 * files ([PlayLogFile]), as the reports go ([PlayWatch]). Nothing in it leaves the device; the log says counts and
 * minutes only, never a title or an id.
 */
class PlayLog(private val context: Context, private val scope: CoroutineScope, clock: () -> Long, private val wall: () -> Long) {
    private val watch = PlayWatch(clock, wall)

    /** A report the queue took, on the player's thread: a play that ends is kept off it. */
    fun heard(report: PlayReport) {
        val play = synchronized(watch) { watch.heard(report) } ?: return
        scope.launch {
            try {
                add(context, listOf(play), wall() / 1000)
                Out.i("play log: a play of ${play.minutes} min kept")
            } catch (e: Exception) {
                Out.failure("play log: a play not kept", e)
            }
        }
    }

    companion object {
        private val lock = Any()

        private fun file(context: Context) = File(context.filesDir, PlayLogFile.NAME)

        /** Every play kept, oldest first. */
        fun read(context: Context): List<LoggedPlay> = synchronized(lock) {
            PlayLogFile.read(file(context).takeIf { it.isFile }?.readText())
        }

        /** Adds plays (the player's, or Kodyfin's brought over) to the log at [now] (epoch seconds): how many were new. */
        fun add(context: Context, plays: List<LoggedPlay>, now: Long): Int = synchronized(lock) {
            val file = file(context)
            val old = PlayLogFile.read(file.takeIf { it.isFile }?.readText())
            val kept = PlayLogFile.merged(old, plays, now)
            val added = kept.size - old.count { it in kept }
            if (kept != old) {
                val incoming = File(file.parentFile, "${file.name}.new")
                incoming.writeText(PlayLogFile.write(kept))
                if (!incoming.renameTo(file)) {
                    file.delete()
                    incoming.renameTo(file)
                }
            }
            added
        }
    }
}
