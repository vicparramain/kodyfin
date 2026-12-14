package com.vesper.tv.ui

import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.vesper.tv.music.MusicHub
import com.vesper.tv.player.PlayerTime
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vesper.tv.ui.look.bumps

/** One press of Left or Right on Sonando ahora's bar: 10 s, the presses adding up, a held key too (the video player's). */
internal const val MUSIC_STEP_MS = 10_000L
/** The knob runs ahead while the keys come; the music goes there this long after the last one (the video player's). */
private const val MUSIC_SETTLE_MS = 650L
/** How often the bar and the times read where the music is. */
private const val MUSIC_READ_MS = 250L
/** Sonando ahora's round buttons (RoundAction's side), and the room between two where they do not fill the bar. */
internal const val MUSIC_ROUND = 68
internal const val MUSIC_ROUND_GAP = 40
/** The bar's track (its height in the column, the knob drawn over it), and the knob's radius while the bar has the focus. */
private const val TRACK = 10
private const val KNOB = 14
private const val KNOB_MS = 220

/**
 * Where the music is (a song's, an episode's), read four times a second, and where Left and Right on the bar have taken
 * the knob ahead of it ([target]): the presses add up while they come, and the music goes there [MUSIC_SETTLE_MS] after
 * the last, as the video player's bar does. [playing], [length] and [seek] are MusicHub's (tests give their own).
 */
@Stable
internal class MusicTime(
    private val scope: CoroutineScope,
    private val playing: () -> Long = MusicHub::position,
    private val length: () -> Long = MusicHub::duration,
    private val seek: (Long) -> Unit = MusicHub::seekTo,
) {
    var position by mutableLongStateOf(playing())
        private set
    var duration by mutableLongStateOf(length())
        private set
    /** Where the knob is while steps add up, ahead of the music; null while it follows the music. */
    var target by mutableStateOf<Long?>(null)
        private set
    private var settle: Job? = null

    /** What the bar and the time under it show: the knob's place while it runs ahead, else the music's. */
    val shown: Long get() = target ?: position

    fun read() {
        position = playing()
        duration = length()
    }

    /** The knob [by] ms on (back where negative), from where it is; the music follows once the keys stop. */
    fun step(by: Long) {
        read()
        if (duration <= 0) return
        target = ((target ?: position) + by).coerceIn(0L, (duration - 1_000L).coerceAtLeast(0L))
        settle?.cancel()
        settle = scope.launch {
            delay(MUSIC_SETTLE_MS)
            commit()
        }
    }

    /** The music goes where the knob is (the keys stopped, OK on the bar, or the focus left it). */
    fun commit() {
        settle?.cancel()
        settle = null
        val to = target ?: return
        target = null
        seek(to)
        position = to
    }
}

/** Sonando ahora's [MusicTime], reading the music while the screen shows. */
@Composable
internal fun rememberMusicTime(): MusicTime {
    val scope = rememberCoroutineScope()
    val time = remember(scope) { MusicTime(scope) }
    LaunchedEffect(time) {
        while (true) {
            time.read()
            delay(MUSIC_READ_MS)
        }
    }
    return time
}

/**
 * Sonando ahora's bar (a song's, an episode's), which the remote moves along as the video player's (the household, 10
 * December 2026: «la barra de progreso de reproducción de música no es navegable»): the track and what has played in the
 * accent, as before; focused, its knob comes; Left and Right take it [MUSIC_STEP_MS] back or on ([MusicTime.step]), and
 * never leave it; OK pauses and plays, as on the video player's bar. Up goes to [up] (the names over it, where one opens a
 * page), Down to [down] (Pausa): left to Compose's search, the bar's middle found the round button under it, not Pausa.
 * The knob is drawn over the track's 10 px, past its box, so nothing moves as it comes.
 */
@Composable
internal fun MusicBar(time: MusicTime, bar: FocusRequester, up: FocusRequester?, down: FocusRequester, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val knob by animateFloatAsState(if (focused) 1f else 0f, tween(KNOB_MS), label = "music knob")
    val knobPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cinema.text.toArgb() } }
    Box(modifier
        .fillMaxWidth()
        .height(TRACK.dp)
        .focusRequester(bar)
        .bumps()
        .onFocusChanged {
            focused = it.isFocused
            // A knob left ahead as the focus goes: the music goes there at once
            if (!it.isFocused) time.commit()
        }
        .focusProperties {
            this.up = up ?: FocusRequester.Default
            this.down = down
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        }
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> {
                    time.step(-MUSIC_STEP_MS)
                    true
                }
                Key.DirectionRight -> {
                    time.step(MUSIC_STEP_MS)
                    true
                }
                else -> false
            }
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
            time.commit()
            MusicHub.toggle()
        }
        .drawBehind {
            val unit = 1.dp.toPx()
            val corner = CornerRadius(size.height / 2)
            drawRoundRect(Look.Player.track, cornerRadius = corner)
            val fraction = if (time.duration > 0) (time.shown.toFloat() / time.duration).coerceIn(0f, 1f) else 0f
            if (fraction > 0f) drawRoundRect(look.accent, size = Size(size.width * fraction, size.height), cornerRadius = corner)
            if (knob > .01f) {
                knobPaint.setShadowLayer(5 * unit, 0f, 2 * unit, Look.Player.knobShadow.toArgb())
                val center = Offset(size.width * fraction, size.height / 2)
                drawIntoCanvas { it.nativeCanvas.drawCircle(center.x, center.y, KNOB * unit * knob, knobPaint) }
            }
        })
}

/** The times under the bar: where the knob is (the music's place, or where Left and Right took it) and the length. */
@Composable
internal fun MusicTimes(time: MusicTime) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(PlayerTime.of(time.shown), style = TIMES, maxLines = 1)
        BasicText(PlayerTime.of(time.duration), style = TIMES, maxLines = 1)
    }
}

/** The times at 20, their figures as wide as each other, over the light's shadow. */
private val TIMES = manrope(20, 600, Cinema.text.copy(alpha = .8f), tabular = true).copy(shadow = Cinema.shadow)
