package com.vesper.tv.resumen

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.ResumenAi
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.resumen.Resumen.PeriodKind
import com.vesper.tv.resumen.Resumen.Record
import com.vesper.tv.resumen.Resumen.Summary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Tu resumen's daily work (Kodyfin's wrappedservice): each summary offered that has none yet is worked out once, from
 * the play log and Jellyfin's reads, and kept in [Resumen.FILE]; then Gemini's lines, one request a summary a day at
 * most ([Resumen.AI_TRIES]). DailyKeeper calls it in its idle pass, never as Inicio loads. The log says counts only.
 */
object ResumenKeeper {
    private const val PAGE = 500
    private const val IDS_A_REQUEST = 100
    /** Kodyfin noted each play from this day (its playlog.jsonl); its log is brought over from it on. */
    val KODYFIN_FROM: LocalDate = LocalDate.of(2026, 12, 1)

    private val lock = Any()
    @Volatile
    private var held: Pair<Long, Record>? = null

    private fun file(context: Context) = File(context.filesDir, Resumen.FILE)

    /** The record as kept, read again only when its file changes. */
    fun record(context: Context): Record = synchronized(lock) {
        val file = file(context)
        val stamp = if (file.isFile) file.lastModified() else 0L
        held?.let { (seen, record) -> if (seen == stamp) return record }
        val record = Resumen.read(file.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })
        held = stamp to record
        record
    }

    /** Changes the record as [change] says, whole or not at all. */
    private fun update(context: Context, change: (Record) -> Record): Record = synchronized(lock) {
        val record = change(record(context))
        val target = file(context)
        val incoming = File(context.filesDir, "${Resumen.FILE}.new")
        incoming.writeText(Resumen.write(record))
        if (!incoming.renameTo(target)) {
            target.delete()
            incoming.renameTo(target)
        }
        held = null
        record
    }

    /** The summaries to show today, the year's first (Ajustes › Inicio). */
    fun ready(context: Context): List<Summary> = Resumen.ready(record(context), LocalDate.now())

    fun summary(context: Context, key: String): Summary? = ready(context).firstOrNull { it.key == key }

    /** The month's name for the cards, "noviembre" (their language's). */
    fun monthName(context: Context, month: Int): String = context.resources.getStringArray(R.array.months)[month - 1]

    /** "Tu resumen de noviembre", "Tu año 2026". */
    fun title(context: Context, summary: Summary): String =
        if (summary.kind == PeriodKind.YEAR) context.getString(R.string.resumen_year_title, summary.start.year)
        else context.getString(R.string.resumen_month_title, monthName(context, summary.start.monthValue))

    /** Inicio's line once a summary is ready, said once each: null when none is new. */
    fun notice(context: Context): String? {
        val today = LocalDate.now()
        val fresh = Resumen.ready(record(context), today).firstOrNull { it.key !in record(context).noticed } ?: return null
        update(context) { record -> record.copy(noticed = record.noticed + Resumen.ready(record, today).map { it.key }) }
        Out.i("resumen: told on Inicio")
        return if (fresh.kind == PeriodKind.YEAR) context.getString(R.string.resumen_notice_year, fresh.start.year)
        else context.getString(R.string.resumen_notice_month, monthName(context, fresh.start.monthValue))
    }

    /** The daily work: the summaries missing, then Gemini's lines due. [pause] goes before each request. */
    suspend fun keep(context: Context, server: Server, pause: suspend () -> Unit) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val record = withContext(Dispatchers.IO) { update(context) { Resumen.keepOffered(it, today) } }
        for (period in Resumen.missing(record, today)) {
            val summary = gather(context, server, period, zone, pause)
            withContext(Dispatchers.IO) { update(context) { it.copy(summaries = it.summaries + (period.key to summary)) } }
        }
        val recaps = VesperApp.of(context).recaps
        if (recaps.key() == null) return
        for (summary in Resumen.ready(record(context), today)) {
            val now = System.currentTimeMillis() / 1000
            if (!Resumen.aiDue(summary, now)) continue
            pause()
            val settled = try {
                val (texts, answer) = recaps.daily(ResumenAi.TIMEOUT_MS) { client -> ResumenAi.ask(client, summary) } ?: return
                Out.i("resumen: Gemini's lines, ${texts.size} of ${ResumenAi.written(summary).size} kept; " +
                    "${answer.usage.prompt}+${answer.usage.output} tokens, ${answer.tries} tries, ${"%.1f".format(answer.seconds)} s")
                // None that passed is a failed try: another a day later
                if (texts.isEmpty()) Resumen.settleAi(summary, now, error = "checked") else Resumen.settleAi(summary, now, texts = texts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AiError) {
                Out.i("resumen: no lines from Gemini (${error.kind}${error.status?.let { " $it" } ?: ""})")
                Resumen.settleAi(summary, now, error = error.kind.name.lowercase())
            }
            withContext(Dispatchers.IO) { update(context) { it.copy(summaries = it.summaries + (summary.key to settled)) } }
        }
    }

    /** A period's summary, or null when too little was watched then. */
    private suspend fun gather(context: Context, server: Server, period: Resumen.Period, zone: ZoneId,
                               pause: suspend () -> Unit): Summary? {
        var requests = 0
        suspend fun <T> ask(block: suspend () -> T): T {
            pause()
            requests++
            return withContext(Dispatchers.IO) { block() }
        }
        val start = Resumen.epochOf(period.start, zone)
        val end = Resumen.epochOf(period.end, zone)
        // The SDK sends a date as the device's wall time (Server.epochOf): the period's first midnight here
        val since = period.start.atStartOfDay()
        val played = ArrayList<Resumen.Watched>()
        for (episodes in listOf(false, true)) {
            var at = 0
            while (true) {
                val page = ask { server.resumenPlayed(episodes, since, at, PAGE) }
                played += page
                if (page.size < PAGE) break
                at += page.size
            }
        }
        val inProgress = ask { server.resumenInProgress() }
        val logged = withContext(Dispatchers.IO) { PlayLog.read(context) }.filter { it.start in start until end }
        val items = HashMap<UUID, Resumen.Watched>()
        for (chunk in logged.map { it.id }.distinct().chunked(IDS_A_REQUEST)) ask { server.resumenItems(chunk) }.forEach { items[it.id] = it }
        val seriesIds = (played + inProgress + items.values).filter { it.episode }.mapNotNull { it.seriesId }.distinct()
        val series = HashMap<UUID, Resumen.Show>()
        for (chunk in seriesIds.chunked(IDS_A_REQUEST)) ask { server.resumenShows(chunk) }.forEach { series[it.id] = it }
        val anime = HashSet<UUID>()
        for (library in ask { server.animeLibraries() }) {
            var at = 0
            while (true) {
                val page = ask { server.libraryIds(library, at, PAGE) }
                anime += page
                if (page.size < PAGE) break
                at += page.size
            }
        }
        pause()
        val plays = withContext(Dispatchers.Default) {
            Resumen.playsOf(start, end, played, inProgress, series, logged.map { it to items[it.id] }, anime)
        }
        val summary = Resumen.summarize(plays, period, zone)
        val kind = if (period.kind == PeriodKind.YEAR) "the year's" else "the month's"
        Out.i("resumen: $kind summary, " + (summary?.let { "${it.hours} h, ${it.films} films, ${it.episodes} episodes" } ?: "too little watched") +
            " (${plays.size} plays, ${plays.count { it.source == Resumen.Source.LOG }} of the log; $requests requests)")
        return summary
    }

    /** Kodyfin's plays (its playlog.jsonl, brought over by KodyfinImport) from [KODYFIN_FROM] on, into the log: how many were new. */
    fun imported(context: Context, text: String): Int {
        val from = Resumen.epochOf(KODYFIN_FROM, ZoneId.systemDefault())
        val added = PlayLog.add(context, PlayLogFile.read(text).filter { it.start >= from }, System.currentTimeMillis() / 1000)
        // The summaries they may change are worked out again: those that end after the log's first day
        if (added > 0) update(context) { record ->
            record.copy(summaries = record.summaries.filterValues { it != null && !it.end.isAfter(KODYFIN_FROM) })
        }
        return added
    }
}
