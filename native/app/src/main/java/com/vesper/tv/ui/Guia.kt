package com.vesper.tv.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Guide
import com.vesper.tv.live.GuideGrid
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.programmeId
import com.vesper.tv.live.Schedule
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MetaLine
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// The guide's places, in board pixels (docs/redesign: Guia)
/** The grid's left edge and width: five half hours (GuideGrid.SPAN) across 1404 px. */
private const val GRID_X = 420
private const val GRID_W = 1404
/** The first row's top, a row's height and the step to the next; six rows show at once. */
private const val ROW_TOP = 414
private const val ROW_H = 84
private const val ROW_STEP = 94
private const val ROWS_SHOWN = 6
/** The channels' column (.ch). */
private const val CHANNEL_W = 236
/** The gap after a programme that ends inside the ruler. */
private const val BLOCK_GAP = 8
/** A programme narrower than this shows only "…". */
private const val NARROW = 72
/** The top: the picture and, beside it, what the focus is on; its buttons under the plot. */
private const val TOP_Y = 84
private const val INFO_X = 628
private const val BUTTONS_Y = 275
/** The ruler's line: the day, the half hours and the time now. */
private const val RULER_Y = 372
/** The line of now from under the ruler to past the sixth row, and the hint under the rows. */
private const val NOW_LINE_Y = 404
private const val NOW_LINE_H = 574
private const val HINT_Y = 996
private const val MOVE_MS = 240

/** The guide's text (docs/redesign: Guia), in the page's colours. */
private class GuideStyles(look: Look) {
    val title = manrope(46, 720, look.text, line = 54, tracking = -0.02f)
    val plot = manrope(22, 420, look.body, line = 31)
    val day = manrope(20, 620, look.meta, line = 28)
    val ruler = manrope(18, 600, look.meta, line = 28, tabular = true)
    val nowPill = manrope(16, 700, look.ink, tabular = true)
    val name = manrope(20, 620, look.text, line = 24)
    val note = manrope(16, 500, look.meta, line = 20, tabular = true)
    val nameFocused = manrope(20, 620, look.ink, line = 24)
    val noteFocused = manrope(16, 500, look.ink.copy(alpha = .7f), line = 20, tabular = true)
}

/**
 * The guide (docs/redesign: Guia): the channels down the left, the household's favourites first, each programme a
 * block as wide as it lasts on a ruler of two and a half hours, the line of now across them; at the top, what the focus
 * is on. Up and Down change channel, Left and Right the time; OK puts the channel on (or opens its app). It reads only
 * what LiveKeeper keeps. Opened on [start], a channel's key.
 */
@Composable
fun GuiaScreen(start: String?, onWatch: (Channel) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf(LiveApps.last ?: LiveApps.NONE) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val app = context.applicationContext
        if (LiveApps.last == null) apps = withContext(Dispatchers.IO) { LiveApps.read(app) }
        withContext(Dispatchers.IO) { Reminders.load(app) }
        LiveKeeper.load(app)
    }
    val lineup = LiveKeeper.lineup
    // The order as the guide opened: marking a channel here does not move its row under the focus
    val channels = remember(lineup, apps) { LiveChannels.favouritesFirst(LiveChannels.offered(lineup, apps.labels), LiveFavourites.current) }
    val kept = Reminders.current
    val reminders = remember(kept) { kept.map { it.id }.toSet() }
    GuiaContent(channels, LiveKeeper.guide, LiveFavourites.current, rememberLiveNow(), start, apps, notice,
        onNoticeGone = { notice = null },
        onWatch = { channel ->
            if (channel.origin != Origin.APP) onWatch(channel)
            else if (!openApp(context, channel)) {
                notice = context.getString(R.string.live_app_missing, channel.app?.let { apps.labels[it] } ?: channel.name)
            }
        },
        onFavourite = { LiveFavourites.toggle(context, it.key) },
        onPlace = onPlace, onBack = onBack,
        reminders = reminders,
        onRemind = { channel, programme ->
            val on = Reminders.toggleProgramme(context, channel, programme)
            notice = if (on) context.getString(R.string.live_reminder_set, clockOf(programme.start))
                else context.getString(R.string.live_reminder_off)
        })
}

/**
 * The guide as GuiaScreen draws it from what it is given (the shots draw it so). [reminders]: the ids of the programmes
 * the household asked to be told of (live/Reminders.kt); OK on a programme still to come asks or stops asking ([onRemind]).
 */
@Composable
internal fun GuiaContent(channels: List<Channel>, guide: Guide, favourites: Favourites, now: Long, start: String?,
                         apps: LiveApps, notice: String?, onNoticeGone: () -> Unit, onWatch: (Channel) -> Unit,
                         onFavourite: (Channel) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit,
                         reminders: Set<String> = emptySet(), onRemind: (Channel, Programme) -> Unit = { _, _ -> }) {
    val look = LocalLook.current
    val covered = LocalCovered.current
    val scope = rememberCoroutineScope()
    val styles = remember(look) { GuideStyles(look) }
    val offset = remember(now / 3600) { ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(now)).totalSeconds.toLong() }
    // The ruler starts no earlier than the half hour now is in; its times are counted from there
    val earliest = GuideGrid.halfHour(now, offset)
    val base = remember { earliest }
    var focusKey by remember { mutableStateOf(start ?: channels.firstOrNull()?.key) }
    val row = channels.indexOfFirst { it.key == focusKey }.coerceAtLeast(0)
    var first by remember { mutableIntStateOf((row - 2).coerceIn(0, maxOf(channels.size - ROWS_SHOWN, 0))) }
    var focusTime by remember { mutableLongStateOf(now) }
    var window by remember { mutableLongStateOf(earliest) }
    var top by remember { mutableStateOf(false) }
    var button by remember { mutableIntStateOf(0) }
    var railOpen by remember { mutableStateOf(false) }
    val grid = remember { FocusRequester() }
    /** Ver ahora, Avísame (on a programme still to come) and Canal favorito. */
    val buttons = remember { List(3) { FocusRequester() } }
    // The ruler never shows the past: as time goes on, it moves on with it
    LaunchedEffect(earliest) { if (window < earliest) window = earliest }
    val shift = remember { Animatable((window - base).toFloat()) }
    LaunchedEffect(window) { shift.animateTo((window - base).toFloat(), tween(MOVE_MS, easing = FastOutSlowInEasing)) }
    val scrolled = remember { Animatable(first.toFloat()) }
    LaunchedEffect(first) { scrolled.animateTo(first.toFloat(), tween(MOVE_MS, easing = FastOutSlowInEasing)) }

    val channel = channels.getOrNull(row)
    /** A channel's programmes the focus can take: from the one on now on. */
    fun ahead(of: Channel?) = of?.let { c -> guide[c.key].filter { it.stop > now } }.orEmpty()
    val programmes = ahead(channel)
    val index = GuideGrid.indexAt(programmes, maxOf(focusTime, now))
    val focused = programmes.getOrNull(index)
    /** A programme still to come has the focus: OK, and the top's bell, ask to be told as it starts (Avísame). */
    val toCome = channel != null && focused != null && focused.start > now
    val reminded = channel != null && focused != null && programmeId(channel.key, focused.start) in reminders

    fun moveTo(next: Int) {
        val target = channels.getOrNull(next) ?: return
        focusKey = target.key
        if (next < first) first = next
        if (next > first + ROWS_SHOWN - 1) first = next - ROWS_SHOWN + 1
        // The time stays; the ruler moves on only for a programme past it
        val there = ahead(target).let { it.getOrNull(GuideGrid.indexAt(it, maxOf(focusTime, now))) }
        if (there != null && there.start > window) window = GuideGrid.follow(window, there.start, earliest, offset)
    }

    fun step(by: Int): Boolean {
        val next = programmes.getOrNull(index + by) ?: return false
        focusTime = maxOf(next.start, now)
        window = GuideGrid.follow(window, maxOf(next.start, earliest), earliest, offset)
        return true
    }

    fun focusTop(which: Int) {
        runCatching { buttons[if (which == 1 && !toCome) 0 else which].requestFocus() }
    }

    fun focusGrid() {
        runCatching { grid.requestFocus() }
    }

    // Back over the guide (the player closed, or the rail): the focus where it was
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        awaitFrame()
        if (top && channel != null) focusTop(button) else focusGrid()
    }

    // The ambient follows the programme the focus rests on (Inicio's rule for its hero)
    val shown = channel to focused
    var rested by remember { mutableStateOf(shown) }
    LaunchedEffect(shown) {
        delay(HERO_REST_MS)
        rested = shown
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            if (event.key == Key.Back) {
                onBack()
                return@onPreviewKeyEvent true
            }
            if (top) when (event.key) {
                // The top: the clock's capsule's mark while a song is queued
                Key.DirectionUp -> {
                    CapsuleKeys.reach()
                    true
                }
                Key.DirectionDown -> {
                    focusGrid()
                    true
                }
                Key.DirectionLeft -> if (button == 0) {
                    railOpen = true
                    true
                } else false
                Key.DirectionRight -> button == buttons.lastIndex
                else -> false
            } else when (event.key) {
                Key.DirectionUp -> {
                    if (row > 0) moveTo(row - 1) else if (channel != null) focusTop(0)
                    true
                }
                Key.DirectionDown -> {
                    moveTo(row + 1)
                    true
                }
                Key.DirectionLeft -> {
                    if (!step(-1)) railOpen = true
                    true
                }
                Key.DirectionRight -> {
                    step(1)
                    true
                }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    if (toCome && channel != null && focused != null) onRemind(channel, focused) else channel?.let(onWatch)
                    true
                }
                else -> false
            }
        }
    ) {
        GuideAmbient(rested.second?.art, rested.first?.tone ?: 0)
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))

        if (channel == null) {
            Message(stringResource(R.string.live_none))
        } else {
            GuideTop(channel, focused, now, apps, styles, reminded)
            Row(Modifier.offset(INFO_X.dp, BUTTONS_Y.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PillButton(stringResource(R.string.live_watch), Icons.play, onClick = { onWatch(channel) }, height = 56,
                    modifier = Modifier.focusRequester(buttons[0]).onFocusChanged {
                        if (it.isFocused) {
                            top = true
                            button = 0
                        }
                    })
                // Avísame, or Quitar aviso, on a programme still to come
                if (toCome && focused != null) {
                    PillButton(stringResource(if (reminded) R.string.live_unremind else R.string.live_remind), Icons.bell,
                        onClick = { onRemind(channel, focused) }, height = 56, iconColor = if (reminded) look.accent else null,
                        modifier = Modifier.focusRequester(buttons[1]).onFocusChanged {
                            if (it.isFocused) {
                                top = true
                                button = 1
                            }
                        })
                }
                PillButton(stringResource(R.string.live_favourite), if (channel.key in favourites) Icons.heartFull else Icons.heart,
                    onClick = { onFavourite(channel) }, height = 56,
                    modifier = Modifier.focusRequester(buttons[2]).onFocusChanged {
                        if (it.isFocused) {
                            top = true
                            button = 2
                        }
                    })
            }
        }

        // The day the ruler is on, and its half hours
        BasicText(dayOf(window, now), style = styles.day, maxLines = 1, modifier = Modifier.offset(GUTTER.dp, RULER_Y.dp))
        Ruler(window, { shift.value }, base, now, styles, Modifier.offset(GRID_X.dp, RULER_Y.dp))

        // The rows: the focused one marked, the six on show whole, those coming in and going out fading
        Box(Modifier
            .fillMaxSize()
            .focusRequester(grid)
            .onFocusChanged { if (it.isFocused) top = false }
            .focusable()) {
            val from = (first - 1).coerceAtLeast(0)
            val to = minOf(first + ROWS_SHOWN, channels.lastIndex)
            for (r in from..to) {
                val rowChannel = channels[r]
                key(rowChannel.key) {
                    val isRow = r == row
                    GuideRow(rowChannel, guide[rowChannel.key], window, base, { shift.value }, now,
                        focusedStart = if (isRow && !top) focused?.start ?: NO_GUIDE else null,
                        marked = isRow, apps = apps, styles = styles,
                        reminded = { programmeId(rowChannel.key, it.start) in reminders },
                        modifier = Modifier
                            .offset { IntOffset(0, ((ROW_TOP + (r - scrolled.value) * ROW_STEP).dp).roundToPx()) }
                            .graphicsLayer {
                                val place = r - scrolled.value
                                alpha = (1f - maxOf(-place, place - (ROWS_SHOWN - 1), 0f)).coerceIn(0f, 1f)
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            })
                }
            }
        }

        // The focused programme lies over the line of now when it is the one on now (the board lifts .blk.f over
        // .nowline), as does a channel's one block where it has no guide: the line goes under it
        val covering = !top && channel != null && (focused?.let { it.start <= now }
            ?: Schedule.window(guide[channel.key], window - GuideGrid.SPAN, window + 2 * GuideGrid.SPAN).isEmpty())
        NowLine({ shift.value }, base, now, styles,
            under = { if (covering) ROW_TOP + (row - scrolled.value) * ROW_STEP else null })
        // What OK does where the focus is: on a programme still to come it asks to be told, or stops asking
        val hint = when {
            !toCome || top -> R.string.live_guide_hint
            reminded -> R.string.live_guide_hint_unremind
            else -> R.string.live_guide_hint_remind
        }
        BasicText(stringResource(hint), style = LocalStyles.current.caption, maxLines = 1,
            modifier = Modifier.offset(GRID_X.dp, HINT_Y.dp))
        Notice(notice, onGone = onNoticeGone)
        Rail(Place.LIVE, railOpen,
            onPick = { picked ->
                railOpen = false
                if (onPlace(picked)) return@Rail
                scope.launch {
                    awaitFrame()
                    if (top) focusTop(button) else focusGrid()
                }
            },
            onLeave = {
                railOpen = false
                if (top) focusTop(button) else focusGrid()
            })
    }
}

/** The focus on a channel with no guide: its one block. */
private const val NO_GUIDE = Long.MIN_VALUE

/** "Hoy · lunes 7", "Mañana · martes 8": the day the ruler starts on. */
@Composable
private fun dayOf(window: Long, now: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochSecond(window).atZone(zone).toLocalDate()
    val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    val named = remember(day, locale) { day.format(DateTimeFormatter.ofPattern("EEEE d", locale)) }
    return when (day) {
        today -> stringResource(R.string.live_today, named)
        today.plusDays(1) -> stringResource(R.string.live_tomorrow, named)
        else -> named.replaceFirstChar { it.uppercase() }
    }
}

/**
 * What the focus is on (docs/redesign: Guia's top): the programme's picture, else the channel's tone; beside it the
 * live chip while it is on, the channel and where it comes from, its name, when it is and how long is left (or, asked
 * for, the bell that says it will be told), its plot.
 */
@Composable
private fun GuideTop(channel: Channel, programme: Programme?, now: Long, apps: LiveApps, styles: GuideStyles, reminded: Boolean) {
    val scale = LocalDensity.current.density
    val page = LocalStyles.current
    val look = LocalLook.current
    val shadow = remember(scale) { Baked.shadow(420, 236, 20, listOf(Shadow(18f, 36f, -14f, PICTURE_SHADOW)), scale) }
    FadeSwap(Triple(channel, programme, reminded)) { (shownChannel, shownProgramme, told) ->
        Box(Modifier.fillMaxSize()) {
            Box(Modifier
                .offset(GUTTER.dp, TOP_Y.dp)
                .size(420.dp, 236.dp)
                .drawBehind {
                    val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                    drawImage(shadow, dstOffset = androidx.compose.ui.unit.IntOffset(-pad, -pad),
                        dstSize = androidx.compose.ui.unit.IntSize(shadow.width, shadow.height))
                }
                .clip(RoundedCornerShape(20.dp))
                .background(look.surface)) {
                ChannelArt(shownChannel, shownProgramme, 420, 236, Modifier.fillMaxSize())
            }
            val on = shownProgramme?.let { it.start <= now && now < it.stop } == true
            Column(Modifier.offset(INFO_X.dp, TOP_Y.dp).width(1000.dp)) {
                Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (on) {
                        LiveChip(stringResource(R.string.live_now))
                        Spacer(Modifier.width(12.dp))
                    }
                    BasicText("${shownChannel.name} · ${sourceOf(shownChannel, apps)}".uppercase(),
                        style = page.eyebrow.copy(color = look.body), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(12.dp))
                BasicText(shownProgramme?.let { fullTitle(it) } ?: shownChannel.name, style = styles.title, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                val parts = buildList<@Composable () -> Unit> {
                    shownProgramme?.let { p ->
                        add { BasicText(whenOf(p, now), style = page.meta, maxLines = 1) }
                        p.genre?.let { add { BasicText(stringResource(it.label), style = page.meta, maxLines = 1) } }
                        if (on) add {
                            BasicText(stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(p, now))), style = page.meta, maxLines = 1)
                        }
                        if (told) add {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                com.vesper.tv.ui.look.Icon(Icons.bell, look.accent, size = 20.dp)
                                BasicText(stringResource(R.string.live_reminded), style = page.meta, maxLines = 1)
                            }
                        }
                    }
                    if (shownChannel.origin == Origin.APP) add {
                        BasicText(inAppLine(shownChannel, apps), style = page.meta, maxLines = 1)
                    }
                }
                Box(Modifier.height(28.dp)) { if (parts.isNotEmpty()) MetaLine(parts) }
                shownProgramme?.plot?.let {
                    Spacer(Modifier.height(12.dp))
                    BasicText(it, style = styles.plot, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(980.dp))
                }
            }
        }
    }
}

private val PICTURE_SHADOW = androidx.compose.ui.graphics.Color(0x8C000000)

/** "21:30 – 22:30", or "Mañana · 9:00 – 9:30" for a programme of the next day. */
@Composable
private fun whenOf(programme: Programme, now: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochSecond(programme.start).atZone(zone).toLocalDate()
    val today: LocalDate = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    return if (day.isAfter(today)) stringResource(R.string.live_tomorrow, timesOf(programme)) else timesOf(programme)
}

/**
 * The ruler's half hours (docs/redesign: Guia, 600 18px over the grid), sliding with the grid; those at its edges fade, and
 * so does one the pill of now ([NowLine]) reaches, whole before the pill touches it: the board's pill sat half over 22:00,
 * and on the TV it covered the ruler's first time but for "0:" (9 December 2026). The pill's time says it better.
 */
@Composable
private fun Ruler(window: Long, shift: () -> Float, base: Long, now: Long, styles: GuideStyles, modifier: Modifier) {
    // The marks the ruler may show as it slides to [window]: from a ruler's width before it to two after
    val marks = remember(window) { (-5..10).map { window + it * GuideGrid.STEP } }
    // How far the pill reaches either side of the line of now: its time and its padding
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val pillHalf = remember(now, styles) { measurer.measure(clockOf(now), styles.nowPill).size.width / 2f }
    Layout(content = {
        marks.forEach { mark -> BasicText(clockOf(mark), style = styles.ruler, maxLines = 1) }
    }, modifier = modifier) { measurables, constraints ->
        val s = shift()
        val px = GRID_W.dp.toPx() / GuideGrid.SPAN
        val width = GRID_W.dp.roundToPx()
        val fade = 40.dp.toPx()
        val nowX = ((now - base) - s) * px
        val pillReach = pillHalf + NOW_PILL_PAD.dp.toPx()
        val clear = PILL_CLEAR.dp.toPx()
        val placed = measurables.mapIndexedNotNull { i, measurable ->
            val x = ((marks[i] - base) - s) * px
            if (x < -fade || x > width) null else measurable.measure(Constraints()) to x
        }
        layout(width, 28.dp.roundToPx()) {
            placed.forEach { (placeable, x) ->
                val room = minOf(x + fade, width - x - placeable.width)
                // How far the label stays from the pill, past the few pixels it fades over before it would touch it
                val apart = maxOf(nowX - pillReach - (x + placeable.width), x - (nowX + pillReach))
                val shown = (room / fade).coerceIn(0f, 1f) * (apart / clear).coerceIn(0f, 1f)
                if (shown > 0f) placeable.placeWithLayer(x.roundToInt(), 0) {
                    alpha = shown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            }
        }
    }
}

/** The pill of now's padding either side of its time ([NowLine]), and how far a ruler's time fades before it touches it. */
private const val NOW_PILL_PAD = 10
private const val PILL_CLEAR = 12

/** How far past a focused programme's row the line of now stays away: the block grows 3 % about its middle. */
private const val UNDER_MARGIN = 2f

/**
 * The line of now in the accent, and the time on its pill over the ruler (docs/redesign: Guia's .nowline). [under]
 * is the top of the row whose focused programme lies over the line, in board pixels on the screen: the line leaves
 * that row's band out.
 */
@Composable
private fun NowLine(shift: () -> Float, base: Long, now: Long, styles: GuideStyles, under: () -> Float? = { null }) {
    val look = LocalLook.current
    val x: androidx.compose.ui.unit.Density.() -> Float = { GRID_X.dp.toPx() + ((now - base) - shift()) * GRID_W.dp.toPx() / GuideGrid.SPAN }
    Spacer(Modifier
        .offset(0.dp, NOW_LINE_Y.dp)
        .size(2.dp, NOW_LINE_H.dp)
        .graphicsLayer { translationX = x() - 1.dp.toPx() }
        .drawBehind {
            val at = x()
            if (at >= GRID_X.dp.toPx() && at <= (GRID_X + GRID_W).dp.toPx()) {
                val radius = CornerRadius(1.dp.toPx())
                val top = under()
                if (top == null) drawRoundRect(look.accent, cornerRadius = radius)
                else {
                    val from = (top - NOW_LINE_Y - UNDER_MARGIN).dp.toPx().coerceIn(0f, size.height)
                    val to = (top - NOW_LINE_Y + ROW_H + UNDER_MARGIN).dp.toPx().coerceIn(0f, size.height)
                    if (from > 0f) drawRoundRect(look.accent, size = Size(size.width, from), cornerRadius = radius)
                    if (to < size.height) drawRoundRect(look.accent, topLeft = Offset(0f, to),
                        size = Size(size.width, size.height - to), cornerRadius = radius)
                }
            }
        })
    Box(Modifier
        .offset(0.dp, 366.dp)
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                val at = x()
                if (at >= GRID_X.dp.toPx() && at <= (GRID_X + GRID_W).dp.toPx()) {
                    placeable.place((at - placeable.width / 2f).roundToInt(), 0)
                }
            }
        }
        .height(32.dp)
        .background(look.accent, RoundedCornerShape(16.dp))
        .padding(horizontal = NOW_PILL_PAD.dp), contentAlignment = Alignment.Center) {
        BasicText(clockOf(now), style = styles.nowPill, maxLines = 1)
    }
}

/**
 * A channel's row (docs/redesign: Guia's .ch and .blk): its mark, name and where it comes from, marked while the focus
 * is on it; then its programmes, each as wide as it lasts on the ruler, the one on now on the page's --on, the focused
 * one lit. A channel with no guide has one block: "En directo", or where it opens.
 */
@Composable
private fun GuideRow(channel: Channel, programmes: List<Programme>, window: Long, base: Long, shift: () -> Float, now: Long,
                     focusedStart: Long?, marked: Boolean, apps: LiveApps, styles: GuideStyles, reminded: (Programme) -> Boolean,
                     modifier: Modifier) {
    val look = LocalLook.current
    Box(modifier.fillMaxWidth().height(ROW_H.dp)) {
        Row(Modifier
            .offset(GUTTER.dp, 0.dp)
            .size(CHANNEL_W.dp, ROW_H.dp)
            .drawBehind { if (marked) drawRoundRect(look.on, cornerRadius = CornerRadius(18.dp.toPx())) }
            .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ChannelMark(channel, apps, side = 56, radius = 14, letters = 19)
            Spacer(Modifier.width(14.dp))
            Column {
                BasicText(shortName(channel), style = styles.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(sourceOf(channel, apps), style = styles.note, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // What may show as the ruler slides: from a ruler's width before it to two after
        val near = remember(programmes, window) { Schedule.window(programmes, window - GuideGrid.SPAN, window + 2 * GuideGrid.SPAN) }
        val none = near.isEmpty()
        val label = if (channel.origin == Origin.APP) inAppLine(channel, apps)
        else stringResource(R.string.live_no_guide)
        val blocks = if (none) listOf(Programme(window - GuideGrid.SPAN, window + 3 * GuideGrid.SPAN, label)) else near
        val lit = when {
            focusedStart == null -> -1
            none -> if (focusedStart == NO_GUIDE) 0 else -1
            else -> blocks.indexOfFirst { it.start == focusedStart }
        }
        Layout(content = {
            blocks.forEachIndexed { i, programme ->
                key(programme.start) {
                    val focused = i == lit
                    val visible = minOf(programme.stop, window + GuideGrid.SPAN) - maxOf(programme.start, window)
                    GuideBlock(programme, now, focused = focused, onNow = !none && programme.start <= now && now < programme.stop,
                        narrow = visible * GRID_W / GuideGrid.SPAN < NARROW, times = !none, styles = styles,
                        bell = !none && programme.start > now && reminded(programme))
                }
            }
        }, modifier = Modifier.offset(GRID_X.dp, 0.dp)) { measurables, _ ->
            val s = shift()
            val px = GRID_W.dp.toPx() / GuideGrid.SPAN
            val gap = BLOCK_GAP.dp.toPx()
            val height = ROW_H.dp.roundToPx()
            val placed = measurables.mapIndexedNotNull { i, measurable ->
                val programme = blocks[i]
                val from = maxOf((programme.start - base).toFloat(), s)
                val until = minOf((programme.stop - base).toFloat(), s + GuideGrid.SPAN)
                val width = (until - from) * px - if ((programme.stop - base) < s + GuideGrid.SPAN) gap else 0f
                if (width < 1f) null
                else Triple(measurable.measure(Constraints.fixed(width.roundToInt(), height)), ((from - s) * px).roundToInt(), i)
            }
            layout(GRID_W.dp.roundToPx(), height) {
                // The focused one over its neighbours, as it grows
                placed.forEach { (placeable, x, i) -> placeable.place(x, 0, zIndex = if (i == lit) 1f else 0f) }
            }
        }
    }
}

/**
 * A programme's block (.blk): glass, the one on now on --on with a hairline, the focused one lit and 3 % larger; one the
 * household asked to be told of, its bell before its times.
 */
@Composable
private fun GuideBlock(programme: Programme, now: Long, focused: Boolean, onNow: Boolean, narrow: Boolean, times: Boolean,
                       styles: GuideStyles, bell: Boolean = false) {
    val look = LocalLook.current
    val lift = com.vesper.tv.ui.look.focusLift(focused)
    Box(Modifier
        .graphicsLayer {
            val grown = 1f + .03f * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val p = lift.value
            val radius = 16.dp.toPx()
            if (p < .99f) {
                if (onNow) {
                    drawRoundRect(look.on, cornerRadius = CornerRadius(radius))
                    val line = 1.dp.toPx()
                    drawRoundRect(look.hair, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                        cornerRadius = CornerRadius(radius - line / 2), style = Stroke(line))
                } else glass(look, radius)
            }
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 18.dp, vertical = 14.dp)) {
        val p = lift.value
        if (narrow) {
            BasicText("…", style = styles.name.copy(color = lerp(look.text, look.ink, p)), maxLines = 1)
        } else Column {
            BasicText(fullTitle(programme), style = styles.name.copy(color = lerp(look.text, look.ink, p)), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (times) {
                Spacer(Modifier.height(6.dp))
                val left = if (focused && onNow) " · " + stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(programme, now))) else ""
                val note = lerp(look.meta, styles.noteFocused.color, p)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (bell) {
                        com.vesper.tv.ui.look.Icon(Icons.bell, lerp(look.accent, styles.noteFocused.color, p), size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    BasicText(timesOf(programme) + left, style = styles.note.copy(color = note), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * The guide's ambient (docs/redesign: Guia's .amb and .ambveil): what the focus rests on, decoded small, blurred and
 * drawn large under a veil of the page's ground; the channel's tone where there is no picture. Each change fades in
 * over the last, its alpha applied to its own draw.
 */
@Composable
private fun GuideAmbient(art: String?, tone: Int) {
    val look = LocalLook.current
    val context = LocalPlatformContext.current
    val scale = LocalDensity.current.density
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(art, tone) {
        val picture = if (art != null && Tuning.on("pictures")) {
            val request = ImageRequest.Builder(context).data(artAt(art, AMBIENT_W * 4, AMBIENT_H * 4)).size(AMBIENT_W, AMBIENT_H)
                .allowHardware(false).build()
            (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
        } else null
        val next = withContext(Dispatchers.Default) {
            picture?.let { blurred(it) } ?: Baked.liveTone(tone, 1920, 1080, scale)
        }
        if (fade.value < 1f) fade.snapTo(1f)
        fade.snapTo(0f)
        under = over
        over = next
        fade.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        under = null
    }
    val saturate = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.35f) }) }
    val alpha = if (look.light) .42f else .62f
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        under?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds, colorFilter = saturate, alpha = alpha,
                modifier = Modifier.requiredSize(2160.dp, 1320.dp))
        }
        over?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds, colorFilter = saturate,
                modifier = Modifier.requiredSize(2160.dp, 1320.dp).graphicsLayer {
                    this.alpha = fade.value * alpha
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        val veil = if (look.light) listOf(.62f, .84f) else listOf(.55f, .78f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(veil.map { look.ground.copy(alpha = it) })))
    }
}

/** The ambient's picture, decoded this small: CSS's 64 px blur over 2160 px is three of its pixels. */
private const val AMBIENT_W = 96
private const val AMBIENT_H = 54

private fun blurred(bitmap: Bitmap): ImageBitmap {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val soft = Blur.boxBlur3(pixels, w, h, 3)
    return Bitmap.createBitmap(soft, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}
