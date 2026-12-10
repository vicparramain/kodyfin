package com.vesper.tv.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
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
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.player.PlayerButton
import com.vesper.tv.player.PlayerLogo
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import java.util.Locale
import com.vesper.tv.ui.look.Motion

/*
 * Leer más (Kodyfin's, and the design's own rule in Movimiento: "una sinopsis que no cabe termina en puntos suspensivos y
 * la ficha ofrece Leer más"): a title page's plot that runs past its lines ends in "… Leer más" and takes the focus, Up
 * from the page's buttons, as Apple TV's does; OK shows the whole text over the page (PlotScreen) and Back comes back to it.
 */

/** Room round the plot for its glass as it takes the focus: the text stays where it was. */
private const val PLOT_PAD_X = 22
private const val PLOT_PAD_Y = 12

/**
 * A page's plot: [maxLines] of [style] in [width]. One that fits is plain text; one cut ends in "… Leer más" (the words
 * cut at a word, "Leer más" in the page's text colour), takes the focus with a glass behind it, and OK on it is [onRead].
 * [down] is where Down goes from it (the page's first button). [modifier] places it where the plain text would be.
 */
@Composable
internal fun PagePlot(text: String, style: TextStyle, maxLines: Int, width: Dp, onRead: () -> Unit,
                      requester: FocusRequester, down: FocusRequester, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val more = stringResource(R.string.plot_more)
    val widthPx = with(density) { width.roundToPx() }
    val cut = remember(text, style, maxLines, widthPx, more, look.text) {
        PlotCut.of(measurer, text, style, maxLines, widthPx, more, look.text)
    }
    if (cut == null) {
        BasicText(text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier.width(width))
        return
    }
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .offset((-PLOT_PAD_X).dp, (-PLOT_PAD_Y).dp)
        .focusRequester(requester)
        .focusProperties { this.down = down }
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onRead)
        .graphicsLayer {
            val scale = 1f + Motion.zoom(.02f) * lift.value
            scaleX = scale
            scaleY = scale
        }) {
        // The glass alone fades in and out with the focus, the words stay whole
        Box(Modifier.matchParentSize().graphicsLayer { alpha = lift.value }.drawBehind { glass(look, 22.dp.toPx()) })
        BasicText(cut, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = PLOT_PAD_X.dp, vertical = PLOT_PAD_Y.dp).width(width))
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

/** The text's column and its room: Ponme al día's, from the line under the logo to above the button. */
private const val PLOT_WIDTH = 980
private const val PLOT_ROOM = 532
private const val PLOT_LINE = 38

/**
 * The whole plot over a title's page (Leer más), dark in every mode as Ponme al día over a page: SINOPSIS, the logo, the
 * text and Cerrar. A text taller than its room moves with Up and Down, a few lines a press, and its foot says so; Back
 * (the page's) or Cerrar closes it.
 */
@Composable
internal fun PlotScreen(title: Title, text: String, first: FocusRequester, onClose: () -> Unit) {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.ROOT
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Box(Modifier
        .fillMaxSize()
        .background(Brush.horizontalGradient(Look.Player.recapDim))
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val step = with(density) { (PLOT_LINE * 4).dp.toPx() }
            when (event.key) {
                Key.DirectionUp -> { scope.launch { move(scroll, -step) }; true }
                Key.DirectionDown -> { scope.launch { move(scroll, step) }; true }
                else -> false
            }
        }) {
        // From the page's gutter: the rail stays on show over the page, and from 120 the text ran under it
        Column(Modifier.offset(GUTTER.dp, 120.dp).width(PLOT_WIDTH.dp)) {
            BasicText(stringResource(R.string.plot_eyebrow).uppercase(locale), style = PlayerStyles.recapEyebrow, maxLines = 1,
                modifier = Modifier.height(22.dp))
            Spacer(Modifier.height(22.dp))
            PlayerLogo(title.logo, title.name, 420, 78, nameWidth = PLOT_WIDTH)
            Spacer(Modifier.height(48.dp))
            Box(Modifier.heightIn(max = PLOT_ROOM.dp).verticalScroll(scroll, enabled = false)) {
                BasicText(text, style = PlayerStyles.recapText)
            }
            Spacer(Modifier.height(44.dp))
            PlayerButton(stringResource(R.string.recap_close), null, onClick = onClose,
                modifier = Modifier.focusRequester(first).focusProperties {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                })
        }
        if (scroll.maxValue > 0) {
            BasicText(stringResource(R.string.plot_scroll_note), style = PlayerStyles.recapNote, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = GUTTER.dp, bottom = 64.dp))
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
