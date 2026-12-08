package com.vesper.tv.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.ui.AjustesScreen
import com.vesper.tv.ui.BuscarContent
import com.vesper.tv.ui.CardMenuHost
import com.vesper.tv.ui.CardMenus
import com.vesper.tv.ui.FichaContent
import com.vesper.tv.ui.InicioContent
import com.vesper.tv.ui.ListLoad
import com.vesper.tv.ui.LocalCardMenus
import com.vesper.tv.ui.LocalPlace
import com.vesper.tv.ui.MiListaContent
import com.vesper.tv.ui.PersonaContent
import com.vesper.tv.ui.Place
import com.vesper.tv.ui.RejillaContent
import com.vesper.tv.ui.TuResumenContent
import com.vesper.tv.ui.VesperTheme
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.rememberPageMarks
import java.util.UUID

/** A screen the shots can show: its name on the command line, the rail's place it belongs to, and its content. */
internal class Screen(val name: String, val place: Place, val about: String, val content: @Composable () -> Unit)

/**
 * The screens with the shots' household (Fakes), each through the same content function the app calls once
 * its data has come, so the pixels are the app's own. Callbacks do nothing: OK on a card opens no page here.
 */
internal object Screens {
    val all = listOf(
        Screen("inicio", Place.HOME, "Inicio: carousel, apps, rows") { Inicio() },
        Screen("ficha", Place.HOME, "a film's page: its marks, Valorar's tray, its saga") { Page(Fakes.filmPage) },
        Screen("serie", Place.HOME, "a series' page: seasons, episodes, Reparto") { Page(Fakes.seriesPage, Fakes.seriesEpisodes) },
        Screen("milista", Place.MY_LIST, "Mi lista: Películas and Series") {
            MiListaContent(ListLoad.Ready(Fakes.myList), onOpen = {}, onPlace = { false }, onBack = {})
        },
        Screen("buscar", Place.SEARCH, "Buscar before typing") { Buscar("") },
        Screen("buscar-faro", Place.SEARCH, "Buscar with results for \"faro\"") { Buscar("faro") },
        Screen("persona", Place.HOME, "someone's page: Vesper's titles, a service's, the rest") {
            PersonaContent(Fakes.lucia, Fakes.bruma, Fakes.personPage, Fakes.career, onOpen = {}, onPlace = { false },
                onHome = {}, onBack = {})
        },
        Screen("rejilla", Place.MOVIES, "Películas' grid") {
            RejillaContent(Shelf.MOVIES, Fakes.shelf(), onOpen = {}, onPlace = { false }, onBack = {})
        },
        Screen("ajustes", Place.SETTINGS, "Ajustes, with invented apps and Android's pages") { Ajustes() },
        Screen("ajustes-subtitulos", Place.SETTINGS, "Ajustes › Reproducción › Aspecto de los subtítulos: its sample and choices") {
            Ajustes()
        },
        Screen("osd", Place.HOME, "the player's controls over a painted frame, its lines and invented tracks") { PlayerShot() },
        Screen("osd-pausa", Place.HOME, "the player waiting paused: its pause screen and its paused pills") { PlayerShot(PlayerCase.PAUSED) },
        Screen("osd-serie", Place.HOME, "an episode at its credits: the next episode's card, Episodios") { PlayerShot(PlayerCase.EPISODE) },
        Screen("fin", Place.HOME, "the end panel over a film's end: its ratings and Más como esta") { EndShot(series = false) },
        Screen("fin-serie", Place.HOME, "the end panel over a series' last episode: the rating alone") { EndShot(series = true) },
        Screen("menu", Place.HOME, "the cards' menus over Inicio (OK held): an app, an episode, a service's card, a film") { Inicio() },
        Screen("menu-serie", Place.HOME, "an episode's menu on its series' page") { Page(Fakes.seriesPage, Fakes.seriesEpisodes) },
        Screen("menu-ficha", Place.HOME, "the menus of a film's saga and of Más como esta") { Page(Fakes.filmPage) },
        Screen("directo", Place.LIVE, "Directo: the hero of what is on, Favoritos first, a row per group") { DirectoShot() },
        Screen("guia", Place.LIVE, "Guía: the channels' programmes on a time ruler, the focused one told above") { GuiaShot() },
        Screen("directo-reproductor", Place.LIVE, "a channel playing: its strip, and the channel list Up or Down opens") {
            LivePlayerShot()
        },
        Screen("trailer", Place.HOME, "a trailer: as it loads, then its controls over a painted frame") { TrailerShot() },
        Screen("musica", Place.MUSIC, "Música: Para ti's rows, the hero, the tabs, Buscar's keys") { MusicShot() },
        Screen("musica-album", Place.MUSIC, "an album's page in Música: its cover, its buttons, its songs") {
            MusicShot(com.vesper.tv.ui.MusicView.Page(MusicFakes.album))
        },
        Screen("musica-artista", Place.MUSIC, "an artist's page in Música: the banner, Aleatorio and Mix, their rows") {
            MusicShot(com.vesper.tv.ui.MusicView.ArtistOpen(com.vesper.tv.music.Artist("UCshotsLaria", "Laria", "", null)))
        },
        Screen("sonando", Place.MUSIC, "Sonando ahora: the cover, the controls, synced lyrics, what comes next") {
            MusicShot(com.vesper.tv.ui.MusicView.Playing)
        },
        Screen("resumen", Place.SETTINGS, "Tu resumen de noviembre, card by card (Ajustes > Inicio opens it)") {
            val (summary, titles) = remember { Fakes.resumen() }
            TuResumenContent(summary, titles, onOpen = {}, onBack = {})
        },
    )

    fun named(name: String): Screen = all.firstOrNull { it.name == name }
        ?: error("No screen \"$name\": ${all.joinToString { it.name }}")
}

/**
 * As MainActivity layers a screen: the theme, the household's look, the board's 1920 x 1080 and the place, and the
 * cards' menus over it (OK held on a card).
 */
@Composable
internal fun Stage(look: Look, place: Place, content: @Composable () -> Unit) {
    // A menu offers Ver tráiler where MainActivity can open one: the shots' stage opens nothing
    val menus = remember { CardMenus().apply { trailer = {} } }
    VesperTheme {
        CompositionLocalProvider(LocalLook provides look, LocalCardMenus provides menus) {
            Box(Modifier.fillMaxSize()) {
                Board {
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalCovered provides false, LocalPlace provides place) {
                            content()
                        }
                    }
                }
                Board { CardMenuHost(menus) }
            }
        }
    }
}

/** Inicio as InicioScreen draws it once its rows have come. */
@Composable
private fun Inicio() {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val data = remember { Fakes.inicio(context) }
    val apps = remember { Fakes.apps(context) }
    val scrims = remember(look) { Baked.heroScrims(look, scale) }
    val focusStart = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(look.ground)) {
        InicioContent(data, apps, scrims, focusStart, onPlay = { _, _ -> }, onOpen = {}, onPlace = { false }, onReady = {})
    }
}

/**
 * A title's page as FichaScreen draws it once the page has come, with its marks (Mi lista, Valorar, Marcar como
 * vista) taken from [page] as FichaScreen takes them. A pick in their trays would find no server and say so.
 */
@Composable
private fun Page(page: Ficha, episodes: Map<UUID, List<Episode>> = emptyMap()) {
    val marks = rememberPageMarks(page.title.id, page.title.kind == Kind.SERIES, page, elsewhere = false)
    FichaContent(page.title, page, marks, onPlay = { _, _ -> }, onOpen = {}, onPerson = { _, _ -> }, onPlace = { false },
        onHome = {}, onBack = {}, episodes = episodes)
}

/** Ajustes on a device that has apps and Android's settings pages, as the TV has (Device). */
@Composable
private fun Ajustes() {
    val context = LocalContext.current
    remember { Device.standIn(context) }
    AjustesScreen(onLook = {}, onPlace = { false }, onBack = {})
}

/** Buscar with [start] typed: its results come at once for "faro", none for anything else. */
@Composable
private fun Buscar(start: String) {
    var query by remember { mutableStateOf(start) }
    val faro = query.trim().equals("faro", ignoreCase = true)
    BuscarContent(query, onQuery = { query = it }, results = if (faro) Fakes.search() else null,
        outside = if (faro) Fakes.outside() else null, onOpen = {}, onPerson = {}, onPlace = { false }, onBack = {},
        onOutside = {})
}
