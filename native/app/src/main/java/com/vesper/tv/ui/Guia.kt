package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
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
import com.vesper.tv.live.Schedule
import com.vesper.tv.live.programmeId
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.BegunBar
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.EmptyState
import com.vesper.tv.ui.look.HINT_H
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.KeyHint
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.Type
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.shelvesScrim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// The guide's places, in board pixels: what the focus is on at the top left, over the canvas; its actions under it; the
// grid on one glass sheet below, its channels and programmes inside the page's gutters
/** The focused programme's words, under the top bar, and its actions. */
private const val WORDS_TOP = 142
private const val WORDS_W = 1400
private const val ACTIONS_Y = 340
/** The grid's glass sheet: 32 px outside the gutters, so its channels line up with the words above. */
private const val PANEL_X = GUTTER - 32
private const val PANEL_Y = 432
private const val PANEL_W = 1920 - 2 * PANEL_X
private const val PANEL_R = 33
/** The ruler (the day, the half hours over their ticks) and its line, where the line of now starts with its dot. */
private const val RULER_Y = PANEL_Y + 16
private const val RULER_H = 48
private const val AXIS_Y = RULER_Y + RULER_H - 2
/** The first row's top, a row's height and the step to the next; five rows show at once. */
private const val ROWS_Y = PANEL_Y + 74
private const val ROW_H = 88
private const val ROW_STEP = 96
private const val ROWS_SHOWN = 5
/** The rows are cut here, above and below, room kept for a focused programme's glass. */
private const val ROWS_CLIP_Y = ROWS_Y - 6
private const val ROWS_CLIP_H = (ROWS_SHOWN - 1) * ROW_STEP + ROW_H + 12
/** What OK does, at the sheet's foot, under the rows' cut; the sheet ends as far under it as the ruler lies inside its top. */
private const val HINT_Y = ROWS_Y + (ROWS_SHOWN - 1) * ROW_STEP + ROW_H + 12
private const val PANEL_H = HINT_Y + HINT_H + (RULER_Y - PANEL_Y) - PANEL_Y
/**
 * The foot pill that says something (a reminder set or taken back) in the hint's place, centred on it (half the hint's
 * height, half the pill's 56): its usual place would lie over the fifth row's foot.
 */
private const val NOTE_BOTTOM = 1080 - (HINT_Y + HINT_H / 2 + 28)
/** The channels' column, and the grid: five half hours (GuideGrid.SPAN) between it and the right gutter. */
private const val CHANNEL_W = 320
private const val GRID_X = GUTTER + CHANNEL_W + 16
private const val GRID_W = 1920 - GUTTER - GRID_X
/** The gap after a programme that ends inside the ruler; a programme narrower than [NARROW] stays empty (Vesper Home's). */
private const val BLOCK_GAP = 8
private const val NARROW = 72
private const val BLOCK_R = 16
/** How far a focused programme's glass grows round it, each side: half the gap, so it never covers its neighbour. */
private const val GROW = 4

/**
 * The guide's words, the kit's roles: over the artwork with the spotlight's shadows (a place's title, its facts and its
 * plot), and on its glass (a card's name and line for the channels; the ruler's times and a programme's in Look's tones).
 */
private val WORDS_SHADOW = Shadow(Color(0xB3000000), Offset(0f, 3f), 16f)
private val TITLE = Type.placeTitle.copy(shadow = Shadow(Color(0xBF000000), Offset(0f, 5f), 24f))
private val LINE = Type.facts.copy(shadow = WORDS_SHADOW)
private val PLOT = Type.plot.copy(shadow = WORDS_SHADOW)
private val RULER = manrope(22, 600, Look.Dark.body, tabular = true)
private val CELL_NAME = Type.cardName
private val CELL_SOURCE = Type.cardLine
private val BLOCK_NAME = manrope(24, 700, Look.Dark.text, line = 30)
private val BLOCK_TIMES = manrope(20, 500, Look.Dark.meta, line = 26, tabular = true)

/** A programme's glass at rest, the one on now a little lighter, and their rims; the channels' cells, the focused row's lit. */
private val BLOCK = Color(0x14FFFFFF)
private val BLOCK_RIM = Color(0x22FFFFFF)
private val BLOCK_NOW = Color(0x26FFFFFF)
private val BLOCK_NOW_RIM = Color(0x3DFFFFFF)
private val CELL = Color(0x0DFFFFFF)
private val CELL_RIM = Color(0x1AFFFFFF)
private val CELL_ON = Color(0x29FFFFFF)
private val CELL_ON_RIM = Color(0x4DFFFFFF)
/** The part of the programme on now already gone, a shade lighter (Vesper Home's). */
private val ELAPSED = Color(0x0FFFFFFF)
/** The ruler's ticks and line. */
private val TICK = Color(0x66FFFFFF)
private val AXIS = Color(0x2EFFFFFF)
/** Vesper Home's line of now: a translucent red behind the programmes, so it never runs through a title; its dot whole. */
private val NOW_LINE = Cinema.live.copy(alpha = .45f)

/**
 * The guide, as Vesper Home's (its GuideActivity, in Inicio's look): at the top, over what the focus rests on full screen,
 * what the focus is on; under it, on one glass sheet, the channels down the left, the household's favourites first, each
 * programme a block as long as it lasts on a ruler of two and a half hours, Vesper Home's red line of now across them. Up
 * and Down change channel, Left and Right the time; OK puts the channel on (or opens its app), or on a programme still to
 * come asks to be told as it starts (Avísame). It reads only what LiveKeeper keeps. Opened on [start], a channel's key.
 */
@Composable
fun GuiaScreen(start: String?, onWatch: (Channel) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val menus = LocalCardMenus.current
    var apps by remember { mutableStateOf(LiveApps.last ?: LiveApps.NONE) }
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
    GuiaContent(channels, LiveKeeper.guide, LiveFavourites.current, rememberLiveNow(), start, apps,
        onWatch = { channel ->
            if (channel.origin != Origin.APP) onWatch(channel)
            // A broadcaster's app that did not open: the pill at the foot says so (look.md 8)
            else if (!openApp(context, channel)) {
                menus.say(context.getString(R.string.live_app_missing, channel.app?.let { apps.labels[it] } ?: channel.name))
            }
        },
        onFavourite = { LiveFavourites.toggle(context, it.key) },
        onPlace = onPlace, onBack = onBack,
        reminders = reminders,
        onRemind = { channel, programme ->
            val on = Reminders.toggleProgramme(context, channel, programme)
            menus.say(if (on) context.getString(R.string.live_reminder_set, clockOf(programme.start))
                else context.getString(R.string.live_reminder_off))
        })
}

/**
 * The guide as GuiaScreen draws it from what it is given (the shots draw it so). [reminders]: the ids of the programmes
 * the household asked to be told of (live/Reminders.kt); OK on a programme still to come asks or stops asking ([onRemind]).
 * The grid is one focus: the programme it is on is drawn focused, Vesper Home's focus glass and ring.
 */
@Composable
internal fun GuiaContent(channels: List<Channel>, guide: Guide, favourites: Favourites, now: Long, start: String?,
                         apps: LiveApps, onWatch: (Channel) -> Unit, onFavourite: (Channel) -> Unit,
                         onPlace: (Place) -> Boolean, onBack: () -> Unit, reminders: Set<String> = emptySet(),
                         onRemind: (Channel, Programme) -> Unit = { _, _ -> }) {
    val look = LocalLook.current
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    DisposableEffect(menus) {
        menus.noteBottom = NOTE_BOTTOM
        onDispose { menus.noteBottom = null }
    }
    val offset = remember(now / 3600) { ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(now)).totalSeconds.toLong() }
    // The ruler starts no earlier than the half hour now is in; its times are counted from there
    val earliest = GuideGrid.halfHour(now, offset)
    val base = remember { earliest }
    var focusKey by remember { mutableStateOf(start ?: channels.firstOrNull()?.key) }
    val row = channels.indexOfFirst { it.key == focusKey }.coerceAtLeast(0)
    var first by remember { mutableIntStateOf((row - 2).coerceIn(0, maxOf(channels.size - ROWS_SHOWN, 0))) }
    var focusTime by remember { mutableLongStateOf(now) }
    var window by remember { mutableLongStateOf(earliest) }
    /** The focus on the actions ([top]) or on the top bar's round buttons ([bar]), else on the grid. */
    var top by remember { mutableStateOf(false) }
    var bar by remember { mutableStateOf(false) }
    var button by remember { mutableIntStateOf(0) }
    var barButton by remember { mutableIntStateOf(0) }
    val grid = remember { FocusRequester() }
    /** Ver ahora, Canal favorito and Avísame (on a programme still to come), and the round buttons. */
    val buttons = remember { List(3) { FocusRequester() } }
    val bars = remember { List(3) { FocusRequester() } }
    // The ruler never shows the past: as time goes on, it moves on with it
    LaunchedEffect(earliest) { if (window < earliest) window = earliest }
    // The ruler and the rows glide where they go, Motion's one decelerating move a key (Inicio's rows' own), taken on from
    // where they are by the next; with Menos animaciones they are there at once
    val shift = remember { Animatable((window - base).toFloat()) }
    LaunchedEffect(window) { shift.animateTo((window - base).toFloat(), Motion.glide()) }
    val scrolled = remember { Animatable(first.toFloat()) }
    LaunchedEffect(first) { scrolled.animateTo(first.toFloat(), Motion.glide()) }

    val channel = channels.getOrNull(row)
    /** A channel's programmes the focus can take: from the one on now on. */
    fun ahead(of: Channel?) = of?.let { c -> guide[c.key].filter { it.stop > now } }.orEmpty()
    val programmes = ahead(channel)
    val index = GuideGrid.indexAt(programmes, maxOf(focusTime, now))
    val focused = programmes.getOrNull(index)
    /** A programme still to come has the focus: OK, and Avísame, ask to be told as it starts. */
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
        runCatching { buttons[if (which == 2 && !toCome) 0 else which].requestFocus() }
    }

    fun focusBar(which: Int) {
        runCatching { bars[which].requestFocus() }
    }

    fun focusGrid() {
        runCatching { grid.requestFocus() }
    }

    /**
     * Where the guide opened (on [start], else its first channel) at the programme on now, the ruler at now: Back goes
     * there from anywhere, the rows as they opened, and from there out ([backOnRows]).
     */
    val homeRow = channels.indexOfFirst { it.key == start }.coerceAtLeast(0)
    val atStart = !top && !bar && row == homeRow && focusTime <= now && window == earliest

    fun toStart(): Boolean {
        val home = channels.getOrNull(homeRow) ?: return false
        focusKey = home.key
        first = (homeRow - 2).coerceIn(0, maxOf(channels.size - ROWS_SHOWN, 0))
        focusTime = now
        window = earliest
        focusGrid()
        return true
    }

    // Back over the guide (the player closed): the focus where it was
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        awaitFrame()
        when {
            bar -> focusBar(barButton)
            top && channel != null -> focusTop(button)
            else -> focusGrid()
        }
    }

    // The canvas follows the programme the focus rests on (Inicio's rule for its hero)
    val shown = channel to focused
    var rested by remember { mutableStateOf(shown) }
    LaunchedEffect(shown) {
        delay(HERO_REST_MS)
        rested = shown
    }
    // Vesper Home's fade in the theme's ground, baked once a theme: the page draws once it is there, never a frame without
    // it (a first frame brighter than the rest); a theme changed keeps the last until the new one is made
    val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
    // A page never opens over the bare ground: the first programme's picture fades in over the one on the screen
    val frost = LocalFrost.current
    val startArt = remember { if (channel != null) frost?.art else null }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered && shade != null) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.key == Key.Back) {
                backOnRows(atStart, ::toStart, onBack)
                return@onPreviewKeyEvent true
            }
            when {
                bar -> when (event.key) {
                    Key.DirectionUp -> true
                    Key.DirectionDown -> {
                        if (channel != null) focusTop(button) else focusGrid()
                        true
                    }
                    else -> false
                }
                top -> when (event.key) {
                    // The top: the clock's capsule's mark while a song is queued, else the round buttons
                    Key.DirectionUp -> {
                        if (!CapsuleKeys.reach()) focusBar(0)
                        true
                    }
                    Key.DirectionDown -> {
                        focusGrid()
                        true
                    }
                    else -> false
                }
                else -> when (event.key) {
                    Key.DirectionUp -> {
                        if (row > 0) moveTo(row - 1) else if (channel != null) focusTop(0)
                        true
                    }
                    Key.DirectionDown -> {
                        moveTo(row + 1)
                        true
                    }
                    // Nothing before the programme on now: the focus stays
                    Key.DirectionLeft -> {
                        step(-1)
                        true
                    }
                    Key.DirectionRight -> {
                        step(1)
                        true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (toCome) onRemind(channel, focused) else channel?.let(onWatch)
                        true
                    }
                    else -> false
                }
            }
        }
    ) {
        // The canvas: what the focus rests on full screen, else its channel's tone, under Vesper Home's fade
        rested.first?.let { LiveBackdrop(rested.second?.art, it.tone, 1080, start = startArt) }
        shade?.let { ScreenLayer(it) }
        ScreenLayer(remember { shelvesScrim() })

        if (channel == null) {
            // No channels yet: the kit's message, where En directo's says it
            EmptyState(stringResource(R.string.live_none), Modifier.offset(GUTTER.dp, Home.SHELVES_TOP.dp),
                line = stringResource(R.string.try_again), icon = Icons.live)
        } else {
            GuideWords(channel, focused, now, apps, reminded)
        }

        // The grid's sheet, frosted from the canvas (look.md, rule 6), the day the ruler is on and its half hours; none
        // while there is no channel
        if (channel != null) {
            Box(Modifier.offset(PANEL_X.dp, PANEL_Y.dp).size(PANEL_W.dp, PANEL_H.dp).glass(PANEL_R.dp))
            Caps(dayOf(window, now), 20, Look.Dark.body, Modifier.offset(GUTTER.dp, (RULER_Y + 4).dp))
            Ruler(window, { shift.value }, base, Modifier.offset(GRID_X.dp, RULER_Y.dp))
            // Vesper Home's line of now, behind the rows: it never runs through a title
            NowLine({ shift.value }, base, now)
        }

        // The rows: the focused one marked, the five on show whole, those coming in and going out fading. The grid is the
        // page's one focus below the actions, there with no channel too, so Back always reaches the page
        Box(Modifier
            .offset(y = ROWS_CLIP_Y.dp)
            .fillMaxWidth()
            .height(ROWS_CLIP_H.dp)
            .clipToBounds()
            .focusRequester(grid)
            .onFocusChanged {
                if (it.isFocused) {
                    top = false
                    bar = false
                }
            }
            .focusable()) {
            val from = (first - 1).coerceAtLeast(0)
            val to = minOf(first + ROWS_SHOWN, channels.lastIndex)
            for (r in from..to) {
                val rowChannel = channels[r]
                key(rowChannel.key) {
                    val isRow = r == row
                    GuideRow(rowChannel, guide[rowChannel.key], window, base, { shift.value }, now,
                        focusedStart = if (isRow && !top && !bar) focused?.start ?: NO_GUIDE else null,
                        marked = isRow, favourite = rowChannel.key in favourites, apps = apps,
                        reminded = { programmeId(rowChannel.key, it.start) in reminders },
                        modifier = Modifier
                            .offset(y = (ROWS_Y - ROWS_CLIP_Y).dp)
                            .graphicsLayer {
                                val place = r - scrolled.value
                                translationY = (place * ROW_STEP).dp.toPx()
                                alpha = (1f - maxOf(-place, place - (ROWS_SHOWN - 1), 0f)).coerceIn(0f, 1f)
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            })
                }
            }
        }

        if (channel != null) {
            // What OK does where the focus is: on a programme still to come it asks to be told, or stops asking. It makes
            // way while the pill at the foot says something (a reminder set or taken back), which would lie over it
            val hint = when {
                !toCome || top || bar -> R.string.live_guide_hint
                reminded -> R.string.live_guide_hint_unremind
                else -> R.string.live_guide_hint_remind
            }
            val hintShown by animateFloatAsState(if (menus.note == null) 1f else 0f, Motion.fade(), label = "guide hint")
            KeyHint(stringResource(hint), Modifier.offset(GUTTER.dp, HINT_Y.dp).graphicsLayer {
                alpha = hintShown
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        }

        if (channel != null) {
            // The actions, Vesper Home's pills: Ver ahora, the heart, and Avísame (or Quitar aviso) on a programme to come,
            // last, so nothing before it moves as it comes and goes
            Row(Modifier.offset(GUTTER.dp, ACTIONS_Y.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ActionPill(stringResource(R.string.live_watch), Icons.play, onClick = { onWatch(channel) }, primary = true,
                    modifier = Modifier.focusRequester(buttons[0]).nudge(first = true, last = false),
                    onFocused = {
                        if (it) {
                            top = true
                            bar = false
                            button = 0
                        }
                    })
                ActionPill(stringResource(R.string.live_favourite), if (channel.key in favourites) Icons.heartFull else Icons.heart,
                    onClick = { onFavourite(channel) },
                    modifier = Modifier.focusRequester(buttons[1]).nudge(first = false, last = !toCome),
                    onFocused = {
                        if (it) {
                            top = true
                            bar = false
                            button = 1
                        }
                    })
                if (toCome) {
                    ActionPill(stringResource(if (reminded) R.string.live_unremind else R.string.live_remind), Icons.bell,
                        onClick = { onRemind(channel, focused) },
                        modifier = Modifier.focusRequester(buttons[2]).nudge(first = false, last = true),
                        onFocused = {
                            if (it) {
                                top = true
                                bar = false
                                button = 2
                            }
                        })
                }
            }
        }

        // Vesper Home's top bar: the clock's capsule at the left, the round buttons (Buscar, Mi lista, Ajustes) at the right
        Clock(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp))
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = Home.BAR_TOP.dp, end = Cinema.EDGE.dp), bars, canFocus = true,
            onPlace = { onPlace(it) },
            onFocused = {
                bar = true
                top = false
                barButton = it
            },
            onLeft = { CapsuleKeys.reach() },
            onDown = {
                if (channel != null) focusTop(button) else focusGrid()
                true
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
 * What the focus is on, as the spotlight tells a card (Vesper Home's guide's left panel): the live dot while it is on, the
 * channel and where it comes from in the accent's capitals; its name and episode; when it is (now and how long is left,
 * or tomorrow), what kind, the bell that says the household will be told, or where an app's channel opens; its plot.
 * Each change fades over the last.
 */
@Composable
private fun GuideWords(channel: Channel, programme: Programme?, now: Long, apps: LiveApps, reminded: Boolean) {
    val accent = LocalLook.current.accent
    FadeSwap(Triple(channel, programme, reminded)) { (shownChannel, shown, told) ->
        val on = shown?.let { it.start <= now && now < it.stop } == true
        Column(Modifier.offset(GUTTER.dp, WORDS_TOP.dp).widthIn(max = WORDS_W.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (on) {
                    LiveDot()
                    Spacer(Modifier.width(12.dp))
                }
                Caps("${shownChannel.name} · ${sourceOf(shownChannel, apps)}", 20, accent, shadow = true)
            }
            BasicText(shown?.let { fullTitle(it) } ?: shownChannel.name, Modifier.padding(top = 8.dp), style = TITLE,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val parts = buildList {
                shown?.let { p ->
                    if (on) {
                        add(stringResource(R.string.live_now_line, stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(p, now)))))
                        add(timesOf(p))
                    } else add(whenOf(p, now))
                    p.genre?.let { add(stringResource(it.label)) }
                }
                if (shownChannel.origin == Origin.APP) add(inAppLine(shownChannel, apps))
                else if (shown == null) add(stringResource(R.string.live_no_guide))
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // On now: how far along, before when it ends (Vesper Home's guide's bar)
                if (shown != null && on) {
                    BegunBar(Schedule.progress(shown, now))
                    Spacer(Modifier.width(18.dp))
                }
                BasicText(parts.joinToString("  ·  "), style = LINE, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                if (told) {
                    Spacer(Modifier.width(20.dp))
                    Icon(Icons.bell, accent, 24.dp)
                    Spacer(Modifier.width(10.dp))
                    BasicText(stringResource(R.string.live_reminded), style = LINE, maxLines = 1)
                }
            }
            shown?.plot?.let {
                BasicText(it, Modifier.padding(top = 4.dp), style = PLOT, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A programme to come: "Hoy · 21:30 – 22:30", or "Mañana · 9:00 – 9:30" (Vesper Home's "Today · 15:00 – 18:00"). */
@Composable
private fun whenOf(programme: Programme, now: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochSecond(programme.start).atZone(zone).toLocalDate()
    val today: LocalDate = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    return stringResource(if (day.isAfter(today)) R.string.live_tomorrow else R.string.live_today, timesOf(programme))
}

/**
 * The ruler (Vesper Home's guide's): each half hour's time over its tick, on a hairline, sliding with the grid; a time
 * whose room runs out at either end fades away.
 */
@Composable
private fun Ruler(window: Long, shift: () -> Float, base: Long, modifier: Modifier) {
    // The marks the ruler may show as it slides to [window]: from a ruler's width before it to two after
    val marks = remember(window) { LongArray(16) { window + (it - 5) * GuideGrid.STEP } }
    Layout(content = {
        for (mark in marks) BasicText(clockOf(mark), style = RULER, maxLines = 1)
    }, modifier = modifier.drawBehind {
        val px = size.width / GuideGrid.SPAN
        val s = shift()
        val line = 1.5.dp.toPx()
        drawRect(AXIS, topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
        val tick = 2.dp.toPx()
        val tall = 14.dp.toPx()
        for (i in marks.indices) {
            val x = ((marks[i] - base) - s) * px
            if (x >= 0f && x <= size.width) drawRect(TICK, topLeft = Offset(x - tick / 2, size.height - tall), size = Size(tick, tall))
        }
    }) { measurables, _ ->
        val s = shift()
        val px = GRID_W.dp.toPx() / GuideGrid.SPAN
        val width = GRID_W.dp.roundToPx()
        val gap = 10.dp.toPx()
        val fade = 40.dp.toPx()
        val placed = measurables.mapIndexedNotNull { i, measurable ->
            val x = ((marks[i] - base) - s) * px + gap
            if (x < -fade || x > width) null else measurable.measure(Constraints()) to x
        }
        layout(width, RULER_H.dp.roundToPx()) {
            placed.forEach { (placeable, x) ->
                // Faded where it nears either end: the grid's left edge, past the tick, and the right gutter
                val room = minOf(x - gap + fade, width - x - placeable.width)
                val shown = (room / fade).coerceIn(0f, 1f)
                if (shown > 0f) placeable.placeWithLayer(x.roundToInt(), 0) {
                    alpha = shown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            }
        }
    }
}

/**
 * Vesper Home's line of now (its CHANGELOG 1.3.1: "the now line sits behind the titles"): a translucent red from the
 * ruler's line, where its dot sits whole, down behind the rows, drawn before them so no title is ever crossed.
 */
@Composable
private fun NowLine(shift: () -> Float, base: Long, now: Long) {
    Spacer(Modifier.fillMaxSize().drawBehind {
        val x = GRID_X.dp.toPx() + ((now - base) - shift()) * GRID_W.dp.toPx() / GuideGrid.SPAN
        if (x < GRID_X.dp.toPx() || x > (GRID_X + GRID_W).dp.toPx()) return@drawBehind
        val width = 4.dp.toPx()
        val top = AXIS_Y.dp.toPx()
        val bottom = (ROWS_CLIP_Y + ROWS_CLIP_H).dp.toPx()
        drawRect(NOW_LINE, topLeft = Offset(x - width / 2, top), size = Size(width, bottom - top))
        drawCircle(Cinema.live, 7.dp.toPx(), Offset(x, top))
    })
}

/**
 * A channel's row: its cell (its mark, name and where it comes from, lit while the focus is on its row, a heart before a
 * favourite's name as Vesper Home's star), then its programmes, each as wide as it lasts on the ruler, the one on now a
 * little lighter, the focused one in the focus glass. A channel with no guide has one block: "En directo", or where it
 * opens.
 */
@Composable
private fun GuideRow(channel: Channel, programmes: List<Programme>, window: Long, base: Long, shift: () -> Float, now: Long,
                     focusedStart: Long?, marked: Boolean, favourite: Boolean, apps: LiveApps, reminded: (Programme) -> Boolean,
                     modifier: Modifier) {
    val accent = LocalLook.current.accent
    Box(modifier.fillMaxWidth().height(ROW_H.dp)) {
        Row(Modifier
            .offset(GUTTER.dp, 0.dp)
            .size(CHANNEL_W.dp, ROW_H.dp)
            .drawBehind {
                rimmed(if (marked) CELL_ON else CELL, 18.dp.toPx(), if (marked) CELL_ON_RIM else CELL_RIM, 1.5.dp.toPx())
            }
            .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ChannelMark(channel, apps, side = 56, radius = 14, letters = 19)
            Spacer(Modifier.width(14.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (favourite) {
                        Icon(Icons.heartFull, accent, 18.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    BasicText(shortName(channel), style = CELL_NAME, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicText(sourceOf(channel, apps), style = CELL_SOURCE, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // What may show as the ruler slides: from a ruler's width before it to two after
        val near = remember(programmes, window) { Schedule.window(programmes, window - GuideGrid.SPAN, window + 2 * GuideGrid.SPAN) }
        val none = near.isEmpty()
        val label = if (channel.origin == Origin.APP) inAppLine(channel, apps) else stringResource(R.string.live_no_guide)
        val blocks = if (none) listOf(Programme(window - GuideGrid.SPAN, window + 3 * GuideGrid.SPAN, label)) else near
        val lit = when {
            focusedStart == null -> -1
            none -> if (focusedStart == NO_GUIDE) 0 else -1
            else -> blocks.indexOfFirst { it.start == focusedStart }
        }
        Layout(content = {
            blocks.forEachIndexed { i, programme ->
                key(programme.start) {
                    val visible = minOf(programme.stop, window + GuideGrid.SPAN) - maxOf(programme.start, window)
                    val onNow = !none && programme.start <= now && now < programme.stop
                    GuideBlock(programme, focused = i == lit, onNow = onNow,
                        narrow = visible * GRID_W / GuideGrid.SPAN < NARROW, times = !none,
                        bell = !none && programme.start > now && reminded(programme),
                        // From the block's left edge, where it is cut by the ruler's start, to now: the seconds gone
                        elapsed = { if (onNow) (now - base) - maxOf((programme.start - base).toFloat(), shift()) else 0f })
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
                // The focused one over its neighbours, its glass a little outside its edge
                placed.forEach { (placeable, x, i) -> placeable.place(x, 0, zIndex = if (i == lit) 1f else 0f) }
            }
        }
    }
}

/**
 * A programme's block: quiet glass with a hairline, the one on now a little lighter and lighter still where it is gone
 * ([elapsed], in seconds from the block's left edge); focused, Vesper Home's focus glass and its 3 px ring, grown [GROW] px
 * round it (its words stay as they are); one the household asked to be told of, its bell before its times. Too narrow
 * for a title, it stays empty (Vesper Home's).
 */
@Composable
private fun GuideBlock(programme: Programme, focused: Boolean, onNow: Boolean, narrow: Boolean, times: Boolean, bell: Boolean,
                       elapsed: () -> Float) {
    val accent = LocalLook.current.accent
    val p = cinemaFocus(focused)
    Box(Modifier
        .fillMaxSize()
        .drawBehind {
            val q = p.value
            val radius = BLOCK_R.dp.toPx()
            rimmed(if (onNow) BLOCK_NOW else BLOCK, radius, if (onNow) BLOCK_NOW_RIM else BLOCK_RIM, 1.5.dp.toPx(), 1f - q)
            val gone = elapsed() * GRID_W.dp.toPx() / GuideGrid.SPAN
            if (onNow && gone > 0f && q < .99f) clipRect(right = gone.coerceAtMost(size.width)) {
                drawRoundRect(ELAPSED, cornerRadius = CornerRadius(radius), alpha = 1f - q)
            }
            if (q > .01f) {
                val grow = GROW.dp.toPx() * q * Motion.moves
                inset(-grow, -grow, -grow, -grow) { cinemaGlass(radius + grow, q) }
            }
        }
        .padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
        if (!narrow) Column {
            BasicText(fullTitle(programme), style = BLOCK_NAME, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Its times (how long is left is told above, in the focused programme's words)
            if (times) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (bell) {
                        Icon(Icons.bell, accent, 20.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    BasicText(timesOf(programme), style = BLOCK_TIMES, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
