package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.glass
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
/** A tray's move in and out (docs/redesign: Movimiento). */
private const val TRAY_IN_MS = 200
private const val TRAY_OUT_MS = 160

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

/** A choice of a tray: an icon (the ratings) or words (a series' marks), lit [on] when it is the one on show. */
class TrayChoice(val label: String, val icon: ImageVector?, val on: Boolean, val pick: () -> Unit)

/** Which button a tray opens over. */
enum class TrayOf { RATE, SEEN }

/**
 * A page's marks (docs/redesign: Pelicula, Serie): Mi lista's heart, Valorar and Marcar como vista, written to
 * Jellyfin as Kodyfin did (kodyfin.mylist, kodyfin.ratings; jellyfin/Marks.kt). A press shows its outcome at once
 * and the server is told meanwhile; should it say no, the look goes back and a quiet line says so ([note]). The
 * heart and Me encanta's favourite note their dates for Mi lista ([MyListDates]); the ratings keep their record
 * ([Ratings]). A series' Marcar como vista asks what to mark, the series or the season on show (Kodyfin's seen_menu),
 * and the page reads itself again once Jellyfin has it ([changed]); a film's switches in place, its page as it is.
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

    /** The tray open over a button, its choices and the one lit; null while none is. */
    var tray by mutableStateOf<List<TrayChoice>?>(null)
        private set
    var trayOf by mutableStateOf(TrayOf.RATE)
        private set
    var lit by mutableIntStateOf(0)
        private set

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

    /** Valorar: its three, the rating on show lit (Me gusta when there is none). */
    fun openRate() {
        val shown = rating
        tray = listOf(Ratings.DOWN, Ratings.UP, Ratings.LOVE).map { choice ->
            TrayChoice(app.getString(RatingIcons.label(choice)), RatingIcons.of(choice), on = choice == shown) { rate(choice) }
        }
        trayOf = TrayOf.RATE
        lit = when (shown) {
            Ratings.DOWN -> 0
            Ratings.LOVE -> 2
            else -> 1
        }
    }

    /** A series' Marcar como vista: the whole series, or the [season] on show (Kodyfin's seen_menu). */
    fun openSeen(season: Season?) {
        val choices = mutableListOf<TrayChoice>()
        val seriesPlayed = played
        choices += TrayChoice(app.getString(if (seriesPlayed) R.string.mark_series_unwatched else R.string.mark_series_watched),
            null, on = false) { markSeries(!seriesPlayed) }
        val number = season?.number
        if (season != null && number != null && season.episodes > 0) {
            val seasonPlayed = season.watched >= season.episodes
            val label = if (number == 0) {
                app.getString(if (seasonPlayed) R.string.mark_specials_unwatched else R.string.mark_specials_watched)
            } else {
                app.getString(if (seasonPlayed) R.string.mark_season_unwatched else R.string.mark_season_watched, number)
            }
            choices += TrayChoice(label, null, on = false) { markSeason(season.id, !seasonPlayed) }
        }
        tray = choices
        trayOf = TrayOf.SEEN
        lit = choices.size - 1
    }

    /**
     * The keys while a tray shows, before anything on the page: Left and Right light a choice, OK picks it as it is
     * let go (so the button under the tray never takes that press), Back, Up and Down close it. False while none shows.
     */
    fun key(event: KeyEvent): Boolean {
        val choices = tray ?: return false
        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        if (event.type == KeyEventType.KeyDown) {
            when (event.key) {
                Key.DirectionLeft -> lit = (lit - 1).coerceAtLeast(0)
                Key.DirectionRight -> lit = (lit + 1).coerceAtMost(choices.size - 1)
                Key.Back, Key.DirectionUp, Key.DirectionDown -> tray = null
                else -> Unit
            }
        } else if (event.type == KeyEventType.KeyUp && ok) {
            tray = null
            choices.getOrNull(lit)?.pick?.invoke()
        }
        return true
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

/**
 * The page's three marks (Pelicula, Serie): Mi lista, Valorar, Marcar como vista, round glass buttons in the page's
 * row, which come in once Jellyfin said them. Valorar and a series' Marcar como vista open a tray over themselves.
 */
@Composable
fun MarkButtons(marks: PageMarks, season: Season?, onFocused: () -> Unit = {}) {
    if (!marks.known) return
    val look = LocalLook.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
    val fade = Modifier
        .graphicsLayer {
            alpha = shown.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .underTray(marks)
        .onFocusChanged { if (it.hasFocus) onFocused() }
    PillButton(stringResource(R.string.mark_my_list), if (marks.favourite) Icons.heartFull else Icons.heart,
        onClick = marks::toggleFavourite, modifier = fade, round = true)
    Box(Modifier.size(64.dp).zIndex(if (marks.tray != null && marks.trayOf == TrayOf.RATE) 1f else 0f)) {
        val rating = marks.rating
        PillButton(stringResource(R.string.mark_rate), RatingIcons.of(rating), onClick = marks::openRate, modifier = fade,
            round = true, iconColor = if (rating != Ratings.NONE) look.accent else null)
        Tray(marks, TrayOf.RATE)
    }
    Box(Modifier.size(64.dp).zIndex(if (marks.tray != null && marks.trayOf == TrayOf.SEEN) 1f else 0f)) {
        PillButton(stringResource(R.string.mark_watched), Icons.check,
            onClick = { if (marks.series) marks.openSeen(season) else marks.togglePlayed() }, modifier = fade, round = true,
            iconColor = if (marks.played) look.accent else null)
        Tray(marks, TrayOf.SEEN)
    }
}

/**
 * A button of the page's row fades away while a tray shows over the row, as the tray takes the keys: a series'
 * Marcar como vista, two choices in words, covered half the play button and left "▶ Seg" showing at its left
 * (the PC's shots, 8 December 2026). [MarkButtons] fades its own; the page gives it to the others of the row.
 */
@Composable
fun Modifier.underTray(marks: PageMarks): Modifier {
    val open = marks.tray != null
    val shown by animateFloatAsState(if (open) 0f else 1f, tween(if (open) TRAY_IN_MS else TRAY_OUT_MS,
        easing = FastOutSlowInEasing), label = "under tray")
    return graphicsLayer {
        alpha = shown
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/**
 * A tray over its button (docs/redesign: the end panel's three, ReproductorFinal): its choices in a glass case
 * centred on the button, the lit one in the page's fill, the one on show marked; the ratings' name under it.
 */
@Composable
private fun BoxScope.Tray(marks: PageMarks, of: TrayOf) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val open = marks.tray != null && marks.trayOf == of
    val shown by animateFloatAsState(if (open) 1f else 0f, tween(if (open) TRAY_IN_MS else TRAY_OUT_MS,
        easing = FastOutSlowInEasing), label = "tray")
    // The choices stay through the fade out
    val last = remember { arrayOfNulls<List<TrayChoice>>(1) }
    if (open) last[0] = marks.tray
    val choices = last[0] ?: return
    if (!open && shown < .01f) return
    Row(Modifier
        .align(Alignment.Center)
        .wrapContentSize(unbounded = true)
        .graphicsLayer {
            alpha = shown
            scaleX = .92f + .08f * shown
            scaleY = .92f + .08f * shown
        }
        .drawBehind {
            val radius = size.height / 2
            drawRoundRect(look.panel, cornerRadius = CornerRadius(radius))
            glass(look, radius)
        }
        .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        choices.forEachIndexed { index, choice -> TrayItem(choice, lit = open && index == marks.lit) }
    }
    if (of == TrayOf.RATE) {
        val label = choices.getOrNull(marks.lit)?.label ?: return
        Box(Modifier
            .align(Alignment.TopCenter)
            .offset(y = 88.dp)
            .wrapContentSize(unbounded = true)
            .graphicsLayer { alpha = shown }) {
            GlassPill(height = 40) { BasicText(label, style = styles.captionStrong, maxLines = 1) }
        }
    }
}

/** A tray's choice: the fill and a lift while lit (.pill.f), a light mark for the one on show (--on and its hairline). */
@Composable
private fun TrayItem(choice: TrayChoice, lit: Boolean) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val lift by animateFloatAsState(if (lit) 1f else 0f, tween(TRAY_IN_MS, easing = FastOutSlowInEasing), label = "lit")
    val content = lerp(look.text, look.ink, lift)
    val icon = choice.icon
    Box(Modifier
        .height(64.dp)
        .then(if (icon != null) Modifier.width(64.dp) else Modifier)
        .graphicsLayer {
            scaleX = 1f + .06f * lift
            scaleY = 1f + .06f * lift
        }
        .drawBehind {
            val corner = CornerRadius(size.height / 2)
            if (choice.on && lift < .99f) {
                drawRoundRect(look.on, cornerRadius = corner)
                drawRoundRect(look.hair, cornerRadius = corner, style = Stroke(1.dp.toPx()))
            }
            if (lift > .01f) drawRoundRect(look.fill.copy(alpha = lift), cornerRadius = corner)
        }
        .then(if (icon != null) Modifier else Modifier.padding(horizontal = 28.dp)),
        contentAlignment = Alignment.Center) {
        if (icon != null) Icon(icon, if (choice.on) lerp(look.accent, look.ink, lift) else content)
        else BasicText(choice.label, style = styles.button.copy(color = content), maxLines = 1)
    }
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
    GlassPill(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).graphicsLayer {
        this.alpha = alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        BasicText(line, style = LocalStyles.current.notice, maxLines = 1)
    }
}

/** The ratings' icons (docs/redesign: Iconos' i-thumb, i-thumbdown, i-love) and names: the page's Valorar and the end panel's. */
internal object RatingIcons {
    private val up = stroke("M7 10v11M15 5.9 14 10h5.8a2 2 0 0 1 1.9 2.6l-2.3 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.8a2 2 0 0 0 1.8-1.1L12 2a3.1 3.1 0 0 1 3 3.9Z")
    private val down = stroke("M17 14V3M9 18.1 10 14H4.2a2 2 0 0 1-1.9-2.6l2.3-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.8a2 2 0 0 0-1.8 1.1L12 22a3.1 3.1 0 0 1-3-3.9Z")
    private val love = stroke("M5 11.5v9M10.6 7.3 10 10h3.6a1.6 1.6 0 0 1 1.5 2l-1.7 6a1.6 1.6 0 0 1-1.5 1.2H3.5A1.5 1.5 0 0 1 2 17.7V13a1.5 1.5 0 0 1 1.5-1.5h1.6a1.5 1.5 0 0 0 1.3-.8L9 5.5a2.2 2.2 0 0 1 1.6 1.8Z",
        "M15.6 4.3 15 7h3.6a1.6 1.6 0 0 1 1.5 2l-1.5 5.3")

    /** The icon of [rating]; Valorar's own (the thumb) when there is none. */
    fun of(rating: String): ImageVector = when (rating) {
        Ratings.DOWN -> down
        Ratings.LOVE -> love
        else -> up
    }

    fun label(rating: String): Int = when (rating) {
        Ratings.DOWN -> R.string.rate_down
        Ratings.LOVE -> R.string.rate_love
        else -> R.string.rate_up
    }

    private fun stroke(vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (data in paths) {
            builder.addPath(PathParser().parsePathString(data).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
        return builder.build()
    }
}
