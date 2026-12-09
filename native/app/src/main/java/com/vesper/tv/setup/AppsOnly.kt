package com.vesper.tv.setup

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.ui.Place

/**
 * Ahora no, on the first-run wizard's Bienvenida (asked for on 9 December 2026): Vesper without Jellyfin, for
 * a day the household's Jellyfin cannot be reached. Inicio shows the apps and what needs no Jellyfin (its own rows of
 * channels, music and games when they have something, the clock and the weather), the rail only the places that work
 * without it, and nothing asks a server, as there is none. Kept on the device: Vesper starts on that Inicio, not the
 * wizard, until a config is saved (Ajustes › Configuración's Volver a configurar runs the wizard; the computer's config
 * counts too). The log says the state alone.
 */
object AppsOnly {
    private const val FILE = "apps_only"
    private const val CHOSEN = "chosen"

    /** The rail's places that work without Jellyfin: Inicio, En directo, Música, Juegos and Ajustes. */
    val PLACES: Set<Place> = setOf(Place.HOME, Place.LIVE, Place.MUSIC, Place.GAMES, Place.SETTINGS)

    /** Inicio's own rows that need no Jellyfin, in Inicio's first order (Server.inicio's). */
    val ROWS: List<String> = listOf(InicioRows.LIVE, InicioRows.LISTENING, InicioRows.GAMES)

    /** Whether Vesper runs without Jellyfin now: a state, so the rail and Inicio follow it at once. */
    var on by mutableStateOf(false)
        private set

    /** Read as Vesper starts: Ahora no chosen and still no config. A config saved since ends it. */
    fun load(context: Context): Boolean {
        val chosen = prefs(context).getBoolean(CHOSEN, false)
        val alone = chosen && ConfigStore.load(context) == null
        if (chosen && !alone) end(context)
        on = alone
        return alone
    }

    /** Bienvenida's Ahora no: Inicio with the apps alone, from now on until a config is saved. */
    fun choose(context: Context) {
        prefs(context).edit().putBoolean(CHOSEN, true).apply()
        on = true
        Out.i("setup: ahora no, the apps alone")
    }

    /** A config saved (the wizard's sign-in, the computer's): Vesper is Jellyfin's again. */
    fun end(context: Context) {
        val prefs = prefs(context)
        if (!on && !prefs.contains(CHOSEN)) return
        prefs.edit().remove(CHOSEN).apply()
        if (on) Out.i("setup: Jellyfin again, ahora no ended")
        on = false
    }

    /** [all] as the rail shows them: without Jellyfin's places while [alone]. */
    fun places(all: List<Place>, alone: Boolean): List<Place> = if (!alone) all else all.filter { it in PLACES }

    /**
     * Inicio's rows with the apps alone: Ahora en directo, Seguir escuchando and Seguir jugando unless hidden in Ajustes
     * ([hidden]), each waiting to be filled by Inicio itself (taking no room while it has nothing), as Server.inicio makes
     * them: the channels' and the games' cards landscape, the music's square covers.
     */
    fun rows(live: String, liveNote: String, listening: String, games: String, hidden: Set<String>): List<Row> = listOfNotNull(
        Row(InicioRows.LIVE, live, RowShape.LANDSCAPE, emptyList(), note = liveNote, pending = true),
        Row(InicioRows.LISTENING, listening, RowShape.COVER, emptyList(), pending = true),
        Row(InicioRows.GAMES, games, RowShape.LANDSCAPE, emptyList(), pending = true),
    ).filter { it.key !in hidden }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
