package com.vesper.tv.ui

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
import com.vesper.tv.games.Game
import com.vesper.tv.games.GameStart
import com.vesper.tv.games.StartFrom
import com.vesper.tv.games.Systems
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.episodeId
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.PutAside
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.Services
import com.vesper.tv.services.Whereabouts
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.LocalStyles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

/** How long the line that says a mark was not saved stays. */
private const val NOTE_HOLD_MS = 3200L

/** A line of a card's menu (Kodyfin's item menu; spec: Item menu), in the order a menu lists them. */
internal enum class Choice {
    RESUME, PLAY, RESTART, PAGE, SERIES, WATCH_ON, CONTINUE_ON, TRAILER, ADD_TO_LIST, REMOVE_FROM_LIST, MARK_WATCHED,
    MARK_UNWATCHED, HIDE_FROM_CONTINUE, HIDE_SERVICE_CARD,
    /** A title of the household's services: Ya la he visto (to the Trakt account's history too) and No me interesa. */
    SEEN_IT, NOT_INTERESTED,
    OPEN_APP, MOVE_APP, REMOVE_APP, SORT_APPS,
    /** Próximamente's: Avísame when what comes of the series reaches Vesper (live/Reminders.kt), or Quitar aviso. */
    REMIND, UNREMIND,
    /** A game of Juegos': Continuar (Jugar, never left), Desde el principio, Partidas and Eliminar de la tele. */
    GAME_CONTINUE, GAME_PLAY, GAME_RESTART, GAME_SAVES, GAME_DELETE,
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
 * - a film of Jellyfin's: Reproducir, or Reanudar and Desde el principio where it has a resume point; Ver ficha;
 *   Añadir a, or Quitar de, Mi lista; Marcar como vista or no vista; in Seguir viendo, Quitar de Seguir viendo;
 * - a series: Ver ficha, Mi lista, Marcar la serie como vista or no vista;
 * - an episode: its playing, Ir a la serie (not on the series' own page), Marcar como visto or no visto, and in
 *   Seguir viendo Quitar de Seguir viendo;
 * - a title of the household's services: Ver en <servicio> (as OK), Mi lista (kept on the device), Ya la he visto (never
 *   suggested again, and to the Trakt account's history while one is connected, as Kodyfin's) and No me interesa (not in
 *   Mi lista, where nothing is a suggestion);
 * - a service's card in Seguir viendo: Seguir en <servicio> (as OK) and Ocultar de Seguir viendo;
 * - an app of Inicio's row: Abrir, Mover, Quitar de Inicio (never the Play Store) and Ordenar en Ajustes;
 * - a series of Próximamente ([reminded] not null): Avísame, or Quitar aviso, after Ver ficha;
 * - a game of Juegos: Continuar or Jugar, Desde el principio, Partidas and Eliminar de la tele ([game]).
 *
 * Ver tráiler ([trailer]: where Vesper can open one) follows Ver ficha on a film or a series (Avísame first where it is
 * offered), and Ver en <servicio> on a service's title; never on an episode, nor on Seguir viendo's card of a service.
 */
internal object CardChoices {
    fun of(title: Title, at: MenuAt, favourite: Boolean, played: Boolean, saved: Boolean, resumable: Boolean,
           reminded: Boolean? = null, trailer: Boolean = false): List<Choice> {
        val trailers = Choice.TRAILER.takeIf { trailer && (title.kind == Kind.MOVIE || title.kind == Kind.SERIES) }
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
            else -> playing + listOfNotNull(Choice.PAGE, trailers, list, mark, hide)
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
}

/** A card's menu on show: the line over its heading, the heading, its lines, and the way back to the card. */
internal class CardMenu(val eyebrow: String, val title: String, val items: List<MenuItem>, val focusBack: () -> Unit)

internal class MenuItem(val choice: Choice, val label: String, val hint: String? = null, val act: () -> Unit)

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
    /** What opens a title's trailer (MainActivity's): a menu offers Ver tráiler only where there is one. */
    var trailer: ((Title) -> Unit)? = null

    fun show(menu: CardMenu) {
        shown = menu
    }

    fun closed(menu: CardMenu) {
        if (shown === menu) shown = null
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
    val choices = CardChoices.of(title, at, favourite, played, saved, resumable, reminded, trailer = trailer != null)
    val items = choices.map { choice ->
        MenuItem(choice, label(context, choice, title), hint(context, choice)) {
            when (choice) {
                Choice.RESUME -> actions.play(title.id, title.resumeSeconds)
                Choice.PLAY, Choice.RESTART -> actions.play(title.id, 0)
                Choice.PAGE -> actions.open(title)
                Choice.SERIES -> seriesOf(title)?.let(actions.open)
                Choice.WATCH_ON, Choice.CONTINUE_ON -> mark?.let { actions.outside(it, title.name) }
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
    Out.i("menu: a ${if (mark != null) "service's" else title.kind.name.lowercase()} card's, ${items.size} choices")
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

private fun label(context: Context, choice: Choice, title: Title?): String {
    val kind = title?.kind
    val service = title?.elsewhere?.serviceName.orEmpty()
    return when (choice) {
        Choice.RESUME -> context.getString(R.string.resume)
        Choice.PLAY -> context.getString(R.string.play)
        Choice.RESTART -> context.getString(R.string.restart)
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
                GlassDialog(menu.title, menu.items.map { DialogChoice(it.label, hint = it.hint) }, focusAt = 0,
                    onPick = { index -> menu.items.getOrNull(index)?.act?.invoke() },
                    onClose = {
                        menus.closed(menu)
                        menu.focusBack()
                    },
                    eyebrow = menu.eyebrow)
            }
        }
        MenuNote(menus)
    }
}

/** The quiet line that says a mark did not reach Jellyfin, at the top, gone by itself (as a page's MarkNote). */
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
        GlassPill(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) {
            BasicText(line, style = LocalStyles.current.notice, maxLines = 1)
        }
    }
}
