package com.vesper.tv.ui

import android.content.Context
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.games.Access
import com.vesper.tv.games.Cores
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Systems
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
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
 * Ajustes › Juegos as Vesper Home's pane (Kodyfin's Ajustes › Juegos, what Vesper's has so far): Tus juegos, whether Vesper
 * may read Juegos (OK opens Android's page for it) and the folder with how many games it lists (OK reads it again), then
 * the consoles' emulators on the TV with their size.
 */
@Composable
internal fun GamesPanel(first: FocusRequester) {
    val context = LocalContext.current
    val bar = LocalSettingsBar.current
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
    val games = pluralStringResource(R.plurals.games_count, count, count)
    PaneList {
        PaneSection(stringResource(R.string.settings_games_library), games, first = true)
        ValueSetting(stringResource(R.string.games_settings_access),
            stringResource(if (access == Access.MISSING) R.string.games_settings_access_missing else R.string.games_settings_access_granted),
            if (access == Access.MISSING) stringResource(R.string.games_no_access_note) else null,
            Modifier.focusRequester(first)) { openAllFilesAccess(context) }
        ValueSetting(stringResource(R.string.games_settings_folder), games, stringResource(R.string.games_empty_note)) {
            GamesKeeper.scan()
            bar.say(context.getString(R.string.settings_said_scan))
        }
        if (consoles.isNotEmpty()) {
            PaneSection(stringResource(R.string.settings_games_cores), megabytes(consoles.sumOf { it.second }))
            consoles.forEach { (names, size) ->
                ValueSetting(names, megabytes(size), null)
            }
        }
    }
}

/** A size as the household reads it: "1,7 MB" (the locale's decimal mark). */
private fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
