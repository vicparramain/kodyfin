package com.vesper.tv.marathon

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.daily.ComingDay
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.tmdb.Tmdb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Plan de maratón on the device ([Marathon]): the plan in the app's files, never on Jellyfin, Trakt or Gemini; and what
 * Inicio does while one runs, its series first in Seguir viendo, its card asked for where the row lacks it, and its
 * notice once a day ("Hoy te tocan 2 de «X»") or as it ends in time ("Has terminado «X» a tiempo"). A plan past its last
 * day, or whose first episode Jellyfin no longer has, goes silently. Its two requests go with Inicio's own, only while a
 * plan runs.
 */
object Marathons {
    /** Changes as a page makes, moves or cancels a plan: Inicio lists its rows again, the new plan's series first. */
    var version by mutableIntStateOf(0)
        private set

    /** A line Inicio's listing found for its notice: [text], and the [day] to note as told once said (none for the end). */
    class Told(val text: String, val day: LocalDate?)

    /** What Inicio's listing found of the plan: its series ([lead], none once it ended) with its card, and a line to say. */
    class Standing(val lead: UUID?, val card: Title?, val line: Told?)

    /** The line Inicio has yet to say, as its last listing found it. */
    var pending by mutableStateOf<Told?>(null)
        private set

    private fun file(context: Context) = File(context.filesDir, Marathon.FILE)

    /** The plan kept; null when there is none. */
    fun read(context: Context): Plan? = synchronized(this) {
        val file = file(context)
        if (!file.isFile) null else Marathon.decode(runCatching { file.readText() }.getOrNull())
    }

    /** The plan of [series] while its last day has not passed, else null. */
    fun of(context: Context, series: UUID, today: LocalDate = LocalDate.now()): Plan? =
        read(context)?.takeIf { it.series == series && !it.last.isBefore(today) }

    fun save(context: Context, plan: Plan) = synchronized(this) {
        val target = file(context)
        val temporary = File(context.filesDir, Marathon.FILE + ".tmp")
        temporary.writeText(Marathon.encode(plan))
        if (!temporary.renameTo(target)) {
            target.writeText(Marathon.encode(plan))
            temporary.delete()
        }
    }

    fun clear(context: Context) {
        synchronized(this) { file(context).delete() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /**
     * A page made, moved or cancelled ([plan] null) the plan: kept in the file a moment later, and then Inicio lists its
     * rows again, so it reads the plan as it is now.
     */
    fun keep(context: Context, plan: Plan?) {
        val app = context.applicationContext
        writes.launch {
            runCatching { if (plan != null) save(app, plan) else clear(app) }.onFailure { Out.failure("marathon: not kept", it) }
            withContext(Dispatchers.Main) { version++ }
        }
    }

    /**
     * Where the plan stands as Inicio lists its rows (on a background thread, beside them): its episodes from its start on
     * and its series' card, read only. A plan done or past its day ends, said when done in time; else the day's share,
     * once a day. A failure leaves the plan as it was and says nothing. Null with no plan.
     */
    suspend fun stand(context: Context, server: Server, words: MarathonWords, today: LocalDate = LocalDate.now(),
                      zone: ZoneId = ZoneId.systemDefault()): Standing? {
        val plan = read(context) ?: return null
        if (plan.last.isBefore(today)) {
            Out.i("marathon: the plan's last day passed")
            clear(context)
            return null
        }
        return coroutineScope {
            val card = async { runCatching { server.episodeToPlay(plan.series) }.getOrNull() }
            val episodes = try {
                server.planEpisodes(plan.series, plan.start)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("marathon: Jellyfin failed", failed)
                return@coroutineScope Standing(plan.series, card.await(), null)
            }
            val state = Marathon.progress(plan, episodes, today, zone)
            // No episodes: the one it began at is gone from Jellyfin
            if (episodes.isEmpty() || Marathon.over(state)) {
                card.cancel()
                clear(context)
                val done = episodes.isNotEmpty() && Marathon.finished(state)
                Out.i("marathon: the plan ended ${if (done) "in time" else "with no episodes"}")
                return@coroutineScope Standing(null, null, if (done) Told(words.finished(plan.title), null) else null)
            }
            val line = if (!Marathon.noticeDue(plan, today)) null else {
                val text = Marathon.notice(state, plan.title, words)
                // Today's share already watched: nothing to say today
                if (text.isEmpty()) {
                    save(context, plan.copy(noticed = today))
                    null
                } else Told(text, today)
            }
            Out.i("marathon: ${state.left} left, ${state.done} of ${state.share} today, ${state.days} days")
            Standing(plan.series, card.await(), line)
        }
    }

    /** Inicio's listing found [line] to say, or nothing (on the main thread). */
    fun offer(line: Told?) {
        pending = line
    }

    /**
     * Inicio says [line] now: the day noted as told (in the file a moment later), so it is said once. False when a newer
     * listing took its place meanwhile. It never waits: Inicio's effect that calls it is keyed on [pending], which this
     * empties, and a wait here let the effect be cancelled before it showed the line.
     */
    fun told(context: Context, line: Told): Boolean {
        if (pending !== line) return false
        pending = null
        val app = context.applicationContext
        line.day?.let { day ->
            writes.launch {
                runCatching { read(app)?.let { save(app, it.copy(noticed = day)) } }.onFailure { Out.failure("marathon: not kept", it) }
            }
        }
        return true
    }

    /**
     * Inicio's rows with the plan's series first in Seguir viendo: its own card where the row has one, else the one asked
     * for (its next episode or the one in progress), the row made for it when it had none. Seguir viendo's menu still
     * takes it out (ContinueHidden), as it does any card. [name] is Seguir viendo's.
     */
    fun lead(data: InicioData, standing: Standing?, name: String): InicioData {
        val series = standing?.lead ?: return data
        val at = data.rows.indexOfFirst { it.key == InicioRows.CONTINUE }
        val titles = data.rows.getOrNull(at)?.titles.orEmpty()
        val (led, found) = Marathon.lead(titles, series) { title -> title.seriesId ?: title.id.takeIf { title.kind == Kind.SERIES } }
        val shown = when {
            found -> led
            else -> standing.card?.takeIf { it.seriesId == series }?.let { (listOf(it) + titles).take(CONTINUE_MOST) } ?: return data
        }
        if (at < 0) return data.copy(rows = listOf(Row(InicioRows.CONTINUE, name, RowShape.LANDSCAPE, shown)) + data.rows)
        return data.copy(rows = data.rows.mapIndexed { index, row -> if (index == at) row.copy(titles = shown) else row })
    }

    /** Seguir viendo's cards at most, as Jellyfin's listing takes them. */
    private const val CONTINUE_MOST = 20
}

/** What a series' page reads for its plan: its episodes from one on (read only), and what TMDb says comes next. */
interface PlanReads {
    suspend fun episodes(series: UUID, start: UUID): List<PlanEpisode>

    /** The series' next episode or season to come ([tmdb]: its TMDb id where the page knows it); null for none or unknown. */
    suspend fun coming(series: UUID, tmdb: Int?): Coming?
}

/**
 * The page's reads: Jellyfin's episodes; what comes next, from Próximamente's list for a series the household follows,
 * else asked of TMDb (what Próximamente asks), [PREMIERE_WAIT_MS] at most.
 */
class ServerPlanReads(context: Context) : PlanReads {
    private val app = VesperApp.of(context)

    override suspend fun episodes(series: UUID, start: UUID): List<PlanEpisode> = withContext(Dispatchers.IO) {
        app.server()?.planEpisodes(series, start).orEmpty()
    }

    override suspend fun coming(series: UUID, tmdb: Int?): Coming? = withContext(Dispatchers.IO) {
        DailyKeeper.upcoming(app)?.series?.firstOrNull { it.first == series }?.let { return@withContext it.second }
        val id = tmdb ?: DailyKeeper.index(app)?.entries?.get(series)?.tmdb?.toIntOrNull() ?: return@withContext null
        val key = app.server()?.config?.tmdbKey ?: return@withContext null
        // OkHttp's own limit: TMDb's read blocks its thread, which a coroutine's timeout cannot stop
        val client = app.http.newBuilder().callTimeout(PREMIERE_WAIT_MS, TimeUnit.MILLISECONDS).build()
        val found = Tmdb(client, key).seriesNext(id) ?: return@withContext null
        Upcoming.next(found, LocalDate.now().toEpochDay())
    }

    private companion object {
        const val PREMIERE_WAIT_MS = 5_000L
    }
}

/** Plan de maratón's words in Vesper's strings: the days as Próximamente says hoy and mañana. */
class PlanWords(private val context: Context) : MarathonWords {
    private val resources = context.resources
    private val months by lazy { resources.getStringArray(R.array.months) }
    private val weekdays by lazy { resources.getStringArray(R.array.weekdays) }

    override fun premiere(season: Int, day: String) = context.getString(R.string.marathon_premiere, season, day)
    override fun until(day: String) = context.getString(R.string.marathon_until, day)
    override fun perDay(count: Int) = context.getString(R.string.marathon_per_day, count)
    override fun minutes(minutes: Int) = context.getString(R.string.marathon_minutes, minutes)
    override fun hours(hours: String) = context.getString(R.string.marathon_hours, hours)
    override fun left(count: Int) = resources.getQuantityString(R.plurals.marathon_left, count, count)
    override fun pace(count: Int) = resources.getQuantityString(R.plurals.marathon_pace, count, count)
    override fun toGo(count: Int, until: String) = context.getString(R.string.marathon_to_go, count, until)
    override fun today(done: Int, share: Int) = context.getString(R.string.marathon_today, done, share)
    override fun notice(count: Int, title: String) = resources.getQuantityString(R.plurals.marathon_notice, count, count, title)
    override fun finished(title: String) = context.getString(R.string.marathon_finished, title)
    override val decimal: String get() = context.getString(R.string.marathon_decimal)

    override fun day(spoken: ComingDay): String = when (spoken) {
        ComingDay.Today -> context.getString(R.string.upcoming_today)
        ComingDay.Tomorrow -> context.getString(R.string.upcoming_tomorrow)
        is ComingDay.Weekday -> context.getString(R.string.marathon_weekday, weekdays[spoken.date.dayOfWeek.value - 1],
            spoken.date.dayOfMonth)
        is ComingDay.Date -> if (spoken.withYear) {
            context.getString(R.string.marathon_date_year, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1],
                spoken.date.year)
        } else context.getString(R.string.marathon_date, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1])
        is ComingDay.Year -> spoken.year.toString()
        ComingDay.Unknown -> ""
    }
}
