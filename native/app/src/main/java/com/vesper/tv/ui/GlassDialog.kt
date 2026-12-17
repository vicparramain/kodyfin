package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.vesper.tv.Tuning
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
import com.vesper.tv.ui.look.pageFade
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.focusGlass
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.cinemaFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.ImageVector
import com.vesper.tv.ui.look.bumps

/** A choice's height (GlassMenu.optionRow: 12.5 dp words, 10 dp above and below), the gap between, and the most shown. */
private const val CHOICE_H = 70
private const val CHOICE_GAP = 14
private const val CHOICES_SHOWN = 7
/** An action's icon before its words, as an action pill's (look.md 5). */
private const val CHOICE_ICON = 28

/** The widest a choice's quiet word at its right runs (a city's region and country): its name keeps the rest. */
private const val HINT_MAX = 280

/**
 * A choice of [GlassDialog]: its words, checked while it is the one in use, and a quiet word at its right; [danger], what
 * cannot be undone, in red (GlassMenu's DANGER: Cancelar then comes first and takes the focus, look.md 8). An action
 * (a card's menu, Valorar) says what it does with an [icon] before its words, as the page's buttons do (look.md 5).
 */
internal class DialogChoice(val label: String, val checked: Boolean = false, val hint: String? = null, val danger: Boolean = false,
                            val icon: ImageVector? = null)

/**
 * The glass dialog, Vesper Home's menu (GlassMenu): the page darkened behind it, a dark glass card in the middle of the
 * screen, 680 wide (820 when it says more: [sub], [body]), its title, what it decides ([sub]), the choices ([focusAt]
 * focused as it opens) and a line of help ([note]); a line in capitals over the title ([eyebrow]) says what a card's menu
 * is about. More than [CHOICES_SHOWN] choices scroll. OK picks ([onPick]) and closes; Back closes. It comes and goes as
 * every dialog ([DialogShow]): the darkening and the card fade in as the card grows from [Motion.SHEET_FROM], and fade out.
 * Ajustes' choices ([ChoiceDialog]) and a card's menu ([CardMenuHost]) are this one. [body] goes between what it decides
 * and its choices (Conectar Trakt's code), and [closing] closes it as Back does, from outside (Trakt connected).
 *
 * OK held on a card opens its menu: the key's repeats and its release come here after it, and a choice took
 * a repeat for a press of its own and clicked as the key was let go. So OK counts only from a press that
 * starts while the dialog shows ([fresh]).
 */
@Composable
internal fun GlassDialog(title: String, choices: List<DialogChoice>, focusAt: Int, onPick: (Int) -> Unit, onClose: () -> Unit,
                         eyebrow: String? = null, sub: String? = null, note: String? = null, closing: Boolean = false,
                         body: (@Composable () -> Unit)? = null) {
    val first = remember { FocusRequester() }
    val show = rememberDialogShow()
    var armed by remember { mutableStateOf(false) }
    fun leave() = show.leave(onClose)
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(closing) { if (closing) leave() }
    Box(Modifier
        .fillMaxSize()
        .dialogScrim(show)
        .onPreviewKeyEvent { event ->
            if (!armed && isOk(event)) {
                if (fresh(event)) armed = true else return@onPreviewKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent show.leaving
            when {
                show.leaving -> true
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
            .align(Alignment.Center)
            .dialogCard(show, wide = sub != null || body != null)) {
            DialogHead(title, eyebrow, sub)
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
                        if (!show.leaving) {
                            onPick(index)
                            leave()
                        }
                    }
                }
            }
            note?.let { DialogNote(it, Modifier.padding(top = 22.dp)) }
        }
    }
}

/**
 * How a dialog comes and goes (look.md 9: a sheet opening): [shown] runs from 0 to 1 as it opens, the darkening and the
 * card fading in as the card grows from [Motion.SHEET_FROM] ([dialogScrim], [dialogCard]; no growth with Menos
 * animaciones), and back to 0 as it closes ([leave]), in Motion's fade. While it goes it takes no key ([leaving]).
 */
@Stable
internal class DialogShow(private val scope: CoroutineScope) {
    val shown = Animatable(0f)
    var leaving by mutableStateOf(false)
        private set

    /** The dialog fades out, then [onGone]: once, however often it is asked. */
    fun leave(onGone: () -> Unit) {
        if (leaving) return
        leaving = true
        scope.launch {
            shown.animateTo(0f, Motion.fade())
            onGone()
        }
    }
}

/** A dialog's [DialogShow], fading in as it is first composed. */
@Composable
internal fun rememberDialogShow(): DialogShow {
    val scope = rememberCoroutineScope()
    val show = remember { DialogShow(scope) }
    LaunchedEffect(show) { show.shown.animateTo(1f, Motion.fade()) }
    return show
}

/**
 * The page under a dialog, darkened (GlassMenu's scrim), the dialog's card with it, as [show] has it: the fade on their own
 * draws, never a full-screen buffer ([pageFade]).
 */
internal fun Modifier.dialogScrim(show: DialogShow): Modifier = graphicsLayer {
    alpha = show.shown.value
    compositingStrategy = pageFade
}.background(MenuDim)

/** A dialog's card (GlassMenu's): [wide] when it says more, growing from [Motion.SHEET_FROM] as [show] comes. */
internal fun Modifier.dialogCard(show: DialogShow, wide: Boolean): Modifier = width(if (wide) 820.dp else 680.dp)
    .graphicsLayer {
        val grow = 1f - Motion.zoom(1f - Motion.SHEET_FROM) * (1f - show.shown.value)
        scaleX = grow
        scaleY = grow
        // Growing or going, the card is a layer of its own, drawn once at its size and grown as a whole: drawn live, its
        // words were drawn again at each frame's size, as Ajustes' sheet's were (the TV, 14 December 2026)
        if (grow < 1f && Tuning.on("sheetlayer")) compositingStrategy = CompositingStrategy.Offscreen
    }
    .menuCard()
    .padding(horizontal = 44.dp, vertical = 36.dp)

/**
 * A dialog's head (GlassMenu's): what it is about in quiet capitals ([eyebrow]), its title, and what it decides ([sub]),
 * then the room before what follows; in the dialog's column.
 */
@Composable
internal fun DialogHead(title: String, eyebrow: String? = null, sub: String? = null) {
    eyebrow?.let { Caps(it, 20, Look.Dark.meta, Modifier.padding(bottom = 10.dp)) }
    BasicText(title, style = Type.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (sub != null) BasicText(sub, Modifier.padding(top = 12.dp, bottom = 28.dp), style = Type.plot)
    else Spacer(Modifier.height(24.dp))
}

/** A dialog's quiet line of help, or how a search goes. */
@Composable
internal fun DialogNote(text: String, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) {
    BasicText(text, modifier, style = Type.note, maxLines = lines, overflow = TextOverflow.Ellipsis)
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
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val s = 1f + Motion.zoom(Motion.ZOOM_ROW) * lift.value
            scaleX = s
            scaleY = s
        }
        .drawBehind {
            val radius = 24.dp.toPx()
            if (choice.danger) {
                rimmed(DANGER_FILL, radius, DANGER_RIM, 1.6.dp.toPx(), 1f - lift.value)
                cinemaGlass(radius, lift.value)
            } else focusGlass(look, radius, lift.value)
        }
        .padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = if (choice.danger) DANGER else lerp(Look.Dark.body, Look.Dark.text, lift.value)
        choice.icon?.let { icon ->
            Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(ink),
                modifier = Modifier.padding(end = 20.dp).size(CHOICE_ICON.dp))
        }
        BasicText(choice.label, style = manrope(25, if (choice.danger) 700 else 600, ink), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        choice.hint?.let {
            Spacer(Modifier.width(18.dp))
            BasicText(it, Modifier.widthIn(max = HINT_MAX.dp), style = Type.cardLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (choice.checked) {
            Spacer(Modifier.width(18.dp))
            Image(rememberVectorPainter(Icons.check), contentDescription = null,
                colorFilter = ColorFilter.tint(lerp(look.accent, Look.Dark.text, lift.value)), modifier = Modifier.size(24.dp))
        }
    }
}

/** GlassMenu's red: a choice that cannot be undone, its tint and its hairline at rest. */
private val DANGER = Color(0xFFFF7A72)
private val DANGER_FILL = Color(0x1AFF5A5A)
private val DANGER_RIM = Color(0x59FF6B6B)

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
