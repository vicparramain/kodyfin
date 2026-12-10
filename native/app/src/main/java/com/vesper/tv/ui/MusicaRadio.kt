package com.vesper.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.vesper.tv.R
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.RadioStations
import com.vesper.tv.music.Station
import com.vesper.tv.music.StationKind
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.SoftLight
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame

// Sonando ahora's places for a station, in board pixels (Sonando.kt's: the logo's side, the panes from 700)
private const val RADIO_SIDE = 480
private const val RADIO_PANES_X = 700
private const val RADIO_PANES_W = 1060
/** PillButton's padding, icon, gap and a little slack (look/Parts.kt), round the play pill's longer word. */
private const val RADIO_PILL_EXTRA = 26 + 28 + 12 + 30 + 4

/** The line under a station's name: its kind, or the autonomous community of a regional one. */
@Composable
internal fun stationLine(station: Station): String = when (station.kind) {
    StationKind.NATIONAL -> stringResource(R.string.radio_national)
    StationKind.TALK -> stringResource(R.string.radio_talk)
    StationKind.MUSIC -> stringResource(R.string.radio_music)
    StationKind.SPORTS -> stringResource(R.string.radio_sports)
    StationKind.KIDS -> stringResource(R.string.radio_kids)
    StationKind.REGIONAL -> station.region ?: stringResource(R.string.radio_regional)
}

/** The line under an item's name as a card and the hero draw it: a station's from its kind, the rest as [line] has it. */
@Composable
internal fun MusicItem.shownLine(): String = if (this is Station) stationLine(this) else line()

/**
 * Sonando ahora for a live station (Radio en directo), dark as Sonando ahora is: the station's logo large on its own
 * light, its name, what its stream says plays now (its ICY title, else its kind or region), the live chip, Pausa and
 * Detener; at the right the stations, OK puts one on. No bar, no times, no Anterior or Siguiente: a station is live.
 * The channel keys and the media keys go to the next and the previous station. Back goes back; the station goes on.
 */
@Composable
internal fun RadioSonando(onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val covered = LocalCovered.current
    val station = MusicHub.station ?: return
    val stations by produceState(RadioStations.cached) { value = RadioStations.kept(context) }
    val playButton = remember { FocusRequester() }
    val playingRow = remember { FocusRequester() }
    var rowThere by remember { mutableStateOf(false) }
    var listFocused by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        awaitFrame()
        runCatching { playButton.requestFocus() }
    }

    /** The station [step] places along the list from the one that plays, round its ends. */
    fun zap(step: Int) {
        if (stations.isEmpty()) return
        val at = stations.indexOfFirst { it.id == station.id }
        val next = if (at < 0) 0 else Math.floorMod(at + step, stations.size)
        MusicHub.playStation(context, stations[next])
    }

    Box(Modifier
        .fillMaxSize()
        .background(Look.Player.night)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.MediaPlayPause -> { MusicHub.toggle(); true }
                Key.MediaNext, Key.ChannelUp -> { zap(1); true }
                Key.MediaPrevious, Key.ChannelDown -> { zap(-1); true }
                else -> false
            }
        }) {
        // The station's own light: its logo, small, blurred and drawn large, under the player's dim (Sonando ahora's)
        station.cover?.let { logo ->
            val request = remember(logo) { SoftLight.request(context, MusicParse.sized(logo, SoftLight.SIDE)) }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .7f })
        }
        Box(Modifier.fillMaxSize().background(Look.Player.recapDim.last()))

        Column(Modifier.offset(GUTTER.dp, 120.dp).width(RADIO_SIDE.dp)) {
            Box(Modifier.size(RADIO_SIDE.dp)) {
                // The logo whole (not cut to the square), on the page's surface where it is not square
                MusicCover(station.cover, 544, Modifier.size(RADIO_SIDE.dp).clip(RoundedCornerShape(22.dp)), fit = true,
                    fallback = MusicIcons.radio)
                // Tuning in (the stream's first bytes), and a stream that failed giving way to the next: the mark over the logo
                LoadingMark(MusicHub.loading && MusicHub.wantsPlay, Modifier.size(RADIO_SIDE.dp), MarkSize.LARGE, Look.Dark.text,
                    halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(30.dp))
            BasicText(station.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            val line = if (MusicHub.stationFailed) stringResource(R.string.radio_failed) else MusicHub.onAir ?: stationLine(station)
            // Without the tabular figures meta has: they set a stream's "Artista - Canción" dash apart
            BasicText(line, style = styles.meta.copy(fontFeatureSettings = null), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(26.dp))
            LiveChip(stringResource(R.string.radio_live))
            Spacer(Modifier.height(28.dp))
            // Nothing moves as it pauses: the pill holds Pausa and Reproducir alike (Sonando ahora's rule)
            val pauseWord = stringResource(R.string.music_pause)
            val playWord = stringResource(R.string.music_play)
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val pillWidth = remember(pauseWord, playWord, styles, density) {
                val words = maxOf(measurer.measure(pauseWord, styles.button, maxLines = 1).size.width,
                    measurer.measure(playWord, styles.button, maxLines = 1).size.width)
                with(density) { words.toDp() } + RADIO_PILL_EXTRA.dp
            }
            // On while it plays or tunes in; Reproducir after a pause or a station that could not be heard
            val on = MusicHub.wantsPlay && !MusicHub.stationFailed
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PillButton(if (on) pauseWord else playWord, if (on) Icons.pause else Icons.play, onClick = { MusicHub.toggle() },
                    modifier = Modifier.focusRequester(playButton).width(pillWidth)
                        .focusProperties { left = FocusRequester.Cancel })
                PillButton(stringResource(R.string.music_stop), MusicIcons.signOut, onClick = {
                    MusicHub.stop()
                    onBack()
                }, round = true)
                // Mi lista's heart last, so nothing before it moved; Right from it, on to the station in Emisoras
                MyListHeart(station, modifier = Modifier.focusProperties { if (rowThere) right = playingRow })
            }
        }

        // At the right: the stations, the one that plays marked; OK puts one on
        Row(Modifier.offset(RADIO_PANES_X.dp, 120.dp).height(52.dp).drawBehind { glass(look, size.height / 2) }.padding(4.dp)) {
            Box(Modifier.height(44.dp).drawBehind { drawRoundRect(look.on, cornerRadius = CornerRadius(size.height / 2)) }
                .padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                BasicText(stringResource(R.string.radio_stations), style = styles.pill, maxLines = 1)
            }
        }
        val at = stations.indexOfFirst { it.id == station.id }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (at - 3).coerceAtLeast(0))
        // A station put on by the channel keys comes into view, unless the list is being walked
        LaunchedEffect(station.id, stations) {
            if (at >= 0 && !listFocused) list.animateScrollToItem((at - 3).coerceAtLeast(0))
        }
        LazyColumn(state = list, modifier = Modifier.offset(RADIO_PANES_X.dp, 210.dp).width(RADIO_PANES_W.dp).height(830.dp)
            .onFocusChanged { listFocused = it.hasFocus },
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(stations, key = { index, each -> "${each.id}#$index" }) { _, each ->
                val isOn = each.id == station.id
                if (isOn) {
                    DisposableEffect(Unit) {
                        rowThere = true
                        onDispose { rowThere = false }
                    }
                }
                StationLine(each, isOn, if (isOn) Modifier.focusRequester(playingRow) else Modifier,
                    onClick = { if (!isOn || MusicHub.stationFailed) MusicHub.playStation(context, each) })
            }
        }
        // What plays is this screen: the capsule holds the clock alone
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp), music = false)
    }
}

/** A station of Sonando ahora's list: its logo, its name and line; the one that plays in the accent, its bars beside it. */
@Composable
private fun StationLine(station: Station, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(72.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + .015f * p
            scaleY = 1f + .015f * p
        }
        .drawBehind {
            val p = lift.value
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(18.dp.toPx()))
        }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(look.text, look.ink, lift.value)
        val quiet = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)
        MusicCover(station.cover, 120, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), fit = true, fallback = MusicIcons.radio)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(station.title, style = styles.settingsRow.copy(color = if (playing && !focused) look.accent else ink), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            BasicText(stationLine(station), style = styles.caption.copy(color = quiet), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (playing) {
            Spacer(Modifier.width(16.dp))
            Icon(MusicIcons.playing, if (focused) look.ink else look.accent, size = 20.dp)
        }
    }
}
