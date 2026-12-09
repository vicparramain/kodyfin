package com.vesper.tv.jellyfin

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.PlotTranslation
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.tmdb.SeasonEpisode
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.CancellationException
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Spanish plots for the library's films, series and episodes whose own plot reads as English ([PlotLanguage]: Jellyfin
 * read it before TMDb had one in Spanish; 354 of the 19,384 titles on 9 December 2026, most of them new, so Inicio's).
 * Every title Vesper makes asks here ([over]): one not known yet goes in a queue that one worker drains, a request a
 * quarter of a second apart, and the title reads in Spanish the next time it is made, Inicio's hero at once (it reads
 * [of], which Compose follows). A page asks at once and waits a moment ([now]). Kept on the device (spanish-plots.json).
 * An episode's comes from its season's page on TMDb (one request a season a day), taken only where TMDb's episode of its
 * number aired when Jellyfin's did. Spain's Spanish first, then Latin America's (Tmdb.LATIN), which TMDb has for many a
 * title Spain's lacks (Lobezno y los X-Men's episodes): Spanish either way, where the alternative is English.
 *
 * Where TMDb has neither, or cannot be asked (no TMDb id, an episode whose numbers it does not share), Gemini translates
 * the English plot (ai/PlotTranslation; the household's choice of 9 December 2026), with a Gemini key: the plots alone
 * go to Google, [PlotTranslation.BATCH] a request gathered for [GATHER_MS] as rows are made, [TRANSLATIONS_A_DAY]
 * requests a day at most, each once nobody presses a key and nothing plays, in its turn among the recaps'. A plot TMDb
 * had none for is asked again after [RETRY_DAYS], and so is one whose translation failed its check.
 */
object SpanishPlots {
    private const val FILE = "spanish-plots.json"
    const val RETRY_DAYS = 7L
    private const val PAUSE_MS = 250L
    private const val SAVE_AFTER_MS = 2_000L
    /** How long the first plot to translate waits for the others the rows being made add. */
    private const val GATHER_MS = 20_000L
    /** Gemini's requests a day at most: [PlotTranslation.BATCH] plots each. */
    const val TRANSLATIONS_A_DAY = 10
    /** After a request that failed (Google busy, the minute's quota), the plots wait this long. */
    private const val FAILED_PAUSE_MS = 10 * 60_000L

    /** Item id to its Spanish plot: a Compose state, so the hero draws one the moment it is found. */
    private val plots = mutableStateMapOf<UUID, String>()
    /** Item id to the day TMDb had no Spanish plot for it. */
    private val missed = ConcurrentHashMap<UUID, Long>()
    /** The plots Gemini translated (the rest are TMDb's). */
    private val machine: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    /** Item id to the day Gemini's translation failed its check. */
    private val untranslated = ConcurrentHashMap<UUID, Long>()
    /** Items queued or asked of TMDb in this run: each once. */
    private val asked: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    /** Items waiting for Gemini or being translated: each once at a time. */
    private val translating: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    private val queue = Channel<Ask>(Channel.UNLIMITED)
    private val pending = Channel<Pending>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var started = false
    @Volatile
    private var saving = false
    /** The day Gemini's requests were counted, and how many went that day. */
    @Volatile
    private var aiDay = -1L
    @Volatile
    private var aiAsked = 0
    /** The day Google refused the key or the day's quota was spent: no more requests that day. */
    @Volatile
    private var aiStopped = -1L

    /** A title's TMDb reference ([ref]), or an episode's place on TMDb ([episode]), and its English plot. */
    private class Ask(val id: UUID, val ref: TmdbRef?, val episode: EpisodeAt?, val client: Tmdb, val english: String)

    /** An episode's place on TMDb: its series' TMDb id, its season and number as Jellyfin numbers them, when it aired. */
    private class EpisodeAt(val series: Int, val season: Int, val number: Int, val aired: LocalDate)

    /** A plot for Gemini: its item and its English text. */
    private class Pending(val id: UUID, val english: String)

    /** Seasons read from TMDb today, by series, season and language, with the day: one request serves all their episodes. */
    private val seasons = ConcurrentHashMap<Triple<Int, Int, String>, Pair<Long, List<SeasonEpisode>>>()

    /** The Spanish plot found for item [id], drawn instead of its own; null while none is known. */
    fun of(id: UUID): String? = plots[id]

    /**
     * The Spanish plot to draw for [item] when its own reads as English; null otherwise, or while none is known, and then
     * it is queued for TMDb, or for Gemini where TMDb has none.
     */
    fun over(context: Context, item: BaseItemDto, client: Tmdb?): String? {
        val english = englishPlot(item) ?: return null
        start(context)
        plots[item.id]?.let { return it }
        val ref = tmdbRef(context, item)
        val episode = if (ref == null) tmdbEpisode(context, item) else null
        if (client != null && (ref != null || episode != null) && !missedLately(item.id)) {
            if (asked.add(item.id)) queue.trySend(Ask(item.id, ref, episode, client, english))
        } else {
            translateLater(context, item.id, english)
        }
        return null
    }

    /** A page's: the plot known, else asked of TMDb at once (not queued); null when there is nothing to ask of it. */
    fun now(context: Context, item: BaseItemDto, client: Tmdb?): Deferred<String?>? {
        if (item.type != BaseItemKind.MOVIE && item.type != BaseItemKind.SERIES) return null
        val english = englishPlot(item) ?: return null
        start(context)
        plots[item.id]?.let { return CompletableDeferred(it) }
        val ref = tmdbRef(context, item)
        if (client == null || ref == null || missedLately(item.id)) {
            // Gemini's comes for the next opening: a batch takes too long for this one
            translateLater(context, item.id, english)
            return null
        }
        asked.add(item.id)
        val app = context.applicationContext
        return scope.async { ask(app, item.id, ref, client, english) }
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
            scope.launch { translateAll(app) }
            for (ask in queue) {
                if (plots.containsKey(ask.id) || missedLately(ask.id)) continue
                if (ask.ref != null) ask(app, ask.id, ask.ref, ask.client, ask.english)
                else if (ask.episode != null) askEpisode(app, ask.id, ask.episode, ask.client, ask.english)
                delay(PAUSE_MS)
            }
        }
    }

    /** A film's, a series' or an episode's own plot, when it reads as English. */
    private fun englishPlot(item: BaseItemDto): String? {
        if (item.type != BaseItemKind.MOVIE && item.type != BaseItemKind.SERIES && item.type != BaseItemKind.EPISODE) return null
        return item.overview?.trim()?.takeIf { PlotLanguage.looksEnglish(it) }
    }

    /** A film's or a series' TMDb reference: Jellyfin's id, else the daily index's. */
    private fun tmdbRef(context: Context, item: BaseItemDto): TmdbRef? {
        val kind = when (item.type) {
            BaseItemKind.MOVIE -> Kind.MOVIE
            BaseItemKind.SERIES -> Kind.SERIES
            else -> return null
        }
        val raw = ServerIndex.tmdbOf(item.providerIds?.get("Tmdb")) ?: DailyKeeper.index(context)?.entries?.get(item.id)?.tmdb
        return raw?.toIntOrNull()?.let { TmdbRef(kind, it) }
    }

    /**
     * An episode's place on TMDb: its series' TMDb id from the daily index, its season and number, and when it aired,
     * which TMDb's must agree with for the numbers to be trusted ([episodePlot]).
     */
    private fun tmdbEpisode(context: Context, item: BaseItemDto): EpisodeAt? {
        if (item.type != BaseItemKind.EPISODE) return null
        val season = item.parentIndexNumber ?: return null
        val number = item.indexNumber ?: return null
        val aired = item.premiereDate?.toLocalDate() ?: return null
        val series = item.seriesId?.let { DailyKeeper.index(context)?.entries?.get(it)?.tmdb }?.toIntOrNull() ?: return null
        return EpisodeAt(series, season, number, aired)
    }

    private suspend fun askEpisode(context: Context, id: UUID, at: EpisodeAt, client: Tmdb, english: String): String? {
        // Null when TMDb did not answer: asked again in the next run. Spain's Spanish first, then Latin America's
        val text = episodePlot(season(at, Tmdb.LANGUAGE, client) ?: return null, at.number, at.aired)
            ?: episodePlot(season(at, Tmdb.LATIN, client) ?: return null, at.number, at.aired)
        keep(context, id, text, english)
        return text
    }

    /** An episode's season in [language], from today's copy or TMDb; null when TMDb did not answer. */
    private suspend fun season(at: EpisodeAt, language: String, client: Tmdb): List<SeasonEpisode>? {
        val key = Triple(at.series, at.season, language)
        val today = today()
        seasons[key]?.takeIf { it.first == today }?.let { return it.second }
        return client.season(at.series, at.season, language)?.also { seasons[key] = today to it }
    }

    /** A Spanish plot TMDb has for item [id], or the day it had none, and then the English one goes to Gemini. */
    private fun keep(context: Context, id: UUID, text: String?, english: String) {
        if (text != null) {
            plots[id] = text
            missed.remove(id)
        } else {
            missed[id] = today()
            translateLater(context, id, english)
        }
        saveSoon(context)
    }

    /** A plot as Vesper shows it in place of an English one (its emphasis marks gone): none when empty or itself English. */
    private fun spanish(text: String): String? = PlotText.shown(text)?.takeIf { !PlotLanguage.looksEnglish(it) }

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

    private suspend fun ask(context: Context, id: UUID, ref: TmdbRef, client: Tmdb, english: String): String? {
        // Null when TMDb did not answer, or no longer has the title: asked again in the next run. Spain's Spanish first,
        // then Latin America's
        val details = client.details(ref) ?: return null
        val text = spanish(details.overview) ?: spanish(client.overview(ref, Tmdb.LATIN) ?: return null)
        keep(context, id, text, english)
        return text
    }

    /** [english], item [id]'s plot, queued for Gemini: with a key, and once a week at most for one that failed its check. */
    private fun translateLater(context: Context, id: UUID, english: String) {
        if (plots.containsKey(id) || untranslated[id]?.let { lately(it, today()) } == true || aiStopped == today()) return
        if (VesperApp.of(context).recaps.key() == null) return
        if (translating.add(id)) pending.trySend(Pending(id, english))
    }

    /** Gemini's worker: a batch at a time, gathered for [GATHER_MS] from the first plot that comes. */
    private suspend fun translateAll(context: Context) {
        while (true) {
            val first = pending.receive()
            delay(GATHER_MS)
            val batch = mutableListOf(first)
            while (batch.size < PlotTranslation.BATCH) batch += pending.tryReceive().getOrNull() ?: break
            val waiting = batch.filter { !plots.containsKey(it.id) }
            batch.filter { plots.containsKey(it.id) }.forEach { translating.remove(it.id) }
            if (waiting.isNotEmpty() && !translate(context, waiting)) {
                waiting.forEach { translating.remove(it.id) }
                delay(FAILED_PAUSE_MS)
            }
        }
    }

    /**
     * One request for [batch]: each translation that passes its check shows, each that fails waits [RETRY_DAYS]. False
     * when nothing was asked or Gemini did not answer: the plots are queued again as they are made. The log counts.
     */
    private suspend fun translate(context: Context, batch: List<Pending>): Boolean {
        val today = today()
        if (aiStopped == today) return false
        if (aiDay != today) {
            aiDay = today
            aiAsked = 0
        }
        if (aiAsked >= TRANSLATIONS_A_DAY) return false
        Quiet.await()
        aiAsked++
        saveSoon(context)
        val result = try {
            VesperApp.of(context).recaps.daily(PlotTranslation.TIMEOUT_MS, PlotTranslation.MODEL) { client ->
                PlotTranslation.ask(client, batch.map { it.english })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AiError) {
            if (error.kind == AiKind.KEY || (error.kind == AiKind.QUOTA && error.daily)) aiStopped = today
            Out.i("plots: no translation from Gemini (${error.kind}${error.status?.let { " $it" } ?: ""})")
            return false
        } catch (failed: Exception) {
            Out.failure("plots: the translation failed", failed)
            return false
        } ?: return false
        val (texts, answer) = result
        var kept = 0
        batch.forEachIndexed { index, wanted ->
            val text = PlotText.shown(texts.getOrNull(index))
            if (text != null) {
                plots[wanted.id] = text
                machine += wanted.id
                untranslated.remove(wanted.id)
                kept++
            } else {
                untranslated[wanted.id] = today
            }
            translating.remove(wanted.id)
        }
        saveSoon(context)
        Out.i("plots: Gemini translated $kept of ${batch.size} (request $aiAsked today); " +
            "${answer.usage.prompt}+${answer.usage.output} tokens, ${answer.tries} tries, ${"%.1f".format(answer.seconds)} s")
        return true
    }

    private fun missedLately(id: UUID): Boolean = missed[id]?.let { lately(it, today()) } == true

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun load(context: Context) {
        val text = file(context).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() } ?: return
        val kept = decode(text) ?: return
        val today = today()
        missed.putAll(kept.missed.filterValues { lately(it, today) })
        untranslated.putAll(kept.untranslated.filterValues { lately(it, today) })
        machine += kept.machine.filter { it in kept.plots }
        if (kept.aiDay == today && aiDay != today) {
            aiDay = today
            aiAsked = kept.aiAsked
        }
        // One write, so the hero reads them all at once
        if (kept.plots.isNotEmpty()) plots.putAll(kept.plots.filterKeys { it !in plots })
        Out.i("plots: ${kept.plots.size} in Spanish kept (${machine.size} translated by Gemini), ${missed.size} TMDb had none of lately")
    }

    private fun saveSoon(context: Context) {
        if (saving) return
        saving = true
        scope.launch {
            delay(SAVE_AFTER_MS)
            saving = false
            val today = today()
            val text = encode(plots.toMap(), missed.filterValues { lately(it, today) }, machine.toSet(),
                untranslated.filterValues { lately(it, today) }, aiDay, aiAsked)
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

    /** A day TMDb had none, or Gemini's failed, counts for [RETRY_DAYS]: asked again after. */
    internal fun lately(day: Long, today: Long): Boolean = today - day in 0 until RETRY_DAYS

    /** What the file keeps: the plots, the days TMDb had none, which plots Gemini translated, its failures and its day's count. */
    internal data class Kept(val plots: Map<UUID, String>, val missed: Map<UUID, Long>, val machine: Set<UUID> = emptySet(),
                             val untranslated: Map<UUID, Long> = emptyMap(), val aiDay: Long = -1L, val aiAsked: Int = 0)

    /**
     * As kept: {"plots": {item id: plot}, "missed": {item id: day}, "machine": [item id], "untranslated": {item id: day},
     * "gemini": {"day": day, "asked": requests}}.
     */
    internal fun encode(plots: Map<UUID, String>, missed: Map<UUID, Long>, machine: Set<UUID> = emptySet(),
                        untranslated: Map<UUID, Long> = emptyMap(), aiDay: Long = -1L, aiAsked: Int = 0): String = JSONObject()
        .put("plots", JSONObject().apply { plots.forEach { (id, text) -> put(id.toString(), text) } })
        .put("missed", JSONObject().apply { missed.forEach { (id, day) -> put(id.toString(), day) } })
        .put("machine", JSONArray().apply { machine.filter { it in plots }.forEach { put(it.toString()) } })
        .put("untranslated", JSONObject().apply { untranslated.forEach { (id, day) -> put(id.toString(), day) } })
        .put("gemini", JSONObject().put("day", aiDay).put("asked", aiAsked))
        .toString()

    /** What [encode] kept; null for a file that is not one. A file of before Gemini's translations reads as having none. */
    internal fun decode(text: String): Kept? = runCatching {
        val data = JSONObject(text)
        fun days(name: String): Map<UUID, Long> {
            val found = HashMap<UUID, Long>()
            data.optJSONObject(name)?.let { kept ->
                kept.keys().forEach { key ->
                    val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return@forEach
                    kept.optLong(key, -1L).takeIf { it >= 0 }?.let { found[id] = it }
                }
            }
            return found
        }
        val plots = HashMap<UUID, String>()
        data.optJSONObject("plots")?.let { kept ->
            kept.keys().forEach { key ->
                val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return@forEach
                // Cleaned as read: a plot kept before PlotText (TMDb's with its asterisks) is drawn without them
                PlotText.shown(kept.optString(key))?.let { plots[id] = it }
            }
        }
        val machine = HashSet<UUID>()
        data.optJSONArray("machine")?.let { kept ->
            for (index in 0 until kept.length()) runCatching { UUID.fromString(kept.optString(index)) }.getOrNull()?.let(machine::add)
        }
        val gemini = data.optJSONObject("gemini")
        Kept(plots, days("missed"), machine, days("untranslated"), gemini?.optLong("day", -1L) ?: -1L, gemini?.optInt("asked", 0) ?: 0)
    }.getOrNull()
}
