package com.vesper.tv

import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.Frost
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.vesper.tv.ui.look.pageFade
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.edgeBumps
import com.vesper.tv.bench.Autopilot
import com.vesper.tv.bench.FrameRecorder
import com.vesper.tv.bench.Plan
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.PlayerScreen
import com.vesper.tv.player.Playback
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.AjustesScreen
import com.vesper.tv.ui.MiListaScreen
import com.vesper.tv.ui.MusicView
import com.vesper.tv.ui.musicView
import com.vesper.tv.ui.BuscarScreen
import com.vesper.tv.ui.FichaScreen
import com.vesper.tv.ui.PersonaScreen
import com.vesper.tv.ui.Place
import com.vesper.tv.ui.RejillaScreen
import com.vesper.tv.ui.shelf
import com.vesper.tv.ui.place
import com.vesper.tv.ui.LocalPlace
import com.vesper.tv.ui.GlassScreen
import com.vesper.tv.ui.InicioScreen
import com.vesper.tv.ui.TuResumenScreen
import com.vesper.tv.ui.VesperTheme
import com.vesper.tv.ui.look.Theme
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Looks
import com.vesper.tv.ui.look.coverable
import com.vesper.tv.ui.LocalCardMenus
import com.vesper.tv.ui.CardMenus
import com.vesper.tv.ui.CardMenuHost
import com.vesper.tv.ui.Marked
import com.vesper.tv.ui.EpisodeVideoAsk
import com.vesper.tv.ui.EpisodeVideoScreen
import com.vesper.tv.ui.LocalEpisodeVideo
import com.vesper.tv.trailer.LocalTrailers
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.trailer.TrailerRef
import com.vesper.tv.phone.PhoneAsk
import com.vesper.tv.phone.PhoneBridge
import com.vesper.tv.phone.PhoneShowLayer
import com.vesper.tv.trailer.TrailerScreen
import com.vesper.tv.music.MusicHub
import com.vesper.tv.ui.MusicaScreen
import com.vesper.tv.ui.LocalNowPlaying
import com.vesper.tv.ui.capsuleKeys
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.vesper.tv.ui.AjustesOpening
import com.vesper.tv.ui.look.LocalPageOpening
import com.vesper.tv.ui.look.PageOpening
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.vesper.tv.weather.WeatherKeeper
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.live.Channel
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Origin
import com.vesper.tv.live.ReminderTargets
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.ui.ReminderHost
import com.vesper.tv.ui.openApp
import com.vesper.tv.ui.reminderChannel
import com.vesper.tv.ui.reminderEpisode
import com.vesper.tv.ui.DirectoScreen
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Launch
import com.vesper.tv.ui.InicioShelf
import com.vesper.tv.ui.InicioShelves
import com.vesper.tv.ui.ShelfItem
import com.vesper.tv.ui.GameKeys
import com.vesper.tv.ui.JuegosScreen
import com.vesper.tv.ui.TodasLasAppsScreen
import com.vesper.tv.ui.JugarScreen
import com.vesper.tv.ui.GuiaScreen
import androidx.compose.runtime.snapshotFlow
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONObject
import java.util.UUID

/** What the activity shows, from its intent: Inicio, a glass bench or a player run. */
sealed interface Route {
    val name: String

    data object Inicio : Route {
        override val name = "inicio"
    }

    data class Glass(val variant: String) : Route {
        override val name get() = "glass/$variant"
    }

    data class Player(val args: PlayerArgs) : Route {
        override val name get() = "player/${args.case}"
    }

    companion object {
        fun of(intent: Intent?): Route = when (intent?.getStringExtra("screen")) {
            "glass" -> Glass(intent.getStringExtra("variant") ?: "plain")
            "player", "video", "live" -> Player(PlayerArgs.from(intent))
            else -> Inicio
        }
    }
}

/**
 * Vesper's one activity in the spike. tools/tvspike.py opens it with extras (screen, variant, item,
 * case...), waits for its VESPER_READY line, then runs a bench through DevProvider ("run"), which this
 * activity answers as the screen on show ([BenchHost]).
 */
class MainActivity : ComponentActivity(), BenchHost {
    private var route by mutableStateOf<Route>(Route.Inicio)
    /** One more for every start that names a screen: the screen is made anew even when it is the same one,
     *  so it loads and says ready again (a bench's start while Inicio showed waited for nothing). */
    private var opening by mutableIntStateOf(0)
    private var openedAsHome = false
    /** Vesper is the TV's home (its alias on): Back stays on Inicio however it was opened, even from the
     *  apps list or a bench's start, which run in a task of their own over whatever was there before. */
    private var isHome by mutableStateOf(false)
    /** One more at each press of Home (Vesper as the TV's home): Inicio goes back to its top, on the first app. */
    private var homePresses by mutableIntStateOf(0)
    /** When Vesper last went out of sight (the TV asleep, another app in front), on Android's clock that counts sleep. */
    private var stoppedAt: Long? = null
    private lateinit var recorder: FrameRecorder
    private val autopilot by lazy { Autopilot(this) }
    private val focusStart = FocusRequester()
    private val playerStart = FocusRequester()
    /** The pages open over Inicio, the last on top: titles' and people's. */
    private var pages by mutableStateOf<List<Entry>>(emptyList())
    /** Pages that have just closed, fading out over what shows again under them ([PageHost]). */
    private var leaving by mutableStateOf<List<Entry>>(emptyList())

    /** The page a new one took the place of, whole under it until the new one is ([PageHost]). */
    private var held by mutableStateOf<Entry?>(null)
    /**
     * Ajustes composed ahead while the focus rests on its button (AjustesOpening.near, look.md 13): over the stack, nothing of
     * it showing and the focus kept out, a piece of it composed in each frame's spare time; OK on the button opens it at once
     * ([goTo]). It goes as the focus leaves the button.
     */
    private var warm by mutableStateOf<Entry?>(null)
    /** One more for each page opened: each [Entry]'s own key, as the same title may open twice. */
    private var entries = 0L
    /** Inicio's way in for the focus, when a page closing over it has kept it ([PageHost]). */
    private val inicioFocus = FocusRequester()
    /** What plays over Inicio and the pages, if anything. */
    private var playing by mutableStateOf<PlayerArgs?>(null)
    /** Someone's page over the player, opened from its Reparto: the video waits under it, paused. */
    private var playerPerson by mutableStateOf<Layer.People?>(null)
    /** A trailer over everything but the cards' menus (trailer/TrailerScreen.kt); what it covers waits as it was. */
    private var trailer by mutableStateOf<TrailerAsk?>(null)
    /** A pódcast's episode watched (ui/EpisodeVideo.kt), over everything as a trailer is. */
    private var episodeVideo by mutableStateOf<EpisodeVideoAsk?>(null)
    /** A trailer or an episode's video over everything: what lies under it is covered, and the background work waits. */
    private val videoOver: Boolean get() = trailer != null || episodeVideo != null
    /** A photo a phone sent, over everything (phone/PhoneShowLayer.kt): it covers what lies under it, and music plays on. */
    private val photoOver: Boolean get() = PhoneBridge.showing
    /** Whatever lies over the screens: a trailer, a pódcast's video or a phone's photo. */
    private val overAll: Boolean get() = videoOver || photoOver
    /** One more for each search a phone sent: Buscar opens anew with its words. */
    private var phoneSearches = 0
    /** One more after each playback: Inicio and the pages load again (progress, Seguir viendo). */
    private var refresh by mutableIntStateOf(0)
    /** The game playing over everything (Juegos), if any, and one more each time one ends: Juegos reads its saves again. */
    private var gaming by mutableStateOf<Launch?>(null)
    private var gamesRefresh by mutableIntStateOf(0)
    /** The cards' menus (OK held on a card), over every screen. */
    private val menus = CardMenus()
    /**
     * The first-run wizard over everything (setup/), while it shows: false on a first start with no config, true when
     * Ajustes' Volver a configurar opened it; null when it does not show.
     */
    private var setupAgain by mutableStateOf<Boolean?>(null)
    private var look by mutableStateOf(Look(Theme.MONO))
    private val handler = Handler(Looper.getMainLooper())
    private var playback: Playback? = null
        set(value) {
            field = value
            // The phone's En la tele reads it, and a photo pauses it (phone/PhoneBridge.kt)
            PhoneBridge.playback = value
        }
    private var rows = 5
    private val notes = JSONObject()
    private var benchStarted = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android's splash (the V on Noche) fades into Inicio's own cover of the same, which holds until its rows come
        // (Startup); a bench's start at once
        Startup.begin(this, quick = intent?.hasExtra("screen") == true)
        recorder = FrameRecorder(window)
        take(intent)
        // No config yet (a first start, a reinstall): the wizard instead of an Inicio with nothing to show; after its Ahora
        // no, Inicio with the apps alone until a config is saved (setup/AppsOnly)
        val appsAlone = com.vesper.tv.setup.AppsOnly.load(this)
        if (route == Route.Inicio && !appsAlone && com.vesper.tv.dev.ConfigStore.load(this) == null) setupAgain = false
        look = Looks.load(this)
        // The weather beside the clock: what was kept shows at once; asked for only while Vesper is started
        WeatherKeeper.load(applicationContext)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { WeatherKeeper.run(applicationContext) }
                // The library's index and Top 10, once a day, while nobody presses a key and nothing plays; from the
                // config's first moment on a first start (the wizard's)
                launch {
                    com.vesper.tv.setup.SetupGate.configured(applicationContext)
                    DailyKeeper.run(applicationContext)
                }
                // En directo's channels and guide, by the same rules
                launch { LiveKeeper.run(applicationContext) }
                // Juegos' folder, its games' names and pictures, by the same rules
                launch { GamesKeeper.run(applicationContext) }
                // Cast's credentials while Vesper is the home without Google TV: the boot's run, then a look every few minutes
                launch { com.vesper.tv.apps.CastKeeper.watch(applicationContext) }
                // What the old screensaver's scenes left in Vesper's own files, gone once (Inicio en reposo needs none)
                launch(kotlinx.coroutines.Dispatchers.IO) { com.vesper.tv.dream.DreamStore.forgetOldScenes(applicationContext) }
                // Trakt's lists, and with the household's switch what is watched both ways, by the same rules
                launch { com.vesper.tv.trakt.TraktKeeper.run(applicationContext) }
                // The Sonos soundbar: found and read 20 s on, looked for again while none answers (sonos/Soundbar.kt)
                launch { VesperApp.of(applicationContext).soundbar.keep() }
            }
        }
        // The background work waits while something plays
        lifecycleScope.launch {
            snapshotFlow { playing != null || gaming != null || videoOver }.collect { busy ->
                Quiet.playing = busy
                // A phone's words and videos wait for it to end (phone/PhoneHostAndroid.kt)
                PhoneBridge.busy = busy
                // Music gives way to whatever plays, however it started (Seguir jugando's game too)
                if (busy) MusicHub.pause()
            }
        }
        // A card's menu offers its title's trailer
        menus.trailer = { title -> openTrailer(TrailerAsk.of(title)) }
        // Panel rápido's Temporizador: the video playing while Vesper shows (started), none while another app is in front
        com.vesper.tv.quick.QuickHooks.lend(this) { playback?.takeIf { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        // Inicio's Seguir escuchando: YouTube Music's last played, OK playing (music/MusicShelf.kt)
        InicioShelves.listening = com.vesper.tv.music.MusicShelf
        // Inicio's Seguir jugando: Juegos' games left last, OK going on where each was left (InicioShelves)
        InicioShelves.games = object : InicioShelf {
            override suspend fun recent(context: android.content.Context): List<ShelfItem> =
                com.vesper.tv.games.RecentGames.recent(context).map { game ->
                    ShelfItem(key = game.id, title = game.name, subtitle = game.console, art = game.saved ?: game.cover,
                        backdrop = game.cover ?: game.saved)
                }

            override fun open(context: android.content.Context, item: ShelfItem) {
                lifecycleScope.launch {
                    val launch = runCatching { com.vesper.tv.games.RecentGames.continueGame(this@MainActivity, item.key) }
                        .onFailure { Out.w("games: Seguir jugando could not start (${it.javaClass.simpleName})") }
                        .getOrNull() ?: return@launch
                    gaming = launch
                }
            }

            // Desde el principio, in a game's menu on Inicio (OK held), beside OK's Continuar
            override val restarts: Boolean get() = true

            override fun restart(context: android.content.Context, item: ShelfItem) {
                lifecycleScope.launch {
                    val launch = runCatching { com.vesper.tv.games.RecentGames.restartGame(this@MainActivity, item.key) }
                        .onFailure { Out.w("games: Desde el principio could not start (${it.javaClass.simpleName})") }
                        .getOrNull() ?: return@launch
                    gaming = launch
                }
            }

            // A game left (its place saved as it was left): the row lists again, that game first, as Inicio shows again
            override val version: Int get() = gamesRefresh
        }
        // Another copy of a film marked watched once its play ended (jellyfin/Copies.kt): the pages read again
        lifecycleScope.launch {
            val changed = VesperApp.of(this@MainActivity).changed
            var seen = changed.value
            changed.collect { count ->
                if (count != seen) {
                    seen = count
                    refresh++
                }
            }
        }
        setContent {
            // The window's own ground (the theme's, for Android's starting window) lay under Compose's, which covers every
            // pixel (Inicio's ground, or its artwork whole; Inicio's ground under whatever covers it): a full-screen fill the
            // GPU drew each frame for nothing (the TV, 14 December 2026). It goes once Compose has drawn; the bench's "bare"
            // off keeps it, to measure
            LaunchedEffect(opening) {
                withFrameNanos {}
                withFrameNanos {}
                window.setBackgroundDrawable(if (Tuning.on("bare")) null else ColorDrawable(getColor(R.color.brand_night)))
            }
            val frost = remember { Frost() }
            LaunchedEffect(Unit) { keepAjustesWarm() }
            VesperTheme {
                // The household's theme: Ajustes changes it, and every screen follows at once; the glass's frost
                CompositionLocalProvider(LocalLook provides look, LocalFrost provides frost) {
                key(opening) {
                when (val shown = route) {
                    Route.Inicio -> {
                        // As Android's home, Back stays on Inicio; opened from the apps list it leaves, unless
                        // Vesper is the TV's home (Back would show whatever lay under its task: Android's app info)
                        BackHandler(enabled = openedAsHome || isHome) {}
                        // What a phone asked of the screen (phone/): Buscar with its words, or its video over everything
                        LaunchedEffect(PhoneBridge.ask) { PhoneBridge.ask?.let(::takePhone) }
                        // Inicio stays composed under the pages and the player, drawn only when on top, so
                        // Back finds it as it was left; the player draws outside the board, at the device's size
                        CompositionLocalProvider(LocalCardMenus provides menus, LocalTrailers provides ::openTrailer,
                            LocalEpisodeVideo provides ::openEpisodeVideo,
                            LocalNowPlaying provides ::openNowPlaying) {
                        // The clock's capsule takes its keys first while it has the focus (ui/TopCapsule.kt); an arrow
                        // no piece took and that finds nothing bumps the focused piece, on every screen (ui/look/Bump.kt)
                        Box(Modifier.fillMaxSize().capsuleKeys().edgeBumps()) {
                            Board {
                                Box(Modifier.fillMaxSize()) {
                                    val over = playing != null || gaming != null || overAll || setupAgain != null
                                    // The focus only with no page over it; drawn until a page over it has come in whole (PageHost)
                                    val inicioCovered = pages.isNotEmpty() || over
                                    // What draws, bottom to top: the stack, the page a new one replaces under the new one
                                    // until it is whole, then the pages closing as they fade out
                                    val drawn = held?.takeIf { pages.isNotEmpty() }?.let { pages.dropLast(1) + it + pages.last() } ?: pages
                                    val inicioHidden = over || drawn.any { it.opaque }
                                    // While a page comes in over Inicio, or goes, Inicio is a layer of its own: drawn
                                    // once, then laid down under the page's fade, where it was drawn whole in every frame,
                                    // its words with it (the TV, 14 December 2026: Ajustes' rise at 20 to 30 frames a
                                    // second). The bench's "iniciolayer" off draws it live
                                    val inicioUnder = (pages.isNotEmpty() || leaving.isNotEmpty()) && !inicioHidden &&
                                        Tuning.on("iniciolayer")
                                    Box(Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            compositingStrategy = if (inicioUnder) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                                        }
                                        .focusRequester(inicioFocus)
                                        .coverable(inicioCovered)) {
                                        CompositionLocalProvider(LocalCovered provides inicioHidden) {
                                            InicioScreen(focusStart, refresh, home = homePresses, onPlay = ::play, onOpen = ::open,
                                                onPlace = ::goTo, onReady = { Out.ready("inicio") },
                                                // A tile's grid (a library's, a genre's) over Inicio; a channel of Ahora en directo
                                                onGrid = { shelf -> push(Layer.Grid(shelf)) },
                                                onWatch = ::watchLive,
                                                // ¿Qué vemos?: Buscar, listening as it opens
                                                onAsk = { replacePages(Layer.Ask) },
                                                // The dock's Apps: Todas las apps
                                                onAllApps = { replacePages(Layer.AllApps) })
                                        }
                                    }
                                    // Each page's glass has a frost of its own, from the screen's under it until its own
                                    // artwork comes (Frost.over)
                                    var under = frost
                                    // The pages closing are drawn over the stack as they fade out (PageHost); Ajustes
                                    // composed ahead lies on the stack, where it comes in as it opens, nothing of it
                                    // showing until then
                                    val stack = drawn + listOfNotNull(warm) + leaving
                                    stack.forEachIndexed { index, entry ->
                                        key(entry.id) {
                                            val going = entry in leaving
                                            // The focus only on the page on top; drawn until a page over it has come in whole
                                            val covered = going || entry !== pages.lastOrNull() || over
                                            val hidden = over || (!going && drawn.drop(index + 1).any { it.opaque })
                                            val pageFrost = remember { under.over() }
                                            under = pageFrost
                                            PageHost(entry, going, Modifier.fillMaxSize().coverable(covered)) {
                                                CompositionLocalProvider(LocalCovered provides hidden, LocalPlace provides placeOf(pages),
                                                    LocalFrost provides pageFrost, LocalPageOpening provides entry.opening) {
                                                    when (val page = entry.layer) {
                                                        is Layer.Page -> FichaScreen(page.title, refresh, onPlay = ::play,
                                                            onOpen = ::open,
                                                            onPerson = { person, from -> push(Layer.People(person, from)) },
                                                            onPlace = ::goTo,
                                                            onHome = { closePages() },
                                                            onBack = { pop() })
                                                        is Layer.People -> PersonaScreen(page.person, page.from, refresh,
                                                            onOpen = ::open,
                                                            onPlay = ::play,
                                                            onPlace = ::goTo,
                                                            onHome = { closePages() },
                                                            onBack = { pop() })
                                                        is Layer.Grid -> RejillaScreen(page.shelf, refresh, onOpen = ::open,
                                                            onPlay = ::play,
                                                            onPlace = ::goTo,
                                                            onBack = { pop() })
                                                        Layer.Settings -> AjustesScreen(
                                                            onLook = { chosen ->
                                                                look = chosen
                                                                Looks.save(this@MainActivity, chosen)
                                                            },
                                                            onPlace = ::goTo,
                                                            onResumen = { key -> push(Layer.Resumen(key)) },
                                                            onSetup = { setupAgain = true },
                                                            onBack = { pop() })
                                                        is Layer.Resumen -> TuResumenScreen(page.key,
                                                            onBack = { pop() })
                                                        Layer.MyList -> MiListaScreen(refresh, onOpen = ::open,
                                                            onPlay = ::play,
                                                            onPlace = ::goTo,
                                                            onBack = { pop() },
                                                            // A card of its music: its page of Música over it, Back to the card
                                                            onMusic = { item ->
                                                                musicView(item)?.let { push(Layer.Music(alone = true, opening = it)) }
                                                            })
                                                        Layer.Search, Layer.Ask -> BuscarScreen(onOpen = ::open,
                                                            onPerson = { person -> push(Layer.People(person, null)) },
                                                            onPlace = ::goTo,
                                                            onBack = { pop() }, listen = page == Layer.Ask, onPlay = ::play)
                                                        is Layer.Typed -> BuscarScreen(onOpen = ::open,
                                                            onPerson = { person -> push(Layer.People(person, null)) },
                                                            onPlace = ::goTo,
                                                            onBack = { pop() }, initial = page.words, onPlay = ::play)
                                                        Layer.Live -> DirectoScreen(onWatch = ::watchLive,
                                                            onGuide = { channel -> push(Layer.Guide(channel?.key)) },
                                                            onPlace = ::goTo,
                                                            onBack = { pop() })
                                                        is Layer.Guide -> GuiaScreen(page.start, onWatch = ::watchLive,
                                                            onPlace = ::goTo,
                                                            onBack = { pop() })
                                                        is Layer.Music -> MusicaScreen(page.nowPlaying, onPlace = ::goTo,
                                                            onBack = { pop() }, opening = page.opening,
                                                            alone = page.alone)
                                                        Layer.AllApps -> TodasLasAppsScreen(onBack = { pop() })
                                                        Layer.Games -> JuegosScreen(gamesRefresh, onPlay = {
                                                                // Music gives way to a game as to a video
                                                                MusicHub.pause()
                                                                gaming = it
                                                            },
                                                            onPlace = ::goTo,
                                                            onBack = { pop() })
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            playing?.let { args ->
                                key(args) {
                                    // The player takes the focus as it opens, on its controls' resting place
                                    // (PlayerScreen asks for it): left on the page under it, Back closed the
                                    // page and the film went on playing
                                    val personShown = playerPerson != null || overAll
                                    Box(Modifier.fillMaxSize().coverable(personShown)) {
                                        PlayerScreen(this@MainActivity, args, playerStart,
                                            onPlayback = { playback = it },
                                            onBack = ::leavePlayer,
                                            onReady = { Out.ready(it) },
                                            covered = personShown,
                                            onPerson = { person, from -> playerPerson = Layer.People(person, from) },
                                            // The end panel's card: its page over where the film was started from
                                            onOpen = { title ->
                                                leavePlayer()
                                                open(title)
                                            })
                                    }
                                }
                            }
                            // Someone's page over the player: Back goes back to the video, which plays again by
                            // itself; a title or a place picked there leaves the player for it
                            playerPerson?.let { layer ->
                                key(layer) {
                                    // Its own frost, from its own artwork: the video's pixels never reach the app's window
                                    val pageFrost = remember { Frost() }
                                    Board { Box(Modifier.fillMaxSize().coverable(overAll)) {
                                        CompositionLocalProvider(LocalCovered provides (overAll),
                                            LocalPlace provides placeOf(pages),
                                            LocalFrost provides pageFrost) {
                                            PersonaScreen(layer.person, layer.from, refresh,
                                                onOpen = { title ->
                                                    leavePlayer()
                                                    push(layer, Layer.Page(title))
                                                },
                                                // A card's menu there plays its title in place of the video
                                                onPlay = { id, start ->
                                                    leavePlayer()
                                                    push(layer)
                                                    play(id, start)
                                                },
                                                onPlace = { place -> goTo(place).also { if (it) leavePlayer() } },
                                                onHome = {
                                                    leavePlayer()
                                                    closePages()
                                                },
                                                onBack = { playerPerson = null })
                                        }
                                    } }
                                }
                            }
                            // A game over everything, at the device's size: LibretroDroid's picture, Vesper's pause over it
                            gaming?.let { launch ->
                                key(launch) {
                                    JugarScreen(launch, onLeave = {
                                        gaming = null
                                        gamesRefresh++
                                    })
                                }
                            }
                            // A trailer over all of it: Back closes it, and the screen under it gives its focus back
                            trailer?.let { ask -> key(ask) { Board { TrailerScreen(ask, onClose = { trailer = null }) } } }
                            // A pódcast's episode watched, over all of it as a trailer is
                            episodeVideo?.let { ask -> key(ask) { Board { EpisodeVideoScreen(ask, onClose = { episodeVideo = null }) } } }
                            // A card's menu over whatever it was opened on, the player and a person's page over it too
                            Board { CardMenuHost(menus) }
                            // A reminder's notice (Avísame cuando empiece) over all of it, in a window of its own
                            ReminderHost(onVideo = playing != null || gaming != null || videoOver, watching = { playback?.channel?.key },
                                onWatch = { answer(ReminderTargets.of(it)) })
                            // The first-run wizard over everything; done, Inicio loads with the new config (refresh)
                            setupAgain?.let { again ->
                                key(again) {
                                    Board {
                                        com.vesper.tv.setup.SetupScreen(again,
                                            onLook = { chosen ->
                                                look = chosen
                                                Looks.save(this@MainActivity, chosen)
                                            },
                                            onDone = {
                                                setupAgain = null
                                                closePages()
                                                refresh++
                                            },
                                            onCancel = { setupAgain = null },
                                            // Ahora no: Inicio with the apps alone, from now on until a config is saved
                                            onLater = {
                                                com.vesper.tv.setup.AppsOnly.choose(this@MainActivity)
                                                setupAgain = null
                                                closePages()
                                                refresh++
                                            })
                                    }
                                }
                            }
                            // A photo a phone sent, over all of it at the device's size, until a key
                            PhoneShowLayer()
                        }
                        }
                    }
                    is Route.Glass -> GlassScreen(shown.variant, focusStart,
                        onNote = { key, value -> notes.put(key, value) }, onReady = { Out.ready(it) })
                    is Route.Player -> PlayerScreen(this, shown.args, focusStart,
                        onPlayback = { playback = it },
                        onBack = { route = Route.Inicio },
                        onReady = { Out.ready(it) })
                }
                }
                }
            }
        }
    }

    /** Every key, the remote's and the bench's: the background work waits for a moment without any. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        Quiet.touch()
        // A game playing takes its keys first: its pause is Compose's, as any screen
        if (gaming != null && GameKeys.key(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** A pad's sticks and its D-pad (a hat, not keys) go to the game playing. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (gaming != null && GameKeys.motion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Brought in front for what a phone asked (phone/PhoneHostAndroid.kt): the screen takes it, as it was left
        if (intent.getBooleanExtra(PHONE, false)) return
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        openedAsHome = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        autopilot.cancel()
        notes.keys().asSequence().toList().forEach { notes.remove(it) }
        Tuning.take(intent?.getStringExtra("off"))
        route = Route.of(intent)
        if (intent?.hasExtra("screen") == true) opening++
        // Home, or a screen named by the bench, starts from Inicio itself
        if (openedAsHome) homePresses++
        if (openedAsHome || intent?.hasExtra("screen") == true) {
            // Home leaves a run of the wizard from Ajustes; a first start's stays, Inicio having nothing without it
            if (setupAgain == true) setupAgain = null
            closePages()
            playing = null
            playerPerson = null
            trailer = null
            episodeVideo = null
            PhoneBridge.drop()
            // A game playing writes where it was left first, then closes (JugarScreen's leave)
            if (gaming != null) GameKeys.leave()
        }
        // Panel rápido's Ajustes (quick/QuickActivity.kt): Vesper's own, whatever was left open, as Home leaves it
        if (intent?.getStringExtra(com.vesper.tv.quick.QuickLaunch.EXTRA_OPEN) == com.vesper.tv.quick.QuickLaunch.OPEN_SETTINGS) {
            playing = null
            playerPerson = null
            trailer = null
            episodeVideo = null
            if (gaming != null) GameKeys.leave()
            goTo(Place.SETTINGS)
        }
        intent?.getIntExtra("rows", 0)?.takeIf { it > 0 }?.let { rows = it }
        Out.i("screen: ${route.name}${if (openedAsHome) " (home)" else ""}" +
            if (Tuning.off.isEmpty()) "" else " without ${Tuning.off.sorted().joinToString(",")}")
        // Ver ahora on Android's notification of a reminder
        ReminderTargets.of(intent)?.let { answer(it) }
    }

    /**
     * Ver ahora on a reminder: its channel on (or its app opened), or the series' next episode for the household; a game
     * playing writes where it was left and closes first.
     */
    private fun answer(target: ReminderTargets.Target) {
        if (gaming != null) GameKeys.leave()
        lifecycleScope.launch {
            when (target) {
                is ReminderTargets.Target.Watch -> {
                    val channel = reminderChannel(this@MainActivity, target.channel) ?: return@launch
                    val live = playback?.takeIf { it.args.live }
                    when {
                        channel.origin == Origin.APP -> openApp(this@MainActivity, channel)
                        live != null -> live.tune(channel)
                        else -> watchLive(channel)
                    }
                }
                is ReminderTargets.Target.Series -> {
                    val episode = reminderEpisode(this@MainActivity, target.id)
                    if (episode != null) play(episode.id, episode.resumeSeconds)
                    else runCatching { UUID.fromString(target.id) }.getOrNull()?.let { open(Title(it, Kind.SERIES, target.name)) }
                }
            }
        }
    }

    /**
     * Sonando ahora over whatever shows, from the clock's capsule's mark (any place's top): Back comes back there. Música
     * opens it inside itself instead (MusicaScreen gives its own).
     */
    private fun openNowPlaying() {
        push(Layer.Music(nowPlaying = true, alone = true))
    }

    /**
     * What a phone asked of the screen (phone/), as it comes: its words in Buscar, opened anew over Inicio; its YouTube video
     * over whatever shows, as a trailer. Nothing over the first-run wizard, a video or a game (the phone heard so already).
     */
    private fun takePhone(ask: PhoneAsk) {
        PhoneBridge.ask = null
        if (setupAgain != null || playing != null || gaming != null) return
        when (ask) {
            is PhoneAsk.Search -> {
                trailer = null
                episodeVideo = null
                replacePages(Layer.Typed(ask.words, ++phoneSearches))
            }
            is PhoneAsk.Watch -> openTrailer(TrailerAsk(ask.title.ifEmpty { "YouTube" }, shared = true,
                known = listOf(TrailerRef.YouTube(ask.videoId, null, ask.title.ifEmpty { null }, com.vesper.tv.trailer.From.TMDB))))
        }
    }

    /** A trailer over whatever shows; music that plays gives way to it (its own audio focus). */
    private fun openTrailer(ask: TrailerAsk) {
        MusicHub.pause()
        trailer = ask
    }

    /** A pódcast's episode watched over whatever shows: what plays gives way to it (its own sound too, Ver vídeo's). */
    private fun openEpisodeVideo(ask: EpisodeVideoAsk) {
        MusicHub.pause()
        trailer = null
        episodeVideo = ask
    }

    private fun play(id: UUID, start: Int) {
        // Its watched mark is Jellyfin's again once it plays, not one a card's menu set before
        Marked.forgetPlayed(id)
        // Music gives way to a video (its audio focus would stop it; this stops it before the video's first frame), and
        // a trailer (a reminder's Ver ahora over it)
        MusicHub.pause()
        trailer = null
        episodeVideo = null
        playing = PlayerArgs.play(id, start)
    }

    /** A channel of En directo put on (one of a broadcaster's app opens in it before this: ui/LiveParts.kt's openApp). */
    private fun watchLive(channel: Channel) {
        MusicHub.pause()
        trailer = null
        episodeVideo = null
        playing = PlayerArgs.live(channel.key)
    }

    /** The player closes: Inicio and the pages load again (progress, Seguir viendo). */
    private fun leavePlayer() {
        playerPerson = null
        playing = null
        playback = null
        refresh++
    }

    /** The rail's place over the pages: the bottom layer's, Inicio's under a page opened from Inicio. */
    private fun placeOf(layer: Layer): Place = when (layer) {
        Layer.Search, Layer.Ask, is Layer.Typed -> Place.SEARCH
        Layer.MyList -> Place.MY_LIST
        Layer.Settings -> Place.SETTINGS
        is Layer.Grid -> layer.shelf.place()
        Layer.Live, is Layer.Guide -> Place.LIVE
        is Layer.Music -> Place.MUSIC
        Layer.Games -> Place.GAMES
        is Layer.Page, is Layer.People, Layer.AllApps -> Place.HOME
        is Layer.Resumen -> Place.SETTINGS
    }

    private fun open(title: Title) {
        push(Layer.Page(title))
    }

    /**
     * A place of the rail: Inicio closes what is over it; any other opens over Inicio, in place of whatever
     * was open. False for the places not built yet.
     */
    private fun goTo(place: Place): Boolean {
        if (place == Place.HOME) {
            closePages()
            return true
        }
        val layer = when (place) {
            Place.SEARCH -> Layer.Search
            Place.MY_LIST -> Layer.MyList
            Place.SETTINGS -> Layer.Settings
            Place.LIVE -> Layer.Live
            Place.MUSIC -> Layer.Music()
            Place.GAMES -> Layer.Games
            else -> place.shelf()?.let { Layer.Grid(it) } ?: return false
        }
        // Over the page it was asked from, so Back retraces the last step; a place already open comes forward instead,
        // what was over it closing. Ajustes composed ahead opens at once, unless it is to open on Aplicaciones
        val at = pages.indexOfFirst { it.layer == layer }
        val ready = warm?.takeIf { layer == Layer.Settings && !AjustesOpening.forApps }
        warm = null
        when {
            at >= 0 -> changePages(pages.take(at + 1))
            ready != null -> {
                ready.opening.warm = false
                changePages(pages + ready)
            }
            else -> push(layer)
        }
        return true
    }

    /**
     * Ajustes composed ahead while the focus rests on its button (look.md 13), unless it is open already; dropped as the
     * focus leaves it. The bench's "aheadpage" off composes it as it opens, as before 17 December 2026.
     */
    private suspend fun keepAjustesWarm() {
        // Not while an Ajustes closing is still fading out: going, it forgets what Ajustes read as it opened (the apps'
        // banners), which the one composed ahead has just read
        snapshotFlow {
            AjustesOpening.near && Tuning.on("aheadpage") && pages.none { it.layer == Layer.Settings } &&
                leaving.none { it.layer == Layer.Settings }
        }.collect { wanted ->
            warm = if (wanted) warm ?: entry(Layer.Settings).also { it.opening.warm = true } else null
        }
    }

    /** A page as the stack holds it: its own [id] (the same title may open twice), how much of it shows, its focus. */
    private class Entry(val id: Long, val layer: Layer) {
        /** 0 before it has come in, 1 whole, back to 0 as it closes ([PageHost]). */
        val shown = Animatable(0f)
        /** Whole on the screen: what lies under it no longer draws. */
        var opaque by mutableStateOf(false)
        /** The focus is somewhere in it. */
        var focused by mutableStateOf(false)
        val focus = FocusRequester()
        /** Ajustes composes itself ahead and comes in once whole (PageOpening); the other pages as they are composed. */
        val opening = PageOpening(ahead = layer == Layer.Settings)
    }

    private fun entry(layer: Layer) = Entry(++entries, layer)

    /**
     * The stack becomes [next] ([PageHost]). Of the pages that leave it, the one that was on top is all that shows: it
     * fades out over what shows again (Back), or, where a new page takes its place, stays whole under the new one until
     * that one is ([held]); those under it go at once. At most [MOST_PAGES] stay, the oldest going first, so a long
     * evening of pages over pages never piles up on the TV's memory.
     */
    private fun changePages(next: List<Entry>) {
        val kept = next.takeLast(MOST_PAGES)
        val coming = kept.lastOrNull()?.takeIf { it !in pages }
        val top = pages.drop(pages.indexOfLast { it in kept } + 1).lastOrNull()
        held = null
        if (top != null) {
            if (coming != null) held = top else leaving = leaving + top
        }
        pages = kept
    }

    /** A page has come in whole: the one it took the place of goes. */
    private fun whole(entry: Entry) {
        if (held != null && pages.lastOrNull() === entry) held = null
    }

    /** [layers] open over the stack, the last on top. */
    private fun push(vararg layers: Layer) = changePages(pages + layers.map(::entry))

    /** The page on top closes (Back): the one under it shows again, where it was. */
    private fun pop() = changePages(pages.dropLast(1))

    /** Every page closes: Inicio. */
    private fun closePages() = changePages(emptyList())

    /** [layer] alone over Inicio, in place of whatever was open. */
    private fun replacePages(layer: Layer) = changePages(listOf(entry(layer)))

    /** The place over the pages: the topmost place in the stack (a title's page has its place's), else Inicio. */
    private fun placeOf(stack: List<Entry>): Place =
        stack.lastOrNull { placeOf(it.layer) != Place.HOME }?.let { placeOf(it.layer) } ?: Place.HOME

    /**
     * A page as it comes and goes (look.md, rule 9), never a cut: it fades in over [Motion.PAGE_IN_MS] over what showed,
     * which goes on drawing until it is whole ([Entry.opaque]); closed ([going]), it fades out over [Motion.PAGE_OUT_MS]
     * over the page under it, which draws again and takes the focus back at once, and then leaves the composition.
     */
    @Composable
    private fun PageHost(entry: Entry, going: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
        LaunchedEffect(going) {
            if (going) {
                entry.opaque = false
                entry.shown.animateTo(0f, Motion.fade(Motion.PAGE_OUT_MS))
                leaving = leaving - entry
            } else {
                // A page composed ahead comes in once opened and whole (PageOpening): Ajustes at once where it was whole
                // before OK, else a moment after it, and never later than WHOLE_WAIT_MS
                snapshotFlow { entry.opening.warm }.first { !it }
                withTimeoutOrNull(WHOLE_WAIT_MS) { snapshotFlow { entry.opening.whole }.first { it } }
                entry.shown.animateTo(1f, Motion.fade(Motion.PAGE_IN_MS))
                entry.opaque = true
                whole(entry)
            }
        }
        // A closing page hands the focus to the one under it: the screens ask for it themselves as they show again
        // (LocalCovered); where none has after two frames, the page under it, or Inicio, takes it in
        LaunchedEffect(going) {
            if (!going) return@LaunchedEffect
            withFrameNanos {}
            withFrameNanos {}
            if (entry.focused) runCatching { (pages.lastOrNull()?.focus ?: inicioFocus).requestFocus() }
        }
        // The fade on the page's own draws, never a full-screen buffer it is drawn into each frame of the fade (pageFade)
        Box(Modifier
            .focusRequester(entry.focus)
            .onFocusChanged { entry.focused = it.hasFocus }
            .then(modifier)
            .graphicsLayer {
                alpha = entry.shown.value
                compositingStrategy = pageFade
            }) { content() }
    }

    /** What opens over Inicio: Buscar, Mi lista, Ajustes, one of the rail's grids, a title's page, or someone's. */
    private sealed interface Layer {
        data object Search : Layer
        /** ¿Qué vemos? (Inicio's pill): Buscar, listening as it opens. */
        data object Ask : Layer
        /** Buscar with the words a phone sent ([asked]: one more each time, so each opens anew). */
        data class Typed(val words: String, val asked: Int) : Layer
        data object MyList : Layer
        data object Settings : Layer
        data class Grid(val shelf: Shelf) : Layer
        data class Page(val title: Title) : Layer
        data class People(val person: Person, val from: Title?) : Layer
        /** En directo, and its guide over it, opened on a channel ([start]: its key). */
        data object Live : Layer
        /** Juegos: the household's games, played inside Vesper (ui/Juegos.kt, ui/Jugar.kt). */
        data object Games : Layer
        /** Todas las apps (Inicio's Apps tile): every app on the TV in its section (ui/TodasLasApps.kt). */
        data object AllApps : Layer
        data class Guide(val start: String?) : Layer
        /** Tu resumen of a month or a year (its key, "2026-11"), opened from Ajustes › Inicio. */
        data class Resumen(val key: String) : Layer
        /**
         * Música (YouTube Music), opened on Sonando ahora with [nowPlaying]; [alone], Sonando ahora alone (the capsule's mark),
         * or the page [opening] alone (a card of Mi lista's music).
         */
        data class Music(val nowPlaying: Boolean = false, val alone: Boolean = false, val opening: MusicView? = null) : Layer
    }

    override fun onStart() {
        super.onStart()
        playback?.foreground()
        freshAfterHours()
    }

    /**
     * Back after four hours or more away (the TV asleep, another app in front), as Netflix does and Kodyfin did (Fresh
     * after hours asleep): Inicio from its top, the focus on the first app as a press of Home leaves it, and its rows
     * loaded again, Seguir viendo first. Never over what plays or waits paused, a game, a trailer or a pódcast's video,
     * nor over a first start's wizard.
     */
    private fun freshAfterHours() {
        val since = stoppedAt ?: return
        stoppedAt = null
        val away = SystemClock.elapsedRealtime() - since
        if (away < FRESH_AFTER_MS || playing != null || gaming != null || videoOver || setupAgain == false) return
        Out.i("inicio: fresh after ${away / 3_600_000} h away")
        if (setupAgain == true) setupAgain = null
        closePages()
        PhoneBridge.drop()
        homePresses++
        refresh++
    }

    /**
     * The TV sleeps or another app comes in front: what plays ends for Jellyfin and waits paused, and what the night turned
     * on in the soundbar goes at once (sonos/Soundbar.kt).
     */
    override fun onStop() {
        stoppedAt = SystemClock.elapsedRealtime()
        playback?.background()
        VesperApp.of(this).soundbar.left()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        isHome = com.vesper.tv.dev.DevProvider.homeEnabled(packageManager, packageName)
        VesperApp.of(this).bench.host = this
        // A phone's keys come in as the remote's while Vesper is in front
        PhoneBridge.resumed(this)
    }

    override fun onPause() {
        val bench = VesperApp.of(this).bench
        if (bench.host === this) bench.host = null
        PhoneBridge.resumed(null)
        super.onPause()
    }

    companion object {
        /** The extra of the intent that brings Vesper in front for a phone (phone/PhoneHostAndroid.kt). */
        const val PHONE = "phone"

        /** Away this long, Inicio starts again from its top (Fresh after hours asleep): four hours, as Kodyfin. */
        private const val FRESH_AFTER_MS = 4 * 60 * 60 * 1000L

        /** The pages kept open over one another at most: each stays composed, with its pictures, while it is covered. */
        private const val MOST_PAGES = 8

        /** The longest a page composed ahead keeps the screen waiting once opened, whole or not (PageHost). */
        private const val WHOLE_WAIT_MS = 1_000L
    }

    override fun onDestroy() {
        autopilot.cancel()
        recorder.release()
        com.vesper.tv.quick.QuickHooks.release(this)
        super.onDestroy()
    }

    private fun vsyncNs(): Long = (1e9 / (display?.refreshRate ?: 60f)).toLong()

    /** "walk:<plan>:<ms>:<tap|hold>": the walk from the screen's first focusable item, frames recorded. */
    override fun run(plan: String): Boolean {
        if (autopilot.running) return false
        val parsed = Plan.parse(plan, rows) ?: return false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { focusStart.requestFocus() }
        handler.postDelayed({
            val video = playback?.player?.videoDecoderCounters?.also { it.ensureUpdated() }
            val renderedBefore = video?.renderedOutputBufferCount ?: 0
            val droppedBefore = video?.droppedBufferCount ?: 0
            recorder.start()
            benchStarted = System.currentTimeMillis()
            Out.i("bench: ${route.name} $plan started")
            autopilot.run(parsed) { keys, ms ->
                val frames = recorder.stop(vsyncNs())
                val result = JSONObject()
                    .put("screen", route.name).put("plan", parsed.name).put("interval_ms", parsed.intervalMs)
                    .put("hold", parsed.hold).put("keys", keys).put("ms", ms)
                    .put("frames", frames.toJson())
                    .put("refresh_hz", (display?.refreshRate ?: 0f).toDouble())
                    .put("pss_kb", Debug.getPss())
                    .put("notes", JSONObject(notes.toString()))
                playback?.player?.videoDecoderCounters?.let { counters ->
                    counters.ensureUpdated()
                    result.put("video", JSONObject()
                        .put("rendered", counters.renderedOutputBufferCount - renderedBefore)
                        .put("dropped", counters.droppedBufferCount - droppedBefore))
                }
                Out.result(this, "bench", result)
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }, 700)
        return true
    }

    /** A manual window: the user walks with the real remote between "start" and "stop". */
    override fun mark(action: String): String = when (action) {
        "start" -> {
            recorder.start()
            benchStarted = System.currentTimeMillis()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            "recording"
        }
        "stop" -> {
            val frames = recorder.stop(vsyncNs())
            val result = JSONObject().put("screen", route.name).put("plan", "remote")
                .put("ms", System.currentTimeMillis() - benchStarted).put("frames", frames.toJson())
                .put("refresh_hz", (display?.refreshRate ?: 0f).toDouble()).put("pss_kb", Debug.getPss())
            Out.result(this, "bench", result)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            "frames ${frames.count}"
        }
        else -> "unknown"
    }
}
