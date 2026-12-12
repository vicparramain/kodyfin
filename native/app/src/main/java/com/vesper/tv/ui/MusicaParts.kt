package com.vesper.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.music.AccountName
import com.vesper.tv.music.AccountWords
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicItem
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.music.Shelf
import com.vesper.tv.music.Song
import com.vesper.tv.music.Station
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.SoftLight
import com.vesper.tv.ui.look.focusLift

// Música's places, in board pixels (no board draws it: Mi lista's and Inicio's measures)
/** A square cover on a row (Inicio's posters are 240 wide), and the gap between them. */
internal const val MUSIC_CARD = 240
internal const val MUSIC_GAP = 28
/** A row from its title to the next one's: the title, the covers, two lines under them. */
internal const val MUSIC_ROW_H = 62 + MUSIC_CARD + 14 + 26 + 24 + 40
internal const val MUSIC_TITLE_TO_CARDS = 62

/** Música's few icons of its own, drawn as Vesper's (a 24 grid, a 2 stroke, round ends; the solid ones filled). */
internal object MusicIcons {
    /** A note, Música's place on the rail and its mark on Inicio. */
    val note = stroke("M9 18V5l12-2v13", "M6,18a3,3 0 1,0 6,0a3,3 0 1,0 -6,0", "M15,16a3,3 0 1,0 6,0a3,3 0 1,0 -6,0")
    val shuffle = stroke("M16 3h5v5", "M4 20 21 3", "M21 16v5h-5", "M15 15l6 6", "M4 4l5 5")
    val previous = solid("M17.5 5.5v13a.8.8 0 0 1-1.3.6L7.8 12.6a.8.8 0 0 1 0-1.2l8.4-6.5a.8.8 0 0 1 1.3.6Z",
        "M5.2,5H6.8A.9.9 0 0 1 7.7,5.9V18.1A.9.9 0 0 1 6.8,19H5.2A.9.9 0 0 1 4.3,18.1V5.9A.9.9 0 0 1 5.2,5Z")
    val next = solid("M6.5 5.5v13a.8.8 0 0 0 1.3.6l8.4-6.5a.8.8 0 0 0 0-1.2L7.8 4.9a.8.8 0 0 0-1.3.6Z",
        "M17.2,5H18.8A.9.9 0 0 1 19.7,5.9V18.1A.9.9 0 0 1 18.8,19H17.2A.9.9 0 0 1 16.3,18.1V5.9A.9.9 0 0 1 17.2,5Z")
    val radio = stroke("M4.9 19.1a10 10 0 0 1 0-14.2M19.1 4.9a10 10 0 0 1 0 14.2M7.8 16.2a6 6 0 0 1 0-8.4M16.2 7.8a6 6 0 0 1 0 8.4",
        "M10,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0")
    val lyrics = stroke("M4 6h16M4 10h10M4 14h16M4 18h8")
    val queue = stroke("M3 6h12M3 12h12M3 18h7", "M17 14v7l5-3.5Z")
    val signOut = stroke("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", "M16 17l5-5-5-5", "M21 12H9")
    /** A song liked (Sonando ahora's Me gusta): the board's thumb (Icons.thumb) filled, its cuff apart, as Mi lista's heart. */
    val liked = solid("M4 10h2v12H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2Z",
        "M8 9.6a2 2 0 0 0 .6-.7L12 2a3.1 3.1 0 0 1 3 3.9L14 10h5.8a2 2 0 0 1 1.9 2.6l-2.3 8A2 2 0 0 1 17.5 22H8Z")
    /** A podcast's 15 s back and 30 s on: a circle's arc open at the top, its arrow along it (their seconds drawn inside). */
    val skipBack = stroke("M10.6 3H12a9 9 0 1 1-7.79 4.5", "M12.8 1.2 10.6 3l2.2 1.8")
    val skipForward = stroke("M13.4 3H12a9 9 0 1 0 7.79 4.5", "M11.2 1.2 13.4 3l-2.2 1.8")
    /** Three bars, the mark of what plays (still: nothing moves by itself). */
    val playing = solid("M4.5,10H6.5A1,1 0 0 1 7.5,11V19A1,1 0 0 1 6.5,20H4.5A1,1 0 0 1 3.5,19V11A1,1 0 0 1 4.5,10Z",
        "M11,4H13A1,1 0 0 1 14,5V19A1,1 0 0 1 13,20H11A1,1 0 0 1 10,19V5A1,1 0 0 1 11,4Z",
        "M17.5,8H19.5A1,1 0 0 1 20.5,9V19A1,1 0 0 1 19.5,20H17.5A1,1 0 0 1 16.5,19V9A1,1 0 0 1 17.5,8Z")

    private fun stroke(vararg paths: String) = vector(paths, filled = false)
    private fun solid(vararg paths: String) = vector(paths, filled = true)

    private fun vector(paths: Array<out String>, filled: Boolean): ImageVector {
        val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (data in paths) {
            val nodes = PathParser().parsePathString(data).toNodes()
            if (filled) builder.addPath(nodes, fill = SolidColor(Color.White))
            else builder.addPath(nodes, stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round)
        }
        return builder.build()
    }
}

/**
 * A cover at the size a card draws it (YouTube Music serves any size asked), with the focus's zoom. A radio station's
 * logo is drawn whole ([fit]) on the page's surface, and one that does not come shows [fallback] instead. A podcast's
 * artwork comes through the outside client ([outside]; Guard.OutsideReads), and one that does not come shows [fallback].
 */
@Composable
internal fun MusicCover(url: String?, side: Int, modifier: Modifier, fit: Boolean = false, fallback: ImageVector = MusicIcons.note,
                        outside: Boolean = false) {
    val context = LocalPlatformContext.current
    val look = LocalLook.current
    val sized = remember(url, side) { MusicParse.sized(url, side) }
    var failed by remember(sized) { mutableStateOf(false) }
    if (sized == null || failed) {
        Box(modifier.background(look.surface), contentAlignment = Alignment.Center) {
            Icon(fallback, look.quiet, size = (side / 4).dp)
        }
        return
    }
    val request = remember(sized, outside) { coverRequest(context, sized, side, outside) }
    if (fit) {
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = modifier.background(look.surface), onError = { failed = true })
    } else {
        // A podcast's artwork that does not come (a feed's own host) gives way to its sign
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier,
            onError = { if (outside) failed = true })
    }
}

/**
 * A cover's request at [side] (Coil's memory finds it again by its address and size: the preload's, the hero's); a
 * podcast's ([outside]) through the outside client, as everything about the pódcasts goes.
 */
internal fun coverRequest(context: PlatformContext, url: String, side: Int, outside: Boolean): ImageRequest =
    ImageRequest.Builder(context).data(url).size(side, side).scale(Scale.FILL)
        .apply { if (outside) fetcherFactory(VesperApp.of(context).outsideImages, coil3.Uri::class) }
        .build()

/** A cover's soft light, asked small ([SoftLight]); a podcast's ([outside]) through the outside client. */
internal fun softLight(context: PlatformContext, url: String?, outside: Boolean): ImageRequest {
    val request = SoftLight.request(context, MusicParse.sized(url, SoftLight.SIDE))
    return if (outside) request.newBuilder().fetcherFactory(VesperApp.of(context).outsideImages, coil3.Uri::class).build()
    else request
}

/**
 * Whether an item's pictures come through the outside client: an Apple podcast's. YouTube's shows and episodes come as
 * Música's covers do, from YouTube's own hosts.
 */
internal val MusicItem.outside: Boolean get() = when (this) {
    is Podcast -> !onYouTube
    is PodcastEpisode -> !podcast.onYouTube
    else -> false
}

/** An episode's picture as a row's card asks it (427 wide, at the lift and the zoom), and as Buscar's (533). */
internal const val EPISODE_PICTURE = 464
internal const val EPISODE_SEARCH_PICTURE = 576

/**
 * A YouTube episode's picture, its video's whole (16:9), cropped to [modifier]'s box at [width] (the request the card, the
 * hero and the preload share); one that does not come shows the pódcasts' sign.
 */
@Composable
internal fun EpisodePicture(url: String?, width: Int, modifier: Modifier) {
    val context = LocalPlatformContext.current
    val look = LocalLook.current
    var failed by remember(url) { mutableStateOf(false) }
    if (url == null || failed) {
        Box(modifier.background(look.surface), contentAlignment = Alignment.Center) {
            Icon(Icons.mic, look.quiet, size = (width / 8).dp)
        }
        return
    }
    val request = remember(url, width) { wideRequest(context, url, width) }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier,
        onError = { failed = true })
}

/** A 16:9 picture's request at [width] (Coil's memory finds it again by its address and size). */
internal fun wideRequest(context: PlatformContext, url: String, width: Int): ImageRequest =
    ImageRequest.Builder(context).data(url).size(width, width * 9 / 16).scale(Scale.FILL).build()

/** Whether this episode is the one that plays. */
internal fun PodcastEpisode.plays(): Boolean =
    MusicHub.episode?.let { it.podcast.id == podcast.id && it.episode.id == episode.id } == true

/** How far an episode was heard or watched (0 to 1): Vesper's place, else YouTube's; null for one not begun. */
internal fun PodcastEpisode.progress(): Float? {
    val heard = PodcastStore.shown(podcast.id, episode)
    val fraction = when {
        heard == null -> episode.watched ?: 0f
        heard.heard -> 1f
        else -> heard.fraction
    }
    return fraction.takeIf { it >= .02f }
}

/**
 * The line under an item's name: an album's "Álbum • ROSALÍA • 2025", a song's artists, an artist's listeners; never the
 * signed-in account's own name (AccountWords: a list of theirs says "29 canciones", the year's recap "Creado para ti").
 */
internal fun MusicItem.line(): String = AccountWords.line(when (this) {
    is Song -> byline
    is Collection -> subtitle
    is Artist -> subtitle
    // Its kind or region comes from the strings ([shownLine])
    is Station -> region.orEmpty()
    is Podcast -> listOfNotNull(author.takeIf { it.isNotEmpty() }, genre).joinToString(" · ")
    // Its day and length come from the strings ([shownLine])
    is PodcastEpisode -> podcast.title
}, AccountName.current)

/**
 * A card of a row (an album, a playlist, a mix, an artist round, a song, a radio station's logo whole, a pódcast's episode
 * wide with how far it was heard): its cover lifting with the focus, two lines under. OK held ([onLongClick]) opens its
 * menu, where it has one.
 */
@Composable
internal fun MusicCard(item: MusicItem, focus: Modifier, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                       onLongClick: (() -> Unit)? = null) {
    val styles = LocalStyles.current
    val shape = when (item) {
        is Artist -> CardShape.MUSIC_ARTIST
        is PodcastEpisode -> CardShape.MUSIC_EPISODE
        else -> CardShape.MUSIC
    }
    val playing = (item is Song && MusicHub.current?.id == item.id) || (item is Station && MusicHub.station?.id == item.id) ||
        (item is Podcast && MusicHub.episode?.podcast?.id == item.id) || (item is PodcastEpisode && item.plays())
    Column(modifier.width(shape.w.dp)) {
        LiftCard(shape, onClick = onClick, modifier = focus, onFocused = onFocused,
            onLongClick = onLongClick, art = {
                when (item) {
                    is Station -> MusicCover(item.cover, 260, it, fit = true, fallback = MusicIcons.radio)
                    is Podcast -> MusicCover(item.cover, 260, it, fallback = Icons.mic, outside = item.outside)
                    is PodcastEpisode -> EpisodePicture(item.cover, EPISODE_PICTURE, it)
                    // An artist with no photo (one opened from a song's name) shows a person, not a note
                    else -> MusicCover(item.cover, 260, it, fallback = if (item is Artist) Icons.user else MusicIcons.note)
                }
            },
            overlay = {
                // How far it was heard or watched: Vesper's place, else YouTube's (Seguir viendo's bar)
                if (item is PodcastEpisode) item.progress()?.let { CardBar(it) }
                if (playing) {
                    GlassPill(Modifier.align(Alignment.BottomStart).padding(12.dp), height = 36) {
                        Icon(MusicIcons.playing, LocalLook.current.accentOnArt, size = 18.dp)
                    }
                }
            })
        Spacer(Modifier.height(14.dp))
        BasicText(item.title, style = styles.captionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.zIndex(2f))
        BasicText(item.shownLine(), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.zIndex(2f))
    }
}

/**
 * A row of Música (Para ti's, the library's, an artist's): its name, its strapline (unless it is only the account's own
 * name, as over Vuelve a escucharlo), its covers along it. [rowState] is kept by the page, so a row that leaves the
 * composition (Para ti composes the rows round the focus) comes back where it was left. OK held on a card Mi lista can
 * hold ([onLongClick]) opens its menu; on a song it is OK, as before.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MusicRowView(shelf: Shelf, pivot: BringIntoViewSpec, focus: RowFocus, onFocused: (Int, MusicItem) -> Unit,
                          onClick: (Int, MusicItem) -> Unit, rowState: LazyListState = rememberLazyListState(),
                          onLongClick: ((Int, MusicItem) -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().height(MUSIC_ROW_H.dp)) {
        RowTitle(shelf.title.ifEmpty { " " },
            note = AccountWords.note(shelf.subtitle, AccountName.current)?.lowercase()?.replaceFirstChar { it.uppercase() })
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (MUSIC_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row()),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(MUSIC_GAP.dp),
            ) {
                itemsIndexed(shelf.items, key = { index, item -> "${item.key}#$index" }) { index, item ->
                    MusicCard(item, focus.card(index, shelf.items.size), Modifier.liftedItem().leavingFade(rowState, index, MUSIC_GAP.dp),
                        onFocused = { onFocused(index, item) }, onClick = { onClick(index, item) },
                        onLongClick = onLongClick?.takeIf { MusicSaved.savable(item) }?.let { held -> { held(index, item) } })
                }
            }
        }
    }
}

/**
 * A song of a list (an album's, a playlist's, a search's): its number or cover, its name and artist, its length; lit
 * with the focus as Ajustes' rows are, the accent's bars on the one that plays.
 */
@Composable
internal fun SongLine(song: Song, number: Int?, modifier: Modifier, showCover: Boolean = false, onFocused: () -> Unit = {},
                      onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val playing = MusicHub.current?.id == song.id
    Row(modifier
        .fillMaxWidth()
        .height(72.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.015f) * p
            scaleY = 1f + Motion.zoom(.015f) * p
        }
        .drawBehind {
            val p = lift.value
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(18.dp.toPx()))
        }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(look.text, look.ink, lift.value)
        val quiet = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)
        Box(Modifier.width(if (showCover) 56.dp else 44.dp), contentAlignment = Alignment.CenterStart) {
            when {
                showCover -> MusicCover(song.cover, 120, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                playing -> Icon(MusicIcons.playing, if (focused) look.ink else look.accent, size = 20.dp)
                number != null -> BasicText(number.toString(), style = styles.caption.copy(color = quiet), maxLines = 1)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(song.title, style = styles.settingsRow.copy(color = if (playing && !focused) look.accent else ink), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            val line = AccountWords.line(listOfNotNull(song.byline.takeIf { it.isNotEmpty() }, song.album?.name).joinToString(" · "),
                AccountName.current)
            if (line.isNotEmpty()) {
                BasicText(line, style = styles.caption.copy(color = quiet), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        song.seconds?.let { seconds ->
            Spacer(Modifier.width(16.dp))
            BasicText("%d:%02d".format(seconds / 60, seconds % 60), style = styles.caption.copy(color = quiet), maxLines = 1)
        }
    }
}

/**
 * Mi lista's heart on a page of Música (an album's, a playlist's, an artist's, a podcast's): the pages' round heart, filled
 * while [item] is in Mi lista; OK adds it or takes it out at once, on the device alone (music/MusicSaved.kt). Last in its
 * row of buttons, so nothing before it moves.
 */
@Composable
internal fun MyListHeart(item: MusicItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicSaved.load(context) }
    val saved = MusicSaved.has(item)
    PillButton(stringResource(if (saved) R.string.remove_from_my_list else R.string.add_to_my_list),
        if (saved) Icons.heartFull else Icons.heart, onClick = { MusicSaved.save(context, item, !saved) }, modifier = modifier,
        round = true)
}

/** A collection's kind in a word, for a page's eyebrow ("ÁLBUM", "LISTA", "MIX"). */
@Composable
internal fun kindWord(kind: CollectionKind): String = stringResource(when (kind) {
    CollectionKind.ALBUM -> R.string.music_album
    CollectionKind.SINGLE -> R.string.music_single
    CollectionKind.MIX -> R.string.music_mix
    CollectionKind.PLAYLIST, CollectionKind.PODCAST -> R.string.music_playlist
})
