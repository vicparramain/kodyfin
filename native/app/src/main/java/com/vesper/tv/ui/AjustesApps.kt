package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppRow
import com.vesper.tv.apps.AppRowStore
import com.vesper.tv.apps.AppTile
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.innerRing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val COLUMNS = 6
private const val GAP = 16
/** Room round the grid for a lifted tile, inside the part that scrolls (8 % of the tile and its shadow). */
private const val LIFT_ROOM = 14
/** Five rows show at once; more scroll. */
private const val GRID_MAX = 5 * 99 + 4 * GAP + 2 * LIFT_ROOM
private const val ADD = "add"
/** The keys a move takes; any other (the volume's) goes on as ever. */
internal val MOVE_KEYS = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back, Key.Escape)

/**
 * Aplicaciones' tiles and the TV's apps' names, read as Ajustes opens ([prefetchApps]) so the section shows whole, in one
 * frame, as the focus reaches it; kept as the panel changes them while Ajustes shows, and let go as Ajustes closes
 * ([forgetApps]): the banners are pictures.
 */
private object AppsKept {
    var tiles by mutableStateOf<List<AppTile>?>(null)
    var labels: Map<String, String> = emptyMap()
}

private suspend fun readApps(context: Context): Pair<List<AppTile>, Map<String, String>> =
    // The banners made at the grid's own size: Inicio's tile's were drawn at 55 %, from one bilinear step down
    withContext(Dispatchers.IO) { AppCatalog.tvApps(context, CardShape.APP_SMALL) to AppCatalog.labels(context) }

/** Aplicaciones read ahead, as Ajustes opens. */
internal suspend fun prefetchApps(context: Context) {
    val (found, names) = readApps(context)
    AppsKept.labels = names
    AppsKept.tiles = found
}

/** Whether Aplicaciones has what it shows: Ajustes shows the section only then, whole. */
internal fun appsReady(): Boolean = AppsKept.tiles != null

/** Ajustes closed: the banners go. */
internal fun forgetApps() {
    AppsKept.tiles = null
    AppsKept.labels = emptyMap()
}

/**
 * Ajustes › Aplicaciones (Kodyfin's board L23; no board draws Vesper's): Inicio's apps as the household
 * arranged them, Añadir app last, and Apps nuevas a la fila under them.
 *
 * - OK on an app offers Mover and Quitar de Inicio (only Mover for the Play Store, which never leaves).
 * - Mover lifts it, ringed in the accent. The arrows carry it along the row, Up and Down a row at a time.
 *   OK leaves it there; Back puts it back as it was.
 * - Añadir app lists the TV's apps that are not on the row, and OK adds one at the end, before the Play Store.
 *
 * Every change is kept at once ([AppRowStore]) and Inicio lists its apps again. [first] takes the focus as the
 * section is entered; Left from the first column, and Back, go to [section]. While an app moves the screen
 * leaves the keys to the panel ([onMoving]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppsPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit, onMoving: (Boolean) -> Unit,
              onAsk: (Asking) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scope = rememberCoroutineScope()
    // Read as Ajustes opened ([prefetchApps]): shown whole from the first frame
    var tiles by remember { mutableStateOf(AppsKept.tiles) }
    var labels by remember { mutableStateOf(AppsKept.labels) }
    var join by remember { mutableStateOf(AppRowStore.current(context).join) }
    var moving by remember { mutableStateOf<String?>(null) }
    var before by remember { mutableStateOf<List<AppTile>>(emptyList()) }
    var focusedName by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var refocus by remember { mutableStateOf<String?>(null) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(name: String) = requesters.getOrPut(name) { FocusRequester() }

    suspend fun list() {
        val (found, names) = readApps(context)
        tiles = found
        labels = names
    }
    LaunchedEffect(Unit) { if (tiles == null) list() }
    // What the panel changed shows again as the focus comes back to the section while Ajustes shows
    LaunchedEffect(tiles, moving) {
        val now = tiles ?: return@LaunchedEffect
        if (moving != null) return@LaunchedEffect
        AppsKept.labels = labels
        AppsKept.tiles = now
    }
    // Gone while an app moves (the screen left): the screen takes its keys back
    DisposableEffect(Unit) { onDispose { if (moving != null) onMoving(false) } }
    // A tile focused a frame after the row changed under it
    LaunchedEffect(refocus) {
        val name = refocus ?: return@LaunchedEffect
        awaitFrame()
        runCatching { requester(name).requestFocus() }
        refocus = null
    }

    fun startMoving(name: String) {
        before = tiles ?: return
        moving = name
        onMoving(true)
        refocus = name
    }

    fun step(by: Int) {
        val name = moving ?: return
        val now = tiles ?: return
        val at = now.indexOfFirst { it.packageName == name }
        val to = (at + by).coerceIn(0, now.lastIndex)
        if (at < 0 || to == at) return
        tiles = now.toMutableList().apply { add(to, removeAt(at)) }
    }

    fun endMoving(keep: Boolean) {
        val name = moving ?: return
        moving = null
        onMoving(false)
        refocus = name
        if (!keep) {
            tiles = before
            return
        }
        val now = tiles ?: return
        val after = now.getOrNull(now.indexOfFirst { it.packageName == name } - 1)?.packageName
        // Placed after the app it now follows: the record may hold apps with no tile (no TV entry for now)
        AppRowStore.change(context) { state ->
            val rest = state.order - name
            AppRow.move(state, name, if (after == null) 0 else rest.indexOf(after) + 1)
        }
    }

    fun remove(name: String) {
        val now = tiles ?: return
        val at = now.indexOfFirst { it.packageName == name }
        AppRowStore.change(context) { AppRow.remove(it, name) }
        val rest = now.filter { it.packageName != name }
        tiles = rest
        refocus = rest.getOrNull(at.coerceAtMost(rest.lastIndex))?.packageName ?: ADD
    }

    fun menu(app: AppTile) {
        val now = tiles ?: return
        val options = listOf(context.getString(R.string.apps_move)) +
            if (AppRow.removable(app.packageName)) listOf(context.getString(R.string.apps_remove)) else emptyList()
        onAsk(Asking(app.label, context.getString(R.string.apps_menu_sub, now.indexOf(app) + 1, now.size), null, options,
            chosen = -1, pick = { picked -> if (picked == 0) startMoving(app.packageName) else remove(app.packageName) },
            from = requester(app.packageName)))
    }

    fun addMenu() {
        val choices = AppRow.addable(AppRowStore.current(context), labels)
        if (choices.isEmpty()) {
            note = context.getString(R.string.apps_nothing_to_add)
            return
        }
        onAsk(Asking(context.getString(R.string.apps_add_title), context.getString(R.string.apps_add_sub, choices.size), null,
            choices.map { labels.getValue(it) }, chosen = -1,
            pick = { picked ->
                val name = choices[picked]
                AppRowStore.change(context) { AppRow.add(it, name, labels.keys) }
                scope.launch {
                    list()
                    refocus = name
                }
            },
            from = requester(ADD)))
    }

    val shown = tiles ?: return
    Column(Modifier
        .offset((640 - LIFT_ROOM).dp, 228.dp)
        .width((1160 + 2 * LIFT_ROOM).dp)
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .onPreviewKeyEvent { event ->
            if (moving == null || event.key !in MOVE_KEYS) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown) when (event.key) {
                Key.DirectionLeft -> step(-1)
                Key.DirectionRight -> step(1)
                Key.DirectionUp -> step(-COLUMNS)
                Key.DirectionDown -> step(COLUMNS)
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> endMoving(keep = true)
                Key.Back, Key.Escape -> endMoving(keep = false)
            }
            true
        }
        .focusGroup()) {
        BasicText(stringResource(R.string.apps_on_home, shown.size).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = LIFT_ROOM.dp, top = 6.dp, bottom = 2.dp))
        Box(Modifier.heightIn(max = GRID_MAX.dp).verticalScroll(rememberScrollState()).padding(LIFT_ROOM.dp)) {
            TileGrid {
                shown.forEachIndexed { index, app ->
                    key(app.packageName) {
                        val lifted = moving == app.packageName
                        val into = remember { BringIntoViewRequester() }
                        // Carried past the grid's edge, the tile scrolls into view
                        if (lifted) LaunchedEffect(index) { runCatching { into.bringIntoView() } }
                        LiftCard(CardShape.APP_SMALL, onClick = { if (moving == null) menu(app) },
                            modifier = Modifier
                                .bringIntoViewRequester(into)
                                .focusRequester(requester(app.packageName))
                                .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                                .focusProperties {
                                    if (index % COLUMNS == 0) left = section
                                    if (index < COLUMNS) up = FocusRequester.Cancel
                                },
                            onFocused = {
                                focusedName = app.packageName
                                note = null
                            },
                            art = { modifier ->
                                val banner = app.banner
                                if (banner != null) {
                                    Image(banner, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = modifier)
                                } else {
                                    Box(modifier, contentAlignment = Alignment.Center) {
                                        BasicText(app.label, style = styles.pill.copy(textAlign = TextAlign.Center), maxLines = 2,
                                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
                                    }
                                }
                            },
                            overlay = {
                                if (lifted) Box(Modifier.matchParentSize().drawBehind {
                                    innerRing(look.accent, CardShape.APP_SMALL.radius.dp.toPx(), 3.dp.toPx())
                                })
                            })
                    }
                }
                key(ADD) {
                    LiftCard(CardShape.APP_SMALL, onClick = { if (moving == null) addMenu() },
                        modifier = Modifier
                            .focusRequester(requester(ADD))
                            .then(if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier)
                            .focusProperties {
                                if (shown.size % COLUMNS == 0) left = section
                                if (shown.size < COLUMNS) up = FocusRequester.Cancel
                            },
                        onFocused = {
                            focusedName = ADD
                            note = null
                        },
                        art = { modifier ->
                            Box(modifier, contentAlignment = Alignment.BottomCenter) {
                                // Añadir's plus (docs/redesign: Iconos) over the card's own surface
                                Icon(Icons.plus, look.text, modifier = Modifier.align(Alignment.Center).offset(y = (-12).dp))
                                BasicText(stringResource(R.string.apps_add), style = styles.pill, maxLines = 1,
                                    modifier = Modifier.padding(bottom = 14.dp))
                            }
                        })
                }
            }
        }
        val count = shown.size
        val caption = when {
            moving != null -> stringResource(R.string.apps_moving, shown.indexOfFirst { it.packageName == moving } + 1, count)
            note != null -> note
            focusedName == ADD -> stringResource(R.string.apps_add_caption)
            else -> shown.indexOfFirst { it.packageName == focusedName }.takeIf { it >= 0 }?.let { at ->
                val app = shown[at]
                stringResource(if (AppRow.removable(app.packageName)) R.string.apps_caption else R.string.apps_caption_always,
                    app.label, at + 1, count)
            }
        }
        BasicText(caption.orEmpty(), style = styles.bio, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = LIFT_ROOM.dp, top = 2.dp, bottom = 18.dp))
        BasicText(stringResource(R.string.apps_join_heading).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = (LIFT_ROOM + 20).dp, bottom = 10.dp))
        Box(Modifier.padding(horizontal = LIFT_ROOM.dp)) {
            SwitchRow(stringResource(R.string.apps_join), join, Modifier.focusProperties {
                left = section
                down = FocusRequester.Cancel
            }) {
                join = !join
                AppRowStore.change(context, notify = false) { it.copy(join = join) }
            }
        }
        BasicText(stringResource(R.string.apps_join_note), style = styles.bio,
            modifier = Modifier.padding(start = (LIFT_ROOM + 20).dp, top = 10.dp))
    }
}

/** The tiles in rows of [COLUMNS], one parent for all, so a tile carried across a row keeps its node and the focus. */
@Composable
private fun TileGrid(content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val w = CardShape.APP_SMALL.w.dp.roundToPx()
        val h = CardShape.APP_SMALL.h.dp.roundToPx()
        val gap = GAP.dp.roundToPx()
        val placeables = measurables.map { it.measure(Constraints.fixed(w, h)) }
        val rows = (placeables.size + COLUMNS - 1) / COLUMNS
        val width = COLUMNS * w + (COLUMNS - 1) * gap
        val height = if (rows == 0) 0 else rows * h + (rows - 1) * gap
        layout(width, height) {
            placeables.forEachIndexed { index, placeable ->
                placeable.place((index % COLUMNS) * (w + gap), (index / COLUMNS) * (h + gap))
            }
        }
    }
}
