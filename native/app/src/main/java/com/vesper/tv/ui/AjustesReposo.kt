package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.dream.RestTimes
import com.vesper.tv.dream.TvRest
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.OptionChip
import com.vesper.tv.ui.look.PaneGrid
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.SettingCard
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope

/** The chips of a time to a line: Apagar la tele tras's six (Atenuar tras's five leave the last place empty). */
private const val COLUMNS = 6

/**
 * Ajustes › Reposo, in Esta tele: when the screen dims and when the TV turns off after a while without a key (the
 * household, 13 December 2026: «me gustaría poder gestionar cuándo se apaga la tele después de inactividad»), each time a
 * grid of chips under its heading as Vesper Home's panes hold a setting's choices, the TV's own value at the heading's
 * right and on its chip:
 * - Salvapantallas: Inicio en reposo, whose Ver ahora shows it over Ajustes as the TV will ([onReposo], with the row);
 * - Atenuar tras: 5, 10, 15 or 30 minutes, or Nunca (dream/Rest.kt: Settings.System's screen_off_timeout);
 * - Apagar la tele tras: 15 or 30 minutes, 1, 2 or 4 hours, or Nunca (Settings.Secure's sleep_timeout, through the music's
 *   hold: chosen while music plays, it is the value the hold puts back);
 * - a card of what else decides it: music keeps the TV on, Android asks after hours without a key (attentive_timeout),
 *   and times under which the TV turns off before it dims.
 * The values are read from the TV as the pane opens and again after each choice; OK on a chip writes it and the bar says
 * so. Without WRITE_SECURE_SETTINGS (a TV the computer never paired) the chips show the TV's values and the bar says why OK
 * changes nothing. Up and Down go from the row to a line's chosen chip and back, as Aspecto de los subtítulos' lines.
 */
@Composable
internal fun RestPanel(first: FocusRequester, onReposo: (FocusRequester) -> Unit) {
    val context = LocalContext.current
    val bar = LocalSettingsBar.current
    var state by remember { mutableStateOf(TvRest.read(context)) }
    val may = remember { TvRest.mayWrite(context) }
    val reposoRow = remember { FocusRequester() }
    val dimEntry = remember { FocusRequester() }
    val offEntry = remember { FocusRequester() }
    val hint = stringResource(R.string.settings_hint_row)
    val dim = state.dim
    val off = state.off
    val asks = RestTimes.asksAt(state)

    /** OK on a chip: the TV's setting written (nothing where it is the TV's already), and the bar says what it does now. */
    fun pick(choice: Long, now: Long?, write: (Context, Long) -> Boolean, said: String) {
        when {
            choice == now -> bar.say(said)
            !may -> bar.say(context.getString(R.string.rest_refused), long = true)
            write(context, choice) -> {
                state = TvRest.read(context)
                bar.say(said)
            }
            else -> bar.say(context.getString(R.string.rest_failed), long = true)
        }
    }

    PaneList {
        // Inicio en reposo, the screensaver: Ver ahora
        PaneSection(stringResource(R.string.home_screensaver), first = true)
        ValueSetting(stringResource(R.string.home_screensaver_row), stringResource(R.string.home_screensaver_now),
            stringResource(R.string.home_screensaver_note), Modifier
                .focusRequester(reposoRow)
                .focusRequester(first)
                .focusProperties { down = dimEntry }) {
            onReposo(reposoRow)
        }
        // Atenuar tras: when the screensaver starts
        val dimHelp = stringResource(R.string.rest_dim_note)
        val dimAt = RestTimes.DIM.indexOf(dim).coerceAtLeast(0)
        PaneSection(stringResource(R.string.rest_dim), restWords(context, dim).ifEmpty { null }, grid = true)
        PaneGrid(RestTimes.DIM, COLUMNS) { index, choice ->
            // What the bar says, put together only as OK asks for it
            fun said() = if (choice > 0) context.getString(R.string.rest_said_dim, restWords(context, choice))
                else context.getString(R.string.rest_said_dim_never)
            OptionChip(restWords(context, choice), choice == dim, onClick = { pick(choice, dim, TvRest::chooseDim, said()) },
                modifier = Modifier
                    .weight(1f)
                    .then(if (index == dimAt) Modifier.focusRequester(dimEntry) else Modifier)
                    .focusProperties {
                        up = reposoRow
                        down = offEntry
                    }
                    .helps(dimHelp, hint))
        }
        // Apagar la tele tras: when the TV sleeps
        val offHelp = stringResource(R.string.rest_off_note)
        val offAt = RestTimes.OFF.indexOf(off).coerceAtLeast(0)
        PaneSection(stringResource(R.string.rest_off), restWords(context, off).ifEmpty { null }, grid = true)
        PaneGrid(RestTimes.OFF, COLUMNS) { index, choice ->
            fun said() = when {
                choice > 0 -> context.getString(R.string.rest_said_off, restWords(context, choice))
                asks != null -> context.getString(R.string.rest_said_off_never_asks, restWords(context, asks))
                else -> context.getString(R.string.rest_said_off_never)
            }
            OptionChip(restWords(context, choice), choice == off, onClick = { pick(choice, off, TvRest::chooseOff, said()) },
                modifier = Modifier
                    .weight(1f)
                    .then(if (index == offAt) Modifier.focusRequester(offEntry) else Modifier)
                    .focusProperties {
                        up = dimEntry
                        down = FocusRequester.Cancel
                    }
                    .helps(offHelp, hint))
        }
        // What else decides it, said where it applies
        val lines = listOfNotNull(
            stringResource(R.string.rest_card_cannot).takeIf { !may },
            stringResource(R.string.rest_card_first).takeIf { RestTimes.sleepsFirst(dim, off) },
            stringResource(R.string.rest_card_music),
            asks?.let { stringResource(R.string.rest_card_asks, restWords(context, it)) },
        )
        PaneSection(stringResource(R.string.rest_card_title), grid = true)
        SettingCard {
            BasicText(lines.joinToString("\n"), Modifier.weight(1f), style = manrope(21, 400, Look.Dark.body, line = 31))
        }
    }
}

/** A time's words: "15 min", "1 h", "1 h 30 min", "Nunca"; none where unknown. */
internal fun restWords(context: Context, ms: Long?): String {
    if (ms == null) return ""
    if (ms <= 0) return context.getString(R.string.rest_never)
    val (hours, minutes, seconds) = RestTimes.parts(ms)
    return when {
        hours > 0 && minutes > 0 -> context.getString(R.string.rest_hours_minutes, hours.toInt(), minutes.toInt())
        hours > 0 -> context.getString(R.string.rest_hours, hours.toInt())
        minutes > 0 -> context.getString(R.string.rest_minutes, minutes.toInt())
        else -> context.getString(R.string.rest_seconds, seconds.toInt())
    }
}
