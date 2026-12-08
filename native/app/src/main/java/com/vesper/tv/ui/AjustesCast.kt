package com.vesper.tv.ui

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
import com.vesper.tv.R
import com.vesper.tv.apps.CastKeeper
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
 * own adb, asking the TV the first time, and runs the ritual when Cast lost its credentials ([CastKeeper]). The TV's
 * question takes Vesper's window focus while it shows: the focus back, and Vesper still not let in, is a refusal.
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
        }
    }
    val fix = { CastKeeper.fixNow(context) }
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
    }
}

@Composable
private fun castState(view: View): String = when (view.phase) {
    Phase.HIDDEN, Phase.GOOGLE_TV, Phase.READY -> stringResource(R.string.cast_ready)
    Phase.FIXING -> stringResource(R.string.cast_fixing)
    Phase.ASKING, Phase.NEEDS_PERMISSION -> stringResource(R.string.cast_asking)
    Phase.FAILED -> stringResource(R.string.cast_failed, when (view.reason) {
        Reason.DEBUGGING_OFF -> stringResource(R.string.cast_reason_debugging_off)
        Reason.REFUSED -> stringResource(R.string.cast_reason_refused)
        Reason.NO_ANSWER, Reason.CONNECTION -> stringResource(R.string.cast_reason_connection)
        Reason.NO_SIGNER -> stringResource(R.string.cast_reason_no_signer)
        Reason.RESCUE -> stringResource(R.string.cast_reason_rescue)
        Reason.RECENT_RESTART -> stringResource(R.string.cast_reason_recent_restart)
        Reason.KEPT_GOOGLE_TV -> stringResource(R.string.cast_reason_kept_google_tv)
        Reason.TRIES -> stringResource(R.string.cast_reason_tries, view.tries)
        Reason.ERROR, null -> stringResource(R.string.cast_reason_error)
    })
}

@Composable
private fun castNote(view: View): String = stringResource(when (view.phase) {
    Phase.HIDDEN, Phase.READY -> R.string.cast_note_ready
    Phase.GOOGLE_TV -> R.string.cast_note_google_tv
    Phase.FIXING -> R.string.cast_note_fixing
    Phase.ASKING -> R.string.cast_note_asking
    Phase.NEEDS_PERMISSION -> if (view.reason == Reason.NO_ANSWER) R.string.cast_note_no_answer else R.string.cast_note_permission
    Phase.FAILED -> when (view.reason) {
        Reason.DEBUGGING_OFF -> R.string.cast_note_debugging_off
        Reason.REFUSED -> R.string.cast_note_refused
        Reason.KEPT_GOOGLE_TV -> R.string.cast_note_kept_google_tv
        else -> R.string.cast_note_failed
    }
})
