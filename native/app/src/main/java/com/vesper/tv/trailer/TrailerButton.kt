package com.vesper.tv.trailer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.PillButton
import kotlinx.coroutines.delay

/** How long the focus rests on Ver tráiler before its streams are asked for ahead. */
private const val WARM_MS = 450L

/**
 * Ver tráiler (the clapperboard, docs/redesign's PersonaFicha): opens [ask]'s trailer over the screen; [onOpen] first,
 * for the screen to note where its focus goes back. Once the focus rests on it, the trailer's streams are asked for
 * ahead, so OK starts it at once; never before.
 */
@Composable
fun TrailerButton(ask: TrailerAsk, modifier: Modifier = Modifier, height: Int = 64, onOpen: () -> Unit = {}) {
    val context = LocalContext.current
    val open = LocalTrailers.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, ask.key) {
        if (!focused) return@LaunchedEffect
        delay(WARM_MS)
        TrailerKeeper.warm(context, ask)
    }
    PillButton(stringResource(R.string.watch_trailer), Icons.clap, height = height, onClick = {
        onOpen()
        open(ask)
    }, modifier = modifier.onFocusChanged { focused = it.isFocused })
}

/**
 * A page's trailers, found once it has read its title (Jellyfin's item said its local ones and YouTube links) and
 * rested a moment, so the page's own requests go first; TMDb's videos one request more. Null until known.
 */
suspend fun pageTrailers(context: Context, ask: TrailerAsk, restMs: Long = 600L): List<TrailerRef> {
    TrailerKeeper.known(ask)?.let { return it }
    delay(restMs)
    return TrailerKeeper.find(context, ask)
}
