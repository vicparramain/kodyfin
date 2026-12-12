package com.vesper.tv.dream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.vesper.tv.ui.look.glass
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A video scene's clips one after another, from the one after the clip its last start showed ([ClipTurns]), each for
 * [dwellMs] (looping softly when shorter) with its sound when the stage lets it, and the words over it through [words]
 * (null: fade them out, a clip coming). The scene shows from its first clip's first frame; it is done when none can play.
 * Clips not downloaded yet play from their addresses ([ClipStore.playable]), their sounds too ([ClipStore.soundOf]).
 */
private suspend fun playClips(context: Context, kind: Scene, stage: SceneStage, dwellMs: Long,
                              words: suspend (Clip?, Boolean) -> Unit = { _, _ -> }) {
    val clips = withContext(Dispatchers.IO) { ClipStore.playable(context, kind) }
    if (clips.isEmpty()) return stage.done()
    var first = true
    var misses = 0
    while (true) {
        val clip = clips[ClipTurns.next(context, kind).mod(clips.size)]
        if (!first) words(null, false)
        if (!stage.video.show(clip, loop = true)) {
            if (++misses >= clips.size) return stage.done()
            continue
        }
        misses = 0
        stage.video.sound(if (stage.sound) withContext(Dispatchers.IO) { ClipStore.soundOf(context, clip) } else null)
        if (first) stage.ready()
        words(clip, first)
        first = false
        // Its time, or less when it stopped (a clip that failed): the next one then
        val mark = stage.video.ended.value
        withTimeoutOrNull(dwellMs) { stage.video.ended.first { it != mark } }
    }
}

/**
 * Where each video scene's clips stand, kept on the device: a start goes on from the clip after the last one shown,
 * so the household sees them all, not the first one again each time (12 December 2026: «solo está el de la lluvia»).
 */
internal object ClipTurns {
    fun next(context: Context, scene: Scene): Int {
        val prefs = context.getSharedPreferences("dream", Context.MODE_PRIVATE)
        val key = "turn_" + scene.key
        val turn = prefs.getInt(key, 0)
        prefs.edit().putInt(key, turn + 1).apply()
        return turn
    }
}

/**
 * Chimenea (as Fire TV's): a 4K fire on a soft loop (its seam covered by a still that fades into the clip's start), the
 * next fire after ten minutes, its crackle when Ajustes lets it (on until switched off), and a discreet clock.
 */
class FireScene(private val context: Context) : DreamScene {
    override val kind = Scene.FIRE

    override fun ready() = ClipStore.playable(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        LaunchedEffect(Unit) { playClips(context, kind, stage, dwellMs = FIRE_MS) }
        VideoWords(caption = null, eyebrow = null)
    }

    private companion object {
        const val FIRE_MS = 10 * 60_000L
    }
}

/**
 * Vistas aéreas as Apple TV shows them: Apple's own aerial videos, from Apple's server (the household's choice of 12
 * December 2026, [AppleAerials]), in 4K, each whole from its start, in a shuffled round kept on the device so each start
 * goes on with the next one. Under it, the category's name and the place on show, changing with the video's points of
 * interest as it plays. Muted, as Apple's are.
 */
class AerialScene(private val context: Context) : DreamScene {
    override val kind = Scene.AERIAL

    /** Apple's videos play from Apple's server alone: online, with a list kept or to read now. */
    override fun ready() = ClipStore.online(context)

    @Composable
    override fun Content(stage: SceneStage) {
        var eyebrow by remember { mutableStateOf<String?>(null) }
        var caption by remember { mutableStateOf<String?>(null) }
        val words = remember { Animatable(0f) }
        val spanish = LocalConfiguration.current.locales[0].language == "es"
        LaunchedEffect(Unit) {
            stage.video.sound(null)
            val catalog = withContext(Dispatchers.IO) { AppleAerials.catalog(context, VesperApp.of(context).http) }
            val broken = withContext(Dispatchers.IO) { ClipStore.broken(context) }
            val aerials = catalog?.aerials?.filter { it.clipId !in broken }.orEmpty()
            if (catalog == null || aerials.isEmpty()) return@LaunchedEffect stage.done()
            val fourK = ClipStore.decodable(AppleAerials.clip(aerials.first(), fourK = true))
            var first = true
            var misses = 0
            while (true) {
                val aerial = withContext(Dispatchers.IO) { AppleAerials.next(context, aerials) }
                if (!first) words.animateTo(0f, tween(DreamCross.MS))
                if (!stage.video.show(AppleAerials.clip(aerial, fourK), loop = false)) {
                    if (++misses >= MISSES) return@LaunchedEffect stage.done()
                    continue
                }
                misses = 0
                if (first) stage.ready()
                eyebrow = catalog.category(aerial.category, spanish)
                // Its points of interest as it plays, until it ends (or stalls past the longest of Apple's videos)
                val mark = stage.video.ended.value
                var shown: AppleAerials.Poi? = null
                withTimeoutOrNull(LONGEST_MS) {
                    while (stage.video.ended.value == mark) {
                        val poi = aerial.at(stage.video.positionMs())
                        if (poi != shown) {
                            if (shown != null) words.animateTo(0f, tween(DreamCross.MS))
                            caption = poi?.text(spanish)
                            shown = poi
                            if (first) words.snapTo(1f) else words.animateTo(1f, tween(DreamCross.MS))
                            first = false
                        }
                        delay(POLL_MS)
                    }
                }
            }
        }
        VideoWords(caption = caption, eyebrow = eyebrow ?: stringResource(R.string.dream_scene_aerial), alpha = { words.value })
    }

    private companion object {
        /** Videos that would not start in a row before the scene gives way (the network gone, Apple's server away). */
        const val MISSES = 3
        /** Apple's longest video is under 14 minutes. */
        const val LONGEST_MS = 20 * 60_000L
        const val POLL_MS = 500L
    }
}

/**
 * Naturaleza tranquila: rain on a window, waves, a forest, an aquarium, snow, a waterfall, a river..., one after another
 * every two minutes, each looping softly, with its own sound when Ajustes lets it (on until switched off), its name small
 * and a discreet clock.
 */
class NatureScene(private val context: Context) : DreamScene {
    override val kind = Scene.NATURE

    override fun ready() = ClipStore.playable(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        var caption by remember { mutableStateOf<Clip?>(null) }
        val words = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            playClips(context, kind, stage, dwellMs = NATURE_MS) { clip, first ->
                when {
                    clip == null -> words.animateTo(0f, tween(DreamCross.MS))
                    first -> {
                        caption = clip
                        words.snapTo(1f)
                    }
                    else -> {
                        caption = clip
                        words.animateTo(1f, tween(DreamCross.MS))
                    }
                }
            }
        }
        val spanish = LocalConfiguration.current.locales[0].language == "es"
        VideoWords(caption = caption?.caption(spanish), eyebrow = stringResource(R.string.dream_scene_nature),
            alpha = { words.value })
    }

    private companion object {
        const val NATURE_MS = 2 * 60_000L
    }
}

/**
 * What a video scene draws over its video: a soft shade from the top right corner under a discreet clock, and, for a
 * caption, a shade from the bottom under its eyebrow and its words, bottom left.
 */
@Composable
internal fun VideoWords(caption: String?, eyebrow: String?, alpha: () -> Float = { 1f }) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().drawBehind {
            val shade = DreamColors.shade
            val corner = Offset(size.width, 0f)
            val radius = 1200.dp.toPx()
            scale(scaleX = 1f, scaleY = 520f / 1200f, pivot = corner) {
                drawCircle(Brush.radialGradient(0f to shade.copy(alpha = .46f), .5f to shade.copy(alpha = .22f),
                    1f to shade.copy(alpha = 0f), center = corner, radius = radius), radius = radius, center = corner)
            }
            if (caption != null) {
                drawRect(Brush.verticalGradient(.62f to shade.copy(alpha = 0f), 1f to shade.copy(alpha = .62f)))
            }
        })
        val now = minute()
        GuardedClock(Alignment.TopEnd, Modifier.padding(top = 72.dp, end = 110.dp)) { SmallClock(now) }
        if (caption != null) Caption(caption, eyebrow, alpha)
    }
}

/** A place or a work's name bottom left, its eyebrow over it. */
@Composable
internal fun BoxScope.Caption(text: String, eyebrow: String?, alpha: () -> Float = { 1f }) {
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.align(Alignment.BottomStart).padding(start = 120.dp, bottom = 110.dp).widthIn(max = 1100.dp)
        .graphicsLayer { this.alpha = alpha() }.glass(GLASS_RADIUS.dp).padding(horizontal = 32.dp, vertical = 22.dp)) {
        eyebrow?.let { BasicText(it.uppercase(locale), style = DreamStyles.eyebrow, maxLines = 1) }
        BasicText(text, style = DreamStyles.caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (eyebrow != null) 10.dp else 0.dp))
    }
}

/** A dark ground for scenes that draw over nothing else. */
internal fun Modifier.dreamGround() = background(DreamColors.ground)
