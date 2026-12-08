package com.vesper.tv.player

import android.content.Context
import android.graphics.Color as AndroidColor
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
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
 * The subtitles' own layer (Kodyfin's look: white Inter Medium, a thin dark outline and a light shadow,
 * no band; 44 px at 1080p), over the video and over the controls' dims, so neither a dim nor a side panel
 * hides them, and under the controls, which they rise above while those show ([setLift]) and keep left of
 * a side panel ([setPanel]). It holds Media3's lines (text and pictures: SRT, VTT, ASS read as text, PGS,
 * DVB, VobSub, which PlayerView's own subtitle view drew under the dims until 8 December 2026), libass's
 * view for ASS ([setAss]), and the translation's lines (Subtítulos traducidos con IA).
 */
@OptIn(UnstableApi::class)
class SubtitleLayer(context: Context) : ViewGroup(context) {
    private var aspect = 16f / 9f
    private var lift = 0f
    private var panel = 0
    // A shadow under each set of lines: Media3 draws one edge per view, and Kodyfin's look has two
    private val shadow = SubtitleView(context)
    private val lines = SubtitleView(context)
    private val aiShadow = SubtitleView(context)
    private val ai = SubtitleView(context)
    private val texts = listOf(shadow, lines, aiShadow, ai)
    private var ass: View? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = true
        texts.forEach { addView(it) }
    }

    /** Kodyfin's look in [face] at [sizePx]: the lines with their outline, the shadows under them (40 % black). */
    fun style(face: Typeface?, sizePx: Float) {
        for (view in listOf(lines, ai)) {
            view.setStyle(CaptionStyleCompat(AndroidColor.WHITE, AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, AndroidColor.BLACK, face))
        }
        for (view in listOf(shadow, aiShadow)) {
            view.setStyle(CaptionStyleCompat(AndroidColor.WHITE, AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, SHADOW, face))
        }
        texts.forEach { it.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx) }
    }

    /** The player's lines: pictures (PGS, DVB, VobSub) are drawn once, with no shadow of their own. */
    fun setCues(cues: List<Cue>) {
        lines.setCues(cues)
        shadow.setCues(cues.filter { it.bitmap == null })
    }

    /** The translation's lines. */
    fun setAiCues(cues: List<Cue>) {
        ai.setCues(cues)
        aiShadow.setCues(cues)
    }

    /** libass's view (ass-media's AssSubtitleView), drawn under the other lines; null for none. */
    fun setAss(view: View?) {
        ass?.let(::removeView)
        ass = view
        view?.let {
            it.translationY = -lift
            addView(it, 0)
        }
    }

    /** The picture's width over its height, once the video says. */
    fun setAspect(ratio: Float) {
        if (ratio <= 0f || abs(ratio - aspect) < .001f) return
        aspect = ratio
        requestLayout()
    }

    /** How far the lines (and libass's) rise, in pixels: above the controls while they show. */
    fun setLift(px: Float) {
        if (px == lift) return
        lift = px
        for (index in 0 until childCount) getChildAt(index).translationY = -px
    }

    /** A side panel's width at the screen's right, in pixels: the lines keep left of it. */
    fun setPanel(px: Int) {
        if (px == panel) return
        panel = px
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val picture = SubtitleFrame.picture(width, height, aspect)
        val text = SubtitleFrame.lines(picture, width, panel)
        ass?.measure(exactly(picture.width), exactly(picture.height))
        texts.forEach { it.measure(exactly(text.width), exactly(text.height)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val picture = SubtitleFrame.picture(r - l, b - t, aspect)
        val text = SubtitleFrame.lines(picture, r - l, panel)
        ass?.layout(picture.left, picture.top, picture.right, picture.bottom)
        // libass draws the whole picture's lines: beside a side panel they move as far as the other lines' middle
        // does, so its dialogue keeps left of the panel too
        ass?.translationX = ((text.right - picture.right) / 2).toFloat()
        texts.forEach { it.layout(text.left, text.top, text.right, text.bottom) }
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

    private companion object {
        /** Kodyfin's light shadow (Kodi's 40 % opacity). */
        const val SHADOW = 0x66000000
    }
}

/**
 * The subtitles where the player draws them: over the video and the dims; risen above the controls while
 * [lift] (the lines' foot at rest, 1080 less Media3's 8 % margin, goes above the title's logo at 676) and
 * left of a side panel while [panel]; faded out while [hidden] (a screen over the picture). Moves follow the
 * controls' and the panels' (Movimiento).
 */
@Composable
internal fun Subtitles(playback: Playback, lift: Boolean = false, panel: Boolean = false, hidden: Boolean = false) {
    val rise by animateFloatAsState(if (lift) SUBTITLE_LIFT else 0f, tween(LIFT_MS, easing = SOFT), label = "lift")
    val aside by animateFloatAsState(if (panel) PANEL_WIDTH else 0f, tween(PANEL_MS, easing = SOFT), label = "panel")
    val shown by animateFloatAsState(if (hidden) 0f else 1f, tween(PANEL_MS), label = "subtitles")
    val density = LocalDensity.current
    // One layer a player: a host that left kept it as its child, so it leaves that host first
    AndroidView(factory = { playback.subtitles.also { layer -> (layer.parent as? ViewGroup)?.removeView(layer) } },
        modifier = Modifier.fillMaxSize(), update = { layer ->
        with(density) {
            layer.setLift(rise.dp.toPx())
            layer.setPanel(aside.dp.roundToPx())
        }
        layer.alpha = shown
        layer.visibility = if (shown > 0f) View.VISIBLE else View.INVISIBLE
    })
}

/** How far the lines rise over the controls, in the board's pixels. */
private const val SUBTITLE_LIFT = 340f
/** A side panel's width (SidePanel's). */
private const val PANEL_WIDTH = 780f
/** The rise goes with the controls' fade in (180 ms), a little longer, as the skip's rise does. */
private const val LIFT_MS = 220
