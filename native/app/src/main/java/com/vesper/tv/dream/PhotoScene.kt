package com.vesper.tv.dream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** A photo ready to show: its picture, a soft backdrop when it does not fill the screen, and its words. */
internal class ShownPhoto(val picture: ImageBitmap, val backdrop: ImageBitmap?, val years: Int?, val line: String?, val seed: Long)

/**
 * Tus fotos con la marca Vesper: the household's photos of Fotos full screen, each 12 s with a slow Ken Burns move (scale
 * and position alone) and crossfading into the next in 1.5 s; under it the place and the date from its EXIF ("Valencia
 * · agosto de 2024", the place found on the device), "Hace un año" on its day (those photos come first that day), and
 * the mark bottom right, as the board places it. A photo that does not fill the screen (taken upright) shows whole
 * over a soft copy of itself, decoded tiny and stretched: no blur is worked out. Never uploaded nor sent anywhere.
 */
class PhotoScene(private val context: Context) : DreamScene {
    override val kind = Scene.PHOTOS

    override fun ready() = PhotoStore.photos(context).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        val now = LocalDreamNow.current
        val today = remember { LocalDate.ofInstant(Instant.ofEpochMilli(now()), ZoneId.systemDefault()) }
        val photos = remember { Photos.order(PhotoStore.photos(context), today) }
        val spanish = LocalConfiguration.current.locales[0].language == "es"
        val pattern = stringResource(R.string.dream_month_year)
        val locale = LocalConfiguration.current.locales[0]
        PhotoShow(photos.size, from = next, onReady = stage::ready, onShown = { next = it + 1 }) { index, width, height ->
            val photo = photos[index]
            val bitmap = PhotoStore.decode(photo, width, height) ?: return@PhotoShow null
            val fills = bitmap.width.toFloat() / bitmap.height >= FILL_ASPECT
            val backdrop = if (fills) null else android.graphics.Bitmap.createScaledBitmap(bitmap, 48, (48f * bitmap.height / bitmap.width).toInt().coerceAtLeast(1), true)
            val place = PhotoStore.place(context, photo, spanish)
            ShownPhoto(bitmap.asImageBitmap(), backdrop?.asImageBitmap(), Photos.yearsAgo(photo.taken, today),
                Photos.line(place, photo.taken, Photos.monthYear(pattern, locale)), photo.name.hashCode().toLong())
        }
    }

    private companion object {
        /** Where the next turn starts, within one dream. */
        var next = 0
        /** A photo at least this wide for its height fills the screen (a landscape one); a narrower one shows whole. */
        const val FILL_ASPECT = 1.3f
    }
}

private const val PHOTO_MS = 12_000L
private const val PHOTO_FADE_MS = 1_500

/**
 * The photos' show ([count] of them from [from]), each made by [load] (null: passed over) on a background thread at the
 * screen's size: two layers take turns, the new one fading in over the old while both drift.
 */
@Composable
internal fun PhotoShow(count: Int, from: Int, onReady: () -> Unit, onShown: (Int) -> Unit,
                       load: (index: Int, width: Int, height: Int) -> ShownPhoto?) {
    val layers = remember { mutableStateListOf<PhotoTurn>() }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        var at = from.mod(count)
        var misses = 0
        var first = true
        var coming = async(Dispatchers.Default) { load(at, 1920, 1080) }
        while (true) {
            val photo = coming.await()
            if (photo == null) {
                if (++misses >= count) return@LaunchedEffect
                at = (at + 1) % count
                coming = async(Dispatchers.Default) { load(at, 1920, 1080) }
                continue
            }
            misses = 0
            onShown(at)
            val turn = PhotoTurn(photo, if (first) 1f else 0f)
            layers.add(turn)
            while (layers.size > 2) layers.removeAt(0)
            launch { turn.move.animateTo(1f, tween((PHOTO_MS + PHOTO_FADE_MS * 2).toInt(), easing = LinearEasing)) }
            if (first) {
                first = false
                onReady()
            } else {
                turn.fade.animateTo(1f, tween(PHOTO_FADE_MS, easing = LinearEasing))
            }
            at = (at + 1) % count
            coming = async(Dispatchers.Default) { load(at, 1920, 1080) }
            delay(PHOTO_MS)
        }
    }
    Box(Modifier.fillMaxSize().dreamGround()) {
        for (turn in layers) {
            key(turn) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = turn.fade.value }) {
                    PhotoLayer(turn.photo) { turn.move.value }
                    PhotoWords(turn.photo)
                }
            }
        }
        VideoWords(caption = null, eyebrow = null)
        Mark()
    }
}

/** A photo on show: its fade in, and its slow move from 0 to 1 over its time. */
private class PhotoTurn(val photo: ShownPhoto, alpha: Float) {
    val fade = Animatable(alpha)
    val move = Animatable(0f)
}

/** A photo with its slow move: from one scale and place to another over its time, chosen by the photo itself. */
@Composable
private fun PhotoLayer(photo: ShownPhoto, progress: () -> Float) {
    val random = remember(photo) { Random(photo.seed) }
    val zoomIn = remember(photo) { random.nextBoolean() }
    val dx = remember(photo) { (random.nextFloat() - .5f) * 0.05f }
    val dy = remember(photo) { (random.nextFloat() - .5f) * 0.03f }
    photo.backdrop?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
            .graphicsLayer { alpha = 0.55f })
    }
    Image(photo.picture, contentDescription = null,
        contentScale = if (photo.backdrop == null) ContentScale.Crop else ContentScale.Fit,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            val p = progress()
            val scale = if (zoomIn) 1f + 0.08f * p else 1.08f - 0.08f * p
            scaleX = scale
            scaleY = scale
            translationX = size.width * dx * (p - .5f)
            translationY = size.height * dy * (p - .5f)
        })
}

/** "Hace un año" over the place and date, bottom left, on a shade from the bottom. */
@Composable
private fun PhotoWords(photo: ShownPhoto) {
    val line = photo.line
    if (line == null && photo.years == null) return
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.verticalGradient(.6f to DreamColors.shade.copy(alpha = 0f), 1f to DreamColors.shade.copy(alpha = .55f)))
    }) {
        val years = photo.years?.let { pluralStringResource(R.plurals.dream_years_ago, it, it) }
        Caption(line ?: years.orEmpty(), eyebrow = if (line != null) years else null)
    }
}
