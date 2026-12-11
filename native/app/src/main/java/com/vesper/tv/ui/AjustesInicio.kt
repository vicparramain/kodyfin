package com.vesper.tv.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.TvListings
import com.vesper.tv.daily.AiRows
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Libraries
import com.vesper.tv.jellyfin.LibraryPrefs
import com.vesper.tv.resumen.ResumenKeeper
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.Motion

/**
 * Ajustes › Inicio as the device keeps it (Kodyfin's row_<name> switches and the carousel's 15 s): the rows
 * hidden, the household's order of the rows (Vesper's own: Kodyfin had none), and whether the carousel moves
 * on by itself. Inicio reads them as it lists its rows (a hidden row asks for nothing) and loads its rows
 * again when one changes ([version]); the carousel follows its switch at once.
 */
object InicioPrefs {
    /**
     * The rows a switch can hide, in Inicio's first order (the household's, approved on 8 December 2026: Seguir viendo,
     * Recomendado en YouTube (Kodyfin's place for it, under Seguir viendo; asked for on 11 December 2026), Top 10, Elegidas para ti, Porque viste, the first themed row, Ahora en directo, Recomendado para ti, the new films and
     * series, Seguir escuchando, the second themed row, Explorar por género, De tus géneros, Próximamente, Seguir jugando,
     * the third themed row, Termina la saga, Bibliotecas and a row per library). Seguir viendo always shows.
     */
    val ROWS = listOf(InicioRows.YOUTUBE, InicioRows.TOP10, AiRows.CHOSEN_KEY, InicioRows.BECAUSE, AiRows.THEMED_KEY, InicioRows.LIVE,
        InicioRows.RECOMMENDED, InicioRows.MOVIES, InicioRows.SERIES, InicioRows.LISTENING, InicioRows.GENRES,
        InicioRows.UNWATCHED, InicioRows.UPCOMING, InicioRows.GAMES, InicioRows.SAGA, Libraries.TILES_KEY, Libraries.ROWS_KEY)

    /** Inicio's rows in their first order (Server.inicio's): what Ajustes lists and moves. */
    val ORDER: List<String> get() = listOf(CONTINUE) + ROWS

    /** Inicio's order until 8 December 2026, which an order saved then was moved from (the rows placed by hand). */
    private val FORMER = listOf("continue", "top10", "picks", "because", "themed", "movies", "series", "upcoming", "saga")

    const val CONTINUE = InicioRows.CONTINUE

    private const val FILE = "inicio"
    private const val HIDDEN = "hidden"
    private const val ORDERED = "order"
    private const val MOVED = "moved"
    private const val ADVANCE = "carousel_advance"
    private const val BY_HOUR = "by_hour"

    private var loaded = false
    private var hiddenRows by mutableStateOf(emptySet<String>())
    private var orderKeys by mutableStateOf(emptyList<String>())
    private var movedKeys by mutableStateOf(emptySet<String>())
    private var advance by mutableStateOf(true)
    private var hourly by mutableStateOf(true)
    /** Changes as a row is hidden, shown or moved, so Inicio lists its rows again. */
    var version by mutableIntStateOf(0)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context) = synchronized(this) {
        if (loaded) return@synchronized
        val prefs = prefs(context)
        hiddenRows = prefs.getString(HIDDEN, null).orEmpty().split(',').filter { it in ROWS }.toSet()
        orderKeys = prefs.getString(ORDERED, null).orEmpty().split(',').filter { it.isNotBlank() }
        // An order saved before the rows placed by hand were kept: those the household moved from Inicio's order of then
        movedKeys = prefs.getString(MOVED, null)?.split(',')?.filter { it.isNotBlank() }?.toSet()
            ?: RowOrder.moved(orderKeys, FORMER)
        advance = prefs.getBoolean(ADVANCE, true)
        hourly = prefs.getBoolean(BY_HOUR, true)
        loaded = true
    }

    /** The rows hidden. */
    fun hidden(context: Context): Set<String> {
        load(context)
        return hiddenRows
    }

    fun setHidden(context: Context, row: String, hidden: Boolean) {
        load(context)
        val rows = if (hidden) hiddenRows + row else hiddenRows - row
        if (rows == hiddenRows) return
        hiddenRows = rows
        prefs(context).edit().putString(HIDDEN, ROWS.filter { it in rows }.joinToString(",")).apply()
        version++
    }

    /**
     * Every row's key in the household's order ([RowOrder.effective]): the rows they placed by hand where they put them,
     * the others in Inicio's own order (a row new since in its place there).
     */
    fun order(context: Context): List<String> {
        load(context)
        return RowOrder.effective(orderKeys, movedKeys, ORDER)
    }

    /** The rows the household placed by hand (Mover): Inicio según la hora leaves them where they are. */
    fun pinned(context: Context): Set<String> {
        load(context)
        return movedKeys
    }

    /** The order as Mover left it, [moved] placed by hand. */
    fun setOrder(context: Context, keys: List<String>, moved: String) {
        load(context)
        if (keys == order(context)) return
        orderKeys = keys
        movedKeys = movedKeys + moved
        prefs(context).edit().putString(ORDERED, keys.joinToString(",")).putString(MOVED, movedKeys.joinToString(",")).apply()
        version++
    }

    /** Whether Inicio's rows follow the time of day (Inicio según la hora, [HourOrder]): on until switched off. */
    fun byHour(context: Context): Boolean {
        load(context)
        return hourly
    }

    fun setByHour(context: Context, on: Boolean) {
        load(context)
        if (on == hourly) return
        hourly = on
        prefs(context).edit().putBoolean(BY_HOUR, on).apply()
        version++
    }

    /** Whether the carousel moves on to the next pick after 15 s with no key (Kodyfin's one exception). */
    fun advances(context: Context): Boolean {
        load(context)
        return advance
    }

    fun setAdvances(context: Context, on: Boolean) {
        load(context)
        advance = on
        prefs(context).edit().putBoolean(ADVANCE, on).apply()
    }
}

/** The household's order of Inicio's rows, pure (RowOrderTest). */
object RowOrder {
    /**
     * The order Inicio shows: the rows the household placed by hand ([pinned]) where [saved] has them, and the others in
     * [first]'s order in the places left. So Inicio's own order, when it changes, moves every row but those.
     */
    fun effective(saved: List<String>, pinned: Set<String>, first: List<String>): List<String> {
        val arranged = arrange(saved, first)
        val free = first.filter { it !in pinned }.iterator()
        return arranged.map { if (it in pinned) it else free.next() }
    }

    /**
     * The rows moved by hand in [saved] from [former] (the order it was moved from): the fewest that, taken out, leave the
     * rest in [former]'s order (the rows not in a longest common subsequence of both).
     */
    fun moved(saved: List<String>, former: List<String>): Set<String> {
        val kept = saved.filter { it in former }.distinct()
        if (kept.isEmpty()) return emptySet()
        val at = kept.map { former.indexOf(it) }
        // The longest run of rows still in [former]'s order: its rows were not moved
        val length = IntArray(at.size) { 1 }
        val previous = IntArray(at.size) { -1 }
        for (i in at.indices) for (j in 0 until i) {
            if (at[j] < at[i] && length[j] + 1 > length[i]) {
                length[i] = length[j] + 1
                previous[i] = j
            }
        }
        val still = HashSet<String>()
        var i = length.indices.maxByOrNull { length[it] } ?: return emptySet()
        while (i >= 0) {
            still += kept[i]
            i = previous[i]
        }
        return kept.toSet() - still
    }

    /**
     * The household's order: the [saved] keys Inicio still has, in their order, and each of [first] they
     * lack (a row new since) right after the row it follows in [first], or first of all.
     */
    fun arrange(saved: List<String>, first: List<String>): List<String> {
        val result = saved.filter { it in first }.distinct().toMutableList()
        first.forEachIndexed { index, key ->
            if (key in result) return@forEachIndexed
            val before = first.subList(0, index).lastOrNull { it in result }
            result.add(if (before == null) 0 else result.indexOf(before) + 1, key)
        }
        return result
    }

    /**
     * [rows], in Inicio's first order, as [order] puts their keys. A key of several rows of a day
     * ("themed:2") goes by its part before the colon, and only its first row moves with it: the others keep
     * their places among the rows, as Inicio spreads them (the themed rows after Porque viste, Series and
     * Próximamente). A row whose key [order] lacks stays right after the row it follows.
     */
    fun <T> sort(rows: List<T>, order: List<String>, key: (T) -> String): List<T> {
        var last = -1.0
        val placed = HashSet<String>()
        val ranked = rows.map { row ->
            val stem = key(row).substringBefore(':')
            val at = if (placed.add(stem)) order.indexOf(stem) else -1
            last = if (at >= 0) at.toDouble() else last + .001
            row to last
        }
        return ranked.sortedBy { it.second }.map { it.first }
    }
}

/** Room under the last row for its lift, inside the part that scrolls. */
private const val LIFT_ROOM = 8

/** A grid of the rail by the rail's name for it (Películas, Series, Anime, Documentales). */
private fun placeName(shelf: com.vesper.tv.jellyfin.Shelf): Int = when (shelf) {
    com.vesper.tv.jellyfin.Shelf.SERIES -> R.string.place_series
    com.vesper.tv.jellyfin.Shelf.ANIME -> R.string.place_anime
    com.vesper.tv.jellyfin.Shelf.DOCUMENTARIES -> R.string.place_documentaries
    else -> R.string.place_movies
}

/**
 * Ajustes › Inicio, in Reproducción's look (docs/redesign: AjustesDetalle's rows; no board draws this
 * section): Filas, every row in the household's order, each with a switch but Seguir viendo, which always
 * shows, and Mover at its right; Carrusel, whether it moves on by itself. OK flips a switch.
 *
 * Mover lifts its row, ringed in the accent: Up and Down carry it, OK leaves it there and Back puts it back
 * as it was, as Aplicaciones' Mover does. The order is kept as it is left and Inicio lists its rows again.
 * [first] takes the focus as the section is entered; Left from a row, and Back, go to [section]. While a row
 * moves the screen leaves the keys to the panel ([onMoving]).
 *
 * El tiempo comes before the rows: Ciudad del tiempo, Automático (por la red) or the city typed, whose OK opens its dialog
 * over the page ([onCity], with the row to go back to: ui/AjustesTiempo.kt's CityDialog).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomePanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit, onMoving: (Boolean) -> Unit,
              onResumen: (String) -> Unit = {}, onCity: (FocusRequester) -> Unit = {}) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    var hidden by remember { mutableStateOf(InicioPrefs.hidden(context)) }
    var advances by remember { mutableStateOf(InicioPrefs.advances(context)) }
    var order by remember { mutableStateOf(InicioPrefs.order(context)) }
    var moving by remember { mutableStateOf<String?>(null) }
    var before by remember { mutableStateOf(emptyList<String>()) }
    /** The row whose Mover has the focus, for the line under the rows. */
    var handleOf by remember { mutableStateOf<String?>(null) }
    /** Tu resumen's summaries offered today, first in the panel (Kodyfin's TU RESUMEN group): OK opens one. */
    val summaries = remember { ResumenKeeper.ready(context) }
    /** El tiempo's row comes first without summaries; the rows' list follows it. */
    val firstRow = summaries.isEmpty()
    val cityRow = remember { FocusRequester() }
    // Gone while a row moves (the screen left): the screen takes its keys back
    DisposableEffect(Unit) { onDispose { if (moving != null) onMoving(false) } }
    val labels = mapOf(
        InicioPrefs.CONTINUE to stringResource(R.string.row_continue),
        InicioRows.YOUTUBE to stringResource(R.string.row_youtube),
        InicioRows.TOP10 to stringResource(R.string.row_top10),
        AiRows.CHOSEN_KEY to stringResource(R.string.row_chosen),
        InicioRows.BECAUSE to stringResource(R.string.row_because, "…"),
        AiRows.THEMED_KEY to stringResource(R.string.row_themed),
        InicioRows.LIVE to stringResource(R.string.row_live),
        InicioRows.RECOMMENDED to stringResource(R.string.row_recommended),
        InicioRows.MOVIES to stringResource(R.string.row_new_movies),
        InicioRows.SERIES to stringResource(R.string.row_new_episodes),
        InicioRows.LISTENING to stringResource(R.string.row_listening),
        InicioRows.GENRES to stringResource(R.string.row_genres),
        InicioRows.UNWATCHED to stringResource(R.string.row_unwatched),
        InicioRows.UPCOMING to stringResource(R.string.row_upcoming),
        InicioRows.GAMES to stringResource(R.string.row_games),
        InicioRows.SAGA to stringResource(R.string.row_finish_saga),
        Libraries.TILES_KEY to stringResource(R.string.row_libraries),
        Libraries.ROWS_KEY to stringResource(R.string.row_library_rows),
    )
    /** Bibliotecas de Jellyfin: the server's libraries as last heard, asked again as the section opens. */
    var libraries by remember { mutableStateOf(LibraryPrefs.known(context)) }
    var off by remember { mutableStateOf(LibraryPrefs.off(context)) }
    /** Each of the rail's grids' libraries taken out of it, by the grid's key. */
    var placeOff by remember { mutableStateOf(Libraries.PLACES.associate { it.key to LibraryPrefs.placeOff(context, it) }) }
    var hourly by remember { mutableStateOf(InicioPrefs.byHour(context)) }
    val scope = rememberCoroutineScope()
    /**
     * Android's TV listings (READ_TV_LISTINGS), which Tus servicios en Seguir viendo and Recomendado en YouTube read: asked
     * with Android's own question as either is turned on; refused, both stay off and the note says where Android keeps it.
     */
    var listings by remember { mutableStateOf(TvListings.granted(context)) }
    var refused by remember { mutableStateOf(false) }
    var servicesOn by remember { mutableStateOf(TvRows.servicesWanted(context)) }
    val askListings = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        listings = granted
        refused = !granted
        Out.i("ajustes: the TV's listings ${if (granted) "granted" else "refused"}")
        if (granted) scope.launch { TvRows.refresh(context) }
    }
    LaunchedEffect(Unit) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { server.libraries() } }.getOrNull()?.let { libraries = it }
    }

    fun edge(top: Boolean = false, bottom: Boolean = false) = Modifier.focusProperties {
        left = section
        if (top) up = FocusRequester.Cancel
        if (bottom) down = FocusRequester.Cancel
    }

    fun step(by: Int) {
        val row = moving ?: return
        val at = order.indexOf(row)
        val to = (at + by).coerceIn(0, order.lastIndex)
        if (at < 0 || to == at) return
        order = order.toMutableList().apply { add(to, removeAt(at)) }
    }

    fun endMoving(keep: Boolean) {
        val row = moving ?: return
        moving = null
        onMoving(false)
        if (keep) InicioPrefs.setOrder(context, order, moved = row) else order = before
    }

    Column(Modifier
        .offset(640.dp, 228.dp)
        .width(1160.dp)
        // Rows of a day may come (Elegidas para ti, the themed ones): the panel scrolls, the focused row in view
        .heightIn(max = (1080 - 228 - 24).dp)
        .verticalScroll(rememberScrollState())
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .onPreviewKeyEvent { event ->
            if (moving == null || event.key !in MOVE_KEYS) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown) when (event.key) {
                Key.DirectionUp -> step(-1)
                Key.DirectionDown -> step(1)
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> endMoving(keep = true)
                Key.Back, Key.Escape -> endMoving(keep = false)
            }
            true
        }
        .focusGroup()
        .padding(bottom = LIFT_ROOM.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (summaries.isNotEmpty()) {
            BasicText(stringResource(R.string.resumen_group).uppercase(), style = styles.eyebrow,
                modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
            summaries.forEachIndexed { index, summary ->
                val value = stringResource(R.string.resumen_row_value, summary.hours,
                    pluralStringResource(R.plurals.resumen_films_count, summary.films, summary.films),
                    pluralStringResource(R.plurals.resumen_episodes_count, summary.episodes, summary.episodes))
                ValueRow(ResumenKeeper.title(context, summary), value,
                    (if (index == 0) Modifier.focusRequester(first) else Modifier).then(edge(top = index == 0))) {
                    if (moving == null) onResumen(summary.key)
                }
            }
        }
        // El tiempo junto al reloj: the network's place, or a city typed here (never one from anywhere else)
        BasicText(stringResource(R.string.weather_group).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        val city = WeatherKeeper.city
        ValueRow(stringResource(R.string.weather_city_row),
            city?.let { Weather.cityLabel(it) } ?: stringResource(R.string.weather_city_auto),
            Modifier.focusRequester(cityRow).then(if (firstRow) Modifier.focusRequester(first) else Modifier)
                .then(edge(top = firstRow))) {
            if (moving == null) onCity(cityRow)
        }
        BasicText(stringResource(R.string.home_rows).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        order.forEachIndexed { index, row ->
            key(row) {
                val lifted = moving == row
                val into = remember { BringIntoViewRequester() }
                // Carried past the panel's edge, the row scrolls into view
                if (lifted) LaunchedEffect(index) { runCatching { into.bringIntoView() } }
                Row(Modifier.fillMaxWidth().bringIntoViewRequester(into), verticalAlignment = Alignment.CenterVertically) {
                    val place = Modifier
                        .weight(1f)
                        .then(edge())
                        .drawWithContent {
                            drawContent()
                            if (lifted) innerRing(look.accent, 20.dp.toPx(), 3.dp.toPx())
                        }
                    val label = labels[row] ?: row
                    if (row in InicioPrefs.ROWS) {
                        // Recomendado en YouTube shows only with Android's TV listings: off without them, its switch asking
                        val listed = row != InicioRows.YOUTUBE || listings
                        val shown = row !in hidden && listed
                        SwitchRow(label, shown, place) {
                            if (moving != null) return@SwitchRow
                            InicioPrefs.setHidden(context, row, shown)
                            hidden = InicioPrefs.hidden(context)
                            if (!shown && !listed) askListings.launch(TvListings.PERMISSION)
                        }
                    } else {
                        ValueRow(label, stringResource(R.string.home_row_always), place)
                    }
                    Spacer(Modifier.width(14.dp))
                    PillButton(stringResource(R.string.home_move), Icons.reorder, round = true,
                        onClick = {
                            if (moving == null) {
                                before = order
                                moving = row
                                onMoving(true)
                            }
                        },
                        modifier = Modifier
                            .onFocusChanged { if (it.isFocused) handleOf = row else if (handleOf == row) handleOf = null })
                }
            }
        }
        val caption = when {
            moving != null -> stringResource(R.string.home_moving, order.indexOf(moving) + 1, order.size)
            handleOf != null -> handleOf?.let { row ->
                stringResource(R.string.home_move_caption, labels[row] ?: row, order.indexOf(row) + 1, order.size)
            }
            else -> null
        }
        BasicText(caption.orEmpty(), style = styles.bio, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp))
        // Inicio según la hora: the same rows, reordered by the time of day; those moved by hand stay put
        SwitchRow(stringResource(R.string.home_by_hour), hourly, edge()) {
            if (moving != null) return@SwitchRow
            hourly = !hourly
            InicioPrefs.setByHour(context, hourly)
        }
        BasicText(stringResource(R.string.home_by_hour_note), style = styles.bio, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp))
        // Tus servicios en Seguir viendo (Kodyfin's Otros servicios en Seguir viendo, rule 10): what is left half-watched in
        // the apps of Mis servicios, among Jellyfin's cards by the last activity; on unless switched off, once Android lets
        // Vesper read it
        BasicText(stringResource(R.string.row_continue).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp))
        SwitchRow(stringResource(R.string.home_services_continue), servicesOn && listings, edge()) {
            if (moving != null) return@SwitchRow
            val on = !(servicesOn && listings)
            servicesOn = on
            TvRows.setServicesWanted(context, on)
            when {
                !on -> Unit
                listings -> scope.launch { TvRows.refresh(context) }
                else -> askListings.launch(TvListings.PERMISSION)
            }
        }
        BasicText(stringResource(if (refused) R.string.home_listings_refused else R.string.home_services_continue_note),
            style = styles.bio, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp))
        // Bibliotecas de Jellyfin: every library of films and series, on until switched off, gone everywhere while off
        if (libraries.isNotEmpty()) {
            BasicText(stringResource(R.string.home_libraries).uppercase(), style = styles.eyebrow,
                modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp))
            libraries.forEach { library ->
                key(library.id) {
                    SwitchRow(library.shown, library.id !in off, edge()) {
                        if (moving != null) return@SwitchRow
                        LibraryPrefs.setOff(context, library.id, library.id !in off)
                        off = LibraryPrefs.off(context)
                    }
                }
            }
            BasicText(stringResource(R.string.home_libraries_note), style = styles.bio, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp))
            // Bibliotecas en Películas, en Series, en Anime, en Documentales (Kodyfin's): which libraries each of the rail's
            // grids draws on, every one until taken out, apart from the switches above
            Libraries.PLACES.forEach { place ->
                val choices = Libraries.forPlace(libraries, place, off)
                if (choices.isEmpty()) return@forEach
                BasicText(stringResource(R.string.home_place_libraries, stringResource(placeName(place))).uppercase(),
                    style = styles.eyebrow, modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp))
                choices.forEach { library ->
                    key(place.key, library.id) {
                        val drawn = library.id !in (placeOff[place.key] ?: emptySet())
                        SwitchRow(library.shown, drawn, edge()) {
                            if (moving != null) return@SwitchRow
                            LibraryPrefs.setPlaceOff(context, place, library.id, drawn)
                            placeOff = Libraries.PLACES.associate { it.key to LibraryPrefs.placeOff(context, it) }
                        }
                    }
                }
            }
            BasicText(stringResource(R.string.home_place_libraries_note), style = styles.bio, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp))
        }
        BasicText(stringResource(R.string.home_carousel).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp))
        SwitchRow(stringResource(R.string.home_carousel_advance), advances, edge()) {
            if (moving != null) return@SwitchRow
            advances = !advances
            InicioPrefs.setAdvances(context, advances)
        }
        // Menos animaciones (Kodyfin's): the moves that only decorate turn into fades, everywhere at once
        BasicText(stringResource(R.string.home_motion).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp))
        // The last row's note comes into view with it: the list stopped at the focused row, the note out of sight
        var lastFocused by remember { mutableStateOf(false) }
        val noteInto = remember { BringIntoViewRequester() }
        LaunchedEffect(lastFocused) { if (lastFocused) runCatching { noteInto.bringIntoView() } }
        SwitchRow(stringResource(R.string.home_less_motion), Motion.less,
            edge(bottom = true).onFocusChanged { lastFocused = it.isFocused }) {
            if (moving != null) return@SwitchRow
            Motion.set(context, !Motion.less)
        }
        BasicText(stringResource(R.string.home_less_motion_note), style = styles.bio, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.bringIntoViewRequester(noteInto)
                .padding(start = 20.dp, end = 20.dp))
    }
}
