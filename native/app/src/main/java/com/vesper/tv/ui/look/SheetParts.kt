package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Vesper Home's details card and the pieces of its sheets that the kit (Cinema.kt) has not (github.com/KC900/vesper-home:
 * Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home contributors, MIT licence,
 * assets/licenses/VesperHome-MIT.txt). Its sizes are its dp on a 960-wide screen, twice them here on the Board's 1920; they
 * come from its DetailsSheet: the card, its ground, art, veil and rim, the back pill, the cast's faces, More Like This's
 * small posters, and the wide tiles a title's page adds under them (its episodes, its saga) in the same pieces' manner.
 */

/** The card in the middle of the screen that a title's page and a person's are (DetailsSheet's card), on the Board. */
object DetailsCard {
    /** 82 % of the screen's width and 438 dp high, in the middle. */
    const val W = 1574
    const val H = 876
    const val X = (1920 - W) / 2
    const val Y = (1080 - H) / 2
    const val RADIUS = 44
    /** Its pages' padding (its title page's 28, 22, 28, 20 dp). */
    const val PAD_X = 56
    const val PAD_TOP = 44
    const val PAD_BOTTOM = 40
    const val INNER_W = W - 2 * PAD_X
    val shape = RoundedCornerShape(RADIUS.dp)
}

/**
 * A title's page and a person's, the whole screen (the household, 13 December 2026: the card in the middle «se come
 * espacio útil»): their words at the gutter over the artwork and Inicio's shade, their rows from edge to edge, the first
 * card at the gutter as every page's (look.md, rule 4). Below the head's top nothing of the top bar: a page has none.
 */
object DetailsPage {
    const val W = 1920
    const val H = 1080
    /** The gutter: Inicio's, every page's (GUTTER). */
    const val PAD_X = 128
    const val PAD_TOP = 104
    const val PAD_BOTTOM = 48
    const val INNER_W = W - 2 * PAD_X
    /** Where a page's words end: a plot's lines of 1120 from the gutter (Inicio's spotlight's), within its shade (pageShade). */
    const val WORDS_END = PAD_X + 1120
    /** How far the page moves before its ground is as deep as it goes ([DetailsPageFrame]). */
    const val DEEP_AT = 540
    /** The theme's ground over the artwork at the deepest, past Inicio's shade: rows read over any picture. */
    const val DEEP = .62f
}

/** A page's two baked layers in its theme: its shade ([pageShade]) and the band over its top margin ([pageTop]). */
class PageShade(val shade: ImageBitmap, val top: ImageBitmap)

/** The pages' shades as baked, a theme's once. */
private object PageShades {
    private val made = HashMap<Theme, PageShade>()

    @Synchronized
    fun ready(look: Look): PageShade? = made[look.theme]

    fun make(look: Look): PageShade = PageShade(pageShade(look), pageTop(look)).also { synchronized(this) { made[look.theme] = it } }
}

/**
 * A page's shade in [look] ([DetailsPageFrame]): in the page's first frame once a theme's has been baked, else baked off
 * the main thread and null until then. A page draws nothing while it is null (its host's fade has barely begun), so its
 * artwork never shows a frame without its shade, brightening the screen as the shade lands a frame later.
 */
@Composable
fun rememberPageShade(look: Look): PageShade? {
    val made by produceState(PageShades.ready(look), look) {
        value = PageShades.ready(look) ?: withContext(Dispatchers.Default) { PageShades.make(look) }
    }
    return made
}

/**
 * A title's page or a person's over the screen, the artwork under it the caller's: a page's [shade] ([pageShade], Inicio's
 * with its left deeper for the words, one baked layer: [rememberPageShade]), then the theme's ground deeper as the page
 * moves down to what lies under its first view ([moved], its column's move in pixels), so its rows read over any picture;
 * [content] over them, and over the top margin, once the page has moved, the ground fading out what went up ([pageTop]).
 * The page's host fades it all in as one (MainActivity's PageHost): the shade with the artwork, the screen dimming as OK
 * opens the page. The words wait until the page is [ready] (what it shows has come): ready as it opens, they come in the
 * host's one fade; ready later, they fade in where they stand ([Motion.fade]), never rising nor fading twice.
 */
@Composable
fun DetailsPageFrame(shade: PageShade?, moved: () -> Int, modifier: Modifier = Modifier, ready: Boolean = true,
                     content: @Composable BoxScope.() -> Unit) {
    val look = LocalLook.current
    val opened = remember { Animatable(if (ready) 1f else 0f) }
    LaunchedEffect(ready) { if (ready) opened.animateTo(1f, Motion.fade()) }
    // Each fade on its pieces' own draws, never a full-screen buffer while it runs: the ground and the top's shade are one
    // draw each; the words fade as the page's host does (PageHost: the bench's "pagefade" off brings the buffer back)
    Box(modifier.fillMaxSize()) {
        shade?.let { ScreenLayer(it.shade) }
        Spacer(Modifier.fillMaxSize().graphicsLayer {
            alpha = DetailsPage.DEEP * (moved() / DetailsPage.DEEP_AT.dp.toPx()).coerceIn(0f, 1f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }.background(look.ground))
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = opened.value
            compositingStrategy = pageFade
        }) { content() }
        shade?.let {
            Image(it.top, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier
                .fillMaxWidth()
                .height(DetailsPage.PAD_TOP.dp)
                .graphicsLayer {
                    alpha = (moved() / DetailsPage.PAD_TOP.dp.toPx()).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
}

/**
 * A part of a page that may come after the page has shown (a pill once the page's marks are known, Ver tráiler, the
 * director's pill, a row once Jellyfin answers): come with the page's words ([shown] false as it is first composed), it
 * shows in their one fade; come after them, it fades in where it stands ([Appear]), never moving what is already there.
 */
@Composable
fun PagePart(shown: Boolean, content: @Composable () -> Unit) {
    val late = remember { shown }
    if (late) Appear(content = content) else content()
}

/**
 * The page's column to [to] (look.md, rule 4: it moves only as the focus goes to a part the screen cuts), as Inicio's
 * shelves glide from row to row: one decelerating move ([Motion.glide]) from wherever it is, so a key pressed again takes
 * the move on at its speed rather than from rest; at once with Menos animaciones.
 */
suspend fun ScrollState.glideTo(to: Int) {
    if (value != to) animateScrollTo(to, Motion.glide())
}

/**
 * What lies under a details card's first view shows at the card's foot when this much of it would (its heading and the
 * top of its pictures); less would be a sliver, a heading over pictures cut through, hidden there while the focus is above.
 */
const val PEEK_LEAST = 120

/**
 * What a card's foot needs free under what its first view shows, for the caption that says what lies under it ("↓ …",
 * Vesper Home's dock caption, 8 over the card's edge): with less, the caption would read as one more line of the row.
 */
const val CAPTION_ROOM = 64

/** How much of what lies [gap] under a card page's head [head] high shows at the card's foot ([card]) in its first view. */
fun peekUnder(head: Int, gap: Int, card: Int): Int = card - head - gap

/**
 * A details card's page in its column, which only the page moves ([scroll]): its [head], the card's first view (the words,
 * and the rows that follow them at the section's gap, never pushed down to the card's foot), then [under] what lies under
 * it, [gap] after the head, drawn at [underAlpha] (a sliver of it at the card's foot hides: [PEEK_LEAST]), then the card's
 * height more, room to move the column up by.
 */
@Composable
fun CardPage(scroll: ScrollState, gap: Dp, underAlpha: () -> Float, head: @Composable () -> Unit, under: @Composable () -> Unit) {
    Layout({
        Box { head() }
        Box { under() }
    }, Modifier.fillMaxSize().verticalScroll(scroll, enabled = false)) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val top = measurables[0].measure(loose)
        val below = measurables[1].measure(loose)
        val at = top.height + if (below.height > 0) gap.roundToPx() else 0
        layout(constraints.maxWidth, at + below.height + DetailsPage.H.dp.roundToPx()) {
            top.place(0, 0)
            below.placeWithLayer(0, at) { alpha = underAlpha() }
        }
    }
}

/**
 * The card over the screen's dimmed artwork (DetailsSheet: its overlay 0xC205070C is the caller's), [content] inside its
 * corners over its ground: the card grows in from [Motion.SHEET_FROM] as it fades in, as every sheet opens (Menos
 * animaciones: the fade alone). What moves inside it goes under its edges.
 */
@Composable
fun DetailsCardFrame(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val opened = remember { Animatable(0f) }
    LaunchedEffect(Unit) { opened.animateTo(1f, Motion.fade()) }
    Box(modifier
        .offset(DetailsCard.X.dp, DetailsCard.Y.dp)
        .size(DetailsCard.W.dp, DetailsCard.H.dp)
        .graphicsLayer {
            val p = opened.value
            alpha = p
            val s = 1f - Motion.zoom(1f - Motion.SHEET_FROM) * (1f - p)
            scaleX = s
            scaleY = s
        }
        .clip(DetailsCard.shape)) {
        CardGround()
        content()
    }
}

/**
 * The card's ground: its dark gradient, the artwork under the page ([LocalFrost]: the picture itself, its frost until it
 * comes) at .24, the veil darkening to its foot, the rim's light from the top and its edge. The gradients are pictures
 * baked once and drawn stretched (CLAUDE.md: a large gradient drawn live costs the Streamer's GPU dearly).
 */
@Composable
private fun CardGround() {
    val frost = LocalFrost.current
    val ground = remember { CardPictures.ground() }
    val veil = remember { CardPictures.veil() }
    Spacer(Modifier.fillMaxSize().drawBehind {
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        drawImage(ground, dstSize = whole, filterQuality = FilterQuality.Low)
        val art = frost?.art ?: frost?.now
        if (art != null) drawCropped(art, whole, .24f)
        drawImage(veil, dstSize = whole, filterQuality = FilterQuality.Low)
        innerRing(Color(0x45FFFFFF), DetailsCard.RADIUS.dp.toPx(), 2.dp.toPx())
    })
}

/** [picture] filling [whole] from its middle, cut where it overflows (ImageView's CENTER_CROP). */
private fun DrawScope.drawCropped(picture: ImageBitmap, whole: IntSize, alpha: Float) {
    if (picture.width <= 0 || picture.height <= 0) return
    val scale = max(whole.width.toFloat() / picture.width, whole.height.toFloat() / picture.height)
    val w = (whole.width / scale).roundToInt().coerceIn(1, picture.width)
    val h = (whole.height / scale).roundToInt().coerceIn(1, picture.height)
    drawImage(picture, srcOffset = IntOffset((picture.width - w) / 2, (picture.height - h) / 2), srcSize = IntSize(w, h),
        dstSize = whole, alpha = alpha, filterQuality = FilterQuality.Low)
}

/** The card's gradients, small: a gradient stretched stays the same gradient. */
private object CardPictures {
    private var ground: ImageBitmap? = null
    private var veil: ImageBitmap? = null

    /** The card's own ground (GradientDrawable TL_BR, 0xE6141926 to 0xE60B0E16), at the card's proportions. */
    @Synchronized
    fun ground(): ImageBitmap = ground ?: run {
        val w = 160
        val h = 89
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xE6141926.toInt(), 0xE60B0E16.toInt(), Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        bitmap.prepareToDraw()
        bitmap.asImageBitmap().also { ground = it }
    }

    /** The veil (0x700A0D14, 0xB80A0D14, 0xE0080A10 down the card) and over it the rim's light (0x1AFFFFFF, 0, 0x08FFFFFF). */
    @Synchronized
    fun veil(): ImageBitmap = veil ?: run {
        val h = 256
        val bitmap = Bitmap.createBitmap(1, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x700A0D14, 0xB80A0D14.toInt(), 0xE0080A10.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1f, h.toFloat(), paint)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0x1AFFFFFF, 0x00FFFFFF, 0x08FFFFFF), null,
            Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1f, h.toFloat(), paint)
        bitmap.prepareToDraw()
        bitmap.asImageBitmap().also { veil = it }
    }
}

/** A piece's scale with the focus: Vesper Home's [by], none with Menos animaciones. */
private fun zoom(by: Float, p: Float) = 1f + Motion.zoom(by) * p

/** OK on a piece, and its long press when it has one; [onFocus] hears the focus come and go (the kit's own); it bumps at an edge. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.press(onClick: () -> Unit, onLongClick: (() -> Unit)?, onFocus: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return bumps().onFocusChanged { onFocus(it.isFocused) }.then(
        if (onLongClick == null) Modifier.clickable(source, null, onClick = onClick)
        else Modifier.combinedClickable(source, null, onLongClick = onLongClick, onClick = onClick),
    )
}

/**
 * What a focused pill does, under it while it has the focus (the dock's caption, there under each pill): Seguir con's
 * episode, Ponme al día's promise. It takes no room, neither under the pills nor beside its own (the pills after it stay
 * where they are); it starts under the pill's words and runs right, cut short past [NOTE_W], never out of the card.
 */
@Composable
fun BoxScope.PillNote(text: String, p: () -> Float) {
    BasicText(text, Modifier
        .align(Alignment.TopStart)
        .layout { measurable, _ ->
            val note = measurable.measure(Constraints(maxWidth = NOTE_W.dp.roundToPx()))
            layout(0, 0) { note.placeRelative(26.dp.roundToPx(), 80.dp.roundToPx()) }
        }
        .graphicsLayer { alpha = p() },
        style = NOTE_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What a focused pill says under it ([PillNote], a [RoundAction]'s name): the text's tone, over the artwork's shadow. */
private val NOTE_STYLE = manrope(20, 600, Look.Dark.text).copy(shadow = Cinema.shadow)

/**
 * A music control (Sonando's previous, play, next, stop and Me gusta; a pódcast's and a radio's): its [icon] on the action
 * pills' glass, as high as they are, lighter while [on]; focused, the focus glass, 6 % larger, and its [label] under it,
 * as a pill's note shows, taking no room. Only the music's controls are round with their word on focus, as a player's
 * are everywhere: every other button is an [ActionPill], its icon and its word (look.md §5, 14 December 2026). A row's
 * [first] action, at the screen's margin, never starts its label left of itself.
 */
@Composable
fun RoundAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false,
                first: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Box(modifier
        .semantics { contentDescription = label }
        .press(onClick, null) { focused = it }) {
        Box(Modifier
            .graphicsLayer { val s = zoom(Motion.ZOOM_CARD, p.value); scaleX = s; scaleY = s }
            .size(ROUND_ACTION.dp)
            .drawBehind {
                val r = size.height / 2
                rimmed(Color(if (on) 0x30FFFFFF else 0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p.value)
                cinemaGlass(r, p.value)
            }, contentAlignment = Alignment.Center) {
            Icon(icon, lerp(if (on) Look.Dark.text else Look.Dark.body, Look.Dark.text, p.value), 28.dp)
        }
        BasicText(label, Modifier
            .align(Alignment.TopCenter)
            .layout { measurable, _ ->
                val note = measurable.measure(Constraints(maxWidth = NOTE_W.dp.roundToPx()))
                val centred = -note.width / 2
                val x = if (first) maxOf(centred, -ROUND_ACTION.dp.roundToPx() / 2) else centred
                layout(0, 0) { note.placeRelative(x, (ROUND_ACTION + 12).dp.roundToPx()) }
            }
            .graphicsLayer { alpha = p.value },
            style = NOTE_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round action's side: the action pills' height. */
private const val ROUND_ACTION = 68

/** A pill's note at its longest: half the card's inside, so a note from its middle pill still ends inside it. */
private const val NOTE_W = DetailsCard.INNER_W / 2

/** An [ActionPill] whose [note] shows under it while it has the focus (Ponme al día: how far it tells). */
@Composable
fun NotedActionPill(label: String, icon: ImageVector?, note: String?, onClick: () -> Unit, modifier: Modifier = Modifier,
                    primary: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Box(modifier) {
        ActionPill(label, icon, onClick, primary = primary, onFocused = { focused = it })
        if (note != null) PillNote(note) { p.value }
    }
}

/**
 * A small pill at a sheet's top right (DetailsSheet's "‹ Back to …" and the full text's "‹ Back"): the action pills'
 * glass, 56 high.
 */
@Composable
fun SmallPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val ink = lerp(Look.Dark.body, Look.Dark.text, p)
    Box(modifier
        .press(onClick, null) { focused = it; onFocused(it) }
        .graphicsLayer { val s = zoom(Motion.ZOOM_PILL, p); scaleX = s; scaleY = s }
        .height(56.dp)
        .drawBehind {
            val r = size.height / 2
            rimmed(Color(0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p)
            cinemaGlass(r, p)
        }
        .padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = manrope(21, 700, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Under a face in a row: the gap over its name, the name's line, the part's line, what the words' first and last lines
 * keep of the font's own top and foot ([whole]), and how much wider than the face they may run.
 */
private const val CAST_WORDS_GAP = 12
private const val CAST_NAME_H = 28
private const val CAST_PART_H = 26
private const val CAST_WORDS_WHOLE = 6
private const val CAST_WORDS_OVER = 24

/** Someone in a row from their face's top to their part's foot: the face, two lines of name and one of part. */
val CAST_FACE_H = CardShape.PERSON.h + CAST_WORDS_GAP + 2 * CAST_NAME_H + CAST_PART_H + CAST_WORDS_WHOLE

/**
 * Words under a face or a tile, cut short ("…"), keep their letters whole: Compose clips cut words to their box, and the
 * kit's lines are shorter than Manrope's own, so the tails of g, p, q and y went. Their first and last lines keep the
 * font's own top and foot.
 */
private fun TextStyle.whole() = copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))

/**
 * Someone of Top Cast (DetailsSheet.castAvatar) at the size of someone in a row ([CardShape.PERSON], Buscar's people
 * too): their face in its circle, 6 % larger with the ring round it as it takes the focus ([LiftCard]); their name under
 * it (in the accent while focused, in two lines rather than cut) and their part. Their [photo], asked for at [photoSize]
 * and framed on the face ([PersonPhoto]), fills the circle; without one, their [initials] on the glass. The household,
 * 13 December 2026, found Vesper Home's 80 small, then this sheet's 96 too. [card] goes on the face, which takes the
 * focus (a row's RowFocus.card).
 */
@Composable
fun CastFace(name: String, part: String?, initials: String, photo: String?, photoSize: Int, onClick: () -> Unit,
             modifier: Modifier = Modifier, card: Modifier = Modifier, onFocused: (Boolean) -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val shape = CardShape.PERSON
    Column(modifier
        // Over its neighbours while it has the focus, its zoom and ring with it
        .zIndex(if (focused) 1f else 0f)
        .onFocusChanged {
            if (it.hasFocus != focused) {
                focused = it.hasFocus
                onFocused(it.hasFocus)
            }
        }
        .width(shape.w.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LiftCard(shape, onClick = onClick, modifier = card, art = { art ->
            if (photo != null) {
                PersonPhoto(photo, photoSize, photoSize, Color(0x1EFFFFFF), Look.Dark.quiet, art, description = name)
            } else {
                Box(art.background(Color(0x1EFFFFFF)), contentAlignment = Alignment.Center) {
                    BasicText(initials, style = manrope(56, 700, Look.Dark.body), maxLines = 1)
                }
            }
        })
        Spacer(Modifier.height(CAST_WORDS_GAP.dp))
        BasicText(name, Modifier.requiredWidth((shape.w + CAST_WORDS_OVER).dp).zIndex(2f),
            style = Type.cardName.copy(color = lerp(Look.Dark.body, Look.Dark.text, p), textAlign = TextAlign.Center).whole(),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (part != null) {
            BasicText(part, Modifier.requiredWidth((shape.w + CAST_WORDS_OVER).dp).zIndex(2f),
                style = Type.cardLine.copy(color = lerp(Look.Dark.meta, Look.Dark.text, p), textAlign = TextAlign.Center).whole(),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A wide tile's picture, 16:9, Inicio's landscape cards' size (CardShape.LAND): four whole across a page, the fifth cut. */
const val WIDE_W = 347
const val WIDE_H = 195

/**
 * A wide tile under a title's card (its episodes, its saga), in the shelves' manner: the picture rounded, the ring round
 * its frame and 6 % larger with the focus, its [title] and [sub] under it. [art] fills the picture; [modifier] goes on the
 * picture, which takes the focus.
 */
@Composable
fun WideTile(title: String, sub: AnnotatedString?, onClick: () -> Unit, modifier: Modifier = Modifier,
             onLongClick: (() -> Unit)? = null, onFocused: (Boolean) -> Unit = {}, art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Column(Modifier.width((WIDE_W + 2 * Cinema.PAD).dp)) {
        Box(modifier
            .press(onClick, onLongClick) { focused = it; onFocused(it) }
            .size((WIDE_W + 2 * Cinema.PAD).dp, (WIDE_H + 2 * Cinema.PAD).dp)
            .graphicsLayer { val s = zoom(Cinema.ZOOM, p.value); scaleX = s; scaleY = s }
            .drawWithContent { drawContent(); cinemaRing(28.dp.toPx(), p.value) }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(WIDE_W.dp, WIDE_H.dp).clip(RoundedCornerShape(22.dp)).background(LocalLook.current.surface),
                content = art)
        }
        BasicText(title, Modifier.padding(start = 8.dp, top = 10.dp, end = 8.dp),
            style = Type.cardName.copy(color = lerp(Look.Dark.body, Look.Dark.text, p.value)).whole(), maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        if (sub != null) {
            BasicText(sub, Modifier.padding(start = 8.dp, top = 2.dp, end = 8.dp), style = Type.cardLine.whole(), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}
