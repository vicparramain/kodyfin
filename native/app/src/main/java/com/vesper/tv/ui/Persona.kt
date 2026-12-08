package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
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
import com.vesper.tv.jellyfin.Credit
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.PersonPage
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// A person's page, in board pixels (docs/redesign: Persona)
private const val PHOTO_SIZE = 220
/** Where the name, the facts and the bio begin, right of the photo. */
private const val INFO_X = 432
private const val POSTERS_TOP = 462

private enum class Filter { ALL, MOVIES, SERIES }

/**
 * Someone's page, over the title's page it was opened from (docs/redesign: Persona): their photo, what
 * they do, where and when they were born, a line of their bio and what they are known for, then their
 * films and series in the library, the newest first, Todo, Películas and Series apart when they have both.
 * The light behind it is the page's backdrop, blurred by Jellyfin. Their titles elsewhere (También en su
 * carrera, from TMDb) come later.
 */
@Composable
fun PersonaScreen(person: Person, from: Title?, refresh: Int, onOpen: (Title) -> Unit, onPlace: (Place) -> Boolean,
                  onHome: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var page by remember(person.id) { mutableStateOf<PersonPage?>(null) }
    LaunchedEffect(person.id, refresh) {
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        runCatching { withContext(Dispatchers.IO) { server.persona(person.id) } }
            .onSuccess {
                page = it
                Out.i("persona: ${it.credits.size} titles in ${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure { if (it !is CancellationException) Out.failure("persona: Jellyfin failed", it) }
    }
    PersonaContent(person, from, page, onOpen, onPlace, onHome, onBack)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonaContent(person: Person, from: Title?, page: PersonPage?, onOpen: (Title) -> Unit,
                           onPlace: (Place) -> Boolean, onHome: () -> Unit, onBack: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    val pivot = remember(density) { PivotSpec(with(density) { GUTTER.dp.toPx() }) }
    val root = remember { FocusRequester() }
    var railOpen by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(Filter.ALL) }
    val credits = page?.credits.orEmpty()
    val movies = credits.count { it.title.kind == Kind.MOVIE }
    val series = credits.count { it.title.kind == Kind.SERIES }
    val filters = if (movies > 0 && series > 0) Filter.entries.toList() else emptyList()
    val shown = when (filter) {
        Filter.ALL -> credits
        Filter.MOVIES -> credits.filter { it.title.kind == Kind.MOVIE }
        Filter.SERIES -> credits.filter { it.title.kind == Kind.SERIES }
    }
    val filterFocus = remember { RowFocus() }
    // A filter's titles start at their first, as a row entered anew
    val postersFocus = remember(filter) { RowFocus() }
    var inFilters by remember { mutableStateOf(false) }
    var postersFocused by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf<Credit?>(null) }

    /** The focus back where it was: the filters or the titles, the page itself while they load. */
    fun focusBack() {
        if (inFilters && filterFocus.restore()) return
        if (postersFocus.restore()) return
        runCatching { root.requestFocus() }
    }
    // The page takes the focus as it opens, so no key reaches the page under it, then its first title
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { root.requestFocus() }
    }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(shown.isNotEmpty()) {
        if (placed || shown.isEmpty()) return@LaunchedEffect
        repeat(5) {
            awaitFrame()
            if (postersFocus.restore()) {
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
        awaitFrame()
        focusBack()
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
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
                        Filter.ALL -> stringResource(R.string.filter_all, credits.size)
                        Filter.MOVIES -> stringResource(R.string.filter_movies, movies)
                        Filter.SERIES -> stringResource(R.string.filter_series, series)
                    }
                    FilterPill(label, selected = each == filter, modifier = filterFocus.card(index, filters.size),
                        onFocused = { filter = each })
                }
            }
        }

        if (shown.isNotEmpty()) {
            Row(Modifier.offset(GUTTER.dp, 406.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.to_watch), style = styles.rowTitle, maxLines = 1)
                Spacer(Modifier.width(14.dp))
                BasicText(stringResource(R.string.in_vesper, credits.size), style = styles.rowNote, maxLines = 1)
                Spacer(Modifier.width(28.dp))
                FocusedChip(focused, shown = postersFocused)
            }
            key(filter) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                    LazyRow(
                        modifier = postersFocus.row(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                            .offset(y = (POSTERS_TOP - LIFT_ROOM_TOP).dp)
                            .onFocusChanged { postersFocused = it.hasFocus }),
                        contentPadding = PaddingValues(start = GUTTER.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp,
                            bottom = LIFT_ROOM_BOTTOM.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        itemsIndexed(shown, key = { _, credit -> credit.title.id }) { index, credit ->
                            LiftCard(CardShape.SMALL_POSTER, onClick = { onOpen(credit.title) },
                                modifier = postersFocus.card(index, shown.size), onFocused = { focused = credit },
                                art = { Picture(credit.title.art, Server.POSTER_W, Server.POSTER_H, it) })
                        }
                    }
                }
            }
        }

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(Place.HOME, railOpen,
            onPick = { place ->
                railOpen = false
                if (place == Place.HOME) onHome() else if (!onPlace(place)) focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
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

/** The round photo, 220, its top kept (object-position 50% 20%), with its shadow; initials without one. */
@Composable
private fun Photo(photo: String?, name: String, modifier: Modifier) {
    val styles = LocalStyles.current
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
        if (photo != null) {
            val context = LocalPlatformContext.current
            val request = remember(photo) {
                ImageRequest.Builder(context).data(photo).size(Server.PERSON_PHOTO, Server.PERSON_PHOTO).scale(Scale.FILL).build()
            }
            AsyncImage(model = request, contentDescription = name, contentScale = ContentScale.Crop,
                alignment = BiasAlignment(0f, -.6f), modifier = Modifier.fillMaxSize().clip(CircleShape))
        } else {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(look.on), contentAlignment = Alignment.Center) {
                BasicText(initials(name), style = styles.title.copy(color = styles.meta.color))
            }
        }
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

/** The focused title beside the row's title: "Dune: Parte dos  2024 · como Paul Atreides" (docs/redesign). */
@Composable
private fun FocusedChip(credit: Credit?, shown: Boolean) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val alpha by animateFloatAsState(if (shown && credit != null) 1f else 0f, tween(200), label = "chip")
    if (credit == null) return
    Row(Modifier
        .height(44.dp)
        .graphicsLayer {
            this.alpha = alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .drawBehind { glass(look, size.height / 2) }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(credit.title.name, style = styles.captionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 10.dp))
        val role = credit.role?.let { stringResource(R.string.as_role, it) }
        val rest = listOfNotNull(credit.title.year?.toString(), role).joinToString(" · ")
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
            scaleX = 1f + .05f * p
            scaleY = 1f + .05f * p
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

private fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
