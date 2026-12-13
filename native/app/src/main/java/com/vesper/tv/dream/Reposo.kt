package com.vesper.tv.dream

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.ui.AloneSky
import com.vesper.tv.ui.Clock
import com.vesper.tv.ui.HeroBackdrop
import com.vesper.tv.ui.Spotlight
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Evening
import com.vesper.tv.ui.look.Frost
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Looks
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.SpotDots
import com.vesper.tv.ui.look.eveningTone
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.pickSpot
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** Inicio's carousel's pace: a pick every 12 s, 20 s in the evening ([Evening.spotMs]), as Inicio's own. */
private const val PICK_MS = 12_000L

/** How often the active dot's fill moves on. */
private const val RUN_TICK_MS = 100L

/** Where Inicio's spotlight rests over its dock, and the row of its dots under it (Inicio's SPOT_* measures). */
private const val ACTIONS_H = 52
private const val SPOT_BOTTOM = Home.HERO_BOTTOM - ACTIONS_H - 24

/**
 * Inicio en reposo, Vesper's only screensaver (the household, 13 December 2026: «el screensaver puede ser la propia
 * pantalla de inicio», and of the other scenes «las demás las puedes eliminar por completo»): Inicio's own look with
 * nothing to act on. The carousel's pick full screen in the evening's tone, Inicio's shade over it, its spotlight (the
 * eyebrow, the logo or the name, the facts) and its dots; the clock and the weather's capsule, with the music that plays.
 * No dock, rows or buttons. The picks are Inicio's, kept as it last listed them ([DreamStore]); it opens on the one
 * Inicio showed last, so the change from Inicio looks like the dock and the rows fading away, and moves on as Inicio's
 * carousel does. Before Inicio first listed (a fresh install), Inicio's evening sky and the clock. Nothing here keeps the
 * screen on: the TV sleeps by its own energy settings. [at] fixes the hour for the PC shots; on the TV it is now.
 */
@Composable
fun Reposo(at: LocalDateTime? = null) {
    val context = LocalContext.current
    Board(look = remember { Looks.load(context) }) {
        CompositionLocalProvider(LocalFrost provides remember { Frost() }) { RestingInicio(context, at) }
    }
}

/**
 * The screensaver inside Vesper (Ajustes › Inicio's Ver ahora), over the screen that opens it, as the TV will show it, in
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
        // A frost of its own: the screen under it keeps its glass as it was
        CompositionLocalProvider(LocalFrost provides remember { Frost() }) { RestingInicio(context, null) }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable
private fun RestingInicio(context: Context, at: LocalDateTime?) {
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
    // The active dot fills as the wait runs, as Inicio's (none of it with Menos animaciones)
    var run by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(titles, pick, evening) {
        if (titles.size < 2) return@LaunchedEffect
        val wait = Evening.spotMs(PICK_MS, evening)
        val from = SystemClock.uptimeMillis()
        while (true) {
            val ran = (SystemClock.uptimeMillis() - from).toFloat() / wait
            if (ran >= 1f) break
            run = if (Motion.less) 1f else ran
            delay(RUN_TICK_MS)
        }
        pick = (pick + 1) % titles.size
    }
    val title = titles.getOrNull(pick)
    Box(Modifier.fillMaxSize()) {
        if (title != null) {
            val tone by eveningTone(evening)
            HeroBackdrop(title.backdrop, title.art, Evening.tone(tone))
        } else if (kept != null) {
            AloneSky(shown = true)
        }
        val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
        shade?.let { ScreenLayer(it) }
        if (title != null) {
            Box(Modifier.fillMaxWidth().height(SPOT_BOTTOM.dp)) {
                Spotlight(pickSpot(title, tonight = title.id.toString() == kept?.tonight), compact = false,
                    modifier = Modifier.align(Alignment.BottomStart))
            }
            Row(Modifier
                .padding(start = Cinema.EDGE.dp, top = (Home.HERO_BOTTOM - ACTIONS_H).dp)
                .height(ACTIONS_H.dp), verticalAlignment = Alignment.CenterVertically) {
                SpotDots(titles.size, pick, run = { run })
            }
        }
        Clock(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp), music = true)
    }
}

/** Whether Inicio is in its evening now: Evening's hours, the sky's sunset where it is known (Inicio's own rule). */
private fun eveningNow(context: Context, at: LocalDateTime?): Boolean {
    if (!Evening.on(context)) return false
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, System.currentTimeMillis() / 1000)
    return Evening.at(at ?: LocalDateTime.now(), sky)
}
