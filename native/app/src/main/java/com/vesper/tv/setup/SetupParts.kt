package com.vesper.tv.setup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Frost
import com.vesper.tv.ui.look.GlassField
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.glassFinish
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlin.math.roundToInt

/**
 * Vesper's evening (docs/redesign Marca: its icon's, banner's and splash's sky), the canvas where no title has artwork yet:
 * the first-run wizard on a fresh install, Inicio with the apps alone, the screensaver before Inicio first listed. Made once
 * at a quarter of the screen and drawn stretched (a gradient stretched stays the same gradient, and costs nothing).
 */
internal object SetupSky {
    private const val W = 480
    private const val H = 270
    private var made: Bitmap? = null
    private var picture: ImageBitmap? = null
    private var frosted: ImageBitmap? = null

    @Synchronized
    fun of(): ImageBitmap = picture ?: sky().asImageBitmap().also { picture = it }

    /** The sky's frost, for the glass that lies on it (Vesper Home's Glass.Panel shows the blur behind it): made once. */
    @Synchronized
    fun frost(): ImageBitmap = frosted ?: Frost.make(sky()).asImageBitmap().also { frosted = it }

    /** The board's evening, Vesper's own in every theme; the horizon's glow at the foot. */
    private fun sky(): Bitmap = made ?: paint().also { made = it }

    private fun paint(): Bitmap {
        val stops = floatArrayOf(0f, .42f, .72f, .90f, 1f)
        val colours = longArrayOf(0xFF080B1E, 0xFF16163A, 0xFF33275A, 0xFF6E4470, 0xFFB87258).map { it.toInt() }.toIntArray()
        val glow = 0x59FFC478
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
    val sky = remember { SetupSky.of() }
    Image(sky, contentDescription = null, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low,
        modifier = Modifier.fillMaxSize())
}

/**
 * A step down the wizard's rail, as Vesper Home's sections are (SettingsActivity's category rows), with the line under its
 * name that a step has: its [icon] (a tick in the accent once [done]), its name, and what it is for or how it went. The
 * step on show keeps the rail's quiet fill and rim (a section entered), coming and going over the focus's 160 ms; the
 * steps still to come are quieter. The rail takes no focus: the step on show has it.
 */
@Composable
internal fun StepRow(icon: ImageVector, title: String, sub: String, done: Boolean, current: Boolean) {
    val accent = LocalLook.current.accent
    val on by cinemaFocus(current)
    val ahead = !done && !current
    Row(Modifier
        .fillMaxWidth()
        .height(STEP_H.dp)
        .drawBehind { rimmed(Color(0x18FFFFFF), 20.dp.toPx(), Color(0x26FFFFFF), 2.dp.toPx(), on) }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (done) Icons.check else icon, if (ahead) Cinema.text.copy(alpha = .50f) else accent, 28.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            BasicText(title, style = manrope(22, if (current) 600 else 500, Cinema.text.copy(alpha = if (ahead) .70f else 1f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(sub, Modifier.padding(top = 3.dp), style = manrope(20, 400, Cinema.text.copy(alpha = if (ahead) .50f else .64f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A step's row's height: its name and its line under it. */
private const val STEP_H = 84

/**
 * Quick Connect's code in its tiles: three, a gap, three (a longer code goes on in one run), each digit at 84 on a tile of
 * quiet glass with its rim and the glass's sheen (Vesper Home's score box, made for a code read across the room).
 */
@Composable
internal fun CodeTiles(code: String) {
    val digits = code.toList()
    val style = manrope(84, 700, Cinema.text, tabular = true)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        digits.forEachIndexed { index, digit ->
            if (index == 3 && digits.size == 6) Spacer(Modifier.width(24.dp))
            Box(Modifier
                .size(112.dp, CODE_TILE_H.dp)
                .drawBehind {
                    val radius = 24.dp.toPx()
                    rimmed(Color(0x16FFFFFF), radius, Color(0x33FFFFFF), 2.dp.toPx())
                    glassFinish(radius)
                }, contentAlignment = Alignment.Center) {
                BasicText(digit.toString(), style = style, maxLines = 1)
            }
        }
    }
}

/** A code tile's height: the band the loading mark holds until the code comes. */
internal const val CODE_TILE_H = 140

/** The code's life: the bar going down in the accent (the theme's colour marks progress), and its words. */
@Composable
internal fun ExpiryLine(left: Float, words: String, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(480.dp, 6.dp).drawBehind {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(Color(0x40FFFFFF), cornerRadius = radius)
            val filled = size.width * left.coerceIn(0f, 1f)
            if (filled >= size.height) drawRoundRect(accent, size = Size(filled, size.height), cornerRadius = radius)
        })
        BasicText(words, Modifier.padding(start = 20.dp), style = manrope(21, 500, Cinema.text.copy(alpha = .80f)), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** A line of state with its dot, as Ajustes' rail ends: the accent while all is well, the flame while something fails. */
@Composable
internal fun StatusLine(words: String, trouble: Boolean = false, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val dot = if (trouble) look.flame else look.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(10.dp).drawBehind {
            drawCircle(dot.copy(alpha = .35f), radius = size.minDimension * .9f)
            drawCircle(dot)
        })
        BasicText(words, Modifier.padding(start = 14.dp), style = manrope(21, 500, Cinema.text.copy(alpha = .80f), line = 29),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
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

/** A page's address on the home network and its code, as Ajustes › Vesper en el móvil shows its own. */
@Composable
internal fun PageAddress(address: String, code: String, small: Boolean = false) {
    BasicText(address.removePrefix("http://"), style = manrope(if (small) 24 else 30, 600, Cinema.text, tabular = true), maxLines = 1,
        overflow = TextOverflow.Ellipsis)
    BasicText(code, Modifier.padding(top = if (small) 4.dp else 12.dp),
        style = manrope(if (small) 28 else 42, 700, Cinema.text, tabular = true, tracking = .04f), maxLines = 1)
}

/**
 * A field of the wizard with its name over it in the eyebrows' capitals ([GlassField]): OK brings the TV's keyboard up,
 * Up and Down leave it; the bar shows its [keys]. [password] hides what is typed; [last] its keyboard's key ends
 * ([onDone]) rather than going on.
 */
@Composable
internal fun SetupField(value: String, onValue: (String) -> Unit, label: String, hint: String, keys: String,
                        modifier: Modifier = Modifier, focus: FocusRequester? = null, password: Boolean = false, uri: Boolean = false,
                        last: Boolean = true, onDone: () -> Unit = {}) {
    Column(modifier.width(FIELD_W.dp)) {
        Caps(label, 20, Cinema.text.copy(alpha = .62f), Modifier.padding(bottom = 12.dp))
        GlassField(value, onValue, hint, field = (if (focus != null) Modifier.focusRequester(focus) else Modifier).helps(null, keys),
            password = password,
            keyboard = KeyboardOptions(autoCorrectEnabled = false,
                keyboardType = when {
                    password -> KeyboardType.Password
                    uri -> KeyboardType.Uri
                    else -> KeyboardType.Text
                },
                imeAction = if (last) ImeAction.Done else ImeAction.Next),
            actions = KeyboardActions(onDone = { onDone() }))
    }
}

/** A field's width: an address at 30 with room to spare. */
private const val FIELD_W = 860

/**
 * A line of a card that only tells (a key's, what the phone does): its name, at its right how it stands ([state], with a
 * tick in the accent when [has], [fresh] the one just come), and what it is for under it.
 */
@Composable
internal fun InfoLine(name: String, purpose: String, state: String, has: Boolean, fresh: Boolean) {
    val accent = LocalLook.current.accent
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(name, Modifier.weight(1f), style = manrope(23, 600, Cinema.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (has) Icon(Icons.check, if (fresh) accent else Cinema.text.copy(alpha = .70f), 24.dp, Modifier.padding(end = 10.dp))
            if (state.isNotEmpty()) {
                BasicText(state, style = manrope(20, 600, if (fresh) accent else Cinema.text.copy(alpha = if (has) .86f else .52f)),
                    maxLines = 1)
            }
        }
        BasicText(purpose, Modifier.padding(top = 4.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .62f), line = 27),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
