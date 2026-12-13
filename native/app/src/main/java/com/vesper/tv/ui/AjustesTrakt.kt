package com.vesper.tv.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.em
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.trakt.TraktShown
import com.vesper.tv.trakt.TraktSignIn
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import kotlinx.coroutines.delay

/** What Ajustes › Trakt opens over the page: Conectar Trakt's code, or Desconectar's question. */
internal enum class TraktAsk { SIGN_IN, DISCONNECT }

/**
 * Ajustes › Trakt as Vesper Home's pane (Kodyfin's Ajustes › Cuentas, Trakt): with no account, Conectar Trakt (its dialog
 * shows the code to type at Trakt's address); connected, the account's name at the row's right (OK connects again, another
 * account or the same), Sincronizar lo visto con Trakt (off until the household turns it on: what Trakt watched comes to
 * Jellyfin, and what Jellyfin watched goes to Trakt) and Desconectar, which asks first. Trakt no longer taking the token's
 * renewal: Conectar de nuevo. Without the Client ID in the computer's config, the row says so and OK does nothing.
 * [onAsk] opens a dialog over the page, with the row it goes back to.
 *
 * The first row is one row whatever the state, its words changing: connected or disconnected under the focus, it keeps it
 * (a row that leaves the screen with the focus leaves no row focused).
 */
@Composable
internal fun TraktPanel(first: FocusRequester, onAsk: (TraktAsk, FocusRequester) -> Unit) {
    val context = LocalContext.current
    val trakt = remember { VesperApp.of(context).trakt }
    val version = trakt.version
    val shown = remember(version) { trakt.shown() }
    val connected = shown.state == TraktShown.State.CONNECTED
    val account = connected || shown.state == TraktShown.State.LOST
    val disconnectRow = remember { FocusRequester() }
    PaneList {
        PaneSection(stringResource(R.string.settings_trakt_heading), first = true)
        val value = when (shown.state) {
            TraktShown.State.NO_APP -> stringResource(R.string.trakt_no_app)
            TraktShown.State.NONE -> null
            TraktShown.State.LOST -> stringResource(R.string.trakt_reconnect)
            TraktShown.State.CONNECTED -> shown.name
        }
        val opens = shown.state != TraktShown.State.NO_APP
        // Connected, the account's whole name in the bar (a long one is cut at the row's right)
        val help = if (connected && shown.name.isNotEmpty()) stringResource(R.string.trakt_connected, shown.name) else null
        ValueSetting(stringResource(if (account) R.string.trakt_account else R.string.trakt_connect), value, help,
            Modifier.focusRequester(first), chevron = opens,
            onClick = if (opens) ({ onAsk(TraktAsk.SIGN_IN, first) }) else null)
        if (connected) {
            SwitchSetting(stringResource(R.string.trakt_sync), shown.sync, null) { trakt.setSync(!shown.sync) }
        }
        if (account) {
            ValueSetting(stringResource(R.string.trakt_disconnect), null, stringResource(R.string.trakt_disconnect_question),
                Modifier.focusRequester(disconnectRow)) { onAsk(TraktAsk.DISCONNECT, disconnectRow) }
        }
    }
}

/**
 * Ajustes › Trakt's dialog over the page ([TraktAsk]); [onClose] as it has gone, true when the focus goes to the panel's
 * first row rather than back to the row that asked: after Desconectar, whose row goes with the account.
 */
@Composable
internal fun TraktDialog(ask: TraktAsk, onClose: (toFirst: Boolean) -> Unit) {
    when (ask) {
        TraktAsk.SIGN_IN -> TraktSignInDialog { onClose(false) }
        TraktAsk.DISCONNECT -> {
            val context = LocalContext.current
            val trakt = remember { VesperApp.of(context).trakt }
            val disconnected = remember { booleanArrayOf(false) }
            // Cancelar first: Desconectar deletes what Vesper kept of the account
            GlassDialog(stringResource(R.string.trakt_disconnect),
                listOf(DialogChoice(stringResource(R.string.trakt_cancel)),
                    DialogChoice(stringResource(R.string.trakt_disconnect), danger = true)),
                focusAt = 0,
                onPick = { index ->
                    if (index == 1) {
                        disconnected[0] = true
                        trakt.disconnect()
                    }
                },
                onClose = { onClose(disconnected[0]) }, sub = stringResource(R.string.trakt_disconnect_question))
        }
    }
}

/**
 * Conectar Trakt (Kodyfin's mockup 81): asking Trakt for a code, then Trakt's address and the code large, polled at Trakt's
 * pace for the code's ten minutes, until it is approved on the phone or the computer; connected, the account's name a
 * moment and the dialog goes. Cancelar or Back stop the polling. Nothing here asks for a password.
 */
@Composable
private fun TraktSignInDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val trakt = remember { VesperApp.of(context).trakt }
    LaunchedEffect(Unit) { if (trakt.signIn == null) trakt.connect() }
    val sign = trakt.signIn
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(sign) {
        if (sign is TraktSignIn.Done) {
            delay(DONE_SHOWN_MS)
            closing = true
        }
    }
    val failed = sign is TraktSignIn.Failed
    // Connected: the account's name, or none when Trakt did not give it
    val title = if (sign is TraktSignIn.Done) stringResource(R.string.trakt_connected, sign.name).trimEnd(' ', ':')
        else stringResource(R.string.trakt_connect)
    val sub = when (sign) {
        is TraktSignIn.Code -> stringResource(R.string.trakt_code_sub, sign.address)
        is TraktSignIn.Failed -> stringResource(when (sign.reason) {
            "refused", "noapp" -> R.string.trakt_refused
            "expired", "used", "invalid" -> R.string.trakt_expired
            "denied" -> R.string.trakt_denied
            else -> R.string.trakt_unreachable
        })
        is TraktSignIn.Done -> null
        else -> stringResource(R.string.trakt_code_asking)
    }
    GlassDialog(title, listOf(DialogChoice(stringResource(if (failed || sign is TraktSignIn.Done) R.string.trakt_close else R.string.trakt_cancel))),
        focusAt = 0, onPick = {},
        onClose = {
            trakt.cancelSignIn()
            onClose()
        },
        sub = sub, note = if (sign is TraktSignIn.Code) stringResource(R.string.trakt_code_note) else null, closing = closing,
        body = (sign as? TraktSignIn.Code)?.let { code ->
            @Composable { BasicText(code.code, style = styles.title.copy(letterSpacing = .14.em), maxLines = 1) }
        })
}

/** How long the dialog says the account is connected before it goes. */
private const val DONE_SHOWN_MS = 1_600L
