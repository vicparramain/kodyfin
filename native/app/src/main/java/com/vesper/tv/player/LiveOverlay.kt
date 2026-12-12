package com.vesper.tv.player

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Schedule
import com.vesper.tv.ui.ChannelMark
import com.vesper.tv.ui.LiveApps
import com.vesper.tv.ui.LiveDot
import com.vesper.tv.ui.LiveProgress
import com.vesper.tv.ui.Notice
import com.vesper.tv.ui.clockOf
import com.vesper.tv.ui.fullTitle
import com.vesper.tv.ui.inAppLine
import com.vesper.tv.ui.openApp
import com.vesper.tv.ui.rememberLiveNow
import com.vesper.tv.ui.sourceOf
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// En directo's player (docs/redesign: DirectoReproductor), in board pixels
/** The list's dim reaches 820 px, clear from 700; its hairline stands at 700. */
private const val DIM_W = 820
private const val LINE_X = 700
/** The list: its panel from (72, 56), 600 wide, its rows 86 high 6 apart. */
private const val LIST_X = 72
private const val LIST_Y = 56
private const val LIST_W = 600
private const val ROW_H = 86
private const val ROW_GAP = 6
private const val LIST_ROWS = 8
/** Room round the rows for the focused one's 2 %. */
private const val ROOM = 12
/** The strip: 620 wide, 96 from the right and the bottom. */
private const val STRIP_W = 620
/** The strip goes this long after the last key, the list closed. */
private const val STRIP_MS = 8_000L
/** The lines keep left of the strip: its width, its 96 px from the right and 40 between. */
private const val STRIP_ASIDE = STRIP_W + 96f + 40f

private val ROW_LIFT = listOf(Shadow(16f, 30f, -12f, Look.Player.focusShadow))
private val HEADER = manrope(36, 700, Look.Dark.text, line = 44)
private val HELP = manrope(18, 500, Look.Dark.meta, line = 25)
private val STRIP_EYEBROW = manrope(16, 650, Look.Dark.body, line = 20, tracking = 0.1f)
private val STRIP_NOW = manrope(26, 640, Look.Dark.text, line = 32)
private val STRIP_LEFT = manrope(19, 520, Look.Dark.body, tabular = true)
private val STRIP_NEXT = manrope(20, 520, Look.Dark.body, line = 26, tabular = true)
private val FILTER = manrope(19, 600, Look.Dark.text)

/**
 * En directo over its channel (docs/redesign: DirectoReproductor): the strip of what is on and what comes after, and
 * the channel list, which Up and Down open and walk without changing anything; OK puts the focused channel on (or
 * opens its app), Back closes it, Right reaches its heart (Canal favorito). The list's pill picks what it lists: all the
 * channels (the favourites first), the favourites, or a group. There is nothing to seek: live TV plays at its edge.
 * With the list closed, Right opens Audio y subtítulos (LiveTracks.kt) where the stream has anything to choose.
 */
@Composable
internal fun LiveControls(playback: Playback, rest: FocusRequester) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps = LiveApps.last ?: LiveApps.NONE
    val favourites = LiveFavourites.current
    val guide = LiveKeeper.guide
    val now = rememberLiveNow()
    val playing = playback.channel
    val failed = playing != null && playback.channelFailed == playing.key
    val all = remember(LiveKeeper.lineup, apps) { LiveChannels.offered(LiveKeeper.lineup, apps.labels) }
    val filters = remember(all, favourites) {
        listOf<Group?>(null) + listOfNotNull(Group.FAVOURITES.takeIf { favourites.of(all).isNotEmpty() }) +
            all.map { it.group }.distinct()
    }
    // The favourites while the channel on is one of them (DirectoReproductor), else all of them
    var picked by remember { mutableStateOf(if (playing != null && playing.key in favourites) Group.FAVOURITES else null) }
    val filter = picked?.takeIf { it in filters }
    val list = remember(all, favourites, filter) {
        when (filter) {
            null -> LiveChannels.favouritesFirst(all, favourites)
            Group.FAVOURITES -> favourites.of(all)
            else -> all.filter { it.group == filter }
        }
    }
    var open by remember { mutableStateOf(false) }
    var stripShown by remember { mutableStateOf(true) }
    // Audio y subtítulos, offered while the stream has another sound or any subtitles (its tracks change as it is tuned)
    var tracksOpen by remember { mutableStateOf(false) }
    val trackChanges = playback.trackChanges
    val tracksOffered = remember(trackChanges, playing?.key) { playback.hasTrackChoice() }
    /** A key whose press was taken here: its release goes nowhere else (Back's would leave the player). */
    var swallowed by remember { mutableIntStateOf(-1) }
    var lastKey by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val rows = remember { HashMap<String, FocusRequester>() }
    val pill = remember { FocusRequester() }

    // The strip goes a moment after the last key while the list is closed
    LaunchedEffect(open, stripShown, lastKey, playing?.key) {
        if (open || !stripShown || failed) return@LaunchedEffect
        delay(STRIP_MS)
        stripShown = false
    }

    fun openOn(target: Channel?) {
        tracksOpen = false
        open = true
        stripShown = true
        scope.launch {
            val index = list.indexOfFirst { it.key == target?.key }.coerceAtLeast(0)
            listState.scrollToItem(maxOf(index - 3, 0))
            awaitFrame()
            list.getOrNull(index)?.let { runCatching { rows[it.key]?.requestFocus() } }
        }
    }

    // A channel that cannot be put on opens the list on its row, which says so
    LaunchedEffect(failed) { if (failed) openOn(playing) }

    fun close() {
        open = false
        tracksOpen = false
        scope.launch {
            awaitFrame()
            runCatching { rest.requestFocus() }
        }
    }

    fun put(channel: Channel) {
        when {
            channel.key == playing?.key && !failed -> close()
            channel.origin == Origin.APP -> if (!openApp(context, channel)) {
                notice = context.getString(R.string.live_app_missing, channel.app?.let { apps.labels[it] } ?: channel.name)
            }
            else -> {
                playback.tune(channel)
                stripShown = true
                close()
            }
        }
    }

    /** The channel before or after the one on, in the list's order (the remote's channel keys). */
    fun neighbour(by: Int): Channel? {
        val order = list.ifEmpty { all }
        if (order.isEmpty()) return null
        val at = order.indexOfFirst { it.key == playing?.key }
        return order[Math.floorMod((if (at < 0) 0 else at) + by, order.size)]
    }

    val dim by animateFloatAsState(if (open) 1f else 0f, tween(220), label = "list")
    // The strip makes way for Audio y subtítulos, which takes the screen's right
    val strip by animateFloatAsState(if ((stripShown || open) && !tracksOpen) 1f else 0f, tween(220), label = "strip")
    Box(Modifier
        .fillMaxSize()
        .onPreviewKeyEvent { event ->
            val code = event.nativeKeyEvent.keyCode
            if (event.type != KeyEventType.KeyDown) {
                if (event.type == KeyEventType.KeyUp && code == swallowed) {
                    swallowed = -1
                    return@onPreviewKeyEvent true
                }
                return@onPreviewKeyEvent false
            }
            lastKey++
            when (code) {
                // Nothing to seek nor to pause: live TV plays at its edge
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    stripShown = true
                    true
                }
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    // Audio y subtítulos lists the channel's own tracks: it goes as another is put on
                    if (tracksOpen) close()
                    neighbour(if (code == KeyEvent.KEYCODE_CHANNEL_UP) -1 else 1)?.let { put(it) }
                    true
                }
                KeyEvent.KEYCODE_BACK -> when {
                    open || tracksOpen -> {
                        close()
                        swallowed = code
                        true
                    }
                    stripShown -> {
                        stripShown = false
                        swallowed = code
                        true
                    }
                    // With nothing on screen Back leaves the player (its BackHandler)
                    else -> false
                }
                else -> false
            }
        }) {
        // Audio y subtítulos over the channel, which plays on (LiveTracks.kt); Back closes it
        AnimatedVisibility(tracksOpen, enter = fadeIn(tween(PANEL_MS, easing = SOFT)), exit = fadeOut(tween(FADE_MS))) {
            LiveTracksPanel(playback, channelLine(playing, guide, now))
        }
        // The channel's lines (a library channel's file's; a broadcaster's subtitles or captions once put on): over the
        // panel's dim and left of it, so a pick there can be judged, as the video player's are; left of the strip while it
        // shows; under the list's dim, away while it is open
        Subtitles(playback, aside = when {
            tracksOpen -> PANEL_ASIDE
            stripShown && !open -> STRIP_ASIDE
            else -> 0f
        }, hidden = open)
        // The list's dim and hairline, then the list
        if (dim > .01f) {
            Box(Modifier
                .size(DIM_W.dp, 1080.dp)
                .graphicsLayer {
                    alpha = dim
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .drawBehind {
                    val stops = Look.Live.listDim
                    drawRect(Brush.horizontalGradient(0f to stops[0], LINE_X / DIM_W.toFloat() to stops[1], 1f to stops[2]))
                    drawRect(Brush.verticalGradient(0f to Look.Live.listLine.copy(alpha = 0f), .3f to Look.Live.listLine,
                        .7f to Look.Live.listLine, 1f to Look.Live.listLine.copy(alpha = 0f)),
                        topLeft = Offset(LINE_X.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height))
                })
        }
        Column(Modifier
            .offset(LIST_X.dp, LIST_Y.dp)
            .width(LIST_W.dp)
            .graphicsLayer {
                alpha = dim
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.live_channels), style = HEADER, maxLines = 1,
                    modifier = Modifier.padding(start = 14.dp).weight(1f))
                FilterPill(filter?.let { stringResource(it.label) } ?: stringResource(R.string.live_all), open,
                    Modifier.focusRequester(pill)) {
                    picked = filters[(filters.indexOf(filter) + 1) % filters.size]
                }
            }
            Spacer(Modifier.height((20 - ROOM).dp))
            LazyColumn(state = listState,
                modifier = Modifier
                    .offset(x = (-ROOM).dp)
                    .width((LIST_W + 2 * ROOM).dp)
                    .height((LIST_ROWS * (ROW_H + ROW_GAP) - ROW_GAP + 2 * ROOM).dp),
                contentPadding = PaddingValues(ROOM.dp),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP.dp)) {
                items(list, key = { it.key }) { channel ->
                    ChannelRow(channel, guide, now, apps, favourites, playing = channel.key == playing?.key,
                        failed = failed && channel.key == playing?.key, open = open,
                        requester = rows.getOrPut(channel.key) { FocusRequester() },
                        onClick = { put(channel) },
                        onHeart = { LiveFavourites.toggle(context, channel.key) })
                }
            }
            BasicText(stringResource(R.string.live_list_help), style = HELP,
                modifier = Modifier.padding(start = 14.dp, top = (18 - ROOM).dp))
        }

        // The strip of the channel on (docs/redesign: DirectoReproductor's .tint)
        if (playing != null && strip > .01f) {
            Strip(playing, guide, now, apps, failed, tracksOffered, Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 96.dp, bottom = 96.dp)
                .graphicsLayer {
                    alpha = strip
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }

        // Where the focus rests with the list closed: Up and Down open it on the channel on, OK shows the strip, Right opens
        // Audio y subtítulos
        Box(Modifier
            .size(1.dp)
            .focusRequester(rest)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        openOn(playing)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        stripShown = !stripShown || open
                        true
                    }
                    // Right is the one key the channel leaves free: Up and Down are the list's, OK the strip's, the channel
                    // keys zap and Back leaves, while Left and Right only showed the strip. The panel comes in from the
                    // screen's right edge, where Right points, as the video player's side panels do, and the list keeps
                    // the left. With one sound and no subtitles there is nothing to choose: Right shows the strip, as before
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (tracksOffered && !failed) {
                            stripShown = false
                            tracksOpen = true
                        } else stripShown = true
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        stripShown = true
                        true
                    }
                    else -> false
                }
            }
            .focusable())
        Notice(notice, onGone = { notice = null })
    }
}

/** The list's pill (DirectoReproductor's .ppill on .tint-s, 44 high): what it lists; OK lists the next. */
@Composable
private fun FilterPill(label: String, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val content = lerp(Look.Dark.text, Look.Dark.ink, lift.value)
    Row(modifier
        .height(44.dp)
        .onFocusChanged { focused = it.isFocused }
        .focusProperties { canFocus = open }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grown = 1f + .05f * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val p = lift.value
            val radius = size.height / 2
            if (p < .99f) tint(radius)
            if (p > .01f) drawRoundRect(Look.Dark.text.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(label, style = FILTER.copy(color = content), maxLines = 1)
        Icon(Icons.chevronDown, content, size = 22.dp)
    }
}

/**
 * A channel in the list (DirectoReproductor's .erow, 86 high): its mark, its name, and what is on with how long is left;
 * the one on, "Viendo" with the red dot; the focused one lit, 2 % larger, with "OK cambia". Right reaches its heart.
 */
@Composable
private fun ChannelRow(channel: Channel, guide: Guide, now: Long, apps: LiveApps, favourites: Favourites, playing: Boolean,
                       failed: Boolean, open: Boolean, requester: FocusRequester, onClick: () -> Unit, onHeart: () -> Unit) {
    val scale = LocalDensity.current.density
    val heart = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var inside by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val shadow = remember(measured, scale) {
        if (measured == IntSize.Zero) null
        else Baked.shadow((measured.width / scale).roundToInt(), (measured.height / scale).roundToInt(), 18, ROW_LIFT, scale)
    }
    val on = Schedule.now(guide[channel.key], now)
    val marked = channel.key in favourites
    val note = when {
        failed -> stringResource(R.string.live_cannot_play)
        playing -> stringResource(R.string.live_watching, on?.let { fullTitle(it) } ?: sourceOf(channel, apps))
        on != null -> listOfNotNull(fullTitle(on), stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(on, now))),
            if (focused) stringResource(R.string.live_ok_changes) else null).joinToString(" · ")
        channel.origin == Origin.APP -> inAppLine(channel, apps)
        else -> listOfNotNull(sourceOf(channel, apps), if (focused) stringResource(R.string.live_ok_changes) else null)
            .joinToString(" · ")
    }
    Box(Modifier
        .fillMaxWidth()
        .height(ROW_H.dp)
        .onFocusChanged { inside = it.hasFocus }) {
        Row(Modifier
            .fillMaxSize()
            .onSizeChanged { measured = it }
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .focusProperties { canFocus = open }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    runCatching { heart.requestFocus() }
                    true
                } else false
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                val grown = 1f + .02f * lift.value
                scaleX = grown
                scaleY = grown
            }
            .drawBehind {
                val p = lift.value
                val corner = CornerRadius(18.dp.toPx())
                if (p > .01f && shadow != null) {
                    val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                    drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
                }
                if ((playing || inside) && p < .99f) drawRoundRect(Look.Live.playingRow, cornerRadius = corner)
                if (p > .01f) drawRoundRect(Look.Dark.text.copy(alpha = p), cornerRadius = corner)
            }
            .padding(start = 14.dp, end = 78.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            ChannelMark(channel, apps, side = 54, radius = 14, letters = if (channel.short.length <= 4) 17 else 14)
            Column(Modifier.weight(1f)) {
                val p = lift.value
                BasicText(channel.name, style = PlayerStyles.episodeRow.copy(color = lerp(Look.Dark.text, Look.Dark.ink, p)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (playing && !failed) LiveDot()
                    BasicText(note, style = PlayerStyles.episodeNote.copy(color = lerp(Look.Dark.meta, Look.Dark.inkNote, p)),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Canal favorito: shown on a favourite, and on the focused row to be reached with Right
        if (marked || inside) {
            HeartButton(marked, Modifier.align(Alignment.CenterEnd).padding(end = 16.dp).focusRequester(heart)
                .focusProperties { canFocus = open && inside }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            runCatching { requester.requestFocus() }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                }, rowLit = lift.value, onClick = onHeart)
        }
    }
}

/** The row's heart (Canal favorito), 44 round: quiet on the row, lit when focused. */
@Composable
private fun HeartButton(marked: Boolean, modifier: Modifier, rowLit: Float, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val rest = lerp(Look.Dark.meta, Look.Dark.inkNote, rowLit)
    Box(modifier
        .size(44.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .drawBehind {
            val p = lift.value
            if (p > .01f) drawCircle(Look.Dark.text.copy(alpha = p))
        }, contentAlignment = Alignment.Center) {
        Icon(if (marked) Icons.heartFull else Icons.heart, lerp(rest, Look.Dark.ink, lift.value), size = 24.dp)
    }
}

/**
 * What is on the channel on and what comes after (DirectoReproductor's strip): the red dot with the channel and where
 * it comes from, "Ahora · …", how much is left, "Después · 22:30 · …"; for a channel that cannot be put on, that.
 * Where its stream has anything to choose ([tracks]), the subtitles' mark and a chevron at its top right say that
 * Right opens Audio y subtítulos.
 */
@Composable
private fun Strip(channel: Channel, guide: Guide, now: Long, apps: LiveApps, failed: Boolean, tracks: Boolean,
                  modifier: Modifier) {
    val look = LocalLook.current
    val programmes = guide[channel.key]
    val on = Schedule.now(programmes, now)
    val next = Schedule.after(programmes, now)
    Column(modifier
        .width(STRIP_W.dp)
        .drawBehind { card(26.dp.toPx()) }
        .padding(horizontal = 30.dp, vertical = 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!failed) {
                LiveDot()
                Spacer(Modifier.width(10.dp))
            }
            BasicText("${channel.name} · ${sourceOf(channel, apps)}".uppercase(), style = STRIP_EYEBROW, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (tracks && !failed) {
                Spacer(Modifier.width(16.dp))
                Icon(Icons.subs, Look.Dark.meta, size = 22.dp)
                Icon(Icons.chevron, Look.Dark.meta, size = 18.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        val line = when {
            failed -> stringResource(R.string.live_cannot_play)
            on != null -> stringResource(R.string.live_now_line, fullTitle(on))
            else -> channel.name
        }
        BasicText(line, style = STRIP_NOW, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!failed && on != null) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LiveProgress(Schedule.progress(on, now), 300, 5, Look.Live.track, look.accentOnArt)
                BasicText(stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(on, now))), style = STRIP_LEFT, maxLines = 1)
            }
        }
        if (!failed && next != null) {
            Spacer(Modifier.height(16.dp))
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(Look.Live.divider))
            Spacer(Modifier.height(14.dp))
            val lead = stringResource(R.string.live_next) + " · " + clockOf(next.start) + " · "
            val text = buildAnnotatedString {
                append(lead)
                withStyle(SpanStyle(color = Look.Dark.text, fontWeight = FontWeight(600))) { append(fullTitle(next)) }
            }
            BasicText(text, style = STRIP_NEXT, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** What Audio y subtítulos says top left over a channel: its name and what is on ("La 1 · Telediario 2"). */
private fun channelLine(channel: Channel?, guide: Guide, now: Long): String {
    channel ?: return ""
    return listOfNotNull(channel.name, Schedule.now(guide[channel.key], now)?.let(::fullTitle)).joinToString(" · ")
}
