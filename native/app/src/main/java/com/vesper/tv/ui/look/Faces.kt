package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.util.LruCache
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
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * A face found in a portrait (Android's [FaceDetector]): its eyes' midpoint and how far apart they are, as parts of the
 * picture's width ([x], [eyes]) and height ([y]), so one search serves the picture at any size.
 */
data class Face(val x: Float, val y: Float, val eyes: Float)

/** A square of a picture, in its pixels: what a round frame shows of it. */
data class Square(val left: Int, val top: Int, val side: Int)

/**
 * Where a person's photo is cut to its round frame (docs/redesign draws people round everywhere: Reparto, Buscar, Persona,
 * the player's panels). TMDb's portraits vary too much for one rule: cut a third of the way down, tight ones still lost the
 * top of the head and others sat off centre (the TV, 9 December 2026: «las caras se siguen recortando», Le Rouge et le
 * Noir's Reparto cut across two foreheads). The face is found instead ([FaceFinder]) and the frame centred on it, sized to
 * the whole head with room above: [ABOVE] eye distances over the eyes to [BELOW] under them, as far as the picture
 * reaches. With no face found, the picture's upper part as before: a 2:3 portrait from its top, a square one whole. Pure:
 * FacesTest.
 */
object FaceFrame {
    /** Eye distances from the eyes up to the frame's top (the forehead, the hair, a little room) and down to its foot (the chin, the neck). */
    const val ABOVE = 2.2f
    const val BELOW = 2.6f
    /** The frame is at least this part of the picture's narrower side: a small face far off is not blown up past its pixels. */
    const val LEAST = .5f
    /** Without a face, the point this far down the picture sits at the frame's middle, as far as the picture reaches. */
    const val FALLBACK = 1f / 3f

    /** The square of a picture [w] x [h] its round frame shows: about [face] when one was found, else its upper part. */
    fun square(w: Int, h: Int, face: Face?): Square {
        val most = min(w, h)
        if (face == null) {
            val top = (h * FALLBACK - most / 2f).roundToInt().coerceIn(0, h - most)
            return Square((w - most) / 2, top, most)
        }
        val eyes = face.eyes * w
        val side = ((ABOVE + BELOW) * eyes).roundToInt().coerceIn(max(1, (most * LEAST).roundToInt()), most)
        val left = (face.x * w - side / 2f).roundToInt().coerceIn(0, w - side)
        val top = (face.y * h - side * ABOVE / (ABOVE + BELOW)).roundToInt().coerceIn(0, h - side)
        return Square(left, top, side)
    }

    /** Of the faces found, the one the frame follows: the largest (the portrait's own, not someone behind), the higher of two alike. */
    fun main(faces: List<Face>): Face? = faces.maxWithOrNull(compareBy<Face> { it.eyes }.thenByDescending { it.y })
}

/**
 * Finds the face in a person's photo with Android's own [FaceDetector] (no new library): once per picture, off the main
 * thread as Coil decodes it ([FaceSquare]), the answer kept by the picture's address so its other sizes ask nothing.
 */
object FaceFinder {
    /** Faces kept, a "none" among them: a person's page, Reparto and Buscar come back to the same people. */
    private val found = LruCache<String, Found>(512)
    /** The detector looks at the picture at most this large: plenty for a portrait's face, and quick. */
    private const val LOOK_AT = 320
    private const val MOST_FACES = 3
    /** Below this the detector is guessing (its own docs' threshold). */
    private const val SURE = .4f

    private class Found(val face: Face?)

    /**
     * Where the faces of pictures the detector cannot read are known: the PC's shots, whose Robolectric has no detector,
     * tell where they painted each portrait's face by its address. Null on the TV.
     */
    var standIn: ((String) -> Face?)? = null

    /** [key]'s face, if one was looked for. */
    fun known(key: String): Face? = found.get(key)?.face

    /** The face in [bitmap], the picture at [key], found once. */
    fun find(key: String, bitmap: Bitmap): Face? {
        found.get(key)?.let { return it.face }
        // A detector that cannot run (no native part, as on the PC's Robolectric) finds none: the upper part is shown
        val face = standIn?.invoke(key) ?: try {
            detect(bitmap)
        } catch (_: Throwable) {
            null
        }
        found.put(key, Found(face))
        return face
    }

    private fun detect(bitmap: Bitmap): Face? {
        val scale = min(1f, LOOK_AT.toFloat() / max(bitmap.width, bitmap.height))
        // RGB 565, its width even: what FaceDetector takes
        val w = ((bitmap.width * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(2)
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val small = scaled.copy(Bitmap.Config.RGB_565, false)
        val faces = arrayOfNulls<FaceDetector.Face>(MOST_FACES)
        val count = FaceDetector(w, h, MOST_FACES).findFaces(small, faces)
        if (scaled !== bitmap) scaled.recycle()
        small.recycle()
        val point = PointF()
        return FaceFrame.main(faces.take(count).filterNotNull().filter { it.confidence() >= SURE }.map { found ->
            found.getMidPoint(point)
            Face(point.x / w, point.y / h, found.eyesDistance() / w)
        })
    }
}

/**
 * Coil's step that cuts a person's photo to its round frame's square ([FaceFrame]) as it is decoded, the face found there
 * ([FaceFinder]); the square kept in Coil's memory as any picture. [key] is the photo's address.
 */
class FaceSquare(private val key: String) : Transformation() {
    override val cacheKey: String = "vesper.face"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val square = FaceFrame.square(input.width, input.height, FaceFinder.find(key, input))
        if (square.left == 0 && square.top == 0 && square.side == input.width && square.side == input.height) return input
        return Bitmap.createBitmap(input, square.left, square.top, square.side, square.side)
    }

    override fun equals(other: Any?): Boolean = other is FaceSquare && other.key == key

    override fun hashCode(): Int = key.hashCode()
}

/**
 * A person's photo with the face framed ([FaceSquare]): while it loads, [ground] alone; with no photo, or one that cannot be
 * had after two more tries, the boards' mark for a person (Iconos' Persona) in [mark] on that ground, never a cut face.
 * The frame's shape is the caller's ([modifier] clips it), square. [width] and [height] are what is asked of Jellyfin,
 * whose fill keeps a portrait's 2:3 whole: the cut is made here.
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
            val request = remember(url) {
                // The detector reads the picture's pixels: a software bitmap
                ImageRequest.Builder(context).data(url).size(width, height).scale(Scale.FILL).allowHardware(false)
                    .transformations(FaceSquare(url)).build()
            }
            // A new try is a new image node, which asks again for what the old one could not get
            key(tries) {
                AsyncImage(model = request, contentDescription = description, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(), onError = { failed = true })
            }
        }
    }
}

private const val PHOTO_RETRIES = 2
private const val PHOTO_RETRY_MS = 2000L
/** Iconos' Persona fills this much of the frame where there is no photo. */
private const val MARK_SHARE = .42f
