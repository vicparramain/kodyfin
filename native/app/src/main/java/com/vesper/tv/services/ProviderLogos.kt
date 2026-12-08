package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.tmdb.Tmdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * TMDb's logos of the providers in Spain (Kodyfin's providers.catalog): each service's official mark, as
 * Mis servicios and a title's offers show it. Kept in the app's files for a month; two small requests
 * (the films' providers and the series') when none are kept or they are older.
 */
object ProviderLogos {
    const val KEEP_S = 30 * 86_400L
    private const val FILE = "providers.json"

    /** The logos as kept, whatever their age; none before the first. */
    fun kept(context: Context): Map<Int, String> = load(context)?.second.orEmpty()

    /** The logos, asked of TMDb again once a month; what was kept while TMDb does not answer, or without a key. */
    suspend fun fresh(context: Context, tmdb: Tmdb?): Map<Int, String> = withContext(Dispatchers.IO) {
        val kept = load(context)
        val now = System.currentTimeMillis() / 1000
        if (tmdb == null || (kept != null && now - kept.first in 0 until KEEP_S)) return@withContext kept?.second.orEmpty()
        val films = tmdb.providers("movie") ?: return@withContext kept?.second.orEmpty()
        val logos = tmdb.providers("tv").orEmpty() + films
        runCatching { File(context.filesDir, FILE).writeText(encode(now, logos)) }
        logos
    }

    fun encode(at: Long, logos: Map<Int, String>): String {
        val paths = JSONObject()
        logos.forEach { (provider, path) -> paths.put(provider.toString(), path) }
        return JSONObject().put("at", at).put("logos", paths).toString()
    }

    fun decode(text: String): Pair<Long, Map<Int, String>>? = try {
        val data = JSONObject(text)
        val paths = data.getJSONObject("logos")
        data.getLong("at") to paths.keys().asSequence().mapNotNull { key ->
            key.toIntOrNull()?.let { provider -> paths.optString(key).takeIf { it.startsWith("/") }?.let { provider to it } }
        }.toMap()
    } catch (_: JSONException) {
        null
    }

    private fun load(context: Context): Pair<Long, Map<Int, String>>? =
        File(context.filesDir, FILE).takeIf { it.isFile }?.let { file -> runCatching { decode(file.readText()) }.getOrNull() }
}
