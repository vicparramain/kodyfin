package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.player.CatchUpScreen
import com.vesper.tv.player.PANEL_MS
import com.vesper.tv.player.SOFT
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.episodeId
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Roles
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Season
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.Saga
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.marathon.PlanReads
import com.vesper.tv.marathon.ServerPlanReads
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.liftFill
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.trailer.TrailerButton
import com.vesper.tv.trailer.TrailerRef
import com.vesper.tv.trailer.pageTrailers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.UUID
import com.vesper.tv.jellyfin.Row as MediaRowData

// A page's places, in board pixels (docs/redesign: Pelicula, PeliculaFilas, Serie)
/** Where the rows begin under the head: Pelicula's Reparto at 704, Serie's at 836. */
private const val FILM_HEAD = 704
private const val SERIES_HEAD = 836
/** Where the first row's title settles once the rows have the focus (PeliculaFilas: 130). */
private const val ROWS_TITLE = 130
/** How far the backdrop rises meanwhile (PeliculaFilas: its top at -460). */
private const val BACKDROP_RISE = 460
/** The backdrop's height, which its scrims match (Baked.pageScrims: Pelicula 900, Serie 860). */
private const val FILM_BACKDROP = 900
private const val SERIES_BACKDROP = 860
/**
 * Reparto's round photos at the standard size (CardShape.PERSON, 180: the boards' 150 read too small on the TV), and the
 * row from its title to the next one's: room for a focused photo's lift, the photo, the name and the part, the gap.
 */
private val PHOTO = CardShape.PERSON.w
private val CAST_TO_PHOTOS = CardShape.PERSON.titleToCards
private val CAST_ROW_H = CAST_TO_PHOTOS + PHOTO + 14 + 24 + 24 + 44
/**
 * La saga from its title to the next row's (PeliculaFilas: cards 50 under the title, the captions, the next row): its cards
 * as far under the title as Inicio's, so a focused one at full lift stays clear of it.
 */
private val SAGA_TO_CARDS = CardShape.LAND.titleToCards
private val SAGA_ROW_H = SAGA_TO_CARDS + CardShape.LAND.h + 12 + 24 + 28
/** The gaps between a row's cards: episodes, La saga's films, Reparto's photos (CardShape). */
private val EPISODE_GAP = CardShape.LAND.gap
private val SAGA_GAP = CardShape.LAND.gap
private val CAST_GAP = CardShape.PERSON.gap
private const val MOVE_MS = 280
/** Where a series' episodes' stills start (EpisodeRow). */
private const val EPISODES_TOP = 536
/** A row's cards run from the gutter to 96 short of the right edge: the loading mark centres in that width. */
internal const val ROW_SPAN = 1920 - GUTTER - 96

/**
 * A title's page, over Inicio (docs/redesign: Pelicula, PeliculaFilas, Serie). It draws at once what
 * the card that opened it knew (backdrop, logo, facts, plot, the first button), then the rest as
 * Jellyfin answers: credits, Reparto, Más como esta and, for a series, its seasons and episodes.
 * [refresh] loads it again (after the player).
 */
@Composable
fun FichaScreen(start: Title, refresh: Int, onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit,
                onPerson: (Person, Title) -> Unit, onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var ficha by remember(start.id) { mutableStateOf<Ficha?>(null) }
    // Jellyfin is asked for the page: until its first answer the loading mark shows where the rest will come
    var asking by remember(start.id) { mutableStateOf(false) }
    val marks = rememberPageMarks(start.id, start.kind == Kind.SERIES, ficha, elsewhere = start.elsewhere != null)
    // Read again after the player, after a series' or a season's watched mark (PageMarks.changed), and once a card's
    // menu marked one of its titles (an episode, a film of its saga: Marked.landed)
    val landed = Marked.landed
    LaunchedEffect(start.id, refresh, marks.changed, landed) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        asking = true
        runCatching { withContext(Dispatchers.IO) { server.ficha(start.id) } }
            .onSuccess {
                ficha = it
                Out.i("ficha: ${it.title.kind}, ${it.cast.size} people, ${it.similar.size} like it, " +
                    "${it.saga?.titles?.size ?: 0} in its saga, ${it.seasons.size} seasons in ${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure { if (it !is CancellationException) Out.failure("ficha: Jellyfin failed", it) }
        // A newer read took over when this one was cancelled: it says when it is done
        if (isActive) asking = false
    }
    // Plan de maratón's reads: Jellyfin's episodes, and what comes next from Próximamente's list or TMDb
    val planReads = remember { ServerPlanReads(context) }
    FichaContent(start, ficha, marks, onPlay, onOpen, onPerson, onPlace, onHome, onBack, loading = asking && ficha == null,
        planReads = planReads)
}

/**
 * Where the page's focus was, to give it back as the page shows again (the player closed, a page over it
 * went back): its first button, the season tabs, the season's episodes or a row's card.
 */
@Stable
private class PageFocus {
    val button = FocusRequester()
    /** In the head: 0 its buttons, 1 the season tabs, 2 the episodes. */
    var headPart by mutableIntStateOf(0)
    /** The tabs' and the shown season's, set as the series' head composes them. */
    var tabs: RowFocus? = null
    var episodes: RowFocus? = null
    val cast = RowFocus()
    val saga = RowFocus()
    val similar = RowFocus()
    /** Ver tráiler, and whether the focus goes back to it as the trailer over the page closes. */
    val trailer = FocusRequester()
    var trailerBack = false
    /** Elegir versión, which its versions give the focus back to as they close. */
    val version = FocusRequester()
    /** The plot, when it is cut and takes the focus (Leer más): its text over the page gives the focus back to it. */
    val plot = FocusRequester()
}

/**
 * The page; [loading] while Jellyfin's first answer for it has not come (the loading mark where the rest will); a series'
 * Plan de maratón with [planReads] (MarathonPage).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FichaContent(start: Title, ficha: Ficha?, marks: PageMarks, onPlay: (UUID, Int) -> Unit, onOpen: (Title) -> Unit,
                         onPerson: (Person, Title) -> Unit, onPlace: (Place) -> Boolean, onHome: () -> Unit,
                         onBack: () -> Unit, episodes: Map<UUID, List<Episode>> = emptyMap(), loading: Boolean = false,
                         planReads: PlanReads? = null) {
    val look = LocalLook.current
    val density = LocalDensity.current
    val scale = density.density
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    val title = ficha?.title ?: start
    val series = title.kind == Kind.SERIES
    val head = if (series) SERIES_HEAD else FILM_HEAD
    val listState = rememberLazyListState()
    val focus = remember { PageFocus() }
    /** -1 while the head has the focus, else the row under it that has it. */
    var focusedRow by remember { mutableIntStateOf(-1) }
    var railOpen by remember { mutableStateOf(false) }
    val rowsShown by animateFloatAsState(if (focusedRow >= 0) 1f else 0f, tween(MOVE_MS, easing = FastOutSlowInEasing),
        label = "rows")
    val scrims = remember(look, scale, series) { Baked.pageScrims(look, scale, series) }
    // Ponme al día over the page (PonmeAlDia), with a Gemini key: the page fades under it, its button keeps
    // the focus to come back to
    val context = LocalContext.current
    val recapsOn = remember { VesperApp.of(context).recaps.key() != null }
    var catchingUp by remember(start.id) { mutableStateOf(false) }
    val catchUpButton = remember { FocusRequester() }
    val catchUpFirst = remember { FocusRequester() }
    // Leer más: the whole plot over the page (PlotScreen) as Ponme al día's text is, the plot keeping the focus to come back to
    var reading by remember(start.id) { mutableStateOf(false) }
    val readFirst = remember { FocusRequester() }
    var readBack by remember { mutableStateOf(false) }
    LaunchedEffect(readBack) {
        if (!readBack) return@LaunchedEffect
        awaitFrame()
        runCatching { focus.plot.requestFocus() }
        readBack = false
    }
    fun closeReading() {
        reading = false
        readBack = true
    }
    val recapShown by animateFloatAsState(if (catchingUp || reading) 1f else 0f, tween(PANEL_MS, easing = SOFT), label = "recap")
    var catchUpBack by remember { mutableStateOf(false) }
    LaunchedEffect(catchUpBack) {
        if (!catchUpBack) return@LaunchedEffect
        awaitFrame()
        runCatching { catchUpButton.requestFocus() }
        catchUpBack = false
    }
    fun closeCatchUp() {
        catchingUp = false
        catchUpBack = true
    }
    // Plan de maratón (a series): its round calendar before the marks, its dialogs over the page
    // Próximamente's line (Kodyfin's): a series the household follows says when its next episode comes, as the day's list holds it
    val coming by produceState<Coming?>(null, title.id, series) {
        value = if (!series) null else withContext(Dispatchers.IO) {
            DailyKeeper.upcoming(context)?.series?.firstOrNull { it.first == title.id }?.second
        }
    }
    val marathon = rememberMarathonPage(title, ficha, planReads)
    val planButton: (@Composable () -> Unit)? = marathon?.takeIf { it.shows(ficha) }?.let { page ->
        { MarathonButton(page, Modifier.onFocusChanged { if (it.hasFocus) focus.headPart = 0 }.underTray(marks)) }
    }
    val resumable = title.progress != null && title.resumeSeconds > 0
    val onCatchUp: (() -> Unit)? = if (!recapsOn) null else if (series) {
        if (ficha?.seasons.orEmpty().any { it.watched > 0 } || ficha?.next?.progress != null) ({ catchingUp = true }) else null
    } else if (resumable) ({ catchingUp = true }) else null
    val topShade = remember(look, scale) { Baked.pageTopShade(look, scale) }
    val pivot = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val menus = LocalCardMenus.current
    val menuScope = rememberCoroutineScope()
    /** What the cards' menus do here: a title's page over this one, the player, a service's app. */
    val actions = remember(onOpen, onPlay) {
        CardActions(open = onOpen, play = onPlay, outside = { mark, name -> openOnService(context, menuScope, mark, name) })
    }

    val cast = ficha?.cast.orEmpty()
    val saga = ficha?.saga
    val similar = ficha?.similar.orEmpty()
    val rowHeights = buildList {
        if (cast.isNotEmpty()) add(CAST_ROW_H)
        if (saga != null) add(SAGA_ROW_H)
        if (similar.isNotEmpty()) add(rowHeight(RowShape.POSTER))
    }

    // The page moves only here: the head at the top, or the rows with the first one's title at 130 and the
    // focused one whole on the screen
    LaunchedEffect(focusedRow, rowHeights.size) {
        val target = if (focusedRow < 0) 0 else {
            val base = head - ROWS_TITLE
            maxOf(base, head + rowHeights.take(focusedRow + 1).sum() - 1080)
        }
        val heights = listOf(head) + rowHeights
        val delta = with(density) {
            val now = heights.take(listState.firstVisibleItemIndex).sum().dp.toPx() + listState.firstVisibleItemScrollOffset
            target.dp.toPx() - now
        }
        if (delta != 0f) listState.animateScrollBy(delta, tween(MOVE_MS, easing = FastOutSlowInEasing))
    }
    // Ver tráiler: the title's trailers, found once the page has read it and rested (TrailerKeeper), the button at the
    // row's end so nothing before it moves as it comes
    var trailers by remember(start.id) { mutableStateOf<List<TrailerRef>?>(null) }
    val trailerAsk = ficha?.let { TrailerAsk.of(it.title, it.trailers, trailers) }
    LaunchedEffect(ficha?.title?.id) {
        val page = ficha ?: return@LaunchedEffect
        trailers = runCatching { pageTrailers(context, TrailerAsk.of(page.title, page.trailers)) }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
    }
    val trailerButton: (@Composable () -> Unit)? = trailerAsk?.takeIf { !trailers.isNullOrEmpty() }?.let { ask ->
        {
            TrailerButton(ask, Modifier.focusRequester(focus.trailer).onFocusChanged { if (it.hasFocus) focus.headPart = 0 }
                .underTray(marks), onOpen = { focus.trailerBack = true })
        }
    }
    // Elegir versión (a film in several copies, Copies): its versions over the page as a card's menu shows them, a pick
    // played as the page's own buttons play, from where any copy was left (Reanudar) or from the start
    val onVersions: (() -> Unit)? = ficha?.copies?.takeIf { !series && it.size > 1 }?.let { copies ->
        {
            menus.versions(context, title, copies, resumable, onPlay,
                focusBack = { runCatching { focus.version.requestFocus() } })
        }
    }

    /** The focus back where it was, the first button failing all else. */
    fun focusBack() {
        if (focus.trailerBack) {
            focus.trailerBack = false
            if (runCatching { focus.trailer.requestFocus() }.getOrDefault(false)) return
        }
        if (focusedRow >= 0) {
            val rows = listOfNotNull(focus.cast.takeIf { cast.isNotEmpty() }, focus.saga.takeIf { saga != null },
                focus.similar.takeIf { similar.isNotEmpty() })
            if (rows.getOrNull(focusedRow)?.restore() == true) return
        } else {
            val restored = when (focus.headPart) {
                1 -> focus.tabs?.restore() == true
                2 -> focus.episodes?.restore() == true
                else -> false
            }
            if (restored) return
        }
        runCatching { focus.button.requestFocus() }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focus.button.requestFocus() }
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) { wasCovered = true; return@LaunchedEffect }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        focusBack()
    }

    Box(Modifier
        .fillMaxSize()
        // Covered (by the player or another page), nothing of it draws, its ground included
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            // Plan de maratón's dialog takes the keys while it shows, Back included
            if (marathon?.dialog != null) return@onPreviewKeyEvent false
            // Valorar's tray, or a series' Marcar como vista's, takes the keys while it shows (PageMarks.key)
            if (marks.key(event)) return@onPreviewKeyEvent true
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            // Ponme al día takes the keys while it shows: Back closes it, back on its button
            if (catchingUp) {
                if (event.key == Key.Back) closeCatchUp()
                return@onPreviewKeyEvent event.key == Key.Back
            }
            // Leer más's text too: Back closes it, back on the plot; Up and Down go on to it, which moves a long text
            if (reading) {
                if (event.key == Key.Back) closeReading()
                return@onPreviewKeyEvent event.key == Key.Back
            }
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                // Left with nothing further left opens the rail, from any row's first item or the first button
                Key.DirectionLeft -> {
                    if (!focusManager.moveFocus(FocusDirection.Left)) railOpen = true
                    true
                }
                else -> false
            }
        }
    ) {
        // The picture as tall as its scrims say (Serie 860, Pelicula 900) and the scrims 4 px past it, so its bottom
        // edge always lies under their ground: until 8 December 2026 a series' picture went on to 900, past its
        // scrims' end at 864, a band of bare picture between the episodes and Reparto (the user: "un glitch enorme").
        // As the rows rise, only the picture dims: faded together, the scrims let its edges through.
        val backdropHeight = if (series) SERIES_BACKDROP else FILM_BACKDROP
        Box(Modifier.fillMaxWidth().height((backdropHeight + 4).dp).graphicsLayer {
            translationY = -BACKDROP_RISE.dp.toPx() * rowsShown
        }) {
            Box(Modifier.fillMaxWidth().height(backdropHeight.dp).graphicsLayer {
                alpha = 1f - .15f * rowsShown
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) {
                HeroBackdrop(title.backdrop, standIn = title.art)
            }
            Image(scrims, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((backdropHeight + 4).dp))
        }
        Image(topShade, contentDescription = null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxWidth().height(520.dp).graphicsLayer {
                alpha = rowsShown
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        // A film's rows come under its head: the loading mark there until they do, under them as they come (a series'
        // waits in its episodes' place)
        if (!series) {
            LoadingMark(loading && !catchingUp && !reading,
                Modifier.offset(GUTTER.dp, FILM_HEAD.dp).size(ROW_SPAN.dp, (1080 - FILM_HEAD).dp))
        }

        CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
            LazyColumn(state = listState, userScrollEnabled = false,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 1f - recapShown }) {
                item(key = "head") {
                    Box(Modifier.onFocusChanged { if (it.hasFocus) focusedRow = -1 }) {
                        Faded(shown = focusedRow < 0) {
                            if (series) SeriesHead(title, ficha, focus, onPlay, pivot, onCatchUp, catchUpButton, marks, episodes,
                                loading = loading, coming = coming,
                                onEpisodeMenu = { episode ->
                                    menus.title(context, episodeTitle(title, episode), MenuAt.SERIES_PAGE, actions,
                                        focusBack = { focusBack() })
                                }, trailer = trailerButton, plan = planButton, onRead = { reading = true })
                            else FilmHead(title, ficha, focus.button, onPlay, onCatchUp, catchUpButton, marks, trailerButton,
                                onVersions, focus.version, onRead = { reading = true }, plotFocus = focus.plot)
                        }
                    }
                }
                var index = 0
                if (cast.isNotEmpty()) {
                    val row = index++
                    item(key = "cast") {
                        CastRow(cast, pivot, focus.cast, onFocused = { focusedRow = row },
                            onClick = { person -> onPerson(person, ficha?.title ?: start) })
                    }
                }
                if (saga != null) {
                    val row = index++
                    item(key = "saga") {
                        // OK on the page's own film goes back to its buttons
                        SagaRow(saga, pivot, focus.saga, onFocused = { focusedRow = row },
                            onHere = { runCatching { focus.button.requestFocus() } }, onOpen = onOpen,
                            onMenu = { film -> menus.title(context, film, MenuAt.ROW, actions, focusBack = { focusBack() }) })
                    }
                }
                if (similar.isNotEmpty()) {
                    val row = index++
                    item(key = "similar") {
                        MediaRow(MediaRowData("similar", stringResource(R.string.row_similar), RowShape.POSTER, similar),
                            pivot, null, focus.similar, onFocused = { _, _ -> focusedRow = row }, onClick = { onOpen(it) },
                            onLongClick = { like -> menus.title(context, like, MenuAt.ROW, actions, focusBack = { focusBack() }) })
                    }
                }
                item(key = "end") { Spacer(Modifier.height(640.dp)) }
            }
        }

        CompactHeader(title, ficha, Modifier.graphicsLayer {
            alpha = rowsShown
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp).graphicsLayer { alpha = 1f - recapShown })
        MarkNote(marks)
        marathon?.let { MarathonDialogs(it, onLost = { runCatching { focus.button.requestFocus() } }) }
        AnimatedVisibility(catchingUp, enter = fadeIn(tween(PANEL_MS, easing = SOFT)), exit = fadeOut(tween(220))) {
            // A film goes on from the copy it was left in (Copies): Ponme al día reads that one
            CatchUpScreen(if (series) title else ficha?.resumedFrom?.let { title.copy(id = it) } ?: title, film = !series,
                first = catchUpFirst,
                onResume = {
                    catchingUp = false
                    if (series) ficha?.next?.let { onPlay(it.id, it.resumeSeconds) }
                    else onPlay(title.id, title.resumeSeconds)
                },
                onClose = { closeCatchUp() })
        }
        AnimatedVisibility(reading, enter = fadeIn(tween(PANEL_MS, easing = SOFT)), exit = fadeOut(tween(220))) {
            PlotScreen(title, title.overview.orEmpty(), first = readFirst, onClose = { closeReading() })
        }
        Rail(LocalPlace.current, railOpen,
            onPick = { place ->
                railOpen = false
                if (place == Place.HOME) onHome() else if (!onPlace(place)) focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

// ----- the head ---------------------------------------------------------------------------------------

/**
 * A film's head (docs/redesign: Pelicula): kind, logo, facts, plot, credits, progress, buttons, when it was begun. Elegir
 * versión ([onVersions]) comes with the page's marks, before them, so neither moves the other.
 */
@Composable
private fun FilmHead(title: Title, ficha: Ficha?, firstButton: FocusRequester, onPlay: (UUID, Int) -> Unit,
                     onCatchUp: (() -> Unit)?, catchUpButton: FocusRequester, marks: PageMarks,
                     trailer: (@Composable () -> Unit)? = null, onVersions: (() -> Unit)? = null,
                     versionButton: FocusRequester = remember { FocusRequester() }, onRead: () -> Unit = {},
                     plotFocus: FocusRequester = remember { FocusRequester() }) {
    val styles = LocalStyles.current
    val resumable = title.progress != null && title.resumeSeconds > 0
    Box(Modifier.fillMaxWidth().height(FILM_HEAD.dp)) {
        Eyebrow(stringResource(R.string.eyebrow_movie), Modifier.offset(GUTTER.dp, 112.dp))
        PageLogo(title.logo, title.name, 600, 130, Modifier.offset(GUTTER.dp, 146.dp))
        Box(Modifier.offset(GUTTER.dp, 300.dp)) { HeroFacts(title) }
        // Cut, it ends in "… Leer más" and takes the focus, Up from the buttons (PlotPanel)
        title.overview?.let {
            PagePlot(it, styles.body, maxLines = 3, width = 760.dp, onRead = onRead, requester = plotFocus, down = firstButton,
                modifier = Modifier.offset(GUTTER.dp, 344.dp))
        }
        ficha?.let { Credits(it, Modifier.offset(GUTTER.dp, 462.dp)) }
        if (resumable) title.progress?.let { Box(Modifier.offset(GUTTER.dp, 512.dp)) { ProgressLine(it, title.remainingMinutes) } }
        // Over what lies under it, for Valorar's tray (PageMarks)
        Row(Modifier.offset(GUTTER.dp, 556.dp).zIndex(1f), horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PillButton(stringResource(if (resumable) R.string.resume else R.string.play), Icons.play,
                onClick = { onPlay(title.id, if (resumable) title.resumeSeconds else 0) },
                modifier = Modifier.focusRequester(firstButton).underTray(marks))
            if (resumable) {
                PillButton(stringResource(R.string.restart), Icons.restart, onClick = { onPlay(title.id, 0) }, round = true,
                    modifier = Modifier.underTray(marks))
            }
            if (onCatchUp != null) {
                PillButton(stringResource(R.string.catch_up), Icons.spark, onClick = onCatchUp,
                    modifier = Modifier.focusRequester(catchUpButton).underTray(marks), iconColor = LocalLook.current.accent)
            }
            if (onVersions != null) {
                FadedIn {
                    PillButton(stringResource(R.string.version_choose), Icons.layers, onClick = onVersions,
                        modifier = Modifier.focusRequester(versionButton).underTray(marks))
                }
            }
            MarkButtons(marks, season = null)
            trailer?.let { FadedIn(it) }
        }
        // "Lo empezaste el sábado · Ponme al día te cuenta hasta el minuto 94, sin destripes" (Pelicula)
        val hint = if (onCatchUp != null) stringResource(R.string.catch_up_hint, title.resumeSeconds / 60) else null
        if (resumable) ficha?.lastPlayed?.let { StartedLine(it, hint, Modifier.offset(GUTTER.dp, 636.dp)) }
    }
}

/**
 * A series' head (docs/redesign: Serie): kind and seasons, logo, facts, plot, the button that goes on
 * with it, the seasons as tabs and the season's episodes, the next one first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesHead(title: Title, ficha: Ficha?, focus: PageFocus, onPlay: (UUID, Int) -> Unit,
                       pivot: BringIntoViewSpec, onCatchUp: (() -> Unit)?, catchUpButton: FocusRequester, marks: PageMarks,
                       known: Map<UUID, List<Episode>> = emptyMap(), loading: Boolean = false,
                       onEpisodeMenu: (Episode) -> Unit = {}, trailer: (@Composable () -> Unit)? = null,
                       plan: (@Composable () -> Unit)? = null, onRead: () -> Unit = {}, coming: Coming? = null) {
    val styles = LocalStyles.current
    val context = LocalContext.current
    val seasons = ficha?.seasons.orEmpty()
    val next = ficha?.next
    val firstSeason = remember(ficha?.title?.id, seasons.size) { seasons.indexOfFirst { it.number == next?.season }.coerceAtLeast(0) }
    var season by remember(ficha?.title?.id, seasons.size) { mutableIntStateOf(firstSeason) }
    val tabsFocus = remember(ficha?.title?.id, seasons.size) { RowFocus(firstSeason) }
    focus.tabs = tabsFocus
    val episodeFocus = remember(title.id) { HashMap<UUID, RowFocus>() }
    val episodes = remember(title.id) { mutableStateMapOf<UUID, List<Episode>>().apply { putAll(known) } }
    /** The page each season's episodes were read for: a page read again after the player reads them again. */
    val readFor = remember(title.id) { HashMap<UUID, Ficha>() }
    val shownSeason = seasons.getOrNull(season)
    // A season's episodes asked for: the loading mark in their place until they come
    var askingEpisodes by remember(title.id) { mutableStateOf(false) }
    LaunchedEffect(shownSeason?.id, ficha) {
        val wanted = shownSeason ?: return@LaunchedEffect
        val page = ficha ?: return@LaunchedEffect
        if (episodes.containsKey(wanted.id) && readFor[wanted.id] === page) return@LaunchedEffect
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        askingEpisodes = true
        runCatching { withContext(Dispatchers.IO) { server.episodes(title.id, wanted.id) } }
            .onSuccess {
                episodes[wanted.id] = it
                readFor[wanted.id] = page
            }
            .onFailure { if (it !is CancellationException) Out.failure("ficha: episodes failed", it) }
        if (isActive) askingEpisodes = false
    }
    val count = title.seasons ?: seasons.size.takeIf { it > 0 }
    Box(Modifier.fillMaxWidth().height(SERIES_HEAD.dp)) {
        Eyebrow(if (count != null) stringResource(R.string.eyebrow_series, pluralSeasons(count))
            else stringResource(R.string.kind_series), Modifier.offset(GUTTER.dp, 92.dp))
        PageLogo(title.logo, title.name, 520, 96, Modifier.offset(GUTTER.dp, 126.dp))
        Box(Modifier.offset(GUTTER.dp, 240.dp)) { HeroFacts(title) }
        // When its next episode comes, in the plot's first line (Kodyfin's), the plot on the line after it
        coming?.let {
            ComingLine(it, Reminders.has(episodeId(title.id.toString(), it.season, it.episode)), Modifier.offset(GUTTER.dp, 284.dp),
                numbers = true)
        }
        title.overview?.let {
            PagePlot(it, styles.body, maxLines = if (coming != null) 1 else 2, width = 820.dp, onRead = onRead,
                requester = focus.plot, down = focus.button, modifier = Modifier.offset(GUTTER.dp, if (coming != null) 320.dp else 282.dp))
        }
        val begun = seasons.any { it.watched > 0 } || next?.progress != null
        val label = next?.let { episode ->
            val which = if (episode.season != null && episode.episode != null)
                stringResource(R.string.season_episode, episode.season, episode.episode) else null
            which?.let { stringResource(if (begun) R.string.continue_with else R.string.start_with, it) }
        } ?: stringResource(R.string.play)
        // Over the season tabs, for the marks' trays (PageMarks)
        Row(Modifier.offset(GUTTER.dp, 370.dp).zIndex(1f), horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PillButton(label, Icons.play, onClick = {
                if (next != null) onPlay(next.id, next.resumeSeconds)
            }, modifier = Modifier.focusRequester(focus.button).onFocusChanged { if (it.hasFocus) focus.headPart = 0 }
                .underTray(marks))
            if (onCatchUp != null) {
                PillButton(stringResource(R.string.catch_up), Icons.spark, onClick = onCatchUp,
                    modifier = Modifier.focusRequester(catchUpButton).onFocusChanged { if (it.hasFocus) focus.headPart = 0 }
                        .underTray(marks),
                    iconColor = LocalLook.current.accent)
            }
            // Plan de maratón's round calendar (Serie: between Ponme al día and the heart)
            plan?.let { FadedIn(it) }
            MarkButtons(marks, season = shownSeason, onFocused = { focus.headPart = 0 })
            trailer?.let { FadedIn(it) }
        }
        if (seasons.isNotEmpty()) {
            Row(Modifier.offset(GUTTER.dp, 466.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                SeasonTabs(seasons, season, tabsFocus, onEntered = { focus.headPart = 1 }, onPick = { season = it })
                shownSeason?.let { shown ->
                    val text = pluralStringResource(R.plurals.episodes, shown.episodes, shown.episodes) +
                        if (shown.watched > 0) " · " + pluralStringResource(R.plurals.watched, shown.watched, shown.watched) else ""
                    BasicText(text, style = styles.caption)
                }
            }
        }
        val list = shownSeason?.let { episodes[it.id] }
        // While the page or the season's episodes come: the loading mark in the episodes' place, under them as they come
        LoadingMark(loading || (askingEpisodes && shownSeason != null && list == null),
            Modifier.offset(GUTTER.dp, EPISODES_TOP.dp).size(ROW_SPAN.dp, CardShape.LAND.h.dp))
        if (shownSeason != null && list != null) {
            val rowFocus = episodeFocus.getOrPut(shownSeason.id) {
                RowFocus(list.indexOfFirst { it.id == next?.id }.coerceAtLeast(0))
            }
            focus.episodes = rowFocus
            key(shownSeason.id) {
                EpisodeRow(list, rowFocus, pivot, onEntered = { focus.headPart = 2 }, onPlay, onEpisodeMenu)
            }
        }
    }
}

/** The season tabs (docs/redesign: Serie): pills in a glass case, the season on show marked, the focused one lit. */
@Composable
private fun SeasonTabs(seasons: List<Season>, shown: Int, focus: RowFocus, onEntered: () -> Unit, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    // Entered at the season on show: the focus picks the season, and Up from an episode passed over another
    Row(focus.row(Modifier.height(52.dp).onFocusChanged { if (it.hasFocus) onEntered() })
            .drawBehind { glass(look, size.height / 2) }.padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        seasons.forEachIndexed { index, season ->
            val name = when (season.number) {
                null -> season.name
                0 -> stringResource(R.string.season_specials)
                else -> stringResource(R.string.season_number, season.number)
            }
            TabPill(name, on = index == shown, onFocused = { onPick(index) }, modifier = focus.card(index, seasons.size))
        }
    }
}

/** A tab: the page's fill with the focus (.pill.f), a light mark for the season on show (--on and its hairline). */
@Composable
private fun TabPill(label: String, on: Boolean, onFocused: () -> Unit, modifier: Modifier) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .height(44.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
        // The fill grows evenly in its case (liftFill), the name alone scales
        .drawBehind {
            val p = lift.value
            val corner = CornerRadius(size.height / 2)
            if (on && p < .99f) {
                drawRoundRect(look.on, cornerRadius = corner)
                drawRoundRect(look.hair, cornerRadius = corner, style = Stroke(1.dp.toPx()))
            }
            if (p > .01f) liftFill(look.fill, p)
        }
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.05f) * p
            scaleY = 1f + Motion.zoom(.05f) * p
        }
        .padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
    }
}

/** A season's episodes (docs/redesign: Serie): stills with their bars, the number and name under each. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeRow(episodes: List<Episode>, focus: RowFocus, pivot: BringIntoViewSpec, onEntered: () -> Unit,
                       onPlay: (UUID, Int) -> Unit, onMenu: (Episode) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = focus.current.coerceIn(0, maxOf(episodes.size - 1, 0)))
    var focused by remember { mutableIntStateOf(-1) }
    var rowFocused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
        LazyRow(state = state,
            modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .offset(y = (536 - LIFT_ROOM_TOP).dp)
                .onFocusChanged {
                    rowFocused = it.hasFocus
                    if (it.hasFocus) onEntered()
                }
                .then(focus.row()),
            contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(EPISODE_GAP.dp),
        ) {
            itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
                Column(Modifier.liftedItem().leavingFade(state, index, EPISODE_GAP.dp).width(CardShape.LAND.w.dp)) {
                    EpisodeCard(episode, focus.card(index, episodes.size),
                        onFocused = { focused = index }, onClick = {
                        // A watched mark set here (a card's menu) cleared its resume point in Jellyfin
                        val resumable = episode.progress != null && Marked.played(episode.id) == null
                        onPlay(episode.id, if (resumable) episode.resumeSeconds else 0)
                    },
                        // OK held: the episode's menu, its focus back on the card as it closes
                        onLongClick = { onMenu(episode) })
                    Spacer(Modifier.height(18.dp))
                    EpisodeCaption(episode, lit = rowFocused && focused == index, Modifier.zIndex(2f))
                }
            }
        }
    }
}

/**
 * La saga «Dune» (docs/redesign: PeliculaFilas): the library's films of the collection in release order,
 * landscape with their logos, a tick on those watched and Estás aquí on the page's own, each with its year,
 * length and Vista (the page's own with its 4K and HDR) under it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SagaRow(saga: Saga, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: () -> Unit, onHere: () -> Unit,
                    onOpen: (Title) -> Unit, onMenu: (Title) -> Unit = {}) {
    val context = LocalContext.current
    val here = stringResource(R.string.saga_here)
    Box(Modifier.fillMaxWidth().height(SAGA_ROW_H.dp)) {
        RowTitle(stringResource(R.string.row_saga, saga.name),
            note = context.resources.getQuantityString(R.plurals.saga_films, saga.titles.size, saga.titles.size))
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (SAGA_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(SAGA_GAP.dp),
            ) {
                itemsIndexed(saga.titles, key = { _, title -> title.id }) { index, title ->
                    val own = title.id == saga.here
                    // Watched as its page says it: as this device last set it (a card's menu: [Marked]), else in any copy
                    // ([Seen]: a saga's films are the daily index's first copies)
                    val seen = Seen.of(title)
                    Column(Modifier.liftedItem().leavingFade(rowState, index, SAGA_GAP.dp).width(CardShape.LAND.w.dp)) {
                        // The page's own film has no menu: its buttons are on the page above
                        LandCard(title, focus.card(index, saga.titles.size), onFocused, { if (own) onHere() else onOpen(title) },
                            mark = false, seen = seen, chip = if (own) here else null,
                            onLongClick = if (own) null else ({ onMenu(title) }))
                        Spacer(Modifier.height(12.dp))
                        SagaCaption(title, own, seen, Modifier.zIndex(2f))
                    }
                }
            }
        }
    }
}

/** "2021 · 2 h 35 min · Vista", or the page's own film's "2024 · 2 h 46 min · 4K HDR" (docs/redesign: .cap). */
@Composable
private fun SagaCaption(title: Title, own: Boolean, seen: Boolean, modifier: Modifier) {
    val styles = LocalStyles.current
    val seenWord = stringResource(R.string.saga_seen)
    val text = buildAnnotatedString {
        append(listOfNotNull(title.year?.toString(), title.minutes?.let { spokenMinutes(it) }).joinToString(" · "))
        when {
            own && title.badges.isNotEmpty() -> {
                if (length > 0) append(" · ")
                append(title.badges.joinToString(" "))
            }
            !own && seen -> {
                if (length > 0) append(" · ")
                withStyle(SpanStyle(color = styles.captionStrong.color, fontWeight = styles.captionStrong.fontWeight,
                    fontFamily = styles.captionStrong.fontFamily)) { append(seenWord) }
            }
        }
    }
    BasicText(text, style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.width(CardShape.LAND.w.dp))
}

/** An episode of the series' page as its card's menu takes it: its own name under the series', and where the household is. */
internal fun episodeTitle(series: Title, episode: Episode) = Title(
    id = episode.id, kind = Kind.EPISODE, name = series.name, episodeName = episode.name, season = episode.season,
    episode = episode.number, minutes = episode.minutes, art = episode.still, progress = episode.progress,
    remainingMinutes = episode.remainingMinutes, resumeSeconds = episode.resumeSeconds, played = episode.played,
    seriesId = series.id, backdrop = series.backdrop, logo = series.logo, blurred = series.blurred)

/** An episode's still, its bar while begun and a tick once watched (docs/redesign: .seen). */
@Composable
private fun EpisodeCard(episode: Episode, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                        onLongClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    // Its tick and bar as this device last set them (a card's menu: [Marked]); a mark clears the resume point
    val marked = Marked.played(episode.id)
    val played = marked ?: episode.played
    val progress = episode.progress.takeIf { marked == null }
    LiftCard(CardShape.LAND, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(episode.still, Server.LANDSCAPE_W, Server.LANDSCAPE_H, it) },
        overlay = {
            Spacer(Modifier.fillMaxSize().drawBehind {
                if (played && progress == null) seenMark(Offset(12.dp.toPx(), 12.dp.toPx()))
                if (progress != null) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar),
                        size = Size(size.width * progress.coerceIn(0f, 1f), bar))
                }
            })
        })
}

/**
 * A watched title's tick on dark glass (docs/redesign: .seen, 32 px; 26 on the player's episodes): Iconos' check at
 * 18 px with a stroke of 3 of its 24, on a disc of .66 inside a rim of .18. Drawn, not composed: one node a card.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.seenMark(at: Offset, size: androidx.compose.ui.unit.Dp = 32.dp) {
    val side = size.toPx()
    val center = Offset(at.x + side / 2, at.y + side / 2)
    drawCircle(Look.Mark.seen, radius = side / 2, center = center)
    drawCircle(Look.Mark.seenRim, radius = side / 2 - .5.dp.toPx(), center = center, style = Stroke(1.dp.toPx()))
    val icon = 18.dp.toPx()
    translate(center.x - icon / 2, center.y - icon / 2) {
        scale(icon / 24f, pivot = Offset.Zero) {
            drawPath(SEEN_TICK, Look.Mark.seenTick, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Iconos' check in its 24 grid, for [seenMark]. */
private val SEEN_TICK = PathParser().parsePathString(Icons.CHECK).toPath()

/** "4 · Por favor, no me sueltes la mano" and "47 min · quedan 21 min" (docs/redesign: Serie). */
@Composable
private fun EpisodeCaption(episode: Episode, lit: Boolean, modifier: Modifier) {
    val styles = LocalStyles.current
    Column(modifier.width(CardShape.LAND.w.dp)) {
        val name = listOfNotNull(episode.number?.toString(), episode.name.takeIf { it.isNotEmpty() }).joinToString(" · ")
        BasicText(name, style = if (lit) styles.episodeTitle else styles.episodeTitleQuiet, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        // No "quedan" once a card's menu marked it, watched or not: its resume point went with the mark
        val left = episode.remainingMinutes?.takeIf { Marked.played(episode.id) == null }
            ?.let { stringResource(R.string.left, spokenMinutes(it)) }
        val line = buildAnnotatedString {
            episode.minutes?.let { append(spokenMinutes(it)) }
            if (left != null) {
                if (length > 0) append(" · ")
                withStyle(SpanStyle(color = styles.captionStrong.color, fontWeight = styles.captionStrong.fontWeight,
                    fontFamily = styles.captionStrong.fontFamily)) { append(left) }
            }
        }
        if (line.isNotEmpty()) BasicText(line, style = styles.caption, maxLines = 1)
    }
}

// ----- the head's parts -------------------------------------------------------------------------------

/** What comes into a page's row after it showed (Ver tráiler): it fades in over 200 ms where it stands. */
@Composable
private fun FadedIn(content: @Composable () -> Unit) {
    val shown = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Box(Modifier.graphicsLayer {
        alpha = shown.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { content() }
}

@Composable
private fun Eyebrow(text: String, modifier: Modifier) {
    BasicText(text.uppercase(), style = LocalStyles.current.eyebrow, maxLines = 1, modifier = modifier)
}

/** The title's logo, kept whole within [width]x[height] from the left; its name where it has none. */
@Composable
private fun PageLogo(logo: String?, name: String, width: Int, height: Int, modifier: Modifier) {
    Box(modifier.width(width.dp).height(height.dp), contentAlignment = Alignment.CenterStart) {
        if (logo != null) {
            val context = LocalPlatformContext.current
            val request = remember(logo) {
                ImageRequest.Builder(context).data(logo).size(Server.LOGO_W, Server.LOGO_H).scale(Scale.FIT).build()
            }
            AsyncImage(model = request, contentDescription = name, contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart, colorFilter = logoFilter(LocalLook.current),
                modifier = Modifier.width(width.dp).height(height.dp))
        } else {
            BasicText(name, style = LocalStyles.current.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Dirección Denis Villeneuve · Con Timothée Chalamet, Zendaya, Rebecca Ferguson" (docs/redesign: Pelicula). */
@Composable
private fun Credits(ficha: Ficha, modifier: Modifier) {
    val styles = LocalStyles.current
    val strong = SpanStyle(color = styles.creditsStrong.color)
    val directed = stringResource(R.string.directed_by)
    val starring = stringResource(R.string.starring)
    val actors = ficha.cast.filter { !it.director }.take(3).map { it.name }
    if (ficha.directors.isEmpty() && actors.isEmpty()) return
    val text = buildAnnotatedString {
        if (ficha.directors.isNotEmpty()) {
            append("$directed ")
            withStyle(strong) { append(ficha.directors.take(2).joinToString(", ")) }
        }
        if (actors.isNotEmpty()) {
            if (length > 0) append("  ·  ")
            append("$starring ")
            withStyle(strong) { append(actors.joinToString(", ")) }
        }
    }
    BasicText(text, style = styles.credits, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.width(1500.dp))
}

/** "Lo empezaste el sábado": today, yesterday, a weekday within the week, else the date. */
@Composable
private fun StartedLine(date: LocalDate, hint: String?, modifier: Modifier) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    val today = LocalDate.now()
    val text = when {
        date == today -> stringResource(R.string.started_today)
        date == today.minusDays(1) -> stringResource(R.string.started_yesterday)
        date.isAfter(today.minusDays(7)) ->
            stringResource(R.string.started_on, date.dayOfWeek.getDisplayName(TextStyle.FULL, locale))
        else -> stringResource(R.string.started_on,
            date.format(DateTimeFormatter.ofPattern(stringResource(R.string.day_month_pattern), locale)))
    }
    BasicText(if (hint == null) text else "$text · $hint", style = LocalStyles.current.caption, maxLines = 1, modifier = modifier)
}

/**
 * The page's header once its rows have the focus (docs/redesign: PeliculaFilas): the small logo and a line
 * of facts ("2024 · 2 h 46 min · Reanudar en 1:34:10").
 */
@Composable
private fun CompactHeader(title: Title, ficha: Ficha?, modifier: Modifier) {
    val styles = LocalStyles.current
    Row(modifier.offset(GUTTER.dp, 44.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        val logo = ficha?.headerLogo
        if (logo != null) {
            val context = LocalPlatformContext.current
            val request = remember(logo) {
                ImageRequest.Builder(context).data(logo).size(Server.HEADER_LOGO_W, Server.HEADER_LOGO_H).scale(Scale.FIT).build()
            }
            AsyncImage(model = request, contentDescription = title.name, contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart, modifier = Modifier.width(240.dp).height(52.dp))
        } else {
            BasicText(title.name, style = styles.rowTitle, maxLines = 1)
        }
        val facts = buildList {
            title.year?.let { add(it.toString()) }
            if (title.kind == Kind.SERIES) title.seasons?.let { add(pluralSeasons(it)) }
            else title.minutes?.let { add(spokenMinutes(it)) }
            if (title.kind != Kind.SERIES && title.progress != null && title.resumeSeconds > 0) {
                add(stringResource(R.string.resume_at, clockTime(title.resumeSeconds)))
            }
        }
        if (facts.isNotEmpty()) BasicText(facts.joinToString(" · "), style = styles.meta, maxLines = 1)
    }
}

/** "1:34:10", "48:05": where a title goes on (the compact header, Elegir versión's Reanudar en). */
internal fun clockTime(seconds: Int): String =
    if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(seconds / 60, seconds % 60)

// ----- the rows ---------------------------------------------------------------------------------------

/**
 * Reparto (docs/redesign: Pelicula): round photos with the name and the part, the director last; each face framed
 * ([PersonPhoto]), Iconos' Persona where there is no photo.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CastRow(cast: List<Person>, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: () -> Unit,
                    onClick: (Person) -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val directed = stringResource(R.string.directed_by)
    Box(Modifier.fillMaxWidth().height(CAST_ROW_H.dp)) {
        RowTitle(stringResource(R.string.row_cast))
        // The page's column scrolls by itself (NoScroll); the row keeps its focus at the gutter, as Inicio's
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
        LazyRow(state = rowState,
            modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .offset(y = (CAST_TO_PHOTOS - LIFT_ROOM_TOP).dp).then(focus.row()),
            contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(CAST_GAP.dp),
        ) {
            itemsIndexed(cast, key = { _, person -> "${person.id}-${person.director}" }) { index, person ->
                Column(Modifier.liftedItem().leavingFade(rowState, index, CAST_GAP.dp).width(PHOTO.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    LiftCard(CardShape.PERSON, onClick = { onClick(person) }, onFocused = onFocused,
                        modifier = focus.card(index, cast.size),
                        art = { modifier ->
                            PersonPhoto(person.photo, Server.PHOTO, Server.PHOTO, look.surface, look.meta, modifier)
                        })
                    Spacer(Modifier.height(14.dp))
                    val centred = TextAlign.Center
                    BasicText(person.name, style = styles.castName.copy(textAlign = centred), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width(PHOTO.dp + 24.dp).zIndex(2f))
                    // The character, never a role's raw English ("Self - Activist" says nothing: no line)
                    val part = if (person.director) directed else Roles.characterName(person.role).ifEmpty { null }
                    if (part != null) {
                        BasicText(part, style = styles.castRole.copy(textAlign = centred), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(PHOTO.dp + 24.dp).zIndex(2f))
                    }
                }
            }
        }
        }
    }
}

internal fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
