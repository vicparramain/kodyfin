package com.vesper.tv.ui

import android.content.Context
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.ShelfMark
import com.vesper.tv.jellyfin.Title
import java.util.UUID

/**
 * An item another part of Vesper offers a row of Inicio (Seguir escuchando: YouTube Music; Seguir jugando: Juegos): its
 * own [key], what its card shows (its [title], a line under it, its picture as an address Coil loads, in its row's shape:
 * Seguir escuchando's square covers, Seguir jugando's 16:9, and how far it went, 0 to 1) and the picture its hero shows
 * ([backdrop], its card's when none).
 */
data class ShelfItem(val key: String, val title: String, val subtitle: String? = null, val art: String? = null,
                     val backdrop: String? = null, val progress: Float? = null)

/**
 * What a part of Vesper gives Inicio's row of its own: its recent items, the newest first, and what OK does. Inicio asks
 * for them as it fills the row, near the focus or a few seconds after it shows, never as it loads; none folds the row away.
 */
interface InicioShelf {
    /** The recent items, newest first (asked off the main thread). */
    suspend fun recent(context: Context): List<ShelfItem>

    /** OK on [item] (on the main thread). */
    fun open(context: Context, item: ShelfItem)

    /**
     * Whether [restart] starts an item from its beginning (a game: Desde el principio, in its card's menu, OK held, beside
     * OK's Continuar); none by default.
     */
    val restarts: Boolean get() = false

    /** Desde el principio on [item] (on the main thread), where [restarts]. */
    fun restart(context: Context, item: ShelfItem) {}

    /** Something of it plays now (music): Inicio según la hora raises its row. */
    fun active(): Boolean = false

    /**
     * One more whenever [recent] would list otherwise (a collection played, a game left): Inicio reads the row again as it
     * shows again ([InicioShelves.stale]). A Compose state, so Inicio hears it.
     */
    val version: Int get() = 0
}

/**
 * The providers of Inicio's rows of other parts of Vesper, set as the app starts by the parts that have them (the lead
 * wires YouTube Music's and Juegos' in): until then, Seguir escuchando and Seguir jugando hold their places, empty and
 * folded away.
 */
object InicioShelves {
    @Volatile
    var listening: InicioShelf? = null

    @Volatile
    var games: InicioShelf? = null

    /** The provider of a row by its key. */
    fun of(row: String): InicioShelf? = when (row) {
        InicioRows.LISTENING -> listening
        InicioRows.GAMES -> games
        else -> null
    }

    /**
     * Of the rows Inicio filled ([read]: each one's [InicioShelf.version] as its items were read), those to read again now
     * ([now]: the versions now): the ones whose part moved on, while Inicio is out of sight ([away]: a page, the player or a
     * game over it, another app in front) or as it comes back into sight ([back]), so the item just played is first as it
     * shows again; none while it shows, where a card would move under the focus. A row not filled yet is the filling's.
     */
    fun stale(read: Map<String, Int>, now: Map<String, Int>, away: Boolean, back: Boolean): List<String> =
        if (!away && !back) emptyList() else read.keys.filter { row -> now[row].let { it != null && it != read[row] } }

    /** An item as a card of its row: the hero tells its title and line, OK goes back to its provider. */
    fun title(row: String, item: ShelfItem): Title = Title(
        id = UUID.nameUUIDFromBytes("$row:${item.key}".toByteArray()), kind = Kind.OTHER, name = item.title,
        art = item.art, backdrop = item.backdrop ?: item.art, progress = item.progress,
        special = ShelfMark(row, item.key, item.subtitle))
}
