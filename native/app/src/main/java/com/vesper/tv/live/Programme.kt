package com.vesper.tv.live

import androidx.annotation.StringRes
import com.vesper.tv.R
import java.text.Normalizer

/** Something on a channel, from [start] to [stop] (seconds since the epoch). */
data class Programme(
    val start: Long,
    val stop: Long,
    val title: String,
    /** The episode's own name, where the guide gives one apart from the title. */
    val subtitle: String? = null,
    /** What it is about, cut short ([Xmltv.MAX_PLOT]). */
    val plot: String? = null,
    val genre: Genre? = null,
    /** Its picture, where the guide gives one Vesper draws (Pluto's, Samsung's, the library's). */
    val art: String? = null,
    /** A library channel's Jellyfin item, which the player plays (live/Library.kt); null on every other channel. */
    val item: String? = null,
)

/** What a programme is, as the guides say it in their own words ([Genres.of]), told in Spanish. */
enum class Genre(@StringRes val label: Int) {
    FILM(R.string.genre_film),
    SERIES(R.string.genre_series),
    NEWS(R.string.genre_news),
    WEATHER(R.string.genre_weather),
    SPORT(R.string.genre_sport),
    KIDS(R.string.genre_kids),
    CARTOONS(R.string.genre_cartoons),
    ANIME(R.string.genre_anime),
    DOCUMENTARY(R.string.genre_documentary),
    REPORTS(R.string.genre_reports),
    SCIENCE(R.string.genre_science),
    ENTERTAINMENT(R.string.genre_entertainment),
    REALITY(R.string.genre_reality),
    CONTEST(R.string.genre_contest),
    TALK(R.string.genre_talk),
    DEBATE(R.string.genre_debate),
    CURRENT_AFFAIRS(R.string.genre_current_affairs),
    MUSIC(R.string.genre_music),
    CULTURE(R.string.genre_culture),
    COOKING(R.string.genre_cooking),
    TRAVEL(R.string.genre_travel),
    LEISURE(R.string.genre_leisure),
    SHOPPING(R.string.genre_shopping),
    DRAMA(R.string.genre_drama),
    COMEDY(R.string.genre_comedy),
    CRIME(R.string.genre_crime),
    TRUE_CRIME(R.string.genre_true_crime),
    SCIFI(R.string.genre_scifi),
    HORROR(R.string.genre_horror),
    ADVENTURE(R.string.genre_adventure),
    ROMANCE(R.string.genre_romance),
    SOAP(R.string.genre_soap),
}

/**
 * The guides' words for what a programme is: TDTChannels' (FILM, NEWS...), dobleM's DVB names in English ("Movie /
 * Drama", "News / Weather report"...) and Pluto's genres (in Spanish or English). A name is matched by how it starts,
 * the more particular names first; one matching nothing has no genre, and none is shown.
 */
object Genres {
    private val RULES: List<Pair<String, Genre>> = listOf(
        // dobleM's DVB content names, and TDTChannels' words
        "movie" to Genre.FILM, "film" to Genre.FILM, "pelicula" to Genre.FILM, "cine" to Genre.FILM,
        "serious" to Genre.DRAMA,
        "variety" to Genre.ENTERTAINMENT,
        "magazines" to Genre.REPORTS,
        "comedy" to Genre.COMEDY, "comedia" to Genre.COMEDY,
        "detective" to Genre.CRIME, "thriller" to Genre.CRIME, "crime" to Genre.CRIME, "crimen" to Genre.CRIME,
        "policiac" to Genre.CRIME, "suspense" to Genre.CRIME,
        "true crime" to Genre.TRUE_CRIME,
        "leisure" to Genre.LEISURE,
        "documentar" to Genre.DOCUMENTARY, "documental" to Genre.DOCUMENTARY,
        "news / weather" to Genre.WEATHER, "weather" to Genre.WEATHER,
        "news" to Genre.NEWS, "noticia" to Genre.NEWS, "informativ" to Genre.NEWS,
        "sport" to Genre.SPORT, "deporte" to Genre.SPORT,
        "tourism" to Genre.TRAVEL, "travel" to Genre.TRAVEL, "viaje" to Genre.TRAVEL,
        "advertisement" to Genre.SHOPPING, "shopping" to Genre.SHOPPING, "televenta" to Genre.SHOPPING,
        "cartoons" to Genre.CARTOONS, "animation" to Genre.CARTOONS, "animacion" to Genre.CARTOONS,
        "anime" to Genre.ANIME,
        "game show" to Genre.CONTEST, "concurso" to Genre.CONTEST, "quiz" to Genre.CONTEST,
        "music" to Genre.MUSIC, "musica" to Genre.MUSIC,
        "soap" to Genre.SOAP, "telenovela" to Genre.SOAP,
        "cooking" to Genre.COOKING, "cocina" to Genre.COOKING, "food" to Genre.COOKING,
        "social" to Genre.CURRENT_AFFAIRS,
        "children" to Genre.KIDS, "kids" to Genre.KIDS, "infantil" to Genre.KIDS, "family" to Genre.KIDS,
        "entertainment" to Genre.ENTERTAINMENT, "entretenimiento" to Genre.ENTERTAINMENT,
        "talk show" to Genre.TALK, "tertulia" to Genre.TALK,
        "science fiction" to Genre.SCIFI, "sci-fi" to Genre.SCIFI, "ciencia ficcion" to Genre.SCIFI,
        "horror" to Genre.HORROR, "terror" to Genre.HORROR,
        "discussion" to Genre.DEBATE, "debate" to Genre.DEBATE,
        "adventure" to Genre.ADVENTURE, "action" to Genre.ADVENTURE, "accion" to Genre.ADVENTURE,
        "aventura" to Genre.ADVENTURE, "western" to Genre.ADVENTURE,
        "education" to Genre.SCIENCE, "divulgacion" to Genre.SCIENCE, "science" to Genre.SCIENCE,
        "series" to Genre.SERIES, "serie" to Genre.SERIES,
        "drama" to Genre.DRAMA,
        "culture" to Genre.CULTURE, "cultura" to Genre.CULTURE, "arts" to Genre.CULTURE,
        "reality" to Genre.REALITY,
        "romance" to Genre.ROMANCE, "romantic" to Genre.ROMANCE, "romantica" to Genre.ROMANCE,
    )

    fun of(text: String?): Genre? {
        val name = fold(text ?: return null).trim()
        if (name.isEmpty()) return null
        // "entertainment programmes for 6 to 14" is the children's, before plain "entertainment"
        if (name.startsWith("entertainment programmes for") || name.startsWith("entertainment programs for")) return Genre.KIDS
        return RULES.firstOrNull { (start, _) -> name.startsWith(start) }?.second
    }

    /** Lower case without accents, spaces and signs kept: "Ciencia ficción" is "ciencia ficcion". */
    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("""\p{M}+"""), "").lowercase()
}
