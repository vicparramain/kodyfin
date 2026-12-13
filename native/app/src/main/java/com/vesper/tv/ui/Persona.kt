package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.jellyfin.Credit
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.PersonPage
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Roles
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.jellyfin.sameTitle
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.OnService
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.PutAside
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.CAPTION_ROOM
import com.vesper.tv.ui.look.CardPage
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.DetailsPage
import com.vesper.tv.ui.look.DetailsPageFrame
import com.vesper.tv.ui.look.DockCaption
import com.vesper.tv.ui.look.EmptyState
import com.vesper.tv.ui.look.SelectChip
import com.vesper.tv.ui.look.Hairline
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.PEEK_LEAST
import com.vesper.tv.ui.look.POSTER_CARD_H
import com.vesper.tv.ui.look.PagePart
import com.vesper.tv.ui.look.PosterCard
import com.vesper.tv.ui.look.ROW_HEADING_H
import com.vesper.tv.ui.look.SmallPill
import com.vesper.tv.ui.look.Type
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.glideTo
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.peekUnder
import com.vesper.tv.ui.look.rememberLoadingShown
import com.vesper.tv.ui.look.rememberPageShade
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt

/*
 * Someone's page as Vesper Home's person sheet (github.com/KC900/vesper-home, DetailsSheet's person view, and its backTo:
 * Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home contributors, MIT licence,
 * assets/licenses/VesperHome-MIT.txt). Its measures are its dp twice, on the Board's 1920; a page the whole screen since
 * 13 December 2026 (the household: the card in the middle «se come espacio útil»).
 */
/** The round photo: someone in a row's (CardShape.PERSON, 180), on their own page too. */
private const val PHOTO = 180
// Its rows' posters are the standard poster card (look.md: 288x432, their names and lines under them), and the page's
// first view holds the head and Para ver whole: the eyebrow's line as high as its words, Volver over it; the bio in two
// lines (Leer más for the rest); Para ver right under the head (the household, 13 December 2026: «mucho espacio muerto»)
/** The page's top, over the photo and the name: the page's own. */
private const val PAGE_TOP = DetailsPage.PAD_TOP
/** From the photo to the eyebrow, the name and the bio (its 18 dp). */
private const val INFO_GAP = 36
/** The bio's lines, beside the photo: they end where a title's plot does, within the page's shade (pageShade). */
private const val BIO_W = DetailsPage.WORDS_END - DetailsPage.PAD_X - PHOTO - INFO_GAP
/** The eyebrow's line; Volver (56 high) stands over it, centred on it, taking no more room. */
private const val EYEBROW_H = 36
/** The bio's lines in the page's first view: one under a name in two. */
private const val BIO_LINES = 2
/** The head's divider: its margin over it and under it. */
private const val DIVIDER_TOP = 18
private const val DIVIDER_BOTTOM = 14
/**
 * Para ver's posters under its heading's top: as a row's under its name (CardShape.POSTER's titleToCards), lower beside the
 * filters' chips, so a focused poster's zoom and ring stay clear of them.
 */
private const val POSTERS_TOP = 66
private const val POSTERS_TOP_FILTERED = 76
/** How far under Para ver (its foot's margin included) the rest of the career begins (CardPage), as far as a title's parts. */
private const val UNDER_TOP = 20

private enum class Filter { ALL, MOVIES, SERIES }

private fun Filter.keeps(kind: Kind) = this == Filter.ALL || (this == Filter.MOVIES) == (kind == Kind.MOVIE)

/**
 * What TMDb adds to someone's page (CareerKeeper): the library's titles Jellyfin's credits leave out, those
 * on the household's services, what else they did, the services' logos and the day it was asked.
 */
internal class PersonCareer(val library: List<Credit>, val onServices: List<OnService>, val elsewhere: List<CareerCredit>,
                           val logos: Map<Int, String>, val today: String)

/** A poster of Para ver: a title of the library's ([credit]), or one on a service of the household's ([outside]). */
private class ToWatch(val key: String, val kind: Kind, val name: String, val year: Int?, val role: String?,
                      val credit: Credit? = null, val outside: OnService? = null) {
    companion object {
        fun of(credit: Credit) = ToWatch("v:${credit.title.id}", credit.title.kind, credit.title.name, credit.title.year,
            credit.role, credit = credit)

        fun of(on: OnService) = ToWatch("s:${on.credit.ref.kind}:${on.credit.ref.id}", on.credit.ref.kind, on.credit.name,
            on.credit.date.take(4).toIntOrNull(), on.credit.role, outside = on)
    }
}

/**
 * Someone's page, over the title's page it was opened from, the whole screen (Vesper Home's person sheet until 13 December
 * 2026). Their photo, what they do, when
 * and where they were born, their name and two lines of their bio (Leer más), "‹ Volver a" the title; then Para ver:
 * their films and series in the library, the newest first, then those on the household's services with the service's
 * logo (OK opens its app); and under the page's first view También en su carrera, what else they did, the newest first.
 * Todo, Películas and Series apart when they have both. TMDb's part comes a moment after the library's, kept six hours.
 */
@Composable
fun PersonaScreen(person: Person, from: Title?, refresh: Int, onOpen: (Title) -> Unit, onPlay: (UUID, Int) -> Unit,
                  onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var page by remember(person.id) { mutableStateOf<PersonPage?>(null) }
    // Jellyfin, then TMDb, asked: the loading mark shows where what they bring will come, until they answer
    var asking by remember(person.id) { mutableStateOf(false) }
    var askingCareer by remember(person.id) { mutableStateOf(false) }
    // Jellyfin did not answer: a sentence where Para ver would be, never a blank
    var failed by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id, refresh) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        asking = true
        runCatching { withContext(Dispatchers.IO) { server.persona(person.id) } }
            .onSuccess {
                page = it
                failed = false
                Out.i("persona: ${it.credits.size} titles in ${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure {
                if (it is CancellationException) return@onFailure
                Out.failure("persona: Jellyfin failed", it)
                failed = true
            }
        // A newer read took over when this one was cancelled: it says when it is done
        if (isActive) asking = false
    }
    var career by remember(person.id) { mutableStateOf<PersonCareer?>(null) }
    LaunchedEffect(page?.tmdb, refresh) {
        val loaded = page ?: return@LaunchedEffect
        val tmdbId = loaded.tmdb ?: return@LaunchedEffect
        val app = VesperApp.of(context)
        val server = app.server() ?: return@LaunchedEffect
        val key = server.config.tmdbKey ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        askingCareer = true
        runCatching {
            withContext(Dispatchers.IO) {
                val index = DailyKeeper.index(context) ?: return@withContext null
                val tmdb = Tmdb(app.http, key)
                val found = CareerKeeper.career(context, tmdb, tmdbId, loaded.part, index,
                    loaded.credits.map { it.title.id }.toSet()) ?: return@withContext null
                val roles = found.library.associate { it.first to it.second.role }
                val more = server.titles(found.library.map { it.first }).map { Credit(it, roles[it.id]) }
                PersonCareer(more, found.onServices, found.elsewhere, ProviderLogos.fresh(context, tmdb),
                    LocalDate.now(ZoneId.systemDefault()).toString())
            }
        }.onSuccess { found ->
            career = found
            if (found != null) {
                Out.i("persona: ${found.library.size} more of the library, ${found.onServices.size} on services, " +
                    "${found.elsewhere.size} elsewhere in ${SystemClock.uptimeMillis() - started} ms")
            }
        }.onFailure { if (it !is CancellationException) Out.failure("persona: TMDb failed", it) }
        if (isActive) askingCareer = false
    }
    PersonaContent(person, from, page, career, onOpen, onPlace, onHome, onBack, onPlay,
        loading = asking && page == null, careerLoading = askingCareer && career == null, failed = failed && page == null)
}

/**
 * Someone's page; [loading] while Jellyfin's first answer for it has not come, [careerLoading] while TMDb's part of
 * their career has not (the loading mark where each will come), [failed] once Jellyfin's did not (a sentence there).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PersonaContent(person: Person, from: Title?, page: PersonPage?, career: PersonCareer?, onOpen: (Title) -> Unit,
                           onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit,
                           onPlay: (UUID, Int) -> Unit = { _, _ -> }, loading: Boolean = false, careerLoading: Boolean = false,
                           failed: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalLook.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    val root = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val bio = remember { FocusRequester() }
    val scroll = rememberScrollState()
    // The artwork on the screen as the page opens (the title's page's, from under it): the page's own fades in over it,
    // never over the bare ground
    val frost = LocalFrost.current
    val startArt = remember(person.id) { frost?.art }
    // The page's shade, baked once a theme: the page draws nothing until it is there, never its artwork without it
    val shade = rememberPageShade(look)
    // Its words show once Jellyfin has answered for them, or after a moment with what the face that opened it knew (a
    // title's page's wait), or once Jellyfin has failed: never a name over a blank, its eyebrow and bio popping in
    var waited by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id) {
        delay(OPEN_WAIT_MS)
        waited = true
    }
    val ready = page != null || waited || failed
    // The words have shown (DetailsPageFrame): what comes after them fades in where it stands ([PagePart])
    var wordsShown by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(ready) { if (ready) wordsShown = true }
    var filter by remember { mutableStateOf(Filter.ALL) }
    val menus = LocalCardMenus.current
    // What No me interesa put aside leaves Para ver at once (PutAside); what the household has seen (Ya la he visto, Trakt's
    // history) stays, with its tick: someone's page is their work, not a suggestion (the household, 13 December 2026:
    // «marco pelis como vistas, me desaparecen en vez de quedar con la marca de visto»)
    val putAsideVersion = PutAside.version
    val notForMe = remember(putAsideVersion) { PutAside.notForMe(context) }
    val seenAside = remember(putAsideVersion) { PutAside.refs(context) - notForMe }
    // Jellyfin first: the library's titles, then the services' (one entry a title), then what else they did
    val credits = (page?.credits.orEmpty() + career?.library.orEmpty()).distinctBy { it.title.sameTitle() }
    val toWatch = remember(credits, career, notForMe) {
        credits.map { ToWatch.of(it) } + career?.onServices.orEmpty().filter { it.credit.ref !in notForMe }.map { ToWatch.of(it) }
    }
    val elsewhere = career?.elsewhere.orEmpty()
    val movies = toWatch.count { it.kind == Kind.MOVIE } + elsewhere.count { it.ref.kind == Kind.MOVIE }
    val series = toWatch.count { it.kind == Kind.SERIES } + elsewhere.count { it.ref.kind == Kind.SERIES }
    val filters = if (movies > 0 && series > 0) Filter.entries.toList() else emptyList()
    val shown = toWatch.filter { filter.keeps(it.kind) }
    val shownCareer = elsewhere.filter { filter.keeps(it.ref.kind) }
    val logos = career?.logos.orEmpty()
    // The filters' row starts at the one chosen
    val filterFocus = remember(filter, filters.size) { RowFocus(filters.indexOf(filter).coerceAtLeast(0)) }
    // A filter's titles start at their first, as a row entered anew
    val postersFocus = remember(filter) { RowFocus() }
    val careerFocus = remember(filter) { RowFocus() }
    var inFilters by remember { mutableStateOf(false) }
    var inPosters by remember { mutableStateOf(false) }
    var inCareer by remember { mutableStateOf(false) }
    var inBio by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf<ToWatch?>(null) }
    var sheet by remember { mutableStateOf<CareerCredit?>(null) }
    // The sheet gone, the focus back on the title it was opened from, once the sheet has left the page (its focus kept in it)
    var sheetBack by remember { mutableStateOf(false) }
    val name = page?.name?.takeIf { it.isNotEmpty() } ?: person.name
    val overview = page?.overview?.takeIf { it.isNotBlank() }
    // Leer más: the whole bio over the page (FullText), the bio keeping the focus to come back to
    var reading by remember(person.id) { mutableStateOf(false) }
    val readFirst = remember { FocusRequester() }
    var readBack by remember { mutableStateOf(false) }
    LaunchedEffect(readBack) {
        if (!readBack) return@LaunchedEffect
        awaitFrame()
        runCatching { bio.requestFocus() }
        readBack = false
    }
    fun closeReading() {
        reading = false
        readBack = true
    }
    // The page's last row: Para ver's titles, or with none (under a filter too) the rest of their career in its place;
    // under it, the rest of their career when Para ver is there
    val careerFirst = shown.isEmpty() && shownCareer.isNotEmpty()
    val under = shown.isNotEmpty() && shownCareer.isNotEmpty()

    /** The focus back where it was: the filters or a row of titles, Volver while they load. */
    fun focusBack() {
        if (inFilters && filterFocus.restore()) return
        if (inCareer && careerFocus.restore()) return
        if (postersFocus.restore() || careerFocus.restore()) return
        if (runCatching { back.requestFocus() }.getOrDefault(false)) return
        runCatching { root.requestFocus() }
    }
    LaunchedEffect(sheetBack) {
        if (!sheetBack) return@LaunchedEffect
        awaitFrame()
        if (!careerFocus.restore()) focusBack()
        sheetBack = false
    }

    /** OK on a service's title: its app on the TV, on the title's search where it has one (Kodyfin's elsewhere). */
    fun openOutside(on: OnService) {
        scope.launch {
            if (!AppCatalog.openService(context, on.service, on.credit.name)) Out.i("persona: ${on.service.key}'s app did not open")
        }
    }
    /** What the cards' menus do here: a title's page over this one, the player, a service's app. */
    val actions = remember(onOpen, onPlay, career) {
        CardActions(open = onOpen, play = onPlay, outside = { mark, _ ->
            career?.onServices?.firstOrNull { it.credit.ref == mark.ref }?.let(::openOutside)
        })
    }
    // The page takes the focus as it opens, on Volver (Vesper Home's), so no key reaches the page under it. As its words
    // show, its first title takes it where Para ver is there with them; what comes later never moves it (it used to jump
    // from Volver to the first poster as the page filled)
    LaunchedEffect(Unit) {
        awaitFrame()
        if (!runCatching { back.requestFocus() }.getOrDefault(false)) runCatching { root.requestFocus() }
    }
    var placed by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (!ready || placed) return@LaunchedEffect
        placed = true
        if (shown.isEmpty() && shownCareer.isEmpty()) return@LaunchedEffect
        repeat(3) {
            awaitFrame()
            // Not once the household has moved on from Volver themselves, to the bio or the filters
            if (reading || inBio || inFilters) return@LaunchedEffect
            if (postersFocus.restore() || careerFocus.restore()) return@LaunchedEffect
        }
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        // A sheet over the page (a trailer opened from it) gives its own focus back
        if (sheet != null) return@LaunchedEffect
        awaitFrame()
        focusBack()
    }

    // The page's column moves only here: its first view while the focus is in it (Para ver whole in it, by the page's top
    // margin where a name in two lines needs it); with the focus under it, up until the rest of the career shows whole,
    // Para ver's divider then at the page's top if they fit, else its own heading there, as a row lands on Inicio
    var headHeight by remember { mutableIntStateOf(0) }
    var rowsHeight by remember { mutableIntStateOf(0) }
    var underHeight by remember { mutableIntStateOf(0) }
    // A title's sheet opened from the rest of the career keeps the page where it was under it
    val inUnder = under && (inCareer || sheet != null)
    val inRows = inPosters || inFilters || inCareer && !under
    // Where the column goes for the focus, worked out as the page composes: what shows at the screen's foot follows it
    val underAt = with(density) { headHeight + UNDER_TOP.dp.roundToPx() }
    val target = with(density) {
        val top = DetailsPage.PAD_TOP.dp.toPx()
        val bottom = DetailsPage.PAD_BOTTOM.dp.toPx()
        val card = DetailsPage.H.dp.toPx()
        val divider = if (rowsHeight > 0) headHeight - bottom - rowsHeight + DIVIDER_TOP.dp.toPx() else headHeight.toFloat()
        when {
            inUnder && underHeight > 0 -> {
                val need = underAt + underHeight + bottom - card
                if (need <= divider) maxOf(need, divider - top) else underAt - top
            }
            inRows -> headHeight - card
            else -> 0f
        }.roundToInt().coerceAtLeast(0)
    }
    // The rest of the career follows Para ver at the section's gap (CardPage); where only a sliver of it would show at the
    // screen's foot, the page where the focus puts it, it hides there while the focus is above it, and comes as the page
    // moves down to it
    val peeks = headHeight > 0 && with(density) {
        peekUnder(headHeight - target, UNDER_TOP.dp.roundToPx(), DetailsPage.H.dp.roundToPx()) >= PEEK_LEAST.dp.roundToPx()
    }
    val underShown by animateFloatAsState(if (peeks || inUnder) 1f else 0f, Motion.fade(), label = "under")
    // As Inicio's shelves glide: a key pressed again takes the move on from where it is
    LaunchedEffect(target) { scroll.glideTo(target) }

    Box(Modifier
        .fillMaxSize()
        // Covered, nothing of it draws, its ground included; nor before its shade is baked
        .drawWithContent { if (!covered && shade != null) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            // Before the page shows, OK picks nothing on it: a second OK from the face would close it unseen
            if (!ready && (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                return@onPreviewKeyEvent true
            }
            // The sheet over the page takes its own keys
            if (event.type != KeyEventType.KeyDown || sheet != null) return@onPreviewKeyEvent false
            // Leer más's text: Back closes it, back on the bio; Up and Down go on to it, which moves a long text
            if (reading) {
                if (event.key == Key.Back) closeReading()
                return@onPreviewKeyEvent event.key == Key.Back
            }
            if (event.key == Key.Back) {
                onBack()
                true
            } else false
        }
        .focusRequester(root)
        .focusable()
    ) {
        // The artwork of the title it came from full screen (else what lay under it), the page over it the whole screen
        // (the household, 13 December 2026): Inicio's shade, the ground deeper as the page moves down to the career
        if (from != null) HeroBackdrop(from.backdrop, standIn = from.art, start = startArt) else ArtUnder(0f)
        DetailsPageFrame(shade, moved = { scroll.value }, ready = ready) {
            // The column scrolls only where the page moves it, never to bring a piece into view itself
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
                CardPage(scroll, UNDER_TOP.dp, underAlpha = { underShown }, head = {
                    Column(Modifier
                        .fillMaxWidth()
                        .onSizeChanged { headHeight = it.height }
                        .padding(top = PAGE_TOP.dp, bottom = DetailsPage.PAD_BOTTOM.dp)) {
                        Row(Modifier.padding(horizontal = DetailsPage.PAD_X.dp)) {
                            Photo(person.photoLarge ?: page?.photo, name)
                            Column(Modifier.weight(1f).padding(start = INFO_GAP.dp)) {
                                Row(Modifier.height(EYEBROW_H.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val eyebrow = eyebrowOf(page)
                                    Box(Modifier.weight(1f)) {
                                        if (eyebrow != null) PagePart(wordsShown) { Caps(eyebrow, 20, look.accent, shadow = true) }
                                    }
                                    val label = from?.let { stringResource(R.string.back_to, backTo(it.name, it.year, name)) }
                                        ?: stringResource(R.string.sheet_close)
                                    // Its own height, over the eyebrow's line and centred on it
                                    SmallPill(label, onClick = onBack, modifier = Modifier.wrapContentHeight(unbounded = true)
                                        .padding(start = 20.dp).focusRequester(back))
                                }
                                // As a title's name on its page, two lines at most
                                var nameLines by remember(name) { mutableIntStateOf(1) }
                                BasicText(name, Modifier.padding(top = 4.dp), style = Type.placeTitle.copy(shadow = Cinema.shadow),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { nameLines = it.lineCount })
                                // Cut, it ends in "… Leer más" and takes the focus (PlotPanel); its lines run on as one paragraph
                                overview?.let { text ->
                                    PagePart(wordsShown) {
                                        PagePlot(text.lines().filter { it.isNotBlank() }.joinToString(" ") { it.trim() }, Type.plot,
                                            maxLines = if (nameLines > 1) 1 else BIO_LINES, width = BIO_W.dp,
                                            onRead = { reading = true }, requester = bio,
                                            modifier = Modifier.padding(top = 12.dp).onFocusChanged { inBio = it.isFocused })
                                    }
                                }
                            }
                        }
                        // Para ver right under the head (as a title's rows), the loading mark in its place until it comes
                        if (loading || careerLoading || shown.isNotEmpty() || shownCareer.isNotEmpty()) {
                            Column(Modifier.fillMaxWidth().onSizeChanged { rowsHeight = it.height }) {
                                Hairline(Modifier.padding(start = DetailsPage.PAD_X.dp, end = DetailsPage.PAD_X.dp, top = DIVIDER_TOP.dp,
                                    bottom = DIVIDER_BOTTOM.dp))
                                // The row's heading as every row's, its filters by it; else its count and, while the row
                                // has the focus, where the focus stands in it
                                val rowFocus = if (careerFirst) careerFocus else postersFocus
                                val rowCount = if (careerFirst) shownCareer.size else shown.size
                                val rowFocused = if (careerFirst) inCareer else inPosters
                                Row(Modifier.fillMaxWidth().padding(horizontal = DetailsPage.PAD_X.dp).height(ROW_HEADING_H.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    val heading = stringResource(if (careerFirst) R.string.also_career else R.string.to_watch)
                                    if (filters.isNotEmpty()) {
                                        ChipsHeading(heading)
                                        // The focus on a filter applies it
                                        Row(filterFocus.row(Modifier.padding(start = 20.dp).onFocusChanged { inFilters = it.hasFocus }),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            filters.forEachIndexed { index, each ->
                                                val label = when (each) {
                                                    Filter.ALL -> stringResource(R.string.filter_all, movies + series)
                                                    Filter.MOVIES -> stringResource(R.string.filter_movies, movies)
                                                    Filter.SERIES -> stringResource(R.string.filter_series, series)
                                                }
                                                SelectChip(label, on = each == filter, onClick = { filter = each },
                                                    modifier = filterFocus.card(index, filters.size), onFocused = { if (it) filter = each })
                                            }
                                        }
                                    } else {
                                        PageRowHeading(heading, rowFocus, rowCount, rowFocused,
                                            note = if (careerFirst) stringResource(R.string.also_career_note) else countNote(shown))
                                    }
                                    Box(Modifier.weight(1f).padding(start = 24.dp), contentAlignment = Alignment.CenterEnd) {
                                        FocusedLine(focused, shown = inPosters)
                                    }
                                }
                                // The posters as a row's under its name (Buscar's, Inicio's), room over them for the focus's zoom;
                                // until they come, glass in their places with the loading mark over them
                                val postersTop = if (filters.isNotEmpty()) POSTERS_TOP_FILTERED else POSTERS_TOP
                                Box(Modifier.fillMaxWidth().padding(top = (postersTop - ROW_HEADING_H).dp)
                                    .heightIn(min = POSTER_CARD_H.dp)) {
                                    val waiting = loading || (careerLoading && shown.isEmpty() && shownCareer.isEmpty())
                                    PosterPlaces(waiting)
                                    LoadingMark(waiting, Modifier.fillMaxWidth().height(CardShape.POSTER.h.dp))
                                    // Come after the page's words (Jellyfin slow, TMDb's part, a filter), they fade in where
                                    // they stand
                                    key(filter) {
                                        if (shown.isNotEmpty()) PagePart(wordsShown) {
                                            ToWatchRow(shown, logos, seenAside, postersFocus,
                                                Modifier.onFocusChanged { inPosters = it.hasFocus },
                                                onFocused = { focused = it },
                                                onOpen = { item ->
                                                    item.credit?.let { onOpen(it.title) } ?: item.outside?.let(::openOutside)
                                                },
                                                // OK held: the card's menu, its focus back on the card as it closes
                                                onMenu = { item ->
                                                    val title = item.credit?.title ?: item.outside?.let { serviceTitle(it, logos) }
                                                    title?.let { menus.title(context, it, MenuAt.ROW, actions, focusBack = { focusBack() }) }
                                                })
                                        } else if (shownCareer.isNotEmpty()) PagePart(wordsShown) {
                                            CareerRow(shownCareer, career?.today.orEmpty(), careerFocus,
                                                Modifier.onFocusChanged { inCareer = it.hasFocus }, onOpen = { sheet = it })
                                        }
                                    }
                                }
                            }
                        } else {
                            LaunchedEffect(Unit) { rowsHeight = 0 }
                            // Jellyfin silent: under the head's divider, a sentence where Para ver would be
                            if (failed) {
                                PagePart(wordsShown) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Hairline(Modifier.padding(start = DetailsPage.PAD_X.dp, end = DetailsPage.PAD_X.dp,
                                            top = DIVIDER_TOP.dp, bottom = DIVIDER_BOTTOM.dp))
                                        EmptyState(stringResource(R.string.shelf_failed), Modifier.padding(start = DetailsPage.PAD_X.dp),
                                            line = stringResource(R.string.person_failed_note))
                                    }
                                }
                            }
                        }
                    }
                }, under = {
                    // Under the page's first view: the rest of their career, from the newest
                    if (under) PagePart(wordsShown) {
                        Column(Modifier.fillMaxWidth().onSizeChanged { underHeight = it.height }) {
                            PageRowHeading(stringResource(R.string.also_career), careerFocus, shownCareer.size, inCareer,
                                Modifier.padding(horizontal = DetailsPage.PAD_X.dp), note = stringResource(R.string.also_career_note))
                            key(filter) {
                                CareerRow(shownCareer, career?.today.orEmpty(), careerFocus,
                                    Modifier.padding(top = (CardShape.POSTER.titleToCards - ROW_HEADING_H).dp)
                                        .onFocusChanged { inCareer = it.hasFocus }, onOpen = { sheet = it })
                            }
                        }
                    } else {
                        LaunchedEffect(Unit) { underHeight = 0 }
                    }
                })
            }
            // What lies under the page's first view, said at its foot while the focus is above it (Vesper Home's dock caption),
            // where none of it shows there and the page's first view has room for it under Para ver
            if (under) {
                val room = with(density) {
                    headHeight > 0 && !peeks && headHeight - target - DetailsPage.PAD_BOTTOM.dp.roundToPx() +
                        CAPTION_ROOM.dp.roundToPx() <= DetailsPage.H.dp.roundToPx()
                }
                val below by animateFloatAsState(if (inUnder || reading || !room) 0f else 1f, Motion.fade(), label = "below")
                DockCaption(stringResource(R.string.more_below, stringResource(R.string.also_career)), strong = false, Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .graphicsLayer { alpha = below })
            }
            AnimatedVisibility(reading, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
                FullText(name, overview.orEmpty(), first = readFirst, onClose = { closeReading() })
            }
        }
        sheet?.let { open ->
            key(open.ref) {
                CareerSheet(open, name, page?.part, career?.today.orEmpty(),
                    onClose = {
                        sheet = null
                        sheetBack = true
                    })
            }
        }
    }
}

/**
 * "‹ Volver a" the title the page came from (DetailsSheet.backTo): its name cut to 18 letters, with its year when it is
 * named as the person on show, so it never reads as the page itself.
 */
internal fun backTo(prev: String, year: Int?, now: String?): String {
    val same = now != null && prev.trim().equals(now.trim(), ignoreCase = true)
    val cut = if (prev.length > 18) prev.substring(0, 17) + "…" else prev
    return if (same && year != null) "$cut ($year)" else cut
}

/**
 * The round photo (DetailsSheet's avatar): the face framed ([PersonPhoto]) in the circle on the glass, inside its light
 * ring; their initials where there is no photo.
 */
@Composable
private fun Photo(photo: String?, name: String) {
    Box(Modifier
        .size(PHOTO.dp)
        .clip(CircleShape)
        .background(Color(0x1EFFFFFF))
        .drawWithContent {
            drawContent()
            innerRing(Color(0x55FFFFFF), size.minDimension / 2, 3.dp.toPx())
        }, contentAlignment = Alignment.Center) {
        if (photo != null) {
            PersonPhoto(photo, Server.PERSON_PHOTO, Server.PERSON_PHOTO, Color(0x1EFFFFFF), Look.Dark.quiet,
                Modifier.matchParentSize(), description = name)
        } else {
            BasicText(initials(name), style = manrope(44, 800, Look.Dark.body), maxLines = 1)
        }
    }
}

/** "Interpretación · Nació en 1984 · Bilbao, España": what they do most, when and where they were born (DetailsSheet's eyebrow). */
@Composable
private fun eyebrowOf(page: PersonPage?): String? {
    page ?: return null
    val part = when (page.part) {
        Part.ACTING -> stringResource(R.string.part_acting)
        Part.DIRECTING -> stringResource(R.string.part_directing)
        Part.WRITING -> stringResource(R.string.part_writing)
        Part.PRODUCTION -> stringResource(R.string.part_production)
        Part.MUSIC -> stringResource(R.string.part_music)
        Part.OTHER, null -> null
    }
    val life = when {
        page.born != null && page.died != null -> "${page.born} – ${page.died}"
        page.born != null -> stringResource(R.string.person_born, page.born)
        else -> null
    }
    return listOfNotNull(part, life, page.place?.takeIf { it.isNotBlank() }).joinToString("  ·  ").ifEmpty { null }
}

/** "5 en Vesper · 2 en tus servicios": where Para ver's titles are, when no filters say how many. */
@Composable
private fun countNote(shown: List<ToWatch>): String? {
    val mine = shown.count { it.credit != null }
    val theirs = shown.size - mine
    return when {
        shown.isEmpty() -> null
        theirs == 0 -> stringResource(R.string.in_vesper, mine)
        mine == 0 -> stringResource(R.string.in_services, theirs)
        else -> stringResource(R.string.in_vesper_and_services, mine, theirs)
    }
}

/**
 * What the focused title is to them, and a service's where it is: "como Ana Ferrán · en Filmin, según JustWatch", whose
 * data it is. At the row's line's right, while the focus is on Para ver.
 */
@Composable
private fun FocusedLine(item: ToWatch?, shown: Boolean) {
    val alpha by animateFloatAsState(if (shown && item != null) 1f else 0f, Motion.fade(), label = "line")
    if (item == null) return
    // "como Woody", never "como Self": appearing as themselves says no part
    val role = Roles.characterName(item.role).ifEmpty { null }?.let { stringResource(R.string.as_role, it) }
    val where = item.outside?.let { stringResource(R.string.on_service_source, it.service.name) }
    val text = listOfNotNull(role, where).joinToString(" · ")
    if (text.isEmpty()) return
    BasicText(text, Modifier.graphicsLayer { this.alpha = alpha }, style = Type.rowNote.copy(textAlign = TextAlign.End),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The posters' places in the screen's width: those whole after the page's words begin, and the one its edge cuts. */
private val PLACES = (DetailsPage.W - DetailsPage.PAD_X + CardShape.POSTER.gap) / (CardShape.POSTER.w + CardShape.POSTER.gap) + 1

/**
 * Glass in the posters' places while they come (Buscar's Para lo que pides), the last cut at the screen's edge as a row's
 * last poster; it comes and goes with the loading mark over it ([rememberLoadingShown]), so a quick answer shows neither.
 */
@Composable
private fun PosterPlaces(waiting: Boolean) {
    val shown = rememberLoadingShown(waiting)
    val visible by remember { derivedStateOf { shown.value > 0f } }
    if (!visible) return
    Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = DetailsPage.PAD_X.dp)
        .graphicsLayer { alpha = shown.value }, horizontalArrangement = Arrangement.spacedBy(CardShape.POSTER.gap.dp)) {
        repeat(PLACES) {
            Spacer(Modifier.size(CardShape.POSTER.w.dp, CardShape.POSTER.h.dp).drawBehind {
                rimmed(Color(0x0EFFFFFF), CardShape.POSTER.radius.dp.toPx(), Color(0x1CFFFFFF), 1.6.dp.toPx())
            })
        }
    }
}

/**
 * A row of the standard poster cards from the screen's edge to the other, which cut it (look.md, rule 4); its focused
 * poster kept where the page's words begin (DetailsSheet's credits row), those before it gone past the screen's edge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun <T> PosterRow(items: List<T>, keyOf: (T) -> String, focus: RowFocus, modifier: Modifier,
                          item: @Composable (index: Int, T, Modifier) -> Unit) {
    val density = LocalDensity.current
    val pivot = remember(density) { PivotSpec(with(density) { DetailsPage.PAD_X.dp.toPx() }) }
    val state = rememberLazyListState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
        LazyRow(state = state, modifier = focus.row(modifier.fillMaxWidth(), state),
            contentPadding = PaddingValues(horizontal = DetailsPage.PAD_X.dp),
            horizontalArrangement = Arrangement.spacedBy(CardShape.POSTER.gap.dp)) {
            itemsIndexed(items, key = { _, each -> keyOf(each) }) { index, each -> item(index, each, focus.card(index, items.size)) }
        }
    }
}

/**
 * Para ver: the library's titles, then the services' with the service's logo on them; under each its year and rating
 * ("2022 · ★ 7,8"), a tick on those watched ([Seen]; a service's title by Ya la he visto or Trakt's history, [seen]). OK
 * opens its page or its service's app, OK held its menu.
 */
@Composable
private fun ToWatchRow(shown: List<ToWatch>, logos: Map<Int, String>, seen: Set<TmdbRef>, focus: RowFocus, modifier: Modifier,
                       onFocused: (ToWatch) -> Unit, onOpen: (ToWatch) -> Unit, onMenu: (ToWatch) -> Unit) {
    PosterRow(shown, { it.key }, focus, modifier) { index, item, card ->
        val credit = item.credit
        val outside = item.outside
        PosterCard(item.name, posterLine(item.year, credit?.title?.rating), onClick = { onOpen(item) }, card = card,
            onLongClick = { onMenu(item) },
            onFocused = {
                if (it) {
                    focus.moved(index)
                    onFocused(item)
                }
            }) {
            if (credit != null) {
                Picture(credit.title.art, Server.POSTER_W, Server.POSTER_H, Modifier.matchParentSize(), coverOf(credit.title))
                // Its tick as its page says it: as this device last set it (a card's menu, a page's button), else in any copy
                if (Seen.of(credit.title)) SeenCorner(26)
            } else if (outside != null) {
                Picture(outside.credit.poster?.let { Tmdb.picture(it, 342) }, Server.POSTER_W, Server.POSTER_H, Modifier.matchParentSize(),
                    coverOf(outside.credit.name, outside.credit.ref.kind, outside.credit.date.take(4).toIntOrNull(),
                        "tmdb:${outside.credit.ref.kind}:${outside.credit.ref.id}"))
                ServiceMark(Services.logoOf(outside.service, logos), outside.service.name, Modifier.padding(start = 8.dp, top = 8.dp))
                if (outside.credit.ref in seen) SeenCorner(26)
            }
        }
    }
}

/**
 * A title on a service of the household's as a card's menu takes it: TMDb's poster and facts, and where it is, so Mi
 * lista keeps it as Mi lista para todo does.
 */
private fun serviceTitle(on: OnService, logos: Map<Int, String>) = Title(
    id = elsewhereId(on.credit.ref), kind = on.credit.ref.kind, name = on.credit.name,
    year = on.credit.date.take(4).toIntOrNull(), overview = PlotText.shown(on.credit.overview),
    art = on.credit.poster?.let { Tmdb.picture(it, 342) },
    elsewhere = ElsewhereMark(on.credit.ref, on.service.key, on.service.name, Services.logoOf(on.service, logos)))

/**
 * También en su carrera: what else they did that neither the library nor the household's services have, the newest first,
 * quieter than Para ver (the pictures dimmed but the focused one's), each with its year under it; one still to come with
 * Próximamente on it and its date. OK opens its sheet (PersonaFicha).
 */
@Composable
private fun CareerRow(titles: List<CareerCredit>, today: String, focus: RowFocus, modifier: Modifier, onOpen: (CareerCredit) -> Unit) {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val pattern = stringResource(R.string.short_date_pattern)
    val format = remember(pattern, locale) { DateTimeFormatter.ofPattern(pattern, locale) }
    val upcomingWord = stringResource(R.string.chip_upcoming)
    var lit by remember { mutableIntStateOf(-1) }
    PosterRow(titles, { "${it.ref.kind}:${it.ref.id}" }, focus, modifier) { index, credit, card ->
        val upcoming = credit.date > today
        val sub = if (upcoming) runCatching { LocalDate.parse(credit.date).format(format).replace(".", "") }.getOrNull()
            else credit.date.take(4).ifEmpty { null }
        // Lit with the focus as the focus comes (its timing and easing)
        val p = cinemaFocus(lit == index)
        PosterCard(credit.name, sub, onClick = { onOpen(credit) }, card = card,
            onFocused = {
                if (it) {
                    lit = index
                    focus.moved(index)
                } else if (lit == index) lit = -1
            }) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = CAREER_DIM + (1f - CAREER_DIM) * p.value }) {
                Picture(credit.poster?.let { Tmdb.picture(it, 342) }, Server.POSTER_W, Server.POSTER_H, Modifier.matchParentSize(),
                    coverOf(credit.name, credit.ref.kind, credit.date.take(4).toIntOrNull(), "tmdb:${credit.ref.kind}:${credit.ref.id}"))
            }
            if (upcoming) ArtChip(upcomingWord, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        }
    }
}

/** The rest of the career's pictures but the focused one's: quieter than Para ver's. */
private const val CAREER_DIM = .62f
