package com.vesper.tv.daily

import com.vesper.tv.ai.Plain
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import com.vesper.tv.services.Whereabouts
import com.vesper.tv.tmdb.FilmRelease
import com.vesper.tv.tmdb.SeriesNext
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The day's Próximamente as kept: the followed series (the library's ids) in the row's order, each with what comes; then
 * [theirs], the titles of the household's services, by day.
 */
data class UpcomingList(val day: Long, val series: List<Pair<UUID, Coming>>, val theirs: List<ComingCard> = emptyList())

/**
 * A title of the household's services in Próximamente (Kodyfin's upcoming.service_entry): its card as a row keeps it and
 * what comes (a film: season 0 and its release's day); [noted] for a film whose service only its Spanish release's note
 * named (JustWatch did not say it, so no JustWatch credit); [listed] for one of Mi lista's, which shows while saved there.
 */
data class ComingCard(val card: OutsideCard, val coming: Coming, val noted: Boolean = false, val listed: Boolean = false)

/** An episode of Trakt's calendar (GET /calendars/my/shows): its show's TMDb id, its numbers and when it airs (Unix seconds). */
data class CalendarShow(val tmdb: Int, val season: Int, val episode: Int, val aired: Long)

/** When a film comes to a service of theirs: the day, the service's key, and whether its release's note alone named it. */
data class FilmComing(val day: Long, val service: String, val noted: Boolean)

/** How a day to come is said: hoy, mañana, el viernes 4 within the week, el 16 de enero, en 2027, or not at all. */
sealed interface ComingDay {
    data object Today : ComingDay
    data object Tomorrow : ComingDay
    data class Weekday(val date: LocalDate) : ComingDay
    data class Date(val date: LocalDate, val withYear: Boolean) : ComingDay
    data class Year(val year: Int) : ComingDay
    data object Unknown : ComingDay
}

/**
 * Próximamente (docs/redesign: InicioProximamente; Kodyfin's kodyfin.upcoming): what comes next of the
 * series the household follows, those in Mi lista and those played in the last [PLAYED_DAYS] days, by
 * TMDb's next episode, else a season it announces, and of the Trakt account's watched shows by its
 * calendar, whose moment says the day in the TV's own time. Then, Jellyfin first, the titles of the
 * household's services the library lacks: the calendar's shows, Mi lista's series, and Mi lista's films
 * coming to a service of theirs in Spain, within [HORIZON_DAYS]. Made once a day by [DailyKeeper] (a
 * request a title), never as Inicio loads. Pure.
 */
object Upcoming {
    /** Cards the row shows. */
    const val SHOWN = 20
    /** Followed: played this lately, or in Mi lista (Kodyfin's). */
    const val PLAYED_DAYS = 60L
    /** Series asked of TMDb in a day, the latest followed first. */
    const val ASKED = 60
    /** A list made this many days ago still shows while today's is not made yet. */
    const val KEEP_DAYS = 3L
    /** Within this many days a day is said whole; further, TMDb's dates are often placeholders: the year alone. */
    const val NEAR_DAYS = 120L
    /** Days ahead a title of the household's services may come (Kodyfin's HORIZON). */
    const val HORIZON_DAYS = 90L
    /** The calendar's shows of theirs asked of TMDb a day for where they are (their looks kept a week with the rows'). */
    const val LOOKUPS = 20
    /** Mi lista's series from elsewhere asked for their next episode a day. */
    const val NEXT_A_DAY = 40
    /** Mi lista's films from elsewhere asked for their release dates a day. */
    const val RELEASES_A_DAY = 40
    /** Trakt's calendar, asked from yesterday (its days are UTC's) for this many days, once a day. */
    const val CALENDAR_DAYS = 31
    /** Days a calendar read serves should Trakt fail meanwhile. */
    const val CALENDAR_KEEP = 2L
    /** TMDb's release types a film comes to a service on: 4 digital and 6 TV (1 premiere, 2 limited, 3 theatrical, 5 physical). */
    val HOME_RELEASES = setOf(4, 6)
    /** What a release's note may call a service besides its own name ("Amazon Prime Video", "Max"). */
    private val NOTE_NAMES = mapOf("prime" to listOf("amazon"), "max" to listOf("max"), "movistar" to listOf("movistar"),
        "rtve" to listOf("rtve"), "rakuten" to listOf("rakuten"), "atresplayer" to listOf("atres"))

    /** TMDb's statuses of a series that goes on, whose next season may be announced. */
    private val GOES_ON = setOf("Returning Series", "In Production", "Planned")
    private const val HEAD = "vesper-upcoming 1"
    /** A line of the services' cards in the kept file. */
    private const val CARD = "card"

    /**
     * What comes next of a series as of [today] (days since 1970): TMDb's next episode, with its day or
     * none yet; else, for a series that goes on, the first season after the last aired that TMDb lists.
     * Nothing for one that ended, a special, or a next episode whose day has passed (TMDb not moved on yet:
     * a date passed says nothing, as Kodyfin's). [aired]: the series' next episode in Trakt's calendar, whose day
     * (the TV's own) wins for the same episode, TMDb's being the network's.
     */
    fun next(found: SeriesNext, today: Long, aired: Coming? = null): Coming? {
        found.next?.let { next ->
            if (next.season <= 0) return null
            val day = aired?.takeIf { it.season == next.season && it.episode == next.episode }?.day ?: dayOf(next.date)
                ?: return Coming(next.season, next.episode, null)
            return if (day >= today) Coming(next.season, next.episode, day) else null
        }
        if (found.status !in GOES_ON) return null
        val last = found.last?.season ?: 0
        val (season, date) = found.seasons.filter { (number, _) -> number > 0 && number > last }.minByOrNull { it.first } ?: return null
        return Coming(season, 1, dayOf(date)?.takeIf { it >= today })
    }

    /** "2027-01-16" as days since 1970; null for none or one unreadable. */
    fun dayOf(date: String): Long? = runCatching { LocalDate.parse(date.trim()).toEpochDay() }.getOrNull()

    /**
     * The row's order: what has a day, the soonest first, then what has none in the order followed (the
     * latest played first); a series in two copies once. At most [SHOWN].
     */
    fun order(found: List<Pair<UUID, Coming>>): List<Pair<UUID, Coming>> =
        found.distinctBy { it.first }.sortedWith(compareBy(nullsLast()) { it.second.day }).take(SHOWN)

    /** Whether [day] comes within [HORIZON_DAYS] of [today], today included. */
    fun soon(day: Long?, today: Long): Boolean = day != null && day - today in 0..HORIZON_DAYS

    /** The services' cards in the row's order: by day, then by name; a title once. */
    fun orderTheirs(cards: List<ComingCard>): List<ComingCard> =
        cards.distinctBy { it.card.ref }.sortedWith(compareBy({ it.coming.day }, { Plain.of(it.card.name) })).take(SHOWN)

    /**
     * Trakt's calendar (GET /calendars/my/shows/{start_date}/{days}) as plain data, by when they air: an entry without its
     * show's TMDb id, its moment or its episode's numbers, or a special (season 0), left out.
     */
    fun calendar(answer: JSONArray?): List<CalendarShow> {
        val list = answer ?: return emptyList()
        return (0 until list.length()).mapNotNull { at ->
            val entry = list.optJSONObject(at) ?: return@mapNotNull null
            val tmdb = entry.optJSONObject("show")?.optJSONObject("ids")?.optInt("tmdb", 0)?.takeIf { it > 0 }
                ?: return@mapNotNull null
            val episode = entry.optJSONObject("episode") ?: return@mapNotNull null
            val season = episode.optInt("season", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val number = episode.optInt("number", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val moment = if (entry.isNull("first_aired")) "" else entry.optString("first_aired").trim()
            val aired = runCatching { Instant.parse(moment).epochSecond }.getOrNull() ?: return@mapNotNull null
            CalendarShow(tmdb, season, number, aired)
        }.sortedWith(compareBy({ it.aired }, { it.tmdb }, { it.season }, { it.episode }))
    }

    /** Each show's first episode from [today] on in the calendar, by its TMDb id, its day in the TV's own time ([zone]). */
    fun nextAired(shows: List<CalendarShow>, today: Long, zone: ZoneId): Map<Int, Coming> {
        val found = LinkedHashMap<Int, Coming>()
        for (shown in shows) {
            if (shown.tmdb in found) continue
            val day = Instant.ofEpochSecond(shown.aired).atZone(zone).toLocalDate().toEpochDay()
            if (day >= today) found[shown.tmdb] = Coming(shown.season, shown.episode, day)
        }
        return found
    }

    /** The calendar as kept in Trakt's folder: the day it was read and its shows. */
    fun writeCalendar(day: Long, shows: List<CalendarShow>): String = JSONObject().put("day", day).put("shows", JSONArray().apply {
        shows.forEach { put(JSONArray().put(it.tmdb).put(it.season).put(it.episode).put(it.aired)) }
    }).toString()

    /** The day a kept calendar was read and its shows; null for none or one unreadable. */
    fun readCalendar(text: String?): Pair<Long, List<CalendarShow>>? {
        val data = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val day = data.optLong("day", -1L).takeIf { it >= 0 } ?: return null
        val list = data.optJSONArray("shows") ?: return null
        return day to (0 until list.length()).mapNotNull { at ->
            val show = list.optJSONArray(at)?.takeIf { it.length() == 4 } ?: return@mapNotNull null
            CalendarShow(show.optInt(0), show.optInt(1), show.optInt(2), show.optLong(3))
                .takeIf { it.tmdb > 0 && it.season > 0 && it.episode > 0 && it.aired > 0 }
        }
    }

    /** The calendar kept, while read at most [CALENDAR_KEEP] days ago: it serves while Trakt fails. */
    fun calendarServes(kept: Pair<Long, List<CalendarShow>>?, today: Long): List<CalendarShow> =
        kept?.takeIf { today - it.first in 0..CALENDAR_KEEP }?.second.orEmpty()

    /** The key of one of [chosen] (the household's services, in Vesper's order) that a release's note names, or null. */
    fun namedService(note: String, chosen: Set<String>): String? {
        val text = Services.plain(note)
        if (text.isEmpty()) return null
        return Services.ALL.firstOrNull { service ->
            service.key in chosen &&
                (listOf(Services.plain(service.name)) + NOTE_NAMES[service.key].orEmpty()).any { it.isNotEmpty() && it in text }
        }?.key
    }

    /**
     * When a film comes to one of the household's services ([chosen]; Kodyfin's film_release): the first Spanish release
     * from [today] on whose note names one of them; else, where one of theirs offers it already ([offered]: JustWatch
     * lists some before they come out), its first digital or TV release from today on. Null for neither.
     */
    fun filmRelease(releases: List<FilmRelease>, today: Long, chosen: Set<String>, offered: String?): FilmComing? {
        val coming = releases.mapNotNull { release -> dayOf(release.date)?.takeIf { it >= today }?.let { it to release } }
            .sortedBy { it.first }
        for ((day, release) in coming) namedService(release.note, chosen)?.let { return FilmComing(day, it, noted = it != offered) }
        val service = offered?.takeIf { it in chosen } ?: return null
        return coming.firstOrNull { (_, release) -> release.type in HOME_RELEASES }?.let { (day, _) -> FilmComing(day, service, noted = false) }
    }

    /** A card of Mi lista's title from elsewhere, from what Mi lista keeps of it: its name, poster and TMDb's facts. */
    fun savedCard(saved: SavedTitle, at: Whereabouts?, service: String): OutsideCard? {
        val poster = saved.poster?.takeIf { it.startsWith("/") } ?: return null
        return OutsideCard(saved.ref, saved.name, saved.date.take(4).toIntOrNull(), poster, at?.backdrop, at?.overview.orEmpty(),
            at?.genres.orEmpty().distinct().take(2), at?.minutes, null, at?.rating, service, rental = false)
    }

    /**
     * The services' cards as Inicio draws them, as the household's services are now: on a service still theirs (a rental
     * only while rentals count), Mi lista's only while saved there ([saved]), the others never once put aside ([notForMe],
     * No me interesa); each with what comes, and whether its service was its release's note's alone.
     */
    fun shown(theirs: List<ComingCard>, chosen: List<Service>, rentals: Boolean, logos: Map<Int, String>, saved: Set<TmdbRef>,
              notForMe: Set<TmdbRef>): List<Title> = theirs.mapNotNull { coming ->
        val ref = coming.card.ref
        val kept = if (coming.listed) ref in saved else ref in saved || ref !in notForMe
        if (!kept) return@mapNotNull null
        val service = chosen.firstOrNull { it.key == coming.card.service }?.takeIf { rentals || !coming.card.rental }
            ?: return@mapNotNull null
        val title = Outside.title(coming.card, service, logos)
        title.copy(coming = coming.coming, elsewhere = title.elsewhere?.copy(noted = coming.noted))
    }

    /** How [day] is said as of [today]. */
    fun spoken(day: Long?, today: Long): ComingDay {
        day ?: return ComingDay.Unknown
        val date = LocalDate.ofEpochDay(day)
        return when (day - today) {
            0L -> ComingDay.Today
            1L -> ComingDay.Tomorrow
            in 2L..6L -> ComingDay.Weekday(date)
            in 7L..NEAR_DAYS -> ComingDay.Date(date, date.year != LocalDate.ofEpochDay(today).year)
            else -> if (day > today) ComingDay.Year(date.year) else ComingDay.Unknown
        }
    }

    /**
     * As kept in the app's files: the day it was made, then a series a line (id, season, episode, day or -), then the
     * services' cards a line each ("card", then the card's JSON with what comes).
     */
    fun write(list: UpcomingList): String = buildString {
        append(HEAD).append(' ').append(list.day).append('\n')
        for ((id, coming) in list.series) {
            append(id).append('\t').append(coming.season).append('\t').append(coming.episode).append('\t')
                .append(coming.day?.toString() ?: "-").append('\n')
        }
        for (theirs in list.theirs) {
            val card = Outside.writeCard(theirs.card).put("season", theirs.coming.season).put("episode", theirs.coming.episode)
                .put("day", theirs.coming.day ?: -1L).put("noted", theirs.noted).put("listed", theirs.listed)
            append(CARD).append('\t').append(card.toString()).append('\n')
        }
    }

    fun read(text: String): UpcomingList? {
        val lines = text.lines()
        val head = lines.firstOrNull() ?: return null
        if (!head.startsWith("$HEAD ")) return null
        val day = head.removePrefix("$HEAD ").trim().toLongOrNull() ?: return null
        val series = lines.drop(1).mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 4) return@mapNotNull null
            val id = runCatching { UUID.fromString(parts[0].trim()) }.getOrNull() ?: return@mapNotNull null
            val season = parts[1].toIntOrNull() ?: return@mapNotNull null
            val episode = parts[2].toIntOrNull() ?: return@mapNotNull null
            id to Coming(season, episode, parts[3].trim().takeIf { it != "-" }?.toLongOrNull())
        }
        val theirs = lines.drop(1).mapNotNull { line ->
            if (!line.startsWith("$CARD\t")) return@mapNotNull null
            val json = runCatching { JSONObject(line.substringAfter('\t')) }.getOrNull() ?: return@mapNotNull null
            val card = Outside.cards(JSONArray().put(json)).firstOrNull() ?: return@mapNotNull null
            val coming = json.optLong("day", -1L).takeIf { it >= 0 } ?: return@mapNotNull null
            ComingCard(card, Coming(json.optInt("season", 0), json.optInt("episode", 0), coming), json.optBoolean("noted"),
                json.optBoolean("listed"))
        }
        return UpcomingList(day, series, theirs)
    }

    /** What Inicio shows today: the list kept, while at most [KEEP_DAYS] old, without the days passed since. */
    fun current(kept: UpcomingList?, today: Long): UpcomingList? {
        kept ?: return null
        if (today - kept.day !in 0..KEEP_DAYS) return null
        return kept.copy(series = kept.series.filter { (_, coming) -> coming.day == null || coming.day >= today },
            theirs = kept.theirs.filter { (it.coming.day ?: -1L) >= today })
    }

    /** The told file's text: today's day, then the series already named under the clock today, one a line. */
    fun writeTold(day: Long, ids: Collection<UUID>): String = buildString {
        append(day).append('\n')
        ids.forEach { append(it).append('\n') }
    }

    /** The series named today, from the told file's text; none when it is of another day. */
    fun readTold(text: String?, today: Long): Set<UUID> {
        val lines = text?.lines() ?: return emptySet()
        if (lines.firstOrNull()?.trim()?.toLongOrNull() != today) return emptySet()
        return lines.drop(1).mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }.toSet()
    }
}
