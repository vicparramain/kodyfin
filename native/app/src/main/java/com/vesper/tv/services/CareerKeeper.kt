package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** TMDb's answers about someone's career: their credits, their films on each service, where their series are. */
private class Asked(val at: Long, val credits: List<CareerCredit>, val films: Map<Int, Service>,
                    val series: Map<TmdbRef, Service?>)

/**
 * Someone's titles beyond the library's credits of them, for their page (docs/redesign: Persona; Kodyfin's
 * person page): TMDb's combined credits; discover's films of theirs on each of the household's services, a
 * request a service and page (three pages at most); and where their most popular series are, a request
 * each (CareerPick.SERIES_CHECKED at most). Asked as the page opens, as the household asked for it; kept in
 * memory for six hours by person, services and rentals.
 */
object CareerKeeper {
    private const val KEEP_MS = 6 * 3_600_000L
    private const val PAGES = 3
    private val kept = HashMap<String, Asked>()

    /** The household's services as Mis servicios has them, in Vesper's order, and whether rentals count. */
    fun mine(context: Context): Pair<List<Service>, Boolean> {
        val my = MyServices(context)
        val chosen = Services.chosen(my.choices(), AppCatalog.installed(context).mapValues { it.value.label })
        return Services.ALL.filter { it.key in chosen } to my.rentals
    }

    /**
     * Someone's career split (CareerPick): [person] their TMDb id, [part] what they do most, [shown] the
     * titles their page has from Jellyfin. Null when TMDb did not answer, or a service went unasked, as
     * then nothing may be said of where their films are.
     */
    suspend fun career(context: Context, tmdb: Tmdb, person: String, part: Part?, index: ServerIndex,
                       shown: Set<UUID>): Career? = withContext(Dispatchers.IO) {
        val (chosen, rentals) = mine(context)
        val jobs = CareerPick.jobsOf(part)
        val key = listOf(person, jobs?.sorted(), chosen.map { it.key }, rentals).joinToString("|")
        val now = System.currentTimeMillis()
        val asked = synchronized(kept) { kept[key]?.takeIf { now - it.at in 0 until KEEP_MS } }
            ?: ask(tmdb, person, jobs, chosen, rentals, index)?.also { synchronized(kept) { kept[key] = it } }
            ?: return@withContext null
        CareerPick.pick(asked.credits, index::find, shown, asked.films, asked.series,
            LocalDate.now(ZoneId.systemDefault()).toString())
    }

    private suspend fun ask(tmdb: Tmdb, person: String, jobs: Set<String>?, chosen: List<Service>, rentals: Boolean,
                            index: ServerIndex): Asked? = coroutineScope {
        val kinds = CareerPick.PLAN_KINDS + if (rentals) CareerPick.RENTAL_KINDS else emptyList()
        val films = chosen.map { service -> async { service to filmsOn(tmdb, person, Services.discoverIds(service, rentals), kinds) } }
        val credits = tmdb.personCredits(person, jobs)
        // Where their series are matters only with services of theirs: with none, none of theirs has one
        val series = if (credits == null) emptyList() else CareerPick.seriesToCheck(credits, index::find).map { ref ->
            async { ref to (if (chosen.isEmpty()) emptyList() else tmdb.offers(ref)) }
        }
        val found = films.awaitAll()
        val where = series.awaitAll()
        if (credits == null || found.any { it.second == null }) return@coroutineScope null
        val onService = LinkedHashMap<Int, Service>()
        found.forEach { (service, ids) -> ids.orEmpty().forEach { onService.putIfAbsent(it, service) } }
        Asked(System.currentTimeMillis(), credits, onService,
            where.mapNotNull { (ref, offers) -> offers?.let { ref to CareerPick.serviceOf(it, chosen, rentals) } }.toMap())
    }

    private val details = HashMap<TmdbRef, TitleDetails>()

    /** A title's details and trailer for its sheet, kept for the app's life; null when TMDb did not answer. */
    suspend fun details(tmdb: Tmdb, ref: TmdbRef): TitleDetails? {
        synchronized(details) { details[ref] }?.let { return it }
        return tmdb.details(ref)?.also { found -> synchronized(details) { details[ref] = found } }
    }

    /** Someone's films on one service, up to [PAGES] pages of discover's; null when a page went unanswered. */
    private suspend fun filmsOn(tmdb: Tmdb, person: String, providers: List<Int>, kinds: List<String>): List<Int>? {
        if (providers.isEmpty()) return emptyList()
        val first = tmdb.filmsOn(person, providers, kinds, 1) ?: return null
        val ids = first.ids.toMutableList()
        for (page in 2..minOf(first.pages, PAGES)) ids += tmdb.filmsOn(person, providers, kinds, page)?.ids ?: return null
        return ids
    }
}
