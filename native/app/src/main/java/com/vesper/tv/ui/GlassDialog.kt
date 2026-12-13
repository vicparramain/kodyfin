package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.drawWithCache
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
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.focusGlass
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.cinemaFocus
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

/** A choice's height (GlassMenu.optionRow: 12.5 dp words, 10 dp above and below), the gap between, and the most shown. */
private const val CHOICE_H = 70
private const val CHOICE_GAP = 14
private const val CHOICES_SHOWN = 7

/** The widest a choice's quiet word at its right runs (a city's region and country): its name keeps the rest. */
private const val HINT_MAX = 280

/**
 * A choice of [GlassDialog]: its words, checked while it is the one in use, and a quiet word at its right; [danger], what
 * cannot be undone, in red (GlassMenu's DANGER: Cancelar then comes first and takes the focus, look.md 8).
 */
internal class DialogChoice(val label: String, val checked: Boolean = false, val hint: String? = null, val danger: Boolean = false)

/**
 * The glass dialog, Vesper Home's menu (GlassMenu): the page darkened behind it, a dark glass card in the middle of the
 * screen, 680 wide (820 when it says more: [sub], [body]), its title, what it decides ([sub]), the choices ([focusAt]
 * focused as it opens) and a line of help ([note]); a line in capitals over the title ([eyebrow]) says what a card's menu
 * is about. More than [CHOICES_SHOWN] choices scroll. OK picks ([onPick]) and closes; Back closes. The darkening fades in
 * over 160 ms as the card grows from 94 %, 190 ms, decelerating; it all fades out in 130. Ajustes' choices
 * ([ChoiceDialog]) and a card's menu ([CardMenuHost]) are this one. [body] goes between what it decides and its choices
 * (Conectar Trakt's code), and [closing] closes it as Back does, from outside (Trakt connected).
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
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            appear.animateTo(0f, tween(130))
            onClose()
        }
    }
    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(190, easing = MenuEasing)) }
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(closing) { if (closing) leave() }
    Box(Modifier
        .fillMaxSize()
        .graphicsLayer { alpha = (appear.value * 190f / 160f).coerceAtMost(1f) }
        .background(MenuDim)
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
        val wide = sub != null || body != null
        Column(Modifier
            .align(Alignment.Center)
            .width(if (wide) 820.dp else 680.dp)
            .graphicsLayer {
                val grow = 1f - Motion.zoom(.06f) * (1f - appear.value)
                scaleX = grow
                scaleY = grow
            }
            .menuCard()
            .padding(horizontal = 44.dp, vertical = 36.dp)) {
            eyebrow?.let {
                Caps(it, 20, Cinema.text.copy(alpha = .62f), Modifier.padding(bottom = 10.dp))
            }
            BasicText(title, style = manrope(29, 700, Cinema.text, line = 38), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) {
                BasicText(sub, style = manrope(23, 400, Cinema.text.copy(alpha = .76f), line = 33),
                    modifier = Modifier.padding(top = 12.dp, bottom = 28.dp))
            } else {
                Spacer(Modifier.height(24.dp))
            }
            body?.let {
                Box(Modifier.padding(bottom = 28.dp)) { it() }
            }
            val focused = focusAt.coerceIn(0, (choices.size - 1).coerceAtLeast(0))
            // Añadir app may list many: the focused choice scrolls into view, the box 360 dp high as Vesper Home's
            val scrolls = choices.size > CHOICES_SHOWN
            Column(verticalArrangement = Arrangement.spacedBy(CHOICE_GAP.dp),
                modifier = if (scrolls) {
                    Modifier.heightIn(max = 720.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)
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
                BasicText(it, style = manrope(21, 500, Cinema.text.copy(alpha = .62f), line = 29), modifier = Modifier.padding(top = 22.dp))
            }
        }
    }
}

/** OK, as the remote and a keyboard send it. */
private fun isOk(event: KeyEvent) = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter

/** A press that began now: not a held key's repeat, nor a release. */
private fun fresh(event: KeyEvent) = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0

/**
 * A choice of the dialog (GlassMenu.optionRow): a faint fill inside a hairline, its words a little dimmed; focused, light
 * at the top fading into dark glass inside the bright ring ([focusGlass]), the words full, 2.5 % larger over 160 ms. The
 * one in use is checked in the accent; a quiet word at its right says more ("◀ ▶ en la fila"). A [DialogChoice.danger]
 * one is red: its words, a red tint and a red hairline at rest, its words red with the focus too.
 */
@Composable
internal fun ChoiceRow(choice: DialogChoice, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = cinemaFocus(focused)
    Row(modifier
        .fillMaxWidth()
        .height(CHOICE_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.025f) * p
            scaleY = 1f + Motion.zoom(.025f) * p
        }
        .drawBehind {
            val radius = 24.dp.toPx()
            if (choice.danger) {
                rimmed(DANGER_FILL, radius, DANGER_RIM, 1.6.dp.toPx(), 1f - lift.value)
                cinemaGlass(radius, lift.value)
            } else focusGlass(look, radius, lift.value)
        }
        .padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = if (choice.danger) DANGER else lerp(Cinema.text.copy(alpha = .86f), Cinema.text, lift.value)
        BasicText(choice.label, style = manrope(25, if (choice.danger) 700 else 600, ink), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        choice.hint?.let {
            Spacer(Modifier.width(18.dp))
            BasicText(it, Modifier.widthIn(max = HINT_MAX.dp), style = manrope(21, 500, Cinema.text.copy(alpha = .62f)), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (choice.checked) {
            Spacer(Modifier.width(18.dp))
            Image(rememberVectorPainter(Icons.check), contentDescription = null,
                colorFilter = ColorFilter.tint(lerp(look.accent, Cinema.text, lift.value)), modifier = Modifier.size(24.dp))
        }
    }
}

/** GlassMenu's red: a choice that cannot be undone, its tint and its hairline at rest. */
private val DANGER = Color(0xFFFF7A72)
private val DANGER_FILL = Color(0x1AFF5A5A)
private val DANGER_RIM = Color(0x59FF6B6B)

/** Android's DecelerateInterpolator(1.6): the card's growth as it opens (the dialogs', Ajustes' city's). */
internal val MenuEasing = androidx.compose.animation.core.Easing { 1f - Math.pow((1f - it).toDouble(), 3.2).toFloat() }

/** The page under a menu, darkened (GlassMenu's scrim). */
internal val MenuDim = Color(0xD605070C)

/**
 * GlassMenu's card: dark glass a shade lighter at its top left, inside a light hairline, 40 round (the dialogs', Ajustes'
 * city's); its gradient made once for its size.
 */
internal fun Modifier.menuCard(): Modifier = drawWithCache {
    val radius = 40.dp.toPx()
    val ground = Brush.linearGradient(MENU_CARD, start = Offset.Zero, end = Offset(size.width, size.height))
    onDrawBehind {
        drawRoundRect(ground, cornerRadius = CornerRadius(radius))
        innerRing(Color(0x45FFFFFF), radius, 2.dp.toPx())
    }
}

private val MENU_CARD = listOf(Color(0xF8161B28), Color(0xF80C0F18))
