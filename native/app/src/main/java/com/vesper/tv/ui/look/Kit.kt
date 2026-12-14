package com.vesper.tv.ui.look

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout

/**
 * The text's roles, one size, weight and tone each on every screen (look.md, rule 2), so the same kind of words never
 * change size or grey from one screen to the next (a title's facts and plot read the same on Inicio and on its page).
 * The tones are Look's four, the same in every theme: text, body, meta and quiet; never an alpha of its own.
 */
object Type {
    /**
     * A title's name where its logo would be (the spotlight, a title's page), as large as a logo stands: 84 for a short
     * name down to 64 for a long one, 56 or 44 over the open shelves ([compact]); one line compact, two at rest.
     */
    fun hero(name: String, compact: Boolean = false): TextStyle {
        val size = when {
            compact -> if (name.length > 24) 44 else 56
            name.length > 30 -> 64
            name.length > 22 -> 72
            else -> 84
        }
        return manrope(size, 800, Look.Dark.text, line = (size * .98f).toInt(), tracking = -.03f)
    }

    /** A place's name over its page: Películas, Mi lista, Juegos, Todas las apps, la Guía. */
    val placeTitle = manrope(48, 700, Look.Dark.text, line = 56, tracking = -0.015f)
    /** A sheet's or a dialog's title. */
    val sheetTitle = manrope(34, 700, Look.Dark.text, line = 42)
    /** A title's facts: 2023 · Drama · 1 h 36 min (the spotlight, a page). */
    val facts = manrope(26, 500, Look.Dark.body, line = 34)
    /** A plot, a description. */
    val plot = manrope(24, 400, Look.Dark.body, line = 34)
    /** What is there to be read at length (Leer más). */
    val reading = manrope(26, 400, Look.Dark.body, line = 38)
    /** A row's note after its name: Películas y series · 3 de 10. */
    val rowNote = manrope(24, 500, Look.Dark.body)
    /** A card's name, and its line under it (a year, a rating, a date). */
    val cardName = manrope(22, 600, Look.Dark.text, line = 28)
    val cardLine = manrope(21, 500, Look.Dark.meta, line = 26)
    /** A secondary line: a note under a setting, a part's small print. */
    val note = manrope(20, 500, Look.Dark.meta, line = 28)
    /** A choice's words ([SelectChip]), and a button's. */
    val chip = manrope(22, 600, Look.Dark.body)
    /** The keys a screen takes ([KeyHint]). */
    val hint = manrope(20, 500, Look.Dark.body, line = 26)
    /** The sentence where there is nothing ([EmptyState]): its title, and its line. */
    val emptyTitle = manrope(30, 700, Look.Dark.text, line = 38)
    val emptyLine = manrope(24, 500, Look.Dark.body, line = 34)
}

/** A row's heading's height on every screen (Inicio's shelves'). */
const val ROW_HEADING_H = 52

/**
 * A row's heading, the same on every screen (Inicio's shelves, a title's page, someone's, Mi lista, Buscar, Música,
 * Juegos): the AI's spark before an AI row's name ([spark]), its name in tracked capitals at 24, then its [note] and,
 * while the row holds the focus, where the focus stands in it ([at], [of]: "3 de 12"). It starts where it is placed.
 */
@Composable
fun RowHeading(title: String, modifier: Modifier = Modifier, note: String? = null, at: Int? = null, of: Int = 0,
               spark: Boolean = false) {
    val accent = LocalLook.current.accent
    val where = at?.takeIf { of > 1 }?.let { stringResource(R.string.shelf_position, it + 1, of) }
    val extra = listOfNotNull(note?.takeIf { it.isNotEmpty() }, where).joinToString("  ·  ")
    Row(modifier.height(ROW_HEADING_H.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spark) {
            Icon(Icons.spark, accent, 26.dp)
            Spacer(Modifier.width(12.dp))
        }
        Caps(title, 24, Look.Dark.text, Modifier.alignByBaseline(), tracking = .1f)
        if (extra.isNotEmpty()) {
            BasicText(extra, Modifier.alignByBaseline().padding(start = 20.dp), style = Type.rowNote, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Where a screen has nothing to show (empty, Jellyfin silent, a part that failed): a sentence on glass, never a blank nor
 * bare words (look.md, rule 11). [title] says what is so, [line] what to do or what comes; [icon] before them. Inside a
 * panel that is glass already ([onGlass] false: a page's list, Sonando's lyrics), the same words on the panel's own glass:
 * a second glass inside it read as a box in a box.
 */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, line: String? = null, icon: ImageVector? = null,
               onGlass: Boolean = true) {
    Row(modifier
        .widthIn(max = 1100.dp)
        .then(if (onGlass) Modifier.glass(32.dp).padding(horizontal = 40.dp, vertical = if (line != null) 34.dp else 28.dp)
              else Modifier.padding(horizontal = 18.dp, vertical = 8.dp)), verticalAlignment = Alignment.Top) {
        if (icon != null) {
            Icon(icon, Look.Dark.body, 32.dp, Modifier.padding(top = 3.dp))
            Spacer(Modifier.width(24.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(title, style = Type.emptyTitle)
            if (line != null) BasicText(line, style = Type.emptyLine)
        }
    }
}

/**
 * A card's words under it ([PosterCard]'s, Persona's and Música's cards): its [name] and its [line], one line each,
 * readable at rest and lit with the focus ([lit], 0 to 1).
 */
@Composable
fun CardWords(name: String, line: String?, lit: Float, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        BasicText(name, Modifier.fillMaxWidth(), style = Type.cardName.copy(color = lerp(Look.Dark.body, Look.Dark.text, lit)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line != null) {
            BasicText(line, Modifier.fillMaxWidth(), style = Type.cardLine.copy(color = lerp(Look.Dark.meta, Look.Dark.text, lit)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A choice among a few (a season, a filter, a group of channels, Música's tabs, a grid's order): one height and one
 * manner everywhere (look.md, rule 7). The one chosen ([on]) is lighter, never ringed in the accent, which read as a
 * second focus in Mono; the focus is the shared glass and ring, 4 % larger.
 */
@Composable
fun SelectChip(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null,
               opens: Boolean = false, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    SelectChipFace(label, on, { p.value }, modifier.pressed(onClick, null) { focused = it; onFocused(it) }, icon, opens)
}

/** [SelectChip] at a still focus [p] (the kit's board). */
@Composable
internal fun SelectChipFace(label: String, on: Boolean, p: Float, modifier: Modifier = Modifier, icon: ImageVector? = null,
                            opens: Boolean = false) =
    SelectChipFace(label, on, { p }, modifier, icon, opens)

/**
 * A choice's face: [icon] before its words where it has one (Ordenar's), and where it opens a list rather than choosing
 * ([opens]: Ordenar, Género), a chevron after them saying so.
 */
@Composable
private fun SelectChipFace(label: String, on: Boolean, p: () -> Float, modifier: Modifier, icon: ImageVector?, opens: Boolean) {
    Row(modifier
        .graphicsLayer { val s = 1f + Motion.zoom(Motion.ZOOM_PILL) * p(); scaleX = s; scaleY = s }
        .height(SELECT_H.dp)
        .drawBehind {
            val r = size.height / 2
            val focus = p()
            if (on) {
                drawRoundRect(CHIP_ON, cornerRadius = CornerRadius(r))
                innerRing(CHIP_ON_RIM.copy(alpha = CHIP_ON_RIM.alpha * (1f - focus)), r, 2.dp.toPx())
            } else {
                rimmed(CHIP_OFF, r, CHIP_OFF_RIM, 1.6.dp.toPx(), 1f - focus)
            }
            cinemaGlass(r, focus)
        }
        .padding(start = if (icon != null) 20.dp else 26.dp, end = if (opens) 18.dp else 26.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // The icons in the words' tone, read with the focus only where a chip has one
        val ink = if (icon == null && !opens) Look.Dark.body else if (on) Look.Dark.text else lerp(Look.Dark.body, Look.Dark.text, p())
        if (icon != null) {
            Icon(icon, ink, 24.dp)
            Spacer(Modifier.width(10.dp))
        }
        BasicText(label, style = Type.chip, maxLines = 1,
            color = { if (on) Look.Dark.text else lerp(Look.Dark.body, Look.Dark.text, p()) })
        if (opens) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.chevronDown, ink, 24.dp)
        }
    }
}

/** A [SelectChip]'s height, and its fills: the chosen one lighter, inside a brighter rim. */
const val SELECT_H = 52
internal val CHIP_ON = Color(0x2EFFFFFF)
internal val CHIP_ON_RIM = Color(0x3DFFFFFF)
private val CHIP_OFF = Color(0x12FFFFFF)
private val CHIP_OFF_RIM = Color(0x24FFFFFF)

/**
 * The keys a screen takes ("OK Abrir · ← Volver"): one pill everywhere, the top bar's glass (a tint over the video),
 * [icon] before the words. [lines] lets a panel's longer hint wrap, the pill then a rounded box.
 */
@Composable
fun KeyHint(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, lines: Int = 1) {
    Row(modifier
        .heightIn(min = HINT_H.dp)
        .glass((HINT_H / 2).dp, dense = true)
        .padding(start = if (icon != null) 20.dp else 24.dp, end = 24.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Icon(icon, Look.Dark.body, 22.dp)
        BasicText(text, style = Type.hint, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** A [KeyHint]'s height, the clock's capsule's. */
const val HINT_H = 52

/** How far a begun title is, under its facts: the same bar on the spotlight and on its page. */
@Composable
fun BegunBar(progress: Float, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Box(modifier.width(BEGUN_W.dp).height(6.dp).drawBehind {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(Look.Dark.track, cornerRadius = corner)
        drawRoundRect(look.accentOnArt, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = corner)
    })
}

private const val BEGUN_W = 260

/**
 * A list fading into its panel at an end where more of it lies past, as Vesper Home's scroll views do (their 32 dp fading
 * edges): a row or a word the edge cuts reads as more to come, never as something broken. [edge]: how far the fade
 * reaches, easing in (its square), so the sliver the edge cuts is all but gone; [across]: a row's left and right ends.
 * The layer is drawn again only as the list moves or a row takes the focus, and its fades are thin bands: nothing costs
 * anything per frame, over video too. The player's panels, Música's, Ajustes' rail, the ficha's seasons.
 */
fun Modifier.fadingEdges(state: ScrollableState, edge: Dp = EDGE_FADE.dp, across: Boolean = false): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = edge.toPx().coerceAtMost((if (across) size.width else size.height) / 4)
        val band = if (across) Size(fade, size.height) else Size(size.width, fade)
        if (state.canScrollBackward) {
            val brush = if (across) Brush.horizontalGradient(*EDGE_EASE, startX = 0f, endX = fade)
            else Brush.verticalGradient(*EDGE_EASE, startY = 0f, endY = fade)
            drawRect(brush, size = band, blendMode = BlendMode.DstIn)
        }
        if (state.canScrollForward) {
            val brush = if (across) Brush.horizontalGradient(*EDGE_EASE, startX = size.width, endX = size.width - fade)
            else Brush.verticalGradient(*EDGE_EASE, startY = size.height, endY = size.height - fade)
            drawRect(brush, topLeft = if (across) Offset(size.width - fade, 0f) else Offset(0f, size.height - fade), size = band,
                blendMode = BlendMode.DstIn)
        }
    }

/**
 * A row's window reaching [side] past each of its ends and [over] and [under] past its top and its foot, while the row is
 * laid out where it stood: a focused piece's zoom and ring and the edge's bump ([bumps]) show there, never cut by the
 * row's clip or by its fade's layer ([fadingEdges], which goes after it). Inside, the row keeps its pieces where they
 * were with as much more padding (the pills' rows, the ficha's seasons).
 */
fun Modifier.reachPast(side: Dp, over: Dp, under: Dp = over): Modifier = this.layout { measurable, constraints ->
    val x = side.roundToPx()
    val top = over.roundToPx()
    val foot = under.roundToPx()
    val wide = Constraints(
        maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * x else Constraints.Infinity,
        maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + top + foot else Constraints.Infinity)
    val placeable = measurable.measure(wide)
    layout((placeable.width - 2 * x).coerceAtLeast(0), (placeable.height - top - foot).coerceAtLeast(0)) {
        placeable.place(-x, -top)
    }
}

/** What a focused chip or pill needs past it: the edge's bump (6 dp) and its zoom (4 % of its width, half to a side). */
const val BUMP_ROOM = 10

/** How far a list fades into its edge ([fadingEdges]). */
const val EDGE_FADE = 36
/** The fade from the edge in, its square: the sliver the edge cuts all but gone, what follows coming into view smoothly. */
private val EDGE_EASE = arrayOf(0f to Color.Transparent, .25f to Color.Black.copy(alpha = .0625f), .5f to Color.Black.copy(alpha = .25f),
    .75f to Color.Black.copy(alpha = .5625f), 1f to Color.Black)
