package com.vesper.tv.ui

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
import androidx.compose.runtime.State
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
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
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.BarGlyph
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.barWords
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.topGlass
import com.vesper.tv.ui.look.PlayingBars
import com.vesper.tv.ui.look.bumps

/**
 * What the capsule's Sonando mark opens: Sonando ahora over the place on show (MainActivity gives it), or inside Música
 * its own (MusicaScreen gives that). Nothing where neither does (the shots).
 */
val LocalNowPlaying = compositionLocalOf<() -> Unit> { {} }

/**
 * The capsules' keys while one holds the focus, before any page's: the screens' own handlers (the rail on Left at their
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

    /** Inicio's time and weather as Panel rápido's way in ([QuickPart]), last of the capsules: Right from the one before. */
    @Volatile
    var quick: (() -> Boolean)? = null

    /** The focus on Inicio's time and weather: false where they are no part ([QuickPart]). */
    fun toQuick(): Boolean = quick?.invoke() ?: false

    /** What follows the capsules on Inicio's top bar (the moon chip, else Buscar): Right from the last reaches it. */
    @Volatile
    var right: (() -> Boolean)? = null

    /** The focus past the capsules' right end: false where nothing follows them. */
    fun toRight(): Boolean = right?.invoke() ?: false

    /** Down from a capsule where the screen says where it goes (Inicio: Más info), else the nearest below. */
    @Volatile
    var down: (() -> Boolean)? = null

    fun toDown(): Boolean = down?.invoke() ?: false
}

/**
 * Inicio's way into Panel rápido (quick/QuickPanel.kt) on the top bar, where Google TV kept its settings at its home's top
 * right: the time and the weather's capsule becomes a part as ¿Qué vemos? is (9 December 2026). [open] opens the panel;
 * [onFocused] as it takes the focus.
 */
internal class QuickPart(val open: () -> Unit, val onFocused: () -> Unit = {})

/**
 * Inicio's ¿Qué vemos? on the top bar: [open] opens Buscar listening; [focus] is its own, for the focus to come back to it;
 * [onFocused] as it takes the focus; [returning] while Inicio shows again after it, when the focus may come in whatever
 * way Android brings it.
 */
internal class AskPart(val focus: FocusRequester, val open: () -> Unit, val onFocused: () -> Unit = {},
                       val returning: () -> Boolean = { false })

/** On the screen's root, outside every page: the capsules' keys first while one holds the focus. */
fun Modifier.capsuleKeys(): Modifier = onPreviewKeyEvent { CapsuleKeys.key(it) }

/** A capsule's words end at this width ("Sonando · <canción>", a pad's name): the bar never runs across the page. */
private const val WORDS_MAX = 360
/** Down and Back from a capsule search from the page's left, where its own top begins (Inicio's Más info, Música's Para ti). */
private const val FROM_LEFT_W = 48
/**
 * Where the focus's search takes ¿Qué vemos? to be: the screen's top left corner, as the music's mark, a few pixels lower,
 * so Up from the page's top comes to it first and Right goes on to the mark (the bar's order).
 */
private const val ASK_SEARCH_Y = 8f

/**
 * The top bar's capsules (Vesper Home's HomeActivity.buildTopBar), the same on every screen that shows the time: each part
 * the focus can take is a capsule of its own, of the bar's clear frosted glass ([topGlass]), [Home.BAR_GAP] from the next;
 * focused, its glass gives way to the focus glass and its ring, and it grows 6 %, as the round buttons do (docs/look.md §6;
 * the household, 13 December 2026: the parts in one capsule, a ring drawn inside it, «se ven un poco raras»). In order:
 * ¿Qué vemos? ([ask]: Inicio's, while Gemini can answer); while music is queued ([music] where the screen allows it;
 * Sonando ahora itself does not), "Sonando · <canción>" and its round pause; then the time and the weather on a capsule
 * of their own ([clock]), with [lead] before them (Juegos' pad), a part on Inicio alone ([quick]: Panel rápido's way in).
 *
 * The keys: Up from a page's top reaches ¿Qué vemos?, else the music's mark, and only from the top (for the page's own
 * search they stand at the screen's top left corner, so anything of the page above the key comes first, and Left, Right
 * and Down never enter them); OK on the mark opens Sonando ahora ([LocalNowPlaying]); Right goes on to the pause, which
 * pauses and plays again without leaving, and on Inicio to the time; Left back; Down or Back go back to the page's top.
 */
@Composable
internal fun TopCapsule(modifier: Modifier, music: Boolean, lead: (@Composable RowScope.() -> Unit)?, ask: AskPart? = null,
                        quick: QuickPart? = null, clock: @Composable RowScope.() -> Unit) {
    val song = if (music) MusicHub.current else null
    // The music's capsules fade in and out with the queue; the last song stays on them while they fade
    val shown by animateFloatAsState(if (song != null) 1f else 0f, Motion.fade(), label = "capsule music")
    val last = remember { arrayOfNulls<Song>(1) }
    if (song != null) last[0] = song
    val onShow = song ?: last[0]?.takeIf { shown > .01f && music }
    Row(modifier.height(Home.BAR_H.dp), verticalAlignment = Alignment.CenterVertically) {
        ask?.let {
            AskPill(it)
            Spacer(Modifier.width(Home.BAR_GAP.dp))
        }
        onShow?.let {
            MusicPart(it, queued = song != null, shown = { shown }, before = ask?.focus)
            Spacer(Modifier.width(Home.BAR_GAP.dp))
        }
        if (quick != null) QuickClock(quick, alone = ask == null && onShow == null, before = ask?.focus, lead = lead, clock = clock)
        else Row(Modifier.height(Home.BAR_H.dp).topGlass((Home.BAR_H / 2).dp).padding(start = TIME_START.dp, end = TIME_END.dp),
            verticalAlignment = Alignment.CenterVertically) {
            lead?.let {
                it()
                CapsuleDivider()
            }
            clock()
        }
    }
}

/** The time and the weather's capsule's sides (Vesper Home's 13 and 14 dp). */
private const val TIME_START = 26
private const val TIME_END = 28
/** A capsule's sides with its icon first, and its words' last. */
private const val PILL_START = 22
private const val PILL_END = 26

/** Vesper Home's thin rule between the time and the weather (and before the time, after Juegos' pad). */
@Composable
internal fun CapsuleDivider() {
    Box(Modifier.padding(start = 20.dp, end = 18.dp).size(2.dp, 24.dp).background(RULE))
}

private val RULE = Color(0x47FFFFFF)

/**
 * A capsule of the bar: its clear frosted glass giving way to the focus glass and its ring as the focus comes ([lift]),
 * 6 % larger then (Menos animaciones keeps its size).
 */
private fun Modifier.barCapsule(lift: State<Float>): Modifier = this
    .graphicsLayer {
        val s = 1f + Motion.zoom(Cinema.ZOOM) * lift.value
        scaleX = s
        scaleY = s
    }
    .topGlass((Home.BAR_H / 2).dp) { 1f - lift.value }
    .drawBehind { cinemaGlass(size.height / 2, lift.value) }

/** Where a capsule is on the screen, for the focus's search (read as it searches, never drawn). */
@OptIn(ExperimentalComposeUiApi::class)
private class CapsulePlace {
    var coordinates: LayoutCoordinates? = null

    /** [root] (the screen's own pixels) in this capsule's own, as FocusProperties' focusRect wants it. */
    fun local(root: Rect): Rect {
        val at = coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: return FocusProperties.UnsetFocusRect
        return root.translate(-at.x, -at.y)
    }
}

/**
 * ¿Qué vemos?: the spark in the accent and its words, a capsule of its own. Up from the page's top reaches it, and nothing
 * else of the page does ([ASK_SEARCH_Y]); Right goes on to the music's mark while a song is queued (else to the time on
 * Inicio), OK opens Buscar listening, Down and Back go back to the page's top. Inicio shows it only while Gemini can answer
 * (BuscarAsk.available).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AskPill(ask: AskPart) {
    val look = LocalLook.current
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
        if (CapsuleKeys.toDown()) return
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
        val lift = cinemaFocus(focused)
        Row(Modifier
            .height(Home.BAR_H.dp)
            .onGloballyPositioned { partAt.coordinates = it }
            .focusRequester(ask.focus)
            .focusProperties { if (fromLeft) focusRect = partAt.local(left) }
            .bumps()
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) ask.onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ask.open)
            .barCapsule(lift)
            .padding(start = PILL_START.dp, end = PILL_END.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The spark keeps the accent, at rest and focused
            BarGlyph(Icons.spark, 24.dp, look.accent)
            BasicText(stringResource(R.string.ask_pill), style = barWords(26), maxLines = 1)
        }
    }
}

/**
 * "Sonando · <canción>" and its pause, two capsules: the bars in the accent while it plays (quiet while it waits paused),
 * the words never moving as it pauses (only the pause's icon changes). The mark is found by Up alone (see [TopCapsule]);
 * Left from it goes to ¿Qué vemos? ([before]) where Inicio shows it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MusicPart(song: Song, queued: Boolean, shown: () -> Float, before: FocusRequester? = null) {
    val look = LocalLook.current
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
        if (CapsuleKeys.toDown()) return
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
        val markLift = cinemaFocus(markFocused)
        Row(Modifier
            .height(Home.BAR_H.dp)
            .onGloballyPositioned { markAt.coordinates = it }
            .focusRequester(mark)
            .focusProperties { if (fromLeft) focusRect = markAt.local(left) }
            .bumps()
            .onFocusChanged { markFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = open)
            .barCapsule(markLift)
            .padding(start = PILL_START.dp, end = PILL_END.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayingBars(24.dp, if (MusicHub.playing) look.accent else look.meta, moving = MusicHub.playing, shadow = true)
            BasicText(stringResource(R.string.music_now_mark, song.title), style = barWords(26),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = WORDS_MAX.dp))
        }
        Spacer(Modifier.width(Home.BAR_GAP.dp))
        val pauseLift = cinemaFocus(pauseFocused)
        Box(Modifier
            .size(Home.BAR_H.dp)
            .onGloballyPositioned { pauseAt.coordinates = it }
            .focusRequester(pause)
            .focusProperties {
                // Reached from the mark alone, never by the page's search
                canFocus = inside && !fromLeft
                if (fromLeft) focusRect = pauseAt.local(left)
            }
            .bumps()
            .onFocusChanged { pauseFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { MusicHub.toggle() }
            .barCapsule(pauseLift), contentAlignment = Alignment.Center) {
            BarGlyph(if (MusicHub.playing) Icons.pause else Icons.play, 24.dp)
        }
    }
}

/**
 * Inicio's time and weather as a part of the bar ([QuickPart]): their capsule focused as the others are (the focus glass
 * and its ring, 6 % larger, the words staying light); OK opens Panel rápido. Right from the capsule before reaches it, Left
 * goes back there ([before], or the music's mark); Up from the page's top only where it is alone on the bar ([alone]): for
 * the page's search it lies just above the screen's top left corner, behind the pill and the mark. Down and Back go back
 * to the page's top.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QuickClock(quick: QuickPart, alone: Boolean, before: FocusRequester?, lead: (@Composable RowScope.() -> Unit)?,
                       clock: @Composable RowScope.() -> Unit) {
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
        if (CapsuleKeys.toDown()) return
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
                // On Inicio, on along its top bar: the moon chip, else Buscar (CapsuleKeys.right)
                Key.DirectionRight -> {
                    if (down) CapsuleKeys.toRight()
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
    // Lent to the capsules before it while Inicio is on top (CapsuleKeys.toQuick)
    val covered = com.vesper.tv.ui.look.LocalCovered.current
    DisposableEffect(covered) {
        val reach = { runCatching { part.requestFocus(FocusDirection.Enter) }.getOrDefault(false) }
        if (!covered) CapsuleKeys.quick = reach
        onDispose { if (CapsuleKeys.quick === reach) CapsuleKeys.quick = null }
    }

    Row(Modifier
        .onGloballyPositioned { group.coordinates = it }
        .focusProperties {
            // A request enters it (Right from the capsule before); Up only where nothing else is on the bar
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
        val lift = cinemaFocus(focused)
        Row(Modifier
            .height(Home.BAR_H.dp)
            .onGloballyPositioned { partAt.coordinates = it }
            .focusRequester(part)
            .focusProperties { if (fromLeft) focusRect = partAt.local(left) }
            .bumps()
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) quick.onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = quick.open)
            .barCapsule(lift)
            .padding(start = TIME_START.dp, end = TIME_END.dp),
            verticalAlignment = Alignment.CenterVertically) {
            lead?.let {
                it()
                CapsuleDivider()
            }
            clock()
        }
    }
}
