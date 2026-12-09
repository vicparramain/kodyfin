package com.vesper.tv.jellyfin

import java.text.Normalizer
import java.util.UUID

/**
 * A grid's titles: the rail's four (docs/redesign: Rejilla, RejillaSeries, RejillaAnime, RejillaDocumentales), or, from
 * Inicio's tiles, one library's ([Library]: Bibliotecas) or one genre's across the libraries on ([Genre]: Explorar por
 * género, Kodyfin's genre grids).
 */
sealed class Shelf {
    data object MOVIES : Shelf()
    data object SERIES : Shelf()
    data object ANIME : Shelf()
    data object DOCUMENTARIES : Shelf()

    /** One library's films or series, its grid named as its tile ([name], its prefix gone). */
    data class Library(val id: UUID, val name: String, val series: Boolean) : Shelf()

    /** One genre's films and series in every library on, by [com.vesper.tv.ai.Genres]' name ([name]). */
    data class Genre(val name: String) : Shelf()

    /** Anime, Documentales and a genre hold films and series, from every library: a pill picks one kind. */
    val mixed get() = this == ANIME || this == DOCUMENTARIES || this is Genre

    /** Opened from Inicio's tiles, not from the rail: Inicio's place stays marked, and Back goes back to it. */
    val fromInicio get() = this is Library || this is Genre

    /** Its name in the device's preferences (each grid keeps its order): the rail's as they always were. */
    val key: String
        get() = when (this) {
            MOVIES -> "MOVIES"
            SERIES -> "SERIES"
            ANIME -> "ANIME"
            DOCUMENTARIES -> "DOCUMENTARIES"
            is Library -> "library:$id"
            is Genre -> "genre:$name"
        }
}

/** A grid's order: Recién añadidas (the default), Título, Año, Valoración. */
enum class Sort { ADDED, TITLE, YEAR, RATING }

/** Anime's and Documentales' first pills: Todo, Películas, Series. */
enum class Show { ALL, MOVIES, SERIES }

/**
 * A card of a grid: the title as drawn, and what the order, the filters and the jump by letter read.
 * [is4k] holds when any version of the title is 4K; [added] is a series' newest episode's date.
 */
data class ShelfTitle(
    val title: Title,
    val order: String,
    val letter: Char,
    val played: Boolean,
    val is4k: Boolean,
    val genres: List<String>,
    val added: Long,
)

/**
 * A shelf as Jellyfin has sent it so far: its titles, one card each, the light behind the grid (the
 * newest title's backdrop, blurred by Jellyfin) and whether every page is in.
 */
data class ShelfData(val titles: List<ShelfTitle>, val ambient: String?, val done: Boolean)

/**
 * What a grid shows of its titles: its order and its filters (Sin ver, 4K, a genre, a kind), and [onlyVesper], Solo en
 * Vesper: the library's titles alone, without the free ones of the household's services after them.
 */
data class ShelfView(
    val sort: Sort = Sort.ADDED,
    val unwatched: Boolean = false,
    val only4k: Boolean = false,
    val genre: String? = null,
    val show: Show = Show.ALL,
    val onlyVesper: Boolean = false,
) {
    /** Any filter on: the grid offers Quitar filtros. */
    val filtered get() = unwatched || only4k || genre != null || show != Show.ALL || onlyVesper
}

/**
 * A grid's titles, ordered and filtered on the device: Jellyfin sends a shelf's titles once, and every
 * order, filter, count and letter is worked out here at once (Kodyfin's grid, kodyfin.grid).
 */
object Shelves {
    /** The jump by letter, as the letters run down the right: titles that start with anything else last. */
    const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#"
    const val OTHER = '#'

    /** Library names (their words) and genres that make Anime and Documentales (Kodyfin's CATEGORIES). */
    val LIBRARY_WORDS = mapOf(
        Shelf.ANIME to listOf("anime"),
        Shelf.DOCUMENTARIES to listOf("documental", "documentales", "documentary", "documentaries"),
    )
    val GENRES = mapOf(
        Shelf.ANIME to listOf("Anime"),
        Shelf.DOCUMENTARIES to listOf("Documental", "Documentary"),
    )

    // Leading articles the title order passes over: "El Padrino" goes under P, "The Batman" under B
    private val ARTICLES = setOf("el", "la", "los", "las", "lo", "un", "una", "unos", "unas", "the", "a", "an")

    /**
     * "¡Vámonos, Peña!" -> "vamonos, pena!": how the title order compares names. No case or accents,
     * nothing before the first letter or digit, no leading article when something follows it.
     */
    fun orderKey(name: String): String {
        val plain = Normalizer.normalize(name, Normalizer.Form.NFKD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            .lowercase()
        val key = plain.dropWhile { !it.isLetterOrDigit() }
        val word = key.substringBefore(' ', "")
        if (word.isNotEmpty() && word in ARTICLES) {
            val rest = key.substringAfter(' ').dropWhile { !it.isLetterOrDigit() }
            if (rest.isNotEmpty()) return rest
        }
        return key
    }

    /** The letter an [orderKey] goes under: A to Z, else [OTHER]. */
    fun letterOf(key: String): Char {
        val first = key.firstOrNull() ?: return OTHER
        return if (first in 'a'..'z') first.uppercaseChar() else OTHER
    }

    /**
     * One card per title (its name and year, or its TMDb id by [tmdbOf]): the 4K version shown when there is one, 4K if
     * any is. Its watched mark is its page's: a film's when any copy is watched, a series' its own (each copy of a series
     * holds its own episodes, and its page says what the household watched of those).
     */
    fun merge(titles: List<ShelfTitle>, tmdbOf: (Title) -> String? = { null }): List<ShelfTitle> {
        val groups = LinkedHashMap<String, ShelfTitle>()
        // Each key a title goes by, to its group's: a copy named otherwise joins the group by its TMDb id
        val groupOf = HashMap<String, String>()
        for (each in titles) {
            val keys = listOfNotNull(each.title.sameTitle(), tmdbOf(each.title))
            val key = keys.firstNotNullOfOrNull { groupOf[it] } ?: keys.first()
            keys.forEach { groupOf.putIfAbsent(it, key) }
            val kept = groups[key]
            groups[key] = when {
                kept == null -> each
                each.is4k && !kept.is4k -> each.copy(played = playedOf(each, kept), added = maxOf(kept.added, each.added))
                else -> kept.copy(is4k = kept.is4k || each.is4k, played = playedOf(kept, each),
                    added = maxOf(kept.added, each.added))
            }
        }
        return groups.values.toList()
    }

    /** The card [shown] of a title also listed as [other]: a film watched in one version is watched. */
    private fun playedOf(shown: ShelfTitle, other: ShelfTitle): Boolean =
        shown.played || (shown.title.kind == Kind.MOVIE && other.played)

    /** The titles a view shows, in its order. */
    fun apply(all: List<ShelfTitle>, view: ShelfView): List<ShelfTitle> =
        sort(filter(all, view, genre = true), view.sort)

    private fun filter(all: List<ShelfTitle>, view: ShelfView, genre: Boolean): List<ShelfTitle> = all.filter {
        (!view.unwatched || !it.played) && (!view.only4k || it.is4k) &&
            (!genre || view.genre == null || view.genre in it.genres) &&
            when (view.show) {
                Show.ALL -> true
                Show.MOVIES -> it.title.kind == Kind.MOVIE
                Show.SERIES -> it.title.kind == Kind.SERIES
            }
    }

    private val byTitle = compareBy<ShelfTitle>({ it.letter == OTHER }, { it.order })

    fun sort(titles: List<ShelfTitle>, sort: Sort): List<ShelfTitle> = when (sort) {
        Sort.ADDED -> titles.sortedWith(compareByDescending<ShelfTitle> { it.added }.then(byTitle))
        Sort.TITLE -> titles.sortedWith(byTitle)
        Sort.YEAR -> titles.sortedWith(compareByDescending<ShelfTitle> { it.title.year ?: 0 }.then(byTitle))
        Sort.RATING -> titles.sortedWith(compareByDescending<ShelfTitle> { it.title.rating ?: 0f }.then(byTitle))
    }

    /**
     * The genres the panel offers, with how many titles each would leave with the other filters on, by
     * name (Spanish order: accents as their letter).
     */
    fun genres(all: List<ShelfTitle>, view: ShelfView): List<Pair<String, Int>> {
        val counts = HashMap<String, Int>()
        for (each in filter(all, view, genre = false)) for (genre in each.genres) counts[genre] = (counts[genre] ?: 0) + 1
        return counts.entries.sortedBy { orderKey(it.key) }.map { it.key to it.value }
    }

    /** Where each letter's titles start in a list in title order; a letter with none is absent. */
    fun letters(shown: List<ShelfTitle>): Map<Char, Int> {
        val first = LinkedHashMap<Char, Int>()
        shown.forEachIndexed { index, each -> if (each.letter !in first) first[each.letter] = index }
        return first
    }
}
