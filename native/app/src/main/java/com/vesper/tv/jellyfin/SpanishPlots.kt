package com.vesper.tv.jellyfin

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.vesper.tv.Out
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.tmdb.SeasonEpisode
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * TMDb's Spanish plots for the library's films and series whose own plot reads as English ([PlotLanguage]: Jellyfin read
 * it before TMDb had one in Spanish; 354 of the 19,384 titles on 9 December 2026, most of them new, so Inicio's).
 * Every title Vesper makes asks here ([over]): one not known yet goes in a queue that one worker drains, a request a
 * quarter of a second apart, and the title reads in Spanish the next time it is made, Inicio's hero at once (it reads
 * [of], which Compose follows). A page asks at once and waits a moment ([now]). Kept on the device (spanish-plots.json);
 * a title TMDb has no Spanish plot for is asked again after [RETRY_DAYS]. An episode's comes from its season's page on
 * TMDb (one request a season a day), taken only where TMDb's episode of its number aired when Jellyfin's did. Spain's
 * Spanish first, then Latin America's (Tmdb.LATIN), which TMDb has for many a title Spain's lacks (Lobezno y los X-Men's
 * episodes): Spanish either way, where the alternative is English.
 */
object SpanishPlots {
    private const val FILE = "spanish-plots.json"
    const val RETRY_DAYS = 7L
    private const val PAUSE_MS = 250L
    private const val SAVE_AFTER_MS = 2_000L

    /** Item id to its Spanish plot: a Compose state, so the hero draws one the moment it is found. */
    private val plots = mutableStateMapOf<UUID, String>()
    /** Item id to the day TMDb had no Spanish plot for it. */
    private val missed = ConcurrentHashMap<UUID, Long>()
    /** Items queued or asked in this run: each once. */
    private val asked: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    private val queue = Channel<Ask>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var started = false
    @Volatile
    private var saving = false

    /** A title's TMDb reference ([ref]), or an episode's place on TMDb ([episode]). */
    private class Ask(val id: UUID, val ref: TmdbRef?, val episode: EpisodeAt?, val client: Tmdb)

    /** An episode's place on TMDb: its series' TMDb id, its season and number as Jellyfin numbers them, when it aired. */
    private class EpisodeAt(val series: Int, val season: Int, val number: Int, val aired: LocalDate)

    /** Seasons read from TMDb today, by series, season and language, with the day: one request serves all their episodes. */
    private val seasons = ConcurrentHashMap<Triple<Int, Int, String>, Pair<Long, List<SeasonEpisode>>>()

    /** The Spanish plot found for item [id], drawn instead of its own; null while none is known. */
    fun of(id: UUID): String? = plots[id]

    /**
     * The Spanish plot to draw for [item] when its own reads as English; null otherwise, or while none is known, and then
     * it is queued for TMDb.
     */
    fun over(context: Context, item: BaseItemDto, client: Tmdb?): String? {
        val ref = englishRef(context, item)
        val episode = if (ref == null) englishEpisode(context, item) else null
        if (ref == null && episode == null) return null
        start(context)
        plots[item.id]?.let { return it }
        if (client != null && !missedLately(item.id) && asked.add(item.id)) queue.trySend(Ask(item.id, ref, episode, client))
        return null
    }

    /** A page's: the plot known, else asked at once (not queued); null when there is nothing to ask. */
    fun now(context: Context, item: BaseItemDto, client: Tmdb?): Deferred<String?>? {
        val ref = englishRef(context, item) ?: return null
        start(context)
        plots[item.id]?.let { return CompletableDeferred(it) }
        if (client == null || missedLately(item.id)) return null
        asked.add(item.id)
        val app = context.applicationContext
        return scope.async { ask(app, item.id, ref, client) }
    }

    /** Read from the device as Vesper starts, before the first rows need it. */
    fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        val app = context.applicationContext
        scope.launch {
            load(app)
            for (ask in queue) {
                if (plots.containsKey(ask.id) || missedLately(ask.id)) continue
                if (ask.ref != null) ask(app, ask.id, ask.ref, ask.client)
                else if (ask.episode != null) askEpisode(app, ask.id, ask.episode, ask.client)
                delay(PAUSE_MS)
            }
        }
    }

    /** A film's or a series' TMDb reference when its plot reads as English: Jellyfin's id, else the daily index's. */
    private fun englishRef(context: Context, item: BaseItemDto): TmdbRef? {
        val kind = when (item.type) {
            BaseItemKind.MOVIE -> Kind.MOVIE
            BaseItemKind.SERIES -> Kind.SERIES
            else -> return null
        }
        if (!PlotLanguage.looksEnglish(item.overview)) return null
        val raw = ServerIndex.tmdbOf(item.providerIds?.get("Tmdb")) ?: DailyKeeper.index(context)?.entries?.get(item.id)?.tmdb
        return raw?.toIntOrNull()?.let { TmdbRef(kind, it) }
    }

    /**
     * An episode's place on TMDb when its plot reads as English: its series' TMDb id from the daily index, its season and
     * number, and when it aired, which TMDb's must agree with for the numbers to be trusted ([episodePlot]).
     */
    private fun englishEpisode(context: Context, item: BaseItemDto): EpisodeAt? {
        if (item.type != BaseItemKind.EPISODE || !PlotLanguage.looksEnglish(item.overview)) return null
        val season = item.parentIndexNumber ?: return null
        val number = item.indexNumber ?: return null
        val aired = item.premiereDate?.toLocalDate() ?: return null
        val series = item.seriesId?.let { DailyKeeper.index(context)?.entries?.get(it)?.tmdb }?.toIntOrNull() ?: return null
        return EpisodeAt(series, season, number, aired)
    }

    private suspend fun askEpisode(context: Context, id: UUID, at: EpisodeAt, client: Tmdb): String? {
        // Null when TMDb did not answer: asked again in the next run. Spain's Spanish first, then Latin America's
        val text = episodePlot(season(at, Tmdb.LANGUAGE, client) ?: return null, at.number, at.aired)
            ?: episodePlot(season(at, Tmdb.LATIN, client) ?: return null, at.number, at.aired)
        keep(context, id, text)
        return text
    }

    /** An episode's season in [language], from today's copy or TMDb; null when TMDb did not answer. */
    private suspend fun season(at: EpisodeAt, language: String, client: Tmdb): List<SeasonEpisode>? {
        val key = Triple(at.series, at.season, language)
        val today = today()
        seasons[key]?.takeIf { it.first == today }?.let { return it.second }
        return client.season(at.series, at.season, language)?.also { seasons[key] = today to it }
    }

    /** A Spanish plot found for item [id], or the day none was. */
    private fun keep(context: Context, id: UUID, text: String?) {
        if (text != null) {
            plots[id] = text
            missed.remove(id)
        } else {
            missed[id] = today()
        }
        saveSoon(context)
    }

    /** A plot as Vesper shows it in place of an English one: none when empty or itself English. */
    private fun spanish(text: String): String? = text.trim().takeIf { it.isNotEmpty() && !PlotLanguage.looksEnglish(it) }

    /**
     * The Spanish plot of episode [number] among a season's [episodes] as TMDb has them, only where TMDb's episode of that
     * number aired within a day of [aired]: numbers are trusted only where the two numberings surely agree (anime is often
     * numbered otherwise); null where they do not, or TMDb has no plot in Spanish.
     */
    internal fun episodePlot(episodes: List<SeasonEpisode>, number: Int, aired: LocalDate): String? {
        val episode = episodes.firstOrNull { it.number == number } ?: return null
        val date = runCatching { LocalDate.parse(episode.date) }.getOrNull() ?: return null
        if (kotlin.math.abs(date.toEpochDay() - aired.toEpochDay()) > 1) return null
        return spanish(episode.overview)
    }

    private suspend fun ask(context: Context, id: UUID, ref: TmdbRef, client: Tmdb): String? {
        // Null when TMDb did not answer, or no longer has the title: asked again in the next run. Spain's Spanish first,
        // then Latin America's
        val details = client.details(ref) ?: return null
        val text = spanish(details.overview) ?: spanish(client.overview(ref, Tmdb.LATIN) ?: return null)
        keep(context, id, text)
        return text
    }

    private fun missedLately(id: UUID): Boolean = missed[id]?.let { lately(it, today()) } == true

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun load(context: Context) {
        val text = file(context).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() } ?: return
        val (found, none) = decode(text) ?: return
        val today = today()
        missed.putAll(none.filterValues { lately(it, today) })
        // One write, so the hero reads them all at once
        if (found.isNotEmpty()) plots.putAll(found.filterKeys { it !in plots })
        Out.i("plots: ${found.size} in Spanish kept, ${missed.size} TMDb had none of lately")
    }

    private fun saveSoon(context: Context) {
        if (saving) return
        saving = true
        scope.launch {
            delay(SAVE_AFTER_MS)
            saving = false
            val today = today()
            val text = encode(plots.toMap(), missed.filterValues { lately(it, today) })
            val target = file(context)
            val next = File(target.parentFile, "$FILE.new")
            runCatching {
                next.writeText(text)
                if (!next.renameTo(target)) {
                    target.delete()
                    next.renameTo(target)
                }
            }.onFailure { Out.i("plots: not kept (${it.javaClass.simpleName})") }
        }
    }

    private fun today(): Long = LocalDate.now(ZoneId.systemDefault()).toEpochDay()

    /** A day TMDb had none counts for [RETRY_DAYS]: asked again after. */
    internal fun lately(day: Long, today: Long): Boolean = today - day in 0 until RETRY_DAYS

    /** As kept: {"plots": {item id: plot}, "missed": {item id: day}}. */
    internal fun encode(plots: Map<UUID, String>, missed: Map<UUID, Long>): String = JSONObject()
        .put("plots", JSONObject().apply { plots.forEach { (id, text) -> put(id.toString(), text) } })
        .put("missed", JSONObject().apply { missed.forEach { (id, day) -> put(id.toString(), day) } })
        .toString()

    /** What [encode] kept; null for a file that is not one. */
    internal fun decode(text: String): Pair<Map<UUID, String>, Map<UUID, Long>>? = runCatching {
        val data = JSONObject(text)
        val plots = HashMap<UUID, String>()
        data.optJSONObject("plots")?.let { kept ->
            kept.keys().forEach { key ->
                val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return@forEach
                kept.optString(key).trim().takeIf { it.isNotEmpty() }?.let { plots[id] = it }
            }
        }
        val missed = HashMap<UUID, Long>()
        data.optJSONObject("missed")?.let { kept ->
            kept.keys().forEach { key ->
                val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return@forEach
                kept.optLong(key, -1L).takeIf { it >= 0 }?.let { missed[id] = it }
            }
        }
        plots to missed
    }.getOrNull()
}
