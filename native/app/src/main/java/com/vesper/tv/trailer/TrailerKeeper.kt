package com.vesper.tv.trailer

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.youtube.Chosen
import com.vesper.tv.youtube.Unplayable
import com.vesper.tv.youtube.YouTube
import com.vesper.tv.youtube.YouTubeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * What a trailer is asked for, wherever its button is: the title's name and pictures for the screen while it
 * loads, and where its trailers are ([titleId] for Jellyfin's, [tmdb] for TMDb's; [info] when a page has read it,
 * [known] when they are found already). [focusBack] gives the focus back to the button as the trailer closes.
 */
data class TrailerAsk(
    val name: String,
    val logo: String? = null,
    val backdrop: String? = null,
    val titleId: UUID? = null,
    /** A film or a series, for TMDb's route. */
    val kind: Kind = Kind.MOVIE,
    val tmdb: TmdbRef? = null,
    val info: TrailerInfo? = null,
    val known: List<TrailerRef>? = null,
    /** A video a phone shared (phone/): no trailer, so the screen names it as it is. */
    val shared: Boolean = false,
) {
    val key: String get() = titleId?.toString() ?: tmdb?.let { "tmdb:${it.kind}:${it.id}" }
        ?: (known?.firstOrNull() as? TrailerRef.YouTube)?.takeIf { shared }?.let { "youtube:${it.videoId}" } ?: name

    companion object {
        /** A card's or a page's title: Jellyfin's by its id, a service's by its TMDb id. Episodes have none of their own. */
        fun of(title: Title, info: TrailerInfo? = null, known: List<TrailerRef>? = null): TrailerAsk {
            val mark = title.elsewhere
            val kind = if (title.kind == Kind.SERIES) Kind.SERIES else Kind.MOVIE
            return TrailerAsk(title.name, title.logo, title.backdrop, titleId = title.id.takeIf { mark == null }, kind = kind,
                tmdb = mark?.ref ?: info?.tmdb?.let { TmdbRef(kind, it) }, info = info, known = known)
        }

        /** Whether a title can have a trailer at all: a film or a series, Jellyfin's or a service's. */
        fun offered(title: Title): Boolean = title.kind == Kind.MOVIE || title.kind == Kind.SERIES
    }
}

/** A trailer ready for the player: a file of the library's, or a YouTube video's streams; [ref] the one it is. */
sealed interface TrailerStream {
    val ref: TrailerRef

    data class File(val url: String, val headers: Map<String, String>, override val ref: TrailerRef) : TrailerStream
    data class Tube(val chosen: Chosen, override val ref: TrailerRef) : TrailerStream
}

/** Why no trailer plays: there is none, or none of them could be had. */
class NoTrailer(val none: Boolean, val why: Unplayable? = null) : Exception(if (none) "none" else why?.name ?: "failed")

/**
 * A title's trailers, found and resolved off the screen's thread, nothing on Inicio's load: a page finds its own once
 * it has read the title (Jellyfin's item says its local ones and YouTube links; TMDb's videos are one request), a card's
 * menu and the carousel only when asked. Found trailers are kept for the app's life (the newest 300 titles); a trailer's
 * streams are resolved as it is asked for, or ahead when the focus rests on its button, and kept 30 minutes (YouTube's
 * addresses last some hours). The log names no title and no video.
 */
object TrailerKeeper {
    private const val KEEP = 300
    private const val STREAM_MS = 30 * 60_000L
    /** How many of a title's trailers are tried before the screen says none could be opened. */
    private const val TRIES = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val found = object : LinkedHashMap<String, List<TrailerRef>>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TrailerRef>>?) = size > KEEP
    }
    private val streams = HashMap<String, Pair<Long, Deferred<TrailerStream>>>()

    /** The trailers already found for [ask], or null while not asked. */
    fun known(ask: TrailerAsk): List<TrailerRef>? = ask.known ?: synchronized(found) { found[ask.key] }

    /**
     * [ask]'s trailers in their order ([Trailers.order]): what the page read, Jellyfin's item where it has not, TMDb's
     * videos where there is a key and an id. Empty when there are none; a source that does not answer counts as none.
     */
    suspend fun find(context: Context, ask: TrailerAsk): List<TrailerRef> {
        known(ask)?.let { return it }
        val app = VesperApp.of(context)
        val list = withContext(Dispatchers.IO) {
            val server = app.server()
            val info = ask.info ?: ask.titleId?.let { id ->
                try {
                    server?.trailers(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Out.failure("trailer: the title's item", e)
                    null
                }
            }
            val tmdb = ask.tmdb ?: info?.tmdb?.let { TmdbRef(ask.kind, it) }
            val key = server?.config?.tmdbKey
            val videos = if (tmdb == null || key == null) emptyList() else Tmdb(app.http, key).videos(tmdb).orEmpty()
            Trailers.order(info ?: TrailerInfo(), ask.titleId, videos)
        }
        Out.i("trailer: ${list.size} found (${list.count { it is TrailerRef.Local }} local)")
        synchronized(found) { found[ask.key] = list }
        return list
    }

    /** Resolves [ask]'s first trailer ahead, as the focus rests on its button: the screen then starts at once. */
    fun warm(context: Context, ask: TrailerAsk) {
        val app = context.applicationContext
        synchronized(streams) {
            val kept = streams[ask.key]
            if (kept != null && System.currentTimeMillis() - kept.first < STREAM_MS && !kept.second.isCancelled) return
            streams[ask.key] = System.currentTimeMillis() to scope.async { resolve(app, ask, skip = emptySet()) }
        }
    }

    /** [ask]'s first trailer that can be played, but those in [skip] (one that failed in the player). */
    suspend fun stream(context: Context, ask: TrailerAsk, skip: Set<TrailerRef> = emptySet()): TrailerStream {
        if (skip.isEmpty()) {
            val kept = synchronized(streams) { streams[ask.key] }
            if (kept != null && System.currentTimeMillis() - kept.first < STREAM_MS) {
                runCatching { return kept.second.await() }.onFailure { if (it is CancellationException) throw it }
            }
        }
        val made = scope.async { resolve(context.applicationContext, ask, skip) }
        if (skip.isEmpty()) synchronized(streams) { streams[ask.key] = System.currentTimeMillis() to made }
        return made.await()
    }

    private suspend fun resolve(context: Context, ask: TrailerAsk, skip: Set<TrailerRef>): TrailerStream {
        val refs = find(context, ask).filter { it !in skip }
        if (refs.isEmpty()) throw NoTrailer(none = skip.isEmpty())
        val app = VesperApp.of(context)
        var last: Unplayable? = null
        for (ref in refs.take(TRIES)) {
            try {
                return when (ref) {
                    is TrailerRef.Local -> {
                        val server = app.server() ?: continue
                        val (url, headers) = server.localTrailer(ref.titleId) ?: continue
                        TrailerStream.File(url, headers, ref)
                    }
                    is TrailerRef.YouTube -> TrailerStream.Tube(YouTube.streams(app.http, ref.videoId, picture = true), ref)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: YouTubeException) {
                last = e.why
                // YouTube turning anonymous requests away holds for the others too
                if (e.why == Unplayable.BLOCKED) break
            } catch (e: Exception) {
                Out.failure("trailer: not resolved", e)
                last = Unplayable.FAILED
            }
        }
        throw NoTrailer(none = false, why = last)
    }
}
