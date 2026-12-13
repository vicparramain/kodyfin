package com.vesper.tv.ui.look

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/**
 * What comes after its screen has shown (a row once Jellyfin answers, a pill, a line, a picture's words) fades in where
 * it stands over [Motion.FADE_MS], never popping in nor moving what is already there (look.md, rule 9). It starts at
 * nothing as it is first composed, so a part that comes late fades in whatever its screen does. Not for what scrolls into
 * view (a lazy list's cards are composed as they come): that is already there.
 */
fun Modifier.appear(): Modifier = composed {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.fade()) }
    graphicsLayer {
        alpha = shown.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** [content] fading in where it stands as it first comes ([appear]). */
@Composable
fun Appear(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.appear()) { content() }
}
