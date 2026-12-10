package com.vesper.tv.dream

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import coil3.SingletonImageLoader
import com.vesper.tv.VesperApp
import com.vesper.tv.music.MusicHub
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What Vesper's own music plays: its song, who sings it, its cover, the lyrics' line on show, and whether it plays. */
data class Playing(val title: String, val artist: String?, val artwork: ImageBitmap?, val lyric: String?, val playing: Boolean)

/**
 * Sonando ahora's source: Vesper's own media session, read as any controller would (Media3's MediaController), so it
 * works with whichever music service Vesper has (the household's YouTube Music, a MediaSessionService of Vesper's): the
 * package's session services are looked up, and a controller connects only to one already running, so the screensaver
 * never starts the music's service. The lyrics' line is the session's current cues (a song's synced lyrics shown as its
 * text track). Nothing is logged of what plays.
 */
object NowPlaying {
    private const val LOOK_EVERY_MS = 30_000L
    private const val CONNECT_MS = 4_000L

    var current by mutableStateOf<Playing?>(null)
        private set
    private var controller: MediaController? = null
    private var job: Job? = null

    /** Whether music of Vesper's plays now. */
    val playing: Boolean get() = current?.playing == true

    /** Vesper's own session services: none until its music comes, and then the screensaver finds it. */
    fun services(context: Context): List<ComponentName> {
        val actions = listOf(MediaSessionService.SERVICE_INTERFACE, MediaLibraryService.SERVICE_INTERFACE,
            "android.media.browse.MediaBrowserService")
        return actions.flatMap { action ->
            runCatching {
                context.packageManager.queryIntentServices(Intent(action).setPackage(context.packageName), 0)
                    .mapNotNull { info -> info.serviceInfo?.let { ComponentName(it.packageName, it.name) } }
            }.getOrDefault(emptyList())
        }.distinct()
    }

    /** One of them running now (Android lists an app's own running services to it). */
    @Suppress("DEPRECATION")
    private fun running(context: Context, services: List<ComponentName>): ComponentName? {
        if (services.isEmpty()) return null
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        val live = runCatching { manager.getRunningServices(Int.MAX_VALUE) }.getOrDefault(emptyList()).map { it.service }
        return services.firstOrNull { it in live }
    }

    /** Watches the music while the screensaver shows: a look every 30 s until a session runs, then its changes. */
    fun start(context: Context, scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            val services = services(context)
            if (services.isEmpty()) return@launch
            while (true) {
                if (controller == null) {
                    running(context, services)?.let { component -> connect(context, component) }
                }
                delay(LOOK_EVERY_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        controller?.release()
        controller = null
        current = null
    }

    private suspend fun connect(context: Context, component: ComponentName) = withContext(Dispatchers.Main) {
        val made = withTimeoutOrNull(CONNECT_MS) {
            val future = MediaController.Builder(context, SessionToken(context, component)).buildAsync()
            suspendCancellableCoroutine<MediaController?> { done ->
                future.addListener({ done.resume(runCatching { future.get() }.getOrNull()) }, context.mainExecutor)
                done.invokeOnCancellation { future.cancel(false) }
            }
        } ?: return@withContext
        controller = made
        made.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                refresh(context, player)
            }

            override fun onCues(cueGroup: CueGroup) {
                current = current?.copy(lyric = lyric(cueGroup))
            }
        })
        refresh(context, made)
        Out.i("dream: Vesper's music session found")
    }

    private var artworkKey: Any? = null
    private var artwork: ImageBitmap? = null

    private fun refresh(context: Context, player: Player) {
        val meta = player.mediaMetadata
        val title = (meta.title ?: meta.displayTitle)?.toString()
        if (title.isNullOrBlank() || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
            current = null
            return
        }
        val lyric = if (player.isCommandAvailable(Player.COMMAND_GET_TEXT)) lyric(player.currentCues) else null
        current = Playing(title, (meta.artist ?: meta.albumArtist)?.toString(), artwork, lyric, player.isPlaying)
        val key = meta.artworkUri ?: meta.artworkData?.contentHashCode()
        if (key != artworkKey) {
            artworkKey = key
            artwork = null
            val episode = player.currentMediaItem?.mediaId?.startsWith(MusicHub.EPISODE) == true
            CoroutineScope(Dispatchers.IO).launch {
                val picture = cover(context, meta, outside = episode)
                withContext(Dispatchers.Main) {
                    if (artworkKey == key) {
                        artwork = picture
                        current = current?.copy(artwork = picture)
                    }
                }
            }
        }
    }

    private fun lyric(cues: CueGroup): String? =
        cues.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null }

    /**
     * The song's cover, from its bytes or its address, at the size it is drawn; a podcast's episode's ([outside]) through
     * the pódcasts' own client (Guard.OutsideReads), as Música draws it: its artwork comes from wherever its feed says.
     */
    private suspend fun cover(context: Context, meta: MediaMetadata, outside: Boolean): ImageBitmap? {
        meta.artworkData?.let { bytes ->
            return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
        val uri = meta.artworkUri ?: return null
        val request = ImageRequest.Builder(context).data(uri.toString()).size(COVER_PX, COVER_PX)
            .apply { if (outside) fetcherFactory(VesperApp.of(context).outsideImages, coil3.Uri::class) }
            .build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
    }

    private const val COVER_PX = 560

    /** The shots' music: a song set by hand. */
    fun standIn(playing: Playing?) {
        current = playing
    }
}

/**
 * Sonando ahora: while music plays in Vesper, its cover large beside the song, who sings it and the lyrics' current line in
 * the brand's face, over a soft wash of the cover's own colours (the cover drawn tiny and stretched: no blur is worked
 * out). Skipped when nothing plays; it gives way as soon as the music stops.
 */
class NowPlayingScene : DreamScene {
    override val kind = Scene.NOW_PLAYING

    override fun ready() = NowPlaying.playing

    @Composable
    override fun Content(stage: SceneStage) {
        LaunchedEffect(Unit) {
            stage.ready()
            // A pause of more than 20 s, or the end: the next scene
            while (true) {
                snapshotFlow { NowPlaying.playing }.first { !it }
                if (withTimeoutOrNull(20_000L) { snapshotFlow { NowPlaying.playing }.first { it } } == null) break
            }
            stage.done()
        }
        NowPlayingContent(NowPlaying.current)
    }
}

@Composable
internal fun NowPlayingContent(playing: Playing?) {
    val words = remember { Animatable(1f) }
    var lyric by remember { mutableStateOf(playing?.lyric) }
    LaunchedEffect(playing?.lyric) {
        if (playing?.lyric == lyric) return@LaunchedEffect
        words.animateTo(0f, tween(200))
        lyric = playing?.lyric
        words.animateTo(1f, tween(260))
    }
    // The cover's colours, washed: the cover made 16 px wide and stretched over the screen, faint under a veil
    val wash = remember(playing?.artwork) {
        playing?.artwork?.let { cover ->
            runCatching { android.graphics.Bitmap.createScaledBitmap(cover.asAndroidBitmap(), 16, 16, true).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize().dreamGround()) {
        wash?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f }) }
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.horizontalGradient(0f to DreamColors.shade.copy(alpha = .62f), 1f to DreamColors.shade.copy(alpha = .86f)))
        })
        Box(Modifier.offset(150.dp, 260.dp).size(520.dp).clip(RoundedCornerShape(28.dp)).drawBehind { drawRect(DreamColors.plate) }) {
            playing?.artwork?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Column(Modifier.offset(760.dp, 300.dp).width(1040.dp)) {
            BasicText(stringResource(R.string.dream_scene_playing).uppercase() + " · " + stringResource(R.string.dream_playing_on).uppercase(),
                style = DreamStyles.eyebrow, maxLines = 1)
            BasicText(playing?.title.orEmpty(), style = DreamStyles.songTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 18.dp))
            playing?.artist?.let { BasicText(it, style = DreamStyles.songArtist, maxLines = 1, modifier = Modifier.padding(top = 8.dp)) }
            lyric?.let {
                BasicText(it, style = DreamStyles.lyric, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 54.dp).graphicsLayer { alpha = words.value })
            }
        }
        VideoWords(caption = null, eyebrow = null)
    }
}
