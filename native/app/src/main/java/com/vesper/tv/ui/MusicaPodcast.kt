package com.vesper.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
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
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.RoundAction
import com.vesper.tv.ui.look.RowHeading
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.Type
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.homeShade
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.pressed
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.math.roundToInt
import com.vesper.tv.ui.look.PlayingBars
import com.vesper.tv.ui.look.EmptyState
import com.vesper.tv.ui.look.bumps

/** An episode's line on a podcast's page: its name at 24, its day, length and place at 20, the start of its notes. */
private const val EPISODE_H = 116
/** A YouTube show's next episodes are asked this many from the list's end. */
private const val MORE_AHEAD = 8
private const val SKIP_BACK_MS = 15_000L
private const val SKIP_ON_MS = 30_000L
/** An episode's notes on Sonando ahora's panel: as many lines as its height holds, the last ending in an ellipsis. */
private const val NOTES_LINES = 21

/**
 * A podcast's page, an album's: its artwork's light, its artwork, name, who makes it and what it is at the left with
 * Reproducir (the episode left halfway, else the newest not heard) and Mi lista's heart (its follow) under them; its
 * episodes at the right on a glass panel, newest first, each with its day, its length and how far it was heard (Escuchado
 * once heard to its last minute). OK on one plays it from where it was left and opens Sonando ahora. What it keeps
 * (followed, heard) stays on the device (PodcastStore). A YouTube show's has Escuchar and Ver (its video) for Reproducir,
 * counts YouTube's own places where Vesper keeps none, brings its later episodes as the list nears its end, and OK held
 * on an episode watches it. Back from the episodes goes to Reproducir, the list back at its top; from there, out.
 */
@Composable
internal fun PodcastView(podcast: Podcast, onPlaying: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val covered = LocalCovered.current
    val play = remember { FocusRequester() }
    // Right from the buttons: the first episode in view, not the one level with them
    val firstEpisode = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The focus in the episodes: Back brings it to Reproducir first
    var inList by remember { mutableStateOf(false) }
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
    // Vesper Home's shade in the page's first frame (baked once, Inicio's)
    val shade = remember(look) { homeShade(look) }

    /** Back from the episodes: the list back at its top, the focus on Reproducir. */
    fun toStart(): Boolean {
        scope.launch { if (Motion.less) list.scrollToItem(0) else list.animateScrollToItem(0) }
        return runCatching { play.requestFocus() }.getOrDefault(false)
    }
    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                backOnRows(atStart = !inList, toStart = ::toStart, out = onBack)
                true
            } else false
        }) {
        // The artwork's light full screen under Vesper Home's shade (an album's page's)
        MusicLight(show.cover, outside = show.outside)
        ScreenLayer(shade)
        Column(Modifier.offset(GUTTER.dp, MUSIC_PAGE_TOP.dp).width(MUSIC_PAGE_COLUMN.dp)) {
            MusicCover(show.cover, 544, Modifier.size(MUSIC_PAGE_COVER.dp).clip(RoundedCornerShape(20.dp)), fallback = Icons.mic,
                outside = show.outside)
            Spacer(Modifier.height(28.dp))
            PageWords(stringResource(R.string.podcast_kind), podcast.title, show.line())
            // What it is, in its own words (its feed's), two lines
            feed?.summary?.takeIf { it.isNotEmpty() }?.let { words ->
                Spacer(Modifier.height(12.dp))
                BasicText(words.replace('\n', ' '), style = SUMMARY, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(30.dp))
            val toEpisodes = Modifier.focusProperties { if (episodes.isNotEmpty()) right = firstEpisode }
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                // A YouTube show's: Escuchar (its sound, as Reproducir) and Ver (its video)
                ActionPill(stringResource(if (podcast.onYouTube) R.string.podcast_listen else R.string.play), Icons.play,
                    onClick = { next()?.let(::open) }, primary = true, modifier = Modifier.focusRequester(play))
                if (podcast.onYouTube) {
                    ActionPill(stringResource(R.string.podcast_watch), Icons.tv, onClick = { next()?.let(::watch) })
                }
                // Its follow: in Mi lista, and first in Música's row of pódcasts
                MyListHeart(show, modifier = toEpisodes)
            }
        }
        PagePanel({
            RowHeading(stringResource(R.string.podcast_episodes_row),
                note = episodes.size.takeIf { it > 0 && shown?.more == null }?.toString())
        }) {
            when {
                failed -> EmptyState(stringResource(R.string.podcast_failed_title), onGlass = false, line = stringResource(R.string.try_again),
                    icon = Icons.mic)
                feed != null && episodes.isEmpty() -> EmptyState(stringResource(R.string.podcast_empty_title), onGlass = false,
                    line = stringResource(R.string.podcast_empty), icon = Icons.mic)
            }
            LoadingMark(feed == null && !failed, Modifier.fillMaxSize())
            // Down at the last episode stays there
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberMusicListSpec(120.dp)) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().panelFade(list)
                    .onFocusChanged { inList = it.hasFocus }
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } },
                    contentPadding = PaddingValues(horizontal = MUSIC_LIST_PAD.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(episodes, key = { index, episode -> "${episode.id}#$index" }) { index, episode ->
                        EpisodeLine(podcast, episode,
                            if (index == list.firstVisibleItemIndex) Modifier.focusRequester(firstEpisode) else Modifier,
                            onClick = { open(episode) },
                            // OK held on a YouTube episode: its video
                            onLongClick = if (episode.video != null) ({ watch(episode) }) else null)
                    }
                }
            }
        }
        Clock(Modifier.padding(start = Cinema.EDGE.dp, top = Home.BAR_TOP.dp))
    }
}

/**
 * An episode of a podcast's page: its name at 24, its day and length, how far it was heard (a bar and what is left;
 * Vesper's place, else YouTube's) or Escuchado, and the start of its notes at 20; focused, Ajustes' rows' light surface and
 * ring, 2.5 % larger (look.md: rows); the accent's bars and its name in the accent on the one that plays. OK held
 * ([onLongClick]): a YouTube episode's video.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeLine(podcast: Podcast, episode: Episode, modifier: Modifier, onClick: () -> Unit,
                        onLongClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    val playing = MusicHub.episode?.let { it.podcast.id == podcast.id && it.episode.id == episode.id } == true
    val heard = PodcastStore.shown(podcast.id, episode)
    Row(modifier
        .fillMaxWidth()
        .height(EPISODE_H.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = onLongClick, onClick = onClick)
        .graphicsLayer {
            val s = 1f + Motion.zoom(LINE_ZOOM) * p.value
            scaleX = s
            scaleY = s
        }
        .drawBehind { cinemaSurface(18.dp.toPx(), p.value) }
        .padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        val quiet = manrope(20, 500, look.meta, line = 28)
        Column(Modifier.weight(1f)) {
            BasicText(episode.title, style = manrope(24, 600, if (playing) look.accent else Cinema.text, line = 32), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val facts = listOfNotNull(episodeDay(episode.published), episode.seconds?.let { minutesOf(it * 1000L) })
                if (facts.isNotEmpty()) BasicText(facts.joinToString(" · "), style = quiet, maxLines = 1)
                when {
                    heard?.heard == true -> {
                        Spacer(Modifier.width(18.dp))
                        Icon(Icons.check, look.accent, size = 20.dp)
                        Spacer(Modifier.width(6.dp))
                        BasicText(stringResource(R.string.podcast_heard), style = manrope(20, 600, look.accent, line = 28), maxLines = 1)
                    }
                    heard != null && heard.at > 0 && heard.length > 0 -> {
                        Spacer(Modifier.width(18.dp))
                        // How far it was heard, as Seguir viendo's cards tell it: the accent along a track
                        Box(Modifier.width(120.dp).height(6.dp).drawBehind {
                            val corner = CornerRadius(size.height / 2)
                            drawRoundRect(Look.Dark.track, cornerRadius = corner)
                            drawRoundRect(look.accent, size = Size(size.width * heard.fraction.coerceAtLeast(.04f), size.height),
                                cornerRadius = corner)
                        })
                        Spacer(Modifier.width(12.dp))
                        BasicText(stringResource(R.string.podcast_left, minutesOf(heard.left)), style = quiet, maxLines = 1)
                    }
                }
            }
            if (episode.summary.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                BasicText(episode.summary.replace('\n', ' '), style = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (playing) {
            Spacer(Modifier.width(16.dp))
            PlayingBars(24.dp, look.accent, moving = MusicHub.playing)
        }
    }
}

/** A podcast's own words on its page, under its line: a plot's, over the light's shadow. */
private val SUMMARY = Type.plot.copy(shadow = Cinema.shadow)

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
 * Sonando ahora for a podcast's episode, as a song's ([SonandoCanvas]): its picture on the podcast's own light (a YouTube
 * episode's its video's, 16:9, in a wider column), its name, the podcast (a link to its page) and its day, the bar and
 * its times, 15 s back, Pausa, 30 s on, Ver vídeo (a YouTube episode's: the video from where the sound is, the sound going
 * on from where the video is left), Detener and the heart; at the right its notes on a glass panel. The media keys pause
 * and play, and rewind and fast-forward (or previous and next) go 15 s back and 30 s on. Back goes back; the episode goes
 * on, its place kept.
 */
@Composable
internal fun PodcastSonando(onBack: () -> Unit, onOpen: (MusicView) -> Unit = {}) {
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
    // A YouTube episode's picture is its video's, whole (16:9), its column wider for its six round buttons; a feed's
    // episode's, its square artwork, as a song's cover
    val wide = episode.video != null
    val side = if (wide) SONANDO_WIDE else SONANDO_SIDE
    SonandoCanvas(podcast.cover ?: episode.cover, outside = !podcast.onYouTube, keys = { event ->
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
        Column(Modifier.offset(GUTTER.dp, MUSIC_PAGE_TOP.dp).width(side.dp)) {
            Box(Modifier.size(side.dp, (if (wide) side * 9 / 16 else side).dp)) {
                if (wide) EpisodePicture(episode.cover ?: podcast.cover, side, Modifier.matchParentSize().clip(RoundedCornerShape(22.dp)))
                else MusicCover(episode.cover ?: podcast.cover, 544, Modifier.matchParentSize().clip(RoundedCornerShape(22.dp)),
                    fallback = Icons.mic, outside = !podcast.onYouTube)
                // The episode's first bytes (a feed's host may be slow): the mark over its picture
                LoadingMark(MusicHub.loading && MusicHub.wantsPlay, Modifier.matchParentSize(), MarkSize.LARGE, Cinema.text,
                    halo = Look.Player.knobShadow)
            }
            Spacer(Modifier.height(28.dp))
            SonandoTitle(episode.title)
            Spacer(Modifier.height(8.dp))
            // The podcast's name opens its page (its other episodes), the episode going on; a failure says so instead
            if (MusicHub.episodeFailed) BasicText(stringResource(R.string.podcast_episode_failed), style = SONANDO_LINE, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            else {
                val day = episodeDay(episode.published)
                val parts = remember(podcast, day) {
                    listOfNotNull(LinePart(podcast.title) { open(MusicView.PodcastOpen(podcast)) }, day?.let { LinePart(it) })
                }
                LinkLine(parts, SONANDO_LINE, side - 1, linkFocus, onFirst = { linkThere = it })
            }
            Spacer(Modifier.height(24.dp))
            // The bar, as a song's: Left and Right on it go 10 s back and on, Up to the podcast's name, Down to Pausa
            MusicBar(time, bar, up = linkFocus.takeIf { linkThere }, down = playButton)
            Spacer(Modifier.height(10.dp))
            MusicTimes(time)
            Spacer(Modifier.height(22.dp))
            // On while it plays or its first bytes come; Reproducir once paused, ended or failed
            val on = !MusicHub.episodeFailed && (MusicHub.playing || (MusicHub.loading && MusicHub.wantsPlay))
            // The round buttons spread under the bar from end to end, as a song's: 15 s back, Pausa (one round button for
            // Pausa and Reproducir, so nothing moves as it pauses), 30 s on, Ver vídeo, Detener and Mi lista's heart (the
            // podcast's follow, as its page's heart). Up from any of them goes to the bar.
            val toBar = Modifier.focusProperties { up = bar }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SkipRound(15, forward = false, onClick = { MusicHub.seekBy(-SKIP_BACK_MS) },
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel }.then(toBar))
                RoundAction(stringResource(if (on) R.string.music_pause else R.string.music_play), if (on) Icons.pause else Icons.play,
                    onClick = { MusicHub.toggle() }, modifier = Modifier.focusRequester(playButton).then(toBar))
                SkipRound(30, forward = true, onClick = { MusicHub.seekBy(SKIP_ON_MS) }, modifier = toBar)
                // A YouTube episode's video, from where its sound is (which goes on from where the video is left)
                if (episode.video != null) {
                    RoundAction(stringResource(R.string.podcast_watch_video), Icons.tv,
                        onClick = { videos(EpisodeVideoAsk.of(podcast, episode)) }, modifier = toBar)
                }
                RoundAction(stringResource(R.string.music_stop), MusicIcons.stop, onClick = {
                    MusicHub.stop()
                    onBack()
                }, modifier = toBar)
                MyListHeart(podcast, modifier = toBar)
            }
        }
        // At the right: the episode's notes, as its feed gives them (nothing scrolls by itself: a long one ends in an ellipsis);
        // none, a sentence
        PagePanel({ RowHeading(stringResource(R.string.podcast_notes)) }, x = GUTTER + side + SONANDO_PANEL_GAP, hug = true) {
            if (episode.summary.isEmpty()) EmptyState(stringResource(R.string.podcast_no_notes), icon = Icons.mic, onGlass = false)
            else BasicText(episode.summary, style = Type.plot, maxLines = NOTES_LINES, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp))
        }
    }
}

/**
 * A round button of Sonando ahora that goes [seconds] back or on: a round action's glass and focus (6 % larger, the focus
 * glass and ring, its name under it while focused), its arc with the seconds inside.
 */
@Composable
private fun SkipRound(seconds: Int, forward: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (forward) R.string.podcast_forward else R.string.podcast_back)
    var focused by remember { mutableStateOf(false) }
    val p = cinemaFocus(focused)
    Box(modifier
        .semantics { contentDescription = label }
        .pressed(onClick, null) { focused = it }) {
        Box(Modifier
            .graphicsLayer {
                val s = 1f + Motion.zoom(Cinema.ZOOM) * p.value
                scaleX = s
                scaleY = s
            }
            .size(MUSIC_ROUND.dp)
            .drawBehind {
                val r = size.height / 2
                rimmed(Color(0x16FFFFFF), r, Color(0x44FFFFFF), 1.8.dp.toPx(), 1f - p.value)
                cinemaGlass(r, p.value)
            }, contentAlignment = Alignment.Center) {
            val ink = lerp(Look.Dark.body, Look.Dark.text, p.value)
            Icon(if (forward) MusicIcons.skipForward else MusicIcons.skipBack, ink, size = 46.dp)
            BasicText(seconds.toString(), style = manrope(20, 800, ink), maxLines = 1, modifier = Modifier.offset(y = 2.dp))
        }
        // Its name under it while it has the focus, taking no room (a round action's); 15 s back, first in its row, has its
        // name from its own left edge, so the words keep to the page's margin
        BasicText(label, Modifier
            .align(Alignment.TopCenter)
            .layout { measurable, _ ->
                val note = measurable.measure(Constraints(maxWidth = 420.dp.roundToPx()))
                val x = if (forward) -note.width / 2 else -(MUSIC_ROUND / 2).dp.roundToPx()
                layout(0, 0) { note.placeRelative(x, (MUSIC_ROUND + 12).dp.roundToPx()) }
            }
            .graphicsLayer { alpha = p.value },
            style = SKIP_NAME, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round button's name under it while focused (a round action's), in the text's tone over the light's shadow. */
private val SKIP_NAME = manrope(20, 600, Look.Dark.text).copy(shadow = Cinema.shadow)
