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
    /** Buscar's AI row, Para lo que pides (docs/redesign: BuscarIA, 200x300). */
    AI_POSTER(200, 300, 16),
    /** An app in Ajustes › Aplicaciones, at 55 % of Inicio's tile (Kodyfin's 176x99). */
    APP_SMALL(176, 99, 14),
    /** A game of Juegos (docs/redesign: Juegos, 220 square). */
    GAME(220, 220, 20),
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

    /** En directo's scrims (docs/redesign: Directo, its backdrop 720 high and the bottom scrim from 200). */
    fun liveScrims(look: Look, scale: Float): ImageBitmap = scrims(look, scale, 720, 200)

    /** Juegos' scrims (docs/redesign: Juegos, its picture 760 high and the bottom scrim from 300). */
    fun gamesScrims(look: Look, scale: Float): ImageBitmap = scrims(look, scale, 760, 300)

    /**
     * A channel's tone where no picture of what is on is drawn (docs/redesign: Directo's .neutral): CSS's
     * radial-gradient(120% 140% at 85% 10%, light 0%, middle 42%, dark 100%) over [w] x [h] board pixels, square-cornered
     * (a card clips it to its own corners). Directo's hero draws it 1920 x 720 under its scrims.
     */
    fun liveTone(tone: Int, w: Int, h: Int, scale: Float): ImageBitmap = cached("livetone-$tone-$w-$h-$scale") {
        val width = size(w.toFloat(), scale)
        val height = size(h.toFloat(), scale)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val stops = Look.Live.tone(tone)
        val cx = width * .85f
        val cy = height * .10f
        val rx = width * 1.2f
        val ry = height * 1.4f
        val gradient = android.graphics.RadialGradient(cx, cy, rx, stops.map { it.toArgb() }.toIntArray(),
            floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP)
        gradient.setLocalMatrix(android.graphics.Matrix().apply { setScale(1f, ry / rx, cx, cy) })
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint(Paint.DITHER_FLAG).apply { shader = gradient })
        bitmap
    }

    /**
     * A channel's mark where it has no logo (docs/redesign: Guia's and DirectoReproductor's .lg): its tone's light and
     * middle stops at 140 degrees, [side] board pixels square with [radius] corners.
     */
    fun liveMark(tone: Int, side: Int, radius: Int, scale: Float): ImageBitmap = cached("livemark-$tone-$side-$radius-$scale") {
        val px = size(side.toFloat(), scale)
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val stops = Look.Live.tone(tone)
        // CSS's 140 degrees: towards the bottom right, a little more down than across
        val rad = Math.toRadians(140.0)
        val dx = sin(rad).toFloat()
        val dy = -cos(rad).toFloat()
        val length = kotlin.math.abs(px * dx) + kotlin.math.abs(px * dy)
        val c = px / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.shader = LinearGradient(c - dx * length / 2, c - dy * length / 2, c + dx * length / 2, c + dy * length / 2,
            stops[0].toArgb(), stops[1].toArgb(), Shader.TileMode.CLAMP)
        val r = radius * scale
        Canvas(bitmap).drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), r, r, paint)
        bitmap
    }

    /** How far the live dot's picture reaches past the dot on each side, in board pixels: its glow. */
    const val LIVE_DOT_PAD = 8

    /** The live chip's red dot, 8 px, with its glow (docs/redesign: .live i, box-shadow 0 0 8px), [LIVE_DOT_PAD] round it. */
    fun liveDot(scale: Float): ImageBitmap = cached("livedot-$scale") {
        val side = size(8f + 2 * LIVE_DOT_PAD, scale)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = side / 2f
        val glow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        glow.color = Look.Live.dot.toArgb()
        // CSS blur 8 is a sigma of 4 (Baked.shadow's conversion)
        val sigma = 4f * scale
        if (sigma > .5f) glow.maskFilter = BlurMaskFilter((sigma - .5f) / .57735f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawCircle(c, c, 4f * scale, glow)
        canvas.drawCircle(c, c, 4f * scale, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.Live.dot.toArgb() })
        bitmap
    }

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

    /**
     * The rail at rest: a column of the rail's glass behind the icons, whole to 120, its edge of light there, and
     * fading to nothing by 152, before the first card's lift. Nothing shows through it: a row scrolled left fades
     * out at its edge and goes behind it (the user, 8 December 2026: "el dock por debajo no debe mostrar nada";
     * the boards' rest was the page darkening to .74 at the edge, and the cards and Reparto passed under the icons).
     */
    fun railRest(look: Look, scale: Float): ImageBitmap = cached("railrest-${look.mode}-$scale") {
        railGlass(look, scale, edge = 120f, end = 152f)
    }

    /**
     * The rail open: the same glass to 352, its edge of light there, fading out by 440 (docs/redesign: .rail.open).
     * The boards blur the page behind it; with no blur here it is whole, so the page never shows through it (at 90 %
     * a red logo's ghost still did, the TV, 8 December 2026).
     */
    fun railOpen(look: Look, scale: Float): ImageBitmap = cached("railopen-${look.mode}-$scale") {
        railGlass(look, scale, edge = 352f, end = 440f)
    }

    /**
     * The rail's glass, made whole so that nothing passes under it, yet the app's own material in every mode (the
     * user: opaque, but themed as the rest of Vesper): the boards' panel tint (docs/redesign: .rail.open, Oscuro
     * rgba(16,18,24,.66), Negro rgba(6,7,9,.74), Claro white .93 to .82) over the mode's ground, its sheen lighter
     * at the top, whole to [edge] and fading to nothing at [end], with a hair of light at [edge] that fades
     * towards the screen's top and bottom (.rail.open::after).
     */
    private fun railGlass(look: Look, scale: Float, edge: Float, end: Float): Bitmap {
        val width = size(end, scale)
        val height = size(1080f, scale)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val (tint, top, bottom) = when (look.mode) {
            Mode.CLARO -> Triple(Color(0x00FFFFFF), Color(0xEDFFFFFF), Color(0xD1FFFFFF))
            Mode.NEGRO -> Triple(Color(0xBD060709), Color(0x0FFFFFFF), Color(0x03FFFFFF))
            Mode.OSCURO -> Triple(Color(0xA8101218), Color(0x12FFFFFF), Color(0x05FFFFFF))
        }
        canvas.drawColor(look.ground.toArgb())
        canvas.drawColor(tint.toArgb())
        val sheen = Paint(Paint.DITHER_FLAG)
        sheen.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top.toArgb(), bottom.toArgb(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), sheen)
        // Whole to the edge, then down to nothing
        val mask = Paint(Paint.DITHER_FLAG)
        mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        mask.shader = LinearGradient(edge * scale, 0f, width.toFloat(), 0f, android.graphics.Color.BLACK, 0,
            Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mask)
        val line = if (look.light) Color(0x4D687A96) else Color(0x1FFFFFFF)
        val hair = Paint(Paint.DITHER_FLAG)
        hair.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(line.copy(alpha = 0f).toArgb(), line.toArgb(), line.toArgb(), line.copy(alpha = 0f).toArgb()),
            floatArrayOf(0f, .28f, .72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(edge * scale, 0f, edge * scale + scale.coerceAtLeast(1f), height.toFloat(), hair)
        return bitmap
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
