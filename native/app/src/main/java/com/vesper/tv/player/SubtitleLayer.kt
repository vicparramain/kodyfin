package com.vesper.tv.player

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.vesper.tv.R
import com.vesper.tv.ui.look.Look
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where the subtitles draw, in the screen's pixels. Pure: the tests run it. The picture's frame is the
 * video's aspect fitted in the screen, as Media3's PlayerView fits it: libass's lines keep to it, and the
 * other lines too, but for a side panel's width at the right, which they keep left of.
 */
object SubtitleFrame {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /** The picture's frame: [aspect] (its width over its height) fitted in [width] x [height], centred. */
    fun picture(width: Int, height: Int, aspect: Float): Box {
        if (width <= 0 || height <= 0 || aspect <= 0f) return Box(0, 0, width.coerceAtLeast(0), height.coerceAtLeast(0))
        val screen = width.toFloat() / height
        return if (aspect >= screen) {
            val tall = (width / aspect).roundToInt().coerceAtMost(height)
            val top = (height - tall) / 2
            Box(0, top, width, top + tall)
        } else {
            val wide = (height * aspect).roundToInt().coerceAtMost(width)
            val left = (width - wide) / 2
            Box(left, 0, left + wide, height)
        }
    }

    /**
     * The lines' frame: the picture's, ending where a side panel [panel] pixels wide begins at the screen's right
     * (never narrower than a third of the picture, so a line still fits a few words).
     */
    fun lines(picture: Box, width: Int, panel: Int): Box {
        if (panel <= 0) return picture
        val right = minOf(picture.right, width - panel).coerceAtLeast(picture.left + picture.width / 3)
        return picture.copy(right = right)
    }
}

/**
 * The subtitles' own layer, over the video and over the controls' dims, so neither a dim nor a side panel
 * hides them, and left of a side panel ([setPanel]); the player fades it out while its controls show. It
 * holds Media3's lines (text and pictures: SRT, VTT, ASS read as text, PGS, DVB, VobSub, which PlayerView's
 * own subtitle view drew under the dims until 8 December 2026), libass's view for ASS ([setAss]), and the
 * translation's lines (Subtítulos traducidos con IA).
 *
 * The lines look as Ajustes says ([setLook], Aspecto de los subtítulos), by default as Kodyfin's: white Inter
 * Medium at 44 px for 1080p, a thin dark outline and a light shadow, no band. Media3 draws one edge per view,
 * so a look with two (the outline over the shadow) is two views; a thick outline is drawn by a view whose
 * context counts more pixels to a dp, as Media3 makes its outline 2 dp wide. Pictures (PGS, VobSub) only move
 * up with Más alta, and libass's lines keep their own look (the player scales their size alone).
 */
@OptIn(UnstableApi::class)
class SubtitleLayer(context: Context) : ViewGroup(context) {
    private var aspect = 16f / 9f
    private var panel = 0
    private var look = SubtitleLook()
    /** Inter Medium, as the boards' text, for every line. */
    private val face: Typeface? = runCatching { Typeface.create(context.resources.getFont(R.font.inter_variable), 500, false) }.getOrNull()
    /** A context whose dp is [THICK] times the screen's: Media3's 2 dp outline drawn that much wider. */
    private val thick: Context by lazy {
        runCatching {
            val config = Configuration(context.resources.configuration)
            config.densityDpi = (config.densityDpi * THICK).roundToInt()
            context.createConfigurationContext(config)
        }.getOrDefault(context)
    }
    private var player = build()
    private var translation = build()
    private var playerCues: List<Cue> = emptyList()
    private var aiCues: List<Cue> = emptyList()
    private var ass: View? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = true
        attach()
    }

    /** What draws a set of lines: the shadow under them, where the look has one, and the lines themselves. */
    private class Lines(val under: SubtitleView?, val top: SubtitleView) {
        val views get() = listOfNotNull(under, top)
    }

    /** How the lines look (Ajustes › Reproducción › Aspecto de los subtítulos): their views made again for another edge. */
    fun setLook(next: SubtitleLook) {
        if (next == look) return
        val edgeChanged = next.edge != look.edge
        look = next
        if (edgeChanged) {
            (player.views + translation.views).forEach(::removeView)
            player = build()
            translation = build()
            attach()
        } else {
            restyle(player)
            restyle(translation)
        }
        showCues()
        requestLayout()
    }

    /** The player's lines: pictures (PGS, DVB, VobSub) are drawn once, with no shadow of their own. */
    fun setCues(cues: List<Cue>) {
        playerCues = cues
        showPlayerCues()
    }

    /** The translation's lines. */
    fun setAiCues(cues: List<Cue>) {
        aiCues = cues
        translation.top.setCues(cues)
        translation.under?.setCues(cues)
    }

    private fun showCues() {
        showPlayerCues()
        setAiCues(aiCues)
    }

    private fun showPlayerCues() {
        val shown = playerCues.map(::placed)
        player.top.setCues(shown)
        player.under?.setCues(shown.filter { it.bitmap == null })
    }

    /** A picture's cue where Más alta puts it (text moves by its bottom margin instead). */
    private fun placed(cue: Cue): Cue {
        if (cue.bitmap == null || cue.line == Cue.DIMEN_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION) return cue
        val height = cue.bitmapHeight.takeIf { it != Cue.DIMEN_UNSET } ?: 0f
        val line = look.raised(cue.line, height)
        return if (line == cue.line) cue else cue.buildUpon().setLine(line, cue.lineType).build()
    }

    /** libass's view (ass-media's AssSubtitleView), drawn under the other lines; null for none. */
    fun setAss(view: View?) {
        ass?.let(::removeView)
        ass = view
        view?.let { addView(it, 0) }
    }

    /** The picture's width over its height, once the video says. */
    fun setAspect(ratio: Float) {
        if (ratio <= 0f || abs(ratio - aspect) < .001f) return
        aspect = ratio
        requestLayout()
    }

    /** A side panel's width at the screen's right, in pixels: the lines keep left of it. */
    fun setPanel(px: Int) {
        if (px == panel) return
        panel = px
        requestLayout()
    }

    /** The views a look draws one set of lines with, styled: a thick outline's from [thick]. */
    private fun build(): Lines {
        val lines = when (look.edge) {
            SubtitleEdge.OUTLINE -> Lines(SubtitleView(context), SubtitleView(context))
            SubtitleEdge.SHADOW, SubtitleEdge.BAND -> Lines(null, SubtitleView(context))
            SubtitleEdge.THICK -> Lines(SubtitleView(context), SubtitleView(thick))
        }
        restyle(lines)
        return lines
    }

    private fun restyle(lines: Lines) {
        lines.under?.let { style(it, under = true) }
        style(lines.top, under = false)
    }

    /** A view as the look draws it: [under], the shadow beneath the letters; else the letters with their edge or band. */
    private fun style(view: SubtitleView, under: Boolean) {
        view.setStyle(caption(under))
        view.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, look.px(resources.displayMetrics.heightPixels))
        view.setBottomPaddingFraction(look.place.bottom)
    }

    private fun caption(under: Boolean): CaptionStyleCompat {
        val text = when (look.color) {
            SubtitleColor.WHITE -> Look.Subtitles.white
            SubtitleColor.YELLOW -> Look.Subtitles.yellow
        }.toArgb()
        val clear = Color.Transparent.toArgb()
        return when {
            under -> CaptionStyleCompat(text, clear, clear, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Look.Subtitles.shadow.toArgb(), face)
            look.edge == SubtitleEdge.OUTLINE || look.edge == SubtitleEdge.THICK ->
                CaptionStyleCompat(text, clear, clear, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Look.Subtitles.edge.toArgb(), face)
            look.edge == SubtitleEdge.SHADOW ->
                CaptionStyleCompat(text, clear, clear, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Look.Subtitles.shadowDark.toArgb(), face)
            else -> CaptionStyleCompat(text, Look.Subtitles.band.toArgb(), clear, CaptionStyleCompat.EDGE_TYPE_NONE, clear, face)
        }
    }

    /** The two sets in their order over libass's view: the player's lines, then the translation's. */
    private fun attach() {
        (player.views + translation.views).forEach { addView(it) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val picture = SubtitleFrame.picture(width, height, aspect)
        val text = SubtitleFrame.lines(picture, width, panel)
        ass?.measure(exactly(picture.width), exactly(picture.height))
        (player.views + translation.views).forEach { it.measure(exactly(text.width), exactly(text.height)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val picture = SubtitleFrame.picture(r - l, b - t, aspect)
        val text = SubtitleFrame.lines(picture, r - l, panel)
        ass?.layout(picture.left, picture.top, picture.right, picture.bottom)
        // libass draws the whole picture's lines: beside a side panel they move as far as the other lines' middle
        // does, so its dialogue keeps left of the panel too
        ass?.translationX = ((text.right - picture.right) / 2).toFloat()
        (player.views + translation.views).forEach { it.layout(text.left, text.top, text.right, text.bottom) }
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

    private companion object {
        /** Contorno grueso: Media3's outline two and a half times as wide (10 px at 1080p where it draws 4). */
        const val THICK = 2.5f
    }
}

/**
 * The subtitles where the player draws them: over the video and the dims, always at their own height; left of
 * what holds the screen's right from [aside] board pixels in (a side panel, so a choice made there can be judged; the
 * next episode's card, which they crossed); faded out while [hidden]: the controls show (the logo, the bar and the
 * pills hold the picture's foot), or a screen covers the picture. Moves follow the controls' and the panels'
 * (Movimiento).
 */
@Composable
internal fun Subtitles(playback: Playback, aside: Float = 0f, hidden: Boolean = false) {
    val beside by animateFloatAsState(aside, tween(PANEL_MS, easing = SOFT), label = "aside")
    val shown by animateFloatAsState(if (hidden) 0f else 1f, tween(SUBTITLE_FADE_MS), label = "subtitles")
    val density = LocalDensity.current
    // One layer a player: a host that left kept it as its child, so it leaves that host first
    AndroidView(factory = { playback.subtitles.also { layer -> (layer.parent as? ViewGroup)?.removeView(layer) } },
        modifier = Modifier.fillMaxSize(), update = { layer ->
        with(density) { layer.setPanel(beside.dp.roundToPx()) }
        layer.alpha = shown
        layer.visibility = if (shown > 0f) View.VISIBLE else View.INVISIBLE
    })
}

/**
 * Whether the subtitles keep away: while the controls show (no side panel is open then: a panel closes them as it
 * opens), under a screen over the picture (the pause screen, ¿Qué me he perdido?) and under the end panel. Beside a
 * side panel they stay. Pure: the tests run it.
 */
internal fun subtitlesAway(controlsShown: Boolean, panelOpen: Boolean, covered: Boolean): Boolean =
    covered || (controlsShown && !panelOpen)

/** A side panel's width (SidePanel's): the lines keep left of it. */
internal const val PANEL_ASIDE = 780f
/** The next episode's card, 1024 board pixels in (ReproductorSiguiente), and 40 more between it and the lines. */
internal const val CARD_ASIDE = 1920f - 1024f + 40f
/** The lines go and come back with the controls' own fade (180 ms; Movimiento: 160 to 300). */
private const val SUBTITLE_FADE_MS = 180
