package com.vesper.tv.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.apps.CastKeeper
import com.vesper.tv.apps.CastWatch.Link
import com.vesper.tv.apps.CastWatch.Pairing
import com.vesper.tv.apps.CastWatch.Phase
import com.vesper.tv.apps.CastWatch.Reason
import com.vesper.tv.apps.CastWatch.View
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PillButton

/**
 * Ajustes › Ajustes de Android's Chromecast, first while Vesper is Android's home (docs/launcher.md: Cast): its state
 * at the row's right (Listo, Arreglándose…, Necesita tu permiso en la tele, No se puede: …), Arreglar ahora beside it
 * (OK on the row does the same), and a line under them that says what to do. Arreglar ahora connects through Vesper's
 * own adb (the legacy port, asking the TV the first time, else wireless debugging), and runs the ritual when Cast lost
 * its credentials ([CastKeeper]). The TV's question takes Vesper's window focus while it shows: the focus back, and
 * Vesper still not let in, is a refusal.
 *
 * Under it, Vesper's connection with the TV, which brings Cast back after a reboot: Emparejado, Sin emparejar, Falta el
 * permiso del ordenador, Depuración inalámbrica apagada, Sin red, Emparejando…, and Emparejar beside it. Emparejar turns
 * Vesper's pairing reader on and opens Android's developer options; the household goes on to Depuración inalámbrica ›
 * Vincular dispositivo con código de vinculación, and Vesper reads the code there and comes back by itself. There is no
 * code to type here: Android's settings stop pairing the moment their screen is left, so a code typed in Vesper would
 * already be dead. Back in Vesper before the code was read puts the pairing aside.
 */
@Composable
internal fun CastSettings(view: View, first: FocusRequester, section: FocusRequester) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var away by remember { mutableStateOf(false) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            away = true
        } else if (away) {
            away = false
            CastKeeper.promptGone()
            // Back from Android's settings with no code read: that screen's pairing is over
            CastKeeper.stopPairing(context)
        }
    }
    val fix = { CastKeeper.fixNow(context) }
    val pair = {
        if (CastKeeper.startPairing(context)) {
            val developer = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            if (context.packageManager.resolveActivity(developer, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                runCatching { SystemPages.open(context, developer) }
                    .onFailure { Out.i("ajustes: the developer options did not open (${it.javaClass.simpleName})") }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ValueRow(stringResource(R.string.cast_row), castState(view), Modifier
                .weight(1f)
                .focusRequester(first)
                .focusProperties {
                    left = section
                    up = FocusRequester.Cancel
                }, onClick = fix)
            Spacer(Modifier.width(14.dp))
            PillButton(stringResource(R.string.cast_fix), Icons.restart, onClick = fix,
                modifier = Modifier.focusProperties { up = FocusRequester.Cancel })
        }
        BasicText(castNote(view), style = styles.bio, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ValueRow(stringResource(R.string.adb_row), linkState(view), Modifier
                .weight(1f)
                .focusProperties { left = section }, onClick = pair)
            Spacer(Modifier.width(14.dp))
            PillButton(stringResource(R.string.adb_pair), Icons.wifi, onClick = pair)
        }
        BasicText(linkNote(view), style = styles.bio, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp))
    }
}

@Composable
private fun castState(view: View): String = when (view.phase) {
    Phase.HIDDEN, Phase.GOOGLE_TV, Phase.READY -> stringResource(R.string.cast_ready)
    Phase.FIXING -> stringResource(R.string.cast_fixing)
    Phase.ASKING -> stringResource(R.string.cast_asking)
    Phase.NEEDS_PERMISSION -> if (view.reason == Reason.NOT_PAIRED) stringResource(R.string.cast_failed,
        stringResource(R.string.cast_reason_not_paired)) else stringResource(R.string.cast_asking)
    Phase.FAILED -> stringResource(R.string.cast_failed, when (view.reason) {
        Reason.DEBUGGING_OFF -> stringResource(R.string.cast_reason_debugging_off)
        Reason.REFUSED -> stringResource(R.string.cast_reason_refused)
        Reason.NO_ANSWER, Reason.CONNECTION -> stringResource(R.string.cast_reason_connection)
        Reason.NO_SIGNER -> stringResource(R.string.cast_reason_no_signer)
        Reason.RESCUE -> stringResource(R.string.cast_reason_rescue)
        Reason.RECENT_RESTART -> stringResource(R.string.cast_reason_recent_restart)
        Reason.KEPT_GOOGLE_TV -> stringResource(R.string.cast_reason_kept_google_tv)
        Reason.TRIES -> stringResource(R.string.cast_reason_tries, view.tries)
        Reason.NOT_PAIRED -> stringResource(R.string.cast_reason_not_paired)
        Reason.WIRELESS_OFF -> stringResource(R.string.cast_reason_wireless_off)
        Reason.NO_PERMISSION -> stringResource(R.string.cast_reason_no_permission)
        Reason.NO_NETWORK -> stringResource(R.string.cast_reason_no_network)
        Reason.NOT_FOUND -> stringResource(R.string.cast_reason_not_found)
        Reason.ERROR, Reason.WRONG_CODE, null -> stringResource(R.string.cast_reason_error)
    })
}

@Composable
private fun castNote(view: View): String = stringResource(when (view.phase) {
    Phase.HIDDEN, Phase.READY -> R.string.cast_note_ready
    Phase.GOOGLE_TV -> R.string.cast_note_google_tv
    Phase.FIXING -> R.string.cast_note_fixing
    Phase.ASKING -> R.string.cast_note_asking
    Phase.NEEDS_PERMISSION -> when (view.reason) {
        Reason.NO_ANSWER -> R.string.cast_note_no_answer
        Reason.NOT_PAIRED -> R.string.cast_note_not_paired
        else -> R.string.cast_note_permission
    }
    Phase.FAILED -> when (view.reason) {
        Reason.DEBUGGING_OFF -> R.string.cast_note_debugging_off
        Reason.REFUSED -> R.string.cast_note_refused
        Reason.KEPT_GOOGLE_TV -> R.string.cast_note_kept_google_tv
        Reason.WIRELESS_OFF, Reason.NO_PERMISSION, Reason.NO_NETWORK, Reason.NOT_FOUND -> R.string.cast_note_link
        else -> R.string.cast_note_failed
    }
})

/** Vesper's connection with the TV, at the second row's right. */
@Composable
private fun linkState(view: View): String = stringResource(when (view.link) {
    Link.PAIRED -> R.string.adb_paired
    Link.NOT_PAIRED -> R.string.adb_not_paired
    Link.NO_PERMISSION -> R.string.adb_no_permission
    Link.WIRELESS_OFF -> R.string.adb_wireless_off
    Link.NO_NETWORK -> R.string.adb_no_network
    Link.NOT_FOUND -> R.string.adb_not_found
    Link.PAIRING -> R.string.adb_pairing
})

/** What to do about it: the pairing's steps while it waits, how it ended, else the link's own line. */
@Composable
private fun linkNote(view: View): String = stringResource(when {
    view.pairing == Pairing.WAITING -> R.string.adb_note_waiting
    view.pairing == Pairing.PAIRING -> R.string.adb_note_pairing
    view.pairing == Pairing.FAILED -> when (view.pairingReason) {
        Reason.NO_PERMISSION -> R.string.adb_note_no_permission
        Reason.WRONG_CODE -> R.string.adb_note_wrong_code
        Reason.NOT_FOUND -> R.string.adb_note_no_code
        else -> R.string.adb_note_failed
    }
    else -> when (view.link) {
        Link.PAIRED -> R.string.adb_note_paired
        Link.NOT_PAIRED -> R.string.adb_note_not_paired
        Link.NO_PERMISSION -> R.string.adb_note_no_permission
        Link.WIRELESS_OFF -> R.string.adb_note_wireless_off
        Link.NO_NETWORK -> R.string.adb_note_no_network
        Link.NOT_FOUND -> R.string.adb_note_not_found
        Link.PAIRING -> R.string.adb_note_pairing
    }
})
