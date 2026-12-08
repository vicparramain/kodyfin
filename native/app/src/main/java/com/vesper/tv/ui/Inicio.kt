package com.vesper.tv.ui

import kotlinx.coroutines.async
import androidx.compose.ui.graphics.toArgb
import android.graphics.Shader
import android.graphics.LinearGradient
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppTile
import com.vesper.tv.jellyfin.CardItem
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.MediaRow
import com.vesper.tv.jellyfin.RowTitles
import com.vesper.tv.jellyfin.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID

private val CARD_SHAPE = RoundedCornerShape(10.dp)
private val GUTTER = 58.dp
private const val HERO_REST_MS = 350L

private sealed interface Load {
    data object Loading : Load
    data object NotConfigured : Load
    data class Failed(val why: String) : Load
    data class Ready(val data: InicioData, val apps: List<AppTile>, val scrims: ImageBitmap) : Load
}

/**
 * Inicio as the spike draws it: a full-bleed hero (the focused card's backdrop after the focus rests,
 * crossfaded), the apps row with the TV's banners, and four Jellyfin rows of landscape cards and
 * posters that lift on focus. The focused card stays at the row's start (Netflix's way) and the
 * focused row near the top third.
 */
@Composable
fun InicioScreen(focusStart: FocusRequester, onPlay: (UUID) -> Unit, onReady: () -> Unit) {
    val context = LocalContext.current
    val titles = RowTitles(
        stringResource(R.string.row_continue), stringResource(R.string.row_next_up),
        stringResource(R.string.row_movies), stringResource(R.string.row_series),
    )
    val load by produceState<Load>(Load.Loading) {
        val server = VesperApp.of(context).server()
        value = if (server == null) Load.NotConfigured else withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            runCatching {
                val metrics = context.resources.displayMetrics
                val scrims = async(Dispatchers.Default) { scrimPicture(Palette.ground, metrics.widthPixels, metrics.heightPixels) }
                val apps = AppCatalog.tvApps(context)
                val data = server.inicio(titles)
                Out.i("inicio: ${data.rows.size} rows, ${data.rows.sumOf { it.cards.size }} cards, ${apps.size} apps " +
                    "in ${(System.nanoTime() - started) / 1_000_000} ms")
                Load.Ready(data, apps, scrims.await())
            }.getOrElse {
                Out.failure("inicio: Jellyfin failed", it)
                Load.Failed(it.javaClass.simpleName)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Palette.ground)) {
        when (val state = load) {
            Load.Loading -> Message(stringResource(R.string.loading))
            Load.NotConfigured -> Message(stringResource(R.string.not_configured))
            is Load.Failed -> Message(stringResource(R.string.load_failed, state.why))
            is Load.Ready -> InicioContent(state.data, state.apps, state.scrims, focusStart, onPlay, onReady)
        }
    }
}

@Composable
fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(GUTTER), contentAlignment = Alignment.Center) {
        Text(text, style = Type.heroBody)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InicioContent(data: InicioData, apps: List<AppTile>, scrims: ImageBitmap, focusStart: FocusRequester,
                          onPlay: (UUID) -> Unit,
                          onReady: () -> Unit) {
    var focused by remember { mutableStateOf(data.hero) }
    var hero by remember { mutableStateOf(data.hero) }
    LaunchedEffect(focused) {
        delay(HERO_REST_MS)
        hero = focused
    }
    val density = LocalDensity.current
    val rowSpec = remember(density) { PivotSpec(fraction = 0f, leadingPx = with(density) { GUTTER.toPx() }, keepVisible = false) }
    val columnSpec = remember { PivotSpec(fraction = 0.30f, leadingPx = 0f, keepVisible = true) }

    Box(Modifier.fillMaxSize()) {
        if (Tuning.on("hero")) HeroBackdrop(hero?.backdrop)
        if (Tuning.on("scrims")) {
            if (Tuning.on("scrimpicture")) {
                Image(scrims, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            } else Scrims()
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides columnSpec) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 140.dp)) {
                item(key = "hero") { HeroText(hero, Modifier.fillMaxWidth().height(290.dp)) }
                if (apps.isNotEmpty()) item(key = "apps") {
                    RowFrame(stringResource(R.string.row_apps)) {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                            LazyRow(contentPadding = PaddingValues(horizontal = GUTTER, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                                    AppCard(app, if (index == 0) Modifier.focusRequester(focusStart) else Modifier)
                                }
                            }
                        }
                    }
                }
                data.rows.forEachIndexed { rowIndex, row ->
                    item(key = "row$rowIndex") {
                        val first = apps.isEmpty() && rowIndex == 0
                        RowFrame(row.title) {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                                MediaCards(row, if (first) focusStart else null, onFocus = { focused = it }, onPlay)
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focusStart.requestFocus() }
        delay(2500)
        onReady()
    }
}

/**
 * Where a focused item settles: [fraction] of the container from its start, or [leadingPx] when the
 * fraction is 0 (a row's cards at the gutter). With [keepVisible] an item already in view stays put.
 */
@OptIn(ExperimentalFoundationApi::class)
private class PivotSpec(val fraction: Float, val leadingPx: Float, val keepVisible: Boolean) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (keepVisible && offset >= 0f && offset + size <= containerSize) return 0f
        val target = if (fraction > 0f) containerSize * fraction else leadingPx
        return offset - target
    }
}

@Composable
private fun RowFrame(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(title, style = Type.rowTitle, modifier = Modifier.padding(start = GUTTER))
        content()
    }
}

@Composable
private fun MediaCards(row: MediaRow, first: FocusRequester?, onFocus: (CardItem) -> Unit, onPlay: (UUID) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = GUTTER, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        itemsIndexed(row.cards, key = { _, card -> card.id }) { index, card ->
            val modifier = (if (index == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                .onFocusChanged { if (it.isFocused) onFocus(card) }
            if (row.landscape) LandscapeCard(card, modifier, onPlay) else PosterCard(card, modifier, onPlay)
        }
    }
}

@Composable
private fun LiftCard(onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = CardDefaults.shape(CARD_SHAPE),
        colors = CardDefaults.colors(containerColor = Palette.surface),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = if (Tuning.on("border")) {
            CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Palette.text), shape = CARD_SHAPE))
        } else CardDefaults.border(),
        glow = if (Tuning.on("glow")) {
            CardDefaults.glow(focusedGlow = Glow(elevationColor = Color.Black.copy(alpha = 0.6f), elevation = 14.dp))
        } else CardDefaults.glow(),
    ) { content() }
}

@Composable
private fun PosterCard(card: CardItem, modifier: Modifier, onPlay: (UUID) -> Unit) {
    LiftCard({ if (card.playable) onPlay(card.id) }, modifier.size(132.dp, 198.dp)) {
        Picture(card.image, Server.POSTER_W, Server.POSTER_H)
    }
}

@Composable
private fun LandscapeCard(card: CardItem, modifier: Modifier, onPlay: (UUID) -> Unit) {
    LiftCard({ if (card.playable) onPlay(card.id) }, modifier.size(252.dp, 142.dp)) {
        Box(Modifier.fillMaxSize()) {
            Picture(card.image, Server.LANDSCAPE_W, Server.LANDSCAPE_H)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xC0000000))))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 10.dp, bottom = 12.dp)) {
                Text(card.title, style = Type.cardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                card.subtitle?.let { Text(it, style = Type.cardMeta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            card.progress?.let { progress ->
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Palette.track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(Palette.accent))
                }
            }
        }
    }
}

@Composable
private fun AppCard(app: AppTile, modifier: Modifier) {
    val context = LocalContext.current
    LiftCard({ AppCatalog.launch(context, app.packageName) }, modifier.size(196.dp, 110.dp)) {
        val banner = app.banner
        if (banner != null) {
            Image(banner, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(app.label, style = Type.cardTitle) }
        }
    }
}

@Composable
private fun Picture(url: String?, width: Int, height: Int) {
    if (url == null || !Tuning.on("pictures")) return
    val context = LocalPlatformContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(width, height).build() }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
}

/**
 * The hero's title, line and plot. The next card's fade in over 220 ms while the last one's fade out over
 * 160 ms, each text with its alpha applied to its own draw (ModulateAlpha), as the backdrop: AnimatedContent's
 * fades put each text in a layer that renders offscreen at an alpha under 1. The bench's "modulate" switch
 * brings AnimatedContent back; "textfade" switches the text with no fade at all.
 */
@Composable
private fun HeroText(card: CardItem?, modifier: Modifier) {
    Box(modifier.padding(start = GUTTER, top = 64.dp, end = 420.dp)) {
        when {
            !Tuning.on("textfade") -> card?.let { HeroLines(it) }
            !Tuning.on("modulate") -> AnimatedContent(targetState = card,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "heroText") { shown ->
                shown?.let { HeroLines(it) }
            }
            else -> FadingHeroText(card)
        }
    }
}

@Composable
private fun FadingHeroText(card: CardItem?) {
    var shown by remember { mutableStateOf(card) }
    var leaving by remember { mutableStateOf<CardItem?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(card) {
        if (card == shown) return@LaunchedEffect
        leaving = shown
        shown = card
        fade.snapTo(0f)
        fade.animateTo(1f, tween(220))
        leaving = null
    }
    leaving?.let {
        HeroLines(it, Modifier.graphicsLayer {
            alpha = (1f - fade.value * 220f / 160f).coerceAtLeast(0f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
    }
    shown?.let {
        HeroLines(it, Modifier.graphicsLayer {
            alpha = fade.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        })
    }
}

@Composable
private fun HeroLines(card: CardItem, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(card.title, style = Type.heroTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let { Text(it, style = Type.heroMeta, modifier = Modifier.padding(top = 6.dp)) }
        card.overview?.let {
            Text(it, style = Type.heroBody, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * The hero's picture: loaded whole first, then faded in over the last one, which stays opaque under it
 * until the fade ends (never an empty layer fading in). Each picture is drawn with its alpha applied to
 * its own draw (ModulateAlpha): Compose's Crossfade puts each child in a layer that, at an alpha under
 * 1, renders offscreen, a full-screen buffer for each picture while the fade runs. Walking Inicio with
 * rests long enough for the hero to change (a key every 600 ms, 80 s), the Crossfade missed 93 frames'
 * deadlines (2.3 %) and drew 490 over 50 ms; this fade, with the text's alike, 50 (1.2 %, as a walk with
 * no rests) and 153, in 130 MB where it took 164 (the TV, 8 December 2026). The bench's "modulate"
 * switch brings the Crossfade back.
 */
@Composable
fun HeroBackdrop(url: String?) {
    if (!Tuning.on("modulate")) return CrossfadeBackdrop(url)
    val context = LocalPlatformContext.current
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        val loading = async { (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() }
        // A fade the last change left halfway ends while the next picture loads, never cut
        if (fade.value < 1f) {
            fade.animateTo(1f, tween(((1f - fade.value) * 300).toInt()))
            under = null
        }
        val bitmap = loading.await() ?: return@LaunchedEffect
        bitmap.prepareToDraw()
        fade.snapTo(0f)
        under = over
        over = bitmap.asImageBitmap()
        fade.animateTo(1f, tween(300))
        under = null
    }
    Box(Modifier.fillMaxSize()) {
        under?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        over?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = fade.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
}

@Composable
private fun CrossfadeBackdrop(url: String?) {
    val context = LocalPlatformContext.current
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        val result = SingletonImageLoader.get(context).execute(request)
        (result as? SuccessResult)?.image?.toBitmap()?.let { shown = it.asImageBitmap() }
    }
    Crossfade(targetState = shown, animationSpec = tween(300), label = "hero") { bitmap ->
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Spacer(Modifier.fillMaxSize())
        }
    }
}

/**
 * The hero's two scrims drawn once into a picture of the screen's size, dithered as HWUI dithers a
 * gradient. Drawn as gradients every frame (Scrims, kept for the bench's "scrimpicture" switch) they
 * cost the Streamer's GPU about 30 ms a frame: Inicio ran at 41 fps with 47 % janky frames, and at 60
 * without them, while the full-screen backdrop itself cost nothing measurable (the TV, 8 December 2026).
 */
fun scrimPicture(ground: Color, width: Int, height: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.DITHER_FLAG)
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    paint.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(ground.copy(alpha = 0.92f).toArgb(), Color.Transparent.toArgb()),
        floatArrayOf(0f, 0.55f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = LinearGradient(0f, 0f, 0f, h,
        intArrayOf(Color.Transparent.toArgb(), ground.copy(alpha = 0.88f).toArgb(), ground.toArgb()),
        floatArrayOf(0.30f, 0.72f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    return bitmap.asImageBitmap()
}

@Composable
private fun Scrims() {
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Palette.ground.copy(alpha = 0.92f),
        0.55f to Color.Transparent)))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.30f to Color.Transparent,
        0.72f to Palette.ground.copy(alpha = 0.88f), 1f to Palette.ground)))
}
