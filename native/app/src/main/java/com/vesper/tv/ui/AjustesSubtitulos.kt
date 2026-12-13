package com.vesper.tv.ui

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import com.vesper.tv.R
import com.vesper.tv.player.PlaySettings
import com.vesper.tv.player.SubtitleColor
import com.vesper.tv.player.SubtitleEdge
import com.vesper.tv.player.SubtitleLayer
import com.vesper.tv.player.SubtitleLook
import com.vesper.tv.player.SubtitlePlace
import com.vesper.tv.player.SubtitleSize
import com.vesper.tv.ui.look.HelpBar
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.OptionChip
import com.vesper.tv.ui.look.PaneHeader
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.SheetLine
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.android.awaitFrame

/** The sample's frame on the page, in the board's pixels: the foot of a 1080p picture, at its true size. */
private const val SAMPLE_W = 1584
private const val SAMPLE_H = 340
/** The sheet's inside: the sample's margin, and the rows' names' column. */
private const val INSET = 32
private const val NAME_W = 220
/** The rows of choices, as many columns as the longest (Tamaño's and Estilo's four). */
private const val COLUMNS = 4

/** Each row's choices with their words, in the order the page lists them. */
private val SIZES = listOf(SubtitleSize.SMALL to R.string.size_small, SubtitleSize.NORMAL to R.string.size_normal,
    SubtitleSize.LARGE to R.string.size_large, SubtitleSize.HUGE to R.string.size_huge)
private val COLORS = listOf(SubtitleColor.WHITE to R.string.color_white, SubtitleColor.YELLOW to R.string.color_yellow)
private val EDGES = listOf(SubtitleEdge.OUTLINE to R.string.edge_outline, SubtitleEdge.SHADOW to R.string.edge_shadow,
    SubtitleEdge.BAND to R.string.edge_band, SubtitleEdge.THICK to R.string.edge_thick)
private val PLACES = listOf(SubtitlePlace.NORMAL to R.string.place_normal, SubtitlePlace.HIGHER to R.string.place_higher)

/** What Reproducción's row says of the look: "Normal · Blanco · Contorno y sombra", and "Más alta" when it is. */
@Composable
internal fun subtitleLookValue(look: SubtitleLook): String = listOfNotNull(
    stringResource(SIZES.first { it.first == look.size }.second),
    stringResource(COLORS.first { it.first == look.color }.second),
    stringResource(EDGES.first { it.first == look.edge }.second),
    if (look.place == SubtitlePlace.HIGHER) stringResource(R.string.place_higher) else null,
).joinToString(" · ")

/** A row of choices: its name, its options in order with their words, the one kept, and the look with another. */
private class LookRow<T>(val name: Int, val options: List<Pair<T, Int>>, val chosen: T, val changed: (T) -> SubtitleLook)

/**
 * Aspecto de los subtítulos (Ajustes › Reproducción) as a sheet of Vesper Home's over the artwork, in Ajustes' place: two
 * lines of dialogue over a still frame, drawn by the player's own subtitles' layer at their true size, and four rows of
 * choices as its pills, Tamaño, Color, Estilo and Posición. The focus along a row shows its choice in the sample at once;
 * OK keeps it, its pill lighter (the device keeps them, [PlaySettings], and the player reads them as each title starts).
 * Up and Down go to the next row's choice kept. Back closes the page. The look kept, in words, under its name. It comes
 * as Ajustes' sheet goes, growing from [Motion.SHEET_FROM] as [shown] runs to 1, and goes as the sheet comes back; while it
 * goes ([open] false) its pills take no focus.
 */
@Composable
internal fun SubtitleLookPage(shown: () -> Float, open: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { PlaySettings(context) }
    var kept by remember { mutableStateOf(settings.subtitleLook) }
    // What the focused choice would make of the look, shown in the sample while the focus is on it
    var tried by remember { mutableStateOf<SubtitleLook?>(null) }
    val rows = listOf(
        LookRow(R.string.subtitle_size, SIZES, kept.size) { kept.copy(size = it) },
        LookRow(R.string.subtitle_color, COLORS, kept.color) { kept.copy(color = it) },
        LookRow(R.string.subtitle_edge, EDGES, kept.edge) { kept.copy(edge = it) },
        LookRow(R.string.subtitle_place, PLACES, kept.place) { kept.copy(place = it) },
    )
    val entries = remember { rows.map { FocusRequester() } }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { entries.first().requestFocus() }
    }
    val note = stringResource(R.string.subtitle_look_note)
    val keys = stringResource(R.string.settings_hint_page)
    Box(Modifier
        .fillMaxSize()
        .graphicsLayer {
            alpha = shown()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .onPreviewKeyEvent { event ->
            if (event.key == Key.Back && event.type == KeyEventType.KeyDown) {
                if (open) onClose()
                true
            } else false
        }
        .focusGroup()
    ) {
        Column(Modifier
            .offset(SettingsSheet.LEFT.dp, SettingsSheet.TOP.dp)
            .size(SettingsSheet.WIDTH.dp, SettingsSheet.HEIGHT.dp)
            .graphicsLayer {
                val grow = 1f - Motion.zoom(1f - Motion.SHEET_FROM) * (1f - shown())
                scaleX = grow
                scaleY = grow
            }
            .glass(SettingsSheet.RADIUS.dp)) {
            PaneHeader(stringResource(R.string.play_subtitle_look), subtitleLookValue(kept))
            SheetLine(SettingsSheet.headerLine)
            Column(Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = INSET.dp, top = 24.dp, end = INSET.dp),
                verticalArrangement = Arrangement.spacedBy(SettingsSheet.GRID_GAP.dp)) {
                SubtitleSample(tried ?: kept, Modifier.padding(bottom = 14.dp))
                rows.forEachIndexed { index, row ->
                    @Suppress("UNCHECKED_CAST")
                    LookChoices(row as LookRow<Any>, entries[index], up = entries.getOrNull(index - 1),
                        down = entries.getOrNull(index + 1), help = note, keys = keys, open = open,
                        onTry = { value -> tried = value?.let { row.changed(it) } },
                        onPick = { value ->
                            kept = row.changed(value)
                            settings.subtitleLook = kept
                            tried = null
                        })
                }
            }
            HelpBar(whole = true)
        }
    }
}

/**
 * A row of choices: its name, then its options as Vesper Home's pills, the one kept lighter; focused, a pill is lit and
 * its choice tried in the sample ([onTry], null as the focus leaves the row). Up and Down go to the next row's kept
 * choice ([up], [down]); Left and Right stop at the row's ends. Its pills keep the page's columns, so the rows line up;
 * they take the focus only while the page is [open].
 */
@Composable
private fun LookChoices(row: LookRow<Any>, entry: FocusRequester, up: FocusRequester?, down: FocusRequester?, help: String,
                       keys: String, open: Boolean, onTry: (Any?) -> Unit, onPick: (Any) -> Unit) {
    Row(Modifier.fillMaxWidth().onFocusChanged { if (!it.hasFocus) onTry(null) }, verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(row.name), Modifier.width(NAME_W.dp).padding(start = 16.dp),
            style = manrope(23, 500, Look.Dark.body), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(SettingsSheet.GRID_GAP.dp)) {
            row.options.forEachIndexed { index, (value, words) ->
                val kept = value == row.chosen
                OptionChip(stringResource(words), kept, onClick = { onPick(value) },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (kept) Modifier.focusRequester(entry) else Modifier)
                        .focusProperties {
                            canFocus = open
                            this.up = up ?: FocusRequester.Cancel
                            this.down = down ?: FocusRequester.Cancel
                            if (index == 0) left = FocusRequester.Cancel
                            if (index == row.options.lastIndex) right = FocusRequester.Cancel
                        }
                        .helps(help, keys),
                    onFocused = { if (it) onTry(value) })
            }
            repeat(COLUMNS - row.options.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * The sample: two lines of dialogue over a still frame (a bright sky over a dark sea, so both can be judged), drawn by the
 * player's own subtitles' layer ([SubtitleLayer]) at the size it has on a 1080p screen: the frame is the foot of that
 * screen, the layer the whole screen's, its lines where the player puts them.
 */
@Composable
private fun SubtitleSample(shown: SubtitleLook, modifier: Modifier) {
    val density = LocalDensity.current
    val words = stringResource(R.string.subtitle_look_sample)
    val scene = remember(density.density) {
        with(density) { stillFrame(SAMPLE_W.dp.roundToPx(), SAMPLE_H.dp.roundToPx()) }
    }
    val cues = remember(words) { listOf(Cue.Builder().setText(words).build()) }
    Box(modifier.size(SAMPLE_W.dp, SAMPLE_H.dp).clip(RoundedCornerShape(24.dp))) {
        Image(scene, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        AndroidView(factory = { SubtitleLayer(it) },
            modifier = Modifier.wrapContentSize(Alignment.BottomCenter, unbounded = true).requiredSize(1920.dp, 1080.dp),
            update = { layer ->
                layer.setLook(shown)
                layer.setCues(cues)
            })
    }
}

/** The sample's still frame: the sky bright down to the horizon, the low sun and its glint on a dark sea. */
private fun stillFrame(width: Int, height: Int): ImageBitmap {
    val scene = Look.SubtitleScene
    val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val w = width.toFloat()
    val h = height.toFloat()
    val horizon = h * .56f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    paint.shader = LinearGradient(0f, 0f, 0f, horizon, scene.skyTop.toArgb(), scene.skyLow.toArgb(), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, horizon, paint)
    paint.shader = LinearGradient(0f, horizon, 0f, h, scene.seaTop.toArgb(), scene.seaLow.toArgb(), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, horizon, w, h, paint)
    // The sun low over the water, a little right of the middle, under the lines' first words
    val sunX = w * .56f
    paint.shader = RadialGradient(sunX, horizon, h * .62f, intArrayOf(scene.sun.toArgb(), scene.glow.toArgb(), scene.clear.toArgb()),
        floatArrayOf(0f, .18f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, horizon, paint)
    // Its glint, a band of light on the sea
    paint.shader = LinearGradient(sunX - h * .5f, 0f, sunX + h * .5f, 0f,
        intArrayOf(scene.clear.toArgb(), scene.glint.toArgb(), scene.clear.toArgb()), null, Shader.TileMode.CLAMP)
    canvas.drawRect(sunX - h * .5f, horizon, sunX + h * .5f, h, paint)
    return bitmap.asImageBitmap()
}
