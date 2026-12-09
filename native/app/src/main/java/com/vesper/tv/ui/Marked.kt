package com.vesper.tv.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

/**
 * The marks this device set while Vesper runs (a card's menu, a page's buttons), app-wide: a row, a page or a
 * menu drawn from a listing read before the mark shows it all the same, and a later listing, which has it from
 * Jellyfin, agrees. A mark goes in at the press and comes out again when Jellyfin refuses it ([restore]), and a
 * title's watched mark goes once it plays ([forgetPlayed]): from then on Jellyfin's own counts.
 *
 * - [favourite]: in Mi lista or not; [played]: watched or not (a series: every episode). A watched mark clears
 *   the resume point in Jellyfin, so a card with one here draws no bar. It goes on every copy of a film in several
 *   libraries the daily index knows ([Seen.copiesOf]), as the server's does, so a list showing another copy agrees.
 * - [saved]: a title of the household's services saved in Mi lista or taken out (kept on the device).
 */
internal object Marked {
    private val favourites = mutableStateMapOf<UUID, Boolean>()
    private val plays = mutableStateMapOf<UUID, Boolean>()
    private val saves = mutableStateMapOf<TmdbRef, Boolean>()

    /** One more each time Jellyfin took a mark from a card's menu: an open page reads itself again. */
    var landed by mutableIntStateOf(0)
        private set

    fun favourite(id: UUID): Boolean? = favourites[id]
    fun favourite(id: UUID, listed: Boolean): Boolean = favourites[id] ?: listed
    fun played(id: UUID): Boolean? = plays[id]
    fun played(id: UUID, listed: Boolean): Boolean = plays[id] ?: listed
    fun saved(ref: TmdbRef): Boolean? = saves[ref]

    fun setFavourite(id: UUID, on: Boolean) {
        favourites[id] = on
    }

    fun setPlayed(id: UUID, on: Boolean) {
        for (copy in Seen.copiesOf(id)) plays[copy] = on
    }

    fun setSaved(ref: TmdbRef, on: Boolean) {
        saves[ref] = on
    }

    /** A refused mark's look put back, unless another press changed it since ([after] is what this one set). */
    fun restoreFavourite(id: UUID, after: Boolean, before: Boolean?) = restore(favourites, id, after, before)
    fun restorePlayed(id: UUID, after: Boolean, before: Boolean?) {
        for (copy in Seen.copiesOf(id)) restore(plays, copy, after, before)
    }
    fun restoreSaved(ref: TmdbRef, after: Boolean, before: Boolean?) = restore(saves, ref, after, before)

    private fun <K> restore(marks: MutableMap<K, Boolean>, key: K, after: Boolean, before: Boolean?) {
        if (marks[key] != after) return
        if (before == null) marks.remove(key) else marks[key] = before
    }

    fun land() {
        landed++
    }

    /**
     * [id] plays: Jellyfin marks it by itself from now on (watched to the end, begun again), so the listings after
     * the player say what it has, not a mark set here before.
     */
    fun forgetPlayed(id: UUID) {
        for (copy in Seen.copiesOf(id)) plays.remove(copy)
    }

    /** The tests' own: no mark set on this device. */
    fun forget() {
        favourites.clear()
        plays.clear()
        saves.clear()
    }
}
