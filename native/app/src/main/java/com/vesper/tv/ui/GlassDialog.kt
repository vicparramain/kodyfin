package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

/** A choice's height, and how many show before the choices scroll. */
private const val CHOICE_H = 64
private const val CHOICES_SHOWN = 9

/** A choice of [GlassDialog]: its words, checked while it is the one in use, and a quiet word at its right. */
internal class DialogChoice(val label: String, val checked: Boolean = false, val hint: String? = null)

/**
 * The glass dialog (docs/redesign: AjustesDetalle): the page dimmed, a pane of glass 760 wide, a line in
 * capitals over its title ([eyebrow]), what it decides ([sub]), the choices ([focusAt] focused as it opens) and a
 * line of help ([note]). More than [CHOICES_SHOWN] choices scroll. OK picks ([onPick]) and closes; Back closes. It
 * fades and grows in 240 ms, and fades out in 160. Ajustes' choices ([ChoiceDialog]) and a card's menu
 * ([CardMenuHost]) are this one. [body] goes between what it decides and its choices (Conectar Trakt's code), and
 * [closing] closes it as Back does, from outside (Trakt connected).
 *
 * OK held on a card opens its menu: the key's repeats and its release come here after it, and a choice took
 * a repeat for a press of its own and clicked as the key was let go. So OK counts only from a press that
 * starts while the dialog shows ([fresh]).
 */
@Composable
internal fun GlassDialog(title: String, choices: List<DialogChoice>, focusAt: Int, onPick: (Int) -> Unit, onClose: () -> Unit,
                         eyebrow: String? = null, sub: String? = null, note: String? = null, closing: Boolean = false,
                         body: (@Composable () -> Unit)? = null) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            appear.animateTo(0f, tween(160))
            onClose()
        }
    }
    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(closing) { if (closing) leave() }
    Box(Modifier
        .fillMaxSize()
        .graphicsLayer { alpha = appear.value }
        .background(look.ground.copy(alpha = .52f))
        .onPreviewKeyEvent { event ->
            if (!armed && isOk(event)) {
                if (fresh(event)) armed = true else return@onPreviewKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent leaving
            when {
                leaving -> true
                event.key == Key.Back -> {
                    leave()
                    true
                }
                event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> true
                else -> false
            }
        }
        .focusGroup()) {
        Column(Modifier
            .align(Alignment.CenterStart)
            .offset(x = 600.dp)
            .width(760.dp)
            .graphicsLayer {
                val grow = 1f - Motion.zoom(.04f) * (1f - appear.value)
                scaleX = grow
                scaleY = grow
            }
            // The page's ground under the glass: over Aplicaciones' banners the bare glass let them read
            // through its choices (the TV, 8 December 2026)
            .drawBehind {
                drawRoundRect(look.ground, cornerRadius = CornerRadius(34.dp.toPx()))
                glass(look, 34.dp.toPx())
            }
            .padding(start = 36.dp, end = 36.dp, top = 40.dp, bottom = 34.dp)) {
            eyebrow?.let {
                BasicText(it, style = styles.eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
            }
            BasicText(title, style = styles.dialogTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp))
            if (sub != null) {
                BasicText(sub, style = styles.dialogSub, modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 22.dp))
            } else {
                Spacer(Modifier.height(26.dp))
            }
            body?.let {
                Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 26.dp)) { it() }
            }
            val focused = focusAt.coerceIn(0, (choices.size - 1).coerceAtLeast(0))
            // Añadir app may list many: the focused choice scrolls into view (2 dp kept for its 3 % lift)
            val scrolls = choices.size > CHOICES_SHOWN
            Column(verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (scrolls) {
                    Modifier.heightIn(max = (CHOICES_SHOWN * (CHOICE_H + 8) - 8 + 4).dp).verticalScroll(rememberScrollState())
                        .padding(vertical = 2.dp)
                } else Modifier) {
                choices.forEachIndexed { index, choice ->
                    ChoiceRow(choice,
                        modifier = (if (index == focused) Modifier.focusRequester(first) else Modifier).focusProperties {
                            if (index == 0) up = FocusRequester.Cancel
                            if (index == choices.lastIndex) down = FocusRequester.Cancel
                        }) {
                        if (!leaving) {
                            onPick(index)
                            leave()
                        }
                    }
                }
            }
            note?.let {
                BasicText(it, style = styles.sheetNote, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp))
            }
        }
    }
}

/** OK, as the remote and a keyboard send it. */
private fun isOk(event: KeyEvent) = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter

/** A press that began now: not a held key's repeat, nor a release. */
private fun fresh(event: KeyEvent) = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0

/**
 * A choice of the dialog (docs/redesign: .srow): filled and 3 % larger with the focus, the one in use
 * checked, a quiet word at its right where it says more ("◀ ▶ en la fila").
 */
@Composable
internal fun ChoiceRow(choice: DialogChoice, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(CHOICE_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(20.dp.toPx()))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = lerp(look.text, look.ink, lift.value)
        BasicText(choice.label, style = styles.settingsRow.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        choice.hint?.let {
            Spacer(Modifier.width(18.dp))
            BasicText(it, style = styles.settingsValue.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)),
                maxLines = 1)
        }
        if (choice.checked) {
            Spacer(Modifier.width(18.dp))
            Image(rememberVectorPainter(Icons.check), contentDescription = null,
                colorFilter = ColorFilter.tint(lerp(look.accent, look.ink, lift.value)), modifier = Modifier.size(24.dp))
        }
    }
}
