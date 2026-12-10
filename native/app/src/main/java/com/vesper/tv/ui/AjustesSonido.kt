package com.vesper.tv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Presence
import com.vesper.tv.sonos.SoundbarHours
import com.vesper.tv.sonos.SoundbarState
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import java.util.Locale

/** An hour as Ajustes writes it ("23:00", "07:00"), as Salvapantallas' night does. */
private fun hour(at: Int) = "%02d:00".format(Locale.ROOT, at)

/** A switch's name in Ajustes and the player. */
internal fun Eq.label() = if (this == Eq.NIGHT) R.string.sound_night else R.string.sound_speech

/** What a switch's row says under or beside it: what it does, or that the speaker did not take the last flip. */
@Composable
internal fun soundbarNote(eq: Eq, state: SoundbarState): String {
    val refused = state.refused?.takeIf { it.eq == eq }
    return when {
        refused?.dryRun == true -> stringResource(R.string.sound_refused_dry)
        refused != null -> stringResource(R.string.sound_refused)
        eq == Eq.NIGHT -> stringResource(R.string.sound_night_note)
        else -> stringResource(R.string.sound_speech_note)
    }
}

/**
 * Ajustes › Sonido (docs/redesign: Ajustes' Sonido; the household's Sonos soundbar, sonos/Soundbar.kt; Kodyfin's Modo noche
 * automático, which lived in its Reproducción): the soundbar and where Vesper stands with it, its two switches as the
 * speaker has them (once a speaker is known), and Por la noche, the automatic switches and the night's hours. Opening it
 * reads a known speaker's values again; a search starts only from the first row's OK (and the soundbar's keeper), never by
 * itself here. As Reproducción's: [first] takes the focus as the section is entered; Left from a row, and Back, go to
 * [section].
 */
@Composable
fun SoundPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit, onAsk: (Asking) -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val soundbar = remember { VesperApp.of(context).soundbar }
    val state by soundbar.state.collectAsState()
    LaunchedEffect(Unit) { soundbar.refresh() }

    fun edge(top: Boolean = false, bottom: Boolean = false) = Modifier.focusProperties {
        left = section
        if (top) up = FocusRequester.Cancel
        if (bottom) down = FocusRequester.Cancel
    }

    val until = hour(SoundbarHours.UNTIL)
    val hoursOptions = SoundbarHours.CHOICES.map { it to stringResource(R.string.sound_hours_value, hour(it), until) }
    val autoNote = stringResource(R.string.sound_auto_note, hour(state.from), until)

    // Under the section's note (two lines), as Salvapantallas' rows
    Column(Modifier
        .offset(640.dp, 226.dp)
        .width(1160.dp)
        .height(814.dp)
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup()
        .verticalScroll(rememberScrollState())
        .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(stringResource(R.string.sound_bar).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        // The speaker: its model, and whether it answers; OK looks for it on the network
        ValueRow(state.model.ifEmpty { stringResource(R.string.sound_speaker) }, presence(state),
            Modifier.focusRequester(first).then(edge(top = true))) { soundbar.lookNow() }
        // Its switches, once one is known: they stay as it stops answering, so nothing goes from under the focus
        if (state.known) {
            for (eq in Eq.entries) {
                SoundRow(stringResource(eq.label()), soundbarNote(eq, state), state.value(eq) == true, edge()) { soundbar.flip(eq) }
            }
        }
        BasicText(stringResource(R.string.sound_at_night).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp))
        SoundRow(stringResource(R.string.sound_night_auto), autoNote, state.nightAuto, edge()) {
            soundbar.setAuto(Eq.NIGHT, !state.nightAuto)
        }
        SoundRow(stringResource(R.string.sound_speech_auto), autoNote, state.speechAuto, edge()) {
            soundbar.setAuto(Eq.SPEECH, !state.speechAuto)
        }
        ChoiceRow(stringResource(R.string.sound_hours), stringResource(R.string.sound_hours_sub),
            stringResource(R.string.sound_hours_note), hoursOptions, state.from, edge(bottom = true), onAsk) { soundbar.setFrom(it) }
    }
}

/** Where Vesper stands with the speaker, at the first row's right. */
@Composable
private fun presence(state: SoundbarState): String = stringResource(when {
    state.looking -> R.string.sound_looking
    state.presence == Presence.FOUND -> if (state.answers) R.string.sound_found else R.string.sound_silent
    state.presence == Presence.NONE -> R.string.sound_none
    else -> R.string.sound_unknown
})

/** A row of glass with its name, a line of what it does beside it, and its switch (as Salvapantallas' scenes). */
@Composable
private fun SoundRow(label: String, note: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(64.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val radius = 20.dp.toPx()
            if (lift.value < .99f) glass(look, radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = styles.settingsRow.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(18.dp))
        BasicText(note, style = styles.settingsValue.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(18.dp))
        Switch(on, lift.value)
    }
}
