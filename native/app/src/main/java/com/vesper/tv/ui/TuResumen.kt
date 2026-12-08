package com.vesper.tv.ui

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.inter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Tu resumen's colours (docs/redesign/TuResumen), the same in every mode: it draws dark over its art in all three. */
private object ResumenColors {
    val ground = Color(0xFF050608)
    val number = Color(0xFFFFFFFF)
    val heading = Color(0xFFDADDE3)
    val spark = Color(0xFFE6E8EC)
    /** Vesper's evening star beside its name (the screensaver's dot). */
    val star = Color(0xFFFFE3B0)
    val flame = Color(0xFFFFC15C)
    /** The scrim over the art from the left: .90, .78 at 40 %, .25 at 75 %, .15 at the right. */
    val scrim = intArrayOf(0xE6050608.toInt(), 0xC7050608.toInt(), 0x40050608, 0x26050608)
}

/** What each card shows of the titles, and which OK opens: pure, from the summary. */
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
}

private val scrims = HashMap<Float, ImageBitmap>()

/** The scrim baked once at the screen's pixels: one row stretched down (a full-screen gradient costs the Streamer a frame). */
private fun scrim(scale: Float): ImageBitmap = synchronized(scrims) {
    scrims.getOrPut(scale) {
        val width = (1920f * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, 1, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, ResumenColors.scrim, floatArrayOf(0f, .4f, .75f, 1f), Shader.TileMode.CLAMP)
        android.graphics.Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), 1f, paint)
        bitmap.prepareToDraw()
        bitmap.asImageBitmap()
    }
}

/** The card's art at a quarter size, blurred once on the CPU: the tiles' glass over still art (no live blur). */
private fun blurOnce(source: Bitmap): Bitmap {
    val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return Bitmap.createBitmap(Blur.boxBlur3(pixels, bitmap.width, bitmap.height, 6), bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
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
 * Tu resumen (docs/redesign/TuResumen; Kodyfin's Wrapped): the summary of [key] as a sequence of cards, "Tu resumen de
 * noviembre · 3 de 7". Right and Left move between them (nothing moves by itself), Up and Down between a card's titles,
 * OK opens the title's page, Back leaves. Its words come in from the side in 240 ms and leave in 160.
 */
@Composable
fun TuResumenScreen(key: String, onOpen: (Title) -> Unit, onBack: () -> Unit) {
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
    TuResumenContent(summary, titles, onOpen, onBack)
}

/**
 * The cards of [summary] once it has come (null: the ground alone, which already takes Back), with [titles]' pictures
 * and the pages OK opens: what [TuResumenScreen] draws, and the PC's shots with an invented month.
 */
@Composable
internal fun TuResumenContent(summary: Summary?, titles: Map<UUID, Title>, onOpen: (Title) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val covered = LocalCovered.current
    val scale = LocalDensity.current.density
    val accent = LocalLook.current.accentName
    val dark = remember(accent) { Look(Mode.OSCURO, accent) }
    var blurred by remember { mutableStateOf<ImageBitmap?>(null) }
    val focus = remember { FocusRequester() }
    var shown by remember { mutableIntStateOf(0) }
    var target by remember { mutableIntStateOf(0) }
    var picked by remember { mutableIntStateOf(0) }
    val fade = remember { Animatable(0f) }
    val shift = remember { Animatable(0f) }
    val current = summary
    val cards = remember(current) { current?.let(Resumen::cards).orEmpty() }
    fun backdropOf(card: String): String? = current?.let { s ->
        (ResumenCards.picks(card, s) + s.titles.map { it.brief.id }).firstNotNullOfOrNull { titles[it]?.backdrop }
    }
    val hoursArt = if (titles.isEmpty()) null else backdropOf(Resumen.HOURS)
    LaunchedEffect(hoursArt) {
        val url = hoursArt ?: return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(480, 270).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        blurred = withContext(Dispatchers.Default) { blurOnce(bitmap) }.asImageBitmap()
    }
    LaunchedEffect(target, cards) {
        if (cards.isEmpty()) return@LaunchedEffect
        if (target != shown) {
            fade.animateTo(0f, tween(160))
            shift.snapTo(if (target > shown) 48f else -48f)
            shown = target
            picked = 0
        }
        coroutineScope {
            launch { fade.animateTo(1f, tween(240)) }
            launch { shift.animateTo(0f, tween(240, easing = FastOutSlowInEasing)) }
        }
    }
    LaunchedEffect(covered, cards) {
        if (covered || cards.isEmpty()) return@LaunchedEffect
        awaitFrame()
        runCatching { focus.requestFocus() }
    }
    val card = cards.getOrNull(shown)
    val picks = if (current != null && card != null) ResumenCards.picks(card, current) else emptyList()

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(ResumenColors.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back, Key.Escape -> onBack()
                Key.DirectionRight -> if (target < cards.lastIndex) target++
                Key.DirectionLeft -> if (target > 0) target--
                Key.DirectionDown -> if (picked < picks.lastIndex) picked++
                Key.DirectionUp -> if (picked > 0) picked--
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> picks.getOrNull(picked)?.let(titles::get)?.let(onOpen)
                else -> return@onPreviewKeyEvent false
            }
            true
        }
        .focusRequester(focus)
        .focusable()) {
        // Until the summary is read: the loading mark, light on the dark ground every mode draws here
        LoadingMark(current == null, Modifier.fillMaxSize(), color = Look.Dark.text)
        if (current == null || card == null) return@Box
        HeroBackdrop(backdropOf(card))
        Image(remember(scale) { scrim(scale) }, contentDescription = null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize())
        Segments(cards.size, shown)
        Row(Modifier.offset(120.dp, 104.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText("Vesper", style = TextStyle(fontFamily = Inter.serif, fontSize = 34.sp, color = ResumenColors.number))
            Box(Modifier.offset(y = (-10).dp).padding(start = 3.dp).size(6.dp).background(ResumenColors.star, CircleShape))
            Spacer(Modifier.width(22.dp))
            BasicText(stringResource(R.string.resumen_eyebrow, ResumenKeeper.title(context, current), shown + 1, cards.size).uppercase(),
                style = inter(17, 650, Look.Dark.body, 22, tracking = .12f))
        }
        val next = cards.getOrNull(shown + 1)
        val hint = listOfNotNull(
            stringResource(R.string.resumen_open).takeIf { picks.any { it in titles } },
            when {
                next == Resumen.CLOSING -> stringResource(R.string.resumen_next_closing)
                next != null -> stringResource(R.string.resumen_next, stringResource(cardTitle(next)).replaceFirstChar { it.lowercase() })
                else -> stringResource(R.string.resumen_leave)
            },
        ).joinToString(" · ")
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = fade.value
            translationX = shift.value.dp.toPx()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) {
            Placed(stringResource(cardTitle(card)), 120, 206, inter(22, 650, ResumenColors.heading, 28))
            when (card) {
                Resumen.HOURS -> HoursCard(current, titles, blurred, dark, hint)
                Resumen.TOP -> TopCard(current, titles, picked, hint)
                Resumen.FAVOURITES -> FavouritesCard(current, titles, picked, hint)
                Resumen.GENRES_CARD -> GenresCard(current, titles, hint)
                Resumen.DAYS -> DaysCard(current, hint)
                Resumen.ANIME -> AnimeCard(current, titles, hint)
                else -> ClosingCard(current, hint)
            }
        }
    }
}

/** Text at a place of the board. */
@Composable
private fun Placed(text: String, x: Int, y: Int, style: TextStyle, width: Int? = null, lines: Int = 1) {
    BasicText(text, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.offset(x.dp, y.dp).then(if (width != null) Modifier.width(width.dp) else Modifier))
}

/** The cards' places along the top, those passed and the one on show lit. */
@Composable
private fun Segments(count: Int, shown: Int) {
    Canvas(Modifier.offset(120.dp, 56.dp).size(1680.dp, 5.dp)) {
        val gap = 10.dp.toPx()
        val width = (size.width - gap * (count - 1)) / count
        for (index in 0 until count) {
            drawRoundRect(if (index <= shown) Look.Dark.text else Look.Dark.track, topLeft = Offset(index * (width + gap), 0f),
                size = Size(width, size.height), cornerRadius = CornerRadius(3.dp.toPx()))
        }
    }
}

/** Gemini's line for a card, when one passed its checks; the card keeps its own words without it. */
@Composable
private fun Spark(text: String?, y: Int) {
    if (text.isNullOrEmpty()) return
    Placed(text, 120, y, inter(26, 520, ResumenColors.spark, 37), width = 860, lines = 2)
}

@Composable
private fun Hint(text: String) = Placed(text, 120, 1000, inter(19, 500, Look.Dark.meta, 24))

@Composable
private fun Poster(title: Title?, width: Int, height: Int, radius: Int) {
    AsyncImage(model = title?.art, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(radius.dp)).background(Look.Dark.chip))
}

/** A title at the card's foot (the board's TU SERIE DEL MES): its poster, what it is, its name and the keys. */
@Composable
private fun FootTitle(label: String, line: String, title: Title?, hint: String) {
    Row(Modifier.offset(120.dp, 880.dp), verticalAlignment = Alignment.CenterVertically) {
        Poster(title, 84, 126, 12)
        Spacer(Modifier.width(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(label.uppercase(), style = inter(16, 650, Look.Dark.meta, 20, tracking = .12f))
            BasicText(line, style = inter(30, 680, ResumenColors.number, 36), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(1100.dp))
            BasicText(hint, style = inter(19, 500, Look.Dark.meta, 24))
        }
    }
}

/** A picked row's veil and ring (the pill whose panel is open, the player's). */
private fun Modifier.picked(on: Boolean) = drawBehind {
    if (!on) return@drawBehind
    val radius = CornerRadius(20.dp.toPx())
    drawRoundRect(Look.Player.pillActive, cornerRadius = radius)
    drawRoundRect(Look.Player.pillActiveRing, cornerRadius = radius, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
}

@Composable
private fun HoursCard(s: Summary, titles: Map<UUID, Title>, blurred: ImageBitmap?, dark: Look, hint: String) {
    Placed(stringResource(R.string.resumen_hours, s.hours), 112, 236, inter(220, 780, ResumenColors.number, 220, tracking = -.05f))
    Placed(stringResource(R.string.resumen_days_of, s.activeDays, s.periodDays), 120, 470, inter(32, 560, Look.Dark.text, 40))
    val tiles = listOf(
        Triple(s.films, pluralStringResource(R.plurals.resumen_films_label, s.films), false),
        Triple(s.episodes, pluralStringResource(R.plurals.resumen_episodes_label, s.episodes), false),
        Triple(s.streak, pluralStringResource(R.plurals.resumen_streak_label, s.streak), true),
    )
    tiles.forEachIndexed { index, (number, label, flame) -> GlassTile(number, label, flame, 120 + index * 248, 548, blurred, dark) }
    Spark(s.texts[Resumen.HOURS], 742)
    val year = s.kind == Resumen.PeriodKind.YEAR
    val series = s.topSeries
    val film = s.topFilm
    when {
        series != null -> FootTitle(stringResource(if (year) R.string.resumen_series_year else R.string.resumen_series_month),
            "${series.brief.name} · ${duration(series.minutes)}", titles[series.brief.id], hint)
        film != null -> FootTitle(stringResource(if (year) R.string.resumen_film_year else R.string.resumen_film_month),
            film.brief.name, titles[film.brief.id], hint)
        else -> Hint(hint)
    }
}

/** One of the time card's three numbers on glass: the card's art blurred once under a tint (the board's .glass). */
@Composable
private fun GlassTile(number: Int, label: String, flame: Boolean, x: Int, y: Int, blurred: ImageBitmap?, dark: Look) {
    val shape = RoundedCornerShape(28.dp)
    Column(Modifier
        .offset(x.dp, y.dp)
        .size(230.dp, 150.dp)
        .clip(shape)
        .drawBehind {
            blurred?.let {
                drawImage(it, srcOffset = IntOffset.Zero, srcSize = IntSize(it.width, it.height),
                    dstOffset = IntOffset(-x.dp.roundToPx(), -y.dp.roundToPx()),
                    dstSize = IntSize(1920.dp.roundToPx(), 1080.dp.roundToPx()))
            }
            glass(dark, 28.dp.toPx())
        }
        .padding(horizontal = 26.dp, vertical = 24.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("$number", style = inter(54, 760, ResumenColors.number, 60, tabular = true))
            if (flame) {
                Spacer(Modifier.width(10.dp))
                Flame(34)
            }
        }
        BasicText(label, style = inter(21, 560, Look.Dark.body, 26), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The streak's flame (the board's #FFC15C, 34 px): a drop with a lighter heart, drawn. */
@Composable
private fun Flame(side: Int) {
    Canvas(Modifier.size((side * .75f).dp, side.dp)) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * .5f, 0f)
            cubicTo(w * .95f, h * .38f, w, h * .62f, w * .86f, h * .8f)
            cubicTo(w * .7f, h, w * .3f, h, w * .14f, h * .8f)
            cubicTo(0f, h * .62f, w * .1f, h * .42f, w * .3f, h * .3f)
            cubicTo(w * .32f, h * .45f, w * .4f, h * .52f, w * .46f, h * .5f)
            cubicTo(w * .4f, h * .3f, w * .42f, h * .14f, w * .5f, 0f)
            close()
        }
        drawPath(path, ResumenColors.flame)
        drawCircle(ResumenColors.star, radius = w * .2f, center = Offset(w * .5f, h * .74f))
    }
}

@Composable
private fun TopCard(s: Summary, titles: Map<UUID, Title>, picked: Int, hint: String) {
    Placed(stringResource(R.string.resumen_top_sub), 120, 250, inter(32, 560, Look.Dark.text, 40))
    s.titles.take(5).forEachIndexed { index, ranked ->
        Row(Modifier.offset(100.dp, (322 + index * 118).dp).size(1040.dp, 108.dp).picked(index == picked).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BasicText("${index + 1}", style = inter(48, 780, ResumenColors.number, 56, tabular = true, ),
                modifier = Modifier.width(58.dp))
            Poster(titles[ranked.brief.id], 60, 90, 10)
            Spacer(Modifier.width(22.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(ranked.brief.name, style = inter(30, 680, ResumenColors.number, 36), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val parts = listOfNotNull(duration(ranked.minutes),
                    if (ranked.brief.series) pluralStringResource(R.plurals.resumen_episodes_count, ranked.episodes, ranked.episodes)
                        .takeIf { ranked.episodes > 0 } else null)
                BasicText(parts.joinToString(" · "), style = inter(21, 500, Look.Dark.meta, 26))
            }
        }
    }
    Hint(hint)
}

@Composable
private fun FavouritesCard(s: Summary, titles: Map<UUID, Title>, picked: Int, hint: String) {
    val year = s.kind == Resumen.PeriodKind.YEAR
    val rows = buildList {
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
    rows.forEachIndexed { index, (label, brief, line) ->
        Row(Modifier.offset(100.dp, (282 + index * 278).dp).size(1100.dp, 266.dp).picked(index == picked).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Poster(titles[brief.id], 160, 240, 16)
            Spacer(Modifier.width(32.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(label.uppercase(), style = inter(16, 650, Look.Dark.meta, 20, tracking = .12f))
                BasicText(brief.name, style = inter(44, 680, ResumenColors.number, 52), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(820.dp))
                BasicText(line, style = inter(26, 560, Look.Dark.body, 34))
            }
        }
    }
    Spark(s.texts[Resumen.FAVOURITES], 850)
    Hint(hint)
}

@Composable
private fun GenresCard(s: Summary, titles: Map<UUID, Title>, hint: String) {
    s.genres.forEachIndexed { index, genre ->
        val y = 280 + index * 112
        Placed(genre.name, 120, y, inter(34, 680, ResumenColors.number, 40))
        Placed(stringResource(R.string.resumen_share, genre.share), 1000, y + 36, inter(30, 760, ResumenColors.number, 36))
        Canvas(Modifier.offset(120.dp, (y + 54).dp).size(860.dp, 10.dp)) {
            val radius = CornerRadius(size.height / 2f)
            drawRoundRect(Look.Dark.track, cornerRadius = radius)
            val fill = size.width * genre.share.coerceIn(0, 100) / 100f
            if (fill >= size.height) drawRoundRect(Look.Dark.text, size = Size(fill, size.height), cornerRadius = radius)
        }
    }
    Spark(s.texts[Resumen.GENRES_CARD], 744)
    val title = s.genreTitle?.let { id -> s.titles.firstOrNull { it.brief.id == id } }
    val genre = s.genres.firstOrNull()
    if (title != null && genre != null) FootTitle(genre.name, "${title.brief.name} · ${duration(title.minutes)}", titles[title.brief.id], hint)
    else Hint(hint)
}

@Composable
private fun DaysCard(s: Summary, hint: String) {
    val names = LocalContext.current.resources.getStringArray(R.array.weekdays)
    val letters = LocalContext.current.resources.getStringArray(R.array.resumen_weekday_letters)
    Placed(names[s.weekday].replaceFirstChar { it.uppercase() }, 112, 236, inter(120, 780, ResumenColors.number, 132, tracking = -.03f))
    Placed(stringResource(R.string.resumen_day_is) + " · " + stringResource(R.string.resumen_share_hours, s.weekdayShare), 120, 384,
        inter(32, 560, Look.Dark.text, 40))
    val most = (s.days.maxOrNull() ?: 0).coerceAtLeast(1)
    s.days.forEachIndexed { index, minutes ->
        val x = 120 + index * 96
        Canvas(Modifier.offset(x.dp, 470.dp).size(64.dp, 230.dp)) {
            val height = (size.height * minutes / most).coerceAtLeast(6.dp.toPx())
            drawRoundRect(if (index == s.weekday) Look.Dark.text else Look.Dark.track, topLeft = Offset(0f, size.height - height),
                size = Size(size.width, height), cornerRadius = CornerRadius(10.dp.toPx()))
        }
        BasicText(letters[index], style = inter(21, 560, Look.Dark.body, 26).copy(textAlign = TextAlign.Center),
            modifier = Modifier.offset(x.dp, 712.dp).width(64.dp))
    }
    Row(Modifier.offset(120.dp, 774.dp), verticalAlignment = Alignment.CenterVertically) {
        Flame(30)
        Spacer(Modifier.width(14.dp))
        BasicText(pluralStringResource(R.plurals.resumen_streak_line, s.streak, s.streak), style = inter(30, 650, Look.Dark.text, 36))
    }
    Spark(s.texts[Resumen.DAYS], 846)
    Hint(hint)
}

@Composable
private fun AnimeCard(s: Summary, titles: Map<UUID, Title>, hint: String) {
    Placed(stringResource(R.string.resumen_share, s.animeShare), 112, 236, inter(220, 780, ResumenColors.number, 220, tracking = -.05f))
    Placed(stringResource(R.string.resumen_anime_share), 120, 470, inter(32, 560, Look.Dark.text, 40))
    Placed(stringResource(R.string.resumen_anime_rest, 100 - s.animeShare), 120, 520, inter(26, 560, Look.Dark.body, 34))
    Canvas(Modifier.offset(120.dp, 584.dp).size(860.dp, 14.dp)) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(Look.Dark.track, cornerRadius = radius)
        val fill = size.width * s.animeShare.coerceIn(0, 100) / 100f
        if (fill >= size.height) drawRoundRect(Look.Dark.text, size = Size(fill, size.height), cornerRadius = radius)
    }
    Spark(s.texts[Resumen.ANIME], 640)
    val title = s.animeTitle?.let { id -> s.titles.firstOrNull { it.brief.id == id } }
    if (title != null) FootTitle(stringResource(R.string.resumen_anime), "${title.brief.name} · ${duration(title.minutes)}", titles[title.brief.id], hint)
    else Hint(hint)
}

@Composable
private fun ClosingCard(s: Summary, hint: String) {
    val context = LocalContext.current
    val period = if (s.kind == Resumen.PeriodKind.YEAR) "${s.start.year}" else ResumenKeeper.monthName(context, s.start.monthValue)
    val next = if (s.kind == Resumen.PeriodKind.YEAR) "${s.start.year + 1}" else ResumenKeeper.monthName(context, s.end.monthValue)
    Placed(stringResource(R.string.resumen_closing_line, period), 112, 236, inter(96, 780, ResumenColors.number, 104, tracking = -.03f),
        width = 1300, lines = 2)
    Placed(stringResource(R.string.resumen_row_value, s.hours, pluralStringResource(R.plurals.resumen_films_count, s.films, s.films),
        pluralStringResource(R.plurals.resumen_episodes_count, s.episodes, s.episodes)), 120, 470, inter(32, 560, Look.Dark.text, 40))
    Spark(s.texts[Resumen.CLOSING], 540)
    Placed(stringResource(R.string.resumen_see_you, next), 120, 660, inter(40, 650, ResumenColors.heading, 48))
    Hint(hint)
}
