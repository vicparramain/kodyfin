package com.vesper.tv.dream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.Out
import com.vesper.tv.ui.look.Looks
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Look
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** A scene of the screensaver: whether it has what it shows now, and what it draws full screen. */
interface DreamScene {
    val kind: Scene

    /** Whether it can show now (a clip downloaded, photos in the folder, music playing): read off the main thread. */
    fun ready(): Boolean

    @Composable
    fun Content(stage: SceneStage)
}

/**
 * What the screensaver gives a scene on show: the one video, whether its sound may play, and two calls: [ready] as
 * its first picture is on screen (the crossfade into it starts then), [done] when it has nothing more to show (the
 * music stopped, its clips failed), so the next scene comes before its time.
 */
class SceneStage(val video: DreamVideo, val sound: Boolean, private val onReady: () -> Unit, private val onDone: () -> Unit) {
    fun ready() = onReady()

    fun done() = onDone()
}

/** The screensaver's scenes, each made once a dream, and which of them can show now. */
class DreamScenes(private val context: Context, val all: Map<Scene, DreamScene>) {
    /** The scenes Ajustes › Salvapantallas lets show that have what they show; read off the main thread. */
    fun shown(): Set<Scene> = all.filter { (kind, scene) ->
        DreamSettings.on(context, kind) && runCatching { scene.ready() }.onFailure { Out.failure("dream: ${kind.key} not ready", it) }
            .getOrDefault(false)
    }.keys

    operator fun get(kind: Scene): DreamScene? = all[kind]

    companion object {
        /** Every scene built so far, each with what it reads from the device. */
        fun of(context: Context): DreamScenes = DreamScenes(context, listOf<DreamScene>(
            SkyScene(context),
            LibraryScene(context),
            FireScene(context),
            AerialScene(context),
            NatureScene(context),
            PhotoScene(context),
            MosaicScene(context),
            ArtScene(context),
            AgendaScene(context),
            NowPlayingScene(),
        ).associateBy { it.kind })
    }
}

/** The screensaver's pace between scenes (opacity only, as Inicio's carousel). */
object DreamCross {
    const val MS = 600
    /** A scene not ready by then comes in anyway (its picture follows). */
    const val READY_WAIT_MS = 8_000L
    /** With nothing that can show, the next look comes after this. */
    const val EMPTY_WAIT_MS = 30_000L
}

private class Turn(val scene: DreamScene, val id: Int, video: DreamVideo, sound: Boolean) {
    val alpha = Animatable(0f)
    val ready = CompletableDeferred<Unit>()
    val done = CompletableDeferred<Unit>()
    val stage = SceneStage(video, sound, onReady = { ready.complete(Unit) }, onDone = { done.complete(Unit) })
}

/**
 * Vesper's screensaver (docs/redesign: Salvapantallas): the scene Ajustes chose, or its scenes in turns
 * ([SceneRotation]), each for the pace Ajustes chose, crossfading into the next in 600 ms. A scene comes in once its first picture is ready, over the one
 * before it; a video scene lies under the others, so the scene before it fades out over its video. After the hour
 * Ajustes chose, a veil dims everything (the night version) and the sound stops. Nothing here keeps the screen on:
 * the TV sleeps by its own energy settings, as it does with Google TV's ambient mode.
 */
@Composable
fun DreamScreen(video: DreamVideo? = null) {
    // The household's theme: the glass's tint under the clock and the captions
    val context = LocalContext.current
    Board(look = remember { Looks.load(context) }) { DreamStage(video) }
}

/** The screensaver inside a board already set (Ajustes' Ver ahora shows it over itself). */
@Composable
fun DreamStage(video: DreamVideo? = null) {
    val context = LocalContext.current
    val player = remember { video ?: ExoDreamVideo(context) }
    DisposableEffect(player) { onDispose { if (video == null) player.release() } }
    Box(Modifier.fillMaxSize().background(DreamColors.ground)) {
        player.Layers()
        Stage(context, player)
    }
}

@Composable
private fun Stage(context: Context, video: DreamVideo) {
    val scenes = remember { DreamScenes.of(context) }
    val turns = remember { mutableStateListOf<Turn>() }
    // The window's first second: a black cover over everything lifts, the video's surface included
    val cover = remember { Animatable(1f) }
    val veil = remember { Animatable(0f) }
    val now = LocalDreamNow.current

    DisposableEffect(Unit) { onDispose { NowPlaying.stop() } }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { WeatherKeeper.load(context) }
        NowPlaying.start(context, this)
        val prefs = context.getSharedPreferences("dream", Context.MODE_PRIVATE)
        val start = prefs.getInt("scene_start", 0)
        prefs.edit().putInt("scene_start", start + 1).apply()
        var last: Scene? = null
        var position: Scene? = null
        var onShow: Turn? = null
        var made = 0
        var passed = 0
        // The scene chosen could not show after all (no network for its clips, none that plays): Cielo Vesper this time
        var fallback = false
        while (true) {
            val chosen = if (fallback) Scene.SKY else DreamSettings.chosen(context)
            // The first turn needs no file read when Sonando ahora or Cielo Vesper opens it: the screensaver shows at once,
            // the other scenes' readiness (Tu biblioteca may ask Mi lista, 5 s at most) looked at while it shows
            val quick = if (last != null) emptySet() else setOfNotNull(
                Scene.NOW_PLAYING.takeIf { NowPlaying.playing && DreamSettings.on(context, it) },
                Scene.SKY.takeIf { scenes[it] != null && (chosen == null || chosen == Scene.SKY) })
            val shown = quick.ifEmpty { withContext(Dispatchers.IO) { scenes.shown() } }
            val pick = if (last == null) SceneRotation.first(shown, start, chosen)
                else SceneRotation.next(shown, last, position, chosen)
            // With nothing switched on that can show, Cielo Vesper: it needs nothing
            val scene = (pick?.scene ?: Scene.SKY).let { scenes[it] }
            if (scene == null) {
                delay(DreamCross.EMPTY_WAIT_MS)
                continue
            }
            position = pick?.position ?: position
            last = scene.kind
            val pace = DreamPace.sceneMs(DreamSettings.everyMinutes(context))
            val showing = onShow
            if (showing != null && showing.scene.kind == scene.kind && !showing.done.isCompleted) {
                // The same scene again, the only one that can show: it stays
                withTimeoutOrNull(pace) { showing.done.await() }
                continue
            }
            // The scenes' sound when Ajustes lets it: never at night, nor over the household's music
            val sound = DreamSettings.sound(context) && !NightHours.night(localNow(now), DreamSettings.nightFrom(context)) &&
                !NowPlaying.playing
            val turn = Turn(scene, made++, video, sound)
            // A video scene lies under the others: the scene before it fades out over its video
            if (scene.kind.video) turns.add(0, turn) else turns.add(turn)
            withTimeoutOrNull(DreamCross.READY_WAIT_MS) {
                while (!turn.ready.isCompleted && !turn.done.isCompleted) delay(50)
            }
            if (turn.done.isCompleted && !turn.ready.isCompleted) {
                // Nothing to show after all (its clips failed, the music stopped): passed over, unseen
                turns.remove(turn)
                if (chosen != null && scene.kind == chosen) fallback = true
                if (++passed >= SceneRotation.CYCLE.size) {
                    passed = 0
                    delay(DreamCross.EMPTY_WAIT_MS)
                }
                continue
            }
            passed = 0
            if (showing == null) {
                turn.alpha.snapTo(1f)
                launch { cover.animateTo(0f, tween(DreamTiming.OPEN_MS, easing = LinearEasing)) }
            } else {
                val fade = tween<Float>(DreamCross.MS, easing = LinearEasing)
                if (scene.kind.video) launch { showing.alpha.animateTo(0f, fade) }
                turn.alpha.animateTo(1f, fade)
                turns.remove(showing)
                if (showing.scene.kind.video && !scene.kind.video) video.stop()
            }
            onShow = turn
            Out.i("dream: scene ${scene.kind.key}")
            withTimeoutOrNull(pace) { turn.done.await() }
        }
    }
    // The night version: the veil follows the hour (looked at each minute), fading in 3 s
    LaunchedEffect(Unit) {
        while (true) {
            val night = NightHours.night(localNow(now), DreamSettings.nightFrom(context))
            val target = if (night) 1f - NightHours.DIM else 0f
            if (veil.targetValue != target) veil.animateTo(target, tween(3000, easing = LinearEasing))
            delay(60_000L)
        }
    }

    for (turn in turns) {
        key(turn.id) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = turn.alpha.value }) { turn.scene.Content(turn.stage) }
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = veil.value }.background(DreamColors.night))
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }.background(DreamColors.ground))
}

private fun localNow(now: () -> Long): java.time.LocalTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(now()), ZoneId.systemDefault()).toLocalTime()
