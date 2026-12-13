package com.vesper.tv.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.resumen.Resumen
import com.vesper.tv.resumen.Resumen.Summary
import com.vesper.tv.resumen.ResumenKeeper
import com.vesper.tv.resumen.Story
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withContext
import java.util.UUID

/** What each card shows of the titles, and whose light lies under it: pure, from the summary. */
internal object ResumenCards {
    fun picks(card: String, summary: Summary): List<UUID> = when (card) {
        Resumen.HOURS -> listOfNotNull(summary.topSeries?.brief?.id ?: summary.topFilm?.brief?.id ?: summary.titles.firstOrNull()?.brief?.id)
        Resumen.TOP -> summary.titles.take(5).map { it.brief.id }
        Resumen.FAVOURITES -> listOfNotNull(summary.topSeries?.brief?.id, summary.topFilm?.brief?.id)
        Resumen.GENRES_CARD -> listOfNotNull(summary.genreTitle)
        Resumen.ANIME -> listOfNotNull(summary.animeTitle)
        else -> emptyList()
    }

    /** Every title the cards draw, read in one request as the screen opens. */
    fun ids(summary: Summary): List<UUID> =
        (Resumen.cards(summary).flatMap { picks(it, summary) } + summary.titles.take(5).map { it.brief.id }).distinct()

    /**
     * The title whose backdrop lies under each of [cards], blurred, so the light changes card to card while there are
     * titles enough (Kodyfin's "each card takes a title of its own"): a card that shows titles takes the first of them no
     * card has taken yet, else its first; then those that show none (Tus días, the close) the month's most watched that
     * no card has, else its first. Only titles with a picture ([art]); null where none has one.
     */
    fun grounds(cards: List<String>, summary: Summary, art: (UUID) -> Boolean): List<UUID?> {
        val used = HashSet<UUID>()
        val chosen = arrayOfNulls<UUID>(cards.size)
        cards.forEachIndexed { index, card ->
            val own = picks(card, summary).filter(art)
            chosen[index] = (own.firstOrNull { it !in used } ?: own.firstOrNull())?.also { used += it }
        }
        val month = summary.titles.map { it.brief.id }.filter(art)
        for (index in cards.indices) {
            if (chosen[index] == null) chosen[index] = (month.firstOrNull { it !in used } ?: month.firstOrNull())?.also { used += it }
        }
        return chosen.toList()
    }
}

// The story's places on the 1920x1080 board: its bars along the top, the header under them, the cards' band, the keys
private const val EDGE = 120
private const val BARS_Y = 56
private const val HEADER_Y = 110
private const val BAND_Y = 172
private const val BAND_H = 800
private const val HINT_Y = 1000

/** Each card's light: its title's backdrop this small, blurred once on the CPU (no live blur), drawn over the screen. */
private const val GROUND_W = 320
private const val GROUND_H = 180
private const val GROUND_BLUR = 6
/** The light's share under the page's own ground: the art at 62 % under a veil of 70 % (Claro: 45 % and 74 %). */
private const val GROUND_DARK = .186f
private const val GROUND_LIGHT = .117f
private const val GROUND_MS = 300

/**
 * How the cards change, by position and opacity alone (the lead's 240 to 300 ms, eased out): the one leaving fades over
 * [OUT_MS] as it slides [OUT_SLIDE] back, the next comes from [IN_SLIDE] on the side it was stepped to, fading in from
 * [IN_FROM_MS] to [SWAP_MS]. The first card fades in where it stands.
 */
private const val SWAP_MS = 300
private const val OUT_MS = 120f
private const val IN_FROM_MS = 60f
private const val OUT_SLIDE = 24f
private const val IN_SLIDE = 48f
/** A frame the TV took longer over moves the story on by this much at most. */
private const val LONGEST_FRAME_MS = 100L
/** Tu top 5's place discs: dark glass with its bright rim, the look's chips over a picture. */
private val RANK_GLASS = Color(0xD60A0B0E)
private val RANK_RIM = Color(0x40FFFFFF)

private fun easeOut(t: Float): Float = 1f - (1f - t) * (1f - t) * (1f - t)

private fun blurred(source: Bitmap): Bitmap {
    val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return Bitmap.createBitmap(Blur.boxBlur3(pixels, bitmap.width, bitmap.height, GROUND_BLUR), bitmap.width, bitmap.height,
        Bitmap.Config.ARGB_8888).also { it.prepareToDraw() }
}

private fun cardTitle(card: String): Int = when (card) {
    Resumen.HOURS -> R.string.resumen_time
    Resumen.TOP -> R.string.resumen_top
    Resumen.FAVOURITES -> R.string.resumen_favourites
    Resumen.GENRES_CARD -> R.string.resumen_genres
    Resumen.DAYS -> R.string.resumen_days
    Resumen.ANIME -> R.string.resumen_anime
    else -> R.string.resumen_closing
}

@Composable
private fun duration(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.resumen_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.resumen_hours, minutes / 60)
    else -> stringResource(R.string.resumen_hours_minutes, minutes / 60, minutes % 60)
}

/**
 * Tu resumen (docs/redesign/TuResumen; Kodyfin's Wrapped): the summary of [key] told as a story, full screen, one card
 * at a time, each composed in the middle, its number or its pictures centred and its line under them. It moves on by
 * itself ([Story]: 6.5 s a card, more with more to read), its bars along the top filling; any key pauses it ("En pausa"
 * top right), OK pauses and plays on, Right and Left step a card and play on from there, Back leaves. It stops on its
 * last card. The page's own mode, its ground lit by each card's title.
 */
@Composable
fun TuResumenScreen(key: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf<Summary?>(null) }
    var titles by remember { mutableStateOf<Map<UUID, Title>>(emptyMap()) }
    LaunchedEffect(key) {
        val found = withContext(Dispatchers.IO) { ResumenKeeper.summary(context, key) }
        if (found == null) {
            onBack()
            return@LaunchedEffect
        }
        summary = found
        Out.i("resumen: opened, ${Resumen.cards(found).size} cards")
        titles = withContext(Dispatchers.IO) {
            try {
                VesperApp.of(context).server()?.titles(ResumenCards.ids(found)).orEmpty().associateBy { it.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.w("resumen: titles not read (${e.javaClass.simpleName})")
                emptyMap()
            }
        }
    }
    TuResumenContent(summary, titles, onBack)
}

/** The story's state as the screen reads it: the card and whether it waits for each recomposition, the bars every frame. */
@Stable
private class StoryState(times: List<Long>) {
    var story by mutableStateOf(Story(times))
    val card by derivedStateOf { story.card }
    val paused by derivedStateOf { story.paused && !story.ended }
    val ended by derivedStateOf { story.ended }
    val running by derivedStateOf { story.running }
}

/**
 * The story of [summary] once it has come (null: the page's ground and the loading mark, which already takes Back), with
 * [titles]' pictures: what [TuResumenScreen] draws, and the PC's shots with an invented month.
 */
@Composable
internal fun TuResumenContent(summary: Summary?, titles: Map<UUID, Title>, onBack: () -> Unit) {
    val context = LocalContext.current
    val covered = LocalCovered.current
    val look = LocalLook.current
    val styles = remember(look) { StoryStyles(look) }
    val focus = remember { FocusRequester() }
    val current = summary
    val cards = remember(current) { current?.let(Resumen::cards).orEmpty() }
    val state = remember(current) { current?.let { StoryState(Story.timesOf(it)) } }
    // Each card's light, read once the titles are: the current card's first, as the story goes
    val groundUrls = remember(current, titles) {
        if (current == null || titles.isEmpty()) emptyList()
        else ResumenCards.grounds(cards, current) { titles[it]?.backdrop != null }.map { id -> id?.let { titles[it]?.backdrop } }
    }
    val grounds = remember(groundUrls) { mutableStateMapOf<Int, ImageBitmap>() }
    LaunchedEffect(groundUrls) {
        val made = HashMap<String, ImageBitmap>()
        for ((index, url) in groundUrls.withIndex()) {
            if (url == null) continue
            val picture = made[url] ?: run {
                val request = ImageRequest.Builder(context).data(url).size(GROUND_W, GROUND_H).allowHardware(false).build()
                val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                bitmap?.let { withContext(Dispatchers.Default) { blurred(it) }.asImageBitmap() }
            } ?: continue
            made[url] = picture
            grounds[index] = picture
        }
    }
    // The story's clock: the frames' own, so it rests whenever Vesper is not in front (another app, the assistant over
    // it, the TV asleep), while a layer covers it, while it waits and once it has ended
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val awake = !covered && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val running = state?.running == true
    LaunchedEffect(state, running, awake) {
        if (state == null || !running || !awake) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            state.story = state.story.tick((now - last).coerceIn(0L, LONGEST_FRAME_MS))
            last = now
        }
    }
    LaunchedEffect(covered, cards) {
        if (covered || cards.isEmpty()) return@LaunchedEffect
        awaitFrame()
        runCatching { focus.requestFocus() }
    }
    val pausedShown by animateFloatAsState(if (state?.paused == true) 1f else 0f, tween(200), label = "paused")
    // The story's frame (its bars, the header, the keys) comes in with its first card, never cut in
    val intro = remember { Animatable(0f) }
    LaunchedEffect(state != null) {
        if (state != null) intro.animateTo(1f, tween(SWAP_MS, easing = FastOutSlowInEasing))
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            // One step a press: OK held must not pause and play on every repeat, nor Right run through the cards
            val first = event.nativeKeyEvent.repeatCount == 0
            val story = state?.story
            val next: Story? = when (event.key) {
                Key.Back, Key.Escape -> {
                    if (first) onBack()
                    return@onPreviewKeyEvent true
                }
                Key.DirectionRight, Key.MediaNext, Key.MediaFastForward -> story?.next()
                Key.DirectionLeft, Key.MediaPrevious, Key.MediaRewind -> story?.previous()
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> story?.toggle()
                Key.MediaPlay -> story?.play()
                Key.MediaPause, Key.DirectionUp, Key.DirectionDown, Key.Menu -> story?.pause()
                else -> return@onPreviewKeyEvent false
            }
            if (first && state != null && next != null) state.story = next
            true
        }
        .focusRequester(focus)
        .focusable()) {
        StoryGround(state?.let { grounds[it.card] })
        // Until the summary is read: the loading mark on the page's ground
        LoadingMark(current == null, Modifier.fillMaxSize())
        if (current == null || state == null || cards.isEmpty()) return@Box
        val hint = stringResource(when {
            state.ended -> R.string.resumen_keys_end
            state.paused -> R.string.resumen_keys_paused
            else -> R.string.resumen_keys
        })
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = intro.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) {
            Segments(state, cards.size)
            // Centred on the header's line, the name free to keep its descender (held to 34 it lost its p's foot)
            Row(Modifier.offset(EDGE.dp, HEADER_Y.dp).height(34.dp).wrapContentHeight(unbounded = true),
                verticalAlignment = Alignment.CenterVertically) {
                Wordmark(34, 6, look.text, light = look.light)
                Spacer(Modifier.width(22.dp))
                BasicText(ResumenKeeper.title(context, current).uppercase(), style = styles.header, maxLines = 1)
            }
            // The pause's quiet sign under the bars' end: any key leaves the story there
            Row(Modifier
                .align(Alignment.TopEnd)
                .padding(top = HEADER_Y.dp, end = EDGE.dp)
                .height(34.dp)
                .graphicsLayer {
                    alpha = pausedShown
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.pause, look.body, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                BasicText(stringResource(R.string.resumen_paused), style = styles.paused, maxLines = 1)
            }
            // What the keys do now, at the foot
            Box(Modifier.offset(y = HINT_Y.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                FadeSwap(hint) { BasicText(it, style = styles.hint, maxLines = 1) }
            }
        }
        CardSwap(state.card) { index ->
            Box(Modifier.offset(y = BAND_Y.dp).fillMaxWidth().height(BAND_H.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    StoryCard(cards[index], current, titles, styles)
                }
            }
        }
    }
}

/**
 * The cards' light: each card's title's backdrop, blurred, under a veil of the page's own ground (the light behind a
 * person's page, Persona's, flat: a gradient over the whole screen costs the Streamer's GPU), so the story reads in the
 * household's mode. The pictures are drawn whole and the next fades in over the last ([GROUND_MS]), as Inicio's hero's
 * do, the veil giving each its share; a card with no picture keeps the last one, and with none at all the page is plain.
 */
@Composable
private fun StoryGround(picture: ImageBitmap?) {
    val look = LocalLook.current
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    // How far the next picture has come, 0 to 1: set with it, so no frame draws it whole before its fade
    var fade by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(picture) {
        if (picture == null || picture == over) return@LaunchedEffect
        under = over
        over = picture
        fade = 0f
        var last = withFrameMillis { it }
        while (fade < 1f) {
            val now = withFrameMillis { it }
            fade = (fade + (now - last) / GROUND_MS.toFloat()).coerceAtMost(1f)
            last = now
        }
        under = null
    }
    if (over == null) return
    // Saturated a little, as Persona's light is: under the veil the colour would go grey
    val saturate = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.3f) }) }
    under?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = saturate, modifier = Modifier.fillMaxSize())
    }
    over?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = saturate, modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = FastOutSlowInEasing.transform(fade)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
    }
    Box(Modifier.fillMaxSize().background(look.ground.copy(alpha = 1f - if (look.light) GROUND_LIGHT else GROUND_DARK)))
}

/** The cards' places along the top, one a card: those passed whole, the one on show filling over its time. */
@Composable
private fun Segments(state: StoryState, count: Int) {
    val look = LocalLook.current
    val track = look.text.copy(alpha = if (look.light) .2f else .28f)
    Spacer(Modifier
        .offset(EDGE.dp, BARS_Y.dp)
        .size((1920 - 2 * EDGE).dp, 5.dp)
        // Its own layer: the fill redraws it every frame, and nothing else
        .graphicsLayer()
        .drawBehind {
            val gap = 10.dp.toPx()
            val width = (size.width - gap * (count - 1)) / count
            val corner = CornerRadius(size.height / 2)
            for (index in 0 until count) {
                val filled = state.story.fill(index)
                translate(left = index * (width + gap)) {
                    drawRoundRect(track, size = Size(width, size.height), cornerRadius = corner)
                    fillBar(look.text, filled, width, corner)
                }
            }
        })
}

/** A bar [filled] of the way along [width], its end a pixel soft so that it glides rather than steps a pixel at a time. */
private fun DrawScope.fillBar(color: Color, filled: Float, width: Float, corner: CornerRadius) {
    if (filled >= 1f) {
        drawRoundRect(color, size = Size(width, size.height), cornerRadius = corner)
    } else if (filled > 0f) {
        val edge = .5f.dp.toPx() / width
        val at = filled.coerceIn(edge, 1f - edge)
        drawRoundRect(Brush.horizontalGradient(0f to color, at - edge to color, at + edge to Color.Transparent,
            1f to Color.Transparent, startX = 0f, endX = width), size = Size(width, size.height), cornerRadius = corner)
    }
}

/** The card leaving where a change under way had it: its opacity and how far it had come. */
private class Leaving(val card: Int, val alpha: Float, val shift: Float)

/** A change of card: the one coming ([shown], from [side]: 1 the right, -1 the left, 0 where it stands) and the one leaving. */
private class Swap(val shown: Int, val side: Int, val leaving: Leaving?)

private fun inAlpha(side: Int, t: Float) = if (side == 0) (t / SWAP_MS).coerceIn(0f, 1f)
    else easeOut(((t - IN_FROM_MS) / (SWAP_MS - IN_FROM_MS)).coerceIn(0f, 1f))

private fun inShift(side: Int, t: Float) = side * IN_SLIDE * (1f - easeOut((t / SWAP_MS).coerceIn(0f, 1f)))

/**
 * The card on show, and the one it takes over from while they change ([SWAP_MS]): each keyed by its index, so the card
 * leaving keeps its pictures, and each with its opacity applied to its own draws (ModulateAlpha: no offscreen layer).
 * The change and its time are set together, with no suspension between, and each card's layer works out its part from
 * them alone: a frame drawn before the composition catches up (a change just begun, or just ended, the card leaving
 * still composed) draws what the change says, never the last card whole again (a PC strip's frame did, 9 December).
 */
@Composable
private fun CardSwap(card: Int, content: @Composable (Int) -> Unit) {
    var swap by remember { mutableStateOf(Swap(card, 0, null)) }
    // How far the change has come, in ms
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(card) {
        val was = swap
        if (card != was.shown) {
            // A change under way hands its card over where it is
            swap = Swap(card, if (card > was.shown) 1 else -1, Leaving(was.shown, inAlpha(was.side, time), inShift(was.side, time)))
            time = 0f
        }
        var last = withFrameMillis { it }
        while (time < SWAP_MS) {
            val now = withFrameMillis { it }
            time = (time + (now - last)).coerceAtMost(SWAP_MS.toFloat())
            last = now
        }
        swap = Swap(swap.shown, swap.side, null)
    }
    val composed = swap
    for (index in listOfNotNull(composed.leaving?.card, composed.shown)) {
        key(index) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                val now = swap
                val t = time
                val gone = now.leaving
                when {
                    index == now.shown -> {
                        alpha = inAlpha(now.side, t)
                        translationX = inShift(now.side, t).dp.toPx()
                    }
                    gone != null && gone.card == index -> {
                        val out = (t / OUT_MS).coerceIn(0f, 1f)
                        alpha = gone.alpha * (1f - out)
                        translationX = (gone.shift - now.side * OUT_SLIDE * easeOut(out)).dp.toPx()
                    }
                    else -> alpha = 0f
                }
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) { content(index) }
        }
    }
}

/** The story's type, in the page's colours: the boards' sizes, centred. */
private class StoryStyles(look: Look) {
    val header = manrope(20, 650, look.body, 24, tracking = .14f)
    val paused = manrope(21, 600, look.body, 26)
    val hint = manrope(21, 520, look.quiet, 26)
    val eyebrow = manrope(20, 700, look.accent, 26, tracking = .14f)
    val huge = manrope(220, 780, look.text, 220, tracking = -.05f, tabular = true)
    val big = manrope(120, 780, look.text, 132, tracking = -.03f)
    val closing = manrope(96, 780, look.text, 104, tracking = -.03f).copy(textAlign = TextAlign.Center)
    val line = manrope(32, 560, look.body, 40)
    val quiet = manrope(26, 560, look.meta, 34)
    val spark = manrope(26, 520, look.text, 37).copy(textAlign = TextAlign.Center)
    val tileNumber = manrope(54, 760, look.text, 60, tabular = true)
    val tileLabel = manrope(21, 560, look.body, 26)
    val footLabel = manrope(20, 650, look.meta, 24, tracking = .14f)
    val footName = manrope(28, 680, look.text, 34)
    val rankName = manrope(23, 650, look.text, 29).copy(textAlign = TextAlign.Center)
    val rankNote = manrope(20, 520, look.meta, 26, tabular = true)
    val rank = manrope(22, 800, Cinema.text, 26, tabular = true)
    val favLabel = manrope(20, 650, look.meta, 24, tracking = .14f)
    val favName = manrope(36, 700, look.text, 44, tracking = -.01f).copy(textAlign = TextAlign.Center)
    val favLine = manrope(24, 560, look.body, 32)
    val genre = manrope(34, 680, look.text, 40)
    val share = manrope(30, 760, look.text, 36, tabular = true)
    val letter = manrope(21, 560, look.body, 26)
    val streak = manrope(30, 650, look.text, 36)
    val seeYou = manrope(40, 650, look.text, 48)
}

@Composable
private fun StoryCard(card: String, s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    BasicText(stringResource(cardTitle(card)).uppercase(), style = styles.eyebrow, maxLines = 1)
    when (card) {
        Resumen.HOURS -> HoursCard(s, titles, styles)
        Resumen.TOP -> TopCard(s, titles, styles)
        Resumen.FAVOURITES -> FavouritesCard(s, titles, styles)
        Resumen.GENRES_CARD -> GenresCard(s, titles, styles)
        Resumen.DAYS -> DaysCard(s, styles)
        Resumen.ANIME -> AnimeCard(s, titles, styles)
        else -> ClosingCard(s, styles)
    }
}

@Composable
private fun Gap(height: Int) = Spacer(Modifier.height(height.dp))

/** Gemini's line for a card, centred, the spark before it, when one passed its checks; the card keeps its own words without. */
@Composable
private fun Spark(text: String?, styles: StoryStyles, above: Int = 40) {
    if (text.isNullOrEmpty()) return
    val look = LocalLook.current
    val words = remember(text) {
        buildAnnotatedString {
            appendInlineContent("spark", "*")
            append(" ")
            append(text)
        }
    }
    val inline = remember(look) {
        mapOf("spark" to InlineTextContent(Placeholder(26.sp, 26.sp, PlaceholderVerticalAlign.TextCenter)) {
            Icon(Icons.spark, look.accent, size = 26.dp)
        })
    }
    Gap(above)
    BasicText(words, style = styles.spark, maxLines = 2, overflow = TextOverflow.Ellipsis, inlineContent = inline,
        modifier = Modifier.widthIn(max = 1100.dp))
}

/** A title's poster at its drawn size, its plate in the page's surface only while it has no picture (no rim at the corners). */
@Composable
private fun Poster(title: Title?, width: Int, height: Int, radius: Int) {
    val look = LocalLook.current
    val plate = remember(look) { ColorPainter(look.surface) }
    AsyncImage(model = title?.art, contentDescription = null, contentScale = ContentScale.Crop, placeholder = plate, error = plate,
        fallback = plate, modifier = Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(radius.dp)))
}

/** A title under a card's words (the board's TU SERIE DEL MES): its poster, what it is and its name, centred as one. */
@Composable
private fun FootTitle(label: String, line: String, title: Title?, styles: StoryStyles) {
    Gap(40)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Poster(title, 72, 108, 10)
        Spacer(Modifier.width(22.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(label.uppercase(), style = styles.footLabel, maxLines = 1)
            BasicText(line, style = styles.footName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
        }
    }
}

/** A share along a bar (the genres', anime's): the track in the page's text, faint, the share in the accent. */
@Composable
private fun ShareBar(share: Int, width: Int, height: Int) {
    val look = LocalLook.current
    Canvas(Modifier.size(width.dp, height.dp)) {
        val corner = CornerRadius(size.height / 2f)
        drawRoundRect(look.text.copy(alpha = if (look.light) .14f else .2f), cornerRadius = corner)
        val fill = size.width * share.coerceIn(0, 100) / 100f
        if (fill >= size.height) drawRoundRect(look.accent, size = Size(fill, size.height), cornerRadius = corner)
    }
}

@Composable
private fun HoursCard(s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    BasicText(stringResource(R.string.resumen_hours, s.hours), style = styles.huge, maxLines = 1)
    BasicText(stringResource(R.string.resumen_days_of, s.activeDays, s.periodDays), style = styles.line, maxLines = 1)
    Gap(40)
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        GlassTile(s.films, pluralStringResource(R.plurals.resumen_films_label, s.films), false, styles)
        GlassTile(s.episodes, pluralStringResource(R.plurals.resumen_episodes_label, s.episodes), false, styles)
        GlassTile(s.streak, pluralStringResource(R.plurals.resumen_streak_label, s.streak), true, styles)
    }
    Spark(s.texts[Resumen.HOURS], styles)
    val year = s.kind == Resumen.PeriodKind.YEAR
    val series = s.topSeries
    val film = s.topFilm
    when {
        series != null -> FootTitle(stringResource(if (year) R.string.resumen_series_year else R.string.resumen_series_month),
            "${series.brief.name} · ${duration(series.minutes)}", titles[series.brief.id], styles)
        film != null -> FootTitle(stringResource(if (year) R.string.resumen_film_year else R.string.resumen_film_month),
            film.brief.name, titles[film.brief.id], styles)
    }
}

/** One of the time card's three numbers on the page's glass (Claro's light glass on its light ground). */
@Composable
private fun GlassTile(number: Int, label: String, flame: Boolean, styles: StoryStyles) {
    val look = LocalLook.current
    Column(Modifier
        .size(230.dp, 150.dp)
        .drawBehind { glass(look, 28.dp.toPx()) }
        .padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("$number", style = styles.tileNumber, maxLines = 1)
            if (flame) {
                Spacer(Modifier.width(10.dp))
                Icon(Icons.flame, look.flame, size = 34.dp)
            }
        }
        BasicText(label, style = styles.tileLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Tu top 5: the posters side by side, each with its place in a disc of dark glass with its bright rim (the look's chips
 * over a picture, never a white fill), its name and its time under it.
 */
@Composable
private fun TopCard(s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    BasicText(stringResource(R.string.resumen_top_sub), style = styles.line, maxLines = 1)
    Gap(44)
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        s.titles.take(5).forEachIndexed { index, ranked ->
            Column(Modifier.width(216.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Poster(titles[ranked.brief.id], 216, 324, 16)
                    Box(Modifier
                        .padding(10.dp)
                        .size(46.dp)
                        .drawBehind { rimmed(RANK_GLASS, size.minDimension / 2f, RANK_RIM, 1.5.dp.toPx()) },
                        contentAlignment = Alignment.Center) {
                        BasicText("${index + 1}", style = styles.rank, maxLines = 1)
                    }
                }
                Gap(16)
                BasicText(ranked.brief.name, style = styles.rankName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Gap(4)
                BasicText(duration(ranked.minutes), style = styles.rankNote, maxLines = 1)
                if (ranked.brief.series && ranked.episodes > 0) {
                    BasicText(pluralStringResource(R.plurals.resumen_episodes_count, ranked.episodes, ranked.episodes),
                        style = styles.rankNote, maxLines = 1)
                }
            }
        }
    }
}

/** Tus favoritos: the series and the film of the month (or the year), side by side, each poster with its words under it. */
@Composable
private fun FavouritesCard(s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    val year = s.kind == Resumen.PeriodKind.YEAR
    val picks = buildList {
        s.topSeries?.let {
            add(Triple(stringResource(if (year) R.string.resumen_series_year else R.string.resumen_series_month), it.brief,
                pluralStringResource(R.plurals.resumen_episodes_count, it.episodes, it.episodes) + " · " + duration(it.minutes)))
        }
        s.topFilm?.let { film ->
            val line = when (film.why) {
                "again" -> stringResource(R.string.resumen_film_again, film.plays)
                "loved" -> stringResource(R.string.resumen_film_loved)
                "liked" -> stringResource(R.string.resumen_film_liked)
                else -> duration(s.titles.firstOrNull { it.brief.id == film.brief.id }?.minutes ?: 0)
            }
            add(Triple(stringResource(if (year) R.string.resumen_film_year else R.string.resumen_film_month), film.brief, line))
        }
    }
    Gap(36)
    Row(horizontalArrangement = Arrangement.spacedBy(96.dp)) {
        picks.forEach { (label, brief, line) ->
            Column(Modifier.width(480.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Poster(titles[brief.id], 240, 360, 18)
                Gap(24)
                BasicText(label.uppercase(), style = styles.favLabel, maxLines = 1)
                Gap(8)
                BasicText(brief.name, style = styles.favName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Gap(6)
                BasicText(line, style = styles.favLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Spark(s.texts[Resumen.FAVOURITES], styles)
}

/** Tus géneros: each with its share along a bar, the block centred, then the title the first one is most of. */
@Composable
private fun GenresCard(s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    Gap(36)
    Column(Modifier.width(920.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
        s.genres.forEach { genre ->
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    BasicText(genre.name, style = styles.genre, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(24.dp))
                    BasicText(stringResource(R.string.resumen_share, genre.share), style = styles.share, maxLines = 1)
                }
                Gap(12)
                ShareBar(genre.share, 920, 10)
            }
        }
    }
    Spark(s.texts[Resumen.GENRES_CARD], styles)
    val title = s.genreTitle?.let { id -> s.titles.firstOrNull { it.brief.id == id } }
    val genre = s.genres.firstOrNull()
    if (title != null && genre != null) FootTitle(genre.name, "${title.brief.name} · ${duration(title.minutes)}", titles[title.brief.id], styles)
}

/** Tus días: the weekday watched most, large, the week's bars under it (that day's in the accent), and the streak. */
@Composable
private fun DaysCard(s: Summary, styles: StoryStyles) {
    val look = LocalLook.current
    val names = LocalContext.current.resources.getStringArray(R.array.weekdays)
    val letters = LocalContext.current.resources.getStringArray(R.array.resumen_weekday_letters)
    BasicText(names[s.weekday].replaceFirstChar { it.uppercase() }, style = styles.big, maxLines = 1)
    BasicText(stringResource(R.string.resumen_day_is) + " · " + stringResource(R.string.resumen_share_hours, s.weekdayShare),
        style = styles.line, maxLines = 1)
    Gap(40)
    val most = (s.days.maxOrNull() ?: 0).coerceAtLeast(1)
    val rest = look.text.copy(alpha = if (look.light) .2f else .28f)
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        s.days.forEachIndexed { index, minutes ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size(64.dp, 200.dp)) {
                    val height = (size.height * minutes / most).coerceAtLeast(6.dp.toPx())
                    drawRoundRect(if (index == s.weekday) look.accent else rest, topLeft = Offset(0f, size.height - height),
                        size = Size(size.width, height), cornerRadius = CornerRadius(10.dp.toPx()))
                }
                Gap(10)
                BasicText(letters[index], style = styles.letter, maxLines = 1)
            }
        }
    }
    Gap(32)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.flame, look.flame, size = 30.dp)
        Spacer(Modifier.width(14.dp))
        BasicText(pluralStringResource(R.plurals.resumen_streak_line, s.streak, s.streak), style = styles.streak, maxLines = 1)
    }
    Spark(s.texts[Resumen.DAYS], styles, above = 32)
}

@Composable
private fun AnimeCard(s: Summary, titles: Map<UUID, Title>, styles: StoryStyles) {
    BasicText(stringResource(R.string.resumen_share, s.animeShare), style = styles.huge, maxLines = 1)
    BasicText(stringResource(R.string.resumen_anime_share), style = styles.line, maxLines = 1)
    Gap(6)
    BasicText(stringResource(R.string.resumen_anime_rest, 100 - s.animeShare), style = styles.quiet, maxLines = 1)
    Gap(30)
    ShareBar(s.animeShare, 860, 14)
    Spark(s.texts[Resumen.ANIME], styles)
    val title = s.animeTitle?.let { id -> s.titles.firstOrNull { it.brief.id == id } }
    if (title != null) FootTitle(stringResource(R.string.resumen_anime), "${title.brief.name} · ${duration(title.minutes)}",
        titles[title.brief.id], styles)
}

@Composable
private fun ClosingCard(s: Summary, styles: StoryStyles) {
    val context = LocalContext.current
    val period = if (s.kind == Resumen.PeriodKind.YEAR) "${s.start.year}" else ResumenKeeper.monthName(context, s.start.monthValue)
    val next = if (s.kind == Resumen.PeriodKind.YEAR) "${s.start.year + 1}" else ResumenKeeper.monthName(context, s.end.monthValue)
    Gap(12)
    BasicText(stringResource(R.string.resumen_closing_line, period), style = styles.closing, maxLines = 2,
        overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 1500.dp))
    Gap(18)
    BasicText(stringResource(R.string.resumen_row_value, s.hours, pluralStringResource(R.plurals.resumen_films_count, s.films, s.films),
        pluralStringResource(R.plurals.resumen_episodes_count, s.episodes, s.episodes)), style = styles.line, maxLines = 1)
    Spark(s.texts[Resumen.CLOSING], styles)
    Gap(44)
    BasicText(stringResource(R.string.resumen_see_you, next), style = styles.seeYou, maxLines = 1)
}
