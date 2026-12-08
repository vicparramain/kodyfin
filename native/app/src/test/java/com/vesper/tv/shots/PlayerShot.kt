package com.vesper.tv.shots

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.withFrameNanos
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.player.Chapter
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.PlayerControls
import com.vesper.tv.player.Playback
import java.lang.reflect.Proxy

/**
 * The player's controls (Osd.kt) as PlayerScreen layers them, over a painted frame where the video would be:
 * a Playback never started, its film and its start set by hand, and a stand-in for ExoPlayer that tells a
 * place and a length and plays nothing. Down or Up opens the controls, as on the TV.
 */
@Composable
internal fun PlayerShot() {
    val context = LocalContext.current
    val playback = remember { standIn(context.activity()) }
    val rest = remember { FocusRequester() }
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 32), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        PlayerControls(playback, rest)
    }
    LaunchedEffect(playback) {
        withFrameNanos { }
        runCatching { rest.requestFocus() }
    }
}

internal fun Context.activity(): ComponentActivity = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> error("No activity")
}

/** 30 min 34 s into Crónicas de Altamar: El estrecho, 2 h 21 min long. */
private const val POSITION_MS = 1_834_000L
private const val LENGTH_MS = 8_460_000L

private fun standIn(activity: ComponentActivity): Playback {
    val playback = Playback(activity, PlayerArgs(item = null, case = "shots", startS = 0, seconds = 0, refresh = "off",
        overlay = "osd", subs = "auto", muted = true, channel = null, ass = "off"))
    val film = Fakes.altamar2
    state(playback, "nowPlaying").value = NowPlaying(film, video = null,
        chapters = listOf(Chapter(0, "La partida"), Chapter(1_260_000, "El mapa robado"), Chapter(2_880_000, "La tormenta"),
            Chapter(4_620_000, "El estrecho"), Chapter(6_300_000, "La isla"), Chapter(7_800_000, "Créditos")),
        directors = listOf("Elvira Monteagudo"), cast = Fakes.cast, runtimeSeconds = LENGTH_MS / 1000.0)
    state(playback, "started").value = true
    Playback::class.java.getDeclaredField("exo").apply { isAccessible = true }.set(playback, standInPlayer())
    return playback
}

/** A Compose state Playback keeps behind a private setter. */
@Suppress("UNCHECKED_CAST")
internal fun state(playback: Playback, name: String): MutableState<Any?> =
    Playback::class.java.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(playback) as MutableState<Any?>

/** ExoPlayer's stand-in: its place and length, ready and playing, no tracks; every other call does nothing. */
internal fun standInPlayer(): ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader,
    arrayOf(ExoPlayer::class.java)) { proxy, method, args ->
    when (method.name) {
        "getCurrentPosition", "getContentPosition" -> POSITION_MS
        "getDuration", "getContentDuration" -> LENGTH_MS
        "getBufferedPosition", "getContentBufferedPosition" -> POSITION_MS + 120_000L
        "getTotalBufferedDuration" -> 120_000L
        "isPlaying", "getPlayWhenReady", "isCurrentMediaItemSeekable" -> true
        "getPlaybackState" -> Player.STATE_READY
        "getCurrentTracks" -> Tracks.EMPTY
        "getCurrentTimeline" -> Timeline.EMPTY
        "getPlaybackParameters" -> PlaybackParameters.DEFAULT
        "getVideoSize" -> VideoSize.UNKNOWN
        "getVolume" -> 1f
        "getTrackSelectionParameters" -> TrackSelectionParameters.DEFAULT
        "getMediaMetadata", "getPlaylistMetadata" -> MediaMetadata.EMPTY
        "getAvailableCommands" -> Player.Commands.EMPTY
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.getOrNull(0)
        "toString" -> "ShotsPlayer"
        else -> when (method.returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            List::class.java -> emptyList<Any>()
            else -> null
        }
    }
} as ExoPlayer
