package com.vesper.tv.ui

import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppRow
import com.vesper.tv.apps.AppTile
import com.vesper.tv.apps.TvListings
import com.vesper.tv.games.Game
import com.vesper.tv.games.GameStart
import com.vesper.tv.games.StartFrom
import com.vesper.tv.games.Systems
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.episodeId
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.Song
import com.vesper.tv.music.Station
import com.vesper.tv.player.PickedCopy
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.PutAside
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.Services
import com.vesper.tv.services.Whereabouts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import androidx.compose.ui.graphics.vector.ImageVector
import com.vesper.tv.ui.look.Icons

/** How long the line that says a mark was not saved stays. */
private const val NOTE_HOLD_MS = 3200L
/** That line's pill: its distance from the screen's foot, unless the screen under it asks for another (CardMenus.noteBottom). */
private const val NOTE_BOTTOM = 56

/** A line of a card's menu (Kodyfin's item menu; spec: Item menu), in the order a menu lists them. */
internal enum class Choice {
    RESUME, PLAY, RESTART,
    /** Elegir versión: a film of Jellyfin's in several copies (Copies), picked before it plays. */
    VERSION,
    PAGE, SERIES, WATCH_ON, CONTINUE_ON, TRAILER, ADD_TO_LIST, REMOVE_FROM_LIST, MARK_WATCHED,
    MARK_UNWATCHED, HIDE_FROM_CONTINUE, HIDE_SERVICE_CARD,
    /** A title of the household's services: Ya la he visto (to the Trakt account's history too) and No me interesa. */
    SEEN_IT, NOT_INTERESTED,
    OPEN_APP, MOVE_APP, REMOVE_APP, SORT_APPS,
    /** Próximamente's: Avísame when what comes of the series reaches Vesper (live/Reminders.kt), or Quitar aviso. */
    REMIND, UNREMIND,
    /** A game of Juegos': Continuar (Jugar, never left), Desde el principio, Partidas and Eliminar de la tele. */
    GAME_CONTINUE, GAME_PLAY, GAME_RESTART, GAME_SAVES, GAME_DELETE,
    /** A card of Música's: Abrir its page (an album, a playlist, an artist, a podcast), Escuchar a live station. */
    MUSIC_OPEN, MUSIC_LISTEN,
}

/** Where a card's menu opens, for what it offers there. */
internal enum class MenuAt {
    /** A row of Inicio or of a page, a grid, someone's Para ver. */
    ROW,
    /** Seguir viendo: playing goes on from where it was, and the card can be taken off. */
    CONTINUE,
    /** A series' own page: its episodes need no Ir a la serie. */
    SERIES_PAGE,
    /** Mi lista: everything there is in it, and nothing is a suggestion to put aside. */
    MY_LIST,
}

/**
 * What each card's menu offers (Kodyfin's item menu; spec: Item menu):
 *
 * - a film of Jellyfin's: Reproducir, or Reanudar and Desde el principio where it has a resume point; Elegir versión where
 *   it is in several copies ([versions]); Ver ficha; Añadir a, or Quitar de, Mi lista; Marcar como vista or no vista; in
 *   Seguir viendo, Quitar de Seguir viendo;
 * - a series: Ver ficha, Mi lista, Marcar la serie como vista or no vista;
 * - an episode: its playing, Ir a la serie (not on the series' own page), Marcar como visto or no visto, and in
 *   Seguir viendo Quitar de Seguir viendo;
 * - a title of the household's services: Ver en <servicio> (as OK), Mi lista (kept on the device), Ya la he visto (never
 *   suggested again, and to the Trakt account's history while one is connected, as Kodyfin's) and No me interesa (not in
 *   Mi lista, where nothing is a suggestion);
 * - a service's card in Seguir viendo: Seguir en <servicio> (as OK) and Ocultar de Seguir viendo;
 * - an app of Inicio's row: Abrir, Mover, Quitar de Inicio (never the Play Store) and Ordenar en Ajustes;
 * - a series of Próximamente ([reminded] not null): Avísame, or Quitar aviso, after Ver ficha;
 * - a game of Juegos: Continuar or Jugar, Desde el principio, Partidas and Eliminar de la tele ([game]);
 * - a card of Música's (an album, a playlist, an artist, a live station, a podcast): Abrir or Escuchar, and Mi lista, kept
 *   on the device ([music]).
 *
 * Ver tráiler ([trailer]: where Vesper can open one) follows Ver ficha on a film or a series (Avísame first where it is
 * offered), and Ver en <servicio> on a service's title; never on an episode, nor on Seguir viendo's card of a service.
 */
internal object CardChoices {
    fun of(title: Title, at: MenuAt, favourite: Boolean, played: Boolean, saved: Boolean, resumable: Boolean,
           reminded: Boolean? = null, trailer: Boolean = false, versions: Boolean = false): List<Choice> {
        val trailers = Choice.TRAILER.takeIf { trailer && (title.kind == Kind.MOVIE || title.kind == Kind.SERIES) }
        // A service's card of Seguir viendo, from its app's Watch Next: going on there, or out of the row
        if (title.special is AppCard) return listOf(Choice.CONTINUE_ON, Choice.HIDE_SERVICE_CARD)
        if (title.elsewhere != null) {
            return if (at == MenuAt.CONTINUE) listOf(Choice.CONTINUE_ON, Choice.HIDE_SERVICE_CARD)
                else listOfNotNull(Choice.WATCH_ON, trailers, if (saved) Choice.REMOVE_FROM_LIST else Choice.ADD_TO_LIST,
                    Choice.SEEN_IT, Choice.NOT_INTERESTED.takeIf { at != MenuAt.MY_LIST })
        }
        val playing = if (resumable) listOf(Choice.RESUME, Choice.RESTART) else listOf(Choice.PLAY)
        val list = if (favourite) Choice.REMOVE_FROM_LIST else Choice.ADD_TO_LIST
        val mark = if (played) Choice.MARK_UNWATCHED else Choice.MARK_WATCHED
        val hide = Choice.HIDE_FROM_CONTINUE.takeIf { at == MenuAt.CONTINUE }
        return when (title.kind) {
            Kind.SERIES -> listOfNotNull(Choice.PAGE, reminded?.let { if (it) Choice.UNREMIND else Choice.REMIND }, trailers,
                list, mark)
            Kind.EPISODE -> playing + listOfNotNull(Choice.SERIES.takeIf { at != MenuAt.SERIES_PAGE && title.seriesId != null },
                mark, hide)
            // Elegir versión after the playing, as another way of playing (Kodyfin's had it after Ver tráiler)
            else -> playing + listOfNotNull(Choice.VERSION.takeIf { versions && title.kind == Kind.MOVIE }, Choice.PAGE, trailers,
                list, mark, hide)
        }
    }

    fun app(removable: Boolean): List<Choice> =
        listOfNotNull(Choice.OPEN_APP, Choice.MOVE_APP, Choice.REMOVE_APP.takeIf { removable }, Choice.SORT_APPS)

    /**
     * A game of Juegos (Kodyfin's game menu): Continuar where it was left ([saved]), else Jugar; Desde el principio where
     * it was left; Partidas where it keeps [moments]; Eliminar de la tele, last.
     */
    fun game(saved: Boolean, moments: Boolean): List<Choice> = listOfNotNull(
        if (saved) Choice.GAME_CONTINUE else Choice.GAME_PLAY, Choice.GAME_RESTART.takeIf { saved },
        Choice.GAME_SAVES.takeIf { moments }, Choice.GAME_DELETE)

    /** A card of Música's: what OK does (Escuchar a [station], Abrir anything else), then into or out of Mi lista ([saved]). */
    fun music(station: Boolean, saved: Boolean): List<Choice> =
        listOf(if (station) Choice.MUSIC_LISTEN else Choice.MUSIC_OPEN, if (saved) Choice.REMOVE_FROM_LIST else Choice.ADD_TO_LIST)
}

/**
 * A card's menu on show: the line over its heading, the heading, its lines ([focusAt] focused as it opens), and the way
 * back to the card; [back], where Back goes a step back instead (Elegir versión's second step, to the versions).
 */
internal class CardMenu(val eyebrow: String, val title: String, val items: List<MenuItem>, val focusBack: () -> Unit,
                        val focusAt: Int = 0, val back: (() -> Unit)? = null) {
    /** A line was picked: it closes for that, not for Back. */
    var picked = false
}

internal class MenuItem(val choice: Choice, val label: String, val hint: String? = null, val icon: ImageVector? = null,
                        val act: () -> Unit)

/**
 * What each action shows before its words (look.md 5: an action says what it does with an icon and a word), the same
 * as the page's own button for it: Mi lista's heart, Vista's tick, Elegir versión's layers, Avísame's bell.
 */
internal fun Choice.icon(): ImageVector = when (this) {
    Choice.RESUME, Choice.PLAY, Choice.WATCH_ON, Choice.CONTINUE_ON, Choice.GAME_CONTINUE, Choice.GAME_PLAY, Choice.MUSIC_LISTEN -> Icons.play
    Choice.RESTART, Choice.GAME_RESTART -> Icons.restart
    Choice.VERSION -> Icons.layers
    Choice.PAGE, Choice.MUSIC_OPEN -> Icons.info
    Choice.SERIES -> Icons.tv
    Choice.TRAILER -> Icons.film
    Choice.ADD_TO_LIST -> Icons.heart
    Choice.REMOVE_FROM_LIST -> Icons.heartFull
    Choice.MARK_WATCHED, Choice.SEEN_IT -> Icons.check
    Choice.MARK_UNWATCHED -> Icons.eye
    Choice.HIDE_FROM_CONTINUE, Choice.HIDE_SERVICE_CARD, Choice.NOT_INTERESTED, Choice.UNREMIND -> Icons.close
    Choice.OPEN_APP -> Icons.exit
    Choice.MOVE_APP -> Icons.reorder
    Choice.REMOVE_APP, Choice.GAME_DELETE -> Icons.trash
    Choice.SORT_APPS -> Icons.sort
    Choice.REMIND -> Icons.bell
    Choice.GAME_SAVES -> Icons.save
}

/** A screen's own ways for its cards' menus: a title's page, playing from a point, a service's app on a title. */
internal class CardActions(val open: (Title) -> Unit, val play: (UUID, Int) -> Unit,
                           val outside: (ElsewhereMark, String) -> Unit)

/**
 * The cards' menus, app-wide (MainActivity's, and the shots' stage): the one on show, drawn over every screen by
 * [CardMenuHost], and the quiet line after a mark Jellyfin refused.
 */
@Stable
internal class CardMenus {
    var shown by mutableStateOf<CardMenu?>(null)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    /** One more for each line said, so the same words again stay their whole time. */
    var notes by mutableIntStateOf(0)
        private set
    /**
     * The line's pill's distance from the screen's foot (dp), for a screen whose rows reach lower than the pill's usual
     * place (the guide's: it takes its own hint's place), set while that screen shows; null for the usual one.
     */
    var noteBottom by mutableStateOf<Int?>(null)
    /** What opens a title's trailer (MainActivity's): a menu offers Ver tráiler only where there is one. */
    var trailer: ((Title) -> Unit)? = null

    fun show(menu: CardMenu) {
        shown = menu
    }

    fun closed(menu: CardMenu) {
        if (shown === menu) shown = null
    }

    /** What a pick asked to follow the menu on show once it has gone (Elegir versión's next step), with that menu. */
    private var following: Pair<CardMenu, () -> Unit>? = null

    /** [next] once the menu on show has faded out, in place of the focus back on its card. */
    fun follow(next: () -> Unit) {
        following = shown?.let { it to next }
    }

    /**
     * [menu] has faded out: what a pick in it asked to follow ([follow]), else Back's step back ([CardMenu.back]), else
     * the focus back where it was.
     */
    fun gone(menu: CardMenu) {
        closed(menu)
        val next = following?.takeIf { it.first === menu }?.second
        if (following?.first === menu) following = null
        val back = menu.back
        when {
            next != null -> next()
            !menu.picked && back != null -> back()
            else -> menu.focusBack()
        }
    }

    fun say(text: String) {
        note = text
        notes++
    }

    fun quiet(said: Int) {
        if (notes == said) note = null
    }
}

internal val LocalCardMenus = staticCompositionLocalOf { CardMenus() }

/**
 * A title's menu, opened by OK held on its card ([at] where): its line in capitals but for a length ("PELÍCULA ·
 * 2024 · 1 h 58 min", an episode's series), its heading (an episode's own name) and what [CardChoices] offers, each
 * mark as this device last set it ([Marked]). [focusBack] gives the focus back to the card as it closes.
 */
internal fun CardMenus.title(context: Context, title: Title, at: MenuAt, actions: CardActions, focusBack: () -> Unit) {
    val mark = title.elsewhere
    val favourite = Marked.favourite(title.id, title.favourite || (at == MenuAt.MY_LIST && mark == null))
    val marked = Marked.played(title.id)
    // As the card shows it: a film watched in another copy is watched ([Seen])
    val played = Seen.of(title)
    // A mark set here cleared the resume point in Jellyfin
    val resumable = marked == null && title.progress != null && title.resumeSeconds > 0
    val saved = mark != null && (Marked.saved(mark.ref) ?: SavedTitles.has(context, mark.ref))
    val trailer = this.trailer
    // What comes of a followed series (Próximamente's card): Avísame
    if (title.coming != null) Reminders.load(context.applicationContext)
    val reminded = title.coming?.takeIf { mark == null }?.let { Reminders.has(episodeId(title.id.toString(), it.season, it.episode)) }
    // A film of Jellyfin's in several copies, as the daily index knows them (Seen's groups, in memory): Elegir versión,
    // its copies read as the menu opens, so the pick finds them
    val several = title.kind == Kind.MOVIE && mark == null && Seen.copiesOf(title.id).size > 1
    val copies = if (several) readCopies(context, title) else null
    val choices = CardChoices.of(title, at, favourite, played, saved, resumable, reminded, trailer = trailer != null,
        versions = several)
    val items = choices.map { choice ->
        MenuItem(choice, label(context, choice, title), hint(context, choice)) {
            when (choice) {
                Choice.RESUME -> actions.play(title.id, title.resumeSeconds)
                Choice.PLAY, Choice.RESTART -> actions.play(title.id, 0)
                // Once this menu has gone: its resume point is any copy's, unless a mark set here cleared it
                Choice.VERSION -> copies?.let { read ->
                    follow { versions(context, title, read, resumable = marked == null, actions.play, focusBack) }
                }
                Choice.PAGE -> actions.open(title)
                Choice.SERIES -> seriesOf(title)?.let(actions.open)
                Choice.WATCH_ON, Choice.CONTINUE_ON -> when (val app = title.special) {
                    // In its app, where it was left (Inicio's OK)
                    is AppCard -> if (!TvListings.open(context, app.packageName, app.intent)) {
                        Out.i("menu: ${app.service}'s app did not open")
                    }
                    else -> mark?.let { actions.outside(it, title.name) }
                }
                Choice.ADD_TO_LIST, Choice.REMOVE_FROM_LIST -> {
                    val on = choice == Choice.ADD_TO_LIST
                    if (mark != null) saveOutside(context, title, mark, on) else markFavourite(context, this, title, on)
                }
                Choice.MARK_WATCHED, Choice.MARK_UNWATCHED -> markPlayed(context, this, title, choice == Choice.MARK_WATCHED)
                Choice.HIDE_FROM_CONTINUE, Choice.HIDE_SERVICE_CARD -> ContinueHidden.hide(context, title)
                Choice.NOT_INTERESTED -> mark?.let { PutAside.add(context, it.ref) }
                Choice.SEEN_IT -> mark?.let { seenIt(context, this, title, it) }
                Choice.TRAILER -> trailer?.invoke(title)
                Choice.REMIND, Choice.UNREMIND -> if (Reminders.toggleEpisode(context, title)) {
                    say(context.getString(R.string.reminder_episode_set))
                }
                else -> Unit
            }
        }
    }
    Out.i("menu: a ${if (mark != null || title.special is AppCard) "service's" else title.kind.name.lowercase()} card's, " +
        "${items.size} choices")
    show(CardMenu(eyebrowOf(context, title), headingOf(context, title), items, focusBack))
}

/**
 * An app's menu on Inicio's row (spec: Inicio, the apps' row): "APLICACIÓN · 3 DE 6 EN INICIO" over its name, and
 * Abrir, Mover (the row's own [onMove]), Quitar de Inicio ([onRemove]; it stays installed, and the Play Store never
 * leaves) and Ordenar en Ajustes ([onSort], Ajustes on Aplicaciones).
 */
internal fun CardMenus.app(context: Context, app: AppTile, index: Int, count: Int, onMove: () -> Unit, onRemove: () -> Unit,
                           onSort: () -> Unit, focusBack: () -> Unit) {
    val items = CardChoices.app(AppRow.removable(app.packageName)).map { choice ->
        MenuItem(choice, label(context, choice, null), hint(context, choice)) {
            when (choice) {
                Choice.OPEN_APP -> if (!AppCatalog.launch(context, app.packageName)) Out.i("menu: the app did not open")
                Choice.MOVE_APP -> onMove()
                Choice.REMOVE_APP -> onRemove()
                Choice.SORT_APPS -> onSort()
                else -> Unit
            }
        }
    }
    Out.i("menu: an app's, ${items.size} choices")
    show(CardMenu(context.getString(R.string.apps_menu_sub, index + 1, count).uppercase(), app.label, items, focusBack))
}

/**
 * A game's menu in Juegos (Kodyfin's): its console over its name, then [CardChoices.game]'s lines. Playing goes through
 * Juegos' own start ([onStart]), Partidas opens its sheet ([onSaves]) and Eliminar de la tele its confirmation ([onDelete]).
 */
internal fun CardMenus.game(context: Context, game: Game, saved: Boolean, moments: Boolean, onStart: (GameStart) -> Unit,
                            onSaves: () -> Unit, onDelete: () -> Unit, focusBack: () -> Unit) {
    val items = CardChoices.game(saved, moments).map { choice ->
        MenuItem(choice, label(context, choice, null), hint(context, choice)) {
            when (choice) {
                Choice.GAME_CONTINUE -> onStart(GameStart(game, StartFrom.Left))
                Choice.GAME_PLAY, Choice.GAME_RESTART -> onStart(GameStart(game, StartFrom.Beginning))
                Choice.GAME_SAVES -> onSaves()
                Choice.GAME_DELETE -> onDelete()
                else -> Unit
            }
        }
    }
    Out.i("menu: a game's, ${items.size} choices")
    show(CardMenu(Systems.BY_KEY[game.system]?.name.orEmpty().uppercase(), game.title, items, focusBack))
}

/**
 * A card of Música's menu (an album, a playlist, an artist, a live station, a podcast; never a song, whose Me gusta is
 * YouTube Music's own), opened by OK held on it: its kind over its name, then what OK does ([open]: Abrir, or Escuchar for
 * a station) and Añadir a or Quitar de Mi lista, kept on the device (music/MusicSaved.kt: nothing goes to YouTube Music,
 * Apple or Jellyfin). What OK does follows once the menu has gone, as the page or Sonando ahora it opens takes the focus.
 */
internal fun CardMenus.music(context: Context, item: MusicItem, open: () -> Unit, focusBack: () -> Unit) {
    if (!MusicSaved.savable(item)) return
    val items = CardChoices.music(station = item is Station, saved = MusicSaved.has(item)).map { choice ->
        MenuItem(choice, label(context, choice, null), hint(context, choice)) {
            when (choice) {
                Choice.ADD_TO_LIST, Choice.REMOVE_FROM_LIST -> MusicSaved.save(context, item, choice == Choice.ADD_TO_LIST)
                else -> follow(open)
            }
        }
    }
    Out.i("menu: a music card's, ${items.size} choices")
    show(CardMenu(musicKind(context, item).uppercase(), item.title, items, focusBack))
}

/** What a card of Música is, as its hero and its menu say it: Álbum, Sencillo, Lista, Mix, Artista, Emisora, Pódcast. */
internal fun musicKind(context: Context, item: MusicItem): String = context.getString(when (item) {
    is Song -> R.string.music_song
    is Artist -> R.string.music_artist
    is Station -> R.string.radio_station
    is Podcast -> R.string.podcast_kind
    is com.vesper.tv.music.PodcastEpisode -> R.string.podcast_episode
    is Collection -> when (item.kind) {
        CollectionKind.ALBUM -> R.string.music_album
        CollectionKind.SINGLE -> R.string.music_single
        CollectionKind.MIX -> R.string.music_mix
        CollectionKind.PLAYLIST, CollectionKind.PODCAST -> R.string.music_playlist
    }
})

// ----- Elegir versión ---------------------------------------------------------------------------------

/** The copies a card's menu offers Elegir versión for, read as the menu opens, off the screen's thread. */
private val versionReads = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** A film's copies with their media sources and marks (Server.filmCopies, one request), for its card's Elegir versión. */
private fun readCopies(context: Context, title: Title): Deferred<List<Copies.Copy>> {
    val app = context.applicationContext
    return versionReads.async {
        val server = VesperApp.of(app).server() ?: throw IOException("no server configured")
        server.filmCopies(title.id)
    }
}

/** How long a card's Elegir versión waits for copies still on their way before it says they could not be read. */
private const val VERSIONS_WAIT_MS = 5_000L

/**
 * A card's Elegir versión once its menu has gone: the copies read as the menu opened, at once when they have come. Still
 * on their way, the focus goes back to the card meanwhile, so no key is lost, and the versions show as they come, within
 * [VERSIONS_WAIT_MS]; none read, the quiet line says so, the focus back on the card.
 */
private fun CardMenus.versions(context: Context, title: Title, read: Deferred<List<Copies.Copy>>, resumable: Boolean,
                               play: (UUID, Int) -> Unit, focusBack: () -> Unit) {
    val waiting = !read.isCompleted
    if (waiting) focusBack()
    // In place when they have come (Main.immediate on the screen's thread)
    versionWaits.launch {
        val outcome = runCatching { withTimeout(VERSIONS_WAIT_MS) { read.await() } }
        val copies = outcome.getOrNull().orEmpty()
        if (copies.isEmpty()) {
            outcome.exceptionOrNull()?.let { Out.failure("menu: the film's versions not read", it) }
            say(context.getString(R.string.version_not_read))
            if (!waiting) focusBack()
        } else versions(context, title, copies, resumable, play, focusBack)
    }
}

/**
 * Where a card's Elegir versión waits for its copies: the screen's thread, as the menus show. Made at its first use, as
 * the JVM tests of this file's rules have no main thread to make it with.
 */
private val versionWaits by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

/**
 * Elegir versión (Kodyfin's; a film page's button and a film's card menu): the film's name over it, its copies in
 * Versión's order with Copies' names ([Copies.versions]), [focusAt] focused (the copy picked, back from the next step). A
 * pick plays that copy as it is ([PickedCopy]) through the screen's own way of playing ([play]): from the start, or,
 * where the household left the film unfinished in a copy of its length, after Reanudar or Desde el principio, as the
 * page's buttons ([versionStart]); a copy of another cut says it starts from the beginning. Back closes it, the focus
 * back where it was ([focusBack]). Jellyfin hears nothing but the play.
 */
internal fun CardMenus.versions(context: Context, title: Title, copies: List<Copies.Copy>, resumable: Boolean,
                                play: (UUID, Int) -> Unit, focusBack: () -> Unit, focusAt: Int = 0) {
    val lines = Copies.versions(copies, resumable)
    val resuming = lines.any { it.resumeAt > 0 }
    val fromStart = context.getString(R.string.version_from_start)
    val items = lines.mapIndexed { index, line ->
        MenuItem(Choice.PLAY, line.name, hint = fromStart.takeIf { resuming && line.resumeAt == 0 }) {
            if (line.resumeAt > 0) {
                follow {
                    versionStart(context, title, line, play, focusBack,
                        back = { versions(context, title, copies, resumable, play, focusBack, focusAt = index) })
                }
            } else playCopy(line.id, 0, play)
        }
    }
    Out.i("menu: Elegir versión, ${lines.size} copies${if (resuming) ", left unfinished" else ""}")
    show(CardMenu(title.name.uppercase(), context.getString(R.string.version_choose), items, focusBack,
        focusAt = focusAt.coerceIn(0, (items.size - 1).coerceAtLeast(0))))
}

/**
 * Elegir versión's second step, for a copy the household can go on in: Reanudar en 1:34:10 or Desde el principio, as the
 * page's buttons, under the copy's name. Back goes back to the versions ([back]).
 */
private fun CardMenus.versionStart(context: Context, title: Title, line: Copies.Version, play: (UUID, Int) -> Unit,
                                   focusBack: () -> Unit, back: () -> Unit) {
    val items = listOf(
        MenuItem(Choice.RESUME, context.getString(R.string.resume_at, clockTime(line.resumeAt))) {
            playCopy(line.id, line.resumeAt, play)
        },
        MenuItem(Choice.RESTART, context.getString(R.string.restart)) { playCopy(line.id, 0, play) },
    )
    show(CardMenu(title.name.uppercase(), line.name, items, focusBack, back = back))
}

/** The copy picked plays as it is: noted for the play that follows at once ([PickedCopy]), then played the screen's way. */
private fun playCopy(id: UUID, startS: Int, play: (UUID, Int) -> Unit) {
    PickedCopy.pick(id)
    play(id, startS)
}

private fun label(context: Context, choice: Choice, title: Title?): String {
    val kind = title?.kind
    val service = title?.elsewhere?.serviceName ?: (title?.special as? AppCard)?.serviceName.orEmpty()
    return when (choice) {
        Choice.RESUME -> context.getString(R.string.resume)
        Choice.PLAY -> context.getString(R.string.play)
        Choice.RESTART -> context.getString(R.string.restart)
        Choice.VERSION -> context.getString(R.string.version_choose)
        Choice.PAGE -> context.getString(R.string.view_page)
        Choice.SERIES -> context.getString(R.string.menu_series)
        Choice.WATCH_ON -> context.getString(R.string.menu_watch_on, service)
        Choice.CONTINUE_ON -> context.getString(R.string.menu_continue_on, service)
        Choice.TRAILER -> context.getString(R.string.watch_trailer)
        Choice.ADD_TO_LIST -> context.getString(R.string.add_to_my_list)
        Choice.REMOVE_FROM_LIST -> context.getString(R.string.remove_from_my_list)
        Choice.MARK_WATCHED -> context.getString(when (kind) {
            Kind.SERIES -> R.string.mark_series_watched
            Kind.EPISODE -> R.string.menu_mark_episode_watched
            else -> R.string.mark_watched
        })
        Choice.MARK_UNWATCHED -> context.getString(when (kind) {
            Kind.SERIES -> R.string.mark_series_unwatched
            Kind.EPISODE -> R.string.menu_mark_episode_unwatched
            else -> R.string.menu_mark_unwatched
        })
        Choice.HIDE_FROM_CONTINUE -> context.getString(R.string.menu_hide_continue)
        Choice.HIDE_SERVICE_CARD -> context.getString(R.string.menu_hide_service)
        Choice.NOT_INTERESTED -> context.getString(R.string.menu_not_interested)
        Choice.SEEN_IT -> context.getString(R.string.menu_seen_it)
        Choice.OPEN_APP -> context.getString(R.string.apps_open)
        Choice.MOVE_APP -> context.getString(R.string.apps_move)
        Choice.REMOVE_APP -> context.getString(R.string.apps_remove)
        Choice.SORT_APPS -> context.getString(R.string.apps_sort)
        Choice.REMIND -> context.getString(R.string.live_remind)
        Choice.UNREMIND -> context.getString(R.string.live_unremind)
        Choice.GAME_CONTINUE -> context.getString(R.string.games_continue)
        Choice.GAME_PLAY -> context.getString(R.string.games_play)
        Choice.GAME_RESTART -> context.getString(R.string.games_from_start)
        Choice.GAME_SAVES -> context.getString(R.string.games_saves)
        Choice.GAME_DELETE -> context.getString(R.string.games_delete_from_tv)
        Choice.MUSIC_OPEN -> context.getString(R.string.music_open)
        Choice.MUSIC_LISTEN -> context.getString(R.string.music_listen)
    }
}

/** The quiet word at a line's right, where it says more: how Mover moves, that a card taken off comes back. */
private fun hint(context: Context, choice: Choice): String? = when (choice) {
    Choice.HIDE_FROM_CONTINUE, Choice.HIDE_SERVICE_CARD -> context.getString(R.string.menu_comes_back)
    Choice.MOVE_APP -> context.getString(R.string.apps_move_hint)
    Choice.REMOVE_APP -> context.getString(R.string.apps_remove_hint)
    Choice.REMIND -> context.getString(R.string.reminder_episode_hint)
    else -> null
}

/**
 * The line over a title's menu, in capitals but for a length: "PELÍCULA · 2024 · 1 h 58 min", "SERIE · 2019 ·
 * 3 TEMPORADAS", an episode's "BRUMA · T2 · E4 · 48 min", a service's "PELÍCULA · 2024 · EN FILMIN".
 */
internal fun eyebrowOf(context: Context, title: Title): String {
    // A service's card of Seguir viendo: its episode where its app names one, and whose it is («T1 · E3 · EN NETFLIX»)
    (title.special as? AppCard)?.let { app ->
        return listOfNotNull(seasonEpisode(context, title), context.getString(R.string.on_service, app.serviceName).uppercase())
            .joinToString(" · ")
    }
    val mark = title.elsewhere
    val parts = if (title.kind == Kind.EPISODE && mark == null) {
        listOfNotNull(title.name.uppercase(), seasonEpisode(context, title), title.minutes?.let(::spokenMinutes))
    } else {
        listOfNotNull(
            context.getString(if (title.kind == Kind.SERIES) R.string.kind_series else R.string.eyebrow_movie).uppercase(),
            title.year?.toString(),
            when {
                mark != null -> context.getString(R.string.on_service, mark.serviceName).uppercase()
                title.kind == Kind.SERIES -> title.seasons?.let { context.resources.getQuantityString(R.plurals.seasons, it, it).uppercase() }
                else -> title.minutes?.let(::spokenMinutes)
            })
    }
    return parts.joinToString(" · ")
}

/** The heading: the title's name, an episode's own ("T2 · E4" where it has none). */
internal fun headingOf(context: Context, title: Title): String =
    if (title.kind == Kind.EPISODE && title.elsewhere == null) {
        title.episodeName?.takeIf { it.isNotBlank() } ?: seasonEpisode(context, title) ?: title.name
    } else title.name

private fun seasonEpisode(context: Context, title: Title): String? {
    val season = title.season ?: return null
    val episode = title.episode ?: return null
    return context.getString(R.string.season_episode, season, episode)
}

/** An episode's series as its page opens on it until the page's own listing comes: its name and pictures. */
internal fun seriesOf(episode: Title): Title? {
    val id = episode.seriesId ?: return null
    return Title(id = id, kind = Kind.SERIES, name = episode.name, backdrop = episode.backdrop, logo = episode.logo,
        blurred = episode.blurred)
}

/** OK on a title of the household's services, as every screen's: its app on the TV, on the title's search where it has one. */
internal fun openOnService(context: Context, scope: CoroutineScope, mark: ElsewhereMark, name: String) {
    val service = Services.of(mark.service) ?: return
    scope.launch {
        if (!AppCatalog.openService(context, service, name)) Out.i("menu: ${service.key}'s app did not open")
    }
}

// ----- what the choices write -------------------------------------------------------------------------

/** The menu's own writes of the device's files (Mi lista's titles from elsewhere), one at a time, off the screen's thread. */
@OptIn(ExperimentalCoroutinesApi::class)
private val fileWrites = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

/**
 * Mi lista from a card: Jellyfin's favourite, shown at once, its date for Mi lista's order (as the page's heart). A film
 * in several libraries goes in as the card's copy and out from every copy in it, as a page's heart does (Copies).
 */
private fun markFavourite(context: Context, menus: CardMenus, title: Title, on: Boolean) {
    val app = context.applicationContext
    val id = title.id
    val before = Marked.favourite(id)
    Marked.setFavourite(id, on)
    write(app, menus, "favourite", undo = { Marked.restoreFavourite(id, on, before) }) { server ->
        for (target in Copies.favouriteTargets(copiesOf(server, title), id, on)) server.favourite(target, on)
        val key = MyListDates.key(id.toString())
        if (on) MyListDates.saved(app, key, System.currentTimeMillis() / 1000) else MyListDates.dropped(app, key)
    }
}

/**
 * Marcar como vista from a card: Jellyfin's watched mark (a series': every episode), shown at once. A film in several
 * libraries is marked, or taken back, in every copy that needs it, as a page's button does (Copies).
 */
private fun markPlayed(context: Context, menus: CardMenus, title: Title, on: Boolean) {
    val app = context.applicationContext
    val id = title.id
    val before = Marked.played(id)
    Marked.setPlayed(id, on)
    write(app, menus, "watched", undo = { Marked.restorePlayed(id, on, before) }) { server ->
        for (target in Copies.playedTargets(copiesOf(server, title), id, on)) server.played(target, on)
    }
}

/**
 * A film's copies with their marks (Copies), read as its mark goes: none for anything else, nor when they cannot be
 * read, and the mark then goes to the card's copy alone.
 */
private suspend fun copiesOf(server: Server, title: Title): List<Copies.Copy> {
    if (title.kind != Kind.MOVIE || title.elsewhere != null) return emptyList()
    return try {
        server.filmCopies(title.id)
    } catch (failed: CancellationException) {
        throw failed
    } catch (failed: Exception) {
        Out.failure("menu: the film's other copies not read", failed)
        emptyList()
    }
}

/**
 * One write in the marks' turn ([MarkWrites], the pages' too), through jellyfin/Marks.kt's allowlisted routes: once
 * Jellyfin has it an open page reads itself again ([Marked.landed]); a refusal puts the look back and says so.
 */
private fun write(app: Context, menus: CardMenus, what: String, undo: () -> Unit, block: suspend (Server) -> Unit) {
    Out.i("menu: $what")
    MarkWrites.launch {
        val outcome = runCatching {
            val server = VesperApp.of(app).server() ?: throw IOException("no server configured")
            block(server)
        }
        withContext(Dispatchers.Main) {
            outcome.onSuccess { Marked.land() }
            outcome.onFailure { failure ->
                Out.failure("menu: $what not saved", failure)
                undo()
                menus.say(app.getString(R.string.mark_not_saved))
            }
        }
    }
}

/**
 * A title of the household's services in or out of Mi lista: kept on the device only, nothing sent anywhere
 * (SavedTitles, as a person's sheet keeps one); where it is goes with it, so Mi lista shows it at once as that
 * service's, until the daily look.
 */
private fun saveOutside(context: Context, title: Title, mark: ElsewhereMark, on: Boolean) {
    val app = context.applicationContext
    Marked.setSaved(mark.ref, on)
    Out.i("menu: a service's title ${if (on) "saved in" else "taken from"} Mi lista")
    fileWrites.launch {
        runCatching {
            if (on) {
                SavedTitles.add(app, SavedTitle(mark.ref, title.name, tmdbPath(title.art), title.year?.toString().orEmpty(),
                    System.currentTimeMillis()))
            } else {
                SavedTitles.remove(app, mark.ref)
            }
            val saved = SavedTitles.all(app).map { it.ref }.toSet()
            val where = Whereabouts(mark.service, LocalDate.now().toEpochDay(), backdrop = tmdbPath(title.backdrop),
                overview = title.overview.orEmpty(), genres = title.genres, minutes = title.minutes, rating = title.rating)
            Elsewhere.change(app, saved, if (on) mapOf(mark.ref to where) else emptyMap())
        }.onFailure { Out.failure("menu: Mi lista's titles from elsewhere not written", it) }
    }
}

/**
 * Ya la he visto on a title of the household's services (Kodyfin's put_aside, seen): never suggested again, at once, and
 * while a Trakt account is connected it goes to that account's history (a film, or a whole series), which a quiet line
 * says. In Mi lista it stays: the list is the household's own.
 */
private fun seenIt(context: Context, menus: CardMenus, title: Title, mark: ElsewhereMark) {
    val app = context.applicationContext
    PutAside.add(app, mark.ref, why = PutAside.SEEN)
    Out.i("menu: a service's title seen")
    fileWrites.launch {
        val told = runCatching { VesperApp.of(app).trakt.seen(mark.ref.kind, mark.ref.id, title.name, title.year) }
            .onFailure { Out.failure("menu: Ya la he visto not kept for Trakt", it) }.getOrDefault(false)
        if (told) withContext(Dispatchers.Main) { menus.say(app.getString(R.string.seen_on_trakt)) }
    }
}

/** A TMDb picture's path ("/abc.jpg") from its address at any size (Tmdb.picture's), as the device's files keep it. */
internal fun tmdbPath(url: String?): String? {
    val rest = url?.substringAfter("image.tmdb.org/t/p/", "")?.takeIf { it.isNotEmpty() } ?: return null
    return rest.substringAfter('/', "").takeIf { it.isNotEmpty() }?.let { "/$it" }
}

// ----- on screen --------------------------------------------------------------------------------------

/**
 * The cards' menus over the screen they were opened on ([GlassDialog]: the eyebrow, the heading, the choices, the
 * first focused), and the quiet line after a refused mark. Last in MainActivity's composition, over the pages and
 * the player, so a menu of a person's page over the player shows too; the shots' stage draws it as well.
 */
@Composable
internal fun CardMenuHost(menus: CardMenus) {
    Box(Modifier.fillMaxSize()) {
        menus.shown?.let { menu ->
            key(menu) {
                GlassDialog(menu.title, menu.items.map { DialogChoice(it.label, hint = it.hint, icon = it.icon ?: it.choice.icon()) },
                    focusAt = menu.focusAt,
                    onPick = { index ->
                        menu.picked = true
                        menu.items.getOrNull(index)?.act?.invoke()
                    },
                    // What follows it (Elegir versión's next step), Back's step back, or the focus back on its card
                    onClose = { menus.gone(menu) },
                    eyebrow = menu.eyebrow)
            }
        }
        MenuNote(menus)
    }
}

/** The quiet line that says a mark did not reach Jellyfin, a pill at the screen's foot (look.md 8), gone by itself. */
@Composable
private fun MenuNote(menus: CardMenus) {
    val text = menus.note
    val said = menus.notes
    var shown by remember { mutableStateOf<String?>(null) }
    val alpha by animateFloatAsState(if (text != null) 1f else 0f, tween(240), label = "menu note")
    LaunchedEffect(said) {
        val line = menus.note ?: return@LaunchedEffect
        shown = line
        delay(NOTE_HOLD_MS)
        menus.quiet(said)
    }
    val line = shown ?: return
    Box(Modifier.fillMaxSize()) {
        // Vesper Home's say pill (HomeActivity.say): near-opaque dark glass inside a light hairline
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = (menus.noteBottom ?: NOTE_BOTTOM).dp).graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }.height(56.dp).drawBehind { rimmed(Color(0xF0141925), size.height / 2, Color(0x40FFFFFF), 2.dp.toPx()) }
            .padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
            BasicText(line, style = manrope(22, 600, Cinema.text), maxLines = 1)
        }
    }
}
