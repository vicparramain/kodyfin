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
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.CompositingStrategy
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.vesper.tv.R
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.Lrc
import com.vesper.tv.music.Lyrics
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicLikes
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.Song
import com.vesper.tv.player.PlayerTime
import com.vesper.tv.ui.look.GlassPill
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
import com.vesper.tv.ui.look.SoftLight
import com.vesper.tv.ui.look.Styles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SonandoPane(val label: Int) { LYRICS(R.string.music_lyrics), QUEUE(R.string.music_queue) }

// Sonando ahora's places, in board pixels: the cover's side (the column under it as wide: the controls' row fits it, but
// Me gusta at its end, which reaches 720 in Spanish), and the panes from 756, clear of it, to the safe area's 1824: the
// line that plays, 6 % larger from its left, ends at 1816, and a focused song of the queue (1.5 % larger) at 1824
private const val SIDE = 480
private const val PANES_X = 756
private const val PANES_W = 1060
/** The lyrics' lines wrap at this width, so the lit one, 6 % larger, ends inside the panes. */
private const val LYRIC_W = 1000
/** PillButton's own measures (look/Parts.kt): its padding, its icon and the gap after it; a little slack for its rounding. */
private const val PILL_START = 26
private const val PILL_END = 30
private const val ICON = 28
private const val PILL_GAP = 12
private const val PILL_SLACK = 4
/** How long the line that says a Me gusta did not reach YouTube Music stays (a page's note's). */
private const val NOTE_HOLD_MS = 3200L

/**
 * Sonando ahora (no board draws it: the player's places and Vesper's glass), dark in every mode as the player is: the
 * cover large on the song's own light, its name, its artists and album (each with a page of its own a link: Up from the
 * controls, OK opens it through [onOpen], the music going on), the bar and its times, and Anterior, Pausa, Siguiente,
 * Detener and, signed in, Me gusta; at the right the lyrics (synced ones follow the song, the line that plays lit) or what
 * comes next (OK plays it). Back goes back where it was opened; the music goes on.
 */
@Composable
internal fun SonandoScreen(onBack: () -> Unit, onOpen: (MusicView) -> Unit = {}) {
    val look = LocalLook.current
    // The player's darkness in every mode, the household's accent; inside the page's own Board, whose scale it keeps
    // (a Board within a Board would scale the screen twice)
    val dark = remember(look.accentName) { Look(Mode.NEGRO, look.accentName) }
    val styles = remember(dark) { Styles(dark) }
    CompositionLocalProvider(LocalLook provides dark, LocalStyles provides styles) {
        // A live station has its own (ui/MusicaRadio.kt): no bar, no lyrics, the stations at the right; a podcast's
        // episode too (ui/MusicaPodcast.kt): 15 s back and 30 s on, its notes at the right
        when {
            MusicHub.station != null -> RadioSonando(onBack)
            MusicHub.episode != null -> PodcastSonando(onBack, onOpen)
            else -> SonandoContent(onBack, onOpen)
        }
    }
}

@Composable
private fun SonandoContent(onBack: () -> Unit, onOpen: (MusicView) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val covered = LocalCovered.current
    val song = MusicHub.current
    val playButton = remember { FocusRequester() }
    // Up from the controls: the first of the names under the song that opens a page, where one does
    val linkFocus = remember { FocusRequester() }
    var linkThere by remember { mutableStateOf(false) }
    val open by rememberUpdatedState(onOpen)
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
    // Me gusta shows signed in alone
    LaunchedEffect(Unit) { MusicLikes.learnAccount(context) }
    val lyrics by produceState<Lyrics?>(null, song?.id) {
        value = null
        val now = song ?: return@produceState
        value = runCatching { MusicHub.lyrics(context, now) }.getOrNull()
        // The song's Me gusta where no answer said it (the lyrics' own says it, when they are asked rather than kept)
        MusicLikes.read(context, now.id)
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
        // The song's own light: its cover, small, blurred and drawn large ([SoftLight]), under the player's dim
        val coverUrl = song?.cover
        val context2 = LocalPlatformContext.current
        if (coverUrl != null) {
            val request = remember(coverUrl) { SoftLight.request(context2, MusicParse.sized(coverUrl, SoftLight.SIDE)) }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .7f })
        }
        // The player's dim, flat: the lyrics move as the song goes, and a gradient over the screen would cost every frame
        Box(Modifier.fillMaxSize().background(Look.Player.recapDim.last()))

        if (song == null) {
            BasicText(stringResource(R.string.music_nothing_playing), style = styles.body, modifier = Modifier.offset(GUTTER.dp, 480.dp))
            return@Box
        }
        Column(Modifier.offset(GUTTER.dp, 120.dp).width(SIDE.dp)) {
            Box(Modifier.size(SIDE.dp)) {
                MusicCover(song.cover, 544, Modifier.size(SIDE.dp).clip(RoundedCornerShape(22.dp)))
                // The song being fetched (its sound resolved, the first bytes): the mark over its cover
                LoadingMark(MusicHub.loading, Modifier.size(SIDE.dp), MarkSize.LARGE, Look.Dark.text, halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(30.dp))
            BasicText(song.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            // Its artists and album: those with a page of their own open it (the household's "entrar al artista")
            val parts = remember(song) { songParts(song) { view -> open(view) } }
            if (parts.any { it.open != null }) LinkLine(parts, styles.meta, SIDE - 1, linkFocus, onFirst = { linkThere = it })
            else BasicText(listOfNotNull(song.byline.takeIf { it.isNotEmpty() }, song.album?.name).joinToString(" · "),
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
            // Nothing moves as it pauses: the middle pill holds Pausa and Reproducir alike, and the row is never narrowed, so
            // the round buttons keep their size (the household's photo, 9 December 2026: with Reproducir the pill grew and
            // pressed Detener into a narrow capsule)
            val pauseWord = stringResource(R.string.music_pause)
            val playWord = stringResource(R.string.music_play)
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val pillWidth = remember(pauseWord, playWord, styles, density) {
                val words = maxOf(measurer.measure(pauseWord, styles.button, maxLines = 1).size.width,
                    measurer.measure(playWord, styles.button, maxLines = 1).size.width)
                with(density) { words.toDp() } + (PILL_START + ICON + PILL_GAP + PILL_END + PILL_SLACK).dp
            }
            // Up from any of them: the first name that opens a page (the artist's, where they have one)
            val toLinks = Modifier.focusProperties { if (linkThere) up = linkFocus }
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PillButton(stringResource(R.string.music_previous), MusicIcons.previous, onClick = { MusicHub.previous() }, round = true,
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel }.then(toLinks))
                PillButton(if (MusicHub.playing) pauseWord else playWord,
                    if (MusicHub.playing) Icons.pause else Icons.play, onClick = { MusicHub.toggle() },
                    modifier = Modifier.focusRequester(playButton).width(pillWidth).then(toLinks))
                PillButton(stringResource(R.string.music_next), MusicIcons.next, onClick = { MusicHub.next() }, round = true,
                    modifier = toLinks)
                PillButton(stringResource(R.string.music_stop), MusicIcons.signOut, onClick = {
                    MusicHub.stop()
                    onBack()
                }, round = true, modifier = toLinks)
                // Me gusta last, so nothing before it moves; signed in alone (a station's screen has none). It comes with the
                // row, or fades in where the account was read after the row came
                val canLike = MusicLikes.account == true
                val likeShown by animateFloatAsState(if (canLike) 1f else 0f, tween(240), label = "like")
                if (canLike || likeShown > .01f) LikeButton(song.id, Modifier.graphicsLayer {
                    alpha = likeShown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }.then(toLinks))
            }
        }
        // The panes: Letra, A continuación
        Row(Modifier.offset(PANES_X.dp, 120.dp).height(52.dp).drawBehind { glass(look, size.height / 2) }
            .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SonandoPane.entries.forEach { each ->
                PaneTab(stringResource(each.label), on = each == pane, onFocused = { pane = each })
            }
        }
        Box(Modifier.offset(PANES_X.dp, 210.dp).width(PANES_W.dp).height(830.dp)) {
            when (pane) {
                SonandoPane.LYRICS -> LyricsPane(lyrics, position)
                SonandoPane.QUEUE -> QueuePane()
            }
        }
        // What plays is this screen: the capsule holds the clock alone
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp), music = false)
        LikeNote()
    }
}

/**
 * The song's names under its title: its artists, then its album, each with a page of its own on YouTube Music (an
 * artist's channel, an album) opening it over Sonando ahora through [open]; a name without one stays plain words.
 */
private fun songParts(song: Song, open: (MusicView) -> Unit): List<LinePart> =
    song.artists.filter { it.name.isNotEmpty() }.map { artist ->
        LinePart(artist.name, artist.id?.takeIf { it.startsWith("UC") }?.let { channel ->
            { open(MusicView.ArtistOpen(Artist(channel, artist.name, "", null))) }
        })
    } + listOfNotNull(song.album?.takeIf { it.name.isNotEmpty() }?.let { album ->
        LinePart(album.name, album.id?.let { id ->
            { open(MusicView.Page(Collection(id, null, album.name, "", song.cover, CollectionKind.ALBUM))) }
        })
    })

/**
 * Me gusta (YouTube Music's, music/MusicLikes.kt), a round button as its neighbours: the board's thumb, filled while the
 * song is in «Canciones que te gustan»; OK puts it there or takes it out, the thumb changing at once.
 */
@Composable
private fun LikeButton(id: String, modifier: Modifier) {
    val context = LocalContext.current
    val liked = MusicLikes.liked(id)
    PillButton(stringResource(if (liked) R.string.music_like_remove else R.string.music_like_add),
        if (liked) MusicIcons.liked else Icons.thumb, onClick = { MusicLikes.toggle(context, id) }, modifier = modifier,
        round = true)
}

/** The quiet line that says YouTube Music did not take a Me gusta, at the top, gone by itself (as a page's MarkNote). */
@Composable
private fun BoxScope.LikeNote() {
    val refusals = MusicLikes.refusals
    // Those before this screen opened are not its to say
    val said = remember { intArrayOf(refusals) }
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(refusals) {
        if (refusals == said[0]) return@LaunchedEffect
        said[0] = refusals
        on = true
        delay(NOTE_HOLD_MS)
        on = false
    }
    val alpha by animateFloatAsState(if (on) 1f else 0f, tween(240), label = "like note")
    if (!on && alpha < .01f) return
    GlassPill(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        BasicText(stringResource(R.string.music_like_failed), style = LocalStyles.current.notice, maxLines = 1)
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
                // Each line wraps inside the pane (a long one ran past the screen's right edge on the TV, 9 December 2026), the
                // lit one growing from its left within it
                BasicText(line.text.ifEmpty { "♪" }, style = lineStyle, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(LYRIC_W.dp).graphicsLayer {
                        this.alpha = alpha
                        transformOrigin = TransformOrigin(0f, .5f)
                        scaleX = 1f + .06f * lit
                        scaleY = 1f + .06f * lit
                    })
            }
        }
        lyrics.source?.let {
            Spacer(Modifier.height(18.dp))
            BasicText(it, style = styles.source, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(LYRIC_W.dp))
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
