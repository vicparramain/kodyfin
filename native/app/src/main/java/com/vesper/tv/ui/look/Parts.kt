package com.vesper.tv.ui.look

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import kotlin.math.roundToInt
import com.vesper.tv.Tuning
import androidx.compose.runtime.compositionLocalOf

/** The focus's move (docs/redesign: Movimiento): 220 ms, easing out. */
private val FOCUS = tween<Float>(220, easing = FastOutSlowInEasing)

/** How far a focused card has risen, 0 to 1, animated as the focus comes and goes. */
@Composable
fun focusLift(focused: Boolean): State<Float> = animateFloatAsState(if (focused) 1f else 0f, FOCUS, label = "lift")

/**
 * A list that scrolls as little as it must to show the focused row whole with [before] px over it and [after] px under it
 * (Compose's own rule, plus the room): a focused row grows and lights up, and brought only just into view, its growth was
 * cut at the list's edge (the user, 8 December 2026). The list's content keeps that room at its two ends too, for its
 * first and last rows. Buscar's column keeps a card's row name over it and its line under it so.
 */
@OptIn(ExperimentalFoundationApi::class)
class KeepRoom(private val before: Float, private val after: Float = before) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val leading = offset - before
        val trailing = offset + size + after
        return when {
            leading >= 0f && trailing <= containerSize -> 0f
            // Taller than the list with its room: its top, with the room over it
            trailing - leading >= containerSize -> leading
            leading < 0f -> leading
            else -> trailing - containerSize
        }
    }
}

/** [KeepRoom] with [before] and [after] in the board's pixels, for a list's LocalBringIntoViewSpec. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberKeepRoom(before: Dp, after: Dp = before): BringIntoViewSpec {
    val density = LocalDensity.current
    val over = with(density) { before.toPx() }
    val under = with(density) { after.toPx() }
    return remember(over, under) { KeepRoom(over, under) }
}

/**
 * Glass with nothing blurred behind it: the tint, a lighter top, the light top edge and a faint rim. [tint] the look's
 * glass, or its denser one where it lies on any artwork (the clock's capsule: Look.glassDense).
 */
fun DrawScope.glass(look: Look, radius: Float, tint: Color = look.glassTint) {
    val corner = CornerRadius(radius)
    drawRoundRect(tint, cornerRadius = corner)
    drawRoundRect(Brush.verticalGradient(listOf(look.glassSheenTop, look.glassSheenBottom)), cornerRadius = corner)
    innerRing(look.glassEdge, radius)
    topLight(look.glassTopLine, radius)
}

/**
 * Glass that takes the focus as Vesper Home's rows and chips do: the glass always, and with the focus ([p], 0 to 1) a
 * light fill and a bright ring, the words on it staying light (the tvOS look's white fill and dark words are gone).
 */
fun DrawScope.focusGlass(look: Look, radius: Float, p: Float) {
    glass(look, radius)
    if (p <= .01f) return
    val corner = CornerRadius(radius)
    drawRoundRect(look.on.copy(alpha = look.on.alpha * p), cornerRadius = corner)
    drawRoundRect(look.text.copy(alpha = p), cornerRadius = corner,
        style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()))
}

/**
 * A focused pill's fill where the pill sits in a case (the clock's capsule, Música's tabs, a series' season tabs): the
 * pill grown by the same few pixels on every side as it lifts, never scaled about its middle; only the words and icons
 * in it take the scale (modifiers: this fill's drawBehind before the graphicsLayer that scales them). Scaled 6 % about
 * its middle, a pill 200 wide grew 6 px at its ends and 1.4 px at its top and bottom, and its ends all but touched the
 * case's edge (the user, 9 December 2026: ¿Qué vemos?, then Música's tabs). Grown evenly, it stays concentric with it.
 */
fun DrawScope.liftFill(color: Color, p: Float) {
    val grow = LIFT_GROW * size.height * p
    drawRoundRect(color.copy(alpha = p), topLeft = Offset(-grow, -grow), size = Size(size.width + 2 * grow, size.height + 2 * grow),
        cornerRadius = CornerRadius(size.height / 2 + grow))
}

/** How much of its height a focused pill's fill grows on each side ([liftFill]): 6 % in all, as the words in it. */
private const val LIFT_GROW = .03f

/** A rim just inside a rounded shape's edge (CSS's inset 0 0 0 1px): the stroke wholly within the shape. */
fun DrawScope.innerRing(color: Color, radius: Float, line: Float = 1.dp.toPx()) {
    drawRoundRect(color, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
        cornerRadius = CornerRadius((radius - line / 2).coerceAtLeast(0f)), style = Stroke(line))
}

/**
 * The light along a rounded shape's top (CSS's inset 0 1px 0): the shape less itself moved [line] down, a
 * crescent that follows the corners and thins to nothing where the sides turn down. Until 8 December 2026
 * it was a straight line from 0.6 of the radius, which stood out over the curve at both ends (the user's
 * "línea errática" on every glass button and pill).
 */
fun DrawScope.topLight(color: Color, radius: Float, line: Float = 1.dp.toPx()) {
    drawPath(Crescents.of(size.width, size.height, radius, line), color)
}

/** The top lights' outlines by size, made once each (a path's difference is work; drawing it again is not). */
private object Crescents {
    private data class Key(val w: Int, val h: Int, val r: Int, val line: Int)

    private val made = object : LinkedHashMap<Key, Path>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Path>?) = size > 48
    }

    @Synchronized
    fun of(width: Float, height: Float, radius: Float, line: Float): Path {
        // Quarter pixels: a shape that grows as it takes the focus makes a few dozen, kept a while
        val key = Key((width * 4).roundToInt(), (height * 4).roundToInt(), (radius * 4).roundToInt(), (line * 4).roundToInt())
        return made.getOrPut(key) {
            val r = radius.coerceIn(0f, minOf(width, height) / 2)
            val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, width, height, CornerRadius(r))) }
            val lower = Path().apply { addRoundRect(RoundRect(0f, line, width, height + line, CornerRadius(r))) }
            Path().apply { op(shape, lower, PathOperation.Difference) }
        }
    }
}

/**
 * A card that lifts as it takes the focus, with no ring (docs/redesign: Foco): up 8, 8 % larger, its
 * shadow under it, its picture moving a little the other way and the light across it. The picture
 * and what lies on it are clipped to the card's corners; the shadow and the light are baked pictures
 * ([Baked.lift], [Baked.sheen]) faded in by the lift, read only where they are drawn.
 */
/**
 * True under a layer (a title's page over Inicio, the player over both): the screen stays composed, as
 * it was, drawing nothing, its timers resting. Its controls stay focusable: the layer on top takes the
 * focus with a move, which lets the screen's restorers note where it was ([coverable] keeps it out).
 */
val LocalCovered = compositionLocalOf { false }

/**
 * A layer that something may cover: while [covered], focus never enters it, neither from a key's search
 * (a page's Up from its first button would find Inicio's hero button, which only asks whether Inicio is at
 * its top) nor from a requester. Its controls' own canFocus need not know.
 */
fun Modifier.coverable(covered: Boolean): Modifier = this
    .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
    .focusGroup()

/**
 * [onLongClick], where a card has a menu: OK held (Compose's long press, 400 ms on the TV) opens it, and the
 * press then clicks nothing as it is let go; a short press clicks as before.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiftCard(shape: CardShape, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: () -> Unit = {},
             onLongClick: (() -> Unit)? = null, art: @Composable (Modifier) -> Unit, overlay: @Composable BoxScope.() -> Unit = {}) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val shadow = remember(shape, look, scale) { Baked.lift(shape, look, scale) }
    val sheen = remember(shape, scale) { Baked.sheen(shape.w, shape.h, shape.radius, scale) }
    val corner = remember(shape) { RoundedCornerShape(shape.radius.dp) }
    val presses = remember { MutableInteractionSource() }
    Box(modifier
        .zIndex(if (focused) 1f else 0f)
        .size(shape.w.dp, shape.h.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .then(if (onLongClick == null) Modifier.clickable(interactionSource = presses, indication = null, onClick = onClick)
            else Modifier.combinedClickable(interactionSource = presses, indication = null, onLongClick = onLongClick, onClick = onClick))
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.08f) * p
            scaleY = 1f + Motion.zoom(.08f) * p
            translationY = -8.dp.toPx() * p * Motion.moves
        }
        .drawBehind {
            val p = lift.value
            if (p > .01f && Tuning.on("lift")) {
                val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
            }
        }
        .drawWithContent {
            drawContent()
            val p = lift.value
            if (p > .01f && Tuning.on("lift")) {
                drawImage(sheen, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = p)
            }
            // Menos animaciones: no zoom to tell the focus, so a ring in the text's colour, as a mode's card has
            if (p > .01f && Motion.less) {
                val ring = 3.dp.toPx()
                drawRoundRect(look.text.copy(alpha = p), topLeft = Offset(ring / 2, ring / 2),
                    size = Size(size.width - ring, size.height - ring),
                    cornerRadius = CornerRadius(shape.radius.dp.toPx() - ring / 2), style = Stroke(ring))
            }
        }
    ) {
        Box(Modifier.matchParentSize().then(if (Tuning.on("clip")) Modifier.clip(corner) else Modifier).background(look.surface)) {
            art(Modifier.matchParentSize().graphicsLayer {
                val p = lift.value
                // The picture moves the other way, never past what its zoom gained: on a card narrower than 200 (a round
                // face, 150) 5 px uncovered its right edge, a crescent of the card's ground
                translationX = -minOf(5.dp.toPx(), size.width * ART_ZOOM / 2) * p * Motion.moves
                translationY = -minOf(3.dp.toPx(), size.height * ART_ZOOM / 2) * p * Motion.moves
                scaleX = 1f + Motion.zoom(ART_ZOOM) * p
                scaleY = 1f + Motion.zoom(ART_ZOOM) * p
            })
            overlay()
        }
    }
}

/** How much a focused card's picture grows within it (Foco: Paralaje): CardShape's, which its focused size counts. */
private const val ART_ZOOM = CardShape.ART_ZOOM

/**
 * A pill button (docs/redesign: .btn): glass at rest; focused, the page's fill with its ink, 6 % larger
 * on a small lift. [height] under 64 draws its label at 22 px (docs/redesign: Guia's buttons, 56 high).
 */
@Composable
fun PillButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, round: Boolean = false,
               iconColor: Color? = null, height: Int = 64) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scale = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val shadow = remember(measured, look, scale) {
        if (measured == IntSize.Zero) null
        else Baked.shadow((measured.width / scale).roundToInt(), (measured.height / scale).roundToInt(),
            (measured.height / scale / 2).roundToInt(), Baked.liftSmall(look), scale)
    }
    val content = lerp(look.text, look.ink, lift.value)
    Row(modifier
        .height(height.dp)
        .onSizeChanged { measured = it }
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.06f) * p
            scaleY = 1f + Motion.zoom(.06f) * p
        }
        .drawBehind {
            val p = lift.value
            val radius = size.height / 2
            if (p > .01f && shadow != null) {
                val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
            }
            if (p < .99f) glass(look, radius)
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .then(if (round) Modifier.width(height.dp) else Modifier.padding(start = 26.dp, end = 30.dp)),
        verticalAlignment = Alignment.CenterVertically,
        // Centred: a pill given a width wider than its words (Sonando ahora's Pausa and Reproducir) keeps them in its middle
        horizontalArrangement = if (round) Arrangement.Center else Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        // The spark keeps the accent, at rest and focused (docs/redesign: .spark)
        if (icon != null) Icon(icon, iconColor ?: content)
        if (!round) {
            val style = if (height < 64) styles.button.copy(fontSize = styles.button.fontSize * 22f / 24f) else styles.button
            Text(label, style = style.copy(color = content), maxLines = 1)
        }
    }
}

/** A glass pill that only shows something (docs/redesign: .pill, the pager). */
@Composable
fun GlassPill(modifier: Modifier = Modifier, height: Int = 48, content: @Composable RowScope.() -> Unit) {
    val look = LocalLook.current
    Row(modifier.height(height.dp).drawBehind { glass(look, size.height / 2) }.padding(horizontal = (height * .45f).dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** A line of facts with dots between (docs/redesign: .meta). */
@Composable
fun MetaLine(parts: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        parts.forEachIndexed { index, part ->
            if (index > 0) Box(Modifier.size(4.dp).background(look.meta.copy(alpha = .7f), CircleShape))
            part()
        }
    }
}

/** A small framed label: an age rating, 4K HDR (docs/redesign: .badge). */
@Composable
fun Badge(text: String) {
    val look = LocalLook.current
    Box(Modifier.height(28.dp).border(1.5.dp, look.line, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(text, style = LocalStyles.current.badge, maxLines = 1)
    }
}

/** A rating with its star (docs/redesign: .star). */
@Composable
fun Rating(value: String) {
    val look = LocalLook.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.star, look.text, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(value, style = LocalStyles.current.metaStrong, maxLines = 1)
    }
}

/**
 * The library's mark on a card of what Jellyfin has: a V in Instrument Serif on dark glass, the accent's
 * star at its corner (docs/redesign: .vm).
 */
@Composable
fun BoxScope.LibraryMark() {
    VMark(Modifier.align(Alignment.TopStart).padding(12.dp))
}

/** The V on its dark glass at any size (the player's top line draws it at 30 with a 23 px V): [Baked.libraryMark]. */
@Composable
fun VMark(modifier: Modifier = Modifier, side: Int = 34, letter: Int = 27) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scale = LocalDensity.current.density
    val mark = remember(look, scale, side, letter) { Baked.libraryMark(look, scale, Fonts.serifTypeface(context), side, letter) }
    Box(modifier.size(side.dp).drawBehind { drawLibraryMark(mark, 0f, 0f) })
}

/** A thin bar along a card's bottom: how much is watched (docs/redesign: .bar). */
@Composable
fun BoxScope.CardBar(progress: Float) {
    val look = LocalLook.current
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.dp).drawBehind {
        drawRect(Look.Dark.track)
        drawRect(look.accentOnArt, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
    })
}

/** A text cut with an ellipsis at its lines. */
@Composable
fun Lines(text: String, style: androidx.compose.ui.text.TextStyle, lines: Int, modifier: Modifier = Modifier) {
    Text(text, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
