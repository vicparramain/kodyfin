package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppTile
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row as MediaRowData
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.RowTitles
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.jellyfin.spokenRating
import com.vesper.tv.ui.look.Badge
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LibraryMark
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.MetaLine
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.Rating
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.util.UUID

/** Where every row and the hero start on the left (docs/redesign: left 168, beside the rail). */
private const val GUTTER = 168
private const val HERO_REST_MS = 350L
/** The carousel moves on after this long with no key (Kodyfin's one exception to "nothing moves by itself"). */
private const val CAROUSEL_MS = 15_000L

// The column's items, in board pixels (docs/redesign: Main, InicioSeguir, InicioTop10)
private const val HERO_H = 524
/** From a row's title to its cards: room for the focused card's lift under the title (InicioSeguir 58, InicioTop10 62). */
private const val APPS_TO_TILES = 50
private fun titleToCards(shape: RowShape) = if (shape == RowShape.POSTER) 62 else 58
private const val APPS_H = 270
/** Room above and below a row's cards for the lift and its shadow, inside the row's list. */
private const val LIFT_ROOM_TOP = 24
private const val LIFT_ROOM_BOTTOM = 84
/** Where the focused row's title settles: landscape rows lower, as the hero shows a progress line over them. */
private const val PIVOT_LANDSCAPE = 436
private const val PIVOT_POSTER = 396

private sealed interface Load {
    data object Loading : Load
    data object NotConfigured : Load
    data class Failed(val why: String) : Load
    data class Ready(val data: InicioData, val apps: List<AppTile>, val scrims: ImageBitmap) : Load
}

/** A row from its title to the next one's (InicioSeguir: 436 to 770; InicioTop10: 396 to 860). */
private fun rowHeight(shape: RowShape) = when (shape) {
    RowShape.LANDSCAPE -> titleToCards(shape) + CardShape.LAND.h + 14 + 24 + 40
    RowShape.POSTER -> titleToCards(shape) + CardShape.POSTER.h + 42
}

/**
 * Inicio (docs/redesign: Main, InicioSeguir, InicioTop10). At the top, the carousel's pick of the day
 * over its backdrop with Reproducir and the pager, and the apps under it; further down, the hero tells
 * the focused card after it rests, and the focused row settles under the hero, the rows above it gone.
 * The rail lies over everything at the left edge and opens on Left from a row's first card.
 */
@Composable
fun InicioScreen(focusStart: FocusRequester, onPlay: (UUID, Int) -> Unit, onReady: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val titles = RowTitles(stringResource(R.string.row_continue), stringResource(R.string.row_new_movies),
        stringResource(R.string.row_new_episodes))
    val load by produceState<Load>(Load.Loading) {
        val server = VesperApp.of(context).server()
        value = if (server == null) Load.NotConfigured else withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            runCatching {
                val scrims = async(Dispatchers.Default) { Baked.heroScrims(look, scale) }
                val apps = AppCatalog.tvApps(context)
                val data = server.inicio(titles)
                Out.i("inicio: ${data.picks.size} picks, ${data.rows.size} rows, ${data.rows.sumOf { it.titles.size }} cards, " +
                    "${apps.size} apps in ${(System.nanoTime() - started) / 1_000_000} ms")
                Load.Ready(data, apps, scrims.await())
            }.getOrElse {
                Out.failure("inicio: Jellyfin failed", it)
                Load.Failed(it.javaClass.simpleName)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(look.ground)) {
        when (val state = load) {
            Load.Loading -> Unit
            Load.NotConfigured -> Message(stringResource(R.string.not_configured))
            is Load.Failed -> Message(stringResource(R.string.load_failed, state.why))
            is Load.Ready -> InicioContent(state.data, state.apps, state.scrims, focusStart, onPlay, onReady)
        }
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
private fun InicioContent(data: InicioData, apps: List<AppTile>, scrims: ImageBitmap, focusStart: FocusRequester,
                          onPlay: (UUID, Int) -> Unit, onReady: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val content = remember { FocusRequester() }
    val heroButton = remember { FocusRequester() }

    var pick by remember { mutableIntStateOf(0) }
    /** The column's item with the focus: 0 the hero's button, 1 the apps (when there are any), then the rows. */
    var focusedItem by remember { mutableIntStateOf(if (apps.isEmpty()) 0 else 1) }
    var focusedTitle by remember { mutableStateOf<Title?>(null) }
    var restedTitle by remember { mutableStateOf<Title?>(null) }
    var atEdge by remember { mutableStateOf(true) }
    var railOpen by remember { mutableStateOf(false) }
    var lastKey by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var notice by remember { mutableStateOf<String?>(null) }
    val firstRowItem = if (apps.isEmpty()) 1 else 2
    val top = focusedItem < firstRowItem

    LaunchedEffect(focusedTitle) {
        delay(HERO_REST_MS)
        restedTitle = focusedTitle
    }
    LaunchedEffect(top, pick, lastKey) {
        if (!top || data.picks.size < 2) return@LaunchedEffect
        delay(CAROUSEL_MS)
        pick = (pick + 1) % data.picks.size
    }
    val subject: Title? = if (top) data.picks.getOrNull(pick) else restedTitle ?: focusedTitle

    // The column moves only here: the focused row's title to its place under the hero, the top for the top
    val heights = remember(data, apps) {
        buildList {
            add(HERO_H)
            if (apps.isNotEmpty()) add(APPS_H)
            data.rows.forEach { add(rowHeight(it.shape)) }
        }
    }
    LaunchedEffect(focusedItem) {
        val target = if (focusedItem < firstRowItem) 0 else {
            val row = data.rows[focusedItem - firstRowItem]
            heights.take(focusedItem).sum() - (if (row.shape == RowShape.POSTER) PIVOT_POSTER else PIVOT_LANDSCAPE)
        }
        val delta = with(density) {
            val now = heights.take(listState.firstVisibleItemIndex).sum().dp.toPx() + listState.firstVisibleItemScrollOffset
            target.dp.toPx() - now
        }
        listState.animateScrollBy(delta, tween(280, easing = FastOutSlowInEasing))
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
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            lastKey = SystemClock.uptimeMillis()
            if (railOpen) return@onPreviewKeyEvent false
            when {
                event.key == Key.DirectionLeft && atEdge -> {
                    railOpen = true
                    true
                }
                // Back from a row goes to the top, as Netflix's does; at the top it is the activity's
                event.key == Key.Back && focusedItem >= firstRowItem -> {
                    focusedItem = 0
                    scope.launch {
                        awaitFrame()
                        runCatching { heroButton.requestFocus() }
                    }
                    true
                }
                else -> false
            }
        }
    ) {
        if (Tuning.on("hero")) {
            Box(Modifier.fillMaxWidth().height(800.dp)) { HeroBackdrop(subject?.backdrop) }
        }
        if (Tuning.on("scrims")) {
            Image(scrims, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height(804.dp))
        }
        HeroInfo(subject, top)

        CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
            LazyColumn(state = listState, userScrollEnabled = false,
                modifier = Modifier.fillMaxSize().focusRequester(content).focusRestorer()) {
                item(key = "hero") { Spacer(Modifier.fillMaxWidth().height(HERO_H.dp)) }
                if (apps.isNotEmpty()) item(key = "apps") {
                    Faded(shown = focusedItem <= 1) {
                        AppsRow(apps, pivotSpec, focusStart, onFocused = { index ->
                            focusedItem = 1
                            atEdge = index == 0
                        })
                    }
                }
                data.rows.forEachIndexed { rowIndex, row ->
                    val itemIndex = firstRowItem + rowIndex
                    item(key = row.key) {
                        Faded(shown = focusedItem <= itemIndex) {
                            MediaRow(row, pivotSpec, if (apps.isEmpty() && rowIndex == 0) focusStart else null,
                                onFocused = { index, title ->
                                    focusedItem = itemIndex
                                    focusedTitle = title
                                    atEdge = index == 0
                                },
                                onClick = { play(it) })
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height(640.dp)) }
            }
        }

        // Over the column, never in it: the button keeps its place and can always take the focus at the top
        HeroControls(data.picks.size, pick, top, heroButton,
            onFocused = { focusedItem = 0; atEdge = false },
            onPlay = { data.picks.getOrNull(pick)?.let { play(it) } },
            onStep = { step ->
                when {
                    step < 0 && pick == 0 -> railOpen = true
                    data.picks.isNotEmpty() -> pick = (pick + step + data.picks.size) % data.picks.size
                }
            })
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(Place.HOME, railOpen,
            onPick = { place ->
                railOpen = false
                if (place == Place.HOME) {
                    focusedItem = 0
                    scope.launch {
                        awaitFrame()
                        runCatching { heroButton.requestFocus() }
                    }
                } else {
                    runCatching { (if (focusedItem == 0) heroButton else content).requestFocus() }
                    notice = context.getString(R.string.coming_soon, context.getString(place.label))
                }
            },
            onLeave = {
                railOpen = false
                runCatching { (if (focusedItem == 0) heroButton else content).requestFocus() }
            })
        Notice(notice, onGone = { notice = null })
    }

    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { (if (apps.isEmpty() && data.rows.isEmpty()) heroButton else focusStart).requestFocus() }
        delay(2500)
        onReady()
    }
}

/**
 * A row's item holding a card and its caption: drawn over its neighbours while its card has the focus,
 * so the lifted card's shadow lies over them, as the card's own zIndex reaches only its caption.
 */
@Composable
private fun Modifier.liftedItem(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this.zIndex(if (focused) 1f else 0f).onFocusChanged { focused = it.hasFocus }
}

/**
 * Where a row's focused card settles: at the gutter, as Netflix keeps it (the cards before it slide
 * out past the rail).
 */
@OptIn(ExperimentalFoundationApi::class)
private class PivotSpec(val leadingPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - leadingPx
}

/** The column scrolls only where Inicio moves it ([InicioContent]), never to bring a card into view itself. */
@OptIn(ExperimentalFoundationApi::class)
private object NoScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/** A row that fades away as the focus goes below it (the rows above the focused one), and back. */
@Composable
private fun Faded(shown: Boolean, content: @Composable () -> Unit) {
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
private fun HeroInfo(subject: Title?, top: Boolean) {
    FadeSwap(subject?.let { it to top }) { (title, atTop) ->
        Column(Modifier.padding(start = GUTTER.dp, top = (if (atTop) 152 else 148).dp).width(1000.dp)) {
            HeroLogo(title, if (atTop) 560 else 520, if (atTop) 120 else 104)
            Spacer(Modifier.height(20.dp))
            HeroFacts(title)
            title.overview?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = LocalStyles.current.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(700.dp))
            }
            if (!atTop) title.progress?.let { progress ->
                Spacer(Modifier.height(18.dp))
                ProgressLine(progress, title.remainingMinutes)
            }
        }
    }
}

@Composable
private fun HeroLogo(title: Title, width: Int, height: Int) {
    val logo = title.logo
    Box(Modifier.width(width.dp).height(height.dp), contentAlignment = Alignment.CenterStart) {
        if (logo != null && Tuning.on("pictures")) {
            val context = LocalPlatformContext.current
            val request = remember(logo) { ImageRequest.Builder(context).data(logo).size(width, height).build() }
            AsyncImage(model = request, contentDescription = title.name, contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart, modifier = Modifier.width(width.dp).height(height.dp))
        } else {
            Text(title.name, style = LocalStyles.current.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HeroFacts(title: Title) {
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
private fun pluralSeasons(count: Int): String =
    LocalContext.current.resources.getQuantityString(R.plurals.seasons, count, count)

/** How much of a title is watched: a bar and what is left (docs/redesign: InicioSeguir). */
@Composable
private fun ProgressLine(progress: Float, remaining: Int?) {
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
 * The top's controls (docs/redesign: Main): Reproducir, which Left and Right move along the picks (Left
 * at the first opens the rail), and the pager. They fade away below the top, where the button cannot
 * take the focus (Up from the first row goes to the apps).
 */
@Composable
private fun HeroControls(count: Int, pick: Int, top: Boolean, requester: FocusRequester, onFocused: () -> Unit,
                         onPlay: () -> Unit, onStep: (Int) -> Unit) {
    val look = LocalLook.current
    val shown by animateFloatAsState(if (top) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "controls")
    Box(Modifier.fillMaxWidth().height(HERO_H.dp).graphicsLayer {
        alpha = shown
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        PillButton(stringResource(R.string.play), Icons.play, onPlay, Modifier
            .offset(x = GUTTER.dp, y = 426.dp)
            .focusProperties { canFocus = top }
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { onStep(-1); true }
                    Key.DirectionRight -> { onStep(1); true }
                    else -> false
                }
            })
        if (count > 1) {
            GlassPill(Modifier.align(Alignment.TopEnd).offset(x = (-96).dp, y = 441.dp), height = 34) {
                repeat(count) { index ->
                    if (index == pick) {
                        Box(Modifier.width(34.dp).height(8.dp).drawBehind {
                            val corner = CornerRadius(size.height / 2)
                            drawRoundRect(look.accent, cornerRadius = corner)
                            drawRoundRect(look.text, cornerRadius = corner, style = Stroke(1.5.dp.toPx()))
                        })
                    } else {
                        Box(Modifier.size(8.dp).background(look.text.copy(alpha = .35f), CircleShape))
                    }
                }
            }
        }
    }
}

// ----- rows -------------------------------------------------------------------------------------------

@Composable
private fun RowTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = LocalStyles.current.rowTitle, maxLines = 1, modifier = modifier.padding(start = GUTTER.dp))
}

/** The TV's apps, their banners at 320x180 (docs/redesign: Tus apps), the focused one's name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppsRow(apps: List<AppTile>, pivot: BringIntoViewSpec, first: FocusRequester, onFocused: (Int) -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    var focused by remember { mutableIntStateOf(-1) }
    var rowFocused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(APPS_H.dp)) {
        RowTitle(stringResource(R.string.row_apps))
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (APPS_TO_TILES - LIFT_ROOM_TOP).dp)
                    .onFocusChanged { rowFocused = it.hasFocus }
                    .focusRestorer(),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                    Column(Modifier.liftedItem(), horizontalAlignment = Alignment.CenterHorizontally) {
                        LiftCard(CardShape.TILE, onClick = { AppCatalog.launch(context, app.packageName) },
                            modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                            onFocused = {
                                focused = index
                                onFocused(index)
                            },
                            art = { modifier ->
                                val banner = app.banner
                                if (banner != null) {
                                    Image(banner, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = modifier)
                                } else {
                                    Box(modifier, contentAlignment = Alignment.Center) { Text(app.label, style = styles.pill) }
                                }
                            })
                        Spacer(Modifier.height(12.dp))
                        val caption by animateFloatAsState(if (rowFocused && focused == index) 1f else 0f, tween(200),
                            label = "caption")
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = styles.captionStrong.color, fontFamily = styles.captionStrong.fontFamily,
                                    fontWeight = styles.captionStrong.fontWeight)) { append(app.label) }
                                if (index == 0 && app.lastOpened > 0) append(" · " + stringResource(R.string.last_opened))
                            },
                            style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            modifier = Modifier.width(CardShape.TILE.w.dp).zIndex(2f).graphicsLayer {
                                alpha = caption
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            })
                    }
                }
            }
        }
    }
}

/** A row of Jellyfin's titles: landscape cards with their captions, or posters. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaRow(row: MediaRowData, pivot: BringIntoViewSpec, first: FocusRequester?,
                     onFocused: (Int, Title) -> Unit, onClick: (Title) -> Unit) {
    Box(Modifier.fillMaxWidth().height(rowHeight(row.shape).dp)) {
        RowTitle(row.title)
        val shape = if (row.shape == RowShape.LANDSCAPE) CardShape.LAND else CardShape.POSTER
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (titleToCards(row.shape) - LIFT_ROOM_TOP).dp).focusRestorer(),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(if (shape == CardShape.LAND) 32.dp else 24.dp),
            ) {
                itemsIndexed(row.titles, key = { _, title -> title.id }) { index, title ->
                    val modifier = if (index == 0 && first != null) Modifier.focusRequester(first) else Modifier
                    if (shape == CardShape.LAND) {
                        Column(Modifier.liftedItem()) {
                            LandCard(title, modifier, { onFocused(index, title) }, { onClick(title) })
                            Spacer(Modifier.height(14.dp))
                            Caption(title, Modifier.zIndex(2f))
                        }
                    } else {
                        LiftCard(CardShape.POSTER, onClick = { onClick(title) }, modifier = modifier,
                            onFocused = { onFocused(index, title) },
                            art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it) })
                    }
                }
            }
        }
    }
}

/** A landscape card (docs/redesign: .land): the picture, its shade, the title's logo, the mark and the bar. */
@Composable
private fun LandCard(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    val scale = LocalDensity.current.density
    val shade = remember(scale) { Baked.shade(CardShape.LAND, scale) }
    LiftCard(CardShape.LAND, onClick = onClick, modifier = modifier, onFocused = onFocused,
        art = { Picture(title.art, Server.LANDSCAPE_W, Server.LANDSCAPE_H, it) },
        overlay = {
            Image(shade, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().height((CardShape.LAND.h * .62f).dp))
            CardLogo(title)
            LibraryMark()
            title.progress?.let { CardBar(it) }
        })
}

@Composable
private fun BoxScope.CardLogo(title: Title) {
    val logo = title.cardLogo
    val place = Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 20.dp)
    if (logo != null && Tuning.on("pictures")) {
        val context = LocalPlatformContext.current
        val request = remember(logo) { ImageRequest.Builder(context).data(logo).size(Server.CARD_LOGO_W, Server.CARD_LOGO_H).build() }
        AsyncImage(model = request, contentDescription = title.name, contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart, modifier = place.width(170.dp).height(50.dp))
    } else {
        Text(title.name, style = LocalStyles.current.cardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = place.width(300.dp))
    }
}

/** Under a landscape card: where the household is ("T1 · E4 · quedan 23 min", "Siguiente · T3 · E1"). */
@Composable
private fun Caption(title: Title, modifier: Modifier = Modifier) {
    val styles = LocalStyles.current
    val episode = if (title.season != null && title.episode != null)
        stringResource(R.string.season_episode, title.season, title.episode) else null
    val left = title.remainingMinutes?.let { stringResource(R.string.left, spokenMinutes(it)) }
    val text = buildAnnotatedString {
        val strong = SpanStyle(color = styles.captionStrong.color, fontWeight = styles.captionStrong.fontWeight,
            fontFamily = styles.captionStrong.fontFamily)
        when {
            title.nextUp && episode != null -> append(stringResource(R.string.next_episode, episode))
            episode != null -> {
                append("$episode · ")
                if (left != null) withStyle(strong) { append(left) }
            }
            left != null -> withStyle(strong) { append(left.replaceFirstChar { it.uppercase() }) }
            else -> title.year?.let { append(it.toString()) }
        }
    }
    Text(text, style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.width(CardShape.LAND.w.dp))
}

@Composable
private fun Picture(url: String?, width: Int, height: Int, modifier: Modifier) {
    if (url == null || !Tuning.on("pictures")) return
    val context = LocalPlatformContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(width, height).build() }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

// ----- the clock and notices --------------------------------------------------------------------------

/** The time at the top right, 24-hour, moving once a minute (docs/redesign: .clock). */
@Composable
private fun Clock(modifier: Modifier) {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
            now = LocalTime.now()
        }
    }
    Text("%02d:%02d".format(now.hour, now.minute), style = LocalStyles.current.clock, modifier = modifier)
}

/** A line at the top that goes by itself after a moment. */
@Composable
private fun BoxScope.Notice(text: String?, onGone: () -> Unit) {
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, tween(240), label = "notice")
    LaunchedEffect(text) {
        if (text != null) {
            shown = text
            delay(2600)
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
private fun <T> FadeSwap(target: T?, content: @Composable (T) -> Unit) {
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
 */
@Composable
fun HeroBackdrop(url: String?) {
    if (!Tuning.on("modulate")) return CrossfadeBackdrop(url)
    val context = LocalPlatformContext.current
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        val loading = async { (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() }
        // A fade the last change left halfway ends while the next picture loads, never cut
        if (fade.value < 1f) {
            fade.animateTo(1f, tween(((1f - fade.value) * 300).toInt()))
            under = null
        }
        val bitmap = loading.await() ?: return@LaunchedEffect
        bitmap.prepareToDraw()
        fade.snapTo(0f)
        under = over
        over = bitmap.asImageBitmap()
        fade.animateTo(1f, tween(300))
        under = null
    }
    Box(Modifier.fillMaxSize()) {
        under?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        over?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = fade.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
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
