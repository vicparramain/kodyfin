package com.vesper.tv.ui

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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.setup.SetupColors
import com.vesper.tv.setup.SetupSky
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.StarGlow
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.inter

/** How long the apps-alone top fades as the focus leaves it for a row, or comes back (as Ver ficha's controls). */
private const val FADE_MS = 200

/**
 * Inicio with the apps alone (the wizard's Ahora no, setup/AppsOnly): the wizard's sky in the hero's place, under the
 * hero's scrims, while the focus is at the top; a row's card tells its own hero below it, as on any Inicio.
 */
@Composable
internal fun AloneSky(shown: Boolean) {
    val look = LocalLook.current
    val sky = remember(look.mode) { SetupSky.of(look.mode) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(FADE_MS, easing = FastOutSlowInEasing), label = "sky")
    Image(sky, contentDescription = null, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
}

/**
 * The apps-alone top's words, where a pick's logo would be: Vesper's name, what this Inicio has, and where Jellyfin is
 * connected. Quiet, no button: the focus starts on the apps.
 */
@Composable
internal fun AloneWelcome(shown: Boolean) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(FADE_MS, easing = FastOutSlowInEasing), label = "words")
    Column(Modifier.padding(start = GUTTER.dp, top = 184.dp).width(1100.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        Wordmark(72, 12, 17f, 9, colors.title, glow = StarGlow(10f, 2f, .75f), light = look.light)
        Spacer(Modifier.height(30.dp))
        BasicText(stringResource(R.string.ahora_alone_title), style = inter(34, 640, colors.title, line = 42), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        BasicText(stringResource(R.string.ahora_alone_note), style = inter(23, 480, colors.body, line = 33), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(980.dp))
    }
}
