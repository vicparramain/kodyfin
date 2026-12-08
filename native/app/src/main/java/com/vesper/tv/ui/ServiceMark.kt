package com.vesper.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.services.Services
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Shadow
import kotlin.math.roundToInt

private const val MARK = 34
private const val MARK_RADIUS = 9

/**
 * A service's official logo on a poster, where the library's V goes (docs/redesign: .slogo): 34 square,
 * corners 9, a hairline ring and a soft shadow; the service's initial until the logo is in. TMDb's logo
 * ([logo], its path), as JustWatch's data lists it.
 */
@Composable
fun ServiceMark(logo: String?, name: String, modifier: Modifier = Modifier) {
    val styles = LocalStyles.current
    val scale = LocalDensity.current.density
    val shadow = remember(scale) {
        Baked.shadow(MARK, MARK, MARK_RADIUS, listOf(Shadow(3f, 10f, 0f, Color(0x73000000))), scale)
    }
    val shape = remember { RoundedCornerShape(MARK_RADIUS.dp) }
    Box(modifier
        .size(MARK.dp)
        .drawBehind {
            val pad = (Baked.SHADOW_PAD * scale).roundToInt()
            drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height))
        }
        .drawWithContent {
            drawContent()
            // The ring outside the logo (box-shadow 0 0 0 1px)
            val half = .5.dp.toPx()
            drawRoundRect(Color(0x38FFFFFF), topLeft = Offset(-half, -half), size = Size(size.width + 2 * half, size.height + 2 * half),
                cornerRadius = CornerRadius(MARK_RADIUS.dp.toPx() + half), style = Stroke(2 * half))
        }
        .clip(shape)
        .background(Color(0xFF16181D)), contentAlignment = Alignment.Center) {
        BasicText(name.take(1).uppercase(), style = styles.chip, maxLines = 1)
        if (logo != null) {
            val context = LocalPlatformContext.current
            val request = remember(logo) {
                ImageRequest.Builder(context).data(Services.logoUrl(logo)).size(MARK * 2, MARK * 2).scale(Scale.FILL).build()
            }
            AsyncImage(model = request, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
