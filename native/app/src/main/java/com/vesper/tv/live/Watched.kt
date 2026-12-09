package com.vesper.tv.live

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** A channel watched: its key, and when its play reached its minute (seconds since 1970, as the guide's times). */
data class Watch(val key: String, val at: Long)

/**
 * The channels the household watched lately, the newest first, one entry a channel: Inicio's Ahora en directo puts them
 * before the favourites (the user's review, 9 December 2026: «Veo en Ahora en directo siempre los primeros de la lista,
 * no los últimos reproducidos»). A play counts once its picture has run a minute ([WatchMinute]); an entry older than
 * [KEEP_DAYS] days goes, and no more than [KEEP] channels are kept.
 */
data class Watched(val entries: List<Watch>) {
    /** [key] watched at [at]: first, its older entry gone, the old ones and those past [KEEP] dropped. */
    fun noted(key: String, at: Long): Watched = Watched((listOf(Watch(key, at)) + entries.filter { it.key != key }).kept(at))

    /** The channels watched within [KEEP_DAYS] days of [now], the newest first. */
    fun recent(now: Long): List<String> = entries.filter { now - it.at <= KEEP_S }.map { it.key }

    fun encode(): String = JSONArray(entries.map { JSONObject().put("key", it.key).put("at", it.at) }).toString()

    companion object {
        /** A few weeks... */
        const val KEEP_DAYS = 28
        /** ...and a few dozen channels at most. */
        const val KEEP = 36
        private const val KEEP_S = KEEP_DAYS * 86_400L

        val NONE = Watched(emptyList())

        /** As [encode] wrote them, the newest first, one a channel, what is too old at [now] dropped; nothing for anything else. */
        fun decode(text: String?, now: Long): Watched {
            if (text.isNullOrBlank()) return NONE
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return NONE
            val entries = (0 until array.length()).mapNotNull { index ->
                val entry = array.optJSONObject(index) ?: return@mapNotNull null
                val key = entry.optString("key").takeIf { it.contains(':') } ?: return@mapNotNull null
                val at = entry.optLong("at").takeIf { it > 0 } ?: return@mapNotNull null
                Watch(key, at)
            }
            return Watched(entries.sortedByDescending { it.at }.kept(now))
        }

        private fun List<Watch>.kept(now: Long) = filter { now - it.at <= KEEP_S }.distinctBy { it.key }.take(KEEP)
    }
}

/**
 * A play's minute, counted as its picture runs (the player's ticks): [add] says, once a play, that [key]'s picture has run
 * [after]; another channel starts its count again, so a channel left and put on again counts anew.
 */
class WatchMinute(private val after: Long = AFTER_MS) {
    private var key: String? = null
    private var shown = 0L
    private var noted = false

    /** [ms] more of [key]'s picture: true once, as its play reaches the minute. */
    fun add(key: String, ms: Long): Boolean {
        if (key != this.key) {
            this.key = key
            shown = 0L
            noted = false
        }
        shown += ms
        if (noted || shown < after) return false
        noted = true
        return true
    }

    companion object {
        const val AFTER_MS = 60_000L
    }
}

/**
 * The channels watched lately ([Watched]), kept on the device and never sent anywhere: the player notes a channel once its
 * picture has run a minute, and Inicio's Ahora en directo follows at once (a Compose state), even under the player.
 */
object LiveWatched {
    private const val FILE = "live"
    private const val KEY = "watched"

    private var loaded = false
    var current by mutableStateOf(Watched.NONE)
        private set

    @Synchronized
    fun load(context: Context): Watched {
        if (!loaded) {
            current = Watched.decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null), nowSeconds())
            loaded = true
        }
        return current
    }

    /** [key] watched now: first in Ahora en directo from now on. */
    @Synchronized
    fun note(context: Context, key: String, at: Long = nowSeconds()) {
        val next = load(context).noted(key, at)
        current = next
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, next.encode()).apply()
    }

    /** The shots' household: a history set by hand, never saved. */
    fun standIn(watched: Watched) {
        current = watched
        loaded = true
    }

    fun nowSeconds(): Long = System.currentTimeMillis() / 1000
}
