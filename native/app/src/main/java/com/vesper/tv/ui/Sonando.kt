package com.vesper.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.R
import com.vesper.tv.music.Lrc
import com.vesper.tv.music.Lyrics
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicParse
import com.vesper.tv.player.PlayerTime
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.Styles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SonandoPane(val label: Int) { LYRICS(R.string.music_lyrics), QUEUE(R.string.music_queue) }

/**
 * Sonando ahora (no board draws it: the player's places and Vesper's glass), dark in every mode as the player is: the
 * cover large on the song's own light, its name, artist and album, the bar and its times, and Anterior, Pausa and
 * Siguiente; at the right the lyrics (synced ones follow the song, the line that plays lit) or what comes next (OK plays
 * it). Back goes back where it was opened; the music goes on.
 */
@Composable
fun SonandoScreen(onBack: () -> Unit) {
    val look = LocalLook.current
    // The player's darkness in every mode, the household's accent; inside the page's own Board, whose scale it keeps
    // (a Board within a Board would scale the screen twice)
    val dark = remember(look.accentName) { Look(Mode.NEGRO, look.accentName) }
    val styles = remember(dark) { Styles(dark) }
    CompositionLocalProvider(LocalLook provides dark, LocalStyles provides styles) { SonandoContent(onBack) }
}

@Composable
private fun SonandoContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val covered = LocalCovered.current
    val song = MusicHub.current
    val playButton = remember { FocusRequester() }
    var pane by remember { mutableStateOf(SonandoPane.LYRICS) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            position = MusicHub.position()
            duration = MusicHub.duration()
            delay(250)
        }
    }
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        awaitFrame()
        runCatching { playButton.requestFocus() }
    }
    val lyrics by produceState<Lyrics?>(null, song?.id) {
        value = null
        val now = song ?: return@produceState
        value = runCatching { MusicHub.lyrics(context, now) }.getOrNull()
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
                Key.MediaNext -> { MusicHub.next(); true }
                Key.MediaPrevious -> { MusicHub.previous(); true }
                else -> false
            }
        }) {
        // The song's own light: its cover, tiny and drawn large, under the player's dim
        val coverUrl = song?.cover
        val context2 = LocalPlatformContext.current
        if (coverUrl != null) {
            val request = remember(coverUrl) { ImageRequest.Builder(context2).data(MusicParse.sized(coverUrl, 24)).size(24, 24).scale(Scale.FILL).build() }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .7f })
        }
        // The player's dim, flat: the lyrics move as the song goes, and a gradient over the screen would cost every frame
        Box(Modifier.fillMaxSize().background(Look.Player.recapDim.last()))

        if (song == null) {
            BasicText(stringResource(R.string.music_nothing_playing), style = styles.body, modifier = Modifier.offset(GUTTER.dp, 480.dp))
            return@Box
        }
        Column(Modifier.offset(GUTTER.dp, 120.dp).width(440.dp)) {
            Box(Modifier.size(440.dp)) {
                MusicCover(song.cover, 544, Modifier.size(440.dp).clip(RoundedCornerShape(22.dp)))
                // The song being fetched (its sound resolved, the first bytes): the mark over its cover
                LoadingMark(MusicHub.loading, Modifier.size(440.dp), MarkSize.LARGE, Look.Dark.text, halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(30.dp))
            BasicText(song.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            BasicText(listOfNotNull(song.byline.takeIf { it.isNotEmpty() }, song.album?.name).joinToString(" · "),
                style = styles.meta, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(26.dp))
            // The bar, as the player's (Look.Player's track, the accent played)
            Box(Modifier.fillMaxWidth().height(10.dp).drawBehind {
                val corner = CornerRadius(size.height / 2)
                drawRoundRect(Look.Player.track, cornerRadius = corner)
                val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                if (fraction > 0f) drawRoundRect(look.accent, size = Size(size.width * fraction, size.height), cornerRadius = corner)
            })
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText(PlayerTime.of(position), style = styles.caption, maxLines = 1)
                BasicText(PlayerTime.of(duration), style = styles.caption, maxLines = 1)
            }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                PillButton(stringResource(R.string.music_previous), MusicIcons.previous, onClick = { MusicHub.previous() }, round = true,
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel })
                PillButton(stringResource(if (MusicHub.playing) R.string.music_pause else R.string.music_play),
                    if (MusicHub.playing) Icons.pause else Icons.play, onClick = { MusicHub.toggle() },
                    modifier = Modifier.focusRequester(playButton))
                PillButton(stringResource(R.string.music_next), MusicIcons.next, onClick = { MusicHub.next() }, round = true)
                PillButton(stringResource(R.string.music_stop), MusicIcons.signOut, onClick = {
                    MusicHub.stop()
                    onBack()
                }, round = true)
            }
        }
        // The panes: Letra, A continuación
        Row(Modifier.offset(700.dp, 120.dp).height(52.dp).drawBehind { glass(look, size.height / 2) }
            .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SonandoPane.entries.forEach { each ->
                PaneTab(stringResource(each.label), on = each == pane, onFocused = { pane = each })
            }
        }
        Box(Modifier.offset(700.dp, 210.dp).width(1060.dp).height(830.dp)) {
            when (pane) {
                SonandoPane.LYRICS -> LyricsPane(lyrics, position)
                SonandoPane.QUEUE -> QueuePane()
            }
        }
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
    }
}

@Composable
private fun PaneTab(label: String, on: Boolean, onFocused: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(Modifier
        .height(44.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
        .drawBehind {
            val p = lift.value
            val corner = CornerRadius(size.height / 2)
            if (on && p < .99f) drawRoundRect(look.on, cornerRadius = corner)
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = corner)
        }
        .padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
    }
}

/**
 * The lyrics: synced ones line by line, the one that plays lit and kept a third of the way down as the song goes; plain
 * ones whole, Up and Down along them; where there are none, a quiet line. Whose they are at the foot.
 */
@Composable
private fun LyricsPane(lyrics: Lyrics?, position: Long) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val list = rememberLazyListState()
    if (lyrics == null) {
        BasicText(stringResource(R.string.music_no_lyrics), style = styles.body.copy(color = look.meta), modifier = Modifier.padding(top = 12.dp))
        return
    }
    val playing = if (lyrics.synced) Lrc.at(lyrics.lines, position) else -1
    val lineStyle = styles.dialogTitle.copy(fontSize = styles.dialogTitle.fontSize * 30f / 34f)
    LaunchedEffect(playing) {
        if (playing >= 0) list.animateScrollToItem((playing - 3).coerceAtLeast(0))
    }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        // Plain lyrics take the focus, and Up and Down go along them; at their top Up goes back to the panes
        LazyColumn(state = list, userScrollEnabled = false,
            modifier = Modifier.fillMaxWidth().height(760.dp)
                .then(if (lyrics.synced) Modifier else Modifier
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> {
                                scope.launch { list.animateScrollBy(240f) }
                                true
                            }
                            Key.DirectionUp -> {
                                if (!list.canScrollBackward) return@onPreviewKeyEvent false
                                scope.launch { list.animateScrollBy(-240f) }
                                true
                            }
                            else -> false
                        }
                    }
                    .focusable()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(lyrics.lines) { index, line ->
                val now = index == playing
                val past = lyrics.synced && index < playing
                // The line that plays comes up whole and a little larger (opacity and scale alone, 240 ms); the rest stay
                val alpha by animateFloatAsState(if (now || !lyrics.synced) 1f else if (past) .38f else .6f, tween(240), label = "line")
                val lit by animateFloatAsState(if (now) 1f else 0f, tween(240), label = "lit")
                BasicText(line.text.ifEmpty { "♪" }, style = lineStyle,
                    modifier = Modifier.graphicsLayer {
                        this.alpha = alpha
                        transformOrigin = TransformOrigin(0f, .5f)
                        scaleX = 1f + .06f * lit
                        scaleY = 1f + .06f * lit
                    })
            }
        }
        lyrics.source?.let {
            Spacer(Modifier.height(18.dp))
            BasicText(it, style = styles.source, maxLines = 1)
        }
    }
}

/** What comes next: the queue from the song that plays on, OK plays one. */
@Composable
private fun QueuePane() {
    val queue = MusicHub.queue
    val at = MusicHub.index
    val list = rememberLazyListState(initialFirstVisibleItemIndex = at.coerceAtLeast(0))
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(queue, key = { index, song -> "${song.id}#$index" }) { index, song ->
            SongLine(song, null, Modifier, showCover = true, onClick = { MusicHub.skipTo(index) })
        }
    }
}
