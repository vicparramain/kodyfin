package com.vesper.tv.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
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
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.shelvesScrim
import com.vesper.tv.ui.look.topGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

// The grid's page, in board pixels (docs/look.md): Inicio's top bar, the place's name and how many it holds, its pills,
// then its posters at Inicio's 288x432 (CardShape.POSTER), five to a row between the 128 margins, under the focused title's
// artwork
/** The place's name and its count, under the top bar. */
private const val TITLE_TOP = 140
/** The pills' line, and their height. */
private const val PILLS_TOP = 214
private const val PILL_H = 56
/** The grid's window: from under the pills to the screen's foot; a row going up passes under its top, fading away. */
private const val GRID_TOP = 284
/** Where every focused row lands in the window, room above it for a focused poster's zoom and ring. */
private const val LAND = 22
private const val ROW_GAP = 40
/** Five across (look.md: one poster size; the household found six of 240x360 small). */
private const val COLUMNS = 5
private const val LETTERS_W = 52
private const val LETTERS_X = 1920 - GUTTER - LETTERS_W
/** Between the grid and the letters down its right (Título's order). */
private const val LETTERS_ROOM = 52
/**
 * Between posters beside the letters (Título's order) and without them: without, the five fill the width between the
 * margins (Vesper Home's 128 on both sides, the user's "simétrico", 12 December 2026); beside them, the letters end at
 * the right margin.
 */
private val GAP_LETTERS = (LETTERS_X - LETTERS_ROOM - GUTTER - COLUMNS * CardShape.POSTER.w) / (COLUMNS - 1)
private val GAP_PLAIN = (1920 - 2 * GUTTER - COLUMNS * CardShape.POSTER.w) / (COLUMNS - 1)
private const val LETTER_STEP = 28
/** The free block's heading inside the grid: room above its line, then the line (Inicio's heading). */
private const val FREE_HEAD_H = 18 + Home.HEADING_H
/** How far a row going up travels from the landing line while it fades away. */
private const val FADE_SPAN = 160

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

/** The place a grid stands for: its own, or Inicio's for a library's or a genre's, opened from Inicio's tiles. */
internal fun Shelf.place(): Place = when (this) {
    Shelf.MOVIES -> Place.MOVIES
    Shelf.SERIES -> Place.SERIES
    Shelf.ANIME -> Place.ANIME
    Shelf.DOCUMENTARIES -> Place.DOCUMENTARIES
    is Shelf.Library, is Shelf.Genre -> Place.HOME
}

/** The shelf a place shows, if it is one of the grids. */
fun Place.shelf(): Shelf? = when (this) {
    Place.MOVIES -> Shelf.MOVIES
    Place.SERIES -> Shelf.SERIES
    Place.ANIME -> Shelf.ANIME
    Place.DOCUMENTARIES -> Shelf.DOCUMENTARIES
    else -> null
}

/**
 * One of the places' grids (Películas, Series, Anime, Documentales, a library's, a genre's): the place's name and count,
 * its pills (Anime's and Documentales' kinds, the order, Sin ver, 4K, Género, Solo en Vesper, Quitar filtros), its titles
 * five to a row, and with Título's order the letters down the right. Jellyfin sends the shelf once; every order and
 * filter is the device's ([Shelves]). The order is kept per shelf; the filters last while it is open. After Jellyfin's
 * titles, those free on the household's services (Gratis en tus servicios: FreeKeeper's catalogue, made in the
 * background, never asked for as the grid opens), sorted and filtered the same way; OK on one opens its service's app.
 */
@Composable
fun RejillaScreen(shelf: Shelf, refresh: Int, onOpen: (Title) -> Unit, onPlay: (UUID, Int) -> Unit, onPlace: (Place) -> Boolean,
                  onBack: () -> Unit) {
    val context = LocalContext.current
    // A library switched off or on, or taken out of this place or put back (Ajustes › Inicio): the shelf is heard again,
    // none of what it held drawn meanwhile
    val libraries = LibraryPrefs.gridVersion
    var data by remember(shelf, libraries) { mutableStateOf(ShelfCache.shelves[shelf]?.takeIf { it.first == libraries }?.second) }
    // Jellyfin asked for the shelf: until its first titles the loading mark shows where the grid comes
    var asking by remember(shelf) { mutableStateOf(false) }
    // Jellyfin not set up, or silent with nothing on show: a sentence where the grid comes, and what happens next
    var problem by remember(shelf) { mutableStateOf<String?>(null) }
    var problemNote by remember(shelf) { mutableStateOf<String?>(null) }
    LaunchedEffect(shelf) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        launch { Seen.refresh(server) }
        if (shelf != Shelf.MOVIES) Freshness.refresh(server)
    }
    LaunchedEffect(shelf, refresh, libraries) {
        val server = VesperApp.of(context).server()
        if (server == null) {
            problem = context.getString(R.string.not_configured)
            return@LaunchedEffect
        }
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
            .onSuccess {
                problem = null
                problemNote = null
                Out.i("rejilla: $shelf, ${data?.titles?.size} titles in ${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure {
                if (it !is CancellationException) {
                    Out.failure("rejilla: Jellyfin failed", it)
                    // What was on show stays; only an empty grid says so, in the household's words (the log keeps why)
                    if (data == null) {
                        problem = context.getString(R.string.shelf_failed)
                        problemNote = context.getString(R.string.shelf_failed_note)
                    }
                }
            }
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
        onOutside = { mark, name -> openOnService(context, scope, mark, name) }, problem = problem, problemNote = problemNote)
}

/**
 * A shelf's grid as Inicio's page (Vesper Home's): the focused title's artwork full screen once the focus rests on it,
 * under Inicio's shade; the top bar (the clock's capsule, the round buttons); the place's name, its count and its pills;
 * then its posters, each focused row landing on the window's first line in one decelerating glide, the row above fading
 * as it goes up. [loading] while Jellyfin's first titles for it have not come (the loading mark where they will);
 * [problem], Jellyfin not set up or silent with nothing on show, [problemNote] under it. [free]: the titles free on the household's services,
 * after Jellyfin's under their own heading; OK on one goes to [onOutside].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RejillaContent(shelf: Shelf, data: ShelfData?, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean,
                           onBack: () -> Unit, onPlay: (UUID, Int) -> Unit = { _, _ -> }, loading: Boolean = false,
                           free: List<ShelfTitle> = emptyList(), onOutside: (ElsewhereMark, String) -> Unit = { _, _ -> },
                           problem: String? = null, problemNote: String? = null) {
    val look = LocalLook.current
    val context = LocalContext.current
    val density = LocalDensity.current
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
    fun cardAt(index: Int): ShelfTitle? = if (index < 0) null else shown.getOrNull(index) ?: freeShown.getOrNull(index - shown.size)
    val withLetters = view.sort == Sort.TITLE
    val letters = remember(shown, withLetters) { if (withLetters) Shelves.letters(shown) else emptyMap() }
    val gap = if (withLetters) GAP_LETTERS else GAP_PLAIN
    val gridState = rememberLazyGridState()
    val pivot = remember(density) { GridPivot(with(density) { LAND.dp.toPx() }, with(density) { (FREE_HEAD_H + ROW_GAP).dp.toPx() }) }
    val landPx = with(density) { LAND.dp.toPx() }
    val fadePx = with(density) { FADE_SPAN.dp.toPx() }
    val root = remember { FocusRequester() }
    val pillFocus = remember { RowFocus() }
    val topButtons = remember { List(3) { FocusRequester() } }
    val cards = remember { HashMap<Int, FocusRequester>() }
    val letterFocus = remember { HashMap<Char, FocusRequester>() }
    // Where the focus is: -1 the pills (or the top bar), a card's index, or the letters
    var focusedCard by remember { mutableIntStateOf(-1) }
    // The card the grid was last left on, for Down from the pills
    var lastCard by remember { mutableIntStateOf(0) }
    var inLetters by remember { mutableStateOf(false) }
    var jumped by remember { mutableStateOf<Char?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    // The page itself holds the focus while it has nothing to focus (Jellyfin's first answer, an empty place)
    var onRoot by remember { mutableStateOf(false) }
    // A place with nothing in it, or Jellyfin silent with nothing on show: no pills, nothing to sort or filter
    val nothing = all.isEmpty() && free.isEmpty() && (data?.done == true || problem != null)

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
    /** Down from the pills or the top bar: the card the grid was left on, else its first one in view. */
    fun intoGrid(): Boolean = focusCard(lastCard.coerceIn(0, maxOf(total - 1, 0))) ||
        focusCard(gridState.firstVisibleItemIndex.coerceAtMost(maxOf(shown.size - 1, 0)))
    /** The card a focused one is: where the grid lands it (the free block's first row with its heading), and the hero's. */
    fun focused(index: Int) {
        pivot.headed = freeShown.isNotEmpty() && index >= shown.size && index - shown.size < COLUMNS
        focusedCard = index
        lastCard = index
        inLetters = false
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
        lastCard = 0
        pivot.headed = false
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
    // The canvas tells the first title at once, then a title only once the focus rests on it (Inicio's rule); on the pills
    // the last stays
    val focusedTitle = cardAt(focusedCard)?.title
    var rested by remember { mutableStateOf<Title?>(null) }
    LaunchedEffect(focusedTitle?.id) {
        if (focusedTitle == null) return@LaunchedEffect
        if (rested != null) delay(HERO_REST_MS)
        rested = focusedTitle
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || panel != null) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.DirectionLeft -> {
                    if (!inLetters) return@onPreviewKeyEvent false
                    // From the letters, back into the grid at the letter's first title
                    val start = jumped?.let { letters[it] } ?: focusedCard.coerceAtLeast(0)
                    if (!focusCard(start)) focusCard(gridState.firstVisibleItemIndex)
                    true
                }
                // Nothing on the page to focus: Up still reaches the top bar
                Key.DirectionUp -> onRoot && (CapsuleKeys.reach() || runCatching { topButtons[0].requestFocus() }.getOrDefault(false))
                else -> false
            }
        }
        .onFocusChanged { onRoot = it.isFocused }
        .focusRequester(root)
        .focusable()
    ) {
        // Inicio's page: the focused title's artwork full screen, under Vesper Home's fade in the theme's ground and the
        // shelves' darker scrim. With nothing to tell yet (Jellyfin's first answer, an empty grid), what lay under it,
        // dimmed; it fades away as the first title's artwork comes
        val bare by animateFloatAsState(if (rested == null) 1f else 0f, tween(300), label = "under")
        if (bare > 0f) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = bare
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) { ArtUnder(SHEET_DIM) }
        }
        HeroBackdrop(rested?.backdrop, standIn = rested?.art)
        val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
        shade?.let { ScreenLayer(it) }
        ScreenLayer(remember { shelvesScrim() })

        // The place's name, how many it holds and in what order
        Row(Modifier.offset(GUTTER.dp, TITLE_TOP.dp).widthIn(max = (1920 - 2 * GUTTER).dp)) {
            BasicText(shelfName(shelf), Modifier.alignByBaseline(),
                style = manrope(48, 800, Cinema.text, tracking = -.02f).copy(shadow = Cinema.shadow), maxLines = 1)
            if (data?.done == true && !nothing) {
                Count(shelf, view, shown.size, all.size, freeShown.size, Modifier.alignByBaseline().padding(start = 28.dp))
            }
        }
        if (!nothing) {
            Pills(shelf, view, pillFocus, Modifier.offset(y = PILLS_TOP.dp), withFree = free.isNotEmpty(),
                onFocus = { focusedCard = -1 },
                onChange = { next ->
                    change(next)
                    scope.launch {
                        awaitFrame()
                        pillFocus.restore()
                    }
                },
                onPanel = { panel = it },
                onUp = { CapsuleKeys.reach() || runCatching { topButtons[0].requestFocus() }.getOrDefault(false) },
                onDown = { intoGrid() })
        }

        // Jellyfin not set up or silent, or nothing with these filters: a sentence on glass where the grid comes
        val sentence = when {
            loading || total > 0 -> null
            problem != null -> problem to problemNote
            data?.done == true && view.filtered ->
                stringResource(R.string.shelf_empty) to stringResource(R.string.shelf_empty_note)
            data?.done == true -> stringResource(R.string.shelf_none) to stringResource(R.string.shelf_none_note)
            else -> null
        }
        // Under the pills; where there are none, in their place
        sentence?.let { (text, note) ->
            GridSentence(text, note, Modifier.offset(GUTTER.dp, (if (nothing) PILLS_TOP else GRID_TOP + LAND).dp))
        }
        // Until Jellyfin's first titles (a shelf heard before shows at once): the loading mark where the grid's first two
        // rows come, under them as they do
        LoadingMark(loading, Modifier.offset(GUTTER.dp, (GRID_TOP + LAND).dp)
            .size((COLUMNS * CardShape.POSTER.w + (COLUMNS - 1) * gap).dp, (2 * CardShape.POSTER.h + ROW_GAP).dp))

        // The posters' window, under the pills: a row going up passes under its top, fading as it goes
        Box(Modifier
            .fillMaxWidth()
            .offset(y = GRID_TOP.dp)
            .height((1080 - GRID_TOP).dp)
            .clipToBounds()) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(COLUMNS),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    // Room under the last row for it to land on the same line as every other
                    contentPadding = PaddingValues(start = GUTTER.dp,
                        end = (1920 - GUTTER - COLUMNS * CardShape.POSTER.w - (COLUMNS - 1) * gap).dp,
                        top = LAND.dp, bottom = (1080 - GRID_TOP - LAND - CardShape.POSTER.h).dp),
                    horizontalArrangement = Arrangement.spacedBy(gap.dp),
                    verticalArrangement = Arrangement.spacedBy(ROW_GAP.dp),
                ) {
                    itemsIndexed(shown, key = { _, each -> each.title.id }) { index, each ->
                        val requester = remember(index) { FocusRequester() }
                        cards[index] = requester
                        val column = index % COLUMNS
                        GridPoster(each,
                            Modifier
                                .passing(landPx, fadePx)
                                .focusRequester(requester)
                                .nudge(first = column == 0,
                                    last = !withLetters && (column == COLUMNS - 1 || index == shown.lastIndex)),
                            onFocused = { focused(index) },
                            onClick = { onOpen(each.title) },
                            // OK held: the card's menu, its focus back on the card as it closes
                            onLongClick = { menus.title(context, each.title, MenuAt.ROW, actions, focusBack = { focusBack() }) })
                    }
                    if (freeShown.isNotEmpty()) {
                        item(key = "free", span = { GridItemSpan(COLUMNS) }) { FreeHead(freeShown.size, Modifier.passing(landPx, fadePx)) }
                        itemsIndexed(freeShown, key = { _, each -> each.title.id }) { at, each ->
                            val index = shown.size + at
                            val requester = remember(index) { FocusRequester() }
                            cards[index] = requester
                            val column = at % COLUMNS
                            FreePoster(each,
                                Modifier
                                    .passing(landPx, fadePx)
                                    .focusRequester(requester)
                                    .nudge(first = column == 0,
                                        last = !withLetters && (column == COLUMNS - 1 || at == freeShown.lastIndex)),
                                onFocused = { focused(index) },
                                onClick = { each.title.elsewhere?.let { onOutside(it, each.title.name) } },
                                onLongClick = { menus.title(context, each.title, MenuAt.ROW, actions, focusBack = { focusBack() }) })
                        }
                    }
                }
            }
        }

        if (withLetters && letters.isNotEmpty()) {
            val current = if (inLetters) jumped else cardAt(focusedCard)?.letter
            Letters(letters, current, letterFocus, Modifier.offset(LETTERS_X.dp, (GRID_TOP + LAND).dp),
                onEntered = { letter ->
                    inLetters = true
                    jumped = letter
                },
                onFocusLetter = { letter ->
                    jumped = letter
                    letters[letter]?.let { start -> scope.launch { gridState.scrollToItem(start) } }
                },
                onLeave = { inLetters = false })
        }

        // The top bar: the clock's capsule, the round buttons (Buscar, Mi lista, Ajustes)
        Clock(Modifier.padding(start = GUTTER.dp, top = Home.BAR_TOP.dp))
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = Home.BAR_TOP.dp, end = GUTTER.dp), topButtons, canFocus = true,
            onPlace = { place -> onPlace(place) },
            onFocused = { focusedCard = -1 },
            onLeft = { CapsuleKeys.reach() },
            onDown = { pillFocus.restore() || intoGrid() })
        // Down from the clock's capsule (the music's mark) comes back to the pills; Right from the music's pause goes on
        // along the bar to Buscar, as Inicio's goes on to its time
        val toPills: () -> Boolean = remember { { pillFocus.restore() } }
        val toButtons: () -> Boolean = remember { { runCatching { topButtons[0].requestFocus() }.getOrDefault(false) } }
        DisposableEffect(covered) {
            if (!covered) {
                CapsuleKeys.down = toPills
                CapsuleKeys.quick = toButtons
            }
            onDispose {
                if (CapsuleKeys.down === toPills) CapsuleKeys.down = null
                if (CapsuleKeys.quick === toButtons) CapsuleKeys.quick = null
            }
        }

        when (panel) {
            Panel.SORT -> GlassDialog(stringResource(R.string.sort_panel),
                Sort.entries.map { DialogChoice(stringResource(sortName(it)), checked = it == view.sort) },
                focusAt = Sort.entries.indexOf(view.sort),
                onPick = { change(view.copy(sort = Sort.entries[it])) },
                onClose = {
                    panel = null
                    scope.launch {
                        awaitFrame()
                        pillFocus.restore()
                    }
                })
            Panel.GENRE -> GenreDialog(shelf, view, if (view.onlyVesper) all else all + free,
                onPick = { change(it) },
                onClose = {
                    panel = null
                    scope.launch {
                        awaitFrame()
                        pillFocus.restore()
                    }
                })
            null -> Unit
        }
    }
}

/**
 * Where the grid lands its focused row: on the window's first line ([landPx]), sliding there critically damped over about
 * 250 ms as Inicio's shelves do ([ShelfPivot]), each press taking the slide on from where it is; the free block's first
 * row ([headed]) lands its heading there instead. With Menos animaciones the row is there at once.
 */
@OptIn(ExperimentalFoundationApi::class)
private class GridPivot(private val landPx: Float, private val headPx: Float) : BringIntoViewSpec {
    var headed = false

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - landPx - if (headed) headPx else 0f

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: AnimationSpec<Float>
        get() = if (Motion.less) snap() else GRID_GLIDE
}

private val GRID_GLIDE = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

/**
 * A row of the grid fading as it goes up past the landing line ([landPx]), gone [spanPx] above it, by where it is
 * placed: nothing composes again as the grid glides.
 */
private fun Modifier.passing(landPx: Float, spanPx: Float): Modifier = composed {
    val top = remember { mutableFloatStateOf(landPx) }
    onPlaced { top.floatValue = it.positionInParent().y }
        .graphicsLayer {
            alpha = ((top.floatValue - (landPx - spanPx)) / spanPx).coerceIn(0f, 1f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
}

/** A grid's name: its place's, a library's own (its prefix gone), a genre's. */
@Composable
private fun shelfName(shelf: Shelf): String = when (shelf) {
    is Shelf.Library -> shelf.name
    is Shelf.Genre -> shelf.name
    else -> stringResource(shelf.place().label)
}

/**
 * "5.214 películas · recién añadidas primero", "86 de 5.214 · sin ver, por título"; with the free block,
 * "5.214 películas · 1.230 gratis en tus servicios · recién añadidas primero". The count in full white, the rest lighter.
 */
@Composable
private fun Count(shelf: Shelf, view: ShelfView, shown: Int, total: Int, free: Int, modifier: Modifier) {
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
            withStyle(SpanStyle(color = Cinema.text, fontWeight = FontWeight(700))) { append(count) }
            append(head.substring(bold + count.length))
        } else append(head)
        freeCount?.let {
            append(" · ")
            append(it)
        }
        append(" · ")
        append(notes.joinToString(", "))
    }
    BasicText(text, modifier, style = manrope(24, 500, Cinema.text.copy(alpha = .8f)).copy(shadow = Cinema.shadow), maxLines = 1,
        overflow = TextOverflow.Ellipsis)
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
 * The grid's pills, as the big streaming apps offer their sorts and filters: Anime's and Documentales' Todo, Películas
 * and Series, then Ordenar, Sin ver, 4K, Género, Solo en Vesper while the grid has free titles ([withFree]) and, with a
 * filter on, Quitar filtros. OK switches a filter; Ordenar and Género open their menu. They run to the screen's edge,
 * sliding along with the focus where they do not fit. Up goes to the top bar ([onUp]), Down to the grid ([onDown]).
 */
@Composable
private fun Pills(shelf: Shelf, view: ShelfView, focus: RowFocus, modifier: Modifier, withFree: Boolean, onFocus: () -> Unit,
                  onChange: (ShelfView) -> Unit, onPanel: (Panel) -> Unit, onUp: () -> Boolean, onDown: () -> Boolean) {
    class Pill(val label: String, val on: Boolean, val icon: ImageVector?, val menu: Boolean, val click: () -> Unit)
    val pills = buildList {
        if (shelf.mixed) {
            add(Pill(stringResource(R.string.show_all), view.show == Show.ALL, null, false) { onChange(view.copy(show = Show.ALL)) })
            add(Pill(stringResource(R.string.place_movies), view.show == Show.MOVIES, null, false) { onChange(view.copy(show = Show.MOVIES)) })
            add(Pill(stringResource(R.string.place_series), view.show == Show.SERIES, null, false) { onChange(view.copy(show = Show.SERIES)) })
        }
        add(Pill(stringResource(R.string.sort_label, stringResource(sortName(view.sort))), false, Icons.sort, true) { onPanel(Panel.SORT) })
        add(Pill(stringResource(R.string.unwatched), view.unwatched, null, false) { onChange(view.copy(unwatched = !view.unwatched)) })
        add(Pill(stringResource(R.string.only_4k), view.only4k, null, false) { onChange(view.copy(only4k = !view.only4k)) })
        add(Pill(view.genre?.let { stringResource(R.string.genre_is, it) } ?: stringResource(R.string.genre), view.genre != null,
            null, true) { onPanel(Panel.GENRE) })
        if (withFree || view.onlyVesper) {
            add(Pill(stringResource(R.string.only_vesper), view.onlyVesper, null, false) { onChange(view.copy(onlyVesper = !view.onlyVesper)) })
        }
        if (view.filtered) add(Pill(stringResource(R.string.clear_filters), false, Icons.close, false) { onChange(ShelfView(sort = view.sort)) })
    }
    Row(focus.row(modifier
        .fillMaxWidth()
        .onFocusChanged { if (it.hasFocus) onFocus() }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionUp -> onUp() || true
                Key.DirectionDown -> onDown()
                else -> false
            }
        })
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = GUTTER.dp), horizontalArrangement = Arrangement.spacedBy(Home.BAR_GAP.dp)) {
        pills.forEachIndexed { index, pill ->
            key(index) {
                GridPill(pill.label, pill.icon, pill.on, pill.menu,
                    focus.card(index, pills.size).nudge(first = index == 0, last = index == pills.lastIndex), pill.click)
            }
        }
    }
}

/**
 * A pill of the grid: the top bar's clear frosted glass, its words at 22; a filter switched on carries the accent's ring
 * and check; Ordenar's and Género's say with a chevron that they open a menu. Focused: Vesper Home's focus glass and its
 * ring, 4 % larger (look.md: a text pill).
 */
@Composable
private fun GridPill(label: String, icon: ImageVector?, on: Boolean, menu: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = LocalLook.current.accent
    var focused by remember { mutableStateOf(false) }
    val lift = cinemaFocus(focused)
    val ink = if (focused || on) Cinema.text else Cinema.text.copy(alpha = .86f)
    Row(modifier
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val s = 1f + Motion.zoom(.04f) * lift.value
            scaleX = s
            scaleY = s
        }
        .height(PILL_H.dp)
        .topGlass((PILL_H / 2).dp) { 1f - lift.value }
        .drawBehind {
            val r = size.height / 2
            val p = lift.value
            if (on && p < .99f) innerRing(accent.copy(alpha = .9f * (1f - p)), r, 2.2.dp.toPx())
            cinemaGlass(r, p)
        }
        .padding(start = if (on || icon != null) 20.dp else 26.dp, end = if (menu) 18.dp else 26.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when {
            on -> {
                Icon(Icons.check, accent, 24.dp)
                Spacer(Modifier.width(10.dp))
            }
            icon != null -> {
                Icon(icon, ink, 24.dp)
                Spacer(Modifier.width(10.dp))
            }
        }
        BasicText(label, style = manrope(22, 600, ink).copy(shadow = Cinema.shadow), maxLines = 1)
        if (menu) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.chevronDown, ink.copy(alpha = .8f), 24.dp)
        }
    }
}

/**
 * Género's menu (the glass dialog, look.md 8): Todos los géneros, then each genre with how many titles it leaves, the one
 * in force checked; with other filters on, its note says the counts are theirs. OK picks and closes; Back closes.
 */
@Composable
private fun GenreDialog(shelf: Shelf, view: ShelfView, all: List<ShelfTitle>, onPick: (ShelfView) -> Unit, onClose: () -> Unit) {
    val genres = remember(all, view) { Shelves.genres(all, view).filter { it.first != (shelf as? Shelf.Genre)?.name } }
    val choices = listOf(DialogChoice(stringResource(R.string.all_genres), checked = view.genre == null)) +
        genres.map { (genre, count) ->
            DialogChoice(genre, checked = genre == view.genre, hint = String.format(Locale.getDefault(), "%,d", count))
        }
    val filters = buildList {
        if (view.unwatched) add(stringResource(R.string.unwatched))
        if (view.only4k) add(stringResource(R.string.only_4k))
        if (shelf.mixed && view.show == Show.MOVIES) add(stringResource(R.string.place_movies))
        if (shelf.mixed && view.show == Show.SERIES) add(stringResource(R.string.place_series))
    }
    val note = if (filters.isEmpty()) null else {
        val joined = if (filters.size == 1) filters[0]
        else stringResource(R.string.and_list, filters.dropLast(1).joinToString(", "), filters.last())
        stringResource(R.string.panel_hint_filtered, joined)
    }
    GlassDialog(stringResource(R.string.genre), choices,
        focusAt = (genres.indexOfFirst { it.first == view.genre } + 1).coerceAtLeast(0),
        onPick = { index -> onPick(view.copy(genre = genres.getOrNull(index - 1)?.first)) },
        onClose = onClose, note = note)
}

/**
 * The free block's heading, as Inicio's rows have theirs: "Gratis en tus servicios" in its capitals, then lighter how
 * many, whose data it is and OK's way.
 */
@Composable
private fun FreeHead(count: Int, modifier: Modifier) {
    val number = String.format(Locale.getDefault(), "%,d", count)
    Row(modifier.fillMaxWidth().height(FREE_HEAD_H.dp).padding(top = (FREE_HEAD_H - Home.HEADING_H).dp),
        verticalAlignment = Alignment.CenterVertically) {
        Caps(stringResource(R.string.free_block), 24, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), shadow = true,
            tracking = .1f)
        BasicText(stringResource(R.string.free_block_note, number), Modifier.alignByBaseline().padding(start = 20.dp),
            style = manrope(24, 500, Cinema.text.copy(alpha = .8f)).copy(shadow = Cinema.shadow), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A poster of Jellyfin's in the grid, Inicio's (288x432, the ring and 6 % larger with the focus): the watched tick at its
 * top left, 4K at its top right, what is new in a series at its foot, and the bar of a film begun.
 */
@Composable
private fun GridPoster(each: ShelfTitle, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(each.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(each.title)) },
        overlay = { Marks(each) })
}

/** A free title's poster: its service's official logo where the library's tick goes. */
@Composable
private fun FreePoster(each: ShelfTitle, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(each.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(each.title)) },
        overlay = {
            each.title.elsewhere?.let { ServiceMark(it.logo, it.serviceName, Modifier.padding(start = 10.dp, top = 10.dp)) }
        })
}

/** What lies on a poster: the watched tick at its top left, 4K at its top right, what is new at its foot, the bar of a film begun. */
@Composable
private fun Marks(each: ShelfTitle) {
    val look = LocalLook.current
    // Watched as its page says it: as this device last set it (a card's menu, a page's button: [Marked]), else in any
    // copy ([Seen]); a mark set here cleared the resume point in Jellyfin, and a film watched shows its tick, not a bar
    val marked = Marked.played(each.title.id)
    val played = Seen.of(each.title.id, each.played)
    val progress = each.title.progress.takeIf { marked == null && !played }
    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.matchParentSize().drawBehind {
            if (played) seenMark(Offset(10.dp.toPx(), 10.dp.toPx()), 28.dp)
            if (progress != null) {
                val bar = 6.dp.toPx()
                drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar), size = Size(size.width * progress.coerceIn(0f, 1f), bar))
            }
        })
        if (each.is4k) ArtWord("4K", Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp))
        Freshness.series[each.title.id]?.let {
            FreshChip(it, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = if (progress != null) 16.dp else 10.dp))
        }
    }
}

/** A word on a poster's artwork (4K): white at 20 on dark glass, a faint rim round it. */
@Composable
private fun ArtWord(text: String, modifier: Modifier) {
    Box(modifier
        .height(32.dp)
        .clip(RoundedCornerShape(10.dp))
        .drawBehind { rimmed(Color(0xC20A0B0E), 10.dp.toPx(), Color(0x33FFFFFF), 1.dp.toPx()) }
        .padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        BasicText(text, style = manrope(20, 800, Cinema.text, tracking = .04f), maxLines = 1)
    }
}

/**
 * Where the grid has nothing to show (nothing with these filters, an empty place, Jellyfin not set up or silent): a
 * sentence on glass where the posters come, look.md's intended state, [note] under it.
 */
@Composable
private fun GridSentence(text: String, note: String?, modifier: Modifier) {
    Row(modifier
        .widthIn(max = 1100.dp)
        .drawBehind { rimmed(Color(0x14FFFFFF), 32.dp.toPx(), Color(0x24FFFFFF), 1.6.dp.toPx()) }
        .padding(horizontal = 40.dp, vertical = 34.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.film, Cinema.text.copy(alpha = .8f), 32.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(24.dp))
        Column {
            BasicText(text, style = manrope(30, 700, Cinema.text, line = 38))
            note?.let {
                Spacer(Modifier.height(12.dp))
                BasicText(it, style = manrope(24, 500, Cinema.text.copy(alpha = .78f), line = 34))
            }
        }
    }
}

/**
 * The letters down the right with Título's order: the focused title's in the accent, those with no title dimmed and
 * passed over. Up and Down along them bring each letter's first title to the grid's first line; Left goes into the grid
 * there. The focused letter takes the focus glass and its ring.
 */
@Composable
private fun Letters(letters: Map<Char, Int>, current: Char?, requesters: HashMap<Char, FocusRequester>, modifier: Modifier,
                    onEntered: (Char) -> Unit, onFocusLetter: (Char) -> Unit, onLeave: () -> Unit) {
    val accent = LocalLook.current.accent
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
            val lift = cinemaFocus(isFocused)
            val marked = letter == current
            Box(Modifier
                .height(LETTER_STEP.dp)
                .width(LETTERS_W.dp)
                .focusRequester(requester)
                .focusProperties { canFocus = has }
                .onFocusChanged {
                    isFocused = it.isFocused
                    if (it.isFocused) onFocusLetter(letter)
                }
                .focusable()
                .graphicsLayer {
                    val s = 1f + Motion.zoom(Cinema.ZOOM) * lift.value
                    scaleX = s
                    scaleY = s
                    alpha = if (has) 1f else .32f
                }
                .drawBehind {
                    // The focus glass a little taller than the step, over its neighbours' room
                    val grow = 5.dp.toPx()
                    if (lift.value > .01f) inset(0f, -grow, 0f, -grow) { cinemaGlass(12.dp.toPx(), lift.value) }
                }, contentAlignment = Alignment.Center) {
                val color = when {
                    isFocused -> Cinema.text
                    marked -> accent
                    else -> Cinema.text.copy(alpha = .78f)
                }
                BasicText(letter.toString(), style = manrope(20, if (marked || isFocused) 800 else 600, color, tracking = 0f)
                    .copy(textAlign = TextAlign.Center, shadow = Cinema.shadow), maxLines = 1)
            }
        }
    }
}
