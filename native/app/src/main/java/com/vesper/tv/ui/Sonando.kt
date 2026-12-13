package com.vesper.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.Lrc
import com.vesper.tv.music.Lyrics
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicLikes
import com.vesper.tv.music.Song
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.RoundAction
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.barWords
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.topGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SonandoPane(val label: Int) { LYRICS(R.string.music_lyrics), QUEUE(R.string.music_queue) }

// Sonando ahora's places, in board pixels: the column of what plays at the left under the top bar (its picture as wide as
// it, the bar and the round buttons spread under it from end to end), its panel at the right ([PagePanel])
internal const val SONANDO_SIDE = 440
/** A YouTube episode's column (its picture 16:9): wider, so its six round buttons keep their room. */
internal const val SONANDO_WIDE = 520
/** From the column to the panel. */
internal const val SONANDO_PANEL_GAP = 92
/** The lyrics' lines wrap at this width, so the lit one, 6 % larger, ends inside the panel. */
private const val LYRIC_W = 980
/** How long the line that says a Me gusta did not reach YouTube Music stays (a page's note's). */
private const val NOTE_HOLD_MS = 3200L

/** The line under what plays (its artists and album, its podcast and day, a station's song): 24 over the light's shadow. */
internal val SONANDO_LINE = manrope(24, 500, Cinema.text.copy(alpha = .82f), line = 32).copy(shadow = Cinema.shadow)
/** A line of the lyrics: Manrope at 34, read from the sofa. */
private val LYRIC = manrope(34, 700, Cinema.text, line = 44)

/**
 * Sonando ahora: the song (a station's, an episode's their own: ui/MusicaRadio.kt, ui/MusicaPodcast.kt) on its cover's
 * light, with Inicio's top bar; its cover, its name, its artists and album (each with a page of its own a link: Up from
 * the controls, OK opens it through [onOpen], the music going on), the bar and its times, and Anterior, Pausa, Siguiente,
 * Detener and, signed in, Me gusta; at the right on a glass panel the lyrics (synced ones follow the song, the line that
 * plays lit) or what comes next (OK plays it). Back goes back where it was opened; the music goes on.
 */
@Composable
internal fun SonandoScreen(onBack: () -> Unit, onOpen: (MusicView) -> Unit = {}) {
    // A live station has its own: no bar, no lyrics, the stations at the right; a podcast's episode too: 15 s back and
    // 30 s on, its notes at the right
    when {
        MusicHub.station != null -> RadioSonando(onBack)
        MusicHub.episode != null -> PodcastSonando(onBack, onOpen)
        else -> SonandoContent(onBack, onOpen)
    }
}

/**
 * Sonando ahora's page (a song's, a station's, an episode's): [cover]'s light full screen under Vesper Home's shade, its
 * frost the panel's glass; [keys] on every key pressed; the clock's capsule at the top left, alone (what plays is this
 * screen).
 */
@Composable
internal fun SonandoCanvas(cover: String?, outside: Boolean, keys: (KeyEvent) -> Boolean, content: @Composable BoxScope.() -> Unit) {
    val look = LocalLook.current
    val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
    Box(Modifier
        .fillMaxSize()
        .background(look.ground)
        .onPreviewKeyEvent { event -> event.type == KeyEventType.KeyDown && keys(event) }) {
        MusicLight(cover, outside)
        shade?.let { ScreenLayer(it) }
        content()
        Clock(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp), music = false)
    }
}

/** What plays, by name: a page's title at 40, two lines at most. */
@Composable
internal fun SonandoTitle(title: String) {
    BasicText(title, style = manrope(40, 800, Cinema.text, line = 46, tracking = -.02f).copy(shadow = Cinema.shadow), maxLines = 2,
        overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SonandoContent(onBack: () -> Unit, onOpen: (MusicView) -> Unit) {
    val context = LocalContext.current
    val covered = LocalCovered.current
    val song = MusicHub.current
    val playButton = remember { FocusRequester() }
    // Up from the bar: the first of the names under the song that opens a page, where one does
    val linkFocus = remember { FocusRequester() }
    var linkThere by remember { mutableStateOf(false) }
    val open by rememberUpdatedState(onOpen)
    var pane by remember { mutableStateOf(SonandoPane.LYRICS) }
    // Where the song is, and where Left and Right on the bar have taken its knob
    val time = rememberMusicTime()
    val bar = remember { FocusRequester() }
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
    SonandoCanvas(song?.cover, outside = false, keys = { event ->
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
        if (song == null) {
            MusicSentence(stringResource(R.string.music_nothing_playing), Modifier.offset(GUTTER.dp, MUSIC_PAGE_TOP.dp))
            return@SonandoCanvas
        }
        Column(Modifier.offset(GUTTER.dp, MUSIC_PAGE_TOP.dp).width(SONANDO_SIDE.dp)) {
            Box(Modifier.size(SONANDO_SIDE.dp)) {
                MusicCover(song.cover, 544, Modifier.size(SONANDO_SIDE.dp).clip(RoundedCornerShape(22.dp)))
                // The song being fetched (its sound resolved, the first bytes): the mark over its cover
                LoadingMark(MusicHub.loading, Modifier.size(SONANDO_SIDE.dp), MarkSize.LARGE, Cinema.text, halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(28.dp))
            SonandoTitle(song.title)
            Spacer(Modifier.height(8.dp))
            // Its artists and album: those with a page of their own open it (the household's "entrar al artista")
            val parts = remember(song) { songParts(song) { view -> open(view) } }
            if (parts.any { it.open != null }) LinkLine(parts, SONANDO_LINE, SONANDO_SIDE - 1, linkFocus, onFirst = { linkThere = it })
            else BasicText(listOfNotNull(song.byline.takeIf { it.isNotEmpty() }, song.album?.name).joinToString(" · "),
                style = SONANDO_LINE, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(24.dp))
            // The bar (the track, the accent played): Left and Right on it go back and on, Up to the first name that opens
            // a page (the artist's, where they have one), Down to Pausa
            MusicBar(time, bar, up = linkFocus.takeIf { linkThere }, down = playButton)
            Spacer(Modifier.height(10.dp))
            MusicTimes(time)
            Spacer(Modifier.height(22.dp))
            // The round buttons spread under the bar from end to end (the household, 10 December 2026: the bar «no cubre
            // todos los botones de abajo quedando el like fuera»): Anterior, Pausa, Siguiente, Detener and Me gusta. Pausa is
            // one round button for Pausa and Reproducir, as the video player's, so nothing moves as it pauses (the
            // household's photo, 9 December 2026: a pill with the word grew with Reproducir and pressed Detener narrow).
            // Up from any of them goes to the bar.
            val toBar = Modifier.focusProperties { up = bar }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                RoundAction(stringResource(R.string.music_previous), MusicIcons.previous, onClick = { MusicHub.previous() },
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel }.then(toBar), first = true)
                RoundAction(stringResource(if (MusicHub.playing) R.string.music_pause else R.string.music_play),
                    if (MusicHub.playing) Icons.pause else Icons.play, onClick = { MusicHub.toggle() },
                    modifier = Modifier.focusRequester(playButton).then(toBar))
                RoundAction(stringResource(R.string.music_next), MusicIcons.next, onClick = { MusicHub.next() }, modifier = toBar)
                RoundAction(stringResource(R.string.music_stop), MusicIcons.stop, onClick = {
                    MusicHub.stop()
                    onBack()
                }, modifier = toBar)
                // Me gusta last; signed in alone (a station's screen has none). It comes with the row, or fades in where the
                // account was read after the row came, its place kept meanwhile so nothing moves; signed out, the four
                // others spread over its place
                val canLike = MusicLikes.account == true
                val likeShown by animateFloatAsState(if (canLike) 1f else 0f, tween(240), label = "like")
                if (canLike || likeShown > .01f) LikeButton(song.id, Modifier.graphicsLayer {
                    alpha = likeShown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }.then(toBar))
                else if (MusicLikes.account == null) Spacer(Modifier.size(MUSIC_ROUND.dp))
            }
        }
        // The panel: Letra and A continuación, each focused shows its pane
        PagePanel({
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SonandoPane.entries.forEach { each ->
                    PaneChip(stringResource(each.label), on = each == pane, onFocused = { pane = each })
                }
            }
        }) {
            when (pane) {
                SonandoPane.LYRICS -> LyricsPane(lyrics, time.position)
                SonandoPane.QUEUE -> QueuePane()
            }
        }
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
 * Me gusta (YouTube Music's, music/MusicLikes.kt), a round action as its neighbours: the thumb, filled and lighter while
 * the song is in «Canciones que te gustan»; OK puts it there or takes it out, the thumb changing at once.
 */
@Composable
private fun LikeButton(id: String, modifier: Modifier) {
    val context = LocalContext.current
    val liked = MusicLikes.liked(id)
    RoundAction(stringResource(if (liked) R.string.music_like_remove else R.string.music_like_add),
        if (liked) MusicIcons.liked else Icons.thumb, onClick = { MusicLikes.toggle(context, id) }, modifier = modifier, on = liked)
}

/**
 * The line that says YouTube Music did not take a Me gusta: a capsule of the top bar's glass at its middle, gone by
 * itself (Inicio's notices').
 */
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
    Row(Modifier
        .align(Alignment.TopCenter)
        .padding(top = Home.BAR_TOP.dp)
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .height(Home.BAR_H.dp)
        .topGlass((Home.BAR_H / 2).dp)
        .padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.music_like_failed), style = barWords(24), maxLines = 1)
    }
}

/**
 * A chip of the panel's heading (Letra, A continuación): a faint capsule in a hairline, the pane on show lighter with its
 * words whole (Música's tab on show; an accent rim read as a second focus in Mono); focused, the focus glass and ring,
 * 4 % larger (a text pill's), and its pane shows.
 */
@Composable
private fun PaneChip(label: String, on: Boolean, onFocused: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Box(Modifier
        .height(52.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
        .graphicsLayer {
            val s = 1f + Motion.zoom(.04f) * p.value
            scaleX = s
            scaleY = s
        }
        .drawBehind {
            val r = size.height / 2
            val q = p.value
            if (on) rimmed(Color(0x2EFFFFFF), r, Color(0x40FFFFFF), 1.4.dp.toPx(), 1f - q)
            else rimmed(Color(0x0FFFFFFF), r, Color(0x29FFFFFF), 1.4.dp.toPx(), 1f - q)
            cinemaGlass(r, q)
        }
        .padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = manrope(22, 650, lerp(Cinema.text.copy(alpha = if (on) 1f else .74f), Cinema.text, p.value)),
            maxLines = 1)
    }
}

/**
 * The lyrics: synced ones line by line, the one that plays lit and kept a third of the way down as the song goes (the
 * song moves them: the household's way to sing along); plain ones whole, Up and Down along them, the pane's surface and
 * ring while it has the focus; where there are none, a quiet line. Whose they are at the foot.
 */
@Composable
private fun LyricsPane(lyrics: Lyrics?, position: Long) {
    val list = rememberLazyListState()
    if (lyrics == null) {
        BasicText(stringResource(R.string.music_no_lyrics), style = manrope(26, 600, Cinema.text.copy(alpha = .72f), line = 36),
            modifier = Modifier.padding(start = 18.dp, top = 8.dp, end = 18.dp))
        return
    }
    val playing = if (lyrics.synced) Lrc.at(lyrics.lines, position) else -1
    LaunchedEffect(playing) {
        if (playing >= 0) list.animateScrollToItem((playing - 3).coerceAtLeast(0))
    }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Column(Modifier.fillMaxSize()) {
        // Plain lyrics take the focus, and Up and Down go along them; at their top Up goes back to the chips
        LazyColumn(state = list,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .then(if (lyrics.synced) Modifier else Modifier
                    .onFocusChanged { focused = it.isFocused }
                    .drawBehind { cinemaSurface(22.dp.toPx(), p.value) }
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
                    .focusable())
                .panelFade(list),
            contentPadding = PaddingValues(start = 18.dp, top = 10.dp, end = 18.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(lyrics.lines) { index, line ->
                val now = index == playing
                val past = lyrics.synced && index < playing
                // The line that plays comes up whole and a little larger (opacity and scale alone, 240 ms); the rest stay
                val alpha by animateFloatAsState(if (now || !lyrics.synced) 1f else if (past) .38f else .6f, tween(240), label = "line")
                val lit by animateFloatAsState(if (now) 1f else 0f, tween(240), label = "lit")
                // Each line wraps inside the panel, the lit one growing from its left within it
                BasicText(line.text.ifEmpty { "♪" }, style = LYRIC, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(LYRIC_W.dp).graphicsLayer {
                        this.alpha = alpha
                        transformOrigin = TransformOrigin(0f, .5f)
                        scaleX = 1f + Motion.zoom(.06f) * lit
                        scaleY = 1f + Motion.zoom(.06f) * lit
                    })
            }
        }
        lyrics.source?.let {
            Spacer(Modifier.height(10.dp))
            BasicText(it, style = manrope(20, 500, Cinema.text.copy(alpha = .6f)), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 18.dp).width(LYRIC_W.dp))
        }
    }
}

/** What comes next: the queue from the song that plays on, OK plays one. */
@Composable
private fun QueuePane() {
    val queue = MusicHub.queue
    val at = MusicHub.index
    val list = rememberLazyListState(initialFirstVisibleItemIndex = at.coerceAtLeast(0))
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberMusicListSpec(96.dp)) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().panelFade(list),
            contentPadding = PaddingValues(horizontal = MUSIC_LIST_PAD.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(queue, key = { index, song -> "${song.id}#$index" }) { index, song ->
                SongLine(song, null, Modifier, showCover = true, onClick = { MusicHub.skipTo(index) })
            }
        }
    }
}
