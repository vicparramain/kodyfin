package com.vesper.tv.setup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.inter
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.topLight
import kotlin.math.roundToInt

/**
 * The wizard's colours over its sky (docs/redesign Asistente): white words on the evening's, the page's own on Claro's
 * morning one; the code's tiles and the expiry's bar as the board draws them.
 */
internal class SetupColors(look: Look) {
    val light = look.light
    val title = if (light) look.text else Color.White
    val body = if (light) look.body else Color(0xFFDADDE3)
    val meta = if (light) look.meta else Color(0xFFC9CCD3)
    val quiet = if (light) look.quiet else Color(0xFFA3A7B0)
    val tile = if (light) Color(0xB3FFFFFF) else Color(0x1FFFFFFF)
    val tileTop = if (light) Color.White else Color(0x4DFFFFFF)
    val tileRing = if (light) Color(0x1C111318) else Color(0x1FFFFFFF)
    val track = if (light) Color(0x29111318) else Color(0x38FFFFFF)
    val expiry = if (light) Look.Brand.starOnLight else Look.Brand.star
    val rowOn = if (light) Color(0x14111318) else Color(0x24FFFFFF)
    val rowOnRing = if (light) Color(0x1F111318) else Color(0x2EFFFFFF)
    val ok = look.accent
    val warn = look.flame
}

/** The sky's pictures, made once a mode at a quarter of the screen and drawn stretched: a gradient there costs nothing. */
internal object SetupSky {
    private const val W = 480
    private const val H = 270
    private val made = HashMap<Mode, ImageBitmap>()

    @Synchronized
    fun of(mode: Mode): ImageBitmap = made.getOrPut(mode) { paint(mode).asImageBitmap() }

    /** The board's evening (Oscuro), a deeper night (Negro) and a morning for Claro; the horizon's glow at the foot. */
    private fun paint(mode: Mode): Bitmap {
        val stops = floatArrayOf(0f, .42f, .72f, .90f, 1f)
        val colours = when (mode) {
            Mode.OSCURO -> longArrayOf(0xFF080B1E, 0xFF16163A, 0xFF33275A, 0xFF6E4470, 0xFFB87258)
            Mode.NEGRO -> longArrayOf(0xFF000000, 0xFF07081A, 0xFF1A1636, 0xFF3E2848, 0xFF7A4A3C)
            Mode.CLARO -> longArrayOf(0xFFE6ECF6, 0xFFE2E6F2, 0xFFE9E1EE, 0xFFF3DCD6, 0xFFF7CDB2)
        }.map { it.toInt() }.toIntArray()
        val glow = if (mode == Mode.CLARO) 0x4DFFC478 else if (mode == Mode.NEGRO) 0x40FFC478 else 0x59FFC478
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), colours, stops, Shader.TileMode.CLAMP)
        })
        // radial-gradient(60% 40% at 50% 100%): an ellipse, drawn as a circle scaled down its height
        canvas.save()
        canvas.scale(1f, (H * .4f) / (W * .6f), W / 2f, H.toFloat())
        canvas.drawCircle(W / 2f, H.toFloat(), W * .6f, Paint().apply {
            shader = RadialGradient(W / 2f, H.toFloat(), W * .6f, intArrayOf(glow.toInt(), 0x00FFC478), null, Shader.TileMode.CLAMP)
        })
        canvas.restore()
        return bitmap
    }
}

/** The sky over the whole screen. */
@Composable
internal fun SkyGround() {
    val look = LocalLook.current
    val sky = remember(look.mode) { SetupSky.of(look.mode) }
    Image(sky, contentDescription = null, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low,
        modifier = Modifier.fillMaxSize())
}

/** A row of the steps' list (docs/redesign Asistente's .srow): done with a tick, the one on show lit, the rest dimmer. */
@Composable
internal fun StepRow(number: Int, title: String, sub: String, done: Boolean, current: Boolean, colors: SetupColors) {
    val styles = LocalStyles.current
    Row(Modifier
        .fillMaxWidth()
        .height(76.dp)
        .graphicsLayer { alpha = if (current || done) 1f else .78f }
        .drawBehind {
            if (current) {
                drawRoundRect(colors.rowOn, cornerRadius = CornerRadius(20.dp.toPx()))
                innerRing(colors.rowOnRing, 20.dp.toPx())
            }
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.check, colors.ok, size = 26.dp)
            else BasicText("$number", style = inter(20, 700, colors.title), maxLines = 1)
        }
        Spacer(Modifier.width(18.dp))
        Column {
            BasicText(title, style = styles.settingsRow.copy(color = colors.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            BasicText(sub, style = inter(17, 500, if (current) colors.meta else colors.quiet), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Quick Connect's code in the board's tiles: three, a gap, three; a longer code goes on in one run. */
@Composable
internal fun CodeTiles(code: String?, colors: SetupColors) {
    val digits = code?.toList() ?: List(6) { ' ' }
    val style = inter(84, 700, colors.title, tabular = true)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        digits.forEachIndexed { index, digit ->
            if (index == 3 && digits.size == 6) Spacer(Modifier.width(28.dp))
            Box(Modifier
                .size(112.dp, 140.dp)
                .drawBehind {
                    val radius = 24.dp.toPx()
                    drawRoundRect(colors.tile, cornerRadius = CornerRadius(radius))
                    topLight(colors.tileTop, radius)
                    innerRing(colors.tileRing, radius)
                }, contentAlignment = Alignment.Center) {
                if (digit != ' ') BasicText(digit.toString(), style = style, maxLines = 1)
            }
        }
    }
}

/** The code's life: the bar going down, and its words. */
@Composable
internal fun ExpiryLine(left: Float, words: String, colors: SetupColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(520.dp, 6.dp)) {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(colors.track, cornerRadius = radius)
            val filled = size.width * left.coerceIn(0f, 1f)
            if (filled >= size.height) drawRoundRect(colors.expiry, size = Size(filled, size.height), cornerRadius = radius)
        }
        Spacer(Modifier.width(18.dp))
        BasicText(words, style = inter(21, 520, colors.body), maxLines = 1)
    }
}

/** A line of state with its dot: the accent while all is well, the flame while something fails. */
@Composable
internal fun StatusLine(words: String, colors: SetupColors, trouble: Boolean = false) {
    val dot = if (trouble) colors.warn else colors.ok
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) {
            drawCircle(dot.copy(alpha = .35f), radius = size.minDimension * .9f)
            drawCircle(dot)
        }
        Spacer(Modifier.width(12.dp))
        BasicText(words, style = inter(21, 520, colors.meta, line = 28), maxLines = 2)
    }
}

/**
 * The phone's QR code on a white tile, its quiet zone round it, each module a whole number of pixels where it can be
 * (drawn with no smoothing): a phone reads it across the room.
 */
@Composable
internal fun QrTile(url: String, side: Int = 300) {
    val modules = remember(url) { runCatching { Qr.matrix(url) }.getOrNull() }
    val picture = remember(modules) { modules?.let(::bitmapOf) }
    Box(Modifier.size(side.dp).drawBehind {
        drawRoundRect(Color.White, cornerRadius = CornerRadius(24.dp.toPx()))
        val image = picture ?: return@drawBehind
        // Four modules of quiet zone each side, inside the tile
        val count = image.width + 8
        val module = (size.minDimension / count).let { if (it >= 1f) it.toInt().toFloat() else it }
        val drawn = module * image.width
        val left = ((size.width - drawn) / 2).roundToInt()
        val top = ((size.height - drawn) / 2).roundToInt()
        drawImage(image, dstOffset = IntOffset(left, top), dstSize = IntSize(drawn.roundToInt(), drawn.roundToInt()),
            filterQuality = FilterQuality.None)
    })
}

/** The modules as a picture of one pixel each: dark ones near black, the rest white. */
private fun bitmapOf(modules: Array<BooleanArray>): ImageBitmap {
    val size = modules.size
    val pixels = IntArray(size * size) { index ->
        if (modules[index / size][index % size]) Color(0xFF0A0B0E).toArgb() else Color.White.toArgb()
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * A field to type in with the TV's keyboard (OK brings it up; Up and Down leave it, as Compose's text fields take the
 * remote): glass at rest, its edge lit and a little larger with the focus. [password] hides what is typed.
 */
@Composable
internal fun SetupField(value: String, onValue: (String) -> Unit, label: String, hint: String, modifier: Modifier = Modifier,
                        focus: FocusRequester? = null, password: Boolean = false, uri: Boolean = false,
                        last: Boolean = true, onDone: () -> Unit = {}) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val colors = remember(look) { SetupColors(look) }
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val text = inter(30, 560, colors.title)
    Column(modifier) {
        BasicText(label, style = inter(20, 600, colors.meta), maxLines = 1)
        Spacer(Modifier.height(10.dp))
        Box(Modifier
            .width(900.dp)
            .height(76.dp)
            .graphicsLayer {
                val p = lift.value
                scaleX = 1f + Motion.zoom(.02f) * p
                scaleY = 1f + Motion.zoom(.02f) * p
            }
            .drawBehind {
                val radius = 24.dp.toPx()
                glass(look, radius, look.glassDense)
                val p = lift.value
                if (p > .01f) {
                    val line = 2.dp.toPx()
                    drawRoundRect(lerp(look.glassEdge, colors.title, p), topLeft = Offset(line / 2, line / 2),
                        size = Size(size.width - line, size.height - line), cornerRadius = CornerRadius(radius - line / 2),
                        style = Stroke(line))
                }
            }
            .padding(horizontal = 26.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) BasicText(hint, style = text.copy(color = colors.quiet), maxLines = 1)
            BasicTextField(value = value, onValueChange = { onValue(it.take(512)) }, singleLine = true, textStyle = text,
                cursorBrush = SolidColor(look.accent),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false,
                    keyboardType = when {
                        password -> KeyboardType.Password
                        uri -> KeyboardType.Uri
                        else -> KeyboardType.Text
                    },
                    imeAction = if (last) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged { focused = it.isFocused })
        }
    }
}

/** A key's line on the keys' step: its name, what it is for, and whether Vesper has it. */
@Composable
internal fun KeyLine(name: String, purpose: String, state: String, has: Boolean, fresh: Boolean, colors: SetupColors) {
    val styles = LocalStyles.current
    Row(Modifier.width(620.dp).height(84.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = styles.settingsRow.copy(color = colors.title), maxLines = 1)
            Spacer(Modifier.height(6.dp))
            BasicText(purpose, style = inter(18, 500, colors.quiet), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(20.dp))
        if (has) Icon(Icons.check, if (fresh) colors.ok else colors.meta, size = 24.dp)
        if (has) Spacer(Modifier.width(10.dp))
        BasicText(state, style = inter(20, 600, if (has) colors.title else colors.quiet), maxLines = 1)
    }
}
