package com.vesper.tv.ui.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.R

/** The evening star's glow where a board gives it one: its box-shadow 0 0 [blur] [spread], at [alpha] of the star's glow colour. */
data class StarGlow(val blur: Float, val spread: Float, val alpha: Float)

/**
 * Vesper's name as the boards set it (docs/redesign: Marca; Salvapantallas, TuResumen): "Vesper" in Instrument Serif,
 * the face of the name and of nothing else (the brand's rule), in a line box of line-height 1, and the evening star after
 * it. [size] is the name's, [star] the star's width, [gap] the space between them, and [rise] how far the star's middle
 * sits above the line's (half the boards' negative margin-top, as flexbox centres the star's margin box). On a dark ground
 * the star glows when a board says so ([glow]); on Claro's light ground ([light]) it is the darker amber, without glow,
 * as Marca's light sample draws it.
 */
@Composable
fun Wordmark(size: Int, star: Int, rise: Float, gap: Int, color: Color, modifier: Modifier = Modifier,
             glow: StarGlow? = null, light: Boolean = false) {
    val style = remember(size, color) {
        TextStyle(fontFamily = Inter.serif, fontSize = size.sp, lineHeight = size.sp, color = color,
            // CSS puts a line's leading half above and half below the text
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    }
    val scale = LocalDensity.current.density
    val halo = if (glow == null || light) null else remember(star, glow, scale) {
        Baked.glow(star / 2f, glow.blur, glow.spread, Look.Brand.starGlow.copy(alpha = glow.alpha), scale)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.app_name), style = style, maxLines = 1)
        Spacer(Modifier.width(gap.dp))
        Box(Modifier.offset(y = (-rise).dp).size(star.dp).drawBehind {
            halo?.let { drawImage(it, topLeft = center - Offset(it.width / 2f, it.height / 2f)) }
            drawCircle(if (light) Look.Brand.starOnLight else Look.Brand.star)
        })
    }
}
