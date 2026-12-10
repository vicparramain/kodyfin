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

/** Where an episode was left: its place and its length (ms; 0 where unknown), whether it counts as heard, and when (ms). */
data class Heard(val at: Long, val length: Long, val heard: Boolean, val stamp: Long) {
    /** How far along it is, 0 to 1 (0 where its length is unknown). */
    val fraction: Float get() = if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f

    /** What is left of it (ms), 0 where its length is unknown. */
    val left: Long get() = (length - at).coerceAtLeast(0L)
}

/**
 * What Vesper keeps of the pódcasts, as the file holds it: the podcasts followed (the newest first, each with when), and
 * each episode heard in part or whole by "<podcast id>|<episode id>" ([PodcastKept.key]). The household's alone: it never
 * leaves the device.
 */
class PodcastKept(val followed: List<Pair<Podcast, Long>>, val episodes: Map<String, Heard>) {
    fun write(): String = JSONObject()
        .put("followed", JSONArray().apply {
            for ((podcast, since) in followed) put(PodcastJson.write(podcast).put("since", since))
        })
        .put("episodes", JSONArray().apply {
            for ((key, heard) in episodes) put(JSONObject().put("key", key).put("at", heard.at).put("length", heard.length)
                .put("heard", heard.heard).put("when", heard.stamp))
        })
        .toString()

    companion object {
        /** The most episodes kept (the newest heard), and the most podcasts followed. */
        const val MOST_EPISODES = 400
        const val MOST_FOLLOWED = 200

        /** The last minute of an episode (of a short one, its last tenth) heard: it counts as heard. */
        const val LAST_MS = 60_000L

        /** Resumed this much before where it was left; a place in its first seconds starts it again. */
        const val REWIND_MS = 2_000L
        const val FROM_START_UNDER_MS = 15_000L

        fun key(podcastId: String, episodeId: String): String = "$podcastId|$episodeId"

        /** Whether [at] of [length] counts as heard: in its last minute, or for one under ten minutes its last tenth. */
        fun heard(at: Long, length: Long): Boolean = length > 0 && at > 0 && at >= length - minOf(LAST_MS, length / 10)

        /** Where an episode starts again: where it was left, a little before; from its start when heard or barely begun. */
        fun resumeAt(kept: Heard?): Long {
            if (kept == null || kept.heard || kept.at < FROM_START_UNDER_MS) return 0L
            if (kept.length > 0 && kept.at >= kept.length) return 0L
            return (kept.at - REWIND_MS).coerceAtLeast(0L)
        }

        /** How far along a YouTube episode counts as seen to its end (YouTube's own bar says it in whole percents). */
        const val TUBE_DONE = .95f

        /**
         * Where Vesper has kept no place of a YouTube episode, YouTube's (how far the account got along it on the phone,
         * [Episode.watched] of its length) as a place of Vesper's own, never written down: null where YouTube says none.
         */
        fun fromTube(episode: Episode): Heard? {
            val fraction = episode.watched ?: return null
            val length = (episode.seconds ?: return null) * 1000L
            if (length <= 0L) return null
            val done = fraction >= TUBE_DONE
            return Heard(if (done) length else (length * fraction).toLong(), length, done, 0L)
        }

        /** Where an episode starts: where Vesper left it, else where YouTube says the account did ([fromTube]). */
        fun startAt(kept: Heard?, episode: Episode): Long = resumeAt(kept ?: fromTube(episode))

        /**
         * What a podcast's Reproducir plays among [episodes] (newest first): the one left halfway most lately, else the
         * newest not heard, else the newest.
         */
        fun next(podcastId: String, episodes: List<Episode>, heard: Map<String, Heard>): Episode? {
            val halfway = episodes.mapNotNull { episode ->
                heard[key(podcastId, episode.id)]?.takeIf { !it.heard && it.at >= FROM_START_UNDER_MS }?.let { episode to it.stamp }
            }.maxByOrNull { it.second }?.first
            return halfway ?: episodes.firstOrNull { heard[key(podcastId, it.id)]?.heard != true } ?: episodes.firstOrNull()
        }

        /** As [write] wrote it, the newest episodes kept; an empty one for anything else. */
        fun read(text: String?): PodcastKept {
            val json = runCatching { JSONObject(text ?: return empty()) }.getOrNull() ?: return empty()
            val followed = json.optJSONArray("followed")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val o = array.optJSONObject(index) ?: return@mapNotNull null
                    PodcastJson.read(o)?.let { it to o.optLong("since") }
                }
            }.orEmpty().distinctBy { it.first.id }.take(MOST_FOLLOWED)
            val episodes = json.optJSONArray("episodes")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val o = array.optJSONObject(index) ?: return@mapNotNull null
                    val key = o.optString("key").takeIf { it.contains('|') } ?: return@mapNotNull null
                    key to Heard(o.optLong("at").coerceAtLeast(0L), o.optLong("length").coerceAtLeast(0L), o.optBoolean("heard"),
                        o.optLong("when"))
                }
            }.orEmpty()
            return PodcastKept(followed, newest(episodes.toMap()))
        }

        /** The newest [MOST_EPISODES] of [episodes], by when each was last heard. */
        fun newest(episodes: Map<String, Heard>): Map<String, Heard> =
            if (episodes.size <= MOST_EPISODES) episodes
            else episodes.entries.sortedByDescending { it.value.stamp }.take(MOST_EPISODES).associate { it.key to it.value }

        private fun empty() = PodcastKept(emptyList(), emptyMap())
    }
}

/**
 * The pódcasts the household follows (each one's place in Mi lista: its heart and its card's menu, MusicSaved) and where
 * each episode was left, on the device alone ("podcasts.json" in the app's private files): never sent anywhere, to Apple,
 * the feeds or anyone. Read once; each change written whole, one write at a time. Its state is the main thread's, for
 * Música's row, Mi lista, the podcast's page and Sonando ahora.
 */
object PodcastStore {
    private const val FILE = "podcasts.json"

    /** The podcasts followed, the newest first, each with when it was followed (ms). */
    var followed by mutableStateOf<List<Pair<Podcast, Long>>>(emptyList())
        private set
    /** Each episode heard in part or whole, by [PodcastKept.key]. */
    var episodes by mutableStateOf<Map<String, Heard>>(emptyMap())
        private set

    private var read = false
    private val writes = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The file read, once in the app's life. */
    suspend fun load(context: Context) {
        if (read) return
        val kept = withContext(Dispatchers.IO) { readFile(context) }
        if (read) return
        read = true
        followed = kept.followed
        episodes = kept.episodes
    }

    /**
     * The file read now where [load] has not read it yet: a change written before then (a pick in the app's first instant,
     * an episode's place noted from the player) would write the file with nothing of what it kept.
     */
    private fun ensure(context: Context) {
        if (read) return
        read = true
        val kept = readFile(context)
        followed = kept.followed
        episodes = kept.episodes
    }

    private fun readFile(context: Context): PodcastKept =
        PodcastKept.read(File(context.filesDir, FILE).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })

    fun follows(podcastId: String): Boolean = followed.any { it.first.id == podcastId }

    /** Into Mi lista ([on]: followed, the newest first) or out of it. */
    fun follow(context: Context, podcast: Podcast, on: Boolean) {
        ensure(context)
        val rest = followed.filter { it.first.id != podcast.id }
        followed = if (on) (listOf(podcast to System.currentTimeMillis()) + rest).take(PodcastKept.MOST_FOLLOWED) else rest
        save(context)
        Out.i("podcasts: ${if (on) "one followed" else "one no longer followed"}, ${followed.size} in all")
    }

    fun heard(podcastId: String, episodeId: String): Heard? = episodes[PodcastKept.key(podcastId, episodeId)]

    /** Where an episode was left ([at] of [length], ms; 0 keeps the length known): heard once in its last minute, it stays heard. */
    fun note(context: Context, podcastId: String, episodeId: String, at: Long, length: Long) {
        ensure(context)
        val key = PodcastKept.key(podcastId, episodeId)
        val before = episodes[key]
        val known = if (length > 0) length else before?.length ?: 0L
        val now = Heard(at.coerceAtLeast(0L), known, before?.heard == true || PodcastKept.heard(at, known), System.currentTimeMillis())
        if (before != null && before.at == now.at && before.heard == now.heard && before.length == now.length) return
        episodes = PodcastKept.newest(episodes + (key to now))
        save(context)
    }

    /** Where to start [episodeId] again (ms). */
    fun resumeAt(podcastId: String, episodeId: String): Long = PodcastKept.resumeAt(heard(podcastId, episodeId))

    /** Where [episode] starts: Vesper's place, else YouTube's for one of its episodes. */
    fun startAt(podcastId: String, episode: Episode): Long = PodcastKept.startAt(heard(podcastId, episode.id), episode)

    /** How far [episode] was heard as its line says it: Vesper's place, else YouTube's. */
    fun shown(podcastId: String, episode: Episode): Heard? = heard(podcastId, episode.id) ?: PodcastKept.fromTube(episode)

    /** The places kept, with YouTube's for the episodes of [episodes] Vesper keeps none of (Reproducir's pick). */
    fun withTube(podcastId: String, episodes: List<Episode>): Map<String, Heard> {
        val kept = this.episodes
        val tube = episodes.mapNotNull { episode ->
            val key = PodcastKept.key(podcastId, episode.id)
            if (kept.containsKey(key)) null else PodcastKept.fromTube(episode)?.let { key to it }
        }
        return if (tube.isEmpty()) kept else kept + tube
    }

    private fun save(context: Context) {
        val text = PodcastKept(followed, episodes).write()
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
                }.onFailure { Out.i("podcasts: not kept (${it.javaClass.simpleName})") }
            }
        }
    }

    /** The shots' podcasts followed and episodes heard, as if read from the file. */
    internal fun preset(followed: List<Podcast>, episodes: Map<String, Heard>) {
        read = true
        this.followed = followed.map { it to 0L }
        this.episodes = episodes
    }
}
