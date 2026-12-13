package com.vesper.tv.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.DetailsPage
import com.vesper.tv.ui.look.FrostUnder
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.SmallPill
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

/*
 * Leer más (Kodyfin's, and the design's own rule in Movimiento: "una sinopsis que no cabe termina en puntos suspensivos y
 * la ficha ofrece Leer más"): a page's plot or bio that runs past its lines ends in "… Leer más" and takes the focus, as
 * Vesper Home's synopsis does; OK shows the whole text over the page (FullText) and Back comes back to it.
 */

/** Room round the plot for its focus as it takes it (Vesper Home's synopsis: 6 by 3 dp): the text stays where it was. */
private const val PLOT_PAD_X = 12
private const val PLOT_PAD_Y = 6

/**
 * A page's plot: [maxLines] of [style] in [width]. One that fits is plain text; one cut ends in "… Leer más" (the words
 * cut at a word, "Leer más" in the text's own white), takes the focus as Vesper Home's synopsis (a light fill inside the
 * focus ring, its words whole white) and OK on it is [onRead]. [down] is where Down goes from it (the page's first
 * button), when there is one. [modifier] places it where the plain text would be.
 */
@Composable
internal fun PagePlot(text: String, style: TextStyle, maxLines: Int, width: Dp, onRead: () -> Unit,
                      requester: FocusRequester, down: FocusRequester? = null, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val more = stringResource(R.string.plot_more)
    val widthPx = with(density) { width.roundToPx() }
    val cut = remember(text, style, maxLines, widthPx, more) {
        PlotCut.of(measurer, text, style, maxLines, widthPx, more, Cinema.text)
    }
    if (cut == null) {
        BasicText(text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier.width(width))
        return
    }
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Box(modifier
        .focusRequester(requester)
        .focusProperties { if (down != null) this.down = down }
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onRead)
        .drawBehind {
            // Its frame past the words by its padding, so the words take [width] where the plain text would, however
            // narrow the room round them
            inset(-PLOT_PAD_X.dp.toPx(), -PLOT_PAD_Y.dp.toPx()) {
                val r = 20.dp.toPx()
                rimmed(Color(0x18FFFFFF), r, alpha = p)
                if (p > .01f) innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), r, 3.dp.toPx())
            }
        }) {
        BasicText(cut, style = style.copy(color = lerp(style.color, Cinema.text, p)), maxLines = maxLines,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(width))
    }
}

/** Where a plot is cut for "… Leer más": measuring alone, as the plot will draw. */
internal object PlotCut {
    /** Words the cut never ends on before the ellipsis. */
    private const val TRAILING = ",;:.—–-·"

    /**
     * [text] cut so that "… [more]" ends its [maxLines]th line in [width] px, or null when the whole text fits. The cut
     * falls at the end of a word, its punctuation left out; [moreColor] and a heavier weight mark [more].
     */
    fun of(measurer: TextMeasurer, text: String, style: TextStyle, maxLines: Int, width: Int, more: String,
           moreColor: Color): AnnotatedString? {
        if (text.isBlank() || maxLines <= 0 || width <= 0) return null
        val constraints = Constraints(maxWidth = width)
        val whole = measurer.measure(text, style, overflow = TextOverflow.Clip, maxLines = maxLines, constraints = constraints)
        if (!whole.didOverflowHeight) return null
        val last = (whole.lineCount - 1).coerceAtMost(maxLines - 1)
        val lineStart = whole.getLineStart(last)
        val y = (whole.getLineTop(last) + whole.getLineBottom(last)) / 2f
        val tail = measurer.measure(tail(more, moreColor), style, maxLines = 1).size.width
        var end = whole.getOffsetForPosition(Offset((width - tail).toFloat().coerceAtLeast(0f), y)).coerceIn(lineStart, text.length)
        // Back a word at a time until the cut and its "… Leer más" fit the lines: one word too many wraps to a line more
        repeat(12) {
            val shown = shown(text, end, lineStart, more, moreColor)
            val measured = measurer.measure(shown, style, overflow = TextOverflow.Clip, maxLines = maxLines, constraints = constraints)
            if (!measured.didOverflowHeight || end <= lineStart) return shown
            end = wordBefore(text, end, lineStart)
        }
        return shown(text, lineStart, lineStart, more, moreColor)
    }

    /** The text up to [end], at a word's end (not before [floor]), and its "… [more]". */
    private fun shown(text: String, end: Int, floor: Int, more: String, moreColor: Color): AnnotatedString {
        var stop = end.coerceIn(0, text.length)
        // A word cut in half goes whole: back to the space before it, when the line has one
        if (stop < text.length && !text[stop].isWhitespace()) {
            val space = text.lastIndexOf(' ', stop - 1)
            if (space >= floor && space > 0) stop = space
        }
        val words = text.substring(0, stop).trimEnd().trimEnd { it in TRAILING || it.isWhitespace() }
        return buildAnnotatedString {
            append(words)
            append(tail(more, moreColor))
        }
    }

    private fun tail(more: String, moreColor: Color): AnnotatedString = buildAnnotatedString {
        append("… ")
        withStyle(SpanStyle(color = moreColor, fontWeight = FontWeight.SemiBold)) { append(more) }
    }

    /** The end of the word before the one that ends at [end], not before [floor]. */
    private fun wordBefore(text: String, end: Int, floor: Int): Int {
        var at = (end - 1).coerceAtMost(text.length - 1)
        while (at > floor && text[at].isWhitespace()) at--
        while (at > floor && !text[at].isWhitespace()) at--
        return at.coerceAtLeast(floor)
    }
}

/** A line of the whole text, and how many a press of Up or Down moves it. */
private const val FULL_LINE = 40
private const val FULL_STEP = 4
/** The whole text's width at most, Volver at its end: lines read in one sweep from the sofa, on a page the whole screen. */
private const val FULL_W = 1200

/**
 * The whole text over the page (Leer más: Vesper Home's full text, DetailsSheet.openFullText): [heading] and "‹ Volver" at
 * its top, the text in a quiet box that takes the focus ([first]), its ring showing it does; a text taller than its room
 * moves with Up and Down, a few lines a press, and Up at its top reaches "‹ Volver". Back (the page's) or "‹ Volver" closes
 * it ([onClose]). It covers the page, the title's artwork frosted under it, its words at the page's gutter, its box as
 * tall as its text ([modifier]).
 */
@Composable
internal fun FullText(heading: String, text: String, first: FocusRequester, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    // The title's artwork frosted under the text, over the theme's ground: nothing of the page shows through it
    Box(modifier.fillMaxSize().background(LocalLook.current.ground)) {
        FrostUnder()
        Column(Modifier
            .fillMaxSize()
            .padding(start = DetailsPage.PAD_X.dp, top = DetailsPage.PAD_TOP.dp, end = DetailsPage.PAD_X.dp,
                bottom = DetailsPage.PAD_BOTTOM.dp)) {
            // The page's words as wide as they read in one sweep, Volver at their end
            Row(Modifier.widthIn(max = FULL_W.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(heading, Modifier.weight(1f), style = manrope(36, 800, Cinema.text, tracking = -.02f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                SmallPill(stringResource(R.string.full_text_back), onClose, Modifier.padding(start = 24.dp))
            }
            Box(Modifier
                .padding(top = 28.dp)
                .widthIn(max = FULL_W.dp)
                .fillMaxWidth()
                // As tall as the text, up to the page's foot (the household, 13 December 2026: an empty box «queda raro y vacío»)
                .weight(1f, fill = false)
                .focusRequester(first)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val step = with(density) { (FULL_LINE * FULL_STEP).dp.toPx() }
                    when (event.key) {
                        // At its top, Up goes on to "‹ Volver"
                        Key.DirectionUp -> if (scroll.value > 0) { scope.launch { move(scroll, -step) }; true } else false
                        Key.DirectionDown -> { scope.launch { move(scroll, step) }; true }
                        Key.DirectionLeft, Key.DirectionRight -> true
                        else -> false
                    }
                }
                .focusable()
                .drawBehind {
                    val r = 24.dp.toPx()
                    rimmed(lerp(Color(0x10FFFFFF), Color(0x16FFFFFF), p), r, Color(0x22FFFFFF), 1.6.dp.toPx(), 1f - p)
                    if (p > .01f) {
                        drawRoundRect(Color(0x16FFFFFF), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r), alpha = p)
                        innerRing(Cinema.focus.copy(alpha = Cinema.focus.alpha * p), r, 3.dp.toPx())
                    }
                }
                .padding(horizontal = 28.dp, vertical = 24.dp)) {
                Box(Modifier.verticalScroll(scroll, enabled = false)) {
                    BasicText(text, style = manrope(26, 400, Cinema.text.copy(alpha = .88f), line = FULL_LINE))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

private suspend fun move(scroll: ScrollState, by: Float) {
    if (scroll.maxValue <= 0) return
    scroll.animateScrollBy(by, tween(240, easing = FastOutSlowInEasing))
}
