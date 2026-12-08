package com.vesper.tv.ai

import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenRating
import java.text.Normalizer
import java.util.UUID
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Text as the checks compare it (Kodyfin's plain and fold). The checks match words on these forms alone,
 * letters without accents, so a pattern means the same on the computer's Java and the TV's ICU.
 */
object Plain {
    private val MARKS = Regex("\\p{Mn}+")
    private val NOT_WORDS = Regex("[^\\p{L}\\p{N}]+")

    /** No case or accents, the rest kept: "¡Vámonos, Peña!" -> "¡vamonos, pena!", as long as the text (Spanish text). */
    fun fold(text: String?): String = MARKS.replace(Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFKD), "").lowercase()

    /** No case, accents or punctuation, the words one space apart: "¡Vámonos, Peña!" -> "vamonos pena". */
    fun of(text: String?): String = fold(text).split(NOT_WORDS).filter { it.isNotEmpty() }.joinToString(" ")

    /** Whether [text] holds [phrase] as whole words, both plain. */
    fun hasWords(text: String, phrase: String): Boolean = phrase.isNotEmpty() && " $text ".contains(" $phrase ")
}

/**
 * One name per genre, in Spanish (Kodyfin's kodyfin.genres): the server has TMDb's names, some series
 * genres left in English ("Sci-Fi & Fantasy") and some named apart ("Thriller", "Suspense"). Anime keeps a
 * name of its own here, as the library files it so (the rail's Anime), and a reason may say it only then.
 */
object Genres {
    private val ALIASES = mapOf(
        "Acción" to listOf("Action", "Action & Adventure", "Acción y aventura", "Martial Arts"),
        "Animación" to listOf("Animation"),
        "Anime" to emptyList(),
        "Aventura" to listOf("Adventure", "Aventuras"),
        "Bélica" to listOf("War", "War & Politics", "Bélica y política", "Guerra"),
        "Ciencia ficción" to listOf("Science Fiction", "Sci-Fi", "Sci-Fi & Fantasy", "Ciencia ficción y fantasía"),
        "Comedia" to listOf("Comedy"),
        "Concurso" to listOf("Game Show", "Concurso de televisión"),
        "Crimen" to listOf("Crime"),
        "Documental" to listOf("Documentary"),
        "Entrevistas" to listOf("Talk"),
        "Familia" to listOf("Family", "Familiar", "Kids", "Infantil"),
        "Fantasía" to listOf("Fantasy"),
        "Historia" to listOf("History", "Histórica"),
        "Misterio" to listOf("Mystery"),
        "Música" to listOf("Music", "Musical"),
        "Noticias" to listOf("News"),
        "Película de TV" to listOf("TV Movie"),
        "Reality" to listOf("Reality TV", "Telerrealidad"),
        "Romance" to listOf("Romántica", "Romantic"),
        "Suspense" to listOf("Thriller", "Suspenso"),
        "Telenovela" to listOf("Soap"),
        "Terror" to listOf("Horror"),
    )
    private val CANONICAL = ALIASES.flatMap { (name, aliases) -> (aliases + name).map { Plain.of(it) to name } }.toMap()

    /** The name a genre goes by: "Action & Adventure" -> "Acción"; one not listed stays as it is. */
    fun name(raw: String): String = CANONICAL[Plain.of(raw)] ?: raw.trim()

    /** A title's genres by those names, each once, in order, [limit] at most. */
    fun distinct(raws: List<String>?, limit: Int = Int.MAX_VALUE): List<String> =
        raws.orEmpty().map(::name).filter { it.isNotEmpty() }.distinct().take(limit)

    /**
     * The server's names a genre may go by (Kodyfin's server_names): itself and every alias, for a genre's grid, which
     * asks Jellyfin for any of them.
     */
    fun serverNames(name: String): List<String> = listOf(name) + ALIASES[name].orEmpty()
}

/** What the household said of a title: Me encanta, Me gusta, No me gusta (Jellyfin's like), or saved in Mi lista. */
enum class Said { LOVE, UP, DOWN, SAVED }

/**
 * A film, series or episode of the library as the daily pass weighs it (Kodyfin's discovery titles): what
 * Jellyfin says of it, its [genres] by [Genres]' names, and the household's own data on it.
 */
data class LibraryTitle(
    val id: UUID,
    val kind: Kind,
    val name: String,
    val year: Int? = null,
    /** Jellyfin's community rating, 0 to 10. */
    val rating: Float? = null,
    val genres: List<String> = emptyList(),
    val played: Boolean = false,
    /** How much is played, 0 to 100 (a series: of its episodes). */
    val percent: Double = 0.0,
    /** Where it was left is kept. */
    val resumed: Boolean = false,
    /** When it was last played, in seconds since 1970. */
    val lastPlayed: Long? = null,
    /** Jellyfin's like: true (Me gusta, Me encanta), false (No me gusta), null (not rated). */
    val likes: Boolean? = null,
    val favourite: Boolean = false,
    /** An episode's series. */
    val seriesId: UUID? = null,
    /** How long it runs (a series: an episode), in minutes, for Buscar's requests that set a length. */
    val minutes: Int? = null,
) {
    /** Every copy of a title is one entry (Kodyfin's rule): its name and year, as [com.vesper.tv.jellyfin.sameTitle]. */
    val key: String get() = keyOf(name, year)
    val begun: Boolean get() = played || resumed || percent > 0.0
}

fun keyOf(name: String, year: Int?): String = name.lowercase().trim() + "|" + (year ?: 0)

/**
 * A title as the daily request names it (Kodyfin's title_entry): only its name, year, kind, genres and
 * rating, and for a title of the household's services its premise from TMDb (the user's choice, kept from
 * Kodyfin). [id] is the library's copy, [card] a service's title (never sent), [said] a history title's
 * rating. The prompt numbers the candidates: no id ever goes to Google.
 */
data class AiEntry(
    val key: String,
    val name: String,
    val year: Int?,
    val kind: Kind,
    val genres: List<String>,
    val rating: Float? = null,
    val premise: String? = null,
    val id: UUID? = null,
    val card: OutsideCard? = null,
    val said: Said? = null,
) {
    /** The rating as the prompt writes it and a reason may repeat it: 7,8. */
    val score: String? get() = rating?.let(::spokenRating)

    companion object {
        /** Genres sent a title (Kodyfin's GENRES_SENT). */
        const val GENRES_SENT = 3
        /** Characters of a service's premise sent (Kodyfin's PREMISE_LIMIT). */
        const val PREMISE_LIMIT = 120
        private val YEAR_IN_NAME = Regex("\\s*\\((?:19|20)\\d\\d\\)\\s*$")

        fun of(title: LibraryTitle, said: Said? = null) = AiEntry(title.key, YEAR_IN_NAME.replace(title.name, "").trim(),
            title.year, title.kind, title.genres.take(GENRES_SENT), title.rating, id = title.id, said = said)

        fun of(title: Title) = AiEntry(keyOf(title.name, title.year), YEAR_IN_NAME.replace(title.name, "").trim(), title.year, title.kind,
            Genres.distinct(title.genres, GENRES_SENT), title.rating, id = title.id)

        fun of(card: OutsideCard) = AiEntry(keyOf(card.name, card.year), card.name.trim(), card.year, card.ref.kind,
            Genres.distinct(card.genres, GENRES_SENT), card.rating, premise = premiseOf(card.overview), card = card)

        /** A premise's first sentences within [PREMISE_LIMIT] characters, else its first cut at a word. */
        fun premiseOf(overview: String?): String? {
            val text = overview.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            if (text.isEmpty()) return null
            if (text.length <= PREMISE_LIMIT) return text
            val sentences = Regex("[^.!?…]+[.!?…]+(?:\\s|$)").findAll(text).map { it.value.trim() }.toList()
            var kept = ""
            for (sentence in sentences) {
                val next = if (kept.isEmpty()) sentence else "$kept $sentence"
                if (next.length > PREMISE_LIMIT) break
                kept = next
            }
            if (kept.isNotEmpty()) return kept
            return text.take(PREMISE_LIMIT).substringBeforeLast(' ').trimEnd(',', ';', ':') + "…"
        }
    }
}

/**
 * What the household watched and said, by title (Kodyfin's discovery.History): [finished] with when,
 * [started] everything begun (never offered), [said] their ratings, and [signals] for the taste.
 */
class History(
    val titles: Map<String, LibraryTitle>,
    val finished: Map<String, Long?>,
    val started: Set<String>,
    val said: Map<String, Said>,
    val signals: List<Pair<String, Double>>,
) {
    val disliked: Set<String> get() = said.filterValues { it == Said.DOWN }.keys
}

/**
 * The household's taste and the titles that suit it (Kodyfin's kodyfin.discovery, kept): each title watched
 * or rated counts for its genres, the recent ones more; a title never begun, well rated, scores by how its
 * genres suit that taste, its rating, how new it is and the day's own turn.
 */
object Taste {
    // A title's weight by how far the household went, and by what they said of it whenever they said it
    const val FINISHED = 1.0
    const val WATCHED_PART = .6
    const val STARTED = .3
    const val DROPPED = -.7
    private val WEIGHTS = mapOf(Said.LOVE to 1.2, Said.UP to .8, Said.SAVED to .4, Said.DOWN to -1.0)
    /** A play this many days old counts half, and never under [OLDEST]. */
    const val HALF_LIFE_DAYS = 120.0
    const val OLDEST = .15
    /** The taste looks back a year. */
    const val YEAR_S = 365L * 86_400
    /** A title left before this percent counts against its genres, once left [DROPPED_AFTER_S]. */
    const val DROPPED_BEFORE = 20.0
    const val DROPPED_AFTER_S = 14L * 86_400
    /** Well rated only, and a real match with the household's genres. */
    const val MIN_RATING = 6f
    const val MIN_MATCH = .15
    /** A rating above this is too high to trust (a handful of votes). */
    const val CREDIBLE = 9.2f
    /** What TMDb's favour adds to a title's score (Kodyfin's De tus géneros: TMDb also recommends it). */
    const val BOOST = .6

    /** What a title's own data says the household said of it. */
    fun said(title: LibraryTitle): Said? = when (title.likes) {
        true -> if (title.favourite) Said.LOVE else Said.UP
        false -> Said.DOWN
        null -> if (title.favourite) Said.SAVED else null
    }

    /** What a play counts by its age: 1 today, half after [HALF_LIFE_DAYS], never under [OLDEST]. */
    fun recency(at: Long?, now: Long): Double {
        at ?: return OLDEST
        val days = max(0.0, (now - at) / 86_400.0)
        return max(OLDEST, .5.pow(days / HALF_LIFE_DAYS))
    }

    /**
     * The history from Jellyfin's answers: [films] played; [episodes] played (the last year's); [series],
     * those episodes' series; [inProgress], the films and episodes begun; [rated], the titles liked or saved
     * in Mi lista. [now] in seconds since 1970.
     */
    fun history(films: List<LibraryTitle>, episodes: List<LibraryTitle>, series: List<LibraryTitle>,
                inProgress: List<LibraryTitle>, rated: List<LibraryTitle>, now: Long): History {
        val titles = LinkedHashMap<String, LibraryTitle>()
        val finished = LinkedHashMap<String, Long?>()
        val started = HashSet<String>()
        val signals = ArrayList<Pair<String, Double>>()
        val since = now - YEAR_S
        fun keep(title: LibraryTitle): String = title.key.also { titles.putIfAbsent(it, title) }

        for (film in films.filter { it.kind == Kind.MOVIE }) {
            val key = keep(film)
            started += key
            val at = film.lastPlayed
            val before = finished[key]
            if (key !in finished || (at != null && (before == null || at > before))) finished[key] = at
        }
        for ((key, at) in finished) if (at == null || at >= since) signals += key to FINISHED * recency(at, now)

        val seriesById = series.associateBy { it.id }
        // Episodes by series: how many played in the year, and when the last one was
        val shows = LinkedHashMap<String, Pair<Int, Long?>>()
        for (episode in episodes + inProgress.filter { it.kind == Kind.EPISODE }) {
            val show = episode.seriesId?.let { seriesById[it] } ?: continue
            val key = keep(show)
            val (count, latest) = shows[key] ?: (0 to null)
            shows[key] = (count + if (episode.played) 1 else 0) to listOfNotNull(latest, episode.lastPlayed).maxOrNull()
        }
        val progress = HashMap<String, Pair<Boolean, Double>>()
        for (show in series) {
            val key = show.key
            val (played, percent) = progress[key] ?: (false to 0.0)
            progress[key] = (played || show.played) to max(percent, show.percent)
            if (show.played || show.percent > 0) started += keep(show)
        }
        for ((key, seen) in shows) {
            val (count, latest) = seen
            started += key
            val (played, percent) = progress[key] ?: (false to 0.0)
            val weight = when {
                played || percent >= 50 -> {
                    finished[key] = latest
                    FINISHED
                }
                percent >= DROPPED_BEFORE || count >= 3 -> WATCHED_PART
                latest != null && now - latest > DROPPED_AFTER_S -> DROPPED
                else -> STARTED
            }
            if (latest == null || latest >= since) signals += key to weight * recency(latest, now)
        }
        for (film in inProgress.filter { it.kind == Kind.MOVIE }) {
            val key = keep(film)
            if (key in finished) continue
            started += key
            val at = film.lastPlayed
            val left = film.percent < DROPPED_BEFORE && at != null && now - at > DROPPED_AFTER_S
            signals += key to (if (left) DROPPED else STARTED) * recency(at, now)
        }
        // What the household said: one rating a title, whichever copy carries it, a rating before a save
        val said = LinkedHashMap<String, Said>()
        for (title in films + series + inProgress + rated) {
            if (title.kind != Kind.MOVIE && title.kind != Kind.SERIES) continue
            val word = said(title) ?: continue
            val key = keep(title)
            val before = said[key]
            if (before == null || (before == Said.SAVED && word != Said.SAVED)) said[key] = word
        }
        for ((key, word) in said) signals += key to WEIGHTS.getValue(word)
        return History(titles, finished, started, said, signals)
    }

    /** {genre: weight} from the signals, the strongest genre 1 and none under -1: what was dropped pushes its genres down. */
    fun profile(history: History): Map<String, Double> {
        val totals = LinkedHashMap<String, Double>()
        for ((key, weight) in history.signals) {
            for (genre in history.titles[key]?.genres.orEmpty()) totals[genre] = (totals[genre] ?: 0.0) + weight
        }
        val top = totals.values.filter { it > 0 }.maxOrNull() ?: return emptyMap()
        return totals.mapValues { (_, value) -> max(-1.0, value / top) }
    }

    /** How well a title's genres suit the taste: half its best genre, half their mean. */
    fun match(profile: Map<String, Double>, genres: List<String>): Double {
        if (genres.isEmpty()) return 0.0
        val values = genres.map { profile[it] ?: 0.0 }
        return .5 * values.max() + .5 * values.average()
    }

    /** The genre a title would be shown for: the one the household likes best. */
    fun lead(profile: Map<String, Double>, genres: List<String>): String = genres.maxByOrNull { profile[it] ?: 0.0 } ?: ""

    fun credible(rating: Float?): Float? = rating?.takeIf { it <= CREDIBLE }

    /** A rating as 0 to 1: 6 and under 0, 8.5 and over 1; one too high to trust 0. */
    fun quality(rating: Float?): Double = (((credible(rating) ?: 0f) - MIN_RATING) / 2.5).coerceIn(0.0, 1.0)

    /** 0 to 1, the same all day for a title, another tomorrow: the day's turn. */
    fun jitter(day: Long, key: String): Double {
        val crc = CRC32()
        crc.update("$day|$key".toByteArray(Charsets.UTF_8))
        return crc.value / 4_294_967_295.0
    }

    /**
     * The titles never begun that suit the taste, the best first, with their scores: well rated (credibly,
     * [MIN_RATING] or more), matching the household's genres ([MIN_MATCH]), never one they began or rated
     * (a rating says they saw it, wherever: Me gusta, Me encanta, No me gusta; saved in Mi lista is no
     * rating), nor one of [skip] (its id or another copy's), each title once. [year]: this year, for how new
     * a title is. A title of [boosted] (their keys: TMDb recommends them for what the household liked, De tus
     * géneros' favour) scores [BOOST] more.
     */
    fun scored(candidates: List<LibraryTitle>, profile: Map<String, Double>, history: History, day: Long, year: Int,
               skip: Set<UUID> = emptySet(), boosted: Set<String> = emptySet()): List<Pair<Double, LibraryTitle>> {
        val away = candidates.filter { it.begun || it.likes != null || it.id in skip }.mapTo(HashSet()) { it.key }
        away += history.started
        away += history.said.filterValues { it != Said.SAVED }.keys
        val seen = HashSet<String>()
        val out = ArrayList<Pair<Double, LibraryTitle>>()
        for (title in candidates) {
            if (title.kind != Kind.MOVIE && title.kind != Kind.SERIES) continue
            val key = title.key
            if (key in away || !seen.add(key)) continue
            val rating = credible(title.rating)
            if (rating == null || rating < MIN_RATING || title.genres.isEmpty()) continue
            val fit = match(profile, title.genres)
            if (fit < MIN_MATCH) continue
            val fresh = (1.0 - (year - (title.year ?: (year - 30))) / 30.0).coerceIn(0.0, 1.0)
            out += (2.0 * fit + quality(title.rating) + .5 * fresh + (if (key in boosted) BOOST else 0.0) +
                .35 * jitter(day, key)) to title
        }
        return out.sortedWith(compareByDescending<Pair<Double, LibraryTitle>> { it.first }.thenBy { it.second.key })
    }

    /**
     * [count] of [scored] (the best first), at most [perGenre] led by one genre and, when there are enough,
     * a [seriesShare] of series, so Gemini has films and series to choose from; should the limits leave
     * room, the best of the rest fill it (Kodyfin's varied).
     */
    fun varied(scored: List<LibraryTitle>, count: Int, profile: Map<String, Double>, perGenre: Int,
               seriesShare: Double): List<LibraryTitle> {
        val seriesWanted = min((count * seriesShare).toInt(), scored.count { it.kind == Kind.SERIES })
        val kept = ArrayList<LibraryTitle>()
        val led = HashMap<String, Int>()
        var series = 0
        for (title in scored) {
            if (kept.size >= count) break
            val serial = title.kind == Kind.SERIES
            if (!serial && count - kept.size <= seriesWanted - series) continue  // the room left is the series'
            val lead = lead(profile, title.genres)
            if ((led[lead] ?: 0) >= perGenre) continue
            led[lead] = (led[lead] ?: 0) + 1
            kept += title
            if (serial) series++
        }
        if (kept.size < count) {
            val chosen = kept.toHashSet()
            kept += scored.filter { it !in chosen }.take(count - kept.size)
        }
        return kept
    }

    /**
     * What Gemini is told of the household's taste (Kodyfin's history_sample): the titles they finished or
     * rated, the most recent first, [rated] of the rated ones sure to go, [count] in all.
     */
    fun sample(history: History, count: Int, rated: Int): List<AiEntry> {
        fun at(key: String): Long = history.finished[key] ?: history.titles[key]?.lastPlayed ?: Long.MIN_VALUE
        fun recent(keys: Collection<String>) = keys.sortedWith(compareByDescending<String> { at(it) }.thenByDescending { it })
        val ratings = history.said.filterValues { it != Said.SAVED }
        val ratedKeys = recent(ratings.keys).take(rated)
        val rest = recent(history.finished.keys).filter { it !in ratedKeys }
        return recent(ratedKeys + rest.take(max(0, count - ratedKeys.size))).mapNotNull { key ->
            history.titles[key]?.let { AiEntry.of(it, ratings[key]) }
        }
    }
}
