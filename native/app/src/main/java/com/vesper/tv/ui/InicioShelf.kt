package com.vesper.tv.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.LiveMark
import com.vesper.tv.jellyfin.Row as MediaRowData
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.ShelfMark
import com.vesper.tv.jellyfin.TileMark
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.live.Channel
import com.vesper.tv.live.LibraryArt
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Schedule
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.ContinueCard
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MadeCover
import com.vesper.tv.ui.look.MadeCoverArt
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.ServiceTile
import com.vesper.tv.ui.look.TitleCard
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaRing
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.pressed
import kotlinx.coroutines.delay

/**
 * How a row of Inicio shows as one of Vesper Home's shelves (HomeActivity's shelves box): Seguir viendo as its continue
 * cards, the rows of tiles (Bibliotecas, Explorar por género) as its service tiles, the covers of Seguir escuchando
 * square, the rows of titles as posters, and the landscape rows (channels, videos, games) as its 16:9 title cards.
 * Posters, not Vesper Home's 16:9 cards, for films and series: a poster cut to 16:9 showed a band of it, and the
 * household found them worse than Inicio's posters (13 December 2026: «era mejor como póster»).
 */
internal enum class ShelfKind { CONTINUE, POSTERS, TITLES, TILES, COVERS }

internal fun shelfKind(row: MediaRowData): ShelfKind = when {
    row.key == InicioRows.CONTINUE -> ShelfKind.CONTINUE
    row.shape == RowShape.TILE -> ShelfKind.TILES
    row.shape == RowShape.COVER -> ShelfKind.COVERS
    row.shape == RowShape.POSTER -> ShelfKind.POSTERS
    else -> ShelfKind.TITLES
}

/**
 * A poster of the shelves: the one poster of the whole app (CardShape.POSTER, 288 by 432 since 13 December 2026, the
 * household's choice), its corners Vesper Home's poster's.
 */
private val POSTER = CardShape.POSTER
private const val POSTER_RADIUS = 20
/** A square cover of the shelves (Seguir escuchando): Música's covers' size (CardShape.MUSIC), the posters' width before. */
private const val COVER_SIDE = 240

/** A shelf's cards' height: the continue cards', else the cards' frames (their picture and 6 px round it). */
private fun cardsHeight(kind: ShelfKind) = when (kind) {
    ShelfKind.CONTINUE -> Cinema.CW_H
    ShelfKind.POSTERS -> POSTER.h + 2 * Cinema.PAD
    ShelfKind.COVERS -> COVER_SIDE + 2 * Cinema.PAD
    else -> Cinema.TILE_H + 2 * Cinema.PAD
}

/** A shelf from its heading to the next one's; none for a row still waiting to be filled, which takes no room. */
internal fun shelfHeight(row: MediaRowData): Int =
    if (row.pending) 0 else Home.HEADING_H + Home.ROW_TOP + cardsHeight(shelfKind(row)) + Home.ROW_BOTTOM + Home.SHELF_TAIL

/**
 * A title's picture on a 16:9 card: a landscape row's own; on a poster row its backdrop at the card's size (Jellyfin's
 * cut to it, TMDb's smallest), else its poster; another part's item, a channel, a tile or a video, its own.
 */
internal fun shelfArt(row: MediaRowData, title: Title): String? = when {
    title.special != null || row.shape == RowShape.LANDSCAPE -> title.art
    else -> title.backdrop?.let(::cardBackdrop) ?: title.art
}

/** A backdrop's address at a card's size. */
internal fun cardBackdrop(url: String): String = when {
    "fillWidth=" in url -> LibraryArt.sized(url, Server.LANDSCAPE_W, Server.LANDSCAPE_H)
    "image.tmdb.org/t/p/" in url -> url.replace(TMDB_SIZE, "/t/p/w300/")
    else -> url
}

private val TMDB_SIZE = Regex("/t/p/[a-z0-9]+/")

/**
 * One of Inicio's shelves (HomeActivity's rows of the shelves box): its heading in Vesper Home's capitals, with its note,
 * and while it holds the focus where it stands ("2 de 5", read where it is drawn: a move along the row recomposes nothing
 * else); its cards from the shelves' edge, the focused one settling there as Netflix keeps it, those before it fading out
 * as they slide past; Left on the first and Right on the last keep the focus with Vesper Home's nudge. The cards take the
 * focus only while the shelves are [open] (read where the focus asks: opening composes no row again). [focus] keeps where
 * the row was left; [home] brings it back to its first card.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeShelf(row: MediaRowData, focus: RowFocus, at: () -> Int?, open: () -> Boolean, live: LiveNow?, now: Long, home: Int,
                       onFocused: (Int, Title) -> Unit, onClick: (Title) -> Unit, onLongClick: ((Title) -> Unit)?,
                       modifier: Modifier = Modifier) {
    val kind = shelfKind(row)
    Column(modifier.fillMaxWidth().height(shelfHeight(row).dp)) {
        ShelfHeading(row, at)
        Spacer(Modifier.height(Home.ROW_TOP.dp))
        val rowState = rememberLazyListState()
        HomeReset(home, rowState)
        // The title cards' frames hold 6 px of room round their picture: the pictures start at the shelves' edge
        val lead = if (kind == ShelfKind.CONTINUE) Cinema.EDGE else Cinema.EDGE - Cinema.PAD
        val gap = (if (kind == ShelfKind.CONTINUE) Cinema.GAP else Cinema.GAP - 2 * Cinema.PAD).dp
        val density = LocalDensity.current
        val pivot = remember(lead, density) { ShelfPivot(with(density) { lead.dp.toPx() }) }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().height(cardsHeight(kind).dp).then(focus.row(list = rowState)),
                contentPadding = PaddingValues(start = lead.dp, end = lead.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(row.titles, key = { _, title -> title.id }) { index, title ->
                    val card = focus.card(index, row.titles.size)
                        .focusProperties { canFocus = open() }
                        .nudge(first = index == 0, last = index == row.titles.lastIndex)
                        .leavingFade(rowState, index, gap)
                    // A tile, a channel, another part's item or a video is no title of Jellyfin's: no card's menu; a
                    // service's card in Seguir viendo has its own (Seguir en, Ocultar de Seguir viendo)
                    val held = onLongClick?.takeIf { title.special == null || title.special is AppCard }?.let { menu -> { menu(title) } }
                    val focused: (Boolean) -> Unit = { if (it) onFocused(index, title) }
                    when (kind) {
                        ShelfKind.CONTINUE -> ContinueShelfCard(title, card, held, focused) { onClick(title) }
                        ShelfKind.TILES -> ServiceTile(title.name, (title.special as? TileMark)?.let { tileCount(it) },
                            onClick = { onClick(title) }, modifier = card, onFocused = focused,
                            art = title.art?.takeIf { Tuning.on("pictures") }?.let { url ->
                                { ShelfPicture(url, Server.TILE_W, Server.TILE_H, Modifier.matchParentSize()) }
                            })
                        ShelfKind.COVERS -> CoverCard(title.name, onClick = { onClick(title) }, modifier = card, onFocused = focused) {
                            ShelfPicture(title.art, COVER_REQUEST, COVER_REQUEST, Modifier.matchParentSize(), plainCoverOf(title))
                        }
                        // Top 10 as Netflix shows it: the place in large figures before each poster
                        ShelfKind.POSTERS -> if (row.ranked) RankedShelfCard(index + 1, title, card, held, focused) { onClick(title) }
                            else PosterShelfCard(row, title, card, held, focused) { onClick(title) }
                        ShelfKind.TITLES -> TitleShelfCard(row, title, live, now, card, held, focused) { onClick(title) }
                    }
                }
            }
        }
    }
}

/**
 * Where a shelf's focused card settles, at the shelves' edge as [PivotSpec] keeps it, the row sliding there critically
 * damped over about 250 ms ([ROW_SLIDE]): never past its place, and a held key's next press takes the slide on at its speed
 * (Compose's own retargeting), so it never queues or lags. Compose's own slide took 170 ms, abrupt beside the shelves'
 * glide from row to row. With Menos animaciones the row is there at once (look.md, rule 9).
 */
@OptIn(ExperimentalFoundationApi::class)
internal class ShelfPivot(private val leadingPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - leadingPx

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: AnimationSpec<Float>
        get() = if (Motion.less) snap() else ROW_SLIDE
}

private val ROW_SLIDE = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

/** A cover's name's scrim, made once. */
private val COVER_SCRIM = Brush.verticalGradient(listOf(Color(0x0006080E), Color(0xCC06080E)))

/** A cover's picture is asked for at Música's cards' size, as the preload does (CardShape.COVER). */
private const val COVER_REQUEST = 360

/**
 * The shelf's heading (HomeActivity.header): the AI's spark before an AI row's name, its name in capitals, then lighter
 * its note and, while the shelf holds the focus, where it stands and its line (Próximamente's: Avísame).
 */
@Composable
private fun ShelfHeading(row: MediaRowData, at: () -> Int?) {
    val accent = LocalLook.current.accent
    val index = at()
    val extra = listOfNotNull(row.note, index?.let { stringResource(R.string.shelf_position, it + 1, row.titles.size) },
        row.caption?.takeIf { index != null }).joinToString("  ·  ")
    Row(Modifier.height(Home.HEADING_H.dp).padding(horizontal = Cinema.EDGE.dp), verticalAlignment = Alignment.CenterVertically) {
        // Larger than Vesper Home's 19 px: read from the sofa (the household, 13 December 2026)
        if (row.spark) {
            Icon(Icons.spark, accent, 26.dp)
            Spacer(Modifier.width(12.dp))
        }
        Caps(row.title, 24, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), tracking = .1f)
        if (extra.isNotEmpty()) {
            BasicText(extra, Modifier.alignByBaseline().padding(start = 20.dp), style = manrope(24, 500, Cinema.text.copy(alpha = .8f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Seguir viendo's card (HomeActivity.fillContinue): its picture and how far along, its name and where the household is;
 * a service's card keeps its service's logo on its picture, and its picture (Watch Next's, its title in it).
 */
@Composable
private fun ContinueShelfCard(title: Title, modifier: Modifier, onLongClick: (() -> Unit)?, onFocused: (Boolean) -> Unit,
                              onClick: () -> Unit) {
    val app = title.special as? AppCard
    // A watched mark set here (a card's menu) clears the resume point in Jellyfin: no bar from then on
    val progress = title.progress?.takeIf { Marked.played(title.id) == null } ?: 0f
    ContinueCard(title.name, continueLine(title), onClick = onClick, modifier = modifier, progress = progress,
        onLongClick = onLongClick, onFocused = onFocused) {
        ShelfPicture(title.art, Server.LANDSCAPE_W, Server.LANDSCAPE_H, Modifier.matchParentSize(), coverOf(title))
        app?.let { ServiceMark(it.logo, it.serviceName, Modifier.padding(start = 8.dp, top = 8.dp)) }
    }
}

/** Where the household is in a title of Seguir viendo: "T1 · E4 · quedan 23 min", "Siguiente · T3 · E1", "Netflix · quedan 1 h". */
@Composable
private fun continueLine(title: Title): String? {
    val episode = if (title.season != null && title.episode != null)
        stringResource(R.string.season_episode, title.season, title.episode) else null
    val left = title.remainingMinutes?.takeIf { Marked.played(title.id) == null }?.let { stringResource(R.string.left, spokenMinutes(it)) }
    val service = (title.special as? AppCard)?.serviceName
    return when {
        title.nextUp && episode != null -> stringResource(R.string.next_episode, episode)
        episode != null -> listOfNotNull(episode, left).joinToString(" · ")
        service != null -> listOfNotNull(service, left).joinToString(" · ")
        left != null -> left.replaceFirstChar { it.uppercase() }
        else -> title.year?.toString()
    }
}

/**
 * A title card of the shelves (HomeActivity.makeTitleCard): its 16:9 picture, its name with the focus; a channel of
 * Ahora en directo shows what is on (else its tone) with its mark, and how far along; a title of the household's
 * services carries its service's logo, a title watched the quiet tick (not Próximamente's, whose next is on its way).
 */
@Composable
private fun TitleShelfCard(row: MediaRowData, title: Title, live: LiveNow?, now: Long, modifier: Modifier, onLongClick: (() -> Unit)?,
                           onFocused: (Boolean) -> Unit, onClick: () -> Unit) {
    val channel = (title.special as? LiveMark)?.let { live?.channel(it.channel) }
    if (channel != null && live != null) {
        val on = Schedule.now(live.guide[channel.key], now)
        TitleCard(on?.let { fullTitle(it) } ?: channel.name, onClick = onClick, modifier = modifier,
            progress = on?.let { Schedule.progress(it, now) } ?: 0f, onFocused = onFocused) {
            ChannelCardArt(channel, on, live.apps)
        }
        return
    }
    val progress = title.progress?.takeIf { Marked.played(title.id) == null } ?: 0f
    TitleCard(captionOf(title), onClick = onClick, modifier = modifier, progress = progress, onLongClick = onLongClick,
        onFocused = onFocused) {
        ShelfPicture(shelfArt(row, title), Server.LANDSCAPE_W, Server.LANDSCAPE_H, Modifier.matchParentSize(), coverOf(title))
        CardCorner(title, seen = row.key != InicioRows.UPCOMING)
    }
}

/**
 * A poster of the shelves: the title's poster whole (its name is in it), Vesper Home's focus (6 % larger, the ring 6 px
 * round it), how far along at its foot, and its corner's mark (a service's logo, the watched tick).
 */
@Composable
private fun PosterShelfCard(row: MediaRowData, title: Title, modifier: Modifier, onLongClick: (() -> Unit)?,
                            onFocused: (Boolean) -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val progress = title.progress?.takeIf { Marked.played(title.id) == null } ?: 0f
    Box(modifier
        .pressed(onClick, onLongClick) { focused = it; onFocused(it) }
        .size((POSTER.w + 2 * Cinema.PAD).dp, (POSTER.h + 2 * Cinema.PAD).dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .drawWithContent { drawContent(); cinemaRing((POSTER_RADIUS + Cinema.PAD).dp.toPx(), p) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(POSTER.w.dp, POSTER.h.dp).clip(RoundedCornerShape(POSTER_RADIUS.dp)).background(Color(0xFF151822))) {
            ShelfPicture(title.art, Server.POSTER_W, Server.POSTER_H, Modifier.matchParentSize(), coverOf(title))
            CardCorner(title, seen = row.key != InicioRows.UPCOMING)
            if (progress > 0f) CardBar(progress)
        }
    }
}

/**
 * Top 10's card, as Netflix shows its ranking (the household, 13 December 2026: «la forma bonita de enseñar el top 10…
 * algo accesible, bonito y destacado como en netflix»; the tvOS look had its figures until that day): the place in large
 * figures of glass ([RankFigure]), the poster over their right side, as the shelves' posters with the focus (6 % larger,
 * the ring), the figures brighter. The whole card takes the focus, so the row settles with its figures at the shelves'
 * edge; a place of two figures (10) takes the room it needs.
 */
@Composable
internal fun RankedShelfCard(rank: Int, title: Title, modifier: Modifier, onLongClick: (() -> Unit)?, onFocused: (Boolean) -> Unit,
                             onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val progress = title.progress?.takeIf { Marked.played(title.id) == null } ?: 0f
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val figure = remember(rank, measurer) { measurer.measure(rank.toString(), RANK_STYLE) }
    val density = LocalDensity.current
    val place = remember(rank, density) { with(density) { figurePlace(rank, RANK_SIZE.sp.toPx(), Cinema.PAD.dp.toPx()) } }
    // The poster's frame begins its pad before its picture
    val lane = with(density) { place.poster.toDp() } - Cinema.PAD.dp
    val frame = (POSTER.w + 2 * Cinema.PAD).dp
    val high = (POSTER.h + 2 * Cinema.PAD).dp
    Box(modifier
        .pressed(onClick, onLongClick) { focused = it; onFocused(it) }
        .size(lane + frame, high)) {
        RankFigure(figure, place.x) { p }
        Box(Modifier
            .align(Alignment.CenterEnd)
            .size(frame, high)
            .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
            .drawWithContent { drawContent(); cinemaRing((POSTER_RADIUS + Cinema.PAD).dp.toPx(), p) }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(POSTER.w.dp, POSTER.h.dp).clip(RoundedCornerShape(POSTER_RADIUS.dp)).background(Color(0xFF151822))) {
                ShelfPicture(title.art, Server.POSTER_W, Server.POSTER_H, Modifier.matchParentSize(), coverOf(title))
                CardCorner(title, seen = true)
                if (progress > 0f) CardBar(progress)
            }
        }
    }
}

/** Top 10's figures: Manrope at its heaviest, 440 px (the figures 320 high, three quarters of the poster's), pressed together. */
private const val RANK_SIZE = 440
private const val RANK_TRACKING = -.06f
private val RANK_STYLE = manrope(RANK_SIZE, 800, Color.White, line = RANK_SIZE, tracking = RANK_TRACKING)

/** Where a place's figures are drawn in their card ([x], their text's left) and where its poster's picture begins ([poster]). */
internal class FigurePlace(val x: Float, val poster: Float)

/**
 * A place's figures laid by their own outlines, at [size] px: the first figure's ink at the card's picture edge ([pad]),
 * as a row's first picture is, and the poster over the last figure's right side by [RANK_OVERLAP] of its width, whatever
 * the figure (a 1's stem is at its right: laid by its advance, the poster hid it). Android puts half the letter spacing
 * before the first figure and half after each.
 */
internal fun figurePlace(rank: Int, size: Float, pad: Float): FigurePlace {
    val digits = rank.toString().map { it - '0' }
    val unit = size / FIGURE_EM
    val spacing = RANK_TRACKING * size
    val x = pad - spacing / 2 - FIGURE_INK_START[digits.first()] * unit
    var pen = x + spacing / 2
    for (d in digits.dropLast(1)) pen += FIGURE_ADVANCE[d] * unit + spacing
    val last = digits.last()
    val inkEnd = pen + FIGURE_INK_END[last] * unit
    val overlap = RANK_OVERLAP * (FIGURE_INK_END[last] - FIGURE_INK_START[last]) * unit
    return FigurePlace(x, inkEnd - overlap)
}

/** How much of the last figure's width its poster covers, as Netflix's. */
internal const val RANK_OVERLAP = .22f

/** Manrope's figures at 800 (res/font/manrope_variable.ttf, its wght axis there), in its units of 2000 to the em: advances and ink. */
private const val FIGURE_EM = 2000f
private val FIGURE_ADVANCE = intArrayOf(1348, 908, 1208, 1182, 1230, 1178, 1244, 1088, 1246, 1244)
private val FIGURE_INK_START = intArrayOf(140, 120, 100, 80, 100, 100, 140, 80, 120, 100)
private val FIGURE_INK_END = intArrayOf(1208, 668, 1108, 1062, 1130, 1078, 1144, 988, 1126, 1104)

/** The figures' outline, all of it outside their edge. */
private const val RANK_EDGE = 3
/** How far the figures' layer reaches past the card on each side: the letter spacing and the outline. */
private const val RANK_ROOM = 24
/** The figures' light at rest; with their poster's focus, whole. */
private const val RANK_REST = .78f
private val RANK_RIM = Color.White.copy(alpha = .62f)
private val RANK_FILL = Brush.verticalGradient(listOf(Color.White.copy(alpha = .56f), Color.White.copy(alpha = .26f), Color.White.copy(alpha = .05f)))

/**
 * A place's figures as glass, the shelves' look (Vesper Home's glass: a sheen fading down inside a bright rim), standing on
 * their poster's foot: the rim stroked twice as wide and the body cut out of it, so it lies outside the figures' edge only
 * (a variable font's figures are contours that overlap: stroked whole, lines ran across their insides; the tvOS look's
 * figures, 9 December 2026), then the fill; in a layer of its own reaching [RANK_ROOM] past the card (cut to the card, a
 * figure's left side came out straight), drawn once and kept as the row glides; brighter as [lit] (the poster's focus).
 */
@Composable
private fun BoxScope.RankFigure(figure: TextLayoutResult, x: Float, lit: () -> Float) {
    Spacer(Modifier
        .matchParentSize()
        .layout { measurable, constraints ->
            val room = RANK_ROOM.dp.roundToPx()
            val grown = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * room, constraints.maxHeight + 2 * room))
            layout(constraints.maxWidth, constraints.maxHeight) { grown.place(-room, -room) }
        }
        .graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            alpha = RANK_REST + (1f - RANK_REST) * lit()
        }
        .drawBehind {
            val room = RANK_ROOM.dp.toPx()
            val foot = room + (Cinema.PAD + POSTER.h).dp.toPx()
            val at = Offset(room + x, foot - figure.firstBaseline)
            // The layout's paint keeps the last draw's style: Fill named, or every frame after the first drew the body as
            // a stroke too (the tvOS look's figures, 8 December 2026)
            drawText(figure, color = RANK_RIM, topLeft = at, drawStyle = Stroke(2 * RANK_EDGE.dp.toPx()))
            drawText(figure, color = Color.Black, topLeft = at, drawStyle = Fill, blendMode = BlendMode.DstOut)
            drawText(figure, brush = RANK_FILL, topLeft = at, drawStyle = Fill)
        })
}

/** A title card's words with the focus (Vesper Home's caption): its name, an episode's numbers before it. */
@Composable
private fun captionOf(title: Title): String {
    // An episode by its numbers before its name; a film or a series by its name alone (the spotlight says the rest)
    val episode = if (title.special == null && title.kind == Kind.EPISODE && title.season != null && title.episode != null)
        stringResource(R.string.season_episode, title.season, title.episode) else null
    return listOfNotNull(episode, title.name).joinToString(" · ")
}

/** What a channel's card shows: what is on with the channel's mark in its corner, else its tone with the mark in the middle. */
@Composable
private fun BoxScope.ChannelCardArt(channel: Channel, on: Programme?, apps: LiveApps) {
    val art = on?.art?.takeIf { Tuning.on("pictures") }
    if (art != null) {
        ShelfPicture(artAt(art, Server.LANDSCAPE_W, Server.LANDSCAPE_H), Server.LANDSCAPE_W, Server.LANDSCAPE_H, Modifier.matchParentSize())
        ChannelMark(channel, apps, side = 40, radius = 10, letters = 14,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 10.dp))
    } else {
        val scale = LocalDensity.current.density
        val tone = remember(channel.tone, scale) { Baked.liveTone(channel.tone, Cinema.TILE_W, Cinema.TILE_H, scale) }
        Image(tone, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
        ChannelMark(channel, apps, side = 60, radius = 14, letters = 20, modifier = Modifier.align(Alignment.Center))
    }
}

/** A title of the household's services: its service's logo top left; a title watched: the quiet tick there instead. */
@Composable
private fun BoxScope.CardCorner(title: Title, seen: Boolean) {
    val mark = title.elsewhere
    when {
        mark != null -> ServiceMark(mark.logo, mark.serviceName, Modifier.padding(start = 10.dp, top = 10.dp))
        seen && Seen.of(title) -> Spacer(Modifier.padding(start = 10.dp, top = 10.dp).size(28.dp).drawBehind { seenTick() })
    }
}

/** The watched tick on dark glass (the cards' .seen, smaller here): Iconos' check on a disc inside a faint rim. */
private fun DrawScope.seenTick() {
    val radius = size.minDimension / 2
    drawCircle(Look.Mark.seen, radius)
    drawCircle(Look.Mark.seenRim, radius - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
    val icon = 16.dp.toPx()
    translate(center.x - icon / 2, center.y - icon / 2) {
        scale(icon / 24f, pivot = Offset.Zero) {
            drawPath(TICK, Look.Mark.seenTick, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val TICK = PathParser().parsePathString(Icons.CHECK).toPath()

/**
 * A square cover of the shelves (Seguir escuchando's albums, lists and mixes), Vesper Home's title card made square: its
 * picture whole, its name with the focus, the ring and 6 % larger.
 */
@Composable
private fun CoverCard(caption: String, onClick: () -> Unit, modifier: Modifier, onFocused: (Boolean) -> Unit,
                      art: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Box(modifier
        .pressed(onClick, null) { focused = it; onFocused(it) }
        .size((COVER_SIDE + 2 * Cinema.PAD).dp)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .drawWithContent { drawContent(); cinemaRing(28.dp.toPx(), p) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(COVER_SIDE.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF151822))) {
            art()
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(60.dp).graphicsLayer { alpha = p }
                .background(COVER_SCRIM))
            BasicText(caption, Modifier.align(Alignment.BottomStart).graphicsLayer { alpha = p }.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                style = manrope(22, 700, Cinema.text).copy(shadow = Cinema.shadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A card's picture on the shelves, as [Picture] asks for it (the same request, so the preload's is found; asked again
 * twice where it failed, then the title's own cover): faded in over Vesper Home's 250 ms as it comes, at once from the
 * memory cache, where a picture already seen must not blink.
 */
@Composable
internal fun ShelfPicture(url: String?, width: Int, height: Int, modifier: Modifier, cover: MadeCover? = null) {
    if (!Tuning.on("pictures")) return
    if (url == null) {
        cover?.let { MadeCoverArt(it, modifier) }
        return
    }
    val context = LocalPlatformContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(width, height).scale(Scale.FILL).build() }
    var tries by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, failed) {
        if (!failed || tries >= SHELF_RETRIES) return@LaunchedEffect
        delay(SHELF_RETRY_MS * (tries + 1))
        failed = false
        tries++
    }
    if (failed && tries >= SHELF_RETRIES && cover != null) {
        MadeCoverArt(cover, modifier)
        return
    }
    key(tries) {
        val shown = remember { mutableFloatStateOf(0f) }
        var fading by remember { mutableStateOf(false) }
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.graphicsLayer { alpha = shown.floatValue },
            onSuccess = { state ->
                if (state.result.dataSource == DataSource.MEMORY_CACHE) shown.floatValue = 1f else fading = true
            },
            onError = { failed = true })
        if (fading) LaunchedEffect(Unit) {
            animate(shown.floatValue, 1f, animationSpec = tween(Cinema.FADE_MS)) { value, _ -> shown.floatValue = value }
        }
    }
}

private const val SHELF_RETRIES = 2
private const val SHELF_RETRY_MS = 2000L
