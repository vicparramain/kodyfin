package com.vesper.tv.ui.look

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Vesper Home's Ajustes with its own measurements (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit
 * contributors and Vesper Home contributors, MIT licence, assets/licenses/VesperHome-MIT.txt), from its SettingsActivity:
 * one sheet of two panels, the sections down a rail on its left and the focused one's options on its right, under a
 * header and over a bar of help. Its sizes come from its V.dp (a 960-wide screen: ours are twice them) and its own units
 * (a 1280-wide screen's: ours are one and a half times them), on the Board's 1920x1080.
 */
object SettingsSheet {
    /** The sheet: 824 dp wide in the middle of the screen, 28 units from its top and its foot, corners of 22 units. */
    const val LEFT = 136
    const val TOP = 42
    const val WIDTH = 1648
    const val HEIGHT = 996
    const val RADIUS = 33
    /** The rail: 258 dp. The pane takes the rest, after the 1 px line between them. */
    const val RAIL = 516
    const val PANE = WIDTH - RAIL - 1
    /** The pane's header (its title and the line under it) and its bar of help. */
    const val HEADER = 128
    const val HELP = 116
    /** Inside the pane's list (its ScrollView's padding): a row's ring and its sections' headings keep inside it. */
    const val LIST_X = 44
    const val LIST_TOP = 24
    const val LIST_BOTTOM = 28
    /** The pane's list's width: 1043 board pixels for its rows and grids. */
    const val LIST_W = PANE - 2 * LIST_X
    /** A grid's gap (the theme tiles' and the atmosphere pills'). */
    const val GRID_GAP = 14
    /** A row's value at its right is cut short beyond this (its free text: an account's name, a city). */
    const val VALUE_MAX = 560

    /** The rail's own darker glass (rgba(6,9,15,.27)) and the lines: the rail's, the one between the panels, the header's. */
    val railTint = Color(0x4606090F)
    val railLine = Color(0x16FFFFFF)
    val divider = Color(0x1CFFFFFF)
    val headerLine = Color(0x14FFFFFF)
    /** The bar of help's ground (rgba(0,0,0,.16)) and the pill a confirmation shows in. */
    val helpGround = Color(0x28000000)
    val sayGround = Color(0xF0141925)
    val sayRim = Color(0x40FFFFFF)
}

/**
 * The bar at the pane's foot (SettingsActivity's helpText, paneHint and sayPill): what the focused section or row is for,
 * the keys it takes, and a confirmation shown a moment in place of the help. Rows tell it with [helps]; [say] confirms.
 */
@Stable
class SettingsBar {
    var help by mutableStateOf<String?>(null)
        private set
    var hint by mutableStateOf("")
        private set
    /** The section's own help: a row with none of its own shows it. */
    var sectionHelp by mutableStateOf<String?>(null)
        private set
    /** The confirmation on show, and the last one, kept while it fades. */
    var said by mutableStateOf<Said?>(null)
        internal set
    var lastSaid by mutableStateOf("")
        private set
    private var serial by mutableIntStateOf(0)

    /** The focused piece's help and keys. */
    fun point(help: String?, hint: String) {
        this.help = help
        this.hint = hint
    }

    /** A section's row focused in the rail: its help, kept for its rows that have none of their own. */
    fun section(help: String?, hint: String) {
        sectionHelp = help
        point(help, hint)
    }

    /** A confirmation in the bar, 2.5 s ([long]: 4 s), as Vesper Home's sayPill. */
    fun say(text: String, long: Boolean = false) {
        lastSaid = text
        said = Said(text, long, ++serial)
    }

    class Said(val text: String, val long: Boolean, val serial: Int)
}

val LocalSettingsBar = staticCompositionLocalOf { SettingsBar() }

/** A piece of a settings pane tells the bar its [help] and [hint] while it has the focus, and as they change under it. */
fun Modifier.helps(help: String?, hint: String): Modifier = composed {
    val bar = LocalSettingsBar.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, help, hint) { if (focused) bar.point(help, hint) }
    onFocusChanged {
        focused = it.isFocused
        if (it.isFocused) bar.point(help, hint)
    }
}

/** OK on a piece of the sheet; [onFocus] hears the focus come and go (as the kit's own pieces take it). */
@Composable
private fun Modifier.pressed(onClick: () -> Unit, onFocus: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return onFocusChanged { onFocus(it.isFocused) }.clickable(source, null, onClick = onClick)
}

/** The rail's ground: its darker glass, rounded on the sheet's side. */
fun Modifier.railGround(): Modifier = drawBehind {
    val r = SettingsSheet.RADIUS.dp.toPx()
    val path = Path().apply {
        addRoundRect(RoundRect(0f, 0f, size.width, size.height, topLeftCornerRadius = CornerRadius(r),
            bottomLeftCornerRadius = CornerRadius(r)))
    }
    drawPath(path, SettingsSheet.railTint)
}

/** A thin line across a panel: the rail's under its brand and over its foot, the pane's under its header. */
@Composable
fun SheetLine(color: Color, modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(1.dp).drawBehind { drawRect(color) })
}

/**
 * The rail's head (SettingsActivity's brand row): Vesper's evening star and the sheet's name in tracked capitals, and the
 * version in a pill at its right.
 */
@Composable
fun RailBrand(title: String, version: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Spacer(Modifier.size(11.dp).drawBehind { drawCircle(Look.Brand.star) })
        }
        Caps(title, 20, Cinema.text.copy(alpha = .62f), Modifier.weight(1f).padding(start = 9.dp), tracking = .14f)
        BasicText(version, Modifier
            .padding(start = 12.dp)
            .drawBehind { rimmed(Color(0x16FFFFFF), 12.dp.toPx(), Color(0x1EFFFFFF), 2.dp.toPx()) }
            .padding(horizontal = 12.dp, vertical = 4.dp), style = manrope(20, 600, Color(0xB8F4F5F7)), maxLines = 1)
    }
}

/** A group's name over its sections (SettingsActivity's eyebrows): the household's own in the accent, the others quiet. */
@Composable
fun RailEyebrow(text: String, own: Boolean, first: Boolean, modifier: Modifier = Modifier) {
    val color = if (own) LocalLook.current.accent else Cinema.text.copy(alpha = .48f)
    Caps(text, 21, color, modifier.padding(start = 15.dp, top = if (first) 3.dp else 15.dp, bottom = 8.dp), tracking = .14f)
}

/**
 * A section in the rail (SettingsActivity's category rows): its icon and name, and a count or value at its right. The
 * section on show (its pane entered) keeps a quiet fill and rim; focused, the light fill inside the ring.
 */
@Composable
fun RailRow(label: String, icon: ImageVector, badge: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
            onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    RailRowFace(label, icon, badge, selected, p, modifier.pressed(onClick) { focused = it; onFocused(it) })
}

@Composable
internal fun RailRowFace(label: String, icon: ImageVector, badge: String?, selected: Boolean, p: Float, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    val lit = if (selected) 1f else p
    Row(modifier
        .fillMaxWidth()
        .height(64.dp)
        .drawBehind {
            val r = 20.dp.toPx()
            if (selected) rimmed(Color(0x18FFFFFF), r, Color(0x26FFFFFF), 2.dp.toPx(), 1f - p)
            cinemaSurface(r, p)
        }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, lerp(Cinema.text.copy(alpha = .62f), accent, lit), 28.dp)
        BasicText(label, Modifier.weight(1f).padding(start = 14.dp), style = manrope(22, 500, lerp(Cinema.text.copy(alpha = .80f),
            Cinema.text, lit)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!badge.isNullOrEmpty()) {
            BasicText(badge, Modifier.padding(start = 12.dp).widthIn(max = 170.dp), style = manrope(20, 600,
                Cinema.text.copy(alpha = .60f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The rail's foot (SettingsActivity's status line): a dot, the accent's when [on], and where Vesper stands. */
@Composable
fun RailStatus(text: String, on: Boolean, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    Row(modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(8.dp).drawBehind { drawCircle(if (on) accent else Cinema.text.copy(alpha = .30f)) })
        BasicText(text, Modifier.padding(start = 12.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .60f)), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The pane's header (SettingsActivity's paneTitle, paneSubtitle and close): the section's name, a line of what it holds,
 * and the ✕ that Back is (not a key's stop, as Vesper Home's).
 */
@Composable
fun PaneHeader(title: String, sub: String?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(SettingsSheet.HEADER.dp).padding(start = 48.dp, top = 32.dp, end = 36.dp, bottom = 24.dp)) {
        Column(Modifier.fillMaxWidth().padding(end = 72.dp)) {
            BasicText(title, style = manrope(31, 700, Cinema.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrEmpty()) {
                BasicText(sub, Modifier.padding(top = 3.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .62f)), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).size(48.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.close, Cinema.text.copy(alpha = .78f), 24.dp)
        }
    }
}

/**
 * The pane's list (SettingsActivity's ScrollView): what a section holds, in a column that scrolls under the focus inside
 * the pane, the focused piece kept clear of its edges; its padding keeps a ring and a heading inside it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PaneList(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides
        rememberKeepRoom(SettingsSheet.LIST_TOP.dp, SettingsSheet.LIST_BOTTOM.dp, scroll = scroll)) {
        Column(modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = SettingsSheet.LIST_X.dp, top = SettingsSheet.LIST_TOP.dp, end = SettingsSheet.LIST_X.dp,
                bottom = SettingsSheet.LIST_BOTTOM.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
}

/**
 * A section's heading in the pane (SettingsActivity.section, sectionWithValue): its name in the accent, its value at its
 * right; over a grid it starts at the grid's edge, over rows a little in. [first] the pane's first, with no room over it.
 */
@Composable
fun PaneSection(title: String, value: String? = null, first: Boolean = false, grid: Boolean = false, modifier: Modifier = Modifier) {
    SectionHeading(title, value, modifier.padding(start = if (grid) 3.dp else 15.dp, end = 3.dp,
        top = if (first) 0.dp else 18.dp, bottom = 9.dp))
}

/** A row's value that OK does not change (SettingsActivity's action rows): quiet, lit with the row, cut short when long. */
@Composable
fun RowValue(text: String, p: Float, modifier: Modifier = Modifier) {
    BasicText(text, modifier.padding(start = 28.dp).widthIn(max = SettingsSheet.VALUE_MAX.dp),
        style = manrope(20, 400, lerp(Color(0xB3FFFFFF), Color.White, p)), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A row that opens another page or screen: a chevron at its right. */
@Composable
fun RowChevron(p: Float, modifier: Modifier = Modifier) {
    Icon(Icons.chevron, lerp(Color(0x8CFFFFFF), Color.White, p), 24.dp, modifier.padding(start = 20.dp))
}

/**
 * A square button beside a row, a row's own height (Inicio's Mover): quiet glass at rest as the option chips, the light
 * fill and ring with the focus, its icon lit.
 */
@Composable
fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Box(modifier
        .semantics { contentDescription = label }
        .pressed(onClick) { focused = it; onFocused(it) }
        .size(66.dp)
        .drawBehind {
            val r = 20.dp.toPx()
            rimmed(Color(0x0EFFFFFF), r, Color(0x1AFFFFFF), 2.dp.toPx(), 1f - p)
            cinemaSurface(r, p)
        }, contentAlignment = Alignment.Center) {
        Icon(icon, lerp(Cinema.text.copy(alpha = .70f), Color.White, p), 26.dp)
    }
}

/** A card in a pane (SettingsActivity's cards: Storage, Backup): quiet glass with its rim, 28 round, its content inside. */
@Composable
fun SettingCard(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier
        .fillMaxWidth()
        .drawBehind { rimmed(Color(0x14FFFFFF), 28.dp.toPx(), Color(0x22FFFFFF), 2.dp.toPx()) }
        .padding(horizontal = 28.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** A card's text: its title, and its lines under it. */
@Composable
fun CardText(title: String, lines: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        BasicText(title, style = manrope(23, 600, Cinema.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!lines.isNullOrEmpty()) {
            BasicText(lines, Modifier.padding(top = 6.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .70f), line = 28))
        }
    }
}

/**
 * A grid of [columns] (the theme tiles' four, the scenes' three) [SettingsSheet.GRID_GAP] apart, each cell its share of the
 * width; a short last line keeps the cells' width.
 */
@Composable
fun <T> PaneGrid(items: List<T>, columns: Int, modifier: Modifier = Modifier, cell: @Composable RowScope.(index: Int, item: T) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SettingsSheet.GRID_GAP.dp)) {
        items.chunked(columns).forEachIndexed { line, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SettingsSheet.GRID_GAP.dp)) {
                row.forEachIndexed { at, item -> cell(line * columns + at, item) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * The pane's foot (SettingsActivity's help bar): what the focused piece is for, three lines at most, the keys it takes in
 * the hint's pill at the right, and a confirmation ([SettingsBar.say]) in its pill a moment in the help's place. [whole]
 * across a sheet with no rail (Aspecto de los subtítulos): both its corners round.
 */
@Composable
fun HelpBar(modifier: Modifier = Modifier, whole: Boolean = false) {
    val bar = LocalSettingsBar.current
    val said = bar.said
    val saying by animateFloatAsState(if (said != null) 1f else 0f, tween(if (said != null) 160 else 180), label = "say")
    LaunchedEffect(said) {
        if (said == null) return@LaunchedEffect
        delay(if (said.long) 4_000 else 2_500)
        if (bar.said === said) bar.said = null
    }
    Row(modifier
        .fillMaxWidth()
        .height(SettingsSheet.HELP.dp)
        .drawBehind {
            val r = SettingsSheet.RADIUS.dp.toPx()
            val path = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, bottomRightCornerRadius = CornerRadius(r),
                    bottomLeftCornerRadius = if (whole) CornerRadius(r) else CornerRadius.Zero))
            }
            drawPath(path, SettingsSheet.helpGround)
        }
        .padding(start = 48.dp, top = 12.dp, end = 36.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicText((bar.help ?: bar.sectionHelp).orEmpty(), Modifier.graphicsLayer { alpha = 1f - saying },
                style = manrope(20, 400, Cinema.text.copy(alpha = .76f), line = 27), maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (saying > .01f) {
                BasicText(bar.lastSaid, Modifier
                    .graphicsLayer { alpha = saying }
                    .drawBehind { rimmed(SettingsSheet.sayGround, 20.dp.toPx(), SettingsSheet.sayRim, 2.dp.toPx()) }
                    .padding(horizontal = 24.dp, vertical = 12.dp), style = manrope(20, 600, Cinema.text), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (bar.hint.isNotEmpty()) KeyHint(bar.hint, Modifier.padding(start = 18.dp))
    }
}
