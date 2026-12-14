package com.vesper.tv.ui.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import com.vesper.tv.Tuning
import androidx.compose.runtime.compositionLocalOf

/**
 * How a page or a dialog fades as a whole: its alpha on each of its own draws (ModulateAlpha), never a full-screen buffer
 * that the page is drawn into and then copied out of, each frame of its fade, over the screen under it (MainActivity's
 * PageHost, a page's words, a dialog's dim: the TV, 14 December 2026). Where its pieces overlap, the lower shows through a
 * little more halfway through the fade. The bench's "pagefade" off brings the buffer back, to measure.
 */
val pageFade: CompositingStrategy
    get() = if (Tuning.on("pagefade")) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto

/** How far a piece has taken the focus, 0 to 1: Vesper Home's move ([cinemaFocus], 160 ms, decelerating). */
@Composable
fun focusLift(focused: Boolean): State<Float> = cinemaFocus(focused)

/**
 * A list that scrolls as little as it must to show the focused row whole with [before] px over it and [after] px under it
 * (Compose's own rule, plus the room): a focused row grows and lights up, and brought only just into view, its growth was
 * cut at the list's edge (the user, 8 December 2026). The list's content keeps that room at its two ends too, for its
 * first and last rows. Buscar's column keeps a card's row name over it and its line under it so.
 */
@OptIn(ExperimentalFoundationApi::class)
class KeepRoom(private val before: Float, private val after: Float = before, private val ends: ScrollEnds? = null) :
    BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val leading = offset - before
        val trailing = offset + size + after
        val least = when {
            leading >= 0f && trailing <= containerSize -> 0f
            // Taller than the list with its room: its top, with the room over it
            trailing - leading >= containerSize -> leading
            leading < 0f -> leading
            else -> trailing - containerSize
        }
        if (ends == null || trailing - leading >= containerSize) return least
        // Near one of its ends the list rests at that end: a row that shows whole, with its room, with the list at its start
        // takes the list back there, its heading and padding over the first row included. Brought only just into view, the
        // first row left its panel's heading cut at the edge after a trip down and back (the household, 13 December 2026).
        val fromStart = ends.fromStart
        val toEnd = ends.toEnd
        val atStart = fromStart > 0f && trailing + fromStart <= containerSize
        val atEnd = toEnd > 0f && leading - toEnd >= 0f
        return when {
            atStart && !atEnd -> -fromStart
            atEnd && !atStart -> toEnd
            else -> least
        }
    }
}

/**
 * How far a list can still scroll back to its start and on to its end, in pixels, for [KeepRoom]: infinite where it is far
 * (a lazy list whose first, or last, item is out of sight).
 */
interface ScrollEnds {
    val fromStart: Float
    val toEnd: Float
}

/** A scrolling column's or row's ends, exactly. */
fun ScrollState.ends(): ScrollEnds = object : ScrollEnds {
    override val fromStart: Float get() = value.toFloat()
    override val toEnd: Float get() = (maxValue - value).coerceAtLeast(0).toFloat()
}

/** A lazy list's ends, while its first item (its last) is in sight. */
fun LazyListState.ends(): ScrollEnds = object : ScrollEnds {
    override val fromStart: Float
        get() = if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else Float.POSITIVE_INFINITY
    override val toEnd: Float
        get() {
            val info = layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return Float.POSITIVE_INFINITY
            if (last.index != info.totalItemsCount - 1) return Float.POSITIVE_INFINITY
            // The items' offsets start after the content's padding before them; the viewport ends the layout's size from there
            return (last.offset + last.size + info.afterContentPadding - info.viewportEndOffset).coerceAtLeast(0).toFloat()
        }
}

/**
 * [KeepRoom] with [before] and [after] in the board's pixels, for a list's LocalBringIntoViewSpec; with the list's [ends],
 * it rests at its start or its end when the focused row shows whole there.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberKeepRoom(before: Dp, after: Dp = before, ends: ScrollEnds? = null): BringIntoViewSpec {
    val density = LocalDensity.current
    val over = with(density) { before.toPx() }
    val under = with(density) { after.toPx() }
    return remember(over, under, ends) { KeepRoom(over, under, ends) }
}

/** [rememberKeepRoom] resting at [scroll]'s ends. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberKeepRoom(before: Dp, after: Dp = before, scroll: ScrollState): BringIntoViewSpec =
    rememberKeepRoom(before, after, remember(scroll) { scroll.ends() })

/** [rememberKeepRoom] resting at [list]'s ends. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberKeepRoom(before: Dp, after: Dp = before, list: LazyListState): BringIntoViewSpec =
    rememberKeepRoom(before, after, remember(list) { list.ends() })

/**
 * Vesper Home's three glasses (Glass.Panel: its tint, how much of the blur it shows and the finish that follows): a sheet's
 * or a panel's, dark and frosted; the top bar's (the clock's capsule, the round buttons), darker over a breath of the blur
 * and ringed by a dark hairline that keeps it on bright skies; the dock's, all but clear.
 */
enum class Pane(val blur: Float, val finish: Float, val edge: Color) {
    SHEET(235 / 255f, 1f, Color.Transparent),
    BAR(14 / 255f, .35f, Color(0x2E000000)),
    DOCK(34 / 255f, .58f, Color.Transparent);

    /** The pane's tint in [look]. */
    fun tint(look: Look): Color = when (this) {
        SHEET -> look.glassTint
        BAR -> look.glassDense
        DOCK -> Color(0x0A0C121A)
    }
}

/**
 * Glass with nothing blurred behind it (over playing video, or before the frost has a picture): Vesper Home's tint made
 * denser as its own is without the blur (60 % of the way to 0xE0101216), then its finish ([panel]). [tint] the look's
 * glass, or the top bar's ([Look.glassDense]).
 */
fun DrawScope.glass(look: Look, radius: Float, tint: Color = look.glassTint,
                    pane: Pane = if (tint == look.glassDense) Pane.BAR else Pane.SHEET) {
    panel(radius, unblurred(tint), pane)
}

/**
 * [picture] stretched over whatever the brush fills: a gradient baked into a column of pixels ([Baked.glassSheen]) drawn as
 * a picture, which the TV's GPU copies for almost nothing where a gradient's shader costs it dearly. Its shader is made
 * once a size: keep one brush to a piece ([sheenBrush]).
 */
class StretchBrush(private val picture: ImageBitmap) : ShaderBrush() {
    override fun createShader(size: Size): Shader = ImageShader(picture).also { shader ->
        shader.setLocalMatrix(android.graphics.Matrix().apply {
            setScale(size.width / picture.width, size.height / picture.height)
        })
    }
}

/**
 * The sheen down a pane of [pane]'s glass ([glassFinish]): baked and stretched ([StretchBrush]), or drawn live with the
 * bench's "sheen" off, to measure what it costs.
 */
fun sheenBrush(pane: Pane): Brush = sheenBrush(pane.finish)

/** [sheenBrush] for a finish of [strength] (Vesper Home's glass's: 1, .58 or .35). */
fun sheenBrush(strength: Float): Brush =
    if (Tuning.on("sheen")) StretchBrush(Baked.glassSheen(strength))
    else Brush.verticalGradient(0f to white(.17f * strength), .22f to white(.04f * strength), .48f to Color.Transparent,
        .84f to white(.02f * strength), 1f to white(.07f * strength))

/** Glass.Panel's tint where its blur is missing: U.mix(tint, 0xE0101216, 0.6). */
internal fun unblurred(tint: Color): Color = lerp(tint, UNBLURRED, .6f)

private val UNBLURRED = Color(0xE0101216)

/**
 * Glass.Panel's finish over [tint]: a delicate sheen down it (light at the top, a bounce at the foot), the pane's dark
 * hairline at its edge if it has one, and inside it the rim, a refractive hairline lit from the top left that fades
 * along the diagonal. [Pane.finish] scales both, as the blur it shows does in Vesper Home.
 */
internal fun DrawScope.panel(radius: Float, tint: Color, pane: Pane, sheen: Brush? = null) {
    drawRoundRect(tint, cornerRadius = CornerRadius(radius))
    glassFinish(radius, pane, sheen)
}

/**
 * [panel]'s finish alone, over a fill of a piece's own (the player's tints over the video, the wizard's code's tiles).
 * [sheen]: the piece's own [sheenBrush], kept as it draws again; else one is made for this draw.
 */
fun DrawScope.glassFinish(radius: Float, pane: Pane = Pane.SHEET, sheen: Brush? = null) {
    val corner = CornerRadius(radius)
    val s = pane.finish
    drawRoundRect(sheen ?: sheenBrush(pane), cornerRadius = corner)
    val line = maxOf(1f, 1.425f.dp.toPx())
    var inset = 0f
    if (pane.edge.alpha > 0f) {
        innerRing(pane.edge, radius, line)
        inset = line
    }
    val top = if (s < .45f) .36f else if (s < 1f) .46f else .58f
    val mid = if (s < .45f) .10f else .12f
    val foot = if (s < .45f) .18f else if (s < 1f) .22f else .28f
    val at = inset + line / 2
    drawRoundRect(Brush.linearGradient(0f to white(top), .52f to white(mid), 1f to white(foot),
        start = Offset.Zero, end = Offset(size.width * .65f, size.height)),
        topLeft = Offset(at, at), size = Size(size.width - 2 * at, size.height - 2 * at),
        cornerRadius = CornerRadius((radius - at).coerceAtLeast(0f)), style = Stroke(line))
}

private fun white(alpha: Float) = Color.White.copy(alpha = alpha.coerceIn(0f, 1f))

/**
 * A plain control that takes the focus as Vesper Home's menus' rows do (GlassMenu.optionRow): a faint fill inside a
 * hairline at rest; focused ([p], 0 to 1), light at the top fading into dark glass inside the bright focus ring.
 */
fun DrawScope.focusGlass(look: Look, radius: Float, p: Float) {
    rimmed(Color(0x14FFFFFF), radius, Color(0x24FFFFFF), 1.6.dp.toPx(), 1f - p)
    if (p <= .01f) return
    drawRoundRect(Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color(0x6E0C1018))), cornerRadius = CornerRadius(radius), alpha = p)
    innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), radius, 3.dp.toPx())
}

/** A rim just inside a rounded shape's edge (CSS's inset 0 0 0 1px): the stroke wholly within the shape. */
fun DrawScope.innerRing(color: Color, radius: Float, line: Float = 1.dp.toPx()) {
    drawRoundRect(color, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
        cornerRadius = CornerRadius((radius - line / 2).coerceAtLeast(0f)), style = Stroke(line))
}

/**
 * True under a layer (a title's page over Inicio, the player over both): the screen stays composed, as
 * it was, drawing nothing, its timers resting. Its controls stay focusable: the layer on top takes the
 * focus with a move, which lets the screen's restorers note where it was ([coverable] keeps it out).
 */
val LocalCovered = compositionLocalOf { false }

/**
 * Whether a screen's artwork covers every pixel now (HeroBackdrop's pictures, whole and opaque): the ground under it need
 * not be drawn then, a full-screen fill less for the GPU each frame (Inicio's: the TV, 14 December 2026). Read where the
 * ground draws ([covers]), so it follows the artwork's fades frame for frame. The bench's "groundless" off draws it always.
 */
@androidx.compose.runtime.Stable
class ArtCover {
    internal var whole: (() -> Boolean)? by mutableStateOf(null)

    /** True while a picture covers the whole screen. */
    fun covers(): Boolean = Tuning.on("groundless") && whole?.invoke() == true
}

/** The [ArtCover] of the screen being composed (Inicio's), null where none asks. */
val LocalArtCover = androidx.compose.runtime.staticCompositionLocalOf<ArtCover?> { null }

/**
 * A layer that something may cover: while [covered], focus never enters it, neither from a key's search
 * (a page's Up from its first button would find Inicio's hero button, which only asks whether Inicio is at
 * its top) nor from a requester. Its controls' own canFocus need not know.
 */
fun Modifier.coverable(covered: Boolean): Modifier = this
    .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
    .focusGroup()

/**
 * A card with Vesper Home's focus (HomeActivity's cards): 6 % larger as it takes the focus, the bright ring 6 px round its
 * frame (CARD_PAD 3 dp), its corners the card's and that much more, over 160 ms, decelerating. No rise, shadow, sheen or
 * moving picture: those were the tvOS look's. [onLongClick], where a card has a menu: OK held (Compose's long press,
 * 400 ms on the TV) opens it, and the press then clicks nothing as it is let go; a short press clicks as before.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiftCard(shape: CardShape, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: () -> Unit = {},
             onLongClick: (() -> Unit)? = null, art: @Composable (Modifier) -> Unit, overlay: @Composable BoxScope.() -> Unit = {}) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = cinemaFocus(focused)
    val corner = remember(shape) { RoundedCornerShape(shape.radius.dp) }
    val presses = remember { MutableInteractionSource() }
    Box(modifier
        .zIndex(if (focused) 1f else 0f)
        .size(shape.w.dp, shape.h.dp)
        .bumps()
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .then(if (onLongClick == null) Modifier.clickable(interactionSource = presses, indication = null, onClick = onClick)
            else Modifier.combinedClickable(interactionSource = presses, indication = null, onLongClick = onLongClick, onClick = onClick))
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(Cinema.ZOOM) * p
            scaleY = 1f + Motion.zoom(Cinema.ZOOM) * p
        }
        .drawWithContent {
            drawContent()
            val p = lift.value
            if (p > .01f) {
                val pad = Cinema.PAD.dp.toPx()
                val ring = 3.dp.toPx()
                drawRoundRect(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), topLeft = Offset(-pad + ring / 2, -pad + ring / 2),
                    size = Size(size.width + 2 * pad - ring, size.height + 2 * pad - ring),
                    cornerRadius = CornerRadius(shape.radius.dp.toPx() + pad - ring / 2), style = Stroke(ring))
            }
        }
    ) {
        Box(Modifier.matchParentSize().then(if (Tuning.on("clip")) Modifier.clip(corner) else Modifier).background(look.surface)) {
            art(Modifier.matchParentSize())
            overlay()
        }
    }
}

/**
 * A pill button as Vesper Home's sheets have them (DetailsSheet's pills, [ActionPillFace]): a faint fill inside a light
 * hairline at rest, its words a little dimmed; focused, light at the top fading into dark glass inside the bright ring,
 * the words full, 4 % larger. [round], an icon alone: the top bar's round glass button (HomeActivity.glassIconButton),
 * its glyph three sevenths of it (12 dp in 28), 6 % larger with the focus. [height] under 64 draws its label at 21 px.
 */
@Composable
fun PillButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, round: Boolean = false,
               iconColor: Color? = null, height: Int = 64) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = cinemaFocus(focused)
    val ink = lerp(Cinema.text.copy(alpha = .80f), Cinema.text, lift.value)
    Row(modifier
        .height(height.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val s = 1f + Motion.zoom(if (round) Cinema.ZOOM else .04f) * lift.value
            scaleX = s
            scaleY = s
        }
        .drawBehind {
            val r = size.height / 2
            val p = lift.value
            if (round) glass(look, r, look.glassDense)
            else rimmed(Color(0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .then(if (round) Modifier.width(height.dp) else Modifier.padding(start = 28.dp, end = 30.dp)),
        verticalAlignment = Alignment.CenterVertically,
        // Centred: a pill given a width wider than its words (Sonando ahora's Pausa and Reproducir) keeps them in its middle
        horizontalArrangement = if (round) Arrangement.Center else Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
    ) {
        // The spark keeps the accent, at rest and focused
        if (icon != null) Icon(icon, iconColor ?: ink, size = if (round) (height * 3f / 7f).dp else 22.dp)
        if (!round) Text(label, style = manrope(if (height < 64) 21 else 22, 700, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A pill that only shows something (V.pill): the faint glass fill inside a light hairline. */
@Composable
fun GlassPill(modifier: Modifier = Modifier, height: Int = 48, content: @Composable RowScope.() -> Unit) {
    Row(modifier.height(height.dp).drawBehind { rimmed(Cinema.glass, size.height / 2, Cinema.line, 2.dp.toPx()) }
        .padding(horizontal = (height * .45f).dp),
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
    Box(Modifier.height(32.dp).border(1.5.dp, look.line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp),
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
 * The library's mark on a card of what Jellyfin has: none since Vesper Home's look (12 December 2026), whose cards carry
 * no mark; Jellyfin's titles come first instead, and a service's carry its logo. Kept for the cards that still call it.
 */
@Suppress("UnusedReceiverParameter")
@Composable
fun BoxScope.LibraryMark() = Unit

/** The V on its dark glass at any size (the player's top line draws it at 30 with a 20 px V): [Baked.libraryMark]. */
@Composable
fun VMark(modifier: Modifier = Modifier, side: Int = 34, letter: Int = 23) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scale = LocalDensity.current.density
    val mark = remember(look, scale, side, letter) { Baked.libraryMark(look, scale, Fonts.sansTypeface(context), side, letter) }
    Box(modifier.size(side.dp).drawBehind { drawLibraryMark(mark, 0f, 0f) })
}

/**
 * How much of a card's title is watched, along its picture's foot: the same bar on every card (a poster, a landscape
 * card, Seguir viendo's, an episode), kept off the corners and rounded, the track over the art and the accent.
 */
@Composable
fun BoxScope.CardBar(progress: Float) {
    val look = LocalLook.current
    Box(Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 10.dp).fillMaxWidth().height(6.dp)
        .drawBehind {
            val corner = CornerRadius(size.height / 2)
            drawRoundRect(Look.Dark.track, cornerRadius = corner)
            drawRoundRect(look.accentOnArt, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = corner)
        })
}

/** A text cut with an ellipsis at its lines. */
@Composable
fun Lines(text: String, style: androidx.compose.ui.text.TextStyle, lines: Int, modifier: Modifier = Modifier) {
    Text(text, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
