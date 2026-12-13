package com.vesper.tv.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.games.Access
import com.vesper.tv.games.CoreState
import com.vesper.tv.games.Cores
import com.vesper.tv.games.Game
import com.vesper.tv.games.GameDelete
import com.vesper.tv.games.GameStart
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Launch
import com.vesper.tv.games.Library
import com.vesper.tv.games.Pad
import com.vesper.tv.games.Pads
import com.vesper.tv.games.Play
import com.vesper.tv.games.PlayFailure
import com.vesper.tv.games.PlayProblem
import com.vesper.tv.games.Saves
import com.vesper.tv.games.StartFrom
import com.vesper.tv.games.Systems
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// Juegos' places, in board pixels (docs/redesign: Juegos)
private const val GAMES_BACKDROP = 760
private const val GAMES_TOP = 494
/** From a row's title to its covers (CardShape.SQUARE, room for a focused one's lift) and on to the next row's. */
private val GAMES_TITLE_TO_CARDS = CardShape.SQUARE.titleToCards
private val GAMES_ROW = GAMES_TITLE_TO_CARDS + CardShape.SQUARE.h + 42
private val GAMES_GAP = CardShape.SQUARE.gap
private const val ROWS_ABOVE = 1
private const val ROWS_BELOW = 2
private const val CONTINUE_MAX = 12
/** A deleted game's cards, and the rows it leaves empty, fade away this long before Juegos lists again without it... */
private const val FOLD_MS = 200
/** ...and the cards and rows after them move into their places this long, as the rows scroll. */
private const val SLIDE_MS = 280

/** A game's pictures as the rows draw them: its card's, its hero's, and where it was left (its newest automatic state's). */
internal data class GamePictures(val card: String? = null, val hero: String? = null, val saved: String? = null)

/** A saved moment as Partidas draws it: the moment, and its picture's address. */
internal data class ShownSlot(val slot: Saves.Slot, val picture: String?)

/**
 * Juegos as drawn: whether Vesper may read the folder, the games, when each was last left ([played], by key) and how
 * many moments each has kept ([slots]), the pictures, the pads connected, and each core's state.
 */
internal class JuegosData(
    val access: Access,
    val library: Library?,
    val played: Map<String, Long> = emptyMap(),
    val slots: Map<String, List<ShownSlot>> = emptyMap(),
    val pictures: Map<String, GamePictures> = emptyMap(),
    val pads: List<Pad> = emptyList(),
    val cores: Map<String, CoreState> = emptyMap(),
)

/** A row of Juegos: Seguir jugando, or a console's games. */
internal class GameRow(val key: String, val label: String, val games: List<Game>, val continuing: Boolean = false)

/** The rows: Seguir jugando (the games left last, newest first), then a row per console in Kodyfin's order. */
internal fun gameRows(continueLabel: String, library: Library?, played: Map<String, Long>): List<GameRow> {
    val games = library?.games.orEmpty()
    val rows = ArrayList<GameRow>()
    val continuing = games.filter { played[it.key] != null }.sortedByDescending { played[it.key] }.take(CONTINUE_MAX)
    if (continuing.isNotEmpty()) rows += GameRow("continue", continueLabel, continuing, true)
    for ((system, list) in games.groupBy { it.system }.entries.sortedBy { Systems.order(it.key) }) {
        val entry = Systems.BY_KEY[system] ?: continue
        val label = if (entry.maker == entry.name) entry.name else "${entry.maker} · ${entry.name}"
        rows += GameRow(system, label, list)
    }
    return rows
}

/**
 * The row that takes the focus when its row is gone ([gone]: a game deleted, the last of its row): the next of the rows
 * drawn [before] that is still there [now], else the nearest one before it; the first row when nothing is known of it.
 */
internal fun rowInPlaceOf(gone: String, before: List<String>, now: List<String>): String? {
    val at = before.indexOf(gone)
    if (at >= 0) {
        before.drop(at + 1).firstOrNull { it in now }?.let { return it }
        before.take(at).lastOrNull { it in now }?.let { return it }
    }
    return now.firstOrNull()
}

/** The rows' keys as last drawn: no state, read only as the rows change, to tell which row took a gone one's place. */
private class DrawnRows(var keys: List<String>)

/**
 * How Juegos deletes a game (GamesKeeper's; the shots' own): what its confirmation says ([ask]), then the deletion itself
 * ([delete]: the game, its saves too, after how many ms), which goes on whatever screen shows meanwhile.
 */
internal class GameDeletion(val ask: suspend (Game) -> GamesKeeper.DeleteAsk,
                            val delete: (Game, Boolean, Long) -> Deferred<GamesKeeper.DeleteOutcome>)

/**
 * Juegos (docs/redesign: Juegos): the household's games played inside Vesper. A hero for the game in focus (Continuar,
 * Desde el principio, Partidas, where it was left and how to pause), Seguir jugando, then a row per console. It draws
 * what was kept at once, and the folder is read again in the background as it opens (GamesKeeper).
 */
@Composable
fun JuegosScreen(refresh: Int, onPlay: (Launch) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { GamesKeeper.load(context.applicationContext) }
    // A pass as Juegos opens, and as Vesper comes back (from Android's page for All files access, say)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) GamesKeeper.scan() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val library by GamesKeeper.library.collectAsState()
    val access by GamesKeeper.access.collectAsState()
    val pictures by GamesKeeper.pictures.collectAsState()
    val cores by Cores.all.collectAsState()
    // What each game has kept: read off the main thread when the games or their pictures change, and after a game
    val kept by produceState(Triple(emptyMap<String, Long>(), emptyMap<String, List<ShownSlot>>(), emptyMap<String, GamePictures>()),
        library, pictures, refresh) {
        val games = library?.games ?: return@produceState
        value = withContext(Dispatchers.IO) { keptOf(context, games) }
    }
    // The pads beside the clock, read every few seconds while Juegos shows
    val pads by produceState(emptyList<Pad>()) {
        while (true) {
            value = withContext(Dispatchers.Default) { runCatching { Pads.connected(context) }.getOrDefault(emptyList()) }
            delay(5_000)
        }
    }
    var problem by remember { mutableStateOf<Pair<String, PlayProblem>?>(null) }
    var starting by remember { mutableStateOf<String?>(null) }
    val deletion = remember {
        GameDeletion({ game -> GamesKeeper.ask(game) }, { game, saves, after -> GamesKeeper.delete(context, game, saves, after) })
    }
    val data = JuegosData(access, library, kept.first, kept.second, kept.third, pads, cores)
    JuegosContent(data, starting, problem, deletion,
        onStart = { start ->
            if (starting != null) return@JuegosContent
            starting = start.game.key
            problem = null
            scope.launch {
                try {
                    val launch = Play.prepare(context, start)
                    onPlay(launch)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: PlayFailure) {
                    problem = start.game.key to failed.problem
                } catch (failed: Exception) {
                    Out.failure("games: not started", failed)
                    problem = start.game.key to PlayProblem.NO_FILE
                } finally {
                    starting = null
                }
            }
        },
        onPermission = { openAllFilesAccess(context) },
        onPlace = onPlace, onBack = onBack)
}

/** When each game was last left, how many moments it keeps, and its pictures' addresses (the files Vesper keeps). */
private fun keptOf(context: Context, games: List<Game>): Triple<Map<String, Long>, Map<String, List<ShownSlot>>, Map<String, GamePictures>> {
    val root = GamesKeeper.root()
    val played = HashMap<String, Long>()
    val slots = HashMap<String, List<ShownSlot>>()
    val pictures = HashMap<String, GamePictures>()
    for (game in games) {
        val folder = Saves.folder(root, game.saveKey)
        val left = Saves.lastPlayed(folder)
        if (left != null) played[game.key] = left
        val moments = if (folder.isDirectory) Saves.slots(folder) else emptyList()
        if (moments.isNotEmpty()) slots[game.key] = moments.map { ShownSlot(it, it.picture?.let { file -> fileAddress(file) + "?v=" + it.at }) }
        val (card, hero) = GamesKeeper.picturesOf(context, game.key)
        val saved = left?.let { File(folder, Saves.AUTO + ".png").takeIf { it.isFile } }
        pictures[game.key] = GamePictures(card?.let(::fileAddress), hero?.let(::fileAddress), saved?.let { fileAddress(it) + "?v=$left" })
    }
    return Triple(played, slots, pictures)
}

private fun fileAddress(file: File) = Uri.fromFile(file).toString()

/** Android's All files access for Vesper: its own page where the TV has one, else Vesper's app page. */
internal fun openAllFilesAccess(context: Context) {
    val tries = listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)),
    )
    for (intent in tries) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
    Out.i("games: no page for All files access")
}

private enum class GamesZone { BUTTONS, ROWS }

/** The hero's buttons, each with its own focus, so the focus stays on one as others come and go (a game never left). */
private enum class HeroButton { PLAY, RESTART, SAVES, DELETE }

/** The keys that move the focus, which wait while a deleted game's card fades away. */
private val MOVES = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

/**
 * Juegos as drawn from what it is given (the shots draw it so). Up and Down go by hand between the hero's buttons and
 * the rows (Compose's search would skip the rows faded away above the focus), Left at the start of each opens the rail.
 * OK held on a game opens its menu. Its Eliminar de la tele, as the hero's Eliminar, asks first (Cancelar focused); then
 * the game's cards and the rows it leaves empty fade away, Juegos lists again in place, the rows after them move into
 * their places and the focus goes to the game now in its place (Kodyfin's retro study, Deleting a game).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun JuegosContent(data: JuegosData, starting: String?, problem: Pair<String, PlayProblem>?, deletion: GameDeletion,
                           onStart: (GameStart) -> Unit, onPermission: () -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    val scope = rememberCoroutineScope()
    val rows = remember(data.library, data.played, data.access) {
        if (data.access == Access.MISSING) emptyList() else gameRows(context.getString(R.string.games_row_continue), data.library, data.played)
    }
    val permission = remember { FocusRequester() }
    val rowFocus = remember { HashMap<String, RowFocus>() }
    val rowStates = remember { HashMap<String, LazyListState>() }
    val buttons = remember { HeroButton.entries.associateWith { FocusRequester() } }
    val root = remember { FocusRequester() }
    var zone by remember { mutableStateOf(GamesZone.BUTTONS) }
    var button by remember { mutableStateOf(HeroButton.PLAY) }
    var focusedRowKey by remember { mutableStateOf<String?>(null) }
    var focusedGame by remember { mutableStateOf<Game?>(null) }
    var restedGame by remember { mutableStateOf<Game?>(null) }
    var atEdge by remember { mutableStateOf(true) }
    var atEnd by remember { mutableStateOf(false) }
    var railOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var onRoot by remember { mutableStateOf(false) }
    var partidas by remember { mutableStateOf<Game?>(null) }
    /** The game whose deletion was asked for (its menu's Eliminar de la tele, the hero's Eliminar), and what its confirmation says. */
    var deleteWanted by remember { mutableStateOf<Game?>(null) }
    var deleteAsk by remember { mutableStateOf<GamesKeeper.DeleteAsk?>(null) }
    /** The game being deleted: its cards and the rows it leaves empty fade away before Juegos lists again without it. */
    var leaving by remember { mutableStateOf<String?>(null) }
    // The focused row by its key; once a deletion took it (its last game), the row now in its place
    val rowKeys = remember(rows) { rows.map { it.key } }
    val drawn = remember { DrawnRows(rowKeys) }
    val focusedKey = focusedRowKey.let { wanted ->
        when {
            wanted == null -> rowKeys.firstOrNull()
            wanted in rowKeys -> wanted
            else -> rowInPlaceOf(wanted, drawn.keys, rowKeys)
        }
    }
    SideEffect {
        drawn.keys = rowKeys
        if (focusedRowKey != focusedKey) focusedRowKey = focusedKey
    }
    val focusedRow = rowKeys.indexOf(focusedKey).coerceAtLeast(0)
    val rested = restedGame ?: focusedGame
    // The game the focus rested on; once it is gone (deleted), the one now in its place in its row
    val subject = rows.takeIf { it.isNotEmpty() }?.let { shown ->
        rested?.let { wanted -> data.library?.games?.firstOrNull { it.key == wanted.key } }
            ?: shown.getOrNull(focusedRow)?.let { row ->
                row.games.getOrNull((rowFocus[row.key]?.current ?: 0).coerceIn(0, maxOf(row.games.lastIndex, 0)))
            }
            ?: shown.first().games.firstOrNull()
    }
    val hasSave = subject != null && data.played[subject.key] != null
    val hasSlots = subject != null && !data.slots[subject.key].isNullOrEmpty()
    val shownButtons = listOfNotNull(HeroButton.PLAY, HeroButton.RESTART.takeIf { hasSave }, HeroButton.SAVES.takeIf { hasSlots },
        HeroButton.DELETE)

    fun focusRow(index: Int) {
        val row = rows.getOrNull(index) ?: return
        focusedRowKey = row.key
        if (rowFocus[row.key]?.restore() != true) scope.launch {
            awaitFrame()
            rowFocus[row.key]?.restore()
        }
    }

    fun focusButton(which: HeroButton) {
        runCatching { buttons.getValue(if (which in shownButtons) which else HeroButton.PLAY).requestFocus() }
    }

    fun focusBack() {
        when {
            partidas != null || deleteWanted != null -> Unit
            data.access == Access.MISSING -> runCatching { permission.requestFocus() }
            rows.isEmpty() || subject == null -> runCatching { root.requestFocus() }
            zone == GamesZone.BUTTONS -> focusButton(button)
            // Its card fades away: the focus waits on the page until Juegos lists again
            leaving != null -> runCatching { root.requestFocus() }
            else -> focusRow(focusedRow)
        }
    }

    fun goUp() {
        when (zone) {
            GamesZone.ROWS -> if (focusedRow > 0) focusRow(focusedRow - 1) else focusButton(button)
            // The top: the clock's capsule's mark while a song is queued
            GamesZone.BUTTONS -> CapsuleKeys.reach()
        }
    }

    fun goDown() {
        when (zone) {
            // The rows rest under the hero from their first: Down goes to it
            GamesZone.BUTTONS -> focusRow(0)
            GamesZone.ROWS -> if (focusedRow < rows.lastIndex) focusRow(focusedRow + 1)
        }
    }

    /** A game's deletion asked for: never while it plays; else its confirmation, once what it frees is read. */
    fun askDelete(game: Game) {
        if (deleteWanted != null || leaving != null) return
        if (starting == game.key || GameKeys.run?.launch?.game?.key == game.key) {
            menus.say(context.getString(R.string.games_delete_playing))
            return
        }
        deleteWanted = game
        scope.launch {
            val ask = try {
                deletion.ask(game)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("games: a deletion not asked", failed)
                null
            }
            if (deleteWanted?.key != game.key) return@launch
            if (ask != null) {
                deleteAsk = ask
            } else {
                deleteWanted = null
                focusBack()
            }
        }
    }

    /** Eliminar confirmed: the game's cards and the rows it empties fade, then it goes (its saves too with [saves]). */
    fun delete(ask: GamesKeeper.DeleteAsk, saves: Boolean) {
        val game = ask.game
        leaving = game.key
        val job = deletion.delete(game, saves, FOLD_MS.toLong())
        scope.launch {
            val outcome = try {
                job.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("games: a game not deleted", failed)
                null
            }
            leaving = null
            val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
            menus.say(if (outcome != null && outcome.failed == 0) {
                context.getString(R.string.games_deleted, game.title, GameDelete.sizeText(outcome.freed, locale))
            } else context.getString(R.string.games_delete_failed))
        }
    }

    // The focus is always somewhere here while Juegos is on top: on the page until it has games, then on the hero's
    // first button; back where it was as a game, a page, a menu, a sheet or a confirmation over it closes. While a
    // deleted game's card fades away it waits on the page, then goes to the game now in its place
    val sheetShown = partidas != null
    val menuShown = menus.shown != null
    val asked = deleteWanted != null
    val settled = leaving == null
    LaunchedEffect(holding, onRoot, covered, rows.isEmpty(), subject == null, sheetShown, data.access, menuShown, asked, settled) {
        if (covered || sheetShown || menuShown || asked) return@LaunchedEffect
        if (holding && !(onRoot && settled && rows.isNotEmpty() && subject != null)) return@LaunchedEffect
        awaitFrame()
        focusBack()
    }
    // A button gone (a game with no save) leaves the focus on the first
    LaunchedEffect(shownButtons) {
        if (zone == GamesZone.BUTTONS && button !in shownButtons) {
            button = HeroButton.PLAY
            if (!covered && !sheetShown && !menuShown && !asked) focusButton(HeroButton.PLAY)
        }
    }
    // The hero tells the first game at once, then a game only once the focus rests on it (Inicio's rule)
    LaunchedEffect(focusedGame) {
        if (restedGame != null) delay(HERO_REST_MS)
        restedGame = focusedGame
    }
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.gamesScrims(look, density.density) }
    }
    // The rows move only here: the focused one's title to the first row's place; at rest under the hero's buttons
    val scroll = remember { Animatable(0f) }
    val scrolledRow = if (zone == GamesZone.ROWS) focusedRow else 0
    LaunchedEffect(scrolledRow) {
        scroll.animateTo(scrolledRow * GAMES_ROW.toFloat(), tween(SLIDE_MS, easing = FastOutSlowInEasing))
    }
    val pivotSpec = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen || sheetShown || deleteAsk != null) return@onPreviewKeyEvent false
            // While a deleted game's card fades away the focus stays put
            if (leaving != null && event.key in MOVES) return@onPreviewKeyEvent true
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.DirectionLeft -> if (atEdge || rows.isEmpty() || subject == null) {
                    railOpen = true
                    true
                } else false
                Key.DirectionRight -> atEnd || rows.isEmpty()
                Key.DirectionUp -> {
                    if (rows.isNotEmpty()) goUp()
                    true
                }
                Key.DirectionDown -> {
                    if (rows.isNotEmpty()) goDown()
                    true
                }
                else -> false
            }
        }
        .onFocusChanged {
            holding = it.hasFocus
            onRoot = it.isFocused
        }
        .focusRequester(root)
        .focusable()
    ) {
        val heroPicture = subject?.let { data.pictures[it.key] }?.let { it.hero ?: it.card }
        // A game with no picture lets the last one fade away rather than tell another game's
        var lastPicture by remember { mutableStateOf<String?>(null) }
        if (heroPicture != null) lastPicture = heroPicture
        val pictureShown by animateFloatAsState(if (heroPicture != null) 1f else 0f, tween(300), label = "hero")
        Box(Modifier.fillMaxWidth().height(GAMES_BACKDROP.dp).graphicsLayer {
            alpha = pictureShown
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) { HeroBackdrop(lastPicture) }
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((GAMES_BACKDROP + 4).dp))
        }

        when {
            data.access == Access.MISSING -> NoAccess(permission, onPermission)
            data.library != null && data.library.games.isEmpty() -> NoGames()
            subject != null -> {
                GameHero(subject, data)
                // Continuar (or Jugar), Desde el principio, Partidas (docs/redesign: Juegos' .btn) and Eliminar
                Row(Modifier.offset(GUTTER.dp, 350.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    fun Modifier.button(which: HeroButton) = focusRequester(buttons.getValue(which)).onFocusChanged {
                        if (it.isFocused) {
                            zone = GamesZone.BUTTONS
                            button = which
                            atEdge = which == shownButtons.first()
                            atEnd = which == shownButtons.last()
                        }
                    }
                    PillButton(stringResource(if (hasSave) R.string.games_continue else R.string.games_play), Icons.play,
                        onClick = { onStart(GameStart(subject, if (hasSave) StartFrom.Left else StartFrom.Beginning)) },
                        modifier = Modifier.button(HeroButton.PLAY))
                    if (hasSave) {
                        PillButton(stringResource(R.string.games_from_start), Icons.restart,
                            onClick = { onStart(GameStart(subject, StartFrom.Beginning)) }, modifier = Modifier.button(HeroButton.RESTART))
                    }
                    if (hasSlots) {
                        PillButton(stringResource(R.string.games_saves), Icons.save, onClick = { partidas = subject },
                            modifier = Modifier.button(HeroButton.SAVES))
                    }
                    PillButton(stringResource(R.string.games_delete), Icons.trash, onClick = { askDelete(subject) },
                        modifier = Modifier.button(HeroButton.DELETE))
                }
                HeroLine(subject, data, starting, problem, Modifier.offset(GUTTER.dp, 434.dp))
            }
        }

        // Only the rows round the focus are composed, each in its place. The rows a deletion leaves empty fade away, and
        // those after them move into their places as the rows scroll. Each row is a keyed group of one loop with no
        // condition round it, so a row whose place changed keeps its state (its slot) and glides there
        val folding = leaving?.let { gone -> rows.filter { row -> row.games.all { it.key == gone } }.mapTo(HashSet()) { it.key } }.orEmpty()
        val near = rows.withIndex().filter { (index, _) -> index >= focusedRow - ROWS_ABOVE && index <= focusedRow + ROWS_BELOW }
        for ((index, row) in near) {
            key(row.key) {
                val slot = remember { Animatable(index.toFloat()) }
                LaunchedEffect(index) {
                    if (slot.targetValue != index.toFloat()) slot.animateTo(index.toFloat(), tween(SLIDE_MS, easing = FastOutSlowInEasing))
                }
                Box(Modifier
                    .fillMaxWidth()
                    .offset(y = (GAMES_TOP + index * GAMES_ROW).dp)
                    .graphicsLayer { translationY = ((slot.value - index) * GAMES_ROW - scroll.value).dp.toPx() }) {
                    Faded(shown = index >= scrolledRow && row.key !in folding) {
                        GamesRow(row, data, pivotSpec, rowFocus.getOrPut(row.key) { RowFocus() },
                            rowStates.getOrPut(row.key) { LazyListState() }, leaving,
                            onFocused = { card, game ->
                                zone = GamesZone.ROWS
                                focusedRowKey = row.key
                                focusedGame = game
                                atEdge = card == 0
                                atEnd = card == row.games.lastIndex
                            },
                            onClick = { game ->
                                onStart(GameStart(game, if (data.played[game.key] != null) StartFrom.Left else StartFrom.Beginning))
                            },
                            onLongClick = { game ->
                                menus.game(context, game, saved = data.played[game.key] != null, moments = !data.slots[game.key].isNullOrEmpty(),
                                    onStart = onStart, onSaves = { partidas = game }, onDelete = { askDelete(game) },
                                    focusBack = { focusBack() })
                            })
                    }
                }
            }
        }

        // The pad on the clock's capsule, before the time
        val pad = data.pads.firstOrNull()
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp), lead = if (pad != null) {
            { PadPart(pad) }
        } else null)
        partidas?.let { game ->
            PartidasSheet(game, data.slots[game.key].orEmpty(), onPick = { slot ->
                partidas = null
                onStart(GameStart(game, StartFrom.Moment(slot.state)))
            }, onClose = {
                partidas = null
                scope.launch {
                    awaitFrame()
                    focusBack()
                }
            })
        }
        // Eliminar's confirmation (Kodyfin's): the console over the game's name, what it frees; Cancelar first and focused,
        // then Eliminar and, where it has saves, Eliminar también las partidas, in red (look.md 8); once its card's menu has gone
        val ask = deleteAsk
        if (ask != null && !menuShown) key(ask) {
            val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
            val choices = listOfNotNull(DialogChoice(stringResource(R.string.games_delete_cancel)),
                DialogChoice(stringResource(R.string.games_delete), danger = true),
                DialogChoice(stringResource(R.string.games_delete_with_saves), danger = true).takeIf { ask.saves })
            GlassDialog(ask.game.title, choices, focusAt = 0,
                onPick = { index -> if (index >= 1) delete(ask, saves = ask.saves && index == 2) },
                onClose = {
                    deleteWanted = null
                    deleteAsk = null
                    scope.launch {
                        awaitFrame()
                        focusBack()
                    }
                },
                eyebrow = Systems.BY_KEY[ask.game.system]?.name.orEmpty().uppercase(),
                sub = stringResource(R.string.games_delete_sub, GameDelete.sizeText(ask.size, locale)),
                note = stringResource(R.string.games_delete_saves_kept).takeIf { ask.saves })
        }
        Rail(Place.GAMES, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.GAMES && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/** The hero's words (docs/redesign: Juegos): the console (and a free game's mark), the name, and who made it or its versions. */
@Composable
private fun GameHero(game: Game, data: JuegosData) {
    val styles = LocalStyles.current
    val look = LocalLook.current
    val system = Systems.BY_KEY[game.system]
    FadeSwap(game) { shown ->
        Box(Modifier.fillMaxWidth().height(GAMES_TOP.dp)) {
            val eyebrow = listOfNotNull(system?.name, stringResource(R.string.games_free).takeIf { shown.licence.isNotEmpty() })
                .joinToString(" · ").uppercase()
            BasicText(eyebrow, style = styles.eyebrow, maxLines = 1, modifier = Modifier.offset(GUTTER.dp, 112.dp))
            val big = shown.title.length <= 18
            BasicText(shown.title, style = if (big) gameTitle(look) else styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset((GUTTER - 6).dp, (if (big) 142 else 158).dp).width(1240.dp))
            val body = when {
                shown.author.isNotEmpty() && shown.licence.isNotEmpty() ->
                    stringResource(R.string.games_by_licence, shown.author, shown.licence)
                shown.versions.size > 1 -> stringResource(R.string.games_versions, shown.versions.joinToString(", ") { it.label })
                else -> null
            }
            body?.let {
                BasicText(it, style = styles.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(GUTTER.dp, 256.dp).width(720.dp))
            }
        }
    }
}

/** The board's .h-xl: the game's name at 88 px. */
private fun gameTitle(look: Look) = manrope(88, 750, look.text, line = 92, tracking = -0.03f)

/**
 * Under the buttons (docs/redesign: Juegos' .cap): where the game was left and that the PS button pauses it; while its
 * console's emulator comes, how far it is; why it could not start.
 */
@Composable
private fun HeroLine(game: Game, data: JuegosData, starting: String?, problem: Pair<String, PlayProblem>?, modifier: Modifier) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val system = Systems.BY_KEY[game.system]
    val core = system?.core
    val coreState = core?.let { data.cores[it] }
    val text = when {
        problem?.first == game.key -> when (problem.second) {
            PlayProblem.CORE_OFFLINE -> stringResource(R.string.games_core_offline, system?.name.orEmpty())
            PlayProblem.CORE_BROKEN, PlayProblem.NO_CORE -> stringResource(R.string.games_core_broken, system?.name.orEmpty())
            PlayProblem.NO_ACCESS -> stringResource(R.string.games_no_access_title)
            PlayProblem.NO_FILE -> stringResource(R.string.games_no_file, game.title)
            PlayProblem.NOT_OFFERED -> stringResource(R.string.games_not_offered, system?.name.orEmpty())
        }
        coreState is CoreState.Downloading && (starting == game.key || starting == null) -> if (coreState.progress < 0f) {
            stringResource(R.string.games_core_fetching_start, system?.name.orEmpty())
        } else stringResource(R.string.games_core_fetching, system?.name.orEmpty(), (coreState.progress * 100).roundToInt())
        starting == game.key -> stringResource(R.string.games_opening)
        else -> {
            val left = data.played[game.key]
            val where = if (left != null) stringResource(R.string.games_saved_when, spokenWhen(context, left))
                else stringResource(R.string.games_not_started)
            where + " · " + stringResource(R.string.games_pause_hint)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // Vesper's loading mark while the game is prepared (its core on its way), past its first 400 ms
        if (starting == game.key) {
            LoadingMark(true, size = MarkSize.SMALL)
            Spacer(Modifier.width(12.dp))
        }
        BasicText(text, style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(1400.dp))
    }
}

/** "hoy a las 21:14", "ayer a las 21:14", "el martes a las 21:14", "el 4 de diciembre": when a moment was saved. */
internal fun spokenWhen(context: Context, at: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val moment = Instant.ofEpochMilli(at).atZone(zone)
    val days = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay() - moment.toLocalDate().toEpochDay()
    val time = "%02d:%02d".format(moment.hour, moment.minute)
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    return when {
        days <= 0 -> context.getString(R.string.games_today_at, time)
        days == 1L -> context.getString(R.string.games_yesterday_at, time)
        days < 7 -> context.getString(R.string.games_weekday_at, moment.dayOfWeek.getDisplayName(TextStyle.FULL, locale), time)
        else -> context.getString(R.string.games_on_date, moment.dayOfMonth, moment.month.getDisplayName(TextStyle.FULL, locale))
    }
}

/**
 * A row of Juegos: its name and how many, then its covers, square as every cover is (CardShape.SQUARE; Juegos' board drew
 * 220). The card of the game being deleted ([leaving]) fades away; once it is gone, the cards after it move into their places.
 */
@Composable
private fun GamesRow(row: GameRow, data: JuegosData, pivot: BringIntoViewSpec, focus: RowFocus, state: LazyListState,
                     leaving: String?, onFocused: (Int, Game) -> Unit, onClick: (Game) -> Unit, onLongClick: (Game) -> Unit) {
    Box(Modifier.fillMaxWidth().height(GAMES_ROW.dp)) {
        RowTitle(row.label, note = if (row.continuing) null else pluralStringResource(R.plurals.games_count, row.games.size, row.games.size))
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = state,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (GAMES_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(GAMES_GAP.dp),
            ) {
                itemsIndexed(row.games, key = { _, game -> game.key }) { index, game ->
                    val pictures = data.pictures[game.key]
                    // Seguir jugando shows where each was left; a console's row the game's own picture
                    val picture = if (row.continuing) pictures?.saved ?: pictures?.card else pictures?.card
                    val shown by animateFloatAsState(if (game.key == leaving) 0f else 1f, tween(FOLD_MS, easing = FastOutSlowInEasing),
                        label = "leaving")
                    GameCard(game, picture, focus.card(index, row.games.size).liftedItem().leavingFade(state, index, GAMES_GAP.dp)
                        .animateItem(fadeInSpec = null, placementSpec = tween(SLIDE_MS, easing = FastOutSlowInEasing), fadeOutSpec = null)
                        .graphicsLayer {
                            alpha = shown
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                        { onFocused(index, game) }, { onClick(game) }, { onLongClick(game) })
                }
            }
        }
    }
}

/**
 * A game's card (docs/redesign: Juegos' .card and .chn): its picture with the console and the name over its shade;
 * one with no picture is a plate in the page's own look, the pad's mark and its name (no tone, as Kodyfin's). OK held
 * opens its menu.
 */
@Composable
private fun GameCard(game: Game, picture: String?, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                     onLongClick: () -> Unit) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val shade = remember(scale) { Baked.shade(CardShape.SQUARE, scale) }
    val system = Systems.BY_KEY[game.system]?.name.orEmpty()
    val onArt = picture != null
    LiftCard(CardShape.SQUARE, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(picture, CardShape.SQUARE.w * 2, CardShape.SQUARE.h * 2, it) },
        overlay = {
            if (onArt) {
                Spacer(Modifier.matchParentSize().drawBehind {
                    drawImage(shade, dstOffset = IntOffset(0, size.height.roundToInt() - shade.height),
                        dstSize = IntSize(size.width.roundToInt(), shade.height))
                })
            } else {
                Icon(Icons.game, look.quiet, size = 34.dp, modifier = Modifier.padding(start = 18.dp, top = 18.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 14.dp, bottom = 20.dp)) {
                BasicText(system.uppercase(), style = cardSystemStyle(look, onArt), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                BasicText(game.title, style = cardNameStyle(look, onArt), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        })
}

/** The card's console (.chn small) and name (.chn at 22 px): white with a soft shadow on a picture, the page's text on a plate. */
private fun cardSystemStyle(look: Look, onArt: Boolean) =
    manrope(14, 650, if (onArt) Look.Dark.body else look.meta, line = 16, tracking = 0.1f)

private fun cardNameStyle(look: Look, onArt: Boolean) = manrope(22, 720, if (onArt) Look.Dark.text else look.text, line = 26, tracking = -0.01f)
    .let { if (onArt) it.copy(shadow = Shadow(Look.Dark.shade, Offset(0f, 2f), 12f)) else it }

/**
 * The pad on the clock's capsule (docs/redesign: Juegos' glass pill, now part of the capsule): "DualSense · 80 %", its
 * name alone where Android does not know its battery.
 */
@Composable
internal fun PadPart(pad: Pad) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.game, look.text, size = 22.dp)
        val text = pad.battery?.let { stringResource(R.string.games_pad_battery, pad.name, it) } ?: pad.name
        BasicText(text, style = styles.pill.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(560), fontSize = styles.pill.fontSize * 19f / 20f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 360.dp))
    }
}

/** Without All files access Juegos cannot read the folder: said plainly, with the way to Android's permission. */
@Composable
private fun NoAccess(focus: FocusRequester, onPermission: () -> Unit) {
    val styles = LocalStyles.current
    Column(Modifier.offset(GUTTER.dp, 140.dp).width(1100.dp)) {
        BasicText(stringResource(R.string.games_no_access_title), style = styles.title, maxLines = 2)
        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.games_no_access_note), style = styles.body, modifier = Modifier.width(900.dp))
        Spacer(Modifier.height(32.dp))
        PillButton(stringResource(R.string.games_open_permission), Icons.gear, onClick = onPermission,
            modifier = Modifier.focusRequester(focus))
    }
}

/** An empty Juegos: where the games go. */
@Composable
private fun NoGames() {
    val styles = LocalStyles.current
    Column(Modifier.offset(GUTTER.dp, 140.dp)) {
        BasicText(stringResource(R.string.games_empty_title), style = styles.title, maxLines = 1)
        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.games_empty_note), style = styles.body, modifier = Modifier.width(900.dp))
    }
}

/**
 * Partidas (docs/redesign: Juegos' third button): the game's saved moments over the dimmed page, each a picture of
 * that moment with when it was saved, the newest first. OK starts the game from it; Back closes.
 */
@Composable
private fun PartidasSheet(game: Game, list: List<ShownSlot>, onPick: (Saves.Slot) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val first = remember { FocusRequester() }
    val sheet = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
        awaitFrame()
        // On its first moment; on the sheet itself when none is left, so Back still closes it
        if (list.isEmpty() || runCatching { first.requestFocus() }.isFailure) runCatching { sheet.requestFocus() }
    }
    Box(Modifier
        .fillMaxSize()
        .graphicsLayer { alpha = appear.value }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.key != Key.Back) return@onPreviewKeyEvent event.key == Key.DirectionUp || event.key == Key.DirectionDown
            if (event.type == KeyEventType.KeyDown) onClose()
            true
        }
        .focusRequester(sheet)
        .focusable()) {
        Column(Modifier.offset(GUTTER.dp, 112.dp)) {
            BasicText(stringResource(R.string.games_saves_eyebrow).uppercase(), style = styles.eyebrow, maxLines = 1)
            Spacer(Modifier.height(14.dp))
            BasicText(game.title, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(1400.dp))
            Spacer(Modifier.height(14.dp))
            BasicText(stringResource(R.string.games_saves_note), style = styles.body, maxLines = 1)
        }
        LazyRow(Modifier.fillMaxWidth().offset(y = (330 - LIFT_ROOM_TOP).dp),
            contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(CardShape.LAND.gap.dp)) {
            itemsIndexed(list, key = { _, shown -> shown.slot.state.path }) { index, shown ->
                Column(Modifier.liftedItem()) {
                    LiftCard(CardShape.LAND, onClick = { onPick(shown.slot) },
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                        art = { Picture(shown.picture, CardShape.LAND.w, CardShape.LAND.h, it) })
                    Spacer(Modifier.height(14.dp))
                    BasicText(slotName(context, shown.slot), style = styles.captionStrong, maxLines = 1)
                    BasicText(spokenWhen(context, shown.slot.at), style = styles.caption, maxLines = 1)
                }
            }
        }
    }
}
