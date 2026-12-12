package com.vesper.tv.ui

import com.vesper.tv.ui.look.focusGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.player.AudioPref
import com.vesper.tv.player.IntroMode
import com.vesper.tv.player.NextCountdown
import com.vesper.tv.player.PlaySettings
import com.vesper.tv.player.RecapMode
import com.vesper.tv.player.SubtitleMode
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.focusLift

/**
 * A menu over the page (Aplicaciones' Mover and Quitar, Añadir app): its title, what it decides, the choices with the one
 * in use checked, a line of help. [pick] takes the index chosen; the focus goes back to [from]. A [chosen] of -1 is a menu:
 * nothing checked, the first choice focused.
 */
class Asking(val title: String, val sub: String, val note: String?, val options: List<String>, val chosen: Int,
             val pick: (Int) -> Unit, val from: FocusRequester)

/**
 * Ajustes › Reproducción as Vesper Home's pane: Idiomas (Audio, Subtítulos, Aspecto de los subtítulos, Recordar audio y
 * subtítulos por serie, and Traducir con IA si faltan with a Gemini key) and Saltos (Intro, Resumen, Siguiente episodio,
 * Saltar episodios de relleno, Al acabar una película, ¿Sigues ahí?), as Kodyfin's. A choice changes in its row with Left
 * and Right (or OK), what it decides in the bar; OK flips a switch; Aspecto de los subtítulos opens its page ([onLook], its
 * row [lookRow], read again for each [lookVersion]). The device keeps them ([PlaySettings]) and the player reads them as
 * each title starts. [first] takes the focus as the section is entered.
 */
@Composable
fun PlaybackPanel(first: FocusRequester, lookRow: FocusRequester, lookVersion: Int, onLook: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { PlaySettings(context) }
    val subtitleLook = remember(lookVersion) { settings.subtitleLook }
    val hasKey = remember { VesperApp.of(context).recaps.key() != null }
    var audio by remember { mutableStateOf(settings.audio) }
    var subtitles by remember { mutableStateOf(settings.subtitles) }
    var keepSeries by remember { mutableStateOf(settings.rememberSeries) }
    var ai by remember { mutableStateOf(settings.aiSubtitles) }
    var intro by remember { mutableStateOf(settings.intro) }
    var recap by remember { mutableStateOf(settings.recap) }
    var countdown by remember { mutableStateOf(settings.countdown) }
    var filmEnd by remember { mutableStateOf(settings.filmEnd) }
    var fillerSkip by remember { mutableStateOf(settings.fillerSkip) }
    var stillThere by remember { mutableStateOf(settings.stillThere) }

    val audioOptions = listOf(AudioPref.ORIGINAL to R.string.audio_original, AudioPref.SPANISH to R.string.audio_spanish,
        AudioPref.ENGLISH to R.string.audio_english, AudioPref.JAPANESE to R.string.audio_japanese)
        .map { (value, label) -> value to stringResource(label) }
    val subtitleOptions = listOf(SubtitleMode.RULE to R.string.subs_rule, SubtitleMode.FORCED to R.string.subs_forced,
        SubtitleMode.ALWAYS to R.string.subs_always, SubtitleMode.NONE to R.string.subs_none)
        .map { (value, label) -> value to stringResource(label) }
    val introOptions = listOf(IntroMode.BINGE to R.string.intro_binge, IntroMode.ASK to R.string.skip_ask,
        IntroMode.ALONE to R.string.skip_alone, IntroMode.QUIET to R.string.skip_quiet)
        .map { (value, label) -> value to stringResource(label) }
    val recapOptions = listOf(RecapMode.RECENT to R.string.recap_recent, RecapMode.ASK to R.string.skip_ask,
        RecapMode.ALONE to R.string.skip_alone, RecapMode.QUIET to R.string.skip_quiet)
        .map { (value, label) -> value to stringResource(label) }
    val countdownOptions = NextCountdown.entries.map { value ->
        value to if (value.seconds > 0) stringResource(R.string.next_in_seconds, value.seconds) else stringResource(R.string.next_none)
    }
    val filmEndOptions = listOf(true to stringResource(R.string.film_end_show), false to stringResource(R.string.film_end_hide))

    PaneList {
        PaneSection(stringResource(R.string.play_languages), first = true)
        ChoiceSetting(stringResource(R.string.play_audio), audioOptions, audio,
            helpOf(stringResource(R.string.play_audio_sub), stringResource(R.string.play_audio_note)), Modifier.focusRequester(first)) {
            audio = it
            settings.audio = it
        }
        ChoiceSetting(stringResource(R.string.play_subtitles), subtitleOptions, subtitles,
            helpOf(stringResource(R.string.play_subtitles_sub), stringResource(R.string.play_subtitles_note))) {
            subtitles = it
            settings.subtitles = it
        }
        ValueSetting(stringResource(R.string.play_subtitle_look), subtitleLookValue(subtitleLook),
            stringResource(R.string.subtitle_look_note), Modifier.focusRequester(lookRow), chevron = true, onClick = onLook)
        SwitchSetting(stringResource(R.string.play_remember), keepSeries, null) {
            keepSeries = !keepSeries
            settings.rememberSeries = keepSeries
        }
        if (hasKey) {
            SwitchSetting(stringResource(R.string.play_ai), ai, null) {
                ai = !ai
                settings.aiSubtitles = ai
            }
        }
        PaneSection(stringResource(R.string.play_skips))
        ChoiceSetting(stringResource(R.string.play_intro), introOptions, intro,
            helpOf(stringResource(R.string.play_intro_sub), stringResource(R.string.play_intro_note))) {
            intro = it
            settings.intro = it
        }
        ChoiceSetting(stringResource(R.string.play_recap), recapOptions, recap,
            helpOf(stringResource(R.string.play_recap_sub), stringResource(R.string.play_recap_note))) {
            recap = it
            settings.recap = it
        }
        ChoiceSetting(stringResource(R.string.player_next_episode), countdownOptions, countdown,
            helpOf(stringResource(R.string.play_next_sub), stringResource(R.string.play_next_note))) {
            countdown = it
            settings.countdown = it
        }
        SwitchSetting(stringResource(R.string.play_filler), fillerSkip, null) {
            fillerSkip = !fillerSkip
            settings.fillerSkip = fillerSkip
        }
        ChoiceSetting(stringResource(R.string.play_film_end), filmEndOptions, filmEnd,
            helpOf(stringResource(R.string.play_film_end_sub), stringResource(R.string.play_film_end_note))) {
            filmEnd = it
            settings.filmEnd = it
        }
        SwitchSetting(stringResource(R.string.player_still_there), stillThere, null) {
            stillThere = !stillThere
            settings.stillThere = stillThere
        }
    }
}

/**
 * The first-run wizard's row (setup/SetupScreen.kt: the Jellyfins found), in the look it has until its own screen is
 * redone: its name, and a value at its right that OK does not change.
 */
@Composable
internal fun ValueRow(label: String, value: String, modifier: Modifier, onClick: () -> Unit = {}) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    GlassRow(label, modifier, onClick = onClick) { lift ->
        BasicText(value, style = styles.settingsValue.copy(color = lerp(look.meta, look.body, lift)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The wizard's row of glass (docs/redesign: .srow glass): filled and 3 % larger with the focus. */
@Composable
private fun GlassRow(label: String, modifier: Modifier, onClick: () -> Unit, trailing: @Composable RowScope.(Float) -> Unit) {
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
            focusGlass(look, radius, lift.value)
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = styles.settingsRow.copy(color = look.text), maxLines = 1,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(18.dp))
        trailing(lift.value)
    }
}

/**
 * A menu over the page (docs/redesign: AjustesDetalle): the page dimmed, a pane of glass 760 wide, its title, what it
 * decides, the choices (the one in use checked and focused as it opens, else the first) and a line of help. Many choices
 * scroll. OK picks and closes; Back closes. It fades and grows in 240 ms, and fades out in 160 ([GlassDialog], which a
 * card's menu shares).
 */
@Composable
fun ChoiceDialog(asking: Asking, onClose: () -> Unit) {
    GlassDialog(asking.title, asking.options.mapIndexed { index, option -> DialogChoice(option, checked = index == asking.chosen) },
        focusAt = asking.chosen, onPick = asking.pick, onClose = onClose, sub = asking.sub, note = asking.note)
}
