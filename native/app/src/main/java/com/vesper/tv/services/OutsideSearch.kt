package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import com.vesper.tv.tmdb.Found
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.UUID

/** A title Buscar found on one of the household's services: what TMDb says of it, and the service. */
data class OnServiceTitle(val found: Found, val service: Service)

/** What TMDb found for Buscar's words, on the household's services, with the services' logos. */
data class OutsideResults(val query: String, val titles: List<OnServiceTitle>, val logos: Map<Int, String>)

/**
 * Buscar's titles of the household's services (the board Buscar: "1 en tus servicios", "2024 · HBO Max"):
 * TMDb's search for the words, those the library has left out (by TMDb id in the daily index, or by name
 * and year among what Jellyfin found), and of the rest, the first [ASKED] with a poster asked where they
 * are in Spain, a request each; only those a service of theirs has stay (CareerPick.serviceOf: rentals
 * only with Mostrar alquiler y compra). Jellyfin's titles always come first. Nothing is asked without a
 * service of theirs, nor for words shorter than [SHORTEST].
 */
object OutsidePick {
    const val ASKED = 6
    const val SHORTEST = 3

    /** What to ask about, in TMDb's order: a poster, and not the library's. */
    fun toAsk(found: List<Found>, inLibrary: (TmdbRef) -> UUID?, library: List<Title>): List<Found> {
        val names = library.map { it.sameTitle() }.toSet()
        return found.filter { it.poster != null && inLibrary(it.ref) == null && sameTitle(it) !in names }.take(ASKED)
    }

    /** A found title's name and year as Title.sameTitle() writes a library title's. */
    fun sameTitle(found: Found): String = found.name.lowercase().trim() + "|" + (found.year ?: 0)
}

/** TMDb's answers kept in memory: a search 10 minutes (typing back and forth asks once), where a title is 6 hours. */
object OutsideSearch {
    private const val SEARCH_KEEP_MS = 10 * 60_000L
    private const val OFFERS_KEEP_MS = 6 * 3_600_000L
    private const val SEARCHES = 30

    private val searches = object : LinkedHashMap<String, Pair<Long, List<Found>>>(SEARCHES, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Found>>>?) = size > SEARCHES
    }
    private val offers = HashMap<TmdbRef, Pair<Long, List<Pair<String, Int>>>>()

    /**
     * The household's services' titles for [query]; empty with no service of theirs; null when TMDb did not
     * answer (nothing is said of where titles are then). [inLibrary] finds a title in the daily index,
     * [library] is what Jellyfin found for the same words.
     */
    suspend fun find(context: Context, tmdb: Tmdb, query: String, inLibrary: (TmdbRef) -> UUID?,
                     library: List<Title>): OutsideResults? = coroutineScope {
        val (chosen, rentals) = CareerKeeper.mine(context)
        if (chosen.isEmpty() || query.length < OutsidePick.SHORTEST) return@coroutineScope OutsideResults(query, emptyList(), emptyMap())
        val now = System.currentTimeMillis()
        val key = query.lowercase()
        val found = synchronized(searches) { searches[key]?.takeIf { now - it.first in 0 until SEARCH_KEEP_MS }?.second }
            ?: tmdb.search(query)?.also { synchronized(searches) { searches[key] = now to it } }
            ?: return@coroutineScope null
        val asked = OutsidePick.toAsk(found, inLibrary, library).map { title ->
            async {
                val kept = synchronized(offers) { offers[title.ref]?.takeIf { now - it.first in 0 until OFFERS_KEEP_MS }?.second }
                title to (kept ?: tmdb.offers(title.ref)?.also { synchronized(offers) { offers[title.ref] = now to it } })
            }
        }.awaitAll()
        val titles = asked.mapNotNull { (title, where) ->
            where?.let { CareerPick.serviceOf(it, chosen, rentals) }?.let { OnServiceTitle(title, it) }
        }
        OutsideResults(query, titles, if (titles.isEmpty()) emptyMap() else ProviderLogos.fresh(context, tmdb))
    }
}
