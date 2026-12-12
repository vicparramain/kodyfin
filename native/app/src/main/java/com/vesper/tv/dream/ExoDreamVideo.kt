package com.vesper.tv.dream

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.vesper.tv.VesperApp
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import com.vesper.tv.Out
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * The screensaver's video on Media3: one ExoPlayer, its audio tracks off (no audio decoder runs for a clip), drawing on
 * a SurfaceView under every scene, zoomed to fill the screen as a backdrop is (AspectRatioFrameLayout's ZOOM), so a
 * 4K clip reaches the TV at 4K. A change of clip, and a looping clip's seam, are covered by a still of the frame on show
 * (PixelCopy, 1920 wide), which fades into the new first frame. The sound is a second player, audio alone, looping,
 * faded in and out. Apple's aerials (AerialScene) play from Apple's server straight through, never cached: each is
 * hundreds of megabytes. Nothing here keeps the screen on, nor holds a wake lock.
 */
@OptIn(UnstableApi::class)
class ExoDreamVideo(private val context: Context) : DreamVideo {
    private val scope = MainScope()
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var surface: SurfaceView? = null
    private var frame: AspectRatioFrameLayout? = null
    private val still = mutableStateOf<ImageBitmap?>(null)
    private val stillAlpha = Animatable(0f)
    private var firstFrame: CompletableDeferred<Boolean>? = null
    private var loop = false
    private var shown: Clip? = null
    private val endings = MutableStateFlow(0)
    private var soundPlayer: ExoPlayer? = null
    private var soundId: String? = null

    override val ended: StateFlow<Int> get() = endings

    @Composable
    override fun Layers() {
        AndroidView(factory = { viewContext ->
            AspectRatioFrameLayout(viewContext).apply {
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                val view = SurfaceView(viewContext)
                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                frame = this
                surface = view
                player?.setVideoSurfaceView(view)
            }
        }, modifier = Modifier.fillMaxSize())
        still.value?.let { picture ->
            Image(picture, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = stillAlpha.value })
        }
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            firstFrame?.complete(true)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                frame?.setAspectRatio(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Out.w("dream: a clip failed (${error.errorCodeName})")
            firstFrame?.complete(false)
            // Its container or its picture (3xxx, 4xxx) says something of the clip; the network (2xxx) does not
            shown?.let { ClipStore.failed(context, it, decoder = error.errorCode in 3000..4999) }
            endings.value++
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return
            if (loop) scope.launch { softLoop() } else endings.value++
        }
    }

    private fun ensurePlayer(): ExoPlayer = player ?: ExoPlayer.Builder(context).build().also { made ->
        made.trackSelectionParameters = made.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        made.volume = 0f
        made.repeatMode = Player.REPEAT_MODE_OFF
        made.addListener(listener)
        surface?.let { made.setVideoSurfaceView(it) }
        player = made
    }

    override suspend fun show(clip: Clip, loop: Boolean, startMs: Long): Boolean = withContext(Dispatchers.Main) {
        val made = ensurePlayer()
        this@ExoDreamVideo.loop = loop
        if (shown != null && made.playbackState != Player.STATE_IDLE) holdStill()
        val ready = CompletableDeferred<Boolean>()
        firstFrame = ready
        val local = withContext(Dispatchers.IO) { ClipStore.local(context, clip) }
        // A clip not downloaded yet plays from its address, kept in the streams' cache as it plays (its loops read the
        // device); one never downloaded (Apple's aerials, far larger than the cache), straight through
        val factory = when {
            local != null -> DefaultDataSource.Factory(context)
            clip.stream -> DreamStreams.direct(context)
            else -> DreamStreams.cached(context)
        }
        val item = MediaItem.fromUri(local?.let { Uri.fromFile(it) } ?: Uri.parse(clip.url))
        made.setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(item), startMs)
        made.prepare()
        made.playWhenReady = true
        shown = clip
        val ok = withTimeoutOrNull(if (local != null) FIRST_FRAME_MS else STREAM_FIRST_FRAME_MS) { ready.await() } ?: false
        if (!ok) Out.i("dream: a clip ${if (local != null) "on the device" else "from its address"} showed no picture in time")
        letStillGo()
        ok
    }

    /** The loop's seam, covered as a change of clip is: the last frame held, the clip from its start under it. */
    private suspend fun softLoop() {
        val made = player ?: return
        holdStill()
        val ready = CompletableDeferred<Boolean>()
        firstFrame = ready
        made.seekTo(0)
        made.playWhenReady = true
        withTimeoutOrNull(FIRST_FRAME_MS) { ready.await() }
        letStillGo()
    }

    /** The frame on show copied (PixelCopy) and laid over the video at full opacity; nothing when it cannot be. */
    private suspend fun holdStill() {
        val view = surface ?: return
        val size = player?.videoSize ?: return
        if (size.width <= 0 || size.height <= 0 || !view.holder.surface.isValid) return
        val w = STILL_W
        val h = (STILL_W.toFloat() * size.height / size.width).toInt().coerceIn(1, STILL_W)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { done ->
            try {
                PixelCopy.request(view, bitmap, { result -> done.resume(result == PixelCopy.SUCCESS) }, main)
            } catch (failed: IllegalArgumentException) {
                done.resume(false)
            }
        }
        if (!copied) return
        still.value = bitmap.asImageBitmap()
        stillAlpha.snapTo(1f)
    }

    private suspend fun letStillGo() {
        if (still.value == null) return
        // An Animatable runs on a frame clock, which the scope's coroutines lack (MainScope: the loop's seam). There
        // its fade threw IllegalStateException and closed Vesper, five times on the TV on 9 and 10 December 2026;
        // AndroidUiDispatcher.Main brings the main thread's own clock, wherever this is called from.
        withContext(AndroidUiDispatcher.Main) { stillAlpha.animateTo(0f, tween(DreamCross.MS, easing = LinearEasing)) }
        still.value = null
    }

    override fun positionMs(): Long = player?.currentPosition ?: 0L

    override fun sound(sound: Clip?) {
        scope.launch {
            if (sound?.id == soundId && soundPlayer != null) return@launch
            soundPlayer?.let { old ->
                fade(old, old.volume, 0f)
                old.release()
            }
            soundPlayer = null
            soundId = sound?.id
            sound ?: return@launch
            // Its file when it is whole on the device, else from its address, kept in the streams' cache as it plays (its
            // loops read the device): the household hears it from the first time (12 December 2026, «no hay sonidos»)
            val local = ClipStore.local(context, sound)
            val factory = if (local != null) DefaultDataSource.Factory(context) else DreamStreams.cached(context)
            val made = ExoPlayer.Builder(context).build()
            made.volume = 0f
            made.repeatMode = Player.REPEAT_MODE_ONE
            made.setMediaSource(ProgressiveMediaSource.Factory(factory)
                .createMediaSource(MediaItem.fromUri(local?.let { Uri.fromFile(it) } ?: Uri.parse(sound.url))))
            made.prepare()
            made.playWhenReady = true
            soundPlayer = made
            fade(made, 0f, SOUND_VOLUME)
        }
    }

    /** The sound's volume from [from] to [to] in about a second and a half, in small steps. */
    private suspend fun fade(target: ExoPlayer, from: Float, to: Float) {
        val steps = 15
        for (step in 1..steps) {
            target.volume = from + (to - from) * step / steps
            delay(SOUND_FADE_MS / steps)
        }
    }

    override fun stop() {
        main.post {
            player?.stop()
            player?.clearMediaItems()
            shown = null
            still.value = null
        }
        sound(null)
    }

    override fun release() {
        main.post {
            player?.release()
            player = null
            soundPlayer?.release()
            soundPlayer = null
            scope.cancel()
        }
    }

    private companion object {
        const val FIRST_FRAME_MS = 6_000L
        /** A clip from its address: its first megabytes come first (a 4K film's first frame in 2 to 5 s on Wi-Fi). */
        const val STREAM_FIRST_FRAME_MS = 15_000L
        const val STILL_W = 1920
        const val SOUND_VOLUME = 0.6f
        const val SOUND_FADE_MS = 1_500L
    }
}

/**
 * The screensaver's clips from their addresses, through the app's client: a clip not downloaded yet kept in a cache of
 * its own as it plays, so its loops read the device and not the network (400 MB, the least used let go first); a film
 * read straight through, far longer than any cache. One cache for the app: Media3 allows one per folder.
 */
@OptIn(UnstableApi::class)
internal object DreamStreams {
    private const val AGENT = "Vesper (Android TV)"
    private const val CACHE_BYTES = 400L * 1024 * 1024
    @Volatile
    private var cache: SimpleCache? = null

    fun direct(context: Context): DataSource.Factory = OkHttpDataSource.Factory(VesperApp.of(context).http).setUserAgent(AGENT)

    fun cached(context: Context): DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache(context))
        .setUpstreamDataSourceFactory(direct(context))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    @Synchronized
    private fun cache(context: Context): SimpleCache = cache ?: SimpleCache(File(context.cacheDir, "dream-streams"),
        LeastRecentlyUsedCacheEvictor(CACHE_BYTES), StandaloneDatabaseProvider(context.applicationContext)).also { cache = it }
}
