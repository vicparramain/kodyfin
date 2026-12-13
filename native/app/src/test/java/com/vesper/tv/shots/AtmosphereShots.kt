package com.vesper.tv.shots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.ui.look.Atmosphere
import com.vesper.tv.ui.look.AtmosphereEffect
import com.vesper.tv.ui.look.AtmosphereMode

/** The effects the shots show, in this order: Vesper Home's eight. */
private val EFFECTS = AtmosphereEffect.entries.filter { it != AtmosphereEffect.NONE }

/**
 * [content] under each of the atmosphere's effects in turn (Ajustes › Pantalla y aspecto's Ambiente): the first, rain, as it
 * shows, and Menu (a key Inicio leaves alone) to the next. A shot cannot show motion: each is a still frame of its
 * particles as they are seeded (seed 7), the same at every run. The shots' stage has none unless a screen stands one in.
 */
@Composable
internal fun AtmosphereStage(content: @Composable () -> Unit) {
    var at by remember { mutableIntStateOf(0) }
    remember { Atmosphere.standIn(EFFECTS[0]) }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.key != Key.Menu) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            at = (at + 1) % EFFECTS.size
            Atmosphere.standIn(EFFECTS[at])
        }
        true
    }) {
        content()
    }
}

/**
 * Ajustes over a rainy sky's atmosphere: Pantalla y aspecto's Según el tiempo says what it draws now. Each theme's run starts
 * from Según el tiempo, whatever the run before it chose.
 */
@Composable
internal fun RainyAtmosphere(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember {
        Atmosphere.choose(context, AtmosphereMode.WEATHER)
        Atmosphere.standIn(AtmosphereEffect.RAIN)
    }
    content()
}
