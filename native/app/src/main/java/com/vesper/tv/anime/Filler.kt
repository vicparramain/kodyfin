package com.vesper.tv.anime

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Filler and recap episodes of the anime the household follows (Kodyfin's kodyfin.filler, Kodyfin's spec, Filler and
 * recap episodes): MyAnimeList's own per-episode flags, which its community keeps, read through Jikan, matched to the
 * server's episodes; and the next episode past them, for Saltar episodios de relleno. Pure, for the tests: the daily
 * work's requests are [FillerKeeper]'s.
 *
 * - Jikan (api.jikan.moe/v4, unofficial, read-only): /anime/{id}/episodes, 100 episodes a page, each with its number,
 *   air date and MyAnimeList's filler and recap flags. Its limits are 3 requests a second and 60 a minute, and it keeps
 *   every answer 24 h itself; Vesper asks a page every [FillerKeeper]'s pause (1.5 s) at most, in the idle daily work,
 *   only for the series the household follows, and keeps each entry's list a month (a show still airing, three days).
 * - Which MyAnimeList entries: those of Fribb's map for the series' TVDb and TMDb ids ([AnimeMap]), specials left out.
 * - The match is exact or nothing, as a wrong "Relleno" is worse than none ([match]).
 * - Runs: the stretches of marked episodes in the series' order, each with the episode before it and the first after it
 *   that is not marked. Saltar episodios de relleno skips a run only when the viewer comes to it from the episode before
 *   it, never one entered by hand.
 */
object Filler {
    private const val JIKAN = "https://api.jikan.moe/v4/anime/%d/episodes?page=%d"
    /** 2,000 episodes: a longer list stops there, and nothing past it is marked. */
    const val MOST_PAGES = 20
    /** Jikan pages a daily run asks at most; the rest wait for the next run. */
    const val MOST_REQUESTS = 150
    /** Two episodes that aired this close are the same one (time zones, late-night slots). */
    private const val DAYS = 2L
    const val KEEP_FOUND = 30 * 86_400L
    const val KEEP_AIRING = 3 * 86_400L
    const val KEEP_NONE = 7 * 86_400L
    const val KEEP_FAILED = 3_600L
    /** An entry whose last episode aired this recently is still airing. */
    private const val AIRING_DAYS = 45L
    const val VERSION = 1

    enum class State { FOUND, NONE, FAILED, LIMITED }

    /** A mark: a filler episode, or a recap (a whole episode of clips, not the recap segment Saltar resumen jumps). */
    enum class Mark { FILLER, RECAP }

    /** One episode of a Jikan page: its number, air date, and MyAnimeList's flags. */
    data class JikanEpisode(val number: Int, val aired: LocalDate?, val filler: Boolean, val recap: Boolean)

    /**
     * What is kept of one MyAnimeList entry: its state, when it was asked (epoch seconds), and when found the air date of
     * each episode by number (aired[n - 1], null where unknown), the numbers flagged filler and recap, whether it still
     * airs (its last episode in 45 days), and when a later look failed ([checked]: the list found before stays).
     */
    data class Entry(
        val state: State,
        val at: Long,
        val aired: List<LocalDate?>? = null,
        val filler: Set<Int> = emptySet(),
        val recap: Set<Int> = emptySet(),
        val airing: Boolean = false,
        val checked: Long? = null,
    )

    /** One of the server's episodes as the match reads it. */
    data class ServerEpisode(val id: UUID, val season: Int?, val number: Int?, val premiere: LocalDate?)

    /**
     * A stretch of marked episodes in the series' order: their ids, the episode before them (null at the start), the
     * first after them not marked (null at the end), the first's and the last's season and number, and whether all are
     * recaps.
     */
    data class Run(
        val ids: List<UUID>,
        val before: UUID?,
        val after: UUID?,
        val first: Pair<Int, Int>,
        val last: Pair<Int, Int>,
        val recap: Boolean,
    )

    /** A series' marks by episode id, and its runs. */
    data class SeriesMarks(val marks: Map<UUID, Mark>, val runs: List<Run>)

    fun jikanUrl(mal: Int, page: Int): String = JIKAN.format(mal, page)

    /** "2021-03-03T00:00:00+00:00" (Jikan) or the server's date as a day, else null. */
    fun dayOf(stamp: String?): LocalDate? {
        val text = stamp ?: return null
        if (text.length < 10) return null
        return runCatching { LocalDate.parse(text.substring(0, 10)) }.getOrNull()
    }

    /** One page of /anime/{id}/episodes: its episodes (what is not one is left out), and whether another page follows. */
    fun readPage(data: JSONObject?): Pair<List<JikanEpisode>, Boolean> {
        val episodes = ArrayList<JikanEpisode>()
        val list = data?.optJSONArray("data")
        for (index in 0 until (list?.length() ?: 0)) {
            val episode = list?.optJSONObject(index) ?: continue
            val number = (episode.opt("mal_id") as? Number)?.takeIf { it is Int || it is Long }?.toInt() ?: continue
            if (number < 1) continue
            val aired = if (episode.isNull("aired")) null else dayOf(episode.optString("aired"))
            episodes += JikanEpisode(number, aired, episode.opt("filler") == true, episode.opt("recap") == true)
        }
        val more = data?.optJSONObject("pagination")?.optBoolean("has_next_page") == true
        return episodes to more
    }

    /** The entry kept for an answer: a found list's dates and flags, or a state alone. */
    fun entryOf(state: State, now: Long, episodes: List<JikanEpisode> = emptyList()): Entry {
        if (state != State.FOUND) return Entry(state, now)
        val last = episodes.maxOfOrNull { it.number } ?: 0
        val aired = MutableList<LocalDate?>(last) { null }
        for (episode in episodes) aired[episode.number - 1] = episode.aired
        val newest = aired.filterNotNull().maxOrNull()
        val today = Instant.ofEpochSecond(now).atZone(ZoneOffset.UTC).toLocalDate()
        return Entry(State.FOUND, now, aired,
            filler = episodes.filter { it.filler }.map { it.number }.toSortedSet(),
            recap = episodes.filter { it.recap }.map { it.number }.toSortedSet(),
            airing = newest != null && ChronoUnit.DAYS.between(newest, today) <= AIRING_DAYS)
    }

    /**
     * One MyAnimeList entry's episodes from Jikan, page after page: its entry, and the requests made. [pace] is called
     * before each request (Jikan's pace and the daily work's pause; true stops). The entry is null when pace stopped it
     * or the [budget] of requests ran out before the list's end: a list cut short is never kept. A 404 or an empty list
     * is none; a 429 limited (the run stops asking); anything else that fails, failed. A list longer than [MOST_PAGES]
     * pages keeps its first ones. [get] answers the status and the body read as JSON (null when it is not), and throws
     * when Jikan cannot be reached.
     */
    suspend fun fetch(mal: Int, get: suspend (String) -> Pair<Int, JSONObject?>, pace: suspend () -> Boolean,
                      budget: Int, now: Long): Pair<Entry?, Int> {
        val episodes = ArrayList<JikanEpisode>()
        var requests = 0
        var page = 1
        while (true) {
            if (pace()) return null to requests
            val (status, data) = try {
                get(jikanUrl(mal, page))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                return entryOf(State.FAILED, now) to requests + 1
            }
            requests++
            when {
                status == 404 -> return entryOf(State.NONE, now) to requests
                status == 429 -> return entryOf(State.LIMITED, now) to requests
                status != 200 || data == null -> return entryOf(State.FAILED, now) to requests
            }
            val (found, more) = readPage(data)
            episodes += found
            if (!more || page >= MOST_PAGES) break
            if (requests >= budget) return null to requests
            page++
        }
        if (episodes.isEmpty()) return entryOf(State.NONE, now) to requests
        return entryOf(State.FOUND, now, episodes) to requests
    }

    /** Whether Jikan should be asked about an entry now: found for a month (airing, three days), none a week, else an hour. */
    fun due(entry: Entry?, now: Long): Boolean {
        entry ?: return true
        val checked = entry.checked ?: entry.at
        val keep = when (entry.state) {
            // Found before, failed since: tried again an hour on
            State.FOUND -> if (entry.checked != null) KEEP_FAILED else if (entry.airing) KEEP_AIRING else KEEP_FOUND
            State.NONE -> KEEP_NONE
            else -> KEEP_FAILED
        }
        return now - checked >= keep
    }

    /** What the cache keeps after an answer: a failure keeps the list found before, so the marks stay. */
    fun kept(old: Entry?, entry: Entry): Entry =
        if ((entry.state == State.FAILED || entry.state == State.LIMITED) && old?.aired != null) old.copy(checked = entry.at)
        else entry

    // ----- matching -----------------------------------------------------------------------------------------------

    private fun byDay(entry: Entry): Map<LocalDate, List<Int>> {
        val days = HashMap<LocalDate, MutableList<Int>>()
        entry.aired.orEmpty().forEachIndexed { index, aired -> if (aired != null) days.getOrPut(aired) { ArrayList(1) } += index + 1 }
        return days
    }

    /**
     * The MyAnimeList entry and episode of each of a series' episodes that matches, by its id ([lists]: the entries'
     * found lists by MyAnimeList id). Exact or nothing:
     * 1. Fribb's numbering ([AnimeMap.find]; TVDb's absolute order only where the series is shown so, [absolute]),
     *    confirmed by the air date: both aired within two days of each other;
     * 2. failing that, the one episode of the series' entries that aired within two days of it.
     * No date on either side, two of MyAnimeList's episodes in the window, or one claimed by two of the server's: no
     * match. Specials never.
     */
    fun match(episodes: List<ServerEpisode>, map: AnimeMap, tvdb: Int?, tmdb: Int?, lists: Map<Int, Entry>,
              absolute: Boolean = false): Map<UUID, Pair<Int, Int>> {
        val days = lists.filterValues { it.aired != null }.mapValues { byDay(it.value) }
        val candidates = map.malIds(tvdb, tmdb).filter { it in days }
        val found = LinkedHashMap<UUID, Pair<Int, Int>>()
        for (episode in episodes) {
            val season = episode.season ?: continue
            val number = episode.number ?: continue
            val day = episode.premiere ?: continue
            if (season < 1 || number < 1) continue
            val near = (-DAYS..DAYS).map { day.plusDays(it) }
            var pick: Pair<Int, Int>? = null
            val named = map.find(tvdb, tmdb, season, number, absolute)
            if (named != null && named.first in days) {
                val aired = lists.getValue(named.first).aired.orEmpty()
                if (named.second <= aired.size && aired[named.second - 1] in near) pick = named
            }
            if (pick == null) {
                val fitting = candidates.flatMap { mal -> near.flatMap { aired -> days.getValue(mal)[aired].orEmpty().map { mal to it } } }
                if (fitting.size == 1) pick = fitting[0]
            }
            if (pick != null) found[episode.id] = pick
        }
        val claimed = found.values.groupingBy { it }.eachCount()
        return found.filterValues { claimed[it] == 1 }
    }

    /** The marks of the matched episodes MyAnimeList flags; one flagged both is a recap. */
    fun flags(matched: Map<UUID, Pair<Int, Int>>, lists: Map<Int, Entry>): Map<UUID, Mark> {
        val marks = LinkedHashMap<UUID, Mark>()
        for ((id, pick) in matched) {
            val entry = lists[pick.first] ?: continue
            when (pick.second) {
                in entry.recap -> marks[id] = Mark.RECAP
                in entry.filler -> marks[id] = Mark.FILLER
            }
        }
        return marks
    }

    /** The series' episodes as the server lists them, specials and unnumbered ones left out: the order the next follows. */
    fun regular(episodes: List<ServerEpisode>): List<ServerEpisode> =
        episodes.filter { (it.season ?: 0) >= 1 && it.number != null }

    /** The stretches of marked episodes in the series' order ([order]: [regular]'s). */
    fun runs(order: List<ServerEpisode>, marked: Map<UUID, Mark>): List<Run> {
        val found = ArrayList<Run>()
        var ids: MutableList<UUID>? = null
        var before: UUID? = null
        var first = 0 to 0
        var last = 0 to 0
        var recap = true
        fun close(after: UUID?) {
            ids?.let { found += Run(it, before, after, first, last, recap) }
            ids = null
        }
        order.forEachIndexed { index, episode ->
            val mark = marked[episode.id]
            if (mark != null) {
                val numbers = (episode.season ?: 0) to (episode.number ?: 0)
                if (ids == null) {
                    ids = ArrayList()
                    before = if (index > 0) order[index - 1].id else null
                    first = numbers
                    recap = true
                }
                ids?.add(episode.id)
                last = numbers
                recap = recap && mark == Mark.RECAP
            } else if (ids != null) {
                close(episode.id)
            }
        }
        close(null)
        return found
    }

    /** A series' marks and runs, from its episodes, Fribb's map and its entries' lists. */
    fun seriesMarks(episodes: List<ServerEpisode>, map: AnimeMap, tvdb: Int?, tmdb: Int?, lists: Map<Int, Entry>,
                    absolute: Boolean = false): SeriesMarks {
        val order = regular(episodes)
        val marked = flags(match(order, map, tvdb, tmdb, lists, absolute), lists)
        return SeriesMarks(marked, runs(order, marked))
    }

    /**
     * The run the next-episode card skips after the episode playing: the one that starts right after it (so it is not
     * marked itself) and has an episode after it; else null.
     */
    fun runAfter(marks: SeriesMarks?, episode: UUID): Run? =
        marks?.runs?.firstOrNull { it.before == episode && it.ids.isNotEmpty() && it.after != null }

    /**
     * The run Seguir viendo's next episode skips: the one that starts at [episode] (the episode before it, which the
     * viewer saw last, is not marked) and has an episode after it. Null otherwise: an episode inside a run follows one
     * marked, which the viewer chose.
     */
    fun runFrom(marks: SeriesMarks?, episode: UUID): Run? =
        marks?.runs?.firstOrNull { it.ids.firstOrNull() == episode && it.after != null }

    /** The episodes a run holds as the card says them: "E45–E47", "E47", or across seasons "T3 E64–T4 E2". */
    fun span(run: Run, episode: (Int) -> String, ref: (Int, Int) -> String): String = when {
        run.first == run.last -> episode(run.first.second)
        run.first.first == run.last.first -> episode(run.first.second) + "–" + episode(run.last.second)
        else -> ref(run.first.first, run.first.second) + "–" + ref(run.last.first, run.last.second)
    }

    // ----- what the device keeps ----------------------------------------------------------------------------------

    /** Jikan's answers by MyAnimeList id, as JSON. */
    fun writeCache(entries: Map<Int, Entry>): String {
        val all = JSONObject()
        for ((mal, entry) in entries) {
            val item = JSONObject().put("state", entry.state.name).put("at", entry.at)
            entry.checked?.let { item.put("checked", it) }
            entry.aired?.let { aired ->
                item.put("aired", JSONArray(aired.map { it?.toString() ?: JSONObject.NULL }))
                    .put("filler", JSONArray(entry.filler.toList()))
                    .put("recap", JSONArray(entry.recap.toList()))
                    .put("airing", entry.airing)
            }
            all.put(mal.toString(), item)
        }
        return JSONObject().put("version", VERSION).put("mal", all).toString()
    }

    /** [writeCache]'s entries back; none for another layout or what cannot be read. */
    fun readCache(text: String?): MutableMap<Int, Entry> {
        val found = LinkedHashMap<Int, Entry>()
        val data = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return found
        if (data.optInt("version") != VERSION) return found
        val all = data.optJSONObject("mal") ?: return found
        for (key in all.keys()) {
            val mal = key.toIntOrNull() ?: continue
            val item = all.optJSONObject(key) ?: continue
            val state = State.entries.firstOrNull { it.name == item.optString("state") } ?: continue
            val aired = item.optJSONArray("aired")?.let { list ->
                (0 until list.length()).map { if (list.isNull(it)) null else dayOf(list.optString(it)) }
            }
            found[mal] = Entry(state, item.optLong("at"), aired,
                filler = item.optJSONArray("filler").ints().toSortedSet(),
                recap = item.optJSONArray("recap").ints().toSortedSet(),
                airing = item.optBoolean("airing"),
                checked = if (item.has("checked")) item.optLong("checked") else null)
        }
        return found
    }

    /** The marks file: each series' marks and runs, for [source] (the server's user), made at [made]. */
    fun writeMarks(series: Map<UUID, SeriesMarks>, source: String, made: Long, retry: Long?): String {
        val all = JSONObject()
        for ((id, entry) in series) {
            val marks = JSONObject()
            for ((episode, mark) in entry.marks) marks.put(episode.toString(), mark.name)
            val runs = JSONArray(entry.runs.map { run ->
                JSONObject().put("ids", JSONArray(run.ids.map { it.toString() }))
                    .put("before", run.before?.toString() ?: "")
                    .put("after", run.after?.toString() ?: "")
                    .put("first", JSONArray(listOf(run.first.first, run.first.second)))
                    .put("last", JSONArray(listOf(run.last.first, run.last.second)))
                    .put("recap", run.recap)
            })
            all.put(id.toString(), JSONObject().put("marks", marks).put("runs", runs))
        }
        val data = JSONObject().put("version", VERSION).put("source", source).put("made", made).put("series", all)
        retry?.let { data.put("retry", it) }
        return data.toString()
    }

    /** [writeMarks]'s series back; none for another layout, another [source], or what cannot be read. */
    fun readMarks(text: String?, source: String?): Map<UUID, SeriesMarks> {
        val data = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyMap()
        if (data.optInt("version") != VERSION || (source != null && data.optString("source") != source)) return emptyMap()
        val all = data.optJSONObject("series") ?: return emptyMap()
        val found = LinkedHashMap<UUID, SeriesMarks>()
        for (key in all.keys()) {
            val id = key.uuid() ?: continue
            val item = all.optJSONObject(key) ?: continue
            val marks = LinkedHashMap<UUID, Mark>()
            item.optJSONObject("marks")?.let { kept ->
                for (episode in kept.keys()) {
                    val mark = Mark.entries.firstOrNull { it.name == kept.optString(episode) } ?: continue
                    marks[episode.uuid() ?: continue] = mark
                }
            }
            val runs = ArrayList<Run>()
            val list = item.optJSONArray("runs")
            for (index in 0 until (list?.length() ?: 0)) {
                val run = list?.optJSONObject(index) ?: continue
                val ids = run.optJSONArray("ids")?.let { ids -> (0 until ids.length()).mapNotNull { ids.optString(it).uuid() } }
                    .orEmpty()
                val first = run.optJSONArray("first").ints()
                val last = run.optJSONArray("last").ints()
                if (ids.isEmpty() || first.size != 2 || last.size != 2) continue
                runs += Run(ids, run.optString("before").uuid(), run.optString("after").uuid(), first[0] to first[1],
                    last[0] to last[1], run.optBoolean("recap"))
            }
            found[id] = SeriesMarks(marks, runs)
        }
        return found
    }

    /** When the marks file was made and when it asks to be made again sooner (epoch seconds), or null for none. */
    fun madeOf(text: String?): Pair<Long, Long?>? {
        val data = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (data.optInt("version") != VERSION) return null
        return data.optLong("made") to (if (data.has("retry")) data.optLong("retry") else null)
    }

    /** Whether the daily work should make the marks again: none yet, a day old, or its retry come (a list Jikan did not give). */
    fun marksDue(made: Pair<Long, Long?>?, now: Long, every: Long = 86_400L): Boolean {
        made ?: return true
        if (now - made.first >= every) return true
        val retry = made.second ?: return false
        return now >= retry
    }

    private fun JSONArray?.ints(): List<Int> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { (opt(it) as? Number)?.toInt() }

    private fun String.uuid(): UUID? = if (isEmpty()) null else runCatching { UUID.fromString(this) }.getOrNull()
}
