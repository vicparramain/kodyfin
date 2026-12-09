package com.vesper.tv.daily

import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.jellyfin.OneEach
import com.vesper.tv.services.CareerPick
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.DetailsAndOffers
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * A title of the household's services as a row keeps it (Kodyfin's outside.entry): what its card and
 * Inicio's hero show, from TMDb's details, the service of theirs that has it, and whether only to rent or
 * buy there (Mostrar alquiler y compra).
 */
data class OutsideCard(val ref: TmdbRef, val name: String, val year: Int?, val poster: String, val backdrop: String?,
                       val overview: String, val genres: List<String>, val minutes: Int?, val seasons: Int?,
                       val rating: Float?, val service: String, val rental: Boolean)

/**
 * The day's titles of the household's services for Inicio's rows: Top 10's, Porque viste's for each of the
 * day's sources (by the source's Jellyfin id) and Termina la saga's, with the services and rentals they
 * were made for; and [themes], what the rows' sources left, the themed rows' candidates (AiRows).
 */
data class OutsideRows(val day: Long, val services: Set<String>, val rentals: Boolean,
                       val top10: List<OutsideCard>, val because: Map<UUID, List<OutsideCard>>,
                       val saga: List<OutsideCard> = emptyList(), val themes: List<OutsideCard> = emptyList(),
                       val recommended: List<OutsideCard> = emptyList(), val unwatched: List<OutsideCard> = emptyList())

/** A title as TMDb last answered for it on [day]: where it is in Spain and its details. */
data class OutsideLook(val day: Long, val offers: List<Pair<String, Int>>, val details: TitleDetails)

/**
 * The rows' titles of the household's services ready to draw: Top 10's, Porque viste's by its source, Termina la saga's,
 * Recomendado para ti's and De tus géneros'.
 */
data class OutsideTitles(val top10: List<Title>, val because: Map<UUID, List<Title>>, val saga: List<Title> = emptyList(),
                         val recommended: List<Title> = emptyList(), val unwatched: List<Title> = emptyList())

/**
 * Titles of the household's services in Inicio's rows (Kodyfin's outside; the user's wish of 30 November
 * 2026, "SIEMPRE PRIORIZANDO JELLYFIN"): Top 10 de la semana, Porque viste, Recomendado para ti, De tus géneros and
 * Termina la saga (the next film of a saga begun, where the library lacks it); Novedades, Seguir viendo, Próximamente,
 * the libraries' rows and the carousel stay Jellyfin's alone. A row
 * shows the library's titles first, and the services only fill the places after them, a third of the row
 * at most and half as many as the library's at most: never its first places, never a row of theirs alone.
 * Top 10, a ranking, takes them only where the library's trending titles run out, three at most, numbered
 * after the library's (the hero's "N.º 1 de la semana" is for the library's alone). A title the library
 * has is never a service's. Only the household's services (Mis servicios: a subscription, free or with
 * ads; rentals and purchases only with Mostrar alquiler y compra). Made once a day by [DailyKeeper], never
 * as Inicio loads, and kept in the app's files. Pure but for what [OutsideGatherer] is given to ask.
 */
object Outside {
    /** A row's services take a third of it at most (Kodyfin's SHARE)... */
    const val SHARE = 3
    /** ...of those a row keeps: six to show of twenty, two to stand in; Top 10 three and one. */
    const val PER_ROW = 8
    const val TOP_PER_ROW = 4
    /** Titles asked of TMDb a day (their details, with where to watch them appended): what was asked stays a week. */
    const val LOOKUPS = 50
    /** Titles asked for one row at most, so one row never spends the day's; fewer for Top 10, often in cinemas. */
    const val TRIES = 12
    const val TOP_TRIES = 6
    /** The themed rows' candidates of the household's services, from what the rows' sources left (Kodyfin's THEMES). */
    const val THEMES = 12
    /** A suggestion of something the library lacks should be a good one: this rating by this many votes, a ranking aside. */
    const val MIN_RATING = 6f
    const val MIN_VOTES = 50
    /** TMDb's answer about a title is kept this many days. */
    const val LOOK_DAYS = 7L
    /** A day's rows still show while the next day's are not made yet, as Top 10's do. */
    const val KEEP_DAYS = Top10.KEEP_DAYS

    /**
     * How many of a row's titles show, the library's and the services': the services' fill the places after
     * the library's, a third of the row and half as many as the library's at most; in a ranking ([ranked])
     * only where the library's run out.
     */
    fun share(server: Int, outside: Int, limit: Int, ranked: Boolean): Pair<Int, Int> {
        if (ranked) {
            val shown = minOf(server, limit)
            return shown to maxOf(0, minOf(outside, limit - shown, limit / SHARE, shown / 2))
        }
        val most = maxOf(0, minOf(outside, limit / SHARE, server / 2))
        return minOf(server, limit - most) to most
    }

    /**
     * A row as it shows: the library's titles first, then the services', one entry a title (its name and year, or its
     * TMDb id by [tmdbOf]: a title the library has is the library's), by [share].
     */
    fun mix(server: List<Title>, outside: List<Title>, limit: Int, ranked: Boolean,
            tmdbOf: (Title) -> String? = { null }): List<Title> {
        val seen = OneEach(tmdbOf).apply { server.forEach { add(it) } }
        val theirs = outside.filter { seen.add(it) }
        val (fromServer, fromServices) = share(server.size, theirs.size, limit, ranked)
        return server.take(fromServer) + theirs.take(fromServices)
    }

    /**
     * A title worth a card: its name and poster, never an adult one, and but in a ranking rated [MIN_RATING]
     * or more by [MIN_VOTES] votes at least.
     */
    fun usable(details: TitleDetails, ranked: Boolean): Boolean =
        details.name.isNotEmpty() && details.poster != null && !details.adult &&
            (ranked || (details.votes >= MIN_VOTES && (details.rating ?: 0f) >= MIN_RATING))

    /** A row's card of a title on [service]: only to rent or buy there when none of its plans has it. */
    fun card(ref: TmdbRef, look: OutsideLook, service: Service): OutsideCard {
        val details = look.details
        val onPlan = look.offers.any { (kind, provider) ->
            Services.serviceOf[provider] == service && kind !in CareerPick.RENTAL_KINDS && provider !in service.stores
        }
        return OutsideCard(ref, details.name, details.year, details.poster.orEmpty(), details.backdrop, details.overview,
            details.genres.distinct().take(2), details.minutes, details.seasons, details.rating, service.key, rental = !onPlan)
    }

    /** What still shows of a row's cards: those of a service still theirs, a rental only while rentals count. */
    fun kept(cards: List<OutsideCard>, chosen: Set<String>, rentals: Boolean): List<OutsideCard> =
        cards.filter { it.service in chosen && (rentals || !it.rental) }

    /** A card as Inicio draws it: TMDb's poster and backdrop, its facts, and its service with that service's logo. */
    fun title(card: OutsideCard, service: Service, logos: Map<Int, String>): Title = Title(
        id = elsewhereId(card.ref), kind = card.ref.kind, name = card.name, year = card.year,
        minutes = card.minutes.takeIf { card.ref.kind == Kind.MOVIE }, rating = card.rating, genres = card.genres,
        overview = PlotText.shown(card.overview), seasons = card.seasons.takeIf { card.ref.kind == Kind.SERIES },
        backdrop = card.backdrop?.let { Tmdb.picture(it, 1280) }, art = Tmdb.picture(card.poster, 342),
        elsewhere = ElsewhereMark(card.ref, service.key, service.name, Services.logoOf(service, logos)))

    /**
     * The day's rows for Inicio as the household's services are now: none with no service of theirs, nor the
     * titles put aside since ([putAside], No me interesa).
     */
    fun titles(rows: OutsideRows?, chosen: List<Service>, rentals: Boolean, logos: Map<Int, String>,
               putAside: Set<TmdbRef> = emptySet()): OutsideTitles? {
        rows ?: return null
        val keys = chosen.map { it.key }.toSet()
        fun shown(cards: List<OutsideCard>) = kept(cards, keys, rentals).filter { it.ref !in putAside }.mapNotNull { card ->
            chosen.firstOrNull { it.key == card.service }?.let { title(card, it, logos) }
        }
        val top10 = shown(rows.top10)
        val because = rows.because.mapValues { (_, cards) -> shown(cards) }.filterValues { it.isNotEmpty() }
        val saga = shown(rows.saga)
        val recommended = shown(rows.recommended)
        val unwatched = shown(rows.unwatched)
        return if (top10.isEmpty() && because.isEmpty() && saga.isEmpty() && recommended.isEmpty() && unwatched.isEmpty()) null
        else OutsideTitles(top10, because, saga, recommended, unwatched)
    }

    /** The rows to make again: none kept, another day, a service of theirs switched on since, or rentals. */
    fun remake(kept: OutsideRows?, today: Long, chosen: Set<String>, rentals: Boolean): Boolean =
        kept == null || kept.day != today || (chosen - kept.services).isNotEmpty() || (rentals && !kept.rentals)

    /** The rows kept, while they are at most [KEEP_DAYS] old. */
    fun current(kept: OutsideRows?, today: Long): OutsideRows? = kept?.takeIf { today - it.day in 0..KEEP_DAYS }

    // ----- the files -----

    private const val VERSION = 1

    fun writeRows(rows: OutsideRows): String = JSONObject()
        .put("version", VERSION).put("day", rows.day).put("services", JSONArray(rows.services.sorted())).put("rentals", rows.rentals)
        .put("top10", JSONArray(rows.top10.map(::writeCard)))
        .put("because", JSONObject().apply { rows.because.forEach { (source, cards) -> put(source.toString(), JSONArray(cards.map(::writeCard))) } })
        .put("saga", JSONArray(rows.saga.map(::writeCard)))
        .put("themes", JSONArray(rows.themes.map(::writeCard)))
        .put("recommended", JSONArray(rows.recommended.map(::writeCard)))
        .put("unwatched", JSONArray(rows.unwatched.map(::writeCard)))
        .toString()

    fun readRows(text: String): OutsideRows? = try {
        val data = JSONObject(text)
        if (data.optInt("version") != VERSION) null else {
            val because = data.optJSONObject("because")
            OutsideRows(data.getLong("day"), strings(data.optJSONArray("services")).toSet(), data.optBoolean("rentals"),
                cards(data.optJSONArray("top10")),
                because?.keys()?.asSequence()?.mapNotNull { key ->
                    runCatching { UUID.fromString(key) }.getOrNull()?.let { it to cards(because.optJSONArray(key)) }
                }?.toMap().orEmpty(), cards(data.optJSONArray("saga")), cards(data.optJSONArray("themes")),
                cards(data.optJSONArray("recommended")), cards(data.optJSONArray("unwatched")))
        }
    } catch (_: JSONException) {
        null
    }

    /** TMDb's answers kept, those of the last [LOOK_DAYS] days. */
    fun writeLooks(looks: Map<TmdbRef, OutsideLook>, today: Long): String = JSONArray().apply {
        looks.filterValues { today - it.day in 0 until LOOK_DAYS }.forEach { (ref, look) ->
            val details = look.details
            put(ref(JSONObject(), ref).put("day", look.day)
                .put("offers", JSONArray(look.offers.map { (kind, provider) -> JSONArray().put(kind).put(provider) }))
                .put("name", details.name).put("year", details.year ?: 0).put("poster", details.poster.orEmpty())
                .put("backdrop", details.backdrop.orEmpty()).put("overview", details.overview).put("genres", JSONArray(details.genres))
                .put("minutes", details.minutes ?: 0).put("seasons", details.seasons ?: 0)
                .put("rating", (details.rating ?: 0f).toDouble()).put("votes", details.votes).put("adult", details.adult))
        }
    }.toString()

    fun readLooks(text: String): Map<TmdbRef, OutsideLook> = try {
        val list = JSONArray(text)
        (0 until list.length()).mapNotNull { position ->
            val item = list.optJSONObject(position) ?: return@mapNotNull null
            val ref = refOf(item) ?: return@mapNotNull null
            val offers = item.optJSONArray("offers")?.let { all ->
                (0 until all.length()).mapNotNull { at ->
                    all.optJSONArray(at)?.let { pair -> pair.optString(0).takeIf(String::isNotEmpty)?.let { it to pair.optInt(1) } }
                }
            }.orEmpty()
            ref to OutsideLook(item.optLong("day"), offers, TitleDetails(strings(item.optJSONArray("genres")),
                item.optInt("minutes").takeIf { it > 0 }, item.optString("overview"), null,
                item.optString("backdrop").takeIf { it.startsWith("/") }, item.optDouble("rating", 0.0).takeIf { it > 0 }?.toFloat(),
                name = item.optString("name"), poster = item.optString("poster").takeIf { it.startsWith("/") },
                year = item.optInt("year").takeIf { it > 0 }, votes = item.optInt("votes"), adult = item.optBoolean("adult"),
                seasons = item.optInt("seasons").takeIf { it > 0 }))
        }.toMap()
    } catch (_: JSONException) {
        emptyMap()
    }

    internal fun writeCard(card: OutsideCard): JSONObject = ref(JSONObject(), card.ref)
        .put("name", card.name).put("year", card.year ?: 0).put("poster", card.poster).put("backdrop", card.backdrop.orEmpty())
        .put("overview", card.overview).put("genres", JSONArray(card.genres)).put("minutes", card.minutes ?: 0)
        .put("seasons", card.seasons ?: 0).put("rating", (card.rating ?: 0f).toDouble()).put("service", card.service)
        .put("rental", card.rental)

    internal fun cards(list: JSONArray?): List<OutsideCard> = (0 until (list?.length() ?: 0)).mapNotNull { position ->
        val item = list!!.optJSONObject(position) ?: return@mapNotNull null
        val ref = refOf(item) ?: return@mapNotNull null
        val poster = item.optString("poster").takeIf { it.startsWith("/") } ?: return@mapNotNull null
        val service = item.optString("service").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        OutsideCard(ref, item.optString("name"), item.optInt("year").takeIf { it > 0 }, poster,
            item.optString("backdrop").takeIf { it.startsWith("/") }, item.optString("overview"), strings(item.optJSONArray("genres")),
            item.optInt("minutes").takeIf { it > 0 }, item.optInt("seasons").takeIf { it > 0 },
            item.optDouble("rating", 0.0).takeIf { it > 0 }?.toFloat(), service, item.optBoolean("rental"))
    }

    private fun ref(json: JSONObject, ref: TmdbRef): JSONObject =
        json.put("kind", if (ref.kind == Kind.SERIES) "tv" else "movie").put("id", ref.id)

    private fun refOf(item: JSONObject): TmdbRef? {
        val kind = when (item.optString("kind")) {
            "movie" -> Kind.MOVIE
            "tv" -> Kind.SERIES
            else -> return null
        }
        return item.optInt("id", 0).takeIf { it > 0 }?.let { TmdbRef(kind, it) }
    }

    private fun strings(list: JSONArray?): List<String> =
        (0 until (list?.length() ?: 0)).mapNotNull { list!!.optString(it).takeIf(String::isNotEmpty) }
}

/**
 * The day's titles of the household's services, row after row (Kodyfin's outside.Gatherer): each title's
 * look from TMDb's answers kept a week ([looks], which it adds to), else asked with [lookup], [budget]
 * times a day at most; a title TMDb did not answer for stops the day's work ([failed]), the rest within
 * the hour.
 */
class OutsideGatherer(private val looks: MutableMap<TmdbRef, OutsideLook>, private val chosen: List<Service>,
                      private val rentals: Boolean, private val today: Long, private val budget: Int = Outside.LOOKUPS,
                      private val lookup: suspend (TmdbRef) -> DetailsAndOffers?) {
    var asked = 0
        private set
    var failed = false
        private set

    private suspend fun look(ref: TmdbRef): OutsideLook? {
        looks[ref]?.takeIf { today - it.day in 0 until Outside.LOOK_DAYS }?.let { return it }
        if (asked >= budget || failed) return null
        asked++
        val found = lookup(ref)
        if (found == null) {
            failed = true
            return null
        }
        return OutsideLook(today, found.offers, found.details).also { looks[ref] = it }
    }

    /**
     * Up to [count] cards from [candidates] in their order: titles a service of theirs has, worth a card
     * ([Outside.usable]), none in [skip]; [tries] titles asked of TMDb for them at most.
     */
    suspend fun take(candidates: List<TmdbRef>, count: Int, ranked: Boolean, tries: Int, skip: Set<TmdbRef> = emptySet()): List<OutsideCard> {
        val out = ArrayList<OutsideCard>()
        val before = asked
        for (ref in candidates.distinct()) {
            if (out.size >= count || asked - before >= tries || failed) break
            if (ref in skip) continue
            val look = look(ref) ?: continue
            if (!Outside.usable(look.details, ranked)) continue
            val service = CareerPick.serviceOf(look.offers, chosen, rentals) ?: continue
            out += Outside.card(ref, look, service)
        }
        return out
    }
}
