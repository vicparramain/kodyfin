package com.vesper.tv.live

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray

/** The channels marked Canal favorito, by key, in the order they were marked. */
class Favourites(val keys: List<String>) {
    operator fun contains(key: String) = key in keys

    /** [key] marked, or no longer. */
    fun toggled(key: String): Favourites = Favourites(if (key in keys) keys - key else keys + key)

    /** Of [channels] (in Directo's order), the marked ones: Favoritos' row, first in Directo. */
    fun of(channels: List<Channel>): List<Channel> = channels.filter { it.key in keys }

    fun encode(): String = JSONArray(keys).toString()

    override fun equals(other: Any?) = other is Favourites && other.keys == keys
    override fun hashCode() = keys.hashCode()

    companion object {
        val NONE = Favourites(emptyList())

        /** As [encode] wrote them; nothing for anything else. */
        fun decode(text: String?): Favourites {
            if (text.isNullOrBlank()) return NONE
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return NONE
            return Favourites((0 until array.length()).mapNotNull { array.optString(it).takeIf { key -> key.contains(':') } }.distinct())
        }
    }
}

/**
 * The household's favourite channels, kept on the device (never anywhere else): Directo, the guide and the player's
 * list read and change the same ones, and every screen follows a change at once.
 */
object LiveFavourites {
    private const val FILE = "live"
    private const val KEY = "favourites"

    private var loaded = false
    var current by mutableStateOf(Favourites.NONE)
        private set

    fun load(context: Context): Favourites {
        if (!loaded) {
            current = Favourites.decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))
            loaded = true
        }
        return current
    }

    fun toggle(context: Context, key: String) {
        val next = load(context).toggled(key)
        current = next
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, next.encode()).apply()
    }

    /** The shots' household: favourites set by hand, never saved. */
    fun standIn(favourites: Favourites) {
        current = favourites
        loaded = true
    }
}
