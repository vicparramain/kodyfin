package com.vesper.tv.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One of the household's recent listens on YouTube Music, as a card of Inicio's Seguir escuchando shows it: an album, a
 * playlist or a mix ([id]: its page's browse id), its name, the line under it, its cover ([artwork], 544 square), the
 * playlist that plays it, and when it was played in Vesper (0 for YouTube Music's own Escuchar de nuevo).
 */
data class RecentMusic(val id: String, val title: String, val subtitle: String, val artwork: String?, val playlistId: String?,
                       val kind: CollectionKind, val playedAt: Long)

/**
 * The household's recent albums, playlists and mixes, most recent first (the lead's Seguir escuchando row on Inicio):
 * what Vesper played (kept on the device, the newest [KEEP]) and, signed in, YouTube Music's own "Escuchar de nuevo" of
 * Para ti (what they played anywhere), one entry a collection. [kept] asks nothing; [load] asks YouTube Music's Para ti
 * at most every half hour; [play] plays one from its start.
 */
object MusicRecent {
    private const val FILE = "music-recent.json"
    private const val KEEP = 40
    private const val ASK_EVERY_MS = 30 * 60_000L

    @Volatile
    private var fromHome: List<RecentMusic> = emptyList()
    @Volatile
    private var askedAt = 0L

    /** One more each time Vesper plays a collection: Inicio's Seguir escuchando lists again as it shows again. */
    var version by mutableIntStateOf(0)
        private set

    /** What is known now, with no request: Vesper's plays first, the newest first, then YouTube Music's Escuchar de nuevo. */
    fun kept(context: Context): List<RecentMusic> = merge(read(context), fromHome)

    /** The same after asking YouTube Music's Para ti (signed in, every half hour at most). */
    suspend fun load(context: Context): List<RecentMusic> {
        if (MusicStore.load(context) != null && System.currentTimeMillis() - askedAt > ASK_EVERY_MS) {
            try {
                val home = MusicParse.home(MusicHub.tube(context).home())
                noteHome(home)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.i("music: recent not asked (${e.javaClass.simpleName})")
            }
        }
        return kept(context)
    }

    /** Para ti as Música last read it: its first row of albums, playlists and mixes (Escuchar de nuevo, signed in). */
    fun noteHome(home: MusicHome) {
        askedAt = System.currentTimeMillis()
        fromHome = listenAgain(home)
    }

    /** Para ti's row of what the household listens to again: the first whose items are mostly collections. */
    fun listenAgain(home: MusicHome): List<RecentMusic> {
        val shelf = home.shelves.firstOrNull { shelf ->
            val collections = shelf.items.count { it is Collection }
            collections >= 3 && collections * 2 >= shelf.items.size
        } ?: return emptyList()
        return shelf.items.filterIsInstance<Collection>().map { RecentMusic(it.id, it.title, it.subtitle, MusicParse.sized(it.cover, 544),
            it.playlistId, it.kind, 0L) }
    }

    /** Notes [collection] played in Vesper now: first in the row from then on. */
    suspend fun played(context: Context, collection: Collection) {
        note(context, RecentMusic(collection.id, collection.title, collection.subtitle, MusicParse.sized(collection.cover, 544),
            collection.playlistId, collection.kind, System.currentTimeMillis()))
    }

    /** Notes [item] (a card of Seguir escuchando) played in Vesper now: first in the row from then on. */
    suspend fun played(context: Context, item: RecentMusic) {
        note(context, item.copy(playedAt = System.currentTimeMillis()))
    }

    private suspend fun note(context: Context, entry: RecentMusic) {
        withContext(Dispatchers.IO) {
            synchronized(this@MusicRecent) {
                val list = listOf(entry) + read(context).filter { it.id != entry.id }
                write(context, list.take(KEEP))
            }
        }
        version++
    }

    /** Plays [item] from its start: its songs as YouTube Music queues them (a mix goes on as long as it is asked). */
    suspend fun play(context: Context, item: RecentMusic): Boolean {
        val tube = MusicHub.tube(context)
        val queue = try {
            if (item.playlistId != null) MusicParse.queue(tube.next(null, item.playlistId)).takeIf { it.songs.isNotEmpty() }
            else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (queue != null) {
            withContext(Dispatchers.Main) {
                MusicLikes.learn(queue.likes)
                MusicHub.play(context, queue.songs, 0, queue.playlistId ?: item.playlistId, queue.more)
            }
            return true
        }
        val page = runCatching { MusicParse.collection(item.id, tube.browse(item.id)) }.getOrNull() ?: return false
        if (page.songs.isEmpty()) return false
        withContext(Dispatchers.Main) { MusicHub.play(context, page.songs, 0, page.playlistId) }
        return true
    }

    /** Vesper's own first, then YouTube Music's, one entry a collection. Pure, tested. */
    fun merge(ours: List<RecentMusic>, theirs: List<RecentMusic>): List<RecentMusic> {
        val seen = HashSet<String>()
        return (ours.sortedByDescending { it.playedAt } + theirs).filter { seen.add(it.id) && seen.add("p:${it.playlistId ?: it.id}") }
    }

    private fun read(context: Context): List<RecentMusic> = runCatching {
        val file = File(context.filesDir, FILE)
        if (!file.isFile) return emptyList()
        val list = JSONArray(file.readText())
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { entry ->
            RecentMusic(entry.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null, entry.optString("title"),
                entry.optString("subtitle"), entry.optString("artwork").takeIf { it.isNotEmpty() },
                entry.optString("playlistId").takeIf { it.isNotEmpty() },
                runCatching { CollectionKind.valueOf(entry.optString("kind")) }.getOrDefault(CollectionKind.PLAYLIST),
                entry.optLong("playedAt"))
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, list: List<RecentMusic>) {
        val json = JSONArray()
        list.forEach { entry ->
            json.put(JSONObject().put("id", entry.id).put("title", entry.title).put("subtitle", entry.subtitle)
                .put("artwork", entry.artwork ?: "").put("playlistId", entry.playlistId ?: "").put("kind", entry.kind.name)
                .put("playedAt", entry.playedAt))
        }
        File(context.filesDir, FILE).writeText(json.toString())
    }
}
