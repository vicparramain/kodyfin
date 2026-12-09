package com.vesper.tv.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.Song
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass

/**
 * What the capsule's Sonando mark opens: Sonando ahora over the place on show (MainActivity gives it), or inside Música
 * its own (MusicaScreen gives that). Nothing where neither does (the shots).
 */
val LocalNowPlaying = compositionLocalOf<() -> Unit> { {} }

/**
 * The capsule's keys while it holds the focus, before any page's: the screens' own handlers (the rail on Left at their
 * edge, Back leaving them) would otherwise take them from it. MainActivity's root, and the shots', hand every key here
 * first ([capsuleKeys]); with no capsule focused nothing is taken. [reach] puts the focus on the mark of the screen on
 * top, for the screens that move their focus by hand and take Up themselves (Juegos, En directo, the Guía): at their top,
 * Up comes here.
 */
internal object CapsuleKeys {
    @Volatile
    var holder: ((KeyEvent) -> Boolean)? = null

    /** The mark of the capsule on the screen on top, while a song is queued. */
    @Volatile
    var mark: (() -> Boolean)? = null

    fun key(event: KeyEvent): Boolean = holder?.invoke(event) ?: false

    /** The focus on the mark, if a song is queued: false where there is none. */
    fun reach(): Boolean = mark?.invoke() ?: false

    /** Inicio's time and weather as Panel rápido's way in ([QuickPart]), last on the capsule: Right from the part before. */
    @Volatile
    var quick: (() -> Boolean)? = null

    /** The focus on Inicio's time and weather: false where they are no part ([QuickPart]). */
    fun toQuick(): Boolean = quick?.invoke() ?: false
}

/**
 * Inicio's way into Panel rápido (quick/QuickPanel.kt) on the capsule, where Google TV kept its settings at its home's top
 * right: the time and the weather become a part as ¿Qué vemos? is (9 December 2026). [open] opens the panel; [onFocused]
 * as they take the focus.
 */
internal class QuickPart(val open: () -> Unit, val onFocused: () -> Unit = {})

/**
 * Inicio's ¿Qué vemos? on the capsule (docs/redesign: Main's sparkle pill beside the weather and the time): [open] opens
 * Buscar listening; [focus] is its own, for the focus to come back to it; [onFocused] as it takes the focus; [returning]
 * while Inicio shows again after it, when the focus may come in whatever way Android brings it.
 */
internal class AskPart(val focus: FocusRequester, val open: () -> Unit, val onFocused: () -> Unit = {},
                       val returning: () -> Boolean = { false })

/** On the screen's root, outside every page: the capsule's keys first while it holds the focus. */
fun Modifier.capsuleKeys(): Modifier = onPreviewKeyEvent { CapsuleKeys.key(it) }

// The capsule's measures, in board pixels: its height, the round focusable parts inside it (concentric, 8 in), its sides
private const val CAPSULE_H = 64
private const val PART_H = 48
private const val INSET = 8
private const val SIDE = 24
/** A part's name ends at this width ("Sonando · <canción>", a pad's name): the capsule never runs across the page. */
private const val WORDS_MAX = 360
/** Down and Back from the mark search from the page's left, where its own top begins (Inicio's Ver ficha, Música's Para ti). */
private const val FROM_LEFT_W = 48
/**
 * Where the focus's search takes ¿Qué vemos? to be: the screen's top left corner, as the music's mark, a few pixels lower,
 * so Up from the page's top comes to it first and Right goes on to the mark (the capsule's order).
 */
private const val ASK_SEARCH_Y = 8f

/**
 * The top right's glass (the household, 9 December 2026: "el reloj y el tiempo a veces no se ven dependiendo del fondo;
 * ¿qué te parece meterlo en un cristal?"): the time and the weather, and what sits beside them on a screen (Juegos' pad,
 * the music that plays), on one capsule of the look's glass with its denser tint ([com.vesper.tv.ui.look.Look.glassDense],
 * the board's Cristal: 56 to 80 % by what lies under it), so it reads over the brightest artwork in every mode. Nothing is
 * blurred behind it: over video Android cannot, and over still artwork a blur would cost the Streamer every frame it moves.
 *
 * While music is queued ([music] where the screen allows it; Sonando ahora itself does not) it carries "Sonando ·
 * <canción>" and the round pause beside it: Up from a page's top reaches the mark (and only from the top: for the page's
 * own search the capsule stands at the screen's top left corner, so anything of the page above the key comes first, and
 * Left, Right and Down never enter it), OK on it opens Sonando ahora ([LocalNowPlaying]), Right reaches the pause, which
 * pauses and plays again without leaving; Down or Back go back to the page's top. On Inicio, [ask] first: ¿Qué vemos?
 * ([AskPill]); and with [quick] the time and the weather last, a part of their own that opens Panel rápido ([QuickClock]).
 */
@Composable
internal fun TopCapsule(modifier: Modifier, music: Boolean, lead: (@Composable RowScope.() -> Unit)?, ask: AskPart? = null,
                        quick: QuickPart? = null, clock: @Composable RowScope.() -> Unit) {
    val look = LocalLook.current
    val song = if (music) MusicHub.current else null
    // The music's part fades in and out with the queue; the last song stays on it while it fades
    val shown by animateFloatAsState(if (song != null) 1f else 0f, tween(240, easing = FastOutSlowInEasing), label = "capsule music")
    val last = remember { arrayOfNulls<Song>(1) }
    if (song != null) last[0] = song
    val onShow = song ?: last[0]?.takeIf { shown > .01f && music }
    Row(modifier
        .height(CAPSULE_H.dp)
        .drawBehind { glass(look, size.height / 2, look.glassDense) }
        .padding(start = if (onShow != null || ask != null || quick != null) INSET.dp else SIDE.dp,
            end = if (quick != null) INSET.dp else SIDE.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ask?.let {
            AskPill(it)
            CapsuleDivider()
        }
        onShow?.let {
            MusicPart(it, queued = song != null, shown = { shown }, before = ask?.focus)
            CapsuleDivider()
        }
        lead?.let {
            it()
            CapsuleDivider()
        }
        if (quick != null) QuickClock(quick, alone = ask == null && onShow == null, before = ask?.focus, clock = clock)
        else clock()
    }
}

/**
 * A focused part's fill: the part's pill grown by the same few pixels on every side as it lifts, never scaled about its
 * middle; only the words and icons inside take the 6 %. A part rests [INSET] inside the capsule with its ends' curves
 * concentric with the capsule's. Scaled 6 % about its middle, ¿Qué vemos? grew 5 px at its ends and 1.4 px at its top and
 * bottom, and its left end all but touched the capsule's edge (the user, 9 December 2026). Grown evenly, it stays
 * concentric, 6.6 px from the edge all round.
 */
private fun DrawScope.liftFill(color: Color, p: Float) {
    val grow = LIFT_GROW * size.height * p
    drawRoundRect(color.copy(alpha = p), topLeft = Offset(-grow, -grow), size = Size(size.width + 2 * grow, size.height + 2 * grow),
        cornerRadius = CornerRadius(size.height / 2 + grow))
}

/** How much of its height a focused part's fill grows on each side: 6 % in all, as the words in it. */
private const val LIFT_GROW = .03f

/** A hairline between the capsule's parts. */
@Composable
private fun CapsuleDivider() {
    Box(Modifier.padding(horizontal = 18.dp).size(1.dp, 28.dp).background(LocalLook.current.hair))
}

/** Where a part of the capsule is on the screen, for the focus's search (read as it searches, never drawn). */
@OptIn(ExperimentalComposeUiApi::class)
private class CapsulePlace {
    var coordinates: LayoutCoordinates? = null

    /** [root] (the screen's own pixels) in this part's own, as FocusProperties' focusRect wants it. */
    fun local(root: Rect): Rect {
        val at = coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: return FocusProperties.UnsetFocusRect
        return root.translate(-at.x, -at.y)
    }
}

/**
 * ¿Qué vemos?: the spark in the accent and its words, a part of the capsule as the music's mark is (focused, the page's
 * fill with its ink, 6 % larger). Up from the page's top reaches it, and nothing else of the page does ([ASK_SEARCH_Y]);
 * Right goes on to the music's mark while a song is queued, OK opens Buscar listening, Down and Back go back to the
 * page's top. Inicio shows it only while Gemini can answer (BuscarAsk.available).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AskPill(ask: AskPart) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var focused by remember { mutableStateOf(false) }
    var fromLeft by remember { mutableStateOf(false) }
    val group = remember { CapsulePlace() }
    val partAt = remember { CapsulePlace() }
    val corner = Rect(0f, ASK_SEARCH_Y, 1f, ASK_SEARCH_Y + 1f)
    val left = with(density) { Rect(GUTTER.dp.toPx(), 0f, (GUTTER + FROM_LEFT_W).dp.toPx(), 1f) }

    /** Back to the page: its top's first control, searched from its left edge. */
    fun leave() {
        fromLeft = true
        runCatching { focusManager.moveFocus(FocusDirection.Down) }
        fromLeft = false
    }

    val keys: (KeyEvent) -> Boolean = remember {
        { event ->
            val down = event.type == KeyEventType.KeyDown
            when (event.key) {
                Key.DirectionRight -> {
                    if (down && !CapsuleKeys.reach()) CapsuleKeys.toQuick()
                    true
                }
                Key.DirectionLeft, Key.DirectionUp -> true
                Key.DirectionDown, Key.Back, Key.Escape -> {
                    if (down) leave()
                    true
                }
                else -> false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null } }

    Row(Modifier
        .onGloballyPositioned { group.coordinates = it }
        .focusProperties {
            // Up alone enters it (and a request: the pill's own, as Inicio shows again). Coming back from Buscar, Inicio
            // asks for it as the focus enters Inicio, inside whatever move Android makes then: let in then too
            onEnter = {
                val way = requestedFocusDirection
                if (way != FocusDirection.Up && way != FocusDirection.Enter && !ask.returning()) cancelFocusChange()
            }
            focusRect = group.local(corner)
        }
        .focusGroup()
        .onFocusChanged {
            if (it.hasFocus) CapsuleKeys.holder = keys else if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null
        },
        verticalAlignment = Alignment.CenterVertically) {
        val lift = focusLift(focused)
        Row(Modifier
            .height(PART_H.dp)
            .onGloballyPositioned { partAt.coordinates = it }
            .focusRequester(ask.focus)
            .focusProperties { if (fromLeft) focusRect = partAt.local(left) }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) ask.onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ask.open)
            .drawBehind {
                val p = lift.value
                if (p > .01f) liftFill(look.fill, p)
            }
            .graphicsLayer {
                val p = lift.value
                scaleX = 1f + .06f * p
                scaleY = 1f + .06f * p
            }
            .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The spark keeps the accent, at rest and focused (docs/redesign: .spark)
            Icon(Icons.spark, look.accent, size = 22.dp)
            BasicText(stringResource(R.string.ask_pill), style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)),
                maxLines = 1)
        }
    }
}

/**
 * "Sonando · <canción>" and its pause: the bars in the accent while it plays (quiet while it waits paused), the words
 * never moving as it pauses (only the button's icon changes). The mark is found by Up alone (see [TopCapsule]); Left from
 * it goes to ¿Qué vemos? ([before]) where Inicio shows it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RowScope.MusicPart(song: Song, queued: Boolean, shown: () -> Float, before: FocusRequester? = null) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val open = LocalNowPlaying.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val mark = remember { FocusRequester() }
    val pause = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    var markFocused by remember { mutableStateOf(false) }
    var pauseFocused by remember { mutableStateOf(false) }
    var fromLeft by remember { mutableStateOf(false) }
    val group = remember { CapsulePlace() }
    val markAt = remember { CapsulePlace() }
    val pauseAt = remember { CapsulePlace() }
    val corner = Rect(0f, 0f, 1f, 1f)
    val left = with(density) { Rect(GUTTER.dp.toPx(), 0f, (GUTTER + FROM_LEFT_W).dp.toPx(), 1f) }
    val ask by rememberUpdatedState(before)

    /** Back to the page: its top's first control, searched from its left edge. */
    fun leave() {
        fromLeft = true
        runCatching { focusManager.moveFocus(FocusDirection.Down) }
        fromLeft = false
    }

    val keys: (KeyEvent) -> Boolean = remember {
        { event ->
            val down = event.type == KeyEventType.KeyDown
            when (event.key) {
                Key.DirectionLeft -> {
                    if (down && pauseFocused) runCatching { mark.requestFocus() }
                    else if (down && markFocused) ask?.let { pill -> runCatching { pill.requestFocus() } }
                    true
                }
                Key.DirectionRight -> {
                    if (down && markFocused) runCatching { pause.requestFocus() }
                    else if (down && pauseFocused) CapsuleKeys.toQuick()
                    true
                }
                Key.DirectionUp -> true
                Key.DirectionDown, Key.Back, Key.Escape -> {
                    if (down) leave()
                    true
                }
                else -> false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null } }
    // The screen on top lends its mark to the screens that take Up themselves (CapsuleKeys.reach)
    val covered = com.vesper.tv.ui.look.LocalCovered.current
    DisposableEffect(covered) {
        val reach = { runCatching { mark.requestFocus(FocusDirection.Enter) }.getOrDefault(false) }
        if (!covered) CapsuleKeys.mark = reach
        onDispose { if (CapsuleKeys.mark === reach) CapsuleKeys.mark = null }
    }
    // The queue ended while the mark had the focus: back to the page before the mark goes
    LaunchedEffect(queued) { if (!queued && inside) leave() }

    Row(Modifier
        .onGloballyPositioned { group.coordinates = it }
        .focusProperties {
            // Up alone enters it (and a request: the mark's own); for the page's search it lies in the screen's top left
            // corner, so whatever of the page stands above the key is nearer
            onEnter = {
                val way = requestedFocusDirection
                if (!queued || (way != FocusDirection.Up && way != FocusDirection.Enter)) cancelFocusChange()
            }
            focusRect = group.local(corner)
        }
        .focusGroup()
        .onFocusChanged {
            inside = it.hasFocus
            if (it.hasFocus) CapsuleKeys.holder = keys else if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null
        }
        .graphicsLayer {
            alpha = shown()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
        verticalAlignment = Alignment.CenterVertically) {
        val markLift = focusLift(markFocused)
        Row(Modifier
            .height(PART_H.dp)
            .onGloballyPositioned { markAt.coordinates = it }
            .focusRequester(mark)
            .focusProperties { if (fromLeft) focusRect = markAt.local(left) }
            .onFocusChanged { markFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = open)
            .drawBehind {
                val p = markLift.value
                if (p > .01f) liftFill(look.fill, p)
            }
            .graphicsLayer {
                val p = markLift.value
                scaleX = 1f + .06f * p
                scaleY = 1f + .06f * p
            }
            .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val p = markLift.value
            Icon(com.vesper.tv.ui.MusicIcons.playing, lerp(if (MusicHub.playing) look.accent else look.meta, look.ink, p), size = 20.dp)
            BasicText(stringResource(R.string.music_now_mark, song.title), style = styles.pill.copy(color = lerp(look.text, look.ink, p)),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = WORDS_MAX.dp))
        }
        Spacer(Modifier.width(4.dp))
        val pauseLift = focusLift(pauseFocused)
        Box(Modifier
            .size(PART_H.dp)
            .onGloballyPositioned { pauseAt.coordinates = it }
            .focusRequester(pause)
            .focusProperties {
                // Reached from the mark alone, never by the page's search
                canFocus = inside && !fromLeft
                if (fromLeft) focusRect = pauseAt.local(left)
            }
            .onFocusChanged { pauseFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { MusicHub.toggle() }
            .drawBehind {
                val p = pauseLift.value
                if (p > .01f) liftFill(look.fill, p)
            }
            .graphicsLayer {
                val p = pauseLift.value
                scaleX = 1f + .06f * p
                scaleY = 1f + .06f * p
            }, contentAlignment = Alignment.Center) {
            Icon(if (MusicHub.playing) Icons.pause else Icons.play, lerp(look.text, look.ink, pauseLift.value), size = 22.dp)
        }
    }
}

/**
 * Inicio's time and weather as a part of the capsule ([QuickPart]): focused, the page's fill with its ink (the screens'
 * own colours of the time and the sky covered by it) and 6 % larger, as ¿Qué vemos? is; OK opens Panel rápido. Right from
 * the part before reaches it, Left goes back there ([before], or the music's mark); Up from the page's top only where it is
 * alone on the capsule ([alone]): for the page's search it lies just above the screen's top left corner, behind the pill
 * and the mark. Down and Back go back to the page's top.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QuickClock(quick: QuickPart, alone: Boolean, before: FocusRequester?, clock: @Composable RowScope.() -> Unit) {
    val look = LocalLook.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val part = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var fromLeft by remember { mutableStateOf(false) }
    val group = remember { CapsulePlace() }
    val partAt = remember { CapsulePlace() }
    val corner = Rect(0f, -ASK_SEARCH_Y, 1f, 1f - ASK_SEARCH_Y)
    val left = with(density) { Rect(GUTTER.dp.toPx(), 0f, (GUTTER + FROM_LEFT_W).dp.toPx(), 1f) }
    val onItsOwn by rememberUpdatedState(alone)
    val ask by rememberUpdatedState(before)

    /** Back to the page: its top's first control, searched from its left edge. */
    fun leave() {
        fromLeft = true
        runCatching { focusManager.moveFocus(FocusDirection.Down) }
        fromLeft = false
    }

    val keys: (KeyEvent) -> Boolean = remember {
        { event ->
            val down = event.type == KeyEventType.KeyDown
            when (event.key) {
                Key.DirectionLeft -> {
                    if (down && !CapsuleKeys.reach()) ask?.let { pill -> runCatching { pill.requestFocus() } }
                    true
                }
                Key.DirectionRight, Key.DirectionUp -> true
                Key.DirectionDown, Key.Back, Key.Escape -> {
                    if (down) leave()
                    true
                }
                else -> false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null } }
    // Lent to the parts before it while Inicio is on top (CapsuleKeys.toQuick)
    val covered = com.vesper.tv.ui.look.LocalCovered.current
    DisposableEffect(covered) {
        val reach = { runCatching { part.requestFocus(FocusDirection.Enter) }.getOrDefault(false) }
        if (!covered) CapsuleKeys.quick = reach
        onDispose { if (CapsuleKeys.quick === reach) CapsuleKeys.quick = null }
    }

    Row(Modifier
        .onGloballyPositioned { group.coordinates = it }
        .focusProperties {
            // A request enters it (Right from the part before); Up only where nothing else is on the capsule
            onEnter = {
                val way = requestedFocusDirection
                if (way != FocusDirection.Enter && !(way == FocusDirection.Up && onItsOwn)) cancelFocusChange()
            }
            focusRect = group.local(corner)
        }
        .focusGroup()
        .onFocusChanged {
            if (it.hasFocus) CapsuleKeys.holder = keys else if (CapsuleKeys.holder === keys) CapsuleKeys.holder = null
        },
        verticalAlignment = Alignment.CenterVertically) {
        val lift = focusLift(focused)
        Row(Modifier
            .height(PART_H.dp)
            .onGloballyPositioned { partAt.coordinates = it }
            .focusRequester(part)
            .focusProperties { if (fromLeft) focusRect = partAt.local(left) }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) quick.onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = quick.open)
            .drawBehind {
                val p = lift.value
                if (p > .01f) liftFill(look.fill, p)
            }
            .graphicsLayer {
                val p = lift.value
                scaleX = 1f + .06f * p
                scaleY = 1f + .06f * p
                // Drawn apart while it lifts, so the ink covers the time and the sky alone (the fill lies under the layer)
                compositingStrategy = if (p > .01f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithContent {
                drawContent()
                val p = lift.value
                if (p > .01f) drawRect(look.ink.copy(alpha = p), blendMode = BlendMode.SrcAtop)
            }
            .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            clock()
        }
    }
}
