package com.vesper.tv.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.dream.DreamStore
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.episodeId
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.MyList
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.SpanishPlots
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.MusicSavedKept
import com.vesper.tv.music.MyMusicKind
import com.vesper.tv.music.PodcastStore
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
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.drawLibraryMark
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.LiftCard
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

// Mi lista's places, in board pixels (docs/redesign: MiLista), its posters at Inicio's size (CardShape: the board's 200x300
// were «pequeñas de ver», the user, 9 December 2026)
/** The first row's title, under the hero; the focused row's title settles here. */
private const val LIST_TOP = 392
/** From a row's title to its posters, room for a focused one's lift (Inicio's poster rows). */
private val LIST_TITLE_TO_CARDS = CardShape.POSTER.titleToCards
/** From a row's title to the next one's: its posters and Inicio's room under a row. */
private val LIST_ROW = LIST_TITLE_TO_CARDS + CardShape.POSTER.h + 42
/** The gap between a row's posters. */
private val LIST_GAP = CardShape.POSTER.gap
/** The backdrop's height: the page's rows start over its lower part. */
private const val LIST_BACKDROP = 760

/** Mi lista as last heard: drawn at once as the place opens again, while it asks once more. */
private object MyListCache {
    @Volatile
    var last: MyList? = null
}

internal sealed interface ListLoad {
    data object Loading : ListLoad
    data object NotConfigured : ListLoad
    data class Failed(val why: String) : ListLoad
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
    override val height get() = MUSIC_ROW_H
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
                // Jellyfin's titles are kept for the screensaver too, which so asks for none of its own
                DreamStore.keepMyList(context, list)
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
            // What was on show stays; only an empty page says so
            if (value !is ListLoad.Ready) value = ListLoad.Failed(it.javaClass.simpleName)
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
    var atEdge by remember { mutableStateOf(true) }
    var railOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var onRoot by remember { mutableStateOf(false) }

    /** The focus back on the card its row was left on; on the page itself while it has no cards. */
    fun focusBack() {
        val row = rows.getOrNull(focusedIndex())
        if (row == null || rowFocus[row.key]?.restore() != true) runCatching { root.requestFocus() }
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
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.listScrims(look, density.density) }
    }
    // The rows move only here: the focused one's title to the first row's place
    val scroll = remember { Animatable(0f) }
    val scrollTo = tops.getOrElse(focusedRow) { 0 }
    LaunchedEffect(scrollTo) {
        scroll.animateTo(scrollTo.toFloat(), tween(280, easing = FastOutSlowInEasing))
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
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            when {
                event.key == Key.Back -> {
                    onBack()
                    true
                }
                event.key == Key.DirectionLeft && (atEdge || rows.isEmpty()) -> {
                    railOpen = true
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
        // A title's backdrop, or a card of music's own light (Música's), each fading over the other
        Box(Modifier.fillMaxWidth().height(LIST_BACKDROP.dp)) { HeroBackdrop(title?.backdrop, standIn = title?.art) }
        Ambient(music?.cover, Modifier.fillMaxWidth().height(LIST_BACKDROP.dp), outside = music?.outside == true)
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((LIST_BACKDROP + 4).dp))
        }
        ListHero(title, coming)
        MusicHero(music, inRows = true)

        when {
            // Jellyfin's word only where nothing else shows: the music kept on the device shows without it
            rows.isNotEmpty() -> Unit
            load is ListLoad.NotConfigured -> Message(stringResource(R.string.not_configured))
            load is ListLoad.Failed -> Message(stringResource(R.string.load_failed, load.why))
            load is ListLoad.Ready -> Column(Modifier.offset(GUTTER.dp, 140.dp)) {
                BasicText(stringResource(R.string.mylist_empty), style = styles.title, maxLines = 1)
                Spacer(Modifier.height(18.dp))
                BasicText(stringResource(R.string.mylist_empty_note), style = styles.body, modifier = Modifier.width(760.dp))
            }
        }
        // Jellyfin's first answer (a list heard before shows at once): the loading mark in the page's middle, under the rows
        LoadingMark(waiting, Modifier.offset(GUTTER.dp, 0.dp).size(ROW_SPAN.dp, 1080.dp))

        Box(Modifier
            .fillMaxWidth()
            .offset(y = LIST_TOP.dp)
            .graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
            rows.forEachIndexed { index, row ->
                key(row.key) {
                    val focus = rowFocus.getOrPut(row.key) { RowFocus() }
                    Box(Modifier.offset(y = tops[index].dp)) {
                        Faded(shown = focusedRow <= index) {
                            when (row) {
                                is TitleRow -> ListRowView(row, pivotSpec, focus,
                                    onFocused = { card, title ->
                                        focusedKey = row.key
                                        focusedAt = index
                                        focusedCard = title
                                        atEdge = card == 0
                                    },
                                    onClick = { title ->
                                        if (title.elsewhere?.let { Services.of(it.service) } == null) onOpen(title) else openOutside(title)
                                    },
                                    // OK held: the card's menu, its focus back on the card as it closes
                                    onLongClick = { title ->
                                        menus.title(context, title, MenuAt.MY_LIST, actions, focusBack = { focusBack() })
                                    })
                                is MusicListRow -> ListMusicRowView(row, pivotSpec, focus,
                                    onFocused = { card, item ->
                                        focusedKey = row.key
                                        focusedAt = index
                                        focusedCard = item
                                        atEdge = card == 0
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

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(Place.MY_LIST, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.MY_LIST && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/**
 * What the hero says of the focused title (docs/redesign: MiLista): that it is in the list, its logo
 * (else its name), a line of facts and its plot, each change fading over the last; a series the household follows,
 * when its next episode comes ([coming], by the series' ids) in the plot's first line.
 */
@Composable
private fun ListHero(subject: Title?, coming: Map<UUID, Coming> = emptyMap()) {
    val styles = LocalStyles.current
    FadeSwap(subject) { title ->
        val mark = title.elsewhere
        val next = coming[title.id]?.takeIf { mark == null && title.kind == Kind.SERIES }
        Box(Modifier.fillMaxWidth().height(LIST_TOP.dp)) {
            if (mark == null) {
                BasicText(stringResource(R.string.mylist_in_list).uppercase(), style = styles.eyebrow, maxLines = 1,
                    modifier = Modifier.offset(GUTTER.dp, 96.dp))
            } else {
                // Where it is, its service's logo first (Kodyfin's hero of a title from elsewhere)
                Row(Modifier.offset(GUTTER.dp, 90.dp), verticalAlignment = Alignment.CenterVertically) {
                    ServiceMark(mark.logo, mark.serviceName)
                    Spacer(Modifier.width(14.dp))
                    BasicText(stringResource(R.string.on_service, mark.serviceName).uppercase(), style = styles.eyebrow, maxLines = 1)
                }
            }
            Box(Modifier.offset(GUTTER.dp, 128.dp)) { HeroLogo(title, 520, 96) }
            Box(Modifier.offset(GUTTER.dp, 244.dp)) { HeroFacts(title) }
            next?.let {
                ComingLine(it, Reminders.has(episodeId(title.id.toString(), it.season, it.episode)),
                    Modifier.offset(GUTTER.dp, 288.dp), numbers = true)
            }
            // TMDb's Spanish plot where Jellyfin's reads as English (Inicio's hero too)
            (SpanishPlots.of(title.id) ?: title.overview)?.let {
                BasicText(it, style = styles.body, maxLines = if (mark == null && next == null) 2 else 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(GUTTER.dp, if (next != null) 324.dp else 286.dp).width(760.dp))
            }
            if (mark != null) {
                BasicText(stringResource(R.string.elsewhere_ok, mark.serviceName), style = styles.caption, maxLines = 1,
                    modifier = Modifier.offset(GUTTER.dp, 332.dp))
            }
        }
    }
}

/** A row's name and how many it holds (docs/redesign: MiLista's .rt). */
@Composable
private fun ListRowTitle(label: String, count: Int) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    Row(Modifier.padding(start = GUTTER.dp)) {
        BasicText(label, style = styles.rowTitle, maxLines = 1, modifier = Modifier.alignByBaseline())
        Spacer(Modifier.width(14.dp))
        BasicText(count.toString(), maxLines = 1, modifier = Modifier.alignByBaseline(),
            style = styles.rowTitle.copy(fontSize = styles.rowTitle.fontSize * 20f / 30f, fontWeight = FontWeight(500),
                color = look.quiet, letterSpacing = 0.sp))
    }
}

/** A row of Mi lista: its name and how many, then its posters (docs/redesign: MiLista's .rt; the posters Inicio's 240x360). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListRowView(row: TitleRow, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: (Int, Title) -> Unit,
                        onClick: (Title) -> Unit, onLongClick: (Title) -> Unit) {
    Box(Modifier.fillMaxWidth().height(LIST_ROW.dp)) {
        ListRowTitle(stringResource(row.label), row.titles.size)
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (LIST_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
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
private fun ListMusicRowView(row: MusicListRow, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: (Int, MusicItem) -> Unit,
                             onClick: (MusicItem) -> Unit, onLongClick: (MusicItem) -> Unit) {
    Box(Modifier.fillMaxWidth().height(MUSIC_ROW_H.dp)) {
        ListRowTitle(stringResource(row.label), row.items.size)
        val rowState = rememberLazyListState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (MUSIC_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(MUSIC_GAP.dp),
            ) {
                itemsIndexed(row.items, key = { _, item -> item.key }) { index, item ->
                    MusicCard(item, focus.card(index, row.items.size), Modifier.liftedItem().leavingFade(rowState, index, MUSIC_GAP.dp),
                        onFocused = { onFocused(index, item) }, onClick = { onClick(item) }, onLongClick = { onLongClick(item) })
                }
            }
        }
    }
}

/**
 * A poster of Mi lista (docs/redesign: MiLista): the V that says Vesper has it, or a service's logo on a
 * title from elsewhere, the tick of a title watched at its top right beside the V (as Buscar's and Persona's posters),
 * and the bar of a film begun, drawn by one node.
 */
@Composable
private fun ListPoster(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val mark = remember(look, scale) { Baked.libraryMark(look, scale, Inter.serifTypeface(context)) }
    // Watched as its page says it ([Seen]); a watched mark set here (a card's menu) cleared the resume point in Jellyfin,
    // and a film watched shows its tick, not a bar (as the grids')
    val seen = Seen.of(title)
    val progress = title.progress.takeIf { Marked.played(title.id) == null && !seen }
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
        overlay = {
            val elsewhere = title.elsewhere
            Spacer(Modifier.matchParentSize().drawBehind {
                if (elsewhere == null) drawLibraryMark(mark)
                if (seen) seenMark(Offset(size.width - 44.dp.toPx(), 12.dp.toPx()))
                if (progress != null) {
                    val bar = 6.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar),
                        size = Size(size.width * progress.coerceIn(0f, 1f), bar))
                }
            })
            // A title from elsewhere carries its service's logo where the V goes (docs/redesign: MiLista)
            elsewhere?.let { ServiceMark(it.logo, it.serviceName, Modifier.padding(start = 12.dp, top = 12.dp)) }
            Freshness.series[title.id]?.let {
                FreshChip(it, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 56.dp))
            }
        })
}
