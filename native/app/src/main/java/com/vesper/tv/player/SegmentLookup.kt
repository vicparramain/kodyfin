package com.vesper.tv.player

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.anime.AnimeMap
import com.vesper.tv.anime.FillerKeeper
import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.operations.MediaSegmentApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The skips' look-up (Kodyfin's skips.find): for what plays, or the next episode ahead, the sources the device does not
 * keep fresh ([SegmentCache]) are asked all at once, each within 3 s, and the plan is made from every answer kept
 * ([SkipPlans]): the server's media segments, the file's chapters, TheIntroDB, IntroDB, and for anime AniSkip through
 * Fribb's map (anime/AnimeMap.kt, which the daily work fetches). Playback never waits for it: the player starts with its
 * chapters' marks and takes the plan as it comes. The logs say states and counts alone, never a title or an id. Pure but
 * for what it is given: the tests answer for the databases.
 */
class SegmentLookup(
    private val cache: SegmentCache,
    private val get: SegmentGet,
    private val anime: () -> AnimeMap?,
    private val timeoutMs: Long = SegmentSources.TIMEOUT_MS,
) {
    /**
     * What is looked up: an item's file ([SegmentSources.Target.lengthMs]), the series it belongs to, what the databases
     * are asked by, its chapters' parts (Segments.of) among [chapterCount] chapters, and whether its series numbers its
     * episodes absolutely (Fribb's map reads it).
     */
    data class Title(val id: String, val series: String?, val target: SegmentSources.Target, val chapters: List<Segment>,
                     val chapterCount: Int, val absolute: Boolean = false)

    /** The plan from what the device keeps alone, with no request: as playback starts (an episode looked up ahead has it all). */
    fun kept(title: Title): SkipPlan {
        val length = title.target.lengthMs
        if (length <= 0) return SkipPlan()
        return SkipPlans.of(cache.answers(title.id, length) + (SegmentSource.CHAPTERS to chaptersAnswer(title)), length,
            distances(title))
    }

    /**
     * The plan once every source not kept has answered (or failed), each within 3 s; [jellyfin] asks the server's own
     * media segments, [what] names the look-up in the log ("plays", "ahead").
     */
    suspend fun find(title: Title, jellyfin: (suspend () -> Answer)?, what: String): SkipPlan = coroutineScope {
        val length = title.target.lengthMs
        if (length <= 0) return@coroutineScope SkipPlan()
        val started = System.nanoTime()
        val chapters = chaptersAnswer(title)
        val before = cache.answers(title.id, length)
        val known = before[SegmentSource.CHAPTERS]
        if (known?.state != chapters.state || known?.data?.toString() != chapters.data?.toString()) {
            cache.put(title.id, length, SegmentSource.CHAPTERS, chapters, title.series)
        }
        val target = title.target
        val asks = LinkedHashMap<SegmentSource, Deferred<Answer>>()
        if (jellyfin != null && SegmentSource.JELLYFIN !in before) asks[SegmentSource.JELLYFIN] = async { server(jellyfin) }
        if (SegmentSource.THEINTRODB !in before) {
            asks[SegmentSource.THEINTRODB] = async { SegmentSources.theIntroDb(target, get, timeoutMs) }
        }
        if (SegmentSource.INTRODB !in before) asks[SegmentSource.INTRODB] = async { SegmentSources.introDb(target, get, timeoutMs) }
        if (!target.film && SegmentSource.ANISKIP !in before) {
            anime()?.find(target.tvdb, target.tmdb, target.season, target.episode, title.absolute)?.let { (mal, episode) ->
                asks[SegmentSource.ANISKIP] = async { SegmentSources.aniSkip(mal, episode, length, get, timeoutMs) }
            }
        }
        val said = asks.map { (source, ask) ->
            val answer = ask.await()
            cache.put(title.id, length, source, answer, title.series)
            val marks = if (answer.state == State.FOUND) " ${SkipPlans.marksOf(source, answer.data, length).size}" else ""
            "${source.name.lowercase()} ${answer.state.name.lowercase()}$marks"
        }
        cache.save()
        val plan = SkipPlans.of(cache.answers(title.id, length), length, distances(title))
        val seconds = String.format(Locale.ROOT, "%.1f", (System.nanoTime() - started) / 1e9)
        Out.i("segments: $what: " + (if (said.isEmpty()) "all kept" else said.joinToString(", ") + " in $seconds s") +
            "; marks: " + described(plan))
        plan
    }

    /** The series' other episodes' credits, for the series' guess. */
    private fun distances(title: Title): List<Long> = title.series?.let { cache.seriesDistances(it, title.id) }.orEmpty()

    /** The server's media segments: failed when it does not answer in time. */
    private suspend fun server(ask: suspend () -> Answer): Answer = try {
        withTimeoutOrNull(timeoutMs) { ask() } ?: Answer(State.FAILED)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Answer(State.FAILED)
    }

    companion object {
        @Volatile
        private var shared: SegmentLookup? = null

        /** The device's look-up: through Vesper's client (the Guard lets the three databases' routes through by GET alone). */
        fun of(context: Context, http: OkHttpClient): SegmentLookup = shared ?: synchronized(this) {
            shared ?: run {
                val app = context.applicationContext
                val client = http.newBuilder().callTimeout(SegmentSources.TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
                val get: SegmentGet = { url ->
                    withContext(Dispatchers.IO) {
                        val request = Request.Builder().url(url).header("User-Agent", SegmentSources.AGENT)
                            .header("Accept", "application/json").build()
                        client.newCall(request).execute().use { response ->
                            response.code to response.body?.string()?.let { text -> runCatching { JSONObject(text) }.getOrNull() }
                        }
                    }
                }
                SegmentLookup(SegmentCache.of(app), get, anime = { FillerKeeper.animeMap(app) }).also { shared = it }
            }
        }

        /**
         * What to look up for a Jellyfin film or episode playing a file of [lengthMs]: [series], an episode's series as the
         * server gave it (its ids; null while unknown), [chapters] the file's chapters' parts among [chapterCount].
         */
        fun titleOf(item: BaseItemDto, series: BaseItemDto?, lengthMs: Long, chapters: List<Segment>, chapterCount: Int): Title {
            val episode = item.type == BaseItemKind.EPISODE
            val target = if (episode) {
                SegmentSources.episode(item.providerIds, series?.providerIds, item.parentIndexNumber, item.indexNumber, lengthMs)
            } else SegmentSources.film(item.providerIds, lengthMs)
            return Title(item.id.toString(), item.seriesId?.toString()?.takeIf { episode }, target, chapters, chapterCount,
                absolute = series?.displayOrder.equals("absolute", ignoreCase = true))
        }

        /** The file's chapters' parts as a source's answer. */
        fun chaptersAnswer(title: Title): Answer =
            if (title.chapters.isEmpty()) Answer(State.NONE)
            else Answer(State.FOUND, SkipPlans.chaptersKept(title.chapters, title.chapterCount))

        /** The plan of the file's chapters alone: as a title begins, before anything kept or asked. */
        fun chaptersPlan(title: Title): SkipPlan =
            SkipPlans.of(mapOf(SegmentSource.CHAPTERS to chaptersAnswer(title)), title.target.lengthMs)

        /** The server's own media segments of [id] (none on the friend's server: no intro-skipper plugin), as an answer. */
        suspend fun mediaSegments(api: ApiClient, id: UUID): Answer {
            val found = MediaSegmentApi(api).getItemSegments(id, SERVER_TYPES).content.items
            return SegmentSources.jellyfin(found.map { Triple(it.type.serialName, it.startTicks, it.endTicks) })
        }

        private val SERVER_TYPES = listOf(MediaSegmentType.INTRO, MediaSegmentType.RECAP, MediaSegmentType.OUTRO,
            MediaSegmentType.PREVIEW)

        /** The plan's marks for the log: each kind and its source, "?" where probable ("intro theintrodb?, credits chapters"). */
        fun described(plan: SkipPlan): String = plan.segments.joinToString(", ") { mark ->
            val kind = if (mark.kind == SegmentKind.OUTRO) "credits" else mark.kind.name.lowercase()
            "$kind ${mark.source.name.lowercase()}" + if (mark.sure) "" else "?"
        }.ifEmpty { "none" } + (if (plan.scene != null) ", a scene after the credits" else "")
    }
}
