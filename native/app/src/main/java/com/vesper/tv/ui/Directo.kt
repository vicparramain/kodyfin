package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Origin
import com.vesper.tv.VesperApp
import com.vesper.tv.youtube.YouTube
import kotlinx.coroutines.CancellationException
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Schedule
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MetaLine
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// En directo's places, in board pixels (docs/redesign: Directo)
/** The first row's title, under the groups' pills; the focused row's title settles here. */
private const val LIVE_TOP = 490
/**
 * From a row's title to its cards: the board's 50 let a focused card at full lift reach the title's line, so Inicio's
 * landscape rows' (CardShape.LAND), and from a row's title to the next one's the 8 px more (the board's 490 to 812).
 */
private val LIVE_TITLE_TO_CARDS = CardShape.LAND.titleToCards
private val LIVE_ROW = 322 + LIVE_TITLE_TO_CARDS - 50
/** The gap between a row's cards. */
private val LIVE_GAP = CardShape.LAND.gap
/** The backdrop's height: the rows start over its lower part. */
private const val LIVE_BACKDROP = 720
/** From a card to its caption (540 + 198 to 752). */
private const val CAPTION_GAP = 14
/** Room left of the pills for the focused one's 5 %. */
private const val PILL_ROOM = 16
/** The rows composed round the focused one: the one above (fading out as the focus leaves it) and two below. */
private const val ROWS_ABOVE = 1
private const val ROWS_BELOW = 2

/** Where Directo's focus is: the hero's buttons, the groups' pills, or a row of channels. */
private enum class Zone { BUTTONS, PILLS, ROWS }

/**
 * En directo (docs/redesign: Directo): the channels by group, the household's favourites first (Los que marcaste,
 * primero), under a hero that tells what is on the focused channel once the focus rests on it. OK plays a channel in
 * Vesper ([onWatch]), or opens its broadcaster's app; Guía opens the guide on it ([onGuide]). It shows what LiveKeeper
 * keeps: the first lineup is made as Directo first opens, the guide in the background.
 */
@Composable
fun DirectoScreen(onWatch: (Channel) -> Unit, onGuide: (Channel?) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf(LiveApps.last) }
    var settled by remember { mutableStateOf(LiveApps.last != null && LiveKeeper.lineup != null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val app = context.applicationContext
        val read = withContext(Dispatchers.IO) {
            LiveFavourites.load(app)
            LiveApps.read(app)
        }
        LiveKeeper.load(app)
        apps = read
        settled = true
        LiveKeeper.ensure(app)
    }
    val shown = apps ?: LiveApps.NONE
    val lineup = LiveKeeper.lineup
    val channels = remember(lineup, shown) { LiveChannels.offered(lineup, shown.labels) }
    DirectoContent(channels, LiveKeeper.guide, LiveFavourites.current, rememberLiveNow(), settled, LiveKeeper.preparing, shown,
        notice, onNoticeGone = { notice = null },
        onWatch = { channel ->
            if (channel.origin != Origin.APP) onWatch(channel)
            else if (!openApp(context, channel)) {
                notice = context.getString(R.string.live_app_missing, channel.app?.let { shown.labels[it] } ?: channel.name)
            }
        },
        onGuide = onGuide,
        onFavourite = { LiveFavourites.toggle(context, it.key) },
        onPlace = onPlace, onBack = onBack,
        onRest = { channel ->
            // A broadcaster on YouTube live (La Séptima): its live found as the focus rests on it, ready for OK (kept 20 min)
            val link = channel.link?.takeIf { channel.origin == Origin.YOUTUBE } ?: return@DirectoContent
            runCatching { YouTube.live(VesperApp.of(context).http, link) }.onFailure { if (it is CancellationException) throw it }
        })
}

/**
 * Directo as drawn from what it is given (the shots draw it so): the hero, its buttons and the groups' pills over the
 * rows. Up and Down go between them by hand, as Compose's search would skip the rows faded away above the focus; Left at
 * the start of each opens the rail.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DirectoContent(channels: List<Channel>, guide: Guide, favourites: Favourites, now: Long, settled: Boolean,
                            preparing: Boolean, apps: LiveApps, notice: String?, onNoticeGone: () -> Unit,
                            onWatch: (Channel) -> Unit, onGuide: (Channel?) -> Unit, onFavourite: (Channel) -> Unit,
                            onPlace: (Place) -> Boolean, onBack: () -> Unit, onRest: suspend (Channel) -> Unit = {}) {
    val look = LocalLook.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val scope = rememberCoroutineScope()
    val rows = remember(channels, favourites) { LiveChannels.rows(channels, favourites) }
    val rowFocus = remember { HashMap<Group, RowFocus>() }
    val rowStates = remember { HashMap<Group, LazyListState>() }
    val pills = remember { HashMap<Group, FocusRequester>() }
    val buttons = remember { List(3) { FocusRequester() } }
    val root = remember { FocusRequester() }
    var zone by remember { mutableStateOf(Zone.ROWS) }
    var button by remember { mutableIntStateOf(0) }
    var focusedGroup by remember { mutableStateOf<Group?>(null) }
    var pillGroup by remember { mutableStateOf<Group?>(null) }
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    var restedChannel by remember { mutableStateOf<Channel?>(null) }
    var atEdge by remember { mutableStateOf(true) }
    var atEnd by remember { mutableStateOf(false) }
    var railOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var onRoot by remember { mutableStateOf(false) }
    val focusedRow = rows.indexOfFirst { it.first == focusedGroup }.coerceAtLeast(0)

    fun focusRow(index: Int) {
        val group = rows.getOrNull(index)?.first ?: return
        focusedGroup = group
        // A row far from the focus is composed only from the next frame on
        if (rowFocus[group]?.restore() != true) scope.launch {
            awaitFrame()
            rowFocus[group]?.restore()
        }
    }

    fun focusPill(group: Group?) {
        val target = group?.takeIf { wanted -> rows.any { it.first == wanted } } ?: rows.firstOrNull()?.first ?: return
        runCatching { pills[target]?.requestFocus() }
    }

    fun focusButton(which: Int) {
        runCatching { buttons[which].requestFocus() }
    }

    /** The focus back where it was: a page or the player over Directo closed, or the rows came. */
    fun focusBack() {
        when {
            rows.isEmpty() -> runCatching { root.requestFocus() }
            zone == Zone.BUTTONS -> focusButton(button)
            zone == Zone.PILLS -> focusPill(pillGroup)
            else -> focusRow(focusedRow)
        }
    }

    fun goUp() {
        when (zone) {
            Zone.ROWS -> if (focusedRow > 0) focusRow(focusedRow - 1) else focusPill(rows.getOrNull(focusedRow)?.first)
            Zone.PILLS -> focusButton(button)
            // The top: the clock's capsule's mark while a song is queued
            Zone.BUTTONS -> CapsuleKeys.reach()
        }
    }

    fun goDown() {
        when (zone) {
            Zone.BUTTONS -> focusPill(rows.getOrNull(focusedRow)?.first)
            Zone.PILLS -> focusRow(rows.indexOfFirst { it.first == pillGroup }.coerceAtLeast(0))
            Zone.ROWS -> if (focusedRow < rows.lastIndex) focusRow(focusedRow + 1)
        }
    }

    // The focus is always somewhere here while Directo is on top: on the page until it has channels, then on the first
    // card; back where it was as the guide or the player over it closes
    LaunchedEffect(holding, onRoot, covered, rows) {
        if (covered || (holding && !(onRoot && rows.isNotEmpty()))) return@LaunchedEffect
        awaitFrame()
        focusBack()
    }
    // Favoritos coming or going while the focus is above the rows: they start again from the first (a channel just
    // marked shows at once in Favoritos); a row gone gives its place to the first
    LaunchedEffect(rows) {
        if (zone != Zone.ROWS || rows.none { it.first == focusedGroup }) focusedGroup = rows.firstOrNull()?.first
    }
    // The hero tells the first channel at once, then a channel only once the focus rests on it (Inicio's rule)
    LaunchedEffect(focusedChannel) {
        if (restedChannel != null) delay(HERO_REST_MS)
        restedChannel = focusedChannel
    }
    LaunchedEffect(restedChannel?.key) { restedChannel?.let { onRest(it) } }
    val rested = restedChannel ?: focusedChannel
    val subject = rested?.let { wanted -> channels.firstOrNull { it.key == wanted.key } } ?: rows.firstOrNull()?.second?.firstOrNull()
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.liveScrims(look, density.density) }
    }
    // The rows move only here: the focused one's title to the first row's place
    val scroll = remember { Animatable(0f) }
    LaunchedEffect(focusedRow) {
        scroll.animateTo(focusedRow * LIVE_ROW.toFloat(), tween(280, easing = FastOutSlowInEasing))
    }
    val pivotSpec = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val subjectOn = subject?.let { Schedule.now(guide[it.key], now) }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.DirectionLeft -> if (atEdge || rows.isEmpty()) {
                    railOpen = true
                    true
                } else false
                // Nothing past the last button, pill or card: Compose's search would find a card of another row
                Key.DirectionRight -> atEnd || rows.isEmpty()
                Key.DirectionUp -> {
                    if (rows.isNotEmpty()) goUp()
                    true
                }
                Key.DirectionDown -> {
                    if (rows.isNotEmpty()) goDown()
                    true
                }
                else -> false
            }
        }
        .onFocusChanged {
            holding = it.hasFocus
            onRoot = it.isFocused
        }
        .focusRequester(root)
        .focusable()
    ) {
        Box(Modifier.fillMaxWidth().height(LIVE_BACKDROP.dp)) {
            if (subject != null) LiveBackdrop(subjectOn?.art, subject.tone, LIVE_BACKDROP)
        }
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((LIVE_BACKDROP + 4).dp))
        }
        LiveHero(subject, guide, now, apps)

        if (subject != null) {
            // Ver ahora, Guía and the heart (docs/redesign: Directo's .btn glass, the heart round)
            Row(Modifier.offset(GUTTER.dp, 316.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PillButton(stringResource(R.string.live_watch), Icons.play, onClick = { onWatch(subject) },
                    modifier = Modifier.focusRequester(buttons[0]).onFocusChanged {
                        if (it.isFocused) {
                            zone = Zone.BUTTONS
                            button = 0
                            atEdge = true
                            atEnd = false
                        }
                    })
                PillButton(stringResource(R.string.live_guide), Icons.guide, onClick = { onGuide(subject) },
                    modifier = Modifier.focusRequester(buttons[1]).onFocusChanged {
                        if (it.isFocused) {
                            zone = Zone.BUTTONS
                            button = 1
                            atEdge = false
                            atEnd = false
                        }
                    })
                PillButton(stringResource(R.string.live_favourite), if (subject.key in favourites) Icons.heartFull else Icons.heart,
                    onClick = { onFavourite(subject) }, round = true,
                    modifier = Modifier.focusRequester(buttons[2]).onFocusChanged {
                        if (it.isFocused) {
                            zone = Zone.BUTTONS
                            button = 2
                            atEdge = false
                            atEnd = true
                        }
                    })
            }
        }

        if (rows.isNotEmpty()) {
            // The groups (docs/redesign: Directo's .pill glass): the one whose row is on show marked; OK goes to its row
            val shownGroup = rows.getOrNull(focusedRow)?.first
            Row(Modifier
                .padding(start = (GUTTER - PILL_ROOM).dp)
                .offset(y = 412.dp)
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = PILL_ROOM.dp, end = GUTTER.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEachIndexed { index, (group, _) ->
                    LivePill(stringResource(group.label), on = group == shownGroup,
                        modifier = Modifier.focusRequester(pills.getOrPut(group) { FocusRequester() }),
                        onFocused = {
                            zone = Zone.PILLS
                            pillGroup = group
                            atEdge = index == 0
                            atEnd = index == rows.lastIndex
                        },
                        onClick = { focusRow(index) })
                }
            }
        }

        when {
            !settled -> Unit
            rows.isEmpty() && preparing -> Message(stringResource(R.string.live_preparing))
            rows.isEmpty() -> Message(stringResource(R.string.live_none))
        }

        // Only the rows round the focus are composed (a dozen groups' pictures would all load at once), each in its place
        rows.forEachIndexed { index, (group, list) ->
            if (index >= focusedRow - ROWS_ABOVE && index <= focusedRow + ROWS_BELOW) key(group) {
                Box(Modifier
                    .fillMaxWidth()
                    .offset(y = (LIVE_TOP + index * LIVE_ROW).dp)
                    .graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
                    Faded(shown = index >= focusedRow) {
                        LiveRow(group, list, guide, now, apps, pivotSpec, rowFocus.getOrPut(group) { RowFocus() },
                            rowStates.getOrPut(group) { LazyListState() },
                            onFocused = { card, channel ->
                                zone = Zone.ROWS
                                focusedGroup = group
                                focusedChannel = channel
                                atEdge = card == 0
                                atEnd = card == list.lastIndex
                            },
                            onClick = onWatch)
                    }
                }
            }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))
        Notice(notice, onGone = onNoticeGone)
        Rail(Place.LIVE, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.LIVE && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/** The eyebrow's line beside the live chip (docs/redesign: Directo, 600 22px/30px in the page's text colour). */
private fun eyebrowStyle(look: Look) = manrope(22, 600, look.text, line = 30)

/**
 * What the hero says of the channel: the live chip with the channel and where it comes from, what is on and its episode,
 * when and what kind, how much is left and what comes after; for a channel with no guide, its name and where it opens.
 * Each change fades over the last.
 */
@Composable
private fun LiveHero(subject: Channel?, guide: Guide, now: Long, apps: LiveApps) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val eyebrow = remember(look) { eyebrowStyle(look) }
    FadeSwap(subject) { channel ->
        val programmes = guide[channel.key]
        val on = Schedule.now(programmes, now)
        val next = Schedule.after(programmes, now)
        val source = sourceOf(channel, apps)
        val inApp = if (channel.origin == Origin.APP) inAppLine(channel, apps) else null
        Box(Modifier.fillMaxWidth().height(LIVE_TOP.dp)) {
            Row(Modifier.offset(GUTTER.dp, 96.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveChip(stringResource(R.string.place_live))
                Spacer(Modifier.width(12.dp))
                BasicText(if (on != null) "${channel.name} · $source" else source, style = eyebrow, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.width(1200.dp))
            }
            BasicText(on?.title ?: channel.name, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(GUTTER.dp, 144.dp).width(900.dp))
            val parts = buildList<@Composable () -> Unit> {
                on?.subtitle?.let { episode ->
                    add { BasicText(episode, style = styles.metaBody, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 560.dp)) }
                }
                on?.let { add { BasicText(timesOf(it), style = styles.meta, maxLines = 1) } }
                on?.genre?.let { add { BasicText(stringResource(it.label), style = styles.meta, maxLines = 1) } }
                inApp?.let { add { BasicText(it, style = styles.meta, maxLines = 1) } }
            }
            if (parts.isNotEmpty()) MetaLine(parts, Modifier.offset(GUTTER.dp, 222.dp))
            if (on != null) {
                val left = stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(on, now)))
                val after = next?.let { stringResource(R.string.live_after, it.title) }
                Row(Modifier.offset(GUTTER.dp, 266.dp).height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    LiveProgress(Schedule.progress(on, now), 300, 6, look.line, look.accent)
                    Spacer(Modifier.width(16.dp))
                    BasicText(listOfNotNull(left, after).joinToString(" · "), style = styles.meta, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width(1100.dp))
                }
            }
        }
    }
}

/** A row of Directo: its group's name, Favoritos with its note, then its channels' cards with what is on under each. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveRow(group: Group, channels: List<Channel>, guide: Guide, now: Long, apps: LiveApps, pivot: BringIntoViewSpec,
                    focus: RowFocus, state: LazyListState, onFocused: (Int, Channel) -> Unit, onClick: (Channel) -> Unit) {
    Box(Modifier.fillMaxWidth().height(LIVE_ROW.dp)) {
        RowTitle(stringResource(group.label), note = when (group) {
            Group.FAVOURITES -> stringResource(R.string.live_favourites_note)
            Group.LIBRARY -> stringResource(R.string.live_library_note)
            else -> null
        })
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = state,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (LIVE_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(LIVE_GAP.dp),
            ) {
                itemsIndexed(channels, key = { _, channel -> channel.key }) { index, channel ->
                    val on = Schedule.now(guide[channel.key], now)
                    Column(Modifier.liftedItem().leavingFade(state, index, LIVE_GAP.dp)) {
                        ChannelCard(channel, on, now, apps, focus.card(index, channels.size),
                            { onFocused(index, channel) }, { onClick(channel) })
                        Spacer(Modifier.height(CAPTION_GAP.dp))
                        ChannelCaption(channel, on, now, apps, Modifier.zIndex(2f))
                    }
                }
            }
        }
    }
}

/**
 * A channel's card (docs/redesign: Directo's .card.land): what is on, else the channel's tone with its letters; the
 * live chip, the app's or the channel's mark in the corner, the channel over its shade and how much of what is on has
 * gone by.
 */
@Composable
internal fun ChannelCard(channel: Channel, on: Programme?, now: Long, apps: LiveApps, modifier: Modifier,
                         onFocused: () -> Unit, onClick: () -> Unit) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val shade = remember(scale) { Baked.shade(CardShape.LAND, scale) }
    val progress = on?.let { Schedule.progress(it, now) }
    val live = stringResource(R.string.place_live)
    val source = sourceOf(channel, apps).uppercase()
    LiftCard(CardShape.LAND, onClick = onClick, modifier = modifier, onFocused = onFocused,
        art = { ChannelArt(channel, on, Server.LANDSCAPE_W, Server.LANDSCAPE_H, it) },
        overlay = {
            Spacer(Modifier.matchParentSize().drawBehind {
                drawImage(shade, dstOffset = IntOffset(0, size.height.roundToInt() - shade.height),
                    dstSize = IntSize(size.width.roundToInt(), shade.height))
                if (progress != null) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar), size = Size(size.width * progress, bar))
                }
            })
            LiveChip(live, Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp))
            CornerMark(channel, apps, Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 18.dp, bottom = 22.dp)) {
                BasicText(source, style = CARD_NOTE, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                BasicText(channel.name, style = CARD_NAME, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        })
}

/**
 * The card's corner mark (docs/redesign: .slogo, 34 px): the broadcaster's app for a channel that opens in it, the
 * channel's own logo for Pluto TV's, Samsung TV Plus's and Rakuten TV's, Vesper's V on its tone for a channel of the
 * library's; none for a broadcaster's, whose name says it.
 */
@Composable
private fun CornerMark(channel: Channel, apps: LiveApps, modifier: Modifier) {
    val shown = when (channel.origin) {
        Origin.BROADCASTER, Origin.YOUTUBE -> false
        Origin.APP -> channel.app?.let { apps.icons[it] } != null
        Origin.PLUTO, Origin.SAMSUNG, Origin.RAKUTEN -> channel.logo != null
        Origin.LIBRARY -> true
    }
    if (!shown) return
    ChannelMark(channel, apps, side = 34, radius = 9, letters = 12, modifier = modifier.drawWithContent {
        drawContent()
        val line = 1.dp.toPx()
        drawRoundRect(Look.Live.markRing, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
            cornerRadius = CornerRadius(9.dp.toPx() - line / 2), style = Stroke(line))
    })
}

/**
 * Under a card: what is on and how long is left ("Telediario 2 · quedan 9 min"), the time always whole; for a channel
 * of an app with no guide, where it opens. Inicio's Ahora en directo says it as "Ahora: …" ([prefix]: the format it goes in).
 */
@Composable
internal fun ChannelCaption(channel: Channel, on: Programme?, now: Long, apps: LiveApps, modifier: Modifier = Modifier,
                            prefix: String? = null) {
    val styles = LocalStyles.current
    Row(modifier.width(CardShape.LAND.w.dp)) {
        when {
            on != null -> {
                BasicText(prefix?.format(on.title) ?: on.title, style = styles.captionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                BasicText(" · " + stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(on, now))),
                    style = styles.caption, maxLines = 1)
            }
            channel.origin == Origin.APP -> BasicText(inAppLine(channel, apps),
                style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
