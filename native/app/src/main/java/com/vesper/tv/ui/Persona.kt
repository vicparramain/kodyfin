package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.jellyfin.Credit
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.PersonPage
import com.vesper.tv.jellyfin.Roles
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.sameTitle
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.OnService
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.drawLibraryMark
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.Inter
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.roundToInt
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.services.PutAside
import java.util.UUID

// A person's page, in board pixels (docs/redesign: Persona), its posters at Inicio's size (CardShape: the board's 200x300 and
// 128x192 read too small on the TV, «las fichas son pequeñas para la tele», 9 December 2026)
private const val PHOTO_SIZE = 220
/** Where the name, the facts and the bio begin, right of the photo. */
private const val INFO_X = 432
/** The first row's line (Para ver, or También en su carrera without it), under the filters. */
private const val ROWS_TOP = 406
/** A row's line: its name, how many, and Para ver's pill of the focused title, as tall as the pill. */
private const val ROW_LINE = 44
/** What stays between Para ver's pill and a focused poster at full lift. */
private const val PILL_CLEAR = 8
/**
 * From a row's line to its posters: the line, a poster's lift and [PILL_CLEAR], so the line, its pill and a focused poster
 * stay clear of each other (the TV, 9 December 2026: «las fichas se solapan con las filas de información»).
 */
private val LINE_TO_POSTERS = ROW_LINE + ceil(CardShape.POSTER.rise).toInt() + PILL_CLEAR
/** Para ver from its line to También en su carrera's: its posters and Inicio's room under a row. */
private val TO_WATCH_ROW = LINE_TO_POSTERS + CardShape.POSTER.h + 42
/** A career poster's year, or day, under it. */
private const val YEAR_GAP = 12
private const val MOVE_MS = 280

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
 * Someone's page, over the title's page it was opened from (docs/redesign: Persona): their photo, what
 * they do, where and when they were born, a line of their bio and what they are known for, then Para ver:
 * their films and series in the library, the newest first, then those on the household's services with
 * the service's logo (OK opens its app); and under it También en su carrera, what else they did, the
 * newest first. Todo, Películas and Series apart when they have both. The light behind it is the page's
 * backdrop, blurred by Jellyfin. TMDb's part comes a moment after the library's, kept six hours.
 */
@Composable
fun PersonaScreen(person: Person, from: Title?, refresh: Int, onOpen: (Title) -> Unit, onPlay: (UUID, Int) -> Unit,
                  onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var page by remember(person.id) { mutableStateOf<PersonPage?>(null) }
    // Jellyfin, then TMDb, asked: the loading mark shows where what they bring will come, until they answer
    var asking by remember(person.id) { mutableStateOf(false) }
    var askingCareer by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id, refresh) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        asking = true
        runCatching { withContext(Dispatchers.IO) { server.persona(person.id) } }
            .onSuccess {
                page = it
                Out.i("persona: ${it.credits.size} titles in ${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure { if (it !is CancellationException) Out.failure("persona: Jellyfin failed", it) }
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
        loading = asking && page == null, careerLoading = askingCareer && career == null)
}

/**
 * Someone's page; [loading] while Jellyfin's first answer for it has not come, [careerLoading] while TMDb's part of
 * their career has not (the loading mark where each will come).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PersonaContent(person: Person, from: Title?, page: PersonPage?, career: PersonCareer?, onOpen: (Title) -> Unit,
                           onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit,
                           onPlay: (UUID, Int) -> Unit = { _, _ -> }, loading: Boolean = false, careerLoading: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    val pivot = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val root = remember { FocusRequester() }
    var railOpen by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(Filter.ALL) }
    val menus = LocalCardMenus.current
    // What No me interesa put aside leaves Para ver at once (PutAside)
    val putAsideVersion = PutAside.version
    val putAside = remember(putAsideVersion) { PutAside.refs(context) }
    // Jellyfin first: the library's titles, then the services' (one entry a title), then what else they did
    val credits = (page?.credits.orEmpty() + career?.library.orEmpty()).distinctBy { it.title.sameTitle() }
    val toWatch = remember(credits, career, putAside) {
        credits.map { ToWatch.of(it) } + career?.onServices.orEmpty().filter { it.credit.ref !in putAside }.map { ToWatch.of(it) }
    }
    val elsewhere = career?.elsewhere.orEmpty()
    val movies = toWatch.count { it.kind == Kind.MOVIE } + elsewhere.count { it.ref.kind == Kind.MOVIE }
    val series = toWatch.count { it.kind == Kind.SERIES } + elsewhere.count { it.ref.kind == Kind.SERIES }
    val filters = if (movies > 0 && series > 0) Filter.entries.toList() else emptyList()
    val shown = toWatch.filter { filter.keeps(it.kind) }
    val shownCareer = elsewhere.filter { filter.keeps(it.ref.kind) }
    val filterFocus = remember { RowFocus() }
    // A filter's titles start at their first, as a row entered anew
    val postersFocus = remember(filter) { RowFocus() }
    val careerFocus = remember(filter) { RowFocus() }
    var inFilters by remember { mutableStateOf(false) }
    var inCareer by remember { mutableStateOf(false) }
    var postersFocused by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf<ToWatch?>(null) }
    var sheet by remember { mutableStateOf<CareerCredit?>(null) }

    /** The focus back where it was: the filters or a row of titles, the page itself while they load. */
    fun focusBack() {
        if (inFilters && filterFocus.restore()) return
        if (inCareer && careerFocus.restore()) return
        if (postersFocus.restore() || careerFocus.restore()) return
        runCatching { root.requestFocus() }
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
    // The page takes the focus as it opens, so no key reaches the page under it, then its first title
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { root.requestFocus() }
    }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(shown.isNotEmpty() || shownCareer.isNotEmpty()) {
        if (placed || (shown.isEmpty() && shownCareer.isEmpty())) return@LaunchedEffect
        repeat(5) {
            awaitFrame()
            if (postersFocus.restore() || careerFocus.restore()) {
                placed = true
                return@LaunchedEffect
            }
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

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            // The sheet over the page takes its own keys
            if (event.type != KeyEventType.KeyDown || railOpen || sheet != null) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.DirectionLeft -> {
                    if (!focusManager.moveFocus(FocusDirection.Left)) railOpen = true
                    true
                }
                else -> false
            }
        }
        .focusRequester(root)
        .focusable()
    ) {
        from?.blurred?.let { Ambient(it) }
        Photo(person.photoLarge ?: page?.photo, person.name, Modifier.offset(GUTTER.dp, 84.dp))
        from?.let {
            val where = it.year?.let { year -> stringResource(R.string.title_year, it.name, year) } ?: it.name
            val credit = stringResource(if (person.director) R.string.part_directing else R.string.row_cast)
            BasicText("$credit · $where".uppercase(), style = styles.eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(INFO_X.dp, 88.dp).width(1320.dp))
        }
        BasicText(page?.name?.takeIf { it.isNotEmpty() } ?: person.name, style = styles.title, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(INFO_X.dp, 116.dp).width(1320.dp))
        page?.let { Facts(it, Modifier.offset(INFO_X.dp, 190.dp)) }
        page?.overview?.let {
            BasicText(it, style = styles.bio, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(INFO_X.dp, 226.dp).width(1100.dp))
        }
        page?.let { KnownFor(it, Modifier.offset(INFO_X.dp, 268.dp)) }

        if (filters.isNotEmpty()) {
            Row(filterFocus.row(Modifier.offset(GUTTER.dp, 338.dp).onFocusChanged { inFilters = it.hasFocus }),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                filters.forEachIndexed { index, each ->
                    val label = when (each) {
                        Filter.ALL -> stringResource(R.string.filter_all, movies + series)
                        Filter.MOVIES -> stringResource(R.string.filter_movies, movies)
                        Filter.SERIES -> stringResource(R.string.filter_series, series)
                    }
                    FilterPill(label, selected = each == filter, modifier = filterFocus.card(index, filters.size),
                        onFocused = { filter = each })
                }
            }
        }

        // Until Jellyfin answers (or TMDb, when the library has none of theirs): the loading mark where Para ver comes; with
        // Para ver on show, where the rest of their career comes, until TMDb answers. Under the titles as they come
        LoadingMark(loading || (careerLoading && shown.isEmpty() && shownCareer.isEmpty()),
            Modifier.offset(GUTTER.dp, (ROWS_TOP + LINE_TO_POSTERS).dp).size(ROW_SPAN.dp, CardShape.POSTER.h.dp))
        LoadingMark(careerLoading && shown.isNotEmpty() && shownCareer.isEmpty(),
            Modifier.offset(GUTTER.dp, (ROWS_TOP + TO_WATCH_ROW + LINE_TO_POSTERS).dp).size(ROW_SPAN.dp, CardShape.POSTER.h.dp))

        // The rows move only here: with the focus in También en su carrera its line comes up to Para ver's place, Para ver
        // fading away, as Mi lista's rows do; the person's photo and name stay
        val careerUp = inCareer && shown.isNotEmpty()
        val rise by animateFloatAsState(if (careerUp) TO_WATCH_ROW.toFloat() else 0f, tween(MOVE_MS, easing = FastOutSlowInEasing),
            label = "rows")
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = -rise.dp.toPx() }) {
        if (shown.isNotEmpty()) {
            val mine = shown.count { it.credit != null }
            val theirs = shown.size - mine
            val note = when {
                theirs == 0 -> stringResource(R.string.in_vesper, mine)
                mine == 0 -> stringResource(R.string.in_services, theirs)
                else -> stringResource(R.string.in_vesper_and_services, mine, theirs)
            }
            Faded(shown = !careerUp) {
            // The line as wide as the row: the pill takes what the name and the note leave, cut short there, never over them
            Row(Modifier.offset(GUTTER.dp, ROWS_TOP.dp).width(ROW_SPAN.dp).height(ROW_LINE.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.to_watch), style = styles.rowTitle, maxLines = 1)
                Spacer(Modifier.width(14.dp))
                BasicText(note, style = styles.rowNote, maxLines = 1)
                Spacer(Modifier.width(28.dp))
                Box(Modifier.weight(1f)) { FocusedChip(focused, shown = postersFocused) }
            }
            key(filter) {
                val postersState = rememberLazyListState()
                CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                    LazyRow(state = postersState,
                        modifier = postersFocus.row(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                            .offset(y = (ROWS_TOP + LINE_TO_POSTERS - LIFT_ROOM_TOP).dp)
                            .onFocusChanged { postersFocused = it.hasFocus }),
                        contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp,
                            bottom = LIFT_ROOM_BOTTOM.dp),
                        horizontalArrangement = Arrangement.spacedBy(CardShape.POSTER.gap.dp),
                    ) {
                        itemsIndexed(shown, key = { _, item -> item.key }) { index, item ->
                            val modifier = postersFocus.card(index, shown.size).leavingFade(postersState, index, CardShape.POSTER.gap.dp)
                            val credit = item.credit
                            val outside = item.outside
                            // OK held: the card's menu, its focus back on the card as it closes
                            if (credit != null) {
                                LibraryPoster(credit.title, modifier, onFocused = { focused = item }, onClick = { onOpen(credit.title) },
                                    onLongClick = {
                                        menus.title(context, credit.title, MenuAt.ROW, actions, focusBack = { focusBack() })
                                    })
                            } else if (outside != null) {
                                val logos = career?.logos.orEmpty()
                                ServicePoster(outside, logos, modifier, onFocused = { focused = item },
                                    onClick = { openOutside(outside) },
                                    onLongClick = {
                                        menus.title(context, serviceTitle(outside, logos), MenuAt.ROW, actions, focusBack = { focusBack() })
                                    })
                            }
                        }
                    }
                }
            }
            }
        }

        if (shownCareer.isNotEmpty()) {
            key(filter) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                    CareerRow(shownCareer, career?.today.orEmpty(), top = if (shown.isEmpty()) ROWS_TOP else ROWS_TOP + TO_WATCH_ROW,
                        focus = careerFocus, modifier = Modifier
                            .onFocusChanged { inCareer = it.hasFocus }
                            // Up goes back to Para ver, which went up out of sight with the row: the filters would be nearer
                            .onPreviewKeyEvent { event ->
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && shown.isNotEmpty() &&
                                    postersFocus.restore()
                            }, onOpen = { sheet = it })
                }
            }
        }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(LocalPlace.current, railOpen,
            onPick = { place ->
                railOpen = false
                if (place == Place.HOME) onHome() else if (!onPlace(place)) focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
        sheet?.let { open ->
            key(open.ref) {
                CareerSheet(open, page?.name?.takeIf { it.isNotEmpty() } ?: person.name, page?.part, career?.today.orEmpty(),
                    onClose = {
                        sheet = null
                        scope.launch {
                            awaitFrame()
                            if (!careerFocus.restore()) focusBack()
                        }
                    })
            }
        }
    }
}

/**
 * The page's light (docs/redesign: .amb and .ambveil): the backdrop it came from, small and blurred by
 * Jellyfin, drawn 2160x1320 about the screen's centre, more saturated, under a veil of the ground.
 */
@Composable
internal fun Ambient(url: String) {
    val look = LocalLook.current
    val context = LocalPlatformContext.current
    val request = remember(url) {
        ImageRequest.Builder(context).data(url).size(Server.BLURRED_W, Server.BLURRED_H).scale(Scale.FILL).build()
    }
    val saturate = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.35f) }) }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = saturate,
        alpha = if (look.light) .42f else .62f, modifier = Modifier.requiredSize(2160.dp, 1320.dp))
    val veil = if (look.light) listOf(.62f, .84f) else listOf(.55f, .78f)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(veil.map { look.ground.copy(alpha = it) })))
}

/**
 * The round photo, 220 (docs/redesign: Persona), with its shadow: the face framed ([PersonPhoto]: the board's
 * object-position 50% 20% cut a face sitting high), Iconos' Persona where there is no photo.
 */
@Composable
private fun Photo(photo: String?, name: String, modifier: Modifier) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val shadow = remember(scale) {
        Baked.shadow(PHOTO_SIZE, PHOTO_SIZE, PHOTO_SIZE / 2, listOf(Shadow(20f, 40f, -16f, Color(0x99000000))), scale)
    }
    Box(modifier.size(PHOTO_SIZE.dp)) {
        Spacer(Modifier.fillMaxSize().drawBehind {
            val pad = (Baked.SHADOW_PAD * scale).roundToInt()
            drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height))
        })
        PersonPhoto(photo, Server.PERSON_PHOTO, Server.PERSON_PHOTO, look.surface, look.meta, Modifier.fillMaxSize().clip(CircleShape),
            description = name)
    }
}

/** "Interpretación · Manhattan, 1995": what they do most, then where and when they were born. */
@Composable
private fun Facts(page: PersonPage, modifier: Modifier) {
    val styles = LocalStyles.current
    val part = page.part?.let {
        stringResource(when (it) {
            Part.ACTING -> R.string.part_acting
            Part.DIRECTING -> R.string.part_directing
            Part.WRITING -> R.string.part_writing
            Part.PRODUCTION -> R.string.part_production
            Part.MUSIC -> R.string.part_music
            Part.OTHER -> return@let null
        })
    }
    val life = when {
        page.born != null && page.died != null -> "${page.born} – ${page.died}"
        page.born != null -> page.born.toString()
        else -> null
    }
    val origin = listOfNotNull(page.place, life).joinToString(", ").takeIf { it.isNotEmpty() }
    if (part == null && origin == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        part?.let { BasicText(it, style = styles.metaBody, maxLines = 1) }
        if (part != null && origin != null) BasicText("  ·  ", style = styles.meta, maxLines = 1)
        origin?.let { BasicText(it, style = styles.meta, maxLines = 1) }
    }
}

/** "Destaca en Dune · Call Me by Your Name · Wonka": their three titles the public rates highest. */
@Composable
private fun KnownFor(page: PersonPage, modifier: Modifier) {
    val styles = LocalStyles.current
    val known = page.credits.filter { it.title.rating != null }.sortedByDescending { it.title.rating }.take(3)
        .map { it.title.name }
    if (known.size < 2) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.known_for), style = styles.meta, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        BasicText(known.joinToString(" · "), style = styles.knownFor, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(1100.dp))
    }
}

/**
 * The focused title beside the row's title: "Dune: Parte dos  2024 · como Paul Atreides" (docs/redesign);
 * a service's, where it is: "· en Netflix, según JustWatch", whose data it is.
 */
@Composable
private fun FocusedChip(item: ToWatch?, shown: Boolean) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val alpha by animateFloatAsState(if (shown && item != null) 1f else 0f, tween(200), label = "chip")
    if (item == null) return
    Row(Modifier
        .height(44.dp)
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .drawBehind { glass(look, size.height / 2) }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(item.name, style = styles.captionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 10.dp))
        // "como Woody", never "como Self": appearing as themselves says no part
        val role = Roles.characterName(item.role).ifEmpty { null }?.let { stringResource(R.string.as_role, it) }
        val where = item.outside?.let { stringResource(R.string.on_service_source, it.service.name) }
        val rest = listOfNotNull(item.year?.toString(), role, where).joinToString(" · ")
        if (rest.isNotEmpty()) BasicText(rest, style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A filter: a glass pill, the one on show marked (--on and a ring), the focused one lit (.pill.f). */
@Composable
private fun FilterPill(label: String, selected: Boolean, modifier: Modifier, onFocused: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .height(48.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.05f) * p
            scaleY = 1f + Motion.zoom(.05f) * p
        }
        .drawBehind {
            val p = lift.value
            val radius = size.height / 2
            if (p < .99f) {
                glass(look, radius)
                if (selected) {
                    val ring = 1.5.dp.toPx()
                    drawRoundRect(look.on, cornerRadius = CornerRadius(radius))
                    drawRoundRect(look.text, topLeft = Offset(ring / 2, ring / 2),
                        size = Size(size.width - ring, size.height - ring), cornerRadius = CornerRadius(radius - ring / 2),
                        style = Stroke(ring))
                }
            }
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        BasicText(label, style = styles.pill.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
    }
}

/** A title of the library on someone's page: its poster, the V that says Vesper has it, a tick when watched. */
@Composable
private fun LibraryPoster(title: Title, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val mark = remember(look, scale) { Baked.libraryMark(look, scale, Inter.serifTypeface(context)) }
    // Its tick as its page says it: as this device last set it (a card's menu, a page's button: [Marked]), else in any
    // copy ([Seen]: a person's titles are the daily index's first copies)
    val seen = Seen.of(title)
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
        overlay = {
            Spacer(Modifier.matchParentSize().drawBehind {
                drawLibraryMark(mark)
                if (seen) seenMark(Offset(size.width - 44.dp.toPx(), 12.dp.toPx()))
            })
        })
}

/** A title on one of the household's services: TMDb's poster with the service's logo where the V goes. */
@Composable
private fun ServicePoster(on: OnService, logos: Map<Int, String>, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                          onLongClick: () -> Unit) {
    LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onFocused = onFocused, onLongClick = onLongClick,
        art = { Picture(on.credit.poster?.let { Tmdb.picture(it, 342) }, Server.POSTER_W, Server.POSTER_H, it,
            coverOf(on.credit.name, on.credit.ref.kind, on.credit.date.take(4).toIntOrNull(),
                "tmdb:${on.credit.ref.kind}:${on.credit.ref.id}")) },
        overlay = { ServiceMark(Services.logoOf(on.service, logos), on.service.name, Modifier.padding(start = 12.dp, top = 12.dp)) })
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
 * También en su carrera (docs/redesign: Persona): what else they did that neither the library nor the
 * household's services have, the newest first, posters at Inicio's size with their year under them; one still to
 * come with Próximamente on it and its date. OK opens its sheet (PersonaFicha).
 */
@Composable
private fun CareerRow(titles: List<CareerCredit>, today: String, top: Int, focus: RowFocus, modifier: Modifier,
                      onOpen: (CareerCredit) -> Unit) {
    val styles = LocalStyles.current
    val locale = LocalContext.current.resources.configuration.locales[0]
    val pattern = stringResource(R.string.short_date_pattern)
    val format = remember(pattern, locale) { DateTimeFormatter.ofPattern(pattern, locale) }
    Row(Modifier.offset(GUTTER.dp, top.dp).width(ROW_SPAN.dp).height(ROW_LINE.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.also_career), style = styles.rowTitle, maxLines = 1)
        Spacer(Modifier.width(14.dp))
        BasicText(stringResource(R.string.also_career_note), style = styles.rowNote, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val state = rememberLazyListState()
    val gap = CardShape.POSTER.gap
    LazyRow(state = state,
        modifier = focus.row(modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
            .offset(y = (top + LINE_TO_POSTERS - LIFT_ROOM_TOP).dp)),
        contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(gap.dp),
    ) {
        itemsIndexed(titles, key = { _, credit -> "${credit.ref.kind}:${credit.ref.id}" }) { index, credit ->
            val upcoming = credit.date > today
            Column(Modifier.liftedItem().leavingFade(state, index, gap.dp).width(CardShape.POSTER.w.dp)) {
                LiftCard(CardShape.POSTER, onClick = { onOpen(credit) }, modifier = focus.card(index, titles.size),
                    art = { Picture(credit.poster?.let { Tmdb.picture(it, 342) }, Server.POSTER_W, Server.POSTER_H, it,
                        coverOf(credit.name, credit.ref.kind, credit.date.take(4).toIntOrNull(), "tmdb:${credit.ref.kind}:${credit.ref.id}")) },
                    overlay = {
                        if (upcoming) {
                            ArtChip(stringResource(R.string.chip_upcoming),
                                Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp))
                        }
                    })
                Spacer(Modifier.height(YEAR_GAP.dp))
                val date = if (!upcoming) null else runCatching { LocalDate.parse(credit.date).format(format).replace(".", "") }.getOrNull()
                if (date != null) BasicText(date, style = styles.captionStrong, maxLines = 1, modifier = Modifier.zIndex(2f))
                else BasicText(credit.date.take(4), style = styles.cardLine, maxLines = 1, modifier = Modifier.zIndex(2f))
            }
        }
    }
}
