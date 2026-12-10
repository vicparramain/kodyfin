package com.vesper.tv.player

import android.content.Context
import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The skips' sources' answers kept on the device (Kodyfin's kodyfin.segmentcache; files/segments.json), by item and file
 * length: found 30 days, nothing found 3 days, a failure an hour, so a database that is down only means fewer marks for a
 * while, and nothing is asked twice. Each file of an item (its versions share its id) keeps its own answers, under
 * "<item id>@<whole seconds>", and a file within 3 s of a kept one is that one. The file's chapters are kept as a source
 * too, with the series each episode belongs to: the series' other episodes say where their credits start
 * ([seriesDistances]). The newest 3000 items are kept; the file stays on the device, read again when it changed. A null
 * [file] keeps everything in memory (the tests). Thread-safe: the look-ups of what plays and of the next episode may run
 * together.
 */
class SegmentCache(private val file: File?, private val clock: () -> Long = System::currentTimeMillis) {
    private class Kept(val state: State, val at: Long, val data: JSONObject?)
    private class Entry(val lengthMs: Long, var series: String?, var at: Long, val answers: MutableMap<SegmentSource, Kept>)

    private var items: MutableMap<String, Entry>? = null
    private var stamp = 0L
    private var dirty = false

    /** The answers still fresh for this item's file of [lengthMs]. */
    @Synchronized
    fun answers(itemId: String, lengthMs: Long): Map<SegmentSource, Answer> {
        val items = load()
        val entry = items[key(items, itemId, lengthMs)] ?: return emptyMap()
        return entry.answers.filterValues(::fresh).mapValues { (_, kept) -> Answer(kept.state, kept.data) }
    }

    /** One source's answer for an item's file; [series]: the series an episode belongs to. */
    @Synchronized
    fun put(itemId: String, lengthMs: Long, source: SegmentSource, answer: Answer, series: String? = null) {
        val items = load()
        val key = key(items, itemId, lengthMs)
        val now = clock()
        val entry = items.getOrPut(key) { Entry(lengthMs, series, now, mutableMapOf()) }
        if (series != null) entry.series = series
        entry.at = now
        entry.answers[source] = Kept(answer.state, now, answer.data?.takeIf { answer.state == State.FOUND })
        dirty = true
    }

    /**
     * How far from the end the credits start in the series' other episodes kept here (ms), by their own sources (the series'
     * guess aside): [SkipPlans.fromSeries]' input.
     */
    @Synchronized
    fun seriesDistances(series: String, exclude: String): List<Long> = load().entries
        .filter { (key, entry) -> entry.series == series && key.substringBeforeLast('@') != exclude }
        .mapNotNull { (_, entry) ->
            val fresh = entry.answers.filterValues(::fresh).mapValues { (_, kept) -> Answer(kept.state, kept.data) }
            SkipPlans.creditsDistance(SkipPlans.of(fresh, entry.lengthMs), entry.lengthMs)
        }

    /** Writes what is kept, when anything changed: the expired answers and the oldest items left out, the file whole or not at all. */
    @Synchronized
    fun save() {
        val items = load()
        if (!dirty) return
        for ((key, entry) in items.entries.toList()) {
            entry.answers.entries.removeAll { !fresh(it.value) }
            if (entry.answers.isEmpty()) items.remove(key)
        }
        if (items.size > MOST) {
            val newest = items.entries.sortedByDescending { it.value.at }.take(MOST).map { it.key }.toSet()
            items.keys.retainAll(newest)
        }
        dirty = false
        val file = file ?: return
        val json = JSONObject()
        for ((key, entry) in items) {
            val answers = JSONObject()
            for ((source, kept) in entry.answers) {
                answers.put(source.name.lowercase(), JSONObject().put("state", kept.state.name.lowercase()).put("at", kept.at)
                    .also { one -> kept.data?.let { one.put("data", it) } })
            }
            json.put(key, JSONObject().put("length_ms", entry.lengthMs).put("at", entry.at).put("answers", answers)
                .also { one -> entry.series?.let { one.put("series", it) } })
        }
        try {
            file.parentFile?.mkdirs()
            val incoming = File(file.parentFile, file.name + ".new")
            incoming.writeText(JSONObject().put("version", VERSION).put("items", json).toString())
            if (!incoming.renameTo(file)) {
                file.delete()
                incoming.renameTo(file)
            }
            stamp = file.lastModified()
        } catch (failed: Exception) {
            // Kept in memory: the next save tries again
            dirty = true
        }
    }

    private fun fresh(kept: Kept): Boolean = clock() - kept.at < when (kept.state) {
        State.FOUND -> KEEP_FOUND_MS
        State.NONE -> KEEP_NONE_MS
        State.FAILED -> KEEP_FAILED_MS
    }

    /** The key this item's file of [lengthMs] is kept under: a kept one within 3 s of it, else a new one. */
    private fun key(items: Map<String, Entry>, itemId: String, lengthMs: Long): String {
        val whole = (lengthMs / 1000.0).roundToLong()
        return (-3L..3L).map { "$itemId@${whole + it}" }
            .filter { key -> items[key]?.let { abs(it.lengthMs - lengthMs) <= SAME_FILE_MS } == true }
            .minByOrNull { abs(items.getValue(it).lengthMs - lengthMs) } ?: "$itemId@$whole"
    }

    /** What is kept, read again when the file changed under it; what is in memory stays when the file cannot be read. */
    private fun load(): MutableMap<String, Entry> {
        val held = items
        val file = file ?: return held ?: mutableMapOf<String, Entry>().also { items = it }
        val modified = if (file.isFile) file.lastModified() else 0L
        if (held != null && modified == stamp) return held
        stamp = modified
        val read = runCatching { parse(JSONObject(file.readText())) }.getOrNull()
        val loaded = read ?: held ?: mutableMapOf()
        items = loaded
        return loaded
    }

    private fun parse(json: JSONObject): MutableMap<String, Entry>? {
        if (json.optInt("version") != VERSION) return null
        val stored = json.optJSONObject("items") ?: return null
        val found = mutableMapOf<String, Entry>()
        for (key in stored.keys()) {
            val one = stored.optJSONObject(key) ?: continue
            val answers = mutableMapOf<SegmentSource, Kept>()
            val kept = one.optJSONObject("answers") ?: continue
            for (name in kept.keys()) {
                val source = SegmentSource.entries.firstOrNull { it.name.lowercase() == name } ?: continue
                val answer = kept.optJSONObject(name) ?: continue
                val state = State.entries.firstOrNull { it.name.lowercase() == answer.optString("state") } ?: continue
                answers[source] = Kept(state, answer.optLong("at"), answer.optJSONObject("data"))
            }
            found[key] = Entry(one.optLong("length_ms"), one.optString("series").takeIf { one.has("series") && it.isNotEmpty() },
                one.optLong("at"), answers)
        }
        return found
    }

    companion object {
        const val FILE = "segments.json"
        private const val VERSION = 1
        const val KEEP_FOUND_MS = 30 * 86_400_000L
        const val KEEP_NONE_MS = 3 * 86_400_000L
        const val KEEP_FAILED_MS = 3_600_000L
        /** Answers for a file this close in length are the same file's. */
        const val SAME_FILE_MS = 3_000L
        /** Items kept, the newest. */
        const val MOST = 3000

        @Volatile
        private var shared: SegmentCache? = null

        /** The device's cache, one for every player. */
        fun of(context: Context): SegmentCache = shared ?: synchronized(this) {
            shared ?: SegmentCache(File(context.applicationContext.filesDir, FILE)).also { shared = it }
        }
    }
}
