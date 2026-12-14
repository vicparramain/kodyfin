package com.vesper.tv.shots

import androidx.compose.ui.graphics.asImageBitmap
import com.vesper.tv.apps.AllApp
import com.vesper.tv.apps.AppGroup
import com.vesper.tv.ui.TodasLasApps
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.vesper.tv.dream.DreamStore
import com.vesper.tv.dream.Reposo
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.LibraryPrefs
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.marathon.Marathons
import com.vesper.tv.marathon.Plan
import com.vesper.tv.marathon.PlanEpisode
import com.vesper.tv.marathon.PlanReads
import com.vesper.tv.marathon.PlanWords
import com.vesper.tv.ui.AiRow
import com.vesper.tv.ui.AjustesScreen
import com.vesper.tv.ui.BuscarContent
import com.vesper.tv.ui.SearchTop
import com.vesper.tv.ui.CardMenuHost
import com.vesper.tv.ui.CardMenus
import com.vesper.tv.ui.FichaContent
import com.vesper.tv.ui.InicioContent
import com.vesper.tv.ui.ListLoad
import com.vesper.tv.ui.LocalCardMenus
import com.vesper.tv.ui.LocalPlace
import com.vesper.tv.ui.PersonaContent
import com.vesper.tv.ui.Place
import com.vesper.tv.ui.RejillaContent
import com.vesper.tv.ui.TuResumenContent
import com.vesper.tv.ui.VesperTheme
import com.vesper.tv.ui.capsuleKeys
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.rememberPageMarks
import java.time.LocalDateTime
import java.util.UUID
import com.vesper.tv.ui.look.edgeBumps

/** A screen the shots can show: its name on the command line, the rail's place it belongs to, and its content. */
internal class Screen(val name: String, val place: Place, val about: String, val content: @Composable () -> Unit)

/**
 * The screens with the shots' household (Fakes), each through the same content function the app calls once
 * its data has come, so the pixels are the app's own. Callbacks do nothing: OK on a card opens no page here.
 */
internal object Screens {
    val all = listOf(
        Screen("inicio", Place.HOME, "Inicio: carousel, apps, rows (Ahora en directo, Explorar por género, Bibliotecas...)") { Inicio() },
        Screen("inicio-filas", Place.HOME, "Inicio's every row, Down held from the dock as it shows: the rows it fills itself come all the same") {
            Inicio()
        },
        Screen("inicio-puntos", Place.HOME, "Inicio's carousel dots: one a pick, the pick's filling over its 12 s, again from empty with the next") {
            Inicio()
        },
        Screen("inicio-movimiento", Place.HOME, "Inicio's moves frame by frame: the shelves opening, row to row, along a row, a held key, back to the dock") {
            Inicio()
        },
        Screen("inicio-tarde", Place.HOME, "Inicio según la hora in the evening: Para esta noche leads the carousel, film suggestions next") {
            Inicio(EVENING)
        },
        Screen("inicio-proximamente", Place.HOME, "Inicio's Próximamente: Jellyfin's series first, then a series on Netflix and a film of Mi lista coming to Prime Video") {
            Inicio()
        },
        Screen("inicio-escuchando", Place.HOME, "Inicio while music plays: Seguir escuchando first, its covers square and whole") {
            Inicio(listening = true)
        },
        Screen("inicio-ia", Place.HOME, "Inicio's ¿Qué vemos? on the clock's capsule while music plays: Up from Ver ficha, Right to the mark") {
            Inicio(listening = true, ask = true)
        },
        Screen("inicio-ia-reloj", Place.HOME, "Inicio's ¿Qué vemos? beside the time alone, no music: Up from Ver ficha and Down back") {
            Inicio(ask = true)
        },
        Screen("inicio-sin-caratula", Place.HOME, "Inicio with titles that have no picture: posters with their name, cards with their tone") {
            Inicio(bare = true)
        },
        Screen("inicio-sinopsis", Place.HOME, "Inicio's plots: the pick's at rest, the focused card's over the shelves; a film, a series, an episode; long, short, none") {
            Inicio()
        },
        Screen("inicio-menos-animaciones", Place.HOME, "Inicio with Menos animaciones: the focused card keeps its size, a ring tells it") {
            LessMotion { Inicio() }
        },
        Screen("inicio-servicios", Place.HOME, "Inicio with the TV's apps: Seguir viendo's cards of Filmin, Netflix and Prime Video, Recomendado en YouTube") {
            Inicio(tv = true)
        },
        Screen("inicio-maraton", Place.HOME, "Inicio while a Plan de maratón runs: its series first in Seguir viendo, the day's share said") {
            Inicio(plan = true)
        },
        Screen("inicio-luna", Place.HOME, "Inicio while a sleep timer runs: the moon chip beside the clock's capsule, its menu") {
            Inicio(sleep = true)
        },
        Screen("inicio-solo", Place.HOME, "Inicio with the apps alone (the wizard's Ahora no, a fresh install): Vesper's welcome, the dock") {
            Inicio(solo = true)
        },
        Screen("inicio-sin-jellyfin", Place.HOME, "Inicio before Vesper has a Jellyfin: the top bar, its sentence on glass where the rows start, the focus on Ajustes") {
            Box(Modifier.fillMaxSize().background(LocalLook.current.ground)) {
                com.vesper.tv.ui.InicioWithoutJellyfin(remember { FocusRequester() }, onPlace = { false })
            }
        },
        Screen("todas-las-apps", Place.HOME, "Todas las apps (the dock's Apps): Tus apps en Inicio's chips, each section's cards, one hidden") {
            AllAppsStage()
        },
        Screen("capsula", Place.HOME, "the clock's glass capsule over the brightest and darkest pictures: the time alone, with the music, with a pad") {
            CapsuleShot()
        },
        Screen("inicio-ambiente", Place.HOME, "Inicio's atmospheres, a still frame of each: rain first, Menu to the next (AtmosphereShots)") {
            AtmosphereStage { Inicio() }
        },
        Screen("ajustes-ambiente", Place.SETTINGS, "Ajustes › Pantalla y aspecto's Ambiente: its eight choices, Según el tiempo's rain now") {
            RainyAtmosphere { Ajustes() }
        },
        Screen("ajustes-inicio", Place.SETTINGS, "Ajustes › Inicio: the rows, Inicio según la hora, Bibliotecas de Jellyfin") {
            Ajustes()
        },
        Screen("ficha", Place.HOME, "a film's page: its pills and round pills, Valorar's three, Reparto, its saga, Más como esta") { Page(Fakes.filmPage) },
        Screen("ficha-desborde", Place.HOME, "a film's page with the longest of everything: its name, director, facts and pills") {
            LongPage(Fakes.longFilmPage)
        },
        Screen("serie-desborde", Place.HOME, "a series' page with the longest of everything: fourteen seasons, a long episode, its round pills") {
            LongPage(Fakes.longSeriesPage, Fakes.longSeriesEpisodes)
        },
        Screen("ficha-larga", Place.HOME, "a film's page whose plot runs past its three lines: Leer más and its text") {
            Page(Fakes.filmPage.copy(title = Fakes.altamar2.copy(overview = Fakes.LONG_PLOT)))
        },
        Screen("serie-proximamente", Place.HOME, "a followed series' page saying when its next episode comes, its plot on the line after") {
            Page(Fakes.seriesPage, Fakes.seriesEpisodes, coming = true)
        },
        Screen("serie-larga", Place.HOME, "a series' plot past its two lines, its whole text taller than its room") {
            Page(Fakes.seriesPage.copy(title = Fakes.bruma.copy(overview = Fakes.LONGER_PLOT)), Fakes.seriesEpisodes)
        },
        Screen("ficha-version", Place.HOME, "a film in three libraries, begun: Elegir versión and its two steps") {
            Page(Fakes.versionPage)
        },
        Screen("serie", Place.HOME, "a series' page: seasons, episodes, Reparto") { Page(Fakes.seriesPage, Fakes.seriesEpisodes) },
        Screen("serie-maraton", Place.HOME, "a series' Plan de maratón: its goals with their pace, Otra fecha, the plan made") {
            MarathonSeries(running = false)
        },
        Screen("serie-tu-maraton", Place.HOME, "Tu maratón: where a series' plan stands, Cambiar la fecha, Cancelar el plan") {
            MarathonSeries(running = true)
        },
        Screen("milista", Place.MY_LIST, "Mi lista: Películas and Series") { MyListShot(ListLoad.Ready(Fakes.myList)) },
        Screen("milista-sin-caratula", Place.MY_LIST, "Mi lista with titles Jellyfin keeps no picture of: Vesper's own covers") {
            MyListShot(ListLoad.Ready(Fakes.bare(Fakes.myList)))
        },
        Screen("milista-musica", Place.MY_LIST, "Mi lista's music after Películas and Series: Emisoras, Álbumes, Listas, Artistas, Pódcasts") {
            MyListShot(ListLoad.Ready(Fakes.myList), music = true)
        },
        Screen("milista-vacia", Place.MY_LIST, "Mi lista with nothing in it: its sentence on glass over what lay under it") {
            UnderArt()
            MyListShot(ListLoad.Ready(com.vesper.tv.jellyfin.MyList(emptyList(), emptyList())))
        },
        Screen("milista-sin-jellyfin", Place.MY_LIST, "Mi lista before Vesper has a Jellyfin: its name, its sentence on glass, where to connect it") {
            UnderArt()
            MyListShot(ListLoad.NotConfigured)
        },
        Screen("buscar", Place.SEARCH, "Buscar before typing: this week's Top 10 where the results come") { Buscar("") },
        Screen("buscar-vacio", Place.SEARCH, "Buscar before typing on a fresh install, no Top 10 yet: its sentence on glass") {
            Buscar("", withTop = false)
        },
        Screen("buscar-faro", Place.SEARCH, "Buscar with results for \"faro\"") { Buscar("faro") },
        Screen("buscar-escuchando", Place.SEARCH, "Buscar listening, Vesper's own: the voice's bars, Te escucho, then the words as they come") {
            DisposableEffect(Unit) {
                com.vesper.tv.ui.VoiceInput.standIn = com.vesper.tv.ui.VoiceInput.Heard("una de piratas con tormenta", .62f)
                onDispose { com.vesper.tv.ui.VoiceInput.standIn = null }
            }
            Buscar("")
        },
        Screen("buscar-todo", Place.SEARCH, "Buscar with every kind of result: Para lo que pides, films, series and people") {
            BuscarAll()
        },
        Screen("persona", Place.HOME, "someone's page: Vesper's titles, a service's, the rest") {
            PersonaContent(Fakes.lucia, Fakes.bruma, Fakes.personPage, Fakes.career, onOpen = {}, onPlace = { false },
                onHome = {}, onBack = {})
        },
        Screen("persona-desborde", Place.HOME, "someone's page with the longest of everything: name, place, life, parts") {
            PersonaContent(Fakes.longPerson, Fakes.longFilm, Fakes.longPersonPage, Fakes.longCareer, onOpen = {},
                onPlace = { false }, onHome = {}, onBack = {})
        },
        Screen("rejilla", Place.MOVIES, "Películas' grid") {
            FirstOrder()
            UnderArt()
            RejillaContent(Shelf.MOVIES, Fakes.shelf(), onOpen = {}, onPlace = { false }, onBack = {})
        },
        Screen("rejilla-gratis", Place.MOVIES, "Películas' grid with Gratis en tus servicios after Jellyfin's titles") {
            FirstOrder()
            UnderArt()
            RejillaContent(Shelf.MOVIES, Fakes.shelf(), onOpen = {}, onPlace = { false }, onBack = {}, free = Fakes.freeShelf())
        },
        Screen("rejilla-series", Place.SERIES, "Series' grid: what is new on a series' poster, and Anime's kinds") {
            remember {
                com.vesper.tv.ui.Freshness.standIn(mapOf(Fakes.bruma.id to com.vesper.tv.jellyfin.Fresh.EPISODE,
                    Fakes.cronistas.id to com.vesper.tv.jellyfin.Fresh.SEASON))
            }
            FirstOrder()
            UnderArt()
            RejillaContent(Shelf.ANIME, Fakes.seriesShelf(), onOpen = {}, onPlace = { false }, onBack = {})
        },
        Screen("rejilla-vacia", Place.MOVIES, "a grid with nothing in it: the sentence on glass where its posters come") {
            UnderArt()
            RejillaContent(Shelf.DOCUMENTARIES, com.vesper.tv.jellyfin.ShelfData(emptyList(), null, done = true), onOpen = {},
                onPlace = { false }, onBack = {})
        },
        Screen("rejilla-sin-jellyfin", Place.MOVIES, "a grid before Vesper has a Jellyfin: the sentence on glass, where to connect it") {
            UnderArt()
            val context = LocalContext.current
            RejillaContent(Shelf.MOVIES, null, onOpen = {}, onPlace = { false }, onBack = {},
                problem = context.getString(com.vesper.tv.R.string.no_jellyfin),
                problemNote = context.getString(com.vesper.tv.R.string.no_jellyfin_line))
        },
        Screen("directo-gratis", Place.LIVE, "Directo's channels of the free services: Rakuten TV's, RTVE Play's, Mediaset's, Plex's") {
            DirectoShot()
        },
        Screen("ajustes", Place.SETTINGS, "Ajustes, with invented apps and Android's pages") {
            Ajustes()
            RestStandIn()
        },
        Screen("kit", Place.SETTINGS, "Vesper Home's pieces (ui/look/Cinema.kt), each at rest and focused") { KitBoard() },
        Screen("ajustes-filas", Place.SETTINGS, "Ajustes › Reproducción's rows, the focus moving along them") { Ajustes() },
        Screen("ajustes-subtitulos", Place.SETTINGS, "Ajustes › Reproducción › Aspecto de los subtítulos: its sample and choices") {
            Ajustes()
        },
        Screen("ajustes-movil", Place.SETTINGS, "Ajustes › Vesper en el móvil: its QR code, an invented address and code, two phones") {
            Ajustes(phone = com.vesper.tv.phone.PhoneState("http://192.168.1.20:8093", "482913", paired = 2))
        },
        Screen("ajustes-trakt", Place.SETTINGS, "Ajustes › Trakt with an invented account: its name, the sync, Desconectar's question") {
            Ajustes(trakt = TraktCase.CONNECTED)
        },
        Screen("ajustes-trakt-conectar", Place.SETTINGS, "Ajustes › Trakt with no account: Conectar Trakt and its code, invented") {
            Ajustes(trakt = TraktCase.NONE)
        },
        Screen("ajustes-sonido", Place.SETTINGS, "Ajustes › Sonido with an invented soundbar: its switches, Por la noche, the hours") {
            SoundbarStandIn(SoundbarCase.FOUND)
            Ajustes()
        },
        Screen("ajustes-sonido-ninguna", Place.SETTINGS, "Ajustes › Sonido with no soundbar on the network") {
            SoundbarStandIn(SoundbarCase.NONE)
            Ajustes()
        },
        Screen("ajustes-sonido-buscando", Place.SETTINGS, "Ajustes › Sonido while a search for the soundbar runs") {
            SoundbarStandIn(SoundbarCase.LOOKING)
            Ajustes()
        },
        Screen("ajustes-sonido-rechazo", Place.SETTINGS, "Ajustes › Sonido as the soundbar stopped answering a flip") {
            SoundbarStandIn(SoundbarCase.REFUSED)
            Ajustes()
        },
        Screen("ajustes-largo", Place.SETTINGS, "Ajustes with long invented values: an account's name, a soundbar, a city, libraries") {
            AjustesLong()
        },
        Screen("osd", Place.HOME, "the player's controls over a painted frame, its lines and invented tracks") { PlayerShot() },
        Screen("osd-barra", Place.HOME, "Audio y subtítulos with an invented soundbar: Barra de sonido's two switches") {
            SoundbarStandIn(SoundbarCase.FOUND)
            PlayerShot()
        },
        Screen("osd-pausa", Place.HOME, "the player waiting paused: its pause screen and its paused pills") { PlayerShot(PlayerCase.PAUSED) },
        Screen("osd-ponme", Place.HOME, "Ponme al día's offer over a film resumed twelve days after it was left, and its recap") {
            PlayerShot(PlayerCase.OFFER)
        },
        Screen("osd-serie", Place.HOME, "an episode at its credits: the next episode's card, Episodios") { PlayerShot(PlayerCase.EPISODE) },
        Screen("osd-sigues", Place.HOME, "the third episode in a row at its credits: the next episode's card asks ¿Sigues ahí?") {
            PlayerShot(PlayerCase.EPISODE, chain = 2)
        },
        Screen("osd-numerados", Place.HOME, "a film whose chapters only number themselves, with no pictures: Capítulos' plain rows") {
            PlayerShot(PlayerCase.NUMBERED)
        },
        Screen("osd-letrero", Place.HOME, "the player's lines with a sign at the top, as the controls come and go") {
            PlayerShot(subs = SubsCase.SIGN)
        },
        Screen("osd-pgs", Place.HOME, "a PGS picture at the picture's foot, as the controls come and go") {
            PlayerShot(subs = SubsCase.PICTURE)
        },
        Screen("osd-ass", Place.HOME, "libass's lines (a sign at the top, dialogue at the foot), as the controls come and go") {
            PlayerShot(subs = SubsCase.ASS)
        },
        Screen("fin", Place.HOME, "the end panel over a film's end: its ratings and Más como esta") { EndShot(series = false) },
        Screen("fin-serie", Place.HOME, "the end panel over a series' last episode: the rating alone") { EndShot(series = true) },
        Screen("menu", Place.HOME, "the cards' menus over Inicio (OK held): an app, an episode, a service's card, a film") { Inicio() },
        Screen("menu-serie", Place.HOME, "an episode's menu on its series' page") { Page(Fakes.seriesPage, Fakes.seriesEpisodes) },
        Screen("menu-ficha", Place.HOME, "the menus of a film's saga and of Más como esta") { Page(Fakes.filmPage) },
        Screen("directo", Place.LIVE, "Directo: the hero of what is on, Favoritos first, a row per group") { DirectoShot() },
        Screen("guia", Place.LIVE, "Guía: the channels' programmes on a time ruler, the focused one told above") { GuiaShot() },
        Screen("guia-media", Place.LIVE, "Guía two and a half minutes past a half hour: the line of now's dot by the ruler's first time") {
            GuiaShot(now = LiveFakes.now / 1800 * 1800 + 150)
        },
        Screen("directo-preparando", Place.LIVE, "Directo on a fresh install: its first channels on their way, the loading mark") {
            UnderArt()
            DirectoShot(empty = true, preparing = true)
        },
        Screen("directo-vacio", Place.LIVE, "Directo with no channel to offer: its sentence over what lay under the page") {
            UnderArt()
            DirectoShot(empty = true)
        },
        Screen("directo-reproductor", Place.LIVE, "a channel playing: its strip, and the channel list Up or Down opens") {
            LivePlayerShot()
        },
        Screen("directo-audio", Place.LIVE, "a channel playing: Audio y subtítulos, which Right opens over it") {
            LivePlayerShot()
        },
        Screen("aviso", Place.LIVE, "a reminder told in Vesper: a programme starting, over Directo") { NoticeShot(video = false) },
        Screen("aviso-video", Place.HOME, "a reminder told over the player: an episode that reached Vesper") { NoticeShot(video = true) },
        Screen("juegos", Place.GAMES, "Juegos: the hero of the game in focus, Seguir jugando, a row per console") { JuegosShot() },
        Screen("juegos-sonando", Place.GAMES, "Juegos while a song plays: Up from its buttons reaches the clock's capsule") {
            remember { MusicFakes.preset() }
            JuegosShot()
        },
        Screen("juegos-permiso", Place.GAMES, "Juegos without All files access: what to do") {
            UnderArt()
            JuegosShot(com.vesper.tv.games.Access.MISSING)
        },
        Screen("juegos-vacio", Place.GAMES, "Juegos with its folder read and no game in it yet") {
            UnderArt()
            JuegosEmptyShot(com.vesper.tv.games.Access.GRANTED, com.vesper.tv.games.Library(emptyList()))
        },
        Screen("juegos-carga", Place.GAMES, "Juegos as its folder is first read: the loading mark where the rows come") {
            UnderArt()
            JuegosEmptyShot(com.vesper.tv.games.Access.UNKNOWN, null)
        },
        Screen("juegos-pausa", Place.GAMES, "a game's pause over its frozen frame, and Cargar partida") { JuegosPauseShot() },
        Screen("trailer", Place.HOME, "a trailer: as it loads, then its controls over a painted frame") { TrailerShot() },
        Screen("musica", Place.MUSIC, "Música: Para ti's rows, the hero, the tabs, Buscar's keys") { MusicShot() },
        Screen("musica-album", Place.MUSIC, "an album's page in Música: its cover, its buttons (Mi lista's heart last), its songs") {
            MusicShot(com.vesper.tv.ui.MusicView.Page(MusicFakes.album))
        },
        Screen("musica-artista", Place.MUSIC, "an artist's page in Música: the banner, Aleatorio, Mix and Mi lista's heart, their rows") {
            MusicShot(com.vesper.tv.ui.MusicView.ArtistOpen(com.vesper.tv.music.Artist("UCshotsLaria", "Laria", "", null)))
        },
        Screen("sonando", Place.MUSIC, "Sonando ahora: the cover, its names to open, the controls, synced lyrics, what comes next") {
            MusicShot(com.vesper.tv.ui.MusicView.Playing)
        },
        Screen("sonando-pausa", Place.MUSIC, "Sonando ahora paused: Reproducir in the pill Pausa had, nothing moved") {
            MusicShot(com.vesper.tv.ui.MusicView.Playing, playing = false)
        },
        Screen("sonando-me-gusta", Place.MUSIC, "Sonando ahora signed in: Me gusta last of the row, the song not liked yet") {
            MusicShot(com.vesper.tv.ui.MusicView.Playing, liked = false)
        },
        Screen("sonando-te-gusta", Place.MUSIC, "Sonando ahora signed in, the song liked: Me gusta's thumb filled") {
            MusicShot(com.vesper.tv.ui.MusicView.Playing, liked = true)
        },
        Screen("musica-radio", Place.MUSIC, "Radio en directo in Para ti: its stations' logos, the hero telling one") { RadioShot() },
        Screen("sonando-radio", Place.MUSIC, "a station on air: its logo, what its stream says, Pausa, Mi lista's heart, Emisoras") {
            RadioShot(com.vesper.tv.ui.MusicView.Playing)
        },
        Screen("musica-podcasts", Place.MUSIC, "Pódcasts in Para ti, under Radio en directo: the one followed first") { PodcastShot() },
        Screen("musica-podcast", Place.MUSIC, "a podcast's page: Reproducir, Mi lista's heart, its episodes' days, lengths and progress") {
            PodcastShot(com.vesper.tv.ui.MusicView.PodcastOpen(PodcastFakes.podcasts[0]))
        },
        Screen("musica-podcasts-youtube", Place.MUSIC, "the Pódcasts tab with YouTube's: Tus pódcasts, Episodios nuevos (wide, watched in part or whole), YouTube's rows") {
            TubePodcastShot()
        },
        Screen("sonando-podcast-video", Place.MUSIC, "a YouTube episode in Sonando ahora: its wide picture, and Ver vídeo after 30 s on") {
            TubePodcastShot(sonando = true)
        },
        Screen("sonando-podcast", Place.MUSIC, "an episode in Sonando ahora: its podcast's name, 15 s back, Pausa, 30 s on, the heart, its notes") {
            PodcastShot(com.vesper.tv.ui.MusicView.Playing)
        },
        Screen("resumen", Place.SETTINGS, "Tu resumen de noviembre as a story, card by card (Ajustes > Inicio opens it)") {
            val (summary, titles) = remember { Fakes.resumen() }
            TuResumenContent(summary, titles, onBack = {})
        },
        // Inicio en reposo, the screensaver (dream/Reposo.kt): it makes its own board from the device's density, as Android's
        // dream hosts it, not from Stage's board; at a fixed midday, so its pace and tone are the day's; the shots' sky
        Screen("reposo", Place.HOME, "Inicio en reposo, the dim: Inicio's pick dimmed, its name in capitals, the clock with the weather and the date") {
            val context = LocalContext.current
            val device = context.resources.displayMetrics.density
            val kept = remember { DreamStore.keepInicio(context, Fakes.inicio(context)); restSky(context); true }
            if (kept) CompositionLocalProvider(LocalDensity provides Density(device, 1f)) { Reposo(at = REPOSO_AT) }
        },
        Screen("reposo-musica", Place.HOME, "Inicio en reposo while music plays: the song under the date") {
            val context = LocalContext.current
            val device = context.resources.displayMetrics.density
            val kept = remember {
                DreamStore.keepInicio(context, Fakes.inicio(context))
                restSky(context)
                com.vesper.tv.music.MusicHub.preset(MusicFakes.songs, 0)
                true
            }
            if (kept) CompositionLocalProvider(LocalDensity provides Density(device, 1f)) { Reposo(at = REPOSO_AT) }
        },
        Screen("reposo-vacio", Place.HOME, "Inicio en reposo before Inicio first listed (a fresh install): Inicio's sky, dimmed, and the clock") {
            val context = LocalContext.current
            val device = context.resources.displayMetrics.density
            val cleared = remember { java.io.File(context.filesDir, "dream_inicio.json").delete(); restSky(context); true }
            if (cleared) CompositionLocalProvider(LocalDensity provides Density(device, 1f)) { Reposo(at = REPOSO_AT) }
        },
        // Ajustes › Reposo (ui/AjustesReposo.kt) over the TV's invented times; its choices write Robolectric's settings alone
        Screen("ajustes-reposo", Place.SETTINGS, "Ajustes › Reposo: Ver ahora, Atenuar tras, Apagar la tele tras and what else decides it") {
            Ajustes()
            RestStandIn()
        },
        Screen("ajustes-reposo-sin-permiso", Place.SETTINGS, "Ajustes › Reposo where Vesper may not change the TV's settings (the PC's emulator)") {
            Ajustes()
            RestStandIn(granted = false)
        },
        // The loading mark (LoadingShots)
        Screen("marca", Place.HOME, "the loading mark alone, its three sizes on the page and over a picture; OK starts and ends a wait") {
            MarkShot()
        },
        Screen("espera", Place.HOME, "the player before the next episode's first frame: its dimmed backdrop, logo and the mark") {
            WaitShot(opening = true)
        },
        Screen("espera-carga", Place.HOME, "the player waiting for data mid-play (a seek, a slow network): the mark over the picture") {
            WaitShot(opening = false)
        },
        Screen("ficha-carga", Place.HOME, "a film's page while Jellyfin answers: its head, the mark where its rows come") {
            LoadingPage(Fakes.filmPage.title)
        },
        Screen("serie-carga", Place.HOME, "a series' page while Jellyfin answers: the mark where its episodes come") {
            LoadingPage(Fakes.seriesPage.title)
        },
        Screen("persona-carga", Place.HOME, "someone's page while Jellyfin answers: the mark where Para ver comes") {
            PersonaContent(Fakes.lucia, Fakes.bruma, page = null, career = null, onOpen = {}, onPlace = { false }, onHome = {},
                onBack = {}, loading = true)
        },
        Screen("milista-carga", Place.MY_LIST, "Mi lista before its first answer: its name and the mark, over what lay under it") {
            UnderArt()
            MyListShot(ListLoad.Loading)
        },
        Screen("rejilla-carga", Place.MOVIES, "Películas' grid before its first titles: the mark where they come") {
            UnderArt()
            RejillaContent(Shelf.MOVIES, null, onOpen = {}, onPlace = { false }, onBack = {}, loading = true)
        },
        Screen("buscar-ia", Place.SEARCH, "Buscar while Gemini answers a request: Para lo que pides' places and the mark") {
            AskingShot()
        },
        Screen("asistente", Place.HOME, "the first-run wizard's Bienvenida: what it does, the mode, Empezar") {
            SetupShots.Wizard(SetupShots.Case.WELCOME)
        },
        Screen("asistente-buscando", Place.HOME, "the wizard looking for Jellyfin on the home network") {
            SetupShots.Wizard(SetupShots.Case.SEARCHING)
        },
        Screen("asistente-encontrado", Place.HOME, "the wizard with two Jellyfin found on the home network") {
            SetupShots.Wizard(SetupShots.Case.FOUND)
        },
        Screen("asistente-ninguno", Place.HOME, "the wizard with no Jellyfin found: type it or send it from the phone") {
            SetupShots.Wizard(SetupShots.Case.NONE)
        },
        Screen("asistente-escribir", Place.HOME, "the wizard's address typed on the TV") {
            SetupShots.Wizard(SetupShots.Case.TYPING)
        },
        Screen("asistente-problema", Place.HOME, "the wizard when nothing answers at the address given") {
            SetupShots.Wizard(SetupShots.Case.PROBLEM)
        },
        Screen("asistente-codigo", Place.HOME, "Quick Connect's code waiting for the phone's approval") {
            SetupShots.Wizard(SetupShots.Case.CODE)
        },
        Screen("asistente-contrasena", Place.HOME, "the user name and password, Quick Connect off, the last try refused") {
            SetupShots.Wizard(SetupShots.Case.PASSWORD)
        },
        Screen("asistente-movil", Place.HOME, "the phone's page for the address: its QR code, its address and the TV's code") {
            SetupShots.Wizard(SetupShots.Case.PHONE)
        },
        Screen("asistente-sesion", Place.HOME, "the wizard signed in: Hola, and Seguir") {
            SetupShots.Wizard(SetupShots.Case.SIGNED_IN)
        },
        Screen("asistente-claves", Place.HOME, "the keys from the phone: its page's QR code, TMDb's key just come") {
            SetupShots.Wizard(SetupShots.Case.KEYS)
        },
        Screen("asistente-trakt", Place.HOME, "the wizard's Trakt step: Conectar, and Trakt's code over the wizard") {
            SetupShots.Wizard(SetupShots.Case.TRAKT)
        },
        Screen("asistente-trakt-conectado", Place.HOME, "Trakt connected in the wizard: whether to sync what is watched") {
            SetupShots.Wizard(SetupShots.Case.TRAKT_SYNC)
        },
        Screen("asistente-mando", Place.HOME, "the wizard's phone step: Vesper en el móvil's QR code and what the phone does") {
            SetupShots.Wizard(SetupShots.Case.PAIR)
        },
        Screen("asistente-listo", Place.HOME, "the wizard's Listo: where Vesper signs in and with which keys") {
            SetupShots.Wizard(SetupShots.Case.DONE)
        },
        Screen("asistente-otra-vez", Place.SETTINGS, "the wizard opened again from Ajustes: the Jellyfin Vesper has") {
            SetupShots.Wizard(SetupShots.Case.CURRENT)
        },
        Screen("asistente-conectando", Place.HOME, "the wizard checking the address given: what it does, and the loading mark") {
            SetupShots.Wizard(SetupShots.Case.CHECKING)
        },
        Screen("asistente-pidiendo", Place.HOME, "Quick Connect asking Jellyfin for its code: the loading mark in the tiles") {
            SetupShots.Wizard(SetupShots.Case.ASKING)
        },
        Screen("asistente-caducado", Place.HOME, "Quick Connect's code run out: Otro código") {
            SetupShots.Wizard(SetupShots.Case.EXPIRED)
        },
        Screen("asistente-bloqueado", Place.HOME, "two wrong passwords: no more tries here, Quick Connect instead") {
            SetupShots.Wizard(SetupShots.Case.LOCKED)
        },
        Screen("asistente-claves-sin-red", Place.HOME, "the keys' step with the TV on no home network: why, where the QR code would be") {
            SetupShots.Wizard(SetupShots.Case.KEYS_AWAY)
        },
        Screen("asistente-trakt-sin-app", Place.HOME, "the Trakt step without Trakt's Client ID: where it goes, and Seguir") {
            SetupShots.Wizard(SetupShots.Case.NO_APP)
        },
        Screen("ajustes-configuracion", Place.SETTINGS, "Ajustes › Configuración: tu Jellyfin, the keys, Volver a configurar") {
            SetupShots.Ajustes()
        },
        Screen("ajustes-ciudad", Place.SETTINGS, "Ciudad del tiempo's dialog over Ajustes: the field, Automático and the city in use") {
            AjustesLong()
        },
        // Panel rápido (QuickShots) over a painted frame, its states invented
        Screen("panel", Place.HOME, "Panel rápido: an invented Wi-Fi, two devices paired and one connected, the volume, Ajustes") {
            QuickShot(QuickCase.HOME)
        },
        Screen("panel-pelicula", Place.HOME, "Panel rápido over a film: a cable, a pad's battery, the TV's volume, the Temporizador") {
            QuickShot(QuickCase.FILM)
        },
        Screen("panel-sin-red", Place.HOME, "Panel rápido with no network, Bluetooth off and a fixed volume") {
            QuickShot(QuickCase.NO_NETWORK)
        },
        Screen("panel-sin-emparejar", Place.HOME, "Panel rápido: a Wi-Fi whose name Android hides, nothing paired, muted") {
            QuickShot(QuickCase.NOTHING_PAIRED)
        },
        Screen("panel-permiso", Place.HOME, "Panel rápido before the devices are allowed, a Wi-Fi with no internet") {
            QuickShot(QuickCase.NOT_ALLOWED)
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
    // Nothing plays as a screen is staged (Inicio's mark): Música's shots queue their songs after this
    remember { com.vesper.tv.music.MusicHub.preset(emptyList(), -1) }
    VesperTheme {
        CompositionLocalProvider(LocalLook provides look, LocalCardMenus provides menus,
            com.vesper.tv.ui.look.LocalFrost provides remember { com.vesper.tv.ui.look.Frost() }) {
            // As MainActivity's root: an arrow that finds nothing bumps the focused piece (ui/look/Bump.kt)
            Box(Modifier.fillMaxSize().capsuleKeys().edgeBumps()) {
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

/** A Tuesday morning and a Tuesday evening of December 2026, for Inicio según la hora. */
private val MORNING = LocalDateTime.of(2026, 12, 8, 11, 0)
private val EVENING = LocalDateTime.of(2026, 12, 8, 21, 0)

/** Inicio en reposo's shots at midday: the carousel's daytime pace and no evening tone. */
private val REPOSO_AT = LocalDateTime.of(2026, 12, 8, 13, 0)

/**
 * Todas las apps with an invented TV's apps over Inicio's frost: Inicio's six on the dock (their banners), more in each
 * section (some with a banner, some with an icon alone, one with neither) and one hidden. Its changes stay on the screen.
 */
@Composable
private fun AllAppsStage() {
    val context = LocalContext.current
    UnderArt()
    val apps = remember { allApps(context) }
    TodasLasApps(apps, Fakes.apps(context).map { it.packageName }, onOpen = {}, onPin = { _, _ -> }, onMoved = { _, _ -> },
        onGroup = { _, _ -> }, onHidden = { _, _ -> }, onInfo = {}, onBack = {})
}

private fun allApps(context: android.content.Context): List<AllApp> {
    val docked = Fakes.apps(context).zip(listOf(AppGroup.WATCH, AppGroup.LISTEN, AppGroup.OTHER, AppGroup.PLAY, AppGroup.LISTEN,
        AppGroup.TOOLS)).map { (tile, group) ->
        AllApp(tile.packageName, tile.label, tile.banner, null, 0xFF2A2F3A.toInt(), group)
    }
    fun app(index: Int, label: String, group: AppGroup, banner: Boolean = false, icon: Boolean = true, hidden: Boolean = false): AllApp {
        val picture = if (icon) appIcon(label, 0xFF000000.toInt() or (index * 0x2F5B91 and 0xFFFFFF) or 0x203040) else null
        return AllApp("com.shots.more$index", label, if (banner) Pictures.banner(context, label, 90 + index).asImageBitmap() else null,
            picture?.asImageBitmap(), com.vesper.tv.apps.AppCatalog.dominant(picture), group, hidden)
    }
    return (docked + listOf(
        app(1, "Cine Norte", AppGroup.WATCH, banner = true), app(2, "Pantalla Azul", AppGroup.WATCH), app(3, "Mar de Fondo", AppGroup.WATCH),
        app(4, "Sala Retro", AppGroup.PLAY), app(5, "Sintonía", AppGroup.LISTEN), app(6, "Archivos", AppGroup.TOOLS),
        app(7, "Red Segura", AppGroup.TOOLS), app(8, "Notas", AppGroup.OTHER, icon = false), app(9, "Demo Tienda", AppGroup.OTHER, hidden = true),
    )).sortedBy { it.label.lowercase() }
}

/** An invented app's icon: its first letter on a rounded square of [colour], lighter at the top. */
private fun appIcon(label: String, colour: Int): android.graphics.Bitmap {
    val side = 96
    val bitmap = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, side.toFloat(), colour or 0x404040, colour, android.graphics.Shader.TileMode.CLAMP)
    canvas.drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), 22f, 22f, paint)
    paint.shader = null
    paint.color = 0xFFFFFFFF.toInt()
    paint.textSize = 52f
    paint.textAlign = android.graphics.Paint.Align.CENTER
    paint.isFakeBoldText = true
    canvas.drawText(label.take(1), side / 2f, side / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    return bitmap
}

/**
 * Inicio as InicioScreen draws it once its rows have come, at [moment] (Inicio según la hora), what En directo keeps
 * stood in (LiveFakes: Ahora en directo fills from it as the focus nears it) at its own time. With [listening], music
 * plays and Seguir escuchando comes from YouTube Music's recent listens as MusicShelf reads them (Para ti's Vuelve a
 * escucharlo, the shots' own); without, it stays folded away. With [ask], Gemini can answer: ¿Qué vemos? on the capsule.
 * With [plan], a Plan de maratón of Cronistas del Norte runs: Inicio's listing led Seguir viendo with it and found the
 * day's share to say (Marathons.lead and offer, as InicioScreen calls them). With [sleep], Panel rápido's Temporizador
 * runs (45 minutes): the moon chip.
 */
@Composable
private fun Inicio(moment: LocalDateTime = MORNING, listening: Boolean = false, ask: Boolean = false, plan: Boolean = false,
                   bare: Boolean = false, tv: Boolean = false, sleep: Boolean = false, solo: Boolean = false) {
    val context = LocalContext.current
    val look = LocalLook.current
    // The TV's apps' rows (TvRows, kept for the whole run): Filmin's card in Seguir viendo always, as the household has its
    // app; with [tv], Netflix's and Prime Video's too, and Recomendado en YouTube's videos
    remember { com.vesper.tv.ui.TvRows.standIn(Fakes.serviceCards(more = tv, bare = bare), if (tv) Fakes.youtube() else emptyList()) }
    remember {
        if (listening) {
            MusicFakes.preset()
            com.vesper.tv.music.MusicRecent.noteHome(com.vesper.tv.music.MusicHome(MusicFakes.home, null))
        }
        com.vesper.tv.ui.InicioShelves.listening = if (listening) com.vesper.tv.music.MusicShelf else null
        // Seguir jugando's games, and each library's tile and row, filled by Inicio itself as on the TV (LibraryFill)
        com.vesper.tv.ui.InicioShelves.games = Fakes.games
        com.vesper.tv.ui.LibraryFill.standIn = { library ->
            Fakes.libraryShelf(library)?.let { shelf -> if (bare) shelf.copy(titles = Fakes.bare(shelf.titles)) else shelf }
        }
    }
    val data = remember {
        if (solo) return@remember com.vesper.tv.jellyfin.InicioData(emptyList(), emptyList())
        val made = Fakes.inicioListed(context).let { if (bare) Fakes.bare(it) else it }
        val line = if (!plan) null else Marathons.Told(PlanWords(context).notice(2, Fakes.cronistas.name), java.time.LocalDate.now())
        // Every Inicio here says what its own listing found: none but the plan's
        Marathons.offer(line)
        if (!plan) made else Marathons.lead(made, Marathons.Standing(Fakes.cronistas.id, null, line), "")
    }
    val apps = remember { Fakes.apps(context) }
    remember { LiveFakes.standIn(context) }
    val focusStart = remember { FocusRequester() }
    val timer = remember {
        if (sleep) com.vesper.tv.player.Sleep.At(android.os.SystemClock.elapsedRealtime() + 45 * 60_000L, 45) else null
    }
    Box(Modifier.fillMaxSize().background(look.ground)) {
        InicioContent(data, apps, focusStart, onPlay = { _, _ -> }, onOpen = {}, onPlace = { false }, onReady = {},
            liveClock = LiveFakes.now, momentAt = moment, onAsk = if (ask) ({}) else null, sleepStandIn = timer, appsOnly = solo)
    }
}

/** Menos animaciones on while [content] shows, and off again after: Motion keeps it for the whole run. */
@Composable
private fun LessMotion(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember { Motion.set(context, true) }
    DisposableEffect(Unit) { onDispose { Motion.set(context, false) } }
    content()
}

/**
 * A title's page as FichaScreen draws it once the page has come, with its marks (Mi lista, Valorar, Marcar como
 * vista) taken from [page] as FichaScreen takes them. A pick in their trays would find no server and say so.
 */
@Composable
private fun Page(page: Ficha, episodes: Map<UUID, List<Episode>> = emptyMap(), coming: Boolean = false) {
    val context = LocalContext.current
    // Próximamente's day list: Distrito Bruma's next episode where the page should say it, else none
    remember { com.vesper.tv.daily.DailyKeeper.standInUpcoming(context, if (coming) Fakes.upcomingList() else null) }
    val marks = rememberPageMarks(page.title.id, page.title.kind == Kind.SERIES, page, elsewhere = false)
    FichaContent(page.title, page, marks, onPlay = { _, _ -> }, onOpen = {}, onPerson = { _, _ -> }, onPlace = { false },
        onHome = {}, onBack = {}, episodes = episodes)
}

/**
 * A page with the longest of everything (Fakes.longFilmPage, longSeriesPage): Ponme al día among its pills (as with a
 * Gemini key), and for a series Próximamente's line and Plan de maratón in Más, so that nothing may run past the card.
 */
@Composable
private fun LongPage(page: Ficha, episodes: Map<UUID, List<Episode>> = emptyMap()) {
    val context = LocalContext.current
    val series = page.title.kind == Kind.SERIES
    remember {
        val today = java.time.LocalDate.now().toEpochDay()
        com.vesper.tv.daily.DailyKeeper.standInUpcoming(context,
            if (series) com.vesper.tv.daily.UpcomingList(today, listOf(page.title.id to Coming(15, 1, today + 3))) else null)
        Marathons.clear(context)
    }
    val marks = rememberPageMarks(page.title.id, series, page, elsewhere = false)
    FichaContent(page.title, page, marks, onPlay = { _, _ -> }, onOpen = {}, onPerson = { _, _ -> }, onPlace = { false },
        onHome = {}, onBack = {}, episodes = episodes, planReads = if (series) ShotPlanReads else null, recaps = true)
}

/**
 * Ajustes on a device that has apps and Android's settings pages, as the TV has (Device), and the household's libraries
 * as last heard, Estrenos cine switched off (Bibliotecas de Jellyfin) and Películas Infantil out of Películas' grid.
 */
@Composable
private fun Ajustes(trakt: TraktCase? = null, phone: com.vesper.tv.phone.PhoneState? = null,
                    libraries: List<com.vesper.tv.jellyfin.Library> = Fakes.libraries, city: com.vesper.tv.weather.City? = null) {
    val context = LocalContext.current
    remember {
        // Each screen opens Ajustes at its first section, not where the last one left it
        com.vesper.tv.ui.AjustesOpening.forget(context)
        Device.standIn(context)
        // Vesper en el móvil's page as if open at home, its code invented
        com.vesper.tv.phone.PhoneService.standIn(phone)
        // Películas Infantil taken out of Películas (Bibliotecas en Películas): it still opens from its tile on Inicio
        LibraryPrefs.standIn(libraries, off = setOf(Fakes.libraries[1].id),
            placeOff = mapOf(com.vesper.tv.jellyfin.Shelf.MOVIES to setOf(Fakes.libraries[5].id)))
        trakt?.let { traktStandIn(context, it) }
        // Ciudad del tiempo: Automático unless the screen types one (the weather's keeper outlives a screen)
        com.vesper.tv.weather.WeatherKeeper.choose(context, city)
    }
    UnderArt()
    AjustesScreen(onLook = {}, onPlace = { false }, onBack = {})
}

/**
 * The canvas a sheet with no artwork of its own lies on (ArtUnder: Ajustes, Buscar): an invented title's backdrop and its
 * frost, as Inicio's hero leaves them.
 */
@Composable
internal fun UnderArt() {
    val context = LocalContext.current
    val frost = com.vesper.tv.ui.look.LocalFrost.current
    remember {
        val art = Pictures.paint(context, Pictures.url(Art.BACKDROP, 7), 1920, 1080)
        frost?.preset(com.vesper.tv.ui.look.Frost.make(art).asImageBitmap(), art.asImageBitmap())
    }
}

/**
 * The grids' orders as a fresh install has them (each grid keeps its own on the device): a theme's run starts where the
 * last one's left none.
 */
@Composable
internal fun FirstOrder() {
    val context = LocalContext.current
    remember { context.getSharedPreferences("shelves", android.content.Context.MODE_PRIVATE).edit().clear().commit() }
}

/** Ajustes › Trakt in the shots: an invented account connected, its sync on, or none; [LONG] one with a long name. */
internal enum class TraktCase { NONE, CONNECTED, LONG }

/**
 * Ajustes with the longest values it may hold, all invented: a Trakt account's long name, a soundbar's long model, a city
 * with a long name, region and country, and libraries with long names, so nothing may run out of its row, chip or pane.
 */
@Composable
private fun AjustesLong() {
    val context = LocalContext.current
    remember {
        com.vesper.tv.VesperApp.of(context).soundbar.standIn(com.vesper.tv.sonos.SoundbarState(
            presence = com.vesper.tv.sonos.Presence.FOUND, answers = true, model = "Sonos Arc Ultra Edición Cine en Casa Premium",
            night = true, speech = true, nightAuto = true, speechAuto = true))
    }
    Ajustes(trakt = TraktCase.LONG, libraries = Fakes.libraries + Fakes.longLibraries,
        city = com.vesper.tv.weather.City("Villainventada de los Caballeros del Monte Alto", "Comarca de las Tierras Altas Inventadas",
            "Reino de Ejemplo", com.vesper.tv.weather.Spot(0.0, 0.0)))
}

/**
 * Trakt as the shots draw it, with nothing asked of Trakt: an invented Client ID stands for the computer's config, an
 * invented account (name, tokens) is kept as a sign-in keeps one, and Conectar Trakt's dialog shows an invented code, so
 * OK on the account or on Conectar Trakt asks Trakt for none. Desconectar's question is never answered here (its OK would
 * revoke the token).
 */
private fun traktStandIn(context: android.content.Context, case: TraktCase) {
    val trakt = com.vesper.tv.VesperApp.of(context).trakt
    if (case != TraktCase.NONE) {
        val now = System.currentTimeMillis() / 1000
        val user = if (case == TraktCase.LONG) "Maximiliana Covadonga Echeverría de Villalobos y Montenegro" else "Noa Vidal"
        trakt.session.write(com.vesper.tv.trakt.TraktAccount("t0k3n-inventado", "r3fr3sh-inventado", now, now + 7 * 86_400L,
            user = user, username = "noa-vidal"))
        com.vesper.tv.trakt.TraktFiles.setSync(trakt.folder, true)
    }
    trakt.standIn("client-id-inventado")
    trakt.standInSignIn(com.vesper.tv.trakt.TraktSignIn.Code("7F3K9QX2", "trakt.tv/activate", 0L, 600_000L))
}

/** Buscar with [start] typed: its results come at once for "faro", none for anything else; [withTop], Inicio's Top 10. */
@Composable
private fun Buscar(start: String, withTop: Boolean = true) {
    val context = LocalContext.current
    var query by remember { mutableStateOf(start) }
    val faro = query.trim().equals("faro", ignoreCase = true)
    // With nothing typed, Inicio's Top 10 de la semana (SearchTop)
    val top = remember { if (withTop) SearchTop.of(Fakes.inicio(context).rows.first { it.key == "top10" }.titles) else null }
    UnderArt()
    BuscarContent(query, onQuery = { query = it }, results = if (faro) Fakes.search() else null,
        outside = if (faro) Fakes.outside() else null, onOpen = {}, onPerson = {}, onPlace = { false }, onBack = {},
        onOutside = {}, top = top)
}

/**
 * Distrito Bruma's page with Plan de maratón, its reads invented ([ShotPlanReads]). [running]: a plan of the series under
 * way since Season 2's third episode, watched today, its last day a week from today counted; else none kept.
 */
@Composable
private fun MarathonSeries(running: Boolean) {
    val context = LocalContext.current
    remember {
        val today = java.time.LocalDate.now()
        if (running) {
            Marathons.save(context, Plan(Fakes.bruma.id, Fakes.bruma.name, Fakes.id("Distrito Bruma:2:3"), today.plusDays(6), 0,
                today.minusDays(2), today))
        } else Marathons.clear(context)
    }
    val page = Fakes.seriesPage
    val marks = rememberPageMarks(page.title.id, true, page, elsewhere = false)
    FichaContent(page.title, page, marks, onPlay = { _, _ -> }, onOpen = {}, onPerson = { _, _ -> }, onPlace = { false },
        onHome = {}, onBack = {}, episodes = Fakes.seriesEpisodes, planReads = ShotPlanReads)
}

/**
 * Plan de maratón's reads in the shots: Distrito Bruma's episodes from the one asked for, as its page lists them (Season 2's
 * third watched today), and its fourth season's premiere twenty days from today.
 */
private object ShotPlanReads : PlanReads {
    override suspend fun episodes(series: UUID, start: UUID): List<PlanEpisode> {
        val all = Fakes.brumaSeasons.flatMap { Fakes.seriesEpisodes[it.id].orEmpty() }
        val from = all.indexOfFirst { it.id == start }
        if (from < 0) return emptyList()
        val today = Fakes.id("Distrito Bruma:2:3")
        return all.drop(from).map { episode ->
            PlanEpisode(episode.id, episode.season, (episode.minutes ?: 0) * 600_000_000L, episode.played,
                episode.resumeSeconds * 10_000_000L, if (episode.id == today) java.time.Instant.now() else null)
        }
    }

    override suspend fun coming(series: UUID, tmdb: Int?): Coming =
        Coming(4, 1, java.time.LocalDate.now().plusDays(20).toEpochDay())
}

/**
 * Buscar with every kind of result at once, for their sizes: Para lo que pides (the library's picks, a service's and
 * Más ideas) over "faro"'s films with a service's film, its series and its people.
 */
@Composable
private fun BuscarAll() {
    val words = "faro"
    UnderArt()
    BuscarContent(words, onQuery = {}, results = Fakes.search(), outside = Fakes.outside(),
        ai = AiRow(words, Fakes.askRow(words)), aiNote = true, onOpen = {}, onPerson = {}, onPlace = { false }, onBack = {},
        onOutside = {})
}
