package com.vesper.tv.resumen

import com.vesper.tv.ai.Genres
import com.vesper.tv.ai.Plain
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.round

/**
 * Tu resumen (Kodyfin Wrapped, kodyfin.wrapped; docs/redesign/TuResumen): from the first day of a month the summary of
 * the month before, and in December the year's too (January to November): the hours watched, the films and episodes,
 * the series and the film of the month, the genres, the day of the week watched most and the longest streak, anime
 * against the rest, and a closing card. The daily pass works each out once (resumen/ResumenKeeper.kt), never as
 * Inicio loads, and keeps it in [FILE]; Ajustes › Inicio opens it as a sequence of cards (ui/TuResumen.kt).
 *
 * Where the plays come from, all read only: the play log ([PlayLog]: each play's start and minutes, exact, from the
 * day Vesper took over, and Kodyfin's December brought over), then Jellyfin's played films and episodes, each once at
 * its last play (LastPlayedDate) for its whole runtime, and those in progress at their position. No Trakt. One viewing
 * told by both is one play, the log's kept (its minutes are exact); titles marked watched together (a whole series at
 * once) are marks, not plays. Kept pure for the tests: the keeper passes the items and the plays.
 */
object Resumen {
    const val FILE = "resumen.json"
    const val VERSION = 1
    /** Plays of one title closer than this (seconds) are one viewing. */
    const val SAME_VIEWING = 4 * 3600L
    /** Titles marked watched within these seconds of each other are marks, not plays: two watched end a runtime apart. */
    const val MARKED_TOGETHER = 90L
    /** Of a runtime the log saw watched: the title counts as watched. */
    const val COMPLETE = .7
    /** A period with less watched (minutes) has no summary. */
    const val LEAST_MINUTES = 60.0
    const val GENRES = 4
    /** Titles beyond the series and the film of the month sent to Gemini, the most watched. */
    const val OTHERS = 8
    /** Titles kept, the most watched first: the top 5 and the cards' pictures. */
    const val TITLES = 30
    const val AI_TRIES = 3
    /** Seconds before another try of the lines. */
    const val AI_RETRY = 20 * 3600L

    const val HOURS = "hours"
    const val TOP = "top"
    const val FAVOURITES = "favourites"
    const val GENRES_CARD = "genres"
    const val DAYS = "days"
    const val ANIME = "anime"
    const val CLOSING = "closing"
    /** The cards in order (Kodyfin's CARDS less those Vesper has no data for yet). */
    val CARDS = listOf(HOURS, TOP, FAVOURITES, GENRES_CARD, DAYS, ANIME, CLOSING)

    const val PENDING = "pending"
    const val OK = "ok"
    const val FAILED = "failed"
    const val OFF = "off"

    enum class PeriodKind { MONTH, YEAR }

    /** A month, or a year from January to November; [end] excluded. */
    data class Period(val kind: PeriodKind, val start: LocalDate, val end: LocalDate) {
        /** "2026-11" for a month, "2026" for a year. */
        val key: String get() = if (kind == PeriodKind.YEAR) "%04d".format(Locale.ROOT, start.year)
            else "%04d-%02d".format(Locale.ROOT, start.year, start.monthValue)
    }

    /** A film or an episode as Jellyfin lists it, with the household's data on it. Times in epoch seconds. */
    data class Watched(
        val id: UUID,
        val episode: Boolean,
        val name: String,
        val year: Int? = null,
        val genres: List<String> = emptyList(),
        val runtime: Double = 0.0,
        /** A film's TMDb id: its copies in other libraries share it. */
        val tmdb: String? = null,
        val seriesId: UUID? = null,
        val seriesName: String? = null,
        val season: Int? = null,
        val number: Int? = null,
        val played: Boolean = false,
        val lastPlayed: Long? = null,
        val position: Double = 0.0,
        val favourite: Boolean = false,
        val likes: Boolean? = null,
        val rating: Double = 0.0,
    )

    /** A series of the episodes played. */
    data class Show(
        val id: UUID,
        val name: String,
        val year: Int? = null,
        val genres: List<String> = emptyList(),
        val tmdb: String? = null,
        val favourite: Boolean = false,
        val likes: Boolean? = null,
        val rating: Double = 0.0,
    )

    enum class Source { LOG, JELLYFIN }

    /** What a play belongs to: a film, or an episode's series. */
    data class Title(val key: String, val series: Boolean, val id: UUID, val name: String, val year: Int?, val genres: List<String>,
                     val anime: Boolean, val loved: Boolean, val liked: Boolean?, val rating: Double)

    /** One viewing: [key] names the film or episode (the same for its copies), [at] when it began or was last played. */
    data class Play(val key: String, val title: Title, val at: Long, val minutes: Double, val complete: Boolean, val source: Source,
                    val runtime: Double = 0.0, val until: Long = at)

    // ----- the periods ------------------------------------------------------------------------------------------

    /** The summaries offered on [today]: the month before; in December the year first, January to November. */
    fun offered(today: LocalDate): List<Period> {
        val first = today.withDayOfMonth(1)
        val month = Period(PeriodKind.MONTH, first.minusMonths(1), first)
        return if (today.monthValue == 12) listOf(Period(PeriodKind.YEAR, LocalDate.of(today.year, 1, 1), first), month) else listOf(month)
    }

    fun epochOf(day: LocalDate, zone: ZoneId): Long = day.atStartOfDay(zone).toEpochSecond()

    // ----- the plays --------------------------------------------------------------------------------------------

    private fun isAnime(raw: List<String>) = raw.any { Genres.name(it) == "Anime" }

    fun titleOf(item: Watched, series: Map<UUID, Show>, anime: Set<UUID>): Title {
        if (!item.episode) {
            return Title(item.tmdb?.let { "movie:tmdb:$it" } ?: "jf:${item.id}", false, item.id, item.name, item.year,
                Genres.distinct(item.genres, 3), item.id in anime || isAnime(item.genres), item.favourite, item.likes, item.rating)
        }
        val show = item.seriesId?.let(series::get)
        val raw = show?.genres?.takeIf { it.isNotEmpty() } ?: item.genres
        val id = item.seriesId ?: item.id
        return Title(show?.tmdb?.let { "show:tmdb:$it" } ?: "jf:$id", true, id, item.seriesName ?: show?.name.orEmpty(), show?.year,
            Genres.distinct(raw, 3), id in anime || isAnime(raw), show?.favourite == true, show?.likes, show?.rating ?: 0.0)
    }

    /** The names a film or an episode goes by: by TMDb (the same for its copies), and its Jellyfin id last. */
    private fun keysOf(item: Watched, series: Map<UUID, Show>): List<String> {
        if (!item.episode) return listOfNotNull(item.tmdb?.let { "movie:tmdb:$it" }, "jf:${item.id}")
        val show = item.seriesId?.let(series::get)?.tmdb?.let { "show:tmdb:$it" } ?: item.seriesId?.let { "show:jf:$it" }
        val numbered = if (show != null && item.season != null && item.number != null) "$show:${item.season}:${item.number}" else null
        return listOfNotNull(numbered, "jf:${item.id}")
    }

    /**
     * The plays from [start] to before [end] (epoch seconds), one per viewing, oldest first. [played]: Jellyfin's
     * played films and episodes; [inProgress]: begun and not finished; [series]: those episodes' series; [logged]:
     * the log's plays, each with the item it names (null: the library no longer has it); [anime]: the ids of the
     * films and series that are anime.
     */
    fun playsOf(start: Long, end: Long, played: List<Watched> = emptyList(), inProgress: List<Watched> = emptyList(),
                series: Map<UUID, Show> = emptyMap(), logged: List<Pair<LoggedPlay, Watched?>> = emptyList(),
                anime: Set<UUID> = emptySet()): List<Play> {
        val found = ArrayList<Play>()
        val byKey = HashMap<String, String>()
        fun add(item: Watched, at: Long?, minutes: Double, complete: Boolean, source: Source, until: Long? = null) {
            if (at == null) return
            val keys = keysOf(item, series)
            // A copy with fewer ids meets the others through one they share
            val key = keys.firstNotNullOfOrNull { byKey[it] } ?: keys.first()
            keys.forEach { byKey.putIfAbsent(it, key) }
            found += Play(key, titleOf(item, series, anime), at, max(0.0, minutes), complete, source, item.runtime, until ?: at)
        }
        for ((entry, item) in logged) {
            if (item != null) add(item, entry.start, entry.minutes, item.runtime > 0 && entry.minutes >= COMPLETE * item.runtime,
                Source.LOG, entry.stop)
        }
        for (item in played) add(item, item.lastPlayed, item.runtime, true, Source.JELLYFIN)
        for (item in inProgress) if (!item.played) add(item, item.lastPlayed, item.position, false, Source.JELLYFIN)
        return merged(unmarked(found)).filter { it.at in start until end }.sortedBy { it.at }
    }

    /**
     * The plays less the titles marked watched together: Jellyfin's dates of two or more titles within
     * [MARKED_TOGETHER] of each other. The log's plays are always plays.
     */
    private fun unmarked(plays: List<Play>): List<Play> {
        val told = plays.indices.filter { plays[it].source != Source.LOG }.sortedBy { plays[it].at }
        val marks = HashSet<Int>()
        var run = ArrayList<Int>()
        for (index in told + -1) {
            if (run.isNotEmpty() && (index < 0 || plays[index].at - plays[run.last()].at > MARKED_TOGETHER)) {
                if (run.mapTo(HashSet()) { plays[it].key }.size > 1) marks += run
                run = ArrayList()
            }
            if (index >= 0) run += index
        }
        return plays.filterIndexed { index, _ -> index !in marks }
    }

    /**
     * One play per viewing: plays of a title less than [SAME_VIEWING] apart (from a logged play's end too) are one,
     * the log's kept, and whole when any of them was. Two sittings of one viewing in the log (the app left between
     * them) add up, as each counted its own minutes (Kodyfin kept the first alone).
     */
    private fun merged(plays: List<Play>): List<Play> {
        val kept = LinkedHashMap<String, MutableList<Play>>()
        for (play in plays.sortedWith(compareBy({ it.source.ordinal }, { it.at }))) {
            val viewings = kept.getOrPut(play.key) { ArrayList() }
            val twin = viewings.indexOfFirst { play.at < it.until + SAME_VIEWING && it.at < play.until + SAME_VIEWING }
            if (twin < 0) {
                viewings += play
                continue
            }
            val other = viewings[twin]
            viewings[twin] = if (play.source == Source.LOG && other.source == Source.LOG) {
                val minutes = other.minutes + play.minutes
                other.copy(minutes = minutes, until = max(other.until, play.until),
                    complete = other.complete || play.complete || (play.runtime > 0 && minutes >= COMPLETE * play.runtime))
            } else if (play.complete && !other.complete) other.copy(complete = true) else other
        }
        return kept.values.flatten()
    }

    // ----- the summary ------------------------------------------------------------------------------------------

    data class Brief(val id: UUID, val name: String, val year: Int?, val series: Boolean, val genres: List<String>, val anime: Boolean)
    data class Ranked(val brief: Brief, val minutes: Int, val plays: Int, val episodes: Int)
    data class GenreShare(val name: String, val share: Int)
    data class TopSeries(val brief: Brief, val episodes: Int, val hours: Int, val minutes: Int)
    /** [why]: "again" (watched more than once), "loved", "liked" or "". */
    data class TopFilm(val brief: Brief, val plays: Int, val why: String)
    /** How Gemini's lines went: [PENDING], [OK], [FAILED] or [OFF]; [retry]: not before (epoch seconds). */
    data class AiState(val state: String = PENDING, val tries: Int = 0, val retry: Long = 0L, val error: String? = null)

    data class Summary(
        val kind: PeriodKind,
        val key: String,
        val start: LocalDate,
        val end: LocalDate,
        val minutes: Int,
        val hours: Int,
        val films: Int,
        val episodes: Int,
        val series: Int,
        /** Minutes by weekday, Monday first. */
        val days: List<Int>,
        val weekday: Int,
        val weekdayShare: Int,
        val streak: Int,
        val streakFrom: LocalDate?,
        val streakTo: LocalDate?,
        val activeDays: Int,
        val animeShare: Int,
        val genres: List<GenreShare>,
        val others: List<Brief>,
        val titles: List<Ranked>,
        val genreTitle: UUID?,
        val animeTitle: UUID?,
        val topSeries: TopSeries?,
        val topFilm: TopFilm?,
        val texts: Map<String, String> = emptyMap(),
        val ai: AiState = AiState(),
    ) {
        val period get() = Period(kind, start, end)
        /** The period's days: "en 19 de los 30 días". */
        val periodDays get() = ChronoUnit.DAYS.between(start, end).toInt()
    }

    private fun share(part: Double, whole: Double): Int = if (whole > 0) round(100.0 * part / whole).toInt() else 0

    /** (length, first, last) of the longest run of days in a row, the latest of equal ones. */
    private fun streak(days: Collection<LocalDate>): Triple<Int, LocalDate?, LocalDate?> {
        var best = Triple<Int, LocalDate?, LocalDate?>(0, null, null)
        var run: Triple<Int, LocalDate, LocalDate>? = null
        for (day in days.sorted()) {
            run = if (run != null && run.third.plusDays(1) == day) Triple(run.first + 1, run.second, day) else Triple(1, day, day)
            if (run.first >= best.first) best = run
        }
        return best
    }

    private fun brief(title: Title) = Brief(title.id, title.name, title.year, title.series, title.genres, title.anime)

    private class Tally(val title: Title) {
        var minutes = 0.0
        var plays = 0
        val episodes = HashSet<String>()
        var last = 0L
    }

    /** The summary of a period's plays ([playsOf]), or null when too little was watched; days in [zone]. */
    fun summarize(plays: List<Play>, period: Period, zone: ZoneId): Summary? {
        val minutes = plays.sumOf { it.minutes }
        val whole = plays.filter { it.complete }
        if (minutes < LEAST_MINUTES || whole.isEmpty()) return null
        val films = whole.filter { !it.title.series }.mapTo(HashSet()) { it.key }.size
        val episodes = whole.filter { it.title.series }.mapTo(HashSet()) { it.key }.size
        val shows = whole.filter { it.title.series }.mapTo(HashSet()) { it.title.key }.size
        val byTitle = LinkedHashMap<String, Tally>()
        for (play in plays) {
            val tally = byTitle.getOrPut(play.title.key) { Tally(play.title) }
            tally.minutes += play.minutes
            tally.last = max(tally.last, play.at)
            if (play.complete) {
                tally.plays++
                tally.episodes += play.key
            }
        }
        val topSeries = byTitle.values.filter { it.title.series && it.plays > 0 }
            .maxWithOrNull(compareBy<Tally>({ it.minutes }, { it.episodes.size }, { it.last }))
        val topFilm = byTitle.values.filter { !it.title.series && it.plays > 0 }
            .maxWithOrNull(compareBy<Tally>({ it.plays }, { it.title.loved }, { it.title.liked == true }, { it.title.liked != false },
                { it.title.rating }, { it.minutes }, { it.last }))
        val genreMinutes = LinkedHashMap<String, Double>()
        for (play in plays) for (name in play.title.genres) {
            genreMinutes[name] = (genreMinutes[name] ?: 0.0) + play.minutes / play.title.genres.size
        }
        val topGenres = genreMinutes.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(GENRES)
        val days = DoubleArray(7)
        val dates = HashSet<LocalDate>()
        for (play in plays) {
            val day = Instant.ofEpochSecond(play.at).atZone(zone).toLocalDate()
            days[day.dayOfWeek.value - 1] += play.minutes
            dates += day
        }
        val weekday = (0 until 7).maxWithOrNull(compareBy({ days[it] }, { -it }))!!
        val (streak, streakFrom, streakTo) = streak(dates)
        val anime = plays.filter { it.title.anime }.sumOf { it.minutes }
        val ranked = byTitle.values.sortedWith(compareBy({ -it.minutes }, { -it.last }, { it.title.name }))
        val taken = listOfNotNull(topSeries, topFilm).mapTo(HashSet()) { it.title.key }
        val topGenre = topGenres.firstOrNull()?.key
        return Summary(
            kind = period.kind, key = period.key, start = period.start, end = period.end,
            minutes = round(minutes).toInt(), hours = max(1, round(minutes / 60.0).toInt()),
            films = films, episodes = episodes, series = shows,
            days = days.map { round(it).toInt() }, weekday = weekday, weekdayShare = share(days[weekday], minutes),
            streak = streak, streakFrom = streakFrom, streakTo = streakTo, activeDays = dates.size,
            animeShare = share(anime, minutes),
            genres = topGenres.map { GenreShare(it.key, share(it.value, minutes)) },
            others = ranked.filter { it.title.key !in taken }.take(OTHERS).map { brief(it.title) },
            titles = ranked.take(TITLES).map { Ranked(brief(it.title), round(it.minutes).toInt(), it.plays, it.episodes.size) },
            genreTitle = ranked.firstOrNull { topGenre != null && topGenre in it.title.genres }?.title?.id,
            animeTitle = ranked.firstOrNull { it.title.anime }?.title?.id,
            topSeries = topSeries?.let { TopSeries(brief(it.title), it.episodes.size, round(it.minutes / 60.0).toInt(), round(it.minutes).toInt()) },
            topFilm = topFilm?.let {
                val why = when {
                    it.plays > 1 -> "again"
                    it.title.loved -> "loved"
                    it.title.liked == true -> "liked"
                    else -> ""
                }
                TopFilm(brief(it.title), it.plays, why)
            },
        )
    }

    /** The cards a summary shows, in order: one with nothing to show is left out (no anime watched, one title alone). */
    fun cards(summary: Summary): List<String> = CARDS.filter { card ->
        when (card) {
            TOP -> summary.titles.size >= 2
            FAVOURITES -> summary.topSeries != null || summary.topFilm != null
            GENRES_CARD -> summary.genres.isNotEmpty()
            ANIME -> summary.animeShare > 0
            else -> true
        }
    }

    // ----- the record ---------------------------------------------------------------------------------------------

    /** The summaries worked out by their key (null: too little watched then), and those Inicio has told of. */
    data class Record(val summaries: Map<String, Summary?> = emptyMap(), val noticed: Set<String> = emptySet())

    /** The summaries to show on [today], the year's first. */
    fun ready(record: Record, today: LocalDate): List<Summary> = offered(today).mapNotNull { record.summaries[it.key] }

    /** The periods offered on [today] with no summary worked out yet. */
    fun missing(record: Record, today: LocalDate): List<Period> = offered(today).filter { it.key !in record.summaries }

    /** The record without the summaries no longer offered (their notices too). */
    fun keepOffered(record: Record, today: LocalDate): Record {
        val keys = offered(today).mapTo(HashSet()) { it.key }
        return Record(record.summaries.filterKeys { it in keys }, record.noticed.filterTo(HashSet()) { it in keys })
    }

    /** Whether a summary's lines should be asked for at [now] (epoch seconds). */
    fun aiDue(summary: Summary, now: Long): Boolean =
        summary.ai.state == PENDING && summary.ai.tries < AI_TRIES && now >= summary.ai.retry

    /**
     * How a summary's request went at [now]: its lines ([texts]), or another try [AI_RETRY] later, up to [AI_TRIES];
     * with no key the cards keep their own words.
     */
    fun settleAi(summary: Summary, now: Long, texts: Map<String, String>? = null, error: String? = null, on: Boolean = true): Summary {
        if (!on) return summary.copy(ai = summary.ai.copy(state = OFF))
        val tries = summary.ai.tries + 1
        if (texts != null) return summary.copy(texts = texts, ai = AiState(OK, tries))
        return summary.copy(ai = if (tries >= AI_TRIES) AiState(FAILED, tries, 0L, error) else AiState(PENDING, tries, now + AI_RETRY, error))
    }

    // ----- the file -------------------------------------------------------------------------------------------------

    private fun briefJson(brief: Brief) = JSONObject().put("id", brief.id.toString()).put("name", brief.name)
        .put("year", brief.year ?: JSONObject.NULL).put("series", brief.series).put("genres", JSONArray(brief.genres))
        .put("anime", brief.anime)

    private fun briefOf(json: JSONObject) = Brief(UUID.fromString(json.getString("id")), json.getString("name"),
        if (json.isNull("year")) null else json.getInt("year"), json.getBoolean("series"), strings(json.getJSONArray("genres")),
        json.getBoolean("anime"))

    private fun strings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }

    private fun summaryJson(summary: Summary): JSONObject = JSONObject()
        .put("kind", summary.kind.name).put("key", summary.key).put("start", summary.start.toString()).put("end", summary.end.toString())
        .put("minutes", summary.minutes).put("hours", summary.hours).put("films", summary.films).put("episodes", summary.episodes)
        .put("series", summary.series).put("days", JSONArray(summary.days)).put("weekday", summary.weekday)
        .put("weekdayShare", summary.weekdayShare).put("streak", summary.streak)
        .put("streakFrom", summary.streakFrom?.toString() ?: "").put("streakTo", summary.streakTo?.toString() ?: "")
        .put("activeDays", summary.activeDays).put("animeShare", summary.animeShare)
        .put("genres", JSONArray(summary.genres.map { JSONObject().put("name", it.name).put("share", it.share) }))
        .put("others", JSONArray(summary.others.map(::briefJson)))
        .put("titles", JSONArray(summary.titles.map {
            briefJson(it.brief).put("minutes", it.minutes).put("plays", it.plays).put("watched", it.episodes)
        }))
        .put("genreTitle", summary.genreTitle?.toString() ?: "").put("animeTitle", summary.animeTitle?.toString() ?: "")
        .put("topSeries", summary.topSeries?.let {
            briefJson(it.brief).put("watched", it.episodes).put("hours", it.hours).put("minutes", it.minutes)
        } ?: JSONObject.NULL)
        .put("topFilm", summary.topFilm?.let { briefJson(it.brief).put("plays", it.plays).put("why", it.why) } ?: JSONObject.NULL)
        .put("texts", JSONObject(summary.texts as Map<*, *>))
        .put("ai", JSONObject().put("state", summary.ai.state).put("tries", summary.ai.tries).put("retry", summary.ai.retry)
            .put("error", summary.ai.error ?: ""))

    private fun summaryOf(json: JSONObject): Summary {
        fun date(name: String) = json.optString(name).takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
        fun id(name: String) = json.optString(name).takeIf { it.isNotEmpty() }?.let(UUID::fromString)
        val days = json.getJSONArray("days")
        val texts = json.optJSONObject("texts")
        val ai = json.optJSONObject("ai")
        return Summary(
            kind = PeriodKind.valueOf(json.getString("kind")), key = json.getString("key"),
            start = LocalDate.parse(json.getString("start")), end = LocalDate.parse(json.getString("end")),
            minutes = json.getInt("minutes"), hours = json.getInt("hours"), films = json.getInt("films"),
            episodes = json.getInt("episodes"), series = json.getInt("series"), days = (0 until days.length()).map { days.getInt(it) },
            weekday = json.getInt("weekday"), weekdayShare = json.getInt("weekdayShare"), streak = json.getInt("streak"),
            streakFrom = date("streakFrom"), streakTo = date("streakTo"), activeDays = json.getInt("activeDays"),
            animeShare = json.getInt("animeShare"),
            genres = json.getJSONArray("genres").let { array ->
                (0 until array.length()).map { array.getJSONObject(it).let { g -> GenreShare(g.getString("name"), g.getInt("share")) } }
            },
            others = json.getJSONArray("others").let { array -> (0 until array.length()).map { briefOf(array.getJSONObject(it)) } },
            titles = json.getJSONArray("titles").let { array ->
                (0 until array.length()).map { index ->
                    array.getJSONObject(index).let { Ranked(briefOf(it), it.getInt("minutes"), it.getInt("plays"), it.getInt("watched")) }
                }
            },
            genreTitle = id("genreTitle"), animeTitle = id("animeTitle"),
            topSeries = json.optJSONObject("topSeries")?.let { TopSeries(briefOf(it), it.getInt("watched"), it.getInt("hours"), it.getInt("minutes")) },
            topFilm = json.optJSONObject("topFilm")?.let { TopFilm(briefOf(it), it.getInt("plays"), it.getString("why")) },
            texts = texts?.keys()?.asSequence()?.associateWith { texts.getString(it) }.orEmpty(),
            ai = AiState(ai?.optString("state", PENDING) ?: PENDING, ai?.optInt("tries") ?: 0, ai?.optLong("retry") ?: 0L,
                ai?.optString("error")?.takeIf { it.isNotEmpty() }),
        )
    }

    fun write(record: Record): String {
        val summaries = JSONObject()
        for ((key, summary) in record.summaries) summaries.put(key, summary?.let(::summaryJson) ?: JSONObject().put("empty", true))
        return JSONObject().put("version", VERSION).put("summaries", summaries).put("noticed", JSONArray(record.noticed.sorted())).toString()
    }

    /** The record of [text]; a fresh one when there is none, it cannot be read or it is of another version. */
    fun read(text: String?): Record = try {
        val json = JSONObject(text ?: "")
        if (json.optInt("version") != VERSION) Record() else {
            val stored = json.getJSONObject("summaries")
            val summaries = LinkedHashMap<String, Summary?>()
            for (key in stored.keys()) {
                val entry = stored.getJSONObject(key)
                summaries[key] = if (entry.optBoolean("empty")) null else summaryOf(entry)
            }
            val noticed = json.optJSONArray("noticed")?.let(::strings).orEmpty().toSet()
            Record(summaries, noticed)
        }
    } catch (e: Exception) {
        Record()
    }

    /** "Shōgun" -> "shogun": how titles and genres are compared (the AI's checks). */
    fun plain(text: String): String = Plain.of(text)
}
