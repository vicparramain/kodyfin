package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlin.math.cos
import kotlin.math.sin

/** A card's size and corners in board pixels (docs/redesign: .tile, .land, .poster). */
enum class CardShape(val w: Int, val h: Int, val radius: Int) {
    TILE(320, 180, 22),
    LAND(352, 198, 18),
    POSTER(240, 360, 16),
    /** A person's photo on a title's page (docs/redesign: Pelicula's Reparto, 150 round). */
    PERSON(150, 150, 75),
    /** A title on a person's page (docs/redesign: Persona, 200x300). */
    SMALL_POSTER(200, 300, 14),
    /** What else someone did, on their page (docs/redesign: Persona's También en su carrera, 128x192). */
    CAREER_POSTER(128, 192, 12),
    /** Buscar's titles and people (docs/redesign: Buscar, 168x252 and 112 round). */
    SEARCH_POSTER(168, 252, 14),
    SEARCH_PERSON(112, 112, 56),
}

/** One CSS box-shadow: its offset down, blur, spread and colour, in board pixels. */
data class Shadow(val dy: Float, val blur: Float, val spread: Float, val color: Color)

/**
 * What the boards draw with gradients, blurs and shadows, drawn once on the CPU into pictures at the
 * screen's own pixels and then only copied: on the Streamer a full-screen gradient shader costs about
 * 30 ms a frame (native/docs/spike.md), a picture almost nothing. Each picture is kept by its key.
 */
object Baked {
    private val cache = HashMap<String, ImageBitmap>()

    @Synchronized
    private fun cached(key: String, make: () -> Bitmap): ImageBitmap =
        cache.getOrPut(key) { make().also { it.prepareToDraw() }.asImageBitmap() }

    /** Pixels for [px] board pixels at [scale] (device pixels per board pixel). */
    private fun size(px: Float, scale: Float) = (px * scale).toInt().coerceAtLeast(1)

    /**
     * The hero's three scrims over its backdrop (docs/redesign: .scrim-l, .scrim-b, .scrim-t), the
     * backdrop 1920x800 at the top: from the left, from the bottom into the page's ground, and a light
     * one under the clock.
     */
    fun heroScrims(look: Look, scale: Float): ImageBitmap = scrims(look, scale, 800, 380)

    /**
     * A title's page's scrims (docs/redesign: Pelicula, its backdrop 900 high and the bottom scrim from
     * 470; Serie, 860 and from 300, as its episodes sit lower over the picture).
     */
    fun pageScrims(look: Look, scale: Float, series: Boolean): ImageBitmap =
        if (series) scrims(look, scale, 860, 300) else scrims(look, scale, 900, 470)

    /** Mi lista's scrims (docs/redesign: MiLista, its backdrop 760 high and the bottom scrim from 240). */
    fun listScrims(look: Look, scale: Float): ImageBitmap = scrims(look, scale, 760, 240)

    /** The left scrim over [backdrop] board pixels, the bottom one from [bottomFrom] to 4 px past it. */
    private fun scrims(look: Look, scale: Float, backdrop: Int, bottomFrom: Int): ImageBitmap =
        cached("scrims-${look.mode}-$scale-$backdrop-$bottomFrom") {
            val width = size(1920f, scale)
            val height = size(backdrop + 4f, scale)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val g = look.ground
            val paint = Paint(Paint.DITHER_FLAG)
            fun c(alpha: Float) = g.copy(alpha = alpha).toArgb()
            paint.shader = LinearGradient(0f, 0f, 1320f * scale, 0f, intArrayOf(c(.92f), c(.90f), c(.78f), c(0f)),
                floatArrayOf(0f, 640f / 1320f, 900f / 1320f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), backdrop * scale, paint)
            paint.shader = LinearGradient(0f, (backdrop + 4f) * scale, 0f, bottomFrom * scale, intArrayOf(c(1f), c(.86f), c(0f)),
                floatArrayOf(0f, .30f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, bottomFrom * scale, width.toFloat(), height.toFloat(), paint)
            paint.shader = LinearGradient(0f, 0f, 0f, 170f * scale, c(.55f), c(0f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), 170f * scale, paint)
            bitmap
        }

    /**
     * A page's top once its rows have the focus (docs/redesign: PeliculaFilas): the risen backdrop
     * darkening into the ground over 520 px, from .2 at the top to .6 at 55 % and whole at the bottom.
     * One column of pixels, stretched across.
     */
    fun pageTopShade(look: Look, scale: Float): ImageBitmap = cached("pagetop-${look.mode}-$scale") {
        val height = size(520f, scale)
        val bitmap = Bitmap.createBitmap(1, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        val g = look.ground
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(g.copy(alpha = .2f).toArgb(), g.copy(alpha = .6f).toArgb(), g.toArgb()),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, 1f, height.toFloat(), paint)
        bitmap
    }

    /** The rail at rest: the page darkening towards the left edge, one row stretched down the screen. */
    fun railRest(look: Look, scale: Float): ImageBitmap = cached("railrest-${look.mode}-$scale") {
        val width = size(210f, scale)
        val bitmap = Bitmap.createBitmap(width, 1, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        val stops = if (look.light) intArrayOf(Color(0xE6FFFFFF).toArgb(), Color(0xA8FAFBFD).toArgb(),
            Color(0x1FFAFBFD).toArgb(), Color(0x00FAFBFD).toArgb())
        else intArrayOf(look.ground.copy(alpha = .74f).toArgb(), look.ground.copy(alpha = .46f).toArgb(),
            look.ground.copy(alpha = .10f).toArgb(), look.ground.copy(alpha = 0f).toArgb())
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, stops, floatArrayOf(0f, 104f / 210f, 168f / 210f, 1f),
            Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), 1f, paint)
        bitmap
    }

    /**
     * The rail open: a glass panel from the left edge, whole to 352 and fading out by 440, with a
     * hairline at 352 that fades at both ends (docs/redesign: .rail.open). No blur behind it: a tint.
     */
    fun railOpen(look: Look, scale: Float): ImageBitmap = cached("railopen-${look.mode}-$scale") {
        val width = size(440f, scale)
        val height = size(1080f, scale)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.DITHER_FLAG)
        // Denser than the boards' (66 %): with no blur behind it the page showed through sharp, a logo
        // under the places' names; at 90 % still a red logo's ghost (the TV, 8 December 2026)
        val (base, top, bottom) = when (look.mode) {
            Mode.CLARO -> Triple(Color(0xC7FFFFFF), Color(0xEDFFFFFF), Color(0xD1FFFFFF))
            Mode.NEGRO -> Triple(Color(0xF2060709), Color(0x0FFFFFFF), Color(0x03FFFFFF))
            Mode.OSCURO -> Triple(Color(0xF0101218), Color(0x12FFFFFF), Color(0x05FFFFFF))
        }
        canvas.drawColor(base.toArgb())
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top.toArgb(), bottom.toArgb(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        // The fade to the right: the panel's alpha kept whole to 352, then down to nothing at 440
        val mask = Paint(Paint.DITHER_FLAG)
        mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        mask.shader = LinearGradient(352f * scale, 0f, width.toFloat(), 0f, android.graphics.Color.BLACK, 0,
            Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mask)
        val line = if (look.light) Color(0x4D687A96) else Color(0x1FFFFFFF)
        val hair = Paint(Paint.DITHER_FLAG)
        hair.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(line.copy(alpha = 0f).toArgb(), line.toArgb(), line.toArgb(), line.copy(alpha = 0f).toArgb()),
            floatArrayOf(0f, .28f, .72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(352f * scale, 0f, 352f * scale + scale.coerceAtLeast(1f), height.toFloat(), hair)
        bitmap
    }

    /** How far a shadow picture reaches past its shape on each side, in board pixels. */
    const val SHADOW_PAD = 100

    /** A rounded shape's shadows (CSS box-shadow, several), drawn [SHADOW_PAD] past the shape. */
    fun shadow(w: Int, h: Int, radius: Int, shadows: List<Shadow>, scale: Float): ImageBitmap =
        cached("shadow-$w-$h-$radius-${shadows.hashCode()}-$scale") {
            val pad = SHADOW_PAD
            val bitmap = Bitmap.createBitmap(size((w + 2f * pad), scale), size((h + 2f * pad), scale), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            for (shadow in shadows) {
                // CSS blur is twice the Gaussian's sigma; Skia turns a blur radius r into sigma 0.57735 r + 0.5
                val sigma = shadow.blur / 2f * scale
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
                paint.color = shadow.color.toArgb()
                if (sigma > 0.5f) paint.maskFilter = BlurMaskFilter((sigma - 0.5f) / 0.57735f, BlurMaskFilter.Blur.NORMAL)
                val inset = -shadow.spread
                val rect = RectF((pad + inset) * scale, (pad + inset + shadow.dy) * scale, (pad + w - inset) * scale,
                    (pad + h - inset + shadow.dy) * scale)
                val r = (radius - inset).coerceAtLeast(0f) * scale
                canvas.drawRoundRect(rect, r, r, paint)
            }
            bitmap
        }

    /** The lift under a focused card (docs/redesign: --lift). */
    fun lift(shape: CardShape, look: Look, scale: Float): ImageBitmap =
        shadow(shape.w, shape.h, shape.radius, liftShadows(look), scale)

    fun liftShadows(look: Look) = if (look.light) {
        listOf(Shadow(26f, 34f, -14f, Color(0x80111318)), Shadow(6f, 12f, -4f, Color(0x2E111318)))
    } else listOf(Shadow(30f, 46f, -16f, look.liftFar), Shadow(10f, 18f, -8f, look.liftNear))

    /** The smaller lift of a focused button or pill (docs/redesign: --liftb). */
    fun liftSmall(look: Look) = listOf(
        if (look.light) Shadow(14f, 24f, -10f, Color(0x73111318)) else Shadow(16f, 30f, -10f, look.liftFar.copy(alpha = .6f)))

    /**
     * The light on a focused card: a sheen from its top left corner (118 degrees, 34 % to nothing at
     * 40 %), a brighter top edge and a faint rim (docs/redesign: .card.f::after).
     */
    fun sheen(w: Int, h: Int, radius: Int, scale: Float, angle: Float = 118f, strength: Float = .34f): ImageBitmap =
        cached("sheen-$w-$h-$radius-$angle-$strength-$scale") {
            val width = size(w.toFloat(), scale)
            val height = size(h.toFloat(), scale)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val r = radius * scale
            val outline = Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, Path.Direction.CW) }
            canvas.clipPath(outline)
            // CSS's gradient line for an angle: through the centre, as long as the box's projection on it
            val rad = Math.toRadians(angle.toDouble())
            val dx = sin(rad).toFloat()
            val dy = -cos(rad).toFloat()
            val length = kotlin.math.abs(width * dx) + kotlin.math.abs(height * dy)
            val cx = width / 2f
            val cy = height / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            val white = Color.White
            paint.shader = LinearGradient(cx - dx * length / 2, cy - dy * length / 2, cx + dx * length / 2, cy + dy * length / 2,
                intArrayOf(white.copy(alpha = strength).toArgb(), white.copy(alpha = strength * .29f).toArgb(), white.copy(alpha = 0f).toArgb()),
                floatArrayOf(0f, .22f, .40f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            // The top edge's light: the outline less itself moved a pixel down
            val lower = Path().apply { addRoundRect(RectF(0f, scale, width.toFloat(), height + scale), r, r, Path.Direction.CW) }
            val edge = Path(outline).apply { op(lower, Path.Op.DIFFERENCE) }
            canvas.drawPath(edge, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white.copy(alpha = .55f).toArgb() })
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = scale
                color = white.copy(alpha = .10f).toArgb()
            }
            canvas.drawRoundRect(RectF(scale / 2, scale / 2, width - scale / 2, height - scale / 2), r, r, rim)
            bitmap
        }

    /**
     * Kodyfin's mark on a card of the library (docs/redesign: .vm): a V in Instrument Serif on dark glass,
     * the accent's dot at its corner, 34 px. One picture, as a card made of four nodes cost the Streamer
     * frames while a held key ran along a row (8 December 2026).
     */
    fun libraryMark(look: Look, scale: Float, serif: Typeface): ImageBitmap =
        cached("mark-${look.accentName}-$scale") {
            val side = size(34f, scale)
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val r = 10f * scale
            val whole = RectF(0f, 0f, side.toFloat(), side.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            paint.color = 0x940C0D12.toInt()
            canvas.drawRoundRect(whole, r, r, paint)
            paint.shader = LinearGradient(0f, 0f, side * .6f, side.toFloat(), 0x38FFFFFF, 0x0AFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(whole, r, r, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = scale
            paint.color = 0x1FFFFFFF
            canvas.drawRoundRect(RectF(scale / 2, scale / 2, side - scale / 2, side - scale / 2), r, r, paint)
            paint.style = Paint.Style.FILL
            paint.color = look.accentOnArt.toArgb()
            canvas.drawCircle(side - 9f * scale, 9f * scale, 3f * scale, paint)
            // Where Compose set the board's V: its line box centred under a 3 px padding at the top
            val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
            text.typeface = serif
            text.textSize = 27f * scale
            text.color = Look.Dark.text.toArgb()
            text.textAlign = Paint.Align.CENTER
            val metrics = text.fontMetrics
            canvas.drawText("V", side / 2f, (37f * scale - metrics.descent - metrics.ascent) / 2f, text)
            bitmap
        }

    /** The dark under a card's logo and bar: its bottom 62 %, from 78 % to nothing (docs/redesign: .shade). */
    fun shade(shape: CardShape, scale: Float): ImageBitmap = cached("shade-${shape.name}-$scale") {
        val height = size(shape.h * .62f, scale)
        val bitmap = Bitmap.createBitmap(1, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, height.toFloat(), 0f, 0f, Look.Dark.shade.toArgb(), 0, Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, 1f, height.toFloat(), paint)
        bitmap
    }
}
