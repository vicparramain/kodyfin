package com.vesper.tv.player

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.jellyfin.spokenRating
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.VMark
import com.vesper.tv.ui.look.focusLift
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The controls go 5 s after the last key (Kodyfin's OSD); paused, the pause screen comes as they go. */
private const val IDLE_MS = 5_000L
/** One press of Left or Right: 10 s, the presses adding up, a held key too (the user's choice). */
private const val STEP_MS = 10_000L
/** The knob runs ahead while the keys come; playback goes there this long after the last one. */
private const val SETTLE_MS = 650L
private const val FADE_MS = 220
private val PILL_LIFT = listOf(Shadow(14f, 28f, -10f, Look.Player.focusShadow))
private val ROW_LIFT = listOf(Shadow(14f, 28f, -12f, Look.Player.focusShadow))

/**
 * What the controls know of the playback, read from Media3 on the main thread: polled while anything of
 * them shows, and where Left and Right have taken the knob ahead of playback.
 */
@Stable
internal class Controls(val playback: Playback, private val scope: CoroutineScope) {
    var shown by mutableStateOf(false)
    var pauseScreen by mutableStateOf(false)
    var panel by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    /** Where the knob is while steps add up, ahead of playback; null while it follows playback. */
    var target by mutableStateOf<Long?>(null)
    var clock by mutableLongStateOf(System.currentTimeMillis())
    /** The last key's time: each one keeps the controls a while longer. */
    var touched by mutableLongStateOf(0L)
    /** The panel paused the video as it opened: closing it plays it again (What pauses plays again). */
    var pausedByPanel = false
    private var settle: Job? = null

    fun read() {
        val player = playback.player ?: return
        position = player.currentPosition.coerceAtLeast(0L)
        duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        clock = System.currentTimeMillis()
    }

    fun touch() {
        touched = SystemClock.uptimeMillis()
    }

    fun step(by: Long) {
        read()
        if (duration <= 0) return
        target = ((target ?: position) + by).coerceIn(0L, (duration - 1_000L).coerceAtLeast(0L))
        settle?.cancel()
        settle = scope.launch {
            delay(SETTLE_MS)
            commit()
        }
    }

    /** Playback goes where the knob is. */
    fun commit() {
        settle?.cancel()
        settle = null
        val to = target ?: return
        target = null
        playback.player?.seekTo(to)
        position = to
    }

    fun toggle() {
        val player = playback.player ?: return
        commit()
        if (player.playWhenReady) player.pause() else player.play()
    }

    fun play() {
        playback.player?.play()
    }

    fun pause() {
        playback.player?.pause()
    }
}

/**
 * The player's controls over the video (docs/redesign: Reproductor, ReproductorPausa, ReproductorAudio),
 * as Netflix's and Kodyfin's: with nothing on screen, Left and Right step 10 s and show the bar, OK pauses
 * or plays, Up and Down show the controls, Back leaves; the controls go 5 s after the last key, and a
 * pause left 5 s becomes the pause screen, which any key closes (doing nothing else). Audio y subtítulos
 * pauses while its panel is open and plays again as it closes. [rest] holds the focus while nothing shows.
 */
@Composable
internal fun PlayerControls(playback: Playback, rest: FocusRequester) {
    val scope = rememberCoroutineScope()
    val controls = remember(playback) { Controls(playback, scope) }
    val bar = remember { FocusRequester() }
    val audioPill = remember { FocusRequester() }
    var onBar by remember { mutableStateOf(false) }
    var onRest by remember { mutableStateOf(false) }
    var wanted by remember { mutableStateOf<FocusRequester?>(null) }
    // A key whose press did something here: its release goes nowhere else
    val swallow = remember { intArrayOf(-1) }

    fun show(at: FocusRequester = bar) {
        controls.read()
        controls.shown = true
        wanted = at
    }

    fun hide() {
        controls.commit()
        controls.shown = false
        runCatching { rest.requestFocus() }
    }

    fun openPanel() {
        controls.commit()
        if (!playback.paused) {
            controls.pause()
            controls.pausedByPanel = true
        }
        controls.shown = false
        controls.panel = true
    }

    fun closePanel() {
        controls.panel = false
        if (controls.pausedByPanel && playback.paused) controls.play()
        controls.pausedByPanel = false
        show(audioPill)
    }

    // The control asked for takes the focus once the controls are drawn
    LaunchedEffect(wanted, controls.shown) {
        val target = wanted ?: return@LaunchedEffect
        if (!controls.shown) return@LaunchedEffect
        awaitFrame()
        runCatching { target.requestFocus() }
        wanted = null
    }
    // 5 s after the last key the controls go; paused, the pause screen comes
    LaunchedEffect(controls.shown, controls.panel, controls.pauseScreen, playback.paused, playback.started, controls.touched,
        controls.target) {
        if (!playback.started || controls.panel || controls.pauseScreen || controls.target != null) return@LaunchedEffect
        if (!controls.shown && !playback.paused) return@LaunchedEffect
        delay(IDLE_MS)
        if (controls.shown) hide()
        if (playback.paused) controls.pauseScreen = true
    }
    // Where it is and the clock, while anything shows them
    LaunchedEffect(controls.shown, controls.pauseScreen, controls.panel) {
        while (controls.shown || controls.pauseScreen || controls.panel) {
            controls.read()
            delay(250)
        }
    }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val code = event.nativeKeyEvent.keyCode
        if (event.type != KeyEventType.KeyDown) {
            if (event.type == KeyEventType.KeyUp && swallow[0] == code) {
                swallow[0] = -1
                return@onPreviewKeyEvent true
            }
            return@onPreviewKeyEvent false
        }
        controls.touch()
        val first = event.nativeKeyEvent.repeatCount == 0
        // With nothing on screen Back leaves the player (its BackHandler)
        if (code == KeyEvent.KEYCODE_BACK && !controls.shown && !controls.panel && !controls.pauseScreen) {
            return@onPreviewKeyEvent false
        }
        if (!playback.started) return@onPreviewKeyEvent true
        if (controls.pauseScreen) {
            // Any key only closes it: the player as it was, paused, with its seek bar
            controls.pauseScreen = false
            show()
            swallow[0] = code
            return@onPreviewKeyEvent true
        }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (first) when (code) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> controls.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> controls.pause()
                    else -> controls.toggle()
                }
                if (!controls.shown && !controls.panel) show()
                swallow[0] = code
                return@onPreviewKeyEvent true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (!controls.panel) {
                    if (!controls.shown) show()
                    controls.step(if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) STEP_MS else -STEP_MS)
                }
                return@onPreviewKeyEvent true
            }
        }
        if (controls.panel) {
            if (code != KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
            closePanel()
            swallow[0] = code
            return@onPreviewKeyEvent true
        }
        val onSeek = !controls.shown || onBar || onRest
        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                hide()
                swallow[0] = code
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (onSeek) {
                if (!controls.shown) show()
                controls.step(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) STEP_MS else -STEP_MS)
                true
            } else false
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (onSeek) {
                if (first) {
                    controls.toggle()
                    if (!controls.shown) show()
                }
                swallow[0] = code
                true
            } else false
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!controls.shown || onRest) {
                if (!controls.shown) show() else runCatching { bar.requestFocus() }
                swallow[0] = code
                true
            } else false
            else -> false
        }
    }) {
        // Where the focus rests while nothing shows; the controls' edges cancel the moves that would reach it
        Box(Modifier.size(1.dp).focusRequester(rest).onFocusChanged { onRest = it.isFocused }.focusable())
        AnimatedVisibility(controls.shown && playback.started, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) {
            Osd(controls, playback, bar, audioPill, onBar = { onBar = it }, onAudio = { openPanel() })
        }
        AnimatedVisibility(controls.pauseScreen, enter = fadeIn(tween(300)), exit = fadeOut(tween(200))) {
            PauseScreen(controls, playback)
        }
        AnimatedVisibility(controls.panel, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) {
            TracksPanel(playback)
        }
    }
}

/** The controls (docs/redesign: Reproductor): how it plays and when it ends, what plays, the bar, the pills. */
@Composable
private fun Osd(controls: Controls, playback: Playback, bar: FocusRequester, audioPill: FocusRequester,
                onBar: (Boolean) -> Unit, onAudio: () -> Unit) {
    val now = playback.nowPlaying
    val position = controls.target ?: controls.position
    val duration = controls.duration
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(240.dp).background(Brush.verticalGradient(listOf(Look.Player.topShade, Color.Transparent))))
        Box(Modifier.offset(y = 520.dp).fillMaxWidth().height(560.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, .55f to Look.Player.bottomMid, 1f to Look.Player.bottomShade)))
        Row(Modifier.offset(120.dp, 64.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            VMark(side = 30, style = PlayerStyles.markV)
            BasicText(listOfNotNull(stringResource(R.string.player_direct), now?.video).joinToString(" · "),
                style = PlayerStyles.status, maxLines = 1)
        }
        if (duration > 0) {
            val ends = stringResource(R.string.player_ends_at, PlayerTime.endsAt(controls.clock, position, duration))
            BasicText(stringResource(R.string.player_status, ends, PlayerTime.clock(controls.clock)), style = PlayerStyles.clock,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 120.dp))
        }
        if (now != null) {
            PlayingLogo(now, 320, 80, Modifier.offset(120.dp, 676.dp))
            episodeLine(now)?.let { line ->
                BasicText(line, style = PlayerStyles.episode, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(120.dp, 770.dp).width(1100.dp))
            }
        }
        SeekBar(position, duration, now?.chapters.orEmpty(), bar, onBar, Modifier.offset(108.dp, 858.dp))
        BasicText(PlayerTime.of(position), style = PlayerStyles.time, modifier = Modifier.offset(120.dp, 896.dp))
        BasicText(PlayerTime.left(position, duration), style = PlayerStyles.timeLeft,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 896.dp, end = 120.dp))
        Row(Modifier.offset(120.dp, 952.dp).focusProperties { down = FocusRequester.Cancel },
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            OsdPill(null, if (playback.paused) Icons.play else Icons.pause, onClick = { controls.toggle() },
                Modifier.focusProperties { left = FocusRequester.Cancel })
            OsdPill(stringResource(R.string.player_audio_subtitles), Icons.subs, onClick = onAudio, Modifier.focusRequester(audioPill))
        }
    }
}

/** "T1 · E5 · Espectros de los difuntos" for an episode; nothing for a film. */
@Composable
private fun episodeLine(now: NowPlaying): String? {
    val title = now.title
    if (title.kind != Kind.EPISODE) return null
    val numbers = if (title.season != null && title.episode != null) {
        stringResource(R.string.season_episode, title.season, title.episode)
    } else null
    return listOfNotNull(numbers, title.episodeName).joinToString(" · ").ifEmpty { null }
}

/** The title's logo kept whole from the left within [width]x[height]; its name where it has none. */
@Composable
private fun PlayingLogo(now: NowPlaying, width: Int, height: Int, modifier: Modifier) {
    val logo = now.title.logo
    if (logo == null) {
        Box(modifier.height(height.dp), contentAlignment = Alignment.CenterStart) {
            BasicText(now.title.name, style = PlayerStyles.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(1100.dp))
        }
        return
    }
    val context = LocalPlatformContext.current
    val request = remember(logo) {
        ImageRequest.Builder(context).data(logo).size(Server.LOGO_W, Server.LOGO_H).scale(Scale.FIT).build()
    }
    AsyncImage(model = request, contentDescription = now.title.name, contentScale = ContentScale.Fit,
        alignment = Alignment.CenterStart, modifier = modifier.width(width.dp).height(height.dp))
}

/**
 * The seek bar (docs/redesign: .seek): the track, what has played in the accent, the chapters' ticks and
 * the knob, which grows while the bar has the focus. 12 px of room each side for the knob at the ends.
 */
@Composable
private fun SeekBar(position: Long, duration: Long, chapters: List<Long>, bar: FocusRequester, onBar: (Boolean) -> Unit,
                    modifier: Modifier) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (focused) 1f else 0f, tween(FADE_MS), label = "knob")
    val knobPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Look.Dark.text.toArgb() }
    }
    Box(modifier.width(1704.dp).height(32.dp)
        .focusRequester(bar)
        .onFocusChanged {
            focused = it.isFocused
            onBar(it.isFocused)
        }
        .focusProperties { up = FocusRequester.Cancel }
        .focusable()
        .drawBehind {
            val unit = 1.dp.toPx()
            val left = 12 * unit
            val width = 1680 * unit
            val top = 12 * unit
            val height = 8 * unit
            val corner = CornerRadius(4 * unit)
            drawRoundRect(Look.Player.track, Offset(left, top), Size(width, height), corner)
            val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            if (fraction > 0f) drawRoundRect(look.accentOnArt, Offset(left, top), Size(width * fraction, height), corner)
            if (duration > 0) for (start in chapters) {
                val x = left + width * (start.toFloat() / duration)
                if (x < left + width - 2 * unit) {
                    drawRoundRect(Look.Player.tick, Offset(x - unit, top - 3 * unit), Size(2 * unit, 14 * unit), CornerRadius(unit))
                }
            }
            val radius = (12 + 3 * grow) * unit
            knobPaint.setShadowLayer(5 * unit, 0f, 2 * unit, Look.Player.knobShadow.toArgb())
            drawIntoCanvas { it.nativeCanvas.drawCircle(left + width * fraction, top + height / 2, radius, knobPaint) }
        })
}

/** The player's pill (docs/redesign: .ppill on .tint-s): a dark tint at rest; focused, light, 5 % larger. */
@Composable
private fun OsdPill(label: String?, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val shadow = remember(measured, scale) {
        if (measured == IntSize.Zero) null
        else Baked.shadow((measured.width / scale).roundToInt(), (measured.height / scale).roundToInt(),
            (measured.height / scale / 2).roundToInt(), PILL_LIFT, scale)
    }
    val content = lerp(Look.Dark.text, Look.Dark.ink, lift.value)
    Row(modifier
        .height(52.dp)
        .onSizeChanged { measured = it }
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grown = 1f + .05f * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val p = lift.value
            val radius = size.height / 2
            if (p > .01f && shadow != null) {
                val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
            }
            if (p < .99f) tint(radius)
            if (p > .01f) drawRoundRect(Look.Dark.text.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .then(if (label == null) Modifier.width(52.dp) else Modifier.padding(horizontal = 22.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (label == null) Arrangement.Center else Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, content, size = if (label == null) 28.dp else 22.dp)
        if (label != null) BasicText(label, style = PlayerStyles.pill.copy(color = content), maxLines = 1)
    }
}

/** The player's tint (docs/redesign: .tint-s): a dark gradient, a faint rim and a light top edge. */
private fun DrawScope.tint(radius: Float) {
    val corner = CornerRadius(radius)
    val line = 1.dp.toPx()
    drawRoundRect(Brush.verticalGradient(listOf(Look.Player.tintTop, Look.Player.tintBottom)), cornerRadius = corner)
    drawRoundRect(Look.Player.tintRing, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
        cornerRadius = CornerRadius(radius - line / 2), style = Stroke(line))
    drawRoundRect(Look.Player.tintLight, topLeft = Offset(radius * .6f, 0f), size = Size(size.width - radius * 1.2f, line))
}

/**
 * The pause screen (docs/redesign: ReproductorPausa), as Netflix's: the paused frame dimmed, more on the
 * left, and what plays: its logo, the facts, the plot in four lines, where it is and when it would end.
 */
@Composable
private fun PauseScreen(controls: Controls, playback: Playback) {
    val look = LocalLook.current
    val now = playback.nowPlaying ?: return
    val title = now.title
    val duration = controls.duration
    val dim = Look.Player.pause
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to dim[0], .38f to dim[1], .70f to dim[2], 1f to dim[3]))) {
        Column(Modifier.offset(120.dp, 250.dp).width(860.dp)) {
            BasicText(stringResource(R.string.player_watching).uppercase(), style = PlayerStyles.eyebrow)
            PlayingLogo(now, 560, 96, Modifier.padding(top = 22.dp))
            episodeLine(now)?.let { line ->
                BasicText(line, style = PlayerStyles.episode, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 18.dp))
            }
            PauseFacts(now, Modifier.padding(top = 26.dp))
            title.overview?.let { plot ->
                BasicText(plot, style = PlayerStyles.plot, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 18.dp))
            }
            if (duration > 0) {
                Row(Modifier.padding(top = 34.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    val fraction = (controls.position.toFloat() / duration).coerceIn(0f, 1f)
                    Box(Modifier.width(420.dp).height(6.dp).drawBehind {
                        val corner = CornerRadius(3.dp.toPx())
                        drawRoundRect(Look.Player.track, cornerRadius = corner)
                        if (fraction > 0f) drawRoundRect(look.accentOnArt, size = Size(size.width * fraction, size.height), cornerRadius = corner)
                    })
                    BasicText(stringResource(R.string.player_progress_of, PlayerTime.of(controls.position), PlayerTime.of(duration)),
                        style = PlayerStyles.progress)
                }
                BasicText(stringResource(R.string.player_if_now, PlayerTime.endsAt(controls.clock, controls.position, duration)),
                    style = PlayerStyles.ends, modifier = Modifier.padding(top = 16.dp))
            }
        }
        Row(Modifier.align(Alignment.BottomStart).padding(start = 120.dp, bottom = 72.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.pause, Look.Dark.quiet, size = 22.dp)
            BasicText(stringResource(when (title.kind) {
                Kind.EPISODE -> R.string.player_paused_episode
                Kind.MOVIE -> R.string.player_paused_film
                else -> R.string.player_paused_video
            }), style = PlayerStyles.hint)
        }
    }
}

/** The pause screen's facts (.meta): the rating with its star, the year, how long, the genres. */
@Composable
private fun PauseFacts(now: NowPlaying, modifier: Modifier) {
    val title = now.title
    val parts = buildList<@Composable () -> Unit> {
        title.rating?.let { rating ->
            add {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.star, Look.Dark.text, size = 18.dp)
                    BasicText(spokenRating(rating), style = PlayerStyles.metaStrong)
                }
            }
        }
        title.year?.let { year -> add { BasicText(year.toString(), style = PlayerStyles.meta) } }
        title.minutes?.let { minutes -> add { BasicText(spokenMinutes(minutes), style = PlayerStyles.meta) } }
        if (title.genres.isNotEmpty()) add { BasicText(title.genres.joinToString(" · "), style = PlayerStyles.meta, maxLines = 1) }
    }
    if (parts.isEmpty()) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        parts.forEachIndexed { index, part ->
            if (index > 0) Box(Modifier.size(4.dp).background(Look.Dark.meta.copy(alpha = .7f), androidx.compose.foundation.shape.CircleShape))
            part()
        }
    }
}

/**
 * Audio y subtítulos (docs/redesign: ReproductorAudio): one list at the right over the paused video, the
 * audio tracks and then the subtitles with Desactivados; a pick plays at once and the panel stays, so both
 * can change before Back. It opens on the audio track playing.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun AnimatedVisibilityScope.TracksPanel(playback: Playback) {
    val changes = playback.trackChanges
    val audios = remember(changes) { playback.trackChoices(C.TRACK_TYPE_AUDIO) }
    val texts = remember(changes) { playback.trackChoices(C.TRACK_TYPE_TEXT) }
    val subtitlesOn = remember(changes) { playback.subtitlesOn() }
    val locale = LocalConfiguration.current.locales[0]
    val words = TrackWords(mono = stringResource(R.string.track_mono), stereo = stringResource(R.string.track_stereo),
        forced = stringResource(R.string.track_forced), forcedNote = stringResource(R.string.track_forced_note),
        full = stringResource(R.string.track_full), unknown = stringResource(R.string.track_unknown))
    val first = remember { FocusRequester() }
    val startAudio = audios.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: 0
    val dim = Look.Player.panelDim
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to dim[0], .6f to dim[1], 1f to dim[2]))) {
        val now = playback.nowPlaying
        if (now != null) {
            Column(Modifier.offset(120.dp, 72.dp)) {
                val numbers = if (now.title.kind == Kind.EPISODE && now.title.season != null && now.title.episode != null) {
                    stringResource(R.string.season_episode, now.title.season, now.title.episode)
                } else null
                BasicText(listOfNotNull(now.title.name, numbers).joinToString(" · "), style = PlayerStyles.playing, maxLines = 1)
                BasicText(stringResource(R.string.player_panel_paused), style = PlayerStyles.playingNote,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
        // The panel comes in from the right as the dim fades in (Motion: position and opacity)
        Box(Modifier.align(Alignment.TopEnd)
            .animateEnterExit(enter = slideInHorizontally(tween(240)) { it / 12 }, exit = slideOutHorizontally(tween(160)) { it / 12 })) {
            Box(Modifier.width(780.dp).fillMaxHeight().drawBehind {
                val edge = 64.dp.toPx()
                val side = Look.Player.side
                drawRect(Brush.horizontalGradient(0f to side[0], edge / size.width to side[1], 1f to side[2]))
                drawRect(Brush.verticalGradient(0f to Color.Transparent, .3f to Look.Player.sideLine, .7f to Look.Player.sideLine,
                    1f to Color.Transparent), topLeft = Offset(edge, 0f), size = Size(1.dp.toPx(), size.height))
            }) {
                Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 64.dp, top = 56.dp, bottom = 48.dp)
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .verticalScroll(rememberScrollState())) {
                    BasicText(stringResource(R.string.player_audio_subtitles), style = PlayerStyles.panelTitle,
                        modifier = Modifier.padding(start = 22.dp, bottom = 8.dp))
                    if (audios.isNotEmpty()) {
                        PanelHead(stringResource(R.string.player_audio))
                        audios.forEachIndexed { index, choice ->
                            val name = TrackRules.audioName(choice.info, locale, words)
                            PanelRow(name.name, name.note, choice.selected, onClick = { playback.choose(choice) },
                                modifier = (if (index == startAudio) Modifier.focusRequester(first) else Modifier)
                                    .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier))
                        }
                    }
                    PanelHead(stringResource(R.string.player_subtitles))
                    val infos = texts.map { it.info }
                    texts.forEach { choice ->
                        val name = TrackRules.subtitleName(choice.info, infos, locale, words)
                        PanelRow(name.name, name.note, choice.selected, onClick = { playback.choose(choice) })
                    }
                    PanelRow(stringResource(R.string.player_subtitles_off), null, !subtitlesOn, onClick = { playback.subtitlesOff() },
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel }
                            .then(if (audios.isEmpty()) Modifier.focusRequester(first) else Modifier))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

/** A panel's heading (.phead): AUDIO, SUBTÍTULOS. */
@Composable
private fun PanelHead(text: String) {
    BasicText(text.uppercase(), style = PlayerStyles.head, modifier = Modifier.padding(start = 22.dp, top = 16.dp, bottom = 8.dp))
}

/**
 * A panel's row (.rowx): its name, a smaller line under it when it has one, and the accent's tick on the
 * one in use; focused, light and 2 % larger.
 */
@Composable
private fun PanelRow(name: String, note: String?, checked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val shadow = remember(measured, scale) {
        if (measured == IntSize.Zero) null
        else Baked.shadow((measured.width / scale).roundToInt(), (measured.height / scale).roundToInt(), 16, ROW_LIFT, scale)
    }
    val p = lift.value
    Row(modifier
        .fillMaxWidth()
        .height(if (note != null) 68.dp else 56.dp)
        .onSizeChanged { measured = it }
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grown = 1f + .02f * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val shown = lift.value
            if (shown > .01f && shadow != null) {
                val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = shown)
            }
            if (shown > .01f) drawRoundRect(Look.Dark.text.copy(alpha = shown), cornerRadius = CornerRadius(16.dp.toPx()))
        }
        .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = PlayerStyles.row.copy(color = lerp(Look.Dark.text, Look.Dark.ink, p)), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (note != null) {
                BasicText(note, style = PlayerStyles.rowNote.copy(color = lerp(Look.Dark.meta, Look.Dark.inkNote, p)), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (checked) Icon(Icons.check, lerp(look.accentOnArt, Look.Dark.ink, p), size = 28.dp)
    }
}
