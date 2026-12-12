package com.vesper.tv.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.vesper.tv.R
import com.vesper.tv.Startup
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.delay

/** Android's splash draws its icon's whole layer at this many of the device's own dp, its middle 192 shown. */
private const val SPLASH_DP = 288f

/** The loading mark's middle and the line's under the screen's, in sides of the splash's icon. */
private const val RING_BELOW = .36f
private const val WORDS_BELOW = .52f

/** How long the line takes to come in (Movimiento's limits). */
private const val WORDS_IN_MS = 240

/**
 * Vesper's cover at its start (docs/redesign: Marca): the V and its evening star on Noche, where and as large as
 * Android's splash draws them (themes.xml, res/drawable/splash_mark.xml), so the splash fades into it unseen (Startup) and
 * a start as the TV's home, which Android gives no splash, opens on it too. It holds over Inicio's first listing
 * (InicioWait): the loading mark comes under the V once the wait has lasted, and after [InicioWait.WORDS_MS] a line of
 * what it waits for, the network or Jellyfin; it fades into Inicio in [Startup.FADE_MS] as the listing comes, or into the
 * apps alone once the grace is over.
 */
@Composable
internal fun EntryCover(waiting: Boolean, online: Boolean) {
    val alpha by animateFloatAsState(if (waiting) 1f else 0f, tween(Startup.FADE_MS.toInt(), easing = FastOutSlowInEasing),
        label = "cover")
    if (alpha <= 0f) return
    val context = LocalContext.current
    val side = with(LocalDensity.current) { (SPLASH_DP * context.resources.displayMetrics.density).toDp() }
    var told by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(InicioWait.WORDS_MS)
        told = true
    }
    val words by animateFloatAsState(if (told && waiting) 1f else 0f, tween(WORDS_IN_MS, easing = FastOutSlowInEasing),
        label = "words")
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }.background(colorResource(R.color.brand_night)),
        contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.splash_mark), contentDescription = null, modifier = Modifier.size(side))
        // White on Noche, its arc in the accent made for art
        LoadingMark(waiting, Modifier.offset(y = side * RING_BELOW), color = Color.White)
        BasicText(stringResource(if (online) R.string.cover_jellyfin else R.string.cover_network),
            style = manrope(22, 480, Color.White.copy(alpha = .72f)).copy(textAlign = TextAlign.Center),
            modifier = Modifier.offset(y = side * WORDS_BELOW).graphicsLayer { this.alpha = words })
    }
}
