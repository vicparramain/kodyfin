package com.vesper.tv.services

import com.vesper.tv.ai.Genres
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.OneEach
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.tmdb.DiscoveredTitle
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A title one of the household's services has free or with ads, as TMDb's discover listed it: what its card shows (its
 * name, year and poster), what the grids sort and filter it by (TMDb's genres and rating, its original language for
 * Anime), how popular it is, the service and the day it first came to the catalogue ([seen], days since 1970).
 */
data class FreeTitle(val ref: TmdbRef, val name: String, val year: Int?, val poster: String, val genres: List<Int>,
                     val language: String, val rating: Float?, val popularity: Double, val service: String, val seen: Long)

/** One service's free films or series as last read ([day]), the most popular first. */
data class FreePart(val service: String, val kind: Kind, val day: Long, val titles: List<FreeTitle>)

/** What a look at a title's offers in Spain said on [day]: the services it is free or with ads on, by their keys. */
data class FreeCheck(val day: Long, val freeOn: Set<String>)

/**
 * The free titles of the household's services as kept ([FreeTitles.write]): each service's parts, the looks at the
 * titles discover cannot tell ([checks]), and how many of those were asked of TMDb on [askedDay].
 */
data class FreeCatalog(val parts: List<FreePart> = emptyList(), val checks: Map<TmdbRef, FreeCheck> = emptyMap(),
                       val askedDay: Long = 0, val asked: Int = 0)

/**
 * The grids' second block, "Gratis en tus servicios" (the user's wish, 8 December 2026: the free titles "en mi contenido de
 * biblioteca, siempre dando prioridad a lo que ya esté en Jellyfin"): after Jellyfin's titles, the films and series the
 * household's services (Mis servicios) have free or with ads in Spain, never a subscription's catalogue nor a rental.
 * TMDb's discover lists them by service ([Service.free]), the most popular first, a few hundred a service and kind,
 * read again every [REFRESH_DAYS] in the background ([com.vesper.tv.daily.FreeKeeper]); where discover cannot tell a free
 * title from one to rent or in a paid plan ([Service.looked]), each one's offers are looked at first, [CHECKS_A_DAY] a
 * day, the most popular first, each look kept [CHECK_DAYS]. A title Jellyfin has (by TMDb id in the daily index, or by
 * name and year in the grid) is Jellyfin's alone. Pure.
 */
object FreeTitles {
    const val REFRESH_DAYS = 7L
    /** Discover's pages read a service and kind at most (20 titles each), the most popular first. */
    const val FILM_PAGES = 25
    const val SERIES_PAGES = 15
    const val CHECK_DAYS = 30L
    const val CHECKS_A_DAY = 100
    /** Requests a turn of the daily work at most, the rest at its next turn within the hour. */
    const val REQUESTS_A_TURN = 60
    /** A rating counts with this many votes: a 10 from one vote never tops Valoración. */
    const val RATED_FROM = 10
    private val KINDS = listOf(Kind.MOVIE, Kind.SERIES)
    /** TMDb's genres of series that are no library's: news, talk shows, and the children's (the household's wish). */
    private val NOT_SERIES = setOf(10762, 10763, 10767)
    private const val ANIMATION = 16
    private const val DOCUMENTARY = 99
    private const val JAPANESE = "ja"

    /** TMDb's genres by id (films' and series'), as the grids name them ([Genres]: "Action & Adventure" is Acción). */
    private val GENRE_NAMES = mapOf(
        28 to "Acción", 12 to "Aventura", 16 to "Animación", 35 to "Comedia", 80 to "Crimen", 99 to "Documental",
        18 to "Drama", 10751 to "Familia", 14 to "Fantasía", 36 to "Historia", 27 to "Terror", 10402 to "Música",
        9648 to "Misterio", 10749 to "Romance", 878 to "Ciencia ficción", 10770 to "Película de TV", 53 to "Suspense",
        10752 to "Bélica", 37 to "Western", 10759 to "Acción", 10762 to "Familia", 10763 to "Noticias", 10764 to "Reality",
        10765 to "Ciencia ficción", 10766 to "Telenovela", 10767 to "Entrevistas", 10768 to "Bélica",
    )

    /** A title's genres by the grids' names, each once. */
    fun genreNames(ids: List<Int>): List<String> = Genres.distinct(ids.mapNotNull { GENRE_NAMES[it] })

    /** The pages discover is read to for a kind. */
    fun pages(kind: Kind): Int = if (kind == Kind.SERIES) SERIES_PAGES else FILM_PAGES

    /** The services whose free titles are read: the household's with free providers, in Vesper's order. */
    fun services(chosen: Collection<Service>): List<Service> = chosen.filter { it.free.isNotEmpty() }

    /** The parts to read now: each of [services]' kinds never read, or read [REFRESH_DAYS] ago or more. */
    fun due(catalog: FreeCatalog, services: List<Service>, today: Long): List<Pair<Service, Kind>> = services.flatMap { service ->
        KINDS.mapNotNull { kind ->
            val part = catalog.parts.firstOrNull { it.service == service.key && it.kind == kind }
            if (part == null || today - part.day !in 0 until REFRESH_DAYS) service to kind else null
        }
    }

    /**
     * A part as discover's pages gave it: titles with a poster, never an adult one, nor a series of news, talk or the
     * children's; each title once, in the pages' order; a title already in the catalogue keeps the day it first came.
     */
    fun part(service: Service, kind: Kind, found: List<DiscoveredTitle>, catalog: FreeCatalog, today: Long): FreePart {
        val seen = HashMap<TmdbRef, Long>()
        catalog.parts.forEach { part -> part.titles.forEach { seen.merge(it.ref, it.seen, ::minOf) } }
        val titles = found.asSequence()
            .filter { it.ref.kind == kind && it.poster != null && !it.adult && it.name.isNotBlank() }
            .filter { kind != Kind.SERIES || it.genres.none { genre -> genre in NOT_SERIES } }
            .distinctBy { it.ref }
            .map { FreeTitle(it.ref, it.name.trim(), it.year, it.poster!!, it.genres, it.language,
                it.rating?.takeIf { _ -> it.votes >= RATED_FROM }, it.popularity, service.key, seen[it.ref] ?: today) }
            .toList()
        return FreePart(service.key, kind, today, titles)
    }

    /** The catalogue with [part] in place of the one it replaces; the looks at titles no part holds any more forgotten. */
    fun merged(catalog: FreeCatalog, part: FreePart): FreeCatalog {
        val parts = catalog.parts.filterNot { it.service == part.service && it.kind == part.kind } + part
        val held = parts.flatMapTo(HashSet()) { each -> each.titles.map { it.ref } }
        return catalog.copy(parts = parts, checks = catalog.checks.filterKeys { it in held })
    }

    /**
     * The titles whose offers are to be looked at, the most popular first: those of a part discover cannot tell
     * ([Service.looked]) of [services], never looked at or looked at [CHECK_DAYS] ago or more.
     */
    fun toCheck(catalog: FreeCatalog, services: List<Service>, today: Long): List<TmdbRef> {
        val looked = services.associate { it.key to it.looked }
        return catalog.parts.filter { part -> part.kind in looked[part.service].orEmpty() }
            .flatMap { it.titles }
            .filter { title -> catalog.checks[title.ref].let { it == null || today - it.day !in 0 until CHECK_DAYS } }
            .sortedByDescending { it.popularity }
            .map { it.ref }.distinct()
    }

    /** How many looks today's budget leaves. */
    fun checksLeft(catalog: FreeCatalog, today: Long): Int =
        CHECKS_A_DAY - if (catalog.askedDay == today) catalog.asked else 0

    /** A look's verdict from a title's offers (TmdbRead.watchOffers): every service of Vesper's it is free or with ads on. */
    fun freeOn(offers: List<Pair<String, Int>>): Set<String> = offers.filter { (kind, _) -> kind == "free" || kind == "ads" }
        .mapNotNull { (_, provider) -> Services.ALL.firstOrNull { provider in it.free }?.key }.toSet()

    /** The catalogue with a look's verdict kept, and one more asked today. */
    fun checked(catalog: FreeCatalog, ref: TmdbRef, freeOn: Set<String>, today: Long): FreeCatalog = catalog.copy(
        checks = catalog.checks + (ref to FreeCheck(today, freeOn)),
        askedDay = today, asked = (if (catalog.askedDay == today) catalog.asked else 0) + 1)

    /**
     * What shows of the catalogue as Mis servicios is now ([chosen], their keys): the titles of the services theirs, one
     * entry a title (the first service's in Vesper's order), a title of a looked part only once a look said it is free
     * there; the most popular first.
     */
    fun shown(catalog: FreeCatalog, chosen: Collection<Service>): List<FreeTitle> {
        val order = Services.ALL.withIndex().associate { it.value.key to it.index }
        val byKey = chosen.associateBy { it.key }
        return catalog.parts.filter { it.service in byKey }
            .sortedBy { order[it.service] ?: Int.MAX_VALUE }
            .flatMap { part ->
                val service = byKey.getValue(part.service)
                part.titles.filter { title ->
                    part.kind !in service.looked || catalog.checks[title.ref]?.freeOn?.contains(part.service) == true
                }
            }
            .distinctBy { it.ref }
            .sortedByDescending { it.popularity }
    }

    /** Whether a free title belongs on a grid: the rail's four alone (a library's or a genre's grid is the library's). */
    fun belongs(title: FreeTitle, shelf: Shelf): Boolean = when (shelf) {
        Shelf.MOVIES -> title.ref.kind == Kind.MOVIE
        Shelf.SERIES -> title.ref.kind == Kind.SERIES
        Shelf.ANIME -> ANIMATION in title.genres && title.language == JAPANESE
        Shelf.DOCUMENTARIES -> DOCUMENTARY in title.genres
        is Shelf.Library, is Shelf.Genre -> false
    }

    /**
     * A grid's free block: [titles] ([shown]'s) that belong on [shelf], none the library has (by TMDb id, [inLibrary], or
     * by name and year among [library], the grid's own cards, their TMDb keys by [tmdbOf]: ServerIndex.tmdbKey, which
     * gives a free title its own), one card a title. Each card carries its service's mark ([logos]) and the day it came as
     * Recién añadidas reads it, the most popular first within a day.
     */
    fun block(titles: List<FreeTitle>, shelf: Shelf, library: List<ShelfTitle>, services: Collection<Service>,
              logos: Map<Int, String>, inLibrary: (TmdbRef) -> Boolean, tmdbOf: (Title) -> String?): List<ShelfTitle> {
        val byKey = services.associateBy { it.key }
        val seen = OneEach(tmdbOf)
        library.forEach { seen.add(it.title) }
        return titles.filter { belongs(it, shelf) && !inLibrary(it.ref) }.mapIndexedNotNull { rank, free ->
            val service = byKey[free.service] ?: return@mapIndexedNotNull null
            card(free, service, logos, rank).takeIf { seen.add(it.title) }
        }
    }

    /** A free title's card: TMDb's poster, its service's mark where the library's V goes, unwatched, never 4K. */
    fun card(free: FreeTitle, service: Service, logos: Map<Int, String>, rank: Int = 0): ShelfTitle {
        val genres = genreNames(free.genres)
        val title = Title(id = elsewhereId(free.ref), kind = free.ref.kind, name = free.name, year = free.year, rating = free.rating,
            genres = genres, art = Tmdb.picture(free.poster, POSTER_W),
            elsewhere = ElsewhereMark(free.ref, service.key, service.name, Services.logoOf(service, logos)))
        val order = Shelves.orderKey(free.name)
        // Recién añadidas: the day it came, the most popular first within it
        val added = free.seen * 86_400L + (RANKS - rank).coerceAtLeast(0)
        return ShelfTitle(title, order, Shelves.letterOf(order), played = false, is4k = false, genres = genres, added = added)
    }

    /** TMDb's poster width the grid's posters ask for. */
    private const val POSTER_W = 342
    private const val RANKS = 86_399

    // ----- the file -----

    private const val VERSION = 1

    fun write(catalog: FreeCatalog): String = JSONObject()
        .put("version", VERSION).put("askedDay", catalog.askedDay).put("asked", catalog.asked)
        .put("parts", JSONArray(catalog.parts.map { part ->
            JSONObject().put("service", part.service).put("kind", kindName(part.kind)).put("day", part.day)
                .put("titles", JSONArray(part.titles.map { title ->
                    JSONArray().put(title.ref.id).put(title.name).put(title.year ?: 0).put(title.poster)
                        .put(JSONArray(title.genres)).put(title.language).put((title.rating ?: 0f).toDouble())
                        .put(title.popularity).put(title.seen)
                }))
        }))
        .put("checks", JSONArray(catalog.checks.map { (ref, check) ->
            JSONArray().put(kindName(ref.kind)).put(ref.id).put(check.day).put(JSONArray(check.freeOn.sorted()))
        }))
        .toString()

    fun read(text: String?): FreeCatalog? = try {
        val data = JSONObject(text ?: return null)
        if (data.optInt("version") != VERSION) null else {
            val parts = data.optJSONArray("parts")
            val checks = data.optJSONArray("checks")
            FreeCatalog(
                parts = (0 until (parts?.length() ?: 0)).mapNotNull { index ->
                    val part = parts!!.optJSONObject(index) ?: return@mapNotNull null
                    val kind = kindOf(part.optString("kind")) ?: return@mapNotNull null
                    val service = part.optString("service").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val titles = part.optJSONArray("titles")
                    FreePart(service, kind, part.optLong("day"), (0 until (titles?.length() ?: 0)).mapNotNull { at ->
                        val a = titles!!.optJSONArray(at) ?: return@mapNotNull null
                        val id = a.optInt(0).takeIf { it > 0 } ?: return@mapNotNull null
                        val poster = a.optString(3).takeIf { it.startsWith("/") } ?: return@mapNotNull null
                        val genres = a.optJSONArray(4)?.let { list -> (0 until list.length()).map { list.optInt(it) } }.orEmpty()
                        FreeTitle(TmdbRef(kind, id), a.optString(1), a.optInt(2).takeIf { it > 0 }, poster, genres, a.optString(5),
                            a.optDouble(6, 0.0).takeIf { it > 0 }?.toFloat(), a.optDouble(7, 0.0), service, a.optLong(8))
                    })
                },
                checks = (0 until (checks?.length() ?: 0)).mapNotNull { index ->
                    val a = checks!!.optJSONArray(index) ?: return@mapNotNull null
                    val kind = kindOf(a.optString(0)) ?: return@mapNotNull null
                    val id = a.optInt(1).takeIf { it > 0 } ?: return@mapNotNull null
                    val on = a.optJSONArray(3)?.let { list -> (0 until list.length()).map { list.optString(it) }.toSet() }.orEmpty()
                    TmdbRef(kind, id) to FreeCheck(a.optLong(2), on)
                }.toMap(),
                askedDay = data.optLong("askedDay"), asked = data.optInt("asked"))
        }
    } catch (_: JSONException) {
        null
    }

    private fun kindName(kind: Kind) = if (kind == Kind.SERIES) "tv" else "movie"

    private fun kindOf(name: String): Kind? = when (name) {
        "movie" -> Kind.MOVIE
        "tv" -> Kind.SERIES
        else -> null
    }
}
