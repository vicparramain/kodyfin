package com.vesper.tv.shots

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.pxOrElse
import com.vesper.tv.R
import com.vesper.tv.ui.look.Face
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** What a painted picture shows, and its size when a request names none. */
internal enum class Art(val w: Int, val h: Int) {
    BACKDROP(1920, 1080), POSTER(260, 390), CARD(380, 214), STILL(380, 214), LOGO(560, 120), PERSON(240, 360),
    BLUR(480, 270), SERVICE(92, 92), BANNER(346, 194),
    /** A game's picture (words "<console>|<name>|title" or "...|snap"): painted at its console's own size, grown whole. */
    GAME(256, 224)
}

/**
 * The shots' pictures, painted where Coil would download them (docs/pc-shots.md). An address names what to
 * paint: https://shots.invalid/<art>/<seed>/<words>, or any address whose path holds /shots/<art>/<seed>/<words>
 * (TMDb's, built by the app from a path). The seed picks the colours and the shapes, the words are the
 * title a poster or a logo shows; the picture comes at the size the screen asks for. Any other address gets
 * a plain painted picture as well, so nothing ever leaves the computer.
 */
internal object Pictures {
    private const val HOST = "https://shots.invalid"

    fun url(art: Art, seed: Int, words: String = ""): String = HOST + path(art, seed, words)

    /** A path for the app's TMDb addresses (Tmdb.picture, Services.logoUrl). */
    fun path(art: Art, seed: Int, words: String = ""): String =
        "/shots/${art.name.lowercase()}/$seed/" + URLEncoder.encode(words, "UTF-8").replace("+", "%20")

    /** Coil's loader for the shots: every web address painted, anything else (the app's drawables) as usual. */
    fun loader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(Painted(context.applicationContext)) }
        .build()

    private val kept = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 48
    }

    fun paint(context: Context, address: String, width: Int?, height: Int?): Bitmap {
        val at = address.indexOf("/shots/")
        val parts = if (at >= 0) address.substring(at + 7).substringBefore('?').split('/', limit = 3) else emptyList()
        val art = parts.getOrNull(0)?.let { name -> Art.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } } ?: Art.BLUR
        val seed = parts.getOrNull(1)?.toIntOrNull() ?: address.hashCode()
        val words = parts.getOrNull(2)?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
        // At most the screen's size: a request with no size gets the art's own
        val w = (width ?: art.w).coerceIn(8, 1920)
        val h = (height ?: art.h).coerceIn(8, 1080)
        val key = "$art/$seed/$words@${w}x$h"
        synchronized(kept) { kept[key] }?.let { return it }
        val bitmap = when (art) {
            Art.BACKDROP, Art.CARD, Art.STILL -> canvas(w, h) { scene(it, w, h, seed + if (art == Art.STILL) 7 else 0) }
            Art.POSTER -> canvas(w, h) { poster(context, it, w, h, seed, words) }
            Art.LOGO -> logo(context, words, seed, w, h)
            Art.PERSON -> portrait(w, h, seed)
            Art.SERVICE -> canvas(w, h) { badge(context, it, w, h, seed, words) }
            Art.BANNER -> canvas(w, h) { banner(context, it, w, h, seed, words) }
            Art.BLUR -> blurred(w, h, seed)
            Art.GAME -> game(words, seed, width)
        }
        synchronized(kept) { kept[key] = bitmap }
        return bitmap
    }

    /** An app's banner for Inicio's apps row. */
    fun banner(context: Context, label: String, seed: Int): Bitmap =
        paint(context, url(Art.BANNER, seed, label), Art.BANNER.w, Art.BANNER.h)

    private class Colours(val sky: Long, val horizon: Long, val sun: Long, val far: Long, val near: Long)

    private val PALETTES = listOf(
        Colours(0xFF1D1440, 0xFFE8765C, 0xFFFFD9A0, 0xFF6B3A5E, 0xFF1E1226),  // dusk
        Colours(0xFF061A2B, 0xFF1F6F7A, 0xFFDDF3F0, 0xFF134454, 0xFF061017),  // night by the sea
        Colours(0xFF8FB9C9, 0xFFE9E3C9, 0xFFFFF4D6, 0xFF4F7A5A, 0xFF1E3626),  // forest morning
        Colours(0xFF3A2C5C, 0xFFF2A65A, 0xFFFFE3A3, 0xFFB5653A, 0xFF5A2A1C),  // desert
        Colours(0xFF0B2545, 0xFF5DA9E9, 0xFFF1F7FF, 0xFF13315C, 0xFF08172E),  // ocean
        Colours(0xFF12002B, 0xFFB5179E, 0xFFFFC6FF, 0xFF480CA8, 0xFF10002B),  // neon
        Colours(0xFF5C6B8A, 0xFFDCE3EE, 0xFFFFFFFF, 0xFF8C9BB5, 0xFF2D3A52),  // snow
        Colours(0xFF3D1C12, 0xFFD9822B, 0xFFFFE0A8, 0xFF8C3B1D, 0xFF2A0F08),  // autumn
        Colours(0xFF0E2A28, 0xFF4FB69A, 0xFFE6FFF6, 0xFF1D4D44, 0xFF08201B),  // green dawn
        Colours(0xFF1B1B3A, 0xFF693668, 0xFFF2C6DE, 0xFF3A2D5C, 0xFF120E24),  // violet storm
    )

    /**
     * The brightest art Vesper may get, for what is drawn over it (Claro's hero, the clock, a card's shade): a bright midday
     * sky, and a poster nearly all white. The hundred seeds from [BRIGHT_SEEDS] paint them in turn, far from the episodes'
     * stills (a series' seed times a hundred and more).
     */
    private val BRIGHT = listOf(
        Colours(0xFF9FD3FF, 0xFFF7FBFF, 0xFFFFFFFF, 0xFFD9E6EE, 0xFF8FA6B2),  // a bright sky
        Colours(0xFFF6F5F1, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFEDEAE3, 0xFFD6D0C4),  // nearly white
    )

    const val BRIGHT_SEEDS = 90_000

    private fun bright(seed: Int) = seed in BRIGHT_SEEDS until BRIGHT_SEEDS + 100

    private fun colours(seed: Int) =
        if (bright(seed)) BRIGHT[(seed - BRIGHT_SEEDS) % BRIGHT.size] else PALETTES[abs(seed) % PALETTES.size]

    private fun Long.argb(): Int = toInt()

    private fun mix(a: Long, b: Long, t: Float): Int = ColorUtils.blendARGB(a.argb(), b.argb(), t)

    private inline fun canvas(w: Int, h: Int, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    /** A landscape: a sky, a sun with its glow, three ridges and a vignette. */
    private fun scene(c: Canvas, w: Int, h: Int, seed: Int) {
        val p = colours(seed)
        val random = Random(seed)
        val fw = w.toFloat()
        val fh = h.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, fh * 0.75f, p.sky.argb(), p.horizon.argb(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, paint)
        val sx = fw * (0.18f + 0.64f * random.nextFloat())
        val sy = fh * (0.22f + 0.24f * random.nextFloat())
        val sr = min(fw, fh) * (0.07f + 0.07f * random.nextFloat())
        paint.shader = RadialGradient(sx, sy, sr * 4.5f, intArrayOf(ColorUtils.setAlphaComponent(p.sun.argb(), 0x8C),
            ColorUtils.setAlphaComponent(p.sun.argb(), 0)), null, Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, sr * 4.5f, paint)
        paint.shader = null
        paint.color = p.sun.argb()
        c.drawCircle(sx, sy, sr, paint)
        for (i in 0 until 3) {
            val base = fh * (0.6f + 0.13f * i)
            val amplitude = fh * (0.11f - 0.025f * i)
            val f1 = (1.2f + random.nextFloat() * 2.2f) * 2f * PI.toFloat() / fw
            val f2 = (4f + random.nextFloat() * 5f) * 2f * PI.toFloat() / fw
            val p1 = random.nextFloat() * 6.28f
            val p2 = random.nextFloat() * 6.28f
            val ridge = Path().apply {
                moveTo(0f, fh)
                var x = 0f
                while (x <= fw + 1f) {
                    lineTo(x, base - amplitude * (0.65f * sin(x * f1 + p1) + 0.35f * sin(x * f2 + p2)))
                    x += fw / 120f
                }
                lineTo(fw, fh)
                close()
            }
            val t = i / 2f
            paint.shader = LinearGradient(0f, base - amplitude, 0f, fh, mix(p.far, p.near, t),
                mix(p.far, p.near, min(1f, t + 0.4f)), Shader.TileMode.CLAMP)
            c.drawPath(ridge, paint)
        }
        // The bright ones stay bright to their corners
        if (bright(seed)) return
        paint.shader = RadialGradient(fw / 2f, fh / 2f, max(fw, fh) * 0.75f, intArrayOf(0, 0x73000000), floatArrayOf(0.5f, 1f),
            Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, paint)
    }

    private fun serif(context: Context): Typeface = context.resources.getFont(R.font.instrument_serif)

    /** The app's Manrope at [weight], its variable font's axis set on the paint. */
    private fun Paint.manrope(context: Context, weight: Int) {
        typeface = context.resources.getFont(R.font.manrope_variable)
        fontVariationSettings = "'wght' $weight"
    }

    /** A film's poster: its landscape, darker at the foot, and its name over it. */
    private fun poster(context: Context, c: Canvas, w: Int, h: Int, seed: Int, words: String) {
        scene(c, w, h, seed)
        val bright = bright(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // A white poster keeps its foot white, its name in ink
        if (!bright) {
            paint.shader = LinearGradient(0f, h * 0.45f, 0f, h.toFloat(), 0, 0xD9000000.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
        if (words.isEmpty()) return
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = serif(context)
            color = if (bright) 0xFF1E1E22.toInt() else 0xFFFFFFFF.toInt()
            textSize = w * 0.15f
        }
        val margin = (w * 0.08f).toInt()
        val layout = StaticLayout.Builder.obtain(words, 0, words.length, text, w - 2 * margin)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 0.9f).build()
        c.save()
        c.translate(margin.toFloat(), h - margin - layout.height.toFloat())
        layout.draw(c)
        c.restore()
    }

    /** A title's logo: its name in white, cut to the words' own box and fitted to the size asked for. */
    private fun logo(context: Context, words: String, seed: Int, maxW: Int, maxH: Int): Bitmap {
        val name = words.ifEmpty { "Vesper" }
        val serifName = abs(seed) % 3 != 1
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            if (serifName) typeface = serif(context) else manrope(context, 800)
            color = if (abs(seed) % 4 == 3) mix(colours(seed).sun, 0xFFFFFFFF, 0.4f) else 0xFFFFFFFF.toInt()
            textSize = 100f
            if (!serifName) letterSpacing = 0.06f
        }
        val shown = if (serifName) name else name.uppercase()
        // Long names on two lines, as many logos are
        val lines = if (shown.length > 16 && ' ' in shown) {
            val middle = shown.length / 2
            val cut = (0 until shown.length).filter { shown[it] == ' ' }.minBy { abs(it - middle) }
            listOf(shown.substring(0, cut), shown.substring(cut + 1))
        } else listOf(shown)
        val metrics = paint.fontMetrics
        val lineH = (metrics.descent - metrics.ascent) * 0.92f
        val naturalW = lines.maxOf { paint.measureText(it) } + 8f
        val naturalH = lineH * lines.size + 8f
        val scale = min(maxW / naturalW, maxH / naturalH)
        val bitmap = Bitmap.createBitmap(ceil(naturalW * scale).toInt().coerceAtLeast(1), ceil(naturalH * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.scale(scale, scale)
        paint.setShadowLayer(6f, 0f, 2f, 0x59000000)
        lines.forEachIndexed { index, line ->
            val x = (naturalW - paint.measureText(line)) / 2f
            c.drawText(line, x, 4f + lineH * index - metrics.ascent * 0.96f, paint)
        }
        return bitmap
    }

    /** Skin and hair for the painted people, picked by the seed. */
    private val SKINS = listOf(0xFFF1C9A5, 0xFFD9A47E, 0xFFB57A55, 0xFF8D5A3B, 0xFFE8B896, 0xFF6E4630)
    private val HAIRS = listOf(0xFF2B1D14, 0xFF4A3121, 0xFF151210, 0xFF8A5A2E, 0xFFB9B2A8, 0xFF3A2A20)
    /** How far down each painted portrait's eyes sit, as a part of its height: real portraits frame faces higher or lower. */
    private val FACES = listOf(.24f, .30f, .35f, .40f, .28f)
    /** A painted head's width and its eyes' distance, as parts of the portrait's width. */
    private const val HEAD_W = .36f
    private const val EYES_APART = .4f * HEAD_W

    /**
     * Where [address]'s portrait has its face, as Android's detector would find it on the TV (FaceFinder.standIn: Robolectric
     * runs no detector). Null for any other picture.
     */
    fun face(address: String): Face? {
        val at = address.indexOf("/shots/")
        if (at < 0) return null
        val parts = address.substring(at + 7).substringBefore('?').split('/', limit = 3)
        if (!parts.getOrNull(0).equals(Art.PERSON.name, ignoreCase = true)) return null
        val seed = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return Face(.5f, FACES[abs(seed) % FACES.size], EYES_APART)
    }

    /**
     * Someone's photo as Jellyfin answers it: TMDb's portrait, 2:3 whatever square the app asks for (Jellyfin's fill keeps
     * the whole picture, and the app crops it), one in five square, as some people's are. A head and shoulders over their
     * colours, the face higher or lower by the seed, so the shots show how each place frames it.
     */
    private fun portrait(width: Int, height: Int, seed: Int): Bitmap {
        val w = max(width, height).coerceIn(8, 1080)
        val h = if (abs(seed) % 5 == 4) w else (w * 1.5f).toInt()
        return canvas(w, h) { c ->
            val p = colours(seed)
            val fw = w.toFloat()
            val fh = h.toFloat()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 0f, fh, mix(p.far, 0xFF808080, 0.35f), mix(p.near, 0xFF000000, 0.25f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, fw, fh, paint)
            paint.shader = null
            val skin = SKINS[abs(seed) % SKINS.size].argb()
            val hair = HAIRS[abs(seed / 3) % HAIRS.size].argb()
            val eyes = fh * FACES[abs(seed) % FACES.size]
            val headW = fw * HEAD_W
            val headH = fw * 0.47f
            val cx = fw / 2f
            // The head's box, the eyes a little above its middle
            val top = eyes - headH * 0.45f
            val head = RectF(cx - headW / 2, top, cx + headW / 2, top + headH)
            // Shoulders and neck first, the head over them
            paint.color = mix(p.horizon, 0xFF202020, 0.55f)
            c.drawRoundRect(RectF(fw * 0.08f, head.bottom + headH * 0.18f, fw * 0.92f, fh + fw * 0.4f), fw * 0.22f, fw * 0.22f, paint)
            paint.color = ColorUtils.blendARGB(skin, 0xFF000000.toInt(), 0.12f)
            c.drawRect(RectF(cx - headW * 0.22f, head.bottom - headH * 0.1f, cx + headW * 0.22f, head.bottom + headH * 0.3f), paint)
            // Hair behind the head's top, the face, the hair's fringe
            paint.color = hair
            c.drawOval(RectF(head.left - headW * 0.08f, head.top - headH * 0.08f, head.right + headW * 0.08f, head.top + headH * 0.62f), paint)
            paint.color = skin
            c.drawOval(RectF(head.left, head.top + headH * 0.1f, head.right, head.bottom), paint)
            paint.color = hair
            c.drawArc(RectF(head.left, head.top, head.right, head.top + headH * 0.5f), 180f, 180f, true, paint)
            // Eyes and mouth
            paint.color = 0xFF1A1410.toInt()
            val eyeW = headW * 0.13f
            val eyeH = headW * 0.08f
            for (side in listOf(-1f, 1f)) {
                val ex = cx + side * headW * 0.2f
                c.drawOval(RectF(ex - eyeW / 2, eyes - eyeH / 2, ex + eyeW / 2, eyes + eyeH / 2), paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, headW * 0.035f)
            paint.strokeCap = Paint.Cap.ROUND
            val mouth = eyes + headH * 0.27f
            c.drawArc(RectF(cx - headW * 0.15f, mouth - headH * 0.06f, cx + headW * 0.15f, mouth + headH * 0.04f), 20f, 140f, false, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** A service's logo: its initial on its colour. */
    private fun badge(context: Context, c: Canvas, w: Int, h: Int, seed: Int, words: String) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = mix(colours(seed).horizon, 0xFF000000, 0.15f)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), w * 0.22f, h * 0.22f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        paint.manrope(context, 800)
        paint.textSize = h * 0.5f
        paint.textAlign = Paint.Align.CENTER
        c.drawText(words.take(1).ifEmpty { "S" }.uppercase(), w / 2f, h / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    /** An app's banner: its name over its colours. */
    private fun banner(context: Context, c: Canvas, w: Int, h: Int, seed: Int, words: String) {
        val p = colours(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), p.near.argb(), mix(p.horizon, p.near, 0.35f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = 0xFFFFFFFF.toInt()
        paint.manrope(context, 700)
        paint.textSize = h * 0.2f
        paint.textAlign = Paint.Align.CENTER
        c.drawText(words, w / 2f, h / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    /**
     * A game's picture as GamesKeeper keeps one: painted at its console's own size, pixel by pixel, then grown by a whole
     * factor with no smoothing (about 480 wide for a card, 1000 for a request as large as the screen). [words] name the
     * console, the game and what it shows: its title screen ("title"), or a moment of play ("snap").
     */
    private fun game(words: String, seed: Int, width: Int?): Bitmap {
        val parts = words.split('|')
        val console = parts.getOrNull(0).orEmpty()
        val name = parts.getOrNull(1).orEmpty().ifEmpty { "Vesper" }
        val (w, h) = when (console) {
            "gb", "gbc" -> 160 to 144
            "gba" -> 240 to 160
            "md" -> 320 to 224
            "nes" -> 256 to 240
            else -> 256 to 224
        }
        val inks = gameInks(console, seed)
        val small = canvas(w, h) { if (parts.getOrNull(2) == "snap") gameSnap(it, w, h, seed, inks) else gameTitle(it, w, h, seed, inks, name) }
        val target = if ((width ?: 0) > 1000) 1000 else 480
        val factor = max(1, (target + w / 2) / w)
        return Bitmap.createScaledBitmap(small, w * factor, h * factor, false)
    }

    /** A game's five inks, darkest first: the Game Boy's four greens, else the seed's palette. */
    private fun gameInks(console: String, seed: Int): IntArray {
        if (console == "gb") return intArrayOf(0xFF0F380F.argb(), 0xFF306230.argb(), 0xFF8BAC0F.argb(), 0xFF9BBC0F.argb(), 0xFFC4DE7A.argb())
        val p = colours(seed)
        return intArrayOf(p.near.argb(), p.far.argb(), p.sky.argb(), p.horizon.argb(), p.sun.argb())
    }

    /** A title screen: bands of sky with stars, blocky hills, the game's name in big letters and PRESS START under it. */
    private fun gameTitle(c: Canvas, w: Int, h: Int, seed: Int, inks: IntArray, name: String) {
        val random = Random(seed)
        val paint = Paint()
        val bands = 6
        for (i in 0 until bands) {
            paint.color = ColorUtils.blendARGB(inks[2], inks[3], i / (bands - 1f))
            c.drawRect(0f, (h * .7f * i / bands), w.toFloat(), (h * .7f * (i + 1) / bands) + 1, paint)
        }
        paint.color = inks[4]
        repeat(w / 5) {
            val x = random.nextInt(w).toFloat()
            val y = random.nextInt((h * .45f).toInt()).toFloat()
            c.drawRect(x, y, x + 1, y + 1, paint)
        }
        // Hills in steps, then the ground
        val step = if (w >= 240) 8 else 4
        var x = 0
        while (x < w) {
            val top = h * .62f + (random.nextInt(5) - 2) * step
            paint.color = inks[1]
            c.drawRect(x.toFloat(), top, (x + step * 2).toFloat(), h.toFloat(), paint)
            x += step * 2
        }
        paint.color = inks[0]
        c.drawRect(0f, h * .78f, w.toFloat(), h.toFloat(), paint)
        // The name, as big as fits, on two lines if long, with its dark shadow
        val text = Paint().apply {
            isAntiAlias = false
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val lines = if (name.length > 10 && ' ' in name) {
            val middle = name.length / 2
            val cut = name.indices.filter { name[it] == ' ' }.minBy { abs(it - middle) }
            listOf(name.substring(0, cut), name.substring(cut + 1))
        } else listOf(name)
        text.textSize = 100f
        val widest = lines.maxOf { text.measureText(it.uppercase()) }
        text.textSize = min(h * .15f, 100f * w * .88f / widest).toInt().toFloat()
        val lineH = text.textSize * 1.1f
        val top = h * .3f - lineH * (lines.size - 1) / 2f
        lines.forEachIndexed { index, line ->
            val shown = line.uppercase()
            val lx = ((w - text.measureText(shown)) / 2f).toInt().toFloat()
            val ly = (top + lineH * index).toInt().toFloat()
            text.color = inks[0]
            c.drawText(shown, lx + 1, ly + 1, text)
            c.drawText(shown, lx + 2, ly + 2, text)
            text.color = inks[4]
            c.drawText(shown, lx, ly, text)
        }
        text.textSize = (h * .06f).toInt().coerceAtLeast(7).toFloat()
        text.color = inks[4]
        val press = "PRESS START"
        c.drawText(press, ((w - text.measureText(press)) / 2f).toInt().toFloat(), (h * .9f).toInt().toFloat(), text)
    }

    /** A moment of play: a sky in bands, clouds, the ground's tiles, a platform, coins, the hero and the score along the top. */
    private fun gameSnap(c: Canvas, w: Int, h: Int, seed: Int, inks: IntArray) {
        val random = Random(seed)
        val paint = Paint()
        val tile = if (w >= 240) 16 else 8
        for (i in 0 until 3) {
            paint.color = ColorUtils.blendARGB(inks[2], inks[3], i / 2f)
            c.drawRect(0f, (h * .25f * i), w.toFloat(), (h * .25f * (i + 1)), paint)
        }
        paint.color = inks[3]
        c.drawRect(0f, h * .75f, w.toFloat(), h.toFloat(), paint)
        // Clouds of blocks
        paint.color = inks[4]
        repeat(3) {
            val cx = random.nextInt(w).toFloat()
            val cy = (tile * 2 + random.nextInt(tile * 3)).toFloat()
            c.drawRect(cx, cy, cx + tile * 3, cy + tile / 2f, paint)
            c.drawRect(cx + tile / 2f, cy - tile / 2f, cx + tile * 2, cy, paint)
        }
        // The ground: two rows of tiles, each lit along its top and shaded along its foot
        val ground = h - tile * 2
        var x = 0
        while (x < w) {
            for (row in 0 until 2) {
                val y = ground + row * tile
                paint.color = inks[1]
                c.drawRect(x.toFloat(), y.toFloat(), (x + tile).toFloat(), (y + tile).toFloat(), paint)
                paint.color = if (row == 0) inks[3] else inks[2]
                c.drawRect(x.toFloat(), y.toFloat(), (x + tile).toFloat(), (y + tile / 8f), paint)
                paint.color = inks[0]
                c.drawRect(x.toFloat(), (y + tile - tile / 8f), (x + tile).toFloat(), (y + tile).toFloat(), paint)
                c.drawRect((x + tile - tile / 8f), y.toFloat(), (x + tile).toFloat(), (y + tile).toFloat(), paint)
            }
            x += tile
        }
        // A platform with coins over it
        val px = (w * (.45f + .15f * random.nextFloat())).toInt() / tile * tile
        val py = ground - tile * 4
        for (i in 0 until 4) {
            paint.color = inks[1]
            c.drawRect((px + i * tile).toFloat(), py.toFloat(), (px + (i + 1) * tile).toFloat(), (py + tile).toFloat(), paint)
            paint.color = inks[0]
            c.drawRect((px + i * tile).toFloat(), (py + tile - tile / 8f), (px + (i + 1) * tile).toFloat(), (py + tile).toFloat(), paint)
        }
        paint.color = inks[4]
        for (i in 0 until 3) {
            val cx = px + tile / 2f + i * tile * 1.3f
            c.drawRect(cx, py - tile * 1.4f, cx + tile / 2f, py - tile * .6f, paint)
        }
        // The hero: a head, a body and two feet, on the ground
        val hx = (w * .22f).toInt().toFloat()
        val unit = tile / 8f
        paint.color = inks[4]
        c.drawRect(hx + unit * 2, ground - unit * 14, hx + unit * 6, ground - unit * 10, paint)
        paint.color = inks[0]
        c.drawRect(hx + unit * 4, ground - unit * 13, hx + unit * 5, ground - unit * 12, paint)
        paint.color = ColorUtils.blendARGB(inks[4], inks[1], .5f)
        c.drawRect(hx + unit, ground - unit * 10, hx + unit * 7, ground - unit * 4, paint)
        paint.color = inks[0]
        c.drawRect(hx + unit, ground - unit * 4, hx + unit * 3, ground.toFloat(), paint)
        c.drawRect(hx + unit * 5, ground - unit * 4, hx + unit * 7, ground.toFloat(), paint)
        // The score along the top, with its shadow
        val text = Paint().apply {
            isAntiAlias = false
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = (h * .07f).toInt().coerceAtLeast(7).toFloat()
        }
        val score = "SCORE %06d".format((seed * 1370) % 1_000_000) + "   x" + (1 + abs(seed) % 4)
        val sy = (tile + text.textSize).toInt().toFloat()
        text.color = inks[0]
        c.drawText(score, (tile / 2 + 1).toFloat(), sy + 1, text)
        text.color = inks[4]
        c.drawText(score, (tile / 2).toFloat(), sy, text)
    }

    /** A backdrop small and soft, as Jellyfin's blurred ones are. */
    private fun blurred(w: Int, h: Int, seed: Int): Bitmap {
        val tiny = canvas(48, 27) { scene(it, 48, 27, seed) }
        val soft = Bitmap.createScaledBitmap(tiny, 192, 108, true)
        return Bitmap.createScaledBitmap(soft, w, h, true)
    }

    private class Painted(private val context: Context) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val address = when (val data = chain.request.data) {
                is String -> data
                is coil3.Uri, is android.net.Uri -> data.toString()
                else -> return chain.proceed()
            }
            if (!address.startsWith("http")) return chain.proceed()
            val width = chain.size.width.pxOrElse { -1 }.takeIf { it > 0 }
            val height = chain.size.height.pxOrElse { -1 }.takeIf { it > 0 }
            // The request's own steps, as Coil's engine runs them after a download (a person's photo cut to its face)
            val bitmap = chain.request.transformations.fold(paint(context, address, width, height)) { picture, step ->
                step.transform(picture, chain.size)
            }
            return SuccessResult(image = bitmap.asImage(), request = chain.request, dataSource = DataSource.MEMORY)
        }
    }
}
