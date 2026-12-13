package com.vesper.tv.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import coil3.toBitmap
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
import com.vesper.tv.ui.look.CardBar
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Frost
import com.vesper.tv.ui.look.GlassPill
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.KeepRoom
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.RoundAction
import com.vesper.tv.ui.look.SoftLight
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.vesper.tv.ui.look.PlayingBars

// Música's places, in board pixels (no board draws it: Mi lista's and Inicio's measures)
/** A square cover on a row (Inicio's posters are 240 wide), and the gap between them. */
internal const val MUSIC_CARD = 240
internal const val MUSIC_GAP = 28
/** From a row's heading to its covers: the heading's line and the room under it. */
internal const val MUSIC_TITLE_TO_CARDS = 62
/** A row from its heading to the next one's: the heading, the covers, the name at 22 and the line at 20 under them. */
internal const val MUSIC_ROW_H = MUSIC_TITLE_TO_CARDS + MUSIC_CARD + 14 + 30 + 28 + 40

/** How much of a cover's light the canvas shows over the page's ground ([Ambient]). */
private const val AMBIENT_ALPHA = .6f

/** A song's line in a list (an album's, a search's, what comes next), and how much it grows with the focus (look.md: rows). */
private const val SONG_H = 80
internal const val LINE_ZOOM = .025f

/** Música's few icons of its own, drawn as Vesper's (a 24 grid, a 2 stroke, round ends; the solid ones filled). */
internal object MusicIcons {
    /** A note, Música's mark on Inicio and a cover's sign where it has none. */
    val note = stroke("M9 18V5l12-2v13", "M6,18a3,3 0 1,0 6,0a3,3 0 1,0 -6,0", "M15,16a3,3 0 1,0 6,0a3,3 0 1,0 -6,0")
    val shuffle = stroke("M16 3h5v5", "M4 20 21 3", "M21 16v5h-5", "M15 15l6 6", "M4 4l5 5")
    val previous = solid("M17.5 5.5v13a.8.8 0 0 1-1.3.6L7.8 12.6a.8.8 0 0 1 0-1.2l8.4-6.5a.8.8 0 0 1 1.3.6Z",
        "M5.2,5H6.8A.9.9 0 0 1 7.7,5.9V18.1A.9.9 0 0 1 6.8,19H5.2A.9.9 0 0 1 4.3,18.1V5.9A.9.9 0 0 1 5.2,5Z")
    val next = solid("M6.5 5.5v13a.8.8 0 0 0 1.3.6l8.4-6.5a.8.8 0 0 0 0-1.2L7.8 4.9a.8.8 0 0 0-1.3.6Z",
        "M17.2,5H18.8A.9.9 0 0 1 19.7,5.9V18.1A.9.9 0 0 1 18.8,19H17.2A.9.9 0 0 1 16.3,18.1V5.9A.9.9 0 0 1 17.2,5Z")
    /** Detener: a square, as every player's stop. */
    val stop = solid("M7.6,6H16.4A1.6,1.6 0 0 1 18,7.6V16.4A1.6,1.6 0 0 1 16.4,18H7.6A1.6,1.6 0 0 1 6,16.4V7.6A1.6,1.6 0 0 1 7.6,6Z")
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
 * A cover at the size a card draws it (YouTube Music serves any size asked), fading in over its place (the page's surface)
 * as it comes, at once where Coil's memory has it. A radio station's logo is drawn whole ([fit]) on the surface, and one
 * that does not come shows [fallback] instead. A podcast's artwork comes through the outside client ([outside];
 * Guard.OutsideReads), and one that does not come shows [fallback].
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
    // A logo, or a podcast's artwork (a feed's own host), that does not come gives way to its sign
    FadingPicture(request, if (fit) ContentScale.Fit else ContentScale.Crop, modifier.background(look.surface),
        onError = { if (fit || outside) failed = true })
}

/**
 * A picture fading in over [Cinema.FADE_MS] where its place already stands ([modifier], its placeholder drawn before the
 * fade's layer); one Coil's memory already holds shows at once (Inicio's ShelfPicture).
 */
@Composable
private fun FadingPicture(request: ImageRequest, scale: ContentScale, modifier: Modifier, onError: () -> Unit) {
    val shown = remember(request) { mutableFloatStateOf(0f) }
    var fading by remember(request) { mutableStateOf(false) }
    AsyncImage(model = request, contentDescription = null, contentScale = scale,
        modifier = modifier.graphicsLayer { alpha = shown.floatValue },
        onSuccess = { state -> if (state.result.dataSource == DataSource.MEMORY_CACHE) shown.floatValue = 1f else fading = true },
        onError = { onError() })
    if (fading) LaunchedEffect(request) {
        animate(shown.floatValue, 1f, animationSpec = tween(Cinema.FADE_MS)) { value, _ -> shown.floatValue = value }
    }
}

/**
 * A cover's request at [side] (Coil's memory finds it again by its address and size: the preload's, the card's); a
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
 * page and the preload share), fading in as a cover does; one that does not come shows the pódcasts' sign.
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
    FadingPicture(request, ContentScale.Crop, modifier.background(look.surface), onError = { failed = true })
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
 * The light behind Música: the focused cover, asked small, blurred and drawn large ([SoftLight]), each fading over the
 * last; a podcast's ([outside]) through the outside client.
 */
@Composable
internal fun Ambient(cover: String?, modifier: Modifier, outside: Boolean = false) {
    val context = LocalPlatformContext.current
    FadeSwap(cover) { url ->
        val request = remember(url) { softLight(context, url, outside) }
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.graphicsLayer { alpha = AMBIENT_ALPHA })
    }
}

/**
 * Música's canvas (Inicio's page with a cover's light for its artwork): [cover]'s light full screen over the page's ground
 * (as [Ambient] draws it, baked over the ground once a cover), and the glass's frost made from that same light
 * ([LocalFrost]), so the top bar's capsules and a page's panels frost what lies under them. The light and the frost come
 * in one fade, frame for frame: apart, the light came as it loaded and the glass a moment later, as if drawn again (the
 * household, 13 December 2026). With no cover, the bare ground and no frost: the glass is its tint alone. Not [frosted],
 * the light alone: a picture over it gives the glass its frost (an artist's banner, HeroBackdrop's).
 */
@Composable
internal fun MusicLight(cover: String?, outside: Boolean = false, frosted: Boolean = true) {
    val context = LocalPlatformContext.current
    val look = LocalLook.current
    val frost = LocalFrost.current
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(frost, cover, outside, look.ground, frosted) {
        // With no light, none comes, and the glass leaves the frost the page opened on (Inicio's) for its tint
        val making = async { cover?.let { lightFrost(context, it, outside, look.ground) } }
        // A fade the last change left halfway ends while the next light is made, never cut, the glass's with it
        if (fade.value < 1f) fade.animateTo(1f, tween(((1f - fade.value) * LIGHT_FADE_MS).toInt()))
        under = null
        frost?.settle()
        val made = making.await()
        fade.snapTo(0f)
        if (frosted) frost?.follow(made?.frost, made?.light) { fade.value }
        under = over
        over = made?.light
        fade.animateTo(1f, tween(LIGHT_FADE_MS))
        under = null
        frost?.settle()
    }
    DisposableEffect(frost) { onDispose { frost?.settle() } }
    Box(Modifier.fillMaxSize()) {
        // The last light stays whole under the next as it comes; with none next, it fades away itself
        under?.let { light ->
            Image(light, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = if (over == null) 1f - fade.value else 1f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        over?.let { light ->
            Image(light, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = fade.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
}

/** How long a cover's light takes to come over the last, the glass's frost with it: Inicio's canvas's. */
private const val LIGHT_FADE_MS = 300

/** A cover's light as the canvas draws it ([light], for the sheets that lie over it: ArtUnder), and its [frost]. */
private class MadeLight(val frost: ImageBitmap, val light: ImageBitmap)

/** [url]'s soft light over [ground] as [Ambient] draws it, and its frost (Frost.make); null where it does not come. */
private suspend fun lightFrost(context: PlatformContext, url: String, outside: Boolean, ground: Color): MadeLight? {
    val result = SingletonImageLoader.get(context).execute(softLight(context, url, outside)) as? SuccessResult ?: return null
    val light = result.image.toBitmap()
    if (light.config == Bitmap.Config.HARDWARE) return null
    return withContext(Dispatchers.Default) {
        val mixed = Bitmap.createBitmap(light.width, light.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(mixed)
        canvas.drawColor(ground.toArgb())
        canvas.drawBitmap(light, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (AMBIENT_ALPHA * 255).roundToInt() })
        MadeLight(Frost.make(mixed).asImageBitmap(), mixed.asImageBitmap())
    }
}

/** A card's shape: an artist round, an episode's picture wide, else a square cover; Buscar's ([search]) larger. */
private fun musicShape(item: MusicItem, search: Boolean): CardShape = when (item) {
    is Artist -> if (search) CardShape.MUSIC_SEARCH_ARTIST else CardShape.MUSIC_ARTIST
    is PodcastEpisode -> if (search) CardShape.MUSIC_SEARCH_EPISODE else CardShape.MUSIC_EPISODE
    else -> if (search) CardShape.MUSIC_SEARCH else CardShape.MUSIC
}

/** Whether [item] is what plays: the song, the station, the podcast or its episode. */
private fun playsNow(item: MusicItem): Boolean =
    (item is Song && MusicHub.current?.id == item.id) || (item is Station && MusicHub.station?.id == item.id) ||
        (item is Podcast && MusicHub.episode?.podcast?.id == item.id) || (item is PodcastEpisode && item.plays())

/**
 * A card of a row (an album, a playlist, a mix, an artist round, a song, a radio station's logo whole, a pódcast's episode
 * wide with how far it was heard): its cover with the focus's zoom and ring, its name at 22 and its line at 20 under it,
 * as the sofa reads them (look.md); the accent's bars on what plays. Buscar's ([search]) larger. OK held ([onLongClick])
 * opens its menu, where it has one.
 */
@Composable
internal fun MusicCard(item: MusicItem, focus: Modifier, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
                       onLongClick: (() -> Unit)? = null, search: Boolean = false) {
    val look = LocalLook.current
    val shape = musicShape(item, search)
    val side = if (search) shape.h + 20 else 260
    val playing = playsNow(item)
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(modifier.width(shape.w.dp).onFocusChanged { focused = it.hasFocus }) {
        LiftCard(shape, onClick = onClick, modifier = focus, onFocused = onFocused, onLongClick = onLongClick, art = {
            when (item) {
                is Station -> MusicCover(item.cover, side, it, fit = true, fallback = MusicIcons.radio)
                is Podcast -> MusicCover(item.cover, side, it, fallback = Icons.mic, outside = item.outside)
                is PodcastEpisode -> EpisodePicture(item.cover, if (search) EPISODE_SEARCH_PICTURE else EPISODE_PICTURE, it)
                // An artist with no photo (one opened from a song's name) shows a person, not a note
                else -> MusicCover(item.cover, side, it, fallback = if (item is Artist) Icons.user else MusicIcons.note)
            }
        }, overlay = {
            // How far it was heard or watched: Vesper's place, else YouTube's (Seguir viendo's bar)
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

/**
 * A row's heading, Inicio's: its name in tracked capitals at 24, then lighter its note (YouTube Music's strapline, never
 * the account's own name) and, while the row has the focus ([focused]), where it stands ("3 de 7"), read here alone so a
 * move along the row composes nothing else again.
 */
@Composable
internal fun MusicRowHeading(title: String, note: String?, focus: RowFocus?, focused: Boolean, count: Int,
                             modifier: Modifier = Modifier, start: Int = GUTTER) {
    val at = if (focused && focus != null && count > 1) stringResource(R.string.shelf_position, focus.current + 1, count) else null
    val extra = listOfNotNull(note, at).joinToString("  ·  ")
    Row(modifier.height(Home.HEADING_H.dp).padding(start = start.dp, end = GUTTER.dp), verticalAlignment = Alignment.CenterVertically) {
        Caps(title, 24, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), tracking = .1f)
        if (extra.isNotEmpty()) {
            BasicText(extra, Modifier.alignByBaseline().padding(start = 20.dp), style = manrope(24, 500, Cinema.text.copy(alpha = .8f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A row of Música (Para ti's, the library's, an artist's): its heading, then its covers from the page's edge, the focused
 * one settling there as Inicio's rows do ([pivot]: ShelfPivot), those before it fading as they slide past; Left on the
 * first and Right on the last keep the focus with Vesper Home's nudge. [rowState] is kept by the page, so a row that leaves
 * the composition (Para ti composes the rows round the focus) comes back where it was left. OK held on a card Mi lista can
 * hold ([onLongClick]) opens its menu; on a song it is OK, as before.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MusicRowView(shelf: Shelf, pivot: BringIntoViewSpec, focus: RowFocus, focused: Boolean, onFocused: (Int, MusicItem) -> Unit,
                          onClick: (Int, MusicItem) -> Unit, rowState: LazyListState = rememberLazyListState(),
                          onLongClick: ((Int, MusicItem) -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().height(MUSIC_ROW_H.dp)) {
        val note = AccountWords.note(shelf.subtitle, AccountName.current)?.lowercase()?.replaceFirstChar { it.uppercase() }
        MusicRowHeading(shelf.title.ifEmpty { " " }, note, focus, focused, shelf.items.size)
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(state = rowState,
                modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (MUSIC_TITLE_TO_CARDS - LIFT_ROOM_TOP).dp).then(focus.row(list = rowState)),
                contentPadding = PaddingValues(start = GUTTER.dp, end = GUTTER.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
                horizontalArrangement = Arrangement.spacedBy(MUSIC_GAP.dp),
            ) {
                itemsIndexed(shelf.items, key = { index, item -> "${item.key}#$index" }) { index, item ->
                    MusicCard(item, focus.card(index, shelf.items.size).nudge(first = index == 0, last = index == shelf.items.lastIndex),
                        Modifier.liftedItem().leavingFade(rowState, index, MUSIC_GAP.dp),
                        onFocused = { onFocused(index, item) }, onClick = { onClick(index, item) },
                        onLongClick = onLongClick?.takeIf { MusicSaved.savable(item) }?.let { held -> { held(index, item) } })
                }
            }
        }
    }
}

/** Where a row's focused card settles: at the page's edge, the row gliding there as Inicio's ([ShelfPivot]). */
@Composable
internal fun rememberRowPivot(): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(density) { ShelfPivot(with(density) { GUTTER.dp.toPx() }) }
}

/**
 * How a list inside a panel (an album's songs, a podcast's episodes, the stations, what comes next) follows the focus: as
 * little as it must to show the focused line whole with [before] and [after] round it ([KeepRoom]), in one glide of about
 * 250 ms that a held key takes on at its speed (Inicio's rows'); at once with Menos animaciones.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class MusicListSpec(before: Float, after: Float) : BringIntoViewSpec {
    private val room = KeepRoom(before, after)

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        room.calculateScrollDistance(offset, size, containerSize)

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: AnimationSpec<Float>
        get() = if (Motion.less) snap() else LIST_GLIDE
}

private val LIST_GLIDE = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

/** A [MusicListSpec] with [before] and [after] in the board's pixels. */
@Composable
internal fun rememberMusicListSpec(before: Dp, after: Dp = before): BringIntoViewSpec {
    val density = LocalDensity.current
    val over = with(density) { before.toPx() }
    val under = with(density) { after.toPx() }
    return remember(over, under) { MusicListSpec(over, under) }
}

/**
 * A song of a list (an album's, a playlist's, what comes next): its number or cover, its name at 24 and its artists and
 * album at 20, its length; focused, Ajustes' rows' light surface and ring, 2.5 % larger (look.md: rows); the accent's bars
 * and its name in the accent on the one that plays.
 */
@Composable
internal fun SongLine(song: Song, number: Int?, modifier: Modifier, showCover: Boolean = false, onFocused: () -> Unit = {},
                      onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    val playing = MusicHub.current?.id == song.id
    Row(modifier
        .fillMaxWidth()
        .height(SONG_H.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val s = 1f + Motion.zoom(LINE_ZOOM) * p.value
            scaleX = s
            scaleY = s
        }
        .drawBehind { cinemaSurface(18.dp.toPx(), p.value) }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (showCover) 72.dp else 52.dp), contentAlignment = Alignment.CenterStart) {
            when {
                showCover -> MusicCover(song.cover, 120, Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
                playing -> PlayingBars(24.dp, look.accent, moving = MusicHub.playing)
                number != null -> BasicText(number.toString(), style = manrope(22, 600, look.meta, tabular = true), maxLines = 1)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(song.title, style = manrope(24, 600, if (playing) look.accent else Cinema.text, line = 32), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            val line = AccountWords.line(listOfNotNull(song.byline.takeIf { it.isNotEmpty() }, song.album?.name).joinToString(" · "),
                AccountName.current)
            if (line.isNotEmpty()) {
                BasicText(line, style = manrope(20, 500, look.meta, line = 28), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (playing && showCover) {
            Spacer(Modifier.width(16.dp))
            PlayingBars(24.dp, look.accent, moving = MusicHub.playing)
        }
        song.seconds?.let { seconds ->
            Spacer(Modifier.width(20.dp))
            BasicText("%d:%02d".format(seconds / 60, seconds % 60), style = manrope(20, 500, look.meta, tabular = true), maxLines = 1)
        }
    }
}

/**
 * Mi lista's heart on a page of Música (an album's, a playlist's, an artist's, a podcast's, a station's): a round action,
 * filled while [item] is in Mi lista; OK adds it or takes it out at once, on the device alone (music/MusicSaved.kt). Last
 * in its row of buttons, so nothing before it moves.
 */
@Composable
internal fun MyListHeart(item: MusicItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicSaved.load(context) }
    val saved = MusicSaved.has(item)
    RoundAction(stringResource(if (saved) R.string.remove_from_my_list else R.string.add_to_my_list),
        if (saved) Icons.heartFull else Icons.heart, onClick = { MusicSaved.save(context, item, !saved) }, modifier = modifier,
        on = saved)
}

/** A collection's kind in a word, for a page's eyebrow ("ÁLBUM", "LISTA", "MIX"). */
@Composable
internal fun kindWord(kind: CollectionKind): String = stringResource(when (kind) {
    CollectionKind.ALBUM -> R.string.music_album
    CollectionKind.SINGLE -> R.string.music_single
    CollectionKind.MIX -> R.string.music_mix
    CollectionKind.PLAYLIST, CollectionKind.PODCAST -> R.string.music_playlist
})

/** What an item is, in a word: the spotlight's eyebrow. */
@Composable
internal fun musicKind(item: MusicItem): String = when (item) {
    is Song -> stringResource(R.string.music_song)
    is Collection -> kindWord(item.kind)
    is Artist -> stringResource(R.string.music_artist)
    is Station -> stringResource(R.string.radio_station)
    is Podcast -> stringResource(R.string.podcast_kind)
    is PodcastEpisode -> stringResource(R.string.podcast_episode)
}

/** What the spotlight says of a card of music, as Inicio's tells a title: its kind, its name, its line, what OK does. */
@Composable
internal fun musicSpotText(item: MusicItem): SpotText {
    val ok = stringResource(when (item) {
        is Song -> R.string.music_hint_song
        is Station -> R.string.radio_hint
        is PodcastEpisode -> R.string.podcast_hint_episode
        else -> R.string.music_hint_open
    })
    return SpotText(item.key, item.title, eyebrow = musicKind(item), line = item.shownLine(), note = ok)
}

/**
 * Where a part of Música has nothing to show (signed out, empty, a page that did not come): a sentence on glass where its
 * content comes (look.md: an intended state, never a blank), [note] under it.
 */
@Composable
internal fun MusicSentence(text: String, modifier: Modifier = Modifier, note: String? = null, icon: ImageVector = MusicIcons.note) {
    Row(modifier
        .widthIn(max = 1100.dp)
        .drawBehind { rimmed(Color(0x14FFFFFF), 32.dp.toPx(), Color(0x24FFFFFF), 1.6.dp.toPx()) }
        .padding(horizontal = 40.dp, vertical = 34.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, Cinema.text.copy(alpha = .8f), 32.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(24.dp))
        Column {
            BasicText(text, style = manrope(28, 700, Cinema.text, line = 36))
            note?.let {
                Spacer(Modifier.height(12.dp))
                BasicText(it, style = manrope(24, 500, Cinema.text.copy(alpha = .78f), line = 34))
            }
        }
    }
}

/** A page's heading inside its panel (Canciones, Episodios, Emisoras, Notas): Inicio's rows' capitals, a count after them. */
@Composable
internal fun PanelHeading(title: String, note: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.height(Home.HEADING_H.dp), verticalAlignment = Alignment.CenterVertically) {
        Caps(title, 22, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), tracking = .1f)
        if (!note.isNullOrEmpty()) {
            BasicText(note, Modifier.alignByBaseline().padding(start = 18.dp), style = manrope(22, 500, Cinema.text.copy(alpha = .72f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// A page of Música (an album's, a podcast's, Sonando ahora): its column at the left under the top bar, its list on a panel
// of glass at the right, down to the screen's foot less the bar's own margin (Vesper Home's Ajustes: two panels)
internal const val MUSIC_PAGE_TOP = 160
internal const val MUSIC_PAGE_COLUMN = 440
internal const val MUSIC_PAGE_COVER = 400
internal const val MUSIC_PANEL_X = GUTTER + MUSIC_PAGE_COLUMN + 92
internal const val MUSIC_PANEL_W = 1920 - GUTTER - MUSIC_PANEL_X
internal const val MUSIC_PANEL_H = 1080 - Home.BAR_TOP - MUSIC_PAGE_TOP
internal const val MUSIC_PANEL_RADIUS = 32
/** A panel's list's lines from its edges: room for the focused line's 2.5 %. */
internal const val MUSIC_LIST_PAD = 18

/**
 * A page's panel of glass at the right (from [x], [MUSIC_PANEL_X] unless the column is wider, to the page's right margin): its
 * [heading] at the top, then [content] to its foot, where a list scrolls inside it alone. [hug]: as tall as its words
 * (an episode's notes), up to the page's foot, never a tall empty pane round a line or two.
 */
@Composable
internal fun PagePanel(heading: @Composable () -> Unit, modifier: Modifier = Modifier, x: Int = MUSIC_PANEL_X, hug: Boolean = false,
                       content: @Composable BoxScope.() -> Unit) {
    val width = (1920 - GUTTER - x).dp
    Column(modifier
        .offset(x.dp, MUSIC_PAGE_TOP.dp)
        .then(if (hug) Modifier.width(width).heightIn(max = MUSIC_PANEL_H.dp) else Modifier.size(width, MUSIC_PANEL_H.dp))
        .glass(MUSIC_PANEL_RADIUS.dp)) {
        Box(Modifier.padding(start = 40.dp, top = 26.dp, end = 40.dp)) { heading() }
        Box((if (hug) Modifier else Modifier.weight(1f)).fillMaxWidth()
            .padding(start = 22.dp, top = 12.dp, end = 22.dp, bottom = if (hug) 28.dp else 16.dp), content = content)
    }
}

/**
 * A panel's list fading into the panel's glass at an end where more of it lies past, as Vesper Home's scroll views do (the
 * player's cards the same): a line the panel's edge cuts reads as more to come, never as the list's end. The list keeps
 * its lines [MUSIC_LIST_PAD] from its sides, so the focused one's growth stays inside the layer; it is drawn again only as
 * the list moves or a line takes the focus, and its fades are thin bands.
 */
internal fun Modifier.panelFade(state: ScrollableState): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = PANEL_FADE.dp.toPx().coerceAtMost(size.height / 4)
        if (state.canScrollBackward) {
            drawRect(Brush.verticalGradient(*PANEL_FADE_IN, startY = 0f, endY = fade),
                size = Size(size.width, fade), blendMode = BlendMode.DstIn)
        }
        if (state.canScrollForward) {
            drawRect(Brush.verticalGradient(*PANEL_FADE_IN, startY = size.height, endY = size.height - fade),
                topLeft = Offset(0f, size.height - fade), size = Size(size.width, fade), blendMode = BlendMode.DstIn)
        }
    }

/** How far a panel's list fades into its edge (Vesper Home's settings: a 32 dp fading edge on its scroll views). */
private const val PANEL_FADE = 40
/** The fade from the edge in, easing in (its square): the sliver of a line the edge cuts all but gone. */
private val PANEL_FADE_IN = arrayOf(0f to Color.Transparent, .25f to Color.Black.copy(alpha = .0625f),
    .5f to Color.Black.copy(alpha = .25f), .75f to Color.Black.copy(alpha = .5625f), 1f to Color.Black)

/**
 * A page's words under its picture: its kind in the accent's capitals, its name at 40 (two lines at most) and its line at
 * 22, over Vesper Home's soft shadow, as the spotlight's.
 */
@Composable
internal fun PageWords(kind: String, title: String, line: String?) {
    Caps(kind, 20, LocalLook.current.accent, shadow = true)
    Spacer(Modifier.height(10.dp))
    BasicText(title, style = manrope(40, 800, Cinema.text, line = 46, tracking = -.02f).copy(shadow = Cinema.shadow), maxLines = 2,
        overflow = TextOverflow.Ellipsis)
    if (!line.isNullOrEmpty()) {
        Spacer(Modifier.height(10.dp))
        BasicText(line, style = manrope(22, 500, Cinema.text.copy(alpha = .82f), line = 30).copy(shadow = Cinema.shadow), maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}
