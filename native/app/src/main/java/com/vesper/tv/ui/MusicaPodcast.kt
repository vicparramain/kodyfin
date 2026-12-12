package com.vesper.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.music.Episode
import com.vesper.tv.music.EpisodeDay
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastFeed
import com.vesper.tv.music.PodcastKept
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.music.Podcasts
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.android.awaitFrame
import java.time.ZoneId
import kotlin.math.roundToInt

// A podcast's page, in board pixels (an album's page's places: no board draws it), its episodes where an album's songs are
private const val PODCAST_COVER = 400
private const val PODCAST_COLUMN = 440
private const val EPISODES_X = 660
private const val EPISODES_W = 1100
private const val EPISODE_H = 116
// Sonando ahora for an episode: Sonando's places, its notes from 760
private const val EPISODE_SIDE = 480
/** A YouTube episode's picture there: its video's, 16:9 at the column's width. */
private const val EPISODE_WIDE_H = 270
/** A YouTube show's next episodes are asked this many from the list's end. */
private const val MORE_AHEAD = 8
private const val NOTES_X = 760
private const val NOTES_W = 1000
private const val SKIP_BACK_MS = 15_000L
private const val SKIP_ON_MS = 30_000L

/**
 * A podcast's page (no board draws it: an album's page's places and look): its artwork, name, who makes it and what it
 * is at the left, Reproducir (the episode left halfway, else the newest not heard) and Mi lista's heart (its follow); at
 * the right its episodes, newest first, each with its day, its length and how far it was heard (Escuchado once heard to
 * its last minute). OK on one plays it from where it was left and opens Sonando ahora. What it keeps (followed, heard)
 * stays on the device (PodcastStore). A YouTube show's has Escuchar and Ver (its video) for Reproducir, counts YouTube's
 * own places where Vesper keeps none, brings its later episodes as the list nears its end, and OK held on an episode
 * watches it.
 */
@Composable
internal fun PodcastView(podcast: Podcast, onPlaying: () -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val covered = LocalCovered.current
    val play = remember { FocusRequester() }
    // Right from the buttons: the first episode in view, not the one level with them
    val firstEpisode = remember { FocusRequester() }
    // The rail, opened by Left on Reproducir (the page's left edge)
    var railOpen by remember { mutableStateOf(false) }
    var atEdge by remember { mutableStateOf(true) }
    val list = rememberLazyListState()
    var failed by remember { mutableStateOf(false) }
    val feed by produceState(Podcasts.keptFeed(podcast), podcast.id) {
        PodcastStore.load(context)
        if (value != null) return@produceState
        value = try {
            Podcasts.feed(context, podcast)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.i("podcasts: a feed did not come (${e.javaClass.simpleName})")
            failed = true
            null
        }
    }
    // A YouTube show's later episodes, a hundred at a time as the list nears its end (its page gives the first twenty)
    var longer by remember { mutableStateOf<PodcastFeed?>(null) }
    val shown = longer ?: feed
    val episodes = shown?.episodes.orEmpty()
    // The show as its page tells it: a card of Episodios nuevos knows its name alone (no maker, no artwork)
    val show = remember(podcast, feed) {
        podcast.copy(author = podcast.author.ifEmpty { feed?.author.orEmpty() }, cover = podcast.cover ?: feed?.cover)
    }
    val nearEnd by remember {
        derivedStateOf {
            val info = list.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - MORE_AHEAD
        }
    }
    LaunchedEffect(nearEnd, shown?.more) {
        val now = shown ?: return@LaunchedEffect
        if (!nearEnd || now.more == null) return@LaunchedEffect
        try {
            longer = Podcasts.more(context, show, now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.i("podcasts: no more episodes (${e.javaClass.simpleName})")
        }
    }
    val videos = LocalEpisodeVideo.current

    /** An episode from where it was left, Sonando ahora over the page; the one that plays already, as it is. */
    fun open(episode: Episode) {
        val now = MusicHub.episode
        if (now == null || now.podcast.id != podcast.id || now.episode.id != episode.id || MusicHub.episodeFailed) {
            MusicHub.playEpisode(context, show, episode)
        }
        onPlaying()
    }

    /** A YouTube episode's video, from where it was left (from where its sound is, where it plays now). */
    fun watch(episode: Episode) {
        videos(EpisodeVideoAsk.of(show, episode))
    }

    /** What Reproducir, Escuchar and Ver take: the one left halfway, else the newest not heard (YouTube's places too). */
    fun next(): Episode? = PodcastKept.next(podcast.id, episodes, PodcastStore.withTube(podcast.id, episodes))

    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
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
        // The artwork's light to the screen's foot under a flat veil of the page's ground (an album's page's)
        Ambient(show.cover, Modifier.fillMaxSize(), outside = show.outside)
        Box(Modifier.fillMaxSize().background(look.ground.copy(alpha = .78f)))
        Column(Modifier.offset(GUTTER.dp, 110.dp).width(PODCAST_COLUMN.dp)) {
            MusicCover(show.cover, PODCAST_COVER, Modifier.size(PODCAST_COVER.dp).clip(RoundedCornerShape(20.dp)),
                fallback = Icons.mic, outside = show.outside)
            Spacer(Modifier.height(26.dp))
            BasicText(stringResource(R.string.podcast_kind).uppercase(), style = styles.eyebrow, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            BasicText(podcast.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            BasicText(show.line(), style = styles.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // What it is, in its own words (its feed's), a few lines
            feed?.summary?.takeIf { it.isNotEmpty() }?.let { words ->
                Spacer(Modifier.height(12.dp))
                BasicText(words.replace('\n', ' '), style = styles.caption, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(26.dp))
            val toEpisodes = Modifier.focusProperties { if (episodes.isNotEmpty()) right = firstEpisode }
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // A YouTube show's: Escuchar (its sound, as Reproducir) and Ver (its video)
                PillButton(stringResource(if (podcast.onYouTube) R.string.podcast_listen else R.string.play), Icons.play,
                    onClick = { next()?.let(::open) },
                    modifier = Modifier.focusRequester(play).onFocusChanged { if (it.isFocused) atEdge = true })
                if (podcast.onYouTube) {
                    PillButton(stringResource(R.string.podcast_watch), Icons.tv, onClick = { next()?.let(::watch) },
                        modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false })
                }
                // Its follow: in Mi lista, and first in Música's row of pódcasts
                MyListHeart(show, modifier = Modifier.onFocusChanged { if (it.isFocused) atEdge = false }.then(toEpisodes))
            }
        }
        when {
            failed -> BasicText(stringResource(R.string.podcast_failed), style = styles.body,
                modifier = Modifier.offset(EPISODES_X.dp, 140.dp).width(EPISODES_W.dp))
            feed != null && episodes.isEmpty() -> BasicText(stringResource(R.string.podcast_empty), style = styles.body,
                modifier = Modifier.offset(EPISODES_X.dp, 140.dp).width(EPISODES_W.dp))
        }
        LoadingMark(feed == null && !failed, Modifier.offset(EPISODES_X.dp, 100.dp).size(EPISODES_W.dp, 600.dp))
        // Down at the last episode stays there
        LazyColumn(state = list, modifier = Modifier.offset(EPISODES_X.dp, 100.dp).width(EPISODES_W.dp).height(940.dp)
            .onFocusChanged { if (it.hasFocus) atEdge = false }
            .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } },
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(episodes, key = { index, episode -> "${episode.id}#$index" }) { index, episode ->
                EpisodeLine(podcast, episode,
                    if (index == list.firstVisibleItemIndex) Modifier.focusRequester(firstEpisode) else Modifier,
                    onClick = { open(episode) },
                    // OK held on a YouTube episode: its video
                    onLongClick = if (episode.video != null) ({ watch(episode) }) else null)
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

/**
 * An episode of a podcast's page: its name, its day and length, how far it was heard (a bar and what is left; Vesper's
 * place, else YouTube's) or Escuchado, and the start of its notes; lit with the focus as an album's songs are, the
 * accent's bars on the one that plays. OK held ([onLongClick]): a YouTube episode's video.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeLine(podcast: Podcast, episode: Episode, modifier: Modifier, onClick: () -> Unit,
                        onLongClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val playing = MusicHub.episode?.let { it.podcast.id == podcast.id && it.episode.id == episode.id } == true
    val heard = PodcastStore.shown(podcast.id, episode)
    Row(modifier
        .fillMaxWidth()
        .height(EPISODE_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = onLongClick, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.015f) * p
            scaleY = 1f + Motion.zoom(.015f) * p
        }
        .drawBehind {
            val p = lift.value
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(18.dp.toPx()))
        }
        .padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(look.text, look.ink, lift.value)
        val quiet = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)
        val mark = if (focused) look.ink else look.accent
        Column(Modifier.weight(1f)) {
            BasicText(episode.title, style = styles.settingsRow.copy(color = if (playing && !focused) look.accent else ink),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val facts = listOfNotNull(episodeDay(episode.published), episode.seconds?.let { minutesOf(it * 1000L) })
                if (facts.isNotEmpty()) {
                    BasicText(facts.joinToString(" · "), style = styles.caption.copy(color = quiet), maxLines = 1)
                }
                when {
                    heard?.heard == true -> {
                        Spacer(Modifier.width(16.dp))
                        Icon(Icons.check, mark, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        BasicText(stringResource(R.string.podcast_heard), style = styles.caption.copy(color = mark), maxLines = 1)
                    }
                    heard != null && heard.at > 0 && heard.length > 0 -> {
                        Spacer(Modifier.width(16.dp))
                        // How far it was heard, as Seguir viendo's cards tell it: the accent along a track
                        Box(Modifier.width(120.dp).height(6.dp).drawBehind {
                            val corner = CornerRadius(size.height / 2)
                            drawRoundRect(look.hair, cornerRadius = corner)
                            drawRoundRect(mark, size = Size(size.width * heard.fraction.coerceAtLeast(.04f), size.height), cornerRadius = corner)
                        })
                        Spacer(Modifier.width(10.dp))
                        BasicText(stringResource(R.string.podcast_left, minutesOf(heard.left)), style = styles.caption.copy(color = quiet),
                            maxLines = 1)
                    }
                }
            }
            if (episode.summary.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                BasicText(episode.summary.replace('\n', ' '), style = styles.caption.copy(color = quiet), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (playing) {
            Spacer(Modifier.width(16.dp))
            Icon(MusicIcons.playing, mark, size = 20.dp)
        }
    }
}

/** A length as the household says it: "53 min", "1 h 2 min" (at least a minute). */
private fun minutesOf(ms: Long): String = spokenMinutes(maxOf(1, (ms / 60_000.0).roundToInt()))

/** The line under an episode's name on a card and the hero: its show, its day and its length ("Xataka · Ayer · 1 h 13 min"). */
@Composable
internal fun episodeLine(item: PodcastEpisode): String {
    val day = episodeDay(item.episode.published)
    return listOfNotNull(item.podcast.title.takeIf { it.isNotEmpty() }, day, item.episode.seconds?.let { minutesOf(it * 1000L) })
        .joinToString(" · ")
}

/** When an episode came out, as its line says it: Hoy, Ayer, "5 dic", "5 dic 2025"; null for no date. */
@Composable
internal fun episodeDay(published: Long): String? {
    val months = stringArrayResource(R.array.months_short)
    val today = stringResource(R.string.podcast_today)
    val yesterday = stringResource(R.string.podcast_yesterday)
    val day = remember(published) { EpisodeDay.of(published, System.currentTimeMillis(), ZoneId.systemDefault()) }
    return when (day) {
        null -> null
        EpisodeDay.Today -> today
        EpisodeDay.Yesterday -> yesterday
        is EpisodeDay.Day -> {
            val month = months.getOrNull(day.month - 1).orEmpty()
            if (day.year == null) stringResource(R.string.podcast_day, day.day, month)
            else stringResource(R.string.podcast_day_year, day.day, month, day.year)
        }
    }
}

/**
 * Sonando ahora for a podcast's episode, dark in every mode as Sonando ahora is: its picture large on the podcast's own
 * light (a YouTube episode's its video's, 16:9), its name, the podcast and its day, the bar and its times, 15 s back,
 * Pausa, 30 s on, Ver vídeo (a YouTube episode's: the video from where the sound is, the sound going on from where the
 * video is left), Detener and the heart; at the right its notes. The media keys pause and play, and rewind and fast-forward (or previous and next) go 15 s back and 30 s on. Back
 * goes back; the episode goes on, its place kept.
 */
@Composable
internal fun PodcastSonando(onBack: () -> Unit, onOpen: (MusicView) -> Unit = {}) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val covered = LocalCovered.current
    val now = MusicHub.episode ?: return
    val podcast = now.podcast
    val episode = now.episode
    val playButton = remember { FocusRequester() }
    // Up from the bar: the podcast's name, which opens its page
    val linkFocus = remember { FocusRequester() }
    var linkThere by remember { mutableStateOf(false) }
    val open by rememberUpdatedState(onOpen)
    // Where the episode is, and where Left and Right on the bar have taken its knob
    val time = rememberMusicTime()
    val bar = remember { FocusRequester() }
    val videos = LocalEpisodeVideo.current
    LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        awaitFrame()
        runCatching { playButton.requestFocus() }
    }
    Box(Modifier
        .fillMaxSize()
        .background(Look.Player.night)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    onBack()
                    true
                }
                Key.MediaPlayPause -> { MusicHub.toggle(); true }
                Key.MediaRewind, Key.MediaSkipBackward, Key.MediaPrevious -> { MusicHub.seekBy(-SKIP_BACK_MS); true }
                Key.MediaFastForward, Key.MediaSkipForward, Key.MediaNext -> { MusicHub.seekBy(SKIP_ON_MS); true }
                else -> false
            }
        }) {
        // The podcast's own light: its artwork, small, blurred and drawn large, under the player's dim (Sonando ahora's)
        (podcast.cover ?: episode.cover)?.let { cover ->
            val request = remember(cover) { softLight(context, cover, outside = !podcast.onYouTube) }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .7f })
        }
        Box(Modifier.fillMaxSize().background(Look.Player.recapDim.last()))

        Column(Modifier.offset(GUTTER.dp, 120.dp).width(EPISODE_SIDE.dp)) {
            // A YouTube episode's picture is its video's, whole (16:9); a feed's episode's, its square artwork
            val wide = episode.video != null
            Box(Modifier.size(EPISODE_SIDE.dp, (if (wide) EPISODE_WIDE_H else EPISODE_SIDE).dp)) {
                if (wide) EpisodePicture(episode.cover ?: podcast.cover, EPISODE_SIDE,
                    Modifier.matchParentSize().clip(RoundedCornerShape(22.dp)))
                else MusicCover(episode.cover ?: podcast.cover, EPISODE_SIDE,
                    Modifier.size(EPISODE_SIDE.dp).clip(RoundedCornerShape(22.dp)), fallback = Icons.mic, outside = !podcast.onYouTube)
                // The episode's first bytes (a feed's host may be slow): the mark over its picture
                LoadingMark(MusicHub.loading && MusicHub.wantsPlay, Modifier.matchParentSize(), MarkSize.LARGE, Look.Dark.text,
                    halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(30.dp))
            BasicText(episode.title, style = styles.sheetTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            // The podcast's name opens its page (its other episodes), the episode going on; a failure says so instead
            if (MusicHub.episodeFailed) BasicText(stringResource(R.string.podcast_episode_failed),
                style = styles.meta.copy(fontFeatureSettings = null), maxLines = 2, overflow = TextOverflow.Ellipsis)
            else {
                val day = episodeDay(episode.published)
                val parts = remember(podcast, day) {
                    listOfNotNull(LinePart(podcast.title) { open(MusicView.PodcastOpen(podcast)) }, day?.let { LinePart(it) })
                }
                LinkLine(parts, styles.meta.copy(fontFeatureSettings = null), EPISODE_SIDE - 1, linkFocus,
                    onFirst = { linkThere = it })
            }
            Spacer(Modifier.height(26.dp))
            // The bar, as Sonando ahora's (Look.Player's track, the accent heard): Left and Right on it go 10 s back and on,
            // Up to the podcast's name, Down to Pausa
            MusicBar(time, bar, up = linkFocus.takeIf { linkThere }, down = playButton)
            Spacer(Modifier.height(10.dp))
            MusicTimes(time)
            Spacer(Modifier.height(24.dp))
            // On while it plays or its first bytes come; Reproducir once paused, ended or failed
            val on = !MusicHub.episodeFailed && (MusicHub.playing || (MusicHub.loading && MusicHub.wantsPlay))
            // The round buttons spread under the bar from end to end, as Sonando ahora's: 15 s back, Pausa (one round button
            // for Pausa and Reproducir, so nothing moves as it pauses), 30 s on, Detener and Mi lista's heart (the podcast's
            // follow, as its page's heart). Up from any of them goes to the bar.
            val toBar = Modifier.focusProperties { up = bar }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SkipButton(15, forward = false, onClick = { MusicHub.seekBy(-SKIP_BACK_MS) },
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel }.then(toBar))
                PillButton(stringResource(if (on) R.string.music_pause else R.string.music_play), if (on) Icons.pause else Icons.play,
                    onClick = { MusicHub.toggle() }, round = true, modifier = Modifier.focusRequester(playButton).then(toBar))
                SkipButton(30, forward = true, onClick = { MusicHub.seekBy(SKIP_ON_MS) }, modifier = toBar)
                // A YouTube episode's video, from where its sound is (which goes on from where the video is left)
                if (episode.video != null) {
                    PillButton(stringResource(R.string.podcast_watch_video), Icons.tv,
                        onClick = { videos(EpisodeVideoAsk.of(podcast, episode)) }, round = true, modifier = toBar)
                }
                PillButton(stringResource(R.string.music_stop), MusicIcons.signOut, onClick = {
                    MusicHub.stop()
                    onBack()
                }, round = true, modifier = toBar)
                MyListHeart(podcast, modifier = toBar)
            }
        }

        // At the right: the episode's notes, as its feed gives them (nothing scrolls by itself: a long one ends in an ellipsis)
        Row(Modifier.offset(NOTES_X.dp, 120.dp).height(52.dp).drawBehind { glass(look, size.height / 2) }.padding(4.dp)) {
            Box(Modifier.height(44.dp).drawBehind { drawRoundRect(look.on, cornerRadius = CornerRadius(size.height / 2)) }
                .padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                BasicText(stringResource(R.string.podcast_notes), style = styles.pill, maxLines = 1)
            }
        }
        BasicText(episode.summary.ifEmpty { stringResource(R.string.podcast_no_notes) },
            style = styles.body.copy(color = if (episode.summary.isEmpty()) look.meta else look.text), maxLines = NOTES_LINES,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(NOTES_X.dp, 210.dp).width(NOTES_W.dp))
        // What plays is this screen: the capsule holds the clock alone
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = GUTTER.dp), music = false)
    }
}

/** The notes' lines, from 210 to the safe area's foot at the body's 34 px. */
private const val NOTES_LINES = 23

/**
 * A round button of Sonando ahora (PillButton's glass, lift and ink) that goes [seconds] back or on: its arc with the
 * seconds inside, drawn over the pill and lit and grown with it.
 */
@Composable
private fun SkipButton(seconds: Int, forward: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(contentAlignment = Alignment.Center) {
        PillButton(stringResource(if (forward) R.string.podcast_forward else R.string.podcast_back), null, onClick = onClick,
            modifier = modifier.onFocusChanged { focused = it.isFocused }, round = true)
        val color = lerp(look.text, look.ink, lift.value)
        Box(Modifier.size(64.dp).graphicsLayer {
            val scale = 1f + .06f * lift.value
            scaleX = scale
            scaleY = scale
        }, contentAlignment = Alignment.Center) {
            Icon(if (forward) MusicIcons.skipForward else MusicIcons.skipBack, color, size = 40.dp)
            BasicText(seconds.toString(), style = styles.button.copy(color = color, fontSize = styles.button.fontSize * 14f / 24f),
                maxLines = 1, modifier = Modifier.offset(y = 1.dp))
        }
    }
}
