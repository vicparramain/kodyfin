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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * A video scene's clips one after another, from where the last turn left them ([next]), each for [dwellMs] (looping
 * softly when shorter; a film from a point of its own, [filmStart]) with its sound when the stage lets it, and the words
 * over it through [words] (null: fade them out, a clip coming). The scene shows from its first clip's first frame;
 * it is done when none can play. Clips not downloaded yet play from their addresses ([ClipStore.playable]).
 */
private suspend fun playClips(context: Context, kind: Scene, stage: SceneStage, next: () -> Int, dwellMs: (Clip) -> Long,
                              words: suspend (Clip?, Boolean) -> Unit = { _, _ -> }) {
    val clips = withContext(Dispatchers.IO) { ClipStore.playable(context, kind) }
    if (clips.isEmpty()) return stage.done()
    var first = true
    var misses = 0
    while (true) {
        val clip = clips[next().mod(clips.size)]
        if (!first) words(null, false)
        val film = isFilm(clip)
        if (!stage.video.show(clip, loop = !film, startMs = if (film) filmStart(clip) else 0L)) {
            if (++misses >= clips.size) return stage.done()
            continue
        }
        misses = 0
        stage.video.sound(if (stage.sound) ClipStore.soundFile(context, clip) else null)
        if (first) stage.ready()
        words(clip, first)
        first = false
        // Its time, or less when it stopped (a film's network gone, a clip that failed): the next one then
        val mark = stage.video.ended.value
        withTimeoutOrNull(dwellMs(clip)) { stage.video.ended.first { it != mark } }
    }
}

/** A film (NASA's Earth in 4K): a long stretch of footage, shown a part at a time from a point of its own. */
private fun isFilm(clip: Clip) = clip.stream && clip.to - clip.from > FILM_PART_MS / 1000.0

/** How long a film shows before the next clip: a few minutes of the Earth turning under the station. */
private const val FILM_PART_MS = 4 * 60_000L

/** Where a film starts this time: anywhere in its footage that leaves a whole part after it. */
private fun filmStart(clip: Clip): Long {
    val last = (clip.to - FILM_PART_MS / 1000.0).coerceAtLeast(clip.from)
    return ((clip.from + Random.nextDouble() * (last - clip.from)) * 1000).toLong()
}

/**
 * Chimenea (as Fire TV's): a 4K fire on a soft loop (its seam covered by a still that fades into the clip's start), the
 * next fire after ten minutes, its crackle when Ajustes lets it (off until chosen), and a discreet clock.
 */
class FireScene(private val context: Context) : DreamScene {
    override val kind = Scene.FIRE

    override fun ready() = ClipStore.playable(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        LaunchedEffect(Unit) { playClips(context, kind, stage, next = { turns++ }, dwellMs = { FIRE_MS }) }
        VideoWords(caption = null, eyebrow = null)
    }

    private companion object {
        var turns = 0
        const val FIRE_MS = 10 * 60_000L
    }
}

/**
 * Vistas aéreas (as Apple's aerials, with footage whose licence allows it): the Earth from the International Space
 * Station (NASA's 50-minute film in 4K, a few minutes from a point of its own each time, and two shorter clips), cities,
 * coasts and mountains from above, one after another (a place at least 20 s, looping softly if shorter, a minute at
 * most), each with a short caption. Muted.
 */
class AerialScene(private val context: Context) : DreamScene {
    override val kind = Scene.AERIAL

    override fun ready() = ClipStore.playable(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        var caption by remember { mutableStateOf<Clip?>(null) }
        val words = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            stage.video.sound(null)
            playClips(context, kind, stage, next = { next++ }, dwellMs = ::dwellMs) { clip, first ->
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
        VideoWords(caption = caption?.caption(spanish), eyebrow = stringResource(R.string.dream_scene_aerial),
            alpha = { words.value })
    }

    private companion object {
        var next = 0

        /** A film shows a part of its footage; a place at least 20 s (looping when shorter) and a minute at most. */
        fun dwellMs(clip: Clip): Long = if (isFilm(clip)) FILM_PART_MS else (clip.seconds.coerceIn(20.0, 60.0) * 1000).toLong()
    }
}

/**
 * Naturaleza tranquila: rain on a window, waves, a forest, an aquarium, one after another every three minutes, each
 * looping softly, with its own sound when Ajustes lets it (off until chosen), its name small and a discreet clock.
 */
class NatureScene(private val context: Context) : DreamScene {
    override val kind = Scene.NATURE

    override fun ready() = ClipStore.playable(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        var caption by remember { mutableStateOf<Clip?>(null) }
        val words = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            playClips(context, kind, stage, next = { turns++ }, dwellMs = { NATURE_MS }) { clip, first ->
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
        var turns = 0
        const val NATURE_MS = 3 * 60_000L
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
    Column(Modifier.align(Alignment.BottomStart).padding(start = 120.dp, bottom = 110.dp).width(1100.dp)
        .graphicsLayer { this.alpha = alpha() }) {
        eyebrow?.let { BasicText(it.uppercase(locale), style = DreamStyles.eyebrow, maxLines = 1) }
        BasicText(text, style = DreamStyles.caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (eyebrow != null) 10.dp else 0.dp))
    }
}

/** A dark ground for scenes that draw over nothing else. */
internal fun Modifier.dreamGround() = background(DreamColors.ground)
