package com.vesper.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/**
 * A photo the phone sent, over everything at the device's size, on black: it fits whole, a new one crossfading over the
 * last (300 ms), and any key takes it away (on its release, the press its own: Back closes nothing under it). The video
 * it paused plays again ([PhoneBridge.hide]); the picture is let go once it faded away.
 */
@Composable
fun PhoneShowLayer() {
    val showing = PhoneBridge.showing
    LaunchedEffect(showing) {
        if (showing) return@LaunchedEffect
        delay(FADE_OUT_MS + 100L)
        if (!PhoneBridge.showing) PhoneBridge.drop()
    }
    AnimatedVisibility(showing, enter = fadeIn(tween(300)), exit = fadeOut(tween(FADE_OUT_MS))) {
        val root = remember { FocusRequester() }
        // The press of the key that takes the photo away: a release alone (a key held as the photo came) does nothing
        var pressed by remember { mutableStateOf(false) }
        LaunchedEffect(PhoneBridge.photos) {
            awaitFrame()
            runCatching { root.requestFocus() }
        }
        Box(Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(root)
            .onPreviewKeyEvent { event ->
                when (event.type) {
                    KeyEventType.KeyDown -> pressed = true
                    KeyEventType.KeyUp -> if (pressed) {
                        pressed = false
                        PhoneBridge.hide()
                    }
                }
                true
            }
            .focusable()) {
            Crossfade(PhoneBridge.photos to PhoneBridge.photo, animationSpec = tween(300), label = "photo") { (_, picture) ->
                if (picture != null) {
                    Image(picture, contentDescription = null, contentScale = ContentScale.Fit, filterQuality = FilterQuality.High,
                        modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

private const val FADE_OUT_MS = 240
