package com.vesper.tv.live

import androidx.annotation.StringRes
import com.vesper.tv.R
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.Random
import kotlin.math.sqrt

/**
 * Vesper's own channels, made from the household's library to have on in the background (the user's wish, 8 December
 * 2026: «Canales hechos con tu biblioteca»): each airs a kind of title one after another on a timeline made for the day,
 * as a channel does. No spoilers, ever (the user's rule): a channel airs the episodes the household played, which never
 * lie past where they are in a series (all of a series they finished), the films they finished, and of a series they
 * never started its first episode alone, an «estreno» to discover it by. Never more of a series not started, as a day
 * is made ahead and one started meanwhile would have aired past where they got to; and the player passes over an item
 * the household has since begun and left (LibraryKeeper.tuneIn), so a first episode stays a first episode. Nothing of it
 * is ever told to Jellyfin (PlayerArgs.reports).
 */
enum class LibraryKind(val key: String, @StringRes val label: Int, @StringRes val mark: Int, val tone: Int, val genre: Genre) {
    COMEDY("vesper:comedia", R.string.library_comedy, R.string.library_comedy_mark, 3, Genre.COMEDY),
    ANIMATION("vesper:animacion", R.string.library_animation, R.string.library_animation_mark, 5, Genre.CARTOONS),
    ANIME("vesper:anime", R.string.library_anime, R.string.library_anime_mark, 7, Genre.ANIME),
    DOCUMENTARY("vesper:documentales", R.string.library_documentary, R.string.library_documentary_mark, 4, Genre.DOCUMENTARY),
    FILMS("vesper:cine", R.string.library_films, R.string.library_films_mark, 1, Genre.FILM),
    ;

    companion object {
        fun of(key: String): LibraryKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * A series of the library as the channels read it: its genres as Jellyfin names them, whether it is anime, its backdrop
 * and its community rating.
 */
data class LibrarySeries(val id: String, val name: String, val genres: List<String>, val anime: Boolean = false,
                         val art: String? = null, val rating: Float? = null)

/**
 * An episode of the library: one the household played (Jellyfin's Played), or a series' first (season 1, episode 1, the
 * pilots' read); its series, its numbers, its own name and plot, how long it is.
 */
data class PlayedEpisode(val id: String, val series: String, val season: Int?, val number: Int?, val name: String? = null,
                         val plot: String? = null, val seconds: Long)

/** A film the household played to its end, and what they said of it: true for Me gusta or Mi lista, false for No me gusta. */
data class PlayedFilm(val id: String, val name: String, val genres: List<String>, val anime: Boolean = false,
                      val plot: String? = null, val seconds: Long, val art: String? = null, val liked: Boolean? = null,
                      val rating: Float? = null)

/** A title a channel airs, a series or a film: its name and its picture (its backdrop, a programme's picture). */
data class LibraryShow(val id: String, val title: String, val art: String?)

/**
 * An episode or a film a channel may air: Jellyfin's item, its title ([show]), its numbers and its length; [pilot], the
 * first episode of a series the household never started.
 */
data class LibraryItem(val id: String, val show: String, val season: Int? = null, val number: Int? = null,
                       val name: String? = null, val plot: String? = null, val seconds: Long, val pilot: Boolean = false)

/** A channel the library fills: its kind, its titles and what of them it may air. */
data class LibraryChannel(val kind: LibraryKind, val shows: Map<String, LibraryShow>, val items: List<LibraryItem>)

/** The channels as the daily run made them: when ([made], seconds since 1970) and on which local day. */
data class LibraryPool(val made: Long, val day: Long, val channels: List<LibraryChannel>)

/**
 * Which channels the library can make, and what each one airs (pure: the tests run it): a series goes to the first kind
 * that fits it, anime, documentaries, animation or comedy, with every episode the household played, or, never started,
 * its first episode ([MAX_PILOTS] of the best rated, from [PILOT_RATING], none of the family's or the children's); a film
 * they finished and never rated No me gusta to its kind's channel (anime, documentaries, animation; comedy is the
 * series'), and to Cine when they liked it or kept it in Mi lista, with their best-rated others they finished while the
 * liked ones fall short of [FILMS_HOURS]. A channel is made when it can fill a day with few repeats: [MIN_HOURS] of
 * programmes from [MIN_SHOWS] titles at least ([MIN_FILMS] films for Cine).
 */
object LibraryPools {
    const val MIN_HOURS = 30.0
    const val MIN_SHOWS = 3
    const val MIN_FILMS = 10
    const val FILMS_HOURS = 40.0
    /** What a channel keeps at most: a title's items (spread over its seasons), its first episodes, all of it. */
    const val MAX_PER_SHOW = 120
    const val MAX_PILOTS = 120
    const val MAX_ITEMS = 600
    /** A first episode airs from series rated this or more. */
    const val PILOT_RATING = 6.5f
    /** A programme lasts between these: no extras or trailers, nothing endless; a film, from 40 minutes. */
    const val SHORTEST_S = 5 * 60L
    const val SHORTEST_FILM_S = 40 * 60L
    const val LONGEST_S = 4 * 3600L
    /** A plot as the guide's one line shows it, kept short in the file. */
    const val PLOT = 160

    /** The kind of channel a title goes to by its genres, the first that fits; null for none. */
    fun kindOf(genres: List<String>, anime: Boolean): LibraryKind? {
        val names = genres.map { com.vesper.tv.ai.Genres.name(it) }.toSet()
        return when {
            anime || "Anime" in names -> LibraryKind.ANIME
            "Documental" in names -> LibraryKind.DOCUMENTARY
            "Animación" in names -> LibraryKind.ANIMATION
            "Comedia" in names -> LibraryKind.COMEDY
            else -> null
        }
    }

    /**
     * The channels of the day: [episodes] the household played, [pilots] the first episodes of the library's series
     * (season 1, episode 1, the household's own not played), [films] they finished.
     */
    fun build(made: Long, day: Long, series: List<LibrarySeries>, episodes: List<PlayedEpisode>, films: List<PlayedFilm>,
              pilots: List<PlayedEpisode> = emptyList()): LibraryPool {
        val titles = LinkedHashMap<LibraryKind, MutableList<Pair<LibraryShow, List<LibraryItem>>>>()
        val known = series.associateBy { it.id }
        for ((seriesId, played) in episodes.groupBy { it.series }) {
            val show = known[seriesId] ?: continue
            val kind = kindOf(show.genres, show.anime) ?: continue
            val items = played.filter { it.seconds in SHORTEST_S..LONGEST_S }.distinctBy { it.id }
                .sortedWith(compareBy({ it.season ?: 0 }, { it.number ?: 0 }))
                .map { item(it, seriesId, pilot = false) }
            if (items.isNotEmpty()) titles.getOrPut(kind) { ArrayList() } += LibraryShow(seriesId, show.name, show.art) to spread(items, MAX_PER_SHOW)
        }
        // A series never started: its first episode alone, the best rated first, none of the family's
        val started = episodes.map { it.series }.toSet()
        val firsts = pilots.filter { it.series !in started && it.season == 1 && it.number == 1 && it.seconds in SHORTEST_S..LONGEST_S }
            .distinctBy { it.series }
            .mapNotNull { pilot ->
                val show = known[pilot.series] ?: return@mapNotNull null
                val kind = kindOf(show.genres, show.anime) ?: return@mapNotNull null
                val family = show.genres.any { com.vesper.tv.ai.Genres.name(it) == "Familia" }
                if (family || (show.rating ?: 0f) < PILOT_RATING) null else Pilot(pilot, show, kind)
            }
        for ((kind, found) in firsts.groupBy { it.kind }) {
            for (first in found.sortedWith(compareByDescending<Pilot> { it.show.rating ?: 0f }.thenBy { it.show.id }).take(MAX_PILOTS)) {
                titles.getOrPut(kind) { ArrayList() } +=
                    LibraryShow(first.show.id, first.show.name, first.show.art) to listOf(item(first.episode, first.show.id, pilot = true))
            }
        }
        val finished = films.filter { it.liked != false && it.seconds in SHORTEST_FILM_S..LONGEST_S }.distinctBy { it.id }
        for (film in finished) {
            val kind = kindOf(film.genres, film.anime)?.takeIf { it != LibraryKind.COMEDY } ?: continue
            titles.getOrPut(kind) { ArrayList() } += filmTitle(film)
        }
        val cine = finished.filter { it.liked == true }.toMutableList()
        var hours = cine.sumOf { it.seconds } / 3600.0
        for (film in finished.filter { it.liked == null }.sortedByDescending { it.rating ?: 0f }) {
            if (hours >= FILMS_HOURS) break
            cine += film
            hours += film.seconds / 3600.0
        }
        titles[LibraryKind.FILMS] = cine.map(::filmTitle).toMutableList()
        val channels = LibraryKind.entries.mapNotNull { kind ->
            val shows = titles[kind].orEmpty()
            val enough = shows.size >= if (kind == LibraryKind.FILMS) MIN_FILMS else MIN_SHOWS
            val items = capped(shows.map { it.second }, MAX_ITEMS)
            if (!enough || items.sumOf { it.seconds } < MIN_HOURS * 3600) null
            else LibraryChannel(kind, shows.associate { it.first.id to it.first }, items)
        }
        return LibraryPool(made, day, channels)
    }

    private class Pilot(val episode: PlayedEpisode, val show: LibrarySeries, val kind: LibraryKind)

    private fun item(episode: PlayedEpisode, series: String, pilot: Boolean) = LibraryItem(episode.id, series, episode.season,
        episode.number, episode.name?.trim()?.takeIf { it.isNotEmpty() }, short(episode.plot), episode.seconds, pilot)

    private fun filmTitle(film: PlayedFilm) =
        LibraryShow(film.id, film.name, film.art) to listOf(LibraryItem(film.id, film.id, plot = short(film.plot), seconds = film.seconds))

    /** A plot cut at a word within [PLOT] characters, as the guide's one line shows it. */
    fun short(plot: String?): String? {
        val text = plot?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.length <= PLOT) return text
        val cut = text.substring(0, PLOT)
        val word = cut.lastIndexOf(' ')
        return (if (word > PLOT / 2) cut.substring(0, word) else cut).trimEnd(',', ';', ':', ' ', '.') + "…"
    }

    /** [items] thinned to [most], evenly over the list (a long series keeps episodes of every season). */
    fun <T> spread(items: List<T>, most: Int): List<T> {
        if (items.size <= most) return items
        return (0 until most).map { items[(it.toLong() * items.size / most).toInt()] }
    }

    /** The titles' items, each title cut to its share of [most] where they add up to more. */
    private fun capped(lists: List<List<LibraryItem>>, most: Int): List<LibraryItem> {
        val total = lists.sumOf { it.size }
        if (total <= most) return lists.flatten()
        return lists.flatMap { spread(it, maxOf(1, (it.size.toLong() * most / total).toInt())) }
    }
}

/**
 * A library channel's timeline (pure: the tests run it). A broadcast day starts at 6:00, when nobody watches: a day's
 * last programme runs past it, and the next day starts where it ends, so nothing is ever cut. A day is made from the
 * channel's titles, the day and where it starts alone, so the same channel always has the same day: whoever tunes in
 * finds what the guide told, and joins it at the minute it has reached.
 */
object LibrarySchedule {
    const val DAY_STARTS_HOUR = 6

    /** The broadcast day at [at] (local days since 1970): before 6:00, the day before's. */
    fun dayOf(at: Long, zone: ZoneId): Long {
        val local = Instant.ofEpochSecond(at).atZone(zone)
        val date = local.toLocalDate()
        return (if (local.hour < DAY_STARTS_HOUR) date.minusDays(1) else date).toEpochDay()
    }

    /** When broadcast day [day] starts: its 6:00, local. */
    fun startOf(day: Long, zone: ZoneId): Long = LocalDate.ofEpochDay(day).atTime(DAY_STARTS_HOUR, 0).atZone(zone).toEpochSecond()

    /** A day's share of first episodes where what the household has seen can fill the day; more where it cannot. */
    const val PILOT_SHARE = .25

    /**
     * A channel's programmes for broadcast day [day], from [from] until one runs past [until]. What the household has
     * seen fills it, a title never following itself while the channel has others, each title's items in an order
     * shuffled for the day; a first episode of a series they never started takes a programme now and then ([PILOT_SHARE],
     * or what the seen ones cannot fill). Those aired the day before ([recent]) come last, each once before any comes
     * again. [subtitle] says an episode's numbers and name.
     */
    fun day(channel: LibraryChannel, day: Long, from: Long, until: Long, recent: Set<String>,
            subtitle: (LibraryItem) -> String?): List<Programme> {
        if (channel.items.isEmpty() || until <= from) return emptyList()
        val random = Random(seed(channel.kind.key, day))
        val byShow = channel.items.filter { !it.pilot }.groupBy { it.show }
        val shows = byShow.keys.sorted()
        val weights = shows.map { sqrt(byShow.getValue(it).size.toDouble()) }
        val firsts = channel.items.filter { it.pilot }.sortedBy { it.id }
        val seenHours = byShow.values.sumOf { list -> list.sumOf { it.seconds } } / 3600.0
        val share = if (shows.isEmpty()) 1.0 else maxOf(PILOT_SHARE, 1 - seenHours / 24.0)
        fun queued(items: List<LibraryItem>) = ArrayDeque<LibraryItem>().apply {
            val order = items.toMutableList()
            Collections.shuffle(order, random)
            addAll(order.sortedBy { it.id in recent })
        }
        val queues = HashMap<String, ArrayDeque<LibraryItem>>()
        var pilots = ArrayDeque<LibraryItem>()
        val out = ArrayList<Programme>()
        var at = from
        var last: String? = null
        while (at < until) {
            val item = if (firsts.isNotEmpty() && (shows.isEmpty() || random.nextDouble() < share)) {
                if (pilots.isEmpty()) pilots = queued(firsts)
                pilots.removeFirst()
            } else {
                val show = pick(shows, weights, random, last.takeIf { shows.size > 1 })
                val queue = queues.getOrPut(show) { ArrayDeque() }
                if (queue.isEmpty()) queue.addAll(queued(byShow.getValue(show)))
                queue.removeFirst()
            }
            val title = channel.shows[item.show]
            out += Programme(at, at + item.seconds, title?.title ?: "", subtitle(item), item.plot, channel.kind.genre, title?.art,
                item = item.id)
            at += item.seconds
            last = item.show
        }
        return out
    }

    /** A title drawn by its weight (the square root of how many items it has), never [avoid]. */
    private fun pick(shows: List<String>, weights: List<Double>, random: Random, avoid: String?): String {
        val total = shows.indices.sumOf { if (shows[it] == avoid) 0.0 else weights[it] }
        var left = random.nextDouble() * total
        for (index in shows.indices) {
            if (shows[index] == avoid) continue
            left -= weights[index]
            if (left < 0) return shows[index]
        }
        return shows.last { it != avoid }
    }

    private fun seed(key: String, day: Long): Long = (key.hashCode().toLong() shl 32) xor day

    /**
     * What a channel plays at [at] and how far into it (seconds): the programme on then; after one that ended ([ended],
     * its start) the one after it, from its start if it has not begun yet (a file a little shorter than Jellyfin said),
     * else where the clock has reached. Null when nothing is kept for then.
     */
    fun tuneIn(programmes: List<Programme>, at: Long, ended: Long? = null): Pair<Programme, Long>? {
        if (ended != null) {
            val index = programmes.indexOfFirst { it.start == ended }
            val next = if (index >= 0) programmes.getOrNull(index + 1) else null
            if (next != null && at < next.stop) return next to maxOf(0L, at - next.start)
        }
        val on = programmes.firstOrNull { it.start <= at && at < it.stop } ?: return null
        return on to at - on.start
    }
}

/** The library channels' days as they were made, kept so that the guide and the player agree whatever the pool says since. */
class LibraryDays(val days: Map<Long, Map<String, List<Programme>>>) {
    /** A channel's programmes over the days kept, in time order. */
    fun of(key: String): List<Programme> = days.keys.sorted().flatMap { days.getValue(it)[key].orEmpty() }

    override fun equals(other: Any?) = other is LibraryDays && other.days == days
    override fun hashCode() = days.hashCode()

    companion object {
        val NONE = LibraryDays(emptyMap())

        /**
         * The days kept with those the guide and the player need made: the broadcast day at [now] and the next, for each
         * of the pool's channels. A day follows the one before it where that one is kept, else starts at its 6:00; a day
         * once made is kept as it is; days before yesterday's go.
         */
        fun ensure(pool: LibraryPool?, kept: LibraryDays, now: Long, zone: ZoneId, subtitle: (LibraryItem) -> String?): LibraryDays {
            val today = LibrarySchedule.dayOf(now, zone)
            val days = HashMap<Long, MutableMap<String, List<Programme>>>()
            for ((day, channels) in kept.days) if (day >= today - 1) days[day] = HashMap(channels)
            for (channel in pool?.channels.orEmpty()) {
                val key = channel.kind.key
                for (day in today..today + 1) {
                    val made = days.getOrPut(day) { HashMap() }
                    if (key in made) continue
                    val before = days[day - 1]?.get(key).orEmpty()
                    val start = LibrarySchedule.startOf(day, zone)
                    val from = before.lastOrNull()?.stop?.takeIf { it >= start } ?: start
                    made[key] = LibrarySchedule.day(channel, day, from, LibrarySchedule.startOf(day + 1, zone),
                        before.mapNotNull { it.item }.toSet(), subtitle)
                }
            }
            return LibraryDays(days.filterValues { it.isNotEmpty() })
        }
    }
}

/** A library programme's picture (Jellyfin's image route, cut to fill) asked at the size it is drawn. */
object LibraryArt {
    private val WIDTH = Regex("fillWidth=\\d+")
    private val HEIGHT = Regex("fillHeight=\\d+")

    fun sized(url: String, width: Int, height: Int): String =
        url.replace(WIDTH, "fillWidth=$width").replace(HEIGHT, "fillHeight=$height")
}

/** The pool and the days as kept in the app's files: short arrays, as the guide's. */
object LibraryFiles {
    fun writePool(pool: LibraryPool): String = JSONObject().put("made", pool.made).put("day", pool.day)
        .put("channels", JSONArray().apply {
            for (channel in pool.channels) put(JSONObject().put("kind", channel.kind.name)
                .put("shows", JSONObject().apply {
                    for ((id, show) in channel.shows) put(id, JSONArray().put(show.title).put(show.art ?: ""))
                })
                .put("items", JSONArray().apply {
                    for (item in channel.items) put(JSONArray().put(item.id).put(item.show).put(item.season ?: -1)
                        .put(item.number ?: -1).put(item.name ?: "").put(item.plot ?: "").put(item.seconds).put(item.pilot))
                }))
        }).toString()

    /** As [writePool] wrote it; null for anything else. A channel of a kind this Vesper lacks is left out. */
    fun readPool(text: String?): LibraryPool? {
        val json = runCatching { JSONObject(text ?: return null) }.getOrNull() ?: return null
        val array = json.optJSONArray("channels") ?: return null
        val channels = (0 until array.length()).mapNotNull { index ->
            val o = array.optJSONObject(index) ?: return@mapNotNull null
            val kind = LibraryKind.entries.firstOrNull { it.name == o.optString("kind") } ?: return@mapNotNull null
            val shows = LinkedHashMap<String, LibraryShow>()
            o.optJSONObject("shows")?.let { s ->
                for (id in s.keys()) s.optJSONArray(id)?.let { a ->
                    shows[id] = LibraryShow(id, a.optString(0), a.optString(1).ifEmpty { null })
                }
            }
            val list = o.optJSONArray("items") ?: return@mapNotNull null
            val items = (0 until list.length()).mapNotNull { i ->
                val a = list.optJSONArray(i) ?: return@mapNotNull null
                val id = a.optString(0).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                LibraryItem(id, a.optString(1).ifEmpty { id }, a.optInt(2, -1).takeIf { it >= 0 },
                    a.optInt(3, -1).takeIf { it >= 0 }, a.optString(4).ifEmpty { null }, a.optString(5).ifEmpty { null },
                    a.optLong(6), a.optBoolean(7)).takeIf { it.seconds > 0 }
            }
            if (items.isEmpty()) null else LibraryChannel(kind, shows, items)
        }
        return LibraryPool(json.optLong("made"), json.optLong("day"), channels)
    }

    fun writeDays(days: LibraryDays): String = JSONObject().put("days", JSONObject().apply {
        for ((day, channels) in days.days) put(day.toString(), JSONObject().apply {
            for ((key, programmes) in channels) put(key, JSONArray().apply {
                for (p in programmes) put(JSONArray().put(p.start).put(p.stop).put(p.title).put(p.subtitle ?: "")
                    .put(p.plot ?: "").put(p.art ?: "").put(p.item ?: ""))
            })
        })
    }).toString()

    /** As [writeDays] wrote them; nothing for anything else. Each programme's kind is its channel's. */
    fun readDays(text: String?): LibraryDays {
        val json = runCatching { JSONObject(text ?: return LibraryDays.NONE) }.getOrNull() ?: return LibraryDays.NONE
        val days = json.optJSONObject("days") ?: return LibraryDays.NONE
        val out = HashMap<Long, Map<String, List<Programme>>>()
        for (name in days.keys()) {
            val day = name.toLongOrNull() ?: continue
            val channels = days.optJSONObject(name) ?: continue
            val made = HashMap<String, List<Programme>>()
            for (key in channels.keys()) {
                val genre = LibraryKind.of(key)?.genre
                val list = channels.optJSONArray(key) ?: continue
                made[key] = (0 until list.length()).mapNotNull { i ->
                    val a = list.optJSONArray(i) ?: return@mapNotNull null
                    Programme(a.optLong(0), a.optLong(1), a.optString(2), a.optString(3).ifEmpty { null },
                        a.optString(4).ifEmpty { null }, genre, a.optString(5).ifEmpty { null }, item = a.optString(6).ifEmpty { null })
                }.filter { it.stop > it.start && it.item != null }
            }
            out[day] = made
        }
        return LibraryDays(out)
    }
}
