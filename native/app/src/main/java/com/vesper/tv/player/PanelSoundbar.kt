package com.vesper.tv.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.sonos.Eq
import com.vesper.tv.ui.label
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Toggle
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.soundbarNote
import com.vesper.tv.ui.look.bumps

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
    // As PanelGroup's heading (28 px over it, Vesper Home's section in the accent), the soundbar's icon before it
    val accent = LocalLook.current.accentOnArt
    Row(Modifier.padding(start = VideoSheet.INSET.dp, top = 28.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.soundbar, accent, size = 24.dp)
        val head = if (state.model.isEmpty()) stringResource(R.string.player_soundbar)
            else stringResource(R.string.player_soundbar_model, state.model)
        Caps(head, EYEBROW, accent)
    }
    Column(Modifier.fillMaxWidth()) {
        for (eq in Eq.entries) {
            SoundbarRow(stringResource(eq.label()), soundbarNote(eq, state), state.value(eq) == true) { soundbar.flip(eq) }
        }
    }
}

/**
 * A switch's row, Vesper Home's (SettingsActivity.switchRow): its name and what it does, its switch at the right ([Toggle]);
 * focused, the light fill in its ring ([panelFocus]), the words staying light.
 */
@Composable
private fun SoundbarRow(name: String, note: String, on: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Row(Modifier
        .fillMaxWidth()
        .height(ROW_TALL.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = PlayerStyles.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(note, style = PlayerStyles.rowNote.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
        Toggle(on)
    }
}
