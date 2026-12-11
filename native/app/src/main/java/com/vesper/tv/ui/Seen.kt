package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether a card shows a title watched (Ficha's seenMark, the one mark of every card), as the title's page says it: a
 * mark set on this device first ([Marked]), else Jellyfin's, a film's from any of its copies (Kodyfin's spec, Duplicates,
 * Copies.marks; a series' from its own item, every episode played). A list holds one copy of a film in several
 * libraries, the first it met (OneEach; a saga's and a person's titles the daily index's first), while Jellyfin says
 * watched only of the copy played, unless Vesper played it (Server.watchedEverywhere marks the others) or the day's sweep
 * came since (DailyKeeper's markCopies, for a play elsewhere): so which copies of such films are watched is heard in the
 * background (Server.playedAmong, those copies alone), spread to every copy
 * of each and kept a while, as [Freshness] keeps the new episodes. Cards read it as they draw, and a mark comes on once
 * it is heard.
 */
internal object Seen {
    /** Asked again after this long, or at once after something played. */
    private const val KEEP_MS = 10 * 60_000L

    /** Each film in several libraries by every copy's id: all its copies (ServerIndex.filmGroups). */
    var groups by mutableStateOf<Map<UUID, List<UUID>>>(emptyMap())
        private set

    /** Every copy of the films in several libraries watched in any of them (Copies.watchedCopies). */
    var copies by mutableStateOf<Set<UUID>>(emptySet())
        private set

    private var heard = 0L
    private val asking = AtomicBoolean(false)

    /** Whether [title]'s card shows it watched. */
    fun of(title: Title): Boolean = of(title.id, title.played)

    /** Whether the card of [id] shows it watched, its listing saying [listed]. */
    fun of(id: UUID, listed: Boolean): Boolean = Marked.played(id) ?: (listed || id in copies)

    /** [id] and its film's other copies, as a watched mark set here goes on them all (Copies.playedTargets on the server). */
    fun copiesOf(id: UUID): List<UUID> = groups[id] ?: listOf(id)

    /**
     * Heard again unless it was in the last [KEEP_MS] ([force]: after playback). Nothing is asked before the first daily
     * index, nor when no film is in two libraries: a listing's own mark is then its page's.
     */
    suspend fun refresh(server: Server, force: Boolean = false) {
        if (!force && heard != 0L && SystemClock.uptimeMillis() - heard < KEEP_MS) return
        if (!asking.compareAndSet(false, true)) return
        try {
            val started = SystemClock.uptimeMillis()
            val (films, watched) = withContext(Dispatchers.IO) {
                val films = server.filmGroups()
                films to if (films.isEmpty()) emptySet<UUID>() else Copies.watchedCopies(server.playedAmong(films.keys), films)
            }
            groups = films
            copies = watched
            heard = SystemClock.uptimeMillis()
            Out.i("seen: ${watched.size} copies of films watched, ${films.size} copies in several libraries, in ${heard - started} ms")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("seen: Jellyfin failed", failed)
        } finally {
            asking.set(false)
        }
    }

    /** The tests' own: these films' copies, and those watched, as if heard. */
    fun hold(groups: Map<UUID, List<UUID>>, copies: Set<UUID>) {
        this.groups = groups
        this.copies = copies
    }

    /** The tests' own: nothing heard. */
    fun forget() {
        groups = emptyMap()
        copies = emptySet()
        heard = 0L
    }
}
