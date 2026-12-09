package com.vesper.tv.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.sonos.Eq
import com.vesper.tv.ui.label
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.soundbarNote

/**
 * Barra de sonido in Audio y subtítulos (docs/redesign: ReproductorAudio, under the audio tracks; Kodyfin's soundbar
 * group): its heading with the soundbar's icon and model, then Modo noche and Mejora de diálogos as the speaker has them,
 * each flipped with OK, the switch moving at once and the speaker following (sonos/Soundbar.kt). Shown while a Sonos
 * soundbar is known and answered as the panel opened, decided then, so rows never come or go under the focus; its values
 * are read again as the panel opens. Without one, nothing at all.
 */
@Composable
internal fun SoundbarGroup() {
    val context = LocalContext.current
    val soundbar = remember { VesperApp.of(context).soundbar }
    val state by soundbar.state.collectAsState()
    val shown = remember { soundbar.state.value.let { it.known && it.answers } }
    if (!shown) return
    LaunchedEffect(Unit) { soundbar.refresh() }
    // As PanelGroup's heading (30 px over it), with the board's icon before it
    Row(Modifier.padding(start = 22.dp, top = 30.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.soundbar, Look.Dark.meta, size = 20.dp)
        val head = if (state.model.isEmpty()) stringResource(R.string.player_soundbar)
            else stringResource(R.string.player_soundbar_model, state.model)
        BasicText(head.uppercase(), style = PlayerStyles.head, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Column(Modifier.fillMaxWidth()) {
        for (eq in Eq.entries) {
            SoundbarRow(stringResource(eq.label()), soundbarNote(eq, state), state.value(eq) == true) { soundbar.flip(eq) }
        }
    }
}

/** A switch's row (.rowx with its small line and .sw): its name and what it does, its switch at the right. */
@Composable
private fun SoundbarRow(name: String, note: String, on: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Row(Modifier
        .fillMaxWidth()
        .height(68.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift, 16.dp)
        .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = PlayerStyles.row.copy(color = lerp(Look.Dark.text, Look.Dark.ink, p)), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            BasicText(note, style = PlayerStyles.rowNote.copy(color = lerp(Look.Dark.meta, Look.Dark.inkNote, p)), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        PanelSwitch(on, p)
    }
}

/**
 * The switch over the player's dark panel (docs/redesign: .sw), as Oscuro's in Ajustes (MisServicios' Switch) in every
 * mode, the player staying dark: the accent when on, a faint track when off; in the focused row's light fill, the ink and
 * a grey. The knob slides in 200 ms.
 */
@Composable
private fun PanelSwitch(on: Boolean, lift: Float) {
    val accent = LocalLook.current.accentOnArt
    val slide by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "switch")
    val track = lerp(lerp(OFF, accent, slide), lerp(FOCUSED_OFF, Look.Dark.ink, slide), lift)
    Spacer(Modifier.size(52.dp, 30.dp).drawBehind {
        drawRoundRect(track, cornerRadius = CornerRadius(15.dp.toPx()))
        val knob = 11.dp.toPx()
        val center = Offset(4.dp.toPx() + knob + 22.dp.toPx() * slide, size.height / 2)
        drawCircle(Color(0x2E000000), radius = knob + 1.dp.toPx(), center = center + Offset(0f, 2.dp.toPx()))
        drawCircle(Color.White, radius = knob, center = center)
    })
}

private val OFF = Color(0x38FFFFFF)
private val FOCUSED_OFF = Color(0x597F7F7F)
