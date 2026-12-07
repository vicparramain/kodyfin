package com.vesper.tv.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType

private val PANEL_SHAPE = RoundedCornerShape(24.dp)

/**
 * What glass costs on the Streamer: six focusable panels over a full-screen backdrop, drawn as
 * - plain: a translucent tint, no blur (the baseline);
 * - live: the backdrop under each panel blurred by RenderEffect as it draws, the backdrop still;
 * - moving: the same while the backdrop drifts, so every frame blurs again (tvOS's live glass);
 * - cached: the backdrop blurred once on the CPU at a quarter size, then only drawn;
 * - server: the backdrop blurred by Jellyfin (its blur parameter), then only drawn.
 * One-time costs (the CPU blur, the server's picture) go into [onNote] for the bench's result.
 */
@Composable
fun GlassScreen(variant: String, focusStart: FocusRequester, onNote: (String, Any) -> Unit, onReady: (String) -> Unit) {
    val context = LocalContext.current
    var sharp by remember { mutableStateOf<ImageBitmap?>(null) }
    var blurred by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(variant) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val item = withContext(Dispatchers.IO) {
            server.api.libraryApi.getLatestMedia(userId = server.userId(), includeItemTypes = listOf(BaseItemKind.MOVIE),
                limit = 12, enableImageTypes = listOf(ImageType.BACKDROP), imageTypeLimit = 1).content
                .firstOrNull { !it.backdropImageTags.isNullOrEmpty() }
        } ?: return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val full = server.backdrop(item) ?: return@LaunchedEffect
        (loader.execute(ImageRequest.Builder(context).data(full).size(1920, 1080).build()) as? SuccessResult)
            ?.image?.toBitmap()?.let { sharp = it.asImageBitmap() }
        when (variant) {
            "cached" -> {
                val small = server.backdrop(item, 480, 270) ?: return@LaunchedEffect
                val bitmap = (loader.execute(ImageRequest.Builder(context).data(small).size(480, 270).allowHardware(false)
                    .build()) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
                val started = System.nanoTime()
                val result = withContext(Dispatchers.Default) { blurOnce(bitmap) }
                val ms = (System.nanoTime() - started) / 1e6
                onNote("cpu_blur_ms", Math.round(ms * 10) / 10.0)
                Out.i("glass: CPU blur of 480x270 in ${"%.1f".format(ms)} ms")
                blurred = result.asImageBitmap()
            }
            "server" -> {
                val small = server.backdrop(item, 480, 270, blur = 18) ?: return@LaunchedEffect
                val started = System.nanoTime()
                val result = loader.execute(ImageRequest.Builder(context).data(small).size(480, 270).build())
                val ms = (System.nanoTime() - started) / 1e6
                onNote("server_blur_load_ms", Math.round(ms * 10) / 10.0)
                Out.i("glass: server-blurred picture in ${"%.1f".format(ms)} ms")
                (result as? SuccessResult)?.image?.toBitmap()?.let { blurred = it.asImageBitmap() }
            }
        }
        awaitFrame()
        runCatching { focusStart.requestFocus() }
        delay(1500)
        onReady("glass/$variant")
    }
    val drift = if (variant == "moving") rememberInfiniteTransition(label = "drift").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift",
    ) else remember { mutableStateOf(0f) }

    Box(Modifier.fillMaxSize().background(Palette.ground)) {
        val image = sharp
        if (image != null) {
            Box(Modifier.fillMaxSize().drawBehind { drawBackdrop(image, drift.value, size.width, size.height) })
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 58.dp, bottom = 70.dp)) {
            Text(stringResource(R.string.glass_title, variant), style = Type.rowTitle, modifier = Modifier.padding(bottom = 18.dp))
            for (row in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(34.dp), modifier = Modifier.padding(bottom = 30.dp)) {
                    for (column in 0 until 3) {
                        val number = row * 3 + column + 1
                        GlassPanel(variant, number, image, blurred, drift,
                            if (number == 1) Modifier.focusRequester(focusStart) else Modifier)
                    }
                }
            }
        }
    }
}

/** The backdrop over the whole window, scaled 6 % so its drift never shows an edge. */
private fun DrawScope.drawBackdrop(image: ImageBitmap, drift: Float, width: Float, height: Float, filter: FilterQuality = FilterQuality.Low) {
    val scale = 1.06f
    val w = width * scale
    val h = height * scale
    val dx = -(w - width) * drift
    val dy = -(h - height) / 2f
    drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset(dx.toInt(), dy.toInt()), dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = filter)
}

@Composable
private fun GlassPanel(variant: String, number: Int, sharp: ImageBitmap?, blurred: ImageBitmap?, drift: State<Float>,
                       modifier: Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var window by remember { mutableStateOf(IntSize.Zero) }
    val root = androidx.compose.ui.platform.LocalView.current
    Surface(
        onClick = {},
        modifier = modifier.size(250.dp, 140.dp),
        shape = ClickableSurfaceDefaults.shape(PANEL_SHAPE),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Palette.glassEdge), shape = PANEL_SHAPE),
            focusedBorder = Border(BorderStroke(3.dp, Palette.text), shape = PANEL_SHAPE),
        ),
    ) {
        Box(Modifier.fillMaxSize().onGloballyPositioned {
            origin = it.positionInWindow()
            window = IntSize(root.width, root.height)
        }) {
            val layer = Modifier.matchParentSize().clip(PANEL_SHAPE)
            when (variant) {
                "live", "moving" -> if (sharp != null) Box(layer
                    .graphicsLayer {
                        renderEffect = BlurEffect(48f, 48f, TileMode.Clamp)
                        clip = true
                        shape = PANEL_SHAPE
                    }
                    .drawBehind {
                        translate(-origin.x, -origin.y) {
                            drawBackdrop(sharp, drift.value, window.width.toFloat(), window.height.toFloat())
                        }
                    })
                "cached", "server" -> if (blurred != null) Box(layer.drawBehind {
                    translate(-origin.x, -origin.y) {
                        drawBackdrop(blurred, drift.value, window.width.toFloat(), window.height.toFloat())
                    }
                })
            }
            Box(Modifier.matchParentSize().background(Palette.glassTint, PANEL_SHAPE))
            Text(stringResource(R.string.glass_panel, number), style = Type.cardTitle,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp))
        }
    }
}

/** A quarter-size backdrop blurred three box passes deep (about a 24 px Gaussian at full size). */
private fun blurOnce(source: Bitmap): Bitmap {
    val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val out = Blur.boxBlur3(pixels, bitmap.width, bitmap.height, 6)
    return Bitmap.createBitmap(out, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
}
