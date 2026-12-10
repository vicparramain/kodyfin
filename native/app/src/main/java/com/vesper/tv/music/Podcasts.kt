package com.vesper.tv.music

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Música's pódcasts from the open web (the household's wish, 9 December 2026): Apple's directory for Spain's top podcasts
 * (asked as Música opens, once a day at most, as the radio's list is, and kept on the device) and for a search, then each
 * podcast's own feed for its episodes (kept in memory a while). Everything goes through the app's outside client
 * (VesperApp.outside: reads alone, HTTPS alone, as nobody, to public addresses alone). Nothing is asked in the background,
 * and the logs carry counts, never a podcast.
 */
object Podcasts {
    const val AGENT = "Vesper/0.0.1 (podcasts)"
    private const val TOP_FILE = "podcasts-top.json"
    /** A feed read is kept this long; the newest few. */
    private const val FEED_KEEP_MS = 30 * 60_000L
    private const val FEEDS_KEPT = 12

    /** Spain's top podcasts as last read, for Música's row at once. */
    @Volatile
    var top: List<Podcast> = emptyList()
        private set

    private val lock = Mutex()
    private var read = false
    private var made = 0L
    private var tried = 0L
    private val feeds = object : LinkedHashMap<String, Pair<Long, PodcastFeed>>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, PodcastFeed>>?) = size > FEEDS_KEPT
    }

    /** The top podcasts kept on the device. */
    suspend fun kept(context: Context): List<Podcast> = lock.withLock {
        load(context)
        top
    }

    private suspend fun load(context: Context) {
        if (read) return
        read = true
        val kept = withContext(Dispatchers.IO) { readTop(context) } ?: return
        made = kept.made
        tried = kept.tried
        if (top.isEmpty()) top = kept.podcasts
    }

    /**
     * Apple's chart again where the one kept is a day old or none is (an hour between tries then; the radio's rule,
     * RadioKept.due), each podcast then looked up for its feed in one request: the new list, or null where nothing was
     * asked or nothing usable came (the kept one stays).
     */
    suspend fun refresh(context: Context): List<Podcast>? = lock.withLock {
        load(context)
        val now = System.currentTimeMillis()
        if (!RadioKept.due(made, tried, now)) return@withLock null
        tried = now
        val keptSince = made
        val keptTop = top
        withContext(Dispatchers.IO) {
            writeTop(context, TopKept(keptSince, now, keptTop))
            val started = System.currentTimeMillis()
            val found = try {
                val chart = PodcastDirectory.chart(json(context, PodcastDirectory.chartUrl()))
                if (chart.isEmpty()) emptyList()
                else PodcastDirectory.merge(chart, PodcastDirectory.results(json(context, PodcastDirectory.lookupUrl(chart.map { it.id }))))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.i("podcasts: the chart did not come (${e.javaClass.simpleName})")
                return@withContext null
            }
            if (found.isEmpty()) {
                Out.i("podcasts: the chart held no podcast Vesper can read")
                return@withContext null
            }
            writeTop(context, TopKept(now, now, found))
            made = now
            top = found
            Out.i("podcasts: ${found.size} in the chart, in ${System.currentTimeMillis() - started} ms")
            found
        }
    }

    /** Apple's directory searched for [words]: podcasts with a feed Vesper can read. */
    suspend fun search(context: Context, words: String): List<Podcast> = withContext(Dispatchers.IO) {
        PodcastDirectory.results(json(context, PodcastDirectory.searchUrl(words)))
    }

    /** A podcast's feed kept in memory and still fresh, for its page's first frame. */
    fun keptFeed(podcast: Podcast): PodcastFeed? = synchronized(feeds) {
        feeds[podcast.feed]?.takeIf { System.currentTimeMillis() - it.first < FEED_KEEP_MS }?.second
    }

    /** A podcast's feed: kept, or read now. */
    suspend fun feed(context: Context, podcast: Podcast): PodcastFeed {
        keptFeed(podcast)?.let { return it }
        val feed = withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val request = Request.Builder().url(podcast.feed).header("User-Agent", AGENT)
                .header("Accept", "application/rss+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5").build()
            VesperApp.of(context).outside.newCall(request).execute().use { response ->
                ok(response)
                val body = response.body ?: throw IOException("no body")
                PodcastFeeds.parse(body.byteStream()).also {
                    Out.i("podcasts: a feed of ${it.episodes.size} episodes read in ${System.currentTimeMillis() - started} ms")
                }
            }
        }
        synchronized(feeds) { feeds[podcast.feed] = System.currentTimeMillis() to feed }
        return feed
    }

    private fun json(context: Context, url: String): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "application/json").build()
        VesperApp.of(context).outside.newCall(request).execute().use { response ->
            ok(response)
            val body = response.body ?: throw IOException("no body")
            // No more than Apple's answers ever hold, whatever length the answer says, or does not say
            val source = body.source()
            if (source.request(MOST_JSON + 1)) throw IOException("too large")
            return JSONObject(source.buffer.readUtf8())
        }
    }

    private fun ok(response: Response) {
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
    }

    /** Apple's answers are some tens of KB. */
    private const val MOST_JSON = 4L * 1024 * 1024

    /** The chart as the device keeps it: when it was read ([made], 0 if never), when last asked ([tried]), its podcasts. */
    internal class TopKept(val made: Long, val tried: Long, val podcasts: List<Podcast>) {
        fun write(): String = JSONObject().put("made", made).put("tried", tried)
            .put("podcasts", JSONArray().apply { podcasts.forEach { put(PodcastJson.write(it)) } }).toString()

        companion object {
            fun read(text: String?): TopKept? {
                val json = runCatching { JSONObject(text ?: return null) }.getOrNull() ?: return null
                val array = json.optJSONArray("podcasts") ?: return null
                return TopKept(json.optLong("made"), json.optLong("tried"),
                    (0 until array.length()).mapNotNull { PodcastJson.read(array.optJSONObject(it)) })
            }
        }
    }

    private fun readTop(context: Context): TopKept? = File(context.filesDir, TOP_FILE).takeIf { it.isFile }
        ?.let { runCatching { it.readText() }.getOrNull() }?.let(TopKept::read)

    private fun writeTop(context: Context, kept: TopKept) {
        val target = File(context.filesDir, TOP_FILE)
        val incoming = File(context.filesDir, "$TOP_FILE.new")
        runCatching {
            incoming.writeText(kept.write())
            if (!incoming.renameTo(target)) {
                target.delete()
                incoming.renameTo(target)
            }
        }.onFailure { Out.i("podcasts: the chart was not kept (${it.javaClass.simpleName})") }
    }

    /** The shots' chart and feeds: set by hand, as if read just now, so nothing is asked. */
    internal fun preset(podcasts: List<Podcast>, feeds: Map<Podcast, PodcastFeed> = emptyMap()) {
        top = podcasts
        read = true
        made = System.currentTimeMillis()
        tried = made
        synchronized(this.feeds) {
            this.feeds.clear()
            feeds.forEach { (podcast, feed) -> this.feeds[podcast.feed] = made to feed }
        }
    }
}
