package com.vesper.tv.setup

import android.content.Context
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.ui.DialogChoice
import com.vesper.tv.ui.GlassDialog
import com.vesper.tv.ui.ValueRow
import com.vesper.tv.ui.look.LocalCovered
import kotlinx.coroutines.delay

/**
 * Ajustes › Configuración: the Jellyfin Vesper signs in to (its host alone) and whether each key is saved; every row,
 * and Volver a configurar last, asks first ([SetupAgainDialog]) and then opens the first-run wizard again, which keeps
 * what is saved until something new is. [onAgain] with the row that asked.
 */
@Composable
internal fun SetupPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit,
                        onAgain: (FocusRequester) -> Unit) {
    val context = LocalContext.current
    // Read again as the wizard leaves it (Back after a new sign-in keeps what it saved)
    val covered = LocalCovered.current
    val config = remember(covered) { ConfigStore.load(context) }
    val rows = remember { List(5) { FocusRequester() } }
    Column(Modifier
        .offset(640.dp, 228.dp)
        .width(1160.dp)
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fun Modifier.place(index: Int) = this.focusRequester(if (index == 0) first else rows[index]).focusProperties {
            left = section
            if (index == 0) up = FocusRequester.Cancel
            if (index == rows.lastIndex) down = FocusRequester.Cancel
        }
        val saved = stringResource(R.string.setup_key_set)
        val missing = stringResource(R.string.setup_key_missing)
        ValueRow(stringResource(R.string.setup_panel_jellyfin),
            config?.let { stringResource(R.string.setup_panel_connected, Addresses.hostOf(it.server)) }
                ?: stringResource(R.string.setup_panel_none), Modifier.place(0)) { onAgain(first) }
        ValueRow(stringResource(R.string.setup_panel_tmdb), if (KeyKind.TMDB.of(config) != null) saved else missing,
            Modifier.place(1)) { onAgain(rows[1]) }
        ValueRow(stringResource(R.string.setup_panel_gemini), if (KeyKind.GEMINI.of(config) != null) saved else missing,
            Modifier.place(2)) { onAgain(rows[2]) }
        ValueRow(stringResource(R.string.setup_panel_trakt), if (KeyKind.TRAKT.of(config) != null) saved else missing,
            Modifier.place(3)) { onAgain(rows[3]) }
        ValueRow(stringResource(R.string.setup_again), "", Modifier.place(4)) { onAgain(rows[4]) }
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
