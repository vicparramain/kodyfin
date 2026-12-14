package com.vesper.tv.ui.look

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.R

/**
 * What a search's field shows of Vesper's own listening (ui/VoiceInput.kt's ear, read through as it changes): whether it
 * listens ([on]), the words heard so far, what it asks until they come ([prompt]; null for Te escucho), the voice's
 * [level] for its bars, and whether they stand [still] (a stand-in's voice, the PC shots').
 */
interface FieldVoice {
    val on: Boolean
    val words: String
    val prompt: String?
    val level: Float
    val still: Boolean
}

/**
 * The search's field and keys, in board pixels: seven keys of [KEY_W] to a row with their gaps ([WIDTH]), the field
 * [FIELD_GAP] over them, and from the field's top to the foot of the keys' last row, [HEIGHT].
 */
object SearchPad {
    const val KEY_W = 68
    const val KEY_H = 64
    const val KEY_GAP = 12
    const val WIDTH = 7 * KEY_W + 6 * KEY_GAP
    const val FIELD_H = 76
    const val FIELD_GAP = 28
    const val HEIGHT = FIELD_H + FIELD_GAP + 5 * KEY_H + 4 * KEY_GAP
}

private val LETTERS = listOf("abcdefg", "hijklmn", "ñopqrst", "uvwxyz")
private val DIGITS = listOf("1234567", "890-'.,", "!?&:()/", "¿¡+#%@")
private const val KEY_RADIUS = 18

/**
 * A search's field and its keys, Buscar's and Música's (Vesper Home's search, SearchSheet.java, made for the sofa: the
 * household's keys since Kodyfin, Netflix's). The field, a faint capsule in [GlassField]'s hairline: the magnifier (the
 * mic when the words were [spoken]), the words on one line with their end in view as they outgrow it, the caret in the
 * accent, the [hint] while nothing is typed; while Vesper listens ([voice]), the voice's bars, what it asks, then the
 * words as they come. Nothing in it takes the focus. Under it the keys, Vesper Home's glass chips: four rows of letters
 * (123 their signs), then Voz (Parar while listening), Espacio, Borrar (its sign alone) and Borrar todo, in view as a key
 * (the household, 13 December 2026: the field's × went unseen).
 *
 * Each key is named for [key]'s modifier ("key:row.column" the same on both pages, so the focus stays where it is as they
 * change; "key:switch", "fn:voice", "fn:space", "fn:erase", "fn:clear"): a screen puts its requesters and its keys there.
 */
@Composable
fun SearchPad(query: String, hint: String, voice: FieldVoice, onType: (String) -> Unit, onErase: () -> Unit, onClear: () -> Unit,
              onVoice: () -> Unit, modifier: Modifier = Modifier, spoken: Boolean = false, key: (String) -> Modifier = { Modifier }) {
    var digits by remember { mutableStateOf(false) }
    Column(modifier.width(SearchPad.WIDTH.dp)) {
        SearchField(query, hint, voice, spoken)
        Spacer(Modifier.height(SearchPad.FIELD_GAP.dp))
        Column(verticalArrangement = Arrangement.spacedBy(SearchPad.KEY_GAP.dp)) {
            val rows = if (digits) DIGITS else LETTERS
            rows.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(SearchPad.KEY_GAP.dp)) {
                    row.forEachIndexed { column, char ->
                        key(rowIndex, column) {
                            SearchKey(char.toString(), SearchPad.KEY_W, key("key:$rowIndex.$column")) { onType(char.toString()) }
                        }
                    }
                    if (rowIndex == rows.lastIndex) {
                        SearchKey(if (digits) stringResource(R.string.search_letters) else "123", SearchPad.KEY_W, key("key:switch"),
                            small = true) { digits = !digits }
                    }
                }
            }
            val wide = 2 * SearchPad.KEY_W + SearchPad.KEY_GAP
            Row(horizontalArrangement = Arrangement.spacedBy(SearchPad.KEY_GAP.dp)) {
                SearchKey(stringResource(if (voice.on) R.string.voice_stop else R.string.search_voice), wide, key("fn:voice"),
                    icon = Icons.mic, small = true, onClick = onVoice)
                // One space between words: none before the first, none twice
                SearchKey(stringResource(R.string.search_space), wide, key("fn:space"), small = true) {
                    if (query.isNotEmpty() && !query.endsWith(" ")) onType(" ")
                }
                SearchKey(stringResource(R.string.search_erase), SearchPad.KEY_W, key("fn:erase"), icon = Icons.erase, small = true,
                    words = false, onClick = onErase)
                SearchKey(stringResource(R.string.search_clear), wide, key("fn:clear"), small = true, onClick = onClear)
            }
        }
    }
}

/** The field's words: what is typed at 30; the hint and what Vesper asks as large as their room allows, down to 24. */
private val TYPED = manrope(30, 600, Look.Dark.text, line = 38)
private val FIELD_FIT = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 30.sp, stepSize = 2.sp)

@Composable
private fun SearchField(query: String, hint: String, voice: FieldVoice, spoken: Boolean) {
    val look = LocalLook.current
    Row(Modifier
        .size(SearchPad.WIDTH.dp, SearchPad.FIELD_H.dp)
        .drawBehind { fieldRest(size.height / 2) }
        .padding(start = 26.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        if (voice.on) VoiceBars(28.dp, look.accent, { voice.level }, still = voice.still)
        else Icon(if (spoken) Icons.mic else Icons.search, Look.Dark.body, 28.dp)
        Spacer(Modifier.width(16.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            when {
                voice.on && voice.words.isEmpty() -> BasicText(voice.prompt ?: stringResource(R.string.voice_listening),
                    style = TYPED.copy(color = Look.Dark.body), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = FIELD_FIT)
                voice.on -> BasicText(voice.words, style = TYPED, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                query.isEmpty() -> {
                    Caret(look)
                    Spacer(Modifier.width(6.dp))
                    BasicText(hint, style = TYPED.copy(color = Look.Dark.quiet), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = FIELD_FIT)
                }
                else -> {
                    BasicText(query, Modifier.weight(1f, fill = false), style = TYPED, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    Spacer(Modifier.width(3.dp))
                    Caret(look)
                }
            }
        }
    }
}

@Composable
private fun Caret(look: Look) {
    Spacer(Modifier.size(3.dp, 34.dp).background(look.accent))
}

/** A key's letter, and a word's ([Type.chip]): readable at rest, whole with the focus. */
private val LETTER = manrope(28, 600, Look.Dark.body)

/**
 * A key, one of Vesper Home's glass chips: a faint fill in a hairline; with the focus its focus glass (light at the top
 * fading into dark glass inside the bright ring), larger by no more than its gap allows, so it never covers the key beside
 * it (the user, 13 December 2026: Espacio, 10 % larger, covered the keys beside it). A letter at 28; [small], a word at 22
 * (Voz, Espacio, Borrar todo, 123), after its [icon] where it has one; without [words], the icon alone (Borrar's sign).
 */
@Composable
private fun SearchKey(label: String, width: Int, modifier: Modifier, icon: ImageVector? = null, small: Boolean = false,
                      words: Boolean = true, onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Row(modifier
        .size(width.dp, SearchPad.KEY_H.dp)
        .semantics { contentDescription = label }
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grow = 1f + Motion.zoom(minOf(Motion.ZOOM_CARD, 2f * (SearchPad.KEY_GAP - 2) / width)) * p
            scaleX = grow
            scaleY = grow
        }
        .drawBehind { focusGlass(look, KEY_RADIUS.dp.toPx(), p) },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(Look.Dark.body, Look.Dark.text, p)
        if (icon != null) {
            Icon(icon, ink, if (words) 26.dp else 30.dp)
            if (words) Spacer(Modifier.width(10.dp))
        }
        if (words) BasicText(label, style = (if (small) Type.chip else LETTER).copy(color = ink), maxLines = 1)
    }
}
