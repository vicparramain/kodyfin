package com.vesper.tv.ai

import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Server
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Why a recap shows no text; ¿Quién es este? no one ([NOBODY]); Buscar una escena no moment ([NOT_FOUND]),
 * nothing heard ([NOT_HEARD]) or no recogniser on the TV ([NO_VOICE]).
 */
enum class NoText { NO_KEY, NOTHING_SEEN, NO_SUBTITLES, QUIET, QUOTA, KEY, FAILED, NOBODY, NOT_FOUND, NOT_HEARD, NO_VOICE }

/** What a recap's view shows: Gemini at work, its paragraphs, or why there are none. */
sealed interface RecapState {
    /** [reading]: the server reads the title's subtitles for the first time (up to a couple of minutes). */
    data class Working(val reading: Boolean = false) : RecapState
    data class Ready(val paragraphs: List<String>) : RecapState
    data class Empty(val why: NoText) : RecapState
}

/** What ¿Quién es este? shows: the dialogue being read, who it names, or why no one shows. */
sealed interface XrayState {
    data class Working(val reading: Boolean = false) : XrayState
    data class Ready(val around: Around) : XrayState
    /** [window]: the seconds it looked back over, for [NoText.NOBODY]. */
    data class Empty(val why: NoText, val window: Double = 0.0) : XrayState
}

/** What Buscar una escena shows: the recogniser listening, the search at work, the moments, or why there are none. */
sealed interface SceneState {
    data object Listening : SceneState
    /** [reading]: the server reads the subtitles for the first time; [asking]: Gemini looks for it. */
    data class Working(val request: String, val reading: Boolean = false, val asking: Boolean = false) : SceneState
    data class Ready(val request: String, val moments: List<Moment>) : SceneState
    data class Empty(val request: String?, val why: NoText) : SceneState
}

/** Ponme al día's view: where its text stops and when the title was last played, as soon as they are known. */
data class CatchUpView(val last: Last? = null, val lastPlayed: String = "", val state: RecapState = RecapState.Working())

/** What [Recaps.firstFull] found: a track and its cues, or none, [thin] when only tracks of signs were read. */
sealed interface FullTrack {
    data class Found(val track: TextTrack, val cues: List<Cue>) : FullTrack
    data class None(val thin: Boolean) : FullTrack
}

/** What the recaps read of a film or an episode: where it was left, its length and its source's text tracks. */
class RecapItem(
    val id: UUID,
    val sourceId: String?,
    val tracks: List<TextTrack>,
    val position: Double,
    val runtime: Double,
    val played: Boolean,
    val lastPlayed: String,
)

/**
 * Ponme al día and ¿Qué me he perdido? on the device (Kodyfin's service.kodyfin recaps, kept): the
 * dialogue read once a file and kept, the recaps kept by the point they were made for, and one question
 * to Gemini at a time. The first request for a file's embedded subtitles makes the friend's server
 * extract every text track of the file (16 s for an episode, two minutes for a film): it is asked with a
 * long timeout, in the app's own scope (a view that closes meanwhile does not waste it), one file at a
 * time, and only where a Gemini key can use it. Logs name counts, tokens and times only.
 */
class Recaps(private val app: VesperApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val subtitles = SubtitleStore(File(app.filesDir, "subtitles"))
    private val kept = RecapStore(File(app.filesDir, "recaps"))
    private val fetches = HashMap<String, Deferred<List<Cue>?>>()
    private val fetchLock = Mutex()
    /** One subtitle request to the server at a time (the recaps' dialogue and the AI subtitles' source alike). */
    private val serverTurn = Mutex()
    private val turn = Mutex()
    @Volatile
    private var lastAsk = 0L
    /** The cast ¿Quién es este? read for the title playing: an episode's with its series' regulars. */
    @Volatile
    private var castKept: Pair<UUID, List<Person>>? = null

    /** The household's Gemini key, as the computer wrote it; null without one (nothing of this shows then). */
    fun key(): String? = app.server()?.config?.geminiKey

    private fun gemini(key: String, timeoutMs: Long, model: String = Gemini.MODEL) =
        Gemini(key, Gemini.okhttp(app.http, timeoutMs), model)

    /**
     * An item's dialogue: its best full text track, kept or fetched; null when it has none (only signs, or
     * the server gave none). [onReading] says the server is reading the file meanwhile.
     */
    suspend fun dialogue(server: Server, itemId: UUID, sourceId: String, tracks: List<TextTrack>, minutes: Double,
                         onReading: () -> Unit = {}): List<Cue>? {
        val order = SubtitleText.ranked(tracks)
        if (order.isEmpty()) return null
        for (track in order) {
            subtitles.get(itemId.toString(), sourceId, track.index)?.let { if (SubtitleText.full(it, minutes)) return it }
        }
        val name = "$itemId/$sourceId"
        val fetch = fetchLock.withLock {
            fetches[name]?.takeIf { it.isActive }
                ?: scope.async { fetchFull(server, itemId, sourceId, order, minutes) }.also { fetches[name] = it }
        }
        onReading()
        return fetch.await()
    }

    private suspend fun fetchFull(server: Server, itemId: UUID, sourceId: String, order: List<TextTrack>,
                                  minutes: Double): List<Cue>? = (firstFull(server, itemId, sourceId, order, minutes) as? FullTrack.Found)?.cues

    /**
     * A track's cues, kept or asked of the server, one request at a time (the first for a file makes the
     * server extract every text track of it, up to a couple of minutes; each next one takes a moment); null
     * when the server gave none. Throws IOException when the server did not answer.
     */
    suspend fun track(server: Server, itemId: UUID, sourceId: String, track: TextTrack): List<Cue>? {
        subtitles.get(itemId.toString(), sourceId, track.index)?.let { return it }
        return serverTurn.withLock {
            subtitles.get(itemId.toString(), sourceId, track.index)?.let { return@withLock it }
            val format = SubtitleText.fetchFormat(track)
            val bytes = server.subtitleFile(itemId, sourceId, track.index, format) ?: return@withLock null
            val text = SubtitleText.decode(bytes)
            SubtitleText.parse(text, format).also { if (it.isNotEmpty()) subtitles.put(itemId.toString(), sourceId, track.index, format, text) }
        }
    }

    /**
     * The first of [order] whose cues are a whole dialogue, not only the signs on screen, kept or fetched in
     * turn; or why none is: only tracks of signs ([FullTrack.None.thin]) or the server gave none.
     */
    suspend fun firstFull(server: Server, itemId: UUID, sourceId: String, order: List<TextTrack>, minutes: Double): FullTrack {
        val started = SystemClock.elapsedRealtime()
        var thin = false
        for ((tried, track) in order.withIndex()) {
            val cues = try {
                track(server, itemId, sourceId, track)
            } catch (e: IOException) {
                // The server did not answer: the next track would wait as long
                Out.i("recaps: no subtitles from the server after ${SystemClock.elapsedRealtime() - started} ms (${e.javaClass.simpleName})")
                return FullTrack.None(thin)
            }
            if (cues.isNullOrEmpty()) continue
            if (SubtitleText.full(cues, minutes)) {
                Out.i("recaps: text read, track ${tried + 1} of ${order.size}, ${cues.size} cues in ${SystemClock.elapsedRealtime() - started} ms")
                return FullTrack.Found(track, cues)
            }
            thin = true
        }
        Out.i("recaps: no full text track among ${order.size}")
        return FullTrack.None(thin)
    }

    /** The dialogue read ahead, as Kodyfin did 45 s into a title: ¿Qué me he perdido? then answers at once. */
    fun prefetch(itemId: UUID, sourceId: String?, tracks: List<TextTrack>, minutes: Double) {
        if (key() == null || sourceId == null || SubtitleText.ranked(tracks).isEmpty()) return
        val server = app.server() ?: return
        scope.launch {
            try {
                dialogue(server, itemId, sourceId, tracks, minutes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("recaps: reading ahead failed", e)
            }
        }
    }

    /**
     * The daily AI rows' request (DailyKeeper, [DailyAi]) in its turn among these: [block] asks with the
     * household's key, [timeoutMs] a request, of [model] (Flash-Lite unless said: the plots' translations ask
     * Flash); null without a key.
     */
    suspend fun <T> daily(timeoutMs: Long, model: String = Gemini.MODEL, block: suspend (Gemini) -> T): T? {
        val key = key() ?: return null
        return inTurn { block(gemini(key, timeoutMs, model)) }
    }

    /** One question to Gemini at a time, [TURN_GAP_MS] after the last: the free tier counts a minute's. */
    private suspend fun <T> inTurn(block: suspend () -> T): T = turn.withLock {
        val wait = lastAsk + TURN_GAP_MS - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        try {
            block()
        } finally {
            lastAsk = SystemClock.elapsedRealtime()
        }
    }

    private fun why(error: Throwable): NoText {
        val ai = error as? AiError
        Out.i("recaps: no text (${ai?.kind ?: error.javaClass.simpleName}${ai?.status?.let { " $it" } ?: ""})")
        return when {
            ai?.kind == AiKind.QUOTA && ai.daily -> NoText.QUOTA
            ai?.kind == AiKind.KEY -> NoText.KEY
            else -> NoText.FAILED
        }
    }

    private fun lastOf(point: Point) = Last(if (point.film) "" else "T${point.season} · E${point.episode}", point.name,
        point.season, point.episode, if (point.finished) null else (point.position / 60).toInt())

    /**
     * Ponme al día for a film in progress or a series begun: what was seen up to where it was left, made
     * once for that point and kept. [fits]: whether paragraphs fit the view; [show] takes each step.
     */
    suspend fun catchUp(titleId: UUID, film: Boolean, fits: (List<String>) -> Boolean, show: (CatchUpView) -> Unit) {
        val key = key() ?: return show(CatchUpView(state = RecapState.Empty(NoText.NO_KEY)))
        val server = app.server() ?: return show(CatchUpView(state = RecapState.Empty(NoText.FAILED)))
        var view = CatchUpView()
        try {
            val episodes: List<RecapEpisode>
            val point: Point
            var item: RecapItem? = null
            if (film) {
                item = server.recapItem(titleId)
                point = Recap.moviePoint(titleId.toString(), item.position, item.runtime, item.played, item.lastPlayed)
                    ?: return show(CatchUpView(state = RecapState.Empty(NoText.NOTHING_SEEN)))
                episodes = emptyList()
            } else {
                episodes = server.recapEpisodes(titleId)
                point = Recap.seriesPoint(episodes, titleId.toString())
                    ?: return show(CatchUpView(state = RecapState.Empty(NoText.NOTHING_SEEN)))
            }
            recapAt(server, key, titleId, film, point, episodes, item, fits) {
                view = it
                show(it)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(view.copy(state = RecapState.Empty(why(e))))
        }
    }

    /**
     * Ponme al día made for [point], or read where it was kept for it: each step to [show], the last Ready or Empty.
     * [item]: the film's own, when read already.
     */
    private suspend fun recapAt(server: Server, key: String, titleId: UUID, film: Boolean, point: Point,
                                episodes: List<RecapEpisode>, item: RecapItem?, fits: (List<String>) -> Boolean,
                                show: (CatchUpView) -> Unit) {
        var view = CatchUpView(lastOf(point), point.lastPlayed)
        show(view)
        kept.get(titleId.toString(), Recap.pointKey(point))?.let { (last, paragraphs) ->
            return show(CatchUpView(last, point.lastPlayed, RecapState.Ready(paragraphs)))
        }
        val source = item ?: server.recapItem(UUID.fromString(point.item))
        val cues = source.sourceId?.let { sourceId ->
            dialogue(server, source.id, sourceId, source.tracks, source.runtime / 60.0,
                onReading = { show(view.copy(state = RecapState.Working(reading = true))) })
        }
        val data = Recap.recapInput(point, episodes, cues)
            ?: return show(view.copy(state = RecapState.Empty(if (film) NoText.NO_SUBTITLES else NoText.NOTHING_SEEN)))
        view = CatchUpView(data.last, point.lastPlayed)
        show(view)
        val made = inTurn { Recap.recap(gemini(key, ASK_TIMEOUT_MS), data, fits) }
        kept.put(titleId.toString(), Recap.pointKey(point), data.last, made.paragraphs)
        Out.i("recaps: ponme al día, ${made.paragraphs.size} paragraphs (${made.dropped} sentences left out), " +
            "${made.answer.usage.prompt}+${made.answer.usage.output} tokens, ${"%.1f".format(made.answer.seconds)} s, ${made.answer.tries} tries")
        show(view.copy(state = RecapState.Ready(made.paragraphs)))
    }

    /**
     * Ponme al día's offer at playback (Kodyfin's): what [now] plays from [startS] (seconds) was last played a week ago
     * or more and goes on where it was left ([Recap.offers]); its recap made for that point, or kept, or null. Where it
     * was left is read from what Jellyfin said before this playback began ([NowPlaying.before]), as Jellyfin counts the
     * playback as the title's last play from its start and its position moves with it; the other episodes as they are.
     */
    suspend fun offer(now: NowPlaying, startS: Double, fits: (List<String>) -> Boolean): CatchUpView? {
        val key = key() ?: return null
        val before = now.before ?: return null
        val server = app.server() ?: return null
        val playing = now.title.id.toString()
        val series = now.seriesId
        return try {
            val episodes = if (series == null) emptyList() else server.recapEpisodes(series).map { episode ->
                if (episode.id == playing) episode.copy(played = before.played, position = before.position, lastPlayed = before.lastPlayed)
                else episode
            }
            val point = (if (series == null) Recap.moviePoint(playing, before.position, now.runtimeSeconds, before.played, before.lastPlayed)
                else Recap.seriesPoint(episodes, series.toString())) ?: return null
            if (!Recap.offers(point, playing, startS, java.time.Instant.now())) return null
            // A film's text is the file's that plays, as it was before this playback
            val item = if (series != null) null else RecapItem(now.title.id, now.sourceId, now.texts, before.position,
                now.runtimeSeconds, before.played, before.lastPlayed)
            var made: CatchUpView? = null
            recapAt(server, key, series ?: now.title.id, series == null, point, episodes, item, fits) { made = it }
            made?.takeIf { it.state is RecapState.Ready }?.also { Out.i("recaps: ponme al día offered at playback") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.failure("recaps: the offer at playback", e)
            null
        }
    }

    /**
     * ¿Qué me he perdido?: the last ten minutes of what plays, up to [position] (seconds), from its
     * dialogue. Quiet minutes are said without asking.
     */
    suspend fun missed(itemId: UUID, sourceId: String?, tracks: List<TextTrack>, minutes: Double, position: Double,
                       fits: (List<String>) -> Boolean, show: (RecapState) -> Unit) {
        val key = key() ?: return show(RecapState.Empty(NoText.NO_KEY))
        val server = app.server() ?: return show(RecapState.Empty(NoText.FAILED))
        try {
            val cues = sourceId?.let { dialogue(server, itemId, it, tracks, minutes, onReading = { show(RecapState.Working(reading = true)) }) }
                ?: return show(RecapState.Empty(NoText.NO_SUBTITLES))
            val data = Recap.missedInput(cues, position) ?: return show(RecapState.Empty(NoText.NO_SUBTITLES))
            if (data.text.isEmpty()) return show(RecapState.Empty(NoText.QUIET))
            show(RecapState.Working())
            val made = inTurn { Recap.missed(gemini(key, ASK_TIMEOUT_MS), data, fits) }
            Out.i("recaps: qué me he perdido, ${made.paragraphs.size} paragraphs (${made.dropped} sentences left out), " +
                "${made.answer.usage.prompt}+${made.answer.usage.output} tokens, ${"%.1f".format(made.answer.seconds)} s")
            show(RecapState.Ready(made.paragraphs))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(RecapState.Empty(why(e)))
        }
    }

    /**
     * ¿Quién es este? at [position] (seconds) of what plays: the dialogue the recaps read (read ahead, else now:
     * nothing is asked of Gemini), then who of the cast it names before the moment. An episode's cast takes its
     * series' regulars too, which an episode may leave out (one request a title, kept).
     */
    suspend fun whoIs(now: NowPlaying, position: Double, show: (XrayState) -> Unit) {
        val server = app.server() ?: return show(XrayState.Empty(NoText.FAILED))
        try {
            val sourceId = now.sourceId ?: return show(XrayState.Empty(NoText.NO_SUBTITLES))
            val cues = dialogue(server, now.title.id, sourceId, now.texts, now.runtimeSeconds / 60.0,
                onReading = { show(XrayState.Working(reading = true)) }) ?: return show(XrayState.Empty(NoText.NO_SUBTITLES))
            val people = castOf(server, now)
            val found = withContext(Dispatchers.Default) { Xray.around(cues, position, people) }
            Out.i("recaps: quién es este, ${found.named.size} named in ${found.window.toInt()} s, of ${people.size} in the cast")
            show(if (found.named.isEmpty()) XrayState.Empty(NoText.NOBODY, minOf(found.window, position)) else XrayState.Ready(found))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.failure("recaps: quién es este failed", e)
            show(XrayState.Empty(NoText.FAILED))
        }
    }

    /**
     * Buscar una escena: [request] (what the TV's recogniser heard) looked for in the dialogue of what plays,
     * as a phrase first, and only when no line holds it asked of Gemini with the whole dialogue (the request
     * and the subtitles' text, nothing else). [position]: where the video waits, so a moment past it is said
     * to come later. Logs name counts, tokens and times only, never the request.
     */
    suspend fun findScene(now: NowPlaying, request: String, position: Double, show: (SceneState) -> Unit) {
        val server = app.server() ?: return show(SceneState.Empty(request, NoText.FAILED))
        try {
            val sourceId = now.sourceId ?: return show(SceneState.Empty(request, NoText.NO_SUBTITLES))
            show(SceneState.Working(request))
            val cues = dialogue(server, now.title.id, sourceId, now.texts, now.runtimeSeconds / 60.0,
                onReading = { show(SceneState.Working(request, reading = true)) })
                ?: return show(SceneState.Empty(request, NoText.NO_SUBTITLES))
            val said = withContext(Dispatchers.Default) { Scenes.local(cues, request) }
            if (said.isNotEmpty()) {
                Out.i("recaps: escena, ${said.size} found in the subtitles")
                return show(SceneState.Ready(request, Scenes.moments(cues, said, position)))
            }
            val key = key() ?: return show(SceneState.Empty(request, NoText.NOT_FOUND))
            val data = withContext(Dispatchers.Default) { Scenes.described(cues, request) }
            if (data.numbers.isEmpty()) return show(SceneState.Empty(request, NoText.NO_SUBTITLES))
            show(SceneState.Working(request, asking = true))
            val (found, answer) = inTurn { Scenes.ask(gemini(key, ASK_TIMEOUT_MS), data) }
            Out.i("recaps: escena, ${found.size} found by Gemini, ${answer.usage.prompt}+${answer.usage.output} tokens, " +
                "${"%.1f".format(answer.seconds)} s")
            show(if (found.isEmpty()) SceneState.Empty(request, NoText.NOT_FOUND)
                else SceneState.Ready(request, Scenes.moments(cues, found, position)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(SceneState.Empty(request, why(e)))
        }
    }

    private suspend fun castOf(server: Server, now: NowPlaying): List<Person> {
        castKept?.takeIf { it.first == now.title.id }?.let { return it.second }
        val own = now.characters
        val series = now.seriesId
        val all = if (series == null) own else {
            val known = own.map { it.id }.toSet()
            val regulars = try {
                server.actors(series).filter { it.id !in known }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.i("recaps: no series cast (${e.javaClass.simpleName})")
                emptyList()
            }
            own + regulars
        }
        castKept = now.title.id to all
        return all
    }

    companion object {
        /** Seconds between two questions (the free tier counts fifteen a minute). */
        const val TURN_GAP_MS = 4_000L
        /** A question's own timeout; the budget of its tries is Recap's. */
        const val ASK_TIMEOUT_MS = 45_000L
    }
}

/**
 * The subtitle files fetched for the recaps, kept on the device as the server gave them: one file a
 * track, the newest [keep] kept, none trusted past [MAX_AGE_MS] (a file replaced on the server gets
 * new ones). In the app's private files only.
 */
class SubtitleStore(private val folder: File, private val keep: Int = 60) {
    private fun name(item: String, source: String, index: Int) = "${item}_${source}_$index".replace(Regex("[^A-Za-z0-9_-]"), "")

    /** A kept track's cues, or null. */
    fun get(item: String, source: String, index: Int): List<Cue>? {
        val base = name(item, source, index)
        for (format in listOf("srt", "ass")) {
            val file = File(folder, "$base.$format")
            if (!file.isFile || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS) continue
            return runCatching { SubtitleText.parse(file.readText(), format) }.getOrNull()
        }
        return null
    }

    fun put(item: String, source: String, index: Int, format: String, text: String) {
        runCatching {
            folder.mkdirs()
            val file = File(folder, "${name(item, source, index)}.$format")
            val part = File(folder, file.name + ".part")
            part.writeText(text)
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
            prune(folder, keep)
        }
    }

    companion object {
        const val MAX_AGE_MS = 60L * 86_400_000L
    }
}

/** The recaps kept on the device, one file a title: the point it was made for, where it stops and its text. */
class RecapStore(private val folder: File, private val keep: Int = 60) {
    private fun file(title: String) = File(folder, title.replace(Regex("[^A-Za-z0-9_-]"), "") + ".json")

    /** A title's recap made for [key] (Recap.pointKey), or null. */
    fun get(title: String, key: String): Pair<Last, List<String>>? = runCatching {
        val found = JSONObject(file(title).readText())
        if (found.optInt("version") != VERSION || found.optString("key") != key) return null
        val last = found.getJSONObject("last")
        val paragraphs = found.getJSONArray("paragraphs").let { list -> (0 until list.length()).map { list.getString(it) } }
        if (paragraphs.isEmpty()) return null
        Last(last.optString("ref"), last.optString("name"), last.optInt("season").takeIf { last.has("season") },
            last.optInt("episode").takeIf { last.has("episode") }, last.optInt("until").takeIf { last.has("until") }) to
            paragraphs.map { Singular.of(it) }
    }.getOrNull()

    fun put(title: String, key: String, last: Last, paragraphs: List<String>) {
        runCatching {
            folder.mkdirs()
            val json = JSONObject().put("version", VERSION).put("key", key)
                .put("last", JSONObject().put("ref", last.ref).put("name", last.name)
                    .apply { last.season?.let { put("season", it) } }
                    .apply { last.episode?.let { put("episode", it) } }
                    .apply { last.until?.let { put("until", it) } })
                .put("paragraphs", JSONArray(paragraphs))
            val target = file(title)
            val part = File(folder, target.name + ".part")
            part.writeText(json.toString())
            if (!part.renameTo(target)) {
                target.delete()
                part.renameTo(target)
            }
            prune(folder, keep)
        }
    }

    companion object {
        const val VERSION = 1
    }
}

/** The newest [keep] files of a folder kept, the rest deleted. */
private fun prune(folder: File, keep: Int) {
    val files = folder.listFiles { file -> file.isFile && !file.name.endsWith(".part") }?.toList() ?: return
    if (files.size <= keep) return
    files.sortedBy { it.lastModified() }.take(files.size - keep).forEach { it.delete() }
}
