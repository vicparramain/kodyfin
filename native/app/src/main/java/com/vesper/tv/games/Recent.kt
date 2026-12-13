package com.vesper.tv.games

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A game left lately, as a card of Inicio's Seguir jugando draws it: its [id] (the game's key, which its versions share),
 * its [name] and [console], its [cover] (the card's picture Vesper keeps, a title screen or a shot) and [saved] (the
 * picture of where it was left), each a file:// address or null, and when it was left ([lastPlayed], ms).
 */
data class RecentGame(
    val id: String,
    val name: String,
    val console: String,
    val cover: String?,
    val saved: String?,
    val lastPlayed: Long,
)

/**
 * Juegos' Seguir jugando for other screens (Inicio's row): the games left last and a way to go on with one. Both read
 * only what Vesper keeps (the index GamesKeeper writes, each game's saves beside it in Juegos/.vesper), never the
 * folder itself, so they cost a few file checks.
 */
object RecentGames {
    /** The games left last, the most recent first, at most [limit]; empty before Juegos was ever read or played. */
    suspend fun recent(context: Context, limit: Int = 12): List<RecentGame> = withContext(Dispatchers.IO) {
        GamesKeeper.load(context.applicationContext)
        val games = GamesKeeper.library.value?.games.orEmpty()
        val root = GamesKeeper.root()
        games.mapNotNull { game ->
            val folder = Saves.folder(root, game.saveKey)
            val left = Saves.lastPlayed(folder) ?: return@mapNotNull null
            val (card, hero) = GamesKeeper.picturesOf(context, game.key)
            val saved = File(folder, Saves.AUTO + ".png").takeIf { it.isFile }
            RecentGame(game.key, game.title, Systems.BY_KEY[game.system]?.name.orEmpty(),
                (card ?: hero)?.let { Uri.fromFile(it).toString() }, saved?.let { Uri.fromFile(it).toString() + "?v=$left" }, left)
        }.sortedByDescending { it.lastPlayed }.take(limit)
    }

    /**
     * Continuar on a game of [recent]: what MainActivity's game layer opens (`gaming = launch`), from where it was left,
     * its core fetched first if it is no longer on the device. Throws [PlayFailure] when it cannot start (the game gone
     * from Juegos: [PlayProblem.NO_FILE]; no All files access; the core's download failing).
     */
    suspend fun continueGame(context: Context, id: String): Launch {
        GamesKeeper.load(context.applicationContext)
        val game = GamesKeeper.library.value?.games?.firstOrNull { it.key == id } ?: throw PlayFailure(PlayProblem.NO_FILE)
        return Play.prepare(context, GameStart(game, StartFrom.Left))
    }

    /** Desde el principio on a game of [recent] (its card's menu on Inicio): as [continueGame], from its beginning. */
    suspend fun restartGame(context: Context, id: String): Launch {
        GamesKeeper.load(context.applicationContext)
        val game = GamesKeeper.library.value?.games?.firstOrNull { it.key == id } ?: throw PlayFailure(PlayProblem.NO_FILE)
        return Play.prepare(context, GameStart(game, StartFrom.Beginning))
    }
}
