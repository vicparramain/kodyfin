package com.vesper.tv.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.games.Access
import com.vesper.tv.games.CoreState
import com.vesper.tv.games.Game
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Library
import com.vesper.tv.games.Pad
import com.vesper.tv.games.Saves
import com.vesper.tv.games.Version
import com.vesper.tv.ui.GameDeletion
import com.vesper.tv.ui.GamePictures
import com.vesper.tv.ui.JuegosContent
import com.vesper.tv.ui.JuegosData
import com.vesper.tv.ui.PauseShot
import com.vesper.tv.ui.ShownSlot
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import java.io.File

/**
 * Juegos' household for the shots: invented games on invented consoles' rows, painted pictures (a title screen's card,
 * a shot for the hero, where each was left), never a real game's name or picture.
 */
internal object GameFakes {
    private const val DAY = 86_400_000L
    /** What deleting any of them frees, as the confirmation and the notice tell it. */
    const val SIZE = 16_384_000L

    val games = listOf(
        Game("gb:saltodenube", "gb", "Salto de Nube", "/Juegos/Game Boy/Salto de Nube.gb", licence = "MIT", author = "Estudio Pez"),
        Game("gba:farodepixeles", "gba", "Faro de Píxeles", "/Juegos/Game Boy Advance/Faro de Pixeles (Spain).gba",
            versions = listOf(Version("/Juegos/Game Boy Advance/Faro de Pixeles (Spain).gba", "Spain"),
                Version("/Juegos/Game Boy Advance/Faro de Pixeles (USA).gba", "USA"))),
        Game("gba:latorrehueca", "gba", "La Torre Hueca", "/Juegos/Game Boy Advance/Torre Hueca, La (Europe).gba"),
        Game("nes:micromagos", "nes", "Micromagos", "/Juegos/NES/Micromagos.nes", licence = "GPL-3.0", author = "Colectivo Ocho"),
        Game("nes:altereco", "nes", "Alter Eco", "/Juegos/NES/Alter Eco.nes"),
        Game("nes:ardillanova", "nes", "Ardilla Nova", "/Juegos/NES/Ardilla Nova.nes"),
        Game("nes:bladeloop", "nes", "Blade Loop", "/Juegos/NES/Blade Loop.nes"),
        Game("nes:dragonesgemelos", "nes", "Dragones Gemelos", "/Juegos/NES/Dragones Gemelos.nes"),
        Game("nes:sinportada", "nes", "Sin Portada", "/Juegos/NES/Sin Portada.nes"),
        Game("md:rayoazul", "md", "Rayo Azul", "/Juegos/Mega Drive/Rayo Azul (Europe).md"),
    )

    fun data(access: Access = Access.GRANTED): JuegosData {
        val now = System.currentTimeMillis()
        val played = mapOf("gb:saltodenube" to now - DAY - 3_600_000L, "gba:farodepixeles" to now - 3 * DAY,
            "nes:micromagos" to now - 9 * DAY)
        // Each game's title screen on its card, a moment of play for the page's picture and where it was left, painted
        // at its console's own size and grown whole, as GamesKeeper keeps them
        fun art(game: Game, seed: Int, what: String) = Pictures.url(Art.GAME, seed, "${game.system}|${game.title}|$what")
        val pictures = games.mapIndexed { index, game ->
            game.key to if (game.key == "nes:sinportada") GamePictures() else GamePictures(
                card = art(game, 40 + index, "title"),
                hero = art(game, 70 + index, "snap"),
                saved = if (game.key in played) art(game, 90 + index, "snap") else null)
        }.toMap()
        val hour = 3_600_000L
        fun moment(game: Game, name: String, at: Long, seed: Int) =
            ShownSlot(Saves.Slot(File("/nowhere/$name.state"), null, at, auto = name.startsWith("auto")), art(game, seed, "snap"))
        val salto = games[0]
        val faro = games[1]
        val slots = mapOf(
            salto.key to listOf(moment(salto, "auto", now - DAY - hour, 91), moment(salto, "manual-2", now - 3 * DAY, 92),
                moment(salto, "auto-1", now - 4 * DAY, 93)),
            faro.key to listOf(moment(faro, "auto", now - 3 * DAY, 94)),
        )
        return JuegosData(access, Library(games), played, slots, pictures, listOf(Pad("DualSense", 80)),
            mapOf("nestopia" to CoreState.Downloading(.45f)))
    }

    /** Juegos without a game deleted: its entry, where it was left and its moments go. */
    fun without(data: JuegosData, key: String) = JuegosData(data.access, data.library?.without(key), data.played - key,
        data.slots - key, data.pictures, data.pads, data.cores)
}

/**
 * Juegos as JuegosScreen draws it once its folder was read: the hero on Seguir jugando's first game. A game deleted goes
 * from the shots' own Juegos after the rows' fold, as GamesKeeper's deletion takes it from the folder's.
 */
@Composable
internal fun JuegosShot(access: Access = Access.GRANTED) {
    var data by remember(access) { mutableStateOf(GameFakes.data(access)) }
    val scope = rememberCoroutineScope()
    val deletion = remember {
        GameDeletion(
            ask = { game -> GamesKeeper.DeleteAsk(game, GameFakes.SIZE, saves = game.key in data.played) },
            delete = { game, _, after ->
                scope.async {
                    delay(after)
                    data = GameFakes.without(data, game.key)
                    GamesKeeper.DeleteOutcome(game, GameFakes.SIZE, 0)
                }
            })
    }
    JuegosContent(data, starting = null, problem = null, deletion, onStart = {}, onPermission = {}, onPlace = { false }, onBack = {})
}

/** Juegos with nothing to show yet: its folder not read ([library] null), or read with no game in it. */
@Composable
internal fun JuegosEmptyShot(access: Access, library: Library?) {
    val deletion = remember { GameDeletion(ask = { error("no game to delete") }, delete = { _, _, _ -> error("no game to delete") }) }
    JuegosContent(JuegosData(access, library), starting = null, problem = null, deletion, onStart = {}, onPermission = {},
        onPlace = { false }, onBack = {})
}

/** A game's pause over a painted frame: what JugarScreen shows once the PS button or Back froze the game. */
@Composable
internal fun JuegosPauseShot() {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val slots = listOf(
        Saves.Slot(File("/nowhere/auto.state"), null, now - 3_600_000L, auto = true),
        Saves.Slot(File("/nowhere/manual-1.state"), null, now - 26 * 3_600_000L, auto = false),
        Saves.Slot(File("/nowhere/auto-1.state"), null, now - 50 * 3_600_000L, auto = true),
    )
    PauseShot(GameFakes.games.first(), Pictures.paint(context, Pictures.url(Art.BACKDROP, 77), 1920, 1080), slots)
}
