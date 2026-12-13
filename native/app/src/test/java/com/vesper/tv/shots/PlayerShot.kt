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
import com.vesper.tv.ai.CatchUpView
import com.vesper.tv.ai.Last
import com.vesper.tv.ai.RecapState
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

/**
 * What the player's shots play: a film (its chapters named, with Jellyfin's pictures), the same film waiting paused, an
 * episode at its credits, or the film with chapters that only number themselves and no pictures ([NUMBERED]).
 */
internal enum class PlayerCase { FILM, PAUSED, EPISODE, NUMBERED, OFFER }

/**
 * What the subtitles' layer shows: two lines of dialogue as Media3 hands them ([LINES]); the same with a sign at the top,
 * as an {\an8} line or a sign read as text comes ([SIGN]); a PGS picture at the picture's foot ([PICTURE]); and libass's
 * lines, a sign at the top and a line of dialogue at the foot, drawn on a canvas as libass's view draws them ([ASS]).
 */
internal enum class SubsCase { LINES, SIGN, PICTURE, ASS }

/**
 * The player's controls (Osd.kt) as PlayerScreen layers them, over a painted frame where the video would be:
 * a Playback never started, its title and its start set by hand, and a stand-in for ExoPlayer that tells a
 * place, a length and invented tracks and plays nothing, but pauses and plays as asked. The subtitles' layer shows
 * what [subs] says. Down or Up opens the controls, as on the TV. [chain]: how many episodes followed by themselves before
 * this one (two or more, and the next episode's card asks ¿Sigues ahí?).
 */
@Composable
internal fun PlayerShot(case: PlayerCase = PlayerCase.FILM, subs: SubsCase = SubsCase.LINES, chain: Int = 0) {
    val context = LocalContext.current
    val playback = remember { standIn(context.activity(), case, subs).also { it.chain = chain } }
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

/** Crónicas de Altamar's chapters, each named by the file and with the picture Jellyfin made of it (Capítulos). */
private val namedChapters = listOf(Chapter(0, "La partida", Pictures.url(Art.STILL, 61)),
    Chapter(1_260_000, "El mapa robado", Pictures.url(Art.STILL, 62)), Chapter(2_880_000, "La tormenta", Pictures.url(Art.STILL, 63)),
    Chapter(4_620_000, "El estrecho", Pictures.url(Art.STILL, 64)), Chapter(6_300_000, "La isla", Pictures.url(Art.STILL, 65)),
    Chapter(7_800_000, "Créditos", Pictures.url(Art.STILL, 66)))

/** The same film as most of the friend's films come: sixteen chapters that only number themselves, every 8:50, no pictures. */
private val numberedChapters = (0 until 16).map { Chapter(it * 530_000L, "Chapter %02d".format(it + 1)) }

/** The episode's chapters as an anime's file names them: its preview, its opening, its halves and its ending. */
private val episodeChapters = listOf(Chapter(0, "Avance"), Chapter(95_000, "Opening"), Chapter(185_000, "Parte A"),
    Chapter(1_480_000, "Parte B"), Chapter(2_950_000, "Ending"), Chapter(3_060_000, "Próximo episodio"))

/** The episode playing, and the one after it. */
private val episode = Fakes.bruma.copy(id = Fakes.id("Distrito Bruma:2:4"), kind = Kind.EPISODE, episodeName = "El puente de los cuervos",
    season = 2, episode = 4, minutes = 52, seasons = null, seriesId = Fakes.bruma.id)

private fun standIn(activity: ComponentActivity, case: PlayerCase, subs: SubsCase = SubsCase.LINES): Playback {
    val playback = Playback(activity, PlayerArgs(item = null, case = "shots", startS = 0, seconds = 0, refresh = "off",
        overlay = "osd", subs = "auto", muted = true, channel = null, ass = "off"))
    val texts = listOf(TextTrack(3, "spa", "subrip", "Forzados", forced = true), TextTrack(4, "spa", "subrip"),
        TextTrack(5, "eng", "subrip"), TextTrack(6, "eng", "subrip", "SDH", impaired = true))
    state(playback, "nowPlaying").value = if (case == PlayerCase.EPISODE) {
        val season = Fakes.brumaSeasons[1]
        NowPlaying(episode, video = "4K · HDR10", chapters = episodeChapters, seriesId = Fakes.bruma.id, seasonId = season.id,
            directors = listOf("Elvira Monteagudo"), cast = Fakes.cast, runtimeSeconds = EPISODE_MS / 1000.0, sourceId = "shots",
            texts = texts)
    } else {
        NowPlaying(Fakes.altamar2, video = "4K · Dolby Vision",
            chapters = if (case == PlayerCase.NUMBERED) numberedChapters else namedChapters,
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
    // Ponme al día's offer at playback: the film resumed twelve days after it was left, its recap made
    if (case == PlayerCase.OFFER) state(playback, "catchUpOffer").value = CatchUpView(Last("", "", null, null, 30),
        java.time.Instant.now().minus(java.time.Duration.ofDays(12)).toString(), RecapState.Ready(listOf(
            "La tripulación del Alcotán zarpa de Cabo Altamar con un mapa que no es suyo: Inés lo sacó del archivo del " +
                "puerto la noche antes de partir.",
            "En alta mar descubren que un barco sin bandera los sigue. El capitán decide cruzar el estrecho antes de " +
                "que llegue la tormenta, aunque la mitad de la tripulación no quiere.",
            "Lo dejaste cuando la niebla cubre el barco y Teo, desde lo alto del mástil, cree ver la luz del faro.")))
    // Detalles técnicos: the device's own decoder, the sound passed on to the soundbar
    (field(playback, "report").get(playback) as org.json.JSONObject).put("video_decoder", "c2.vendor.hevc.decoder")
    state(playback, "passthrough").value = true
    // Its OK on the play pill pauses and plays, as Media3 would tell the playback
    field(playback, "exo").set(playback, standInPlayer(case) { paused -> state(playback, "paused").value = paused })
    val dialogue = Cue.Builder().setText("—¿Ves la luz del faro?\n—Todavía no. Espera a que pase la niebla.").build()
    when (subs) {
        SubsCase.LINES -> playback.subtitles.setCues(listOf(dialogue))
        SubsCase.SIGN -> playback.subtitles.setCues(listOf(dialogue, Cue.Builder().setText("FARO DE CABO ALTAMAR · 1789")
            .setLine(.06f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()))
        SubsCase.PICTURE -> playback.subtitles.setCues(listOf(pgsCue(activity)))
        SubsCase.ASS -> playback.subtitles.setAss(AssStandIn(activity))
    }
    return playback
}

/**
 * A PGS subtitle as Media3's parser hands it: the line drawn into a picture of the disc's 1920x1080 frame, placed by its
 * own corner (from the left and the top, as parts of the frame) near the picture's foot.
 */
private fun pgsCue(context: Context): Cue {
    val lines = listOf("Si la niebla no levanta,", "esperaremos al alba.")
    val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create(context.resources.getFont(com.vesper.tv.R.font.manrope_variable), 600, false)
        textSize = 46f
        textAlign = android.graphics.Paint.Align.CENTER
    }
    val width = 900
    val step = 58
    val bitmap = android.graphics.Bitmap.createBitmap(width, step * lines.size + 16, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    lines.forEachIndexed { index, line ->
        val y = 48f + index * step
        // A disc's subtitles are pictures with their own black edge, a little yellowish white inside
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 6f
        paint.color = 0xFF101010.toInt()
        canvas.drawText(line, width / 2f, y, paint)
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = 0xFFF2F0E4.toInt()
        canvas.drawText(line, width / 2f, y, paint)
    }
    val top = 1080f - 70f - bitmap.height
    return Cue.Builder().setBitmap(bitmap)
        .setPosition((1920f - width) / 2f / 1920f).setPositionAnchor(Cue.ANCHOR_TYPE_START)
        .setLine(top / 1080f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START)
        .setSize(width / 1920f).setBitmapHeight(bitmap.height / 1080f).build()
}

/**
 * libass's view as the player holds it (AssSubtitleView draws each frame's lines on a canvas over the picture), stood in:
 * a sign at the top in the file's own font and colour, and a line of dialogue at the foot with libass's usual margin.
 */
private class AssStandIn(context: Context) : android.view.View(context) {
    private val sign = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(com.vesper.tv.R.font.instrument_serif)
        color = 0xFFFFD36B.toInt()
        textAlign = android.graphics.Paint.Align.CENTER
        setShadowLayer(4f, 0f, 2f, 0xCC000000.toInt())
    }
    private val line = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create(context.resources.getFont(com.vesper.tv.R.font.manrope_variable), 600, false)
        textAlign = android.graphics.Paint.Align.CENTER
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val unit = height / 1080f
        sign.textSize = 54f * unit
        canvas.drawText("La isla de los faros apagados", width / 2f, 96f * unit, sign)
        line.textSize = 48f * unit
        val y = height - 40f * unit
        line.style = android.graphics.Paint.Style.STROKE
        line.strokeWidth = 5f * unit
        line.color = 0xFF000000.toInt()
        canvas.drawText("—Rema hacia la luz, Nerea. No mires atrás.", width / 2f, y, line)
        line.style = android.graphics.Paint.Style.FILL
        line.color = 0xFFFFFFFF.toInt()
        canvas.drawText("—Rema hacia la luz, Nerea. No mires atrás.", width / 2f, y, line)
    }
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
private fun filmTracks(): Tracks {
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

/**
 * ExoPlayer's stand-in: its place and length, ready, playing or paused, its [tracks] (a film's by default); pause and
 * play change which, and [onPause] tells; every other call does nothing.
 */
internal fun standInPlayer(case: PlayerCase = PlayerCase.FILM, tracks: Tracks = filmTracks(),
                           onPause: (Boolean) -> Unit = {}): ExoPlayer {
    val episode = case == PlayerCase.EPISODE
    val paused = booleanArrayOf(case == PlayerCase.PAUSED)
    return Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { proxy, method, args ->
        when (method.name) {
            "getCurrentPosition", "getContentPosition" -> if (episode) EPISODE_AT_MS else POSITION_MS
            "getDuration", "getContentDuration" -> if (episode) EPISODE_MS else LENGTH_MS
            "getBufferedPosition", "getContentBufferedPosition" -> (if (episode) EPISODE_AT_MS else POSITION_MS) + 20_000L
            "getTotalBufferedDuration" -> 20_000L
            "isPlaying", "getPlayWhenReady" -> !paused[0]
            "pause", "play" -> {
                paused[0] = method.name == "pause"
                onPause(paused[0])
                null
            }
            "isCurrentMediaItemSeekable" -> true
            "getPlaybackState" -> Player.STATE_READY
            "getCurrentTracks" -> tracks
            "getCurrentTimeline" -> Timeline.EMPTY
            "getPlaybackParameters" -> PlaybackParameters.DEFAULT
            "getVideoSize" -> VideoSize.UNKNOWN
            // Detalles técnicos: the 4K Dolby Vision copy and its Atmos track, as Media3 reports what plays
            "getVideoFormat" -> Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs("dvhe.08.06")
                .setWidth(3840).setHeight(1606).setFrameRate(23.976f).build()
            "getAudioFormat" -> Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC).setChannelCount(6)
                .setSampleRate(48_000).build()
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
