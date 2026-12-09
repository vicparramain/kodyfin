package com.vesper.tv.shots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vesper.tv.games.Pad
import com.vesper.tv.ui.Clock
import com.vesper.tv.ui.PadPart
import com.vesper.tv.weather.Sky
import com.vesper.tv.weather.Spot
import com.vesper.tv.weather.WeatherKeeper

/**
 * The clock's glass capsule as the screens draw it, over the brightest and the darkest of what may lie under the top right:
 * a white sky (as bright as a backdrop gets), a busy painted picture and the dark. In each band, the time alone (Sonando
 * ahora's), with the music that plays (every place's while a song is queued) and with a pad (Juegos'). The sky is a
 * public place's (Madrid's centre, as the screensaver's shots), a few degrees and partly cloudy.
 */
@Composable
internal fun CapsuleShot() {
    val context = LocalContext.current
    remember {
        MusicFakes.preset()
        val now = System.currentTimeMillis() / 1000
        WeatherKeeper.standIn(Sky(7.0, 2, now - 6 * 3600, now + 4 * 3600, now, Spot(40.42, -3.7)))
    }
    val busy = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 83), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(360.dp).background(
                Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF2F6FF), Color(0xFFFFF1D6)))))
            Image(busy, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(360.dp))
            Box(Modifier.fillMaxWidth().height(360.dp).background(Color(0xFF05060A)))
        }
        for (top in listOf(0, 360, 720)) {
            Clock(Modifier.align(Alignment.TopStart).offset(168.dp, (top + 40).dp), music = false)
            Clock(Modifier.align(Alignment.TopEnd).padding(top = (top + 40).dp, end = 96.dp))
            Clock(Modifier.align(Alignment.TopStart).offset(168.dp, (top + 180).dp), music = false,
                lead = { PadPart(Pad("DualSense", 80)) })
            Clock(Modifier.align(Alignment.TopEnd).padding(top = (top + 180).dp, end = 96.dp), music = false,
                lead = { PadPart(Pad("8BitDo Pro 2", null)) })
        }
    }
}
