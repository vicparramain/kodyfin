package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.jellyfin.Season
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.TitleMarks
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.Ratings
import com.vesper.tv.trakt.TraktRefs
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** How long the line that says a mark was not saved stays. */
private const val NOTE_HOLD_MS = 3200L

/**
 * The marks' writes, app-wide, one at a time in the order they were pressed: a page left meanwhile does not cancel
 * its own, and a press that undoes another follows it to the server. A page's buttons and a card's menu share it.
 */
internal object MarkWrites {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun launch(block: suspend () -> Unit) {
        scope.launch { lock.withLock { block() } }
    }
}

/** A mark the page's Más offers: its words, [on] when it is the one on show (the rating given), and its press. */
class MarkChoice(val label: String, val on: Boolean, val icon: ImageVector? = null, val pick: () -> Unit)

/**
 * A page's marks (docs/redesign: Pelicula, Serie): Mi lista's heart, Valorar and Marcar como vista, written to
 * Jellyfin as Kodyfin did (kodyfin.mylist, kodyfin.ratings; jellyfin/Marks.kt). A press shows its outcome at once
 * and the server is told meanwhile; should it say no, the look goes back and a quiet line says so ([note]). The
 * heart and Me encanta's favourite note their dates for Mi lista ([MyListDates]); the ratings keep their record
 * ([Ratings]). A series' Marcar como vista offers what to mark, the series or the season on show (Kodyfin's seen_menu),
 * and the page reads itself again once Jellyfin has it ([changed]); a film's switches in place, its page as it is. The
 * page's Más lists Valorar's three ([rateChoices]) and the watched marks ([seenChoices]).
 */
@Stable
class PageMarks(context: Context, val id: UUID, val series: Boolean) {
    private val app = context.applicationContext
    private val key = MyListDates.key(id.toString())

    /** Jellyfin's marks came: the buttons show from then on. */
    var known by mutableStateOf(false)
        private set
    var favourite by mutableStateOf(false)
        private set
    var played by mutableStateOf(false)
        private set
    var likes by mutableStateOf<Boolean?>(null)
        private set
    /** What the record says of this title. */
    var entry by mutableStateOf<Ratings.Entry?>(null)
        private set

    /** The rating on show: Jellyfin's, Me gusta told from Me encanta by the record. */
    val rating: String get() = Ratings.reconcile(Ratings.state(likes, favourite), entry?.rating ?: Ratings.NONE)

    /** The quiet line after a refusal; it goes by itself. */
    var note by mutableStateOf<String?>(null)

    /** Counts the marks that change what the page lists (a series' or a season's watched): the page reads itself again. */
    var changed by mutableIntStateOf(0)
        private set

    /** Writes not answered yet: a page read meanwhile does not undo their look. */
    private var pending = 0

    /** A film in several libraries: every copy as its own marks stand, so a mark goes to each that needs it (Copies). */
    private var copies: List<Copies.Copy> = emptyList()

    /**
     * Jellyfin's marks as the page read them, and a film's copies with theirs; one set on this device since (a card's
     * menu: [Marked]) stands.
     */
    fun take(marks: TitleMarks, copies: List<Copies.Copy> = emptyList()) {
        if (pending > 0) return
        favourite = Marked.favourite(id, marks.favourite)
        played = Marked.played(id, marks.played)
        likes = marks.likes
        this.copies = copies
        known = true
    }

    /** The record's entry, read as the page opened. */
    fun takeEntry(found: Ratings.Entry?) {
        if (pending == 0) entry = found
    }

    // ----- the presses ----------------------------------------------------------------------------------

    /**
     * Mi lista's heart: in or out, and its date for Mi lista's order. A film in several libraries goes in as the copy
     * opened, and out from every copy in it, as any of them keeps it there.
     */
    fun toggleFavourite() {
        val before = favourite
        val after = !before
        favourite = after
        val targets = Copies.favouriteTargets(copies, id, after)
        val copiesBefore = copies
        copies = copies.map { if (it.id in targets) it.copy(favourite = after) else it }
        val shown = Marked.favourite(id)
        Marked.setFavourite(id, after)
        Out.i("marks: favourite " + if (after) "on" else "off")
        write("favourite", undo = {
            if (favourite == after) {
                favourite = before
                copies = copiesBefore
            }
            Marked.restoreFavourite(id, after, shown)
        }) { server ->
            for (target in targets) server.favourite(target, after)
            noteList(after)
        }
    }

    /**
     * A film's Marcar como vista, or taken back: the page stays as it is (Kodyfin's PageSeen). A film in several
     * libraries is marked in every copy, or taken back from every copy marked, as any of them says it is watched.
     */
    fun togglePlayed() {
        val before = played
        val after = !before
        played = after
        val targets = Copies.playedTargets(copies, id, after)
        val copiesBefore = copies
        copies = copies.map { it.copy(played = after) }
        val shown = Marked.played(id)
        Marked.setPlayed(id, after)
        Out.i("marks: watched " + if (after) "on" else "off")
        write("watched", undo = {
            if (played == after) {
                played = before
                copies = copiesBefore
            }
            Marked.restorePlayed(id, after, shown)
        }) { server -> for (target in targets) server.played(target, after) }
    }

    /** Valorar's three, the best first, the rating on show [MarkChoice.on]: pressed again, it is taken back ([rate]). */
    fun rateChoices(): List<MarkChoice> {
        val shown = rating
        return listOf(Ratings.LOVE, Ratings.UP, Ratings.DOWN).map { choice ->
            MarkChoice(app.getString(RatingIcons.label(choice)), on = choice == shown, icon = RatingIcons.of(choice)) { rate(choice) }
        }
    }

    /** A series' Marcar como vista: the whole series, and the [season] on show (Kodyfin's seen_menu). */
    fun seenChoices(season: Season?): List<MarkChoice> {
        val choices = mutableListOf<MarkChoice>()
        val seriesPlayed = played
        choices += MarkChoice(app.getString(if (seriesPlayed) R.string.mark_series_unwatched else R.string.mark_series_watched),
            on = false, icon = if (seriesPlayed) Icons.eye else Icons.check) { markSeries(!seriesPlayed) }
        val number = season?.number
        if (season != null && number != null && season.episodes > 0) {
            val seasonPlayed = season.watched >= season.episodes
            val label = if (number == 0) {
                app.getString(if (seasonPlayed) R.string.mark_specials_unwatched else R.string.mark_specials_watched)
            } else {
                app.getString(if (seasonPlayed) R.string.mark_season_unwatched else R.string.mark_season_watched, number)
            }
            choices += MarkChoice(label, on = false, icon = if (seasonPlayed) Icons.eye else Icons.check) {
                markSeason(season.id, !seasonPlayed)
            }
        }
        return choices
    }

    /** Valorar's [pressed]: it, or none when it is the one on show; Me encanta makes it a favourite (Kodyfin's rate). */
    fun rate(pressed: String) {
        val shown = rating
        val after = Ratings.target(shown, pressed)
        val entryBefore = entry
        val likesBefore = likes
        val favouriteBefore = favourite
        val (todo, loveAdded) = Ratings.steps(after, likes, favourite, entryBefore)
        val now = System.currentTimeMillis() / 1000
        val likesAfter = if (after == Ratings.NONE) null else after != Ratings.DOWN
        val favouriteStep = todo.filterIsInstance<Ratings.Step.Favourite>().lastOrNull()
        val favouriteAfter = favouriteStep?.on ?: favourite
        // One copy speaks for the title (Kodyfin's ratings.steps): another copy rated otherwise loses its rating
        val cleared = copies.filter { it.id != id && it.likes != null && it.likes != likesAfter }.map { it.id }
        val copiesBefore = copies
        copies = copies.map { copy ->
            when {
                copy.id == id -> copy.copy(likes = likesAfter, favourite = favouriteStep?.on ?: copy.favourite)
                copy.id in cleared -> copy.copy(likes = null)
                else -> copy
            }
        }
        likes = likesAfter
        favourite = favouriteAfter
        entry = if (after == Ratings.NONE) null else Ratings.Entry(after, now, loveAdded)
        // Me encanta's favourite, for the cards' menus
        val listed = Marked.favourite(id)
        if (favouriteAfter != favouriteBefore) Marked.setFavourite(id, favouriteAfter)
        Out.i("marks: rated ${shown.ifEmpty { "none" }} -> ${after.ifEmpty { "none" }}, ${todo.size} steps" +
            if (cleared.isEmpty()) "" else ", ${cleared.size} other copies' taken back")
        write("rating", undo = {
            if (likes == likesAfter && favourite == favouriteAfter) {
                likes = likesBefore
                favourite = favouriteBefore
                entry = entryBefore
                copies = copiesBefore
            }
            if (favouriteAfter != favouriteBefore) Marked.restoreFavourite(id, favouriteAfter, listed)
        }) { server ->
            val done = mutableListOf<Ratings.Step>()
            try {
                for (step in todo) {
                    when (step) {
                        is Ratings.Step.Likes -> server.likes(id, step.likes)
                        is Ratings.Step.Favourite -> {
                            server.favourite(id, step.on)
                            noteList(step.on)
                        }
                    }
                    done += step
                }
                // The other copies' ratings go at best: the title's own stands without them
                for (copy in cleared) {
                    try {
                        server.likes(copy, null)
                    } catch (failed: CancellationException) {
                        throw failed
                    } catch (failed: Exception) {
                        Out.failure("marks: another copy's rating not taken back", failed)
                    }
                }
                // Once Jellyfin has it, Trakt too while an account is connected: 3, 7 or 10, or taken back (trakt/Trakt.kt)
                if (after != shown) VesperApp.of(app).trakt.rate(id, series, TraktRefs.RATINGS[after])
            } finally {
                try {
                    val records = Ratings.read(app)
                    val next = Ratings.recorded(records, key, after, todo, done, loveAdded, now)
                    if (next != records) Ratings.write(app, next)
                } catch (failed: Exception) {
                    Out.failure("marks: the ratings record not written", failed)
                }
            }
        }
    }

    private fun markSeries(on: Boolean) {
        val before = played
        played = on
        val shown = Marked.played(id)
        Marked.setPlayed(id, on)
        Out.i("marks: series watched " + if (on) "on" else "off")
        write("series watched", undo = {
            if (played == on) played = before
            Marked.restorePlayed(id, on, shown)
        }, reread = true) { server -> server.played(id, on) }
    }

    private fun markSeason(season: UUID, on: Boolean) {
        Out.i("marks: season watched " + if (on) "on" else "off")
        write("season watched", undo = {}, reread = true) { server -> server.played(season, on) }
    }

    /** Mi lista's date for the title, as the heart or Me encanta saved it or took it out (Kodyfin's mylist.add, remove). */
    private fun noteList(saved: Boolean) {
        if (saved) MyListDates.saved(app, key, System.currentTimeMillis() / 1000) else MyListDates.dropped(app, key)
    }

    /** One write in [MarkWrites]' turn; a refusal puts the look back ([undo]) and says so. */
    private fun write(what: String, undo: () -> Unit, reread: Boolean = false, block: suspend (Server) -> Unit) {
        pending++
        MarkWrites.launch {
            val outcome = runCatching {
                val server = VesperApp.of(app).server() ?: throw IOException("no server configured")
                block(server)
            }
            withContext(Dispatchers.Main) {
                pending--
                outcome.onSuccess { if (reread) changed++ }
                outcome.onFailure { failure ->
                    Out.failure("marks: $what not saved", failure)
                    undo()
                    note = app.getString(R.string.mark_not_saved)
                }
            }
        }
    }
}

/** A page's marks for [id], Jellyfin's taken as [ficha] comes (none for a title from elsewhere: no Jellyfin item). */
@Composable
fun rememberPageMarks(id: UUID, series: Boolean, ficha: Ficha?, elsewhere: Boolean): PageMarks {
    val context = LocalContext.current
    val marks = remember(id) { PageMarks(context, id, series) }
    LaunchedEffect(id) {
        val key = MyListDates.key(id.toString())
        val found = withContext(Dispatchers.IO) { runCatching { Ratings.read(context.applicationContext)[key] }.getOrNull() }
        marks.takeEntry(found)
    }
    LaunchedEffect(ficha) {
        if (ficha != null && !elsewhere && ficha.title.id == id) marks.take(ficha.marks, ficha.copies)
    }
    return marks
}

/** The quiet line that says a mark did not reach Jellyfin, at the top, gone by itself. */
@Composable
fun BoxScope.MarkNote(marks: PageMarks) {
    val text = marks.note
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, tween(240), label = "note")
    LaunchedEffect(text) {
        if (text != null) {
            shown = text
            delay(NOTE_HOLD_MS)
            marks.note = null
        }
    }
    val line = shown ?: return
    // On Vesper Home's dark glass, as its sheets' pills
    BasicText(line, Modifier
        .align(Alignment.TopCenter)
        .padding(top = 40.dp)
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .drawBehind { rimmed(Color(0xF0101420), size.height / 2, Color(0x44FFFFFF), 1.8.dp.toPx()) }
        .padding(horizontal = 28.dp, vertical = 14.dp),
        style = manrope(21, 600, Cinema.text), maxLines = 1)
}

/** The ratings' icons (docs/redesign: Iconos' i-thumb, i-thumbdown, i-love) and names: the page's Valorar and the end panel's. */
internal object RatingIcons {
    /** The icon of [rating]; Valorar's own (the thumb) when there is none. */
    fun of(rating: String): ImageVector = when (rating) {
        Ratings.DOWN -> Icons.thumbDown
        Ratings.LOVE -> Icons.love
        else -> Icons.thumb
    }

    fun label(rating: String): Int = when (rating) {
        Ratings.DOWN -> R.string.rate_down
        Ratings.LOVE -> R.string.rate_love
        else -> R.string.rate_up
    }
}
