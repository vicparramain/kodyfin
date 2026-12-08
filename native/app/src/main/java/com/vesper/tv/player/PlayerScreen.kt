package com.vesper.tv.player

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.vesper.tv.R
import com.vesper.tv.ui.Palette
import com.vesper.tv.ui.Type
import com.vesper.tv.ui.look.Board
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.Title
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/**
 * The player: Media3's PlayerView (a SurfaceView, so HDR and the video's own plane), the subtitles' layer
 * above it (SubtitleLayer, over the controls' dims when they show), and the controls ([PlayerControls],
 * drawn in the boards' pixels) when the app plays
 * something; for the glass-over-video bench a translucent tinted panel with focusable buttons instead
 * (no live blur: a SurfaceView's pixels never reach the app's window). With the controls, the player
 * closes itself when the film ends or cannot play.
 */
@Composable
fun PlayerScreen(
    activity: ComponentActivity,
    args: PlayerArgs,
    focusStart: FocusRequester,
    onPlayback: (Playback?) -> Unit,
    onBack: () -> Unit,
    onReady: (String) -> Unit,
    /** Someone's page covers the player (its video paused): the keys and Back are the page's. */
    covered: Boolean = false,
    /** Reparto's OK: someone's page over the player, with the title it plays. */
    onPerson: ((Person, Title) -> Unit)? = null,
    /** A card's OK in the end panel: playback has stopped, the title's page opens in its place. */
    onOpen: ((Title) -> Unit)? = null,
) {
    val playback = remember(args) { Playback(activity, args) }
    DisposableEffect(playback) {
        playback.start()
        onPlayback(playback)
        onDispose {
            onPlayback(null)
            playback.stop("left")
        }
    }
    BackHandler(enabled = !covered) { onBack() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { playback.view }, modifier = Modifier.fillMaxSize())
        // While it waits (its opening, a stall, the next episode): the loading mark over the video, under the controls
        Board { PlayerWait(playback) }
        // The subtitles' layer: with the controls, theirs places it over their dims; live TV has none
        if (args.overlay != "osd" && args.overlay != "live") Subtitles(playback)
        if (args.overlay == "tint") OsdPanel(focusStart, Modifier.align(Alignment.BottomCenter))
        if (args.overlay == "osd") Board {
            PlayerControls(playback, focusStart, covered,
                onPerson = onPerson?.let { open -> { person -> playback.nowPlaying?.let { open(person, it.title) } } },
                onOpen = onOpen)
        }
        // En directo's channel list and strip (LiveOverlay.kt)
        if (args.overlay == "live") Board { LiveControls(playback, focusStart) }
        playback.finished?.takeIf { args.overlay != "osd" && args.overlay != "live" }?.let { verdict ->
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Text(verdict, style = Type.heroBody)
            }
        }
    }
    if (args.overlay == "osd" || args.overlay == "live") {
        LaunchedEffect(playback.finished) {
            if (playback.finished != null) onBack()
        }
    }
    LaunchedEffect(playback) {
        awaitFrame()
        if (args.overlay == "tint" || args.overlay == "osd" || args.overlay == "live") runCatching { focusStart.requestFocus() }
        delay(1500)
        onReady("player/${args.case}")
    }
}

/** A player panel as tvOS draws one over video: a tint, not a blur. Six buttons and a progress line. */
@Composable
private fun OsdPanel(focusStart: FocusRequester, modifier: Modifier) {
    val labels = listOf(R.string.player_buttons_play, R.string.player_buttons_audio, R.string.player_buttons_subtitles,
        R.string.player_buttons_recap, R.string.player_buttons_episodes, R.string.player_buttons_info)
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 36.dp)
            .background(Palette.glassTint.copy(alpha = 0.55f), shape).padding(24.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).background(Palette.track, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(0.37f).background(Palette.accent, RoundedCornerShape(3.dp)))
        }
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            labels.forEachIndexed { index, label ->
                Surface(
                    onClick = {},
                    modifier = if (index == 0) Modifier.focusRequester(focusStart) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x26F4F5F7),
                        focusedContainerColor = Palette.text, contentColor = Palette.text, focusedContentColor = Palette.ground),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
                    border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
                ) {
                    Text(stringResource(label), modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp))
                }
            }
        }
    }
}
