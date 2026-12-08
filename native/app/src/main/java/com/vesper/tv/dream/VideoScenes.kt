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
import kotlinx.coroutines.delay

/**
 * Chimenea (as Fire TV's): a 4K fire on a soft loop for the scene's whole turn (its seam covered by a still that fades
 * into the clip's start), its crackle when Ajustes lets it (off until chosen), and a discreet clock. Each turn takes the
 * next fire kept on the device.
 */
class FireScene(private val context: Context) : DreamScene {
    override val kind = Scene.FIRE

    override fun ready() = ClipStore.ready(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        val clip = remember { ClipStore.ready(context, kind).let { it.getOrNull(turns++ % it.size.coerceAtLeast(1)) } }
        LaunchedEffect(clip) {
            clip ?: return@LaunchedEffect stage.done()
            if (!stage.video.show(ClipStore.file(context, clip), loop = true)) return@LaunchedEffect stage.done()
            stage.video.sound(if (stage.sound) ClipStore.soundFile(context, clip) else null)
            stage.ready()
        }
        VideoWords(caption = null, eyebrow = null)
    }

    private companion object {
        var turns = 0
    }
}

/**
 * Vistas aéreas (as Apple's aerials, with footage whose licence allows it): cities, coasts and mountains from above
 * and the Earth from the International Space Station, one clip after another (each at least 20 s, looping softly if
 * shorter, a minute at most), each with a short caption of the place. Muted.
 */
class AerialScene(private val context: Context) : DreamScene {
    override val kind = Scene.AERIAL

    override fun ready() = ClipStore.ready(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        val clips = remember { ClipStore.ready(context, kind) }
        var caption by remember { mutableStateOf<Clip?>(null) }
        val words = remember { Animatable(0f) }
        LaunchedEffect(clips) {
            if (clips.isEmpty()) return@LaunchedEffect stage.done()
            stage.video.sound(null)
            var first = true
            var misses = 0
            while (true) {
                val clip = clips[next++ % clips.size]
                if (!first) words.animateTo(0f, tween(DreamCross.MS))
                if (!stage.video.show(ClipStore.file(context, clip), loop = true)) {
                    if (++misses >= clips.size) return@LaunchedEffect stage.done()
                    continue
                }
                misses = 0
                caption = clip
                if (first) {
                    first = false
                    stage.ready()
                    words.snapTo(1f)
                } else {
                    words.animateTo(1f, tween(DreamCross.MS))
                }
                delay(dwellMs(clip))
            }
        }
        val spanish = LocalConfiguration.current.locales[0].language == "es"
        VideoWords(caption = caption?.caption(spanish), eyebrow = stringResource(R.string.dream_scene_aerial),
            alpha = { words.value })
    }

    private companion object {
        var next = 0

        /** A clip shows at least 20 s (looping when shorter) and a minute at most. */
        fun dwellMs(clip: Clip): Long = (clip.seconds.coerceIn(20.0, 60.0) * 1000).toLong()
    }
}

/**
 * Naturaleza tranquila: rain on a window, waves, a forest, an aquarium, one a turn in that order, looping softly, with
 * its own sound when Ajustes lets it (off until chosen), its name small and a discreet clock.
 */
class NatureScene(private val context: Context) : DreamScene {
    override val kind = Scene.NATURE

    override fun ready() = ClipStore.ready(context, kind).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        val clip = remember { ClipStore.ready(context, kind).let { it.getOrNull(turns++ % it.size.coerceAtLeast(1)) } }
        LaunchedEffect(clip) {
            clip ?: return@LaunchedEffect stage.done()
            if (!stage.video.show(ClipStore.file(context, clip), loop = true)) return@LaunchedEffect stage.done()
            stage.video.sound(if (stage.sound) ClipStore.soundFile(context, clip) else null)
            stage.ready()
        }
        val spanish = LocalConfiguration.current.locales[0].language == "es"
        VideoWords(caption = clip?.caption(spanish), eyebrow = stringResource(R.string.dream_scene_nature))
    }

    private companion object {
        var turns = 0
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
