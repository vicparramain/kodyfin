package com.vesper.tv.live

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Hidden
import com.vesper.tv.jellyfin.LibraryMembers
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.SpanishPlots
import com.vesper.tv.services.Ratings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.serializer.toUUID
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Vesper's own channels as En directo shows them (live/Library.kt): what the daily run made of the library ([step]: once
 * a day, in the live keeper's turn, a request at a time after a pause, while nobody presses a key and nothing plays,
 * never as Inicio loads), and the days made of it, kept in the app's files so that the guide and the player find the same
 * timeline after a restart. Directo, the guide and the player read [channels] and [guide] (through LiveKeeper's lineup and
 * guide), the player [tuneIn]. The log counts; it never names a title.
 */
object LibraryKeeper {
    private const val POOL_FILE = "live-library.json"
    private const val DAYS_FILE = "live-library-days.json"
    /** The library's items a request asks for. */
    private const val PAGE = 500
    /** A backdrop asked at the hero's size: the cards and the guide ask for theirs (ui/LiveParts.kt's artAt). */
    private const val ART_W = 1920
    private const val ART_H = 1080
    /** Programmes the household has begun passed over in a row at most, before the channel says it cannot play. */
    private const val PASS_OVER = 3

    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var guide by mutableStateOf(Guide.EMPTY)
        private set

    @Volatile
    private var pool: LibraryPool? = null
    @Volatile
    private var days = LibraryDays.NONE
    @Volatile
    private var loaded = false
    private val lock = Any()

    private fun epoch() = System.currentTimeMillis() / 1000

    /** What is kept, read once, with the days the guide needs made (off the main thread). */
    suspend fun load(context: Context) {
        if (loaded) return
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (loaded) return@withContext
                pool = LibraryFiles.readPool(read(context, POOL_FILE))
                days = LibraryFiles.readDays(read(context, DAYS_FILE))
                loaded = true
            }
            roll(context)
            Out.i("live: the library's ${channels.size} channels kept, ${guide.channels.values.sumOf { it.size }} programmes")
        }
    }

    /**
     * The broadcast day at [now] and the next made where they are missing, from the pool kept (a day once made stays as
     * it is), and shown. Cheap and pure but for the file: the hourly look, the player's tune and the load call it.
     */
    fun roll(context: Context, now: Long = epoch()) {
        val app = context.applicationContext
        synchronized(lock) {
            val made = LibraryDays.ensure(pool, days, now, ZoneId.systemDefault(), subtitles(app))
            if (made != days) {
                days = made
                runCatching { write(app, DAYS_FILE, LibraryFiles.writeDays(made)) }
                    .onFailure { Out.failure("live: the library's days not written", it) }
            }
            publish(app, now)
        }
    }

    private fun publish(context: Context, now: Long) {
        val kept = pool?.channels.orEmpty()
        channels = kept.map { channel ->
            val kind = channel.kind
            Channel(kind.key, context.getString(kind.label), Group.LIBRARY, Origin.LIBRARY, short = context.getString(kind.mark),
                tone = kind.tone)
        }
        guide = Guide(now, kept.associate { it.kind.key to days.of(it.kind.key) }.filterValues { it.isNotEmpty() })
    }

    /** An episode's line in the guide: "T2 · E4 · Su nombre"; a film has none. */
    private fun subtitles(context: Context): (LibraryItem) -> String? = { item ->
        val numbers = if (item.season != null && item.number != null) context.getString(R.string.season_episode, item.season, item.number)
        else null
        listOfNotNull(numbers, item.name).joinToString(" · ").ifEmpty { null }
    }

    /**
     * What a library channel plays at [at] and how far into it (seconds), the days made first where they are missing;
     * after the programme that started at [ended], the one after it (LibrarySchedule.tuneIn). A programme the household
     * has since begun and left (Jellyfin's resume point on it, not played) is passed over for the one after it, from its
     * start: its end would be past where they are (a day is made ahead). One read of the item, as the player's own.
     */
    suspend fun tuneIn(context: Context, key: String, at: Long, ended: Long?): Pair<Programme, Long>? {
        var after = ended
        repeat(PASS_OVER) {
            val found = LibrarySchedule.tuneIn(days.of(key), at, after)
                ?: run {
                    roll(context, at)
                    LibrarySchedule.tuneIn(days.of(key), at, after)
                } ?: return null
            if (!midway(context, found.first)) return found
            Out.i("live: a library channel's programme the household is in the middle of, passed over")
            after = found.first.start
        }
        return null
    }

    /** Whether the household began [programme]'s item and left it (a resume point, not played); false when unknown. */
    private suspend fun midway(context: Context, programme: Programme): Boolean {
        val id = programme.item?.let { runCatching { it.toUUID() }.getOrNull() } ?: return false
        val server = VesperApp.of(context).server() ?: return false
        val data = try {
            server.item(id).userData
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("live: a library programme's item not read", failed)
            return false
        } ?: return false
        return !data.played && data.playbackPositionTicks > 0
    }

    /**
     * The live keeper's turn (LiveKeeper.step): the days rolled on, then the pool made again once a local day, from what
     * Jellyfin says the household has seen, each request after [quiet]. A pool that cannot be read leaves the last one.
     */
    suspend fun step(context: Context, quiet: suspend () -> Unit) {
        load(context)
        withContext(Dispatchers.IO) { roll(context) }
        val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        if (pool?.day == today) return
        val server = VesperApp.of(context).server() ?: return
        val started = System.nanoTime()
        // Nothing of a library switched off in Ajustes › Inicio (jellyfin/Libraries.kt), from this pool on
        val off = withContext(Dispatchers.IO) { LibraryMembers.hidden(context) }
        val read = read(server, off, quiet)
        val made = LibraryPools.build(epoch(), today, read.series, read.episodes, read.films, read.pilots)
        withContext(Dispatchers.IO) {
            write(context, POOL_FILE, LibraryFiles.writePool(made))
            synchronized(lock) { pool = made }
            roll(context)
        }
        Out.i("live: the library's channels made, ${made.channels.joinToString { channel ->
            "${channel.kind.name.lowercase()} ${channel.items.size} (${channel.items.count { it.pilot }} first episodes)" }} " +
            "of ${read.series.size} series, ${read.episodes.size} episodes and ${read.films.size} films seen, " +
            "${read.pilots.size} first episodes, ${read.requests} requests in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    private class Read(val series: List<LibrarySeries>, val episodes: List<PlayedEpisode>, val films: List<PlayedFilm>,
                       val pilots: List<PlayedEpisode>, val requests: Int)

    /**
     * What the channels are made of, read from Jellyfin through the documented routes (native/tools/check_routes.py), a
     * request at a time: the libraries named Anime and their titles, the series with their genres, backdrops and ratings,
     * the episodes and the films the household played, and the series' first episodes (season 1, episode 1, present and
     * not played), those of a library switched off ([off]: an episode by its series) left out. Reads alone.
     */
    private suspend fun read(server: Server, off: Hidden, quiet: suspend () -> Unit): Read = withContext(Dispatchers.IO) {
        var requests = 0
        suspend fun <T> ask(block: suspend () -> T): T {
            quiet()
            requests++
            return block()
        }
        val user = ask { server.userId() }
        val anime = HashSet<String>()
        for (library in ask { server.animeLibraries() }) {
            var start = 0
            while (true) {
                val page = ask { server.libraryIds(library, start, PAGE) }
                page.forEach { anime += it.toString() }
                if (page.size < PAGE) break
                start += page.size
            }
        }
        suspend fun all(kind: BaseItemKind, played: Boolean?, fields: List<ItemFields>, art: Boolean, data: Boolean,
                        first: Boolean = false): List<BaseItemDto> {
            val found = ArrayList<BaseItemDto>()
            while (true) {
                val page = ask {
                    server.api.libraryApi.getItems(userId = user, includeItemTypes = listOf(kind), recursive = true, isPlayed = played,
                        parentIndexNumber = if (first) 1 else null, indexNumber = if (first) 1 else null,
                        isMissing = if (first) false else null,
                        fields = fields, enableImages = art, enableImageTypes = if (art) listOf(ImageType.BACKDROP) else emptyList(),
                        imageTypeLimit = if (art) 1 else null, enableUserData = data,
                        sortBy = listOf(ItemSortBy.SERIES_SORT_NAME, ItemSortBy.PARENT_INDEX_NUMBER, ItemSortBy.INDEX_NUMBER,
                            ItemSortBy.SORT_NAME),
                        startIndex = found.size, limit = PAGE, enableTotalRecordCount = false).content.items
                }
                found += page
                if (page.size < PAGE) return found
            }
        }
        val series = all(BaseItemKind.SERIES, null, listOf(ItemFields.GENRES), art = true, data = false).filter { !off.hides(it.id) }.map { item ->
            LibrarySeries(item.id.toString(), item.name.orEmpty(), item.genres.orEmpty(), item.id.toString() in anime, art(server, item),
                item.communityRating)
        }
        val episodes = all(BaseItemKind.EPISODE, true, listOf(ItemFields.OVERVIEW), art = false, data = false)
            .filter { !off.hides(it.id, it.seriesId) }.mapNotNull { item ->
            val seriesId = item.seriesId?.toString() ?: return@mapNotNull null
            PlayedEpisode(item.id.toString(), seriesId, item.parentIndexNumber, item.indexNumber, item.name,
                item.overview?.let(Xmltv::plot), (item.runTimeTicks ?: 0L) / 10_000_000L)
        }
        val films = all(BaseItemKind.MOVIE, true, listOf(ItemFields.GENRES, ItemFields.OVERVIEW), art = true, data = true)
            .filter { !off.hides(it.id) }.map { item ->
            val data = item.userData
            val liked = if (data?.isFavorite == true) true else Ratings.likesOf(data?.likes, data?.rating)
            PlayedFilm(item.id.toString(), item.name.orEmpty(), item.genres.orEmpty(), item.id.toString() in anime,
                (SpanishPlots.of(item.id) ?: item.overview)?.let(Xmltv::plot), (item.runTimeTicks ?: 0L) / 10_000_000L, art(server, item), liked,
                item.communityRating)
        }
        // The series' first episodes, for those never started (LibraryPools keeps the best rated)
        val pilots = all(BaseItemKind.EPISODE, false, listOf(ItemFields.OVERVIEW), art = false, data = false, first = true)
            .filter { !off.hides(it.id, it.seriesId) }.mapNotNull { item ->
                val seriesId = item.seriesId?.toString() ?: return@mapNotNull null
                PlayedEpisode(item.id.toString(), seriesId, item.parentIndexNumber, item.indexNumber, item.name,
                    item.overview?.let(Xmltv::plot), (item.runTimeTicks ?: 0L) / 10_000_000L)
            }
        Read(series, episodes, films, pilots, requests)
    }

    private fun art(server: Server, item: BaseItemDto): String? =
        item.backdropImageTags?.firstOrNull()?.let { server.imageUrl(item.id, ImageType.BACKDROP, it, ART_W, ART_H) }

    /** The shots' household: a pool and its days set by hand, never written. */
    fun standIn(context: Context, made: LibraryPool, at: Long) {
        synchronized(lock) {
            pool = made
            days = LibraryDays.NONE
            loaded = true
        }
        val app = context.applicationContext
        synchronized(lock) {
            days = LibraryDays.ensure(made, LibraryDays.NONE, at, ZoneId.systemDefault(), subtitles(app))
            publish(app, at)
        }
    }

    private fun read(context: Context, name: String): String? =
        File(context.filesDir, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    private fun write(context: Context, name: String, text: String) {
        val target = File(context.filesDir, name)
        val incoming = File(context.filesDir, "$name.new")
        incoming.writeText(text)
        if (!incoming.renameTo(target)) {
            target.delete()
            incoming.renameTo(target)
        }
    }
}
