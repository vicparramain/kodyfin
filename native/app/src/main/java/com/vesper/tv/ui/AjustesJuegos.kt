package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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

/** The emulators' cores on the device, read as Ajustes opens ([prefetchGames]) so Juegos shows whole, in one frame. */
private object GamesKept {
    var cores by mutableStateOf<List<Pair<String, Long>>?>(null)
}

/** Juegos read ahead, as Ajustes opens: the library kept (its count) and the cores on the device. */
internal suspend fun prefetchGames(context: Context) {
    val app = context.applicationContext
    GamesKept.cores = withContext(Dispatchers.IO) {
        GamesKeeper.load(app)
        Cores.onDevice(app.filesDir)
    }
}

/** Whether Juegos has what it shows: Ajustes shows the section only then, whole. */
internal fun gamesReady(): Boolean = GamesKept.cores != null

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
    // Read as Ajustes opened, read again as a core comes
    val cores by produceState(GamesKept.cores ?: emptyList(), fetched) {
        value = withContext(Dispatchers.IO) { Cores.onDevice(context.filesDir) }.also { GamesKept.cores = it }
    }
    LaunchedEffect(Unit) { GamesKeeper.scan() }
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
