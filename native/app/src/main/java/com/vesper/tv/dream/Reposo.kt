package com.vesper.tv.dream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.music.MusicHub
import com.vesper.tv.ui.AloneSky
import com.vesper.tv.ui.FadeSwap
import com.vesper.tv.ui.HeroBackdrop
import com.vesper.tv.ui.look.BarGlyph
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Evening
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Looks
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.eveningTone
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.skyIcon
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import com.vesper.tv.ui.look.PlayingBars

/*
 * Vesper Home's Ambient (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home
 * contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): its HomeActivity's enterAmbient, buildAmbientOverlay,
 * ambientShiftTick and the Art-Frame's ambientArtTick, written again here for Compose.
 */

/** The Art-Frame's pace: the next artwork every minute (AMBIENT_ART_MS), crossfading over 2.5 s (AMBIENT_FADE_MS). */
private const val ART_MS = 60_000L
private const val ART_FADE_MS = 2_500

/** Into the dim, as enterAmbient's interface fades away: 900 ms. */
private const val DIM_IN_MS = 900

/**
 * At rest, a third of Inicio's shade stays (Vesper Home's shade at .32), and the whole picture dims under the theme's ground
 * at .32: the household asked for a dim («un dim cuando la pantalla lleva tiempo sin tocarse»).
 */
private const val SHADE_KEPT = .32f
private const val DIM = .32f

/** The clock's and the credit's alpha at rest (the ambient overlay's .80, the credit's .72). */
private const val CLOCK_ALPHA = .80f
private const val CREDIT_ALPHA = .72f

/**
 * The clock's six places (ambientShiftTick): 14 dp left, none or right, level or 12 dp up (28 and 24 here), the move
 * taking 1.8 s, once a minute, so nothing stays lit in one place on the panel.
 */
private const val SHIFT_X = 28f
private const val SHIFT_Y = 24f
private const val SHIFT_MS = 1_800

/** Where the clock rests, 38 dp over the foot (76 here) at Inicio's margin, and the credit, 40 dp over it. */
private const val CLOCK_FOOT = 76
private const val CREDIT_FOOT = 80
/** The credit's widest, clear of the clock at the right. */
private const val CREDIT_W = 1080

/** The ambient overlay's shadows (setShadowLayer: 14 dp under the time, 10 dp under the rest; 70 % black). */
private val TIME_SHADOW = Shadow(Color(0xB3000000), Offset(0f, 4f), 28f)
private val WORDS_SHADOW = Shadow(Color(0xB3000000), Offset(0f, 3f), 20f)

/** The time (38 sp, 300, a breath of tracking), the weather (13 sp, 500, at .85) and the date (11 sp, 500, at .65). */
private val TIME = manrope(76, 300, Cinema.text, tracking = .01f, tabular = true).copy(shadow = TIME_SHADOW)
private val WEATHER = manrope(26, 500, Cinema.text.copy(alpha = .85f)).copy(shadow = WORDS_SHADOW)
private val DATE = manrope(22, 500, Cinema.text.copy(alpha = .65f)).copy(shadow = WORDS_SHADOW)
/** The credit: Vesper Home's 9.5 sp capitals at 21, the sofa's least for capitals (look.md, rule 2). */
private val CREDIT = manrope(21, 700, Cinema.text, tracking = .14f).copy(shadow = WORDS_SHADOW)

/**
 * Inicio en reposo, Vesper's only screensaver, as Vesper Home's Ambient (the household, 13 December 2026: «sí me gustaría un
 * dim cuando la pantalla lleva tiempo sin tocarse», Vesper Home's chosen). Inicio's artwork with nothing to act on: as it
 * opens the picture dims over 900 ms (a third of Inicio's shade left, the theme's ground over the whole picture, the
 * evening's tone kept), and the quiet words come in: at the foot's left the pick's name and year in capitals, at its right
 * a clock with the weather, the date and the music that plays, which moves a little every minute so nothing stays lit in
 * one place. Every minute the next of Inicio's picks fades in over 2.5 s (Vesper Home's Art-Frame). The picks are Inicio's,
 * kept as it last listed them ([DreamStore]), the first the one Inicio showed last; before Inicio first listed (a fresh
 * install), Inicio's sky. Nothing here keeps the screen on: the TV sleeps by its own time (Ajustes › Reposo). [at] fixes
 * the hour for the PC shots; on the TV it is now.
 */
@Composable
fun Reposo(at: LocalDateTime? = null) {
    val context = LocalContext.current
    Board(look = remember { Looks.load(context) }) { RestingInicio(context, at) }
}

/**
 * The screensaver inside Vesper (Ajustes › Reposo's Ver ahora), over the screen that opens it, as the TV will show it, in
 * the household's theme and under Vesper's own board. Any key closes it and goes nowhere else: a key's press arms it and
 * its release closes it, so the OK that opened it (a row clicks as OK is released) never closes it at once, and the key
 * that closes it never reaches the row the focus goes back to.
 */
@Composable
fun ReposoPreview(onClose: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var armed by remember { mutableStateOf(false) }
    Box(Modifier
        .fillMaxSize()
        .focusRequester(focus)
        .onPreviewKeyEvent { event ->
            when (event.type) {
                KeyEventType.KeyDown -> armed = true
                KeyEventType.KeyUp -> if (armed) onClose()
            }
            true
        }
        .focusable()) {
        RestingInicio(context, null)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable
private fun RestingInicio(context: Context, at: LocalDateTime?) {
    // No glass here: the picture's frost is never made, and the screen under the preview keeps its own
    CompositionLocalProvider(LocalFrost provides null) {
        val look = LocalLook.current
        val kept by produceState<KeptPicks?>(null) {
            value = withContext(Dispatchers.IO) {
                WeatherKeeper.load(context)
                DreamStore.picks(context)
            }
        }
        // Inicio's evening, read again every minute
        val evening by produceState(remember { eveningNow(context, at) }) {
            while (at == null) {
                delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
                value = eveningNow(context, null)
            }
        }
        val titles = kept?.titles.orEmpty()
        var pick by remember(titles) {
            mutableIntStateOf(titles.indexOfFirst { it.id.toString() == DreamStore.lastPick }.coerceAtLeast(0))
        }
        LaunchedEffect(titles) {
            if (kept != null) Out.i("dream: Inicio en reposo with ${titles.size} picks")
        }
        // The Art-Frame: the next pick every minute
        LaunchedEffect(titles) {
            if (titles.size < 2) return@LaunchedEffect
            while (true) {
                delay(ART_MS)
                pick = (pick + 1) % titles.size
            }
        }
        // Into the dim: 0 as it opens (Inicio's picture under its shade), 1 at rest
        val rest = remember { Animatable(0f) }
        LaunchedEffect(Unit) { rest.animateTo(1f, tween(DIM_IN_MS, easing = FastOutSlowInEasing)) }
        val title = titles.getOrNull(pick)
        Box(Modifier.fillMaxSize()) {
            if (title != null) {
                val tone by eveningTone(evening)
                HeroBackdrop(title.backdrop, title.art, Evening.tone(tone), fadeMs = ART_FADE_MS)
            } else if (kept != null) {
                AloneSky(shown = true)
            }
            val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
            shade?.let { ScreenLayer(it) { 1f - (1f - SHADE_KEPT) * rest.value } }
            // The dim, in the theme's ground: a plain colour, cheap over the whole screen
            Spacer(Modifier.fillMaxSize().drawBehind { drawRect(look.ground, alpha = DIM * rest.value) })
            // The atmosphere's place (Vesper Home's AtmosphereView: snow, rain, leaves, embers), over the dim and under the
            // words, should Inicio's come here too. Vesper Home pauses its own in Ambient, so it would rest still or slow.
            title?.let {
                Credit(it, alpha = { CREDIT_ALPHA * rest.value },
                    Modifier.align(Alignment.BottomStart).padding(start = Cinema.EDGE.dp, bottom = CREDIT_FOOT.dp))
            }
            RestingClock(at, alpha = { CLOCK_ALPHA * rest.value },
                Modifier.align(Alignment.BottomEnd).padding(end = Cinema.EDGE.dp, bottom = CLOCK_FOOT.dp))
        }
    }
}

/** The pick's credit (ambientCredit): its name and year in quiet capitals; the next pick's comes with its picture. */
@Composable
private fun Credit(title: Title, alpha: () -> Float, modifier: Modifier) {
    val words = listOfNotNull(title.name, title.year?.toString()).joinToString("  ·  ").uppercase()
    Box(modifier.widthIn(max = CREDIT_W.dp).graphicsLayer {
        this.alpha = alpha()
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        FadeSwap(words) { BasicText(it, style = CREDIT, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/**
 * The ambient overlay (buildAmbientOverlay), at the foot's right: the time, 24-hour; the weather while a recent forecast is
 * kept (the sky's glyph, the degrees and what it is like); the date; and the song that plays, where one is queued (Vesper's:
 * the clock's capsule says it on every screen). Every minute, as the time changes, it moves to the next of six places.
 */
@Composable
private fun RestingClock(at: LocalDateTime?, alpha: () -> Float, modifier: Modifier) {
    var now by remember { mutableStateOf(at ?: LocalDateTime.now()) }
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(Unit) {
        // Step 1 is where it starts (ambientShiftTick's places: 0 to 5)
        var step = 1
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
            if (at == null) now = LocalDateTime.now()
            step = (step + 1) % 6
            val to = Offset((step % 3 - 1) * SHIFT_X, if (step / 3 == 0) 0f else -SHIFT_Y)
            launch { shift.animateTo(to, tween(SHIFT_MS, easing = FastOutSlowInEasing)) }
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val datePattern = stringResource(R.string.reposo_date)
    val date = remember(now.toLocalDate(), datePattern, locale) {
        runCatching { now.format(DateTimeFormatter.ofPattern(datePattern, locale)) }.getOrDefault("")
    }
    // Read as the minute changes: a forecast too old goes, and the moon comes at sunset
    val epoch = System.currentTimeMillis() / 1000
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch)
    val song = MusicHub.current
    Column(modifier
        .offset { IntOffset(shift.value.x.dp.roundToPx(), shift.value.y.dp.roundToPx()) }
        .graphicsLayer {
            this.alpha = alpha()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }, horizontalAlignment = Alignment.End) {
        BasicText("%02d:%02d".format(now.hour, now.minute), style = TIME, maxLines = 1)
        if (sky != null) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BarGlyph(skyIcon(sky, epoch), 36.dp, Cinema.text.copy(alpha = .85f))
                Spacer(Modifier.width(12.dp))
                BasicText(Weather.degrees(sky.temperature) + "  ·  " + stringResource(skyWords(Weather.kindOf(sky.code))),
                    style = WEATHER, maxLines = 1)
            }
        }
        if (date.isNotEmpty()) BasicText(date, Modifier.padding(top = 8.dp), style = DATE, maxLines = 1)
        if (song != null) {
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayingBars(24.dp, Cinema.text.copy(alpha = .85f), moving = MusicHub.playing, shadow = true)
                Spacer(Modifier.width(10.dp))
                BasicText(stringResource(R.string.music_now_mark, song.title), Modifier.widthIn(max = 640.dp), style = WEATHER,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** What the sky is like, in words (WeatherGlyph.describe). */
private fun skyWords(kind: SkyKind): Int = when (kind) {
    SkyKind.CLEAR -> R.string.sky_clear
    SkyKind.PARTLY_CLOUDY -> R.string.sky_partly_cloudy
    SkyKind.CLOUDY -> R.string.sky_cloudy
    SkyKind.FOG -> R.string.sky_fog
    SkyKind.DRIZZLE -> R.string.sky_drizzle
    SkyKind.RAIN -> R.string.sky_rain
    SkyKind.HEAVY_RAIN -> R.string.sky_heavy_rain
    SkyKind.SNOW -> R.string.sky_snow
    SkyKind.THUNDERSTORM -> R.string.sky_storm
}

/** Whether Inicio is in its evening now: Evening's hours, the sky's sunset where it is known (Inicio's own rule). */
private fun eveningNow(context: Context, at: LocalDateTime?): Boolean {
    if (!Evening.on(context)) return false
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, System.currentTimeMillis() / 1000)
    return Evening.at(at ?: LocalDateTime.now(), sky)
}
