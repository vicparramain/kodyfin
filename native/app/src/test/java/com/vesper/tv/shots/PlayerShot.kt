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
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import com.vesper.tv.ai.TextTrack
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.player.AiSubsRow
import com.vesper.tv.player.AiSubtitles
import com.vesper.tv.player.Chapter
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.PlayerControls
import com.vesper.tv.player.Playback
import java.lang.reflect.Proxy

/** What the player's shots play: a film, the same film waiting paused, or an episode at its credits. */
internal enum class PlayerCase { FILM, PAUSED, EPISODE }

/**
 * The player's controls (Osd.kt) as PlayerScreen layers them, over a painted frame where the video would be:
 * a Playback never started, its title and its start set by hand, and a stand-in for ExoPlayer that tells a
 * place, a length and invented tracks and plays nothing. Two lines of dialogue are on screen, as Media3 hands
 * them to the subtitles' layer. Down or Up opens the controls, as on the TV.
 */
@Composable
internal fun PlayerShot(case: PlayerCase = PlayerCase.FILM) {
    val context = LocalContext.current
    val playback = remember { standIn(context.activity(), case) }
    val rest = remember { FocusRequester() }
    val frame = remember {
        Pictures.paint(context, Pictures.url(Art.BACKDROP, if (case == PlayerCase.EPISODE) 41 else 32), 1920, 1080).asImageBitmap()
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        PlayerControls(playback, rest, onPerson = {})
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
/** T2 · E4 of Distrito Bruma, 52 min long, 20 s before its end: the next episode's card is due. */
private const val EPISODE_MS = 3_120_000L
private const val EPISODE_AT_MS = 3_100_000L

/** The episode playing, and the one after it. */
private val episode = Fakes.bruma.copy(id = Fakes.id("Distrito Bruma:2:4"), kind = Kind.EPISODE, episodeName = "El puente de los cuervos",
    season = 2, episode = 4, minutes = 52, seasons = null, seriesId = Fakes.bruma.id)

private fun standIn(activity: ComponentActivity, case: PlayerCase): Playback {
    val playback = Playback(activity, PlayerArgs(item = null, case = "shots", startS = 0, seconds = 0, refresh = "off",
        overlay = "osd", subs = "auto", muted = true, channel = null, ass = "off"))
    val texts = listOf(TextTrack(3, "spa", "subrip", "Forzados", forced = true), TextTrack(4, "spa", "subrip"),
        TextTrack(5, "eng", "subrip"), TextTrack(6, "eng", "subrip", "SDH", impaired = true))
    state(playback, "nowPlaying").value = if (case == PlayerCase.EPISODE) {
        val season = Fakes.brumaSeasons[1]
        NowPlaying(episode, video = "4K · HDR10", chapters = emptyList(), seriesId = Fakes.bruma.id, seasonId = season.id,
            directors = listOf("Elvira Monteagudo"), cast = Fakes.cast, runtimeSeconds = EPISODE_MS / 1000.0, sourceId = "shots",
            texts = texts)
    } else {
        NowPlaying(Fakes.altamar2, video = "4K · Dolby Vision",
            chapters = listOf(Chapter(0, "La partida"), Chapter(1_260_000, "El mapa robado"), Chapter(2_880_000, "La tormenta"),
                Chapter(4_620_000, "El estrecho"), Chapter(6_300_000, "La isla"), Chapter(7_800_000, "Créditos")),
            directors = listOf("Elvira Monteagudo"), cast = Fakes.cast, runtimeSeconds = LENGTH_MS / 1000.0, sourceId = "shots",
            // Its characters, as Jellyfin's roles name them: ¿Quién es este?'s pill shows while it waits paused
            texts = texts, characters = Fakes.cast)
    }
    state(playback, "started").value = true
    if (case == PlayerCase.PAUSED) state(playback, "paused").value = true
    if (case == PlayerCase.EPISODE) {
        val season = Fakes.brumaSeasons[1]
        val episodes = Fakes.seriesEpisodes.getValue(season.id)
        state(playback, "next").value = episodes[4]
        state(playback, "nextKnown").value = true
        field(playback, "seasonsKept").set(playback, Fakes.brumaSeasons)
        @Suppress("UNCHECKED_CAST")
        (field(playback, "episodesKept").get(playback) as MutableMap<java.util.UUID, List<Episode>>)
            .putAll(Fakes.seriesEpisodes)
    } else {
        // In two libraries: the 4K copy plays, an HD one beside it (Versión)
        state(playback, "copies").value = listOf(Copies.Copy(Fakes.altamar2.id, 3840, 1606, bitrate = 58_000_000, hdr = true),
            Copies.Copy(Fakes.id("film:Crónicas de Altamar: El estrecho:hd"), 1920, 800, bitrate = 9_000_000))
    }
    // No full Spanish track on screen: the translation is offered under Desactivados (ReproductorAudio)
    aiRow(playback.aiSubs).value = AiSubsRow(offered = true, source = "en")
    field(playback, "exo").set(playback, standInPlayer(case))
    playback.subtitles.setCues(listOf(Cue.Builder().setText("—¿Ves la luz del faro?\n—Todavía no. Espera a que pase la niebla.").build()))
    return playback
}

private fun field(playback: Playback, name: String) = Playback::class.java.getDeclaredField(name).apply { isAccessible = true }

/** A Compose state Playback keeps behind a private setter. */
@Suppress("UNCHECKED_CAST")
internal fun state(playback: Playback, name: String): MutableState<Any?> = field(playback, "$name\$delegate").get(playback) as MutableState<Any?>

@Suppress("UNCHECKED_CAST")
private fun aiRow(subtitles: AiSubtitles): MutableState<Any?> =
    AiSubtitles::class.java.getDeclaredField("row\$delegate").apply { isAccessible = true }.get(subtitles) as MutableState<Any?>

/**
 * The file's tracks as Media3 lists them, each in a group of its own as in a Matroska file: three sounds (the Spanish
 * one playing) and four subtitles (the forced Spanish ones on screen, as the rule picks them with Spanish audio).
 */
private fun tracks(): Tracks {
    fun one(format: Format, selected: Boolean) =
        Tracks.Group(TrackGroup(format.id ?: "", format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))
    fun audio(id: String, language: String, mime: String, channels: Int, label: String? = null) = Format.Builder().setId(id)
        .setSampleMimeType(mime).setLanguage(language).setChannelCount(channels).setLabel(label).build()
    fun text(id: String, language: String, label: String? = null, forced: Boolean = false) = Format.Builder().setId(id)
        .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(language).setLabel(label)
        .setSelectionFlags(if (forced) C.SELECTION_FLAG_FORCED else 0).build()
    return Tracks(listOf(
        one(audio("1", "spa", MimeTypes.AUDIO_E_AC3, 6), selected = true),
        one(audio("2", "eng", MimeTypes.AUDIO_E_AC3_JOC, 8, "Original"), selected = false),
        one(audio("3", "fre", MimeTypes.AUDIO_AC3, 6), selected = false),
        one(text("4", "spa", "Forzados", forced = true), selected = true),
        one(text("5", "spa"), selected = false),
        one(text("6", "eng"), selected = false),
        one(text("7", "eng", "SDH"), selected = false),
    ))
}

/** ExoPlayer's stand-in: its place and length, ready, playing or paused, its tracks; every other call does nothing. */
internal fun standInPlayer(case: PlayerCase = PlayerCase.FILM): ExoPlayer {
    val tracks = tracks()
    val episode = case == PlayerCase.EPISODE
    return Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { proxy, method, args ->
        when (method.name) {
            "getCurrentPosition", "getContentPosition" -> if (episode) EPISODE_AT_MS else POSITION_MS
            "getDuration", "getContentDuration" -> if (episode) EPISODE_MS else LENGTH_MS
            "getBufferedPosition", "getContentBufferedPosition" -> (if (episode) EPISODE_AT_MS else POSITION_MS) + 20_000L
            "getTotalBufferedDuration" -> 20_000L
            "isPlaying", "getPlayWhenReady" -> case != PlayerCase.PAUSED
            "isCurrentMediaItemSeekable" -> true
            "getPlaybackState" -> Player.STATE_READY
            "getCurrentTracks" -> tracks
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
}
