package com.vesper.tv.daily

import com.vesper.tv.ai.Genres
import com.vesper.tv.ai.History
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.Taste
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

/**
 * One genre's tile of Explorar por género as the daily pass made it: its name (by [Genres]' names), the titles whose
 * backdrop it may show (an item and its backdrop's tag, a well-rated one first, another first each day) and its newest
 * titles (an item and its name, the newest first), which its hero tells.
 */
data class GenreTile(val name: String, val backdrops: List<Pair<UUID, String>>, val latest: List<Pair<UUID, String>>)

/** A tile before its pictures and names were asked for: its genre, the titles that may lend it a backdrop, its newest. */
data class TileDraft(val name: String, val choices: List<UUID>, val latest: List<UUID>)

/** One of Recomendado para ti's seeds: a title the household finished and liked, by its TMDb id, and how much it weighs. */
data class Seed(val ref: TmdbRef, val weight: Double)

/**
 * What the daily pass made of Inicio's rows that suit the household's taste (Kodyfin's discovery.json): Recomendado
 * para ti's titles and De tus géneros', the library's ids, the best first, and Explorar por género's tiles.
 */
data class DiscoveryMade(
    val day: Long,
    val recommended: List<UUID>,
    val unwatched: List<UUID>,
    val tiles: List<GenreTile>,
    /** The taste the rows were scored by: De tus géneros' titles of the household's services are scored by it too. */
    val profile: Map<String, Double> = emptyMap(),
    /** TMDb's recommendations the library lacks, the best first: Recomendado's titles of the household's services. */
    val outside: List<TmdbRef> = emptyList(),
    /** TMDb answered for every seed; else Recomendado is made again within the day, [Discovery.TRIES] tries at most. */
    val complete: Boolean = true,
    val tries: Int = 1,
)

/**
 * Recomendado para ti, De tus géneros sin ver and Explorar por género (Kodyfin's kodyfin.discovery: recommended, unwatched,
 * genre_tiles), made once a day by [DailyKeeper], never as Inicio loads. Every row holds the library's titles not begun,
 * one card per title, a title in one row only; the children's libraries stay out unless that empties a row. Pure.
 *
 * - **Recomendado para ti**: TMDb's recommendations for the household's best titles of the year ([seeds]: the most recent,
 *   best rated and liked of those finished, [SEEDS] of the best [SEED_POOL], another set each day), those the library
 *   has, the ones recommended most and earliest for the best seeds first ([recommended]).
 * - **De tus géneros, sin ver**: the library's well-rated titles never begun, scored by the taste ([Taste.scored]: genre
 *   weights from the last year's plays and the ratings, quality, freshness, TMDb's favour and the day's turn), at most
 *   [PER_GENRE] led by one genre ([unwatched]).
 * - **Explorar por género**: a tile for each genre with [TILE_MINIMUM] titles or more, the household's genres first, then
 *   the largest ([tiles]); how many each holds is counted as Inicio shows it ([counts]), so a library switched off since
 *   leaves at once.
 */
object Discovery {
    const val FILE = "discovery-rows.json"
    /** TMDb's recommendations for the seeds, kept [RECS_DAYS] days (Kodyfin's cache of TMDb's answers). */
    const val RECS_FILE = "discovery-recs.json"
    /** Cards a row shows, and those kept beyond them to stand in for titles begun later the same day. */
    const val SHOWN = 20
    const val SPARE = 6
    /** A row shows with this many titles at least. */
    const val FEWEST = 4
    /** At most this many titles of a row led by the same genre (Kodyfin's PER_GENRE). */
    const val PER_GENRE = 5
    /** Recomendado: the best recent titles... */
    const val SEED_POOL = 12
    /** ...of which these many feed today's row. */
    const val SEEDS = 6
    /** A suggestion rated below this is left out (one with no rating stays: Kodyfin's WEAK). */
    const val WEAK = 5f
    /** A genre's tile needs this many titles; its backdrop comes from a title rated this well; a few are tried. */
    const val TILE_MINIMUM = 12
    const val TILE_RATING = 7f
    const val TILE_CHOICES = 4
    const val TILES = 20
    /** The newest titles a tile's hero names ("Lo último: …"). */
    const val LATEST = 3
    /** Genres that make no tile: not something to browse by. */
    val TILE_SKIP = setOf("Película de TV")
    /** A day's rows still show while the next day's are not made yet. */
    const val KEEP_DAYS = 3L
    /** Tries a day at most while TMDb leaves a seed unanswered. */
    const val TRIES = 3
    const val RECS_DAYS = 7L
    /** TMDb's recommendations the library lacks, kept for the household's services' titles. */
    const val OUTSIDE_KEPT = 40
    private const val YEAR_S = 365L * 86_400

    /** Whether to make the rows now: none made today, or made with a seed TMDb left unanswered, tries left. */
    fun due(made: DiscoveryMade?, today: Long): Boolean =
        made == null || made.day != today || (!made.complete && made.tries < TRIES)

    /** The rows to show today: the last made, while at most [KEEP_DAYS] days old. */
    fun current(made: DiscoveryMade?, today: Long): DiscoveryMade? = made?.takeIf { today - it.day in 0..KEEP_DAYS }

    private fun liked(said: Said?) = said == Said.LOVE || said == Said.UP || said == Said.SAVED

    /**
     * Recomendado para ti's seeds (Kodyfin's seeds): of the titles finished in the last year, not rated No me gusta and
     * with a TMDb id ([refOf]), the [SEED_POOL] best by how recent (half after 120 days), how well rated and whether the
     * household liked or saved it; [SEEDS] of them a day, another set the next. The children's ([kids]) only when nothing
     * else gives a seed. [now] in seconds since 1970.
     */
    fun seeds(history: History, refOf: (LibraryTitle) -> TmdbRef?, kids: Set<UUID>, day: Long, now: Long): List<Seed> {
        fun pick(allowKids: Boolean): List<Seed> {
            val scored = history.finished.mapNotNull { (key, at) ->
                val title = history.titles[key] ?: return@mapNotNull null
                val said = history.said[key]
                if ((!allowKids && title.id in kids) || said == Said.DOWN || (at != null && now - at > YEAR_S)) return@mapNotNull null
                val ref = refOf(title) ?: return@mapNotNull null
                Triple(key, ref, Taste.recency(at, now) + .5 * Taste.quality(title.rating) + if (liked(said)) 1.0 else 0.0)
            }.sortedWith(compareByDescending<Triple<String, TmdbRef, Double>> { it.third }.thenBy { it.first })
            val pool = scored.take(SEED_POOL)
            val chosen = pool.indices.shuffled(java.util.Random(day * 7_919L + 17)).take(SEEDS).toSet()
            return pool.filterIndexed { index, _ -> index in chosen }.map { Seed(it.second, it.third) }
        }
        return pick(allowKids = false).ifEmpty { pick(allowKids = true) }
    }

    /**
     * TMDb's recommendations for the seeds ([asked]: each seed's weight and TMDb's list in its order), one list: a title
     * scores its seed's weight for each seed that recommends it, less the further down TMDb lists it (a tenth at least),
     * the best first.
     */
    fun rank(asked: List<Pair<Double, List<TmdbRef>>>): List<TmdbRef> {
        val scores = LinkedHashMap<TmdbRef, Double>()
        for ((weight, refs) in asked) {
            refs.distinct().forEachIndexed { position, ref ->
                scores[ref] = (scores[ref] ?: 0.0) + weight * max(.1, 1.0 - position / 20.0)
            }
        }
        return scores.entries.sortedWith(compareByDescending<Map.Entry<TmdbRef, Double>> { it.value }
            .thenBy { it.key.kind }.thenBy { it.key.id }).map { it.key }
    }

    /**
     * Recomendado para ti (Kodyfin's recommended): of the [ranked] titles, those the library has ([find]: its copy) as
     * [looked] says they are, in their order: never one begun or rated (a rating says it was seen; saved in Mi lista is
     * none), nor rated under [WEAK], nor one of [skip] or of a library switched off ([hides]), one entry a title. The
     * children's ([kids]) only when nothing else is left.
     */
    fun recommended(ranked: List<TmdbRef>, find: (TmdbRef) -> UUID?, looked: Map<UUID, LibraryTitle>, history: History,
                    skip: Set<UUID>, kids: Set<UUID>, hides: (UUID) -> Boolean = { false }): List<UUID> {
        fun pick(allowKids: Boolean): List<UUID> {
            val out = ArrayList<UUID>()
            val seen = HashSet<String>()
            for (ref in ranked) {
                val id = find(ref) ?: continue
                val title = looked[id] ?: continue
                if (id in skip || hides(id) || (!allowKids && id in kids)) continue
                if (!suggestable(title, history) || (title.rating ?: WEAK) < WEAK || !seen.add(title.key)) continue
                out += id
                if (out.size >= SHOWN + SPARE) break
            }
            return out
        }
        return pick(allowKids = false).ifEmpty { pick(allowKids = true) }
    }

    /** Never begun nor rated, as the history and its own data say. */
    private fun suggestable(title: LibraryTitle, history: History): Boolean =
        !title.begun && title.likes == null && title.key !in history.started &&
            history.said[title.key].let { it == null || it == Said.SAVED }

    /**
     * De tus géneros, sin ver (Kodyfin's unwatched): [candidates] (the library's never played, rated 6 or more) scored by
     * the taste ([Taste.scored], those TMDb recommends, [boosted] by their keys, a little more), at most [PER_GENRE] led
     * by one genre, none of [skip] or of a library switched off; the children's only when nothing else is left.
     */
    fun unwatched(candidates: List<LibraryTitle>, profile: Map<String, Double>, history: History, day: Long, year: Int,
                  boosted: Set<String>, skip: Set<UUID>, kids: Set<UUID>, hides: (UUID) -> Boolean = { false }): List<UUID> {
        fun pick(allowKids: Boolean): List<UUID> {
            val pool = candidates.filter { (allowKids || it.id !in kids) && !hides(it.id) }
            val scored = Taste.scored(pool, profile, history, day, year, skip, boosted).map { it.second }
            return varied(scored, profile, PER_GENRE, SHOWN + SPARE).map { it.id }
        }
        return pick(allowKids = false).ifEmpty { pick(allowKids = true) }
    }

    /** [count] of [scored] in its order, at most [perGenre] of them led by the same genre (Kodyfin's _varied). */
    fun varied(scored: List<LibraryTitle>, profile: Map<String, Double>, perGenre: Int, count: Int): List<LibraryTitle> {
        val kept = ArrayList<LibraryTitle>()
        val led = HashMap<String, Int>()
        for (title in scored) {
            val lead = Taste.lead(profile, title.genres)
            if ((led[lead] ?: 0) >= perGenre) continue
            led[lead] = (led[lead] ?: 0) + 1
            kept += title
            if (kept.size >= count) break
        }
        return kept
    }

    /** A title of the index as the tiles count it: its first copy, kind, best rating, newest day and every genre. */
    private class Counted(val id: UUID, val kind: Kind, var rating: Float?, var added: Int, val genres: MutableSet<String>)

    /** The index's titles, one entry a title (its copies by TMDb id), none of a library switched off. */
    private fun titlesOf(index: ServerIndex, hides: (UUID) -> Boolean): Collection<Counted> {
        val titles = LinkedHashMap<String, Counted>()
        for ((id, entry) in index.entries) {
            if (hides(id)) continue
            val key = entry.tmdb?.let { ServerIndex.key(entry.kind, it) } ?: "id:$id"
            val title = titles.getOrPut(key) { Counted(id, entry.kind, null, 0, LinkedHashSet()) }
            entry.rating?.let { rating -> if (title.rating.let { it == null || rating > it }) title.rating = rating }
            title.added = max(title.added, entry.added)
            title.genres += entry.genres
        }
        return titles.values
    }

    /**
     * Explorar por género's tiles (Kodyfin's genre_tiles): a tile for each genre with [TILE_MINIMUM] titles or more, films
     * and series together, the household's genres first ([profile]), then the largest, [TILES] at most; each with the
     * titles rated [TILE_RATING] or more whose backdrop it may show (another first each day) and its [LATEST] newest.
     */
    fun tiles(index: ServerIndex, profile: Map<String, Double>, day: Long, hides: (UUID) -> Boolean = { false }): List<TileDraft> {
        val counts = HashMap<String, Int>()
        val rated = HashMap<String, MutableList<Counted>>()
        val newest = HashMap<String, MutableList<Counted>>()
        for (title in titlesOf(index, hides)) {
            for (genre in title.genres) {
                if (genre in TILE_SKIP) continue
                counts[genre] = (counts[genre] ?: 0) + 1
                newest.getOrPut(genre) { ArrayList() } += title
                if ((Taste.credible(title.rating) ?: 0f) >= TILE_RATING) rated.getOrPut(genre) { ArrayList() } += title
            }
        }
        val names = counts.filterValues { it >= TILE_MINIMUM }.keys
            .sortedWith(compareByDescending<String> { profile[it] ?: 0.0 }.thenByDescending { counts[it] }.thenBy { it })
        return names.take(TILES).map { name ->
            val best = rated[name].orEmpty().sortedWith(compareByDescending<Counted> { it.rating ?: 0f }.thenBy { it.id })
                .take(SHOWN).map { it.id }
            val turned = best.shuffled(java.util.Random(day * 131L + name.hashCode()))
            val latest = newest.getValue(name).sortedWith(compareByDescending<Counted> { it.added }.thenBy { it.id })
                .take(LATEST).map { it.id }
            TileDraft(name, turned, latest)
        }
    }

    /**
     * The tiles with their pictures and names ([facts]: an item's name and its backdrop's tag, as Jellyfin gave them):
     * each tile's titles with a backdrop, the first one no tile before it took first (Kodyfin's tile_art), [TILE_CHOICES]
     * at most; its newest titles' names. A tile with no backdrop keeps its tone.
     */
    fun tileArt(drafts: List<TileDraft>, facts: Map<UUID, Pair<String, String?>>): List<GenreTile> {
        val used = HashSet<UUID>()
        return drafts.map { draft ->
            val pictured = draft.choices.mapNotNull { id -> facts[id]?.second?.let { id to it } }
            val first = pictured.firstOrNull { it.first !in used }
            first?.let { used += it.first }
            val backdrops = (listOfNotNull(first) + pictured.filter { it != first }).take(TILE_CHOICES)
            GenreTile(draft.name, backdrops, draft.latest.mapNotNull { id -> facts[id]?.first?.let { id to it } })
        }
    }

    @Volatile
    private var counted: Triple<ServerIndex, Any, Map<String, Pair<Int, Int>>>? = null

    /**
     * How many films and series of each genre the library has now, one per title, none of a library switched off
     * ([hides], whose identity [hidden] is): worked out once for an index and a set of switches.
     */
    fun counts(index: ServerIndex, hidden: Any, hides: (UUID) -> Boolean): Map<String, Pair<Int, Int>> {
        counted?.let { (seenIndex, seenHidden, kept) -> if (seenIndex === index && seenHidden === hidden) return kept }
        val films = HashMap<String, Int>()
        val series = HashMap<String, Int>()
        for (title in titlesOf(index, hides)) {
            val into = if (title.kind == Kind.SERIES) series else films
            for (genre in title.genres) into[genre] = (into[genre] ?: 0) + 1
        }
        val all = (films.keys + series.keys).associateWith { (films[it] ?: 0) to (series[it] ?: 0) }
        counted = Triple(index, hidden, all)
        return all
    }

    // ----- the household's services (De tus géneros' titles of theirs: TMDb's discover by their favourite genres) -----

    /** TMDb's genre ids by the names Vesper gives genres: films and series have their own, and TMDb's series lack some. */
    private val TMDB_GENRES = mapOf(
        Kind.MOVIE to mapOf("Acción" to 28, "Aventura" to 12, "Animación" to 16, "Comedia" to 35, "Crimen" to 80,
            "Documental" to 99, "Drama" to 18, "Familia" to 10751, "Fantasía" to 14, "Historia" to 36, "Terror" to 27,
            "Música" to 10402, "Misterio" to 9648, "Romance" to 10749, "Ciencia ficción" to 878, "Suspense" to 53,
            "Bélica" to 10752, "Western" to 37),
        Kind.SERIES to mapOf("Acción" to 10759, "Aventura" to 10759, "Animación" to 16, "Comedia" to 35, "Crimen" to 80,
            "Documental" to 99, "Drama" to 18, "Familia" to 10751, "Fantasía" to 10765, "Ciencia ficción" to 10765,
            "Misterio" to 9648, "Bélica" to 10768, "Western" to 37, "Reality" to 10764, "Telenovela" to 10766),
    )
    /** De tus géneros asks TMDb for the household's favourite three. */
    const val GENRES_ASKED = 3
    /** Pages of TMDb's discover a kind at most: the library has the most popular. */
    const val DISCOVER_PAGES = 5

    /** TMDb's ids of the household's favourite genres for films or series ([kind]): the best liked TMDb has, each once. */
    fun genreIds(profile: Map<String, Double>, kind: Kind, count: Int = GENRES_ASKED): List<Int> {
        val table = TMDB_GENRES[if (kind == Kind.SERIES) Kind.SERIES else Kind.MOVIE].orEmpty()
        return profile.filterValues { it > 0 }.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }
            .thenBy { it.key }).mapNotNull { table[it.key] }.distinct().take(count)
    }

    /** Films and series by turns, then the rest of the longer list. */
    fun interleave(films: List<TmdbRef>, series: List<TmdbRef>): List<TmdbRef> {
        val out = ArrayList<TmdbRef>()
        for (index in 0 until max(films.size, series.size)) {
            films.getOrNull(index)?.let { out += it }
            series.getOrNull(index)?.let { out += it }
        }
        return out.distinct()
    }

    /** De tus géneros' titles of the household's services, the best first: by the taste, as the library's (Kodyfin's outside.scored). */
    fun scoredCards(cards: List<OutsideCard>, profile: Map<String, Double>, day: Long): List<OutsideCard> {
        fun score(card: OutsideCard) = 2.0 * Taste.match(profile, Genres.distinct(card.genres)) + Taste.quality(card.rating) +
            .35 * Taste.jitter(day, "${card.ref.kind}:${card.ref.id}")
        return cards.sortedWith(compareByDescending<OutsideCard> { score(it) }.thenBy { it.ref.id })
    }

    // ----- the files -----

    private const val VERSION = 1

    fun write(made: DiscoveryMade): String = JSONObject().put("version", VERSION).put("day", made.day)
        .put("recommended", JSONArray(made.recommended.map { it.toString() }))
        .put("unwatched", JSONArray(made.unwatched.map { it.toString() }))
        .put("tiles", JSONArray(made.tiles.map { tile ->
            JSONObject().put("name", tile.name)
                .put("backdrops", JSONArray(tile.backdrops.map { (id, tag) -> JSONArray().put(id.toString()).put(tag) }))
                .put("latest", JSONArray(tile.latest.map { (id, name) -> JSONArray().put(id.toString()).put(name) }))
        }))
        .put("profile", JSONObject().apply { made.profile.forEach { (genre, weight) -> put(genre, weight) } })
        .put("outside", JSONArray(made.outside.map { refJson(it) }))
        .put("complete", made.complete).put("tries", made.tries)
        .toString()

    fun read(text: String): DiscoveryMade? = try {
        val json = JSONObject(text)
        if (json.optInt("version") != VERSION) null else {
            val tiles = json.optJSONArray("tiles")
            val profile = json.optJSONObject("profile")
            val outside = json.optJSONArray("outside")
            DiscoveryMade(json.getLong("day"), ids(json.optJSONArray("recommended")), ids(json.optJSONArray("unwatched")),
                (0 until (tiles?.length() ?: 0)).mapNotNull { at ->
                    val tile = tiles!!.optJSONObject(at) ?: return@mapNotNull null
                    val name = tile.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    GenreTile(name, pairs(tile.optJSONArray("backdrops")), pairs(tile.optJSONArray("latest")))
                },
                profile?.keys()?.asSequence()?.associateWith { profile.optDouble(it) }.orEmpty(),
                (0 until (outside?.length() ?: 0)).mapNotNull { outside!!.optJSONObject(it)?.let(::refOf) },
                json.optBoolean("complete", true), json.optInt("tries", 1))
        }
    } catch (_: JSONException) {
        null
    }

    private fun ids(list: JSONArray?): List<UUID> =
        (0 until (list?.length() ?: 0)).mapNotNull { runCatching { UUID.fromString(list!!.optString(it)) }.getOrNull() }

    private fun pairs(list: JSONArray?): List<Pair<UUID, String>> = (0 until (list?.length() ?: 0)).mapNotNull { at ->
        val pair = list!!.optJSONArray(at) ?: return@mapNotNull null
        val id = runCatching { UUID.fromString(pair.optString(0)) }.getOrNull() ?: return@mapNotNull null
        pair.optString(1).takeIf { it.isNotEmpty() }?.let { id to it }
    }

    private fun refJson(ref: TmdbRef): JSONObject = JSONObject().put("kind", if (ref.kind == Kind.SERIES) "tv" else "movie").put("id", ref.id)

    private fun refOf(json: JSONObject): TmdbRef? {
        val kind = when (json.optString("kind")) {
            "movie" -> Kind.MOVIE
            "tv" -> Kind.SERIES
            else -> return null
        }
        return json.optInt("id", 0).takeIf { it > 0 }?.let { TmdbRef(kind, it) }
    }

    /**
     * TMDb's recommendations for a seed as last asked, kept [RECS_DAYS] days (Kodyfin's tmdb.json: a seed's list once a
     * week, as six seeds of twelve feed each day's row).
     */
    class RecsCache(text: String?) {
        private val kept = LinkedHashMap<TmdbRef, Pair<Long, List<TmdbRef>>>()

        init {
            try {
                val list = JSONArray(text ?: "[]")
                for (at in 0 until list.length()) {
                    val item = list.optJSONObject(at) ?: continue
                    val ref = refOf(item) ?: continue
                    val refs = item.optJSONArray("refs")
                    kept[ref] = item.optLong("day") to (0 until (refs?.length() ?: 0)).mapNotNull { refs!!.optJSONObject(it)?.let(::refOf) }
                }
            } catch (_: JSONException) {
                kept.clear()
            }
        }

        /** The seed's list while fresh, else null. */
        fun get(ref: TmdbRef, today: Long): List<TmdbRef>? = kept[ref]?.takeIf { today - it.first in 0 until RECS_DAYS }?.second

        fun put(ref: TmdbRef, today: Long, refs: List<TmdbRef>) {
            kept[ref] = today to refs
        }

        /** What is still fresh. */
        fun write(today: Long): String = JSONArray().apply {
            kept.filterValues { today - it.first in 0 until RECS_DAYS }.forEach { (ref, entry) ->
                put(refJson(ref).put("day", entry.first).put("refs", JSONArray(entry.second.map(::refJson))))
            }
        }.toString()
    }
}
