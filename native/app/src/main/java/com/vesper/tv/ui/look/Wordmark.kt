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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.R

/** The evening star's glow where a board gives it one: its box-shadow 0 0 [blur] [spread], at [alpha] of the star's glow colour. */
data class StarGlow(val blur: Float, val spread: Float, val alpha: Float)

/**
 * Vesper's name as the brand sets it since 12 December 2026 (docs/redesign: Marca; tools/brand.py's banner): the evening
 * star, then "Vesper" in Manrope 700 at letter-spacing -.02em, in a line box of line-height 1. [size] is the name's and
 * [star] the star's width; the star sits by the capitals' top, 12/64 of the name's size before it, as the banner places
 * it. On a dark ground the star glows when a board says so ([glow]); on a light ground ([light]) it is the darker amber,
 * without glow.
 */
@Composable
fun Wordmark(size: Int, star: Int, color: Color, modifier: Modifier = Modifier, glow: StarGlow? = null,
             light: Boolean = false) {
    val style = remember(size, color) {
        TextStyle(fontFamily = Fonts.family(NAME_WEIGHT), fontWeight = FontWeight(NAME_WEIGHT), fontSize = size.sp,
            lineHeight = size.sp, letterSpacing = (-0.02f).em, color = color,
            // CSS puts a line's leading half above and half below the text
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            textMotion = MOVING)
    }
    // From the line's middle up to the star's: Manrope's capitals start CAP_TOP of the size under the line box's top, and
    // the star's middle lies a 64th of the size less than its radius under them (the banner's 4 px at 64)
    val rise = size * (.5f - CAP_TOP) - star / 2f + size / 64f
    val scale = LocalDensity.current.density
    val halo = if (glow == null || light) null else remember(star, glow, scale) {
        Baked.glow(star / 2f, glow.blur, glow.spread, Look.Brand.starGlow.copy(alpha = glow.alpha), scale)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.offset(y = (-rise).dp).size(star.dp).drawBehind {
            halo?.let { drawImage(it, topLeft = center - Offset(it.width / 2f, it.height / 2f)) }
            drawCircle(if (light) Look.Brand.starOnLight else Look.Brand.star)
        })
        Spacer(Modifier.width((size * 12 / 64f).dp))
        BasicText(stringResource(R.string.app_name), style = style, maxLines = 1)
    }
}

/** The name's weight, and where Manrope's capitals start under a line box of line-height 1 (CSS's half leading). */
private const val NAME_WEIGHT = 700
private const val CAP_TOP = .163f
