package com.vesper.tv.player

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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

    /** Where the last line of text ends in [frame]: its foot, less the look's margin under the lines ([fraction] of its height). */
    fun textFoot(frame: Box, fraction: Float): Float = frame.bottom - frame.height * fraction

    /**
     * Where a picture (PGS, VobSub) ends, as a part of its frame's height: placed at [line] by its [anchor] (Media3's
     * Cue.ANCHOR_TYPE_START, MIDDLE or END) and [height] high, as Media3 draws it.
     */
    fun pictureFoot(line: Float, anchor: Int, height: Float): Float = when (anchor) {
        Cue.ANCHOR_TYPE_END -> line
        Cue.ANCHOR_TYPE_MIDDLE -> line + height / 2
        else -> line + height
    }

    /**
     * How far up lines that end at [foot] go while the controls show, so they end [margin] over the controls' foot,
     * whose top is at [above]: nothing for lines already over it.
     */
    fun lift(foot: Float, above: Float, margin: Float): Float = (foot - (above - margin)).coerceAtLeast(0f)
}

/**
 * The subtitles' own layer, over the video and over the controls' dims, so neither a dim nor a side panel
 * hides them, and left of a side panel ([setPanel]); while the player's controls show, the lines of the
 * picture's lower half keep just above their foot ([setRaise]). It holds Media3's lines (text, and pictures
 * in a view of their own: SRT, VTT, ASS read as text, PGS, DVB, VobSub, which PlayerView's own subtitle view
 * drew under the dims until 8 December 2026), libass's view for ASS ([setAss]), and the translation's lines
 * (Subtítulos traducidos con IA).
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
    /** The picture's frame and the lines' (left of a side panel), as last laid out. */
    private var pictureFrame = SubtitleFrame.Box(0, 0, 0, 0)
    private var textFrame = SubtitleFrame.Box(0, 0, 0, 0)
    /** How far the controls have come in (0 to 1, with their fade), and their foot's top in this layer's pixels (0: none). */
    private var raised = 0f
    private var above = 0f
    /**
     * Inter Medium for every line, as before Vesper Home's look: the subtitles must read at a glance, and the household found
     * them perfect in Inter (12 December 2026), so they keep it while the rest of Vesper is Manrope.
     */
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
    /** The player's pictures (PGS, DVB, VobSub): a view of their own, as they sit where their file puts them. */
    private val pictures = SubtitleView(context)
    private var pictureCues: List<Cue> = emptyList()
    private var playerCues: List<Cue> = emptyList()
    private var aiCues: List<Cue> = emptyList()
    private var ass: View? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = true
        attach()
        addView(pictures)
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

    /** The player's lines: pictures (PGS, DVB, VobSub) are drawn once, in their own view, with no shadow of their own. */
    fun setCues(cues: List<Cue>) {
        playerCues = cues
        showPlayerCues()
    }

    /**
     * While the controls show, paused or playing ([shown], 0 to 1 with their fade), the lines of the picture's lower half
     * keep [MARGIN] over the controls' foot, whose top is [above] (this layer's pixels, measured by the controls): only
     * their place moves, never a fade (the user, 8 December 2026: «No me gusta que desaparezcan los subtítulos al pausar y
     * navegar por las opciones de reproducción»; until then they faded out under the controls, and before that the whole
     * layer rose 340 px to the picture's middle). The upper half stays where it is: an ASS sign at the top never leaves
     * the screen.
     */
    fun setRaise(shown: Float, above: Float) {
        if (shown == raised && above == this.above) return
        raised = shown
        this.above = above
        invalidate()
    }

    /**
     * How far up [child] draws its lower half now, to end [MARGIN] over the controls' foot: text from where the look puts
     * its last line, pictures from where the lowest on show ends, libass's lines (which nothing tells) from the picture's
     * foot, where they may sit.
     */
    private fun liftOf(child: View): Float {
        if (raised <= 0f || above <= 0f) return 0f
        val foot = when (child) {
            ass -> pictureFrame.bottom.toFloat()
            pictures -> picturesFoot()
            else -> SubtitleFrame.textFoot(textFrame, look.place.bottom)
        }
        return raised * SubtitleFrame.lift(foot, above, MARGIN * height / SCREEN_HEIGHT)
    }

    /** Where the lowest picture on show ends: placed by their own corner, they tell; the frame's foot for one that does not. */
    private fun picturesFoot(): Float {
        val frame = textFrame
        var lowest = frame.top.toFloat()
        for (cue in pictureCues) {
            if (cue.line == Cue.DIMEN_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION || cue.bitmapHeight == Cue.DIMEN_UNSET) {
                return frame.bottom.toFloat()
            }
            lowest = maxOf(lowest, frame.top + frame.height * SubtitleFrame.pictureFoot(cue.line, cue.lineAnchor, cue.bitmapHeight))
        }
        return lowest
    }

    /** A child lifted: the lines' frame's upper half drawn where it is, its lower half [liftOf] higher. */
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val lift = liftOf(child)
        if (lift < .5f) return super.drawChild(canvas, child, drawingTime)
        val middle = (textFrame.top + textFrame.bottom) / 2f
        val right = width.toFloat()
        canvas.save()
        canvas.clipRect(0f, 0f, right, middle)
        super.drawChild(canvas, child, drawingTime)
        canvas.restore()
        canvas.save()
        canvas.translate(0f, -lift)
        canvas.clipRect(0f, middle, right, height.toFloat())
        val drawn = super.drawChild(canvas, child, drawingTime)
        canvas.restore()
        return drawn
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
        val text = shown.filter { it.bitmap == null }
        player.top.setCues(text)
        player.under?.setCues(text)
        pictureCues = shown.filter { it.bitmap != null }
        pictures.setCues(pictureCues)
        if (raised > 0f) invalidate()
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
        (player.views + translation.views + pictures).forEach { it.measure(exactly(text.width), exactly(text.height)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val picture = SubtitleFrame.picture(r - l, b - t, aspect)
        val text = SubtitleFrame.lines(picture, r - l, panel)
        pictureFrame = picture
        textFrame = text
        ass?.layout(picture.left, picture.top, picture.right, picture.bottom)
        // libass draws the whole picture's lines: beside a side panel they move as far as the other lines' middle
        // does, so its dialogue keeps left of the panel too
        ass?.translationX = ((text.right - picture.right) / 2).toFloat()
        (player.views + translation.views + pictures).forEach { it.layout(text.left, text.top, text.right, text.bottom) }
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

    private companion object {
        /** Contorno grueso: Media3's outline two and a half times as wide (10 px at 1080p where it draws 4). */
        const val THICK = 2.5f
        /** What the lines keep over the controls' foot, in a 1080p screen's pixels. */
        const val MARGIN = 24f
        const val SCREEN_HEIGHT = 1080f
    }
}

/**
 * The subtitles where the player draws them: over the video and the dims, at their own height; left of what holds
 * the screen's right from [aside] board pixels in (a side panel, so a choice made there can be judged; the next
 * episode's card, which they crossed); while the controls show ([raised], 0 to 1 with their fade), the lines of the
 * picture's lower half just above the controls' foot, whose top is [above] (the root's pixels, as the controls measure
 * it); faded out while [hidden]: a screen covers the picture (the pause screen, ¿Qué me he perdido?, the end panel).
 * Moves follow the controls' and the panels' (Movimiento).
 */
@Composable
internal fun Subtitles(playback: Playback, aside: Float = 0f, hidden: Boolean = false, raised: Float = 0f, above: Float = 0f) {
    val beside by animateFloatAsState(aside, tween(PANEL_MS, easing = SOFT), label = "aside")
    val shown by animateFloatAsState(if (hidden) 0f else 1f, tween(SUBTITLE_FADE_MS), label = "subtitles")
    val density = LocalDensity.current
    // Where the layer itself begins in the root: the controls' foot is measured there
    var top by remember { mutableFloatStateOf(0f) }
    // One layer a player: a host that left kept it as its child, so it leaves that host first
    AndroidView(factory = { playback.subtitles.also { layer -> (layer.parent as? ViewGroup)?.removeView(layer) } },
        modifier = Modifier.fillMaxSize().onGloballyPositioned { top = it.positionInRoot().y }, update = { layer ->
        with(density) { layer.setPanel(beside.dp.roundToPx()) }
        layer.setRaise(raised, if (above > 0f) above - top else 0f)
        layer.alpha = shown
        layer.visibility = if (shown > 0f) View.VISIBLE else View.INVISIBLE
    })
}

/** What a side panel's sheet takes of the screen's right (SidePanel's): the lines keep left of it. */
internal val PANEL_ASIDE = VideoSheet.SPAN.toFloat()
/** The next episode's card, [NEXT_X] board pixels in, and 40 more between it and the lines. */
internal val CARD_ASIDE = 1920f - NEXT_X + 40f
/** The lines go and come back with what covers the picture (180 ms; Movimiento: 160 to 300). */
private const val SUBTITLE_FADE_MS = 180
