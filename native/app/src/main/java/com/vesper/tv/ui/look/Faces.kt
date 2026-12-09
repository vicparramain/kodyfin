package com.vesper.tv.ui.look

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Where a person's photo is cut to its frame (docs/redesign draws people round everywhere: Pelicula 150, Serie 116,
 * Persona 220, ReproductorReparto 76, QuienEsEste 92, Buscar 112). Jellyfin's people are TMDb's 2:3 portraits, the face
 * in their upper part: cut from their middle, a round photo lost the top of the head and showed the chest (the TV, 8
 * December 2026: «las caras del reparto ... tienen un recorte que es malo y a veces corta mal las caras»). The point
 * [FACE] of the way down the photo is held at the frame's middle, as far as the photo reaches: a 2:3 portrait is cut
 * from its top, the whole head in the circle, a taller one a little lower, and a square one is not cut at all. Pure:
 * FacesTest.
 */
object FaceCrop : Alignment {
    /** Where a portrait's face sits, as a part of its height from the top. */
    const val FACE = 1f / 3f

    override fun align(size: IntSize, space: IntSize, layoutDirection: LayoutDirection): IntOffset =
        IntOffset(((space.width - size.width) / 2f).roundToInt(), offset(size.height, space.height))

    /** How far down a picture [content] high is drawn in a frame [frame] high: the face at the middle, the frame covered. */
    fun offset(content: Int, frame: Int): Int {
        val lowest = minOf(frame - content, 0)
        return (frame / 2f - content * FACE).roundToInt().coerceIn(lowest, 0)
    }
}

/**
 * A person's photo with the face framed ([FaceCrop]): while it loads, [ground] alone; with no photo, or one that cannot be
 * had after two more tries, the boards' mark for a person (Iconos' Persona) in [mark] on that ground, never a cut face.
 * The frame's shape is the caller's ([modifier] clips it). [width] and [height] are what is asked of Jellyfin, whose fill
 * keeps a portrait's 2:3 whole: the crop is made here.
 */
@Composable
fun PersonPhoto(url: String?, width: Int, height: Int, ground: Color, mark: Color, modifier: Modifier = Modifier,
                description: String? = null) {
    var failed by remember(url) { mutableStateOf(false) }
    var tries by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(url, failed) {
        if (!failed || tries >= PHOTO_RETRIES) return@LaunchedEffect
        delay(PHOTO_RETRY_MS * (tries + 1))
        failed = false
        tries++
    }
    val missing = url == null || (failed && tries >= PHOTO_RETRIES)
    Box(modifier.drawBehind { drawRect(ground) }, contentAlignment = Alignment.Center) {
        if (missing) {
            Image(rememberVectorPainter(Icons.user), contentDescription = description, colorFilter = ColorFilter.tint(mark),
                modifier = Modifier.fillMaxSize(MARK_SHARE))
        } else {
            val context = LocalPlatformContext.current
            val request = remember(url) { ImageRequest.Builder(context).data(url).size(width, height).scale(Scale.FILL).build() }
            // A new try is a new image node, which asks again for what the old one could not get
            key(tries) {
                AsyncImage(model = request, contentDescription = description, contentScale = ContentScale.Crop, alignment = FaceCrop,
                    modifier = Modifier.fillMaxSize(), onError = { failed = true })
            }
        }
    }
}

private const val PHOTO_RETRIES = 2
private const val PHOTO_RETRY_MS = 2000L
/** Iconos' Persona fills this much of the frame where there is no photo. */
private const val MARK_SHARE = .42f
