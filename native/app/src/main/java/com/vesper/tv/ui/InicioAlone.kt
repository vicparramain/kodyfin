package com.vesper.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.setup.SetupSky
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.StarGlow
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.manrope

/** How long the apps-alone top fades as the focus leaves it for a row, or comes back (as Ver ficha's controls). */
private const val FADE_MS = 200

/**
 * Inicio with the apps alone (the wizard's Ahora no, setup/AppsOnly): the wizard's sky in the hero's place, under the
 * hero's scrims, while the focus is at the top; a row's card tells its own hero below it, as on any Inicio.
 */
@Composable
internal fun AloneSky(shown: Boolean) {
    val look = LocalLook.current
    val sky = remember { SetupSky.of() }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(FADE_MS, easing = FastOutSlowInEasing), label = "sky")
    Image(sky, contentDescription = null, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
}

/**
 * What the apps-alone top says: the wizard's Ahora no (where Jellyfin is connected), or a Jellyfin that has not
 * answered yet (InicioWait), with a network or none.
 */
internal enum class Alone(val title: Int, val note: Int) {
    AHORA_NO(R.string.ahora_alone_title, R.string.ahora_alone_note),
    NO_JELLYFIN(R.string.away_jellyfin_title, R.string.away_jellyfin_note),
    NO_NETWORK(R.string.away_network_title, R.string.away_network_note),
}

/**
 * The apps-alone top's words, where a pick's logo would be: Vesper's name, what this Inicio has, and why ([why]).
 * Quiet, no button: the focus starts on the apps. A new why crossfades in.
 */
@Composable
internal fun AloneWelcome(shown: Boolean, why: Alone = Alone.AHORA_NO, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(FADE_MS, easing = FastOutSlowInEasing), label = "words")
    // Where the spotlight's words would be, over the dock (Vesper Home's left edge)
    Column(modifier.padding(start = com.vesper.tv.ui.look.Cinema.EDGE.dp).width(1100.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        Wordmark(72, 12, Color.White, glow = StarGlow(10f, 2f, .75f), light = look.light)
        Spacer(Modifier.height(30.dp))
        Crossfade(why, animationSpec = tween(FADE_MS, easing = FastOutSlowInEasing), label = "why") { told ->
            Column {
                BasicText(stringResource(told.title), style = manrope(34, 640, Color.White, line = 42), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                BasicText(stringResource(told.note), style = manrope(23, 480, BODY, line = 33), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.width(980.dp))
            }
        }
    }
}

/** The words' light grey under the title, over the sky or a scrim. */
private val BODY = Color(0xFFDADDE3)
