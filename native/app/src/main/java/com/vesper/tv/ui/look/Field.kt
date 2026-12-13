package com.vesper.tv.ui.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * A field to type in with the TV's keyboard (OK brings it up; Up and Down leave it, as Compose's text fields take the
 * remote): Vesper Home's input box made for the sofa, the search's field ([SearchPad]) in a row's corners. At rest a faint
 * fill in a light hairline ([fieldRest]), the [words] at 30 and the [hint] in the quiet tone while it is empty, the caret in
 * the accent; focused, the focus glass (light at the top into dark glass) inside its bright 3 px ring, larger as a row is
 * ([Motion.ZOOM_ROW]). [field] goes on the text field itself (its FocusRequester, its focus properties); [password] hides
 * what is typed; [onFocused] hears the focus come and go.
 */
@Composable
fun GlassField(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, field: Modifier = Modifier,
               height: Int = 76, words: Int = 30, password: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default,
               actions: KeyboardActions = KeyboardActions.Default, longest: Int = 512, onFocused: (Boolean) -> Unit = {}) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    val style = remember(words) { manrope(words, 600, Look.Dark.text) }
    // What is typed, with its caret and the keyboard's composing. The caret starts after the words, and goes there again
    // when they change from outside (the phone's address): a plain String field starts it before the first letter, where
    // the keyboard's delete has nothing to take.
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    SideEffect { if (shown != typed) typed = shown }
    Box(modifier
        .fillMaxWidth()
        .height(height.dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Motion.ZOOM_ROW) * p.value; scaleX = s; scaleY = s }
        .drawBehind {
            val r = FIELD_RADIUS.dp.toPx()
            fieldRest(r, 1f - p.value)
            cinemaGlass(r, p.value)
        }
        .padding(horizontal = 26.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) {
            BasicText(hint, style = style.copy(color = Look.Dark.quiet), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicTextField(value = shown, onValueChange = {
                val next = if (it.text.length > longest) it.copy(text = it.text.take(longest)) else it
                typed = next
                if (next.text != value) onValue(next.text)
            }, singleLine = true, textStyle = style,
            cursorBrush = SolidColor(look.accent),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = keyboard, keyboardActions = actions,
            modifier = field
                .fillMaxWidth()
                .onFocusChanged {
                    focused = it.isFocused
                    onFocused(it.isFocused)
                })
    }
}

/** The field's corners (a dialog's rows', GlassMenu's). */
private const val FIELD_RADIUS = 24

/** A field at rest, [GlassField]'s and the search's ([SearchPad]): a faint fill in a light hairline, at [alpha]. */
internal fun DrawScope.fieldRest(radius: Float, alpha: Float = 1f) {
    rimmed(FIELD_FILL, radius, FIELD_RIM, 1.8.dp.toPx(), alpha)
}

private val FIELD_FILL = Color(0x18FFFFFF)
private val FIELD_RIM = Color(0x3DFFFFFF)
