package com.vesper.tv.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Mi lista's music as the file holds it: the live stations, the albums and playlists, the artists saved, the newest first,
 * each with when it was saved (ms). Never a song (a song's Me gusta is YouTube Music's own), nor a podcast (its place in
 * Mi lista is its follow, [PodcastStore]).
 */
class MusicSavedKept(val items: List<Pair<MusicItem, Long>>) {
    fun write(): String = JSONObject().put("items", JSONArray().apply {
        for ((item, at) in items) json(item)?.let { put(it.put(SAVED, at)) }
    }).toString()

    /** [item] saved ([on]: the newest, at [now]) or taken out; the newest [MOST] kept. */
    fun with(item: MusicItem, on: Boolean, now: Long): MusicSavedKept {
        val rest = items.filter { it.first.key != item.key }
        return MusicSavedKept(if (on && kept(item)) (listOf(item to now) + rest).take(MOST) else rest)
    }

    companion object {
        /** The most Mi lista keeps of music. */
        const val MOST = 300

        /** What this file holds of Música: a station, an album or a playlist, an artist. */
        fun kept(item: MusicItem): Boolean = item is Station || item is Collection || item is Artist

        /** As [write] wrote it, the newest first, each once; an empty one for anything else. */
        fun read(text: String?): MusicSavedKept {
            val array = runCatching { JSONObject(text ?: return EMPTY).optJSONArray("items") }.getOrNull() ?: return EMPTY
            val items = (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                item(o)?.let { it to o.optLong(SAVED) }
            }.distinctBy { it.first.key }.sortedByDescending { it.second }.take(MOST)
            return MusicSavedKept(items)
        }

        internal fun json(item: MusicItem): JSONObject? = when (item) {
            is Station -> StationJson.write(item).put(TYPE, "station")
            is Collection -> JSONObject().put(TYPE, "collection").put("id", item.id).put("name", item.title)
                .put("line", item.subtitle).put("kind", item.kind.name)
                .apply {
                    item.playlistId?.let { put("playlist", it) }
                    item.cover?.let { put("cover", it) }
                }
            is Artist -> JSONObject().put(TYPE, "artist").put("id", item.id).put("name", item.title).put("line", item.subtitle)
                .apply { item.cover?.let { put("cover", it) } }
            else -> null
        }

        /** One item as [json] wrote it; null for anything else (a kind this Vesper lacks, a station with no HTTPS stream). */
        internal fun item(o: JSONObject): MusicItem? = when (o.textOf(TYPE)) {
            "station" -> StationJson.read(o)
            "collection" -> {
                val id = o.textOf("id")
                val name = o.textOf("name")
                val kind = CollectionKind.entries.firstOrNull { it.name == o.textOf("kind") }
                if (id == null || name == null || kind == null) null
                else Collection(id, o.textOf("playlist"), name, o.textOf("line").orEmpty(), https(o.textOf("cover")), kind)
            }
            "artist" -> {
                val id = o.textOf("id")
                val name = o.textOf("name")
                if (id == null || name == null) null else Artist(id, name, o.textOf("line").orEmpty(), https(o.textOf("cover")))
            }
            else -> null
        }

        /**
         * Mi lista's music rows ([saved] and the podcasts followed, each the newest first): Emisoras, Álbumes (singles
         * too), Listas (mixes and YouTube Music's own podcasts too), Artistas, Pódcasts; a kind with nothing left out.
         */
        fun byKind(saved: List<MusicItem>, podcasts: List<Podcast>): List<Pair<MyMusicKind, List<MusicItem>>> = listOf(
            MyMusicKind.STATIONS to saved.filterIsInstance<Station>(),
            MyMusicKind.ALBUMS to saved.filter { it is Collection && it.kind in ALBUMS },
            MyMusicKind.PLAYLISTS to saved.filter { it is Collection && it.kind !in ALBUMS },
            MyMusicKind.ARTISTS to saved.filterIsInstance<Artist>(),
            MyMusicKind.PODCASTS to podcasts,
        ).filter { it.second.isNotEmpty() }

        private val ALBUMS = setOf(CollectionKind.ALBUM, CollectionKind.SINGLE)
        private const val TYPE = "type"
        private const val SAVED = "saved"
        private val EMPTY = MusicSavedKept(emptyList())
    }
}

/** Mi lista's rows of music, in their order. */
enum class MyMusicKind { STATIONS, ALBUMS, PLAYLISTS, ARTISTS, PODCASTS }

/** A value as text, or null where the key is missing, null or empty (Android's org.json reads a null as "null"). */
private fun JSONObject.textOf(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

/**
 * Mi lista's music (the household's wish, 10 December 2026: "no puedo poner radios y música en mi lista, ni podcast"), on
 * the device alone ("mylist-music.json" in the app's private files): the stations, albums, playlists and artists the
 * hearts and the cards' menus saved, and the podcasts followed ([PodcastStore], whose follow is a podcast's place in Mi
 * lista). Nothing goes to YouTube Music, Jellyfin or anyone: an album, an artist or a station saved here is not liked,
 * followed or added in any account. Its state is the main thread's, for Mi lista's rows and the hearts.
 */
object MusicSaved {
    private const val FILE = "mylist-music.json"

    /** What is saved (no podcast: [PodcastStore.followed]), the newest first, each with when it was saved (ms). */
    var items by mutableStateOf<List<Pair<MusicItem, Long>>>(emptyList())
        private set

    private var read = false
    private val writes = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What Mi lista can hold of Música: anything but a song. */
    fun savable(item: MusicItem): Boolean = item is Podcast || MusicSavedKept.kept(item)

    /** The file read, once in the app's life; the podcasts followed too. */
    suspend fun load(context: Context) {
        PodcastStore.load(context)
        if (read) return
        val kept = withContext(Dispatchers.IO) { readFile(context) }
        if (read) return
        read = true
        items = kept.items
    }

    /** Whether [item] is in Mi lista as this device keeps it. */
    fun has(item: MusicItem): Boolean = when (item) {
        is Podcast -> PodcastStore.follows(item.id)
        is Song -> false
        else -> items.any { it.first.key == item.key }
    }

    /** Añadir a Mi lista ([on]) or Quitar de Mi lista: a podcast followed or no longer. */
    fun save(context: Context, item: MusicItem, on: Boolean) {
        if (item is Podcast) {
            PodcastStore.follow(context, item, on)
            return
        }
        if (!MusicSavedKept.kept(item)) return
        // The file read now where it was not yet, so that nothing saved before is lost by this change
        if (!read) {
            read = true
            items = readFile(context).items
        }
        val kept = MusicSavedKept(items).with(item, on, System.currentTimeMillis())
        items = kept.items
        Out.i("mylist: music ${if (on) "saved" else "taken out"}, ${items.size} kept")
        val text = kept.write()
        val files = context.applicationContext.filesDir
        scope.launch {
            writes.withLock {
                val target = File(files, FILE)
                val incoming = File(files, "$FILE.new")
                runCatching {
                    incoming.writeText(text)
                    if (!incoming.renameTo(target)) {
                        target.delete()
                        incoming.renameTo(target)
                    }
                }.onFailure { Out.i("mylist: music not kept (${it.javaClass.simpleName})") }
            }
        }
    }

    private fun readFile(context: Context): MusicSavedKept =
        MusicSavedKept.read(File(context.filesDir, FILE).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })

    /** The shots' music in Mi lista, the newest first, as if read from the file. */
    internal fun preset(items: List<MusicItem>) {
        read = true
        this.items = items.filter(MusicSavedKept::kept).mapIndexed { index, item -> item to (items.size - index).toLong() }
    }
}
