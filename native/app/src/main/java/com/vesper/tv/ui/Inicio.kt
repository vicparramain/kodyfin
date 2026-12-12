package com.vesper.tv.ui

import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.Frost
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.pluralStringResource
import com.vesper.tv.ai.BuscarAsk
import com.vesper.tv.marathon.Marathons
import com.vesper.tv.marathon.PlanWords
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

/**
 * The side margin of every page, the same on both sides: Vesper Home's EDGE (64 dp, 128 here). Until 12 December 2026 it
 * was 168 on the left, beside the tvOS look's rail, and the pages kept that room after the rail had gone (the user).
 */
internal const val GUTTER = 128
internal const val HERO_REST_MS = 350L
/** How long the focus rests on a card before the backdrops round it are fetched ahead ([BackdropsAhead]). */
private const val BACKDROPS_AHEAD_AFTER_MS = 250L
/** The series' chips are asked for this long after Inicio, so its own requests go first. */
private const val FRESH_AFTER_MS = 1500L
/** The carousel moves on after this long with no key (Kodyfin's one exception to "nothing moves by itself"). */
private const val CAROUSEL_MS = 15_000L
/** A key starts the wait again: the pager's fill goes back to nothing in this long, then fills once more. */
private const val FILL_BACK_MS = 240
/** The pager's dots: the pick's pill and the others, 10 apart (docs/redesign: .pager i, i.cur). */
private const val DOT = 8f
private const val PILL = 34f
private const val DOT_GAP = 10f

// The column's items, in board pixels (docs/redesign: Main, InicioSeguir, InicioTop10)
/** The spotlight's room above the dock: the first screen is the artwork, the spotlight and the dock (Vesper Home's). */
private const val HERO_H = 860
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
private const val APPS_TO_TILES = 58
/** Aplicaciones from its title to the next row's: its tiles, then a poster row's 42 (no names under the logos). */
private const val APPS_H = APPS_TO_TILES + 180 + 42
/** Room above and below a row's cards for the lift and its shadow, inside the row's list. */
internal const val LIFT_ROOM_TOP = 24
internal const val LIFT_ROOM_BOTTOM = 84
/** Where the focused row's title settles: landscape rows lower, as the hero shows a progress line over them. */
private const val PIVOT_LANDSCAPE = 436
private const val PIVOT_POSTER = 396

private sealed interface Load {
    data object Loading : Load
    data object NotConfigured : Load
    /**
     * Inicio's rows; [alone] the apps alone, without Jellyfin (the wizard's Ahora no: setup/AppsOnly), [away] those
     * for a Jellyfin that has not answered yet (InicioWait).
     */
    data class Ready(val data: InicioData, val apps: List<AppTile>, val scrims: ImageBitmap, val alone: Boolean = false,
                     val away: Boolean = false) : Load
}

/** Inicio with the apps alone (setup/AppsOnly): Ahora no's, or with [away] for a Jellyfin that has not answered. */
private fun alone(context: android.content.Context, titles: RowTitles, look: Look, scale: Float, away: Boolean = false): Load.Ready {
    val apps = AppCatalog.tvApps(context)
    ContinueHidden.load(context)
    PutAside.refs(context)
    val rows = AppsOnly.rows(titles.live, titles.liveNote, titles.listening, titles.games, InicioPrefs.hidden(context))
    Out.i("inicio: the apps alone, ${apps.size} apps" + if (away) ", Jellyfin away" else "")
    return Load.Ready(InicioData(emptyList(), RowOrder.sort(rows, InicioPrefs.order(context)) { it.key }), apps,
        Baked.heroScrims(look, scale), alone = true, away = away)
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
/** The caption's line under the cards (docs/redesign: .cap, 14 px under them). */
private const val CAPTION_BELOW = 14
/** Próximamente's row key: its cards carry their day, and its hero says when. */
private const val UPCOMING = "upcoming"

/**
 * Inicio (docs/redesign: Main, InicioSeguir, InicioTop10). At the top, the carousel's pick of the day
 * over its backdrop with Reproducir and the pager, and the apps under it; further down, the hero tells
 * the focused card after it rests, and the focused row settles under the hero, the rows above it gone.
 * The rail lies over everything at the left edge and opens on Left from a row's first card.
 */
@Composable
fun InicioScreen(focusStart: FocusRequester, refresh: Int, home: Int = 0, onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit,
                onPlace: (Place) -> Boolean, onReady: () -> Unit, onGrid: (Shelf) -> Unit = {}, onWatch: (Channel) -> Unit = {},
                onAsk: () -> Unit = {}) {
    val context = LocalContext.current
    // ¿Qué vemos? while Gemini can answer (a key: Buscar's own rule), read again each time Inicio shows (Ajustes may set one)
    val inicioCovered = LocalCovered.current
    val askOn = remember(inicioCovered) { BuscarAsk.available(context) }
    val look = LocalLook.current
    val scale = LocalDensity.current.density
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
            value = if (!appsAlone) Load.NotConfigured else withContext(Dispatchers.IO) { alone(context, titles, look, scale) }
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
                                val scrims = async(Dispatchers.Default) { Baked.heroScrims(look, scale) }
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
                                Load.Ready(data, apps, scrims.await())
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
                            value = awayLoad ?: withContext(Dispatchers.IO) { alone(context, titles, look, scale, away = true) }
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
            Load.NotConfigured -> Message(stringResource(R.string.not_configured))
            is Load.Ready -> InicioContent(state.data, state.apps, state.scrims, focusStart, onPlay, onOpen, onPlace, onReady,
                onGrid, onWatch, home = home, onAsk = onAsk.takeIf { askOn && !state.alone }, appsOnly = state.alone,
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

@Composable
fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(GUTTER.dp), contentAlignment = Alignment.Center) {
        Text(text, style = LocalStyles.current.body)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InicioContent(data: InicioData, apps: List<AppTile>, scrims: ImageBitmap, focusStart: FocusRequester,
                          onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean,
                          onReady: () -> Unit, onGrid: (Shelf) -> Unit = {}, onWatch: (Channel) -> Unit = {},
                          liveClock: Long? = null, momentAt: LocalDateTime? = null, home: Int = 0, onAsk: (() -> Unit)? = null,
                          appsOnly: Boolean = false, alone: Alone = Alone.AHORA_NO) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // The hero's scrims in the look on show, the load's serving until they are baked: until 9 December 2026 Inicio kept
    // the scrims it loaded with, so Claro chosen in Ajustes drew Oscuro's dark box on its light page, cut off in a hard
    // edge across the rows (the user's photo: "el hero en el tema claro, fatal")
    val heroScrims by produceState(scrims, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.heroScrims(look, density.density) }
    }
    val listState = rememberLazyListState()
    val heroButton = remember { FocusRequester() }
    /** The carousel's Ver tráiler, and whether the focus goes back to it as the trailer over Inicio closes. */
    val heroTrailer = remember { FocusRequester() }
    var trailerBack by remember { mutableStateOf(false) }
    /** ¿Qué vemos? on the clock's capsule ([onAsk]: Buscar listening), and whether the focus goes back to it as Inicio shows again. */
    val askFocus = remember { FocusRequester() }
    var askBack by remember { mutableStateOf(false) }
    /** Each row's focus by its key, kept across reloads (the player's refresh), so a focused card stays focusable. */
    val rowFocus = remember { HashMap<String, RowFocus>() }
    /** The dock's places (no rail): every place but Inicio, Buscar, Mi lista and Ajustes; with the apps alone, those that work so. */
    val dockPlaces = remember { AppsOnly.places(Place.entries, AppsOnly.on).filter { it.group == 1 && it != Place.HOME } }
    /** The dock's focus: on its first app as Inicio opens (the apps row's habit), on its first place with no apps. */
    val appsFocus = remember { RowFocus(if (apps.isEmpty()) 0 else dockPlaces.size) }
    val menus = LocalCardMenus.current
    /** The apps as the row shows them: an app moved or taken off with its menu changes them here at once. */
    var tiles by remember(apps) { mutableStateOf(apps) }
    /**
     * What Inicio filled itself of its rows that wait (near the focus or while nobody presses a key, never as it loads):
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
    val rows by remember(data, putAside, takenOff, moment, listening, byHour, pinned, tonight) {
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
    // What is on is read at this time, again every half minute (the shots hold it still)
    val liveTime = liveClock ?: rememberLiveNow()
    /** The app Mover carries along the row, and the row as it was, for Back. */
    var moving by remember { mutableStateOf<String?>(null) }
    var before by remember { mutableStateOf<List<AppTile>>(emptyList()) }
    /** OK left a moved app where it was: the rest of that press (a held key's repeats, its release) goes nowhere. */
    var okHeld by remember { mutableStateOf(false) }

    var pick by remember { mutableIntStateOf(0) }
    // Para esta noche comes first as the evening starts, and goes as it ends: the carousel starts again from its first pick
    LaunchedEffect(tonight?.id) { if (pick != 0) pick = 0 }
    /** The column's item with the focus: 0 the hero's button, 1 the apps (when there are any), then the rows. */
    var focusedItem by remember { mutableIntStateOf(1) }
    var focusedTitle by remember { mutableStateOf<Title?>(null) }
    /** The focused card's place in its row. */
    var focusedIndex by remember { mutableIntStateOf(0) }
    var restedTitle by remember { mutableStateOf<Title?>(null) }
    /** The focused card's place in Top 10 (the hero's "N.º 2 de la semana"), and the rested one's. */
    var focusedRank by remember { mutableStateOf<Int?>(null) }
    var restedRank by remember { mutableStateOf<Int?>(null) }
    var atEdge by remember { mutableStateOf(true) }
    var lastKey by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** The notice of what came from Mi lista's titles from elsewhere, held longer. */
    var arrival by remember { mutableStateOf<String?>(null) }
    // The dock is always there: its places, whatever apps there are
    val firstRowItem = 2
    val top = focusedItem < firstRowItem
    /** Under a page or the player, the item the focus goes back to as Inicio shows again; -1 while it shows. */
    var comingBack by remember { mutableIntStateOf(-1) }

    /**
     * The focus on [item]: the hero's button, the apps or a row's card; false when that is not there. With the apps alone
     * (Ahora no) there is no hero's button: the top is the apps.
     */
    fun focusBack(item: Int = focusedItem): Boolean = when {
        appsOnly && item < firstRowItem -> appsFocus.restore()
        // The pill and Ver tráiler are kept until Inicio's way back is done (LaunchedEffect(covered) lets go): it asks here
        // twice, as the focus enters Inicio and a frame later, and the second went on to Ver ficha once the first had let go
        // (the TV, 9 December 2026: ¿Qué vemos? cancelled came back to Ver ficha)
        item == 0 && askBack ->
            runCatching { askFocus.requestFocus() }.getOrDefault(false) || runCatching { heroButton.requestFocus() }.getOrDefault(false)
        item == 0 && trailerBack ->
            runCatching { heroTrailer.requestFocus() }.getOrDefault(false) || runCatching { heroButton.requestFocus() }.getOrDefault(false)
        item == 0 -> runCatching { heroButton.requestFocus() }.getOrDefault(false)
        item < firstRowItem -> appsFocus.restore()
        else -> rows.getOrNull(item - firstRowItem)?.let { rowFocus[it.key]?.restore() } == true
    }
    /** Back to the top: the hero's button; with the apps alone (Ahora no), the apps, where the row was left. */
    fun toTop() {
        focusedItem = if (appsOnly) 1 else 0
        scope.launch {
            awaitFrame()
            if (appsOnly) appsFocus.restore() else runCatching { heroButton.requestFocus() }
        }
    }
    // A row a menu emptied goes: the focus that was on the last row comes up to the one before it
    LaunchedEffect(rows.size) {
        val last = firstRowItem + rows.size - 1
        if (focusedItem > last) focusedItem = maxOf(last, 0)
    }

    // The hero tells the first card at once as the focus comes down from the top, then a card only once
    // the focus rests on it: until 8 December 2026 it followed every press until the first rest, and a
    // walk along a row rebuilt it at each card (jank 21 % on the TV)
    LaunchedEffect(focusedTitle, focusedRank, top) {
        if (top) {
            restedTitle = null
            restedRank = null
            return@LaunchedEffect
        }
        if (restedTitle != null) delay(HERO_REST_MS)
        restedTitle = focusedTitle
        restedRank = focusedRank
    }
    // The backdrops the hero may tell next, into the disk cache once the focus rests on a card: the next cards along
    // its row, the one before, and where Up and Down land (BackdropsAhead)
    LaunchedEffect(focusedItem, focusedIndex, top) {
        if (top) return@LaunchedEffect
        delay(BACKDROPS_AHEAD_AFTER_MS)
        val rowIndex = focusedItem - firstRowItem
        val row = rows.getOrNull(rowIndex) ?: return@LaunchedEffect
        val along = listOf(focusedIndex + 1, focusedIndex + 2, focusedIndex + 3, focusedIndex - 1)
            .mapNotNull { row.titles.getOrNull(it) }
        val across = listOf(rowIndex + 1, rowIndex - 1).mapNotNull { rows.getOrNull(it) }
            .mapNotNull { near -> near.titles.getOrNull(rowFocus[near.key]?.current ?: 0) }
        BackdropsAhead.ask(context, (along + across).mapNotNull { it.backdrop })
    }
    // Under a page or the player Inicio waits as it was: not drawn, its carousel still, and its focus back
    // where it was as it shows again
    val covered = LocalCovered.current
    LaunchedEffect(covered) {
        if (covered) {
            if (comingBack < 0) comingBack = focusedItem
            return@LaunchedEffect
        }
        if (comingBack < 0) return@LaunchedEffect
        // Back on Inicio the hero tells the card the focus comes back to at once, never the one it last rested on: the
        // rows may have changed under the page (a reload after the player, Inicio según la hora), and the TV showed NCIS
        // Origins' hero over The Last Anniversary (9 December 2026)
        restedTitle = null
        restedRank = null
        awaitFrame()
        // Usually there already, as the focus entered Inicio (the column's onEnter below)
        focusBack(comingBack)
        comingBack = -1
        askBack = false
        trailerBack = false
    }
    // Inicio según la hora: the moment is read again while the focus is at the top (the carousel, the apps), never while it
    // is in the rows, so no row moves where the household is looking; while music plays, Seguir escuchando rises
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
                shelfItems[row] = withContext(Dispatchers.IO) { provider.recent(context.applicationContext) }
                shelvesRead[row] = version
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("inicio: a row of its own failed", failed)
            }
        }
    }
    // Inicio's own rows (Ahora en directo, Seguir escuchando and jugando, each library's tile and row), filled one at a
    // time as the focus comes within two rows of them or while nobody presses a key, never as Inicio loads: one light
    // request a library, none for the channels (what En directo keeps) or the other parts' items (theirs)
    val coveredNow by rememberUpdatedState(covered)
    LaunchedEffect(data) {
        val shownAt = SystemClock.uptimeMillis()
        val app = context.applicationContext
        // Only a row below the focus fills: one above it, growing, would push the focused row down
        suspend fun turn(anchor: String) {
            while (true) {
                val at = rows.indexOfFirst { it.key == anchor }
                val focusRow = focusedItem - firstRowItem
                val ahead = at < 0 || at > focusRow
                val near = at >= 0 && at - focusRow <= FILL_NEAR_ROWS
                val now = SystemClock.uptimeMillis()
                val idle = now - lastKey >= FILL_IDLE_MS && now - shownAt >= FILL_AFTER_MS
                if (!coveredNow && ahead && (near || idle)) return
                delay(FILL_POLL_MS)
            }
        }
        val started = SystemClock.uptimeMillis()
        var asked = 0
        for (fill in fills(data, shelves.keys)) {
            turn(fill.anchor)
            try {
                when (fill) {
                    is RowFill.Live -> liveNow = withContext(Dispatchers.IO) {
                        LiveKeeper.load(app)
                        LiveFavourites.load(app)
                        LiveWatched.load(app)
                        val tv = LiveApps.last ?: LiveApps.read(app)
                        LiveNow(LiveChannels.offered(LiveKeeper.lineup, tv.labels), LiveKeeper.guide, tv)
                    }
                    is RowFill.Items -> InicioShelves.of(fill.row)?.let { provider ->
                        val version = provider.version
                        shelfItems[fill.row] = withContext(Dispatchers.IO) { provider.recent(app) }
                        shelvesRead[fill.row] = version
                    }
                    is RowFill.Lib -> VesperApp.of(app).server()?.let { server ->
                        asked++
                        shelves[fill.library.id] = withContext(Dispatchers.IO) { server.libraryShelf(fill.library) }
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
    }
    // Unless Ajustes › Inicio stops it. The pager's pill fills over the wait, as Disney+'s and Max's do (the
    // user's wish, 8 December 2026: Kodyfin dropped its fill, which Kodi drew badly). A key starts the wait again,
    // the fill going back first; a new pick starts empty, and the pill it leaves keeps its fill as it shrinks
    val advances = InicioPrefs.advances(context)
    val autoAdvance = advances && picks.size >= 2
    val fill = remember { Animatable(0f) }
    var filling by remember { mutableIntStateOf(-1) }
    var leftPick by remember { mutableIntStateOf(-1) }
    var leftFill by remember { mutableFloatStateOf(1f) }
    val menuShown = menus.shown != null
    LaunchedEffect(top, pick, lastKey, covered, autoAdvance, menuShown, moving) {
        if (filling != pick) {
            if (filling >= 0) {
                leftPick = filling
                leftFill = if (autoAdvance) fill.value else 1f
            }
            filling = pick
            fill.snapTo(0f)
        }
        if (covered || !top || !autoAdvance || menuShown || moving != null) return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        if (fill.value > 0f) fill.animateTo(0f, tween(FILL_BACK_MS, easing = FastOutSlowInEasing))
        val rest = CAROUSEL_MS - (SystemClock.uptimeMillis() - started)
        fill.animateTo(1f, tween(rest.toInt().coerceAtLeast(1), easing = LinearEasing))
        pick = (pick + 1) % picks.size
    }
    // The focused title stands in only for the frame before the effect above takes it as rested
    // A series the household follows says when its next episode comes, whichever row its card is in (Kodyfin's Próximamente)
    val subject: Title? = (if (top) picks.getOrNull(pick) else restedTitle ?: focusedTitle)?.let { shown ->
        if (top || shown.coming != null || shown.kind != Kind.SERIES) shown
        else data.coming[shown.id]?.let { shown.copy(coming = it) } ?: shown
    }
    val subjectRank: Int? = if (top) null else if (restedTitle != null) restedRank else focusedRank

    // The column moves only here: the focused row's title to its place under the hero, the top for the top
    val heights = remember(rows, tiles.isEmpty()) {
        buildList {
            add(HERO_H)
            add(DOCK_H)
            rows.forEach { add(rowHeight(it)) }
        }
    }
    LaunchedEffect(focusedItem, heights) {
        val target = if (focusedItem < firstRowItem) 0 else {
            val row = rows.getOrNull(focusedItem - firstRowItem) ?: return@LaunchedEffect
            heights.take(focusedItem).sum() -
                (if (row.shape == RowShape.POSTER || row.shape == RowShape.COVER) PIVOT_POSTER else PIVOT_LANDSCAPE)
        }
        val delta = with(density) {
            val now = heights.take(listState.firstVisibleItemIndex).sum().dp.toPx() + listState.firstVisibleItemScrollOffset
            target.dp.toPx() - now
        }
        listState.animateScrollBy(delta, tween(280, easing = FastOutSlowInEasing))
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

    /** What the cards' menus do here: a page over Inicio, the player, a service's app. */
    val actions = remember(onOpen, onPlay) {
        CardActions(open = onOpen, play = onPlay, outside = { mark, name -> openOutside(mark, name) })
    }

    // Mover, from an app's menu (Ajustes › Aplicaciones' own): the app lifted and ringed, the arrows carry it
    // along the row, OK leaves it there and Back puts it back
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
        // Ajustes and the next listing; the row here already shows it
        AppRowStore.change(context, notify = false) { state ->
            val rest = state.order - name
            AppRow.move(state, name, if (after == null) 0 else rest.indexOf(after) + 1)
        }
        Out.i("inicio: an app moved along the row")
    }

    /** Quitar de Inicio: off the row at once, still installed (Añadir app offers it again). */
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

    val pivotSpec = remember(density) {
        PivotSpec(with(density) { GUTTER.dp.toPx() })
    }
    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        // As a page goes, its focused element goes with it and Compose gives the focus to the topmost one,
        // the hero's button, before Inicio could put it back: Back from a page came to the button, which also
        // took Inicio's place (the TV, 8 December 2026). Entering, the focus goes on to where it was instead
        .focusProperties { onEnter = { if (comingBack >= 0) focusBack(comingBack) } }
        .focusGroup()
        .onPreviewKeyEvent { event ->
            val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
            if (okHeld && ok) {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) okHeld = false
                else return@onPreviewKeyEvent true
            }
            if (event.type == KeyEventType.KeyDown) lastKey = SystemClock.uptimeMillis()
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
                // Back from a row goes to the top, as Netflix's does; at the top it is the activity's
                event.key == Key.Back && focusedItem >= firstRowItem -> {
                    toTop()
                    true
                }
                else -> false
            }
        }
    ) {
        if (Tuning.on("hero")) {
            // The canvas: the artwork full screen, under everything (Vesper Home's)
            Box(Modifier.fillMaxSize()) {
                // The apps alone (Ahora no): the wizard's sky at the top, where the carousel's pick would be
                if (appsOnly) AloneSky(shown = top)
                // A channel of Ahora en directo: what is on, else the channel's tone, as Directo's hero
                val channel = (subject?.special as? LiveMark)?.let { liveNow?.channel(it.channel) }
                if (channel != null && !top) {
                    LiveBackdrop(Schedule.now(liveNow?.guide?.get(channel.key).orEmpty(), liveTime)?.art, channel.tone, 1080)
                } else HeroBackdrop(subject?.backdrop, standIn = subject?.art)
            }
        }
        if (Tuning.on("scrims")) {
            Image(heroScrims, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize())
        }
        if (Tuning.on("heroinfo")) HeroInfo(subject, top, subjectRank, liveNow, liveTime, tonight?.id)
        // The apps alone: Vesper's name and what this Inicio is, where the pick's logo would be
        if (appsOnly) AloneWelcome(shown = top, why = alone)

        CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
            LazyColumn(state = listState, userScrollEnabled = false,
                modifier = Modifier.fillMaxSize()) {
                item(key = "hero") { Spacer(Modifier.fillMaxWidth().height(HERO_H.dp)) }
                // Vesper Home's dock: the places, a thin rule, the apps and Apps; under it, the first rows' names
                item(key = "apps") {
                    Faded(shown = focusedItem <= 1) {
                        Dock(dockPlaces, tiles, rows.filter { !it.pending }.take(3).map { it.title }, focusStart, appsFocus, moving,
                            home = home,
                            onFocused = {
                                focusedItem = 1
                                atEdge = false
                            },
                            onPlace = { place ->
                                if (!onPlace(place)) notice = context.getString(R.string.coming_soon, context.getString(place.label))
                            },
                            onApps = {
                                AjustesOpening.onApps()
                                onPlace(Place.SETTINGS)
                            },
                            onLongClick = { index, app ->
                                menus.app(context, app, index, tiles.size, onMove = { startMoving(app.packageName) },
                                    onRemove = { removeApp(app.packageName) },
                                    onSort = {
                                        AjustesOpening.onApps()
                                        onPlace(Place.SETTINGS)
                                    },
                                    focusBack = { focusBack(1) })
                            })
                    }
                }
                rows.forEachIndexed { rowIndex, row ->
                    val itemIndex = firstRowItem + rowIndex
                    item(key = row.key) {
                        // A row still waiting to be filled holds its place and takes no room
                        if (row.pending) return@item
                        Faded(shown = focusedItem <= itemIndex) {
                            MediaRow(row, pivotSpec, null,
                                rowFocus.getOrPut(row.key) { RowFocus() },
                                onFocused = { index, title ->
                                    focusedItem = itemIndex
                                    focusedTitle = title
                                    focusedIndex = index
                                    // A service's title in Top 10 has its place, but the hero's rank is the library's alone
                                    focusedRank = if (row.ranked && title.elsewhere == null) index + 1 else null
                                    atEdge = index == 0
                                },
                                // Seguir viendo plays at once, as Netflix's; every other card opens its page, a title
                                // of the household's services its app, a tile its grid, a channel the channel, an item
                                // of another part of Vesper's what that part does with it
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
                                            row.key == "continue" -> play(title)
                                            else -> onOpen(title)
                                        }
                                    }
                                },
                                live = liveNow, now = liveTime, home = home,
                                // OK held: the card's menu (CardMenu), its focus back on the card as it closes
                                onLongClick = { title ->
                                    menus.title(context, title, if (row.key == InicioPrefs.CONTINUE) MenuAt.CONTINUE else MenuAt.ROW,
                                        actions, focusBack = { focusBack() })
                                })
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height(640.dp)) }
            }
        }

        // Over the column, never in it: the button keeps its place and can always take the focus at the top; with the apps
        // alone there is no pick to open, and the apps are the top
        if (!appsOnly) HeroControls(picks.size, pick, top, heroButton,
            // Ver tráiler beside Ver ficha: nothing is asked of the pick's trailers until its button is focused or pressed
            trailer = picks.getOrNull(pick)?.let { TrailerAsk.of(it) }, trailerButton = heroTrailer,
            onTrailer = { trailerBack = true },
            pager = Pager(autoAdvance, { fill.value }, leftPick, leftFill),
            onFocused = { focusedItem = 0; atEdge = false },
            onDown = { focusBack(1) },
            onPlay = { picks.getOrNull(pick)?.let { onOpen(it) } },
            onStep = { step ->
                when {
                    picks.isNotEmpty() -> pick = (pick + step + picks.size) % picks.size
                }
            })
        // The clock's capsule, and on it ¿Qué vemos? and the music that plays (Up from Ver ficha reaches the first)
        // Vesper Home's top: the clock's capsule on the left, round buttons on the right
        Clock(Modifier.align(Alignment.TopStart).padding(top = 48.dp, start = SPOT_X.dp), ask = onAsk?.let { open ->
            AskPart(askFocus, open = {
                askBack = true
                open()
            }, onFocused = {
                focusedItem = 0
                atEdge = false
            }, returning = { askBack && comingBack == 0 })
        }, quick = QuickPart(open = { com.vesper.tv.quick.QuickLaunch.open(context, "inicio") }, onFocused = {
            // Panel rápido from the time and the weather, last on the capsule (ui/TopCapsule.kt's QuickClock)
            focusedItem = 0
            atEdge = false
        }))
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = SPOT_X.dp), canFocus = top,
            onPlace = { place ->
                if (!onPlace(place)) notice = context.getString(R.string.coming_soon, context.getString(place.label))
            },
            onFocused = {
                focusedItem = 0
                atEdge = false
            })
        Notice(notice, onGone = { notice = null }, holdMs = if (notice == arrival) ARRIVAL_HOLD_MS else NOTICE_HOLD_MS)
        MovingLine(moving?.let { name ->
            stringResource(R.string.apps_moving, tiles.indexOfFirst { it.packageName == name } + 1, tiles.size)
        })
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

    // Home pressed while Inicio shows (Vesper as the TV's home): back to its top, the focus on the first app
    LaunchedEffect(home) {
        if (home == 0) return@LaunchedEffect
        // Every row comes in again on its first card (HomeReset scrolls them there)
        appsFocus.moved(if (tiles.isEmpty()) 0 else dockPlaces.size)
        rowFocus.values.forEach { it.moved(0) }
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

/** Inicio's own rows are filled as the focus comes within this many rows of them... */
private const val FILL_NEAR_ROWS = 2
/** ...or once nobody has pressed a key for this long, after Inicio's first seconds (its own rows and pictures go first). */
private const val FILL_IDLE_MS = 2_500L
private const val FILL_AFTER_MS = 4_000L
private const val FILL_POLL_MS = 200L
/** Between two of them, so that a key in the meantime is heard first. */
private const val FILL_STEP_MS = 250L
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
private sealed interface RowFill {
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
private fun fills(data: InicioData, have: Set<UUID>): List<RowFill> {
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
 * A tile of Bibliotecas or Explorar por género (docs/redesign: .tile, 320x180, the apps' size): its picture (a library's
 * newest backdrop, a genre's well-rated title's), else a tone of its own; over its shade its name and how many it holds.
 */
@Composable
internal fun TileCard(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    val styles = LocalStyles.current
    val scale = LocalDensity.current.density
    val shade = remember(scale) { Baked.shade(CardShape.TILE, scale) }
    val mark = title.special as? TileMark
    val count = mark?.let { tileCount(it) }
    LiftCard(CardShape.TILE, onClick = onClick, modifier = modifier, onFocused = onFocused,
        art = { pictured ->
            val art = title.art
            if (art != null) Picture(art, Server.TILE_W, Server.TILE_H, pictured)
            else {
                val tone = remember(title.name, scale) {
                    Baked.liveTone(Math.floorMod(title.name.hashCode(), Look.Live.tones.size), CardShape.TILE.w, CardShape.TILE.h, scale)
                }
                Image(tone, contentDescription = null, contentScale = ContentScale.Crop, modifier = pictured)
            }
        },
        overlay = {
            Spacer(Modifier.matchParentSize().drawBehind {
                drawImage(shade, dstOffset = IntOffset(0, size.height.roundToInt() - shade.height),
                    dstSize = IntSize(size.width.roundToInt(), shade.height))
            })
            Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
                BasicText(title.name, style = styles.cardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                count?.let {
                    Spacer(Modifier.height(4.dp))
                    BasicText(it, style = styles.tileNote, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        })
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
    val rows = data.rows.map { row ->
        val poster = row.shape == RowShape.POSTER
        val (w, h) = when (row.shape) {
            RowShape.POSTER -> Server.POSTER_W to Server.POSTER_H
            RowShape.LANDSCAPE -> Server.LANDSCAPE_W to Server.LANDSCAPE_H
            RowShape.TILE -> Server.TILE_W to Server.TILE_H
            RowShape.COVER -> CardShape.COVER.w to CardShape.COVER.h
        }
        row.titles.flatMap { title ->
            listOfNotNull(
                title.art?.let {
                    ImageRequest.Builder(context).data(it).scale(Scale.FILL).size(w, h).build()
                },
                title.cardLogo?.takeIf { !poster }?.let {
                    ImageRequest.Builder(context).data(it).scale(Scale.FIT).size(Server.CARD_LOGO_W, Server.CARD_LOGO_H).build()
                },
            )
        }
    }
    val heroes = (listOfNotNull(data.tonight) + data.picks).distinctBy { it.id }.flatMap { pick ->
        listOfNotNull(
            pick.logo?.let { ImageRequest.Builder(context).data(it).scale(Scale.FIT).size(560, 120).build() },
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

/** A row that fades away as the focus goes below it (the rows above the focused one), and back. */
@Composable
internal fun Faded(shown: Boolean, content: @Composable () -> Unit) {
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "row")
    Box(Modifier.graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { content() }
}

// ----- the hero ---------------------------------------------------------------------------------------

/**
 * What the hero says of its title: its logo (else its name), a line of facts and its plot; for a title
 * in progress, how much is left. At the top it tells the carousel's pick, lower the focused card, each
 * change fading over the last (ModulateAlpha, as the backdrop).
 */
@Composable
private fun HeroInfo(subject: Title?, top: Boolean, rank: Int?, live: LiveNow? = null, now: Long = 0L, tonight: UUID? = null) {
    FadeSwap(subject?.let { Triple(it, top, rank) }) { (title, atTop, place) ->
        if (atTop) return@FadeSwap Spotlight(title, tonight != null && title.id == tonight)
        // A tile, a channel on now, another part's item: a hero of its own
        when (val special = title.special.takeIf { !atTop }) {
            is TileMark -> return@FadeSwap TileHero(title, special)
            is LiveMark -> return@FadeSwap ChannelHero(special, live, now)
            is ShelfMark -> return@FadeSwap ItemHero(title, special)
            is AppCard -> return@FadeSwap AppHero(title, special)
            is VideoMark -> return@FadeSwap VideoHero(title, special)
            null -> Unit
        }
        val mark = title.elsewhere.takeIf { !atTop }
        if (!atTop && place != null) RankLine(place, Modifier.padding(start = GUTTER.dp, top = 100.dp))
        // Where Top 10's place says nothing first: what comes (a service's card with its logo before it), else where it is
        val coming = title.coming?.takeIf { !atTop && place == null }
        if (coming != null) {
            if (mark != null) ComingLine(coming, reminded = false, Modifier.padding(start = GUTTER.dp, top = 100.dp), service = mark)
            else ComingLine(coming, Reminders.has(episodeId(title.id.toString(), coming.season, coming.episode)),
                Modifier.padding(start = GUTTER.dp, top = 104.dp))
        } else mark?.let { ServiceLine(it, Modifier.padding(start = GUTTER.dp, top = 100.dp)) }
        // Para esta noche over the evening's first pick, its reason after it; elsewhere why a title is suggested (the
        // carousel's picks, Elegidas para ti), where no other line stands
        if (atTop && tonight != null && title.id == tonight) TonightLine(title.reason, Modifier.padding(start = GUTTER.dp, top = 110.dp))
        else title.reason?.takeIf { atTop || (mark == null && place == null && title.coming == null) }?.let {
            ReasonLine(it, Modifier.padding(start = GUTTER.dp, top = (if (atTop) 110 else 104).dp))
        }
        Column(Modifier.padding(start = GUTTER.dp, top = (if (atTop) 152 else 148).dp).width(1000.dp)) {
            HeroLogo(title, if (atTop) 560 else 520, if (atTop) 120 else 104)
            Spacer(Modifier.height(20.dp))
            HeroFacts(title)
            // TMDb's Spanish plot where Jellyfin's reads as English, from the moment it is found
            (SpanishPlots.of(title.id) ?: title.overview)?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = LocalStyles.current.body, maxLines = if (mark != null) 1 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(700.dp))
            }
            // What OK does, and whose word it is where the title is (Mi lista's hero of a title from elsewhere): JustWatch's,
            // or for a film of Próximamente named by its release's note alone, TMDb's
            mark?.let {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(if (it.noted) R.string.elsewhere_ok_noted else R.string.elsewhere_ok, it.serviceName),
                    style = LocalStyles.current.caption, maxLines = 1)
            }
            if (!atTop) title.progress?.let { progress ->
                Spacer(Modifier.height(18.dp))
                ProgressLine(progress, title.remainingMinutes)
            }
        }
    }
}

/**
 * Vesper Home's spotlight, Inicio's top: the carousel's pick at the foot of its artwork on the left, over its buttons and
 * the dock: why it is here (Para esta noche, else its reason), its logo (else its name), its facts. No plot: its page has it.
 */
@Composable
private fun Spotlight(title: Title, tonight: Boolean) {
    Box(Modifier.fillMaxWidth().height(SPOT_FOOT.dp)) {
        Column(Modifier.align(Alignment.BottomStart).padding(start = SPOT_X.dp).width(1000.dp)) {
            if (tonight) TonightLine(title.reason) else title.reason?.let { ReasonLine(it) }
            Spacer(Modifier.height(14.dp))
            HeroLogo(title, 640, 168)
            Spacer(Modifier.height(18.dp))
            HeroFacts(title)
        }
    }
}

/** Where the spotlight's words end, over its buttons (784). */
private const val SPOT_FOOT = 760

/**
 * A tile's hero (Kodyfin's spec: A tile's hero), never half empty: its name in the display font, how many it holds ("5.214
 * películas"), its newest titles ("Lo último: …", as many of three as fit on a line) and what OK does, over its picture.
 */
@Composable
private fun TileHero(title: Title, mark: TileMark) {
    val styles = LocalStyles.current
    Column(Modifier.padding(start = GUTTER.dp, top = 148.dp).width(HERO_TEXT_W.dp)) {
        Text(title.name, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        tileCount(mark)?.let {
            Spacer(Modifier.height(18.dp))
            Text(it, style = styles.metaStrong, maxLines = 1)
        }
        latestLine(mark.latest, HERO_TEXT_W)?.let {
            Spacer(Modifier.height(14.dp))
            Text(it, style = styles.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.tile_hint), style = styles.caption, maxLines = 1)
    }
}

/** How wide a tile's and a channel's hero writes. */
private const val HERO_TEXT_W = 1000

/** "5.214 películas", "1.204 películas · 310 series": a tile's titles, one per title; null while unknown. */
@Composable
internal fun tileCount(mark: TileMark): String? {
    fun number(n: Int) = String.format(java.util.Locale.getDefault(), "%,d", n)
    val films = mark.films?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.tile_films, it, number(it)) }
    val series = mark.series?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.tile_series, it, number(it)) }
    return if (films != null && series != null) stringResource(R.string.tile_both, films, series) else films ?: series
}

/** "Lo último: A, B y C.": as many of a tile's newest names as fit on one line [width] wide, one at least. */
@Composable
private fun latestLine(names: List<String>, width: Int): String? {
    if (names.isEmpty()) return null
    val measurer = rememberTextMeasurer()
    val style = LocalStyles.current.body
    val pattern = stringResource(R.string.tile_latest)
    val and = stringResource(R.string.and_list)
    val widthPx = with(LocalDensity.current) { width.dp.toPx() }
    return remember(names, style, widthPx) {
        fun join(some: List<String>) = if (some.size == 1) some[0] else and.format(some.dropLast(1).joinToString(", "), some.last())
        (names.size downTo 1).map { n -> pattern.format(join(names.take(n))) }
            .firstOrNull { measurer.measure(it, style).size.width <= widthPx } ?: pattern.format(names.first())
    }
}

/**
 * A channel of Ahora en directo in the hero, as Directo tells it: the live chip and the channel, what is on (its episode
 * too), when, how much is left with its bar and its plot; for a channel with no guide, its name and where it opens (or
 * what to install, an app's channel whose app is not on the TV: inAppLine).
 */
@Composable
private fun ChannelHero(mark: LiveMark, live: LiveNow?, now: Long) {
    val styles = LocalStyles.current
    val look = LocalLook.current
    val apps = live?.apps ?: LiveApps.NONE
    val channel = live?.channel(mark.channel)
    val on = if (live == null || channel == null) null else Schedule.now(live.guide[channel.key], now)
    Row(Modifier.padding(start = GUTTER.dp, top = 100.dp).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveChip(stringResource(R.string.place_live))
        Spacer(Modifier.width(12.dp))
        Text(mark.channelName, style = styles.notice, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Column(Modifier.padding(start = GUTTER.dp, top = 148.dp).width(HERO_TEXT_W.dp)) {
        Text(on?.let { fullTitle(it) } ?: mark.channelName, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(20.dp))
        if (on != null) {
            MetaLine(buildList<@Composable () -> Unit> {
                add { Text(timesOf(on), style = styles.meta, maxLines = 1) }
                on.genre?.let { genre -> add { Text(stringResource(genre.label), style = styles.meta, maxLines = 1) } }
            })
            on.plot?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = styles.body, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(700.dp))
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveProgress(Schedule.progress(on, now), 300, 6, look.line, look.accent)
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(on, now))), style = styles.meta, maxLines = 1)
            }
        } else if (channel != null && channel.origin == Origin.APP) {
            Text(inAppLine(channel, apps), style = styles.meta, maxLines = 1)
        }
    }
}

/** Another part of Vesper's item in the hero (Seguir escuchando, Seguir jugando): its name, its line and how far it went. */
@Composable
private fun ItemHero(title: Title, mark: ShelfMark) {
    val styles = LocalStyles.current
    Column(Modifier.padding(start = GUTTER.dp, top = 148.dp).width(HERO_TEXT_W.dp)) {
        Text(title.name, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        mark.subtitle?.let {
            Spacer(Modifier.height(20.dp))
            Text(it, style = styles.metaBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        title.progress?.let {
            Spacer(Modifier.height(18.dp))
            ProgressLine(it, null)
        }
    }
}

/**
 * A service's card of Seguir viendo in the hero (Kodyfin's board L18): its service's logo and «Seguir viendo en Netflix» over
 * the title, the episode where the app names one, what OK does in the plot's place (the app gives no plot), how far along.
 */
@Composable
private fun AppHero(title: Title, mark: AppCard) {
    val styles = LocalStyles.current
    Row(Modifier.padding(start = GUTTER.dp, top = 100.dp).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceMark(mark.logo, mark.serviceName)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.app_card_eyebrow, mark.serviceName).uppercase(), style = styles.eyebrow, maxLines = 1)
    }
    Column(Modifier.padding(start = GUTTER.dp, top = 148.dp).width(HERO_TEXT_W.dp)) {
        Text(title.name, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        appEpisodeLine(title)?.let {
            Spacer(Modifier.height(20.dp))
            Text(it, style = styles.metaBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.app_card_ok, mark.serviceName), style = styles.body, maxLines = 1)
        title.progress?.let {
            Spacer(Modifier.height(18.dp))
            ProgressLine(it, title.remainingMinutes)
        }
    }
}

/** A service's card's episode, as its app names it: «Serie · T1 · E3 · «La saeta»», «Siguiente · T2 · E8»; none without one. */
@Composable
private fun appEpisodeLine(title: Title): String? {
    val numbers = if (title.season != null && title.episode != null) stringResource(R.string.season_episode, title.season,
        title.episode) else null
    val name = title.episodeName?.let { "«$it»" }
    if (numbers == null && name == null) return null
    val lead = if (title.nextUp && numbers != null) stringResource(R.string.next_episode, numbers)
        else listOfNotNull(stringResource(R.string.kind_series), numbers).joinToString(" · ")
    return listOfNotNull(lead, name).joinToString(" · ")
}

/**
 * A video of Recomendado en YouTube in the hero (Kodyfin's board L20): YouTube's logo and the row's name over the video's
 * title, its channel and length, and what OK does.
 */
@Composable
private fun VideoHero(title: Title, mark: VideoMark) {
    val styles = LocalStyles.current
    Row(Modifier.padding(start = GUTTER.dp, top = 100.dp).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceMark(mark.logo, YOUTUBE_NAME)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.row_youtube).uppercase(), style = styles.eyebrow, maxLines = 1)
    }
    Column(Modifier.padding(start = GUTTER.dp, top = 148.dp).width(HERO_TEXT_W.dp)) {
        Text(title.name, style = styles.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(20.dp))
        Text(videoLine(mark), style = styles.metaBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.video_card_ok), style = styles.body, maxLines = 1)
    }
}

/** A video's channel and length (Kodyfin's L20): «Canal de alguien · 12 min»; YouTube where its channel is not said. */
private fun videoLine(mark: VideoMark): String {
    val minutes = ((mark.durationMs + 30_000L) / 60_000L).toInt()
    return listOfNotNull(mark.author ?: YOUTUBE_NAME, minutes.takeIf { it > 0 }?.let(::spokenMinutes)).joinToString(" · ")
}

private const val YOUTUBE_NAME = "YouTube"

/**
 * Why a title is suggested, over its logo (docs/redesign: Main, "Porque te gustó…"): the AI's spark in the
 * accent and the reason Gemini wrote, checked against what it was sent (ai/Reasons).
 */
@Composable
private fun ReasonLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier.height(30.dp).widthIn(max = 1000.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        com.vesper.tv.ui.look.Icon(Icons.spark, LocalLook.current.accent, size = 22.dp)
        Text(text, style = LocalStyles.current.reason, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Para esta noche over the evening's first pick (Kodyfin's idea, 8 December 2026): the moon and the words in the accent,
 * then the reason Gemini wrote for the title, checked as every reason is (ai/Reasons).
 */
@Composable
private fun TonightLine(reason: String?, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val label = stringResource(R.string.tonight_line)
    Row(modifier.height(30.dp).widthIn(max = 1000.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        com.vesper.tv.ui.look.Icon(Icons.moon, look.accent, size = 22.dp)
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = look.accent)) { append(label) }
            reason?.let { append(" · $it") }
        }, style = LocalStyles.current.reason, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Where a title of the household's services is, over its logo, as Mi lista's hero says it: the service's logo, "EN NETFLIX". */
@Composable
private fun ServiceLine(mark: ElsewhereMark, modifier: Modifier = Modifier) {
    Row(modifier.height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceMark(mark.logo, mark.serviceName)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.on_service, mark.serviceName).uppercase(), style = LocalStyles.current.eyebrow, maxLines = 1)
    }
}

/** A Top 10 title's place over its logo (docs/redesign: InicioTop10, .rankline): "N.º 2 de la semana". */
@Composable
private fun RankLine(rank: Int, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    Row(modifier.height(34.dp).drawBehind { glass(look, size.height / 2) }.padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.widthIn(min = 24.dp).height(24.dp).background(look.fill, CircleShape), contentAlignment = Alignment.Center) {
            Text(rank.toString(), style = styles.rankFigure, maxLines = 1)
        }
        Text(stringResource(R.string.top10_rank, rank), style = styles.rankLine, maxLines = 1)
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

/** How much of a title is watched: a bar and what is left (docs/redesign: InicioSeguir). */
@Composable
internal fun ProgressLine(progress: Float, remaining: Int?) {
    val look = LocalLook.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.width(300.dp).height(6.dp).drawBehind {
            val corner = CornerRadius(size.height / 2)
            drawRoundRect(look.line, cornerRadius = corner)
            drawRoundRect(look.accent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = corner)
        })
        remaining?.let { Text(stringResource(R.string.left, spokenMinutes(it)), style = LocalStyles.current.meta) }
    }
}

/**
 * How the pager draws the picks: whether the carousel moves on by itself (the pick's pill then fills over the
 * wait, read only where it is drawn), and the pick just left with the fill it had, as its pill shrinks.
 */
private class Pager(val filling: Boolean, val fill: () -> Float, val left: Int, val leftFill: Float)

/**
 * The top's controls (docs/redesign: Main): Ver ficha, which Left and Right move along the picks (Left
 * at the first opens the rail), and the pager. They fade away below the top, where the button cannot
 * take the focus (Up from the first row goes to the apps). Down goes by [onDown]: Compose's search never
 * found the column under the button, as the column's focus group (every scrolling list is one) fills the
 * screen and so starts above it (Compose 1.13, the TV, 8 December 2026).
 */
@Composable
private fun HeroControls(count: Int, pick: Int, top: Boolean, requester: FocusRequester, pager: Pager,
                         onFocused: () -> Unit, onDown: () -> Boolean, onPlay: () -> Unit, onStep: (Int) -> Unit,
                         trailer: TrailerAsk? = null, trailerButton: FocusRequester = remember { FocusRequester() },
                         onTrailer: () -> Unit = {}) {
    val look = LocalLook.current
    val shown by animateFloatAsState(if (top) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "controls")
    Box(Modifier.fillMaxWidth().height(HERO_H.dp).graphicsLayer {
        alpha = shown
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        // Ver ficha, and Ver tráiler after it, 18 apart as a page's buttons
        Row(Modifier.offset(x = SPOT_X.dp, y = 784.dp), horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically) {
        PillButton(stringResource(R.string.view_page), Icons.info, onPlay, Modifier
            .focusProperties { canFocus = top }
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { onStep(-1); true }
                    // Right goes to Ver tráiler beside it, then on to the next pick from there
                    Key.DirectionRight -> {
                        if (trailer == null || !runCatching { trailerButton.requestFocus() }.getOrDefault(false)) onStep(1)
                        true
                    }
                    Key.DirectionDown -> onDown()
                    else -> false
                }
            })
        if (trailer != null) {
            TrailerButton(trailer, Modifier
                .focusProperties { canFocus = top }
                .focusRequester(trailerButton)
                .onFocusChanged { if (it.isFocused) onFocused() }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            runCatching { requester.requestFocus() }
                            true
                        }
                        Key.DirectionRight -> { onStep(1); true }
                        Key.DirectionDown -> onDown()
                        else -> false
                    }
                }, onOpen = onTrailer)
        }
        // The carousel's dots beside the buttons, as Vesper Home's
        if (count > 1) GlassPill(Modifier.padding(start = 6.dp), height = 34) { PagerDots(count, pick, pager) }
        }
    }
}

/**
 * The pager's dots, drawn in one place so the pill keeps its width while one dot grows into the pick's pill and
 * the last one shrinks back (300 ms): the pick's pill a ring in the text's colour, its accent fill growing from
 * the left as the carousel waits (docs/redesign: .pager i.cur, drawn there at 58 %), whole when it does not move
 * by itself; the others dots at .35.
 */
@Composable
private fun PagerDots(count: Int, pick: Int, pager: Pager) {
    val look = LocalLook.current
    val widths = List(count) { index ->
        animateFloatAsState(if (index == pick) PILL else DOT, tween(300, easing = FastOutSlowInEasing), label = "dot")
    }
    Spacer(Modifier
        .width((count * DOT + (PILL - DOT) + (count - 1) * DOT_GAP).dp)
        .height(DOT.dp)
        // Its own layer: the fill redraws it every frame of the wait, and nothing else
        .graphicsLayer()
        .drawBehind {
            val unit = 1.dp.toPx()
            val height = size.height
            val corner = CornerRadius(height / 2)
            var x = 0f
            for (index in 0 until count) {
                val width = widths[index].value * unit
                val pill = ((widths[index].value - DOT) / (PILL - DOT)).coerceIn(0f, 1f)
                translate(left = x) {
                    if (pill < 1f) drawRoundRect(look.text.copy(alpha = .35f * (1f - pill)), size = Size(width, height),
                        cornerRadius = corner)
                    if (pill > 0f) {
                        val filled = when {
                            index == pick -> if (pager.filling) pager.fill() else 1f
                            index == pager.left -> pager.leftFill
                            else -> 0f
                        }.coerceIn(0f, 1f)
                        if (filled >= 1f) {
                            drawRoundRect(look.accent.copy(alpha = pill), size = Size(width, height), cornerRadius = corner)
                        } else if (filled > 0f) {
                            // A soft edge a pixel wide, so the fill's end glides rather than steps a pixel at a time
                            val edge = .5f * unit / width
                            val at = filled.coerceIn(edge, 1f - edge)
                            val tone = look.accent.copy(alpha = pill)
                            drawRoundRect(Brush.horizontalGradient(0f to tone, at - edge to tone, at + edge to Color.Transparent,
                                1f to Color.Transparent, startX = 0f, endX = width), size = Size(width, height), cornerRadius = corner)
                        }
                        val line = 1.5.dp.toPx()
                        drawRoundRect(look.text.copy(alpha = pill), topLeft = Offset(line / 2, line / 2),
                            size = Size(width - line, height - line), cornerRadius = CornerRadius((height - line) / 2),
                            style = Stroke(line))
                    }
                }
                x += width + DOT_GAP * unit
            }
        })
}

// ----- rows -------------------------------------------------------------------------------------------

@Composable
internal fun RowTitle(text: String, modifier: Modifier = Modifier, note: String? = null, spark: Boolean = false) {
    val styles = LocalStyles.current
    if (note == null && !spark) {
        Text(text, style = styles.rowTitle, maxLines = 1, modifier = modifier.padding(start = GUTTER.dp))
        return
    }
    // The name and its quiet note on one baseline (docs/redesign: .rt small, 14 px after it); an AI row's spark
    // before them in the accent (BuscarIA: 28 px, 12 px before the name)
    Row(modifier.padding(start = GUTTER.dp)) {
        if (spark) {
            com.vesper.tv.ui.look.Icon(Icons.spark, LocalLook.current.accent, modifier = Modifier.align(Alignment.CenterVertically))
            Spacer(Modifier.width(12.dp))
        }
        BasicText(text, style = styles.rowTitle, maxLines = 1, modifier = Modifier.alignByBaseline())
        if (note != null) {
            Spacer(Modifier.width(14.dp))
            BasicText(note, style = styles.rowNote, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

/**
 * Aplicaciones: the TV's apps, their banners at 320x180 (docs/redesign: Tus apps). No names under them: the
 * logos say which app each is, and the name took a line for nothing (the user, 8 December 2026).
 */
/**
 * Home pressed ([home], MainActivity's count of them): a row of Inicio back to its first card, once a press, as Netflix's
 * rows start at their first title; a row composed again later (scrolled out of Inicio and back) stays where it was left
 * since. Until 9 December 2026 only the apps went back, and Seguir viendo began at its second title after Home (the TV).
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppsRow(apps: List<AppTile>, pivot: BringIntoViewSpec, first: FocusRequester, focus: RowFocus, moving: String?, home: Int = 0,
                    onFocused: (Int) -> Unit, onLongClick: (Int, AppTile) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val rowState = rememberLazyListState()
    // Home: the row back to its first app, so Inicio's focus finds it composed
    HomeReset(home, rowState)
    val gap = CardShape.TILE.gap.dp
    Box(Modifier.fillMaxWidth().height(APPS_H.dp)) {
        RowTitle(stringResource(R.string.row_apps))
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (APPS_TO_TILES - LIFT_ROOM_TOP).dp)
                    .then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                    val lifted = moving == app.packageName
                    val into = remember { BringIntoViewRequester() }
                    // Carried past the row's edge, the app scrolls into view
                    if (lifted) LaunchedEffect(index) { runCatching { into.bringIntoView() } }
                    Box(Modifier.liftedItem().leavingFade(rowState, index, gap)) {
                        LiftCard(CardShape.TILE, onClick = { AppCatalog.launch(context, app.packageName) },
                            modifier = focus.card(index, apps.size)
                                .bringIntoViewRequester(into)
                                .then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                            onFocused = { onFocused(index) },
                            onLongClick = { onLongClick(index, app) },
                            overlay = {
                                if (lifted) Box(Modifier.matchParentSize().drawBehind {
                                    innerRing(look.accent, CardShape.TILE.radius.dp.toPx(), 3.dp.toPx())
                                })
                            },
                            art = { modifier ->
                                val banner = app.banner
                                if (banner != null) {
                                    Image(banner, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = modifier)
                                } else {
                                    // An app with no TV banner keeps its name, on the tile itself
                                    Box(modifier, contentAlignment = Alignment.Center) { Text(app.label, style = styles.pill) }
                                }
                            })
                    }
                }
            }
        }
    }
}

/**
 * A row of Jellyfin's titles: landscape cards with their captions, posters, or tiles (a library's, a genre's); Ahora en
 * directo's channels as Directo draws them ([live], what En directo keeps, at [now]), and the other parts' items as
 * landscape cards. Only Jellyfin's titles have a card's menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaRow(row: MediaRowData, pivot: BringIntoViewSpec, first: FocusRequester?, focus: RowFocus,
                     onFocused: (Int, Title) -> Unit, onClick: (Title) -> Unit, onLongClick: ((Title) -> Unit)? = null,
                     live: LiveNow? = null, now: Long = 0L, home: Int = 0) {
    Box(Modifier.fillMaxWidth().height(rowHeight(row).dp)) {
        RowTitle(row.title, note = row.note, spark = row.spark)
        val shape = row.shape.card()
        val livePrefix = stringResource(R.string.live_now_caption)
        // Top 10's focused card settles with its figure at the gutter, the poster 124 px after it
        val density = LocalDensity.current
        val spec = if (!row.ranked || pivot !is PivotSpec) pivot else remember(pivot, density) {
            PivotSpec(pivot.leadingPx + with(density) { RANK_CARD_X.dp.toPx() })
        }
        val rowState = rememberLazyListState()
        HomeReset(home, rowState)
        val gap = shape.gap.dp
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (titleToCards(row.shape) - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                itemsIndexed(row.titles, key = { _, title -> title.id }) { index, title ->
                    val modifier = focus.card(index, row.titles.size)
                        .then(if (index == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                    val leaving = Modifier.leavingFade(rowState, index, gap)
                    // A tile, a channel, another part's item or a video of YouTube's is no title of Jellyfin's: no card's
                    // menu; a service's card in Seguir viendo has its own (Seguir en, Ocultar de Seguir viendo)
                    val held = onLongClick?.takeIf { title.special == null || title.special is AppCard }?.let { menu -> { menu(title) } }
                    val channel = (title.special as? LiveMark)?.let { live?.channel(it.channel) }
                    when {
                        channel != null && live != null -> Column(Modifier.liftedItem().then(leaving)) {
                            val on = Schedule.now(live.guide[channel.key], now)
                            ChannelCard(channel, on, now, live.apps, modifier, { onFocused(index, title) }, { onClick(title) })
                            Spacer(Modifier.height(14.dp))
                            ChannelCaption(channel, on, now, live.apps, Modifier.zIndex(2f), prefix = livePrefix)
                        }
                        shape == CardShape.TILE -> Box(Modifier.liftedItem().then(leaving)) {
                            TileCard(title, modifier, { onFocused(index, title) }, { onClick(title) })
                        }
                        // An album's, a list's or a mix's cover, square and whole, its name and line under it
                        shape == CardShape.COVER -> Column(Modifier.liftedItem().then(leaving)) {
                            LiftCard(CardShape.COVER, onClick = { onClick(title) }, modifier = modifier,
                                onFocused = { onFocused(index, title) },
                                art = { Picture(title.art, CardShape.COVER.w, CardShape.COVER.h, it, plainCoverOf(title)) })
                            Spacer(Modifier.height(14.dp))
                            CoverCaption(title, Modifier.zIndex(2f))
                        }
                        shape == CardShape.LAND -> Column(Modifier.liftedItem().then(leaving)) {
                            LandCard(title, modifier, { onFocused(index, title) }, { onClick(title) }, mark = title.special == null,
                                onLongClick = held)
                            Spacer(Modifier.height(14.dp))
                            if (Tuning.on("captions")) Caption(title, Modifier.zIndex(2f))
                        }
                        row.ranked -> RankedCard(index + 1, title, modifier, { onFocused(index, title) }, { onClick(title) }, leaving,
                            onLongClick = held)
                        else -> LiftCard(CardShape.POSTER, onClick = { onClick(title) }, modifier = modifier.then(leaving),
                            onFocused = { onFocused(index, title) }, onLongClick = held,
                            art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                            overlay = {
                                val coming = title.coming
                                if (row.key == UPCOMING && coming != null) ComingChip(coming) else PosterChip(title)
                                ServiceCorner(title)
                                // Próximamente tells what comes next: a series the household is up to date on carries
                                // no tick there, as an episode is on its way
                                if (row.key != UPCOMING) SeenCorner(title)
                            })
                    }
                }
            }
        }
        row.caption?.let { caption ->
            val cardsH = shape.h
            RowCaption(caption, Modifier.padding(start = GUTTER.dp).offset(y = (titleToCards(row.shape) + cardsH + CAPTION_BELOW).dp))
        }
    }
}

/** A line under a row's cards (docs/redesign: InicioProximamente's .cap with the bell): "Te avisamos en Inicio…". */
@Composable
private fun RowCaption(text: String, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Row(modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.vesper.tv.ui.look.Icon(Icons.bell, look.meta, size = 22.dp)
        Text(text, style = LocalStyles.current.caption, maxLines = 1)
    }
}

/** When a followed series' next episode comes, low on its poster (InicioProximamente's .chip): "T2 · 16 ENE". */
@Composable
private fun BoxScope.ComingChip(coming: Coming) {
    ArtChip(comingChip(coming), Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp))
}

/** The chip's words: the season ("T3") or the episode ("T2 · E7"), then the day: hoy, mañana, 16 ene, 2027; a film's day alone. */
@Composable
private fun comingChip(coming: Coming): String {
    val numbers = when {
        coming.season <= 0 -> null
        coming.opensSeason -> stringResource(R.string.upcoming_chip_season, coming.season)
        else -> stringResource(R.string.season_episode, coming.season, coming.episode)
    }
    val months = stringArrayResource(R.array.months_short)
    val day = when (val spoken = Upcoming.spoken(coming.day, LocalDate.now().toEpochDay())) {
        ComingDay.Today -> stringResource(R.string.upcoming_today)
        ComingDay.Tomorrow -> stringResource(R.string.upcoming_tomorrow)
        is ComingDay.Weekday -> stringResource(R.string.upcoming_chip_date, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1])
        is ComingDay.Date -> stringResource(R.string.upcoming_chip_date, spoken.date.dayOfMonth, months[spoken.date.monthValue - 1])
        is ComingDay.Year -> spoken.year.toString()
        ComingDay.Unknown -> null
    }
    return listOfNotNull(numbers, day).joinToString(" · ")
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
private fun comingLine(coming: Coming): String {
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

/** A title of the household's services carries its service's logo top left (docs/redesign: InicioTop10, .slogo). */
@Composable
private fun ServiceCorner(title: Title) {
    title.elsewhere?.let { ServiceMark(it.logo, it.serviceName, Modifier.padding(start = 12.dp, top = 12.dp)) }
}

/**
 * A title watched carries the tick top left (docs/redesign: PeliculaFilas' Más como esta, .seen), as its page says it
 * ([Seen]); a poster here has no V there. Only a card watched adds the node.
 */
@Composable
private fun SeenCorner(title: Title) {
    if (Seen.of(title)) Spacer(Modifier.padding(start = 12.dp, top = 12.dp).size(32.dp).drawBehind { seenMark(Offset.Zero) })
}

/** A series' Nuevo episodio or Nueva temporada, low on its poster. */
@Composable
private fun BoxScope.PosterChip(title: Title) {
    Freshness.series[title.id]?.let {
        FreshChip(it, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp))
    }
}

/** Top 10's item (docs/redesign: .rank, 364 wide): the place in large figures, the poster over their right side. */
private const val RANK_W = 364
private const val RANK_CARD_X = 124
/** The figures' line box ends this far under the poster's foot (.rank .num: bottom -24px). */
private const val RANK_BELOW = 24

/** Inter at 820 and 300 px, the figures pressed together (.rank .num: letter-spacing -.08em). */
private val RankStyle = TextStyle(
    fontFamily = Fonts.family(800), fontWeight = FontWeight(800), fontSize = 300.sp, lineHeight = 300.sp,
    letterSpacing = (-0.08).em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

@Composable
private fun RankedCard(rank: Int, title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                       leaving: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    Box(Modifier.liftedItem().then(leaving).width(RANK_W.dp).height(CardShape.POSTER.h.dp)) {
        RankFigure(rank)
        Box(Modifier.padding(start = RANK_CARD_X.dp)) {
            LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
                art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                overlay = {
                    PosterChip(title)
                    ServiceCorner(title)
                    SeenCorner(title)
                })
        }
    }
}

/**
 * A place in Top 10 as the board draws it: hollow figures, a white fading down from .42 to .04 inside a
 * 2 px outline at .55 (in Claro the page's near black at .30 to .03 and .45). Laid out once per place.
 *
 * Inter is a variable font, and its figures are made of contours that overlap (the 4's stem runs through its
 * bar): a stroke drew each one whole, lines across the inside, and its inner half lay over the fill, a darker
 * second edge (the user, Claro, 9 December 2026: "sus bordes se ven raros y mal y pixelados"). So the outline is
 * stroked twice as wide and the body cut out of it, which leaves 2 px outside the figure's true edge only, and
 * the fill goes in after; in a layer of its own, drawn once and kept while the row glides.
 *
 * The layer cuts whatever lies outside it, and Android puts half the letter spacing (-.08 em) before the first
 * figure as well, so a figure starts up to 12 px left of its place: the layer made the size of the place cut the 5's
 * and the 6's left sides straight (the TV, 9 December 2026: "salen cortados"). So it reaches [RANK_ROOM] past the
 * place on every side.
 */
@Composable
private fun RankFigure(rank: Int) {
    val look = LocalLook.current
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val figure = remember(rank, measurer) { measurer.measure(rank.toString(), RankStyle) }
    val ink = if (look.light) RANK_INK_LIGHT else Color.White
    val fill = remember(look.light) {
        Brush.verticalGradient(listOf(ink.copy(alpha = if (look.light) .30f else .42f), ink.copy(alpha = if (look.light) .03f else .04f)))
    }
    val edge = ink.copy(alpha = if (look.light) .45f else .55f)
    Spacer(Modifier.fillMaxSize()
        .layout { measurable, constraints ->
            val room = RANK_ROOM.dp.roundToPx()
            val grown = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * room, constraints.maxHeight + 2 * room))
            layout(constraints.maxWidth, constraints.maxHeight) { grown.place(-room, -room) }
        }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawBehind {
            val room = RANK_ROOM.dp.toPx()
            val at = Offset(room, size.height - room + RANK_BELOW.dp.toPx() - figure.size.height)
            // The layout's paint keeps the last draw's style: without Fill named, every frame after the first drew the
            // body as a stroke too, and a figure lost its glass once its card had taken the focus (the TV, 8 December 2026)
            drawText(figure, color = edge, topLeft = at, drawStyle = Stroke(2 * RANK_EDGE.dp.toPx()))
            drawText(figure, color = Color.Black, topLeft = at, drawStyle = Fill, blendMode = BlendMode.DstOut)
            drawText(figure, brush = fill, topLeft = at, drawStyle = Fill)
        })
}

/** The figures' outline, all of it outside their edge. */
private const val RANK_EDGE = 2

/** How far the figures' layer reaches past their place on each side: the letter spacing's 12 px and the outline. */
private const val RANK_ROOM = 24

/** Claro's figures: the page's text, rgb(17,19,24) (.claro .rank .num). */
private val RANK_INK_LIGHT = Color(0xFF111318)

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
 * Under a cover of Seguir escuchando: its name, and its line ("Álbum • Laria • 2025", "Lista • 40 canciones"), as under
 * any card (Styles.cardName and cardLine).
 */
@Composable
private fun CoverCaption(title: Title, modifier: Modifier = Modifier) {
    val styles = LocalStyles.current
    Column(modifier.width(CardShape.COVER.w.dp)) {
        BasicText(title.name, style = styles.cardName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        (title.special as? ShelfMark)?.subtitle?.let {
            BasicText(it, style = styles.cardLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Under a landscape card: where the household is ("T1 · E4 · quedan 23 min", "Siguiente · T3 · E1"). */
@Composable
private fun Caption(title: Title, modifier: Modifier = Modifier) {
    val styles = LocalStyles.current
    // Another part of Vesper's item: its own line (a song's artist, a game's console)
    (title.special as? ShelfMark)?.let { mark ->
        BasicText(mark.subtitle.orEmpty(), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = modifier.width(CardShape.LAND.w.dp))
        return
    }
    // A video of YouTube's: its channel and its length
    (title.special as? VideoMark)?.let { mark ->
        BasicText(videoLine(mark), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = modifier.width(CardShape.LAND.w.dp))
        return
    }
    val episode = if (title.season != null && title.episode != null)
        stringResource(R.string.season_episode, title.season, title.episode) else null
    val left = title.remainingMinutes?.let { stringResource(R.string.left, spokenMinutes(it)) }
    // A service's card naming no episode says whose it is (Kodyfin's «Netflix · quedan 1 h 5 min»)
    val service = (title.special as? AppCard)?.serviceName
    val text = buildAnnotatedString {
        val strong = SpanStyle(color = styles.captionStrong.color, fontWeight = styles.captionStrong.fontWeight,
            fontFamily = styles.captionStrong.fontFamily)
        when {
            title.nextUp && episode != null -> append(stringResource(R.string.next_episode, episode))
            episode != null -> {
                append(episode)
                if (left != null) {
                    append(" · ")
                    withStyle(strong) { append(left) }
                }
            }
            service != null -> {
                append(service)
                if (left != null) {
                    append(" · ")
                    withStyle(strong) { append(left) }
                }
            }
            left != null -> withStyle(strong) { append(left.replaceFirstChar { it.uppercase() }) }
            else -> title.year?.let { append(it.toString()) }
        }
    }
    BasicText(text, style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.width(CardShape.LAND.w.dp))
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
 * The time at the top right, 24-hour, moving once a minute, and before it the sky and the temperature
 * while a recent forecast is kept (docs/redesign: .clock and .wx; WeatherKeeper asks for it), on the glass capsule that
 * holds what sits beside them ([TopCapsule]: the music that plays where [music], Sonando ahora's own leaving it out;
 * [lead], Juegos' pad).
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
    val look = LocalLook.current
    val styles = LocalStyles.current
    // Read as the minute changes: a forecast too old goes, and the moon comes at sunset
    val epoch = System.currentTimeMillis() / 1000
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch)
    TopCapsule(modifier, music, lead, ask, quick) {
        if (sky != null) {
            com.vesper.tv.ui.look.Icon(skyIcon(sky, epoch), look.body, size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Text(Weather.degrees(sky.temperature), style = styles.clock.copy(fontWeight = FontWeight(520), color = look.body))
            Spacer(Modifier.width(22.dp))
        }
        Text("%02d:%02d".format(now.hour, now.minute), style = styles.clock)
    }
}

private fun skyIcon(sky: Sky, now: Long): ImageVector = when (Weather.kindOf(sky.code)) {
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

/** While an app moves along the row (Mover, from its menu): where it is and the keys, at the top as the notice. */
@Composable
private fun BoxScope.MovingLine(text: String?) {
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, tween(240), label = "moving")
    LaunchedEffect(text) { if (text != null) shown = text }
    val line = (text ?: shown)?.takeIf { text != null || alpha > 0f } ?: return
    GlassPill(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        Text(line, style = LocalStyles.current.notice, maxLines = 1)
    }
}

/** A line at the top that goes by itself after a moment. */
@Composable
internal fun BoxScope.Notice(text: String?, onGone: () -> Unit, holdMs: Long = NOTICE_HOLD_MS) {
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, tween(240), label = "notice")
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
 */
@Composable
fun HeroBackdrop(url: String?, standIn: String? = null) {
    if (!Tuning.on("modulate")) return CrossfadeBackdrop(url)
    val context = LocalPlatformContext.current
    var under by remember { mutableStateOf<HeroLayer?>(null) }
    var over by remember { mutableStateOf<HeroLayer?>(null) }
    val fade = remember { Animatable(1f) }
    val frost = LocalFrost.current
    LaunchedEffect(url, standIn) {
        val loading = async { heroPicture(context, url, standIn) }
        // The glass's frost, from a small copy of the same picture in Coil's cache
        val frosting = async { if (frost != null && url != null) Frost.of(context, url) else null }
        // A fade the last change left halfway ends while the next picture loads, never cut
        if (fade.value < 1f) {
            fade.animateTo(1f, tween(((1f - fade.value) * 300).toInt()))
            under = null
        }
        val next = loading.await()
        // Nothing to tell and nothing on show: the page's ground stays
        if (next == null && over == null) return@LaunchedEffect
        // The frost follows the picture: a wash's from its own few soft pixels
        val nextFrost = if (next?.wash == true) Frost.of(next.picture) else frosting.await()
        launch { frost?.show(nextFrost, next?.takeIf { !it.wash }?.picture) }
        fade.snapTo(0f)
        under = over
        over = next
        fade.animateTo(1f, tween(300))
        under = null
    }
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
            Image(layer.picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = alphaOf(layer)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        over?.let { layer ->
            Image(layer.picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = alphaOf(layer)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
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
