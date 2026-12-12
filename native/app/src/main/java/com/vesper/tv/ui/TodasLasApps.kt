package com.vesper.tv.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.apps.AllApp
import com.vesper.tv.apps.AllAppsPrefs
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppGroup
import com.vesper.tv.apps.AppRow
import com.vesper.tv.apps.AppRowState
import com.vesper.tv.apps.AppRowStore
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.allAppsGlow
import com.vesper.tv.ui.look.allAppsVeil
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.pressed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Todas las apps' grid (AllAppsActivity: five a row between Vesper Home's margins, 16:9, its 3 dp frame round each). */
private object AllAppsGrid {
    const val PER_ROW = 5
    const val GAP = 20
    const val PAD = 6
    const val CELL_W = (Cinema.SHELF - (PER_ROW - 1) * GAP) / PER_ROW
    const val CARD_W = CELL_W - 2 * PAD
    const val CARD_H = CARD_W * 9 / 16
    const val CELL_H = CARD_H + 2 * PAD
    const val RADIUS = 24
    const val ICON = 96
    /** The pictures are drawn at the focused card's size (its 6 % zoom), as the dock's are. */
    const val BANNER_W = CARD_W * 106 / 100
    const val BANNER_H = CARD_H * 106 / 100
}

/** The sections in Vesper Home's order, each with its name. */
private val GROUPS = listOf(
    AppGroup.WATCH to R.string.all_apps_watch, AppGroup.PLAY to R.string.all_apps_play, AppGroup.LISTEN to R.string.all_apps_listen,
    AppGroup.TOOLS to R.string.all_apps_tools, AppGroup.OTHER to R.string.all_apps_other,
)

/**
 * Todas las apps (Vesper Home's All apps, AllAppsActivity), opened by Inicio's Apps tile: every app on the TV in its section,
 * over the frosted home. Its own changes are kept here: the apps on Inicio and their order ([AppRowStore], what Ajustes ›
 * Aplicaciones arranges too), an app's section and the hidden ones ([AllAppsPrefs]). Back goes back to Inicio.
 */
@Composable
fun TodasLasAppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<AllApp>?>(null) {
        value = withContext(Dispatchers.IO) {
            AppCatalog.all(context, AllAppsGrid.BANNER_W, AllAppsGrid.BANNER_H, AllAppsGrid.ICON)
        }
    }
    val dock = remember(AppRowStore.version) { AppRowStore.current(context).order }
    TodasLasApps(apps, dock,
        onOpen = { app -> AppCatalog.launch(context, app.packageName) },
        onPin = { app, pinned ->
            AppRowStore.change(context) { state ->
                if (pinned) AppRow.add(state, app.packageName, setOf(app.packageName)) else AppRow.remove(state, app.packageName)
            }
        },
        onMoved = { app, index -> AppRowStore.change(context) { AppRow.move(it, app.packageName, index) } },
        onGroup = { app, group -> AllAppsPrefs.setGroup(context, app.packageName, group) },
        onHidden = { app, hide -> AllAppsPrefs.setHidden(context, app.packageName, hide) },
        onInfo = { app ->
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        onBack = onBack)
}

/**
 * Todas las apps as drawn from [apps] (null while they are read) and the apps on Inicio ([dock], in their order): the
 * title and its hint; Tus apps en Inicio, a glass card of chips in the dock's order, OK on one carrying it along with
 * Left and Right and OK leaving it ([onMoved] then); then each section's cards, five a row, the apps on Inicio marked with
 * the accent's dot, the hidden ones last and quieter. OK opens an app ([onOpen]); OK held offers Poner en Inicio or Quitar de
 * Inicio ([onPin]), Mover a another section ([onGroup]), Ocultar or Mostrar de nuevo ([onHidden]) and Información de la app
 * ([onInfo]). Every change shows at once; the focus stays on its app.
 */
@Composable
internal fun TodasLasApps(apps: List<AllApp>?, dock: List<String>, onOpen: (AllApp) -> Unit, onPin: (AllApp, Boolean) -> Unit,
                          onMoved: (AllApp, Int) -> Unit, onGroup: (AllApp, AppGroup) -> Unit, onHidden: (AllApp, Boolean) -> Unit,
                          onInfo: (AllApp) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val accent = look.accent
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    val frost = LocalFrost.current
    // What the screen shows: the apps and the dock as they were read, with the household's changes over them at once
    var shown by remember(apps) { mutableStateOf(apps) }
    var order by remember(dock) { mutableStateOf(dock) }
    var moving by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val root = remember { FocusRequester() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    /** Where the focus goes back to after a change or a menu: an app's card, or its chip in the dock's card. */
    var refocus by remember { mutableStateOf<String?>(null) }
    /** Where a menu's pick sends the focus instead of its own card (Ocultar: the card beside it). */
    var next by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val all = shown.orEmpty()
    val byName = remember(all) { all.associateBy { it.packageName } }
    val docked = order.mapNotNull { byName[it] }.filter { !it.hidden }
    val sections = GROUPS.mapNotNull { (group, name) ->
        all.filter { !it.hidden && it.group == group }.takeIf { it.isNotEmpty() }?.let { Triple(group, name, it) }
    }
    val hidden = all.filter { it.hidden }
    // Each app's row among the column's items (the title, the dock's card, then each section's heading and rows)
    val itemOf = HashMap<String, Int>().apply {
        var index = if (docked.isNotEmpty()) 2 else 1
        sections.forEach { (_, _, inGroup) ->
            index++
            inGroup.chunked(AllAppsGrid.PER_ROW).forEach { row -> row.forEach { put(it.packageName, index) }; index++ }
        }
        if (hidden.isNotEmpty()) {
            index++
            hidden.chunked(AllAppsGrid.PER_ROW).forEach { row -> row.forEach { put(it.packageName, index) }; index++ }
        }
    }

    fun stopMoving() {
        val name = moving ?: return
        moving = null
        byName[name]?.let { app -> onMoved(app, order.indexOf(name)) }
    }

    fun menu(item: AllApp) {
        val inDock = item.packageName in order
        val groupName = GROUPS.firstOrNull { it.first == item.group }?.second ?: R.string.all_apps_other
        val lines = buildList {
            if (!item.hidden) {
                if (!inDock) add(MenuItem(Choice.OPEN_APP, context.getString(R.string.all_apps_pin)) {
                    order = AppRow.add(AppRowState(order = order), item.packageName, setOf(item.packageName)).order
                    onPin(item, true)
                })
                else if (AppRow.removable(item.packageName)) add(MenuItem(Choice.REMOVE_APP, context.getString(R.string.apps_remove)) {
                    order = order - item.packageName
                    onPin(item, false)
                })
                GROUPS.filter { it.first != item.group && it.first != AppGroup.OTHER }.forEach { (group, name) ->
                    add(MenuItem(Choice.MOVE_APP, context.getString(R.string.all_apps_move_to, context.getString(name))) {
                        shown = shown?.map { if (it.packageName == item.packageName) it.copy(group = group) else it }
                        onGroup(item, group)
                    })
                }
            }
            add(MenuItem(Choice.SORT_APPS, context.getString(if (item.hidden) R.string.all_apps_show else R.string.all_apps_hide)) {
                // Hidden, the focus stays where it was: on the next app of its section, else the one before
                val near = (if (item.hidden) hidden else sections.firstOrNull { it.first == item.group }?.third.orEmpty())
                val at = near.indexOfFirst { it.packageName == item.packageName }
                next = (near.getOrNull(at + 1) ?: near.getOrNull(at - 1))?.packageName
                if (!item.hidden) order = order - item.packageName
                shown = shown?.map { if (it.packageName == item.packageName) it.copy(hidden = !item.hidden) else it }
                onHidden(item, !item.hidden)
            })
            add(MenuItem(Choice.OPEN_APP, context.getString(R.string.all_apps_info)) { onInfo(item) })
        }
        val eyebrow = context.getString(R.string.all_apps_menu_sub, context.getString(if (item.hidden) R.string.all_apps_hidden else groupName))
        next = null
        menus.show(CardMenu(eyebrow.uppercase(), item.label, lines, focusBack = {
            refocus = next ?: item.packageName
        }))
    }

    // The focus on the page as it opens, on the first card once the apps come (its row may take a frame or two to be
    // laid out); after a change or a menu, back on its app wherever it went
    LaunchedEffect(all.isNotEmpty()) {
        if (all.isEmpty()) {
            runCatching { root.requestFocus() }
            return@LaunchedEffect
        }
        if (refocus != null) return@LaunchedEffect
        val first = (sections.firstOrNull()?.third?.firstOrNull() ?: hidden.firstOrNull()) ?: return@LaunchedEffect
        repeat(10) {
            if (runCatching { requester(first.packageName).requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            withFrameNanos { }
        }
    }
    LaunchedEffect(refocus, shown, order) {
        val name = refocus ?: return@LaunchedEffect
        refocus = null
        val at = itemOf[name]
        if (at != null && listState.layoutInfo.visibleItemsInfo.none { it.index == at }) {
            listState.scrollToItem(at)
            withFrameNanos { }
        }
        if (!runCatching { requester(name).requestFocus() }.getOrDefault(false)) {
            val first = sections.firstOrNull()?.third?.firstOrNull()
            if (first == null || !runCatching { requester(first.packageName).requestFocus() }.getOrDefault(false)) {
                runCatching { root.requestFocus() }
            }
        }
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(Color(0xFF15171C))
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.Back) return@onPreviewKeyEvent false
            if (moving != null) stopMoving() else onBack()
            true
        }
        .focusRequester(root)
        .focusable()) {
        // The frosted home under it, a dark veil and the accent's glow (AllAppsActivity's)
        frost?.now?.let { frosted ->
            Image(frosted, contentDescription = null, contentScale = ContentScale.Crop, alpha = .42f, modifier = Modifier.fillMaxSize())
        }
        ScreenLayer(remember { allAppsVeil() })
        ScreenLayer(remember(accent) { allAppsGlow(accent) })

        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Cinema.EDGE.dp, end = Cinema.EDGE.dp, top = 60.dp, bottom = 84.dp)) {
            item(key = "head") {
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(stringResource(R.string.all_apps_title), style = manrope(48, 800, Cinema.text).copy(shadow = Cinema.shadow))
                    BasicText(stringResource(R.string.all_apps_hint), Modifier.padding(start = 28.dp, bottom = 7.dp),
                        style = manrope(21, 500, Cinema.text.copy(alpha = .58f)), maxLines = 1)
                }
            }
            if (docked.isNotEmpty()) item(key = "dock") {
                DockOrder(docked, moving, accent, requester = ::requester,
                    // The dock's card sits under the title: a chip that takes the focus shows them both whole
                    onFocused = {
                        scope.launch {
                            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) listState.animateScrollToItem(0)
                        }
                    },
                    onClick = { app ->
                        if (moving == app.packageName) stopMoving() else moving = app.packageName
                    },
                    onStep = { app, by ->
                        val at = order.indexOf(app.packageName)
                        val to = at + by
                        // Along the apps on Inicio, never past the Play Store's place while it closes the row
                        if (at >= 0 && to in order.indices && order[to] in byName) {
                            order = order.toMutableList().apply { removeAt(at); add(to, app.packageName) }
                        }
                    })
            }
            sections.forEach { (group, name, inGroup) ->
                item(key = "head-${group.name}") {
                    Caps(stringResource(name), 19, accent, Modifier.padding(top = 40.dp, bottom = 16.dp))
                }
                inGroup.chunked(AllAppsGrid.PER_ROW).forEachIndexed { rowIndex, row ->
                    item(key = "row-${group.name}-$rowIndex") {
                        CardRow(row, order, accent, quiet = false, requester = ::requester, onOpen = onOpen,
                            onMenu = { menu(it) })
                    }
                }
            }
            if (hidden.isNotEmpty()) {
                item(key = "head-hidden") {
                    Caps(stringResource(R.string.all_apps_hidden), 19, Cinema.text.copy(alpha = .55f), Modifier.padding(top = 40.dp, bottom = 16.dp))
                }
                hidden.chunked(AllAppsGrid.PER_ROW).forEachIndexed { rowIndex, row ->
                    item(key = "row-hidden-$rowIndex") {
                        CardRow(row, order, accent, quiet = true, requester = ::requester, onOpen = onOpen,
                            onMenu = { menu(it) })
                    }
                }
            }
            if (shown != null && all.isEmpty()) item(key = "none") {
                BasicText(stringResource(R.string.all_apps_none), Modifier.padding(top = 48.dp),
                    style = manrope(24, 500, Cinema.text.copy(alpha = .7f)))
            }
        }
    }
}

/**
 * Tus apps en Inicio (AllAppsActivity's Cinema Dock Order strip): a glass card with its name in the accent and its hint, and
 * a chip for each app in the dock's order (its icon and name); the one carried along wears the accent and its arrows.
 */
@Composable
private fun DockOrder(apps: List<AllApp>, moving: String?, accent: Color, requester: (String) -> FocusRequester,
                      onFocused: () -> Unit, onClick: (AllApp) -> Unit, onStep: (AllApp, Int) -> Unit) {
    val rowState = rememberLazyListState()
    Column(Modifier
        .padding(top = 28.dp)
        .fillMaxWidth()
        .drawBehind {
            val r = 32.dp.toPx()
            drawRoundRect(Brush.verticalGradient(listOf(Color(0x1AFFFFFF), Color(0x0EFFFFFF))), cornerRadius = CornerRadius(r))
            innerRing(Color(0x38FFFFFF), r, 1.8.dp.toPx())
        }
        .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caps(stringResource(R.string.all_apps_dock), 17, accent)
            BasicText(stringResource(if (moving != null) R.string.all_apps_dock_moving else R.string.all_apps_dock_hint),
                Modifier.padding(start = 24.dp), style = manrope(19, 500, if (moving != null) accent else Cinema.text.copy(alpha = .62f)),
                maxLines = 1)
        }
        LazyRow(state = rowState, contentPadding = PaddingValues(start = 4.dp, top = 16.dp, end = 32.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(apps, key = { _, app -> "chip-" + app.packageName }) { index, app ->
                DockChip(app, lifted = moving == app.packageName, accent, onFocused = onFocused,
                    modifier = Modifier
                        .focusRequester(requester("chip-" + app.packageName))
                        .nudge(first = index == 0, last = index == apps.lastIndex)
                        .onPreviewKeyEvent { event ->
                            if (moving != app.packageName || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft -> { onStep(app, -1); true }
                                Key.DirectionRight -> { onStep(app, 1); true }
                                Key.DirectionUp, Key.DirectionDown -> true
                                else -> false
                            }
                        },
                    onClick = { onClick(app) })
            }
        }
        // The chip carried along keeps the focus as the chips change places
        LaunchedEffect(moving, apps) {
            val name = moving ?: return@LaunchedEffect
            val at = apps.indexOfFirst { it.packageName == name }
            if (at >= 0) {
                runCatching { rowState.animateScrollToItem(maxOf(0, at - 3)) }
                runCatching { requester("chip-$name").requestFocus() }
            }
        }
    }
}

/** A chip of the dock's card (AllAppsActivity.rebuildDockStrip): the app's icon and name on glass; Vesper Home's focus. */
@Composable
private fun DockChip(app: AllApp, lifted: Boolean, accent: Color, onFocused: () -> Unit, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Row(modifier
        .pressed(onClick, null) {
            focused = it
            if (it) onFocused()
        }
        .graphicsLayer { val s = 1f + Motion.zoom(.05f) * p; scaleX = s; scaleY = s }
        .drawBehind {
            val r = 22.dp.toPx()
            val idle = if (lifted) accent.copy(alpha = .28f) else Color(0x16FFFFFF)
            drawRoundRect(idle, cornerRadius = CornerRadius(r), alpha = 1f - p)
            if (p > .01f) {
                val top = if (lifted) accent.copy(alpha = .36f) else Color(0x26FFFFFF)
                drawRoundRect(Brush.verticalGradient(listOf(top, Color(0x6E0C1018))), cornerRadius = CornerRadius(r), alpha = p)
            }
            val ring = if (lifted) accent else lerp(Color(0x33FFFFFF), Cinema.focus, p)
            innerRing(ring, r, (if (lifted) 3.6f else 1.6f + 1.4f * p).dp.toPx())
        }
        .padding(start = 16.dp, top = 12.dp, end = 22.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(app.colour))) {
            AppPicture(app.icon ?: app.banner, Modifier.fillMaxSize())
        }
        BasicText(if (lifted) "◀ ${app.label} ▶" else app.label, Modifier.padding(start = 14.dp), style = manrope(21, 600, Cinema.text),
            maxLines = 1)
    }
}

/** A row of a section's cards: Left and Right keep to it (a nudge at its ends), never jumping to another section. */
@Composable
private fun CardRow(row: List<AllApp>, dock: List<String>, accent: Color, quiet: Boolean, requester: (String) -> FocusRequester,
                    onOpen: (AllApp) -> Unit, onMenu: (AllApp) -> Unit) {
    Row(Modifier.padding(bottom = (AllAppsGrid.GAP - 2 * AllAppsGrid.PAD).coerceAtLeast(0).dp),
        horizontalArrangement = Arrangement.spacedBy((AllAppsGrid.GAP).dp)) {
        row.forEachIndexed { index, app ->
            AppCard(app, docked = app.packageName in dock, accent, quiet,
                modifier = Modifier
                    .focusRequester(requester(app.packageName))
                    .nudge(first = index == 0, last = index == row.lastIndex),
                onClick = { onOpen(app) }, onLongClick = { onMenu(app) })
        }
    }
}

/**
 * An app's card (AllAppsActivity.tile): its TV banner filling it, else its icon over its own colour with its name under;
 * a sheen and a fine rim over it, the accent's dot at its corner while it is on Inicio. With the focus it grows 6 %, clears
 * and takes Vesper Home's ring round its frame; a hidden app's ([quiet]) stays dim until then.
 */
@Composable
private fun AppCard(app: AllApp, docked: Boolean, accent: Color, quiet: Boolean, modifier: Modifier, onClick: () -> Unit,
                    onLongClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val pad = AllAppsGrid.PAD
    Box(modifier
        .size(AllAppsGrid.CELL_W.dp, AllAppsGrid.CELL_H.dp)
        .semantics { contentDescription = app.label }
        .pressed(onClick, onLongClick) { focused = it }
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .drawWithContent {
            drawContent()
            if (p > .01f) innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), 30.dp.toPx(), 3.dp.toPx())
        }) {
        Box(Modifier
            .padding(pad.dp)
            .fillMaxSize()
            .graphicsLayer { alpha = (if (quiet) .45f else .80f) + (if (quiet) .55f else .20f) * p }
            .clip(RoundedCornerShape(AllAppsGrid.RADIUS.dp))) {
            CardFace(app)
        }
        // Vesper Home's sheen and rim over the card
        Spacer(Modifier
            .padding(pad.dp)
            .fillMaxSize()
            .drawBehind {
                val r = AllAppsGrid.RADIUS.dp.toPx()
                drawRoundRect(Brush.verticalGradient(0f to Color(0x22FFFFFF), .3f to Color(0x04FFFFFF), .7f to Color(0x00FFFFFF),
                    1f to Color(0x0DFFFFFF)), cornerRadius = CornerRadius(r))
                innerRing(Color(0x33FFFFFF), r, 1.6.dp.toPx())
            })
        if (docked && !quiet) {
            Spacer(Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-(pad + 12)).dp, y = (pad + 12).dp)
                .size(14.dp)
                .drawBehind {
                    drawCircle(Color(0xCC0A0D14))
                    drawCircle(accent, radius = size.minDimension / 2 - 2.dp.toPx())
                })
        }
    }
}

/** A card's face: the banner whole over its frame's glass, else the icon and the name over the app's own colour. */
@Composable
private fun BoxScope.CardFace(app: AllApp) {
    val banner = app.banner
    if (banner != null) {
        Spacer(Modifier.matchParentSize().background(Color(0x88141822)))
        AppPicture(banner, Modifier.matchParentSize(), ContentScale.Crop)
        return
    }
    val colour = Color(app.colour)
    Spacer(Modifier.matchParentSize().background(Brush.linearGradient(
        listOf(lerp(colour, Color.White, .14f).copy(alpha = .72f), lerp(colour, Color.Black, .55f).copy(alpha = .78f)),
        start = Offset.Zero, end = Offset.Infinite)))
    val iconSide = (AllAppsGrid.CARD_H * .42f).toInt()
    app.icon?.let { icon ->
        Box(Modifier.align(Alignment.TopCenter).padding(top = (AllAppsGrid.CARD_H * .14f).dp).size(iconSide.dp)
            .clip(RoundedCornerShape(16.dp))) {
            AppPicture(icon, Modifier.fillMaxSize())
        }
    }
    BasicText(app.label, Modifier.align(if (app.icon != null) Alignment.BottomCenter else Alignment.Center)
        .padding(start = 16.dp, end = 16.dp, bottom = if (app.icon != null) 16.dp else 0.dp),
        style = manrope(23, 600, Cinema.text).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun AppPicture(picture: ImageBitmap?, modifier: Modifier, scale: ContentScale = ContentScale.Fit) {
    picture ?: return
    Image(picture, contentDescription = null, contentScale = scale, modifier = modifier)
}
