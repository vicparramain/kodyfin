package com.vesper.tv.trailer

import android.os.SystemClock
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.player.ClockCapsule
import com.vesper.tv.player.EDGE
import com.vesper.tv.ui.look.KeyHint
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.player.PlayerLogo
import com.vesper.tv.player.PlayerTime
import com.vesper.tv.player.VideoEyebrow
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.youtube.Unplayable
import com.vesper.tv.youtube.YouTubeMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/** What opens a trailer over whatever shows: MainActivity's; nothing where no activity stands behind (the shots). */
val LocalTrailers = staticCompositionLocalOf<(TrailerAsk) -> Unit> { {} }

/** How long the controls stay after the last key while the trailer plays, and the steps of Left and Right. */
private const val CONTROLS_MS = 4000L
private const val STEP_MS = 10_000L
/** How long a trailer that could not be opened says so before the screen goes back. */
private const val FAILED_HOLD_MS = 2600L

/**
 * A title's trailer over the screen it was opened from (the household's wish of 8 December 2026; Kodyfin's Trailers),
 * dark in every mode: while it loads, the title's backdrop dimmed with its logo and "Preparando el tráiler…"; then the
 * video, with the controls for 4 s after a key (what it is, the clock, the logo, the bar and its times, the keys' hint).
 * OK pauses and plays, Left and Right step 10 s, Back goes back to where it was opened, and it closes by itself at its
 * end. It plays in Media3 as it is: no display mode switched for a trailer (no HDMI resync before two minutes of
 * picture), nothing reported to Jellyfin or anyone, and music that played stops for it (its own audio focus).
 */
@OptIn(UnstableApi::class)
@Composable
fun TrailerScreen(ask: TrailerAsk, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = VesperApp.of(context)
    val root = remember { FocusRequester() }
    var current by remember { mutableStateOf<TrailerStream?>(null) }
    val failedRefs = remember { mutableStateListOf<TrailerRef>() }
    var failure by remember { mutableStateOf<NoTrailer?>(null) }
    var started by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastKey by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var hidden by remember { mutableStateOf(false) }

    val player = remember {
        ExoPlayer.Builder(context)
            // Jellyfin's FFmpeg decoder for a local trailer's sound the device cannot decode
            .setRenderersFactory(DefaultRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build().apply {
                // A trailer never switches the display's mode: a 24p trailer plays at the screen's rate, with no resync
                videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                started = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                paused = !player.playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) onClose()
            }

            override fun onPlayerError(error: PlaybackException) {
                Out.failure("trailer: playback failed", error)
                // The next of the title's trailers, if any; a stream that plays no more goes on as none
                current?.ref?.let { failedRefs.add(it) } ?: run { failure = NoTrailer(none = false, why = Unplayable.FAILED) }
                started = false
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    // Leaving Vesper (another app, the TV asleep) pauses it, as the player does
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    // The title's trailers in order: the first that can be had, the next after one that fails in the player
    LaunchedEffect(failedRefs.size) {
        val stream = try {
            TrailerKeeper.stream(context, ask, failedRefs.toSet())
        } catch (e: CancellationException) {
            throw e
        } catch (e: NoTrailer) {
            failure = e
            return@LaunchedEffect
        } catch (e: Exception) {
            Out.failure("trailer: not resolved", e)
            failure = NoTrailer(none = false, why = Unplayable.FAILED)
            return@LaunchedEffect
        }
        current = stream
        val source = when (stream) {
            is TrailerStream.Tube -> YouTubeMedia.source(app.http, stream.chosen)
            is TrailerStream.File -> ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(app.http)
                .setDefaultRequestProperties(stream.headers)).createMediaSource(MediaItem.fromUri(stream.url))
        }
        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
        Out.i("trailer: playing (${if (stream is TrailerStream.File) "local" else "youtube"})")
    }
    LaunchedEffect(failure) {
        if (failure == null) return@LaunchedEffect
        delay(FAILED_HOLD_MS)
        onClose()
    }
    // Where it is, twice a second while the controls may show; the clock with it
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
            now = System.currentTimeMillis()
            hidden = started && !paused && SystemClock.uptimeMillis() - lastKey > CONTROLS_MS
            delay(500)
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { root.requestFocus() }
    }

    fun touched() {
        lastKey = SystemClock.uptimeMillis()
        hidden = false
    }

    val controls by animateFloatAsState(if (started && !hidden) 1f else 0f, tween(220), label = "controls")
    val cover by animateFloatAsState(if (started) 0f else 1f, tween(300), label = "cover")
    Box(Modifier
        .fillMaxSize()
        .background(Look.Player.night)
        .focusRequester(root)
        .focusable()
        .onPreviewKeyEvent { event ->
            // Back's release too: the activity would take it as its own Back (the player's, Inicio's) once this is gone
            if (event.key == Key.Back || event.key == Key.Escape) {
                if (event.type == KeyEventType.KeyDown) onClose()
                return@onPreviewKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            touched()
            if (!started) return@onPreviewKeyEvent true
            when (event.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                    player.playWhenReady = !player.playWhenReady
                    paused = !player.playWhenReady
                }
                Key.MediaPlay -> player.playWhenReady = true
                Key.MediaPause -> player.playWhenReady = false
                Key.DirectionLeft, Key.MediaRewind -> player.seekTo((player.currentPosition - STEP_MS).coerceAtLeast(0L))
                Key.DirectionRight, Key.MediaFastForward -> {
                    val end = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
                    player.seekTo((player.currentPosition + STEP_MS).coerceAtMost((end - 1000).coerceAtLeast(0L)))
                }
                else -> Unit
            }
            position = player.currentPosition.coerceAtLeast(0L)
            true
        }
    ) {
        AndroidView(factory = { viewContext ->
            PlayerView(viewContext).apply {
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                keepScreenOn = true
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = player
            }
        }, modifier = Modifier.fillMaxSize())
        // A wait once it plays (a seek, the network): the player's mark over the picture, after 400 ms of it (PlayerWait.kt)
        LoadingMark(started && buffering, Modifier.fillMaxSize(), MarkSize.LARGE, Look.Dark.text, halo = Look.Player.knobShadow)
        if (cover > 0.01f) {
            TrailerCover(ask, failure, Modifier.fillMaxSize().graphicsLayer {
                alpha = cover
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        }
        if (controls > 0.01f) {
            TrailerControls(ask, current?.ref, paused, position, duration, now, Modifier.fillMaxSize().graphicsLayer {
                alpha = controls
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        }
    }
}

/** While the trailer loads, or when none could be opened: the title's backdrop dimmed, its logo and what happens. */
@Composable
internal fun TrailerCover(ask: TrailerAsk, failure: NoTrailer?, modifier: Modifier) {
    val context = LocalPlatformContext.current
    Box(modifier.background(Look.Player.night)) {
        ask.backdrop?.let { url ->
            val request = remember(url) { ImageRequest.Builder(context).data(url).size(1280, 720).scale(Scale.FILL).build() }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .42f })
        }
        // Flat, as it fades away over the video's first frames
        Box(Modifier.fillMaxSize().background(Look.Player.recapDim.last()))
        // The player's wait: the loading mark, large and light, in the picture's middle (player/PlayerWait.kt)
        LoadingMark(failure == null, Modifier.fillMaxSize(), MarkSize.LARGE, Look.Dark.text, halo = Look.Player.knobShadow)
        TrailerLine(null, ask.shared, Modifier.offset(EDGE.dp, 640.dp))
        PlayerLogo(ask.logo, ask.name, 480, 110, Modifier.offset(EDGE.dp, 684.dp))
        val words = when {
            failure == null -> stringResource(if (ask.shared) R.string.trailer_shared_loading else R.string.trailer_loading)
            ask.shared -> stringResource(R.string.trailer_shared_failed)
            failure.none -> stringResource(R.string.trailer_none, ask.name)
            else -> stringResource(R.string.trailer_failed)
        }
        BasicText(words, style = PlayerStyles.playingNote, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.offset(EDGE.dp, 818.dp).width(1100.dp))
    }
}

/**
 * "TRÁILER · EN ESPAÑOL" with its clapperboard: what plays, in which language where it is known; a video a phone shared,
 * "DESDE EL MÓVIL" with the phone. Vesper Home's eyebrow over the video ([VideoEyebrow]).
 */
@Composable
private fun TrailerLine(ref: TrailerRef?, shared: Boolean, modifier: Modifier) {
    if (shared) {
        VideoEyebrow(stringResource(R.string.trailer_shared_eyebrow), modifier, icon = Icons.phone)
        return
    }
    val language = ref?.let { Trailers.spanish(it) }
    val words = listOfNotNull(stringResource(R.string.trailer_eyebrow),
        when {
            ref is TrailerRef.Local -> stringResource(R.string.trailer_in_vesper)
            language == true -> stringResource(R.string.trailer_spanish)
            language == false -> stringResource(R.string.trailer_english)
            else -> null
        }).joinToString(" · ")
    VideoEyebrow(words, modifier, icon = Icons.clap)
}

/** The controls over the trailer (the player's, Reproductor's places): what it is, the clock, the logo, the bar, the times. */
@Composable
internal fun TrailerControls(ask: TrailerAsk, ref: TrailerRef?, paused: Boolean, position: Long, duration: Long, now: Long,
                            modifier: Modifier) {
    val look = LocalLook.current
    Box(modifier) {
        Box(Modifier.fillMaxWidth().height(240.dp).background(Brush.verticalGradient(listOf(Look.Player.topShade, Color.Transparent))))
        Box(Modifier.offset(y = 520.dp).fillMaxWidth().height(560.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, .55f to Look.Player.bottomMid, 1f to Look.Player.bottomShade)))
        TrailerLine(ref, ask.shared, Modifier.offset(EDGE.dp, 66.dp))
        // Vesper Home's clock, in its capsule
        ClockCapsule(Modifier.align(Alignment.TopEnd)) {
            BasicText(PlayerTime.clock(now), style = PlayerStyles.clock, maxLines = 1)
        }
        PlayerLogo(ask.logo, ask.name, 320, 80, Modifier.offset(EDGE.dp, 716.dp))
        if (paused) {
            Row(Modifier.offset(EDGE.dp, 806.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.pause, Look.Dark.text, size = 22.dp)
                BasicText(stringResource(R.string.trailer_paused), style = PlayerStyles.playingNote, maxLines = 1)
            }
        }
        Box(Modifier.offset((EDGE - KNOB).dp, 858.dp).width((TRACK + 2 * KNOB).dp).height(32.dp).drawBehind {
            val unit = 1.dp.toPx()
            val left = KNOB * unit
            val width = TRACK * unit
            val top = 12 * unit
            val height = 8 * unit
            val corner = CornerRadius(4 * unit)
            drawRoundRect(Look.Player.track, Offset(left, top), Size(width, height), corner)
            val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            if (fraction > 0f) drawRoundRect(look.accentOnArt, Offset(left, top), Size(width * fraction, height), corner)
            drawCircle(Look.Dark.text, radius = 12 * unit, center = Offset(left + width * fraction, top + height / 2))
        })
        BasicText(PlayerTime.of(position), style = PlayerStyles.time, modifier = Modifier.offset(EDGE.dp, 896.dp))
        BasicText(PlayerTime.left(position, duration), style = PlayerStyles.timeLeft,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 896.dp, end = EDGE.dp))
        // The keys, Vesper Home's hint in a capsule of the top bar's glass, a tint over the video (Inicio's frost is not it)
        CompositionLocalProvider(LocalFrost provides null) {
            KeyHint(stringResource(R.string.trailer_hint), Modifier.offset(EDGE.dp, 952.dp))
        }
    }
}

/** The bar's track between the screen's margins, and the room its knob takes past each end. */
private const val TRACK = 1920 - 2 * EDGE
private const val KNOB = 12
