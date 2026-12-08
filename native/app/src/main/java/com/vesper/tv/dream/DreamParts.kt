package com.vesper.tv.dream

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.R
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.inter
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The screensaver's colours (docs/redesign: Salvapantallas, Marca), dark in every mode as it lies on pictures. */
internal object DreamColors {
    val ground = Color(0xFF050608)
    val clock = Color(0xF0F4F5F7)
    val body = Color(0xFFDADDE3)
    val quiet = Color(0xFFA3A7B0)
    val name = Color(0xFFF4F5F7)
    val mark = Color(0xDBF4F5F7)
    /** The evening star over the mark (the board's #FFE3B0 with its glow). */
    val dot = Color(0xFFFFE3B0)
    val glow = Color(0xFFFFD696)
    /** Under the text of a scene that lies on a picture: the board's scrim colour. */
    val shade = Color(0xFF050608)
    /** The night version's veil. */
    val night = Color(0xFF000000)
    /** A tile or a picture still loading: a faint plate. */
    val plate = Color(0xFF15171C)
    /** Vesper's own colours (docs/redesign: Marca): Noche, Índigo, Malva and Horizonte. */
    val noche = Color(0xFF0C1028)
    val indigo = Color(0xFF26214F)
    val malva = Color(0xFF6A3F78)
    val horizonte = Color(0xFFE08C58)
}

internal object DreamStyles {
    val clock = inter(150, 300, DreamColors.clock, line = 150, tracking = -0.04f, tabular = true)
    val date = inter(26, 520, DreamColors.body, line = 32)
    val eyebrow = inter(18, 650, DreamColors.body, line = 22, tracking = 0.14f)
    val meta = inter(22, 520, DreamColors.body, line = 30)
    val plot = inter(24, 420, DreamColors.body, line = 35)
    /** The name where a title has no logo, or a dark one: the largest of three sizes that fits one line. */
    val names = listOf(84, 60, 44).map { inter(it, 720, DreamColors.name, line = it * 11 / 10, tracking = -0.025f) }
    val mark = TextStyle(fontFamily = Inter.serif, fontSize = 46.sp, lineHeight = 46.sp, color = DreamColors.mark)
    /** Cielo Vesper's clock, in the brand's face (Instrument Serif): the household's favourite scene. */
    val serifClock = TextStyle(fontFamily = Inter.serif, fontSize = 168.sp, lineHeight = 168.sp, color = DreamColors.clock,
        fontFeatureSettings = "tnum")
    /** A discreet clock (Chimenea, Naturaleza, Vistas aéreas, Cuadros): small, light. */
    val smallClock = inter(44, 340, DreamColors.clock, line = 52, tabular = true)
    val smallDate = inter(20, 520, DreamColors.body, line = 26)
    /** A place or a work under a picture: its name, and the line under it. */
    val caption = inter(30, 620, DreamColors.name, line = 38, tracking = -0.01f)
    val captionNote = inter(21, 520, DreamColors.body, line = 28)
    /** Reloj y agenda: the big clock and the day's lines. */
    val agendaClock = inter(210, 250, DreamColors.clock, line = 210, tracking = -0.045f, tabular = true)
    val agendaHead = inter(18, 650, DreamColors.quiet, line = 22, tracking = 0.14f)
    val agendaLine = inter(30, 560, DreamColors.name, line = 40)
    val agendaNote = inter(22, 520, DreamColors.body, line = 30, tabular = true)
    /** Sonando ahora: the song, who sings it, and the line of the lyrics on show. */
    val songTitle = inter(56, 720, DreamColors.name, line = 64, tracking = -0.02f)
    val songArtist = inter(30, 540, DreamColors.body, line = 38)
    val lyric = TextStyle(fontFamily = Inter.serif, fontSize = 54.sp, lineHeight = 66.sp, color = DreamColors.name,
        textAlign = TextAlign.Start)
}

/**
 * The time the screensaver tells, in milliseconds since the epoch: the device's, except in the shots, which set a
 * moment of their own so a sky is drawn at a known hour.
 */
internal val LocalDreamNow = compositionLocalOf<() -> Long> { { System.currentTimeMillis() } }

/** The time, moving as each minute starts. */
@Composable
internal fun minute(): LocalDateTime {
    val now = LocalDreamNow.current
    fun read() = LocalDateTime.ofInstant(Instant.ofEpochMilli(now()), ZoneId.systemDefault())
    var shown by remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - now() % 60_000L + 50L)
            shown = read()
        }
    }
    return shown
}

/** "lunes, 7 de diciembre · 13°": the temperature while a recent forecast is kept (no request of its own). */
@Composable
internal fun dateLine(now: LocalDateTime, weather: Boolean = true): String {
    val locale = LocalConfiguration.current.locales[0]
    val pattern = stringResource(R.string.dream_date)
    val day = remember(pattern, locale, now.toLocalDate()) { DateTimeFormatter.ofPattern(pattern, locale).format(now) }
    if (!weather) return day
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, LocalDreamNow.current() / 1000)
    return if (sky == null) day else day + " · " + Weather.degrees(sky.temperature)
}

/** The time as "22:41". */
internal fun clockText(now: LocalDateTime) = "%02d:%02d".format(now.hour, now.minute)

/**
 * A scene's clock and date, guarded against burn-in as the phase-1 clock is (ClockGuard): every two minutes it
 * takes the next of nine spots 2 px apart, the new copy fading in whole over the old before the old fades out, so
 * the glyphs never dim. [content] draws one copy.
 */
@Composable
internal fun BoxScope.GuardedClock(alignment: Alignment, padding: Modifier, content: @Composable () -> Unit) {
    val turns = remember { mutableStateListOf(0, 0) }
    val alphas = remember { listOf(Animatable(1f), Animatable(0f)) }
    var onTop by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var turn = 0
        while (true) {
            delay(ClockGuard.MOVE_EVERY_MS)
            turn++
            val coming = 1 - onTop
            val staying = onTop
            turns[coming] = turn
            alphas[coming].snapTo(0f)
            onTop = coming
            alphas[coming].animateTo(1f, tween(ClockGuard.TRADE_MS))
            alphas[staying].animateTo(0f, tween(ClockGuard.TRADE_MS))
        }
    }
    for (copy in listOf(1 - onTop, onTop)) {
        val (x, y) = ClockGuard.spot(turns[copy])
        Box(Modifier.align(alignment).then(padding).offset(x.dp, y.dp).graphicsLayer { alpha = alphas[copy].value }) {
            content()
        }
    }
}

/** The mark, Vesper with its evening star over the name, as the board places it (bottom right, 120 px in). */
@Composable
internal fun BoxScope.Mark(alpha: () -> Float = { 1f }, end: Dp = 120.dp, bottom: Dp = 120.dp) {
    Row(Modifier.align(Alignment.BottomEnd).padding(bottom = bottom, end = end).graphicsLayer { this.alpha = alpha() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.app_name), style = DreamStyles.mark, maxLines = 1)
        EveningStar(Modifier.offset(y = (-11).dp))
    }
}

/** The evening star of the mark: a warm dot in a soft glow (.6 to .9 of the board's box-shadow). */
@Composable
internal fun EveningStar(modifier: Modifier = Modifier, dot: Dp = 8.dp, reach: Dp = 14.dp) {
    Box(modifier.size(dot).drawBehind {
        val far = reach.toPx()
        val glow = DreamColors.glow
        drawCircle(Brush.radialGradient(0f to glow.copy(alpha = .66f), .14f to glow.copy(alpha = .64f),
            .43f to glow.copy(alpha = .35f), .71f to glow.copy(alpha = .11f), 1f to glow.copy(alpha = 0f),
            center = center, radius = far), radius = far)
        drawCircle(DreamColors.dot, radius = size.minDimension / 2)
    })
}

/** A discreet clock: the time small and its date under it, for the scenes where the picture leads. */
@Composable
internal fun SmallClock(now: LocalDateTime, align: Alignment.Horizontal = Alignment.End) {
    Column(horizontalAlignment = align) {
        BasicText(clockText(now), style = DreamStyles.smallClock, maxLines = 1)
        BasicText(dateLine(now), style = DreamStyles.smallDate, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}
