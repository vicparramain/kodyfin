package com.vesper.tv.ui.look

import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.Tuning
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.Random
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Vesper Home's atmosphere (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home
 * contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): AtmosphereView's particles, their Pace and its frame
 * loop, HomeActivity's updateAtmospherePause and the dock's snow, written again here for Compose.
 */

/**
 * Vesper Home's atmosphere (Ajustes › Pantalla y aspecto: [Atmosphere]): rain, snow, a storm, embers, a cinema's dust,
 * leaves, sparks or blossom over the artwork. It goes right after the artwork and its fades, before the words: on Inicio
 * under the spotlight, the dock and the shelves (Inicio en reposo may put it in the same place).
 *
 * As light as Vesper Home's on a low-memory TV: at most 84 of Canvas's plain shapes (circles, lines, ovals), no blur and
 * no layer of pixels, about 30 times a second, the particles moved by the time that really passed. Less often while the
 * screen moves: about 15 times a second for a moment after each key (the shelves' glide, the dock, the rows) and after
 * [stir] changes (Inicio's spotlight changing title: its picture's fade and its words'). Lighter still when frames come
 * late ([AtmospherePace]). It fades out, never freezing mid-air, while [hidden] (a card's menu over it) or while Vesper is
 * not in front (Panel rápido over it), and fades in again after; under a page or the player ([LocalCovered]), or with
 * Vesper in the background, it stops at once.
 */
@Composable
fun AtmosphereLayer(hidden: Boolean = false, stir: Any? = null) {
    if (!Tuning.on("atmosphere")) return
    val context = LocalContext.current
    val covered = LocalCovered.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Day and night, and a special day, read again each minute
    val minute by produceState(System.currentTimeMillis() / MINUTE_MS) {
        while (true) {
            delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS + 50L)
            value = System.currentTimeMillis() / MINUTE_MS
        }
    }
    // Android's animations, read again each time the screen shows
    val system = remember(covered) { Atmosphere.systemAnimations(context) }
    val mode = Atmosphere.mode(context)
    val standIn = Atmosphere.standIn
    val effect = when {
        standIn != null -> standIn
        Motion.less || !system -> AtmosphereEffect.NONE
        else -> {
            val now = minute * MINUTE_MS / 1000
            // The sky the clock shows: a forecast at most 90 minutes old, for the place in use (never logged)
            Atmosphere.effect(mode, Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, now), now, LocalDate.now())
        }
    }
    SideEffect { Atmosphere.drawn = effect }
    LaunchedEffect(effect) {
        if (standIn == null) Out.i("atmosphere: ${effect.name.lowercase()} (${mode.name.lowercase()})")
    }
    val running = !covered && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val shown = !hidden && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    // Its own layer: each frame records its shapes again, and nothing else of the screen
    Spacer(Modifier.fillMaxSize().graphicsLayer().then(
        AtmosphereElement(effect, running, shown, stir, if (standIn != null) Atmosphere.standInSeed else null)))
}

/**
 * Vesper Home's dock under snow (HomeActivity's dockSnow): a frost over the top of the glass, fading out 36 px down, while
 * Inicio's atmosphere snows ([Atmosphere.drawn]). [radius] the glass's corners.
 */
fun Modifier.snowRim(radius: Dp): Modifier = drawWithCache {
    val inset = maxOf(1f, 1.4.dp.toPx())
    val brush = Brush.verticalGradient(0f to Color(0x40EEF6FF), .36f to Color(0x1ADCEEFF), .72f to Color(0x05DCEEFF),
        1f to Color(0x00DCEEFF), startY = inset, endY = inset + SNOW_FROST.dp.toPx())
    val corner = CornerRadius((radius.toPx() - inset).coerceAtLeast(0f))
    onDrawWithContent {
        drawContent()
        if (Atmosphere.drawn == AtmosphereEffect.SNOW) {
            drawRoundRect(brush, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), corner)
        }
    }
}

/** The frost's depth on the dock under snow: Vesper Home's 18 dp. */
private const val SNOW_FROST = 36

private const val MINUTE_MS = 60_000L
/** After a key, this long at the resting pace (Vesper Home's REST_MS): the rows scroll, the dock moves. */
private const val KEY_REST_MS = 450L
/** After the spotlight changes title, or the screen shows again: its picture's load and fade (300 ms), its words' (350). */
private const val STIR_REST_MS = 900L
/** Vesper Home's fades: in as the screen shows (700 ms), out under a sheet (280). */
private const val FADE_IN_MS = 700f
private const val FADE_OUT_MS = 280f
/** A frame longer than this fades no further than this: the first after a long stall jumps nowhere. */
private const val FADE_STEP_MOST_MS = 100f

private class Unset

/** [AtmosphereLayer]'s node; [still] the shots' seed (a still frame, no motion), null on the TV. */
private data class AtmosphereElement(val effect: AtmosphereEffect, val running: Boolean, val shown: Boolean, val stir: Any?,
                                     val still: Long?) : ModifierNodeElement<AtmosphereNode>() {
    override fun create() = AtmosphereNode().also { it.set(effect, running, shown, stir, still) }

    override fun update(node: AtmosphereNode) {
        node.set(effect, running, shown, stir, still)
    }
}

/**
 * The atmosphere's particles on the screen, as AtmosphereView: Choreographer's frame callback while they show, each
 * refresh asking [AtmospherePace] whether to draw; when it does, the particles move by the time passed and its draw is
 * done again ([invalidateDraw]: its own layer's alone). Nothing is made each frame. A new effect comes in after the last
 * one has faded out; a menu or Panel rápido over it fades it out and its loop stops; a page or the background stops it at
 * once.
 */
private class AtmosphereNode : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode, CompositionLocalConsumerModifierNode {
    private val field = AtmosphereField()
    private val pace = AtmospherePace()
    private var wanted = AtmosphereEffect.NONE
    private var running = false
    private var shown = false
    private var still: Long? = null
    private var stir: Any? = Unset()
    /** How much of the particles shows: 0 to 1, drawn eased. */
    private var fade = 0f
    private var looping = false
    private var lastFrameNs = 0L
    private var restUntilMs = 0L
    private var width = 0
    private var height = 0
    private val frame = Choreographer.FrameCallback { now -> onFrame(now) }

    override val shouldAutoInvalidate: Boolean get() = false

    fun set(effect: AtmosphereEffect, running: Boolean, shown: Boolean, stir: Any?, still: Long?) {
        if (stir != this.stir) {
            this.stir = stir
            rest(STIR_REST_MS)
        }
        // Back on screen: what it shows again is drawn first
        if (running && !this.running) rest(STIR_REST_MS)
        wanted = effect
        this.running = running
        this.shown = shown
        this.still = still
        if (isAttached) refresh()
    }

    override fun onAttach() = refresh()

    override fun onDetach() = stop()

    override fun onRemeasured(size: IntSize) {
        if (size.width == width && size.height == height) return
        width = size.width
        height = size.height
        // Vesper Home's onSizeChanged: the same effect again over the new size
        if (field.effect != AtmosphereEffect.NONE) field.seed(field.effect, width, height, still ?: System.nanoTime(), SystemClock.uptimeMillis())
        refresh()
    }

    /** What it does now: nothing out of sight, a still frame for the shots, else its loop while there is anything to show. */
    private fun refresh() {
        if (!running) {
            stop()
            if (fade > 0f) {
                fade = 0f
                invalidateDraw()
            }
            return
        }
        if (width == 0) return
        val seed = still
        if (seed != null) {
            stop()
            if (field.effect != wanted || field.seedUsed != seed) field.seed(wanted, width, height, seed, SystemClock.uptimeMillis())
            fade = if (shown && wanted != AtmosphereEffect.NONE) 1f else 0f
            invalidateDraw()
            return
        }
        if (fade <= 0f && field.effect != wanted) newEffect()
        if (target() > 0f || fade > 0f) start() else stop()
    }

    /** The effect wanted now, from fresh particles (Vesper Home's setEffect), while the last one is out of sight. */
    private fun newEffect() {
        field.seed(wanted, width, height, System.nanoTime(), SystemClock.uptimeMillis())
        pace.reset(AtmospherePace.HALF)
    }

    private fun target(): Float = if (shown && wanted != AtmosphereEffect.NONE && field.effect == wanted) 1f else 0f

    private fun rest(ms: Long) {
        restUntilMs = maxOf(restUntilMs, SystemClock.uptimeMillis() + ms)
    }

    private fun start() {
        if (looping) return
        looping = true
        lastFrameNs = 0L
        // The TV may have changed its rate (to a film's and back) since the last time
        val hz = runCatching { currentValueOf(LocalView).display?.refreshRate ?: 0f }.getOrDefault(0f)
        if (hz > 10f) pace.periodNs = (1_000_000_000.0 / hz).toLong()
        pace.reset(AtmospherePace.HALF)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stop() {
        if (!looping) return
        looping = false
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    /** A refresh of the screen at [now] (AtmosphereView's doFrame). */
    private fun onFrame(now: Long) {
        if (!looping) return
        Choreographer.getInstance().postFrameCallback(frame)
        val uptime = SystemClock.uptimeMillis()
        val resting = uptime < restUntilMs || uptime - Quiet.lastKeyAt < KEY_REST_MS
        val before = pace.level
        val level = pace.frame(now, resting)
        if (level != before) Out.i("atmosphere: frames came late, about ${AtmospherePace.perSecond(level)} a second from now")
        if (!AtmospherePace.due(now, lastFrameNs, level, resting)) return
        if (lastFrameNs != 0L) {
            val passed = now - lastFrameNs
            // A long stall (or the first frame back) moves three ticks at most, so nothing jumps
            val ticks = min(3f, passed / AtmospherePace.TICK_NS)
            if (ticks > 0f) {
                val ms = min(passed / 1_000_000f, FADE_STEP_MOST_MS)
                val target = target()
                fade = if (target > fade) min(target, fade + ms / FADE_IN_MS) else maxOf(target, fade - ms / FADE_OUT_MS)
                if (fade <= 0f && field.effect != wanted) newEffect()
                field.step(ticks, level, uptime)
                invalidateDraw()
            }
        }
        lastFrameNs = now
        if (fade <= 0f && target() <= 0f) stop()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (fade > 0f) field.draw(this, fade * fade * (3f - 2f * fade), SystemClock.uptimeMillis())
    }
}

/**
 * The particles (AtmosphereView's arrays, seed, step and onDraw): their places, speeds, sizes, alphas, phases and tones,
 * in the screen's pixels, Vesper Home's numbers and speeds for each effect; [k] its unit, a 1280-wide screen's pixel.
 * Pure but for [draw]: the unit tests move them.
 */
internal class AtmosphereField {
    val px = FloatArray(MAX)
    val py = FloatArray(MAX)
    val vx = FloatArray(MAX)
    val vy = FloatArray(MAX)
    val rad = FloatArray(MAX)
    val alpha = FloatArray(MAX)
    val phase = FloatArray(MAX)
    val tone = IntArray(MAX)
    var effect = AtmosphereEffect.NONE
        private set
    var count = 0
        private set
    /** The particles moved and drawn: half of them at the lightest pace. */
    var visible = 0
        private set
    var seedUsed = 0L
        private set
    var width = 1920f
        private set
    var height = 1080f
        private set
    var k = 1.5f
        private set
    private val rng = Random()
    /** The storm's soft distant lightning: the next one, and the one showing (uptime ms, 0: none). */
    private var nextFlashAt = 0L
    private var flashStartAt = 0L

    /** [effect]'s particles over a screen [w] by [h] pixels, from [seed], at [nowMs] (uptime): Vesper Home's seed(). */
    fun seed(effect: AtmosphereEffect, w: Int, h: Int, seed: Long, nowMs: Long) {
        this.effect = effect
        seedUsed = seed
        rng.setSeed(seed)
        width = w.toFloat()
        height = h.toFloat()
        k = width / UNITS
        count = min(effect.count, MAX)
        visible = count
        nextFlashAt = nowMs + 3600 + rng.nextInt(4500)
        flashStartAt = 0L
        for (i in 0 until count) {
            px[i] = rng.nextFloat() * width
            py[i] = rng.nextFloat() * height
            phase[i] = rng.nextFloat() * 6.283f
            when (effect) {
                AtmosphereEffect.RAIN -> {
                    vx[i] = -2.2f * k
                    vy[i] = (10f + rng.nextFloat() * 6f) * k
                    rad[i] = (0.7f + rng.nextFloat() * 0.5f) * k
                    alpha[i] = 0.14f + rng.nextFloat() * 0.22f
                    tone[i] = 0xFFD2E8FF.toInt()
                }
                AtmosphereEffect.STORM -> {
                    vx[i] = -3.6f * k
                    vy[i] = (14f + rng.nextFloat() * 7f) * k
                    rad[i] = (0.75f + rng.nextFloat() * 0.55f) * k
                    alpha[i] = 0.16f + rng.nextFloat() * 0.26f
                    tone[i] = 0xFFC6DEFF.toInt()
                }
                AtmosphereEffect.SNOW -> {
                    vx[i] = (rng.nextFloat() - 0.5f) * 0.6f * k
                    vy[i] = (0.75f + rng.nextFloat() * 1.35f) * k
                    rad[i] = (1.2f + rng.nextFloat() * 2.4f) * k
                    alpha[i] = 0.24f + rng.nextFloat() * 0.48f
                    tone[i] = 0xFFF4F9FF.toInt()
                }
                AtmosphereEffect.COSY -> {
                    vx[i] = (rng.nextFloat() - 0.5f) * 0.35f * k
                    vy[i] = -(0.55f + rng.nextFloat() * 1.15f) * k
                    rad[i] = (1.6f + rng.nextFloat() * 2.8f) * k
                    alpha[i] = 0.22f + rng.nextFloat() * 0.42f
                    tone[i] = if (rng.nextBoolean()) 0xFFFFB266.toInt() else 0xFFFF8642.toInt()
                }
                AtmosphereEffect.CINEMA -> {
                    vx[i] = (rng.nextFloat() - 0.5f) * 0.35f * k
                    vy[i] = (rng.nextFloat() - 0.5f) * 0.22f * k
                    rad[i] = (0.9f + rng.nextFloat() * 1.7f) * k
                    alpha[i] = 0.10f + rng.nextFloat() * 0.20f
                    tone[i] = 0xFFFFF4DC.toInt()
                }
                AtmosphereEffect.AUTUMN -> {
                    vx[i] = (0.5f + rng.nextFloat() * 0.9f) * k
                    vy[i] = (0.85f + rng.nextFloat() * 1.1f) * k
                    rad[i] = (3.2f + rng.nextFloat() * 2.6f) * k
                    alpha[i] = 0.28f + rng.nextFloat() * 0.34f
                    tone[i] = when (rng.nextInt(3)) {
                        0 -> 0xFFE38B3A.toInt()
                        1 -> 0xFFC95A2E.toInt()
                        else -> 0xFFE6B64E.toInt()
                    }
                }
                AtmosphereEffect.NEW_YEAR -> {
                    vx[i] = (rng.nextFloat() - 0.5f) * 0.4f * k
                    vy[i] = -(0.6f + rng.nextFloat() * 1.2f) * k
                    rad[i] = (1.1f + rng.nextFloat() * 1.9f) * k
                    alpha[i] = 0.24f + rng.nextFloat() * 0.46f
                    tone[i] = if (rng.nextBoolean()) 0xFFFFE599.toInt() else 0xFFFFC966.toInt()
                }
                AtmosphereEffect.SAKURA -> {
                    vx[i] = (0.4f + rng.nextFloat() * 0.8f) * k
                    vy[i] = (0.7f + rng.nextFloat() * 0.9f) * k
                    rad[i] = (2.6f + rng.nextFloat() * 2.0f) * k
                    alpha[i] = 0.26f + rng.nextFloat() * 0.36f
                    tone[i] = if (rng.nextBoolean()) 0xFFFFC7D9.toInt() else 0xFFFFE2EC.toInt()
                }
                AtmosphereEffect.NONE -> Unit
            }
        }
    }

    /**
     * Everything moved by [ticks] of 1/30 s at [level]'s pace, at [nowMs] (uptime): Vesper Home's step(). A particle out
     * past an edge comes back in at the other, somewhere along it.
     */
    fun step(ticks: Float, level: Int, nowMs: Long) {
        visible = if (level >= AtmospherePace.LEAN) (count + 1) / 2 else count
        if (effect == AtmosphereEffect.STORM && nowMs >= nextFlashAt) {
            flashStartAt = nowMs
            nextFlashAt = nowMs + 4500 + rng.nextInt(6500)
        }
        val sways = effect == AtmosphereEffect.SNOW || effect == AtmosphereEffect.COSY || effect == AtmosphereEffect.AUTUMN ||
            effect == AtmosphereEffect.SAKURA || effect == AtmosphereEffect.NEW_YEAR
        for (i in 0 until visible) {
            // Kept within whole turns of everything drawn from it (the sway, a leaf's turn, a spark's twinkle), so a
            // long evening loses no precision and nothing jumps as it wraps
            phase[i] = (phase[i] + 0.045f * ticks) % PHASE_WRAP
            val sway = if (sways) sin(phase[i]) * 0.55f * k else 0f
            px[i] += (vx[i] + sway) * ticks
            py[i] += vy[i] * ticks
            if (py[i] > height + 16 * k) {
                py[i] = -14 * k
                px[i] = rng.nextFloat() * (width + 120 * k)
            } else if (py[i] < -16 * k) {
                py[i] = height + 12 * k
                px[i] = rng.nextFloat() * width
            }
            if (px[i] < -20 * k) px[i] = width + 16 * k
            else if (px[i] > width + 20 * k) px[i] = -16 * k
        }
    }

    /** The particles at [fade] of their alphas, and the storm's flash, at [nowMs] (uptime): Vesper Home's onDraw(). */
    fun draw(scope: DrawScope, fade: Float, nowMs: Long) = with(scope) {
        if (effect == AtmosphereEffect.NONE || visible == 0) return@with
        if (effect == AtmosphereEffect.STORM && flashStartAt > 0L) {
            val since = nowMs - flashStartAt
            val flash = when {
                since < 90 -> 34
                since in 150 until 240 -> 20
                else -> 0
            }
            if (flash > 0) drawRect(Color(argb((flash * fade).roundToInt(), 0xBCD6FF)))
        }
        for (i in 0 until visible) {
            val rgb = tone[i] and 0xFFFFFF
            var a = (alpha[i] * 255f).roundToInt().coerceIn(0, 255)
            if (effect == AtmosphereEffect.NEW_YEAR) a = (a * (0.55f + 0.45f * sin(phase[i] * 2.2f))).roundToInt()
            a = (a * fade).roundToInt()
            if (a <= 0) continue
            val at = Offset(px[i], py[i])
            when (effect) {
                AtmosphereEffect.RAIN, AtmosphereEffect.STORM ->
                    drawLine(Color(argb(a, rgb)), at, Offset(px[i] + vx[i] * 1.9f, py[i] + vy[i] * 1.6f), rad[i], StrokeCap.Round)
                AtmosphereEffect.COSY, AtmosphereEffect.NEW_YEAR -> {
                    // A soft halo and a crisp core, two plain circles (no gradient made)
                    drawCircle(Color(argb((a * 0.24f).roundToInt(), rgb)), rad[i] * 2.8f, at)
                    drawCircle(Color(argb(a, rgb)), rad[i], at)
                }
                AtmosphereEffect.AUTUMN, AtmosphereEffect.SAKURA -> {
                    val r = rad[i]
                    rotate(Math.toDegrees(phase[i].toDouble()).toFloat() * 0.65f, at) {
                        drawOval(Color(argb(a, rgb)), Offset(px[i] - r, py[i] - r * 0.52f), Size(2 * r, r * 1.04f))
                    }
                }
                else -> drawCircle(Color(argb(a, rgb)), rad[i], at)
            }
        }
    }

    companion object {
        /** Vesper Home's MAX_P: the most particles an effect has (a storm's 78). */
        const val MAX = 84
        /** Vesper Home's unit: its sizes and speeds are a 1280-wide screen's pixels. */
        const val UNITS = 1280f
        /** 40π: whole turns of the sway (the phase), the twinkle (2.2 times it) and a leaf's turn (0.65 times it). */
        const val PHASE_WRAP = (40 * Math.PI).toFloat()

        private fun argb(alpha: Int, rgb: Int): Int = (alpha.coerceIn(0, 255) shl 24) or rgb
    }
}

/**
 * Whether the screen keeps up (Vesper Home's Pace): over each 2 s, when at least a quarter of the frames came late (the main
 * thread missed the display's refresh), the atmosphere draws one level lighter, until it starts again (the screen back,
 * another effect). A stall of several frames (a row being built) is not counted, nor frames while the screen moves: that
 * is the screen's own work, not the particles'. Vesper starts it at [HALF], about 30 frames a second: the Google TV
 * Streamer's GPU is a weak one, as Vesper Home's low-memory TVs'. Pure: the unit tests feed it frames.
 */
internal class AtmospherePace {
    /** The display's time between refreshes. */
    var periodNs = 16_666_667L
    private var lastNs = 0L
    private var windowStartNs = 0L
    private var frames = 0
    private var late = 0
    var level = HALF
        private set

    fun reset(base: Int) {
        level = base.coerceIn(FULL, LEAN)
        lastNs = 0L
        windowStartNs = 0L
        frames = 0
        late = 0
    }

    /** A refresh at [now], while the screen moves ([resting]) or not; the level to draw at. */
    fun frame(now: Long, resting: Boolean = false): Int {
        if (lastNs != 0L && !resting) {
            val gap = now - lastNs
            if (gap > 0 && gap <= periodNs * 4) {
                frames++
                if (gap * 2 > periodNs * 3) late++
            }
        }
        lastNs = now
        if (windowStartNs == 0L) {
            windowStartNs = now
        } else if (now - windowStartNs >= WINDOW_NS) {
            if (frames >= 20 && late * 4 >= frames && level < LEAN) level++
            frames = 0
            late = 0
            windowStartNs = now
        }
        return level
    }

    companion object {
        /** Every refresh, about 30 a second, or about 20 a second with half the particles. */
        const val FULL = 0
        const val HALF = 1
        const val LEAN = 2
        const val WINDOW_NS = 2_000_000_000L
        /** Particle speeds are tuned per 1/30 s; each frame moves them by the real time passed in those units. */
        const val TICK_NS = 1_000_000_000f / 30f
        /** Least time between drawn frames at each level: a little under 2 and 3 refreshes at 60 Hz. */
        private val GAP_NS = longArrayOf(0L, 1_000_000_000L / 32, 1_000_000_000L / 21)
        /** While the screen moves, about 15 frames a second, so the move gets the time. */
        private const val REST_GAP_NS = 1_000_000_000L / 16

        /** The least time between drawn frames: the level's, or longer while the screen moves. */
        fun gapNs(level: Int, resting: Boolean): Long {
            val gap = GAP_NS[level.coerceIn(FULL, LEAN)]
            return if (resting) maxOf(gap, REST_GAP_NS) else gap
        }

        /** Whether to draw at the refresh [now], the last drawn at [lastDrawnNs] (0: none yet). */
        fun due(now: Long, lastDrawnNs: Long, level: Int, resting: Boolean): Boolean =
            lastDrawnNs == 0L || now - lastDrawnNs >= gapNs(level, resting)

        /** About how many frames a second [level] draws at 60 Hz, for the log. */
        fun perSecond(level: Int): Int = when (level.coerceIn(FULL, LEAN)) {
            FULL -> 60
            HALF -> 30
            else -> 20
        }
    }
}
