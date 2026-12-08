package com.vesper.tv.dream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Spot
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Cielo Vesper (the household's favourite, "grandiosa"): a sky of Vesper's own that follows the real day at the
 * household's place, from dawn through midday and dusk, the brand's colours at their fullest, to night. Everything
 * is baked once into pictures and then only moved and faded (the Streamer pays about 30 ms a frame for a full-screen
 * shader, almost nothing for a picture): the gradient is drawn again every 20 s and crossfades into the last over
 * those 20 s, so the hours turn continuously; clouds drift; the sun and the Moon (in its real phase) climb their
 * arcs; stars twinkle by opacity, the evening star shines after sunset and the morning star before dawn, a shooting
 * star crosses now and then on a dark night, and birds at dawn. The clock is in the brand's face.
 */
class SkyScene(private val context: Context) : DreamScene {
    override val kind = Scene.SKY

    override fun ready() = true

    @Composable
    override fun Content(stage: SceneStage) {
        val now = LocalDreamNow.current
        val spot = SkyModel.place(WeatherKeeper.spot ?: Weather.capitalOf(TimeZone.getDefault().id))
        val weather = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, now() / 1000)?.let { Weather.kindOf(it.code) }
        SkyContent(spot, weather, onReady = stage::ready)
    }
}

/** How often the sky's model is worked out again, and the gradient's crossfade into the new one. */
private const val SKY_EVERY_MS = 20_000L
/** The gradient's crossfade into the next, a little shorter than the time between two. */
private const val BLEND_MS = SKY_EVERY_MS - 500
/** The frame rate of the slow moves (clouds, twinkles, the gradient); a shooting star or birds take every frame. */
private const val SLOW_FRAME_MS = 50L

/** A shooting star: when it starts (frame time), where, at what angle and how long its trail is. */
private class Meteor(val start: Long, val x: Float, val y: Float, val angle: Float, val length: Float, val ms: Long)

/** A flock crossing at dawn: when it starts and its height. */
private class Flock(val start: Long, val y: Float, val ms: Long)

/** Cielo Vesper at [place] (never logged nor sent), its clouds by [weather]; [onReady] once its pictures are made. */
@Composable
internal fun SkyContent(place: Spot, weather: SkyKind?, onReady: () -> Unit) {
    val now = LocalDreamNow.current
    val scale = LocalDensity.current.density
    val art by produceArt(scale, onReady)
    var model by remember { mutableStateOf(SkyModel.at(now() / 1000, place, offset(now()), weather)) }
    // The gradient: the one on show, and the next fading in over it
    var base by remember { mutableStateOf<ImageBitmap?>(null) }
    var next by remember { mutableStateOf<ImageBitmap?>(null) }
    // When the next gradient began to fade in, in the frames' time: worked out as each frame draws, at the slow pace
    var blendFrom by remember { mutableLongStateOf(0L) }
    var moon by remember { mutableStateOf<Pair<Pair<Int, Boolean>, ImageBitmap>?>(null) }
    var frame by remember { mutableLongStateOf(0L) }
    var meteor by remember { mutableStateOf<Meteor?>(null) }
    var flock by remember { mutableStateOf<Flock?>(null) }

    LaunchedEffect(place, weather) {
        while (true) {
            val fresh = withContext(Dispatchers.Default) { SkyModel.at(now() / 1000, place, offset(now()), weather) }
            val baked = withContext(Dispatchers.Default) { SkyArt.gradient(fresh.colors, scale) }
            // The Moon's picture again only when its phase has changed by a percent
            val phase = (fresh.moon.lit * 100).roundToInt() to fresh.moon.waxing
            if (moon?.first != phase) moon = phase to withContext(Dispatchers.Default) { SkyArt.moon(fresh.moon.lit, fresh.moon.waxing, scale) }
            model = fresh
            if (base == null) {
                base = baked
            } else {
                blendFrom = frame
                next = baked
                delay(BLEND_MS)
                base = baked
                next = null
                continue
            }
            delay(SKY_EVERY_MS)
        }
    }
    // The frame clock: slow moves at 20 frames a second, a shooting star or birds at every frame
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameMillis { time ->
                meteor?.let { if (time - it.start > it.ms) meteor = null }
                flock?.let { if (time - it.start > it.ms) flock = null }
                val busy = meteor != null || flock != null
                if (busy || time - last >= SLOW_FRAME_MS) {
                    frame = time
                    last = time
                }
            }
        }
    }
    // Now and then on a dark night a shooting star; about dawn, a flock of birds
    LaunchedEffect(Unit) {
        val random = Random(now())
        while (true) {
            delay(40_000L + random.nextLong(80_000L))
            if (!model.meteors || meteor != null) continue
            val left = random.nextBoolean()
            meteor = Meteor(frame, 200f + random.nextFloat() * 1500f, 60f + random.nextFloat() * 260f,
                if (left) 180f - 28f - random.nextFloat() * 10f else 28f + random.nextFloat() * 10f,
                220f + random.nextFloat() * 140f, 900L)
        }
    }
    LaunchedEffect(Unit) {
        val random = Random(now() + 7)
        delay(8_000L)
        while (true) {
            if (model.birds && flock == null) flock = Flock(frame, 260f + random.nextFloat() * 240f, 42_000L)
            delay(120_000L + random.nextLong(90_000L))
        }
    }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / SkyFrame.WIDTH
            val t = frame
            base?.let { image(it, 0f, 0f, SkyFrame.WIDTH, SkyFrame.HEIGHT, k) }
            next?.let { image(it, 0f, 0f, SkyFrame.WIDTH, SkyFrame.HEIGHT, k, alpha = ((t - blendFrom).toFloat() / BLEND_MS).coerceIn(0f, 1f)) }
            val pictures = art ?: return@Canvas
            val m = model
            stars(pictures, m, t, k)
            // The glow over the horizon where the sun is, and the sun itself, which sets behind the hills
            val sunX = SkyFrame.x(m.sun.azimuth)
            if (m.glow > 0.01) {
                image(pictures.glow, sunX - 900f, SkyFrame.HORIZON_Y - 420f, 1800f, 760f, k, alpha = m.glow.toFloat(),
                    tint = Color(m.glowColor))
            }
            if (m.sun.elevation > -2) {
                val y = SkyFrame.y(m.sun.elevation)
                image(pictures.sun, sunX - 80f, y - 80f, 160f, 160f, k, tint = Color(m.sunColor))
            }
            moon?.let { (_, picture) ->
                if (m.moon.spot.elevation > -2) {
                    val x = SkyFrame.x(m.moon.spot.azimuth)
                    val y = SkyFrame.y(m.moon.spot.elevation)
                    // Faint by day, bright by night
                    val alpha = (0.35 + 0.65 * ((-m.sun.elevation + 4) / 10).coerceIn(0.0, 1.0)).toFloat()
                    image(picture, x - 48f, y - 48f, 96f, 96f, k, alpha = alpha)
                }
            }
            m.star?.let { (spot, strength) ->
                val x = SkyFrame.x(spot.azimuth)
                val y = SkyFrame.y(spot.elevation)
                val twinkle = 0.9f + 0.1f * sin(t / 1300.0 * 2 * PI).toFloat()
                image(pictures.venus, x - 32f, y - 32f, 64f, 64f, k, alpha = (strength * twinkle).toFloat())
            }
            clouds(pictures, m, t, k)
            meteor?.let { drawMeteor(pictures, it, t, k) }
            flock?.let { drawFlock(pictures, it, t, k) }
            // The hills: far and hazy, then near and dark under the clock
            image(pictures.farHills, 0f, SkyArt.FAR_TOP, SkyFrame.WIDTH, SkyFrame.HEIGHT - SkyArt.FAR_TOP, k, tint = Color(m.hills.first))
            image(pictures.nearHills, 0f, SkyArt.NEAR_TOP, SkyFrame.WIDTH, SkyFrame.HEIGHT - SkyArt.NEAR_TOP, k,
                tint = Color(m.hills.second))
        }
        val time = minute()
        GuardedClock(Alignment.BottomStart, Modifier.padding(start = 120.dp, bottom = 104.dp)) {
            Column {
                BasicText(clockText(time), style = DreamStyles.serifClock, maxLines = 1)
                BasicText(dateLine(time), style = DreamStyles.date, maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp).offset(y = (-24).dp))
            }
        }
        Mark()
    }
}

/** The zone's offset from UTC at [epochMs], in seconds. */
private fun offset(epochMs: Long) = TimeZone.getDefault().getOffset(epochMs) / 1000

@Composable
private fun produceArt(scale: Float, onReady: () -> Unit): androidx.compose.runtime.State<SkyArt?> {
    val state = remember { mutableStateOf<SkyArt?>(null) }
    LaunchedEffect(scale) {
        state.value = withContext(Dispatchers.Default) { SkyArt.of(scale) }
        onReady()
    }
    return state
}

/** A picture drawn at [x], [y] over [w] x [h] board pixels ([k] device pixels a board pixel), faded and tinted. */
private fun DrawScope.image(picture: ImageBitmap, x: Float, y: Float, w: Float, h: Float, k: Float, alpha: Float = 1f,
                            tint: Color? = null) {
    if (alpha <= 0.005f) return
    drawImage(picture, srcOffset = IntOffset.Zero, srcSize = IntSize(picture.width, picture.height),
        dstOffset = IntOffset((x * k).roundToInt(), (y * k).roundToInt()),
        dstSize = IntSize((w * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1)),
        alpha = alpha.coerceIn(0f, 1f), colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.Modulate) })
}

/** The stars, each twinkling by opacity alone on its own slow beat. */
private fun DrawScope.stars(art: SkyArt, m: SkyNow, t: Long, k: Float) {
    if (m.stars <= 0.01) return
    val all = m.stars.toFloat()
    for (star in art.starField) {
        val twinkle = 0.72f + 0.28f * sin(t / star.period * 2 * PI + star.phase).toFloat()
        val size = star.size
        image(art.star, star.x - size / 2, star.y - size / 2, size, size, k, alpha = all * star.light * twinkle)
    }
}

/** The clouds, drifting east to west at their own pace and coming round again. */
private fun DrawScope.clouds(art: SkyArt, m: SkyNow, t: Long, k: Float) {
    val tint = Color(m.cloudColor)
    val night = ((-m.sun.elevation - 6) / 10).coerceIn(0.0, 1.0).toFloat()
    for (index in 0 until m.clouds.coerceAtMost(art.cloudField.size)) {
        val cloud = art.cloudField[index]
        val span = SkyFrame.WIDTH + cloud.w + 200f
        val x = ((cloud.x + t / 1000f * cloud.speed) % span + span) % span - cloud.w - 100f
        image(art.clouds[cloud.shape], x, cloud.y, cloud.w, cloud.h, k, alpha = cloud.alpha * (1f - 0.45f * night), tint = tint)
    }
}

private fun DrawScope.drawMeteor(art: SkyArt, meteor: Meteor, t: Long, k: Float) {
    val p = ((t - meteor.start).toFloat() / meteor.ms).coerceAtLeast(0f)
    if (p >= 1f) return
    // In over the first fifth, out over the last two
    val alpha = minOf(p * 5f, (1f - p) * 2.5f, 1f)
    val travel = 420f * p
    rotate(meteor.angle, pivot = Offset(meteor.x * k, meteor.y * k)) {
        image(art.meteor, meteor.x + travel - meteor.length, meteor.y - 3f, meteor.length, 6f, k, alpha = alpha)
    }
}

private fun DrawScope.drawFlock(art: SkyArt, flock: Flock, t: Long, k: Float) {
    val p = ((t - flock.start).toFloat() / flock.ms).coerceAtLeast(0f)
    if (p >= 1f) return
    val x = -160f + (SkyFrame.WIDTH + 320f) * p
    val y = flock.y + 18f * sin(p * 2 * PI * 1.5).toFloat()
    // Two pictures of the wings, taking turns by opacity
    val up = ((t - flock.start) / 170) % 2 == 0L
    val alpha = minOf(p * 12f, (1f - p) * 12f, 1f) * 0.85f
    image(art.birds[if (up) 0 else 1], x, y, 150f, 54f, k, alpha = alpha)
}

/** A star of the field: where, how big, how bright, and its beat. */
internal class FieldStar(val x: Float, val y: Float, val size: Float, val light: Float, val period: Double, val phase: Double)

/** A cloud of the field: its shape, where it starts, its size, pace and opacity. */
internal class FieldCloud(val shape: Int, val x: Float, val y: Float, val w: Float, val h: Float, val speed: Float, val alpha: Float)

/**
 * Cielo Vesper's pictures, drawn once on the CPU at the screen's own pixels ([scale] device pixels a board pixel):
 * the sun, its glow, a star, the evening star, three clouds, the two lines of hills, a shooting star's trail and
 * two pictures of a flock. Each is white where a tint colours it ([ColorFilter.tint] with Modulate), so the hours
 * recolour them at no cost. The star field and the clouds' places are the same every night (a fixed seed).
 */
internal class SkyArt private constructor(scale: Float) {
    val sun = sprite(160, scale) { c, s -> radial(c, s, 160f, floatArrayOf(0f, .135f, .16f, .3f, .6f, 1f),
        intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0x99FFFFFF.toInt(), 0x40FFFFFF, 0x12FFFFFF, 0x00FFFFFF)) }
    val glow = sprite(256, scale * 0.5f) { c, s -> radial(c, s, 256f, floatArrayOf(0f, .35f, .7f, 1f),
        intArrayOf(0xCCFFFFFF.toInt(), 0x66FFFFFF, 0x1AFFFFFF, 0x00FFFFFF)) }
    val star = sprite(16, scale) { c, s -> radial(c, s, 16f, floatArrayOf(0f, .25f, .55f, 1f),
        intArrayOf(0xFFFFFFFF.toInt(), 0xE6FFFFFF.toInt(), 0x40FFFFFF, 0x00FFFFFF)) }
    val venus = sprite(64, scale) { c, s ->
        radial(c, s, 64f, floatArrayOf(0f, .1f, .17f, .32f, .58f, 1f), intArrayOf(DOT, DOT, 0xA8FFD696.toInt(), 0x59FFD696,
            0x1CFFD696, 0x00FFD696))
    }
    val clouds = (0 until 3).map { shape -> cloud(shape, scale) }
    val farHills = hills(scale, far = true)
    val nearHills = hills(scale, far = false)
    val meteor = Bitmap.createBitmap(px(340f, scale), px(6f, scale), Bitmap.Config.ARGB_8888).also { bitmap ->
        val c = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x00FFFFFF, 0x66FFFFFF, 0xFFFFFFFF.toInt()), floatArrayOf(0f, .7f, 1f),
                Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(0f, h * .3f, w, h * .7f, h / 2, h / 2, paint)
        c.drawCircle(w - h / 2, h / 2, h / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
    }.prepared()
    val birds = listOf(true, false).map { up -> flock(up, scale) }

    val starField: List<FieldStar> = Random(1977).let { random ->
        List(170) {
            // More of them up high, where the sky is darkest
            val y = 24f + (SkyFrame.HORIZON_Y - 110f) * random.nextFloat().let { it * it }
            val bright = random.nextFloat()
            FieldStar(random.nextFloat() * SkyFrame.WIDTH, y, 3f + 4.5f * bright * bright, 0.35f + 0.65f * bright,
                2600.0 + random.nextDouble() * 4800.0, random.nextDouble() * 2 * PI)
        }
    }
    val cloudField: List<FieldCloud> = Random(4242).let { random ->
        List(7) { index ->
            val w = 420f + random.nextFloat() * 380f
            FieldCloud(index % 3, random.nextFloat() * SkyFrame.WIDTH, 70f + random.nextFloat() * 420f, w, w * CLOUD_H / CLOUD_W,
                3f + random.nextFloat() * 4f, 0.5f + random.nextFloat() * 0.35f)
        }
    }

    companion object {
        const val FAR_TOP = 610f
        const val NEAR_TOP = 720f
        private val DOT = 0xFFFFE3B0.toInt()
        private val held = HashMap<Float, SkyArt>()

        @Synchronized
        fun of(scale: Float): SkyArt = held.getOrPut(scale) { SkyArt(scale) }

        private fun px(board: Float, scale: Float) = (board * scale).roundToInt().coerceAtLeast(1)

        /** The sky's gradient at a quarter of the screen's pixels, dithered, from the top to the horizon. */
        fun gradient(colors: IntArray, scale: Float): ImageBitmap {
            val w = px(SkyFrame.WIDTH / 4, scale)
            val h = px(SkyFrame.HEIGHT / 4, scale)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val horizon = SkyFrame.HORIZON_Y / SkyFrame.HEIGHT
            val stops = FloatArray(SkyPalette.STOPS.size) { SkyPalette.STOPS[it] * horizon }
            val paint = Paint(Paint.DITHER_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP)
            }
            Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            return bitmap.prepared()
        }

        /** The Moon, [lit] of it lit (0 new, 1 full), its lit side to the right while it waxes; a faint glow round it. */
        fun moon(lit: Double, waxing: Boolean, scale: Float): ImageBitmap {
            val side = px(96f, scale)
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            val center = side / 2f
            val r = 21f * scale
            radial(c, side, 96f, floatArrayOf(0f, .45f, 1f),
                intArrayOf((0x30 * lit).toInt().shl(24) or 0xFFF4E8, (0x12 * lit).toInt().shl(24) or 0xFFF4E8, 0x00FFF4E8))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // The dark disc, faintly lit by the Earth
            paint.color = 0x2EC8CCE0
            c.drawCircle(center, center, r, paint)
            // The lit part: a half disc and the terminator's half ellipse, added or taken by the phase
            val k = (1 - 2 * lit).toFloat()
            // Waxing, the right half (from the top round by the right); waning, the left
            val path = Path().apply {
                moveTo(center, if (waxing) center - r else center + r)
                arcTo(center - r, center - r, center + r, center + r, if (waxing) -90f else 90f, 180f, false)
                close()
            }
            val rx = r * kotlin.math.abs(k)
            val ellipse = Path().apply { addOval(center - rx, center - r, center + rx, center + r, Path.Direction.CW) }
            paint.color = 0xFFF6F0E2.toInt()
            if (k > 0) {
                // Less than half lit: the half disc less the ellipse
                path.op(ellipse, Path.Op.DIFFERENCE)
            } else {
                path.op(ellipse, Path.Op.UNION)
            }
            c.drawPath(path, paint)
            return bitmap.prepared()
        }

        private fun sprite(board: Int, scale: Float, draw: (Canvas, Int) -> Unit): ImageBitmap {
            val side = px(board.toFloat(), scale)
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            draw(Canvas(bitmap), side)
            return bitmap.prepared()
        }

        private fun radial(c: Canvas, side: Int, @Suppress("UNUSED_PARAMETER") board: Float, stops: FloatArray, colors: IntArray) {
            val r = side / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                shader = RadialGradient(r, r, r, colors, stops, Shader.TileMode.CLAMP)
            }
            c.drawCircle(r, r, r, paint)
        }

        /** A cloud's picture, in board pixels: room all round its puffs for their blur. */
        const val CLOUD_W = 640f
        const val CLOUD_H = 300f

        /** A soft cloud of overlapping puffs, blurred once as it is drawn, nothing of it near the picture's edges. */
        private fun cloud(shape: Int, scale: Float): ImageBitmap {
            val w = px(CLOUD_W, scale)
            val h = px(CLOUD_H, scale)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            val random = Random(91 + shape * 17)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                maskFilter = BlurMaskFilter(22f * scale, BlurMaskFilter.Blur.NORMAL)
            }
            val puffs = 7 + shape
            for (i in 0 until puffs) {
                val x = (0.24f + 0.52f * i / (puffs - 1)) * w + (random.nextFloat() - .5f) * 30f * scale
                val lift = sin(PI * i / (puffs - 1)).toFloat()
                val r = (30f + 42f * lift + random.nextFloat() * 14f) * scale
                val y = h * 0.62f - lift * 36f * scale - random.nextFloat() * 10f * scale
                c.drawCircle(x, y, r, paint)
            }
            // A flat, thinner base
            c.drawRoundRect(w * .2f, h * .55f, w * .8f, h * .72f, 36f * scale, 36f * scale, paint.apply { alpha = 200 })
            return bitmap.prepared()
        }

        /** A line of hills as a white mask from its top edge down to the screen's foot. */
        private fun hills(scale: Float, far: Boolean): ImageBitmap {
            val top = if (far) FAR_TOP else NEAR_TOP
            val w = px(SkyFrame.WIDTH, scale)
            val h = px(SkyFrame.HEIGHT - top, scale)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val path = Path()
            path.moveTo(0f, h.toFloat())
            var x = 0f
            while (x <= SkyFrame.WIDTH + 8f) {
                val y = if (far) {
                    // Distant mountains: long slopes and a few peaks, about the horizon
                    698f + 24f * sin(x / 290f + 1.3f) + 11f * sin(x / 107f + 0.4f) + 5f * sin(x / 41f + 2.2f) -
                        30f * bump(x, 1460f, 180f) - 18f * bump(x, 620f, 140f)
                } else {
                    // Near hills, highest on the left where the clock sits
                    792f + 0.04f * x + 22f * sin(x / 380f + 2.1f) + 9f * sin(x / 150f + 0.7f) + 3f * sin(x / 53f)
                }
                path.lineTo(x * scale, (y - top) * scale)
                x += 6f
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.close()
            Canvas(bitmap).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
            return bitmap.prepared()
        }

        private fun bump(x: Float, at: Float, width: Float): Float {
            val d = (x - at) / width
            return if (d * d >= 1f) 0f else (1f - d * d).let { it * it }
        }

        /** Five birds in a loose V, their wings up or down. */
        private fun flock(up: Boolean, scale: Float): ImageBitmap {
            val w = px(150f, scale)
            val h = px(54f, scale)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xE6121426.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 2.4f * scale
                strokeCap = Paint.Cap.ROUND
            }
            val birds = listOf(118f to 26f, 92f to 18f, 90f to 36f, 62f to 10f, 60f to 44f)
            for ((index, place) in birds.withIndex()) {
                val (bx, by) = place
                val span = 11f - index * 0.6f
                val lift = if (up) -6f else 3f
                val path = Path().apply {
                    moveTo((bx - span) * scale, (by + lift) * scale)
                    quadTo((bx - span / 2) * scale, (by - 2f + lift / 2) * scale, bx * scale, by * scale)
                    quadTo((bx + span / 2) * scale, (by - 2f + lift / 2) * scale, (bx + span) * scale, (by + lift) * scale)
                }
                c.drawPath(path, paint)
            }
            return bitmap.prepared()
        }

        private fun Bitmap.prepared(): ImageBitmap = also { it.prepareToDraw() }.asImageBitmap()
    }
}
