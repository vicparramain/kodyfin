package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Where a title saved from elsewhere is, as last looked (Mi lista para todo): [where] "" for none of the
 * household's services, [Elsewhere.VESPER] for the library, else a service's key; the day it was looked
 * (epoch days); what its card and Mi lista's hero draw, from TMDb's details; and [news] while its arrival
 * is still to be told on Inicio.
 */
data class Whereabouts(val where: String, val day: Long, val backdrop: String? = null, val overview: String = "",
                       val genres: List<String> = emptyList(), val minutes: Int? = null, val rating: Float? = null,
                       val news: Boolean = false)

/**
 * Mi lista's titles from elsewhere, where each is (Kodyfin's elsewhere and providers): looked once a day
 * by DailyKeeper, kept on the device. One that comes to Vesper or to a service of theirs from nowhere is
 * news until Inicio tells it. Pure but for the file.
 */
object Elsewhere {
    const val VESPER = "vesper"
    private const val FILE = "mylist-where.json"

    /** The next look at a title: news when it came where the household can watch it from nowhere. */
    fun next(old: Whereabouts?, where: String, day: Long, details: TitleDetails?): Whereabouts {
        val arrived = where.isNotEmpty() && old != null && old.where.isEmpty()
        return Whereabouts(where, day,
            backdrop = details?.backdrop ?: old?.backdrop,
            overview = details?.overview?.takeIf { it.isNotEmpty() } ?: old?.overview.orEmpty(),
            genres = details?.genres?.takeIf { it.isNotEmpty() } ?: old?.genres.orEmpty(),
            minutes = details?.minutes ?: old?.minutes,
            rating = details?.rating ?: old?.rating,
            news = arrived || (old?.news == true && where.isNotEmpty()))
    }

    fun read(context: Context): Map<TmdbRef, Whereabouts> = synchronized(this) {
        File(context.filesDir, FILE).takeIf { it.isFile }?.let { runCatching { decode(it.readText()) }.getOrNull() }.orEmpty()
    }

    /** Some titles' looks changed ([changed]), the others kept; those no longer saved ([saved]) dropped. */
    fun change(context: Context, saved: Set<TmdbRef>, changed: Map<TmdbRef, Whereabouts>) = synchronized(this) {
        val all = (read(context) + changed).filterKeys { it in saved }
        runCatching { File(context.filesDir, FILE).writeText(encode(all)) }
    }

    /** A title saved from a sheet that knows nobody of theirs has it: its arrival will be news. */
    fun savedNowhere(context: Context, ref: TmdbRef, day: Long, details: TitleDetails?, saved: Set<TmdbRef>) =
        change(context, saved, mapOf(ref to next(null, "", day, details)))

    /** The arrivals Inicio has told: no longer news. */
    fun told(context: Context, refs: Set<TmdbRef>, saved: Set<TmdbRef>) {
        val kept = read(context)
        change(context, saved, kept.filterKeys { it in refs }.mapValues { it.value.copy(news = false) })
    }

    fun encode(all: Map<TmdbRef, Whereabouts>): String = JSONArray().apply {
        all.forEach { (ref, at) ->
            put(JSONObject().put("kind", if (ref.kind == Kind.SERIES) "tv" else "movie").put("id", ref.id)
                .put("where", at.where).put("day", at.day).put("backdrop", at.backdrop ?: "").put("overview", at.overview)
                .put("genres", JSONArray(at.genres)).put("minutes", at.minutes ?: 0).put("rating", (at.rating ?: 0f).toDouble())
                .put("news", at.news))
        }
    }.toString()

    fun decode(text: String): Map<TmdbRef, Whereabouts> = try {
        val list = JSONArray(text)
        (0 until list.length()).mapNotNull { position ->
            val item = list.optJSONObject(position) ?: return@mapNotNull null
            val kind = when (item.optString("kind")) {
                "movie" -> Kind.MOVIE
                "tv" -> Kind.SERIES
                else -> return@mapNotNull null
            }
            val id = item.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val genres = item.optJSONArray("genres")?.let { names -> (0 until names.length()).map { names.optString(it) } }.orEmpty()
            TmdbRef(kind, id) to Whereabouts(item.optString("where"), item.optLong("day"),
                item.optString("backdrop").takeIf { it.startsWith("/") }, item.optString("overview"), genres,
                item.optInt("minutes", 0).takeIf { it > 0 }, item.optDouble("rating", 0.0).takeIf { it > 0 }?.toFloat(),
                item.optBoolean("news"))
        }.toMap()
    } catch (_: JSONException) {
        emptyMap()
    }
}
