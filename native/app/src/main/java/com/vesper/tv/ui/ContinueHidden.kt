package com.vesper.tv.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.ContinueOrder
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.PutAside
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/**
 * Seguir viendo's cards taken off with a card's menu (Quitar de Seguir viendo, Ocultar de Seguir viendo; Kodyfin's
 * hidden.json, spec: Seguir viendo, rule 7): on this device only, nothing is written to Jellyfin. A card stays off
 * until there is something new in it: more of the film watched, another episode of the series in progress or next,
 * a service's card dated anew. So each card is kept by its title (an episode by its series, a service's title by
 * its TMDb id, a service's card of Watch Next by its app and name) with a marker of where the household was
 * ([markerOf]), and it shows again as soon as that differs.
 * The newest [KEEP] are kept.
 */
internal object ContinueHidden {
    const val FILE = "continue-hidden.json"
    const val KEEP = 200

    data class Mark(val key: String, val marker: String, val at: Long)

    private var cards: List<Mark>? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Changes as a card is taken off: Seguir viendo leaves it out at once. */
    var version by mutableIntStateOf(0)
        private set

    /** Whether Seguir viendo shows [title]: not taken off, or something new in it since. */
    fun shows(context: Context, title: Title): Boolean = shows(load(context), title)

    fun shows(cards: List<Mark>, title: Title): Boolean {
        val key = keyOf(title)
        return cards.none { it.key == key && it.marker == markerOf(title) }
    }

    /** Taken off now, at once for what is on show, in the file a moment later. */
    fun hide(context: Context, title: Title, now: Long = System.currentTimeMillis() / 1000) {
        val app = context.applicationContext
        val next = synchronized(this) { hidden(load(app), Mark(keyOf(title), markerOf(title), now)).also { cards = it } }
        version++
        writes.launch {
            runCatching {
                val target = File(app.filesDir, FILE)
                val temporary = File(app.filesDir, "$FILE.tmp")
                temporary.writeText(encode(next))
                if (!temporary.renameTo(target)) target.writeText(encode(next))
            }
        }
    }

    /** Read once, before Inicio first draws its rows (InicioScreen asks on a background thread). */
    fun load(context: Context): List<Mark> = synchronized(this) {
        cards ?: run {
            val file = File(context.filesDir, FILE)
            (if (file.isFile) runCatching { decode(file.readText()) }.getOrNull() else null).orEmpty().also { cards = it }
        }
    }

    /** The tests' own: the next read is the file's. */
    internal fun forget() = synchronized(this) { cards = null }

    /** The card's title: an episode's series (its next episode is the same card), a service's title by TMDb's id. */
    fun keyOf(title: Title): String {
        (title.special as? AppCard)?.let { return "app:" + it.packageName + ":" + ContinueOrder.sameName(title.name) }
        title.elsewhere?.let { return "tmdb:" + PutAside.keyOf(it.ref) }
        return (title.seriesId ?: title.id).toString()
    }

    /** Where the household is in it: the episode and its resume point, or how far along the service's card says. */
    fun markerOf(title: Title): String {
        // A service's card comes back when its app dates it anew (Kodyfin's apps.hide_key)
        (title.special as? AppCard)?.let { return "e" + it.engagedMs }
        if (title.elsewhere != null) return "p" + ((title.progress ?: 0f) * 1000).roundToInt()
        return "${title.id}:${title.resumeSeconds}"
    }

    /** [cards] with [mark] (one a title: the newer replaces), the newest [keep] kept, the oldest first. */
    fun hidden(cards: List<Mark>, mark: Mark, keep: Int = KEEP): List<Mark> =
        (cards.filter { it.key != mark.key } + mark).sortedBy { it.at }.takeLast(keep)

    fun encode(cards: List<Mark>): String = JSONObject().put("cards", JSONArray().apply {
        cards.forEach { put(JSONObject().put("key", it.key).put("marker", it.marker).put("at", it.at)) }
    }).toString()

    fun decode(text: String): List<Mark> = try {
        val list = JSONObject(text).optJSONArray("cards") ?: JSONArray()
        (0 until list.length()).mapNotNull { position ->
            val card = list.optJSONObject(position) ?: return@mapNotNull null
            val key = card.optString("key").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Mark(key, card.optString("marker"), card.optLong("at"))
        }
    } catch (_: JSONException) {
        emptyList()
    }
}
