package com.vesper.tv.ui.look

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * What a title's own cover says where it has no picture: its [name], a short [line] over it (its kind and year, an
 * episode's season and number) and the [seed] its tone is picked by (the title's id: the same tone wherever it shows).
 * No [name]: the tone alone, where the card writes the name itself (a landscape card's name or logo over
 * its picture, a square cover's caption under it).
 */
@Immutable
data class MadeCover(val name: String?, val line: String?, val seed: String)

/**
 * A title's own cover where Jellyfin keeps no picture of it, or its picture would not load (the household's wish of 10
 * December 2026: such cards were dark, with nothing to say what they were): one of the channels' tones ([Look.Live.tones],
 * picked by the title, so a row of them is not one colour, as a channel without a picture draws it), and at its foot
 * Vesper's evening star over its kind and year and its name large, on a shade that keeps them legible on every tone. The
 * corners stay the cards' marks' (the library's V, the watched tick). Drawn at the card's size, where a picture would be,
 * and so it moves with the card's lift as a picture does.
 */
@Composable
fun MadeCoverArt(cover: MadeCover, modifier: Modifier) {
    val scale = LocalDensity.current.density
    BoxWithConstraints(modifier) {
        val w = maxWidth.value.roundToInt().coerceAtLeast(1)
        val h = maxHeight.value.roundToInt().coerceAtLeast(1)
        val tone = remember(cover.seed) { Math.floorMod(cover.seed.hashCode(), Look.Live.tones.size) }
        val ground = remember(tone, w, h, scale) { Baked.liveTone(tone, w, h, scale) }
        // A poster's (288, the one poster size) name at 36, a landscape card's (352 x 198) at 28, a small tile's smaller
        val type = minOf(w * .125f, h * .142f, 36f).coerceAtLeast(15f).roundToInt()
        val pad = (minOf(w, h) * .085f).coerceIn(10f, 26f)
        val star = (type * .36f).coerceIn(6f, 12f)
        Image(ground, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        // The foot's shade, under the name on the lightest tone too
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .38f to Color.Transparent,
            1f to Look.Cover.shade)))
        if (cover.name != null) Column(Modifier.align(Alignment.BottomStart).padding(start = pad.dp, end = pad.dp,
            bottom = pad.dp)) {
            // The evening star, glowing, over the words
            Box(Modifier.padding(start = (star * .25f).dp).size(star.dp).drawBehind {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(listOf(Look.Brand.starGlow.copy(alpha = .55f), Color.Transparent),
                    center = center, radius = r * 3.2f), radius = r * 3.2f)
                drawCircle(Look.Brand.star, radius = r)
            })
            Spacer(Modifier.height((type * .5f).dp))
            if (cover.line != null) {
                BasicText(cover.line.uppercase(), style = manrope((type * .46f).roundToInt().coerceAtLeast(11), 700,
                    Look.Cover.line, tracking = .1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height((type * .28f).dp))
            }
            BasicText(cover.name, style = manrope(type, 760, Look.Cover.name, line = (type * 1.08f).roundToInt(),
                tracking = -0.015f), maxLines = if (h > w) 5 else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
