package com.vesper.tv.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.MyList
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.MusicSavedKept
import com.vesper.tv.music.MyMusicKind
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.music.Song
import com.vesper.tv.music.Station
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import com.vesper.tv.services.Whereabouts
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.look.shelvesScrim
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.derivedStateOf
import java.util.UUID
import com.vesper.tv.ui.look.PlayingBars

// Mi lista's places, in board pixels: Inicio's page over the open shelves (Vesper Home's), its posters at Inicio's size
// (CardShape: the board's 200x300 were «pequeñas de ver», the user, 9 December 2026)
/** The first row's heading, under the spotlight, where Inicio's open shelves start; the focused row's heading settles here. */
private const val LIST_TOP = Home.SHELVES_TOP
/** Where the spotlight's words end, over the first row, as Inicio's compact spotlight; the rows going up go under it. */
private const val SPOT_BOTTOM = Home.HERO_COMPACT_TOP + Home.HERO_COMPACT_H
/** From a row's heading to its posters, room for a focused one's zoom and ring (Inicio's poster rows). */
private val LIST_TITLE_TO_CARDS = CardShape.POSTER.titleToCards
/** From a row's heading to the next one's: its posters and Inicio's room under a row. */
private val LIST_ROW = LIST_TITLE_TO_CARDS + CardShape.POSTER.h + 42
/** The gap between a row's posters. */
private val LIST_GAP = CardShape.POSTER.gap
/** A row of music: Música's cards, each name at 22 and its line at 20 under it (Música's own are at 19). */
private const val LIST_MUSIC_ROW = MUSIC_TITLE_TO_CARDS + MUSIC_CARD + 14 + 30 + 28 + 40

/** Mi lista as last heard: drawn at once as the place opens again, while it asks once more. */
private object MyListCache {
    @Volatile
    var last: MyList? = null
}

internal sealed interface ListLoad {
    data object Loading : ListLoad
    data object NotConfigured : ListLoad
    data object Failed : ListLoad
    data class Ready(val list: MyList) : ListLoad
}

/** A row of Mi lista: Jellyfin's titles (Películas, Series), or a kind of the music kept on the device. */
private sealed interface ListRow {
    val key: String
    @get:StringRes val label: Int
    /** From its title to the next row's. */
    val height: Int
}

private class TitleRow(override val key: String, @StringRes override val label: Int, val titles: List<Title>) : ListRow {
    override val height get() = LIST_ROW
}

/** A row of music (Emisoras, Álbumes, Listas, Artistas, Pódcasts): Música's cards, a row of Música's height. */
private class MusicListRow(kind: MyMusicKind, val items: List<MusicItem>) : ListRow {
    override val key = "music-${kind.name.lowercase()}"
    override val label = when (kind) {
        MyMusicKind.STATIONS -> R.string.radio_stations
        MyMusicKind.ALBUMS -> R.string.music_albums
        MyMusicKind.PLAYLISTS -> R.string.mylist_playlists
        MyMusicKind.ARTISTS -> R.string.music_artists
        MyMusicKind.PODCASTS -> R.string.podcast_row
    }
    override val height get() = LIST_MUSIC_ROW
}

/**
 * Mi lista (docs/redesign: MiLista): the household's favourites, Películas and then Series, the last saved
 * first by the dates Vesper keeps ([MyListDates]: Kodyfin's, brought over, then the heart's), under a hero
 * that tells the focused title once it rests, as Inicio's; after them, its titles from elsewhere that
 * Vesper or a service of theirs has (Mi lista para todo). Down to Series brings it up to Películas'
 * place, Películas fading away. Then the music kept on the device (music/MusicSaved.kt), a row for each
 * kind: OK on a station puts it on, on the rest opens its page of Música over Mi lista ([onMusic]).
 */
@Composable
fun MiListaScreen(refresh: Int, onOpen: (Title) -> Unit, onPlay: (UUID, Int) -> Unit, onPlace: (Place) -> Boolean,
                  onBack: () -> Unit, onMusic: (MusicItem) -> Unit = {}) {
    val context = LocalContext.current
    val load by produceState(MyListCache.last?.let { ListLoad.Ready(it) } ?: ListLoad.Loading, refresh) {
        val server = VesperApp.of(context).server()
        if (server == null) {
            value = ListLoad.NotConfigured
            return@produceState
        }
        val started = System.nanoTime()
        val heard = withContext(Dispatchers.IO) {
            runCatching {
                val list = server.myList(MyListDates.read(context))
                // A listing that saw every favourite: the record learns which ones there are (Kodyfin's synced)
                val dates = if (list.whole) MyListDates.synced(context, list.ids) else MyListDates.read(context)
                withElsewhere(context, server, list, dates)
            }
        }
        heard.onSuccess { list ->
            val elsewhere = (list.movies + list.series).count { it.elsewhere != null }
            Out.i("milista: ${list.movies.size} films, ${list.series.size} series ($elsewhere on services) in " +
                "${(System.nanoTime() - started) / 1_000_000} ms")
            MyListCache.last = list
            value = ListLoad.Ready(list)
        }.onFailure {
            if (it is CancellationException) throw it
            Out.failure("milista: Jellyfin failed", it)
            // What was on show stays; only an empty page says so, in the household's words (the log keeps why)
            if (value !is ListLoad.Ready) value = ListLoad.Failed
        }
    }
    LaunchedEffect(Unit) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        launch { Seen.refresh(server) }
        Freshness.refresh(server)
    }
    MiListaContent(load, onOpen, onPlace, onBack, onPlay, onMusic)
}

/**
 * Mi lista's titles from elsewhere (Mi lista para todo) mixed in as Kodyfin's mylist.mixed did, Jellyfin's
 * first: one the library has since joins the favourites as its own card, at the date it was saved where no
 * date of the favourites' record ([dates]) says otherwise, the last saved first; after the library's, one a
 * service of theirs has (the daily look, [Elsewhere]) as that service's, TMDb's poster with its logo, the
 * last saved first; the others unseen until one has them. One entry a title.
 */
private suspend fun withElsewhere(context: Context, server: Server, list: MyList, dates: Map<String, Long>): MyList {
    val saved = SavedTitles.all(context)
    if (saved.isEmpty()) return list
    val index = DailyKeeper.index(context)
    val where = Elsewhere.read(context)
    val chosen = CareerKeeper.mine(context).first
    val logos = ProviderLogos.kept(context)
    val ids = saved.mapNotNull { title -> index?.find(title.ref)?.let { title.ref to it } }.toMap()
    val library = runCatching { server.titles(ids.values.distinct()) }.getOrDefault(emptyList()).associateBy { it.id }
    val since = saved.mapNotNull { title -> ids[title.ref]?.let { library[it] }?.let { it to title.savedAt / 1000 } }
    val known = HashMap(dates)
    for ((title, at) in since) {
        val id = MyListDates.key(title.id.toString())
        if ((known[id] ?: 0L) == 0L) known[id] = at
    }
    fun libraryRow(kind: Kind, favourites: List<Title>) =
        MyListDates.ordered(favourites + since.map { it.first }.filter { it.kind == kind }, known) { it.id.toString() }
            .distinctBy { it.sameTitle() }
    val movies = libraryRow(Kind.MOVIE, list.movies)
    val series = libraryRow(Kind.SERIES, list.series)
    val seen = (movies + series).mapTo(HashSet()) { it.sameTitle() }
    val more = saved.filter { title -> ids[title.ref]?.let { library[it] } == null }.mapNotNull { title ->
        val at = where[title.ref] ?: return@mapNotNull null
        val service = chosen.firstOrNull { it.key == at.where } ?: return@mapNotNull null
        elsewhereTitle(title, at, service, logos)
    }.filter { seen.add(it.sameTitle()) }
    return list.copy(movies = movies + more.filter { it.kind == Kind.MOVIE }, series = series + more.filter { it.kind == Kind.SERIES })
}

/** A title from elsewhere as Mi lista draws it: TMDb's poster, backdrop and facts, and where it is. */
private fun elsewhereTitle(saved: SavedTitle, at: Whereabouts, service: Service, logos: Map<Int, String>) = Title(
    id = elsewhereId(saved.ref),
    kind = saved.ref.kind, name = saved.name, year = saved.date.take(4).toIntOrNull(), minutes = at.minutes,
    rating = at.rating, genres = at.genres.take(2), overview = PlotText.shown(at.overview),
    backdrop = at.backdrop?.let { Tmdb.picture(it, 1280) }, art = saved.poster?.let { Tmdb.picture(it, 342) },
    elsewhere = ElsewhereMark(saved.ref, service.key, service.name, Services.logoOf(service, logos)))

/**
 * Whether Mi lista still holds [title] as this device last set it ([Marked]): a favourite taken out, or a title from
 * elsewhere taken from the device's list, leaves at once; the next listing is Jellyfin's.
 */
private fun stillListed(title: Title): Boolean {
    val mark = title.elsewhere ?: return Marked.favourite(title.id) != false
    return Marked.saved(mark.ref) != false
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MiListaContent(load: ListLoad, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit,
                            onPlay: (UUID, Int) -> Unit = { _, _ -> }, onMusic: (MusicItem) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    val nowPlaying = LocalNowPlaying.current
    val list = (load as? ListLoad.Ready)?.list
    LaunchedEffect(Unit) { MusicSaved.load(context) }
    // Jellyfin's rows, then the music kept on the device, a row for each kind. The music comes once Jellyfin has answered
    // (or could not, or is not set up), so Jellyfin's rows never come in over it; a title or an item taken out with its
    // card's menu, or its page's heart, leaves its row at once ([Marked], MusicSaved)
    val waiting = load is ListLoad.Loading
    val rows by remember(list, waiting) {
        derivedStateOf {
            val titles = if (list == null) emptyList() else listOfNotNull(
                TitleRow("movies", R.string.place_movies, list.movies.filter(::stillListed)).takeIf { it.titles.isNotEmpty() },
                TitleRow("series", R.string.place_series, list.series.filter(::stillListed)).takeIf { it.titles.isNotEmpty() },
            )
            val music = if (waiting) emptyList()
                else MusicSavedKept.byKind(MusicSaved.items.map { it.first }, PodcastStore.followed.map { it.first })
                    .map { (kind, items) -> MusicListRow(kind, items) }
            titles + music
        }
    }
    // Each row's top under the first row's: a row of music is lower than one of posters
    val tops = remember(rows) { rows.runningFold(0) { top, row -> top + row.height } }
    val rowFocus = remember { HashMap<String, RowFocus>() }
    val root = remember { FocusRequester() }
    // The focused row by its key, so a row that leaves above it (Series emptied) keeps the focus where it is; one that leaves
    // with the focus in it (its last card taken out) gives it to the row now in its place, else to the last
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var focusedAt by remember { mutableIntStateOf(0) }
    fun focusedIndex(): Int =
        rows.indexOfFirst { it.key == focusedKey }.takeIf { it >= 0 } ?: focusedAt.coerceIn(0, maxOf(rows.lastIndex, 0))
    val focusedRow = focusedIndex()
    // A title or a card of music
    var focusedCard by remember { mutableStateOf<Any?>(null) }
    var restedCard by remember { mutableStateOf<Any?>(null) }
    var holding by remember { mutableStateOf(false) }
    var onRoot by remember { mutableStateOf(false) }
    // The top bar's round buttons (Buscar, Mi lista, Ajustes), and whether the focus is up there or on the clock's capsule
    val topButtons = remember { List(3) { FocusRequester() } }
    var inButtons by remember { mutableStateOf(false) }
    var inCapsule by remember { mutableStateOf(false) }

    /** The focus back on the card its row was left on; on the page itself while it has no cards. */
    fun focusBack() {
        val row = rows.getOrNull(focusedIndex())
        if (row == null || rowFocus[row.key]?.restore() != true) runCatching { root.requestFocus() }
    }
    // Down from the clock's capsule (the music's mark) comes back to the card left; Right from the music's pause goes on
    // along the bar to Buscar, as every page's
    val fromCapsule: () -> Boolean = remember { { focusBack(); true } }
    val toButtons: () -> Boolean = remember { { runCatching { topButtons[0].requestFocus() }.getOrDefault(false) } }
    DisposableEffect(covered) {
        if (!covered) {
            CapsuleKeys.down = fromCapsule
            CapsuleKeys.quick = toButtons
        }
        onDispose {
            if (CapsuleKeys.down === fromCapsule) CapsuleKeys.down = null
            if (CapsuleKeys.quick === toButtons) CapsuleKeys.quick = null
        }
    }

    // The focus is always somewhere here while the page is on top: at first on the page, then on the first
    // card once there are cards; back where it was as a page over it closes, or when a reload took its card.
    // Not while a card's menu has it: the menu gives it back as it closes
    val menuShown = menus.shown != null
    LaunchedEffect(holding, onRoot, covered, rows, menuShown) {
        if (covered || menuShown || (holding && !(onRoot && rows.isNotEmpty()))) return@LaunchedEffect
        awaitFrame()
        focusBack()
    }
    // The hero tells the first card at once, then a card only once the focus rests on it (Inicio's rule)
    LaunchedEffect(focusedCard) {
        if (restedCard != null) delay(HERO_REST_MS)
        restedCard = focusedCard
    }
    val subject = restedCard ?: focusedCard
    val title = subject as? Title
    val music = subject as? MusicItem
    // Próximamente's line on a followed series' hero (Kodyfin's), as the day's list holds it
    val coming by produceState(emptyMap<UUID, Coming>()) {
        value = withContext(Dispatchers.IO) { DailyKeeper.upcoming(context)?.series?.toMap().orEmpty() }
    }
    // The rows move only here: the focused one's heading to the first row's place, in one decelerating glide ([Landing]);
    // with Menos animaciones at once, the rows coming up in a short fade. They are drawn from the focused row's place, so a
    // row that leaves above it never moves it
    val landing = rememberLanding()
    /** The focus goes to the row at [index]: it glides from where it is now to the first row's place. */
    fun land(index: Int) {
        val from = focusedIndex()
        if (index == from) return
        landing.land(tops.getOrElse(index) { 0 } - (tops.getOrElse(from) { 0 } - landing.shift))
    }
    val pivotSpec = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    /** OK on a title from elsewhere opens its service's app (Kodyfin's elsewhere); a card's menu does the same. */
    fun openOutside(title: Title) {
        val service = title.elsewhere?.let { Services.of(it.service) } ?: return
        scope.launch {
            if (!AppCatalog.openService(context, service, title.name)) Out.i("milista: ${service.key}'s app did not open")
        }
    }
    val actions = remember(onOpen, onPlay) {
        CardActions(open = onOpen, play = onPlay, outside = { mark, name -> openOutside(Title(elsewhereId(mark.ref),
            mark.ref.kind, name, elsewhere = mark)) })
    }
    /** OK on a card of music: a station on air (Sonando ahora over Mi lista), else its page of Música over Mi lista. */
    fun openMusic(item: MusicItem) {
        if (item is Station) {
            // The one that plays already: Sonando ahora, as it is
            if (MusicHub.station?.id != item.id || MusicHub.stationFailed) MusicHub.playStation(context, item)
            nowPlaying()
        } else onMusic(item)
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                // Up from the first row, or from the page itself while it holds nothing, reaches the round buttons
                Key.DirectionUp -> !inButtons && !inCapsule && focusedIndex() == 0 &&
                    runCatching { topButtons[0].requestFocus() }.getOrDefault(false)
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
        // Inicio's page (Vesper Home's, its shelves open): the focused title's artwork full screen, or a card of music's own
        // light (Música's), each fading over the other, under Vesper Home's fade in the theme's ground and the shelves'
        // darker scrim; the spotlight tells the focused card over the rows
        // With nothing to tell (an empty list, Jellyfin's first answer), what lay under it, dimmed as under Buscar; it fades
        // away as the first card's picture comes
        val bare by animateFloatAsState(if (subject == null) 1f else 0f, tween(300), label = "under")
        if (bare > 0f) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = bare
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) { ArtUnder(SHEET_DIM) }
        }
        HeroBackdrop(title?.backdrop, standIn = title?.art)
        Ambient(music?.cover, Modifier.fillMaxSize(), outside = music?.outside == true)
        val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { homeShade(look) } }
        shade?.let { ScreenLayer(it) }
        ScreenLayer(remember { shelvesScrim() })
        val now = remember(subject) { System.currentTimeMillis() / 1000 }
        val spot = when {
            title != null -> listSpot(title, coming, now)
            music != null -> musicSpot(music)
            // Nothing in it to tell (Jellyfin's first answer, an empty list): the page's own name over the loading mark or
            // its sentence, as a place's (look.md 11: never a blank)
            rows.isEmpty() -> SpotText("mylist", stringResource(Place.MY_LIST.label))
            else -> null
        }
        Box(Modifier.fillMaxWidth().height(SPOT_BOTTOM.dp)) {
            Spotlight(spot, compact = true, modifier = Modifier.align(Alignment.BottomStart))
        }

        when {
            // Jellyfin's word only where nothing else shows: the music kept on the device shows without it
            rows.isNotEmpty() -> Unit
            load is ListLoad.NotConfigured -> ListSentence(stringResource(R.string.not_configured), null)
            load is ListLoad.Failed ->
                ListSentence(stringResource(R.string.shelf_failed), stringResource(R.string.shelf_failed_note))
            load is ListLoad.Ready -> ListSentence(stringResource(R.string.mylist_empty), stringResource(R.string.mylist_empty_note))
        }
        // Jellyfin's first answer (a list heard before shows at once): the loading mark in the page's middle, under the rows
        LoadingMark(waiting, Modifier.offset(GUTTER.dp, 0.dp).size(ROW_SPAN.dp, 1080.dp))

        // The rows, under the spotlight's foot: one going up goes under it, fading away (Vesper Home's shelves)
        Box(Modifier
            .fillMaxWidth()
            .offset(y = SPOT_BOTTOM.dp)
            .height((1080 - SPOT_BOTTOM).dp)
            .clipToBounds()) {
        Box(Modifier
            .fillMaxWidth()
            .offset(y = (LIST_TOP - SPOT_BOTTOM).dp)
            .graphicsLayer {
                translationY = -(tops.getOrElse(focusedRow) { 0 } - landing.shift).dp.toPx()
                alpha = landing.fade.value
            }) {
            rows.forEachIndexed { index, row ->
                key(row.key) {
                    val focus = rowFocus.getOrPut(row.key) { RowFocus() }
                    Box(Modifier.offset(y = tops[index].dp)) {
                        Faded(shown = focusedRow <= index) {
                            when (row) {
                                is TitleRow -> ListRowView(row, pivotSpec, focus, focusedRow == index,
                                    onFocused = { card, title ->
                                        land(index)
                                        focusedKey = row.key
                                        focusedAt = index
                                        focusedCard = title
                                    },
                                    onClick = { title ->
                                        if (title.elsewhere?.let { Services.of(it.service) } == null) onOpen(title) else openOutside(title)
                                    },
                                    // OK held: the card's menu, its focus back on the card as it closes
                                    onLongClick = { title ->
                                        menus.title(context, title, MenuAt.MY_LIST, actions, focusBack = { focusBack() })
                                    })
                                is MusicListRow -> ListMusicRowView(row, pivotSpec, focus, focusedRow == index,
                                    onFocused = { card, item ->
                                        land(index)
                                        focusedKey = row.key
                                        focusedAt = index
                                        focusedCard = item
                                    },
                                    onClick = ::openMusic,
                                    // OK held: Abrir or Escuchar, and Quitar de Mi lista (the focus to the card now in its place)
                                    onLongClick = { item ->
                                        menus.music(context, item, open = { openMusic(item) }, focusBack = { focusBack() })
                                    })
                            }
                        }
                    }
                }
            }
        }
        }

        // The top bar, as every page's: the clock's capsule (the music's mark while a song is queued) and the round buttons,
        // Buscar, Mi lista and Ajustes. Up from the first row reaches them, Down comes back to the card left; Mi lista's own
        // heart, already here, does nothing
        Clock(Modifier.padding(start = GUTTER.dp, top = Home.BAR_TOP.dp).onFocusChanged { inCapsule = it.hasFocus })
        TopButtons(Modifier.align(Alignment.TopEnd).padding(top = Home.BAR_TOP.dp, end = GUTTER.dp)
            .onFocusChanged { inButtons = it.hasFocus }, topButtons, canFocus = true,
            onPlace = { place -> if (place != Place.MY_LIST) onPlace(place) },
            onFocused = {},
            onLeft = { CapsuleKeys.reach() },
            onDown = { focusBack(); true })
    }
}

/**
 * What the spotlight says of a title of Mi lista, as Inicio's tells a focused card ([cardSpot]): what comes of a series
 * the household follows ([coming], by the series' ids: its next episode, and Avísame's bell where it is set), the service
 * a title from elsewhere is on, what is new in a series, else that it is in the list; its logo or name, its facts, and
 * its plot, as Inicio's (the household, 13 December 2026: the plot is never a step away).
 */
@Composable
private fun listSpot(title: Title, coming: Map<UUID, Coming>, now: Long): SpotText {
    val next = coming[title.id]?.takeIf { title.elsewhere == null && title.kind == Kind.SERIES && title.coming == null }
    val told = cardSpot(if (next != null) title.copy(coming = next) else title, rank = null, live = null, now = now)
    val eyebrow = told.eyebrow ?: stringResource(R.string.mylist_in_list)
    return SpotText(told.key, told.name, logo = told.logo, eyebrow = eyebrow, line = told.line, rating = told.rating,
        note = told.note, progress = told.progress, remaining = told.remaining, service = told.service, plot = told.plot)
}

/** What the spotlight says of a card of music (Música's hero, in Inicio's words): its kind, its name, its line, what OK does. */
@Composable
private fun musicSpot(item: MusicItem): SpotText {
    val kind = when (item) {
        is Song -> stringResource(R.string.music_song)
        is Collection -> kindWord(item.kind)
        is Artist -> stringResource(R.string.music_artist)
        is Station -> stringResource(R.string.radio_station)
        is Podcast -> stringResource(R.string.podcast_kind)
        is PodcastEpisode -> stringResource(R.string.podcast_episode)
    }
    val ok = stringResource(when (item) {
        is Song -> R.string.music_hint_song
        is Station -> R.string.radio_hint
        is PodcastEpisode -> R.string.podcast_hint_episode
        else -> R.string.music_hint_open
    })
    return SpotText(item.key, item.title, eyebrow = kind, line = item.shownLine(), note = ok)
}

/**
 * Where Mi lista has nothing to show (empty, or Jellyfin not set up or silent): a sentence on glass where the rows come,
 * look.md's intended state, [note] under it.
 */
@Composable
private fun ListSentence(text: String, note: String?) {
    Row(Modifier
        .offset(GUTTER.dp, LIST_TOP.dp)
        .widthIn(max = 1100.dp)
        .drawBehind { rimmed(Color(0x14FFFFFF), 32.dp.toPx(), Color(0x24FFFFFF), 1.6.dp.toPx()) }
        .padding(horizontal = 40.dp, vertical = 34.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.heart, Cinema.text.copy(alpha = .8f), 32.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(24.dp))
        Column {
            BasicText(text, style = manrope(30, 700, Cinema.text, line = 38))
            note?.let {
                Spacer(Modifier.height(12.dp))
                BasicText(it, style = manrope(24, 500, Cinema.text.copy(alpha = .78f), line = 34))
            }
        }
    }
}

/**
 * A row's heading, Inicio's: its name in tracked capitals at 24, and after it how many it holds, or, while it has the focus,
 * which of them is focused ("3 de 7").
 */
@Composable
private fun ListRowTitle(label: String, count: Int, at: Int?) {
    Row(Modifier.padding(start = GUTTER.dp).height(Home.HEADING_H.dp), verticalAlignment = Alignment.CenterVertically) {
        Caps(label, 24, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), tracking = .1f)
        BasicText(if (at != null) stringResource(R.string.shelf_position, at + 1, count) else count.toString(),
            Modifier.alignByBaseline().padding(start = 20.dp), style = manrope(24, 500, Cinema.text.copy(alpha = .8f)), maxLines = 1)
    }
}

/** A row of Mi lista: its name and how many, then its posters (docs/redesign: MiLista's .rt; the posters Inicio's 288x432). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListRowView(row: TitleRow, pivot: BringIntoViewSpec, focus: RowFocus, focused: Boolean, onFocused: (Int, Title) -> Unit,
                        onClick: (Title) -> Unit, onLongClick: (Title) -> Unit) {
    Box(Modifier.fillMaxWidth().height(LIST_ROW.dp)) {
        ListRowTitle(stringResource(row.label), row.titles.size, focus.current.takeIf { focused })
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (LIST_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row(list = rowState)),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(LIST_GAP.dp),
            ) {
                itemsIndexed(row.titles, key = { _, title -> title.id }) { index, title ->
                    ListPoster(title, focus.card(index, row.titles.size).leavingFade(rowState, index, LIST_GAP.dp),
                        { onFocused(index, title) }, { onClick(title) }, { onLongClick(title) })
                }
            }
        }
    }
}

/**
 * A row of Mi lista's music: its name and how many, then Música's cards (a station's logo whole, an artist round, a
 * podcast's artwork), the newest first, at Música's size and gaps.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListMusicRowView(row: MusicListRow, pivot: BringIntoViewSpec, focus: RowFocus, focused: Boolean,
                             onFocused: (Int, MusicItem) -> Unit, onClick: (MusicItem) -> Unit, onLongClick: (MusicItem) -> Unit) {
    Box(Modifier.fillMaxWidth().height(LIST_MUSIC_ROW.dp)) {
        ListRowTitle(stringResource(row.label), row.items.size, focus.current.takeIf { focused })
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (MUSIC_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row(list = rowState)),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(MUSIC_GAP.dp),
            ) {
                itemsIndexed(row.items, key = { _, item -> item.key }) { index, item ->
                    ListMusicCard(item, focus.card(index, row.items.size),
                        Modifier.liftedItem().leavingFade(rowState, index, MUSIC_GAP.dp),
                        onFocused = { onFocused(index, item) }, onClick = { onClick(item) }, onLongClick = { onLongClick(item) })
                }
            }
        }
    }
}

/**
 * A poster of Mi lista, Inicio's: in its corner a service's logo on a title from elsewhere, else the tick of a title
 * watched; the bar of a film begun. What is new in a series is the spotlight's to say.
 */
@Composable
private fun ListPoster(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    val look = LocalLook.current
    // Watched as its page says it ([Seen]); a watched mark set here (a card's menu) cleared the resume point in Jellyfin,
    // and a film watched shows its tick, not a bar (as the grids')
    val seen = Seen.of(title)
    val progress = title.progress.takeIf { Marked.played(title.id) == null && !seen }
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
        overlay = {
            val elsewhere = title.elsewhere
            Spacer(Modifier.matchParentSize().drawBehind {
                if (seen && elsewhere == null) seenMark(Offset(10.dp.toPx(), 10.dp.toPx()), 28.dp)
                if (progress != null) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar),
                        size = Size(size.width * progress.coerceIn(0f, 1f), bar))
                }
            })
            // A title from elsewhere carries its service's logo at its top left
            elsewhere?.let { ServiceMark(it.logo, it.serviceName, Modifier.padding(start = 10.dp, top = 10.dp)) }
        })
}

/**
 * A card of Mi lista's music, Música's (MusicCard: a station's logo whole, an artist round, a podcast's artwork, an episode
 * begun with its bar, the mark of what plays), its name at 22 and its line at 20 under it, as the sofa reads them (look.md:
 * nothing under 20; Música's own captions are at 19).
 */
@Composable
private fun ListMusicCard(item: MusicItem, focus: Modifier, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                          onLongClick: () -> Unit) {
    val look = LocalLook.current
    val shape = when (item) {
        is Artist -> CardShape.MUSIC_ARTIST
        is PodcastEpisode -> CardShape.MUSIC_EPISODE
        else -> CardShape.MUSIC
    }
    val playing = (item is Song && MusicHub.current?.id == item.id) || (item is Station && MusicHub.station?.id == item.id) ||
        (item is Podcast && MusicHub.episode?.podcast?.id == item.id) || (item is PodcastEpisode && item.plays())
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(modifier.width(shape.w.dp).onFocusChanged { focused = it.hasFocus }) {
        LiftCard(shape, onClick = onClick, modifier = focus, onFocused = onFocused, onLongClick = onLongClick, art = {
            when (item) {
                is Station -> MusicCover(item.cover, 260, it, fit = true, fallback = MusicIcons.radio)
                is Podcast -> MusicCover(item.cover, 260, it, fallback = Icons.mic, outside = item.outside)
                is PodcastEpisode -> EpisodePicture(item.cover, EPISODE_PICTURE, it)
                // An artist with no photo (one opened from a song's name) shows a person, not a note
                else -> MusicCover(item.cover, 260, it, fallback = if (item is Artist) Icons.user else MusicIcons.note)
            }
        }, overlay = {
            if (item is PodcastEpisode) item.progress()?.let { CardBar(it) }
            if (playing) {
                GlassPill(Modifier.align(Alignment.BottomStart).padding(12.dp), height = 36) {
                    PlayingBars(20.dp, look.accentOnArt, moving = MusicHub.playing)
                }
            }
        })
        Spacer(Modifier.height(14.dp))
        BasicText(item.title, style = manrope(22, 600, lerp(look.body, Cinema.text, lit), line = 30), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.zIndex(2f))
        BasicText(item.shownLine(), style = manrope(20, 500, look.meta, line = 28), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.zIndex(2f))
    }
}
