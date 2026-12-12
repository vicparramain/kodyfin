package com.vesper.tv.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.daily.FreeKeeper
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.LibraryPrefs
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfData
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.ShelfView
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Show
import com.vesper.tv.jellyfin.Sort
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

// The grid, in board pixels (docs/redesign: Rejilla)
/** Where the first row of posters starts; the header (name, count, pills) above it scrolls away with it. */
private const val FIRST_ROW = 248
private const val ROW_GAP = 40
private const val COLUMNS = 6
/**
 * Between posters beside the letters (Título's order) and without them: without, the six fill the width between the
 * margins (Vesper Home's 128 on both sides, the user's "simétrico", 12 December 2026); beside them, the letters end at
 * the right margin.
 */
private const val GAP_LETTERS = 24
private const val GAP_PLAIN = 44
private const val LETTERS_W = 52
private const val LETTERS_X = 1920 - GUTTER - LETTERS_W
private const val LETTER_STEP = 28
private const val PANEL_W = 740

private enum class Panel { SORT, GENRE }

/**
 * Each shelf as last heard this session, with the library switches it was heard under: opened again, a grid draws at
 * once while it asks again (not after a library was switched off or on).
 */
private object ShelfCache {
    val shelves = HashMap<Shelf, Pair<Int, ShelfData>>()
    /** Each shelf's free block as last worked out, drawn at once as the grid opens again. */
    val free = HashMap<Shelf, Pair<Int, List<ShelfTitle>>>()
}

/** The rail's place a grid marks: its own, or Inicio's for a library's or a genre's, opened from Inicio's tiles. */
internal fun Shelf.place(): Place = when (this) {
    Shelf.MOVIES -> Place.MOVIES
    Shelf.SERIES -> Place.SERIES
    Shelf.ANIME -> Place.ANIME
    Shelf.DOCUMENTARIES -> Place.DOCUMENTARIES
    is Shelf.Library, is Shelf.Genre -> Place.HOME
}

/** The shelf a place of the rail shows, if it is one of the grids. */
fun Place.shelf(): Shelf? = when (this) {
    Place.MOVIES -> Shelf.MOVIES
    Place.SERIES -> Shelf.SERIES
    Place.ANIME -> Shelf.ANIME
    Place.DOCUMENTARIES -> Shelf.DOCUMENTARIES
    else -> null
}

/**
 * One of the rail's grids (docs/redesign: Rejilla and its kin): the place's name and count, its pills
 * (Anime's and Documentales' kinds, the order, Sin ver, 4K, Género, Solo en Vesper, Quitar filtros), its titles six to a
 * row, and with Título's order the letters down the right. Jellyfin sends the shelf once; every order and
 * filter is the device's ([Shelves]). The order is kept per shelf; the filters last while it is open. After Jellyfin's
 * titles, those free on the household's services (Gratis en tus servicios: FreeKeeper's catalogue, made in the
 * background, never asked for as the grid opens), sorted and filtered the same way; OK on one opens its service's app.
 */
@Composable
fun RejillaScreen(shelf: Shelf, refresh: Int, onOpen: (Title) -> Unit, onPlay: (UUID, Int) -> Unit, onPlace: (Place) -> Boolean,
                  onBack: () -> Unit) {
    val context = LocalContext.current
    // A library switched off or on, or taken out of this place of the rail or put back (Ajustes › Inicio): the shelf is
    // heard again, none of what it held drawn meanwhile
    val libraries = LibraryPrefs.gridVersion
    var data by remember(shelf, libraries) { mutableStateOf(ShelfCache.shelves[shelf]?.takeIf { it.first == libraries }?.second) }
    // Jellyfin asked for the shelf: until its first titles the loading mark shows where the grid comes
    var asking by remember(shelf) { mutableStateOf(false) }
    LaunchedEffect(shelf) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        launch { Seen.refresh(server) }
        if (shelf != Shelf.MOVIES) Freshness.refresh(server)
    }
    LaunchedEffect(shelf, refresh, libraries) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        var first = true
        asking = true
        runCatching {
            withContext(Dispatchers.IO) {
                server.shelf(shelf) { update ->
                    withContext(Dispatchers.Main) {
                        // A shelf heard before stays on show until the new one is whole
                        if (update.done || ShelfCache.shelves[shelf]?.first != libraries) data = update
                        if (update.done) ShelfCache.shelves[shelf] = libraries to update
                    }
                    if (first) {
                        first = false
                        Out.i("rejilla: $shelf, first ${update.titles.size} in ${SystemClock.uptimeMillis() - started} ms")
                    }
                }
            }
        }
            .onSuccess { Out.i("rejilla: $shelf, ${data?.titles?.size} titles in ${SystemClock.uptimeMillis() - started} ms") }
            .onFailure { if (it !is CancellationException) Out.failure("rejilla: Jellyfin failed", it) }
        // A newer read took over when this one was cancelled: it says when it is done
        if (isActive) asking = false
    }
    // The free titles after Jellyfin's, once its shelf is whole: one entry a title, Jellyfin's first
    var free by remember(shelf, libraries) { mutableStateOf(ShelfCache.free[shelf]?.takeIf { it.first == libraries }?.second.orEmpty()) }
    val whole = data?.takeIf { it.done }
    LaunchedEffect(shelf, libraries, whole?.titles?.size) {
        val titles = whole?.titles ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        val block = runCatching { withContext(Dispatchers.IO) { FreeKeeper.block(context, shelf, titles) } }
            .onFailure { if (it !is CancellationException) Out.failure("rejilla: the free titles", it) }.getOrNull() ?: return@LaunchedEffect
        free = block
        ShelfCache.free[shelf] = libraries to block
        if (block.isNotEmpty()) Out.i("rejilla: $shelf, ${block.size} free titles in ${SystemClock.uptimeMillis() - started} ms")
    }
    val scope = rememberCoroutineScope()
    RejillaContent(shelf, data, onOpen, onPlace, onBack, onPlay, loading = asking && data == null, free = free,
        onOutside = { mark, name -> openOnService(context, scope, mark, name) })
}

/**
 * A shelf's grid; [loading] while Jellyfin's first titles for it have not come (the loading mark where they will). [free]:
 * the titles free on the household's services, after Jellyfin's under their own heading; OK on one goes to [onOutside].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RejillaContent(shelf: Shelf, data: ShelfData?, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean,
                           onBack: () -> Unit, onPlay: (UUID, Int) -> Unit = { _, _ -> }, loading: Boolean = false,
                           free: List<ShelfTitle> = emptyList(), onOutside: (ElsewhereMark, String) -> Unit = { _, _ -> }) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("shelves", Context.MODE_PRIVATE) }
    var view by remember(shelf) {
        val kept = prefs.getString("sort.${shelf.key}", null)?.let { name -> Sort.entries.firstOrNull { it.name == name } }
        mutableStateOf(ShelfView(sort = kept ?: Sort.ADDED))
    }
    fun change(next: ShelfView) {
        if (next.sort != view.sort) prefs.edit().putString("sort.${shelf.key}", next.sort.name).apply()
        view = next
    }
    // A film watched in another library's copy is watched here too, Sin ver included (Seen); a mark set from a card's
    // menu shows on its card at once and moves it once the shelf is read again
    val watched = Seen.copies
    val all = remember(data, watched) {
        val titles = data?.titles.orEmpty()
        if (watched.isEmpty()) titles else titles.map { if (!it.played && it.title.id in watched) it.copy(played = true) else it }
    }
    val shown = remember(all, view) { Shelves.apply(all, view) }
    // The free block, sorted and filtered as Jellyfin's; none with Solo en Vesper
    val freeShown = remember(free, view) { if (view.onlyVesper) emptyList() else Shelves.apply(free, view) }
    val total = shown.size + freeShown.size
    /** A card by its place: Jellyfin's first, then the free block's. */
    fun cardAt(index: Int): ShelfTitle? = shown.getOrNull(index) ?: freeShown.getOrNull(index - shown.size)
    val withLetters = view.sort == Sort.TITLE
    val letters = remember(shown, withLetters) { if (withLetters) Shelves.letters(shown) else emptyMap() }
    val gap = if (withLetters) GAP_LETTERS else GAP_PLAIN
    val gridState = rememberLazyGridState()
    val gridSpec = remember { GridSpec() }
    val firstRowPx = with(LocalDensity.current) { FIRST_ROW.dp.roundToPx() }
    val root = remember { FocusRequester() }
    val pillFocus = remember { RowFocus() }
    val cards = remember { HashMap<Int, FocusRequester>() }
    val letterFocus = remember { HashMap<Char, FocusRequester>() }
    // Where the focus is: -1 the pills, a card's index, or the letters
    var focusedCard by remember { mutableIntStateOf(-1) }
    var inLetters by remember { mutableStateOf(false) }
    var jumped by remember { mutableStateOf<Char?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var railOpen by remember { mutableStateOf(false) }

    val menus = LocalCardMenus.current
    /** What the cards' menus do here: a title's page over the grid, the player, a free title's service's app. */
    val actions = remember(onOpen, onPlay, onOutside) { CardActions(open = onOpen, play = onPlay, outside = onOutside) }

    fun focusCard(index: Int): Boolean = runCatching { cards[index]?.requestFocus() == true }.getOrDefault(false)
    /** The focus back where it was: a card, the letters or the pills; the page itself while it loads. */
    fun focusBack() {
        if (focusedCard >= 0 && focusCard(focusedCard.coerceAtMost(total - 1))) return
        if (pillFocus.restore()) return
        if (focusCard(0)) return
        runCatching { root.requestFocus() }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { root.requestFocus() }
    }
    // Its first title takes the focus once it shows, as the page's own first place
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(total > 0) {
        if (placed || total == 0) return@LaunchedEffect
        repeat(5) {
            awaitFrame()
            if (focusCard(0)) {
                placed = true
                return@LaunchedEffect
            }
        }
    }
    // A new order or filter starts the grid at its top, the focus staying on its pill
    LaunchedEffect(view) {
        if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) gridState.scrollToItem(0)
        focusedCard = -1
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        focusBack()
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen || panel != null) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.DirectionLeft -> {
                    if (inLetters) {
                        // From the letters, back into the grid at the letter's first title
                        val start = jumped?.let { letters[it] } ?: focusedCard.coerceAtLeast(0)
                        if (!focusCard(start)) focusManager.moveFocus(FocusDirection.Left)
                    } else if (!focusManager.moveFocus(FocusDirection.Left)) railOpen = true
                    true
                }
                else -> false
            }
        }
        .focusRequester(root)
        .focusable()
    ) {
        data?.ambient?.let { GridAmbient(it) }
        // Until Jellyfin's first titles (a shelf heard before shows at once): the loading mark where the grid's first two
        // rows come, under them as they do
        LoadingMark(loading, Modifier.offset(GUTTER.dp, FIRST_ROW.dp)
            .size((COLUMNS * CardShape.POSTER.w + (COLUMNS - 1) * gap).dp, (2 * CardShape.POSTER.h + ROW_GAP).dp))

        CompositionLocalProvider(LocalBringIntoViewSpec provides gridSpec) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(COLUMNS),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = GUTTER.dp, end = (1920 - GUTTER - COLUMNS * CardShape.POSTER.w - (COLUMNS - 1) * gap).dp,
                    bottom = 120.dp),
                horizontalArrangement = Arrangement.spacedBy(gap.dp),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP.dp),
            ) {
                item(key = "head", span = { GridItemSpan(COLUMNS) }) {
                    Box(Modifier.fillMaxWidth().height((FIRST_ROW - ROW_GAP).dp)) {
                        Row(Modifier.offset(y = 70.dp).height(66.dp), verticalAlignment = Alignment.CenterVertically) {
                            BasicText(shelfName(shelf), style = styles.title, maxLines = 1)
                            Spacer(Modifier.width(32.dp))
                            if (data?.done == true) Count(shelf, view, shown.size, all.size, freeShown.size, Modifier.offset(y = 7.dp))
                        }
                        Pills(shelf, view, pillFocus, Modifier.offset(y = 164.dp), withFree = free.isNotEmpty(),
                            onFocus = { focusedCard = -1 },
                            onChange = { next ->
                                change(next)
                                scope.launch {
                                    awaitFrame()
                                    pillFocus.restore()
                                }
                            },
                            onPanel = { panel = it })
                    }
                }
                itemsIndexed(shown, key = { _, each -> each.title.id }) { index, each ->
                    val requester = remember(index) { FocusRequester() }
                    cards[index] = requester
                    LiftCard(CardShape.POSTER, onClick = { onOpen(each.title) },
                        modifier = Modifier.focusRequester(requester),
                        onFocused = {
                            focusedCard = index
                            inLetters = false
                        },
                        // OK held: the card's menu, its focus back on the card as it closes
                        onLongClick = { menus.title(context, each.title, MenuAt.ROW, actions, focusBack = { focusBack() }) },
                        art = { Picture(each.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(each.title)) },
                        overlay = { Marks(each) })
                }
                if (freeShown.isNotEmpty()) {
                    item(key = "free", span = { GridItemSpan(COLUMNS) }) { FreeHead(freeShown.size) }
                    itemsIndexed(freeShown, key = { _, each -> each.title.id }) { at, each ->
                        val index = shown.size + at
                        val requester = remember(index) { FocusRequester() }
                        cards[index] = requester
                        LiftCard(CardShape.POSTER, onClick = { each.title.elsewhere?.let { onOutside(it, each.title.name) } },
                            modifier = Modifier.focusRequester(requester),
                            onFocused = {
                                focusedCard = index
                                inLetters = false
                            },
                            onLongClick = { menus.title(context, each.title, MenuAt.ROW, actions, focusBack = { focusBack() }) },
                            art = { Picture(each.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(each.title)) },
                            overlay = { each.title.elsewhere?.let { FreeMark(it) } })
                    }
                }
                if (data?.done == true && total == 0) {
                    item(key = "empty", span = { GridItemSpan(COLUMNS) }) {
                        BasicText(stringResource(R.string.shelf_empty), style = styles.body, modifier = Modifier.padding(top = 24.dp))
                    }
                }
            }
        }

        if (withLetters && letters.isNotEmpty()) {
            val current = if (inLetters) jumped else cardAt(focusedCard)?.letter
            Letters(letters, current, inLetters, letterFocus, Modifier.offset(LETTERS_X.dp, FIRST_ROW.dp),
                onEntered = { letter ->
                    inLetters = true
                    jumped = letter
                },
                onFocusLetter = { letter ->
                    jumped = letter
                    letters[letter]?.let { start -> scope.launch { gridState.scrollToItem(start + 1, -firstRowPx) } }
                },
                onLeave = { inLetters = false })
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))

        panel?.let { open ->
            // Género counts the free titles too while they show
            SidePanel(open, shelf, view, if (view.onlyVesper) all else all + free,
                onPick = { next ->
                    change(next)
                    panel = null
                    scope.launch {
                        awaitFrame()
                        pillFocus.restore()
                    }
                },
                onClose = {
                    panel = null
                    scope.launch {
                        awaitFrame()
                        pillFocus.restore()
                    }
                })
        }

        Rail(shelf.place(), railOpen,
            onPick = { place ->
                railOpen = false
                // A library's or a genre's grid lies over Inicio: Inicio on the rail goes back to it
                if (shelf.fromInicio && place == Place.HOME) return@Rail onBack()
                if (place != shelf.place() && onPlace(place)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/**
 * Down to a row below the second: it comes up to the second row's place; up to a row above the first's
 * place: it goes down to it, and the header shows again with the first row.
 */
@OptIn(ExperimentalFoundationApi::class)
private class GridSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val top = containerSize * FIRST_ROW / 1080f
        val lowest = containerSize * (FIRST_ROW + 360 + ROW_GAP + 360) / 1080f
        return when {
            offset < top -> offset - top
            offset + size > lowest -> offset + size - lowest
            else -> 0f
        }
    }
}

/** A grid's name: the rail's place's, a library's own (its prefix gone), a genre's. */
@Composable
private fun shelfName(shelf: Shelf): String = when (shelf) {
    is Shelf.Library -> shelf.name
    is Shelf.Genre -> shelf.name
    else -> stringResource(shelf.place().label)
}

/**
 * "5.214 películas · recién añadidas primero", "86 de 5.214 · sin ver, por título" (docs/redesign); with the free block,
 * "5.214 películas · 1.230 gratis en tus servicios · recién añadidas primero".
 */
@Composable
private fun Count(shelf: Shelf, view: ShelfView, shown: Int, total: Int, free: Int, modifier: Modifier) {
    val styles = LocalStyles.current
    val number = { n: Int -> String.format(Locale.getDefault(), "%,d", n) }
    val count = number(shown)
    val head = when {
        view.copy(onlyVesper = false).filtered -> stringResource(R.string.shelf_of, count, number(total))
        shelf == Shelf.MOVIES || (shelf is Shelf.Library && !shelf.series) -> stringResource(R.string.shelf_movies, count)
        shelf == Shelf.SERIES || (shelf is Shelf.Library && shelf.series) -> stringResource(R.string.shelf_series, count)
        else -> count
    }
    // The free block's count beside Jellyfin's, the view's notes after them
    val freeCount = if (free > 0) stringResource(R.string.shelf_free_count, number(free)) else null
    val notes = buildList {
        if (view.onlyVesper) add(stringResource(R.string.only_vesper_note))
        if (shelf.mixed) when (view.show) {
            Show.ALL -> if (!view.copy(onlyVesper = false).filtered) add(stringResource(R.string.shelf_mixed))
            Show.MOVIES -> add(stringResource(R.string.kind_movies_note))
            Show.SERIES -> add(stringResource(R.string.kind_series_note))
        }
        if (view.unwatched) add(stringResource(R.string.unwatched_note))
        if (view.only4k) add(stringResource(R.string.only_4k_note))
        view.genre?.let { add(it.lowercase(Locale.getDefault())) }
        add(stringResource(sortNote(view.sort)))
    }
    val text = buildAnnotatedString {
        val bold = head.indexOf(count)
        if (bold >= 0) {
            append(head.substring(0, bold))
            withStyle(SpanStyle(color = styles.metaBody.color)) { append(count) }
            append(head.substring(bold + count.length))
        } else append(head)
        freeCount?.let {
            append(" · ")
            append(it)
        }
        append(" · ")
        append(notes.joinToString(", "))
    }
    BasicText(text, style = styles.meta, maxLines = 1, modifier = modifier)
}

private fun sortName(sort: Sort) = when (sort) {
    Sort.ADDED -> R.string.sort_added
    Sort.TITLE -> R.string.sort_title
    Sort.YEAR -> R.string.sort_year
    Sort.RATING -> R.string.sort_rating
}

private fun sortNote(sort: Sort) = when (sort) {
    Sort.ADDED -> R.string.sort_added_note
    Sort.TITLE -> R.string.sort_title_note
    Sort.YEAR -> R.string.sort_year_note
    Sort.RATING -> R.string.sort_rating_note
}

/**
 * The grid's pills (docs/redesign): Anime's and Documentales' Todo, Películas and Series, then Ordenar,
 * Sin ver, 4K, Género, Solo en Vesper while the grid has free titles ([withFree]) and, with a filter on, Quitar filtros.
 * OK switches a filter; Ordenar and Género open their panel.
 */
@Composable
private fun Pills(shelf: Shelf, view: ShelfView, focus: RowFocus, modifier: Modifier, withFree: Boolean, onFocus: () -> Unit,
                  onChange: (ShelfView) -> Unit, onPanel: (Panel) -> Unit) {
    data class Pill(val label: String, val on: Boolean, val click: () -> Unit)
    val pills = buildList {
        if (shelf.mixed) {
            add(Pill(stringResource(R.string.show_all), view.show == Show.ALL) { onChange(view.copy(show = Show.ALL)) })
            add(Pill(stringResource(R.string.place_movies), view.show == Show.MOVIES) { onChange(view.copy(show = Show.MOVIES)) })
            add(Pill(stringResource(R.string.place_series), view.show == Show.SERIES) { onChange(view.copy(show = Show.SERIES)) })
        }
        add(Pill(stringResource(R.string.sort_label, stringResource(sortName(view.sort))), false) { onPanel(Panel.SORT) })
        add(Pill(stringResource(R.string.unwatched), view.unwatched) { onChange(view.copy(unwatched = !view.unwatched)) })
        add(Pill(stringResource(R.string.only_4k), view.only4k) { onChange(view.copy(only4k = !view.only4k)) })
        add(Pill(view.genre?.let { stringResource(R.string.genre_is, it) } ?: stringResource(R.string.genre), view.genre != null) {
            onPanel(Panel.GENRE)
        })
        if (withFree || view.onlyVesper) {
            add(Pill(stringResource(R.string.only_vesper), view.onlyVesper) { onChange(view.copy(onlyVesper = !view.onlyVesper)) })
        }
        if (view.filtered) add(Pill(stringResource(R.string.clear_filters), false) { onChange(ShelfView(sort = view.sort)) })
    }
    Row(focus.row(modifier.onFocusChanged { if (it.hasFocus) onFocus() }), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        pills.forEachIndexed { index, pill ->
            key(index) {
                GridPill(pill.label, pill.on, focus.card(index, pills.size), pill.click)
            }
        }
    }
}

/** A pill: glass, the filters on marked (--on and a ring), the focused one lit (.pill.f). */
@Composable
private fun GridPill(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .height(48.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.05f) * p
            scaleY = 1f + Motion.zoom(.05f) * p
        }
        .drawBehind {
            val p = lift.value
            val radius = size.height / 2
            if (p < .99f) {
                glass(look, radius)
                if (on) {
                    val ring = 1.5.dp.toPx()
                    drawRoundRect(look.on, cornerRadius = CornerRadius(radius))
                    drawRoundRect(look.text, topLeft = Offset(ring / 2, ring / 2),
                        size = Size(size.width - ring, size.height - ring), cornerRadius = CornerRadius(radius - ring / 2),
                        style = Stroke(ring))
                }
            }
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
    }
}

/**
 * The free block's heading, the whole width (Inicio's row titles: docs/redesign's .rowtitle): "Gratis en tus servicios",
 * how many, and whose data it is, then OK's way, quieter.
 */
@Composable
private fun FreeHead(count: Int) {
    val styles = LocalStyles.current
    val number = String.format(Locale.getDefault(), "%,d", count)
    Row(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        BasicText(stringResource(R.string.free_block), style = styles.rowTitle, maxLines = 1)
        Spacer(Modifier.width(16.dp))
        BasicText(stringResource(R.string.free_block_note, number), style = styles.rowNote, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** A free title's mark: its service's official logo where the library's tick goes (docs/redesign: .slogo). */
@Composable
private fun FreeMark(mark: ElsewhereMark) {
    ServiceMark(mark.logo, mark.serviceName, Modifier.padding(start = 12.dp, top = 12.dp))
}

/** What lies on a poster: 4K at its top right, the watched mark at its top left, the bar of a film begun. */
@Composable
private fun Marks(each: ShelfTitle) {
    val styles = LocalStyles.current
    val look = LocalLook.current
    // Watched as its page says it: as this device last set it (a card's menu, a page's button: [Marked]), else in any
    // copy ([Seen])
    val marked = Marked.played(each.title.id)
    val played = Seen.of(each.title.id, each.played)
    Box(Modifier.fillMaxSize()) {
        // The watched tick as every card draws it (Ficha's seenMark: docs/redesign's .seen)
        if (played) Spacer(Modifier.offset(12.dp, 12.dp).size(32.dp).drawBehind { seenMark(Offset.Zero) })
        if (each.is4k) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).height(24.dp)
                .clip(RoundedCornerShape(8.dp)).background(Look.Dark.chip).padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center) {
                BasicText("4K", style = styles.chip.copy(fontSize = styles.chip.fontSize * 13f / 15f), maxLines = 1)
            }
        }
        Freshness.series[each.title.id]?.let {
            FreshChip(it, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp))
        }
        // A mark set here cleared the resume point in Jellyfin
        val progress = each.title.progress.takeIf { marked == null }
        if (progress != null && !played) {
            Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).drawBehind {
                drawRect(Look.Dark.track)
                drawRect(look.accentOnArt, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
            })
        }
    }
}

/**
 * The letters down the right with Título's order (docs/redesign: Rejilla): the focused title's marked,
 * those with no title dimmed and passed over. Up and Down along them move the grid to each letter's
 * first title; Left goes into the grid there.
 */
@Composable
private fun Letters(letters: Map<Char, Int>, current: Char?, focused: Boolean, requesters: HashMap<Char, FocusRequester>,
                    modifier: Modifier, onEntered: (Char) -> Unit, onFocusLetter: (Char) -> Unit, onLeave: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val letterStyle = styles.pill.copy(fontSize = styles.pill.fontSize * 18f / 20f, textAlign = TextAlign.Center)
    Column(modifier
        .width(LETTERS_W.dp)
        .onFocusChanged {
            if (it.hasFocus) current?.let(onEntered) else onLeave()
        }
        .focusProperties {
            // Entered from the grid: the focused title's letter, not the one nearest the key
            onEnter = { current?.let { letter -> requesters[letter]?.let { r -> runCatching { r.requestFocus() } } } }
        }
        .focusGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
        for (letter in Shelves.LETTERS) {
            val has = letter in letters
            val requester = requesters.getOrPut(letter) { FocusRequester() }
            var isFocused by remember { mutableStateOf(false) }
            val marked = letter == current
            Box(Modifier
                .height(LETTER_STEP.dp)
                .width(36.dp)
                .focusRequester(requester)
                .focusProperties { canFocus = has }
                .onFocusChanged {
                    isFocused = it.isFocused
                    if (it.isFocused) onFocusLetter(letter)
                }
                .focusable()
                .graphicsLayer { alpha = if (has) 1f else .35f }
                .drawBehind {
                    val radius = CornerRadius(10.dp.toPx())
                    when {
                        isFocused -> drawRoundRect(look.fill, topLeft = Offset(0f, .5f.dp.toPx()),
                            size = Size(size.width, size.height - 1.dp.toPx()), cornerRadius = radius)
                        marked -> drawRoundRect(look.on, topLeft = Offset(0f, .5f.dp.toPx()),
                            size = Size(size.width, size.height - 1.dp.toPx()), cornerRadius = radius)
                    }
                }, contentAlignment = Alignment.Center) {
                val color = when {
                    isFocused -> look.ink
                    marked || focused -> look.text
                    else -> look.meta
                }
                BasicText(letter.toString(), style = letterStyle.copy(color = color), maxLines = 1)
            }
        }
    }
}

/**
 * Ordenar's and Género's panel (docs/redesign: RejillaAnime): glass down the right, over the grid dimmed
 * towards it; each row a choice, the one in force ticked, Género's with how many titles it leaves. OK
 * picks and closes; Back closes.
 */
@Composable
private fun SidePanel(panel: Panel, shelf: Shelf, view: ShelfView, all: List<ShelfTitle>, onPick: (ShelfView) -> Unit,
                      onClose: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    data class Choice(val label: String, val count: Int?, val on: Boolean, val view: ShelfView)
    val choices = when (panel) {
        Panel.SORT -> Sort.entries.map { Choice(stringResource(sortName(it)), null, it == view.sort, view.copy(sort = it)) }
        Panel.GENRE -> {
            val genres = remember(all, view) { Shelves.genres(all, view).filter { it.first != (shelf as? Shelf.Genre)?.name } }
            listOf(Choice(stringResource(R.string.all_genres), null, view.genre == null, view.copy(genre = null))) +
                genres.map { (genre, count) -> Choice(genre, count, genre == view.genre, view.copy(genre = genre)) }
        }
    }
    val hintFilters = buildList {
        if (view.unwatched) add(stringResource(R.string.unwatched))
        if (view.only4k) add(stringResource(R.string.only_4k))
        if (shelf.mixed && view.show == Show.MOVIES) add(stringResource(R.string.place_movies))
        if (shelf.mixed && view.show == Show.SERIES) add(stringResource(R.string.place_series))
    }
    val hint = if (panel == Panel.GENRE && hintFilters.isNotEmpty()) {
        val joined = if (hintFilters.size == 1) hintFilters[0]
        else stringResource(R.string.and_list, hintFilters.dropLast(1).joinToString(", "), hintFilters.last())
        stringResource(R.string.panel_hint_filtered, joined)
    } else stringResource(R.string.panel_hint)
    val first = remember { FocusRequester() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (choices.indexOfFirst { it.on }).coerceAtLeast(0))
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shown = true
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(240, easing = FastOutSlowInEasing), label = "panelIn")
    Box(Modifier
        .fillMaxSize()
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                onClose()
                true
            } else event.key == Key.DirectionLeft || event.key == Key.DirectionRight
        }
        // The grid under it never takes the focus from it
        .focusProperties { onExit = { cancelFocusChange() } }
        .focusGroup()) {
        // The grid dimmed towards the panel
        Spacer(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0.4f to look.ground.copy(alpha = 0f), 1f to look.ground.copy(alpha = .45f))))
        Box(Modifier
            .align(Alignment.TopEnd)
            .width(PANEL_W.dp)
            .fillMaxHeight()
            .graphicsLayer { translationX = (1f - alpha) * 40.dp.toPx() }
            .drawBehind {
                // Glass, its left edge fading in over 64 px
                val fade = 64.dp.toPx()
                drawRect(Brush.horizontalGradient(0f to look.glassTint.copy(alpha = 0f), fade / size.width to look.glassTint,
                    1f to look.glassTint))
            }
            .padding(start = 112.dp, end = 64.dp, top = 64.dp)) {
            Column {
                BasicText(stringResource(if (panel == Panel.SORT) R.string.sort_panel else R.string.genre),
                    style = styles.title.copy(fontSize = styles.title.fontSize * 38f / 60f, lineHeight = styles.title.lineHeight * 46f / 66f),
                    modifier = Modifier.padding(start = 20.dp))
                BasicText(hint, style = styles.caption.copy(fontSize = styles.caption.fontSize * 20f / 19f),
                    modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 20.dp))
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 48.dp)) {
                    itemsIndexed(choices) { index, choice ->
                        val start = choices.indexOfFirst { it.on }.coerceAtLeast(0)
                        PanelRow(choice.label, choice.count, choice.on,
                            if (index == start) Modifier.focusRequester(first) else Modifier) { onPick(choice.view) }
                    }
                }
            }
        }
    }
}

/** A row of the panel (docs/redesign: .srow): its label, its count right, a tick when in force. */
@Composable
private fun PanelRow(label: String, count: Int?, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val rowStyle = styles.pill.copy(fontSize = styles.pill.fontSize * 23f / 20f)
    Row(modifier
        .fillMaxWidth()
        .height(64.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val radius = CornerRadius(20.dp.toPx())
            if (on && lift.value < .99f) drawRoundRect(look.on, cornerRadius = radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = radius)
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = lerp(look.text, look.ink, lift.value)
        BasicText(label, style = rowStyle.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        count?.let {
            BasicText(String.format(Locale.getDefault(), "%,d", it),
                style = rowStyle.copy(color = lerp(look.meta, look.ink, lift.value), fontWeight = styles.meta.fontWeight), maxLines = 1)
        }
        if (on) {
            Spacer(Modifier.width(18.dp))
            Image(rememberVectorPainter(Icons.check), contentDescription = null, colorFilter = ColorFilter.tint(color),
                modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * The grid's light (docs/redesign: .amb and .ambveil), until Fase 4 makes the places Vesper Home's: its first title's
 * backdrop, small and blurred by Jellyfin, drawn 2160x1320 about the screen's centre, more saturated, under a veil of the
 * ground.
 */
@Composable
private fun GridAmbient(url: String) {
    val look = LocalLook.current
    val context = coil3.compose.LocalPlatformContext.current
    val request = remember(url) {
        coil3.request.ImageRequest.Builder(context).data(url)
            .size(com.vesper.tv.jellyfin.Server.BLURRED_W, com.vesper.tv.jellyfin.Server.BLURRED_H)
            .scale(coil3.size.Scale.FILL).build()
    }
    val saturate = remember {
        androidx.compose.ui.graphics.ColorFilter.colorMatrix(
            androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.35f) })
    }
    coil3.compose.AsyncImage(model = request, contentDescription = null,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop, colorFilter = saturate,
        alpha = if (look.light) .42f else .62f,
        modifier = Modifier.requiredSize(2160.dp, 1320.dp))
    val veil = if (look.light) listOf(.62f, .84f) else listOf(.55f, .78f)
    Box(Modifier.fillMaxSize().background(
        androidx.compose.ui.graphics.Brush.verticalGradient(veil.map { look.ground.copy(alpha = it) })))
}
