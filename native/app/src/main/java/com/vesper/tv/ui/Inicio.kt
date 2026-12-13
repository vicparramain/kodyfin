package com.vesper.tv.ui

import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.Frost
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.dream.DreamStore
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.ui.look.glass
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.Services
import com.vesper.tv.R
import java.time.LocalDate
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.episodeId
import com.vesper.tv.daily.ComingDay
import androidx.compose.ui.res.stringArrayResource
import com.vesper.tv.Tuning
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.HomeCheck
import com.vesper.tv.apps.AppRowStore
import com.vesper.tv.apps.AppTile
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row as MediaRowData
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.RowTitles
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.SpanishPlots
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.jellyfin.spokenRating
import com.vesper.tv.ui.look.Badge
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.drawLibraryMark
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.MadeCover
import com.vesper.tv.ui.look.MadeCoverArt
import com.vesper.tv.weather.Sky
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.MetaLine
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.trailer.TrailerButton
import com.vesper.tv.ui.look.Rating
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import androidx.compose.foundation.text.BasicText
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.translate
import com.vesper.tv.ui.look.Fonts
import com.vesper.tv.ui.look.Look
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import coil3.size.Scale
import coil3.request.CachePolicy
import coil3.request.allowHardware
import com.vesper.tv.ui.look.LocalCovered
import androidx.compose.ui.draw.drawWithContent
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.services.PutAside
import com.vesper.tv.setup.AppsOnly
import com.vesper.tv.daily.AiRows
import com.vesper.tv.apps.AppRow
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.derivedStateOf
import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.pluralStringResource
import com.vesper.tv.ai.BuscarAsk
import com.vesper.tv.marathon.Marathons
import com.vesper.tv.marathon.PlanWords
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import com.vesper.tv.ai.Plain
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Libraries
import com.vesper.tv.jellyfin.Library
import com.vesper.tv.jellyfin.LibraryPrefs
import com.vesper.tv.jellyfin.LibraryShelf
import com.vesper.tv.jellyfin.LiveMark
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfMark
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.TileMark
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.ContinueOrder
import com.vesper.tv.jellyfin.VideoMark
import com.vesper.tv.apps.TvListings
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Guide
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.LiveWatched
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Schedule
import java.time.LocalDateTime
import java.time.Instant
import java.time.ZoneId
import androidx.compose.runtime.DisposableEffect
import com.vesper.tv.player.Sleep
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.topGlass
import com.vesper.tv.ui.look.Evening
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.SleepChip
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.EmptyState
import com.vesper.tv.ui.look.appear
import com.vesper.tv.ui.look.SpotDots
import com.vesper.tv.ui.look.eveningTone
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.homeShadeOpen
import com.vesper.tv.ui.look.shelvesScrim

/**
 * The side margin of every page, the same on both sides: Vesper Home's EDGE (64 dp, 128 here). Until 12 December 2026 it
 * was 168 on the left, beside the tvOS look's rail, and the pages kept that room after the rail had gone (the user).
 */
internal const val GUTTER = 128
internal const val HERO_REST_MS = 350L
/**
 * How long the focus rests on a card before the spotlight tells it (its words, its backdrop): a walk along a row flashes
 * no picture, and a card looked at is told without a wait one notices.
 */
private const val SPOT_REST_MS = 280L
/** How long the focus rests on a card before the backdrops round it are fetched ahead ([BackdropsAhead]). */
private const val BACKDROPS_AHEAD_AFTER_MS = 250L
/** The series' chips are asked for this long after Inicio, so its own requests go first. */
private const val FRESH_AFTER_MS = 1500L
/**
 * The carousel's next pick comes after this long, keys or not (Vesper Home's Change title every, 12 s by default; the
 * household's wish of 12 December 2026: it moves while they use the TV too).
 */
private const val CAROUSEL_MS = 12_000L
/** How often the pick's dot fills on: ten times a second redraws it alone, a third of a pixel a step. */
private const val SPOT_RUN_TICK_MS = 100L

// The column's items, in board pixels (docs/redesign: Main, InicioSeguir, InicioTop10)
/**
 * From a row's title to its cards: room for the focused card's lift under the title (InicioSeguir 58, InicioTop10
 * 62; CardShape's table). Aplicaciones takes the landscape rows' 58: at the board's 50 its focused tile touched the
 * title (the user, 8 December 2026).
 */
internal fun titleToCards(shape: RowShape) = shape.card().titleToCards

/** A row's cards in Vesper's table of shapes. */
internal fun RowShape.card(): CardShape = when (this) {
    RowShape.LANDSCAPE -> CardShape.LAND
    RowShape.POSTER -> CardShape.POSTER
    RowShape.TILE -> CardShape.TILE
    RowShape.COVER -> CardShape.COVER
}
/** Room above and below a row's cards for the lift and its shadow, inside the row's list. */
internal const val LIFT_ROOM_TOP = 24
internal const val LIFT_ROOM_BOTTOM = 84

private sealed interface Load {
    data object Loading : Load
    data object NotConfigured : Load
    /**
     * Inicio's rows; [alone] the apps alone, without Jellyfin (the wizard's Ahora no: setup/AppsOnly), [away] those
     * for a Jellyfin that has not answered yet (InicioWait).
     */
    data class Ready(val data: InicioData, val apps: List<AppTile>, val alone: Boolean = false, val away: Boolean = false) : Load
}

/** Inicio with the apps alone (setup/AppsOnly): Ahora no's, or with [away] for a Jellyfin that has not answered. */
private fun alone(context: android.content.Context, titles: RowTitles, away: Boolean = false): Load.Ready {
    val apps = AppCatalog.tvApps(context)
    ContinueHidden.load(context)
    PutAside.refs(context)
    val rows = AppsOnly.rows(titles.live, titles.liveNote, titles.listening, titles.games, InicioPrefs.hidden(context))
    Out.i("inicio: the apps alone, ${apps.size} apps" + if (away) ", Jellyfin away" else "")
    return Load.Ready(InicioData(emptyList(), RowOrder.sort(rows, InicioPrefs.order(context)) { it.key }), apps,
        alone = true, away = away)
}

/**
 * A row from its title to the next one's (InicioSeguir: 436 to 770; InicioTop10: 396 to 860); a row of tiles as the
 * apps' (Bibliotecas, Explorar por género).
 */
internal fun rowHeight(shape: RowShape) = when (shape) {
    RowShape.LANDSCAPE -> titleToCards(shape) + CardShape.LAND.h + 14 + 24 + 40
    RowShape.POSTER -> titleToCards(shape) + CardShape.POSTER.h + 42
    RowShape.TILE -> titleToCards(shape) + CardShape.TILE.h + 42
    // The name and the line under each cover, as Música's rows
    RowShape.COVER -> titleToCards(shape) + CardShape.COVER.h + 14 + 24 + 24 + 40
}

/**
 * A row with a caption under its cards (Próximamente's) takes a little more (InicioProximamente: 52 to the next title);
 * one still waiting to be filled, none.
 */
internal fun rowHeight(row: MediaRowData) =
    if (row.pending) 0 else rowHeight(row.shape) + if (row.caption != null) CAPTION_ROOM else 0
private const val CAPTION_ROOM = 10
/** Próximamente's row key: its cards carry their day, and its hero says when. */
private const val UPCOMING = "upcoming"

/**
 * Inicio, the TV's home: its rows listed once a start (and again after the player, Ajustes' changes, a plan), the apps
 * alone where Jellyfin is not set up or has not answered; drawn as Vesper Home's ([InicioContent]).
 */
@Composable
fun InicioScreen(focusStart: FocusRequester, refresh: Int, home: Int = 0, onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit,
                onPlace: (Place) -> Boolean, onReady: () -> Unit, onGrid: (Shelf) -> Unit = {}, onWatch: (Channel) -> Unit = {},
                onAsk: () -> Unit = {}, onAllApps: () -> Unit = {}) {
    val context = LocalContext.current
    // ¿Qué vemos? while Gemini can answer (a key: Buscar's own rule), read again each time Inicio shows (Ajustes may set one)
    val inicioCovered = LocalCovered.current
    val askOn = remember(inicioCovered) { BuscarAsk.available(context) }
    val look = LocalLook.current
    val titles = RowTitles(stringResource(R.string.row_continue), stringResource(R.string.row_new_movies),
        stringResource(R.string.row_new_episodes), stringResource(R.string.row_because), stringResource(R.string.row_top10),
        stringResource(R.string.row_top10_note), stringResource(R.string.row_finish_saga), stringResource(R.string.row_upcoming),
        stringResource(R.string.row_upcoming_note), stringResource(R.string.upcoming_caption), stringResource(R.string.row_chosen),
        stringResource(R.string.row_ai_note), recommended = stringResource(R.string.row_recommended),
        unwatched = stringResource(R.string.row_unwatched), genres = stringResource(R.string.row_genres),
        libraries = stringResource(R.string.row_libraries), live = stringResource(R.string.row_live),
        liveNote = stringResource(R.string.row_live_note), listening = stringResource(R.string.row_listening),
        games = stringResource(R.string.row_games), youtube = stringResource(R.string.row_youtube))
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The TV's apps' own rows (Seguir viendo's cards of the household's services, Recomendado en YouTube): read again each
    // time Inicio comes to the front, as an app moves its card on while Vesper is away (TvRows)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { TvRows.refresh(context) }
    }
    // A refresh (after the player) keeps the rows on show until the new ones come, so nothing moves meanwhile.
    // A failure tries again while Vesper is in front (InicioWait): as Android's home Vesper starts with the TV,
    // often before its network, and Inicio said "Jellyfin did not answer" until something played (the TV asleep,
    // 8 December 2026); the first listing under Vesper's cover, then the apps alone telling why
    // Ajustes › Inicio: a row hidden, shown or moved there lists the rows again, those on show staying meanwhile
    val rowsVersion = InicioPrefs.version
    // Ajustes › Aplicaciones: an app moved, taken off or added lists the row again
    val appsVersion = AppRowStore.version
    // Ajustes › Inicio › Bibliotecas de Jellyfin: a library switched off or on (or its titles read) lists every row again
    val librariesVersion = LibraryPrefs.version
    // Plan de maratón made, moved or cancelled on a series' page: Seguir viendo again, its series first
    val planVersion = Marathons.version
    // The wizard's Ahora no: the apps alone, and the rows of Inicio's own that need no Jellyfin, until a config is saved
    val appsAlone = AppsOnly.on
    // Vesper's cover over the first listing of its start (EntryCover, Startup), and the network's comings while Inicio
    // waits for Jellyfin (InicioWait)
    val firstCover = remember { com.vesper.tv.Startup.takeCover() }
    val network = remember { NetworkWake(context.applicationContext) }
    val load by produceState<Load>(Load.Loading, refresh, rowsVersion, appsVersion, librariesVersion, planVersion, appsAlone) {
        val server = VesperApp.of(context).server()
        if (server == null) {
            value = if (!appsAlone) Load.NotConfigured else withContext(Dispatchers.IO) { alone(context, titles) }
            return@produceState
        }
        // A config came while Ahora no held (the computer's): Jellyfin's Inicio again, the rail's places with it
        if (appsAlone) AppsOnly.end(context)
        var answered = false
        // The apps alone for a Jellyfin that has not answered, their top telling why (made once a listing)
        var awayLoad: Load.Ready? = null
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (answered) return@repeatOnLifecycle
            // Plan de maratón's line for Inicio's notice, as this listing found it
            var planLine: Marathons.Told? = null
            network.start()
            try {
                // The first listing waits under the cover, its grace counted from Vesper's start; a later one keeps
                // what is on show while it asks
                val grace = if (value == Load.Loading) InicioWait.graceLeft(com.vesper.tv.Startup.sinceStart()) else 0L
                InicioWait.untilHeard(
                    attempt = {
                        withContext(Dispatchers.IO) {
                            val started = System.nanoTime()
                            try {
                                // The day's titles of the household's services for Top 10 and Porque viste (DailyKeeper)
                                val outside = async { runCatching { DailyKeeper.outside(context) }.getOrNull() }
                                // Elegidas para ti, the carousel's reasons and the themed rows: the day's AI pass, with a Gemini key
                                val ai = async { runCatching { DailyKeeper.ai(context) }.getOrNull() }
                                // Plan de maratón: where it stands and its series' card, asked beside the rows only while one runs
                                val plan = async { runCatching { Marathons.stand(context, server, PlanWords(context)) }.getOrNull() }
                                val apps = AppCatalog.tvApps(context)
                                // What the cards' menus took off or put aside, read before the rows first draw
                                ContinueHidden.load(context)
                                PutAside.refs(context)
                                // Recomendado para ti, De tus géneros and Explorar por género: the day's discovery (DailyKeeper)
                                val discovery = async { runCatching { DailyKeeper.discovery(context) }.getOrNull() }
                                // Bibliotecas: the libraries as last heard; asked for only the first time ever
                                val libraries = LibraryPrefs.known(context).ifEmpty { runCatching { server.libraries() }.getOrDefault(emptyList()) }
                                // A row hidden in Ajustes asks for nothing
                                val hidden = InicioPrefs.hidden(context)
                                // Próximamente: its row, and the line of a followed series' hero whichever row its card is in
                                val followed = DailyKeeper.upcoming(context)
                                val made = server.inicio(titles, if ("top10" in hidden) emptyList() else DailyKeeper.top10(context),
                                    DailyKeeper.sagas(context).takeIf { "saga" !in hidden },
                                    followed.takeIf { "upcoming" !in hidden }, outside.await(), hidden, ai.await(),
                                    discovery.await(), libraries,
                                    upcomingTheirs = if ("upcoming" in hidden) emptyList() else DailyKeeper.upcomingTheirs(context, followed))
                                // The plan's series first in Seguir viendo; in the household's order (Ajustes › Inicio's Mover)
                                val standing = plan.await()
                                planLine = standing?.line
                                val led = Marathons.lead(made, standing, titles.resume)
                                val data = led.copy(rows = RowOrder.sort(led.rows, InicioPrefs.order(context)) { it.key },
                                    coming = followed?.series?.toMap().orEmpty())
                                DreamStore.keepInicio(context, data)
                                Out.i("inicio: ${data.picks.size} picks, ${data.rows.size} rows, ${data.rows.sumOf { it.titles.size }} cards, " +
                                    "${apps.size} apps in ${(System.nanoTime() - started) / 1_000_000} ms")
                                Load.Ready(data, apps)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failed: Exception) {
                                Out.failure("inicio: Jellyfin failed", failed)
                                null
                            }
                        }
                    },
                    wakes = network.wakes,
                    graceMs = grace,
                    away = {
                        // The cover, or Ahora no's top, give way to the apps alone telling why; rows on show stay
                        val shown = value
                        if (shown == Load.Loading || shown is Load.Ready && shown.alone && !shown.away) {
                            value = awayLoad ?: withContext(Dispatchers.IO) { alone(context, titles, away = true) }
                                .also { awayLoad = it }
                        }
                    },
                    heard = { ready ->
                        answered = true
                        Marathons.offer(planLine)
                        value = ready
                    })
            } finally {
                network.stop()
            }
        }
    }
    // What is new in the series the household watches, and the films watched in another copy (Seen): heard once Inicio
    // has its rows, and again after playback
    val ready = (load as? Load.Ready)?.alone == false
    LaunchedEffect(refresh, ready) {
        if (!ready) return@LaunchedEffect
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        delay(FRESH_AFTER_MS)
        launch { Seen.refresh(server, force = refresh > 0) }
        Freshness.refresh(server, force = refresh > 0)
    }
    Box(Modifier.fillMaxSize().background(look.ground)) {
        // A first load past the start's (a bench's new start): the loading mark in the screen's middle, under Inicio as it comes
        com.vesper.tv.ui.look.LoadingMark(load == Load.Loading && !firstCover, Modifier.fillMaxSize())
        when (val state = load) {
            Load.Loading -> Unit
            Load.NotConfigured -> InicioWithoutJellyfin(focusStart, onPlace)
            is Load.Ready -> InicioContent(state.data, state.apps, focusStart, onPlay, onOpen, onPlace, onReady,
                onGrid, onWatch, home = home, onAsk = onAsk.takeIf { askOn && !state.alone }, appsOnly = state.alone,
                onAllApps = onAllApps,
                alone = when {
                    !state.away -> Alone.AHORA_NO
                    network.online -> Alone.NO_JELLYFIN
                    else -> Alone.NO_NETWORK
                })
        }
        // Vesper's cover over the first listing of its start, Android's splash's twin (EntryCover)
        if (firstCover) EntryCover(waiting = load == Load.Loading, online = network.online)
    }
}

/**
 * Inicio before Vesper has a Jellyfin (the first-run wizard left before its end): the top bar as on every screen (the
 * clock's capsule, the round buttons, the focus on Ajustes) and the sentence on glass where Inicio's rows start, saying
 * in the household's words where Jellyfin is added (Ajustes › Configuración). Until 13 December 2026 it was a command for
 * the computer on a bare line in the middle of the screen, with nothing to press.
 */
@Composable
internal fun InicioWithoutJellyfin(focusStart: FocusRequester, onPlace: (Place) -> Boolean) {
    val buttons = remember(focusStart) { listOf(FocusRequester(), FocusRequester(), focusStart) }
    Box(Modifier.fillMaxSize()) {
        Clock(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp))
        EmptyState(stringResource(R.string.inicio_no_jellyfin), Modifier.padding(start = Cinema.EDGE.dp, top = Home.SHELVES_TOP.dp),
            line = stringResource(R.string.inicio_no_jellyfin_line))
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = Home.BAR_TOP.dp, end = Cinema.EDGE.dp), buttons, canFocus = true,
            onPlace = { onPlace(it) }, onFocused = {}, onLeft = { true }, onDown = { true })
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focusStart.requestFocus() }
    }
}

/**
 * Inicio as Vesper Home's (12 December 2026; HomeActivity): the title's artwork full screen under everything, Vesper Home's
 * fade over it; at the top the clock's capsule (¿Qué vemos?, the music that plays, Panel rápido), the moon chip while a
 * sleep timer runs and the round buttons; the spotlight, the carousel's pick with Más info and its dots (the next pick
 * every 12 s, keys or not); under it the dock of places and apps, its Apps opening Todas las apps ([onAllApps]). Down from
 * the dock opens the shelves: the dock goes, the shelves rise, and the spotlight, smaller, tells the focused card; Up
 * from the first shelf (or Back) brings the dock back.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InicioContent(data: InicioData, apps: List<AppTile>, focusStart: FocusRequester,
                          onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean,
                          onReady: () -> Unit, onGrid: (Shelf) -> Unit = {}, onWatch: (Channel) -> Unit = {},
                          liveClock: Long? = null, momentAt: LocalDateTime? = null, home: Int = 0, onAsk: (() -> Unit)? = null,
                          appsOnly: Boolean = false, alone: Alone = Alone.AHORA_NO, sleepStandIn: Sleep? = null,
                          onAllApps: () -> Unit = {}) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    /** Más info, the spotlight's one button. */
    val heroButton = remember { FocusRequester() }
    /** ¿Qué vemos? on the clock's capsule ([onAsk]: Buscar listening), and whether the focus goes back to it as Inicio shows again. */
    val askFocus = remember { FocusRequester() }
    var askBack by remember { mutableStateOf(false) }
    /** The top bar's round buttons (Buscar, Mi lista, Ajustes), the moon chip, and which part of the top had the focus last. */
    val topButtons = remember { List(3) { FocusRequester() } }
    val sleepFocus = remember { FocusRequester() }
    var topBack by remember { mutableStateOf<FocusRequester?>(null) }
    /** Each row's focus by its key, kept across reloads (the player's refresh), so a focused card stays focusable. */
    val rowFocus = remember { HashMap<String, RowFocus>() }
    /** The dock's places (no rail): every place but Inicio, Buscar, Mi lista and Ajustes; with the apps alone, those that work so. */
    // With the apps alone (Ahora no, or Jellyfin away) the dock holds only the places that work without Jellyfin
    val dockPlaces = remember(appsOnly) {
        AppsOnly.places(Place.entries, AppsOnly.on || appsOnly).filter { it.group == 1 && it != Place.HOME }
    }
    /** The dock's focus: on its first app as Inicio opens (the apps row's habit), on its first place with no apps. */
    val appsFocus = remember(dockPlaces.size) { RowFocus(if (apps.isEmpty()) 0 else dockPlaces.size) }
    val menus = LocalCardMenus.current
    /** The apps as the dock shows them: an app moved or taken off with its menu changes them here at once. */
    var tiles by remember(apps) { mutableStateOf(apps) }
    /**
     * What Inicio filled itself of its rows that wait (near the focus or a few seconds after it shows, never as it loads):
     * each library's tile and row, Ahora en directo's channels, the other parts' items. Kept across reloads.
     */
    val shelves = remember { mutableStateMapOf<UUID, LibraryShelf>() }
    var liveNow by remember { mutableStateOf<LiveNow?>(null) }
    val shelfItems = remember { mutableStateMapOf<String, List<ShelfItem>>() }
    /** The moment Inicio según la hora orders the rows by: read again only while the focus is at the top, never under it. */
    var moment by remember { mutableStateOf(HourOrder.moment(momentAt ?: LocalDateTime.now())) }
    var listening by remember { mutableStateOf(InicioShelves.listening?.active() == true) }
    val byHour = InicioPrefs.byHour(context)
    val pinned = InicioPrefs.pinned(context)
    /**
     * Para esta noche (Kodyfin's idea, 8 December 2026: "una propuesta diaria a la hora de cenar, según lo que lleváis
     * viendo"): from seven in the evening, with Inicio según la hora, the day's proposal leads the carousel, and Elegidas
     * para ti leaves it out meanwhile (one place for each suggestion).
     */
    val tonight = data.tonight?.takeIf { byHour && moment == Moment.EVENING }
    val picks = remember(data, tonight) { tonight?.let { lead -> listOf(lead) + data.picks.filter { it.id != lead.id } } ?: data.picks }
    /** The rows as filled, in the hour's order, and as the cards' menus left them: taken off, marked watched, put aside ([shownRows]). */
    val putAside = PutAside.version
    val takenOff = ContinueHidden.version
    val filledRows by remember(data, putAside, takenOff, moment, listening, byHour, pinned, tonight) {
        derivedStateOf {
            val filled = data.rows.map { row -> filledRow(row, shelves, liveNow, shelfItems, TvRows.services, TvRows.youtube) }
                .map { row -> if (tonight == null || row.key != AiRows.CHOSEN_KEY) row else row.copy(titles = row.titles.filter { it.id != tonight.id }) }
            val family = familyLibraries(data.libraries)
            val ordered = if (!byHour) filled else HourOrder.arrange(filled, { it.key }, pinned, moment, listening) { row ->
                row.key.startsWith("${Libraries.ROWS_KEY}:") && row.key.substringAfter(':') in family
            }
            shownRows(context, ordered)
        }
    }
    /**
     * The rows filled late whose place showed under the open shelves as they came (a library's, Ahora en directo, Seguir
     * escuchando): held back, still waiting, until the focus next moves from row to row, the shelves close or a page covers
     * Inicio; they then fade in where they stand (look.md, rule 9: what comes late never moves what is on screen). Until 13
     * December 2026 they popped in under the focused row and pushed the rows under it down.
     */
    val held = remember { mutableStateMapOf<String, Unit>() }
    /** The rows as they show: [filledRows], those [held] back still waiting (same places, so their indices are the same). */
    val rows by remember(data, putAside, takenOff, moment, listening, byHour, pinned, tonight) {
        derivedStateOf {
            if (held.isEmpty()) filledRows
            else filledRows.map { row -> if (!row.pending && row.key in held) row.copy(pending = true) else row }
        }
    }
    /** The rows now, for the effects that outlive a composition (the focus's, the fills'), and as filled, held ones too. */
    val rowsNow by rememberUpdatedState(rows)
    val filledNow by rememberUpdatedState(filledRows)
    // What is on is read at this time, again every half minute (the shots hold it still)
    val liveTime = liveClock ?: rememberLiveNow()
    /** The app Mover carries along the dock, and the dock as it was, for Back. */
    var moving by remember { mutableStateOf<String?>(null) }
    var before by remember { mutableStateOf<List<AppTile>>(emptyList()) }
    /** OK left a moved app where it was: the rest of that press (a held key's repeats, its release) goes nowhere. */
    var okHeld by remember { mutableStateOf(false) }

    var pick by remember { mutableIntStateOf(0) }
    // Para esta noche comes first as the evening starts, and goes as it ends: the carousel starts again from its first pick
    LaunchedEffect(tonight?.id) { if (pick != 0) pick = 0 }
    /** Where the focus is: 0 the top (Más info, the top bar), 1 the dock, then the shelves' rows (the shelves open). */
    var focusedItem by remember { mutableIntStateOf(1) }
    var focusedTitle by remember { mutableStateOf<Title?>(null) }
    /** The focused card's place in its row. */
    var focusedIndex by remember { mutableIntStateOf(0) }
    var restedTitle by remember { mutableStateOf<Title?>(null) }
    /** The focused card's place in Top 10 (the spotlight's "N.º 2 de la semana"), and the rested one's. */
    var focusedRank by remember { mutableStateOf<Int?>(null) }
    var restedRank by remember { mutableStateOf<Int?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** The notice of what came from Mi lista's titles from elsewhere, held longer. */
    var arrival by remember { mutableStateOf<String?>(null) }
    val firstRowItem = 2
    // The focus's state is read through derived states and in effects, never in the page's body: a press along the shelves
    // composes again only what shows it (the cards, then the spotlight once it rests). Read in the body, every press composed
    // the whole page again, every row with it, 20 to 30 ms on the TV, a frame or two lost each time (13 December 2026)
    val top by remember { derivedStateOf { focusedItem < firstRowItem } }
    /** The shelves are open while the focus is in them (HomeActivity.setShelvesOpen). */
    val open = !top
    /** [open] read where the focus asks for it (the cards' and the dock's focus properties): opening composes no row again. */
    val openNow = remember { { focusedItem >= firstRowItem } }
    val closedNow = remember { { focusedItem < firstRowItem } }
    /**
     * The shelves' focused row, kept as they close: the rows above it stay gone while the shelves fade out. Faded by the
     * focus alone, they came back over the spotlight as the shelves went (the PC's shots, 13 December 2026).
     */
    var shelfItem by remember { mutableIntStateOf(firstRowItem) }
    /** Under a page or the player, the item the focus goes back to as Inicio shows again; -1 while it shows. */
    var comingBack by remember { mutableIntStateOf(-1) }
    /** One more each time the shelves have closed: every row back at its first card (HomeReset), as Home's press does. */
    var rowsBack by remember { mutableIntStateOf(0) }
    val covered = LocalCovered.current
    /** Vesper Home's evening: from half an hour after sunset to sunrise, read again every minute ([Evening]). */
    val evening by produceState(remember { eveningNow(context, momentAt) }, momentAt) {
        while (true) {
            value = eveningNow(context, momentAt)
            if (momentAt != null) break
            delay(MOMENT_EVERY_MS)
        }
    }

    /** The focus on Más info, where there is a pick to open; else on the dock's start (a key into a row: RowFocus). */
    fun toSpot(): Boolean =
        if (!appsOnly && picks.isNotEmpty()) runCatching { heroButton.requestFocus() }.getOrDefault(false) else appsFocus.home()

    /** Up to the clock's capsule: ¿Qué vemos?, else the music's mark, else the time; else Buscar. */
    fun toCapsule(): Boolean {
        if (onAsk != null && runCatching { askFocus.requestFocus() }.getOrDefault(false)) return true
        return CapsuleKeys.reach() || CapsuleKeys.toQuick() || runCatching { topButtons[0].requestFocus() }.getOrDefault(false)
    }

    /**
     * The focus on [item]: the top (the part of it left last: Más info, a round button, the moon chip; ¿Qué vemos? while
     * Inicio comes back from it), the dock, or a row's card; false when that is not there. With the apps alone (Ahora no)
     * the top is the dock.
     */
    fun focusBack(item: Int = focusedItem): Boolean = when {
        appsOnly && item < firstRowItem -> appsFocus.restore()
        // The pill is kept until Inicio's way back is done (LaunchedEffect(covered) lets go): it asks here twice, as the
        // focus enters Inicio and a frame later (the TV, 9 December 2026: ¿Qué vemos? cancelled came back to Ver ficha)
        item == 0 && askBack -> runCatching { askFocus.requestFocus() }.getOrDefault(false) || toSpot()
        item == 0 -> topBack?.let { runCatching { it.requestFocus() }.getOrDefault(false) } == true || toSpot()
        item < firstRowItem -> appsFocus.restore()
        else -> rows.getOrNull(item - firstRowItem)?.let { rowFocus[it.key]?.restore() } == true
    }

    /**
     * Down from the dock: the shelves open, the focus on the first row's first title (HomeActivity.setShelvesOpen; the
     * rows' rule, RowFocus: a key into a row lands on its first title).
     */
    fun openShelves(): Boolean {
        val first = rows.indexOfFirst { !it.pending }
        if (first < 0) return false
        val row = rows[first]
        // The spotlight tells the card the focus lands on from the move's first frame (its words and its backdrop began to
        // change twice, the frame before the focus came telling another)
        row.titles.firstOrNull()?.let { title ->
            focusedTitle = title
            focusedIndex = 0
            focusedRank = if (row.ranked && title.elsewhere == null) 1 else null
        }
        focusedItem = firstRowItem + first
        shelfItem = focusedItem
        scope.launch {
            listState.scrollToItem(0)
            // The cards take the focus once the shelves are open: a frame later
            awaitFrame()
            if (!rowFocus.getOrPut(row.key) { RowFocus() }.home()) {
                awaitFrame()
                rowFocus[row.key]?.home()
            }
        }
        return true
    }

    /**
     * Up from the first shelf, or Back: the shelves close and the dock comes back, the focus on its start (its first app);
     * once the shelves have gone every row is back at its first title, as a key leaving a row sends it there (RowFocus).
     */
    fun closeShelves() {
        focusedItem = 1
        scope.launch {
            awaitFrame()
            if (!appsFocus.home()) {
                awaitFrame()
                appsFocus.home()
            }
            delay(Motion.PAGE_OUT_MS.toLong())
            if (focusedItem < firstRowItem) {
                rowFocus.values.forEach { it.moved(0) }
                rowsBack++
            }
        }
    }
    // A row a menu emptied goes: the focus that was on the last row comes up to the one before it, or back to the dock
    LaunchedEffect(rows.size) {
        val last = firstRowItem + rows.size - 1
        if (focusedItem > last) {
            if (last < firstRowItem) closeShelves() else {
                focusedItem = last
                shelfItem = last
            }
        }
    }

    /**
     * Before a late row's titles are written ([key]'s, still waiting): where its place shows under the open shelves it is
     * held back ([held]); out of sight (the shelves closed, Inicio covered, its place under the screen's foot) it comes at
     * once, moving nothing on screen.
     */
    fun holdIfShown(key: String) {
        if (comingBack >= 0 || focusedItem < firstRowItem) return
        if (rowsNow.firstOrNull { it.key == key }?.pending != true) return
        val info = listState.layoutInfo
        val place = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (place.offset < info.viewportEndOffset) held[key] = Unit
    }

    // The rows held back come as the focus moves from row to row (the shelves closing too), or as a page covers Inicio
    LaunchedEffect(Unit) {
        snapshotFlow { focusedItem to (comingBack >= 0) }.collect { held.clear() }
    }

    /**
     * Down from the row at [rowIndex] onto one held back under it: it comes, and the focus goes to its first title once it
     * is there (until then it has no card to take the focus, which went on past it).
     */
    fun toHeldBelow(rowIndex: Int): Boolean {
        val all = filledNow
        val next = (rowIndex + 1 until all.size).firstOrNull { !all[it].pending } ?: return false
        val key = all[next].key
        if (key !in held) return false
        held.clear()
        // Unless a press meanwhile took the focus on (a held key)
        val from = firstRowItem + rowIndex
        scope.launch {
            awaitFrame()
            awaitFrame()
            if (focusedItem != from) return@launch
            if (!rowFocus.getOrPut(key) { RowFocus() }.home()) {
                awaitFrame()
                if (focusedItem == from) rowFocus[key]?.home()
            }
        }
        return true
    }

    // The spotlight tells the first card at once as the shelves open, then a card only once the focus rests on it: until 8
    // December 2026 the hero followed every press until the first rest, and a walk along a row rebuilt it at each card
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(focusedTitle, focusedRank, top) }.collectLatest { (title, rank, atTop) ->
            if (atTop) {
                restedTitle = null
                restedRank = null
                return@collectLatest
            }
            if (restedTitle != null) delay(SPOT_REST_MS)
            restedTitle = title
            restedRank = rank
        }
    }
    // The backdrops the spotlight may tell next, into the disk cache once the focus rests on a card: the next cards along
    // its row, the one before, and where Up and Down land (BackdropsAhead)
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(focusedItem, focusedIndex, top) }.collectLatest { (item, index, atTop) ->
            if (atTop) return@collectLatest
            delay(BACKDROPS_AHEAD_AFTER_MS)
            val rowsAt = rowsNow
            val rowIndex = item - firstRowItem
            val row = rowsAt.getOrNull(rowIndex) ?: return@collectLatest
            val along = listOf(index + 1, index + 2, index + 3, index - 1).mapNotNull { row.titles.getOrNull(it) }
            val across = listOf(rowIndex + 1, rowIndex - 1).mapNotNull { rowsAt.getOrNull(it) }
                .mapNotNull { near -> near.titles.getOrNull(rowFocus[near.key]?.current ?: 0) }
            BackdropsAhead.ask(context, (along + across).mapNotNull { it.backdrop })
        }
    }
    // Under a page or the player Inicio waits as it was: not drawn, its carousel still, and its focus back where it was
    // as it shows again
    LaunchedEffect(covered) {
        if (covered) {
            if (comingBack < 0) comingBack = focusedItem
            return@LaunchedEffect
        }
        if (comingBack < 0) return@LaunchedEffect
        // Back on Inicio the spotlight tells the card the focus comes back to at once, never the one it last rested on:
        // the rows may have changed under the page (a reload after the player, Inicio según la hora), and the TV showed NCIS
        // Origins' hero over The Last Anniversary (9 December 2026)
        restedTitle = null
        restedRank = null
        awaitFrame()
        // Usually there already, as the focus entered Inicio (the root's onEnter below)
        focusBack(comingBack)
        comingBack = -1
        askBack = false
    }
    // Inicio según la hora: the moment is read again while the focus is at the top (the spotlight, the dock), never while
    // it is in the shelves, so no row moves where the household is looking; while music plays, Seguir escuchando rises
    LaunchedEffect(top, covered) {
        while (top && !covered) {
            moment = HourOrder.moment(momentAt ?: LocalDateTime.now())
            listening = InicioShelves.listening?.active() == true
            delay(MOMENT_EVERY_MS)
        }
    }
    // Seguir escuchando and Seguir jugando as their parts change them (a collection played, a game left), each row's version
    // as its items were last read: read again while Inicio is out of sight (a page, the player or a game over it, another
    // app in front) or as it comes back (a game's layer goes in the frame its version moves), so the one just played is
    // first as Inicio shows again; never while it shows, where a card would move under the focus (music put on from the
    // row's own card waits so). Ahora en directo follows the channels' history by itself (LiveWatched, a state)
    val shelvesRead = remember { HashMap<String, Int>() }
    val shelfVersions = mapOf(InicioRows.LISTENING to (InicioShelves.listening?.version ?: 0),
        InicioRows.GAMES to (InicioShelves.games?.version ?: 0))
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val away = covered || !lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val wasAway = remember { booleanArrayOf(false) }
    LaunchedEffect(away, shelfVersions) {
        val back = wasAway[0] && !away
        wasAway[0] = away
        for (row in InicioShelves.stale(shelvesRead, shelfVersions, away, back)) {
            val provider = InicioShelves.of(row) ?: continue
            val version = shelfVersions.getValue(row)
            try {
                val items = withContext(Dispatchers.IO) { provider.recent(context.applicationContext) }
                holdIfShown(row)
                shelfItems[row] = items
                shelvesRead[row] = version
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("inicio: a row of its own failed", failed)
            }
        }
    }
    // Inicio's own rows (Ahora en directo, Seguir escuchando and jugando, each library's tile and row), filled one at a
    // time, never as Inicio loads: at once as the focus comes near one, every other a few seconds after Inicio shows, keys
    // or not ([FillTurn]); one light request a library, none for the channels (what En directo keeps) or the other parts'
    // items (theirs)
    val coveredNow by rememberUpdatedState(covered)
    LaunchedEffect(data) {
        val shownAt = SystemClock.uptimeMillis()
        val app = context.applicationContext
        val left = fills(data, shelves.keys).toMutableList()
        val started = SystemClock.uptimeMillis()
        var asked = 0
        while (left.isNotEmpty()) {
            val shown = rowsNow
            val turn = if (coveredNow) null else FillTurn.next(left.map { fill -> shown.indexOfFirst { it.key == fill.anchor } },
                focusRow = focusedItem - firstRowItem, settled = SystemClock.uptimeMillis() - shownAt >= FILL_AFTER_MS)
            if (turn == null) {
                delay(FILL_POLL_MS)
                continue
            }
            val fill = left.removeAt(turn)
            try {
                // Each one held back first where its place shows under the open shelves (holdIfShown)
                when (fill) {
                    is RowFill.Live -> {
                        val made = withContext(Dispatchers.IO) {
                            LiveKeeper.load(app)
                            LiveFavourites.load(app)
                            LiveWatched.load(app)
                            val tv = LiveApps.last ?: LiveApps.read(app)
                            LiveNow(LiveChannels.offered(LiveKeeper.lineup, tv.labels), LiveKeeper.guide, tv)
                        }
                        holdIfShown(fill.anchor)
                        liveNow = made
                    }
                    is RowFill.Items -> InicioShelves.of(fill.row)?.let { provider ->
                        val version = provider.version
                        val items = withContext(Dispatchers.IO) { provider.recent(app) }
                        holdIfShown(fill.anchor)
                        shelfItems[fill.row] = items
                        shelvesRead[fill.row] = version
                    }
                    is RowFill.Lib -> {
                        val made = LibraryFill.standIn?.invoke(fill.library) ?: VesperApp.of(app).server()?.let { server ->
                            asked++
                            withContext(Dispatchers.IO) { server.libraryShelf(fill.library) }
                        }
                        if (made != null) {
                            holdIfShown(fill.anchor)
                            shelves[fill.library.id] = made
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("inicio: a row of its own failed", failed)
            }
            delay(FILL_STEP_MS)
        }
        if (asked > 0) Out.i("inicio: $asked libraries' tiles and rows in ${SystemClock.uptimeMillis() - started} ms")
        // What the household can walk down to, by the rows' kinds and counts (never a title)
        val shown = filledNow
        Out.i("inicio: ${shown.count { !it.pending }} rows on show (${shown.filter { !it.pending }
            .joinToString { it.key.substringBefore(':') }}), ${shown.count { it.pending }} left empty")
    }
    // Unless Ajustes › Inicio stops it, the carousel moves on every 12 s (in the evening Vesper Home's 20 s at least), keys
    // or not, as Vesper Home's spotlight does; a pick stepped to by hand gets its whole wait. Never while the shelves are open
    // (there the spotlight follows the focused card), a menu is up or an app moves
    // The pick's dot fills as the wait runs (the user, 13 December 2026: «la barra no se llena en progreso»), from empty
    // again with each pick, the timer's or one stepped to; still where the wait stops (a menu, an app moving), whole where
    // the carousel does not move and with Menos animaciones
    val advances = InicioPrefs.advances(context)
    val autoAdvance = advances && picks.size >= 2 && !appsOnly
    val menuShown = menus.shown != null
    var spotRun by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(top, pick, covered, autoAdvance, menuShown, moving, evening, Motion.less) {
        if (!autoAdvance) spotRun = 1f
        if (covered || !top || !autoAdvance || menuShown || moving != null) return@LaunchedEffect
        val wait = Evening.spotMs(CAROUSEL_MS, evening)
        val from = SystemClock.uptimeMillis()
        while (true) {
            val run = (SystemClock.uptimeMillis() - from).toFloat() / wait
            if (run >= 1f) break
            spotRun = if (Motion.less) 1f else run
            delay(SPOT_RUN_TICK_MS)
        }
        pick = (pick + 1) % picks.size
    }
    // The screensaver, Inicio en reposo, opens on the pick shown last (dream/Reposo.kt)
    LaunchedEffect(pick, picks) { picks.getOrNull(pick)?.let { DreamStore.lastPick = it.id.toString() } }
    // The focused title stands in only for the frame before the effect above takes it as rested
    // A series the household follows says when its next episode comes, whichever row its card is in (Kodyfin's Próximamente)
    // Derived states, read only by the canvas, the atmosphere and the spotlight's words (InicioCanvas, InicioWords): the
    // focus resting on a card composes those again, never the page
    val subject = remember(picks, data) {
        derivedStateOf {
            (if (top) picks.getOrNull(pick) else restedTitle ?: focusedTitle)?.let { shown ->
                if (top || shown.coming != null || shown.kind != Kind.SERIES) shown
                else data.coming[shown.id]?.let { shown.copy(coming = it) } ?: shown
            }
        }
    }
    val subjectRank = remember { derivedStateOf { if (top) null else if (restedTitle != null) restedRank else focusedRank } }

    // The shelves move only here: the focused row's heading to the shelves' top, under the spotlight, the same line for
    // every row whatever its height; again as a row above it changes (a card's menu emptied one), never as one under it
    // fills, whose glide would start over. One decelerating glide ([ShelvesGlide]) that the next press takes on from where
    // it is: until 13 December 2026 each press started a 280 ms ease-in-out from rest, slow to set off, so a held key's
    // rows lagged and crept
    val heights = remember(rows) { rows.map { shelfHeight(it) } }
    val heightsNow by rememberUpdatedState(heights)
    /** Where the last glide was going: what is left of it as the next press comes is how far behind the column is. */
    val glidingTo = remember { intArrayOf(0) }
    /** The glide to [item]'s row, the rows [above] it this high. */
    suspend fun glideTo(item: Int, above: List<Int>) {
        if (item < firstRowItem) return
        val index = item - firstRowItem
        if (index !in heightsNow.indices) return
        val target = with(density) { above.sumOf { it.dp.roundToPx() } }
        val now = with(density) { heightsNow.take(listState.firstVisibleItemIndex).sumOf { it.dp.roundToPx() } } +
            listState.firstVisibleItemScrollOffset
        val step = kotlin.math.abs(target - glidingTo[0])
        glidingTo[0] = target
        ShelvesGlide.run(listState, from = now.toFloat(), to = target.toFloat(),
            farPx = step + with(density) { ShelvesGlide.LAG.dp.toPx() }, instant = Motion.less)
    }
    // Again as the focused item changes, or a row above it does (a card's menu emptied one); never as one under it fills
    LaunchedEffect(Unit) {
        snapshotFlow { focusedItem to heightsNow.take((focusedItem - firstRowItem).coerceAtLeast(0)) }
            .collectLatest { (item, above) -> glideTo(item, above) }
    }

    /** OK on a title of the household's services: its app on the TV, on the title's search where it has one. */
    fun openOutside(mark: ElsewhereMark, name: String) {
        val service = Services.of(mark.service) ?: return
        scope.launch {
            if (!AppCatalog.openService(context, service, name)) Out.i("inicio: ${service.key}'s app did not open")
        }
    }

    /** OK on a channel of Ahora en directo: it plays, or an app's channel opens its app (Directo's rule). */
    fun watchChannel(key: String) {
        val live = liveNow ?: return
        val channel = live.channel(key) ?: return
        if (channel.origin != Origin.APP) return onWatch(channel)
        if (!openApp(context, channel)) {
            notice = context.getString(R.string.live_app_missing, channel.app?.let { live.apps.labels[it] } ?: channel.name)
        }
    }

    /**
     * OK on a card of the TV's apps' own rows (a service's in Seguir viendo, a video of YouTube's): its app on it, by the
     * app's own way back; at the app's home where that cannot be had.
     */
    fun openInApp(packageName: String, intent: String?, what: String) {
        Out.i("inicio: $what opened in its app")
        if (!TvListings.open(context, packageName, intent)) notice = context.getString(R.string.tv_row_app_missing)
    }

    /** OK on an item of another part of Vesper's (Seguir escuchando, Seguir jugando): that part opens it. */
    fun openItem(mark: ShelfMark) {
        val item = shelfItems[mark.row]?.firstOrNull { it.key == mark.key } ?: return
        InicioShelves.of(mark.row)?.open(context, item)
    }

    /**
     * OK held on an item of another part's row, as on a title: its part's menu, the focus back on its card as it closes.
     * An album, a list or a mix of Seguir escuchando: Música's (Escuchar, Añadir a or Quitar de Mi lista); a game of Seguir
     * jugando: Continuar, and Desde el principio where Juegos offers it ([InicioShelf.restarts]).
     */
    fun itemMenu(mark: ShelfMark) {
        val item = shelfItems[mark.row]?.firstOrNull { it.key == mark.key } ?: return
        val provider = InicioShelves.of(mark.row) ?: return
        when (mark.row) {
            InicioRows.LISTENING -> scope.launch {
                val recent = withContext(Dispatchers.IO) {
                    com.vesper.tv.music.MusicRecent.kept(context).firstOrNull { it.id == item.key }
                } ?: return@launch
                // Mi lista's music read first, so the menu says Añadir or Quitar rightly
                com.vesper.tv.music.MusicSaved.load(context)
                val album = com.vesper.tv.music.Collection(recent.id, recent.playlistId, recent.title, recent.subtitle,
                    recent.artwork, recent.kind)
                menus.music(context, album, open = { provider.open(context, item) }, focusBack = { focusBack() })
            }
            InicioRows.GAMES -> menus.show(CardMenu(item.subtitle.orEmpty().uppercase(), item.title, listOfNotNull(
                MenuItem(Choice.GAME_CONTINUE, context.getString(R.string.games_continue)) { provider.open(context, item) },
                MenuItem(Choice.GAME_RESTART, context.getString(R.string.games_from_start)) { provider.restart(context, item) }
                    .takeIf { provider.restarts }), focusBack = { focusBack() }))
        }
    }

    /** What the cards' menus do here: a page over Inicio, the player, a service's app. */
    val actions = remember(onOpen, onPlay) {
        CardActions(open = onOpen, play = onPlay, outside = { mark, name -> openOutside(mark, name) })
    }

    // Mover, from an app's menu (Ajustes › Aplicaciones' own): the app ringed in the accent, the arrows carry it along the
    // dock, OK leaves it there and Back puts it back
    fun startMoving(name: String) {
        before = tiles
        moving = name
    }

    fun step(by: Int) {
        val name = moving ?: return
        val at = tiles.indexOfFirst { it.packageName == name }
        val to = (at + by).coerceIn(0, tiles.lastIndex)
        if (at < 0 || to == at) return
        tiles = tiles.toMutableList().apply { add(to, removeAt(at)) }
        appsFocus.moved(dockPlaces.size + to)
    }

    fun endMoving(keep: Boolean) {
        val name = moving ?: return
        moving = null
        if (!keep) {
            tiles = before
            appsFocus.moved(dockPlaces.size + before.indexOfFirst { it.packageName == name }.coerceAtLeast(0))
            return
        }
        val after = tiles.getOrNull(tiles.indexOfFirst { it.packageName == name } - 1)?.packageName
        // After the app it now follows: the record may hold apps with no tile (no TV entry for now). Kept for
        // Ajustes and the next listing; the dock here already shows it
        AppRowStore.change(context, notify = false) { state ->
            val rest = state.order - name
            AppRow.move(state, name, if (after == null) 0 else rest.indexOf(after) + 1)
        }
        Out.i("inicio: an app moved along the row")
    }

    /** Quitar de Inicio: off the dock at once, still installed (Añadir app offers it again). */
    fun removeApp(name: String) {
        AppRowStore.change(context, notify = false) { AppRow.remove(it, name) }
        tiles = tiles.filter { it.packageName != name }
        Out.i("inicio: an app taken off the row")
    }

    fun play(title: Title) {
        if (title.kind != Kind.SERIES) return onPlay(title.id, title.resumeSeconds)
        scope.launch {
            val server = VesperApp.of(context).server() ?: return@launch
            val episode = runCatching { withContext(Dispatchers.IO) { server.episodeToPlay(title.id) } }.getOrNull()
            if (episode != null) onPlay(episode.id, episode.resumeSeconds)
        }
    }

    // Panel rápido's Temporizador while one runs (the player's, QuickHooks), as Vesper Home's moon chip; [sleepStandIn]
    // the shots'. Its menu adds a quarter or half an hour, or cancels it
    val playback = remember(covered) { com.vesper.tv.quick.QuickHooks.playback() }
    var standIn by remember { mutableStateOf(sleepStandIn) }
    val sleep: Sleep? = playback?.sleep ?: standIn
    fun setSleep(value: Sleep?) {
        if (playback != null) playback.setSleepTimer(value) else standIn = value
    }
    val sleepText: String? = when (val timer = sleep) {
        is Sleep.At -> {
            val ends = Instant.ofEpochMilli(System.currentTimeMillis() + timer.atMs - SystemClock.elapsedRealtime())
                .atZone(ZoneId.systemDefault())
            pluralStringResource(R.plurals.sleep_until, ends.hour, "%d:%02d".format(ends.hour, ends.minute))
        }
        is Sleep.AtEnd -> stringResource(R.string.sleep_at_end)
        null -> null
    }
    fun sleepMenu(said: String) {
        val now = SystemClock.elapsedRealtime()
        fun later(minutes: Int) {
            val running = sleep as? Sleep.At
            setSleep(Sleep.At(maxOf(now, running?.atMs ?: now) + minutes * 60_000L, (running?.minutes ?: 0) + minutes))
        }
        // The menu's host reads its lines' words alone: a line's choice only tags it
        menus.show(CardMenu(context.getString(R.string.sleep_title), said, listOf(
            MenuItem(Choice.OPEN_APP, context.getString(R.string.sleep_add, 15)) { later(15) },
            MenuItem(Choice.OPEN_APP, context.getString(R.string.sleep_add, 30)) { later(30) },
            MenuItem(Choice.OPEN_APP, context.getString(R.string.sleep_cancel)) { setSleep(null) },
        ), focusBack = {
            if (!runCatching { sleepFocus.requestFocus() }.getOrDefault(false)) runCatching { topButtons[0].requestFocus() }
        }))
    }
    // Right from the capsule's last part goes on along the top bar: the moon chip, else Buscar
    val toRight: () -> Boolean = remember {
        { runCatching { sleepFocus.requestFocus() }.getOrDefault(false) || runCatching { topButtons[0].requestFocus() }.getOrDefault(false) }
    }
    DisposableEffect(covered) {
        if (!covered) CapsuleKeys.right = toRight
        onDispose { if (CapsuleKeys.right === toRight) CapsuleKeys.right = null }
    }
    // Down from the capsule goes to the spotlight's Más info (else the dock), never along the top bar to Buscar
    val spotNow = rememberUpdatedState { toSpot() }
    val toDown: () -> Boolean = remember { { spotNow.value() } }
    DisposableEffect(covered) {
        if (!covered) CapsuleKeys.down = toDown
        onDispose { if (CapsuleKeys.down === toDown) CapsuleKeys.down = null }
    }

    // The top bar's parts, made once: made again at each composition they composed the whole bar again with every move of
    // the focus, as Inicio composes again from card to card
    val askPart = remember(onAsk) {
        onAsk?.let { open ->
            AskPart(askFocus, open = {
                askBack = true
                open()
            }, onFocused = { focusedItem = 0 }, returning = { askBack && comingBack == 0 })
        }
    }
    val quickPart = remember { QuickPart(open = { com.vesper.tv.quick.QuickLaunch.open(context, "inicio") }, onFocused = { focusedItem = 0 }) }

    // Down from the dock (and Up or Back from the first shelf) is one move: the shelves rise and come in, the dock drops and
    // goes and the spotlight goes up, smaller, together, decelerating; its words change as it moves (Spotlight). Until 13
    // December 2026 the shelves took 260 ms, the dock 180 and the words 620 more after them, and the words on show jumped
    // to their smaller size before fading: two steps, «torpe». The app's own times and ease (Motion): the shelves come in as
    // a page does and go as one, the dock goes in a fade's time; with Menos animaciones the spotlight is there at once
    val shelvesShown by animateFloatAsState(if (open) 1f else 0f,
        tween(if (open) Motion.PAGE_IN_MS else Motion.PAGE_OUT_MS, easing = Motion.Glide), label = "shelves")
    val dockShown by animateFloatAsState(if (open) 0f else 1f,
        tween(if (open) Motion.FADE_MS else Motion.PAGE_OUT_MS, easing = Motion.Glide), label = "dock")
    val compact by animateFloatAsState(if (open) 1f else 0f,
        Motion.glide(if (open) Motion.PAGE_IN_MS else Motion.PAGE_OUT_MS), label = "spotlight")
    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        // As a page goes, its focused element goes with it and Compose gives the focus to the topmost one before Inicio
        // could put it back: Back from a page came to the hero's button (the TV, 8 December 2026). Entering, the focus
        // goes on to where it was instead
        .focusProperties { onEnter = { if (comingBack >= 0) focusBack(comingBack) } }
        .focusGroup()
        .onPreviewKeyEvent { event ->
            val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
            if (okHeld && ok) {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) okHeld = false
                else return@onPreviewKeyEvent true
            }
            if (moving != null && event.key in MOVE_KEYS) {
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionLeft -> step(-1)
                    Key.DirectionRight -> step(1)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        endMoving(keep = true)
                        okHeld = true
                    }
                    Key.Back, Key.Escape -> endMoving(keep = false)
                    else -> Unit
                }
                return@onPreviewKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                // Back from the shelves closes them, as Vesper Home's does; on the dock it is the activity's
                event.key == Key.Back && open -> {
                    closeShelves()
                    true
                }
                else -> false
            }
        }
    ) {
        // The canvas: the artwork full screen, under everything (Vesper Home's)
        if (Tuning.on("hero")) InicioCanvas(subject, top, appsOnly, liveNow, liveTime, evening)
        // Vesper Home's fade in the theme's ground (Shade), baked once a theme; over the open shelves its darker scrim, the
        // two baked as one while the shelves stay open
        if (Tuning.on("scrims")) InicioShade(look) { shelvesShown }
        // Vesper Home's atmosphere (Ajustes › Pantalla y aspecto) over the artwork, under the words, the dock and the shelves:
        // out of sight under a card's menu, and drawing less while the spotlight changes title (ui/look/AtmosphereLayer.kt)
        InicioAtmosphere(subject, hidden = menuShown)
        // The spotlight's words: the carousel's pick at the top, the focused card's over the open shelves, smaller and higher;
        // a title's with its plot (an episode's its own), as before the redo (the household, 13 December 2026)
        if (Tuning.on("heroinfo")) {
            Box(Modifier.fillMaxWidth().height(SPOT_REST_BOTTOM.dp).graphicsLayer {
                translationY = -(SPOT_REST_BOTTOM - SPOT_COMPACT_BOTTOM).dp.toPx() * compact
            }) {
                InicioWords(subject, subjectRank, top, appsOnly, tonight, liveNow, liveTime, Modifier.align(Alignment.BottomStart))
            }
        }
        // Más info and the carousel's dots under the pick (HomeActivity's spot row), at rest only; nothing to open, none
        if (!appsOnly && picks.isNotEmpty()) {
            Row(Modifier
                .padding(start = Cinema.EDGE.dp, top = (Home.HERO_BOTTOM - SPOT_ACTIONS_H).dp)
                .height(SPOT_ACTIONS_H.dp)
                .graphicsLayer {
                    alpha = dockShown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                verticalAlignment = Alignment.CenterVertically) {
                // The sheets' and pages' action pill, as every main button (look.md: one height for buttons in a row)
                ActionPill(stringResource(R.string.spot_more_info), Icons.info, onClick = { picks.getOrNull(pick)?.let { onOpen(it) } },
                    primary = true,
                    modifier = Modifier
                        .focusRequester(heroButton)
                        .focusProperties { canFocus = top }
                        // Left and Right go along the picks; Up to the clock's capsule, Down to the dock
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    if (picks.size > 1) pick = (pick - 1 + picks.size) % picks.size
                                    true
                                }
                                Key.DirectionRight -> {
                                    if (picks.size > 1) pick = (pick + 1) % picks.size
                                    true
                                }
                                Key.DirectionUp -> {
                                    toCapsule()
                                    true
                                }
                                Key.DirectionDown -> {
                                    appsFocus.home()
                                    true
                                }
                                else -> false
                            }
                        },
                    onFocused = { if (it) { focusedItem = 0; topBack = heroButton } })
                Spacer(Modifier.width(SPOT_DOTS_GAP.dp))
                SpotDots(picks.size, pick, run = { spotRun })
            }
        }
        // The apps alone: Vesper's name and what this Inicio is, where the pick's words would be
        if (appsOnly) {
            Box(Modifier.fillMaxWidth().height(Home.HERO_BOTTOM.dp)) {
                AloneWelcome(shown = top, why = alone, modifier = Modifier.align(Alignment.BottomStart))
            }
        }

        // The shelves: the rows under the compact spotlight, the focused one at their top and those above it gone
        val firstShelf = rows.indexOfFirst { !it.pending }
        /** The shelves' first names, said under the dock: made again only as the rows change, so the dock composes once. */
        val below = remember(rows) { rows.filter { !it.pending }.take(3).map { it.title } }
        // Scrolling "by the user" on: with it off Compose also leaves out the column's beyond-bounds layout, and Down could not
        // reach a row not yet on screen; with the shelves' top at 480 px the row after the next never was, so every other press
        // of a quick walk went nowhere until the glide brought it up (the PC's shots, 13 December 2026). Nothing on the TV
        // scrolls a list by touch, and the column still never scrolls to bring a card into view (NoScroll)
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
            LazyColumn(state = listState, userScrollEnabled = true,
                contentPadding = PaddingValues(top = Home.SHELVES_TOP.dp),
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = shelvesShown
                    translationY = (1f - shelvesShown) * SHELVES_RISE.dp.toPx() * Motion.moves
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }) {
                rows.forEachIndexed { rowIndex, row ->
                    val itemIndex = firstRowItem + rowIndex
                    item(key = row.key) {
                        // A row still waiting to be filled (or held back: held) holds its place and takes no room; one that
                        // was waiting here fades in where it stands as it comes (appear), one filled before it shows is there
                        val late = remember { booleanArrayOf(row.pending) }
                        if (row.pending) return@item
                        Faded(shown = shelfItem <= itemIndex) {
                            HomeShelf(row, rowFocus.getOrPut(row.key) { RowFocus() },
                                at = { if (focusedItem == itemIndex) focusedIndex else null },
                                open = openNow, live = liveNow, now = liveTime, home = home + rowsBack,
                                onFocused = { index, title ->
                                    focusedItem = itemIndex
                                    shelfItem = itemIndex
                                    focusedTitle = title
                                    focusedIndex = index
                                    // A service's title in Top 10 has its place, but the spotlight's rank is the library's alone
                                    focusedRank = if (row.ranked && title.elsewhere == null) index + 1 else null
                                },
                                // Seguir viendo plays at once, as Netflix's; every other card opens its page, a title of
                                // the household's services its app, a tile its grid, a channel the channel, an item of
                                // another part of Vesper's what that part does with it
                                onClick = { title ->
                                    val mark = title.elsewhere
                                    when (val special = title.special) {
                                        is TileMark -> onGrid(special.shelf)
                                        is LiveMark -> watchChannel(special.channel)
                                        is ShelfMark -> openItem(special)
                                        // A service's card goes on in its app where it was left; a video opens in YouTube
                                        is AppCard -> openInApp(special.packageName, special.intent, "a service's card")
                                        is VideoMark -> openInApp(special.packageName, special.intent, "a video of YouTube's")
                                        null -> when {
                                            mark != null -> openOutside(mark, title.name)
                                            row.key == InicioRows.CONTINUE -> play(title)
                                            else -> onOpen(title)
                                        }
                                    }
                                },
                                // OK held: the card's menu (CardMenu), its focus back on the card as it closes; another
                                // part's item, its part's
                                onLongClick = { title ->
                                    val special = title.special
                                    if (special is ShelfMark) itemMenu(special)
                                    else menus.title(context, title, if (row.key == InicioPrefs.CONTINUE) MenuAt.CONTINUE else MenuAt.ROW,
                                        actions, focusBack = { focusBack() })
                                },
                                // Up from the first shelf closes them (HomeActivity: back to the dock); Down onto a row held
                                // back under this one brings it (toHeldBelow)
                                modifier = Modifier
                                    .then(if (late[0]) Modifier.appear() else Modifier)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (event.key) {
                                            Key.DirectionUp -> rowIndex == firstShelf && run {
                                                closeShelves()
                                                true
                                            }
                                            Key.DirectionDown -> toHeldBelow(rowIndex)
                                            else -> false
                                        }
                                    })
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height((1080 - Home.SHELVES_TOP).dp)) }
            }
        }

        // Vesper Home's dock: the places, a thin rule, the apps and Apps; under it the shelves' names. It goes as they open
        Dock(dockPlaces, tiles, below, focusStart, appsFocus, moving,
            movingLine = moving?.let { name ->
                stringResource(R.string.apps_moving, tiles.indexOfFirst { it.packageName == name } + 1, tiles.size)
            },
            home = home, shown = closedNow,
            onFocused = { focusedItem = 1 },
            onPlace = { place ->
                if (!onPlace(place)) notice = context.getString(R.string.coming_soon, context.getString(place.label))
            },
            // Apps: Todas las apps, Vesper Home's All apps (Ajustes › Aplicaciones stays for the settings)
            onApps = onAllApps,
            onLongClick = { index, app ->
                menus.app(context, app, index, tiles.size, onMove = { startMoving(app.packageName) },
                    onRemove = { removeApp(app.packageName) },
                    // Ordenar: Todas las apps, whose «Tus apps en Inicio» orders them, as Vesper Home's
                    onSort = onAllApps,
                    focusBack = { focusBack(1) })
            },
            onUp = {
                if (appsOnly || picks.isEmpty() || !runCatching { heroButton.requestFocus() }.getOrDefault(false)) toCapsule()
                true
            },
            onDown = {
                openShelves()
                true
            },
            modifier = Modifier.padding(top = Home.DOCK_TOP.dp).graphicsLayer {
                alpha = dockShown
                translationY = (1f - dockShown) * DOCK_DROP.dp.toPx() * Motion.moves
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })

        // Vesper Home's top bar: the clock's capsule (¿Qué vemos?, the music that plays, the time and the weather that open
        // Panel rápido) and the moon chip at the left, the round buttons at the right
        Row(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp), verticalAlignment = Alignment.CenterVertically) {
            Clock(Modifier, ask = askPart, quick = quickPart)
            sleepText?.let { said ->
                Spacer(Modifier.width(Home.BAR_GAP.dp))
                SleepChip(said, onClick = { sleepMenu(said) }, modifier = Modifier
                    .focusRequester(sleepFocus)
                    .focusProperties { canFocus = top }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> CapsuleKeys.toQuick() || true
                            Key.DirectionRight -> runCatching { topButtons[0].requestFocus() }.getOrDefault(false) || true
                            Key.DirectionUp -> true
                            Key.DirectionDown -> toSpot() || true
                            else -> false
                        }
                    },
                    onFocused = { if (it) { focusedItem = 0; topBack = sleepFocus } })
            }
        }
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = Home.BAR_TOP.dp, end = Cinema.EDGE.dp), topButtons, canFocus = top,
            onPlace = { place ->
                if (!onPlace(place)) notice = context.getString(R.string.coming_soon, context.getString(place.label))
            },
            onFocused = { index ->
                focusedItem = 0
                topBack = topButtons[index]
            },
            onLeft = { runCatching { sleepFocus.requestFocus() }.getOrDefault(false) || CapsuleKeys.toQuick() },
            onDown = { toSpot() })
        HomeNotice(notice, onGone = { notice = null }, holdMs = if (notice == arrival) ARRIVAL_HOLD_MS else NOTICE_HOLD_MS)
    }

    // What came from Mi lista's titles from elsewhere (the daily look), told once as Inicio shows; before
    // it, once a start, Google TV turned on again by an update (docs/launcher.md)
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        val told = withContext(Dispatchers.IO) {
            // With the apps alone only Google TV's return: the others tell titles of Jellyfin's
            if (appsOnly) homeBack(context)
            else homeBack(context) ?: arrivals(context) ?: todays(context, data) ?: com.vesper.tv.resumen.ResumenKeeper.notice(context)
        }
            ?: return@LaunchedEffect
        delay(ARRIVAL_AFTER_MS)
        // Plan de maratón's line may be on show: this one after it
        snapshotFlow { notice }.first { it == null }
        arrival = told
        notice = told
    }

    // Plan de maratón's line, the day's share once a day or its end in time, as the rows' listing found it: once Inicio
    // shows, after any other notice on show
    val planLine = Marathons.pending
    LaunchedEffect(planLine, covered) {
        val line = planLine ?: return@LaunchedEffect
        if (covered) return@LaunchedEffect
        delay(ARRIVAL_AFTER_MS)
        snapshotFlow { notice }.first { it == null }
        if (!Marathons.told(context, line)) return@LaunchedEffect
        arrival = line.text
        notice = line.text
    }

    // Home pressed while Inicio shows (Vesper as the TV's home): the shelves close, every row back to its first card, the
    // focus on the dock's first app
    LaunchedEffect(home) {
        if (home == 0) return@LaunchedEffect
        // Every row comes in again on its first card (HomeReset scrolls them there)
        appsFocus.moved(if (tiles.isEmpty()) 0 else dockPlaces.size)
        rowFocus.values.forEach { it.moved(0) }
        focusedItem = 1
        listState.scrollToItem(0)
        awaitFrame()
        awaitFrame()
        runCatching { focusStart.requestFocus() }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focusStart.requestFocus() }
        delay(2500)
        onReady()
        preload(context, data)
    }
}

/** Where the spotlight's words end at rest, over Más info (an action pill, 68 high, 24 under them), and over the open shelves. */
private const val SPOT_ACTIONS_H = 68
private const val SPOT_REST_BOTTOM = Home.HERO_BOTTOM - SPOT_ACTIONS_H - 24
private const val SPOT_COMPACT_BOTTOM = Home.HERO_COMPACT_TOP + Home.HERO_COMPACT_H
/** The dots 14 dp after Más info (HomeActivity's spot row). */
private const val SPOT_DOTS_GAP = 28
/** How far the shelves rise as they open, and the dock drops as it goes (setShelvesOpen: 24 and 22 dp). */
private const val SHELVES_RISE = 48
private const val DOCK_DROP = 44

/**
 * The shelves' glide from row to row: the column from where it is to the focused row's place, the app's one move of the
 * screen ([MS] along Motion.Glide), as one scroll; a press during it starts the next from where the last had got to, at
 * its speed (a decelerating curve sets off at its fastest), so a held key never waits on the glide before it; and more than
 * [LAG] behind (a held key outrunning it), the column jumps to [LAG] behind and glides the rest ([run]'s farPx: the
 * press's own rows and [LAG]). With Menos animaciones it is there at once.
 */
internal object ShelvesGlide {
    const val MS = Motion.GLIDE_MS
    /**
     * Board pixels: how far behind its last place the column may be as the next press comes, a third of a poster row; the
     * rest it jumps, so the focused row stays on screen however fast the key repeats. A press from rest, or ten a second,
     * glides the whole way; at the remote's twenty a second the glide alone trailed by about a row (each press got 50 ms of
     * it), the focused one at the screen's foot (the PC's shots, 13 December 2026).
     */
    const val LAG = 160

    suspend fun run(state: LazyListState, from: Float, to: Float, farPx: Float, instant: Boolean) {
        if (from == to) return
        state.scroll {
            var at = from
            if (instant) {
                scrollBy(to - at)
                return@scroll
            }
            if (kotlin.math.abs(to - at) > farPx) {
                val jump = to - at - kotlin.math.sign(to - at) * farPx
                scrollBy(jump)
                at += jump
            }
            animate(at, to, animationSpec = tween(MS, easing = Motion.Glide)) { value, _ ->
                scrollBy(value - at)
                at = value
            }
        }
    }
}

/** Whether Inicio is in its evening now (or at [at], the shots'): Evening's hours, the sky's sunset where it is known. */
private fun eveningNow(context: Context, at: LocalDateTime?): Boolean {
    if (!Evening.on(context)) return false
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, System.currentTimeMillis() / 1000)
    return Evening.at(at ?: LocalDateTime.now(), sky)
}

/** The spotlight's artwork in the evening's tone, fading over 4 s (its own scope: the fade redraws it alone). */
@Composable
private fun EveningBackdrop(url: String?, standIn: String?, evening: Boolean) {
    val tone by eveningTone(evening)
    HeroBackdrop(url, standIn, Evening.tone(tone))
}

/** Inicio's rows of suggestions: a title marked watched here leaves them at once (Kodyfin's rule: never one watched). */
private val SUGGESTED = setOf("top10", AiRows.CHOSEN_KEY, "because", "saga", InicioRows.RECOMMENDED, InicioRows.UNWATCHED)

/**
 * Inicio's rows as the cards' menus left them since they were listed: Seguir viendo without the cards taken off
 * ([ContinueHidden]) or marked watched here, the suggestions without what was marked watched here ([Marked]), no
 * row but Seguir viendo with a title of the services put aside ([PutAside]), and Seguir jugando without a game deleted
 * from Juegos ([GamesKeeper.deleted]); a row left empty goes. A row still waiting to be filled ([MediaRowData.pending])
 * keeps its place, taking no room. Inicio reads it through derivedStateOf, so a menu's pick changes the rows on show
 * at once, and nothing else moves.
 */
internal fun shownRows(context: Context, rows: List<MediaRowData>): List<MediaRowData> {
    val putAside = PutAside.refs(context)
    val hidden = ContinueHidden.load(context)
    return rows.mapNotNull { row ->
        if (row.pending) return@mapNotNull row
        val kept = row.titles.filter { title -> keeps(row.key, title, hidden, putAside) }
        when {
            kept.isEmpty() -> null
            kept.size == row.titles.size -> row
            else -> row.copy(titles = kept)
        }
    }
}

/** Whether row [row] still shows [title] (see [shownRows]). */
internal fun keeps(row: String, title: Title, hidden: List<ContinueHidden.Mark>, putAside: Set<TmdbRef>,
                   deletedGames: Set<String> = GamesKeeper.deleted): Boolean {
    // Seguir jugando forgets a game deleted from Juegos at once
    if (row == InicioRows.GAMES) return (title.special as? ShelfMark)?.key !in deletedGames
    // Seguir viendo's card of an episode goes with its series marked watched too
    if (row == InicioPrefs.CONTINUE) {
        return ContinueHidden.shows(hidden, title) && Marked.played(title.id) != true &&
            title.seriesId?.let { Marked.played(it) } != true
    }
    if (title.elsewhere?.ref in putAside) return false
    val suggested = row in SUGGESTED || row.startsWith(AiRows.THEMED_KEY)
    return !suggested || Marked.played(title.id) != true
}

/** Inicio's own rows far from the focus fill once it has shown this long: its own rows and pictures go first. */
private const val FILL_AFTER_MS = 4_000L
private const val FILL_POLL_MS = 200L
/** Between two of them, so that a key in the meantime is heard first. */
private const val FILL_STEP_MS = 250L

/**
 * Which of Inicio's own rows fills next ([InicioContent]'s filling): by their rows' places among the rows on show
 * ([anchors]: -1 for one not among them) and the focused row's ([focusRow]: below 0 at the top or on the dock), the one
 * whose row is nearest ahead of the focus; one within [NEAR_ROWS] at once, the others once Inicio has shown a while
 * ([settled]), keys or not; never one above the focus, which, growing, would push the focused row down: it fills as the
 * focus goes back above it or the shelves close. Null: none now. None waits behind another: until 13 December 2026 they
 * filled in their order, each waiting for its turn, and a row the focus had passed held back every row after it until the
 * focus came back above it (the TV, 13 December: the libraries' rows and the others of Inicio's own never came).
 */
internal object FillTurn {
    const val NEAR_ROWS = 2

    fun next(anchors: List<Int>, focusRow: Int, settled: Boolean): Int? = anchors.indices
        .filter { index ->
            val at = anchors[index]
            val ahead = at < 0 || at > focusRow
            val near = at >= 0 && at - focusRow <= NEAR_ROWS
            ahead && (near || settled)
        }
        .minByOrNull { index -> anchors[index].let { if (it < 0) Int.MAX_VALUE else it } }
}

/** What the shots fill a library's tile and row with: an invented household's (docs/pc-shots.md); never set on the TV. */
internal object LibraryFill {
    @Volatile
    var standIn: ((Library) -> LibraryShelf?)? = null
}
/** Inicio según la hora reads the moment again every minute while the focus is at the top. */
private const val MOMENT_EVERY_MS = 60_000L

/**
 * What Ahora en directo draws, as En directo keeps it (read as the row fills, never as Inicio loads): the channels offered,
 * the guide and the TV's apps. Its cards are the channels watched last among them, then the household's favourites in
 * Directo's order, then Vesper's own channels made of the library ([liveRowChannels]).
 */
internal class LiveNow(val offered: List<Channel>, val guide: Guide, val apps: LiveApps) {
    private val byKey = offered.associateBy { it.key }

    fun channel(key: String): Channel? = byKey[key]
}

/** One of Inicio's own rows to fill, and the row whose nearness to the focus fills it. */
internal sealed interface RowFill {
    val anchor: String

    data object Live : RowFill {
        override val anchor = InicioRows.LIVE
    }

    data class Items(val row: String) : RowFill {
        override val anchor get() = row
    }

    /** A library's tile and row, one request for both: near its row, else Bibliotecas' tiles. */
    data class Lib(val library: Library, override val anchor: String) : RowFill
}

/** Inicio's own rows to fill, in the household's order: those of [have] (libraries filled before a reload) left out. */
internal fun fills(data: InicioData, have: Set<UUID>): List<RowFill> {
    val keys = data.rows.map { it.key }
    val wanted = buildList<RowFill> {
        if (InicioRows.LIVE in keys) add(RowFill.Live)
        listOf(InicioRows.LISTENING, InicioRows.GAMES).filter { it in keys && InicioShelves.of(it) != null }.forEach { add(RowFill.Items(it)) }
        data.libraries.filter { it.id !in have }.forEach { library ->
            val own = Libraries.rowKey(library.id)
            add(RowFill.Lib(library, if (own in keys) own else Libraries.TILES_KEY))
        }
    }
    return wanted.sortedBy { fill -> keys.indexOf(fill.anchor).let { if (it < 0) Int.MAX_VALUE else it } }
}

/**
 * A row of Inicio with what Inicio filled itself: Bibliotecas' tiles with their library's count, picture and newest
 * ([shelves]); a library's row with its newest; Ahora en directo with the channels watched last (LiveWatched, a state:
 * the row follows as the player notes one), the household's favourite channels and Vesper's own library channels
 * ([live], [liveRowChannels]); Seguir
 * escuchando and jugando with their part's items ([items]). A row still empty stays waiting, taking no room.
 */
internal fun filledRow(row: MediaRowData, shelves: Map<UUID, LibraryShelf>, live: LiveNow?,
                       items: Map<String, List<ShelfItem>>, services: List<Title> = emptyList(),
                       videos: List<Title> = emptyList()): MediaRowData {
    if (row.key == Libraries.TILES_KEY) {
        return row.copy(titles = row.titles.map { tile -> shelves[tile.id]?.let { tileOf(tile, it) } ?: tile })
    }
    // Seguir viendo with the household's services' cards among Jellyfin's, by the last activity (Kodyfin's rule 10)
    if (row.key == InicioRows.CONTINUE) return if (services.isEmpty()) row else row.copy(titles = ContinueOrder.merge(row.titles, services))
    if (!row.pending) return row
    val titles = when {
        row.key.startsWith("${Libraries.ROWS_KEY}:") ->
            runCatching { UUID.fromString(row.key.substringAfter(':')) }.getOrNull()?.let { shelves[it]?.titles }
        row.key == InicioRows.LIVE -> live?.let { now ->
            liveRowChannels(now.offered, LiveFavourites.current, now.guide, LiveWatched.current.recent(LiveWatched.nowSeconds()))
                .map(::channelTitle)
        }
        row.key == InicioRows.YOUTUBE -> videos
        else -> items[row.key]?.map { InicioShelves.title(row.key, it) }
    }
    return if (titles.isNullOrEmpty()) row else row.copy(titles = titles, pending = false)
}

/** A library's tile as its request told it: its newest backdrop, its count of films or series and its newest names. */
private fun tileOf(tile: Title, shelf: LibraryShelf): Title {
    val mark = tile.special as? TileMark ?: return tile
    val series = (mark.shelf as? Shelf.Library)?.series == true
    return tile.copy(art = shelf.art, backdrop = shelf.backdrop, special = mark.copy(
        films = if (series) null else shelf.count, series = if (series) shelf.count else null, latest = shelf.latest))
}

/**
 * Ahora en directo's channels: those the household watched last, the newest first ([watched]: LiveWatched's keys), then
 * its favourites not among them in Directo's order, then Vesper's own channels made of the library (Tu biblioteca) not
 * among either; a library channel watched only while it has its days in the guide, as nothing else of it can be put on.
 */
internal fun liveRowChannels(offered: List<Channel>, favourites: Favourites, guide: Guide,
                             watched: List<String> = emptyList()): List<Channel> {
    val byKey = offered.associateBy { it.key }
    val recent = watched.distinct().mapNotNull { byKey[it] }
        .filter { it.origin != Origin.LIBRARY || guide[it.key].isNotEmpty() }
    val first = recent.mapTo(HashSet()) { it.key }
    return recent + favourites.of(offered).filter { it.key !in first } +
        offered.filter { it.origin == Origin.LIBRARY && it.key !in favourites && it.key !in first && guide[it.key].isNotEmpty() }
}

/** A channel as a card of Ahora en directo: what is on is read as it is drawn. */
private fun channelTitle(channel: Channel): Title = Title(id = UUID.nameUUIDFromBytes("live:${channel.key}".toByteArray()),
    kind = Kind.OTHER, name = channel.name, special = LiveMark(channel.key, channel.name))

/** The household's anime and children's libraries (their names say so), whose rows rise on weekend mornings. */
internal fun familyLibraries(libraries: List<Library>): Set<String> {
    val anime = Shelves.LIBRARY_WORDS.getValue(Shelf.ANIME)
    return libraries.filter { library -> AiRows.kids(library.name) || Plain.of(library.name).split(' ').any { it in anime } }
        .map { it.id.toString() }.toSet()
}

/**
 * A row's item holding a card and its caption: drawn over its neighbours while its card has the focus,
 * so the lifted card's shadow lies over them, as the card's own zIndex reaches only its caption.
 */
@Composable
internal fun Modifier.liftedItem(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this.zIndex(if (focused) 1f else 0f).onFocusChanged { focused = it.hasFocus }
}

/**
 * A row's item fades as it slides out past the gutter, gone where it rests before the focused card. The
 * row starts at the screen's edge, so that the lifted card's zoom and shadow may spill left of the gutter,
 * and the card before it showed its last 16 to 28 px between the rail and the focused one (the TV,
 * 8 December 2026; Kodyfin's lists cut it at their own edge). Read from the row's layout as it places its
 * items: right from a row's first frame, on every frame of a glide, and only for what leaves, as at a row's
 * end, where the focus walks on with no scroll, the cards before it keep their places and stay whole.
 */
internal fun Modifier.leavingFade(state: LazyListState, index: Int, gap: Dp): Modifier = graphicsLayer {
    val item = state.layoutInfo.visibleItemsInfo.fastFirstOrNull { it.index == index } ?: return@graphicsLayer
    // The item's right edge from the gutter, its gap added: 0 where it rests before the focused card
    alpha = ((item.offset + item.size + gap.toPx()) / LEAVING_FADE.dp.toPx()).coerceIn(0f, 1f)
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** How far before its rest a leaving card starts to fade ([leavingFade]). */
private const val LEAVING_FADE = 64

/**
 * Every card's pictures into Coil's memory cache once Inicio shows, one at a time, the rows' first cards
 * first: a row's first walk otherwise waited for each picture as its card came, and a held key along a
 * row dropped frames twice as often as on a walk with the pictures loaded (the TV, 8 December 2026).
 * The requests are the cards' own (address, size and scale), so a card finds its picture by its key; the
 * picks' backdrops go to the disk cache only (8 MB each decoded).
 */
private suspend fun preload(context: android.content.Context, data: InicioData) {
    val loader = SingletonImageLoader.get(context)
    fun card(url: String, w: Int, h: Int) = ImageRequest.Builder(context).data(url).scale(Scale.FILL).size(w, h).build()
    // The shelves' pictures as their cards ask for them (InicioShelf: ShelfPicture)
    val rows = data.rows.map { row ->
        val kind = shelfKind(row)
        row.titles.mapNotNull { title ->
            when (kind) {
                ShelfKind.CONTINUE -> title.art?.let { card(it, Server.LANDSCAPE_W, Server.LANDSCAPE_H) }
                ShelfKind.TILES -> title.art?.let { card(it, Server.TILE_W, Server.TILE_H) }
                ShelfKind.COVERS -> title.art?.let { card(it, CardShape.COVER.w, CardShape.COVER.h) }
                ShelfKind.POSTERS -> title.art?.let { card(it, Server.POSTER_W, Server.POSTER_H) }
                ShelfKind.TITLES -> shelfArt(row, title)?.let { card(it, Server.LANDSCAPE_W, Server.LANDSCAPE_H) }
            }
        }
    }
    val heroes = (listOfNotNull(data.tonight) + data.picks).distinctBy { it.id }.flatMap { pick ->
        listOfNotNull(
            pick.logo?.let { spotLogoRequest(context, it) },
            pick.backdrop?.let {
                ImageRequest.Builder(context).data(it).size(1920, 1080).memoryCachePolicy(CachePolicy.DISABLED).build()
            },
        )
    }
    val longest = rows.maxOfOrNull { it.size } ?: 0
    val order = (0 until longest).flatMap { index -> rows.mapNotNull { it.getOrNull(index) } }
    val started = SystemClock.uptimeMillis()
    val all = heroes.take(4) + order + heroes.drop(4)
    for (request in all) {
        loader.execute(request)
        delay(20)
    }
    Out.i("inicio: ${all.size} pictures preloaded in ${SystemClock.uptimeMillis() - started} ms")
    // Each row's first card's backdrop, where a walk down the rows lands, into the disk cache (BackdropsAhead)
    BackdropsAhead.ask(context, data.rows.mapNotNull { row -> row.titles.firstOrNull()?.backdrop })
}

/**
 * Where a row's focused card settles: at the gutter, as Netflix keeps it (the cards before it slide
 * out past the rail).
 */
@OptIn(ExperimentalFoundationApi::class)
internal class PivotSpec(val leadingPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - leadingPx
}

/** The column scrolls only where Inicio moves it ([InicioContent]), never to bring a card into view itself. */
@OptIn(ExperimentalFoundationApi::class)
internal object NoScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/** A row that fades away as the focus goes below it (the rows above the focused one), and back: a fade, Motion's. */
@Composable
internal fun Faded(shown: Boolean, content: @Composable () -> Unit) {
    val alpha by animateFloatAsState(if (shown) 1f else 0f, Motion.fade(), label = "row")
    Box(Modifier.graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { content() }
}

// ----- the spotlight's words ---------------------------------------------------------------------------

/** "5.214 películas", "1.204 películas · 310 series": a tile's titles, one per title; null while unknown. */
@Composable
internal fun tileCount(mark: TileMark): String? {
    fun number(n: Int) = String.format(java.util.Locale.getDefault(), "%,d", n)
    val films = mark.films?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.tile_films, it, number(it)) }
    val series = mark.series?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.tile_series, it, number(it)) }
    return if (films != null && series != null) stringResource(R.string.tile_both, films, series) else films ?: series
}

/** "Lo último: A, B y C.": as many of a tile's newest names as fit on one line [width] wide in [style], one at least. */
@Composable
internal fun latestLine(names: List<String>, width: Int, style: TextStyle): String? {
    if (names.isEmpty()) return null
    val measurer = rememberTextMeasurer()
    val pattern = stringResource(R.string.tile_latest)
    val and = stringResource(R.string.and_list)
    val widthPx = with(LocalDensity.current) { width.dp.toPx() }
    return remember(names, style, widthPx) {
        fun join(some: List<String>) = if (some.size == 1) some[0] else and.format(some.dropLast(1).joinToString(", "), some.last())
        (names.size downTo 1).map { n -> pattern.format(join(names.take(n))) }
            .firstOrNull { measurer.measure(it, style).size.width <= widthPx } ?: pattern.format(names.first())
    }
}

@Composable
internal fun HeroLogo(title: Title, width: Int, height: Int) {
    val logo = title.logo
    Box(Modifier.width(width.dp).height(height.dp), contentAlignment = Alignment.CenterStart) {
        if (logo != null && Tuning.on("pictures")) {
            val context = LocalPlatformContext.current
            val request = remember(logo) { ImageRequest.Builder(context).data(logo).size(width, height).build() }
            AsyncImage(model = request, contentDescription = title.name, contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart, colorFilter = logoFilter(LocalLook.current),
                modifier = Modifier.width(width.dp).height(height.dp))
        } else {
            Text(title.name, style = LocalStyles.current.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A title's logo on a page's ground: as it is in the dark modes; in Claro, where most logos are white,
 * its shape in the text's near black at .9 (docs/redesign: .claro .hlogo, brightness 0 and opacity .9).
 */
internal fun logoFilter(look: Look): ColorFilter? = if (look.light) ColorFilter.tint(look.text.copy(alpha = .9f)) else null

@Composable
internal fun HeroFacts(title: Title) {
    val styles = LocalStyles.current
    val parts = buildList<@Composable () -> Unit> {
        when (title.kind) {
            Kind.EPISODE -> {
                add { Text(stringResource(R.string.kind_series), style = styles.metaStrong) }
                if (title.season != null && title.episode != null) {
                    add { Text(stringResource(R.string.season_episode, title.season, title.episode), style = styles.meta) }
                }
            }
            else -> {
                title.rating?.let { add { Rating(spokenRating(it)) } }
                title.year?.let { add { Text(it.toString(), style = styles.meta) } }
                if (title.kind == Kind.SERIES) {
                    title.seasons?.let { add { Text(pluralSeasons(it), style = styles.meta) } }
                } else {
                    title.minutes?.let { add { Text(spokenMinutes(it), style = styles.meta) } }
                }
            }
        }
        if (title.genres.isNotEmpty()) add { Text(title.genres.joinToString(" · "), style = styles.meta, maxLines = 1) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        MetaLine(parts)
        title.badges.forEach { Badge(it) }
        title.ageRating?.let { Badge(it) }
    }
}

@Composable
internal fun pluralSeasons(count: Int): String =
    LocalContext.current.resources.getQuantityString(R.plurals.seasons, count, count)

// ----- rows -------------------------------------------------------------------------------------------

/**
 * Home pressed ([home], MainActivity's count of them; on Inicio's shelves also the times they closed): a row of Inicio back
 * to its first card, once a press, as Netflix's rows start at their first title; a row composed again later (scrolled out
 * of Inicio and back) stays where it was left since. Until 9 December 2026 only the apps went back, and Seguir viendo
 * began at its second title after Home (the TV).
 */
@Composable
internal fun HomeReset(home: Int, rowState: LazyListState) {
    var homed by rememberSaveable { mutableIntStateOf(home) }
    LaunchedEffect(home) {
        if (home == homed) return@LaunchedEffect
        homed = home
        rowState.scrollToItem(0)
    }
}

/**
 * What comes of a followed series as its hero says it, over its logo (docs/redesign: InicioProximamente):
 * "Nueva temporada · llega el 16 de enero", "Nuevo episodio · llega mañana", "Estreno · aún sin fecha". With [numbers],
 * the episode's after it, quieter ("· T2 · E7", a season's opener "· T3"): the series page's and Mi lista's, in the
 * plot's first line (Kodyfin's). [service]: a card of the household's services, its logo before the line, as where it is
 * (a film's release: "Estreno · llega el 16 de enero").
 */
@Composable
internal fun ComingLine(coming: Coming, reminded: Boolean, modifier: Modifier = Modifier, numbers: Boolean = false,
                        service: ElsewhereMark? = null) {
    val look = LocalLook.current
    val said = comingLine(coming) + if (reminded) " · " + stringResource(R.string.reminder_episode_line) else ""
    val which = when {
        !numbers || coming.season <= 0 -> null
        coming.opensSeason -> stringResource(R.string.upcoming_chip_season, coming.season)
        else -> stringResource(R.string.season_episode, coming.season, coming.episode)
    }
    Row(modifier.height(if (service != null) 34.dp else 30.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (service != null) 14.dp else 12.dp)) {
        // A service's logo (ServiceLine's); else Avísame asked for in its menu (live/Reminders.kt): the bell, and that
        // Vesper will say it
        if (service != null) ServiceMark(service.logo, service.serviceName)
        else com.vesper.tv.ui.look.Icon(if (reminded) Icons.bell else Icons.calendar, if (reminded) look.accent else look.text, size = 22.dp)
        Text(buildAnnotatedString {
            append(said)
            which?.let { withStyle(SpanStyle(color = look.quiet, fontWeight = FontWeight.Medium)) { append(" · $it") } }
        }, style = LocalStyles.current.notice, maxLines = 1)
    }
}

@Composable
internal fun comingLine(coming: Coming): String {
    val kind = stringResource(when {
        // A film's release, or a series' first episode
        coming.season <= 0 || (coming.season == 1 && coming.opensSeason) -> R.string.upcoming_premiere
        coming.opensSeason -> R.string.upcoming_season
        else -> R.string.upcoming_episode
    })
    val months = stringArrayResource(R.array.months)
    val weekdays = stringArrayResource(R.array.weekdays)
    val day = when (val spoken = Upcoming.spoken(coming.day, LocalDate.now().toEpochDay())) {
        ComingDay.Today -> stringResource(R.string.upcoming_today)
        ComingDay.Tomorrow -> stringResource(R.string.upcoming_tomorrow)
        is ComingDay.Weekday -> stringResource(R.string.upcoming_weekday, weekdays[spoken.date.dayOfWeek.value - 1], spoken.date.dayOfMonth)
        is ComingDay.Date -> if (spoken.withYear) {
            stringResource(R.string.upcoming_date_year, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1], spoken.date.year)
        } else stringResource(R.string.upcoming_date, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1])
        is ComingDay.Year -> stringResource(R.string.upcoming_year, spoken.year)
        ComingDay.Unknown -> return stringResource(R.string.upcoming_line_undated, kind)
    }
    return stringResource(R.string.upcoming_line, kind, day)
}

/**
 * A landscape card (docs/redesign: .land): the picture, then its shade, the title's logo, the mark and the
 * bar drawn by one node (the logo's picture through its painter), as each node a card adds costs the
 * Streamer composing it while a row scrolls. A title without a logo writes its name.
 */
@Composable
internal fun LandCard(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, mark: Boolean = true,
                      seen: Boolean = false, chip: String? = null, onLongClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val shade = remember(scale) { Baked.shade(CardShape.LAND, scale) }
    val libraryMark = remember(look, scale) { Baked.libraryMark(look, scale, Fonts.sansTypeface(context)) }
    val logoUrl = title.cardLogo?.takeIf { Tuning.on("pictures") }
    val logo = logoUrl?.let { url ->
        val platform = LocalPlatformContext.current
        val request = remember(url) { ImageRequest.Builder(platform).data(url).size(Server.CARD_LOGO_W, Server.CARD_LOGO_H).scale(Scale.FIT).build() }
        rememberAsyncImagePainter(request)
    }
    // A watched mark set here (a card's menu) clears the resume point in Jellyfin: no bar from then on
    val progress = title.progress.takeIf { Marked.played(title.id) == null }
    // A service's card in Seguir viendo with its app's picture, its title already in it
    val app = title.special as? AppCard
    val pictured = app != null && title.art != null
    LiftCard(CardShape.LAND, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        // A service's picture carries its title (Watch Next's, as Google TV draws them): one that cannot be had shows a cover
        // with the name instead
        art = { Picture(title.art, Server.LANDSCAPE_W, Server.LANDSCAPE_H, it, if (pictured) coverOf(title) else plainCoverOf(title)) },
        overlay = {
            Spacer(Modifier.matchParentSize().drawBehind {
                val width = size.width.roundToInt()
                val shadeHeight = shade.height
                if (Tuning.on("shade")) {
                    drawImage(shade, dstOffset = IntOffset(0, size.height.roundToInt() - shadeHeight),
                        dstSize = IntSize(width, shadeHeight))
                }
                if (logo != null) {
                    val known = logo.intrinsicSize
                    if (known.isSpecified && known.width > 0f && known.height > 0f) {
                        val fit = minOf(170.dp.toPx() / known.width, 50.dp.toPx() / known.height)
                        val drawn = Size(known.width * fit, known.height * fit)
                        translate(18.dp.toPx(), size.height - 20.dp.toPx() - drawn.height) {
                            with(logo) { draw(drawn) }
                        }
                    }
                }
                // The library's mark, or in a saga the tick of a film watched (a chip says which one is on show)
                if (seen && chip == null) seenMark(Offset(12.dp.toPx(), 12.dp.toPx()))
                else if (mark && chip == null && Tuning.on("marks")) drawLibraryMark(libraryMark)
                if (progress != null && Tuning.on("bars")) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar),
                        size = Size(size.width * progress.coerceIn(0f, 1f), bar))
                }
            })
            if (logoUrl == null && !pictured) {
                Text(title.name, style = LocalStyles.current.cardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 20.dp).width(300.dp))
            }
            chip?.let { ArtChip(it, Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp)) }
            // Where it is, at the library mark's place (Kodyfin's rule 10): the service's logo
            app?.let { ServiceMark(it.logo, it.serviceName, Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp)) }
        })
}

/**
 * A card's picture, at the size it is drawn. One that fails is asked for again, twice, 2 and then 4 s later: a
 * failed request is never retried by itself, so a card left blank by a fresh start's burst of requests (Jellyfin
 * resizing many pictures the first time) stayed blank until it left the screen and came back (the TV, 8 December
 * 2026). The request is the same each time, and so its cache keys. A title's card gives its [cover]: drawn where it has
 * no picture, or its last try failed too, so the card still says what it is (MadeCoverArt).
 */
@Composable
internal fun Picture(url: String?, width: Int, height: Int, modifier: Modifier, cover: MadeCover? = null) {
    if (!Tuning.on("pictures")) return
    if (url == null) {
        cover?.let { MadeCoverArt(it, modifier) }
        return
    }
    val context = LocalPlatformContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(width, height).scale(Scale.FILL).build() }
    var tries by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, failed) {
        if (!failed || tries >= PICTURE_RETRIES) return@LaunchedEffect
        delay(PICTURE_RETRY_MS * (tries + 1))
        failed = false
        tries++
    }
    if (failed && tries >= PICTURE_RETRIES && cover != null) {
        MadeCoverArt(cover, modifier)
        return
    }
    // A new try is a new image node, which asks again for what the old one could not get
    key(tries) {
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier,
            onError = { failed = true })
    }
}

private const val PICTURE_RETRIES = 2

/** A title's own cover, for a card with no picture: its name, its kind and year, or an episode's season and number. */
@Composable
internal fun coverOf(title: Title): MadeCover =
    coverOf(title.name, title.kind, title.year, title.id.toString(), title.season, title.episode)

/** A landscape card's or a square cover's own: the tone alone, as the card writes the name itself. */
@Composable
internal fun plainCoverOf(title: Title): MadeCover = remember(title.id) { MadeCover(null, null, title.id.toString()) }

/** The same for a title known by its parts (TMDb's, on the household's services): [seed] picks its tone. */
@Composable
internal fun coverOf(name: String, kind: Kind, year: Int?, seed: String, season: Int? = null, episode: Int? = null): MadeCover {
    val word = when (kind) {
        Kind.MOVIE -> stringResource(R.string.genre_film)
        Kind.SERIES -> stringResource(R.string.genre_series)
        Kind.EPISODE -> if (season != null && episode != null) stringResource(R.string.season_episode, season, episode) else null
        Kind.OTHER -> null
    }
    val line = listOfNotNull(word, year?.takeIf { kind != Kind.EPISODE }?.toString()).joinToString(" · ").ifEmpty { null }
    return remember(name, line, seed) { MadeCover(name, line, seed) }
}
private const val PICTURE_RETRY_MS = 2000L

// ----- the clock and notices --------------------------------------------------------------------------

/**
 * The time, 24-hour, moving once a minute, then the sky and the temperature while a recent forecast is kept (WeatherKeeper
 * asks for it), as Vesper Home's top bar has them (HomeActivity.buildTopBar: the time, a thin rule, the weather), on the
 * bar's own capsule, the same on every screen ([TopCapsule]: before it the music that plays where [music], Sonando ahora's
 * own leaving it out; [lead] in its capsule before the time, Juegos' pad; on Inicio ¿Qué vemos? [ask], and [quick], the
 * time's capsule as Panel rápido's way in). Until 13 December 2026 the other screens kept tvOS's capsule, the weather
 * before the time in the theme's colours.
 */
@Composable
internal fun Clock(modifier: Modifier, music: Boolean = true, lead: (@Composable RowScope.() -> Unit)? = null,
                   ask: AskPart? = null, quick: QuickPart? = null) {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
            now = LocalTime.now()
        }
    }
    // Read as the minute changes: a forecast too old goes, and the moon comes at sunset
    val epoch = System.currentTimeMillis() / 1000
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch)
    TopCapsule(modifier, music, lead, ask, quick) {
        BasicText("%02d:%02d".format(now.hour, now.minute), style = BAR_TIME, maxLines = 1)
        if (sky != null) {
            CapsuleDivider()
            com.vesper.tv.ui.look.BarGlyph(skyIcon(sky, epoch), 32.dp)
            Spacer(Modifier.width(10.dp))
            BasicText(Weather.degrees(sky.temperature), style = BAR_WEATHER, maxLines = 1)
        }
    }
}

/** Vesper Home's clock (13.5 sp, 600) and weather (13 sp, 600) on the top bar, with its words' shadow. */
private val BAR_TIME = com.vesper.tv.ui.look.barWords(27, tracking = .01f, tabular = true)
private val BAR_WEATHER = com.vesper.tv.ui.look.barWords(26)

/** The sky's glyph by day or night ([now], seconds since 1970): the clock's capsule's and Inicio en reposo's. */
internal fun skyIcon(sky: Sky, now: Long): ImageVector = when (Weather.kindOf(sky.code)) {
    SkyKind.CLEAR -> if (sky.day(now)) Icons.sun else Icons.moon
    SkyKind.PARTLY_CLOUDY -> if (sky.day(now)) Icons.cloudSun else Icons.cloudMoon
    SkyKind.CLOUDY -> Icons.cloud
    SkyKind.FOG -> Icons.fog
    SkyKind.DRIZZLE -> Icons.drizzle
    SkyKind.RAIN -> Icons.rain
    SkyKind.HEAVY_RAIN -> Icons.heavyRain
    SkyKind.SNOW -> Icons.snow
    SkyKind.THUNDERSTORM -> Icons.storm
}

internal const val NOTICE_HOLD_MS = 2600L
/** An arrival names a title: time to read it. */
private const val ARRIVAL_HOLD_MS = 6000L
/** After Inicio's first frames and its rows. */
private const val ARRIVAL_AFTER_MS = 1200L

/** Whether this start has looked at Google TV's packages yet. */
private val homeChecked = AtomicBoolean(false)

/**
 * Once a start, as Vesper is Android's home: Google TV's launcher or its setup turned on again (an update
 * may), told with the computer's command that puts it right (HomeCheck). Null when all is well.
 */
private fun homeBack(context: android.content.Context): String? {
    if (!homeChecked.compareAndSet(false, true)) return null
    val problem = HomeCheck.check(context) ?: return null
    Out.i("home: ${problem.name.lowercase()}")
    return context.getString(if (problem == HomeCheck.Problem.SETUP_BACK) R.string.home_setup_back else R.string.home_launcher_back)
}

/**
 * What came to Vesper or the household's services from Mi lista's titles from elsewhere, said once:
 * "«Título» ya está en Netflix", or with others "«Título» y 2 más de tu lista ya se pueden ver". Null
 * with no news.
 */
private fun arrivals(context: android.content.Context): String? {
    val saved = SavedTitles.all(context)
    val where = Elsewhere.read(context)
    val news = saved.filter { where[it.ref]?.news == true }
    if (news.isEmpty()) return null
    Elsewhere.told(context, news.map { it.ref }.toSet(), saved.map { it.ref }.toSet())
    val first = news.first()
    val place = where.getValue(first.ref).where
    Out.i("inicio: ${news.size} of Mi lista's titles from elsewhere arrived")
    return when {
        news.size > 1 -> context.resources.getQuantityString(R.plurals.arrived_many, news.size - 1, first.name, news.size - 1)
        place == Elsewhere.VESPER -> context.getString(R.string.arrived_vesper, first.name)
        else -> context.getString(R.string.arrived_service, first.name, Services.of(place)?.name ?: place)
    }
}

/**
 * What of Próximamente comes today, said once a day (Kodyfin's): "Hoy: nuevo episodio de «X»", "Hoy:
 * nueva temporada de «X»", "Hoy se estrena «X»", "Hoy: novedades de «X» y «Y»". Null when nothing new comes.
 */
private fun todays(context: android.content.Context, data: InicioData): String? {
    val today = LocalDate.now().toEpochDay()
    val due = data.rows.firstOrNull { it.key == UPCOMING }?.titles.orEmpty().filter { it.coming?.day == today }
    if (due.isEmpty()) return null
    val untold = DailyKeeper.untold(context, due.map { it.id }).toSet()
    val named = due.filter { it.id in untold }
    val first = named.firstOrNull() ?: return null
    val coming = first.coming ?: return null
    DailyKeeper.told(context, named.map { it.id })
    Out.i("inicio: ${named.size} followed series come today")
    return when {
        named.size > 2 -> context.resources.getQuantityString(R.plurals.upcoming_today_many, named.size - 1, first.name, named.size - 1)
        named.size == 2 -> context.getString(R.string.upcoming_today_two, first.name, named[1].name)
        coming.season <= 0 || (coming.season == 1 && coming.opensSeason) -> context.getString(R.string.upcoming_today_premiere, first.name)
        coming.opensSeason -> context.getString(R.string.upcoming_today_season, first.name)
        else -> context.getString(R.string.upcoming_today_episode, first.name)
    }
}

/**
 * Inicio's line that goes by itself after a moment (what comes today, a plan's share, a place still to come): Vesper Home's
 * top glass, as the clock's capsule, in the middle of the top bar.
 */
@Composable
private fun BoxScope.HomeNotice(text: String?, onGone: () -> Unit, holdMs: Long) {
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, Motion.fade(), label = "notice")
    LaunchedEffect(text) {
        if (text != null) {
            shown = text
            delay(holdMs)
            onGone()
        }
    }
    val line = shown ?: return
    Box(Modifier
        .align(Alignment.TopCenter)
        .padding(top = Home.BAR_TOP.dp)
        .height(Home.BAR_H.dp)
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .topGlass((Home.BAR_H / 2).dp)
        .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center) {
        BasicText(line, style = com.vesper.tv.ui.look.barWords(24), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 1100.dp))
    }
}

/** A line at the top that goes by itself after a moment. */
@Composable
internal fun BoxScope.Notice(text: String?, onGone: () -> Unit, holdMs: Long = NOTICE_HOLD_MS) {
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, Motion.fade(), label = "notice")
    LaunchedEffect(text) {
        if (text != null) {
            shown = text
            delay(holdMs)
            onGone()
        }
    }
    val line = shown ?: return
    GlassPill(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        Text(line, style = LocalStyles.current.notice, maxLines = 1)
    }
}

// ----- fades ------------------------------------------------------------------------------------------

/**
 * One thing over another: the next fades in over 220 ms while the last fades out over 160, each with
 * its alpha applied to its own draw (ModulateAlpha): AnimatedContent's fades put each in a layer that
 * renders offscreen at an alpha under 1. The bench's "textfade" switch changes with no fade.
 */
@Composable
internal fun <T> FadeSwap(target: T?, content: @Composable (T) -> Unit) {
    if (!Tuning.on("textfade")) {
        target?.let { content(it) }
        return
    }
    var shown by remember { mutableStateOf(target) }
    var leaving by remember { mutableStateOf<T?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target == shown) return@LaunchedEffect
        leaving = shown
        shown = target
        fade.snapTo(0f)
        fade.animateTo(1f, tween(220))
        leaving = null
    }
    leaving?.let {
        Box(Modifier.graphicsLayer {
            alpha = (1f - fade.value * 220f / 160f).coerceAtLeast(0f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) { content(it) }
    }
    shown?.let {
        Box(Modifier.graphicsLayer {
            alpha = fade.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) { content(it) }
    }
}

/**
 * The hero's picture: loaded whole first, then faded in over the last one, which stays opaque under it
 * until the fade ends (never an empty layer fading in). Each picture is drawn with its alpha applied to
 * its own draw (ModulateAlpha): Compose's Crossfade puts each child in a layer that, at an alpha under
 * 1, renders offscreen, a full-screen buffer for each picture while the fade runs. Walking Inicio with
 * rests long enough for the hero to change (a key every 600 ms, 80 s), the Crossfade missed 93 frames'
 * deadlines (2.3 %) and drew 490 over 50 ms; this fade, with the text's alike, 50 (1.2 %, as a walk with
 * no rests) and 153, in 130 MB where it took 164 (the TV, 8 December 2026). The bench's "modulate"
 * switch brings the Crossfade back.
 *
 * A title with no backdrop of its own, or one that cannot be had, shows [standIn] (its card's picture) blurred and
 * dimmed, baked once ([Baked.wash]); with neither, the last picture fades away over the page's ground. Never the last
 * title's picture: until 9 December 2026 a title without one kept it (No salgas under a Christmas film, the TV).
 * [tone]: Inicio's evening (Evening.tone), over both pictures. [fadeMs]: the next picture's fade (Inicio en reposo's
 * Art-Frame takes 2.5 s). [start]: the picture on the screen as it starts (a page's: what lay under it), shown whole at
 * once, the first picture fading in over it rather than over the bare ground.
 */
@Composable
fun HeroBackdrop(url: String?, standIn: String? = null, tone: ColorFilter? = null, fadeMs: Int = 300, start: ImageBitmap? = null) {
    if (!Tuning.on("modulate")) return CrossfadeBackdrop(url)
    val context = LocalPlatformContext.current
    var under by remember { mutableStateOf<HeroLayer?>(null) }
    var over by remember { mutableStateOf(start?.let { HeroLayer(it, wash = false) }) }
    val fade = remember { Animatable(1f) }
    val frost = LocalFrost.current
    LaunchedEffect(url, standIn) {
        val loading = async { heroPicture(context, url, standIn) }
        // The glass's frost, from a small copy of the same picture in Coil's cache
        val frosting = async { if (frost != null && url != null) Frost.of(context, url) else null }
        // A fade the last change left halfway ends while the next picture loads, never cut, the glass's with it
        if (fade.value < 1f) {
            fade.animateTo(1f, tween(((1f - fade.value) * fadeMs).toInt()))
            under = null
        }
        frost?.settle()
        val next = loading.await()
        // Nothing to tell and nothing on show: the page's ground stays
        if (next == null && over == null) return@LaunchedEffect
        // The frost follows the picture: a wash's from its own few soft pixels
        val nextFrost = if (next?.wash == true) Frost.of(next.picture) else frosting.await()
        // The glass takes the new colour as the picture comes, frame for frame: both ride this one fade
        fade.snapTo(0f)
        frost?.follow(nextFrost, next?.takeIf { !it.wash }?.picture) { fade.value }
        under = over
        over = next
        fade.animateTo(1f, tween(fadeMs))
        under = null
        frost?.settle()
    }
    // Gone halfway through a fade (another page, the screensaver), it leaves the glass whole on the frost it was showing
    DisposableEffect(frost) { onDispose { frost?.settle() } }
    /**
     * How much of [layer] shows now, by what it is now: the next picture fades in, the last stays whole under it, or under
     * a wash (which lets it through) or nothing fades away itself; one on its way out, nothing. Read where each picture is
     * drawn, so a picture's layer drawn again before the page is composed again (its node still holding the last picture
     * as the next comes) gives that picture the last one's alpha, never the next one's: the PC's shots caught a frame of
     * neither, the hero's ground alone, as a title without a backdrop followed one with (9 December 2026).
     */
    fun alphaOf(layer: HeroLayer): Float = when {
        layer === over -> layer.alpha * fade.value
        layer === under -> layer.alpha * if (over?.wash != false) 1f - fade.value else 1f
        else -> 0f
    }
    Box(Modifier.fillMaxSize()) {
        under?.let { layer ->
            Image(layer.picture, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = tone,
                modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = alphaOf(layer)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        over?.let { layer ->
            Image(layer.picture, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = tone,
                modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = alphaOf(layer)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
}

/**
 * Inicio's canvas for [subject] ([HeroBackdrop], a channel's [LiveBackdrop], the apps alone's sky): composed again as the
 * subject changes, without the page.
 */
@Composable
private fun InicioCanvas(subject: State<Title?>, top: Boolean, appsOnly: Boolean, liveNow: LiveNow?, liveTime: Long,
                         evening: Boolean) {
    Box(Modifier.fillMaxSize()) {
        // The apps alone (Ahora no): the wizard's sky at the top, where the carousel's pick would be
        if (appsOnly) AloneSky(shown = top)
        val shown = subject.value
        // A channel of Ahora en directo: what is on, else the channel's tone, as Directo's hero
        val channel = (shown?.special as? LiveMark)?.let { liveNow?.channel(it.channel) }
        if (channel != null && !top) {
            LiveBackdrop(Schedule.now(liveNow?.guide?.get(channel.key).orEmpty(), liveTime)?.art, channel.tone, 1080)
        } else EveningBackdrop(shown?.backdrop, shown?.art, evening)
    }
}

/**
 * Inicio's shade and, as the shelves open, their scrim fading in over it ([shown], 0 to 1); open, the two as one picture
 * ([homeShadeOpen]), a full-screen layer less for the GPU each frame the shelves move.
 */
@Composable
private fun InicioShade(look: Look, shown: () -> Float) {
    val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
    val open by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShadeOpen(look) } }
    val whole by remember { derivedStateOf { shown() >= 1f } }
    val scrim = remember { shelvesScrim() }
    val both = open
    if (whole && both != null) ScreenLayer(both)
    else {
        shade?.let { ScreenLayer(it) }
        ScreenLayer(scrim, shown)
    }
}

/** The atmosphere over Inicio's canvas, drawing less as [subject] changes title (AtmosphereLayer's stir). */
@Composable
private fun InicioAtmosphere(subject: State<Title?>, hidden: Boolean) {
    com.vesper.tv.ui.look.AtmosphereLayer(hidden = hidden, stir = subject.value?.id)
}

/** The spotlight's words for [subject]: the carousel's pick at the [top], else the focused card's, compact. */
@Composable
private fun InicioWords(subject: State<Title?>, rank: State<Int?>, top: Boolean, appsOnly: Boolean, tonight: Title?,
                        liveNow: LiveNow?, liveTime: Long, modifier: Modifier) {
    val shown = subject.value
    val spot: SpotText? = when {
        shown == null || appsOnly && top -> null
        top -> pickSpot(shown, tonight != null && shown.id == tonight.id, withPlot = true)
        else -> cardSpot(shown, rank.value, liveNow, liveTime)
    }
    Spotlight(spot, compact = !top, modifier = modifier)
}

/** A picture of the hero, and whether it is a title's wash, drawn at [WASH_ALPHA] over the page's ground so it stays quiet. */
private class HeroLayer(val picture: ImageBitmap, val wash: Boolean) {
    val alpha: Float get() = if (wash) WASH_ALPHA else 1f
}

/** How much of a wash shows over the page's ground: a white poster's is a light grey in Oscuro, the ground itself in Claro. */
private const val WASH_ALPHA = .5f

/** [url]'s picture at the hero's size; failing that, [standIn]'s washed ([Baked.wash]); else none. */
private suspend fun heroPicture(context: coil3.PlatformContext, url: String?, standIn: String?): HeroLayer? {
    val loader = SingletonImageLoader.get(context)
    if (url != null) {
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        (loader.execute(request) as? SuccessResult)?.image?.toBitmap()?.let { bitmap ->
            bitmap.prepareToDraw()
            return HeroLayer(bitmap.asImageBitmap(), wash = false)
        }
    }
    if (standIn == null) return null
    Baked.washed(standIn)?.let { return HeroLayer(it, wash = true) }
    // A few dozen pixels are all a wash needs: the card's own picture, from Coil's disk cache
    val request = ImageRequest.Builder(context).data(standIn).size(Baked.WASH_SIDE, Baked.WASH_SIDE).scale(Scale.FIT)
        .allowHardware(false).build()
    val small = (loader.execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
    return HeroLayer(withContext(Dispatchers.Default) { Baked.wash(standIn, small) }, wash = true)
}

@Composable
private fun CrossfadeBackdrop(url: String?) {
    val context = LocalPlatformContext.current
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        val result = SingletonImageLoader.get(context).execute(request)
        (result as? SuccessResult)?.image?.toBitmap()?.let { shown = it.asImageBitmap() }
    }
    Crossfade(targetState = shown, animationSpec = tween(300), label = "hero") { bitmap ->
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Spacer(Modifier.fillMaxSize())
        }
    }
}
