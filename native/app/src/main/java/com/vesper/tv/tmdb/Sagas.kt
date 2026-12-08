package com.vesper.tv.tmdb

import android.content.Context
import com.vesper.tv.Out
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** A film's saga: its TMDb collection's name, cleaned, and its released films' TMDb ids in order, the film among them. */
data class SagaRef(val collection: String, val name: String, val films: List<String>)

/**
 * A film's saga (Kodyfin's kodyfin.saga; docs/redesign: PeliculaFilas): every film of its TMDb collection
 * that the library has, in release order. The server shows no collections, but its films carry TMDb's
 * collection id among their provider ids (TmdbCollection), right whenever it differs from the film's own
 * TMDb id; equal to it, or missing, TMDb is asked (/movie/{id}). The collection's name and films come
 * from TMDb (/collection/{id}). Both answers are kept in the app's files ([SagaCache]): a film's
 * collection 90 days, a collection 30.
 */
object Sagas {
    const val KEEP_FILM_S = 90 * 86_400L
    const val KEEP_COLLECTION_S = 30 * 86_400L
    /** Films on the server for a row: one alone is no saga. */
    const val MINIMUM = 2

    // TMDb names a collection "Harry Potter - Colección" in Spanish, "Harry Potter Collection" in English
    private val SUFFIX = Regex("""\s*(?:[-–—:]\s*)?(?:colecci[oó]n|collection|saga)\s*$""", RegexOption.IGNORE_CASE)
    private val PREFIX = Regex("""^\s*(?:colecci[oó]n|saga)\s+(?:de\s+)?""", RegexOption.IGNORE_CASE)

    /** "Harry Potter - Colección" -> "Harry Potter": the row says "La saga «…»" itself. */
    fun cleanName(name: String): String = PREFIX.replace(SUFFIX.replace(name, ""), "").trim().ifEmpty { name.trim() }

    /** The collection the server names for a film, trusted only where it differs from the film's own TMDb id. */
    fun ownCollection(providerIds: Map<String, String?>?): String? {
        val ids = providerIds.orEmpty().entries.associate { (key, value) -> key.lowercase() to value?.trim().orEmpty() }
        val collection = ids["tmdbcollection"]?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        return collection.takeIf { it != ids["tmdb"] }
    }

    /** A collection's films out by [today] ("2026-12-08"), in order, and [film] whatever its date. */
    fun released(parts: List<Pair<String, String>>, today: String, film: String): List<String> {
        val out = parts.filter { (id, date) -> (date.isNotEmpty() && date <= today) || id == film }.map { it.first }
        // TMDb no longer lists it: the film on show still belongs to its row
        return if (film in out) out else out + film
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The saga of [film] (its TMDb id), with the server's provider ids; null when it belongs to none or
     * TMDb could not say. It runs on in the background, so a page that stops waiting for it still fills the
     * cache for its next opening.
     */
    fun lookup(context: Context, tmdb: Tmdb?, film: String, providerIds: Map<String, String?>?, today: String): Deferred<SagaRef?> =
        scope.async {
            val cache = SagaCache.of(context)
            val collection = ownCollection(providerIds) ?: cache.film(film) ?: run {
                val asked = tmdb?.movieCollection(film) ?: return@async null
                cache.putFilm(film, asked)
                asked
            }
            if (collection.isEmpty()) return@async null
            val info = cache.collection(collection) ?: run {
                val asked = tmdb?.collection(collection) ?: return@async null
                cache.putCollection(collection, asked)
                asked
            }
            SagaRef(collection, cleanName(info.name), released(info.parts, today, film))
        }
}

/**
 * TMDb's answers about sagas, by name ("film/603", "collection/2344"), each with when it was heard; one
 * file in the app's files, read once, written after each change.
 */
class SagaCache private constructor(private val file: File) {
    private val mutex = Mutex()
    private var entries: JSONObject? = null

    private fun now() = System.currentTimeMillis() / 1000

    private fun loaded(): JSONObject = entries ?: (runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject())
        .also { entries = it }

    private suspend fun fresh(name: String, keep: Long): Any? = mutex.withLock {
        val entry = loaded().optJSONArray(name) ?: return@withLock null
        if (entry.length() != 2 || now() - entry.optLong(0, 0) !in 0..keep) null else entry.opt(1)
    }

    private suspend fun put(name: String, value: Any) = mutex.withLock {
        val all = loaded()
        all.put(name, JSONArray().put(now()).put(value))
        // What is older than the longest keep goes as the file is written
        val stale = all.keys().asSequence().filter { now() - (all.optJSONArray(it)?.optLong(0, 0) ?: 0) > Sagas.KEEP_FILM_S }.toList()
        stale.forEach { all.remove(it) }
        try {
            val incoming = File(file.parentFile, file.name + ".new")
            incoming.writeText(all.toString())
            if (!incoming.renameTo(file)) {
                file.delete()
                incoming.renameTo(file)
            }
        } catch (failed: Exception) {
            Out.i("sagas: not kept (${failed.javaClass.simpleName})")
        }
    }

    /** A film's collection while fresh: its id, or "" for none. */
    suspend fun film(film: String): String? = fresh("film/$film", Sagas.KEEP_FILM_S) as? String

    suspend fun putFilm(film: String, collection: String) = put("film/$film", collection)

    suspend fun collection(id: String): TmdbCollection? {
        val value = fresh("collection/$id", Sagas.KEEP_COLLECTION_S) as? JSONArray ?: return null
        return try {
            val parts = value.getJSONArray(1)
            TmdbCollection(value.getString(0), (0 until parts.length()).map { parts.getJSONArray(it).let { part -> part.getString(0) to part.getString(1) } })
        } catch (_: JSONException) {
            null
        }
    }

    suspend fun putCollection(id: String, collection: TmdbCollection) {
        val parts = JSONArray()
        collection.parts.forEach { (film, date) -> parts.put(JSONArray().put(film).put(date)) }
        put("collection/$id", JSONArray().put(collection.name).put(parts))
    }

    companion object {
        @Volatile
        private var shared: SagaCache? = null

        fun of(context: Context): SagaCache = shared ?: synchronized(this) {
            shared ?: SagaCache(File(context.applicationContext.filesDir, "sagas.json")).also { shared = it }
        }
    }
}
