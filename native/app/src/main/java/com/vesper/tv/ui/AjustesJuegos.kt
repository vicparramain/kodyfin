package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.games.Access
import com.vesper.tv.games.Cores
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Systems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Ajustes › Juegos (Kodyfin's Ajustes › Juegos, what Vesper's has so far): whether Vesper may read Juegos (OK opens
 * Android's page for it), the folder and how many games it lists, and the consoles' emulators on the TV with their size.
 */
@Composable
internal fun GamesPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val context = LocalContext.current
    remember { GamesKeeper.load(context.applicationContext) }
    val access by GamesKeeper.access.collectAsState()
    val library by GamesKeeper.library.collectAsState()
    val fetched by Cores.all.collectAsState()
    val cores by produceState(emptyList<Pair<String, Long>>(), fetched) {
        value = withContext(Dispatchers.IO) { Cores.onDevice(context.filesDir) }
    }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        GamesKeeper.scan()
        appear.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
    }
    val count = library?.games?.size ?: 0
    // Each core named by the consoles it plays ("Game Boy, Game Boy Color · 1,7 MB")
    val consoles = remember(cores) {
        cores.map { (core, size) ->
            val names = Systems.ALL.filter { it.core == core && it.status == com.vesper.tv.games.Status.PLAYS }.joinToString(", ") { it.name }
            names.ifEmpty { core } to size
        }
    }
    val rows = 2 + consoles.size
    Column(Modifier
        .offset(640.dp, 228.dp)
        .width(1160.dp)
        .graphicsLayer { alpha = appear.value }
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fun Modifier.place(index: Int) = this.focusProperties {
            left = section
            if (index == 0) up = FocusRequester.Cancel
            if (index == rows - 1) down = FocusRequester.Cancel
        }
        ValueRow(stringResource(R.string.games_settings_access),
            stringResource(if (access == Access.MISSING) R.string.games_settings_access_missing else R.string.games_settings_access_granted),
            Modifier.focusRequester(first).place(0)) { openAllFilesAccess(context) }
        ValueRow(stringResource(R.string.games_settings_folder), pluralStringResource(R.plurals.games_count, count, count),
            Modifier.place(1)) { GamesKeeper.scan() }
        consoles.forEachIndexed { index, (names, size) ->
            ValueRow(names, megabytes(size), Modifier.place(2 + index))
        }
    }
}

/** A size as the household reads it: "1,7 MB" (the locale's decimal mark). */
private fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
