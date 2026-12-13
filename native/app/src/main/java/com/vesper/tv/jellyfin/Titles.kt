package com.vesper.tv.jellyfin

import com.vesper.tv.player.Chapter
import com.vesper.tv.player.Segment
import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

enum class Kind { MOVIE, SERIES, EPISODE, OTHER }

/**
 * How a row draws its cards: 16:9 pictures with captions, posters, tiles (a library's, a genre's), or square covers whole
 * at the posters' height with their name and line under them (Seguir escuchando's albums, lists and mixes).
 */
enum class RowShape { LANDSCAPE, POSTER, TILE, COVER }

/**
 * A card of Inicio that is no title of Jellyfin's: a tile of Bibliotecas or Explorar por género, a channel on now, an
 * item of another part of Vesper's (Seguir escuchando, Seguir jugando). Its [Title] carries what the hero shows.
 */
sealed interface Special

/**
 * A tile (Kodyfin's spec: A tile's hero): the grid OK opens, how many films and series it holds (one per title; null
 * while unknown) and its newest titles' names, which the hero tells ("Lo último: …").
 */
data class TileMark(val shelf: Shelf, val films: Int? = null, val series: Int? = null, val latest: List<String> = emptyList()) : Special

/** A favourite channel with what is on it now (Ahora en directo): its key, its name and the programme's start and end. */
data class LiveMark(val channel: String, val channelName: String, val start: Long? = null, val stop: Long? = null) : Special

/** An item of another part of Vesper's ([com.vesper.tv.ui.InicioShelf]): its row's key, its own and its line. */
data class ShelfMark(val row: String, val key: String, val subtitle: String? = null) : Special

/**
 * A card of another service's in Seguir viendo (Kodyfin's rule 10, [com.vesper.tv.ui.ServiceCards]): what the household
 * left half-watched in the app of one of its services, as Android's Watch Next has it. Its service (key, name, TMDb's logo
 * path), its app, the app's own way back to the title ([intent], an intent URI), when the app last dated it.
 */
data class AppCard(val service: String, val serviceName: String, val logo: String?, val packageName: String,
                   val intent: String?, val engagedMs: Long) : Special

/**
 * A video of YouTube's recommended channel on the TV (Recomendado en YouTube, Kodyfin's board L20): its channel on YouTube
 * ([author]), its length, YouTube's logo on TMDb (its path), its app and the app's own way to it ([intent]).
 */
data class VideoMark(val author: String?, val durationMs: Long, val logo: String?, val packageName: String,
                     val intent: String?) : Special

/**
 * A title as Inicio draws it, on a card and in the hero: what Jellyfin says of it, the pictures already
 * as addresses at their drawn sizes, and where the household is in it.
 */
data class Title(
    val id: UUID,
    val kind: Kind,
    /** The film's or the series' name. */
    val name: String,
    val episodeName: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val minutes: Int? = null,
    /** Jellyfin's community rating, 0 to 10. */
    val rating: Float? = null,
    /** The age rating as Spain writes it ("12", "16", "TP"). */
    val ageRating: String? = null,
    val genres: List<String> = emptyList(),
    val overview: String? = null,
    val seasons: Int? = null,
    /** 4K, HDR, Dolby Vision: from the file's video stream. */
    val badges: List<String> = emptyList(),
    /** The hero's backdrop, 1920 wide. */
    val backdrop: String? = null,
    /** The hero's logo, at most 560x120. */
    val logo: String? = null,
    /** The card's picture at its drawn size. */
    val art: String? = null,
    /** The small logo on a landscape card, at most 184x54. */
    val cardLogo: String? = null,
    /** How much is watched, 0 to 1, when started. */
    val progress: Float? = null,
    val remainingMinutes: Int? = null,
    /** The next episode, not started. */
    val nextUp: Boolean = false,
    /** Where playback starts again, in seconds. */
    val resumeSeconds: Int = 0,
    /** When it came to Jellyfin (a series: its last episode), in seconds, where the request asked for it. */
    val dateAdded: Long? = null,
    /** The backdrop small and blurred by Jellyfin, for the light behind a page opened from this one. */
    val blurred: String? = null,
    /** Watched to the end (a series: every episode). */
    val played: Boolean = false,
    /** In Mi lista: one of Jellyfin's favourites (a card's menu says Añadir or Quitar by it). */
    val favourite: Boolean = false,
    /** An episode's series, for its card's Ir a la serie and Seguir viendo's card of the series. */
    val seriesId: UUID? = null,
    /** Mi lista's title from elsewhere, on a service of the household's: no Jellyfin item (its id is made up). */
    val elsewhere: ElsewhereMark? = null,
    /** A followed series' next episode or season (Próximamente's cards and their hero). */
    val coming: Coming? = null,
    /** Why the title is suggested, checked against what was sent (Elegidas para ti, the carousel's picks): the hero's line. */
    val reason: String? = null,
    /** No title of Jellyfin's: a tile, a channel on now, another part of Vesper's item ([Special]). */
    val special: Special? = null,
    /**
     * Seguir viendo's order (Kodyfin's rules 2 and 10), in seconds since 1970: the household's last time in it (a film's
     * or an episode's last play, a next episode's series' last play, or the episode's arrival after it), or when a
     * service's app last dated its card. Null where it is not known.
     */
    val activity: Long? = null,
)

/**
 * What comes next of a series the household follows (Próximamente, from TMDb): [season] and [episode],
 * and its [day] (days since 1970) while TMDb has one.
 */
data class Coming(val season: Int, val episode: Int, val day: Long?) {
    /** A season's first episode, the first season's included. */
    val opensSeason get() = episode == 1
}

/**
 * What the player's screens say of what plays (docs/redesign: Reproductor, ReproductorPausa): the title
 * as a page draws it (an episode's own plot and line, its series' logo), the picture's kind for the top
 * line ("4K · Dolby Vision"), its chapters for the seek bar's ticks and the parts they name.
 */
data class NowPlaying(
    val title: Title,
    val video: String?,
    val chapters: List<Chapter>,
    /** The parts its chapters name (an opening, the credits): the skips and the next episode's card. */
    val segments: List<Segment> = emptyList(),
    val seriesId: UUID? = null,
    val seasonId: UUID? = null,
    /** Who directed it, for Info. */
    val directors: List<String> = emptyList(),
    /** Who is in it, for Reparto, as a title's page lists them. */
    val cast: List<Person> = emptyList(),
    /** The media source that plays and its text subtitle tracks: ¿Qué me he perdido? reads their dialogue. */
    val sourceId: String? = null,
    val texts: List<com.vesper.tv.ai.TextTrack> = emptyList(),
    /** Its length in seconds (0 unknown), for whether a track is its dialogue or only its signs. */
    val runtimeSeconds: Double = 0.0,
    /** Everyone who acts in it, with their roles: ¿Quién es este? finds the characters the dialogue names. */
    val characters: List<Person> = emptyList(),
    /** The languages of its image subtitle tracks that are not forced (PGS, VobSub): they count as subtitles there. */
    val imageLanguages: List<String?> = emptyList(),
    /** What was seen of it before this playback began: Jellyfin counts this playback as its last play from its start. */
    val before: SeenBefore? = null,
)

/** A title's user data as it stood before a playback began, for Ponme al día's offer at playback ([NowPlaying.before]). */
data class SeenBefore(val position: Double, val played: Boolean, val lastPlayed: String)

/**
 * Where a title of Mi lista from elsewhere is (Mi lista para todo): its TMDb id, the service of the
 * household's that has it (its key and name) and the service's logo (TMDb's path); [noted] for a film of
 * Próximamente whose service only its release's note named, TMDb's word rather than JustWatch's.
 */
data class ElsewhereMark(val ref: TmdbRef, val service: String, val serviceName: String, val logo: String?,
                         val noted: Boolean = false)

/**
 * The id of a title Jellyfin does not have (Mi lista's from elsewhere, a row's of a service of the
 * household's), made from its TMDb id: the same title has the same id wherever it shows.
 */
fun elsewhereId(ref: TmdbRef): UUID = UUID.nameUUIDFromBytes("tmdb:${ref.kind}:${ref.id}".toByteArray())

/** Two versions of one film (4K and 1080p, two cuts) are one entry (Kodyfin's rule): its name and year. */
fun Title.sameTitle(): String = name.lowercase().trim() + "|" + (year ?: 0)

/**
 * One entry per title (Kodyfin's rule) by every key a title goes by: its name and year ([sameTitle]), and its kind and
 * TMDb id where [tmdbOf] knows them (ServerIndex.tmdbKey: the daily index's for the library's titles, which every copy
 * of a film shares whatever each copy is called, and its own for a title from elsewhere). Two titles are one entry
 * when any of their keys meet: a copy named in English beside the Spanish one, a year that differs between two
 * libraries, a title of the household's services that the library has under another name. The first met stays.
 */
class OneEach(private val tmdbOf: (Title) -> String? = { null }) {
    private val seen = HashSet<String>()

    private fun keys(title: Title): List<String> = listOfNotNull(title.sameTitle(), tmdbOf(title))

    /** Whether [title] was met before, by any of its keys. */
    fun met(title: Title): Boolean = keys(title).any { it in seen }

    /** Notes [title]'s keys; true the first time it is met by any of them. */
    fun add(title: Title): Boolean {
        val keys = keys(title)
        val first = keys.none { it in seen }
        seen += keys
        return first
    }
}

/** These titles with one entry per title, the first of each ([OneEach]). */
fun List<Title>.oneEach(tmdbOf: (Title) -> String? = { null }): List<Title> = OneEach(tmdbOf).let { seen -> filter { seen.add(it) } }

/**
 * A row of Inicio or a page: [note] a quiet word after its name, [ranked] its cards numbered (Top 10),
 * [caption] a line under its cards (Próximamente's), [spark] the AI's mark before its name (Elegidas para ti,
 * the themed rows). A [pending] row holds its place in the order and shows nothing until Inicio fills it, near the
 * focus or a few seconds after it shows (Ahora en directo, Seguir escuchando and jugando, each library's).
 */
data class Row(val key: String, val title: String, val shape: RowShape, val titles: List<Title>, val note: String? = null,
               val ranked: Boolean = false, val caption: String? = null, val spark: Boolean = false,
               val pending: Boolean = false)

/** Inicio's rows by their keys, as Ajustes › Inicio switches, moves and orders them (the AI rows' are AiRows'). */
object InicioRows {
    const val CONTINUE = "continue"
    /** Recomendado en YouTube (Kodyfin's L20): YouTube's recommended channel on the TV, under Seguir viendo. */
    const val YOUTUBE = "youtube"
    const val TOP10 = "top10"
    const val BECAUSE = "because"
    const val LIVE = "live"
    const val RECOMMENDED = "recommended"
    const val MOVIES = "movies"
    const val SERIES = "series"
    const val LISTENING = "listening"
    const val GENRES = "genres"
    const val UNWATCHED = "unwatched"
    const val UPCOMING = "upcoming"
    const val GAMES = "games"
    const val SAGA = "saga"
}

/** A library's tile and row as its one request told them ([Server.libraryShelf]): its newest titles, count and picture. */
data class LibraryShelf(val titles: List<Title>, val count: Int, val art: String?, val backdrop: String?, val latest: List<String>)

/**
 * Inicio as loaded: the carousel's [picks], the [rows], the [libraries] Bibliotecas tells, what comes next of each series
 * the household follows ([coming], Próximamente's day list by the series' ids), which a series' hero says whichever row
 * its card is in, and Para esta noche's title with its reason ([tonight]), which leads the carousel in the evening.
 */
data class InicioData(val picks: List<Title>, val rows: List<Row>, val libraries: List<Library> = emptyList(),
                      val coming: Map<UUID, Coming> = emptyMap(), val tonight: Title? = null)

/**
 * Someone in a title's credits, with their photo at the drawn size: the cast row's, and [photoLarge] for
 * their own page, which so draws it from its first frame.
 */
data class Person(val id: UUID, val name: String, val role: String?, val photo: String?, val director: Boolean = false,
                  val photoLarge: String? = null)

/** What someone does most in the library's credits; words that say no one's gender. */
enum class Part { ACTING, DIRECTING, WRITING, PRODUCTION, MUSIC, OTHER }

/**
 * Mi lista: the household's favourite films and series, one card per title. [ids] are every favourite the
 * listing saw, each copy's, as Jellyfin writes them; [whole] says it saw them all, so the record of when each
 * was saved may forget the others (MyListDates.synced).
 */
data class MyList(val movies: List<Title>, val series: List<Title>, val ids: List<String> = emptyList(),
                  val whole: Boolean = false) {
    val empty get() = movies.isEmpty() && series.isEmpty()
}

/** What Buscar found for [query]: films and series (one card per title) and people. */
data class SearchResults(val query: String, val movies: List<Title>, val series: List<Title>, val people: List<Person>,
                         /** The first title's backdrop, blurred by Jellyfin, for the light behind Buscar. */
                         val ambient: String? = null) {
    val empty get() = movies.isEmpty() && series.isEmpty() && people.isEmpty()
}

/** One of someone's titles in the library, with the part they play in it ("Paul Atreides"). */
data class Credit(val title: Title, val role: String?)

/**
 * Someone's page (docs/redesign: Persona): who they are, as Jellyfin has it from TMDb, and their films
 * and series in the library, the newest first.
 */
data class PersonPage(
    val id: UUID,
    val name: String,
    val photo: String?,
    val part: Part?,
    val born: Int?,
    val died: Int?,
    /** Where they were born, its first part ("Manhattan" of "Manhattan, New York City, New York, USA"). */
    val place: String?,
    val overview: String?,
    val credits: List<Credit>,
    /** Their id on TMDb, for what else they did (También en su carrera). */
    val tmdb: String? = null,
)

/** A series' season as its tab says it: how many episodes, how many watched. */
data class Season(val id: UUID, val number: Int?, val name: String, val episodes: Int, val watched: Int)

/** An episode as a series' page draws it: its still, its number and name, where the household is in it. */
data class Episode(
    val id: UUID,
    val season: Int?,
    val number: Int?,
    val name: String,
    val minutes: Int?,
    val still: String?,
    val progress: Float?,
    val remainingMinutes: Int?,
    val played: Boolean,
    val resumeSeconds: Int,
)

/**
 * A title's page (docs/redesign: Pelicula, Serie): the title, who made it and who is in it, the titles
 * like it, and for a series its seasons and the episode to go on with.
 */
data class Ficha(
    val title: Title,
    /** The logo of the page's header once its rows have the focus. */
    val headerLogo: String?,
    val directors: List<String>,
    val cast: List<Person>,
    val similar: List<Title>,
    val seasons: List<Season>,
    val next: Title?,
    /** When the household last played it, in the device's zone. */
    val lastPlayed: java.time.LocalDate?,
    /** A film's saga: the library's films of its collection in order, this one among them. */
    val saga: Saga? = null,
    /**
     * What the household marked on it, as Jellyfin says (the page's heart, Valorar and Marcar como vista); a film in
     * several libraries, as any of its copies says (Copies.marks).
     */
    val marks: TitleMarks = TitleMarks(),
    /** A film in several libraries: every copy, this one among them, each with its own marks (PageMarks writes to each). */
    val copies: List<Copies.Copy> = emptyList(),
    /** The copy whose resume point the page shows, when it is another than the one opened (Ponme al día reads that one). */
    val resumedFrom: UUID? = null,
    /** Its trailers as Jellyfin's item says (local ones, YouTube links, its TMDb id): the page's Ver tráiler. */
    val trailers: com.vesper.tv.trailer.TrailerInfo = com.vesper.tv.trailer.TrailerInfo(),
)

/**
 * A title's marks in Jellyfin's user data: a favourite (Mi lista), watched (a series: every episode) and the
 * like or dislike, null when it is not rated (Kodyfin's ratings.likes_of: Likes, else Rating of 6.5 or more).
 */
data class TitleMarks(val favourite: Boolean = false, val played: Boolean = false, val likes: Boolean? = null)

/**
 * The end panel's marks for what ends: the title's (a film in several libraries: as any copy says), whether a series has
 * ended, and a film's copies with their own marks (PageMarks writes to each).
 */
data class EndMarks(val marks: TitleMarks, val ended: Boolean, val copies: List<Copies.Copy> = emptyList())

/** La saga «Dune» (docs/redesign: PeliculaFilas): its films in the library in release order, [here] the page's. */
data class Saga(val name: String, val titles: List<Title>, val here: UUID)

/**
 * Inicio's row names; [because] holds the title watched as %1$s ("Porque viste «%1$s»"); [aiNote], whose word
 * the AI rows are ("con Gemini").
 */
data class RowTitles(val resume: String, val newMovies: String, val newEpisodes: String, val because: String,
                     val top10: String = "", val top10Note: String = "", val finishSaga: String = "",
                     val upcoming: String = "", val upcomingNote: String = "", val upcomingCaption: String = "",
                     val chosen: String = "", val aiNote: String = "", val recommended: String = "", val unwatched: String = "",
                     val genres: String = "", val libraries: String = "", val live: String = "", val liveNote: String = "",
                     val listening: String = "", val games: String = "", val youtube: String = "")

/** Ages as Spain writes them: "ES-12" and "12" are 12; the US's few become the nearest Spanish ones. */
fun spanishAge(official: String?): String? {
    val raw = official?.trim()?.removePrefix("ES-")?.removePrefix("es-")?.takeIf { it.isNotEmpty() } ?: return null
    return when (raw.uppercase()) {
        "G", "TV-G", "TV-Y", "TP", "APTA", "A", "0", "ALL" -> "TP"
        "TV-Y7", "7" -> "7"
        "PG", "TV-PG", "10" -> "10"
        "12", "PG-13", "13" -> "12"
        "TV-14", "14" -> "14"
        "16", "R", "15" -> "16"
        "18", "NC-17", "TV-MA", "X" -> "18"
        else -> raw.takeIf { it.length <= 4 }
    }
}

/** "2 h 46 min", "48 min", "2 h". */
fun spokenMinutes(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> "$rest min"
        rest == 0 -> "$hours h"
        else -> "$hours h $rest min"
    }
}

/** A rating with a decimal comma: 8,1. */
fun spokenRating(rating: Float): String = String.format(java.util.Locale.forLanguageTag("es-ES"), "%.1f", rating)

/**
 * A day's picks for the carousel: the same all day, another set the next (a seeded shuffle of the
 * candidates), those with both a backdrop and a logo first.
 */
fun dailyPicks(candidates: List<Title>, day: Long, count: Int = 8): List<Title> {
    val random = java.util.Random(day * 7919L)
    val complete = candidates.filter { it.backdrop != null && it.logo != null }.shuffled(random)
    val rest = candidates.filter { it.backdrop != null && it.logo == null }.shuffled(random)
    return (complete + rest).take(count)
}

/** A title the household watched lately, which Porque viste may follow: a film, or the series of an episode. */
data class Watched(val id: UUID, val name: String)

/**
 * Porque viste «…» (Kodyfin's discovery.because): Jellyfin's titles like one watched lately, another of
 * the last [SOURCES] each day, so Inicio changes each day but not on each visit; only titles not begun,
 * none rated under [WEAK], one card per title.
 */
object Because {
    const val SOURCES = 8
    const val LIMIT = 20
    /** Kodyfin's WEAK: a suggestion rated below this is left out (one with no rating stays). */
    const val WEAK = 5f
    /** A source whose suggestions come to fewer than this gives way to the next, [TRIES] at most. */
    const val FEWEST = 4
    const val TRIES = 3

    /** The last [SOURCES] titles watched, one per film or series, today's first and the rest in turn. */
    fun sources(watched: List<Watched>, day: Long): List<Watched> {
        val recent = watched.distinctBy { it.id }.take(SOURCES)
        if (recent.isEmpty()) return emptyList()
        val start = Math.floorMod(day, recent.size.toLong()).toInt()
        return recent.drop(start) + recent.take(start)
    }

    /**
     * What the row shows of a source's suggestions, in Jellyfin's order: films and series not begun
     * ([begun]: their ids), never the source again (another copy of it is the same title), [LIMIT] at most.
     */
    fun suggestions(source: Watched, similar: List<Title>, begun: Set<UUID>, tmdbOf: (Title) -> String? = { null }): List<Title> {
        val seen = OneEach(tmdbOf)
        return similar.asSequence()
            .filter { it.kind == Kind.MOVIE || it.kind == Kind.SERIES }
            .filter { it.id != source.id && it.id !in begun && !it.name.equals(source.name, ignoreCase = true) }
            .filter { (it.rating ?: WEAK) >= WEAK }
            .filter { seen.add(it) }
            .take(LIMIT)
            .toList()
    }
}

/** The picture's kind for the player's top line: "4K · Dolby Vision", "1080p", "720p · HDR". */
fun videoKind(width: Int?, height: Int?, rangeType: String?, range: String?): String? {
    val w = width ?: 0
    val h = height ?: 0
    val size = when {
        w >= 3200 || h >= 2000 -> "4K"
        w >= 1800 || h >= 1000 -> "1080p"
        w >= 1200 || h >= 700 -> "720p"
        w > 0 -> "SD"
        else -> null
    }
    val type = rangeType.orEmpty().uppercase()
    val hdr = when {
        "DOVI" in type -> "Dolby Vision"
        "HDR10PLUS" in type || "HDR10+" in type -> "HDR10+"
        "HLG" in type -> "HLG"
        "HDR" in type || range.orEmpty().uppercase() == "HDR" -> "HDR"
        else -> null
    }
    return listOfNotNull(size, hdr).joinToString(" · ").ifEmpty { null }
}

/**
 * Whether a plot reads as English: the plot Jellyfin read before TMDb had one in Spanish (Le Rouge et le Noir, 9 December
 * 2026), which a title's page asks TMDb for again. English's little words against Spanish's, counted; a short text or a
 * mixed one is not English. Pure.
 */
object PlotLanguage {
    private val ENGLISH = setOf("the", "and", "of", "to", "in", "is", "his", "her", "their", "with", "for", "on", "that", "when",
        "who", "after", "from", "an", "by", "while", "into", "are", "was", "this", "they", "she", "it", "its", "at", "but", "be")
    // Not "de", "la" nor "del": names carry them in English plots too (Louise de Rénal, Mathilde de La Mole), and Spanish
    // has plenty of other little words
    private val SPANISH = setOf("el", "los", "las", "y", "que", "en", "un", "una", "su", "sus", "con", "por",
        "para", "se", "es", "al", "lo", "como", "pero", "tras", "cuando", "mientras", "entre", "sobre")
    /** The longest word of either list: a longer one is in neither, and is only counted. */
    private val LONGEST = (ENGLISH + SPANISH).maxOf { it.length }

    /**
     * Whether [text] reads as English: its words (runs of letters and apostrophes) hold enough of English's little words
     * and twice as many as Spanish's. Asked of every film and series Vesper makes (SpanishPlots), so a walk of the text,
     * no regular expression, and a word made only when it may be in a list.
     */
    fun looksEnglish(text: String?): Boolean {
        if (text == null) return false
        var words = 0
        var english = 0
        var spanish = 0
        var start = -1
        for (at in 0..text.length) {
            val char = if (at < text.length) text[at] else ' '
            if (char.isLetter() || char == '\'') {
                if (start < 0) start = at
                continue
            }
            if (start < 0) continue
            words++
            if (at - start <= LONGEST) {
                val word = text.substring(start, at).lowercase()
                if (word in ENGLISH) english++ else if (word in SPANISH) spanish++
            }
            start = -1
        }
        return words >= MIN_WORDS && english >= MIN_ENGLISH && english > spanish * 2
    }

    private const val MIN_WORDS = 6
    private const val MIN_ENGLISH = 3
}

/**
 * A plot as Vesper draws it: without the marks of Markdown's emphasis some plots carry. TMDb's Spanish one of Sense and
 * Sensibility (2026) reads «basada en *Sentido y sensibilidad* de Jane Austen», and the hero drew the asterisks (the
 * emulator, 9 December 2026). One to three asterisks or underscores on each side of words go and the words stay; a lone
 * one (a footnote's, a product's) and one inside a word (snake_case) stay. Asked of every title Vesper makes, so a text
 * with neither mark is only scanned. Pure.
 */
object PlotText {
    private val EMPHASIS = Regex("""(?<![\p{L}\p{N}*_\\])(\*{1,3}|_{1,3})(?=[^\s*_])(.+?)(?<=[^\s*_\\])\1(?![\p{L}\p{N}*_])""")

    /** [text] trimmed and without its emphasis marks; null when nothing is left. */
    fun shown(text: String?): String? {
        val trimmed = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if ('*' !in trimmed && '_' !in trimmed) return trimmed
        return EMPHASIS.replace(trimmed, "$2").trim().takeIf { it.isNotEmpty() }
    }

    /** The same for a text that is always there: "" for none. */
    fun plain(text: String): String = shown(text).orEmpty()
}
