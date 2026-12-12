package com.vesper.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Presence
import com.vesper.tv.sonos.SoundbarHours
import com.vesper.tv.sonos.SoundbarState
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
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
 * Ajustes › Sonido as Vesper Home's pane (the household's Sonos soundbar, sonos/Soundbar.kt; Kodyfin's Modo noche
 * automático, which lived in its Reproducción): the soundbar and where Vesper stands with it, its two switches as the
 * speaker has them (once a speaker is known), and Por la noche, the automatic switches and the night's hours. Opening it
 * reads a known speaker's values again; a search starts only from the first row's OK (and the soundbar's keeper), never by
 * itself here. A flip the speaker did not take shows in the bar a moment, and in the switch's help.
 */
@Composable
fun SoundPanel(first: FocusRequester) {
    val context = LocalContext.current
    val bar = LocalSettingsBar.current
    val soundbar = remember { VesperApp.of(context).soundbar }
    val state by soundbar.state.collectAsState()
    LaunchedEffect(Unit) { soundbar.refresh() }

    val until = hour(SoundbarHours.UNTIL)
    val hoursOptions = SoundbarHours.CHOICES.map { it to stringResource(R.string.sound_hours_value, hour(it), until) }
    val autoNote = stringResource(R.string.sound_auto_note, hour(state.from), until)
    val refusal = state.refused?.let { stringResource(if (it.dryRun) R.string.sound_refused_dry else R.string.sound_refused) }
    LaunchedEffect(state.refused) { refusal?.let { bar.say(it) } }

    PaneList {
        PaneSection(stringResource(R.string.sound_bar), first = true)
        // The speaker: its model, and whether it answers; OK looks for it on the network
        ValueSetting(state.model.ifEmpty { stringResource(R.string.sound_speaker) }, presence(state),
            stringResource(R.string.section_sound_note), Modifier.focusRequester(first)) { soundbar.lookNow() }
        // Its switches, once one is known: they stay as it stops answering, so nothing goes from under the focus
        if (state.known) {
            for (eq in Eq.entries) {
                SwitchSetting(stringResource(eq.label()), state.value(eq) == true, soundbarNote(eq, state)) { soundbar.flip(eq) }
            }
        }
        PaneSection(stringResource(R.string.sound_at_night))
        SwitchSetting(stringResource(R.string.sound_night_auto), state.nightAuto, autoNote) {
            soundbar.setAuto(Eq.NIGHT, !state.nightAuto)
        }
        SwitchSetting(stringResource(R.string.sound_speech_auto), state.speechAuto, autoNote) {
            soundbar.setAuto(Eq.SPEECH, !state.speechAuto)
        }
        ChoiceSetting(stringResource(R.string.sound_hours), hoursOptions, state.from,
            helpOf(stringResource(R.string.sound_hours_sub), stringResource(R.string.sound_hours_note))) { soundbar.setFrom(it) }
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
