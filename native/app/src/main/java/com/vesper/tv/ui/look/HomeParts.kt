package com.vesper.tv.ui.look

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/*
 * Vesper Home's Inicio pieces that the kit (Cinema.kt) has not (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon
 * Home Kit contributors and Vesper Home contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): its Glass.Panel
 * as the top bar and the dock draw it, its Shade's fade, the shelves' scrim, the top bar's round buttons and moon chip,
 * the dock's places, the services' tiles and the spotlight's dots, from its HomeActivity, Glass and Shade, written again
 * here for Compose. Its sizes are its dp on a 960-wide screen; ours are twice them on the Board's 1920.
 */

/** Inicio's measures as Vesper Home's (HomeActivity, its side margin of 64 dp: [Cinema.EDGE]), in board pixels. */
object Home {
    /** The top bar: its top (26 + (EDGE - 48) / 2 dp) and height; its parts 8 dp apart. */
    const val BAR_TOP = 68
    const val BAR_H = 56
    const val BAR_GAP = 16
    /** Under the dock's line, the column's foot (22 + (EDGE - 48) / 2 dp). */
    const val FOOT = 60
    /** The spotlight at rest and compact over the open shelves (HomeActivity.updateHeroCompact), and the gap under it. */
    const val HERO_H = 360
    const val HERO_COMPACT_H = 224
    const val HERO_GAP = 36
    const val HERO_COMPACT_GAP = 12
    /** The spotlight's logo at most (heroLogo: 440 dp wide, 86 dp high for the trend, 92 for a card, 50 compact). */
    const val LOGO_W = 880
    const val LOGO_H = 172
    const val LOGO_COMPACT_H = 100
    /** The spotlight's words at most (heroTitle, heroLine: 560 dp). */
    const val TEXT_W = 1120
    /** The dock's tiles (38 dp art in a 3 dp frame), their gap, the pill's padding and corners (buildCinemaDock). */
    const val TILE = 88
    const val TILE_GAP = 8
    const val DOCK_PAD_X = 22
    const val DOCK_PAD_Y = 14
    const val DOCK_R = 40
    const val DOCK_PILL_H = TILE + 2 * DOCK_PAD_Y
    /** The line under the dock: 8 dp under it, one line of 21 px (Vesper Home's 9.5 sp read small from the sofa: look.md, rule 2). */
    const val CAPTION_TOP = 16
    const val CAPTION_H = 32
    /** The dock's foot, and where the spotlight ends over it at rest. */
    const val DOCK_BOTTOM = 1080 - FOOT - CAPTION_H - CAPTION_TOP
    const val DOCK_TOP = DOCK_BOTTOM - DOCK_PILL_H
    const val HERO_BOTTOM = DOCK_TOP - HERO_GAP
    /** The compact spotlight over the open shelves, and the shelves' top under it (three shelves fit, as Vesper Home's). */
    const val HERO_COMPACT_TOP = 244
    const val SHELVES_TOP = HERO_COMPACT_TOP + HERO_COMPACT_H + HERO_COMPACT_GAP
    /**
     * A shelf: its heading's line (the kit's [RowHeading], every row's, 52 high), the room over and under its cards
     * (HomeActivity.row: 6 and 8 dp), the gap after it.
     */
    const val HEADING_H = ROW_HEADING_H
    const val ROW_TOP = 12
    const val ROW_BOTTOM = 16
    const val SHELF_TAIL = 12
    /** The services' tiles' glass, at rest and focused (HomeActivity: SVC_FILL, SVC_FILL_FOCUS). */
    val serviceFill = Color(0x12FFFFFF)
    val serviceFillFocus = Color(0x24FFFFFF)
    /** The dock's glass: nearly clear (Glass.Panel 0x0A0C121A with a blur of 34). */
    val dockTint = Color(0x0A0C121A)
    const val DOCK_BLUR = 34
    /**
     * The top bar's capsules and round buttons (look.md, rule 6): clear glass, the artwork frosted through it at [BAR_FROST]
     * of 255 under a faint [barTint], with the quiet sheen and light rim of a thin panel ([BAR_FINISH]) and no dark ring
     * outside it. Vesper Home's TOP_GLASS (62 % of a blue-black) and TOP_BAR_EDGE drew heavy dark discs with a dark ring on
     * the TV (the household, 13 December 2026: «se ven un poco raras»); its own screenshot shows them nearly clear.
     */
    val barTint = Color(0x400C1016)
    const val BAR_FROST = 200
    const val BAR_FINISH = 14
}

/** Where a panel lies in the window, for its part of the frost (Frost.kt's own, for the panels here). */
@Stable
private class PanelSpot {
    var left by mutableStateOf(0f)
    var top by mutableStateOf(0f)
    var scale by mutableStateOf(1f)
    var window by mutableStateOf(IntSize.Zero)

    fun place(at: LayoutCoordinates) {
        val origin = at.localToRoot(Offset.Zero)
        val far = at.localToRoot(Offset(at.size.width.toFloat(), 0f))
        left = origin.x
        top = origin.y
        scale = if (at.size.width > 0) (far.x - origin.x) / at.size.width else 1f
        window = at.findRootCoordinates().size
    }
}

/** Glass.Panel's look of the frost: a little more saturated, then 78 to 80 % with a touch of light (its ColorMatrix). */
private val FROST_TONE: ColorFilter = run {
    val saturation = ColorMatrix().apply { setToSaturation(1.12f) }
    val tone = ColorMatrix(floatArrayOf(
        .78f, 0f, 0f, 0f, 4f,
        0f, .78f, 0f, 0f, 4f,
        0f, 0f, .80f, 0f, 6f,
        0f, 0f, 0f, 1f, 0f))
    saturation.timesAssign(tone)
    ColorFilter.colorMatrix(saturation)
}

/**
 * Vesper Home's glass panel (Glass.Panel) as its top bar and dock draw it: the frost seen through it at [blur] of 255
 * ([LocalFrost], none over video), its [tint] (denser where there is no frost), the sheen from the top and the light
 * rim along its edge, strong as [finish] (its blur, unless told) makes them; [edge] a dark hairline outside the rim.
 * [shown] fades all of it (a focused piece's glass gives way to its focus). Its outline and gradients are made once a size
 * ([drawWithCache]): drawn again each frame while the frost changes or a focus comes, it makes nothing as it draws.
 */
fun Modifier.homeGlass(radius: Dp, tint: Color, blur: Int, edge: Color = Color.Transparent, finish: Int = blur,
                       shown: () -> Float = { 1f }): Modifier =
    composed {
        val frost = LocalFrost.current
        val spot = remember { PanelSpot() }
        onGloballyPositioned { spot.place(it) }.drawWithCache {
            val r = radius.toPx()
            val corner = CornerRadius(r)
            val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }
            val panel = PanelFinish(size, r, finish, edge, 1.9.dp.toPx())
            val bare = lerp(tint, Color(0xE0101216), .6f)
            onDrawBehind {
                val alpha = shown()
                if (alpha <= .01f) return@onDrawBehind
                val frosted = frost != null && (frost.now != null || frost.before != null) && spot.window != IntSize.Zero
                if (frosted) frostIn(frost, spot, outline, blur / 255f * alpha)
                drawRoundRect(if (frosted) tint else bare, cornerRadius = corner, alpha = alpha)
                with(panel) { lay(alpha) }
            }
        }
    }

/** The frost under a panel at [alpha], its own part of it within [outline], in Glass.Panel's tone. */
private fun DrawScope.frostIn(frost: Frost, spot: PanelSpot, outline: Path, alpha: Float) {
    val now = frost.now
    val before = frost.before
    val mix = frost.mix
    val offset = IntOffset((-spot.left / spot.scale).roundToInt(), (-spot.top / spot.scale).roundToInt())
    val whole = IntSize((spot.window.width / spot.scale).roundToInt(), (spot.window.height / spot.scale).roundToInt())
    clipPath(outline) {
        before?.let {
            drawImage(it, dstOffset = offset, dstSize = whole, alpha = Frost.underAlpha(alpha, mix, alone = now == null),
                colorFilter = FROST_TONE, filterQuality = FilterQuality.Low)
        }
        now?.let {
            drawImage(it, dstOffset = offset, dstSize = whole, alpha = alpha * mix, colorFilter = FROST_TONE,
                filterQuality = FilterQuality.Low)
        }
    }
}

/**
 * Glass.Panel's finish for a panel of [size]: the sheen (light at the top, a little at the foot) and the rim, a diagonal
 * of light along the edge [line] wide, both as strong as the panel's [blur] makes them; [edge] the dark hairline outside
 * the rim. Made once a size; [draw] lays it at the panel's alpha.
 */
private class PanelFinish(size: Size, radius: Float, blur: Int, private val edge: Color, private val line: Float) {
    private val strength = when {
        blur < 30 -> .35f
        blur < 90 -> .58f
        else -> 1f
    }
    private val corner = CornerRadius(radius)
    // Baked and stretched (Baked.glassSheen): a live gradient over the dock and each of its tiles every frame cost the TV's
    // GPU dearly (14 December 2026)
    private val sheen = sheenBrush(strength)
    private val inset = if (edge.alpha > 0f) line * 1.5f else line / 2
    private val rim = Brush.linearGradient(
        0f to white(if (strength < .45f) .36f else if (strength < 1f) .46f else .58f),
        .52f to white(if (strength < .45f) .10f else .12f),
        1f to white(if (strength < .45f) .18f else if (strength < 1f) .22f else .28f),
        start = Offset.Zero, end = Offset(size.width * .65f, size.height))
    private val rimAt = Offset(inset, inset)
    private val rimSize = Size(size.width - 2 * inset, size.height - 2 * inset)
    private val rimCorner = CornerRadius((radius - inset).coerceAtLeast(0f))
    private val edgeAt = Offset(line / 2, line / 2)
    private val edgeSize = Size(size.width - line, size.height - line)
    private val edgeCorner = CornerRadius(radius - line / 2)
    private val stroke = Stroke(line)

    fun DrawScope.lay(alpha: Float) {
        drawRoundRect(sheen, cornerRadius = corner, alpha = alpha)
        if (edge.alpha > 0f) drawRoundRect(edge, topLeft = edgeAt, size = edgeSize, cornerRadius = edgeCorner, style = stroke, alpha = alpha)
        drawRoundRect(rim, topLeft = rimAt, size = rimSize, cornerRadius = rimCorner, style = stroke, alpha = alpha)
    }

    private fun white(a: Float) = Color.White.copy(alpha = a.coerceIn(0f, 1f))
}

/**
 * The top bar's glass, a capsule of [radius]: clear and frosted ([Home.barTint], [Home.BAR_FROST]), its rim a thin
 * panel's; [shown] its share as the focus comes (the focus glass takes its place).
 */
fun Modifier.topGlass(radius: Dp, shown: () -> Float = { 1f }): Modifier =
    homeGlass(radius, Home.barTint, Home.BAR_FROST, finish = Home.BAR_FINISH, shown = shown)

/** OK on a piece, its long press where it has one; [onFocus] hears the focus come and go; at an edge, it bumps ([bumps]). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pressed(onClick: () -> Unit, onLongClick: (() -> Unit)?, onFocus: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return bumps().onFocusChanged { onFocus(it.isFocused) }.then(
        if (onLongClick == null) Modifier.clickable(source, null, onClick = onClick)
        else Modifier.combinedClickable(source, null, onLongClick = onLongClick, onClick = onClick),
    )
}

/** The words over artwork in the top bar keep Vesper Home's small shadow (3 dp, 1 dp down, half black). */
private val BAR_SHADOW = androidx.compose.ui.graphics.Shadow(Color(0x80000000), Offset(0f, 2f), 6f)

/** The top bar's words: Manrope in white at [size], over Vesper Home's small shadow, so they read over any artwork. */
fun barWords(size: Int, tracking: Float = 0f, tabular: Boolean = false): TextStyle =
    manrope(size, 600, Cinema.text, tracking = tracking, tabular = tabular).copy(shadow = BAR_SHADOW)

/** The top bar's glyphs' shadow: the glyph again in black, [GLYPH_SHADOW_ALPHA] of it, 2 px under it. */
private val GLYPH_SHADOW = ColorFilter.tint(Color.Black)
private const val GLYPH_SHADOW_ALPHA = .45f

/**
 * A glyph of the top bar, white over its own soft shadow as the bar's words are ([barWords]): clear glass over a light
 * sky leaves a bare white glyph faint.
 */
@Composable
fun BarGlyph(icon: ImageVector, size: Dp, color: Color = Cinema.text, modifier: Modifier = Modifier) {
    val painter = rememberVectorPainter(icon)
    val tint = remember(color) { ColorFilter.tint(color) }
    Spacer(modifier.size(size).drawBehind {
        translate(top = 2.dp.toPx()) { with(painter) { draw(this@drawBehind.size, GLYPH_SHADOW_ALPHA, GLYPH_SHADOW) } }
        with(painter) { draw(this@drawBehind.size, colorFilter = tint) }
    })
}

/**
 * A round button of the top bar (HomeActivity.glassIconButton): its glyph on clear glass; focused, Vesper Home's focus
 * glass in its place and 6 % larger, its focus read only where it is drawn. [modifier] takes its keys and focus properties.
 */
@Composable
fun TopButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    TopButtonFace(icon, { p.value }, modifier.semantics { contentDescription = label }.pressed(onClick, null) { focused = it; onFocused(it) })
}

/** [TopButtonFace] at a still focus [p] (the kit's shots). */
@Composable
internal fun TopButtonFace(icon: ImageVector, p: Float, modifier: Modifier = Modifier) = TopButtonFace(icon, { p }, modifier)

@Composable
internal fun TopButtonFace(icon: ImageVector, p: () -> Float, modifier: Modifier = Modifier) {
    Box(modifier
        .size(Home.BAR_H.dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p(); scaleX = s; scaleY = s }
        .topGlass((Home.BAR_H / 2).dp) { 1f - p() }
        .drawBehind { cinemaGlass(size.height / 2, p()) },
        contentAlignment = Alignment.Center) {
        BarGlyph(icon, 26.dp)
    }
}

/**
 * The moon chip beside the clock's capsule while a sleep timer runs (HomeActivity's sleepChip): the moon and the time it
 * ends ("Hasta las 23:30") on the top bar's glass; focused, the focus glass. OK opens its menu.
 */
@Composable
fun SleepChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Row(modifier
        .semantics { contentDescription = text }
        .pressed(onClick, null) { focused = it; onFocused(it) }
        .height(Home.BAR_H.dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .topGlass((Home.BAR_H / 2).dp) { 1f - p }
        .drawBehind { cinemaGlass(size.height / 2, p) }
        .padding(start = 22.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BarGlyph(Icons.moon, 26.dp)
        Spacer(Modifier.width(12.dp))
        BasicText(text, style = barWords(27), maxLines = 1)
    }
}

/** A place of Vesper's on a dock tile (the All apps tile's way: its glyph on glass). */
@Composable
fun BoxScope.PlaceTileArt(icon: ImageVector) {
    Box(Modifier.matchParentSize().background(Color(0x1DFFFFFF)), contentAlignment = Alignment.Center) {
        Icon(icon, Cinema.text, 36.dp)
    }
}

/**
 * A tile of the services' shelf (HomeActivity.fillServices), here any shelf of tiles: its picture, else clear glass with
 * its name; the name over the picture's foot whether focused or not, as a tile says nothing else; with the focus a lighter
 * glass, the ring and 6 % larger. [art] fills the tile, under its scrim.
 */
@Composable
fun ServiceTile(name: String, line: String?, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {},
                art: (@Composable BoxScope.() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Box(modifier
        .pressed(onClick, null) { focused = it; onFocused(it) }
        .size((Cinema.TILE_W + 2 * Cinema.PAD).dp, (Cinema.TILE_H + 2 * Cinema.PAD).dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .drawWithContent { drawContent(); cinemaRing(28.dp.toPx(), p) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(Cinema.TILE_W.dp, Cinema.TILE_H.dp).clip(RoundedCornerShape(22.dp))
            .drawBehind {
                val r = 22.dp.toPx()
                drawRoundRect(lerp(Home.serviceFill, Home.serviceFillFocus, p), cornerRadius = CornerRadius(r))
                innerRing(Cinema.hairline, r, 2.dp.toPx())
            }) {
            if (art != null) {
                art()
                Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(76.dp)
                    .background(Brush.verticalGradient(listOf(Color(0x0006080E), Color(0xD906080E)))))
                Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                    BasicText(name, style = manrope(23, 800, Cinema.text).copy(shadow = Cinema.shadow), maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    if (line != null) {
                        BasicText(line, style = manrope(20, 500, Cinema.text.copy(alpha = .84f)).copy(shadow = Cinema.shadow),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                BasicText(name, Modifier.align(Alignment.Center).padding(horizontal = 8.dp),
                    style = manrope(24, 800, Cinema.text).copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ----- baked layers -------------------------------------------------------------------------------------------------

/** The baked layers by key, made once each (a theme's fade, the shelves' scrim). */
private object HomeBaked {
    private val made = HashMap<String, ImageBitmap>()

    @Synchronized
    fun of(key: String, make: () -> Bitmap): ImageBitmap = made.getOrPut(key) { make().also { it.prepareToDraw() }.asImageBitmap() }
}

/** 0 below [a], 1 above [b], an S-curve between (Shade.ease). */
private fun ease(a: Float, b: Float, x: Float): Float {
    val t = (x - a) / (b - a)
    return when {
        t <= 0f -> 0f
        t >= 1f -> 1f
        else -> t * t * (3f - 2f * t)
    }
}

/** A 4x4 ordered dither of one 8-bit step, so a long faint fade shows no bands (Shade.DITHER). */
private val DITHER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5).map { (it + .5f) / 16f - .5f }

private fun byteOf(alpha: Float, x: Int, y: Int): Int = (alpha * 255f + DITHER[(y and 3) * 4 + (x and 3)]).roundToInt().coerceIn(0, 255)

/**
 * The fade between the artwork and Inicio (Vesper Home's Shade.bakeBase), in the theme's ground: strong at the left edge
 * and gone by 62 % of the width, so the artwork's subject stays lit; a light touch at the top for the top bar; from the
 * middle down, nearly whole at the foot for the dock and the shelves. Baked at half the screen once a theme, stretched.
 */
fun homeShade(look: Look): ImageBitmap = HomeBaked.of("shade-${look.theme}") { shade(look) { fx -> .86f * (1f - ease(0f, .62f, fx)) } }

/** [homeShade]'s picture with its left's fade [left] (at a fraction of the width); its top's touch and its foot's Inicio's. */
private fun shade(look: Look, left: (Float) -> Float): Bitmap {
    val w = 960
    val h = 540
    val rgb = look.ground.toArgb() and 0x00FFFFFF
    val edge = FloatArray(w) { x -> left(x / (w - 1f)) }
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val fy = y / (h - 1f)
        val top = .32f * (1f - ease(0f, .16f, fy))
        val bottom = .94f * ease(.5f, .97f, fy)
        val vertical = maxOf(top, bottom)
        for (x in 0 until w) {
            val a = edge[x] + vertical - edge[x] * vertical
            pixels[y * w + x] = (byteOf(a, x, y) shl 24) or rgb
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}

/**
 * The shelves' scrim, over the artwork wherever rows lie over it (Inicio's open shelves, Directo, Mi lista, the grids,
 * Música, Juegos, the guide): the whole picture dimmed, from .48 at the top to .82 at the foot, so the spotlight's plot,
 * the chips and the rows read over any picture and the artwork stays a quiet ground. Vesper Home's (clear over the top
 * half, .58 at the foot) left the plot's end and the rows over a bright picture hard to read on the TV (the household,
 * 13 December 2026: «el arte detrás de los estantes y detrás de la sinopsis dificulta la lectura»; Directo «muy difícil
 * de leer»). One column, stretched across.
 */
fun shelvesScrim(): ImageBitmap = HomeBaked.of("shelves") { scrim(floatArrayOf(.48f, .52f, .58f, .68f, .76f, .82f)) }

/**
 * Vesper Home's own scrim (HomeActivity's shelvesScrim): clear over the top half, then darkening under the words to .58 at
 * the foot. A title's or a person's page keeps it under its own deeper left ([pageShade]): its words lie at the left.
 */
private fun pageScrim(): Bitmap = scrim(floatArrayOf(0f, 0f, 0f, .36f, .5f, .58f))

/** A scrim of one column, [stops] evenly from the top to the foot, in a blue-black. */
private fun scrim(stops: FloatArray): Bitmap {
    val h = 540
    val pixels = IntArray(h) { y ->
        val at = y / (h - 1f) * (stops.size - 1)
        val i = at.toInt().coerceAtMost(stops.size - 2)
        val a = stops[i] + (stops[i + 1] - stops[i]) * (at - i)
        (byteOf(a, 0, y) shl 24) or 0x06080C
    }
    return Bitmap.createBitmap(1, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, 1, 0, 0, 1, h) }
}

/**
 * [homeShade] with [shelvesScrim] laid over it, baked as one picture for the open shelves at rest: two full-screen layers
 * made one, which the TV's GPU blends a frame for every frame the shelves move (13 December 2026: the two cost Inicio's
 * walks most of their late frames). Composited as the screen lays the two, at the shade's size, both stretched alike.
 */
fun homeShadeOpen(look: Look): ImageBitmap = HomeBaked.of("shade-open-${look.theme}") {
    withScrim(homeShade(look).asAndroidBitmap(), shelvesScrim().asAndroidBitmap())
}

/**
 * A page's shade (a title's and a person's, the whole screen since 13 December 2026): Inicio's shade with its left deeper
 * and wider, nearly whole to 48 % of the width and gone by 98 %, so the page's words (lines of 1120 from the gutter) read
 * over a bright sky too, and the artwork's right stays lit; under it Vesper Home's own scrim ([pageScrim]). One picture,
 * as Inicio's.
 */
fun pageShade(look: Look): ImageBitmap = HomeBaked.of("shade-page-${look.theme}") {
    withScrim(shade(look) { fx -> .88f * (1f - ease(.48f, .98f, fx)) }, pageScrim())
}

/**
 * Over a page's top margin once the page has moved down (DetailsPageFrame): the theme's ground, nearly whole at the
 * screen's top and gone at the words' top, so what the page moved up fades out at the screen's edge rather than cut
 * there. One column, stretched across.
 */
fun pageTop(look: Look): ImageBitmap = HomeBaked.of("page-top-${look.theme}") {
    val h = DetailsPage.PAD_TOP
    val rgb = look.ground.toArgb() and 0x00FFFFFF
    val pixels = IntArray(h) { y -> (byteOf(.96f * (1f - ease(0f, 1f, y / (h - 1f))), 0, y) shl 24) or rgb }
    Bitmap.createBitmap(1, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, 1, 0, 0, 1, h) }
}

/** [shade] with [scrim] (one column) laid over it, composited as the screen lays the two, at the shade's size. */
private fun withScrim(shade: Bitmap, scrim: Bitmap): Bitmap {
    val w = shade.width
    val h = shade.height
    val under = IntArray(w * h)
    shade.getPixels(under, 0, w, 0, 0, w, h)
    val over = IntArray(scrim.height)
    scrim.getPixels(over, 0, 1, 0, 0, 1, scrim.height)
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val c = over[(y * scrim.height / h).coerceAtMost(scrim.height - 1)]
        val ac = (c ushr 24) / 255f
        for (x in 0 until w) {
            val s = under[y * w + x]
            val asl = (s ushr 24) / 255f * (1f - ac)
            val a = ac + asl
            if (a <= 0f) continue
            fun channel(shift: Int) = ((((c shr shift) and 255) * ac + ((s shr shift) and 255) * asl) / a).roundToInt().coerceIn(0, 255)
            pixels[y * w + x] = ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}

/**
 * Todas las apps' veil (AllAppsActivity's: 72 % to 87 % of a blue-black, darker towards the foot) over the frosted home, so
 * its cards read as glass over it; one column, stretched across.
 */
fun allAppsVeil(): ImageBitmap = HomeBaked.of("apps-veil") {
    val h = 540
    val alphas = floatArrayOf(0xB8 / 255f, 0xCC / 255f, 0xDF / 255f)
    val reds = intArrayOf(0x08, 0x09, 0x07)
    val greens = intArrayOf(0x0A, 0x0B, 0x09)
    val blues = intArrayOf(0x10, 0x12, 0x0F)
    val pixels = IntArray(h) { y ->
        val at = y / (h - 1f) * 2f
        val i = at.toInt().coerceAtMost(1)
        val f = at - i
        fun mix(values: IntArray) = (values[i] + (values[i + 1] - values[i]) * f).roundToInt()
        (byteOf(alphas[i] + (alphas[i + 1] - alphas[i]) * f, 0, y) shl 24) or (mix(reds) shl 16) or (mix(greens) shl 8) or mix(blues)
    }
    Bitmap.createBitmap(1, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, 1, 0, 0, 1, h) }
}

/**
 * The accent's glow over Todas las apps (AllAppsActivity's, bottom left to top right): 14 % of [accent] in the foot's left
 * corner, gone by the screen's middle. Baked small, stretched.
 */
fun allAppsGlow(accent: Color): ImageBitmap = HomeBaked.of("apps-glow-${accent.toArgb()}") {
    val w = 192
    val h = 108
    val rgb = accent.toArgb() and 0xFFFFFF
    val length = (w * w + h * h).toFloat()
    val pixels = IntArray(w * h) { index ->
        val x = index % w
        val y = index / w
        val t = (x * w + (h - 1 - y) * h) / length
        (byteOf(.14f * (1f - 2f * t).coerceAtLeast(0f), x, y) shl 24) or rgb
    }
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}

/**
 * A baked layer over the whole screen, [alpha] of it: the alpha on the picture's own draw (one picture, so the same), never
 * a full-screen buffer of its own while it fades (Inicio's scrim as the shelves open).
 */
@Composable
fun ScreenLayer(picture: ImageBitmap, alpha: () -> Float = { 1f }) {
    Image(picture, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()
        .graphicsLayer {
            this.alpha = alpha()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
}
