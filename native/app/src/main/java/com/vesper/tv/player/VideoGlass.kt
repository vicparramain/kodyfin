package com.vesper.tv.player

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Pane
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.panel
import com.vesper.tv.ui.look.rimmed

/*
 * Vesper Home's pieces over the playing video (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors
 * and Vesper Home contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): its settings drawer as a floating card,
 * its round glass buttons and its pills, its settings rows' focus, at the sofa's sizes (native/docs/look.md). Over the
 * video its glass is a translucent tint, as Vesper Home's without its blur: a SurfaceView's pixels never reach the app's
 * window (CLAUDE.md, Look and motion).
 */

/**
 * The card a panel lies on over the video (look.md §7: Vesper Home's settings drawer, made a floating card): glass with
 * round corners, away from the screen's edges, at its right and in its middle, as tall as what it holds up to [MAX_H].
 * Inside, a row's ring keeps [PAD] from its sides (Ajustes' pane's padding), its words [INSET] more, where the titles and
 * the headings start too.
 */
internal object VideoSheet {
    const val MARGIN = 72
    const val WIDTH = 820
    const val MAX_H = 1080 - 2 * MARGIN
    const val RADIUS = SettingsSheet.RADIUS
    const val PAD = SettingsSheet.LIST_X
    const val INSET = 20
    /** What a card at the screen's right takes of it: the subtitles keep left of this ([PANEL_ASIDE]). */
    const val SPAN = MARGIN + WIDTH
    /** Its left edge on the screen, at its right. */
    const val LEFT = 1920 - SPAN
}

/** The screen's side margins over the video, Vesper Home's (HomeActivity: EDGE 64 dp): the controls, the lines, the cards. */
internal const val EDGE = 128
/** What plays, top left beside a card, keeps this short of it. */
internal const val PLAYING_W = VideoSheet.LEFT - EDGE - 48

/** Every pill's height over the video, with words or round (look.md §5: the action pills' 68). */
internal const val PILL_H = 68
/** A pill with words grows 4 % with the focus (DetailsSheet's pills); a round one the one zoom, 6 %. */
private const val PILL_ZOOM = .04f
/** A row grows 2.5 % (GlassMenu's option rows). */
private const val ROW_ZOOM = .025f
/** A row's corners (SettingsActivity.rowBase: 10 dp). */
internal const val ROW_RADIUS = 20
/** Over the video a card's glass is the theme's tint this translucent (look.md §6: never opaque). */
private const val VIDEO_TINT = .64f
/** Under a card over the video, the picture dimmed evenly: it stays in view around the card and through it. */
internal val PANEL_DIM = Color(0x66050608)
/** A card grows in from this as it opens, and goes back to [SHEET_TO] as it fades out (look.md §9: a sheet opening). */
internal const val SHEET_FROM = .94f
internal const val SHEET_TO = .97f

/**
 * Vesper Home's glass over the video: the look's sheet tint made translucent ([VIDEO_TINT], else [tint]), or the top bar's
 * ([dense]: the clock's capsule, the round buttons), with its sheen and rim ([panel]); [radius] its corners, a capsule's
 * when unspecified.
 */
internal fun Modifier.videoGlass(radius: Dp = Dp.Unspecified, dense: Boolean = false, tint: Float = VIDEO_TINT): Modifier = composed {
    val look = LocalLook.current
    drawBehind {
        val r = if (radius.isUnspecified) size.height / 2 else radius.toPx()
        if (dense) panel(r, look.glassDense, Pane.BAR) else panel(r, look.glassTint.copy(alpha = tint), Pane.SHEET)
    }
}

/**
 * The card at the screen's right over the video ([VideoSheet]): as tall as what it holds up to its most, its glass, its
 * content clipped to its corners and kept [VideoSheet.PAD] from its sides; a change of page grows or shrinks it smoothly.
 */
@Composable
internal fun GlassSheet(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val shape = remember { RoundedCornerShape(VideoSheet.RADIUS.dp) }
    Box(modifier
        .width(VideoSheet.WIDTH.dp)
        .heightIn(max = VideoSheet.MAX_H.dp)
        .animateContentSize(tween(PANEL_MS, easing = SOFT))
        .videoGlass(VideoSheet.RADIUS.dp)
        .clip(shape)
        .padding(horizontal = VideoSheet.PAD.dp), content = content)
}

/** How far a card's list fades into the card's edge (Vesper Home's settings: a 32 dp fading edge on its scroll views). */
internal const val FADE_EDGE = 36
/**
 * The fade from the edge in, easing in (its square): the sliver of a row the edge cuts all but gone, the rows coming
 * into full view smoothly.
 */
private val FADE_IN = arrayOf(0f to Color.Transparent, .25f to Color.Black.copy(alpha = .0625f), .5f to Color.Black.copy(alpha = .25f),
    .75f to Color.Black.copy(alpha = .5625f), 1f to Color.Black)

/**
 * A card's list fading into the card at an end where more of it lies past, as Vesper Home's scroll views do: a row the
 * card's edge cuts reads as more to come, never as the list's end. Its layer reaches [pad] past the list's sides, into
 * the card's padding, so a focused row's growth and ring are never cut; it is drawn again only as the list moves or a
 * row takes the focus, and its two fades are thin bands, so nothing costs anything per frame over the video.
 */
internal fun Modifier.fadedEdges(state: ScrollableState, pad: Dp = VideoSheet.PAD.dp): Modifier = this
    .layout { measurable, constraints ->
        val side = pad.roundToPx()
        val wide = constraints.copy(minWidth = constraints.minWidth + 2 * side,
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * side else Constraints.Infinity)
        val placeable = measurable.measure(wide)
        layout(placeable.width - 2 * side, placeable.height) { placeable.place(-side, 0) }
    }
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = FADE_EDGE.dp.toPx().coerceAtMost(size.height / 4)
        if (state.canScrollBackward) {
            drawRect(Brush.verticalGradient(*FADE_IN, startY = 0f, endY = fade),
                size = Size(size.width, fade), blendMode = BlendMode.DstIn)
        }
        if (state.canScrollForward) {
            drawRect(Brush.verticalGradient(*FADE_IN, startY = size.height, endY = size.height - fade),
                topLeft = Offset(0f, size.height - fade), size = Size(size.width, fade), blendMode = BlendMode.DstIn)
        }
    }
    .padding(horizontal = pad)

/**
 * A row of a card as it takes the focus, Vesper Home's (SettingsActivity's rows, GlassMenu's): the light fill inside the
 * bright ring comes in with the focus (160 ms), the row 2.5 % larger; its words stay light. [radius]: its corners.
 */
internal fun Modifier.rowFocus(lift: State<Float>, radius: Dp = ROW_RADIUS.dp): Modifier = this
    .graphicsLayer {
        val grown = 1f + Motion.zoom(ROW_ZOOM) * lift.value
        scaleX = grown
        scaleY = grown
    }
    .drawBehind { cinemaSurface(radius.toPx(), lift.value) }

/**
 * A button over the video, Vesper Home's at the sofa's size (look.md §5: 68 high): with no [label], the top bar's round
 * glass button, its icon 28; else an action pill. At rest the top bar's glass (over the video, its tint), or inside a card
 * ([onGlass]) DetailsSheet's faint fill in a light hairline; focused, light at the top fading into dark glass inside the
 * bright ring, 4 % larger with words and 6 % round, its words full. [active]: the pill whose panel is open, an active
 * filter chip's ring in the accent. [iconColor] keeps its colour focused (the spark's accent). [onFocused] hears the focus.
 */
@Composable
internal fun GlassButton(label: String?, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier,
                         height: Int = PILL_H, onGlass: Boolean = false, iconAfter: Boolean = false, iconColor: Color? = null,
                         active: Boolean = false, onFocused: (Boolean) -> Unit = {}) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = cinemaFocus(focused)
    val round = label == null
    val ink = lerp(Cinema.text.copy(alpha = .84f), Cinema.text, lift.value)
    Row(modifier
        .height(height.dp)
        .onFocusChanged {
            focused = it.isFocused
            onFocused(it.isFocused)
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grown = 1f + Motion.zoom(if (round) Cinema.ZOOM else PILL_ZOOM) * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val r = size.height / 2
            val p = lift.value
            if (onGlass && !round) rimmed(Color(0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p)
            else if (onGlass) rimmed(Color(0x1AFFFFFF), r, Color(0x3CFFFFFF), 1.8.dp.toPx(), 1f - p)
            else panel(r, look.glassDense, Pane.BAR)
            if (active) rimmed(Color(0x28FFFFFF), r, look.accentOnArt.copy(alpha = .72f), 2.2.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .then(if (round) Modifier.width(height.dp) else Modifier.padding(start = 28.dp, end = 30.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (round) Arrangement.Center else Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null && !iconAfter) Icon(icon, iconColor ?: ink, size = if (round) ROUND_ICON.dp else ICON.dp)
        if (label != null) BasicText(label, style = manrope(22, 700, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (icon != null && iconAfter) Icon(icon, iconColor ?: ink, size = ICON.dp)
    }
}

/** A pill's icon beside its words, and a round pill's alone (look.md §2: 24 to 28). */
private const val ICON = 24
private const val ROUND_ICON = 28

/**
 * A round pill over the video whose [name] shows under it while it has the focus (look.md §5: RoundAction's, the dock's
 * caption), taking no room: the pills after it stay where they are. [modifier] is the pill's own (its focus).
 */
@Composable
internal fun RoundButton(name: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier,
                         iconColor: Color? = null) {
    var focused by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(if (focused) 1f else 0f, tween(Cinema.FOCUS_MS), label = "name")
    Box {
        GlassButton(null, icon, onClick, modifier, iconColor = iconColor, onFocused = { focused = it })
        BasicText(name, Modifier
            .align(Alignment.TopCenter)
            .layout { measurable, _ ->
                val words = measurable.measure(Constraints())
                layout(0, 0) { words.placeRelative(-words.width / 2, (PILL_H + 12).dp.roundToPx()) }
            }
            .graphicsLayer { alpha = shown },
            style = manrope(20, 600, Cinema.text.copy(alpha = .92f)).copy(shadow = Cinema.shadow), maxLines = 1)
    }
}

/**
 * An eyebrow over the video (Vesper Home's spotlight: "TRENDING THIS WEEK"): bold capitals tracked .14 in the accent, with
 * the soft shadow its words keep over artwork; [icon] before it in the same colour.
 */
@Composable
internal fun VideoEyebrow(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color? = null) {
    val tone = color ?: LocalLook.current.accentOnArt
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null) Icon(icon, tone, size = 24.dp)
        Caps(text, EYEBROW, tone, shadow = true)
    }
}

/** An eyebrow's size, and a heading's in a card (look.md §2: tracked capitals, 21 to 24). */
internal const val EYEBROW = 21

/**
 * The keys a screen takes, at its foot over the video (Vesper Home's paneHint, at the sofa's 20 px): a capsule of the top
 * bar's glass, its words quiet, [icon] before them.
 */
@Composable
internal fun KeysPill(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(modifier.height(52.dp).videoGlass(dense = true).padding(start = if (icon != null) 20.dp else 24.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Icon(icon, Cinema.text.copy(alpha = .78f), size = 22.dp)
        BasicText(text, style = manrope(20, 500, Cinema.text.copy(alpha = .82f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The keys a card takes, at its foot (Vesper Home's paneHint, at the sofa's 20 px): its faint pill. */
@Composable
internal fun SheetHint(text: String, modifier: Modifier = Modifier) {
    BasicText(text, modifier
        .drawBehind { rimmed(Color(0x14FFFFFF), 16.dp.toPx(), Color(0x1EFFFFFF), 2.dp.toPx()) }
        .padding(horizontal = 18.dp, vertical = 10.dp), style = manrope(20, 500, Cinema.text.copy(alpha = .74f), line = 27),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The line top left over the video (the V and how it plays, its height), and the clock's capsule on its middle. */
internal const val TOP_LINE = 30
internal const val CAPSULE_H = 52
internal const val CAPSULE_TOP = 64 + TOP_LINE / 2 - CAPSULE_H / 2

/**
 * The clock top right over the video, Vesper Home's (HomeActivity's clock and weather: a capsule of the top bar's glass),
 * level with the line top left at the right margin; [content] its words, [CapsuleRule] between its parts.
 */
@Composable
internal fun ClockCapsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.padding(top = CAPSULE_TOP.dp, end = EDGE.dp).height(CAPSULE_H.dp).videoGlass(dense = true).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

/** The rule between a capsule's parts (Vesper Home's, between its clock and its weather). */
@Composable
internal fun CapsuleRule() {
    Spacer(Modifier.size(2.dp, 22.dp).background(Cinema.line))
}
