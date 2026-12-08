package com.vesper.tv.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Surface
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue as ScreenCue
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiSubs
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Season
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.serializer.toUUID
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** What a player run is asked to do (the intent's extras: tools/tvspike.py player and live). */
data class PlayerArgs(
    val item: String?,
    val case: String,
    val startS: Int,
    val seconds: Int,
    /** mode: preferredDisplayModeId before playing (as Kodi); surface: Surface.setFrameRate ALWAYS once the
     *  format is known; seamless: Media3's default; off: no switch. */
    val refresh: String,
    val overlay: String,
    val subs: String,
    val muted: Boolean,
    val channel: String?,
    val ass: String,
    /** Opened from a page or a card (OK on Reproducir, Seguir viendo...), never by the computer's intent. */
    val page: Boolean = false,
) {
    val live get() = case == "live"

    /**
     * Whether Jellyfin hears this play (player/PlayReports.kt): only real playback, the player opened from a page
     * ("free"). Never the spike's runs from the computer (tvspike.py player hdr|ass|dts|film24, the glass's video, live
     * TV): they play the household's titles from minute 5 to test decoders, and must leave their history untouched.
     */
    val reports get() = page && case == "free"

    fun json(): JSONObject = JSONObject().put("case", case).put("start_s", startS).put("seconds", seconds)
        .put("refresh", refresh).put("overlay", overlay).put("subs", subs).put("muted", muted).put("ass", ass)

    companion object {
        fun from(intent: Intent) = PlayerArgs(
            item = intent.getStringExtra("item"),
            case = intent.getStringExtra("case") ?: if (intent.getStringExtra("screen") == "live") "live" else "free",
            startS = intent.getIntExtra("start", 0),
            seconds = intent.getIntExtra("seconds", 0),
            refresh = intent.getStringExtra("refresh") ?: if (intent.getStringExtra("screen") == "live") "surface" else "mode",
            overlay = intent.getStringExtra("overlay") ?: "none",
            subs = intent.getStringExtra("subs") ?: "auto",
            muted = intent.getBooleanExtra("muted", false),
            channel = intent.getStringExtra("channel"),
            // libass on a canvas: its lines show in the TV's screencaps (8 December 2026), where the GL overlay's
            // never did; "gl" stays for a comparison
            ass = intent.getStringExtra("ass") ?: "canvas",
        )

        /**
         * OK on a card or a page: the file as it is, the display switched first, the controls over it, no auto-stop,
         * and Jellyfin hears it play.
         */
        fun play(id: UUID, startS: Int = 0) = PlayerArgs(id.toString(), "free", startS, 0, "mode", "osd", "auto", false,
            null, "canvas", page = true)
    }
}

/**
 * The platform's decoders first (and passthrough, which Media3 decides from the HDMI sink's
 * capabilities), then FFmpeg for what neither takes: DTS for a soundbar without DTS. Named here, not
 * found by reflection, so R8 keeps it.
 */
@OptIn(UnstableApi::class)
class VesperRenderers(context: Context) : DefaultRenderersFactory(context) {
    /** Retraso del audio (Sincronización), in µs: positive, the sound comes later than the picture. */
    @Volatile
    var audioDelayUs = 0L
    /** Retraso de los subtítulos, in µs: positive, the lines come later. */
    @Volatile
    var subtitleDelayUs = 0L

    // The player's clock is the sound's: told the sound is further on than it is, the picture goes ahead of it
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
        super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { DelayedSink(it) { audioDelayUs } }

    // The lines are worked out at a moment earlier or later than the picture's (libass's ASS draws with the frames)
    override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int,
                                    out: ArrayList<Renderer>) {
        val built = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
        built.mapTo(out) { DelayedText(it) { subtitleDelayUs } }
    }

    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
        eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
    ) {
        super.buildAudioRenderers(context, EXTENSION_RENDERER_MODE_OFF, mediaCodecSelector, enableDecoderFallback,
            audioSink, eventHandler, eventListener, out)
        out.add(FfmpegAudioRenderer(eventHandler, eventListener, audioSink))
    }
}

/** The sound's position told [delayUs] further on: the picture, which follows it, shows that much ahead of it. */
@OptIn(UnstableApi::class)
private class DelayedSink(sink: AudioSink, private val delayUs: () -> Long) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        val delay = delayUs()
        return if (position == AudioSink.CURRENT_POSITION_NOT_SET || delay == 0L) position else (position + delay).coerceAtLeast(0L)
    }
}

/** A subtitle renderer working out its lines [delayUs] before playback's moment: positive, they come later. */
@OptIn(UnstableApi::class)
private class DelayedText(renderer: Renderer, private val delayUs: () -> Long) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - delayUs(), elapsedRealtimeUs)

    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long): Long =
        super.getDurationToProgressUs(positionUs - delayUs(), elapsedRealtimeUs)
}

/** The Temporizador (Kodyfin's): at the end of what plays, or at a moment. */
sealed interface Sleep {
    /** At the end of [item]: the next episode does not follow. */
    data class AtEnd(val item: UUID) : Sleep
    /** At [atMs] (SystemClock.elapsedRealtime), [minutes] after it was set: episodes that follow go on meanwhile. */
    data class At(val atMs: Long, val minutes: Int) : Sleep
}

/**
 * One player run: a Jellyfin file played as it is (or a Pluto TV channel), with everything the risks turn on written
 * down: the decoders, the HDR format, whether the sound passes through or is decoded and into what, the display's mode
 * changes and the frames around them, the ASS renderer, drops, stalls, errors. At the end one VESPER_RESULT "player"
 * for tools/tvspike.py. Jellyfin hears the app's own plays ([PlayerArgs.reports]: Start, Progress, Stopped, through
 * [PlayReporter]); the spike's runs and live TV never reach it.
 */
@OptIn(UnstableApi::class)
class Playback(private val activity: ComponentActivity, val args: PlayerArgs) {
    val view: PlayerView = PlayerView(activity).apply {
        useController = false
        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
        keepScreenOn = true
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** Compose reads it: null while playing, then a one-line verdict. */
    var finished by mutableStateOf<String?>(null)
        private set

    /** What plays, as the controls and the pause screen draw it: once the server has answered. */
    var nowPlaying by mutableStateOf<NowPlaying?>(null)
        private set

    /** Paused by anyone (the controls, a media key, the audio focus): playWhenReady's opposite. */
    var paused by mutableStateOf(false)
        private set

    /** The first frame is on screen: the controls may show. */
    var started by mutableStateOf(false)
        private set

    /** One more each time the tracks or their selection change: the panel lists them again. */
    var trackChanges by mutableIntStateOf(0)
        private set

    /** The episode after this one, once the server has said (null for a film, the last one, or not yet). */
    var next by mutableStateOf<Episode?>(null)
        private set

    /** An episode with one after it came to its end: the controls play the next or leave. */
    var ended by mutableStateOf(false)
        private set

    /** Episodes that followed by themselves, with no key since: the third asks ¿Sigues ahí? (Kodyfin's). */
    var chain by mutableIntStateOf(0)

    /** The Temporizador, null while off. It lives as long as this player. */
    var sleep by mutableStateOf<Sleep?>(null)
        private set

    /** A minute is left of the Temporizador's minutes: any key keeps watching. */
    var sleepWarning by mutableStateOf(false)
        private set

    /** The Temporizador went off: the picture fades to black, then playback stops and the device sleeps. */
    var sleeping by mutableStateOf(false)
        private set

    private var sleepJob: Job? = null

    /** Sincronización: the sound's and the subtitles' delays, in ms (positive, later than the picture). */
    var audioDelayMs by mutableIntStateOf(0)
        private set
    var subtitleDelayMs by mutableIntStateOf(0)
        private set
    private var renderers: VesperRenderers? = null

    /** The sound leaves encoded, for the soundbar to decode (Media3's verdict as the track opened). */
    var passthrough by mutableStateOf(false)
        private set

    val player: ExoPlayer? get() = exo

    private val app = VesperApp.of(activity)
    private val scope = MainScope()

    /** Jellyfin hears this play (Start, Progress, Stopped): the app's own plays alone, never the spike's runs. */
    private val reporter: PlayReporter? =
        if (args.reports) PlayReporter(offer = { app.reports.offer(it) }, clock = SystemClock::elapsedRealtime) else null
    /** The file's own audio and subtitle streams as Jellyfin lists them: the reports say their indexes. */
    private var serverAudio: List<StreamIndexes.ServerTrack> = emptyList()
    private var serverSubtitles: List<StreamIndexes.ServerTrack> = emptyList()

    /** Subtítulos traducidos con IA: offered in the panel, started by the rule where Spanish is missing. */
    val aiSubs = AiSubtitles(app, scope, position = { exo?.currentPosition?.div(1000.0) }, turnOn = { aiSubtitlesOn(picked = false) })
    /** Where the translation's lines show: a subtitle view of its own over the player's, in the picture's frame. */
    private var aiView: SubtitleView? = null
    private var aiShowing: Job? = null
    /** The file's tracks were chosen as they became known (once a file). */
    private var tracksChosen = false
    /** The subtitles were picked in the panel in this file: another audio no longer changes them. */
    private var subsPicked = false

    /** Ajustes › Reproducción, read as each choice is made. */
    val settings = PlaySettings(activity)
    /** The skips' memory: each series' binge and its last episode that ended. */
    val skips = SkipMemory(activity)
    /** What each series was watched with (Recordar audio y subtítulos por serie). */
    private val seriesTracks = SeriesTracks(File(activity.filesDir, SERIES_FILE))
    private val t0 = SystemClock.elapsedRealtime()
    private val events = JSONArray()
    private val report = JSONObject()
    private val errors = JSONArray()
    private val modeChanges = JSONArray()
    private var exo: ExoPlayer? = null
    private var ass: AssHandler? = null
    private var display: DisplayWatch? = null
    private var stopped = false
    private var fps = 0f
    private var modeRequested = false
    private var surfaceRateSet = false
    private var firstFrameAt = -1L
    private var firstFrames = 0
    private var videoFormatChanges = 0
    private var bufferingSince = -1L
    private var bufferings = 0
    private var bufferingMs = 0L
    private var wasReady = false
    private var underruns = 0
    private var textSelected = false
    private var swapping = false
    private var seasonsKept: List<Season>? = null
    private val episodesKept = mutableMapOf<UUID, List<Episode>>()
    private var discontinuityLow = Long.MAX_VALUE
    private var discontinuityHigh = Long.MIN_VALUE

    private fun now() = SystemClock.elapsedRealtime() - t0

    private fun mark(event: String, detail: Any? = null) {
        events.put(JSONObject().put("t", now()).put("e", event).apply { detail?.let { put("d", it) } })
        Out.i("player: +${now()} ms $event${detail?.let { " $it" } ?: ""}")
    }

    fun start() {
        display = DisplayWatch(activity) { mode, _ -> onModeChange(mode) }
        scope.launch {
            runCatching { begin() }.onFailure { error ->
                // Leaving the player cancels its work: no failure (it logged one as each run ended)
                if (error is CancellationException) return@onFailure
                Out.failure("player: failed", error)
                errors.put(error.javaClass.simpleName)
                mark("failed", error.javaClass.simpleName)
                stop("failed")
            }
        }
    }

    private suspend fun begin() {
        mark("start", args.case)
        report.put("args", args.json())
        report.put("device", DeviceReport.json(activity))
        report.put("audio_route", AudioReport.json(activity))
        display?.current()?.let { report.put("mode_before", it.json()) }
        val source = if (args.live) liveSource() else jellyfinSource()
        fps = source.fps
        if (args.refresh == "mode" && fps > 0f) switchFirst(fps)
        build(source)
        ticks()
    }

    private class Source(val uri: String, val mime: String?, val headers: Map<String, String>, val fps: Float,
                         val subtitles: List<MediaItem.SubtitleConfiguration> = emptyList())

    // Jellyfin writes ids without dashes (32 hex characters), which UUID.fromString refuses: the SDK's
    // toUUID takes both forms (every player run failed so on the TV, 8 December 2026)
    private suspend fun jellyfinSource(id: UUID = (args.item ?: error("no item")).toUUID()): Source {
        val server = app.server() ?: error("no server configured")
        val item = withContext(Dispatchers.IO) {
            seriesTracks.load()
            server.item(id)
        }
        val source = item.mediaSources?.firstOrNull() ?: error("no media source")
        val streams = source.mediaStreams.orEmpty()
        val video = streams.firstOrNull { it.type == MediaStreamType.VIDEO }
        val audios = streams.filter { it.type == MediaStreamType.AUDIO }
        val audio = audios.firstOrNull { it.index == source.defaultAudioStreamIndex } ?: audios.firstOrNull()
        val texts = streams.filter { it.type == MediaStreamType.SUBTITLE }
        // The reports' indexes: the file's own streams (an external subtitle file is none of the file's)
        serverAudio = audios.filter { !it.isExternal }.map(::serverTrack)
        serverSubtitles = texts.filter { !it.isExternal }.map(::serverTrack)
        val now = server.nowPlaying(item)
        nowPlaying = now
        reported {
            reporter?.begin(ReportedTitle(item.id, source.id, source.runTimeTicks ?: item.runTimeTicks,
                Segments.creditsAt(now.segments, (item.runTimeTicks ?: 0L) / 10_000L)))
        }
        hideAi()
        aiSubs.reset(nowPlaying)
        tracksChosen = false
        subsPicked = false
        // Each title starts in sync, or with what its series was watched with
        seriesChoice().let { kept ->
            setAudioDelay(kept?.audioDelayMs ?: 0)
            setSubtitleDelay(kept?.subtitleDelayMs ?: 0)
        }
        next = null
        if (item.type == BaseItemKind.EPISODE) scope.launch {
            next = runCatching { withContext(Dispatchers.IO) { server.nextEpisode(item) } }
                .onFailure { if (it !is CancellationException) Out.failure("player: next episode", it) }.getOrNull()
        }
        report.put("item", JSONObject()
            .put("type", item.type.toString()).put("container", source.container ?: "")
            .put("size_mb", (source.size ?: 0L) / 1_000_000)
            .put("video", video?.let { streamJson(it) })
            .put("audio", audio?.let { streamJson(it) })
            .put("audio_tracks", audios.size)
            .put("subtitles", JSONArray(texts.map { streamJson(it) }))
            .put("user_data_before", JSONObject()
                .put("position_ticks", item.userData?.playbackPositionTicks ?: 0L)
                .put("played", item.userData?.played ?: false)
                .put("play_count", item.userData?.playCount ?: 0)))
        // An external ASS file comes from the documented subtitle route, the token in the header only
        val external = texts.firstOrNull { it.isExternal && (it.codec ?: "").lowercase() in setOf("ass", "ssa") }
        val subtitles = if (args.subs == "ass" && external != null && texts.none { !it.isExternal && isAss(it) }) {
            listOf(MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(
                "${server.config.server}/Videos/${item.id}/${source.id}/Subtitles/${external.index}/Stream.ass"))
                .setMimeType(MimeTypes.TEXT_SSA).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())
        } else emptyList()
        return Source(server.streamUrl(item, source), null, mapOf("Authorization" to server.authorization),
            (video?.realFrameRate ?: video?.averageFrameRate ?: 0f), subtitles)
    }

    private fun isAss(stream: MediaStream) = (stream.codec ?: "").lowercase() in setOf("ass", "ssa")

    private fun serverTrack(stream: MediaStream) = StreamIndexes.ServerTrack(stream.index, stream.language, stream.title, stream.codec)

    /** Where playback is, as the reports say it: the position, the length, a pause, Jellyfin's indexes of the tracks. */
    private fun moment(player: ExoPlayer, tracks: Tracks = player.currentTracks) = Moment(
        positionMs = player.currentPosition.coerceAtLeast(0L),
        durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L,
        paused = !player.playWhenReady,
        audio = streamIndex(tracks, C.TRACK_TYPE_AUDIO, serverAudio),
        subtitle = streamIndex(tracks, C.TRACK_TYPE_TEXT, serverSubtitles),
    )

    /** Jellyfin's index of the track of [type] that plays: -1 for none (the translation's lines too), null when unknown. */
    private fun streamIndex(tracks: Tracks, type: Int, server: List<StreamIndexes.ServerTrack>): Int? {
        if (tracks.groups.isEmpty()) return null
        val groups = tracks.groups.filter { it.type == type }
        val played = groups.mapNotNull { group ->
            StreamIndexes.orderOf(group.mediaTrackGroup.id)?.let { order ->
                val format = group.getTrackFormat(0)
                StreamIndexes.PlayerTrack(order, format.language, format.label, format.sampleMimeType, format.codecs)
            }
        }
        val selected = groups.firstOrNull { it.isSelected }
        return StreamIndexes.reported(server, played, selected?.let { StreamIndexes.orderOf(it.mediaTrackGroup.id) }, selected != null)
    }

    /** A report made: a fault in making one is logged, and playback goes on. */
    private inline fun reported(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.failure("report: not made", e)
        }
    }

    private fun streamJson(stream: MediaStream): JSONObject = JSONObject()
        .put("index", stream.index).put("codec", stream.codec ?: "").put("profile", stream.profile ?: "")
        .put("language", stream.language ?: "").put("default", stream.isDefault).put("external", stream.isExternal)
        .put("channels", stream.channels ?: 0).put("layout", stream.channelLayout ?: "")
        .put("width", stream.width ?: 0).put("height", stream.height ?: 0)
        .put("fps", (stream.realFrameRate ?: 0f).toDouble()).put("bit_depth", stream.bitDepth ?: 0)
        .put("range", stream.videoRange?.toString() ?: "").put("range_type", stream.videoRangeType?.toString() ?: "")
        .put("title", stream.title ?: "")

    private suspend fun liveSource(): Source {
        val started = SystemClock.elapsedRealtime()
        val session = Pluto.boot(app.http)
        val channels = Pluto.channels(app.http, session)
        val wanted = args.channel
        val channel = (wanted?.let { name -> channels.firstOrNull { it.name.contains(name, ignoreCase = true) } }
            ?: channels.firstOrNull()) ?: error("Pluto TV listed no channel")
        report.put("live", JSONObject().put("service", "pluto").put("channels", channels.size)
            .put("channel", channel.name).put("number", channel.number)
            .put("boot_and_list_ms", SystemClock.elapsedRealtime() - started))
        mark("pluto channel", "${channel.number} ${channel.name}")
        return Source(Pluto.stream(channel, session), MimeTypes.APPLICATION_M3U8, mapOf("User-Agent" to Pluto.AGENT), 0f)
    }

    /** Kodi's way: the display switched before the first frame, and its change awaited. */
    private suspend fun switchFirst(rate: Float) {
        val watch = display ?: return
        val current = watch.current() ?: return
        val chosen = DisplayModes.choose(watch.modes(), current, rate)
        if (chosen == null) {
            mark("mode kept", "${current.refresh} Hz suits $rate fps")
            return
        }
        mark("mode requested", chosen.json())
        modeRequested = true
        activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = chosen.id }
        val reached = watch.await(chosen.id, 8000)
        mark(if (reached) "mode reached" else "mode not reached in 8 s")
    }

    private fun build(source: Source) {
        val headers = source.headers.filterKeys { it != "User-Agent" }
        val http = OkHttpDataSource.Factory(app.http)
            .setUserAgent(source.headers["User-Agent"] ?: USER_AGENT)
            .setDefaultRequestProperties(headers)
        val dataSources = DefaultDataSource.Factory(activity, http)
        val renderType = if (args.ass == "canvas") AssRenderType.OVERLAY_CANVAS else AssRenderType.OVERLAY_OPEN_GL
        val assHandler = AssHandler(renderType)
        val parsers = AssSubtitleParserFactory(assHandler)
        val mediaSources = DefaultMediaSourceFactory(dataSources, DefaultExtractorsFactory().withAssMkvSupport(parsers, assHandler))
        mediaSources.setSubtitleParserFactory(parsers)
        val renderers = VesperRenderers(activity).also { factory ->
            factory.setEnableDecoderFallback(true)
            factory.audioDelayUs = audioDelayMs * 1000L
            factory.subtitleDelayUs = subtitleDelayMs * 1000L
            this.renderers = factory
        }
        val player = ExoPlayer.Builder(activity)
            .setMediaSourceFactory(mediaSources)
            .setRenderersFactory(renderers.withAssSupport(assHandler))
            .setTrackSelector(DefaultTrackSelector(activity))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        view.subtitleView?.withAssSupport(assHandler)
        view.subtitleView?.let(::styleSubtitles)
        aiView = SubtitleView(activity).also { lines ->
            styleSubtitles(lines)
            // Placed as the player's own lines are, in the picture's frame, over them
            val frame: ViewGroup = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: view
            frame.addView(lines, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        assHandler.init(player)
        ass = assHandler
        exo = player
        player.setVideoChangeFrameRateStrategy(if (args.refresh == "seamless")
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, args.muted)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, args.subs == "none")
            .build()
        player.addAnalyticsListener(listener)
        view.player = player
        val item = MediaItem.Builder().setUri(source.uri)
            .apply { source.mime?.let { setMimeType(it) } }
            .setSubtitleConfigurations(source.subtitles)
            .build()
        player.setMediaItem(item, args.startS * 1000L)
        player.prepare()
        player.playWhenReady = true
        mark("prepare", if (args.live) "hls" else "static file")
    }

    private val listener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                               initializedTimestampMs: Long, initializationDurationMs: Long) {
            report.put("video_decoder", decoderName)
            mark("video decoder", "$decoderName in $initializationDurationMs ms")
        }

        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                               initializedTimestampMs: Long, initializationDurationMs: Long) {
            report.put("audio_decoder", decoderName)
            mark("audio decoder", "$decoderName in $initializationDurationMs ms")
        }

        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
                                               decoderReuseEvaluation: DecoderReuseEvaluation?) {
            videoFormatChanges++
            val json = formatJson(format)
            if (!report.has("video_format")) report.put("video_format", json)
            mark("video format", json)
            if (args.refresh == "surface" && !surfaceRateSet) {
                val rate = format.frameRate.takeIf { it > 0f } ?: fps
                if (rate > 0f) setSurfaceRate(rate)
            }
        }

        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
                                               decoderReuseEvaluation: DecoderReuseEvaluation?) {
            val json = formatJson(format)
            if (!report.has("audio_format")) report.put("audio_format", json)
            mark("audio format", json)
        }

        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            val json = JSONObject()
                .put("encoding", AudioReport.encodingName(audioTrackConfig.encoding))
                .put("passthrough", (audioTrackConfig.encoding !in PCM).also { passthrough = it })
                .put("sample_rate", audioTrackConfig.sampleRate)
                .put("channel_mask", audioTrackConfig.channelConfig)
                .put("tunneling", audioTrackConfig.tunneling)
                .put("offload", audioTrackConfig.offload)
                .put("buffer_bytes", audioTrackConfig.bufferSize)
            report.put("audio_track", json)
            mark("audio track", json)
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            firstFrames++
            if (firstFrameAt < 0) {
                firstFrameAt = now()
                report.put("first_frame_ms", firstFrameAt)
            }
            started = true
            mark("first frame", firstFrames)
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            mark("dropped", "$droppedFrames in $elapsedMs ms")
        }

        override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long,
                                     elapsedSinceLastFeedMs: Long) {
            underruns++
        }

        override fun onPlayWhenReadyChanged(eventTime: AnalyticsListener.EventTime, playWhenReady: Boolean, reason: Int) {
            paused = !playWhenReady
            exo?.let { player -> reported { reporter?.changed(moment(player), if (playWhenReady) "resume" else "pause") } }
        }

        // The play starts for Jellyfin as it first plays: a file that never does counts no play
        override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
            if (isPlaying && !stopped) exo?.let { player -> reported { reporter?.playing(moment(player)) } }
        }

        override fun onPositionDiscontinuity(eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo,
                                             newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) exo?.let { player -> reported { reporter?.changed(moment(player), "seek") } }
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> if (wasReady) {
                    bufferings++
                    bufferingSince = now()
                    mark("stall")
                }
                Player.STATE_READY -> {
                    if (bufferingSince >= 0) bufferingMs += now() - bufferingSince
                    bufferingSince = -1
                    if (!wasReady) mark("ready")
                    wasReady = true
                }
                Player.STATE_ENDED -> when {
                    // The Temporizador at the end of this one: no next episode, the device to sleep
                    sleepsAfter(nowPlaying?.title?.id) -> goToSleep("the end")
                    args.overlay == "osd" && next != null -> ended = true
                    else -> stop("ended")
                }
            }
        }

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
            // The code's name only: a message may carry an address (and Pluto's carry the session's token)
            errors.put(error.errorCodeName)
            mark("error", error.errorCodeName)
            Out.failure("player: error ${error.errorCodeName}", error)
            if (args.live && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exo?.seekToDefaultPosition()
                exo?.prepare()
            } else {
                stop("error")
            }
        }

        override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
            Out.failure("player: video codec error", videoCodecError)
            errors.put("video codec: " + videoCodecError.javaClass.simpleName)
            mark("video codec error", videoCodecError.javaClass.simpleName)
        }

        override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
            Out.failure("player: audio sink error", audioSinkError)
            errors.put("audio sink: " + audioSinkError.javaClass.simpleName)
            mark("audio sink error", audioSinkError.javaClass.simpleName)
        }

        override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
            val selected = JSONArray()
            for (group in tracks.groups) {
                for (index in 0 until group.length) {
                    if (group.isTrackSelected(index)) {
                        val format = group.getTrackFormat(index)
                        selected.put("${trackType(group.type)}:${format.sampleMimeType}:${format.codecs ?: ""}:${format.language ?: ""}")
                    }
                }
            }
            report.put("selected_tracks", selected)
            if (args.subs == "ass" && !textSelected) selectAss(tracks)
            // Once a file, as its tracks are known: its audio, its subtitles and whether the translation starts
            if (!tracksChosen && tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }) {
                tracksChosen = true
                chooseTracks(tracks)
            }
            trackChanges++
            // Another audio or subtitles (the panel, the translation, the rules as the file opened): Jellyfin hears it
            exo?.let { player -> reported { reporter?.tracks(moment(player, tracks)) } }
        }
    }

    /**
     * The full ASS/SSA track, chosen over whatever the file marks as default. Media3 hands an embedded
     * one over already parsed (application/x-media3-cues, its codecs text/x-ssa), and an anime's default
     * track is often the forced one, only the signs on screen ("Castellano [Forzado]"): picked, it
     * showed nothing for a minute of dialogue (the TV, 8 December 2026). Kodyfin's rule: a forced track
     * is never the subtitles.
     */
    private fun selectAss(tracks: Tracks) {
        val player = exo ?: return
        val candidates = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
            (0 until group.length).map { group to it }
        }.filter { (group, index) -> isSsa(group.getTrackFormat(index)) }
        val (group, index) = candidates.firstOrNull { (group, index) -> !isForced(group.getTrackFormat(index)) }
            ?: candidates.firstOrNull() ?: return
        textSelected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        val format = group.getTrackFormat(index)
        mark("ass track selected", "${format.language ?: ""} ${format.label ?: ""}".trim())
    }

    /**
     * A file's tracks as they become known (Ajustes › Reproducción): the audio its series was last watched
     * with, else Ajustes' language; the subtitles the series was watched with, else Ajustes' mode (the rule by
     * default, Kodyfin's: Spanish when the audio is in another language, with Spanish audio only the forced
     * ones); and, where they want Spanish and the file has none, the translation by itself (Traducir con IA si
     * faltan). The panel's choices come after.
     */
    private fun chooseTracks(tracks: Tracks) {
        val player = exo ?: return
        val remembered = seriesChoice()
        val audios = trackChoices(tracks, C.TRACK_TYPE_AUDIO)
        val infos = audios.map { it.info }
        val wanted = (remembered?.audio?.let { SeriesMemory.audioIn(it, infos) }
            ?: TrackRules.audioFor(settings.audio.language, infos))?.let { audios[it] }
        if (wanted != null && !wanted.selected) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(wanted.group.mediaTrackGroup, wanted.index)).build()
            mark("audio", "${TrackRules.language(wanted.info) ?: "?"}, ${if (remembered?.audio != null) "the series'" else "ajustes"}")
        }
        val audio = wanted?.info ?: selectedAudio(tracks)
        val language = audio?.let { TrackRules.language(it) }
        if (args.subs != "auto") {
            aiSubs.tracksKnown(language, false)
            return
        }
        val texts = trackChoices(tracks, C.TRACK_TYPE_TEXT)
        val wantsSpanish = when (val pick = remembered?.subtitles?.let { SeriesMemory.subtitleIn(it, texts.map { t -> t.info }) }) {
            SubtitlePick.Off -> {
                setSubtitles(null, "the series'")
                false
            }
            is SubtitlePick.Track -> {
                setSubtitles(texts[pick.index], "the series'")
                false
            }
            // The translation the series was watched with, where the file has no full Spanish track
            SubtitlePick.Ai -> {
                bySettings(audio, texts)
                true
            }
            null -> bySettings(audio, texts)
        }
        aiSubs.tracksKnown(language, wantsSpanish && settings.aiSubtitles)
    }

    /** The subtitles Ajustes' mode gives [audio]; whether the mode wants Spanish (the rule and Español siempre). */
    private fun bySettings(audio: TrackInfo?, texts: List<TrackChoice>): Boolean {
        val mode = settings.subtitles
        setSubtitles(TrackRules.subtitleFor(mode, audio, texts.map { it.info })?.let { texts[it] }, mode.name.lowercase())
        return mode == SubtitleMode.RULE || mode == SubtitleMode.ALWAYS
    }

    /** These subtitles on screen, or none. */
    private fun setSubtitles(choice: TrackChoice?, why: String) {
        val player = exo ?: return
        textSelected = true
        player.trackSelectionParameters = if (choice == null) {
            player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        } else {
            player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index)).build()
        }
        val what = choice?.let { "${it.info.language ?: ""} ${if (TrackRules.forced(it.info)) "forced" else "full"}".trim() } ?: "none"
        mark("subtitles", "$what, $why")
    }

    /**
     * Another audio picked in the panel while the subtitles are still the ones that set themselves: they follow
     * the new language (Spanish ones come with Japanese audio, only the forced ones with Spanish audio), and the
     * translation with them.
     */
    private fun audioPicked(audio: TrackInfo) {
        if (args.subs != "auto" || subsPicked || seriesChoice()?.subtitles != null) return
        val tracks = exo?.currentTracks ?: return
        val language = TrackRules.language(audio)
        val mode = settings.subtitles
        val wants = (mode == SubtitleMode.RULE || mode == SubtitleMode.ALWAYS) && settings.aiSubtitles
        // The translation on screen still suits audio that is not Spanish
        if (aiSubs.row.on && wants && AiSubs.startsByItself(language)) return
        aiOff()
        bySettings(audio, trackChoices(tracks, C.TRACK_TYPE_TEXT))
        aiSubs.tracksKnown(language, wants)
    }

    /** Retraso del audio (Sincronización), at once: positive, the sound later than the picture. */
    fun setAudioDelay(ms: Int) {
        audioDelayMs = ms.coerceIn(-Delays.MAX_MS, Delays.MAX_MS)
        renderers?.audioDelayUs = audioDelayMs * 1000L
    }

    /** Retraso de los subtítulos, at once: the player's lines and the translation's. */
    fun setSubtitleDelay(ms: Int) {
        subtitleDelayMs = ms.coerceIn(-Delays.MAX_MS, Delays.MAX_MS)
        renderers?.subtitleDelayUs = subtitleDelayMs * 1000L
    }

    /** Sincronización closed: the delays it left are kept for the series, as its tracks are. */
    fun delaysSettled() {
        val audio = audioDelayMs
        val subtitles = subtitleDelayMs
        val kept = seriesChoice()
        if ((kept?.audioDelayMs ?: 0) == audio && (kept?.subtitleDelayMs ?: 0) == subtitles) return
        mark("delays", "audio $audio ms, subtitles $subtitles ms")
        val at = System.currentTimeMillis()
        rememberPick { (it ?: SeriesChoice(null, null, at)).copy(audioDelayMs = audio, subtitleDelayMs = subtitles, savedMs = at) }
    }

    /** The series' choices, while Ajustes keeps them and an episode plays. */
    private fun seriesChoice(): SeriesChoice? =
        if (settings.rememberSeries) nowPlaying?.seriesId?.let { seriesTracks.get(it.toString()) } else null

    /** A pick in the panel, kept for the series while Ajustes says so. */
    private fun rememberPick(change: (SeriesChoice?) -> SeriesChoice) {
        if (!settings.rememberSeries) return
        val series = nowPlaying?.seriesId?.toString() ?: return
        scope.launch(Dispatchers.IO) { seriesTracks.change(series, change) }
    }

    /** The audio track playing, as the rules read it. */
    private fun selectedAudio(tracks: Tracks): TrackInfo? =
        tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.let { group ->
            (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let { infoOf(group.getTrackFormat(it)) }
        }

    /** A track the panel lists: what it is, where Media3 keeps it, and whether it plays. */
    class TrackChoice(val info: TrackInfo, val group: Tracks.Group, val index: Int, val selected: Boolean)

    /** The tracks of a [type] the device can play, in the file's order. */
    fun trackChoices(type: Int): List<TrackChoice> = exo?.let { trackChoices(it.currentTracks, type) }.orEmpty()

    private fun trackChoices(tracks: Tracks, type: Int): List<TrackChoice> = tracks.groups.filter { it.type == type }
        .flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
                TrackChoice(infoOf(group.getTrackFormat(index)), group, index, group.isTrackSelected(index))
            }
        }

    /** The panel's pick: this track plays, its type on. */
    fun choose(choice: TrackChoice) {
        val player = exo ?: return
        textSelected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(choice.group.type, false)
            .setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
            .build()
        mark("track chosen", "${trackType(choice.group.type)} ${choice.info.language ?: ""}".trim())
        val at = System.currentTimeMillis()
        when (choice.group.type) {
            C.TRACK_TYPE_TEXT -> {
                subsPicked = true
                aiOff()
                val mark = SubtitleMark(off = false, language = TrackRules.language(choice.info), forced = TrackRules.forced(choice.info))
                rememberPick { (it ?: SeriesChoice(null, null, at)).copy(subtitles = mark, savedMs = at) }
            }
            C.TRACK_TYPE_AUDIO -> {
                val audios = trackChoices(C.TRACK_TYPE_AUDIO)
                val place = audios.indexOfFirst { it.group.mediaTrackGroup == choice.group.mediaTrackGroup && it.index == choice.index }
                val mark = SeriesMemory.mark(choice.info, place, audios.size)
                rememberPick { (it ?: SeriesChoice(null, null, at)).copy(audio = mark, savedMs = at) }
                audioPicked(choice.info)
            }
        }
    }

    /** Subtitles off (the panel's Desactivados). */
    fun subtitlesOff() {
        val player = exo ?: return
        textSelected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        mark("subtitles off")
        aiOff()
        subsPicked = true
        val at = System.currentTimeMillis()
        val mark = SubtitleMark(off = true, language = null, forced = false)
        rememberPick { (it ?: SeriesChoice(null, null, at)).copy(subtitles = mark, savedMs = at) }
    }

    /**
     * The translated subtitles on screen (the panel's row, [picked], or the rule's start): the player's own
     * lines go, and the translation's show at the player's position, from the first one done.
     */
    fun aiSubtitlesOn(picked: Boolean = true) {
        val player = exo ?: return
        textSelected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        aiSubs.start()
        showAi()
        mark("ai subtitles on", if (picked) "picked" else "by itself")
        if (picked) {
            subsPicked = true
            val at = System.currentTimeMillis()
            val mark = SubtitleMark(off = false, language = AiSubs.LANGUAGE, forced = false, ai = true)
            rememberPick { (it ?: SeriesChoice(null, null, at)).copy(subtitles = mark, savedMs = at) }
        }
    }

    /** Another track picked, or none: the translation stops asking and its lines go. */
    private fun aiOff() {
        if (!aiSubs.row.on) return
        aiSubs.stop()
        hideAi()
        mark("ai subtitles off")
    }

    /**
     * The translation's lines at the player's position: changed as a cue starts or ends, and looked at every
     * quarter of a second at most (a seek, a pause, lines newly translated).
     */
    private fun showAi() {
        aiShowing?.cancel()
        aiShowing = scope.launch {
            var last: String? = null
            while (true) {
                val player = exo ?: break
                // Retraso de los subtítulos moves these lines too
                val at = (player.currentPosition - subtitleDelayMs) / 1000.0
                val cues = aiSubs.cues
                val text = AiSubs.textAt(cues, aiSubs.shown, at)
                if (text != last) {
                    last = text
                    aiView?.setCues(text?.let { listOf(ScreenCue.Builder().setText(it).build()) } ?: emptyList())
                }
                val next = if (player.isPlaying) AiSubs.nextChange(cues, at)?.let { (it * 1000).toLong() } else null
                delay((next ?: AI_LOOK_MS).coerceIn(AI_MIN_MS, AI_LOOK_MS))
            }
        }
    }

    private fun hideAi() {
        aiShowing?.cancel()
        aiShowing = null
        aiView?.setCues(emptyList())
    }

    /** The household's subtitles (Kodyfin's): white Inter with a thin outline and no band, 44 px at 1080p. */
    private fun styleSubtitles(lines: SubtitleView) {
        val face = runCatching { Typeface.create(activity.resources.getFont(R.font.inter_variable), 500, false) }.getOrNull()
        lines.setStyle(CaptionStyleCompat(AndroidColor.WHITE, AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, AndroidColor.BLACK, face))
        lines.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, SUBTITLE_PX * activity.resources.displayMetrics.heightPixels / 1080f)
    }

    /** The subtitles on screen are ASS, which libass draws with each frame: no delay moves them. */
    fun assOnScreen(): Boolean = exo?.currentTracks?.groups.orEmpty().any { group ->
        group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { group.isTrackSelected(it) && isSsa(group.getTrackFormat(it)) }
    }

    /** Whether any subtitles show. */
    fun subtitlesOn(): Boolean = exo?.currentTracks?.groups.orEmpty().any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }

    private fun infoOf(format: Format) = TrackInfo(format.language, format.label, format.channelCount.coerceAtLeast(0),
        format.sampleMimeType, format.selectionFlags and C.SELECTION_FLAG_FORCED != 0)

    private fun isSsa(format: Format) = format.sampleMimeType == MimeTypes.TEXT_SSA || format.codecs == MimeTypes.TEXT_SSA

    private fun isForced(format: Format) =
        format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || FORCED_WORDS.containsMatchIn(format.label ?: "")

    private fun setSurfaceRate(rate: Float) {
        val surface: Surface = (view.videoSurfaceView as? SurfaceView)?.holder?.surface ?: return
        if (!surface.isValid) return
        surfaceRateSet = true
        surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS)
        mark("surface frame rate", rate)
    }

    /** A mode change while it plays: the frames in the 3 s after it say whether the picture went on. */
    private fun onModeChange(mode: ModeInfo) {
        val counters = exo?.videoDecoderCounters
        val renderedBefore = counters?.renderedOutputBufferCount ?: 0
        val droppedBefore = counters?.droppedBufferCount ?: 0
        val change = JSONObject().put("t", now()).put("mode", mode.json()).put("playing", exo?.isPlaying ?: false)
        modeChanges.put(change)
        mark("display mode", mode.json())
        if (exo == null || stopped) return
        scope.launch {
            delay(3000)
            val after = exo?.videoDecoderCounters ?: return@launch
            change.put("rendered_next_3s", after.renderedOutputBufferCount - renderedBefore)
                .put("dropped_next_3s", after.droppedBufferCount - droppedBefore)
                .put("errors_since", errors.length())
        }
    }

    private suspend fun ticks() {
        while (!stopped) {
            delay(1000)
            val player = exo ?: continue
            if (args.live) trackDiscontinuities(player)
            if (!stopped) reported { reporter?.tick(moment(player)) }
            if (firstFrameAt < 0 && now() > 45_000) {
                stop("no picture in 45 s")
            } else if (args.seconds > 0 && firstFrameAt >= 0 && now() - firstFrameAt >= args.seconds * 1000L) {
                stop("time")
            }
        }
    }

    /** HLS live: the stitched ad breaks are EXT-X-DISCONTINUITY tags; their sequence numbers as they pass. */
    private fun trackDiscontinuities(player: ExoPlayer) {
        val manifest = player.currentManifest as? HlsManifest ?: return
        val playlist = manifest.mediaPlaylist
        val newest = playlist.discontinuitySequence + (playlist.segments.lastOrNull()?.relativeDiscontinuitySequence ?: 0)
        val oldest = playlist.discontinuitySequence.toLong()
        discontinuityLow = minOf(discontinuityLow, oldest)
        discontinuityHigh = maxOf(discontinuityHigh, newest.toLong())
    }

    /**
     * The next episode in this same player: the display stays in its mode unless the next one's rate
     * differs, so no HDMI resync comes between episodes. [auto] when it followed by itself.
     */
    fun playNext(auto: Boolean) {
        play(next ?: return, auto)
    }

    /** Another episode of the series, picked in Episodios: in this same player too. */
    fun playEpisode(episode: Episode) = play(episode, auto = false)

    private fun play(episode: Episode, auto: Boolean) {
        // The card's count and the end can both ask: the first one plays it
        if (stopped || swapping) return
        swapping = true
        chain = if (auto) chain + 1 else 0
        // A next episode begun before goes on where it was left (Netflix's)
        val startMs = if (!episode.played) episode.resumeSeconds * 1000L else 0L
        scope.launch {
            runCatching { swap(episode.id, startMs) }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                Out.failure("player: next failed", error)
                stop("failed")
            }
            swapping = false
        }
    }

    private suspend fun swap(id: UUID, startMs: Long) {
        val player = exo ?: return
        // The one that played ends for Jellyfin before the next one starts
        reported { reporter?.end(moment(player), failed = false) }
        mark("next episode", if (chain > 0) "by itself, $chain in a row" else "asked")
        // At the end of the one that played: it goes with it (its minutes go on)
        if (sleep is Sleep.AtEnd) setSleepTimer(null)
        ended = false
        started = false
        textSelected = false
        val source = jellyfinSource(id)
        if (args.refresh == "mode" && source.fps > 0f && kotlin.math.abs(source.fps - fps) > .01f) switchFirst(source.fps)
        fps = source.fps
        player.setMediaItem(MediaItem.Builder().setUri(source.uri).setSubtitleConfigurations(source.subtitles).build(), startMs)
        player.prepare()
        player.playWhenReady = true
    }

    /** Sets the Temporizador (null turns it off); the minutes count from now, a warning a minute before. */
    fun setSleepTimer(value: Sleep?) {
        sleepJob?.cancel()
        sleepJob = null
        sleepWarning = false
        sleep = value
        mark("sleep timer", when (value) {
            null -> "off"
            is Sleep.AtEnd -> "at the end"
            is Sleep.At -> "${value.minutes} min"
        })
        sleepJob = when (value) {
            null -> null
            is Sleep.At -> scope.launch {
                val warnIn = value.atMs - SLEEP_WARN_MS - SystemClock.elapsedRealtime()
                if (warnIn > 0) delay(warnIn)
                sleepWarning = true
                // The fade ends as the minutes do
                delay((value.atMs - SLEEP_FADE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                goToSleep("the minutes")
            }
            // The title's last minute warns too, and the fade ends with it (Kodyfin's sleeptimer.left)
            is Sleep.AtEnd -> scope.launch {
                while (true) {
                    val player = exo
                    val duration = player?.duration ?: C.TIME_UNSET
                    if (player != null && duration != C.TIME_UNSET && duration > 0 && nowPlaying?.title?.id == value.item) {
                        val left = duration - player.currentPosition
                        if (left <= SLEEP_FADE_MS) {
                            goToSleep("the end")
                            return@launch
                        }
                        if (left <= SLEEP_WARN_MS) sleepWarning = true
                    }
                    delay(SLEEP_POLL_MS)
                }
            }
        }
    }

    /** Whether the Temporizador goes off at the end of [id] (so no next episode follows it). */
    fun sleepsAfter(id: UUID?): Boolean = id != null && (sleep as? Sleep.AtEnd)?.item == id

    /** A key in the last minute, or while the picture fades to black: the Temporizador goes and playback goes on. */
    fun keepWatching() {
        if (sleeping && !stopped) sleeping = false
        setSleepTimer(null)
    }

    /**
     * The Temporizador's end: the picture fades to black ([SLEEP_FADE_MS]), then playback stops and the
     * companion (com.kodyfin.home, its accessibility service) puts the device to sleep, and the TV and the
     * soundbar with it over HDMI-CEC. Without the companion, playback only stops.
     */
    private fun goToSleep(why: String) {
        if (sleeping || stopped) return
        sleeping = true
        sleepWarning = false
        scope.launch {
            delay(SLEEP_FADE_MS)
            // A key during the fade kept watching
            if (!sleeping) return@launch
            exo?.pause()
            sleepDevice()
            stop("sleep timer: $why")
        }
    }

    private fun sleepDevice() {
        val intent = Intent().setClassName(COMPANION, "$COMPANION.LaunchActivity")
            .putExtra("target", "sleep").putExtra("now", "1")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(intent)
            mark("sleep", "asked the companion")
        } catch (e: ActivityNotFoundException) {
            mark("sleep", "no companion")
        } catch (e: SecurityException) {
            mark("sleep", "the companion refused")
        }
    }

    /** The series' seasons, for Episodios (kept for the session: nothing the player does changes them). */
    suspend fun seasons(): List<Season> {
        seasonsKept?.let { return it }
        val series = nowPlaying?.seriesId ?: return emptyList()
        val server = app.server() ?: return emptyList()
        return withContext(Dispatchers.IO) { server.seasons(series) }.also { seasonsKept = it }
    }

    /** A season's episodes, for Episodios, kept the same way. */
    suspend fun episodes(seasonId: UUID): List<Episode> {
        episodesKept[seasonId]?.let { return it }
        val series = nowPlaying?.seriesId ?: return emptyList()
        val server = app.server() ?: return emptyList()
        return withContext(Dispatchers.IO) { server.episodes(series, seasonId) }.also { episodesKept[seasonId] = it }
    }

    /**
     * The activity stopped (the TV sleeps, another app comes in front): Jellyfin hears the play end there, and the video
     * waits paused. Only the app's own plays: the spike's runs go on as they always did.
     */
    fun background() {
        val player = exo ?: return
        if (stopped || reporter == null) return
        reported { reporter.end(moment(player), failed = false) }
        player.pause()
        mark("background", "paused")
    }

    /** Back in front: the title's next play starts for Jellyfin as it plays again. */
    fun foreground() {
        if (!stopped) reported { reporter?.again() }
    }

    fun stop(reason: String) {
        if (stopped) return
        stopped = true
        // Jellyfin hears the play end where it is, before the player goes; a broken play leaves its user data alone
        exo?.let { player -> reported { reporter?.end(moment(player), failed = reason in FAILED) } }
        scope.launch {
            mark("stop", reason)
            val player = exo
            if (player != null) {
                report.put("position_s", player.currentPosition / 1000.0)
                player.videoDecoderCounters?.let { report.put("video_counters", counters(it)) }
                player.audioDecoderCounters?.let { report.put("audio_counters", counters(it)) }
                report.put("video_size", "${player.videoSize.width}x${player.videoSize.height}")
                ass?.let { handler ->
                    report.put("ass", JSONObject().put("tracks", handler.hasTracks())
                        .put("renderer", handler.render != null).put("track", handler.track != null)
                        .put("render_type", handler.renderType.toString()))
                }
                player.release()
            }
            exo = null
            report.put("stop_reason", reason)
            report.put("first_frames", firstFrames).put("video_format_changes", videoFormatChanges)
            report.put("stalls", bufferings).put("stall_ms", bufferingMs).put("audio_underruns", underruns)
            report.put("errors", errors).put("mode_changes", modeChanges)
            if (args.live && discontinuityHigh >= 0) {
                report.put("discontinuities", JSONObject().put("from", discontinuityLow).put("to", discontinuityHigh)
                    .put("entered_window", discontinuityHigh - discontinuityLow))
            }
            restoreDisplay()
            report.put("events", events)
            report.put("mode_after", display?.current()?.json())
            Out.result(activity, "player", report)
            display?.release()
            finished = "${args.case}: $reason"
            scope.cancel()
        }
    }

    /** Back to the mode Android chose before (the switch back is timed too: a second HDMI resync). */
    private suspend fun restoreDisplay() {
        val watch = display ?: return
        if (modeRequested) {
            runCatching { activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = 0 } }
            mark("mode released")
            val back = watch.await(DisplayWatch.ANY, 8000)
            mark(if (back) "mode back" else "mode unchanged in 8 s")
        }
        if (surfaceRateSet) {
            mark("surface frame rate cleared")
            val back = watch.await(DisplayWatch.ANY, 8000)
            mark(if (back) "mode back" else "mode unchanged in 8 s")
        }
    }

    private fun counters(c: DecoderCounters): JSONObject {
        c.ensureUpdated()
        return JSONObject()
            .put("rendered", c.renderedOutputBufferCount)
            .put("dropped", c.droppedBufferCount)
            .put("skipped", c.skippedOutputBufferCount)
            .put("max_consecutive_dropped", c.maxConsecutiveDroppedBufferCount)
            .put("dropped_to_keyframe", c.droppedToKeyframeCount)
            .put("decoder_inits", c.decoderInitCount)
    }

    private fun formatJson(format: Format): JSONObject = JSONObject()
        .put("mime", format.sampleMimeType ?: "").put("codecs", format.codecs ?: "")
        .put("size", "${format.width}x${format.height}").put("fps", format.frameRate.toDouble())
        .put("channels", format.channelCount).put("sample_rate", format.sampleRate)
        .put("bitrate", format.bitrate)
        .put("color", format.colorInfo?.let { "space=${it.colorSpace} range=${it.colorRange} transfer=${it.colorTransfer} hdr_info=${it.hdrStaticInfo != null}" } ?: "")

    private fun trackType(type: Int) = when (type) {
        C.TRACK_TYPE_VIDEO -> "video"; C.TRACK_TYPE_AUDIO -> "audio"; C.TRACK_TYPE_TEXT -> "text"; else -> "type$type"
    }

    companion object {
        const val USER_AGENT = "Vesper/0.0.1 (spike)"
        /** A track of only the signs on screen, named so (Kodyfin's kodyfin.tracks reads the same words). */
        private val FORCED_WORDS = Regex("forzad|forced|signs|carteles|letreros", RegexOption.IGNORE_CASE)
        private val PCM = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_8BIT)
        /** The stops of a play that broke: its Stopped report says Failed. */
        private val FAILED = setOf("error", "failed", "no picture in 45 s")
    }
}

/** The Temporizador's warning comes a minute before, and its picture fades to black over 1.5 s (Kodyfin's). */
private const val SLEEP_WARN_MS = 60_000L
/** The translated lines are looked at this often at most, and at least this long apart. */
private const val AI_LOOK_MS = 250L
private const val AI_MIN_MS = 10L
/** The subtitles' size at 1080p (Kodi's 42 drew Inter at about 44 px for Kodyfin). */
private const val SUBTITLE_PX = 44f
/** What each series was watched with, in the app's files. */
private const val SERIES_FILE = "series_tracks.json"
internal const val SLEEP_FADE_MS = 1_500L
/** How often "al terminar" looks at where playback is. */
private const val SLEEP_POLL_MS = 500L
/** The companion that puts the device to sleep (companion/: com.kodyfin.home's LaunchActivity, target=sleep). */
private const val COMPANION = "com.kodyfin.home"
