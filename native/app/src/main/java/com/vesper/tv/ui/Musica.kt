package com.vesper.tv.ui

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.music.AccountName
import com.vesper.tv.music.AccountWords
import com.vesper.tv.music.Artist
import com.vesper.tv.music.ArtistPage
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionPage
import com.vesper.tv.music.MusicException
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicLikes
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.MusicRecent
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.MusicSearch
import com.vesper.tv.music.MusicSignIn
import com.vesper.tv.music.MusicStore
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.music.Podcasts
import com.vesper.tv.music.RadioStations
import com.vesper.tv.music.Shelf
import com.vesper.tv.music.Song
import com.vesper.tv.music.Station
import com.vesper.tv.music.TubePodcasts
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.SoftLight
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.liftFill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Música's places, in board pixels
/** Where the first row's title sits under the hero, and the focused row's settles. */
private const val MUSIC_TOP = 392
/** The ambient light's height: the rows begin over its lower part (Mi lista's 760). */
private const val MUSIC_AMBIENT = 760
/** How long Para ti and the library are kept before Música asks again as it opens. */
private const val KEEP_MS = 20 * 60_000L

/** What Música shows: its tabs; over them an album's or a playlist's page, an artist's, a podcast's, Sonando ahora, the sign-in. */
internal sealed interface MusicView {
    data object Tabs : MusicView
    data class Page(val collection: Collection) : MusicView
    data class ArtistOpen(val artist: Artist) : MusicView
    data class PodcastOpen(val podcast: Podcast) : MusicView
    data object Playing : MusicView
    data object SignIn : MusicView
}

/** Música's tabs: Para ti, Biblioteca, Pódcasts (YouTube's, the household's where signed in) and Buscar. */
internal enum class MusicTab(val label: Int) {
    HOME(R.string.music_home), LIBRARY(R.string.music_library), PODCASTS(R.string.podcast_row), SEARCH(R.string.music_search)
}

/**
 * Para ti and the library as last heard, for the place's next opening (drawn at once while it asks again), the pages
 * opened lately (the newest 20 of each, so Back and a page opened again show at once) and the searches by their words.
 */
internal object MusicCache {
    @Volatile var home: Pair<Long, List<Shelf>>? = null
    @Volatile var library: Pair<Long, List<Shelf>>? = null
    @Volatile var podcasts: Pair<Long, List<Shelf>>? = null
    private fun <T> kept() = object : LinkedHashMap<String, T>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?) = size > 20
    }
    val pages = kept<CollectionPage>()
    val artists = kept<ArtistPage>()
    val searches = kept<MusicSearch>()

    fun forget() {
        home = null
        library = null
        podcasts = null
        synchronized(this) {
            pages.clear()
            artists.clear()
            searches.clear()
        }
    }

    /** The shots' music: no request at all. */
    fun preset(shelves: List<Shelf>, collections: List<CollectionPage>, artistPages: List<ArtistPage>) {
        home = System.currentTimeMillis() to shelves
        synchronized(this) {
            collections.forEach { pages[it.id] = it }
            artistPages.forEach { artists[it.id] = it }
        }
    }
}

/**
 * Where each of Música's views keeps its focus, so Back from a page finds the card it was opened from; [tab] is the tab
 * on show, which only OK on a tab changes.
 */
@Stable
internal class MusicFocus {
    var tab by mutableStateOf(MusicTab.HOME)
    val rows = HashMap<String, RowFocus>()
    /** Each row's scroll, kept while the row is out of the composition (only the rows round the focus are composed). */
    val rowStates = HashMap<String, LazyListState>()
    var focusedRow by mutableIntStateOf(-1)
    val tabRequesters = MusicTab.entries.associateWith { FocusRequester() }
    /** Radio en directo's row is among Para ti's (it stays once in, so the rows never move under the focus). */
    var radioIn by mutableStateOf(false)
    /** Pódcasts' row is among them too (as the radio's), and the podcasts followed as Música opened, first in it: one
     * followed meanwhile comes first at the next opening, so the row never changes under a card Back comes back to. */
    var podcastsIn by mutableStateOf(false)
    var followedAtOpen by mutableStateOf<List<Podcast>?>(null)

    /** The focus on the tab on show. */
    fun tabs(): Boolean = runCatching { tabRequesters.getValue(tab).requestFocus() }.getOrDefault(false)
}

/**
 * Música, the rail's place (the household's YouTube Music inside Vesper, 8 December 2026; no board draws it, so it is
 * drawn as Vesper's other places: glass over the artwork's light, every mode). Its tabs: Para ti (YouTube Music's own
 * home, the household's mixes and suggestions once signed in), Biblioteca (their lists, albums, artists and the songs
 * they liked) and Buscar (keys, as Buscar's). An album, a playlist or an artist opens over them, and Sonando ahora with
 * the cover, the queue, the controls and the lyrics. [nowPlaying] opens it on Sonando ahora; [alone] on it alone (the
 * clock's capsule's mark, over any place: Back goes back there), or on [opening] alone (a page of Mi lista's music, over
 * Mi lista: Back goes back to its card).
 */
@Composable
internal fun MusicaScreen(nowPlaying: Boolean, onPlace: (Place) -> Boolean, onBack: () -> Unit, opening: MusicView? = null,
                          alone: Boolean = false, startTab: MusicTab = MusicTab.HOME) {
    var stack by remember {
        mutableStateOf<List<MusicView>>(if (alone) listOf(opening ?: MusicView.Playing)
            else listOfNotNull(MusicView.Tabs, MusicView.Playing.takeIf { nowPlaying }, opening))
    }
    val focus = remember { MusicFocus().apply { tab = startTab } }
    var signedIn by remember { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    LaunchedEffect(Unit) { signedIn = withContext(Dispatchers.IO) { MusicStore.load(context) != null } }
    // Signed in, the account's own name, which Música's lines leave out (AccountWords): kept, else asked once
    LaunchedEffect(signedIn) { if (signedIn == true) AccountName.learn(context) }
    fun push(view: MusicView) {
        stack = stack + view
    }
    fun pop() {
        if (stack.size <= 1) onBack() else stack = stack.dropLast(1)
    }
    /** The rail from a page over the tabs: Música goes back to its tabs, another place opens (Música too, from one alone). */
    fun railPick(place: Place): Boolean {
        if (alone || place != Place.MUSIC) return onPlace(place)
        stack = listOf(MusicView.Tabs)
        return true
    }
    val top = stack.last()
    // The clock's capsule's mark opens Sonando ahora here, over the tabs or a page, as their own buttons do
    CompositionLocalProvider(LocalNowPlaying provides { if (stack.last() != MusicView.Playing) push(MusicView.Playing) }) {
    key(top) {
        when (top) {
            MusicView.Tabs -> MusicTabs(focus, signedIn, onOpen = { item -> openItem(context, item, ::push) },
                onSignIn = { push(MusicView.SignIn) },
                onSignOut = {
                    MusicStore.clear(context)
                    MusicCache.forget()
                    AccountName.forget()
                    MusicLikes.forget()
                    signedIn = false
                },
                onPlace = onPlace, onBack = onBack)
            is MusicView.Page -> CollectionView(top.collection, onPlaying = { push(MusicView.Playing) },
                onArtist = { push(MusicView.ArtistOpen(it)) }, onPlace = ::railPick, onBack = ::pop)
            is MusicView.ArtistOpen -> ArtistView(top.artist, onOpen = { item -> openItem(context, item, ::push) },
                onPlaying = { push(MusicView.Playing) }, onPlace = ::railPick, onBack = ::pop)
            is MusicView.PodcastOpen -> PodcastView(top.podcast, onPlaying = { push(MusicView.Playing) }, onPlace = ::railPick,
                onBack = ::pop)
            MusicView.Playing -> SonandoScreen(onBack = ::pop, onOpen = { view ->
                val back = stack.size >= 2 && samePage(stack[stack.size - 2], view)
                Out.i("sonando: ${pageWord(view)} page from what plays${if (back) ", the one under it" else ""}")
                stack = openedFromPlaying(stack, view)
            })
            MusicView.SignIn -> MusicSignIn { done ->
                if (done) {
                    MusicCache.forget()
                    MusicLikes.forget()
                    signedIn = true
                }
                pop()
            }
        }
    }
    }
}

/**
 * OK on a card: an album's or a playlist's page, an artist's, a podcast's, a song with its radio after it, a live station
 * or a pódcast's episode from where it was left (Sonando ahora for the last three).
 */
private fun openItem(context: Context, item: MusicItem, push: (MusicView) -> Unit) {
    when (item) {
        is Collection, is Artist, is Podcast -> musicView(item)?.let(push)
        is PodcastEpisode -> {
            // The one that plays already: Sonando ahora, as it is
            if (!item.plays() || MusicHub.episodeFailed) MusicHub.playEpisode(context, item.podcast, item.episode)
            push(MusicView.Playing)
        }
        is Song -> {
            MusicHub.radio(context, item)
            push(MusicView.Playing)
        }
        is Station -> {
            // The one that plays already: Sonando ahora, as it is
            if (MusicHub.station?.id != item.id || MusicHub.stationFailed) MusicHub.playStation(context, item)
            push(MusicView.Playing)
        }
    }
}

/** The page OK on [item] opens: an album's or a playlist's, an artist's, a podcast's; none for a song or a station. */
internal fun musicView(item: MusicItem): MusicView? = when (item) {
    is Collection -> MusicView.Page(item)
    is Artist -> MusicView.ArtistOpen(item)
    is Podcast -> MusicView.PodcastOpen(item)
    is Song, is Station, is PodcastEpisode -> null
}

/**
 * A name in Sonando ahora (on top of [stack]) opens [view]: over Sonando ahora, or back to it where it lies just under
 * (opened from Sonando ahora, then Sonando ahora again from it), so the two never pile up.
 */
internal fun openedFromPlaying(stack: List<MusicView>, view: MusicView): List<MusicView> =
    if (stack.size >= 2 && stack.last() == MusicView.Playing && samePage(stack[stack.size - 2], view)) stack.dropLast(1)
    else stack + view

/** One page, however its card or name drew it: by its id. */
internal fun samePage(a: MusicView, b: MusicView): Boolean = when {
    a is MusicView.ArtistOpen && b is MusicView.ArtistOpen -> a.artist.id == b.artist.id
    a is MusicView.Page && b is MusicView.Page -> a.collection.id == b.collection.id
    a is MusicView.PodcastOpen && b is MusicView.PodcastOpen -> a.podcast.id == b.podcast.id
    else -> false
}

/** What a page of Música is, for the log alone. */
private fun pageWord(view: MusicView): String = when (view) {
    is MusicView.ArtistOpen -> "the artist's"
    is MusicView.Page -> "the album's"
    is MusicView.PodcastOpen -> "the podcast's"
    else -> "a"
}

/** Where Radio en directo's row goes among Para ti's rows: second, under YouTube Music's first; Pódcasts' right under it. */
private const val RADIO_AT = 1

/**
 * Para ti's rows with Radio en directo's among them ([RADIO_AT], or first where YouTube Music has none) and Pódcasts'
 * right under it.
 */
private fun withOwnRows(rows: List<Shelf>, radio: Shelf?, podcasts: Shelf?): List<Shelf> {
    if (radio == null && podcasts == null) return rows
    val all = rows.toMutableList()
    var at = minOf(RADIO_AT, all.size)
    if (radio != null) all.add(at++, radio)
    if (podcasts != null) all.add(at, podcasts)
    return all
}

/** A page's state: loading, failed (why, in a word), or ready. */
private sealed interface MusicLoad<out T> {
    data object Loading : MusicLoad<Nothing>
    data class Failed(val signedOut: Boolean) : MusicLoad<Nothing>
    data class Ready<T>(val value: T) : MusicLoad<T>
}

private suspend fun <T> musicLoad(block: suspend () -> T): MusicLoad<T> = try {
    MusicLoad.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (e: MusicException) {
    MusicLoad.Failed(e.signedOut)
} catch (e: Exception) {
    Out.failure("music: a page failed", e)
    MusicLoad.Failed(false)
}

// ----- the tabs ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicTabs(focus: MusicFocus, signedIn: Boolean?, onOpen: (MusicItem) -> Unit, onSignIn: () -> Unit,
                      onSignOut: () -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    val scope = rememberCoroutineScope()
    var railOpen by remember { mutableStateOf(false) }
    var atEdge by remember { mutableStateOf(true) }
    var focusedItem by remember { mutableStateOf<MusicItem?>(null) }
    var restedItem by remember { mutableStateOf<MusicItem?>(null) }
    var askSignOut by remember { mutableStateOf(false) }
    val tab = focus.tab

    val home by produceState<MusicLoad<List<Shelf>>>(MusicCache.home?.let { MusicLoad.Ready(it.second) } ?: MusicLoad.Loading, signedIn) {
        if (signedIn == null) return@produceState
        val kept = MusicCache.home
        if (kept != null && System.currentTimeMillis() - kept.first < KEEP_MS) return@produceState
        val loaded = musicLoad {
            val tube = MusicHub.tube(context)
            var page = MusicParse.home(tube.home())
            MusicRecent.noteHome(page)
            val shelves = page.shelves.toMutableList()
            value = MusicLoad.Ready(shelves.toList())
            // Two more pages of rows after the first show
            repeat(2) {
                val token = page.more ?: return@repeat
                page = MusicParse.home(tube.more(token))
                shelves += page.shelves
            }
            shelves.toList()
        }
        if (loaded is MusicLoad.Ready) MusicCache.home = System.currentTimeMillis() to loaded.value
        if (loaded !is MusicLoad.Failed || value !is MusicLoad.Ready) value = loaded
        Out.i("music: para ti, ${(loaded as? MusicLoad.Ready)?.value?.size ?: 0} rows")
    }
    val library by produceState<MusicLoad<List<Shelf>>>(MusicCache.library?.let { MusicLoad.Ready(it.second) } ?: MusicLoad.Loading,
        signedIn, tab) {
        if (signedIn != true || tab != MusicTab.LIBRARY) return@produceState
        val kept = MusicCache.library
        if (kept != null && System.currentTimeMillis() - kept.first < KEEP_MS) return@produceState
        val loaded = musicLoad { libraryShelves(context) }
        if (loaded is MusicLoad.Ready) MusicCache.library = System.currentTimeMillis() to loaded.value
        value = loaded
    }
    // Pódcasts (YouTube's, as YouTube Music lists them): the household's shows and new episodes, then YouTube's own rows;
    // asked as the tab first shows, kept as Para ti is
    val yoursTitle = stringResource(R.string.podcast_yours)
    val newestTitle = stringResource(R.string.podcast_new_episodes)
    val podcastsTab by produceState<MusicLoad<List<Shelf>>>(MusicCache.podcasts?.let { MusicLoad.Ready(it.second) } ?: MusicLoad.Loading,
        signedIn, tab) {
        if (signedIn == null || tab != MusicTab.PODCASTS) return@produceState
        val kept = MusicCache.podcasts
        if (kept != null && System.currentTimeMillis() - kept.first < KEEP_MS) return@produceState
        val loaded = musicLoad {
            PodcastStore.load(context)
            TubePodcasts.tab(context, PodcastStore.followed.map { it.first }, TubePodcasts.Titles(yoursTitle, newestTitle))
        }
        if (loaded is MusicLoad.Ready) MusicCache.podcasts = System.currentTimeMillis() to loaded.value
        if (loaded !is MusicLoad.Failed || value !is MusicLoad.Ready) value = loaded
    }
    // Radio en directo (TDTChannels' stations): kept on the device, asked again as Música opens once a day at most
    val stations by produceState(RadioStations.cached) {
        value = RadioStations.kept(context)
        RadioStations.refresh(context)?.let { value = it }
    }
    val radioTitle = stringResource(R.string.radio_row)
    val radioShelf = remember(stations, radioTitle) { stations.takeIf { it.isNotEmpty() }?.let { Shelf(radioTitle, it) } }
    // Its row comes in once Para ti has its first rows (or could not have them), and only while the focus is above its
    // place, so it never moves the rows under the focus; once in, it stays
    val radioShown = radioShelf != null &&
        (focus.radioIn || (home !is MusicLoad.Loading && focus.focusedRow < RADIO_AT))
    SideEffect { if (radioShown) focus.radioIn = true }
    // Pódcasts (Apple's chart for Spain): the ones in Mi lista (followed) first, then the chart's; kept on the device,
    // asked again as Música opens once a day at most, as the radio's list is
    val chart by produceState(Podcasts.top) {
        PodcastStore.load(context)
        if (focus.followedAtOpen == null) focus.followedAtOpen = PodcastStore.followed.map { it.first }
        value = Podcasts.kept(context)
        Podcasts.refresh(context)?.let { value = it }
    }
    val podcastsTitle = stringResource(R.string.podcast_row)
    val followedAtOpen = focus.followedAtOpen
    val podcastsShelf = remember(chart, followedAtOpen, podcastsTitle) {
        if (followedAtOpen == null) null
        else (followedAtOpen + chart).distinctBy { it.id }.takeIf { it.isNotEmpty() }?.let { Shelf(podcastsTitle, it) }
    }
    // Under the radio's row, by the radio's rule: in only while the focus is above its place, and in it stays
    val homeRows = (home as? MusicLoad.Ready)?.value.orEmpty()
    val podcastsAt = minOf(RADIO_AT, homeRows.size) + if (radioShown) 1 else 0
    val podcastsShown = podcastsShelf != null &&
        (focus.podcastsIn || (home !is MusicLoad.Loading && focus.focusedRow < podcastsAt))
    SideEffect { if (podcastsShown) focus.podcastsIn = true }
    val shelves: List<Shelf> = when (tab) {
        MusicTab.HOME -> withOwnRows(homeRows, radioShelf.takeIf { radioShown }, podcastsShelf.takeIf { podcastsShown })
        MusicTab.LIBRARY -> (library as? MusicLoad.Ready)?.value.orEmpty()
        MusicTab.PODCASTS -> (podcastsTab as? MusicLoad.Ready)?.value.orEmpty()
        MusicTab.SEARCH -> emptyList()
    }
    // The hero tells the card that rests, and before any has the focus the tab's first one: the band under the tabs was
    // left empty while they had the focus (the TV, 9 December 2026)
    val subject = restedItem ?: focusedItem ?: shelves.firstOrNull()?.items?.firstOrNull()
    // A row that plays: Sonando ahora first in Para ti while something plays
    LaunchedEffect(focusedItem) {
        if (restedItem != null) delay(HERO_REST_MS)
        restedItem = focusedItem
    }
    val scroll = remember { Animatable(focus.focusedRow.coerceAtLeast(0) * MUSIC_ROW_H.toFloat()) }
    LaunchedEffect(focus.focusedRow) {
        scroll.animateTo(focus.focusedRow.coerceAtLeast(0) * MUSIC_ROW_H.toFloat(), tween(280, easing = FastOutSlowInEasing))
    }
    val pivot = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.listScrims(look, density.density) }
    }
    // Every row's first covers into Coil's memory once the rows have come, so a row's cards show theirs as they come
    LaunchedEffect(shelves) {
        if (shelves.isEmpty()) return@LaunchedEffect
        delay(PRELOAD_AFTER_MS)
        preloadCovers(context, shelves)
    }
    fun focusBack() {
        val row = shelves.getOrNull(focus.focusedRow)
        if (row != null && focus.rows[rowKey(tab, focus.focusedRow, row)]?.restore() == true) return
        focus.tabs()
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        focusBack()
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) { wasCovered = true; return@LaunchedEffect }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        focusBack()
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen || askSignOut) return@onPreviewKeyEvent false
            when {
                event.key == Key.Back && focus.focusedRow >= 0 && tab != MusicTab.SEARCH -> {
                    focus.focusedRow = -1
                    focus.tabs()
                    true
                }
                event.key == Key.Back -> {
                    onBack()
                    true
                }
                event.key == Key.DirectionLeft && atEdge && tab != MusicTab.SEARCH -> {
                    railOpen = true
                    true
                }
                else -> false
            }
        }) {
        Ambient(subject?.cover ?: MusicHub.current?.cover, Modifier.fillMaxWidth().height(MUSIC_AMBIENT.dp),
            outside = subject?.outside ?: (MusicHub.episode?.podcast?.onYouTube == false))
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((MUSIC_AMBIENT + 4).dp))
        }
        if (tab != MusicTab.SEARCH) MusicHero(subject, focus.focusedRow >= 0)

        // The tabs and the account's pill (what plays is on the clock's capsule, as on every screen)
        Row(Modifier.offset(GUTTER.dp, 56.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.height(52.dp).onFocusChanged { if (it.hasFocus) focus.focusedRow = -1 }
                .drawBehind { glass(look, size.height / 2) }.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                // Walking the tabs keeps the page on show (the TV, 9 December 2026: passing over them switched the whole
                // page, three times along the bar); OK shows a tab, the focus staying on it
                MusicTab.entries.forEach { each ->
                    MusicTabPill(stringResource(each.label), on = each == tab, modifier = Modifier.focusRequester(focus.tabRequesters.getValue(each)),
                        onFocused = { atEdge = each == MusicTab.entries.first() },
                        onClick = {
                            if (each != tab) {
                                focus.tab = each
                                focusedItem = null
                                restedItem = null
                            }
                        })
                }
            }
            val notEdge = Modifier.onFocusChanged { if (it.isFocused) atEdge = false }
            when (signedIn) {
                false -> PillButton(stringResource(R.string.music_sign_in), Icons.user, onClick = onSignIn, height = 52, modifier = notEdge)
                true -> PillButton(stringResource(R.string.music_sign_out), MusicIcons.signOut, onClick = { askSignOut = true },
                    height = 52, round = true, modifier = notEdge)
                null -> Unit
            }
        }

        when (tab) {
            MusicTab.SEARCH -> MusicSearchView(onOpen = onOpen, onUp = { focus.tabs() }, onRail = { railOpen = true })
            else -> {
                val load = when (tab) {
                    MusicTab.HOME -> home
                    MusicTab.LIBRARY -> library
                    else -> podcastsTab
                }
                // The loading mark where the rows come, until they do
                LoadingMark(load is MusicLoad.Loading && !(tab == MusicTab.LIBRARY && signedIn != true),
                    Modifier.offset(GUTTER.dp, MUSIC_TOP.dp).size(ROW_SPAN.dp, MUSIC_ROW_H.dp))
                when {
                    tab == MusicTab.LIBRARY && signedIn == false -> MusicNote(stringResource(R.string.music_library_signed_out))
                    // Under Radio en directo's row where it shows alone
                    load is MusicLoad.Failed -> MusicNote(stringResource(when {
                        load.signedOut -> R.string.music_signed_out
                        tab == MusicTab.PODCASTS -> R.string.podcast_tab_failed
                        else -> R.string.music_failed
                    }), rowsAbove = shelves.size)
                    load is MusicLoad.Ready && shelves.isEmpty() -> MusicNote(stringResource(R.string.music_empty))
                }
                // Only the rows round the focus are composed, each in its place (Juegos' way): Para ti brings a dozen rows and
                // more, and all of them composed asked for every row's covers at once as it opened and drew them all again
                // on every move along a row (the TV, 9 December 2026: "el scroll horizontal de mix novedades no va bien")
                val near = focus.focusedRow.coerceAtLeast(0)
                shelves.forEachIndexed { index, shelf ->
                    if (index < near - ROWS_ABOVE || index > near + ROWS_BELOW) return@forEachIndexed
                    val rowId = rowKey(tab, index, shelf)
                    key(rowId) {
                        Box(Modifier
                            .fillMaxWidth()
                            .offset(y = (MUSIC_TOP + index * MUSIC_ROW_H).dp)
                            .graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
                            Faded(shown = focus.focusedRow <= index) {
                                MusicRowView(shelf, pivot, focus.rows.getOrPut(rowId) { RowFocus() },
                                    onFocused = { card, item ->
                                        focus.focusedRow = index
                                        focusedItem = item
                                        atEdge = card == 0
                                    },
                                    onClick = { _, item -> onOpen(item) },
                                    rowState = focus.rowStates.getOrPut(rowId) { LazyListState() },
                                    // OK held: the card's menu (Mi lista), what OK does once it has gone, else back on the card
                                    onLongClick = { _, item ->
                                        menus.music(context, item, open = { onOpen(item) }, focusBack = { focusBack() })
                                    })
                            }
                        }
                    }
                }
            }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))
        Rail(Place.MUSIC, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.MUSIC && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
        if (askSignOut) {
            GlassDialog(stringResource(R.string.music_sign_out_title),
                // Cancelar first and focused, the sign-out in red (look.md 8)
                listOf(DialogChoice(stringResource(R.string.music_sign_out_no)),
                    DialogChoice(stringResource(R.string.music_sign_out_yes), danger = true)),
                focusAt = 0, onPick = { index -> if (index == 1) onSignOut() },
                onClose = {
                    askSignOut = false
                    scope.launch {
                        awaitFrame()
                        focus.tabs()
                    }
                },
                eyebrow = stringResource(R.string.music_eyebrow).uppercase())
        }
    }
}

private fun rowKey(tab: MusicTab, index: Int, shelf: Shelf) = "${tab.name}:$index:${shelf.title}"

/** The rows composed round the focused one: the one above (fading away) and two under it. */
private const val ROWS_ABOVE = 1
private const val ROWS_BELOW = 2
/** The covers ahead: after the first rows' own, this many of each row, one at a time. */
private const val PRELOAD_AFTER_MS = 600L
private const val PRELOAD_CARDS = 10

/**
 * Each row's first covers into Coil's memory, one at a time, a column across the rows before the next (Inicio's preload):
 * the requests are the cards' own (MusicCover at 260), so a card finds its cover by its key.
 */
private suspend fun preloadCovers(context: Context, shelves: List<Shelf>) {
    val loader = SingletonImageLoader.get(context)
    val order = (0 until PRELOAD_CARDS).flatMap { column -> shelves.mapNotNull { it.items.getOrNull(column) } }
    for (item in order) {
        if (item is PodcastEpisode) {
            // An episode's picture whole, as its card asks it
            loader.execute(wideRequest(context, item.cover ?: continue, EPISODE_PICTURE))
        } else {
            val url = MusicParse.sized(item.cover, 260) ?: continue
            loader.execute(coverRequest(context, url, 260, item.outside))
        }
        delay(20)
    }
}

/** The library's rows (signed in): Tus listas, Álbumes, Artistas and Canciones que te gustan, asked at once. */
private suspend fun libraryShelves(context: Context): List<Shelf> = coroutineScope {
    val tube = MusicHub.tube(context)
    val asks = listOf(
        R.string.music_lists to "FEmusic_liked_playlists",
        R.string.music_albums to "FEmusic_liked_albums",
        R.string.music_artists to "FEmusic_library_corpus_track_artists",
        R.string.music_liked to "VLLM",
    ).map { (label, id) ->
        async {
            runCatching {
                val answer = tube.browse(id)
                val items = if (id == "VLLM") MusicParse.collection(id, answer)?.songs.orEmpty().take(60)
                    else MusicParse.library(answer).first
                Shelf(context.getString(label), items)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        }
    }
    asks.awaitAll().filterNotNull().filter { it.items.isNotEmpty() }
}

/**
 * A tab of Música's (Ficha's season tabs' look): the page's fill with the focus, a light mark on the one on show. OK shows
 * it ([onClick]); the focus alone only lights it.
 */
@Composable
private fun MusicTabPill(label: String, on: Boolean, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .height(44.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        // The fill grows evenly in its case (liftFill), the name alone scales
        .drawBehind {
            val p = lift.value
            val corner = CornerRadius(size.height / 2)
            if (on && p < .99f) {
                drawRoundRect(look.on, cornerRadius = corner)
                drawRoundRect(look.hair, cornerRadius = corner, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
            if (p > .01f) liftFill(look.fill, p)
        }
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.05f) * p
            scaleY = 1f + Motion.zoom(.05f) * p
        }
        .padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
    }
}

/**
 * The light behind Música: the focused cover, asked small, blurred and drawn large ([SoftLight]); a podcast's ([outside])
 * through the outside client.
 */
@Composable
internal fun Ambient(cover: String?, modifier: Modifier, outside: Boolean = false) {
    val context = LocalPlatformContext.current
    val look = LocalLook.current
    FadeSwap(cover) { url ->
        val request = remember(url) { softLight(context, url, outside) }
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.graphicsLayer { alpha = if (look.light) .45f else .6f })
    }
}

/**
 * What the hero says of its card, as Inicio's hero tells a title (no board draws Música): its cover whole (an artist's
 * round), then its kind, its name and the line under it, and in the rows what OK does. It fills the band between the tabs
 * and the first row ([HERO_TOP] to the cover's foot, 32 over the row's name); Mi lista's for its music.
 */
@Composable
internal fun MusicHero(item: MusicItem?, inRows: Boolean) {
    val styles = LocalStyles.current
    FadeSwap(item) { shown ->
        Row(Modifier.offset(GUTTER.dp, HERO_TOP.dp), verticalAlignment = Alignment.CenterVertically) {
            // The cards' own request (260), so the hero's cover is the card's, already loaded; a station's logo whole
            val shape = if (shown is Artist) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(18.dp)
            when (shown) {
                is Station -> MusicCover(shown.cover, 260, Modifier.size(HERO_COVER.dp).clip(shape), fit = true, fallback = MusicIcons.radio)
                is Podcast -> MusicCover(shown.cover, 260, Modifier.size(HERO_COVER.dp).clip(shape), fallback = Icons.mic,
                    outside = shown.outside)
                // An episode's picture whole, at the cover's height: its card's request, already loaded
                is PodcastEpisode -> EpisodePicture(shown.cover, EPISODE_PICTURE, Modifier.size(HERO_WIDE.dp, HERO_COVER.dp).clip(shape))
                else -> MusicCover(shown.cover, 260, Modifier.size(HERO_COVER.dp).clip(shape),
                    fallback = if (shown is Artist) Icons.user else MusicIcons.note)
            }
            Spacer(Modifier.width(36.dp))
            Column(Modifier.width((if (shown is PodcastEpisode) HERO_TEXT_W - (HERO_WIDE - HERO_COVER) else HERO_TEXT_W).dp)) {
                val kind = when (shown) {
                    is Song -> stringResource(R.string.music_song)
                    is Collection -> kindWord(shown.kind)
                    is Artist -> stringResource(R.string.music_artist)
                    is Station -> stringResource(R.string.radio_station)
                    is Podcast -> stringResource(R.string.podcast_kind)
                    is PodcastEpisode -> stringResource(R.string.podcast_episode)
                }
                BasicText(kind.uppercase(), style = styles.eyebrow, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                BasicText(shown.title, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                BasicText(shown.shownLine(), style = styles.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (inRows) {
                    Spacer(Modifier.height(10.dp))
                    BasicText(stringResource(when (shown) {
                        is Song -> R.string.music_hint_song
                        is Station -> R.string.radio_hint
                        is PodcastEpisode -> R.string.podcast_hint_episode
                        else -> R.string.music_hint_open
                    }), style = styles.caption, maxLines = 1)
                }
            }
        }
    }
}

/** The hero's place: its top, its cover's side and how wide its words go (to the clock's column). */
private const val HERO_TOP = 136
private const val HERO_COVER = 224
/** An episode's picture in the hero: 16:9 at the cover's height. */
private const val HERO_WIDE = 398
private const val HERO_TEXT_W = 1300

@Composable
private fun MusicNote(text: String, rowsAbove: Int = 0) {
    BasicText(text, style = LocalStyles.current.body, maxLines = 3,
        modifier = Modifier.offset(GUTTER.dp, (MUSIC_TOP + 40 + rowsAbove * MUSIC_ROW_H).dp).width(1100.dp))
}

// ----- search -----------------------------------------------------------------------------------------------

private val LETTERS = listOf("abcdefg", "hijklmn", "ñopqrst", "uvwxyz")
private val DIGITS = listOf("1234567", "890-'.,", "!?&:()/", "¿¡+#%@")
private const val KEY = 64
private const val KEY_GAP = 8
private const val SEARCH_PAUSE = 500L

/**
 * Buscar of Música: the keys at the left as Buscar's (and the TV's voice), the field over them, and the songs, albums,
 * artists and lists found at the right, each kind its own row (four searches at once, YouTube Music's filters), kept by
 * their words.
 */
@Composable
private fun MusicSearchView(onOpen: (MusicItem) -> Unit, onUp: () -> Unit, onRail: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    var query by remember { mutableStateOf(MusicSearchState.query) }
    var digits by remember { mutableStateOf(false) }
    val firstKey = remember { FocusRequester() }
    // A search under way (the loading mark where its rows come), and the words of one YouTube Music did not answer
    var asking by remember { mutableStateOf(false) }
    var failedFor by remember { mutableStateOf<String?>(null) }
    val results by produceState<MusicSearch?>(MusicSearchState.results, query) {
        MusicSearchState.query = query
        val words = query.trim()
        if (words.length < 2) {
            value = null
            return@produceState
        }
        synchronized(MusicCache) { MusicCache.searches[words] }?.let { value = it; return@produceState }
        delay(SEARCH_PAUSE)
        // Another query's rows go as this one is asked
        if (value?.query != words) value = null
        asking = true
        try {
            val found = runCatching { searchAll(context, words) }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (found != null) {
                synchronized(MusicCache) { MusicCache.searches[words] = found }
                MusicSearchState.results = found
                value = found
            } else failedFor = words
        } finally {
            asking = false
        }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { query = it }
    }
    val pivot = remember(density) { PivotSpec(with(density) { 24.dp.toPx() }) }
    val menus = LocalCardMenus.current
    // The keys take the focus from the tab only with Down: walking the tabs, the focus stays on them
    val rows = remember { HashMap<String, RowFocus>() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(GUTTER.dp, 150.dp).width(504.dp)) {
            // The field
            Row(Modifier.fillMaxWidth().height(64.dp).drawBehind { glass(look, 22.dp.toPx()) }.padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.search, look.meta, size = 26.dp)
                BasicText(query.ifEmpty { stringResource(R.string.music_search_hint) },
                    style = if (query.isEmpty()) styles.body.copy(color = look.quiet) else styles.body.copy(color = look.text),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(20.dp))
            val rowsOfKeys = if (digits) DIGITS else LETTERS
            Column(verticalArrangement = Arrangement.spacedBy(KEY_GAP.dp), modifier = Modifier.focusProperties {
                up = FocusRequester.Default
            }) {
                rowsOfKeys.forEachIndexed { rowIndex, letters ->
                    Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
                        letters.forEachIndexed { column, char ->
                            MusicKey(KEY, text = char.toString(),
                                modifier = (if (rowIndex == 0 && column == 0) Modifier.focusRequester(firstKey) else Modifier)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when {
                                            rowIndex == 0 && event.key == Key.DirectionUp -> { onUp(); true }
                                            column == 0 && event.key == Key.DirectionLeft -> { onRail(); true }
                                            else -> false
                                        }
                                    }) { query += char }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
                    MusicKey(KEY, text = if (digits) "abc" else "123", small = true, glassy = true) { digits = !digits }
                    MusicKey(KEY, icon = Icons.mic, glassy = true) {
                        runCatching {
                            // Google's speech recognition where the TV has it, as Buscar's mic: Android asked which every time
                            voice.launch(VoiceInput.aimed(context, Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")))
                        }.onFailure { Out.i("music: no voice (${it.javaClass.simpleName})") }
                    }
                    MusicKey(KEY * 2 + KEY_GAP, text = stringResource(R.string.search_space), small = true, glassy = true) { query += " " }
                    MusicKey(KEY, icon = Icons.erase, glassy = true) { query = query.dropLast(1) }
                    MusicKey(KEY * 2 + KEY_GAP, text = stringResource(R.string.search_clear), small = true, glassy = true) { query = "" }
                }
            }
        }
        // The results, each kind a row; the focused row's name comes to the column's top as Inicio's rows settle
        val found = results
        val rowsPivot = remember(density) { PivotSpec(with(density) { SEARCH_ROW_PIVOT.dp.toPx() }) }
        LoadingMark(asking && found == null, Modifier.offset(744.dp, 130.dp).size((1920 - 744 - 96).dp, SEARCH_ROW_H.dp))
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowsPivot) {
        Column(Modifier.offset(744.dp, 130.dp).width(1176.dp).height(950.dp).verticalScroll(rememberScrollState())) {
            if (found != null && found.empty) {
                BasicText(stringResource(R.string.music_search_none, found.query), style = styles.body, modifier = Modifier.padding(start = 24.dp))
            }
            if (found == null && !asking && failedFor == query.trim()) {
                BasicText(stringResource(R.string.music_failed), style = styles.body, modifier = Modifier.padding(start = 24.dp))
            }
            found?.let { search ->
                listOf(R.string.music_songs to search.songs, R.string.music_albums to search.albums,
                    R.string.music_artists to search.artists, R.string.music_lists to search.playlists,
                    R.string.podcast_row to search.podcasts, R.string.podcast_episodes_row to search.episodes)
                    .filter { it.second.isNotEmpty() }
                    .forEach { (label, items) ->
                        val shelf = Shelf(stringResource(label), items)
                        val focus = rows.getOrPut("${search.query}:$label") { RowFocus() }
                        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                            Box(Modifier.padding(start = 0.dp)) {
                                SearchRow(shelf, focus, onOpen, onHeld = { item ->
                                    menus.music(context, item, open = { onOpen(item) }, focusBack = { focus.restore() })
                                })
                            }
                        }
                    }
            }
            // Room under the last row, so it too can come to the column's top
            Spacer(Modifier.height(SEARCH_ROW_H.dp))
        }
        }
    }
}

/** What Buscar of Música had last, so it opens again as it was left (the shots set it). */
internal object MusicSearchState {
    @Volatile var query = ""
    @Volatile var results: MusicSearch? = null
}


/**
 * A search's row of results, as readable as Buscar's (its titles at Inicio's 240x360 posters since 9 December 2026, the
 * household finding them "muy pequeños"): square covers of a poster's size (300, an artist's round), the name at 20 px and
 * the line under it at 19.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchRow(shelf: Shelf, focus: RowFocus, onOpen: (MusicItem) -> Unit, onHeld: (MusicItem) -> Unit) {
    val styles = LocalStyles.current
    Column(Modifier.fillMaxWidth().height(SEARCH_ROW_H.dp)) {
        BasicText(shelf.title, style = styles.rowTitleSmall, maxLines = 1, modifier = Modifier.padding(start = 24.dp, top = 8.dp))
        val state = rememberLazyListState()
        androidx.compose.foundation.lazy.LazyRow(state = state,
            modifier = Modifier.fillMaxWidth().height((LIFT_ROOM_TOP + SEARCH_COVER + 14 + 52 + 20).dp).then(focus.row()),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            itemsIndexed(shelf.items, key = { index, item -> "${item.key}#$index" }) { index, item ->
                val shape = when (item) {
                    is Artist -> com.vesper.tv.ui.look.CardShape.MUSIC_SEARCH_ARTIST
                    is PodcastEpisode -> com.vesper.tv.ui.look.CardShape.MUSIC_SEARCH_EPISODE
                    else -> com.vesper.tv.ui.look.CardShape.MUSIC_SEARCH
                }
                Column(Modifier.width(shape.w.dp).liftedItem().leavingFade(state, index, 24.dp)) {
                    com.vesper.tv.ui.look.LiftCard(shape, onClick = { onOpen(item) },
                        // OK held on what Mi lista can hold: its menu; on a song it is OK, as before
                        onLongClick = if (MusicSaved.savable(item)) ({ onHeld(item) }) else null,
                        modifier = focus.card(index, shelf.items.size),
                        art = {
                            if (item is PodcastEpisode) EpisodePicture(item.cover, EPISODE_SEARCH_PICTURE, it)
                            else MusicCover(item.cover, SEARCH_COVER + 20, it, outside = item.outside)
                        },
                        overlay = { if (item is PodcastEpisode) item.progress()?.let { CardBar(it) } })
                    Spacer(Modifier.height(14.dp))
                    BasicText(item.title, style = styles.castName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.zIndex(2f))
                    Spacer(Modifier.height(4.dp))
                    BasicText(item.shownLine(), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.zIndex(2f))
                }
            }
        }
    }
}

/** A search result's cover, and its row from its name to the next one's: the name, the lift's room, the cover, two lines. */
private const val SEARCH_COVER = 300
private const val SEARCH_ROW_H = 8 + 36 + LIFT_ROOM_TOP + SEARCH_COVER + 14 + 52 + 20
/** Where the focused card's top settles in the results' column: its row's name above it, at the column's top. */
private const val SEARCH_ROW_PIVOT = 8 + 36 + LIFT_ROOM_TOP

/**
 * The searches at once: songs, albums, artists and featured and community lists (YouTube Music's filters), YouTube's
 * pódcasts and their episodes (its chips for them), and Apple's directory's podcasts (through the outside client), those
 * of a name YouTube has already left out.
 */
private suspend fun searchAll(context: Context, words: String): MusicSearch = coroutineScope {
    val tube = MusicHub.tube(context)
    fun ask(params: String) = async {
        runCatching { MusicParse.search(tube.search(words, params)) }.onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptyList())
    }
    val songs = ask(SONGS)
    val albums = ask(ALBUMS)
    val artists = ask(ARTISTS)
    val lists = ask(LISTS)
    val podcasts = async {
        runCatching { Podcasts.search(context, words) }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
    }
    val tubePodcasts = async {
        runCatching { TubePodcasts.search(context, words) }.onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptyList<Podcast>() to emptyList())
    }
    val (shows, episodes) = tubePodcasts.await()
    // YouTube's shows first (where the household watches them), then Apple's of another name
    val names = shows.map { it.title.trim().lowercase() }.toSet()
    MusicSearch(words, songs.await().filterIsInstance<Song>(), albums.await().filterIsInstance<Collection>(),
        artists.await().filterIsInstance<Artist>(), lists.await().filterIsInstance<Collection>(),
        shows + podcasts.await().filter { it.title.trim().lowercase() !in names }, episodes)
}

// YouTube Music's search filters (its chips' params, December 2026)
private const val SONGS = "EgWKAQIIAWoSEAUQCRADEAQQEBAKEA4QFRAR"
private const val ALBUMS = "EgWKAQIYAWoSEAUQCRADEAQQEBAKEA4QFRAR"
private const val ARTISTS = "EgWKAQIgAWoSEAUQCRADEAQQEBAKEA4QFRAR"
private const val LISTS = "EgeKAQQoADgBahIQBRAJEAMQBBAQEAoQDhAVEBE%3D"

/** A key of Música's Buscar (Buscar's look): a letter on nothing, or glass with a word or an icon, lit with the focus. */
@Composable
private fun MusicKey(width: Int, modifier: Modifier = Modifier, text: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
                     glassy: Boolean = false, small: Boolean = false, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .size(width.dp, KEY.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.1f) * p
            scaleY = 1f + Motion.zoom(.1f) * p
        }
        .drawBehind {
            val p = lift.value
            val radius = 18.dp.toPx()
            if (glassy && p < .99f) glass(look, radius)
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }, contentAlignment = Alignment.Center) {
        val color = lerp(look.text, look.ink, lift.value)
        if (icon != null) Icon(icon, color, size = 26.dp)
        else if (text != null) {
            val size = if (small) 21f else 26f
            BasicText(text, style = styles.button.copy(color = color, fontSize = styles.button.fontSize * size / 24f,
                fontWeight = styles.pill.fontWeight), maxLines = 1)
        }
    }
}

// ----- an album's or a playlist's page -------------------------------------------------------------------------

/**
 * An album, a playlist or a mix: its cover, name and who made it at the left, Reproducir, Aleatorio, the artist's page and
 * Mi lista's heart, its songs at the right (more as the list nears its end). OK on a song plays the list from it and opens
 * Sonando ahora.
 */
@Composable
private fun CollectionView(collection: Collection, onPlaying: () -> Unit, onArtist: (Artist) -> Unit, onPlace: (Place) -> Boolean,
                           onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scope = rememberCoroutineScope()
    val covered = LocalCovered.current
    val play = remember { FocusRequester() }
    // Right from the buttons: the first song in view, not the one level with them
    val firstSong = remember { FocusRequester() }
    // The rail, opened by Left on Reproducir (the page's left edge)
    var railOpen by remember { mutableStateOf(false) }
    var atEdge by remember { mutableStateOf(true) }
    val list = rememberLazyListState()
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var more by remember { mutableStateOf<String?>(null) }
    val page by produceState<MusicLoad<CollectionPage>>(
        synchronized(MusicCache) { MusicCache.pages[collection.id] }?.let { MusicLoad.Ready(it) } ?: MusicLoad.Loading, collection.id) {
        val kept = synchronized(MusicCache) { MusicCache.pages[collection.id] }
        if (kept == null) {
            value = musicLoad {
                MusicParse.collection(collection.id, MusicHub.tube(context).browse(collection.id)) ?: throw MusicException(404)
            }
        }
        (value as? MusicLoad.Ready)?.value?.let { found ->
            synchronized(MusicCache) { MusicCache.pages[collection.id] = found }
            songs = found.songs
            more = found.more
        }
    }
    val shown = (page as? MusicLoad.Ready)?.value
    // More songs as the list nears its end (a long playlist, the liked songs)
    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= songs.size - 8 } }
    LaunchedEffect(nearEnd, more) {
        val token = more ?: return@LaunchedEffect
        if (!nearEnd) return@LaunchedEffect
        val (items, next) = runCatching { MusicParse.continued(MusicHub.tube(context).more(token)) }.getOrNull() ?: return@LaunchedEffect
        songs = songs + items.filterIsInstance<Song>().map { it.copy(cover = it.cover ?: shown?.cover) }
        more = next
    }
    fun start(index: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        if (shuffle) MusicHub.playAll(context, songs, shuffle = true, playlistId = shown?.playlistId)
        else MusicHub.play(context, songs, index, shown?.playlistId ?: collection.playlistId)
        scope.launch { MusicRecent.played(context, collection.copy(cover = collection.cover ?: shown?.cover)) }
        onPlaying()
    }
    LaunchedEffect(shown != null, covered) {
        if (covered || shown == null) return@LaunchedEffect
        awaitFrame()
        runCatching { play.requestFocus() }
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
                event.key == Key.DirectionLeft && atEdge -> {
                    railOpen = true
                    true
                }
                else -> false
            }
        }) {
        // The cover's light to the screen's foot, under a flat veil of the page's ground (a gradient over the whole screen
        // costs the Streamer's GPU; a light cut short drew a line across the page)
        Ambient(shown?.cover ?: collection.cover, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(look.ground.copy(alpha = .78f)))
        Column(Modifier.offset(GUTTER.dp, 110.dp).width(440.dp)) {
            MusicCover(shown?.cover ?: collection.cover, 544, Modifier.size(400.dp).clip(RoundedCornerShape(20.dp)))
            Spacer(Modifier.height(26.dp))
            BasicText(kindWord(collection.kind).uppercase(), style = styles.eyebrow, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            BasicText(shown?.title ?: collection.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            // Who made it, unless it is the account itself (one of the household's own lists)
            val by = AccountWords.line(shown?.by?.name ?: collection.subtitle, AccountName.current)
            BasicText(listOfNotNull(by.takeIf { it.isNotEmpty() }, shown?.detail?.takeIf { it.isNotEmpty() }).joinToString(" · "),
                style = styles.meta, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(26.dp))
            val toSongs = Modifier.focusProperties { if (songs.isNotEmpty()) right = firstSong }
            // Never narrowed by the column: the heart last keeps its size and nothing before it moves
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PillButton(stringResource(R.string.play), Icons.play, onClick = { start(0) },
                    modifier = Modifier.focusRequester(play).onFocusChanged { if (it.isFocused) atEdge = true })
                val author = shown?.by
                val authorId = author?.id?.takeIf { it.startsWith("UC") }
                PillButton(stringResource(R.string.music_shuffle), MusicIcons.shuffle, onClick = { start(0, shuffle = true) }, round = true,
                    modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false })
                if (author != null && authorId != null) {
                    PillButton(stringResource(R.string.music_artist), Icons.user, onClick = {
                        onArtist(Artist(authorId, author.name, "", null))
                    }, round = true, modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false })
                }
                // Mi lista keeps it as its card draws it: the page's name, cover and maker where the card had none
                // (an album opened from Sonando ahora)
                MyListHeart(collection.copy(title = shown?.title ?: collection.title, cover = collection.cover ?: shown?.cover,
                    subtitle = collection.subtitle.ifEmpty { shown?.by?.name.orEmpty() }),
                    modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false }.then(toSongs))
            }
        }
        when (page) {
            is MusicLoad.Failed -> BasicText(stringResource(R.string.music_failed), style = styles.body,
                modifier = Modifier.offset(680.dp, 140.dp))
            else -> Unit
        }
        LoadingMark(page is MusicLoad.Loading, Modifier.offset(660.dp, 100.dp).size(1100.dp, 600.dp))
        // Down at the last song stays there (it went to the buttons, below at the left)
        LazyColumn(state = list, modifier = Modifier.offset(660.dp, 100.dp).width(1100.dp).height(940.dp)
            .onFocusChanged { if (it.hasFocus) atEdge = false }
            .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } },
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(songs, key = { index, song -> "${song.id}#$index" }) { index, song ->
                SongLine(song, if (collection.kind == com.vesper.tv.music.CollectionKind.ALBUM ||
                    collection.kind == com.vesper.tv.music.CollectionKind.SINGLE) index + 1 else null,
                    if (index == list.firstVisibleItemIndex) Modifier.focusRequester(firstSong) else Modifier,
                    showCover = collection.kind != com.vesper.tv.music.CollectionKind.ALBUM &&
                        collection.kind != com.vesper.tv.music.CollectionKind.SINGLE, onClick = { start(index) })
            }
        }
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))
        // Música's place, or Mi lista's for a page opened from there
        Rail(LocalPlace.current, railOpen,
            onPick = { picked ->
                railOpen = false
                if (onPlace(picked)) return@Rail
                runCatching { play.requestFocus() }
            },
            onLeave = {
                railOpen = false
                runCatching { play.requestFocus() }
            })
    }
}

// ----- an artist's page ------------------------------------------------------------------------------------

/** An artist: their banner as the page's light, their name, Aleatorio, Mix and Mi lista's heart, then their rows. */
@Composable
private fun ArtistView(artist: Artist, onOpen: (MusicItem) -> Unit, onPlaying: () -> Unit, onPlace: (Place) -> Boolean,
                       onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val menus = LocalCardMenus.current
    val first = remember { FocusRequester() }
    val rows = remember { HashMap<Int, RowFocus>() }
    var focusedRow by remember { mutableIntStateOf(-1) }
    // The rail, opened by Left on Aleatorio or a row's first card
    var railOpen by remember { mutableStateOf(false) }
    var atEdge by remember { mutableStateOf(true) }
    val page by produceState<MusicLoad<ArtistPage>>(
        synchronized(MusicCache) { MusicCache.artists[artist.id] }?.let { MusicLoad.Ready(it) } ?: MusicLoad.Loading, artist.id) {
        if (value is MusicLoad.Ready) return@produceState
        value = musicLoad { MusicParse.artist(artist.id, MusicHub.tube(context).browse(artist.id)) ?: throw MusicException(404) }
        (value as? MusicLoad.Ready)?.value?.let { found -> synchronized(MusicCache) { MusicCache.artists[artist.id] = found } }
    }
    val shown = (page as? MusicLoad.Ready)?.value
    val scroll = remember { Animatable(0f) }
    LaunchedEffect(focusedRow) {
        scroll.animateTo(focusedRow.coerceAtLeast(0) * MUSIC_ROW_H.toFloat() + if (focusedRow >= 0) 140f else 0f,
            tween(280, easing = FastOutSlowInEasing))
    }
    val pivot = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val scrims by produceState<ImageBitmap?>(null, look, density.density) {
        value = withContext(Dispatchers.Default) { Baked.listScrims(look, density.density) }
    }
    LaunchedEffect(shown != null, covered) {
        if (covered || shown == null) return@LaunchedEffect
        awaitFrame()
        if (focusedRow < 0 || rows[focusedRow]?.restore() != true) runCatching { first.requestFocus() }
    }
    fun start(begin: com.vesper.tv.music.Start?) {
        val videoId = begin?.videoId ?: return
        MusicHub.radioFrom(context, videoId, begin.playlistId, begin.params)
        onPlaying()
    }
    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            if (event.key == Key.DirectionLeft && atEdge) {
                railOpen = true
                return@onPreviewKeyEvent true
            }
            if (event.key != Key.Back) return@onPreviewKeyEvent false
            if (focusedRow >= 0) {
                focusedRow = -1
                runCatching { first.requestFocus() }
            } else onBack()
            true
        }) {
        Box(Modifier.fillMaxWidth().height(MUSIC_AMBIENT.dp).graphicsLayer {
            translationY = -scroll.value.dp.toPx() * .35f
        }) {
            HeroBackdrop(shown?.banner?.let { MusicParse.sizedWide(it, 1920, 800) })
        }
        scrims?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height((MUSIC_AMBIENT + 4).dp))
        }
        Column(Modifier.offset(GUTTER.dp, 150.dp).graphicsLayer { alpha = 1f - (scroll.value / 300f).coerceIn(0f, 1f) }) {
            BasicText(stringResource(R.string.music_artist).uppercase(), style = styles.eyebrow, maxLines = 1)
            Spacer(Modifier.height(10.dp))
            BasicText(shown?.name ?: artist.title, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(1300.dp))
            Spacer(Modifier.height(10.dp))
            (shown?.subtitle ?: artist.subtitle).takeIf { it.isNotEmpty() }?.let { BasicText(it, style = styles.meta, maxLines = 1) }
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PillButton(stringResource(R.string.music_shuffle), MusicIcons.shuffle, onClick = { start(shown?.shuffle) },
                    modifier = Modifier.focusRequester(first).onFocusChanged {
                        if (it.hasFocus) focusedRow = -1
                        if (it.isFocused) atEdge = true
                    })
                if (shown?.radio != null) {
                    PillButton(stringResource(R.string.music_radio), MusicIcons.radio, onClick = { start(shown.radio) },
                        modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false })
                }
                // Mi lista keeps them as their card draws them: the page's name and line where the card had none (an artist
                // opened from an album's page or Sonando ahora)
                MyListHeart(artist.copy(title = shown?.name ?: artist.title, subtitle = artist.subtitle.ifEmpty { shown?.subtitle.orEmpty() }),
                    modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false })
            }
        }
        Column(Modifier.fillMaxWidth().offset(y = (MUSIC_TOP + 120).dp).graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
            shown?.shelves.orEmpty().forEachIndexed { index, shelf ->
                Faded(shown = focusedRow <= index) {
                    MusicRowView(shelf, pivot, rows.getOrPut(index) { RowFocus() },
                        onFocused = { card, _ ->
                            focusedRow = index
                            atEdge = card == 0
                        }, onClick = { _, item -> onOpen(item) },
                        onLongClick = { _, item ->
                            menus.music(context, item, open = { onOpen(item) }, focusBack = {
                                if (rows[index]?.restore() != true) runCatching { first.requestFocus() }
                            })
                        })
                }
            }
        }
        if (page is MusicLoad.Failed) {
            BasicText(stringResource(R.string.music_failed), style = styles.body, modifier = Modifier.offset(GUTTER.dp, 420.dp))
        }
        LoadingMark(page is MusicLoad.Loading, Modifier.offset(GUTTER.dp, (MUSIC_TOP + 120).dp).size(ROW_SPAN.dp, MUSIC_ROW_H.dp))
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp))
        Rail(LocalPlace.current, railOpen,
            onPick = { picked ->
                railOpen = false
                if (onPlace(picked)) return@Rail
                if (focusedRow < 0 || rows[focusedRow]?.restore() != true) runCatching { first.requestFocus() }
            },
            onLeave = {
                railOpen = false
                if (focusedRow < 0 || rows[focusedRow]?.restore() != true) runCatching { first.requestFocus() }
            })
    }
}
