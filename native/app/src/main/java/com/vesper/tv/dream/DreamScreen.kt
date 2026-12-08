package com.vesper.tv.dream

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.services.MyListDates
import com.vesper.tv.ui.Freshness
import com.vesper.tv.ui.look.Accent
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.inter
import com.vesper.tv.ui.pluralSeasons
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The board's colours (docs/redesign: Salvapantallas), dark in every mode. */
private object DreamColors {
    val ground = Color(0xFF050608)
    val clock = Color(0xF0F4F5F7)
    val body = Color(0xFFDADDE3)
    val name = Color(0xFFF4F5F7)
    val mark = Color(0xDBF4F5F7)
    val dot = Color(0xFFFFE3B0)
    val glow = Color(0xFFFFD696)
}

private object DreamStyles {
    val clock = inter(150, 300, DreamColors.clock, line = 150, tracking = -0.04f, tabular = true)
    val date = inter(26, 520, DreamColors.body, line = 32)
    val eyebrow = inter(18, 650, DreamColors.body, line = 22, tracking = 0.14f)
    val meta = inter(22, 520, DreamColors.body, line = 30)
    val plot = inter(24, 420, DreamColors.body, line = 35)
    /** The name where a title has no logo, or a dark one: the largest of three sizes that fits one line. */
    val names = listOf(84, 60, 44).map { inter(it, 720, DreamColors.name, line = it * 11 / 10, tracking = -0.025f) }
    val mark = TextStyle(fontFamily = Inter.serif, fontSize = 46.sp, lineHeight = 46.sp, color = DreamColors.mark)
}

/** The text block's width, the plot's, and the logo's box (docs/redesign: Salvapantallas). */
private const val TEXT_W = 900
private const val PLOT_W = 820
private const val LOGO_W = 480
private const val LOGO_H = 96

/** A title on show: what its text block draws, its logo already loaded (null: its name instead). */
private class Story(val entry: DreamTitle, val logo: ImageBitmap?)

private class Loaded(val entry: DreamTitle, val backdrop: ImageBitmap, val logo: ImageBitmap?)

/**
 * Vesper's screensaver (docs/redesign: Salvapantallas, with Kodyfin's behaviour): the titles of Seguir
 * viendo, Mi lista, the Top 10 and the new ones, one from each in turn, each over its backdrop with the line
 * that says why it shows, its logo (or name), its facts and its plot bottom left; the time and the date (and
 * the temperature, when a recent forecast is kept) top right, and the mark bottom right. Only fades move:
 * each backdrop stays still 20 s and crossfades into the next in 1.5 s, two layers taking turns, while the
 * text fades out and the next title's in, in the same place. Nothing kept, the clock alone stays.
 */
@Composable
fun DreamScreen() {
    Board(look = remember { Look(Mode.OSCURO, Accent.MENTA) }) {
        Box(Modifier.fillMaxSize().background(DreamColors.ground)) { Show() }
    }
}

@Composable
private fun BoxScope.Show() {
    val context = LocalContext.current
    val slides by produceState<List<DreamTitle>?>(null) { value = slides(context) }
    val opening = remember { Animatable(0f) }
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(0f) }
    // Two text places take turns, so the next title's composes unseen while the backdrops cross
    val stories = remember { mutableStateListOf<Story?>(null, null) }
    val storyAlpha = remember { List(2) { Animatable(0f) } }
    // The time, the date and the mark: two copies that trade places under a crossfade (ClockGuard)
    val turns = remember { mutableStateListOf(0, 0) }
    val copyAlpha = remember { listOf(Animatable(1f), Animatable(0f)) }
    var onTop by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { WeatherKeeper.load(context) }
        opening.animateTo(1f, tween(DreamTiming.OPEN_MS, easing = LinearEasing))
    }
    LaunchedEffect(slides) {
        val list = slides?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        var at = 0
        var next = async { load(context, list[at]) }
        // The first backdrop after the window's fade
        snapshotFlow { opening.value }.first { it >= 1f }
        var front = 0
        var turn = 0
        var moved = SystemClock.uptimeMillis()
        var misses = 0
        while (true) {
            val loaded = next.await()
            if (loaded == null) {
                // A picture that does not come: the next title; when none comes, the clock alone a while
                misses++
                if (misses >= list.size) {
                    delay(DreamTiming.STILL_MS)
                    misses = 0
                }
                at = (at + 1) % list.size
                next = async { load(context, list[at]) }
                continue
            }
            misses = 0
            val leaving = front
            front = 1 - front
            storyAlpha[front].snapTo(0f)
            stories[front] = Story(loaded.entry, loaded.logo)
            launch { storyAlpha[leaving].animateTo(0f, tween(DreamTiming.TEXT_FADE_MS)) }
            if (over != null && SystemClock.uptimeMillis() - moved >= ClockGuard.MOVE_EVERY_MS) {
                moved = SystemClock.uptimeMillis()
                turn++
                val coming = 1 - onTop
                val staying = onTop
                turns[coming] = turn
                launch {
                    // The new copy fades in whole over the old before the old fades out: the glyphs never dim
                    copyAlpha[coming].snapTo(0f)
                    onTop = coming
                    copyAlpha[coming].animateTo(1f, tween(ClockGuard.TRADE_MS))
                    copyAlpha[staying].animateTo(0f, tween(ClockGuard.TRADE_MS))
                }
            }
            fade.snapTo(0f)
            under = over
            over = loaded.backdrop
            fade.animateTo(1f, tween(DreamTiming.CROSSFADE_MS, easing = LinearEasing))
            under = null
            stories[leaving] = null
            launch { storyAlpha[front].animateTo(1f, tween(DreamTiming.TEXT_FADE_MS)) }
            if (list.size == 1) awaitCancellation()
            delay(DreamTiming.STILL_MS - DreamTiming.PRELOAD_BEFORE_MS)
            at = (at + 1) % list.size
            next = async { load(context, list[at]) }
            delay(DreamTiming.PRELOAD_BEFORE_MS)
        }
    }

    under?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    over?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = fade.value })
    }
    Scrims()
    for (place in 0..1) stories[place]?.let { story -> StoryBlock(story) { storyAlpha[place].value } }
    val now = minute()
    val date = dateLine(now)
    val time = "%02d:%02d".format(now.hour, now.minute)
    for (copy in listOf(1 - onTop, onTop)) {
        Fixed(time, date, ClockGuard.spot(turns[copy])) { opening.value * copyAlpha[copy].value }
    }
}

/**
 * The board's scrims (from the left .72 to .10, from the bottom .70 to nothing at half the height) and,
 * behind the clock, a soft shade from the top right corner (Kodyfin's), so a bright sky reads as shade.
 */
@Composable
private fun Scrims() {
    val ground = DreamColors.ground
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.horizontalGradient(0f to ground.copy(alpha = .72f), .45f to ground.copy(alpha = .35f),
            .75f to ground.copy(alpha = .10f), 1f to ground.copy(alpha = .10f)))
        drawRect(Brush.verticalGradient(.5f to ground.copy(alpha = 0f), 1f to ground.copy(alpha = .70f)))
        val corner = Offset(size.width, 0f)
        val radius = 1400.dp.toPx()
        scale(scaleX = 1f, scaleY = 600f / 1400f, pivot = corner) {
            drawCircle(Brush.radialGradient(0f to ground.copy(alpha = .5f), .45f to ground.copy(alpha = .3f),
                1f to ground.copy(alpha = 0f), center = corner, radius = radius), radius = radius, center = corner)
        }
    })
}

/** The time and the date top right, the mark bottom right, at a spot of the burn-in guard. */
@Composable
private fun BoxScope.Fixed(time: String, date: String, spot: Pair<Int, Int>, alpha: () -> Float) {
    val (x, y) = spot
    Column(Modifier.align(Alignment.TopEnd).padding(top = 84.dp, end = 120.dp).offset(x.dp, y.dp)
        .graphicsLayer { this.alpha = alpha() }, horizontalAlignment = Alignment.End) {
        BasicText(time, style = DreamStyles.clock, maxLines = 1)
        BasicText(date, style = DreamStyles.date, maxLines = 1, modifier = Modifier.padding(top = 12.dp))
    }
    Row(Modifier.align(Alignment.BottomEnd).padding(bottom = 120.dp, end = 120.dp).offset(x.dp, y.dp)
        .graphicsLayer { this.alpha = alpha() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.app_name), style = DreamStyles.mark, maxLines = 1)
        // The evening star over the name (.6 to .9 of a soft glow, as the board's box-shadow)
        Box(Modifier.offset(y = (-11).dp).size(8.dp).drawBehind {
            val reach = 14.dp.toPx()
            val glow = DreamColors.glow
            drawCircle(Brush.radialGradient(0f to glow.copy(alpha = .66f), .14f to glow.copy(alpha = .64f),
                .43f to glow.copy(alpha = .35f), .71f to glow.copy(alpha = .11f), 1f to glow.copy(alpha = 0f),
                center = center, radius = reach), radius = reach)
            drawCircle(DreamColors.dot, radius = size.minDimension / 2)
        })
    }
}

/** A title's block, bottom left: why it shows, its logo or name, its facts and two lines of plot. */
@Composable
private fun BoxScope.StoryBlock(story: Story, alpha: () -> Float) {
    val title = story.entry.title
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.align(Alignment.BottomStart).padding(start = 120.dp, bottom = 120.dp).width(TEXT_W.dp)
        .graphicsLayer { this.alpha = alpha() }) {
        BasicText(lineText(story.entry).uppercase(locale), style = DreamStyles.eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val logo = story.logo
        if (logo != null) {
            Image(logo, contentDescription = title.name, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = Modifier.padding(top = 20.dp).size(LOGO_W.dp, LOGO_H.dp))
        } else {
            Name(title.name, Modifier.padding(top = 20.dp))
        }
        val facts = facts(title)
        if (facts.isNotEmpty()) {
            BasicText(facts, style = DreamStyles.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 18.dp))
        }
        title.overview?.let {
            BasicText(it, style = DreamStyles.plot, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp).width(PLOT_W.dp))
        }
    }
}

/** The name at 84, 60 or 44 px, the largest that fits one line; in two lines at 44 when even that does not. */
@Composable
private fun Name(name: String, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 3)
    val width = with(LocalDensity.current) { TEXT_W.dp.roundToPx() }
    val fitting = remember(name, width) {
        DreamStyles.names.firstOrNull { style ->
            !measurer.measure(name, style, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = width)).didOverflowWidth
        }
    }
    if (fitting != null) {
        BasicText(name, style = fitting, maxLines = 1, modifier = modifier)
    } else {
        BasicText(name, style = DreamStyles.names.last(), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier)
    }
}

/** The line that says why a title shows, as its source words it (DreamOrder.line). */
@Composable
private fun lineText(entry: DreamTitle): String {
    val line = remember(entry) { DreamOrder.line(entry, System.currentTimeMillis() / 1000, Freshness.series) }
    return when (line) {
        is DreamLine.Continue -> listOfNotNull(
            stringResource(R.string.row_continue),
            when {
                line.season != null && line.episode != null -> stringResource(R.string.dream_episode, line.season, line.episode)
                line.episode != null -> stringResource(R.string.dream_episode_only, line.episode)
                else -> null
            },
            line.leftMinutes?.let { stringResource(R.string.left, spokenMinutes(it)) },
        ).joinToString(" · ")
        is DreamLine.InList -> stringResource(R.string.dream_in_list) + when (line.fresh) {
            Fresh.SEASON -> " · " + stringResource(R.string.chip_new_season)
            Fresh.EPISODE -> " · " + stringResource(R.string.chip_new_episode)
            null -> ""
        }
        is DreamLine.Ranked -> stringResource(R.string.top10_rank, line.rank)
        is DreamLine.New -> stringResource(when {
            line.thisWeek && line.series -> R.string.dream_new_episodes
            line.thisWeek -> R.string.dream_new_film
            line.series -> R.string.row_new_episodes
            else -> R.string.row_new_movies
        })
    }
}

/** "2022 · Drama · Misterio · 3 temporadas"; a film's length; an episode's own name. */
@Composable
private fun facts(title: Title): String = when (title.kind) {
    Kind.EPISODE -> listOfNotNull(title.episodeName)
    Kind.SERIES -> listOfNotNull(title.year?.toString()) + title.genres + listOfNotNull(title.seasons?.let { pluralSeasons(it) })
    else -> listOfNotNull(title.year?.toString()) + title.genres + listOfNotNull(title.minutes?.let(::spokenMinutes))
}.joinToString(" · ")

/** The time, moving as each minute starts. */
@Composable
private fun minute(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
            now = LocalDateTime.now()
        }
    }
    return now
}

/** "lunes, 7 de diciembre · 13°": the temperature while a recent forecast is kept (no request of its own). */
@Composable
private fun dateLine(now: LocalDateTime): String {
    val locale = LocalConfiguration.current.locales[0]
    val pattern = stringResource(R.string.dream_date)
    val day = remember(pattern, locale, now.toLocalDate()) { DateTimeFormatter.ofPattern(pattern, locale).format(now) }
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, System.currentTimeMillis() / 1000)
    return if (sky == null) day else day + " · " + Weather.degrees(sky.temperature)
}

/**
 * The titles, from what Inicio and Mi lista kept; Mi lista asked here once a day at most (5 s at most) when
 * no copy of a day is kept, so its titles show without its page having been opened. Each start begins at
 * another title.
 */
private suspend fun slides(context: Context): List<DreamTitle> = withContext(Dispatchers.IO) {
    var rows = DreamStore.read(context)
    val saved = rows.myListSaved
    var asked = "kept"
    if (saved == null || System.currentTimeMillis() - saved !in 0 until DreamTiming.LIST_KEEP_MS) {
        asked = "not asked"
        val server = VesperApp.of(context).server()
        if (server != null) {
            asked = try {
                val list = withTimeoutOrNull(DreamTiming.LIST_WAIT_MS) { server.myList(MyListDates.read(context)) }
                if (list != null) {
                    DreamStore.keepMyList(context, list)
                    rows = DreamStore.read(context)
                    "asked"
                } else "too slow"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("dream: Mi lista failed", failed)
                "failed"
            }
        }
    }
    val shown = DreamOrder.slides(rows)
    val prefs = context.getSharedPreferences("dream", Context.MODE_PRIVATE)
    val start = prefs.getInt("start", 0)
    prefs.edit().putInt("start", start + 1).apply()
    val counts = shown.groupingBy { it.source }.eachCount()
    Out.i("dream: ${shown.size} titles (continue ${counts[DreamSource.CONTINUE] ?: 0}, list ${counts[DreamSource.MY_LIST] ?: 0}, " +
        "top10 ${counts[DreamSource.TOP10] ?: 0}, new ${counts[DreamSource.NEW] ?: 0}), Mi lista $asked")
    DreamOrder.rotate(shown, start)
}

/**
 * A title's backdrop, at the screen's size and kept out of the memory cache (8 MB each: at most two are
 * held, the one on show and the next), and its logo, checked for a dark one that would vanish on the scrim.
 */
private suspend fun load(context: Context, entry: DreamTitle): Loaded? = withContext(Dispatchers.IO) {
    val loader = SingletonImageLoader.get(context)
    val url = entry.title.backdrop ?: return@withContext null
    val backdrop = (loader.execute(ImageRequest.Builder(context).data(url).size(1920, 1080)
        .memoryCachePolicy(CachePolicy.DISABLED).build()) as? SuccessResult)?.image?.toBitmap() ?: return@withContext null
    backdrop.prepareToDraw()
    val logo = entry.title.logo?.let { logoUrl ->
        (loader.execute(ImageRequest.Builder(context).data(logoUrl).size(LOGO_W, LOGO_H).scale(Scale.FIT).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).build()) as? SuccessResult)?.image?.toBitmap()
    }?.takeUnless { dark(it) }
    Loaded(entry, backdrop.asImageBitmap(), logo?.asImageBitmap())
}

private fun dark(bitmap: Bitmap): Boolean = runCatching {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    LogoTone.dark(pixels)
}.getOrDefault(false)
