package com.vesper.tv.player

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.Moment
import com.vesper.tv.ai.NoText
import com.vesper.tv.ai.SceneState
import com.vesper.tv.ai.Scenes
import com.vesper.tv.ai.XrayState
import com.vesper.tv.anime.Filler
import com.vesper.tv.anime.FillerKeeper
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Roles
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Season
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.jellyfin.spokenRating
import com.vesper.tv.ui.Marked
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.rememberKeepRoom
import com.vesper.tv.ui.seenMark
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import com.vesper.tv.ui.look.bumps

/** Which side panel is open over the video: Info leaves it playing, the others pause it (What pauses plays again). */
internal enum class PanelKind(val pauses: Boolean) {
    TRACKS(true), EPISODES(true), CHAPTERS(true), INFO(false), CAST(false), MISSED(true), XRAY(true), SCENES(true), CATCH_UP(true)
}

/** The paused video's pills (QuienEsEste): which of ¿Quién es este? and Buscar una escena it offers. */
internal class PausedPills(val xray: Boolean, val scenes: Boolean)

/**
 * A side panel's list begins this far from its sheet's top and ends this far over its foot (Vesper Home's settings pane:
 * its header's top, its list's foot).
 */
internal const val PANEL_TOP = 34
internal const val PANEL_BOTTOM = 28
/**
 * What a focused row keeps from the sheet's edges as its list scrolls: its growth and ring are never cut, nor faded where
 * the list fades into the card ([FADE_EDGE]).
 */
private const val PANEL_ROOM = FADE_EDGE + 6
/** Room over a list under a heading of its own (Episodios' seasons and episodes), for its first row's growth. */
private const val LIST_TOP = 8

/**
 * A card's list, the card as tall as it up to its most ([VideoSheet.MAX_H]), its first line [PANEL_TOP] from the card's
 * top and its last [PANEL_BOTTOM] over its foot: a longer one scrolls under the focus, which keeps [PANEL_ROOM] from the
 * card's edges (the user, 8 December 2026: a focused row, grown, was cut where the list ended), the rows fading into the
 * card where more of them lies past its edge ([fadedEdges]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PanelColumn(content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(PANEL_ROOM.dp, scroll = scroll)) {
        Column(Modifier.fillMaxWidth().fadedEdges(scroll).verticalScroll(scroll).padding(top = PANEL_TOP.dp, bottom = PANEL_BOTTOM.dp),
            content = content)
    }
}

/**
 * A panel over the video, Vesper Home's settings drawer made a floating card (look.md §7): the video dimmed evenly
 * ([PANEL_DIM]), what plays top left and, for a panel that paused it, that it waits; the panel on a card of glass at the
 * right, in the screen's middle ([GlassSheet]: over the video its tint), as tall as its list up to its most
 * ([PanelColumn]). Left and Right go nowhere from inside it.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.SidePanel(playback: Playback, paused: Boolean, head: (@Composable () -> Unit)? = null,
                                                clear: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    // Sincronización lifts the dim and what plays top left (200 ms), so the picture shows as it is
    val shade by animateFloatAsState(if (clear) 0f else 1f, tween(200), label = "dim")
    Box(Modifier.fillMaxSize().drawBehind { if (shade > .01f) drawRect(PANEL_DIM, alpha = shade) }) {
        if (head != null) head() else playback.nowPlaying?.let { now ->
            Column(Modifier.offset(EDGE.dp, 72.dp).width(PLAYING_W.dp).graphicsLayer { alpha = shade }) {
                BasicText(playingLine(now), style = PlayerStyles.playing.copy(shadow = Cinema.shadow), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                if (paused) {
                    BasicText(stringResource(R.string.player_panel_paused), style = PlayerStyles.playingNote.copy(shadow = Cinema.shadow),
                        modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        // The card grows in from 94 % as the dim fades in, and back a little as it all fades out (look.md §9: a sheet
        // opening); with Menos animaciones it only fades
        val from = if (Motion.less) 1f else SHEET_FROM
        Box(Modifier.align(Alignment.CenterEnd).padding(end = VideoSheet.MARGIN.dp)
            .animateEnterExit(enter = scaleIn(tween(PANEL_MS, easing = SOFT), initialScale = from),
                exit = scaleOut(tween(FADE_MS), targetScale = if (Motion.less) 1f else SHEET_TO))) {
            GlassSheet(Modifier.focusProperties {
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            }, content = content)
        }
    }
}

/** What plays, as a panel's top left says it: "The Last of Us · T1 · E2", a film's name alone. */
@Composable
internal fun playingLine(now: NowPlaying): String {
    val numbers = if (now.title.kind == Kind.EPISODE && now.title.season != null && now.title.episode != null) {
        stringResource(R.string.season_episode, now.title.season, now.title.episode)
    } else null
    return listOfNotNull(now.title.name, numbers).joinToString(" · ")
}

/**
 * Episodios (docs/redesign: ReproductorEpisodios): the season's episodes beside the paused video, the one
 * playing near the top and the next one focused; the season's pill lists the seasons in their place, Back
 * going back to the episodes. A pick plays in this same player; the one playing goes back to it.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.EpisodesPanel(controls: Controls, playback: Playback, onPick: (Episode) -> Unit) {
    val now = playback.nowPlaying ?: return
    var seasons by remember { mutableStateOf<List<Season>>(emptyList()) }
    var season by remember { mutableStateOf(now.seasonId) }
    var episodes by remember { mutableStateOf<List<Episode>?>(null) }
    var picking by remember { mutableStateOf(false) }
    // The season's pill holds the focus while the list under it changes
    val pill = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        seasons = runCatching { playback.seasons() }.getOrDefault(emptyList())
        if (season == null) season = seasons.firstOrNull()?.id
    }
    LaunchedEffect(season) {
        val id = season ?: return@LaunchedEffect
        episodes = null
        episodes = runCatching { playback.episodes(id) }.getOrDefault(emptyList())
    }
    // Back while the seasons show goes back to the episodes, not out of the panel
    DisposableEffect(Unit) {
        val back = {
            if (picking) {
                runCatching { pill.requestFocus() }
                picking = false
                true
            } else false
        }
        controls.panelBack = back
        // Only its own: a panel opened while this one fades out has set its Back already
        onDispose { if (controls.panelBack === back) controls.panelBack = null }
    }
    SidePanel(playback, paused = true) {
        Column(Modifier.fillMaxWidth().padding(top = PANEL_TOP.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText(stringResource(R.string.player_buttons_episodes), style = PlayerStyles.panelTitle,
                    modifier = Modifier.padding(start = VideoSheet.INSET.dp))
                val shown = seasons.firstOrNull { it.id == season }
                if (seasons.size > 1 && shown != null) {
                    GlassButton(seasonName(shown), Icons.chevronDown, onClick = { picking = !picking },
                        Modifier.focusRequester(pill).focusProperties { up = FocusRequester.Cancel }, onGlass = true, iconAfter = true)
                }
            }
            val hasPill = seasons.size > 1
            if (picking) SeasonList(seasons, season, pill, onPick = {
                runCatching { pill.requestFocus() }
                season = it
                picking = false
            }) else {
                val list = episodes
                if (list != null) key(season) { EpisodeList(list, controls, playback, now.title.id, if (hasPill) pill else null, onPick) }
            }
        }
    }
}

/** The seasons in the panel's place, each with its episodes and how many are watched; OK shows its episodes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeasonList(seasons: List<Season>, shown: java.util.UUID?, pill: FocusRequester, onPick: (java.util.UUID) -> Unit) {
    val focus = remember { FocusRequester() }
    val start = seasons.indexOfFirst { it.id == shown }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (start - 2).coerceAtLeast(0))
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(PANEL_ROOM.dp, list = state)) {
        LazyColumn(Modifier.fillMaxWidth().fadedEdges(state), state = state,
            contentPadding = PaddingValues(top = LIST_TOP.dp, bottom = PANEL_BOTTOM.dp)) {
            itemsIndexed(seasons, key = { _, it -> it.id }) { index, item ->
                val note = pluralStringResource(R.plurals.episodes, item.episodes, item.episodes) +
                    if (item.watched > 0) " · " + pluralStringResource(R.plurals.watched, item.watched, item.watched) else ""
                PanelRow(seasonName(item), note, item.id == shown, onClick = { onPick(item.id) },
                    modifier = (if (index == start) Modifier.focusRequester(focus) else Modifier)
                        .then(if (index == 0) Modifier.focusProperties { up = pill } else Modifier)
                        .then(if (index == seasons.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier))
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focus.requestFocus() }
    }
}

/** The season's episodes: the one playing second from the top, the focus on the next one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeList(list: List<Episode>, controls: Controls, playback: Playback, playing: java.util.UUID, pill: FocusRequester?,
                        onPick: (Episode) -> Unit) {
    val playingIndex = list.indexOfFirst { it.id == playing }
    val nextIndex = list.indexOfFirst { it.id == playback.next?.id }
    // The anime's filler and recap marks, as the daily work made them (anime/FillerKeeper): no request
    val context = LocalContext.current
    val series = playback.nowPlaying?.seriesId
    val marks by androidx.compose.runtime.produceState<Filler.SeriesMarks?>(null, series) {
        value = series?.let { id ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { FillerKeeper.marks(context, id) }
        }
    }
    val fillerWord = stringResource(R.string.filler_tag)
    val recapWord = stringResource(R.string.recap_tag)
    val target = nextIndex.takeIf { it >= 0 } ?: playingIndex.takeIf { it >= 0 } ?: 0
    val top = (if (playingIndex >= 0) playingIndex else target) - 1
    val state = rememberLazyListState(initialFirstVisibleItemIndex = top.coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    // Up from the first one goes to the season's pill, or nowhere (the resting place is up there too)
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(PANEL_ROOM.dp, list = state)) {
        LazyColumn(Modifier.fillMaxWidth().fadedEdges(state), state = state,
            contentPadding = PaddingValues(top = LIST_TOP.dp, bottom = PANEL_BOTTOM.dp)) {
            itemsIndexed(list, key = { _, it -> it.id }) { index, episode ->
                val isPlaying = episode.id == playing
                val tag = when (marks?.marks?.get(episode.id)) {
                    Filler.Mark.FILLER -> fillerWord
                    Filler.Mark.RECAP -> recapWord
                    null -> null
                }
                PanelEpisode(episode, isPlaying, controls, tag, onClick = { onPick(episode) },
                    modifier = (if (index == target) Modifier.focusRequester(focus) else Modifier)
                        .then(if (index == 0) Modifier.focusProperties { up = pill ?: FocusRequester.Cancel } else Modifier)
                        .then(if (index == list.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier))
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focus.requestFocus() }
    }
}

@Composable
private fun seasonName(season: Season): String = when (season.number) {
    0 -> stringResource(R.string.season_specials)
    null -> season.name
    else -> stringResource(R.string.season_number, season.number)
}

/**
 * An episode in the panel (docs/redesign: .erow): its still with its bar while begun and its tick once
 * watched, "5 · Resistir y sobrevivir" and how long, or, for the one playing, the accent's bars and what
 * is left of it; focused, Vesper Home's light fill in its ring and 2.5 % larger, as every row of a panel ([panelFocus]),
 * its words staying light.
 */
@Composable
private fun PanelEpisode(episode: Episode, playing: Boolean, controls: Controls, tag: String?, onClick: () -> Unit,
                         modifier: Modifier) {
    val look = LocalLook.current
    val context = LocalPlatformContext.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    // The one playing shows where playback is, not where the server last heard; the others their tick and bar as the series'
    // page draws them, a mark set on this device first ([Marked]: it cleared the resume point)
    val marked = if (playing) null else Marked.played(episode.id)
    val played = marked ?: episode.played
    val progress = if (playing && controls.duration > 0) (controls.position.toFloat() / controls.duration).coerceIn(0f, 1f)
    else episode.progress.takeIf { marked == null }
    val remaining = if (playing && controls.duration > 0) {
        ((controls.duration - controls.position) / 60_000.0).roundToInt().coerceAtLeast(1)
    } else episode.remainingMinutes?.takeIf { marked == null }
    Row(modifier
        .fillMaxWidth()
        .height(110.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.size(168.dp, 94.dp).clip(RoundedCornerShape(11.dp)).background(Look.Dark.chip)) {
            val request = remember(episode.still) {
                episode.still?.let { ImageRequest.Builder(context).data(it).size(Server.LANDSCAPE_W, Server.LANDSCAPE_H).build() }
            }
            if (request != null) {
                AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.fillMaxSize().drawBehind {
                if (played && progress == null) seenMark(Offset(8.dp.toPx(), 8.dp.toPx()), 26.dp)
                if (progress != null) {
                    val bar = 4.dp.toPx()
                    drawRect(Look.Dark.track, topLeft = Offset(0f, size.height - bar), size = Size(size.width, bar))
                    drawRect(look.accentOnArt, topLeft = Offset(0f, size.height - bar), size = Size(size.width * progress, bar))
                }
            })
        }
        Column(Modifier.weight(1f)) {
            val name = listOfNotNull(episode.number?.toString(), episode.name.takeIf { it.isNotEmpty() }).joinToString(" · ")
            BasicText(name, style = PlayerStyles.episodeRow, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val left = remaining?.let { stringResource(R.string.left, spokenMinutes(it)) }
            val note = when {
                playing -> listOfNotNull(stringResource(R.string.player_playing), left)
                played && progress == null -> listOfNotNull(episode.minutes?.let { spokenMinutes(it) },
                    stringResource(R.string.player_watched))
                else -> listOfNotNull(episode.minutes?.let { spokenMinutes(it) }, left)
            }.joinToString(" · ")
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (playing) Equalizer(look.accentOnArt)
                BasicText(note, style = PlayerStyles.episodeNote.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                // RELLENO or RESUMEN at the meta line's right, in the age badge's quiet look
                if (tag != null) {
                    val ring = Look.Player.badgeRing
                    Box(Modifier.height(32.dp).drawBehind {
                        val line = 1.5.dp.toPx()
                        drawRoundRect(ring, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                            cornerRadius = CornerRadius(7.dp.toPx() - line / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(line))
                    }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        BasicText(tag, style = PlayerStyles.badge, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The one playing (docs/redesign: .eq): three bars of the accent, still. */
@Composable
private fun Equalizer(color: Color) {
    Box(Modifier.size(18.dp, 16.dp).drawBehind {
        val unit = 1.dp.toPx()
        listOf(9f, 16f, 12f).forEachIndexed { index, height ->
            drawRoundRect(color, topLeft = Offset(index * 7f * unit, (16f - height) * unit), size = Size(4f * unit, height * unit),
                cornerRadius = CornerRadius(2f * unit))
        }
    })
}

/**
 * Capítulos (the household, 9 December 2026: the chapters marked on the bar could not be reached): the file's chapters
 * beside the paused video, as Episodios its episodes, each with its own name or «Capítulo 4» ([Chapters.ownName]) and
 * where it starts; the one playing ticked, its name a little bolder, focused second from the top as the panel opens. With
 * pictures from Jellyfin ([Chapter.picture]) each row shows its own, as Episodios' stills, a row without one its plate;
 * with none (the friend's server makes none), the rows of Audio y subtítulos, the starts in a column where those show a
 * value. OK goes to the chapter's start ([onPick]: the row, of how many).
 */
@OptIn(ExperimentalAnimationApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun AnimatedVisibilityScope.ChaptersPanel(controls: Controls, playback: Playback, onPick: (Chapters.Row, Int) -> Unit) {
    val now = playback.nowPlaying ?: return
    val rows = remember(now.chapters, controls.duration) { Chapters.rows(now.chapters, controls.duration) }
    // Where playback waits as the panel opens (it pauses the video): the knob's place while steps were adding up
    val playing = remember(rows) { Chapters.current(rows, controls.target ?: controls.position) }
    val pictures = rows.any { it.picture != null }
    val start = playing.coerceAtLeast(0)
    val focus = remember { FocusRequester() }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (start - 1).coerceAtLeast(0))
    SidePanel(playback, paused = true) {
        Column(Modifier.fillMaxWidth().padding(top = PANEL_TOP.dp)) {
            BasicText(stringResource(R.string.player_chapters), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 18.dp))
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(PANEL_ROOM.dp, list = state)) {
                LazyColumn(Modifier.fillMaxWidth().fadedEdges(state), state = state,
                    contentPadding = PaddingValues(top = LIST_TOP.dp, bottom = PANEL_BOTTOM.dp)) {
                    itemsIndexed(rows, key = { _, row -> row.number }) { index, row ->
                        val name = row.name ?: stringResource(R.string.player_chapter_number, row.number)
                        val time = PlayerTime.of(row.startMs)
                        val modifier = (if (index == start) Modifier.focusRequester(focus) else Modifier)
                            .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier)
                            .then(if (index == rows.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier)
                        if (pictures) PanelChapter(row, name, time, index == playing, onClick = { onPick(row, rows.size) }, modifier = modifier)
                        else PanelRow(name, null, index == playing, onClick = { onPick(row, rows.size) }, modifier = modifier, value = time,
                            tickRoom = true)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { focus.requestFocus() }
    }
}

/**
 * A chapter with pictures (as Episodios' rows, [PanelEpisode]): its picture on the still's plate, which stays for one
 * without, asked at the plate's size only as its row comes into the list; its name, and where it starts under it; the
 * one playing ticked, its name a little bolder, as the rows of Audio y subtítulos.
 */
@Composable
private fun PanelChapter(row: Chapters.Row, name: String, time: String, playing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val look = LocalLook.current
    val context = LocalPlatformContext.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Row(modifier
        .fillMaxWidth()
        .height(110.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.size(168.dp, 94.dp).clip(RoundedCornerShape(11.dp)).background(Look.Dark.chip)) {
            val request = remember(row.picture) {
                row.picture?.let { ImageRequest.Builder(context).data(it).size(Server.CHAPTER_W, Server.CHAPTER_H).build() }
            }
            if (request != null) {
                AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f)) {
            BasicText(name, style = if (playing) PlayerStyles.rowOn else PlayerStyles.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(time, style = PlayerStyles.episodeNote.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 1,
                modifier = Modifier.padding(top = 4.dp))
        }
        if (playing) Icon(Icons.check, look.accentOnArt, size = 28.dp)
    }
}

/**
 * Info (docs/redesign: ReproductorInfo), which leaves the video playing: the logo, the facts and the plot;
 * how it plays (direct, the audio and whether it goes to the soundbar as it is, the subtitles, a film's version
 * when it is in several libraries, when it ends), where Audio and Subtítulos open their panel and Versión lists the
 * copies in the panel's place; and who directed it.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.InfoPanel(controls: Controls, playback: Playback, onTracks: () -> Unit,
                                               onCopy: (java.util.UUID) -> Unit) {
    val now = playback.nowPlaying ?: return
    val title = now.title
    val changes = playback.trackChanges
    val locale = LocalConfiguration.current.locales[0]
    val words = trackWords()
    val audio = remember(changes) { playback.trackChoices(C.TRACK_TYPE_AUDIO).firstOrNull { it.selected } }
    val texts = remember(changes) { playback.trackChoices(C.TRACK_TYPE_TEXT) }
    val subtitlesOn = remember(changes) { playback.subtitlesOn() }
    val first = remember { FocusRequester() }
    // Versión's copies in the panel's place (as Audio y subtítulos' Temporizador), Back going back to its row
    var versions by remember { mutableStateOf(false) }
    var backFromVersions by remember { mutableStateOf(false) }
    val versionRow = remember { FocusRequester() }
    // Detalles técnicos in the panel's place the same way
    var details by remember { mutableStateOf(false) }
    var backFromDetails by remember { mutableStateOf(false) }
    val detailsRow = remember { FocusRequester() }
    DisposableEffect(Unit) {
        val back = {
            if (versions) {
                backFromVersions = true
                versions = false
                true
            } else if (details) {
                backFromDetails = true
                details = false
                true
            } else false
        }
        controls.panelBack = back
        onDispose { if (controls.panelBack === back) controls.panelBack = null }
    }
    SidePanel(playback, paused = false) {
        if (versions) {
            VersionChoices(playback, onPick = onCopy)
            return@SidePanel
        }
        if (details) {
            TechPanel(playback)
            return@SidePanel
        }
        PanelColumn {
            if (title.logo != null) {
                PlayingLogo(now, 420, 70, Modifier.padding(start = VideoSheet.INSET.dp, top = 6.dp, bottom = 18.dp))
            } else {
                BasicText(title.name, style = PlayerStyles.panelTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = VideoSheet.INSET.dp, top = 6.dp, bottom = 18.dp))
            }
            episodeLine(now)?.let { line ->
                BasicText(line, style = PlayerStyles.episode, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 14.dp))
            }
            InfoFacts(title, Modifier.padding(start = VideoSheet.INSET.dp))
            title.overview?.let { plot ->
                BasicText(plot, style = PlayerStyles.infoPlot, maxLines = 7, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = VideoSheet.INSET.dp, top = 18.dp))
            }
            // How it plays, a group under its heading (PanelGroup), as Audio y subtítulos' groups
            PanelGroup(stringResource(R.string.player_playback)) {
                InfoRow(Icons.check, stringResource(R.string.player_direct), now.video, accent = true,
                    modifier = Modifier.focusRequester(first).focusProperties { up = FocusRequester.Cancel })
                val audioValue = audio?.let { choice ->
                    val name = TrackRules.audioName(choice.info, locale, words).name
                    if (playback.passthrough) "$name · ${stringResource(R.string.player_passthrough)}" else name
                }
                InfoRow(Icons.audio, stringResource(R.string.player_audio), audioValue, onClick = onTracks)
                val subtitle = texts.firstOrNull { it.selected }.takeIf { subtitlesOn }?.let { choice ->
                    TrackRules.subtitleName(choice.info, texts.map { it.info }, locale, words).name
                } ?: stringResource(R.string.player_subtitles_off)
                InfoRow(Icons.subs, stringResource(R.string.player_subtitles), subtitle, onClick = onTracks)
                // Versión (ReproductorInfo): the copy playing and what else there is, «4K HDR · hay otra en HD»
                val copies = playback.copies
                val playing = copies.firstOrNull { it.id == title.id }
                if (copies.size > 1 && playing != null) {
                    val others = copies.filter { it.id != playing.id }
                    val more = if (others.size == 1) stringResource(R.string.player_version_other, Copies.plain(others[0]))
                    else stringResource(R.string.player_version_others, others.size)
                    InfoRow(Icons.layers, stringResource(R.string.player_version), "${Copies.label(playing)} · $more",
                        modifier = Modifier.focusRequester(versionRow), onClick = { versions = true })
                }
                EndsRow(controls, Modifier)
                // Detalles técnicos (Kodyfin's): the picture, the sound and the screen as the TV plays them
                InfoRow(Icons.info, stringResource(R.string.player_tech), null,
                    modifier = Modifier.focusRequester(detailsRow).focusProperties { down = FocusRequester.Cancel },
                    onClick = { details = true })
            }
            if (now.directors.isNotEmpty()) {
                PanelHead(stringResource(R.string.part_directing), top = 30)
                BasicText(now.directors.joinToString(", "), style = PlayerStyles.director, modifier = Modifier.padding(start = VideoSheet.INSET.dp))
            }
        }
        // As the list shows: on its first row, or back on Versión's
        LaunchedEffect(Unit) {
            awaitFrame()
            runCatching {
                (when {
                    backFromVersions -> versionRow
                    backFromDetails -> detailsRow
                    else -> first
                }).requestFocus()
            }
            backFromVersions = false
            backFromDetails = false
        }
    }
}

/**
 * Versión's choices (Kodyfin's Elegir versión, from the player's Info): the film's copies, the best first, the one
 * playing ticked and focused. A pick goes on in that copy from where the video is ([onPick]).
 */
@Composable
private fun VersionChoices(playback: Playback, onPick: (java.util.UUID) -> Unit) {
    val now = playback.nowPlaying ?: return
    val copies = remember(playback.copies) { Copies.ordered(playback.copies) }
    val names = remember(copies) { Copies.names(copies) }
    val at = copies.indexOfFirst { it.id == now.title.id }.coerceAtLeast(0)
    val first = remember { FocusRequester() }
    PanelColumn {
        BasicText(stringResource(R.string.player_version), style = PlayerStyles.panelTitle,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
        BasicText(stringResource(R.string.player_version_note), style = PlayerStyles.panelNote,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp, bottom = 14.dp))
        PanelGroup(null) {
            copies.forEachIndexed { index, copy ->
                PanelRow(names[index], null, copy.id == now.title.id, onClick = { onPick(copy.id) },
                    modifier = (if (index == at) Modifier.focusRequester(first) else Modifier)
                        .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier)
                        .then(if (index == copies.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier))
            }
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

/**
 * Detalles técnicos in Info's place (Kodyfin's): the picture (its size and rate, codec and decoder, range), the screen's
 * mode, the sound and its way out, the buffer ahead and the frames dropped, read again every second. Back goes back to
 * its row.
 */
@Composable
private fun TechPanel(playback: Playback) {
    val display = LocalView.current.display
    val locale = LocalConfiguration.current.locales[0]
    val mono = stringResource(R.string.track_mono)
    val stereo = stringResource(R.string.track_stereo)
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            tick++
        }
    }
    val details = remember(tick) { playback.details(display, locale, mono, stereo) }
    val first = remember { FocusRequester() }
    PanelColumn {
        BasicText(stringResource(R.string.player_tech), style = PlayerStyles.panelTitle,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
        BasicText(stringResource(R.string.player_tech_note), style = PlayerStyles.panelNote,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp, bottom = 14.dp))
        PanelGroup(stringResource(R.string.player_tech_picture)) {
            InfoRow(Icons.tv, stringResource(R.string.player_tech_size), details.size,
                modifier = Modifier.focusRequester(first).focusProperties { up = FocusRequester.Cancel })
            val decoder = details.hardware?.let { stringResource(if (it) R.string.player_tech_hardware else R.string.player_tech_software) }
            InfoRow(Icons.film, stringResource(R.string.player_tech_codec),
                listOfNotNull(details.videoCodec, decoder).joinToString(" · ").ifEmpty { null })
            val range = when (details.range) {
                TechDetails.Range.DOLBY_VISION -> details.visionProfile?.let { stringResource(R.string.player_tech_vision_profile, it) }
                    ?: stringResource(R.string.player_tech_vision)
                TechDetails.Range.HDR10 -> "HDR10"
                TechDetails.Range.HLG -> "HLG"
                TechDetails.Range.SDR -> "SDR"
            }
            InfoRow(Icons.sun, stringResource(R.string.player_tech_range), range)
            InfoRow(Icons.tv, stringResource(R.string.player_tech_screen), details.screen)
        }
        PanelGroup(stringResource(R.string.player_tech_sound)) {
            InfoRow(Icons.audio, stringResource(R.string.player_tech_codec), details.audio)
            InfoRow(Icons.soundbar, stringResource(R.string.player_tech_output),
                stringResource(if (details.passthrough) R.string.player_tech_passthrough else R.string.player_tech_decoded))
        }
        PanelGroup(stringResource(R.string.player_playback)) {
            InfoRow(Icons.clock, stringResource(R.string.player_tech_buffer), stringResource(R.string.player_tech_seconds, details.bufferSeconds))
            InfoRow(Icons.layers, stringResource(R.string.player_tech_dropped), details.dropped.toString(),
                modifier = Modifier.focusProperties { down = FocusRequester.Cancel })
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

/** Termina a las, read as playback goes on (Info does not pause), in a row of its own so only it follows. */
@Composable
private fun EndsRow(controls: Controls, modifier: Modifier) {
    val value = if (controls.duration > 0) PlayerTime.endsAt(controls.clock, controls.position, controls.duration) else null
    InfoRow(Icons.clock, stringResource(R.string.player_ends_label), value, modifier = modifier)
}

/** Info's facts (.meta): the rating with its star, the year, how long, the first genre and the age rating. */
@Composable
private fun InfoFacts(title: Title, modifier: Modifier) {
    val parts = buildList<@Composable () -> Unit> {
        title.rating?.let { rating ->
            add {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.star, Look.Dark.text, size = 18.dp)
                    BasicText(spokenRating(rating), style = PlayerStyles.metaStrong)
                }
            }
        }
        title.year?.let { year -> add { BasicText(year.toString(), style = PlayerStyles.meta) } }
        title.minutes?.let { minutes -> add { BasicText(spokenMinutes(minutes), style = PlayerStyles.meta) } }
        title.genres.firstOrNull()?.let { genre -> add { BasicText(genre, style = PlayerStyles.meta, maxLines = 1) } }
    }
    if (parts.isEmpty() && title.ageRating == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        parts.forEachIndexed { index, part ->
            if (index > 0) Box(Modifier.size(4.dp).background(Look.Dark.meta.copy(alpha = .7f), CircleShape))
            part()
        }
        title.ageRating?.let { age ->
            Box(Modifier.height(32.dp).drawBehind {
                val line = 1.5.dp.toPx()
                drawRoundRect(Look.Player.badgeRing, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                    cornerRadius = CornerRadius(7.dp.toPx() - line / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(line))
            }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                BasicText(age, style = PlayerStyles.badge, maxLines = 1)
            }
        }
    }
}

/**
 * A row of Info's, Vesper Home's settings row with its value: its icon, its name and, at the right, how it is; focused,
 * the light fill in its ring and 2.5 % larger ([panelFocus]), the words staying light. The check of direct playback is
 * the accent's.
 */
@Composable
private fun InfoRow(icon: ImageVector, label: String, value: String?, modifier: Modifier = Modifier, accent: Boolean = false,
                    onClick: () -> Unit = {}) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Row(modifier
        .fillMaxWidth()
        .height(ROW_H.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(icon, if (accent) look.accentOnArt else Look.Dark.text, size = 24.dp)
        BasicText(label, style = PlayerStyles.row, maxLines = 1)
        if (value != null) {
            // At the row's right end (Vesper Home's row value)
            BasicText(value, style = PlayerStyles.rowValue.copy(color = lerp(Look.Dark.meta, Look.Dark.text, p),
                textAlign = TextAlign.End), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

/** The words a track's name takes, in the UI's language. */
@Composable
internal fun trackWords() = TrackWords(mono = stringResource(R.string.track_mono), stereo = stringResource(R.string.track_stereo),
    forced = stringResource(R.string.track_forced), forcedNote = stringResource(R.string.track_forced_note),
    full = stringResource(R.string.track_full), unknown = stringResource(R.string.track_unknown),
    captions = stringResource(R.string.track_captions), captionsNote = stringResource(R.string.track_captions_note))

/**
 * Reparto (docs/redesign: ReproductorReparto), which leaves the video playing: who is in it, each with
 * their photo and role; OK opens their page over the video, paused, which plays again by itself as the
 * page closes, back on the same row.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.CastPanel(playback: Playback, covered: Boolean, onPerson: (Person) -> Unit) {
    val now = playback.nowPlaying ?: return
    val cast = now.cast
    val rows = remember(cast) { cast.map { FocusRequester() } }
    var last by remember { mutableStateOf(0) }
    SidePanel(playback, paused = false) {
        PanelColumn {
            BasicText(stringResource(R.string.row_cast), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 18.dp))
            cast.forEachIndexed { index, person ->
                PanelPerson(person, onClick = {
                    last = index
                    onPerson(person)
                }, modifier = Modifier.focusRequester(rows[index])
                    .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier)
                    .then(if (index == cast.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier))
            }
            BasicText(stringResource(if (now.title.kind == Kind.EPISODE) R.string.player_cast_note_episode else R.string.player_cast_note_film),
                style = PlayerStyles.panelNote, modifier = Modifier.padding(start = VideoSheet.INSET.dp, top = 18.dp))
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { rows.firstOrNull()?.requestFocus() }
    }
    // Back from someone's page: the focus on the row that opened it
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        runCatching { rows.getOrNull(last)?.requestFocus() }
    }
}

/**
 * Someone in a panel (.erow): their round photo, the face framed ([PersonPhoto]: Iconos' Persona where there is none),
 * a name and a line. Reparto's (96 tall): their name, their role and, focused, what OK does; ¿Quién es este?'s
 * ([large], 118 tall): the character, then [note].
 */
@Composable
private fun PanelPerson(person: Person, onClick: () -> Unit, modifier: Modifier, name: String = person.name,
                        note: String? = Roles.characterName(person.role).ifEmpty { null }, large: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Row(modifier
        .fillMaxWidth()
        .height(if (large) 118.dp else 96.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Asked as the title's page asks (Server.PHOTO), so a face seen there comes from memory
        PersonPhoto(person.photo, Server.PHOTO, Server.PHOTO, Look.Dark.chip, Look.Dark.meta,
            Modifier.size(if (large) 92.dp else 76.dp).clip(CircleShape))
        Column(Modifier.weight(1f)) {
            BasicText(name, style = if (large) PlayerStyles.xrayName else PlayerStyles.episodeRow, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            // ¿Quién es este? says what OK does under its rows, once
            val line = if (large) note.orEmpty()
            else listOfNotNull(note, if (focused) stringResource(R.string.player_open_page) else null).joinToString(" · ")
            if (line.isNotEmpty()) {
                BasicText(line, style = PlayerStyles.episodeNote.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * ¿Quién es este? (docs/redesign: QuienEsEste), from the paused video's top row: the characters the dialogue
 * names in the minutes before the moment (Kodyfin's kodyfin.xray), each with the actor's photo and name and
 * when the dialogue last named them. OK opens the actor's page over the video, which stays paused, and Back
 * from it comes back to the same row. Only what was said before the moment counts.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.XrayPanel(controls: Controls, playback: Playback, covered: Boolean, pills: PausedPills,
                                               onPerson: (Person) -> Unit) {
    val now = playback.nowPlaying ?: return
    val app = VesperApp.of(LocalContext.current)
    // Where the video waits: what the panel reads ends there
    val at = remember { controls.position / 1000.0 }
    var state by remember(now.title.id) { mutableStateOf<XrayState>(XrayState.Working()) }
    LaunchedEffect(now.title.id) { app.recaps.whoIs(now, at) { state = it } }
    val named = (state as? XrayState.Ready)?.around?.named.orEmpty()
    val rows = remember(named) { named.map { FocusRequester() } }
    var last by remember { mutableStateOf(0) }
    SidePanel(playback, paused = false, head = { PausedHead(now, PanelKind.XRAY, pills) }) {
        PanelColumn {
            BasicText(stringResource(R.string.xray_title), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
            when (val shown = state) {
                is XrayState.Ready -> {
                    val minutes = spokenWindow(minOf(shown.around.window, at))
                    BasicText(pluralStringResource(R.plurals.xray_window, minutes, minutes), style = PlayerStyles.xraySub,
                        modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 22.dp))
                    shown.around.named.forEachIndexed { index, found ->
                        PanelPerson(found.person, onClick = {
                            last = index
                            onPerson(found.person)
                        }, modifier = Modifier.focusRequester(rows[index])
                            .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier)
                            .then(if (index == named.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier),
                            name = found.character, note = "${found.person.name} · ${agoText(at - found.last)}", large = true)
                    }
                    BasicText(stringResource(R.string.xray_note), style = PlayerStyles.panelNote,
                        modifier = Modifier.padding(start = VideoSheet.INSET.dp, top = 26.dp))
                }
                is XrayState.Working -> BasicText(stringResource(if (shown.reading) R.string.recap_reading else R.string.xray_working),
                    style = PlayerStyles.xraySub, modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp))
                is XrayState.Empty -> {
                    val minutes = spokenWindow(shown.window)
                    val text = when (shown.why) {
                        NoText.NOBODY -> pluralStringResource(R.plurals.xray_nobody, minutes, minutes)
                        NoText.NO_SUBTITLES -> stringResource(R.string.recap_no_subtitles)
                        else -> stringResource(R.string.recap_failed)
                    }
                    BasicText(text, style = PlayerStyles.xraySub, modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp))
                }
            }
        }
    }
    // The rows take the focus as they come (the dialogue may still be read when the panel opens)
    LaunchedEffect(rows) {
        if (rows.isEmpty()) return@LaunchedEffect
        awaitFrame()
        runCatching { rows[last.coerceIn(0, rows.lastIndex)].requestFocus() }
    }
    // Back from someone's page: the focus on the row that opened it
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        runCatching { rows.getOrNull(last)?.requestFocus() }
    }
}

/**
 * The top left of a panel opened from the paused video's pills (QuienEsEste): what waits paused, and the row
 * of pills with the open one's marked.
 */
@Composable
private fun PausedHead(now: NowPlaying, open: PanelKind, pills: PausedPills) {
    Row(Modifier.offset(EDGE.dp, 64.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.pause, Look.Dark.text, size = 22.dp)
        BasicText(playingLine(now), style = PlayerStyles.playing.copy(shadow = Cinema.shadow), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(PLAYING_W.dp))
    }
    Row(Modifier.offset(EDGE.dp, 112.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (pills.xray) {
            OsdPill(stringResource(R.string.xray_title), Icons.who, onClick = {}, Modifier.focusProperties { canFocus = false },
                active = open == PanelKind.XRAY)
        }
        if (pills.scenes) {
            OsdPill(stringResource(R.string.scenes_title), Icons.search, onClick = {}, Modifier.focusProperties { canFocus = false },
                active = open == PanelKind.SCENES)
        }
    }
}

/** The minutes a stretch of [seconds] is said as: rounded, one at least. */
private fun spokenWindow(seconds: Double): Int = ((seconds + 30) / 60).toInt().coerceAtLeast(1)

/** "ahora mismo", "hace 30 s", "hace 3 min": how long ago the dialogue last named someone. */
@Composable
private fun agoText(seconds: Double): String {
    val ago = seconds.coerceAtLeast(0.0)
    return when {
        ago < 10 -> stringResource(R.string.xray_ago_now)
        ago < 60 -> stringResource(R.string.xray_ago_seconds, (ago / 10).toInt() * 10)
        else -> stringResource(R.string.xray_ago_minutes, ((ago + 30) / 60).toInt())
    }
}

/**
 * Buscar una escena (Kodyfin's), from the paused video's top row: the TV's recogniser hears what is looked for
 * (a line, or the scene in the viewer's words) as the panel opens, and the panel offers up to five moments,
 * each with its time and its own subtitle line (and «más adelante» past the moment it waits at). OK plays from
 * just before it; Buscar otra listens again.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.ScenesPanel(controls: Controls, playback: Playback, pills: PausedPills, onJump: (Moment) -> Unit) {
    val now = playback.nowPlaying ?: return
    val app = VesperApp.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val at = remember { controls.position / 1000.0 }
    var state by remember { mutableStateOf<SceneState>(SceneState.Listening) }
    var search by remember { mutableStateOf<Job?>(null) }
    val again = remember { FocusRequester() }
    // The recogniser may cover the app whole: the paused frame is drawn again as it goes
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stopped = remember { booleanArrayOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stopped[0] = true }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    fun find(request: String) {
        search?.cancel()
        search = scope.launch { app.recaps.findScene(now, request, at) { state = it } }
    }
    /** Back from Google's window (where Vesper cannot listen itself), the paused frame drawn again. */
    fun redraw() {
        if (stopped[0]) {
            stopped[0] = false
            playback.player?.let { it.seekTo(it.currentPosition) }
        }
    }
    // Vesper's own listening (ui/VoiceInput.kt): the words in the panel as they come
    val ear = com.vesper.tv.ui.rememberEar(onHeard = { heard ->
        redraw()
        find(heard)
    }, onNothing = {
        redraw()
        if (state is SceneState.Listening) state = SceneState.Empty(null, NoText.NOT_HEARD)
    })
    val prompt = stringResource(R.string.scenes_prompt)
    fun speak() {
        state = SceneState.Listening
        if (!ear.listen(prompt)) {
            Out.i("escena: no voice recogniser")
            state = SceneState.Empty(null, NoText.NO_VOICE)
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        speak()
    }
    val moments = (state as? SceneState.Ready)?.moments.orEmpty()
    val rows = remember(moments) { moments.map { FocusRequester() } }
    SidePanel(playback, paused = false, head = { PausedHead(now, PanelKind.SCENES, pills) }) {
        PanelColumn {
            BasicText(stringResource(R.string.scenes_title), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
            val request = when (val shown = state) {
                is SceneState.Working -> shown.request
                is SceneState.Ready -> shown.request
                is SceneState.Empty -> shown.request
                SceneState.Listening -> null
            }
            // Listening, Vesper's own: the voice's bars before the line, and the words in it as they come
            val said = ear.words.takeIf { ear.on && it.isNotEmpty() }
            Row(Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp, bottom = 22.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (ear.on) {
                    com.vesper.tv.ui.look.VoiceBars(30.dp, LocalLook.current.accent, { ear.level },
                        still = com.vesper.tv.ui.VoiceInput.standIn != null)
                    Spacer(Modifier.width(14.dp))
                }
                BasicText(when {
                    said != null -> stringResource(R.string.scenes_request, said)
                    request == null -> stringResource(R.string.scenes_listen)
                    else -> stringResource(R.string.scenes_request, request)
                }, style = PlayerStyles.xraySub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when (val shown = state) {
                is SceneState.Ready -> shown.moments.forEachIndexed { index, moment ->
                    MomentRow(moment, onClick = { onJump(moment) }, modifier = Modifier.focusRequester(rows[index])
                        .then(if (index == 0) Modifier.focusProperties { up = FocusRequester.Cancel } else Modifier))
                }
                is SceneState.Working -> BasicText(stringResource(when {
                    shown.reading -> R.string.recap_reading
                    shown.asking -> R.string.scenes_asking
                    else -> R.string.scenes_working
                }), style = PlayerStyles.panelNote, modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp))
                is SceneState.Empty -> BasicText(stringResource(when (shown.why) {
                    NoText.NOT_FOUND -> R.string.scenes_not_found
                    NoText.NOT_HEARD -> R.string.scenes_not_heard
                    NoText.NO_VOICE -> R.string.scenes_no_voice
                    NoText.NO_SUBTITLES -> R.string.recap_no_subtitles
                    NoText.QUOTA -> R.string.recap_quota
                    NoText.KEY -> R.string.recap_key
                    else -> R.string.recap_failed
                }), style = PlayerStyles.panelNote, modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp))
                SceneState.Listening -> {}
            }
            // Buscar otra: the recogniser again (none on the TV: nothing to offer)
            val noVoice = (state as? SceneState.Empty)?.why == NoText.NO_VOICE
            if (state !is SceneState.Working && !noVoice) {
                // Listening, Parar takes what was said so far
                GlassButton(stringResource(when {
                    ear.on -> R.string.voice_stop
                    state is SceneState.Listening -> R.string.scenes_speak
                    else -> R.string.scenes_again
                }), Icons.mic, onClick = { if (ear.on) ear.stop() else speak() },
                    modifier = Modifier.padding(top = 24.dp).focusRequester(again)
                        .focusProperties {
                            if (moments.isEmpty()) up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        }, onGlass = true)
            }
            if (moments.isNotEmpty()) {
                BasicText(stringResource(R.string.scenes_note), style = PlayerStyles.panelNote,
                    modifier = Modifier.padding(start = VideoSheet.INSET.dp, top = 26.dp, end = VideoSheet.INSET.dp))
            }
        }
    }
    // The first moment takes the focus as the moments come; else Buscar otra, once there is nothing at work
    val settled = state !is SceneState.Working && state !is SceneState.Listening
    LaunchedEffect(rows, settled) {
        if (!settled) return@LaunchedEffect
        awaitFrame()
        runCatching { (rows.firstOrNull() ?: again).requestFocus() }
    }
}

/** A moment found (.erow): its time, «más adelante» past the point, and its own subtitle line in quotes. */
@Composable
private fun MomentRow(moment: Moment, onClick: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Column(modifier
        .fillMaxWidth()
        .padding(vertical = 4.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .panelFocus(lift)
        .padding(horizontal = VideoSheet.INSET.dp, vertical = 16.dp),
    ) {
        val time = PlayerTime.of((moment.start * 1000).toLong() + (Scenes.LEAD * 1000).toLong())
        val note = if (moment.ahead) "$time · ${stringResource(R.string.scenes_ahead)}" else time
        BasicText(note, style = PlayerStyles.episodeNote.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 1)
        BasicText(stringResource(R.string.scenes_line, moment.line), style = PlayerStyles.episodeRow,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}
