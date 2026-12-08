package com.vesper.tv.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.MyList
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Mi lista's places, in board pixels (docs/redesign: MiLista)
/** The first row's title, under the hero; the focused row's title settles here. */
private const val LIST_TOP = 392
/** From a row's title to the next one's (392 to 790). */
private const val LIST_ROW = 398
/** From a row's title to its posters (392 to 454). */
private const val LIST_TITLE_TO_CARDS = 62
/** The backdrop's height: the page's rows start over its lower part. */
private const val LIST_BACKDROP = 760

/** Mi lista as last heard: drawn at once as the place opens again, while it asks once more. */
private object MyListCache {
    @Volatile
    var last: MyList? = null
}

private sealed interface ListLoad {
    data object Loading : ListLoad
    data object NotConfigured : ListLoad
    data class Failed(val why: String) : ListLoad
    data class Ready(val list: MyList) : ListLoad
}

private class ListRow(val key: String, @StringRes val label: Int, val titles: List<Title>)

/**
 * Mi lista (docs/redesign: MiLista): the household's favourites, Películas and then Series, under a hero
 * that tells the focused title once it rests, as Inicio's. Down to Series brings it up to Películas'
 * place, Películas fading away. Read only: the heart that adds and takes away comes with the user's OK to
 * write to Jellyfin, and with it the dates of what was saved.
 */
@Composable
fun MiListaScreen(refresh: Int, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val load by produceState(MyListCache.last?.let { ListLoad.Ready(it) } ?: ListLoad.Loading, refresh) {
        val server = VesperApp.of(context).server()
        if (server == null) {
            value = ListLoad.NotConfigured
            return@produceState
        }
        val started = System.nanoTime()
        val heard = withContext(Dispatchers.IO) { runCatching { server.myList() } }
        heard.onSuccess { list ->
            Out.i("milista: ${list.movies.size} films, ${list.series.size} series in " +
                "${(System.nanoTime() - started) / 1_000_000} ms")
            MyListCache.last = list
            value = ListLoad.Ready(list)
        }.onFailure {
            if (it is CancellationException) throw it
            Out.failure("milista: Jellyfin failed", it)
            // What was on show stays; only an empty page says so
            if (value !is ListLoad.Ready) value = ListLoad.Failed(it.javaClass.simpleName)
        }
    }
    LaunchedEffect(Unit) { VesperApp.of(context).server()?.let { Freshness.refresh(it) } }
    MiListaContent(load, onOpen, onPlace, onBack)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MiListaContent(load: ListLoad, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val list = (load as? ListLoad.Ready)?.list
    val rows = remember(list) {
        if (list == null) emptyList() else listOfNotNull(
            ListRow("movies", R.string.place_movies, list.movies).takeIf { it.titles.isNotEmpty() },
            ListRow("series", R.string.place_series, list.series).takeIf { it.titles.isNotEmpty() },
        )
    }
    val rowFocus = remember { HashMap<String, RowFocus>() }
    val root = remember { FocusRequester() }
    var focusedRow by remember { mutableIntStateOf(0) }
    var focusedTitle by remember { mutableStateOf<Title?>(null) }
    var restedTitle by remember { mutableStateOf<Title?>(null) }
    var atEdge by remember { mutableStateOf(true) }
    var railOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var onRoot by remember { mutableStateOf(false) }

    /** The focus back on the card its row was left on; on the page itself while it has no cards. */
    fun focusBack() {
        val row = rows.getOrNull(focusedRow.coerceIn(0, maxOf(rows.lastIndex, 0)))
        if (row == null || rowFocus[row.key]?.restore() != true) runCatching { root.requestFocus() }
    }

    // The focus is always somewhere here while the page is on top: at first on the page, then on the first
    // card once there are cards; back where it was as a page over it closes, or when a reload took its card
    LaunchedEffect(holding, onRoot, covered, rows) {
        if (covered || (holding && !(onRoot && rows.isNotEmpty()))) return@LaunchedEffect
        awaitFrame()
        focusBack()
    }
    // A reload that lost Series (no longer a favourite) brings the focus up to Películas
    LaunchedEffect(rows.size) {
        if (focusedRow > rows.lastIndex) focusedRow = maxOf(rows.lastIndex, 0)
    }
    // The hero tells the first card at once, then a card only once the focus rests on it (Inicio's rule)
    LaunchedEffect(focusedTitle) {
        if (restedTitle != null) delay(HERO_REST_MS)
        restedTitle = focusedTitle
    }
    val subject = restedTitle ?: focusedTitle
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.listScrims(look, density.density) }
    }
    // The rows move only here: the focused one's title to the first row's place
    val scroll = remember { Animatable(0f) }
    LaunchedEffect(focusedRow) {
        scroll.animateTo(focusedRow * LIST_ROW.toFloat(), tween(280, easing = FastOutSlowInEasing))
    }
    val pivotSpec = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            when {
                event.key == Key.Back -> {
                    onBack()
                    true
                }
                event.key == Key.DirectionLeft && (atEdge || rows.isEmpty()) -> {
                    railOpen = true
                    true
                }
                else -> false
            }
        }
        .onFocusChanged {
            holding = it.hasFocus
            onRoot = it.isFocused
        }
        .focusRequester(root)
        .focusable()
    ) {
        Box(Modifier.fillMaxWidth().height(LIST_BACKDROP.dp)) { HeroBackdrop(subject?.backdrop) }
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((LIST_BACKDROP + 4).dp))
        }
        ListHero(subject)

        when {
            load is ListLoad.NotConfigured -> Message(stringResource(R.string.not_configured))
            load is ListLoad.Failed -> Message(stringResource(R.string.load_failed, load.why))
            load is ListLoad.Ready && rows.isEmpty() -> Column(Modifier.offset(GUTTER.dp, 140.dp)) {
                BasicText(stringResource(R.string.mylist_empty), style = styles.title, maxLines = 1)
                Spacer(Modifier.height(18.dp))
                BasicText(stringResource(R.string.mylist_empty_note), style = styles.body, modifier = Modifier.width(760.dp))
            }
        }

        Column(Modifier
            .fillMaxWidth()
            .offset(y = LIST_TOP.dp)
            .graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
            rows.forEachIndexed { index, row ->
                Faded(shown = focusedRow <= index) {
                    ListRowView(row, pivotSpec, rowFocus.getOrPut(row.key) { RowFocus() },
                        onFocused = { card, title ->
                            focusedRow = index
                            focusedTitle = title
                            atEdge = card == 0
                        },
                        onClick = onOpen)
                }
            }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(Place.MY_LIST, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.MY_LIST && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/**
 * What the hero says of the focused title (docs/redesign: MiLista): that it is in the list, its logo
 * (else its name), a line of facts and its plot, each change fading over the last.
 */
@Composable
private fun ListHero(subject: Title?) {
    val styles = LocalStyles.current
    FadeSwap(subject) { title ->
        Box(Modifier.fillMaxWidth().height(LIST_TOP.dp)) {
            BasicText(stringResource(R.string.mylist_in_list).uppercase(), style = styles.eyebrow, maxLines = 1,
                modifier = Modifier.offset(GUTTER.dp, 96.dp))
            Box(Modifier.offset(GUTTER.dp, 128.dp)) { HeroLogo(title, 520, 96) }
            Box(Modifier.offset(GUTTER.dp, 244.dp)) { HeroFacts(title) }
            title.overview?.let {
                BasicText(it, style = styles.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(GUTTER.dp, 286.dp).width(760.dp))
            }
        }
    }
}

/** A row of Mi lista: its name and how many, then its posters (docs/redesign: MiLista, .rt and .poster 200x300). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListRowView(row: ListRow, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: (Int, Title) -> Unit,
                        onClick: (Title) -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    Box(Modifier.fillMaxWidth().height(LIST_ROW.dp)) {
        Row(Modifier.padding(start = GUTTER.dp)) {
            BasicText(stringResource(row.label), style = styles.rowTitle, maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(14.dp))
            BasicText(row.titles.size.toString(), maxLines = 1, modifier = Modifier.alignByBaseline(),
                style = styles.rowTitle.copy(fontSize = styles.rowTitle.fontSize * 20f / 30f, fontWeight = FontWeight(500),
                    color = look.quiet, letterSpacing = 0.sp))
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (LIST_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                itemsIndexed(row.titles, key = { _, title -> title.id }) { index, title ->
                    ListPoster(title, focus.card(index, row.titles.size), { onFocused(index, title) }, { onClick(title) })
                }
            }
        }
    }
}

/**
 * A poster of Mi lista (docs/redesign: MiLista): the V that says Vesper has it, as the list will mix in
 * the services' titles, and the bar of a film begun, drawn by one node.
 */
@Composable
private fun ListPoster(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val mark = remember(look, scale) { Baked.libraryMark(look, scale, Inter.serifTypeface(context)) }
    val progress = title.progress
    LiftCard(CardShape.SMALL_POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused,
        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it) },
        overlay = {
            Spacer(Modifier.matchParentSize().drawBehind {
                drawImage(mark, topLeft = Offset(12.dp.toPx(), 12.dp.toPx()))
                if (progress != null) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar),
                        size = Size(size.width * progress.coerceIn(0f, 1f), bar))
                }
            })
            Freshness.series[title.id]?.let {
                FreshChip(it, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 56.dp))
            }
        })
}
