package com.vesper.tv.services

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

/** A title of someone's career on one of the household's services, with that service. */
data class OnService(val credit: CareerCredit, val service: Service)

/**
 * Someone's titles beyond Jellyfin's credits of them (docs/redesign: Persona): the library's that its
 * short cast lists leave out, by their ids; those on the household's services, for Para ver after the
 * library's; and the rest of what they did, for También en su carrera. Each the newest first.
 */
data class Career(val library: List<Pair<UUID, CareerCredit>>, val onServices: List<OnService>,
                  val elsewhere: List<CareerCredit>)

/**
 * How someone's page splits TMDb's credits of them (Kodyfin's person page): Jellyfin first, so a title
 * the library has is the library's whatever else has it; then a title on one of the household's services
 * as that service's; the rest only as what else they did, and only when it is known where it is (a series
 * no one asked about is left out, as it might be on a service). Pure.
 */
object CareerPick {
    /** The series asked where they are, the most popular first: one request each. */
    const val SERIES_CHECKED = 12
    const val ON_SERVICES_SHOWN = 40
    const val ELSEWHERE_SHOWN = 30
    /** A part in fewer episodes is a visit (a guest, a cameo), not a series of theirs. */
    const val MIN_EPISODES = 3

    /** TMDb's genres of talk shows, news and reality: appearances, not work. */
    private val NOT_WORK = setOf(10767, 10763, 10764)
    private val SELF = setOf("self", "himself", "herself", "themselves", "themself")
    private val WORDS = Regex("[^\\p{L}]+")
    /** Discover's kinds of offers for a service's plans, and with Mostrar alquiler y compra. */
    val PLAN_KINDS = listOf("flatrate", "free", "ads")
    val RENTAL_KINDS = listOf("rent", "buy")

    /** The jobs that make someone's career behind the camera; none for an actor, whose parts it is. */
    fun jobsOf(part: Part?): Set<String>? = when (part) {
        Part.DIRECTING -> setOf("Director")
        Part.WRITING -> setOf("Screenplay", "Writer", "Story", "Novel", "Author", "Teleplay")
        Part.MUSIC -> setOf("Original Music Composer", "Music", "Composer")
        Part.PRODUCTION -> setOf("Producer")
        Part.ACTING, Part.OTHER, null -> null
    }

    /** Playing themselves, or in archive footage: an appearance, not a part. */
    fun isSelf(role: String?): Boolean {
        val words = role?.lowercase()?.split(WORDS).orEmpty()
        return words.any { it in SELF } || role.orEmpty().lowercase().contains("archive footage")
    }

    /** Their work: no adult title, talk show, news or reality, no appearance as themselves, no visit to a series. */
    fun relevant(credit: CareerCredit): Boolean =
        !credit.adult && credit.genres.none { it in NOT_WORK } && !isSelf(credit.role) &&
            (credit.ref.kind == Kind.MOVIE || (credit.episodes ?: MIN_EPISODES) >= MIN_EPISODES)

    /** One credit a title: combined_credits lists one a part (two characters) or a job. */
    fun merged(credits: List<CareerCredit>): List<CareerCredit> = credits.groupBy { it.ref }.values.map { same ->
        val roles = same.mapNotNull { it.role }.distinct()
        same.first().copy(role = roles.joinToString(" / ").takeIf { roles.isNotEmpty() },
            popularity = same.maxOf { it.popularity }, episodes = same.mapNotNull { it.episodes }.maxOrNull())
    }

    /** The series to ask where they are: their most popular worth showing that the library lacks. */
    fun seriesToCheck(credits: List<CareerCredit>, inLibrary: (TmdbRef) -> UUID?): List<TmdbRef> =
        merged(credits).filter { it.ref.kind == Kind.SERIES && it.poster != null && relevant(it) && inLibrary(it.ref) == null }
            .sortedByDescending { it.popularity }.take(SERIES_CHECKED).map { it.ref }

    /**
     * A title's service among [chosen] by its offers (TmdbRead.watchOffers: subscriptions, free and with
     * ads first): a store's or a rental only with [rentals]; null when none of theirs has it.
     */
    fun serviceOf(offers: List<Pair<String, Int>>, chosen: Collection<Service>, rentals: Boolean): Service? =
        offers.firstNotNullOfOrNull { (kind, provider) ->
            val service = Services.serviceOf[provider]?.takeIf { it in chosen }
            if (service == null || (!rentals && (kind in RENTAL_KINDS || provider in service.stores))) null else service
        }

    /**
     * Someone's career split: [inLibrary] finds a title in the daily index, [shown] are the titles the page
     * already has from Jellyfin, [films] the films discover found on each service (the first service that
     * has one), [series] the series asked about with their service (null: none of theirs), [today] as
     * "2026-12-08". A title with no poster or date (not announced) shows only as the library's.
     */
    fun pick(credits: List<CareerCredit>, inLibrary: (TmdbRef) -> UUID?, shown: Set<UUID>, films: Map<Int, Service>,
             series: Map<TmdbRef, Service?>, today: String): Career {
        val library = ArrayList<Pair<UUID, CareerCredit>>()
        val onServices = ArrayList<OnService>()
        val elsewhere = ArrayList<CareerCredit>()
        for (credit in merged(credits).filter(::relevant)) {
            val id = inLibrary(credit.ref)
            if (id != null) {
                if (id !in shown) library += id to credit
                continue
            }
            if (credit.poster == null || credit.date.isEmpty()) continue
            val service = if (credit.ref.kind == Kind.MOVIE) films[credit.ref.id] else series[credit.ref]
            when {
                // One a service of theirs will have is still to come: what else they did, until it is out
                service != null && credit.date <= today -> onServices += OnService(credit, service)
                credit.ref.kind == Kind.SERIES && credit.ref !in series -> Unit
                else -> elsewhere += credit
            }
        }
        val newest = compareByDescending<CareerCredit> { it.date }.thenByDescending { it.popularity }
        return Career(library.sortedWith(compareBy(newest) { it.second }),
            onServices.sortedWith(compareBy(newest) { it.credit }).take(ON_SERVICES_SHOWN),
            elsewhere.sortedWith(newest).take(ELSEWHERE_SHOWN))
    }
}
