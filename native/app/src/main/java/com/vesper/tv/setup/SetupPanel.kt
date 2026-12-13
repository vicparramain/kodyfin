package com.vesper.tv.setup

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.ui.DialogChoice
import com.vesper.tv.ui.GlassDialog
import com.vesper.tv.ui.ValueSetting
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import kotlinx.coroutines.delay

/**
 * Ajustes › Configuración as Vesper Home's pane: the Jellyfin Vesper signs in to (its host alone) and whether each key is
 * saved (OpenSubtitles' with its account), at the rows' right; every row, and Volver a configurar last, asks first ([SetupAgainDialog]) and then opens the
 * first-run wizard again, which keeps what is saved until something new is. [onAgain] with the row that asked.
 */
@Composable
internal fun SetupPanel(first: FocusRequester, onAgain: (FocusRequester) -> Unit) {
    val context = LocalContext.current
    // Read again as the wizard leaves it (Back after a new sign-in keeps what it saved)
    val covered = LocalCovered.current
    val config = remember(covered) { ConfigStore.load(context) }
    val rows = remember { List(6) { FocusRequester() } }
    val saved = stringResource(R.string.setup_key_set)
    val missing = stringResource(R.string.setup_key_missing)
    val again = stringResource(R.string.setup_again_question)
    PaneList {
        PaneSection(stringResource(R.string.settings_setup_heading), first = true)
        ValueSetting(stringResource(R.string.setup_panel_jellyfin),
            config?.let { stringResource(R.string.setup_panel_connected, Addresses.hostOf(it.server)) }
                ?: stringResource(R.string.setup_panel_none), again, Modifier.focusRequester(first)) { onAgain(first) }
        ValueSetting(stringResource(R.string.setup_panel_tmdb), if (KeyKind.TMDB.of(config) != null) saved else missing, again,
            Modifier.focusRequester(rows[1])) { onAgain(rows[1]) }
        ValueSetting(stringResource(R.string.setup_panel_gemini), if (KeyKind.GEMINI.of(config) != null) saved else missing, again,
            Modifier.focusRequester(rows[2])) { onAgain(rows[2]) }
        ValueSetting(stringResource(R.string.setup_panel_trakt), if (KeyKind.TRAKT.of(config) != null) saved else missing, again,
            Modifier.focusRequester(rows[3])) { onAgain(rows[3]) }
        // OpenSubtitles' key, with its account beside it when the wizard has that too
        ValueSetting(stringResource(R.string.setup_panel_opensubtitles), when {
            KeyKind.OPENSUBTITLES.of(config) == null -> missing
            config?.openSubtitlesUser != null -> stringResource(R.string.setup_key_account)
            else -> saved
        }, again, Modifier.focusRequester(rows[4])) { onAgain(rows[4]) }
        ValueSetting(stringResource(R.string.setup_again), null, again, Modifier.focusRequester(rows[5]), chevron = true) {
            onAgain(rows[5])
        }
    }
}

/**
 * Volver a configurar's question, Cancelar focused (the wizard asks to sign in again only if the household wants to).
 * [onAgain] once its fade has gone, when the household said yes; [onClose] either way.
 */
@Composable
internal fun SetupAgainDialog(onAgain: () -> Unit, onClose: () -> Unit) {
    val picked = remember { booleanArrayOf(false) }
    GlassDialog(stringResource(R.string.setup_again),
        listOf(DialogChoice(stringResource(R.string.setup_cancel)), DialogChoice(stringResource(R.string.setup_again))),
        focusAt = 0,
        onPick = { index -> picked[0] = index == 1 },
        onClose = {
            onClose()
            if (picked[0]) onAgain()
        }, sub = stringResource(R.string.setup_again_question))
}

/**
 * Whether Vesper has a config: the daily rows wait for one (MainActivity), so on a first start they begin a moment
 * after the wizard saved it rather than at their next hourly look.
 */
object SetupGate {
    private const val LOOK_MS = 5_000L

    /** Returns once a config is saved, by the wizard or the computer. */
    suspend fun configured(context: Context) {
        while (ConfigStore.load(context) == null) delay(LOOK_MS)
    }
}
