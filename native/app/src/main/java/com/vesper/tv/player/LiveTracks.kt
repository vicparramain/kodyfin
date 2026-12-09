package com.vesper.tv.player

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.ui.look.PlayerStyles
import kotlinx.coroutines.android.awaitFrame

/**
 * Audio y subtítulos over a channel (the user's review on the TV: En directo had no way to put subtitles on or off): the
 * video player's panel (ReproductorAudio, [TrackGroups]) over the channel, which goes on playing as it opens, as live TV
 * cannot wait: no "En pausa" under [line] (the channel and what is on), no Más (Sincronización and the Temporizador are a
 * title's), no translation. It lists the stream's own tracks: a library channel's file as the video player lists them,
 * a broadcaster's HLS stream as Media3 finds them (its sounds, its subtitles, its closed captions). A pick plays at once
 * and is kept for the channel, which takes it again the next time it is put on (Playback's channel_tracks.json), while
 * Ajustes keeps a series' picks (Recordar audio y subtítulos por serie).
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.LiveTracksPanel(playback: Playback, line: String) {
    val first = remember { FocusRequester() }
    SidePanel(playback, paused = false, head = {
        // Where the video player says what plays, left of the panel
        BasicText(line, style = PlayerStyles.playing, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.offset(120.dp, 72.dp).widthIn(max = LINE_W.dp))
    }) {
        PanelColumn {
            BasicText(stringResource(R.string.player_audio_subtitles), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = 22.dp, bottom = 8.dp))
            TrackGroups(playback, first, live = true)
        }
        // As the list shows: on the sound playing, or on the subtitles where the channel has one sound
        LaunchedEffect(Unit) {
            awaitFrame()
            runCatching { first.requestFocus() }
        }
    }
}

/** The line top left keeps 40 px from the panel: the screen's 1920 less the panel's 780, its 120 from the left and 40. */
private const val LINE_W = 1920 - 780 - 120 - 40
