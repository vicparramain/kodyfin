package com.vesper.tv.dream

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.vesper.tv.ui.look.glass
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.math.max

/**
 * Cuadros de museos on the device: the paintings kept (the app's own files, dream/art), and the daily fetch of a few more
 * while there are fewer than [TARGET] (DreamKeeper's pass, by its rules): a page of the Art Institute's search and one of
 * the Met's, the calm ones alone ([Art.calm]), a picture at a time with a pause before each. At most [MOST] are kept,
 * the oldest going first. The log counts paintings.
 */
object ArtStore {
    private const val INDEX = "art.json"
    private const val TARGET = 36
    private const val MOST = 48
    /** Paintings fetched in a day, at most, from each museum. */
    private const val A_DAY_AIC = 6
    private const val A_DAY_MET = 3
    private const val PAUSE_MS = 1_500L
    private const val PREFS = "dream_art"
    private const val LAST = "last_day"

    fun folder(context: Context) = File(context.filesDir, "dream/art").apply { mkdirs() }

    fun file(context: Context, painting: Painting) = File(folder(context), painting.id + ".jpg")

    /** The paintings kept whose pictures are whole. */
    fun paintings(context: Context): List<Painting> = index(context).filter { file(context, it).isFile }

    private fun index(context: Context): List<Painting> =
        runCatching { Art.read(File(folder(context), INDEX).readText()) }.getOrDefault(emptyList())

    private fun save(context: Context, paintings: List<Painting>) {
        runCatching { File(folder(context), INDEX).writeText(Art.write(paintings)) }
    }

    /** Once a day: more paintings while fewer than [TARGET] are kept. */
    suspend fun refresh(context: Context, http: OkHttpClient) {
        val today = LocalDate.now().toEpochDay()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(LAST, -1) == today) return
        val kept = paintings(context).toMutableList()
        if (kept.size >= TARGET) {
            prefs.edit().putLong(LAST, today).apply()
            return
        }
        var added = 0
        // The Art Institute: a page of its calm paintings, another each day
        val aic = get(http, Art.aicSearch((today % 6).toInt() + 1))?.let { runCatching { Art.fromAic(it) }.getOrNull() }.orEmpty()
        for (painting in aic.filter { found -> kept.none { it.id == found.id } }.shuffled().take(A_DAY_AIC)) {
            if (!Quiet.now()) break
            delay(PAUSE_MS)
            if (fetch(http, painting.image, file(context, painting), Long.MAX_VALUE)) {
                kept += painting
                added++
            }
        }
        // The Met: a page of its search, a few of its works
        val ids = get(http, Art.metSearch(((today * 40) % 880).toInt()))?.let { runCatching { Art.metIds(it) }.getOrNull() }.orEmpty()
        var tried = 0
        var fromMet = 0
        for (id in ids.shuffled()) {
            // A few objects looked at, most of them not calm or not paintings
            if (fromMet >= A_DAY_MET || tried >= A_DAY_MET * 4 || !Quiet.now()) break
            tried++
            delay(PAUSE_MS)
            val painting = get(http, Art.metObject(id))?.let { runCatching { Art.fromMet(it) }.getOrNull() } ?: continue
            if (kept.any { it.id == painting.id }) continue
            delay(PAUSE_MS)
            if (fetch(http, painting.image, file(context, painting), Art.MET_MOST_BYTES)) {
                kept += painting
                added++
                fromMet++
            }
        }
        // The oldest go first past the most kept
        while (kept.size > MOST) file(context, kept.removeAt(0)).delete()
        save(context, kept)
        prefs.edit().putLong(LAST, today).apply()
        Out.i("dream: $added paintings came, ${kept.size} kept")
    }

    private suspend fun get(http: OkHttpClient, url: String): String? = withContext(Dispatchers.IO) {
        try {
            http.newCall(request(url)).execute().use { response -> if (response.isSuccessful) response.body?.string() else null }
        } catch (failed: IOException) {
            Out.i("dream: a museum did not answer (${failed.javaClass.simpleName})")
            null
        }
    }

    /** A picture into [target], whole or not at all, refused past [most] bytes. */
    private suspend fun fetch(http: OkHttpClient, url: String, target: File, most: Long): Boolean = withContext(Dispatchers.IO) {
        val part = File(target.parentFile, target.name + ".part")
        try {
            http.newCall(request(url)).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) return@withContext false
                if (body.contentLength() > most) return@withContext false
                part.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
            part.renameTo(target)
        } catch (failed: IOException) {
            part.delete()
            false
        }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", AGENT)
        // The Art Institute asks for one, naming the app
        .header("AIC-User-Agent", AGENT).build()

    private const val AGENT = "Vesper (Android TV)"
}

/** A painting ready to show: its picture and its words. */
internal class ShownPainting(val painting: Painting, val picture: ImageBitmap)

private const val PAINTING_MS = 40_000L
private const val PAINTING_FADE_MS = 1_500

/**
 * Cuadros de museos: a painting at a time on a dark wall, whole, 40 s each with a very slow approach, crossfading into the
 * next; under it its title, its artist and year, and its museum (public domain). A discreet clock in the corner.
 */
class ArtScene(private val context: Context) : DreamScene {
    override val kind = Scene.ART

    override fun ready() = ArtStore.paintings(context).isNotEmpty()

    @Composable
    override fun Content(stage: SceneStage) {
        val paintings = remember { ArtStore.paintings(context).shuffled() }
        ArtShow(paintings.size, onReady = stage::ready) { index ->
            val painting = paintings[index]
            decodeFit(ArtStore.file(context, painting), 1680, 820)?.let { ShownPainting(painting, it) }
        }
    }
}

/** A picture decoded to fit [w] x [h] pixels, or null. */
private fun decodeFit(file: File, w: Int, h: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

private class ArtTurn(val shown: ShownPainting, alpha: Float) {
    val fade = Animatable(alpha)
    val move = Animatable(0f)
}

/** The paintings' show: [count] of them, each made by [load] on a background thread. */
@Composable
internal fun ArtShow(count: Int, onReady: () -> Unit, load: (Int) -> ShownPainting?) {
    val layers = remember { mutableStateListOf<ArtTurn>() }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        var at = 0
        var first = true
        var misses = 0
        var coming = async(Dispatchers.Default) { load(at) }
        while (true) {
            val shown = coming.await()
            at = (at + 1) % count
            if (shown == null) {
                if (++misses >= count) return@LaunchedEffect
                coming = async(Dispatchers.Default) { load(at) }
                continue
            }
            misses = 0
            val turn = ArtTurn(shown, if (first) 1f else 0f)
            layers.add(turn)
            while (layers.size > 2) layers.removeAt(0)
            launch { turn.move.animateTo(1f, tween((PAINTING_MS + PAINTING_FADE_MS * 2).toInt(), easing = LinearEasing)) }
            if (first) {
                first = false
                onReady()
            } else {
                turn.fade.animateTo(1f, tween(PAINTING_FADE_MS, easing = LinearEasing))
            }
            coming = async(Dispatchers.Default) { load(at) }
            delay(PAINTING_MS)
        }
    }
    Box(Modifier.fillMaxSize().background(DreamColors.ground).drawBehind {
        // The wall: Noche lit softly from above
        drawRect(Brush.verticalGradient(0f to DreamColors.noche.copy(alpha = .55f), 1f to DreamColors.ground))
    }) {
        for (turn in layers) {
            key(turn) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = turn.fade.value }) {
                    PaintingOnWall(turn.shown.picture) { turn.move.value }
                    PaintingWords(turn.shown.painting)
                }
            }
        }
        val now = minute()
        GuardedClock(Alignment.BottomEnd, Modifier.padding(end = 120.dp, bottom = 64.dp)) { SmallClock(now) }
    }
}

/** The painting whole in the wall's upper part, a soft shadow under it, approaching by 2 % over its time. */
@Composable
private fun BoxScope.PaintingOnWall(picture: ImageBitmap, progress: () -> Float) {
    val areaW = 1680f
    val areaH = 800f
    val aspect = picture.width.toFloat() / max(picture.height, 1)
    val (w, h) = if (aspect > areaW / areaH) areaW to areaW / aspect else areaH * aspect to areaH
    val x = (1920f - w) / 2
    val y = 64f + (areaH - h) / 2
    Box(Modifier.offset(x.dp, y.dp).size(w.dp, h.dp).graphicsLayer {
        val scale = 1f + 0.02f * progress()
        scaleX = scale
        scaleY = scale
    }.drawBehind {
        val spread = 28.dp.toPx()
        drawRect(Brush.radialGradient(0f to DreamColors.shade.copy(alpha = .55f), 1f to DreamColors.shade.copy(alpha = 0f),
            center = Offset(size.width / 2, size.height / 2 + spread / 2), radius = maxOf(size.width, size.height) * .62f),
            topLeft = Offset(-spread, -spread / 2), size = Size(size.width + spread * 2, size.height + spread * 2))
    }) {
        Image(picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/** A painting's title, its artist and year, and its museum, bottom left. */
@Composable
private fun BoxScope.PaintingWords(painting: Painting) {
    Column(Modifier.align(Alignment.BottomStart).padding(start = 120.dp, bottom = 64.dp).widthIn(max = 1300.dp)
        .glass(GLASS_RADIUS.dp).padding(horizontal = 32.dp, vertical = 22.dp)) {
        BasicText(painting.title, style = DreamStyles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        listOfNotNull(painting.artist, painting.year).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
            BasicText(it, style = DreamStyles.captionNote, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp))
        }
        BasicText(stringResource(R.string.dream_art_source, painting.museum), style = DreamStyles.smallDate.copy(color = DreamColors.quiet),
            maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}
