package com.vesper.tv.ui.look

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

/**
 * Vesper Home's pieces with its own measurements (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit
 * contributors and Vesper Home contributors, MIT licence, assets/licenses/VesperHome-MIT.txt). Its sizes are its dp
 * on a 960-wide screen; ours are twice them on the Board's 1920. They come from its V.java (colours, focus, caps, the switch's colour), HomeActivity
 * (the spotlight's button and dots, the shelves' grid and cards, the dock), DetailsSheet (its pills, the credit pill,
 * the filter chips, the score, the poster tiles) and SettingsActivity (rows, switches, option chips, theme swatches,
 * section headings, the key hint).
 *
 * Each piece draws from its focus alone (p: 0 at rest, 1 focused). Its face is internal, so the PC shots' kit board can
 * draw it both ways side by side; its wrapper takes the focus and moves p as Vesper Home does, 160 ms, decelerating.
 * Vesper Home swaps a piece's background at once as it takes the focus; here the two crossfade over those 160 ms.
 */
object Cinema {
    /** V.java's colours: the text, the ink on a light fill, the glass and its lines, the focus ring. */
    val text = Color(0xFFF4F5F7)
    val ink = Color(0xFF111318)
    val glass = Color(0x14FFFFFF)
    val glassStrong = Color(0x1FFFFFFF)
    val line = Color(0x29FFFFFF)
    val hairline = Color(0x1AFFFFFF)
    val edgeLight = Color(0x3DFFFFFF)
    val focus = Color(0xE6F7F8FA)
    /** "● LIVE" (HomeActivity's red) and the Live TV tile's own. */
    val live = Color(0xFFFF6B6B)
    val liveTile = Color(0xFFFF7A7A)
    /** What dims Home under a modal sheet (DetailsSheet's overlay). */
    val overlay = Color(0xC205070C)
    /** Continue watching's dark grey-blue glass, at rest and focused (HomeActivity: CW_GLASS, CW_GLASS_FOCUS). */
    val cwGlass = Color(0xB81A1F2B)
    val cwGlassFocus = Color(0xD12E3444)
    /** Text over artwork keeps a soft shadow (Vesper Home's setShadowLayer: 4 dp, 1 dp down, 70 % black). */
    val shadow = Shadow(Color(0xB3000000), Offset(0f, 2f), 8f)

    const val FOCUS_MS = 160
    const val FADE_MS = 250
    /** V.FOCUS_ZOOM: every card, tile and button grows by the same 6 % (its CHANGELOG 1.3.1, "One focus zoom"). */
    const val ZOOM = .06f

    /** The shelves' grid (HomeActivity: EDGE 64, SHELF_GAP 12, CARD_PAD 3): the side margins, the gap, a ring's frame. */
    const val EDGE = 128
    const val GAP = 24
    const val PAD = 6
    /** The width between the margins. */
    const val SHELF = 1920 - 2 * EDGE
    /**
     * A landscape card (tileW, tileH): five whole ones between the margins, 16:9; the next one peeks in the margin. Vesper
     * Home fits seven, which the household found far too small to read from the sofa (13 December 2026).
     */
    const val TILE_W = (SHELF - 4 * GAP) / 5
    const val TILE_H = TILE_W * 9 / 16
    /** A Continue watching card (cwW): three whole ones between the margins (Vesper Home's four were as small). */
    const val CW_W = (SHELF - 2 * GAP) / 3
    const val CW_H = 144

    /**
     * V.switchOn: the fill of a switch that is on, clearly a colour. The accent made vivid; for a white or grey accent
     * the theme's; and when that is grey too (Mono), Ember's orange.
     */
    fun switchOn(accent: Color, theme: Color): Color = when {
        colourful(accent) -> vivid(accent)
        colourful(theme) -> vivid(theme)
        else -> EMBER
    }

    private val EMBER = Color(0xFFFFA45C)

    /** Has a colour to speak of, not a white or a grey (V.colourful): HSV saturation at least 0.1. */
    private fun colourful(c: Color): Boolean {
        val max = maxOf(c.red, c.green, c.blue)
        return max > 0f && max - minOf(c.red, c.green, c.blue) >= .1f * max
    }

    /** The same hue at least 45 % saturated and 85 % bright, opaque (V.vivid). */
    private fun vivid(c: Color): Color {
        var r = c.red
        var g = c.green
        var b = c.blue
        var max = maxOf(r, g, b)
        if (max <= 0f) return EMBER
        if (max < .85f) {
            val f = .85f / max
            r *= f; g *= f; b *= f
            max = .85f
        }
        val min = minOf(r, g, b)
        if (max - min < .45f * max && max > min) {
            val k = .45f * max / (max - min)
            r = max - (max - r) * k; g = max - (max - g) * k; b = max - (max - b) * k
        }
        return Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }
}

/** Android's DecelerateInterpolator, Vesper Home's focus and fades. */
private val Decelerate = Easing { 1f - (1f - it) * (1f - it) }

/** A piece's focus, 0 to 1, as Vesper Home moves it: [ms] (its 160), decelerating. */
@Composable
fun cinemaFocus(focused: Boolean, ms: Int = Cinema.FOCUS_MS): State<Float> =
    animateFloatAsState(if (focused) 1f else 0f, tween(ms, easing = Decelerate), label = "cinema")

/** A piece's scale with the focus: Vesper Home's [by], none with Menos animaciones. */
private fun zoom(by: Float, p: Float) = 1f + Motion.zoom(by) * p

/** OK on a piece, and its long press when it has one; [onFocus] hears the focus come and go. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.press(onClick: () -> Unit, onLongClick: (() -> Unit)?, onFocus: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return onFocusChanged { onFocus(it.isFocused) }.then(
        if (onLongClick == null) Modifier.clickable(source, null, onClick = onClick)
        else Modifier.combinedClickable(source, null, onLongClick = onLongClick, onClick = onClick),
    )
}

/** A fill and a rim inside its edge (Android's GradientDrawable: the stroke within the bounds), faded by [alpha]. */
fun DrawScope.rimmed(fill: Color, radius: Float, rim: Color = Color.Transparent, line: Float = 0f, alpha: Float = 1f) {
    if (alpha <= .01f) return
    drawRoundRect(fill.copy(alpha = fill.alpha * alpha), cornerRadius = CornerRadius(radius))
    if (line > 0f && rim.alpha > 0f) innerRing(rim.copy(alpha = rim.alpha * alpha), radius, line)
}

/**
 * Vesper Home's focused glass (HomeActivity.focusGlass; DetailsSheet's pills and chips): light at the top fading into
 * dark glass, inside a bright 1.5 dp ring; faded in by [p].
 */
fun DrawScope.cinemaGlass(radius: Float, p: Float) {
    if (p <= .01f) return
    drawRoundRect(FOCUS_GLASS, cornerRadius = CornerRadius(radius), alpha = p)
    innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), radius, 3.dp.toPx())
}

/** The focus glass's light, made once: a brush made as it draws was a new one each frame of a focus's 160 ms. */
private val FOCUS_GLASS = Brush.verticalGradient(listOf(Color(0x28FFFFFF), Color(0x760C1018)))

/** Settings' focused row or chip (V.cinemaSurface, focused): a light fill inside a 1.4 dp ring; faded in by [p]. */
fun DrawScope.cinemaSurface(radius: Float, p: Float) {
    if (p <= .01f) return
    drawRoundRect(Color(0x26FFFFFF), cornerRadius = CornerRadius(radius), alpha = p)
    innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), radius, 2.8.dp.toPx())
}

/** A card's or a dock tile's focus: the 1.5 dp ring round its frame, faded in by [p]. */
fun DrawScope.cinemaRing(radius: Float, p: Float) {
    if (p <= .01f) return
    innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), radius, 3.dp.toPx())
}

/** V.caps: bold capitals tracked .14 em, the eyebrows and the row and section headings. */
@Composable
fun Caps(text: String, size: Int, color: Color, modifier: Modifier = Modifier, shadow: Boolean = false, tracking: Float = .14f) {
    val style = manrope(size, 700, color, tracking = tracking)
    BasicText(text.uppercase(), modifier, style = if (shadow) style.copy(shadow = Cinema.shadow) else style, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

/** A shelf's heading (HomeActivity.header): its name in caps, and after it a lighter line ("2 de 5", "porque viste…"). */
@Composable
fun RowHeading(title: String, extra: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.padding(horizontal = Cinema.EDGE.dp)) {
        Caps(title, 21, Cinema.text.copy(alpha = .85f), Modifier.alignByBaseline())
        if (!extra.isNullOrEmpty()) {
            BasicText(extra, Modifier.alignByBaseline().padding(start = 18.dp), style = manrope(20, 500, Cinema.text.copy(alpha = .78f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A settings section's heading (SettingsActivity.sectionWithValue): its name in the accent, in tracked capitals at 21
 * (look.md 2: headings 21 to 24), its value at the right.
 */
@Composable
fun SectionHeading(title: String, value: String? = null, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    Row(modifier.fillMaxWidth()) {
        Caps(title, 21, accent, Modifier.weight(1f).alignByBaseline())
        if (value != null) BasicText(value, Modifier.alignByBaseline(), style = manrope(20, 600, accent), maxLines = 1)
    }
}

/** The spotlight's one button, More info's (HomeActivity.styleSpotBtn): quiet glass, Vesper Home's focus. */
@Composable
fun SpotButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier,
               onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    SpotButtonFace(label, icon, { p.value }, modifier.press(onClick, null) { focused = it; onFocused(it) })
}

/** [SpotButtonFace] at a still focus [p] (the kit's shots). */
@Composable
internal fun SpotButtonFace(label: String, icon: ImageVector?, p: Float, modifier: Modifier = Modifier) =
    SpotButtonFace(label, icon, { p }, modifier)

/**
 * Más info's face, its focus [p] read only where it is drawn: a focus coming or going composes nothing again. Its words and
 * glyph at 70 % at rest, whole with the focus, as one layer's alpha.
 */
@Composable
internal fun SpotButtonFace(label: String, icon: ImageVector?, p: () -> Float, modifier: Modifier = Modifier) {
    Row(modifier
        .graphicsLayer { val s = zoom(Cinema.ZOOM, p()); scaleX = s; scaleY = s }
        .height(52.dp)
        .drawBehind {
            val r = size.height / 2
            val focus = p()
            rimmed(Color(0x280A0E16), r, Cinema.line, 1.7.dp.toPx(), 1f - focus)
            cinemaGlass(r, focus)
        }
        .padding(start = 22.dp, end = 26.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.graphicsLayer {
            alpha = .70f + .30f * p()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon != null) Icon(icon, Cinema.text, 22.dp)
            BasicText(label, style = manrope(21, 600, Cinema.text), maxLines = 1)
        }
    }
}

/**
 * The spotlight's page dots (HomeActivity.updateSpotDots): a dot for each pick, the current one long, its accent filling
 * from the left as the carousel's wait runs ([run], 0 to 1, read only where it is drawn; 1 where it does not move). Vesper
 * Home draws seven at most and puts two picks on one dot past seven: the TV's eight picks shared the first one, which
 * seemed not to move on (the user, 13 December 2026). Past [SpotDotsWindow.MOST], a window of them follows the pick, the
 * dot at an edge with more beyond it smaller.
 */
@Composable
fun SpotDots(count: Int, index: Int, modifier: Modifier = Modifier, run: () -> Float = { 1f }) {
    if (count < 2) return
    val accent = LocalLook.current.accent
    val window = SpotDotsWindow.of(count, index)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        for (pick in window) {
            val on by animateFloatAsState(if (pick == index) 1f else 0f, tween(Cinema.FADE_MS, easing = Decelerate), label = "dot")
            val side = if (SpotDotsWindow.edge(window, count, pick)) 7 else 10
            Spacer(Modifier
                .width((side + 22 * on).dp)
                .height(side.dp)
                .drawBehind {
                    val corner = CornerRadius(size.height / 2)
                    drawRoundRect(Color(0x73FFFFFF), cornerRadius = corner)
                    if (on <= 0f) return@drawBehind
                    val tone = accent.copy(alpha = on)
                    val filled = if (pick == index) run().coerceIn(0f, 1f) else 1f
                    // The fill cut from the whole dot: drawn ten times a second while the wait runs, nothing made as it draws
                    if (filled >= 1f) drawRoundRect(tone, cornerRadius = corner)
                    else if (filled > 0f) clipRect(right = size.width * filled) { drawRoundRect(tone, cornerRadius = corner) }
                })
        }
    }
}

/** Which picks [SpotDots] draws a dot for. */
object SpotDotsWindow {
    /** Inicio's carousel holds eight picks and Para esta noche: one dot each, and room to spare. */
    const val MOST = 9

    /** The picks with a dot: every one, or [MOST] around [index], the pick in their middle where it can be. */
    fun of(count: Int, index: Int): IntRange {
        val shown = minOf(count, MOST)
        val first = (index - shown / 2).coerceIn(0, count - shown)
        return first until first + shown
    }

    /** Whether [pick]'s dot is at an edge of [window] with more picks beyond it. */
    fun edge(window: IntRange, count: Int, pick: Int): Boolean =
        pick == window.first && window.first > 0 || pick == window.last && window.last < count - 1
}

/** A sheet's action (DetailsSheet's pills: Reproducir, Tráiler, Mi lista…): [primary] the first, a little lighter. */
@Composable
fun ActionPill(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false,
               onLongClick: (() -> Unit)? = null, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    ActionPillFace(label, icon, primary, p, modifier.press(onClick, onLongClick) { focused = it; onFocused(it) })
}

@Composable
internal fun ActionPillFace(label: String, icon: ImageVector?, primary: Boolean, p: Float, modifier: Modifier = Modifier) {
    val ink = lerp(Cinema.text.copy(alpha = .80f), Cinema.text, p)
    Row(modifier
        .graphicsLayer { val s = zoom(.04f, p); scaleX = s; scaleY = s }
        .height(68.dp)
        .drawBehind {
            val r = size.height / 2
            rimmed(Color(if (primary) 0x26FFFFFF else 0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .padding(start = 28.dp, end = 30.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (icon != null) Icon(icon, ink, 22.dp)
        BasicText(label, style = manrope(22, 700, ink), maxLines = 1)
    }
}

/** A credit over a sheet's logo, its director's (DetailsSheet's credit pill): OK opens the person. */
@Composable
fun CreditPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    CreditPillFace(text, p, modifier.press(onClick, null) { focused = it; onFocused(it) })
}

@Composable
internal fun CreditPillFace(text: String, p: Float, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    Box(modifier
        .graphicsLayer { val s = zoom(.05f, p); scaleX = s; scaleY = s }
        .drawBehind {
            val r = minOf(22.dp.toPx(), size.height / 2)
            rimmed(Color(0x18FFFFFF), r, Color(0x3CFFFFFF), 1.6.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .padding(horizontal = 18.dp, vertical = 6.dp)) {
        Caps(text, 20, lerp(accent, Cinema.text, p))
    }
}

/** A filter over a list (DetailsSheet's person filters: Todo, Películas (12)…): [active] the one applied. */
@Composable
fun FilterChip(label: String, active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    FilterChipFace(label, active, p, modifier.press(onClick, null) { focused = it; onFocused(it) })
}

@Composable
internal fun FilterChipFace(label: String, active: Boolean, p: Float, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    val ink = if (active) Cinema.text else lerp(Cinema.text.copy(alpha = .72f), Cinema.text, p)
    Box(modifier
        .graphicsLayer { val s = zoom(.05f, p); scaleX = s; scaleY = s }
        .height(44.dp)
        .drawBehind {
            val r = size.height / 2
            if (active) rimmed(Color(0x28FFFFFF), r, accent.copy(alpha = .72f), 2.2.dp.toPx(), 1f - p)
            else rimmed(Color(0x14FFFFFF), r, Color(0x2EFFFFFF), 1.6.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = manrope(20, 600, ink), maxLines = 1)
    }
}

/**
 * A title's rating (DetailsSheet's score box): its source in caps, the value in the accent, a line under it; [icon] before
 * the value in the accent too (its star: "★ 8.0"). Its glass is the top bar's (the clock's capsule): on a page it stands
 * over the bare artwork, often its brightest part, where a sheet's clear tint left it faint.
 */
@Composable
fun ScoreBox(value: String, sub: String?, modifier: Modifier = Modifier, label: String = "TMDB", icon: ImageVector? = null) {
    val accent = LocalLook.current.accent
    Column(modifier
        .glass(28.dp, dense = true)
        .padding(horizontal = 28.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Caps(label, 20, Cinema.text.copy(alpha = .6f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, accent, 30.dp)
            BasicText(value, style = manrope(36, 800, accent), maxLines = 1)
        }
        if (sub != null) BasicText(sub, style = manrope(20, 500, Cinema.text.copy(alpha = .58f)), maxLines = 1)
    }
}

/** The thin line between a sheet's parts (DetailsSheet's divider). */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(2.dp).background(Color(0x22FFFFFF)))
}

/** The keys a pane takes, at its foot (SettingsActivity's paneHint): "→ Editar · Atrás Cerrar". */
@Composable
fun KeyHint(text: String, modifier: Modifier = Modifier) {
    BasicText(text, modifier
        .drawBehind { rimmed(Color(0x14FFFFFF), 12.dp.toPx(), Color(0x1EFFFFFF), 2.dp.toPx()) }
        .padding(horizontal = 16.dp, vertical = 6.dp), style = manrope(20, 500, Cinema.text.copy(alpha = .66f)), maxLines = 1)
}

/** A progress line along a picture's foot: [fill] over [track], [radius] its ends. */
@Composable
private fun Bar(progress: Float, fill: Color, track: Color, radius: Dp, modifier: Modifier) {
    Spacer(modifier.fillMaxWidth().height(5.dp).drawBehind {
        val corner = CornerRadius(radius.toPx())
        drawRoundRect(track, cornerRadius = corner)
        drawRoundRect(fill, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = corner)
    })
}

/** A poster card's name and line: 20 under the poster (clear of the focused one's ring), each in one line. */
private const val POSTER_WORDS_GAP = 20
private const val POSTER_NAME_H = 28
private const val POSTER_LINE_H = 26

/** The standard poster card from its poster's top to its line's foot, its line's room kept where it has none. */
val POSTER_CARD_H = CardShape.POSTER.h + POSTER_WORDS_GAP + POSTER_NAME_H + POSTER_LINE_H

/**
 * The standard poster card where a poster has its words under it (look.md: Persona's rows, the ficha's Más como esta):
 * Inicio's poster ([LiftCard], CardShape.POSTER: 6 % larger with the focus, the ring 6 px round it) and under it, at its
 * left, its [name] and its [line] (a year, a rating, a date), one line each, readable at rest and full with the focus.
 * [card] goes on the poster, which takes the focus (a row's RowFocus.card); [art] fills it.
 */
@Composable
fun PosterCard(name: String, line: String?, onClick: () -> Unit, modifier: Modifier = Modifier, card: Modifier = Modifier,
               onLongClick: (() -> Unit)? = null, onFocused: (Boolean) -> Unit = {}, art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(modifier
        // Over its neighbours while it has the focus, its zoom and ring with it
        .zIndex(if (focused) 1f else 0f)
        .onFocusChanged {
            if (it.hasFocus != focused) {
                focused = it.hasFocus
                onFocused(it.hasFocus)
            }
        }
        .size(CardShape.POSTER.w.dp, POSTER_CARD_H.dp)) {
        LiftCard(CardShape.POSTER, onClick = onClick, modifier = card, onLongClick = onLongClick, art = {}, overlay = art)
        PosterWords(name, line, lit)
    }
}

/** [PosterCard] drawn as the focus [p] would have it (the kit's board). */
@Composable
internal fun PosterCardFace(name: String, line: String?, p: Float, art: @Composable BoxScope.() -> Unit) {
    val shape = CardShape.POSTER
    val surface = LocalLook.current.surface
    Column(Modifier.zIndex(p).size(shape.w.dp, POSTER_CARD_H.dp)) {
        Box(Modifier
            .zIndex(1f)
            .size(shape.w.dp, shape.h.dp)
            .graphicsLayer { val s = zoom(Cinema.ZOOM, p); scaleX = s; scaleY = s }
            .drawWithContent {
                drawContent()
                // LiftCard's ring: 3 px, 6 px round the poster, its corners the poster's and that much more
                val pad = Cinema.PAD.dp.toPx()
                val ring = 3.dp.toPx()
                if (p > .01f) drawRoundRect(Cinema.focus.copy(alpha = Cinema.focus.alpha * p),
                    topLeft = Offset(-pad + ring / 2, -pad + ring / 2), size = Size(size.width + 2 * pad - ring, size.height + 2 * pad - ring),
                    cornerRadius = CornerRadius(shape.radius.dp.toPx() + pad - ring / 2), style = Stroke(ring))
            }) {
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(shape.radius.dp)).background(surface), content = art)
        }
        PosterWords(name, line, p)
    }
}

/** A poster card's [name] and [line] under its poster, light as the card takes the focus ([lit]). */
@Composable
private fun PosterWords(name: String, line: String?, lit: Float) {
    val look = LocalLook.current
    Spacer(Modifier.height(POSTER_WORDS_GAP.dp))
    BasicText(name, Modifier.fillMaxWidth().zIndex(2f), style = manrope(22, 600, lerp(look.body, Cinema.text, lit), line = POSTER_NAME_H),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (line != null) {
        BasicText(line, Modifier.fillMaxWidth().zIndex(2f), style = manrope(21, 500, lerp(look.meta, Cinema.text, lit), line = POSTER_LINE_H),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A landscape card of the shelves' grid (HomeActivity.makeTitleCard): its picture rounded, its name and year shown only
 * with the focus, its progress along its foot, the ring round its frame. [art] fills the picture.
 */
@Composable
fun TitleCard(caption: String, onClick: () -> Unit, modifier: Modifier = Modifier, progress: Float = 0f,
              onLongClick: (() -> Unit)? = null, onFocused: (Boolean) -> Unit = {}, art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    TitleCardFace(caption, progress, { p.value }, modifier.press(onClick, onLongClick) { focused = it; onFocused(it) }, art)
}

/** [TitleCardFace] at a still focus [p] (the kit's shots). */
@Composable
internal fun TitleCardFace(caption: String, progress: Float, p: Float, modifier: Modifier = Modifier, art: @Composable BoxScope.() -> Unit) =
    TitleCardFace(caption, progress, { p }, modifier, art)

/** A landscape card's face, its focus [p] read only where it is drawn: a focus coming or going composes nothing again. */
@Composable
internal fun TitleCardFace(caption: String, progress: Float, p: () -> Float, modifier: Modifier = Modifier,
                           art: @Composable BoxScope.() -> Unit) {
    val accent = LocalLook.current.accent
    Box(modifier
        .size((Cinema.TILE_W + 2 * Cinema.PAD).dp, (Cinema.TILE_H + 2 * Cinema.PAD).dp)
        .graphicsLayer { val s = zoom(Cinema.ZOOM, p()); scaleX = s; scaleY = s }
        .drawWithContent { drawContent(); cinemaRing(28.dp.toPx(), p()) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(Cinema.TILE_W.dp, Cinema.TILE_H.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF151822))) {
            art()
            // Its name always, at a size the sofa reads: Vesper Home shows it only with the focus, at 19 px, and the household
            // could not tell the cards apart (13 December 2026)
            if (caption.isNotEmpty()) {
                Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(92.dp).background(CAPTION_SCRIM))
                BasicText(caption, Modifier.align(Alignment.BottomStart)
                    .padding(start = 18.dp, end = 18.dp, bottom = if (progress > 0f) 20.dp else 14.dp),
                    style = manrope(25, 700, Cinema.text).copy(shadow = Cinema.shadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (progress > 0f) {
                Bar(progress, accent, Color(0x59FFFFFF), 3.dp, Modifier.align(Alignment.BottomCenter).padding(start = 18.dp, end = 18.dp, bottom = 8.dp))
            }
        }
    }
}

/**
 * Continue watching's card (HomeActivity.fillContinue): dark glass, its thumbnail at the left with the progress along
 * its foot, the title and a line ("T2:E5 · Cuarto oscuro", "Quedan 1 h 12 min"). A line too long ends in an ellipsis:
 * Vesper Home scrolls it while focused, and nothing scrolls by itself here (CLAUDE.md). [art] fills the thumbnail.
 */
@Composable
fun ContinueCard(title: String, line: String?, onClick: () -> Unit, modifier: Modifier = Modifier, progress: Float = 0f,
                 onLongClick: (() -> Unit)? = null, onFocused: (Boolean) -> Unit = {}, art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    ContinueCardFace(title, line, progress, { p.value }, modifier.press(onClick, onLongClick) { focused = it; onFocused(it) }, art)
}

/** [ContinueCardFace] at a still focus [p] (the kit's shots). */
@Composable
internal fun ContinueCardFace(title: String, line: String?, progress: Float, p: Float, modifier: Modifier = Modifier,
                              art: @Composable BoxScope.() -> Unit) = ContinueCardFace(title, line, progress, { p }, modifier, art)

/** Seguir viendo's card's face, its focus [p] read only where it is drawn: a focus coming or going composes nothing again. */
@Composable
internal fun ContinueCardFace(title: String, line: String?, progress: Float, p: () -> Float, modifier: Modifier = Modifier,
                              art: @Composable BoxScope.() -> Unit) {
    val accent = LocalLook.current.accent
    Row(modifier
        .graphicsLayer { val s = zoom(Cinema.ZOOM, p()); scaleX = s; scaleY = s }
        .size(Cinema.CW_W.dp, Cinema.CW_H.dp)
        .drawBehind {
            val r = 28.dp.toPx()
            val focus = p()
            drawRoundRect(lerp(Cinema.cwGlass, Cinema.cwGlassFocus, focus), cornerRadius = CornerRadius(r))
            innerRing(lerp(Cinema.line, Cinema.focus, focus), r, (2f + focus).dp.toPx())
        }
        .padding(start = 16.dp, end = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(180.dp, 112.dp).clip(RoundedCornerShape(20.dp)).background(Color(0x1AFFFFFF))) {
            art()
            if (progress > 0f) {
                Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp).background(BAR_SCRIM))
                Bar(progress, accent, Color(0x40FFFFFF), 0.dp, Modifier.align(Alignment.BottomCenter))
            }
        }
        Column(Modifier.padding(start = 22.dp)) {
            BasicText(title, style = manrope(29, 700, Cinema.text).copy(shadow = Cinema.shadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line != null) {
                BasicText(line, Modifier.padding(top = 8.dp), style = manrope(23, 500, Cinema.text.copy(alpha = .88f)).copy(shadow = Cinema.shadow),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * A tile of the dock (HomeActivity.dockIconWrap): a rounded square under a glass cap and its light rim, dimmed a little
 * at rest; with the focus the cap clears, the tile rises 2 dp and grows 6 %, and the ring comes round its frame. In a
 * Row spaced 8 apart, as the dock's, the pictures stand 20 apart, Vesper Home's 10 dp. [art] fills the square.
 */
@Composable
fun DockTile(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null,
             onFocused: (Boolean) -> Unit = {}, art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    DockTileFace({ p.value }, modifier.semantics { contentDescription = label }.press(onClick, onLongClick) { focused = it; onFocused(it) }, art)
}

/** [DockTileFace] at a still focus [p] (the kit's shots). */
@Composable
internal fun DockTileFace(p: Float, modifier: Modifier = Modifier, art: @Composable BoxScope.() -> Unit) = DockTileFace({ p }, modifier, art)

/** A dock tile's face, its focus [p] read only where it is drawn: a walk along the dock composes no tile again. */
@Composable
internal fun DockTileFace(p: () -> Float, modifier: Modifier = Modifier, art: @Composable BoxScope.() -> Unit) {
    Box(modifier
        .size(88.dp)
        .graphicsLayer {
            val focus = p()
            val s = zoom(Cinema.ZOOM, focus); scaleX = s; scaleY = s
            translationY = -4.dp.toPx() * focus * Motion.moves
        }
        .drawWithContent { drawContent(); cinemaRing(26.dp.toPx(), p()) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(76.dp).graphicsLayer { alpha = .82f + .18f * p() }.clip(RoundedCornerShape(20.dp)), content = art)
        Spacer(Modifier.size(76.dp).graphicsLayer { alpha = 1f - .6f * p() }.drawBehind {
            val r = 20.dp.toPx()
            drawRoundRect(DOCK_CAP, cornerRadius = CornerRadius(r))
            innerRing(Cinema.edgeLight, r, 1.5.dp.toPx())
        })
    }
}

/** The pictures' and the tiles' gradients, made once rather than as each card is composed or drawn. */
private val CAPTION_SCRIM = Brush.verticalGradient(listOf(Color(0x0006080E), Color(0xD906080E)))
private val BAR_SCRIM = Brush.verticalGradient(listOf(Color.Transparent, Color(0x8C000000)))
private val DOCK_CAP = Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color(0x05FFFFFF), Color(0x00FFFFFF), Color(0x10FFFFFF)))

/** The dock's thin rule before its own tiles (HomeActivity.fillDock): in the dock's Row spaced 8, 14 on each side. */
@Composable
fun DockRule(modifier: Modifier = Modifier) {
    Spacer(modifier.padding(horizontal = 6.dp).size(2.dp, 44.dp).background(Color(0x33FFFFFF), RoundedCornerShape(1.dp)))
}

/** The dock's All apps tile (HomeActivity.fillDock): a three-by-three grid of rounded squares on glass. */
@Composable
fun BoxScope.AppsTileArt() {
    Spacer(Modifier.matchParentSize().background(Color(0x1DFFFFFF)).drawBehind {
        val cell = 8.dp.toPx()
        val gap = 6.dp.toPx()
        val whole = 3 * cell + 2 * gap
        val left = (size.width - whole) / 2
        val top = (size.height - whole) / 2
        for (row in 0 until 3) for (col in 0 until 3) {
            drawRoundRect(Cinema.text, Offset(left + col * (cell + gap), top + row * (cell + gap)), Size(cell, cell),
                CornerRadius(2.dp.toPx()))
        }
    })
}

/** The line under the dock (HomeActivity.updateDockCaption): what is below, or the focused tile's name; [strong] with one. */
@Composable
fun DockCaption(text: String, strong: Boolean, modifier: Modifier = Modifier) {
    BasicText(text, modifier, style = manrope(21, 500, Cinema.text.copy(alpha = if (strong) .92f else .80f))
        .copy(shadow = Shadow(Color(0xB3000000), Offset(0f, 3f), 16f), textAlign = TextAlign.Center), maxLines = 1)
}

/**
 * A row of a settings pane (SettingsActivity.rowBase): its name, and at its right what [trailing] draws with the row's
 * focus (a [Toggle], a [ChoiceValue]). Focused, the light fill inside the ring.
 */
@Composable
fun SettingRow(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null,
               onFocused: (Boolean) -> Unit = {}, trailing: @Composable RowScope.(Float) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    SettingRowFace(title, p, modifier.press(onClick, onLongClick) { focused = it; onFocused(it) }, trailing)
}

@Composable
internal fun SettingRowFace(title: String, p: Float, modifier: Modifier = Modifier, trailing: @Composable RowScope.(Float) -> Unit = {}) {
    Row(modifier
        .fillMaxWidth()
        .height(66.dp)
        .drawBehind { cinemaSurface(20.dp.toPx(), p) }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f), style = manrope(23, 500, Cinema.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing(p)
    }
}

/** A row's value that Left and Right change (SettingsActivity.choice): "‹  Valor  ›" while focused. */
@Composable
fun ChoiceValue(text: String, p: Float, modifier: Modifier = Modifier) {
    BasicText(if (p > .5f) "‹  $text  ›" else text, modifier.padding(start = 28.dp),
        style = manrope(20, 600, lerp(Color(0xCCFFFFFF), Color.White, p)), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * A switch (SettingsActivity.switchRow): on, filled with a clear colour ([Cinema.switchOn]) and a dark knob at the right;
 * off, an empty outline and a dim knob at the left; the knob crossing in 150 ms.
 */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val k by animateFloatAsState(if (on) 1f else 0f, tween(150), label = "toggle")
    val fill = Cinema.switchOn(look.accent, Color(look.theme.accent))
    Spacer(modifier.padding(start = 24.dp).size(66.dp, 36.dp).drawBehind {
        val r = size.height / 2
        rimmed(Color(0x14FFFFFF), r, Color(0x73FFFFFF), 2.25.dp.toPx(), 1f - k)
        drawRoundRect(fill.copy(alpha = k), cornerRadius = CornerRadius(r))
        val knob = 27.dp.toPx()
        val x = 4.5.dp.toPx() + 30.dp.toPx() * k
        drawCircle(lerp(Color(0xA6FFFFFF), Cinema.ink, k), knob / 2, Offset(x + knob / 2, size.height / 2))
    })
}

/**
 * One of a setting's choices in a grid of four (SettingsActivity's atmosphere pills): chosen, the accent with dark words,
 * and a white ring round it with the focus; else quiet glass, the light fill and ring with the focus.
 */
@Composable
fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    OptionChipFace(label, selected, p, modifier.press(onClick, null) { focused = it; onFocused(it) })
}

@Composable
internal fun OptionChipFace(label: String, selected: Boolean, p: Float, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    val ink = if (selected) Cinema.ink else lerp(Cinema.text.copy(alpha = .80f), Color.White, p)
    // V.dp(32): the atmosphere pills are lower than the theme tiles (V.dp(34))
    Box(modifier
        .height(64.dp)
        .drawBehind {
            val r = 20.dp.toPx()
            if (selected) {
                drawRoundRect(accent, cornerRadius = CornerRadius(r))
                if (p > .01f) innerRing(Color.White.copy(alpha = p), r, 3.6.dp.toPx())
            } else {
                rimmed(Color(0x0EFFFFFF), r, Color(0x1AFFFFFF), 2.dp.toPx(), 1f - p)
                cinemaSurface(r, p)
            }
        }
        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = manrope(20, 600, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A theme in the grid of eight (SettingsActivity.buildLook): its dot, the accent into its ground, and its name; chosen,
 * a ring in its own accent; focused, the light fill and ring.
 */
@Composable
fun ThemeSwatch(theme: Theme, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    ThemeSwatchFace(theme, selected, p, modifier.press(onClick, null) { focused = it; onFocused(it) })
}

@Composable
internal fun ThemeSwatchFace(theme: Theme, selected: Boolean, p: Float, modifier: Modifier = Modifier) {
    val accent = Color(theme.accent)
    val ink = if (selected) Color.White else lerp(Cinema.text.copy(alpha = .78f), Color.White, p)
    Row(modifier
        .height(68.dp)
        .drawBehind {
            val r = 20.dp.toPx()
            if (selected) rimmed(Color(0x22FFFFFF), r, accent, 2.6.dp.toPx(), 1f - p)
            else rimmed(Color(0x0EFFFFFF), r, Color(0x1AFFFFFF), 2.dp.toPx(), 1f - p)
            cinemaSurface(r, p)
        }
        .padding(start = 18.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(30.dp).drawBehind {
            drawCircle(Brush.linearGradient(listOf(accent, Color(theme.ground))))
            drawCircle(Color(0x55FFFFFF), size.minDimension / 2 - .8.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        })
        BasicText(theme.title, Modifier.padding(start = 16.dp), style = manrope(21, 500, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Vesper Home's nudge (HomeActivity.nudge): Left on a row's [first] card or Right on its [last] keeps the focus in the
 * row and bumps the card 3 dp that way and back, instead of leaving the row. Menos animaciones keeps the stop, not the bump.
 */
fun Modifier.nudge(first: Boolean, last: Boolean): Modifier = composed {
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val right = event.key == Key.DirectionRight
        if (!(right && last || event.key == Key.DirectionLeft && first)) return@onPreviewKeyEvent false
        if (Motion.moves > 0f) scope.launch {
            shift.animateTo(if (right) 6f else -6f, tween(70, easing = Decelerate))
            shift.animateTo(0f, tween(140, easing = Decelerate))
        }
        true
    }.graphicsLayer { translationX = shift.value.dp.toPx() }
}
