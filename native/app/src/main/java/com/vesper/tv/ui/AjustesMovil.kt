package com.vesper.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.phone.PhoneService
import com.vesper.tv.setup.QrTile
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.delay

/**
 * Ajustes › Vesper en el móvil (phone/PhoneServer.kt): the page's QR code, which pairs a phone as its camera reads it, its
 * address and the code for a phone that types them (as the first-run wizard's phone step shows its own), then whether
 * phones are let in, how many are paired and Olvidar los móviles. A code opens as the section shows and closes as it goes:
 * one phone a code, ten minutes at most, a new one at once after each.
 */
@Composable
internal fun PhonePanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val state by PhoneService.state.collectAsState()
    val on = PhoneService.on
    DisposableEffect(Unit) {
        PhoneService.pair()
        onDispose { PhoneService.stopPairing() }
    }
    // A code that ran out (its ten minutes) gives way to a new one
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            PhoneService.keepPairing()
        }
    }
    val url = PhoneService.pairingUrl(state)
    Row(Modifier.offset(640.dp, 236.dp), verticalAlignment = Alignment.CenterVertically) {
        if (on && url != null) {
            QrTile(url, side = 280)
        } else {
            // The tile's place, of glass as the rows at rest: the phone's mark where the code would be
            Box(Modifier.size(280.dp).drawBehind { glass(look, 24.dp.toPx()) }, contentAlignment = Alignment.Center) {
                Icon(Icons.phone, look.quiet, size = 72.dp)
            }
        }
        Spacer(Modifier.width(48.dp))
        Column(Modifier.width(780.dp)) {
            when {
                !on -> BasicText(stringResource(R.string.phone_off), style = styles.bio)
                state.address == null -> BasicText(stringResource(R.string.phone_no_network), style = styles.bio)
                state.locked -> BasicText(stringResource(R.string.phone_locked), style = styles.bio)
                else -> {
                    BasicText(state.address.orEmpty().removePrefix("http://"), style = manrope(30, 600, look.text, tabular = true),
                        maxLines = 1)
                    Spacer(Modifier.height(16.dp))
                    BasicText(stringResource(R.string.phone_code, state.code?.chunked(3)?.joinToString(" ") ?: "··· ···"),
                        style = manrope(44, 700, look.text, tabular = true, tracking = .04f), maxLines = 1)
                    Spacer(Modifier.height(22.dp))
                    BasicText(stringResource(R.string.phone_how), style = styles.bio)
                }
            }
        }
    }
    val paired = state.paired
    val rows = 3
    Column(Modifier
        .offset(640.dp, 572.dp)
        .width(1160.dp)
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fun Modifier.place(index: Int) = this.focusProperties {
            left = section
            if (index == 0) up = FocusRequester.Cancel
            if (index == rows - 1) down = FocusRequester.Cancel
        }
        SwitchRow(stringResource(R.string.phone_switch), on, Modifier.focusRequester(first).place(0)) {
            PhoneService.setOn(context, !on)
        }
        ValueRow(stringResource(R.string.phone_paired),
            if (paired == 0) stringResource(R.string.phone_paired_none) else pluralStringResource(R.plurals.phone_paired_count, paired, paired),
            Modifier.place(1))
        ValueRow(stringResource(R.string.phone_forget), "", Modifier.place(2)) {
            if (paired > 0) PhoneService.forget()
        }
    }
}
