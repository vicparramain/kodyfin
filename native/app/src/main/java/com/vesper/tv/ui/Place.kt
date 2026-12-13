package com.vesper.tv.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.vesper.tv.R
import com.vesper.tv.ui.look.Icons

/**
 * The place a page was opened from: a title's page opened from Películas' grid is Películas', as Kodyfin
 * kept its place in every window.
 */
val LocalPlace = compositionLocalOf { Place.HOME }

/** Vesper's places: Buscar and Mi lista, the library's places, Ajustes (the dock's, the top bar's, a page's own). */
enum class Place(val icon: ImageVector, @StringRes val label: Int, val group: Int) {
    SEARCH(Icons.search, R.string.place_search, 0),
    MY_LIST(Icons.heart, R.string.place_my_list, 0),
    HOME(Icons.home, R.string.place_home, 1),
    MOVIES(Icons.film, R.string.place_movies, 1),
    SERIES(Icons.tv, R.string.place_series, 1),
    ANIME(Icons.anime, R.string.place_anime, 1),
    DOCUMENTARIES(Icons.globe, R.string.place_documentaries, 1),
    LIVE(Icons.live, R.string.place_live, 1),
    MUSIC(MusicIcons.note, R.string.place_music, 1),
    GAMES(Icons.game, R.string.place_games, 1),
    SETTINGS(Icons.gear, R.string.place_settings, 2),
}
