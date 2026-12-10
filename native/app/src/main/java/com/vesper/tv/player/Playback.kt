package com.vesper.tv.player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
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
import androidx.media3.common.VideoSize
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue as ScreenCue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiSubs
import com.vesper.tv.anime.Filler
import com.vesper.tv.anime.FillerKeeper
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Season
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.subs.SubsTrack
import com.vesper.tv.subs.SubsTracks
import com.vesper.tv.subs.SubtitleSearch
import com.vesper.tv.ui.Marked
import com.vesper.tv.ui.openApp
import com.vesper.tv.youtube.YouTube
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vesper.tv.live.Channel
import com.vesper.tv.live.LibraryKeeper
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.LiveWatched
import com.vesper.tv.live.Origin
import com.vesper.tv.live.PlutoGuide
import com.vesper.tv.live.Rakuten
import com.vesper.tv.live.RakutenTv
import com.vesper.tv.live.WatchMinute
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
    /** canvas: libass on a canvas; gl: libass on a TextureView; text: no libass, Media3's own SSA parser (plain lines). */
    val ass: String,
    /** Opened from a page or a card (OK on Reproducir, Seguir viendo...), never by the computer's intent. */
    val page: Boolean = false,
    /** on: tunneled playback, the SoC syncing the picture to the sound itself (as Netflix and YouTube play here),
     *  back to off by itself if the decoders refuse it; off: Media3 follows AudioTrack's position (the TV's runs
     *  of 8 December 2026, the sound out of step with the picture). */
    val tunnel: String = "on",
    /** auto, hevc, media3 or dolby: how Dolby Vision profile 8 plays ([DvPlay]). */
    val dv: String = "auto",
    /** passthrough: what the soundbar takes leaves encoded (Media3's verdict); pcm: everything decoded here. */
    val audio: String = "passthrough",
    /**
     * A copy Elegir versión picked (a page's or a card's menu, [PickedCopy]): it plays as it is, never the film's best
     * copy in its place, as Info's Versión switches.
     */
    val exact: Boolean = false,
) {
    val live get() = case == "live"

    /**
     * Whether Jellyfin hears this play (player/PlayReports.kt): only real playback, the player opened from a page
     * ("free"). Never the spike's runs from the computer (tvspike.py player hdr|ass|dts|film24, the glass's video, live
     * TV): they play the household's titles from minute 5 to test decoders, and must leave their history untouched.
     */
    val reports get() = page && case == "free"

    /** A measured run (tools/tvspike.py), not something watched: nothing of it is ever reported to Jellyfin. */
    val bench get() = case != "free"

    fun json(): JSONObject = JSONObject().put("case", case).put("start_s", startS).put("seconds", seconds)
        .put("refresh", refresh).put("overlay", overlay).put("subs", subs).put("muted", muted).put("ass", ass)
        .put("tunnel", tunnel).put("dv", dv).put("audio", audio).put("exact", exact)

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
            tunnel = intent.getStringExtra("tunnel") ?: "on",
            dv = intent.getStringExtra("dv") ?: "auto",
            audio = intent.getStringExtra("audio") ?: "passthrough",
        )

        /**
         * OK on a card or a page: the file as it is, the display switched first, the controls over it, no auto-stop,
         * and Jellyfin hears it play. A film's best copy plays, unless Elegir versión picked [id] just before ([PickedCopy]).
         */
        fun play(id: UUID, startS: Int = 0) = PlayerArgs(id.toString(), "free", startS, 0, "mode", "osd", "auto", false,
            null, "canvas", page = true, exact = PickedCopy.take(id))

        /**
         * OK on a channel of En directo ([key]: LiveKeeper's): its stream from the live edge, the display switched first
         * to suit its rate (Spain's 25 and 50), the channel list over it, no subtitles, and nothing ever told to Jellyfin.
         */
        fun live(key: String) = PlayerArgs(null, "live", 0, 0, "mode", "live", "none", false, key, "text", page = true)
    }
}

/**
 * Elegir versión's pick before playing (a page's button, a card's menu; Kodyfin's): the copy the household chose plays as
 * it is ([PlayerArgs.exact]). Each screen plays a title its own way (MainActivity's, or leaving the player first under a
 * person's page), so the pick goes beside it: noted as it is made, and taken by [PlayerArgs.play] of that very copy at
 * once. Any other play takes it away, and one more than [HOLD_MS] later finds none.
 */
object PickedCopy {
    const val HOLD_MS = 10_000L
    private var picked: UUID? = null
    private var at = 0L

    fun pick(id: UUID, now: Long = SystemClock.elapsedRealtime()) {
        picked = id
        at = now
    }

    /** Whether [id] is the copy just picked; the pick goes either way. */
    fun take(id: UUID, now: Long = SystemClock.elapsedRealtime()): Boolean {
        val chosen = picked == id && now - at in 0..HOLD_MS
        picked = null
        return chosen
    }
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
        // Android 14 (the Streamer's) moves a resized SurfaceView's picture only with the app's next frame, and inside
        // Compose that frame may not come (b/334901521, androidx/media#1237): as the video's size came, PlayerView fitted
        // the surface to its aspect, but the picture stayed stretched over the whole screen while nothing else drew,
        // until a pause brought the controls (the user, 8 December 2026). Media3's own workaround for an AndroidView in
        // Compose syncs the resize with the frame PlayerView draws for it; it does nothing on other Android versions
        setEnableComposeSurfaceSyncWorkaround(true)
    }

    /** Compose reads it: null while playing, then a one-line verdict. */
    var finished by mutableStateOf<String?>(null)
        private set

    /** What plays, as the controls and the pause screen draw it: once the server has answered. */
    var nowPlaying by mutableStateOf<NowPlaying?>(null)
        private set

    /**
     * Ponme al día's offer for what plays (Kodyfin's offer at playback): the recap made as it began, for where it was
     * left a week ago or more; the player shows the offer a while (player/Osd.kt). Null again with each title.
     */
    var catchUpOffer by mutableStateOf<com.vesper.tv.ai.CatchUpView?>(null)

    /**
     * The skips' plan for what plays (player/SkipPlans.kt): its chapters' marks as it begins, then the segment databases'
     * as they answer ([lookUp]). The skip, the next episode's card, the end panel and the credits that count it watched
     * follow it.
     */
    var plan by mutableStateOf(SkipPlan())
        private set

    /** Paused by anyone (the controls, a media key, the audio focus): playWhenReady's opposite. */
    var paused by mutableStateOf(false)
        private set

    /** The first frame is on screen: the controls may show. */
    var started by mutableStateOf(false)
        private set

    /** Media3 waits for data (a seek, a track switch, a slow network): playing, the loading mark shows (PlayerWait). */
    var buffering by mutableStateOf(false)
        private set

    /** One more each time the tracks or their selection change: the panel lists them again. */
    var trackChanges by mutableIntStateOf(0)
        private set

    /** A film in several libraries: its copies, the one playing among them (jellyfin/Copies.kt); empty for one copy. */
    var copies by mutableStateOf<List<Copies.Copy>>(emptyList())
        private set

    /** The run of filler and recaps [next] skips (Saltar episodios de relleno), for the card's line; null when none. */
    var nextSkips by mutableStateOf<Filler.Run?>(null)
        private set

    /** The episode playing came past such a run: the recap rule takes the one before the run as the episode before. */
    var cameOverRun = false
        private set

    /** The episode after this one, once the server has said (null for a film, the last one, or not yet). */
    var next by mutableStateOf<Episode?>(null)
        private set

    /** En directo: the channel on (LiveKeeper's), null for a file and for the spike's Pluto runs. */
    var channel by mutableStateOf<Channel?>(null)
        private set

    /** The key of a channel that could not be put on (no stream, an error, no picture): the list opens and says so. */
    var channelFailed by mutableStateOf<String?>(null)
        private set
    /** When the channel on was asked for, and whether its picture has come since (the ticks' watch). */
    private var tunedAt = 0L
    private var tunePictured = false
    /** Pluto's session was asked for again once for this channel (a stale one is refused). */
    private var plutoRetried = false
    /** Live TV stopped as the activity went to the background: it comes back at its live edge. */
    private var liveStopped = false
    /** A library channel's programme playing (live/Library.kt), by its start: at its end the next one follows. */
    private var libraryOn = -1L
    /** Ahora en directo's history: the channel on is noted once its picture has run a minute here (LiveWatched). */
    private val watchMinute = WatchMinute()
    /** The streams' data source, kept so that another channel's user agent can take over. */
    private var httpSource: OkHttpDataSource.Factory? = null

    /** The server answered that look-up: with none after it, the episode is its series' last there (the end panel). */
    var nextKnown by mutableStateOf(false)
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
    private var selector: DefaultTrackSelector? = null
    /** How Dolby Vision plays in this player (PlayerArgs.dv, the display's own HDR types read). */
    private var dv = DvPlay.HEVC
    /** The error that turned tunneling off, once (it played on without it). */
    private var tunnelDropped: String? = null

    /** The sound leaves encoded, for the soundbar to decode (Media3's verdict as the track opened). */
    var passthrough by mutableStateOf(false)
        private set

    val player: ExoPlayer? get() = exo

    private val app = VesperApp.of(activity)
    private val scope = MainScope()

    /** Jellyfin hears this play (Start, Progress, Stopped): the app's own plays alone, never the spike's runs. */
    private val reporter: PlayReporter? =
        if (args.reports) PlayReporter(offer = { app.reports.offer(it) }, clock = SystemClock::elapsedRealtime) else null
    /** The segment databases' look-ups (player/SegmentLookup.kt): never for the spike's runs nor live TV. */
    private val segmentLookup: SegmentLookup? = if (args.bench) null else SegmentLookup.of(activity, app.http)
    /** What was looked up for the title playing, and its item; null before one. */
    private var looked: SegmentLookup.Title? = null
    private var lookedItem: org.jellyfin.sdk.model.api.BaseItemDto? = null
    /** The player's length of the file was compared with the look-up's: one that differs is looked up again, once. */
    private var lengthMatched = false
    /** The series' ids, for the databases: asked once a playback. */
    private val seriesKept = HashMap<UUID, org.jellyfin.sdk.model.api.BaseItemDto>()
    /** The next episode looked up ahead, past this one's middle: once. */
    private var aheadFor: UUID? = null
    /** The file's own audio and subtitle streams as Jellyfin lists them: the reports say their indexes. */
    private var serverAudio: List<StreamIndexes.ServerTrack> = emptyList()
    private var serverSubtitles: List<StreamIndexes.ServerTrack> = emptyList()

    /** Subtítulos traducidos con IA: offered in the panel, started by the rule where Spanish is missing. */
    val aiSubs = AiSubtitles(app, scope, position = { exo?.currentPosition?.div(1000.0) }, turnOn = { aiSubtitlesOn(picked = false) })
    /** Buscar subtítulos (subs/): OpenSubtitles' files for what plays, the one picked added as a track of its own. */
    val openSubs = SubtitleSearch(app, scope, add = { addSubtitle(it) })
    /** Ajustes › Reproducción, read as each choice is made. */
    val settings = PlaySettings(activity)
    /** Aspecto de los subtítulos as this player started: Kodyfin's look until Ajustes changes it. */
    private val subtitleLook = settings.subtitleLook
    /**
     * The subtitles' own layer (SubtitleLayer), which the player's screen draws over the controls' dims: the
     * file's lines, libass's and the translation's, as Aspecto de los subtítulos says (Kodyfin's look by default:
     * white Inter Medium, 44 px at 1080p).
     */
    val subtitles: SubtitleLayer = SubtitleLayer(activity).apply { setLook(subtitleLook) }
    /** libass's renderer last given Aspecto de los subtítulos' size: each title's file brings a new one. */
    private var assScaled: Any? = null
    private var aiShowing: Job? = null
    /** The file's tracks were chosen as they became known (once a file). */
    private var tracksChosen = false
    /** The subtitles were picked in the panel in this file: another audio no longer changes them. */
    private var subsPicked = false

    /** The skips' memory: each series' binge and its last episode that ended. */
    val skips = SkipMemory(activity)
    /** What each series was watched with (Recordar audio y subtítulos por serie). */
    private val seriesTracks = SeriesTracks(File(activity.filesDir, SERIES_FILE))
    /** What each channel was last watched with (Audio y subtítulos over En directo), by its key, on the device. */
    private val channelTracks = SeriesTracks(File(activity.filesDir, CHANNEL_FILE))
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
    /** Frames the TV could not show in time since playback started (Detalles técnicos). */
    private var framesDropped = 0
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
        // A copy Elegir versión picked plays as it is, as Info's Versión switches ([PlayerArgs.exact])
        val source = if (args.live) liveSource() else jellyfinSource(exact = args.exact)
        fps = source?.fps ?: 0f
        if (args.refresh == "mode" && fps > 0f) switchFirst(fps)
        build(source)
        ticks()
    }

    private class Source(val uri: String, val mime: String?, val headers: Map<String, String>, val fps: Float,
                         val subtitles: List<MediaItem.SubtitleConfiguration> = emptyList(),
                         /** Where a library channel's programme is joined (0: a live stream's edge, a file's start). */
                         val startMs: Long = 0L)

    // Jellyfin writes ids without dashes (32 hex characters), which UUID.fromString refuses: the SDK's
    // toUUID takes both forms (every player run failed so on the TV, 8 December 2026)
    private suspend fun jellyfinSource(id: UUID = (args.item ?: error("no item")).toUUID(), exact: Boolean = false): Source {
        val server = app.server() ?: error("no server configured")
        val (item, found) = withContext(Dispatchers.IO) {
            seriesTracks.load()
            // A film in several libraries plays its best copy, the 4K beside the HD (jellyfin/Copies.kt), unless Versión
            // picked one ([exact]): the household's plays alone, as the spike's runs measure the very file they name
            val found: List<Copies.Copy> = if (!args.reports) emptyList() else try {
                server.filmCopies(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("player: the film's copies", e)
                emptyList()
            }
            // Copies whose lengths disagree (one cut short, or another film under its id), none left unfinished: the
            // film's length on TMDb tells which are the film
            val film = if (exact || !Copies.needsFilm(found)) null
            else kotlinx.coroutines.withTimeoutOrNull(Server.FILM_LENGTH_MS) { server.filmMinutes(id) }
            val best = if (exact) null else Copies.best(found, id, film)?.id?.takeIf { it != id }
            if (best != null) Out.i("player: a better copy of the film plays")
            else if (exact && found.size > 1) Out.i("player: the copy picked plays, of ${found.size}")
            server.item(best ?: id) to found
        }
        copies = found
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
        // The skips: the file's chapters' marks at once, set before what plays changes (the controls never read the last
        // title's), then what the device keeps and the segment databases' answers, in the background
        val lengthMs = (source.runTimeTicks ?: item.runTimeTicks ?: 0L) / 10_000L
        val looking = SegmentLookup.titleOf(item, null, lengthMs, Segments.of(now.chapters, lengthMs), now.chapters.size)
        looked = looking
        lookedItem = item
        lengthMatched = false
        plan = SegmentLookup.chaptersPlan(looking)
        catchUpOffer = null
        nowPlaying = now
        reported {
            reporter?.begin(ReportedTitle(item.id, source.id, source.runTimeTicks ?: item.runTimeTicks,
                SkipPlans.watchedFrom(plan, lengthMs)))
        }
        lookUp(server, item, looking)
        hideAi()
        aiSubs.reset(nowPlaying)
        openSubs.reset(item, allowed = args.reports)
        tracksChosen = false
        subsPicked = false
        // Each title starts in sync, or with what its series was watched with
        seriesChoice().let { kept ->
            setAudioDelay(kept?.audioDelayMs ?: 0)
            setSubtitleDelay(kept?.subtitleDelayMs ?: 0)
        }
        next = null
        nextSkips = null
        nextKnown = false
        if (item.type == BaseItemKind.EPISODE) scope.launch {
            runCatching { withContext(Dispatchers.IO) { pastFiller(server, item.seriesId, item.id, server.nextEpisode(item)) } }
                .onSuccess { (found, skips) ->
                    next = found
                    nextSkips = skips
                    nextKnown = true
                }
                .onFailure { if (it !is CancellationException) Out.failure("player: next episode", it) }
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
        // The subtitle files beside the video (.srt, .vtt, .ass) come from the documented subtitle route in their
        // own format, the token in the header only, and the rules pick among them as among the file's own tracks;
        // picture subtitles beside a file are rare and left out. The ASS bench still takes an external ASS first
        val subtitles = if (args.subs == "none") emptyList() else texts.filter { it.isExternal }.mapNotNull { stream ->
            val (format, mime) = when ((stream.codec ?: "").lowercase()) {
                "ass", "ssa" -> "ass" to MimeTypes.TEXT_SSA
                "srt", "subrip" -> "srt" to MimeTypes.APPLICATION_SUBRIP
                "vtt", "webvtt" -> "vtt" to MimeTypes.TEXT_VTT
                else -> return@mapNotNull null
            }
            val first = args.subs == "ass" && isAss(stream) && texts.none { !it.isExternal && isAss(it) }
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(
                "${server.config.server}/Videos/${item.id}/${source.id}/Subtitles/${stream.index}/Stream.$format"))
                .setMimeType(mime)
                .setId("jellyfin:${stream.index}")
                .setLanguage(stream.language)
                .setLabel(stream.title)
                .setSelectionFlags((if (stream.isForced == true) C.SELECTION_FLAG_FORCED else 0) or
                    (if (first) C.SELECTION_FLAG_DEFAULT else 0))
                .build()
        }
        if (subtitles.isNotEmpty()) mark("external subtitles", subtitles.size)
        // The files Buscar subtítulos downloaded for this title before (subs/): its tracks again, with no download
        val kept = if (args.subs == "none" || !args.reports) emptyList() else openSubs.keptTracks(item.id)
        if (kept.isNotEmpty()) mark("kept subtitles", kept.size)
        return Source(server.streamUrl(item, source), null, mapOf("Authorization" to server.authorization),
            (video?.realFrameRate ?: video?.averageFrameRate ?: 0f), subtitles + kept)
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

    private suspend fun liveSource(): Source? {
        // En directo names its channel by LiveKeeper's key ("tdt:la1", "pluto:<id>"); the spike's runs by a name
        args.channel?.takeIf { ':' in it }?.let { key ->
            LiveKeeper.load(activity.applicationContext)
            // The channels' picks, read before a stream's tracks are known
            withContext(Dispatchers.IO) { channelTracks.load() }
            val wanted = LiveKeeper.find(key) ?: error("no such channel")
            channel = wanted
            tunedAt = now()
            report.put("live", JSONObject().put("service", wanted.origin.name.lowercase()))
            mark("channel", wanted.origin.name.lowercase())
            return try {
                channelSource(wanted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                // Its list opens and says so; another channel plays in this same player
                Out.failure("player: the channel's stream", failed)
                channelFailed = wanted.key
                fallBack(wanted)
                null
            }
        }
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

    /**
     * A channel's stream: the broadcaster's own and Samsung TV Plus's as listed (with the user agent Samsung's mirror
     * names), Pluto TV's from its anonymous session, Rakuten TV's asked for as it plays, as its web player does with no
     * account, a broadcaster's on YouTube live from its live page ([fresh]: asked for again). Never logged: the addresses
     * carry Pluto's session, Rakuten's ad parameters and YouTube's its own.
     */
    private suspend fun channelSource(channel: Channel, fresh: Boolean = false): Source = when (channel.origin) {
        Origin.PLUTO -> {
            val id = PlutoGuide.idOf(channel.key) ?: error("not Pluto's")
            Source(Pluto.stream(id, Pluto.session(app.http, fresh)), MimeTypes.APPLICATION_M3U8,
                mapOf("User-Agent" to Pluto.AGENT), channel.fps)
        }
        Origin.RAKUTEN -> {
            val id = Rakuten.idOf(channel.key) ?: error("not Rakuten's")
            Source(RakutenTv.stream(app.http, id), MimeTypes.APPLICATION_M3U8, mapOf("User-Agent" to USER_AGENT), channel.fps)
        }
        Origin.BROADCASTER, Origin.SAMSUNG -> Source(channel.stream ?: error("no stream"), MimeTypes.APPLICATION_M3U8,
            mapOf("User-Agent" to (channel.agent ?: USER_AGENT)), channel.fps)
        Origin.APP -> error("an app's channel opens in its app")
        Origin.LIBRARY -> librarySource(channel, next = fresh)
        Origin.YOUTUBE -> youtubeSource(channel, fresh)
    }

    /**
     * A broadcaster on YouTube live (La Séptima): the HLS of what its live page plays now, as YouTube's Apple app has it
     * (youtube/YouTube.kt's live: found once and kept 20 minutes; [fresh] finds it again), its rate where YouTube says it.
     */
    private suspend fun youtubeSource(channel: Channel, fresh: Boolean): Source {
        val live = YouTube.live(app.http, channel.link ?: error("no live page"), fresh)
        return Source(live.hls, MimeTypes.APPLICATION_M3U8, mapOf("User-Agent" to live.agent), live.fps)
    }

    /**
     * A broadcaster on YouTube live that cannot be put on in Vesper (no live found, or no picture from it): YouTube's app
     * on its live page, where the TV has it, as En directo opened it before Vesper played it. The list stays on its row,
     * which says it could not be put on here.
     */
    private fun fallBack(channel: Channel) {
        if (channel.origin != Origin.YOUTUBE || stopped) return
        val opened = openApp(activity, channel)
        mark("youtube fallback", if (opened) "app opened" else "no app")
        Out.i("player: the live in YouTube's app (${if (opened) "opened" else "not on the TV"})")
    }

    /**
     * A library channel's programme (live/Library.kt): the one on now, joined at the minute it has reached; with [next],
     * the one after the programme that ended. Its file as a page's play takes it, but never reported to Jellyfin (live
     * TV's args), and Jellyfin's token only on the requests to its own server (LibraryStreams), never in the headers
     * another channel's stream would carry.
     */
    private suspend fun librarySource(channel: Channel, next: Boolean): Source {
        val now = System.currentTimeMillis() / 1000
        val (programme, offset) = withContext(Dispatchers.IO) {
            LibraryKeeper.tuneIn(activity.applicationContext, channel.key, now, if (next) libraryOn else null)
        } ?: error("nothing on")
        libraryOn = programme.start
        val file = jellyfinSource((programme.item ?: error("no item")).toUUID())
        return Source(file.uri, file.mime, emptyMap(), file.fps, file.subtitles, startMs = offset * 1000L)
    }

    /**
     * Another channel in this same player (the list's OK): from its live edge, the display switched first only where its
     * rate differs. One that cannot be put on stays named in [channelFailed], the player on.
     */
    fun tune(next: Channel, fresh: Boolean = false) {
        if (stopped || !args.live) return
        if (!fresh) plutoRetried = false
        channel = next
        channelFailed = null
        tunedAt = now()
        tunePictured = false
        mark("tune", next.origin.name.lowercase())
        scope.launch {
            val source = try {
                channelSource(next, fresh)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("player: the channel's stream", failed)
                if (channel == next) {
                    channelFailed = next.key
                    exo?.stop()
                    fallBack(next)
                }
                return@launch
            }
            if (channel != next || stopped) return@launch
            if (args.refresh == "mode" && source.fps > 0f && kotlin.math.abs(source.fps - fps) > .01f) switchFirst(source.fps)
            if (source.fps > 0f) fps = source.fps
            if (channel != next || stopped) return@launch
            val player = exo ?: return@launch
            httpSource?.setUserAgent(source.headers["User-Agent"] ?: USER_AGENT)
            // A library channel's lines show (its episodes in other languages); a broadcaster's subtitles stay off unless
            // the channel was watched with some. Its tracks are chosen anew as they become known, by the channel's picks
            // (Audio y subtítulos), the last channel's picks gone with it
            tracksChosen = false
            subsPicked = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, args.subs == "none" && next.origin != Origin.LIBRARY).build()
            val item = MediaItem.Builder().setUri(source.uri).setMimeType(source.mime).setSubtitleConfigurations(source.subtitles).build()
            if (source.startMs > 0) player.setMediaItem(item, source.startMs) else player.setMediaItem(item)
            player.prepare()
            player.playWhenReady = true
        }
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

    /** The player made and, given a [source], put on it (a channel that could not be put on leaves it empty). */
    private fun build(source: Source?) {
        val headers = source?.headers.orEmpty().filterKeys { it != "User-Agent" }
        val http = OkHttpDataSource.Factory(app.http)
            .setUserAgent(source?.headers?.get("User-Agent") ?: USER_AGENT)
            .setDefaultRequestProperties(headers)
        httpSource = http
        // Live TV goes from one host to another: Jellyfin's token rides only on the requests to Jellyfin (a library channel's)
        val dataSources = DefaultDataSource.Factory(activity, if (args.live) LibraryStreams.withJellyfin(http) { app.server() } else http)
        // libass draws ASS on a canvas (its lines show on the TV; the GL overlay's never did), or with ass=text
        // Media3's own parser reads it as plain lines
        val assHandler = when (args.ass) {
            "text" -> null
            "gl" -> AssHandler(AssRenderType.OVERLAY_OPEN_GL)
            else -> AssHandler(AssRenderType.OVERLAY_CANVAS)
        }
        val mediaSources = if (assHandler == null) DefaultMediaSourceFactory(dataSources) else {
            val parsers = AssSubtitleParserFactory(assHandler)
            DefaultMediaSourceFactory(dataSources, DefaultExtractorsFactory().withAssMkvSupport(parsers, assHandler))
                .setSubtitleParserFactory(parsers)
        }
        dv = DvPlay.of(args.dv, DeviceReport.dolbyVision(activity))
        val renderers = VesperRenderers(activity, dv, pcmOnly = args.audio == "pcm", ass = assHandler).also { factory ->
            factory.setEnableDecoderFallback(true)
            factory.audioDelayUs = audioDelayMs * 1000L
            factory.subtitleDelayUs = subtitleDelayMs * 1000L
            this.renderers = factory
        }
        // Tunneled where the decoders take it (the track selector checks both): the SoC shows each frame as the
        // sound reaches it, its own latency counted
        val tracks = DefaultTrackSelector(activity, DefaultTrackSelector.Parameters.Builder(activity)
            .setTunnelingEnabled(args.tunnel == "on").build())
        selector = tracks
        val player = ExoPlayer.Builder(activity)
            .setMediaSourceFactory(mediaSources)
            .setRenderersFactory(renderers)
            .setTrackSelector(tracks)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        // The lines draw in their own layer over the controls' dims (SubtitleLayer), libass's too: PlayerView's own,
        // under the whole Compose screen, went dark under a dim and hidden under a side panel
        view.subtitleView?.visibility = View.GONE
        subtitles.setAss(assHandler?.let { AssSubtitleView(activity, it) })
        assHandler?.init(player)
        ass = assHandler
        exo = player
        player.setVideoChangeFrameRateStrategy(if (args.refresh == "seamless")
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, args.muted)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, args.subs == "none" && channel?.origin != Origin.LIBRARY)
            .build()
        player.addAnalyticsListener(listener)
        view.player = player
        if (source == null) return
        val item = MediaItem.Builder().setUri(source.uri)
            .apply { source.mime?.let { setMimeType(it) } }
            .setSubtitleConfigurations(source.subtitles)
            .build()
        // A live stream starts at its live edge (a position of 0 is its window's oldest segment); a library channel's
        // programme where it has reached
        if (args.live && source.startMs <= 0) player.setMediaItem(item)
        else player.setMediaItem(item, if (args.live) source.startMs else args.startS * 1000L)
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

        // The file's lines (text and pictures) go to the subtitles' layer, in the picture's frame
        override fun onCues(eventTime: AnalyticsListener.EventTime, cueGroup: CueGroup) {
            subtitles.setCues(cueGroup.cues)
        }

        override fun onVideoSizeChanged(eventTime: AnalyticsListener.EventTime, videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                subtitles.setAspect(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
            }
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            firstFrames++
            if (firstFrameAt < 0) {
                firstFrameAt = now()
                report.put("first_frame_ms", firstFrameAt)
            }
            started = true
            tunePictured = true
            mark("first frame", firstFrames)
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            framesDropped += droppedFrames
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
            buffering = state == Player.STATE_BUFFERING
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
                    // A library channel goes on to its next programme, as a channel does
                    channel?.origin == Origin.LIBRARY -> channel?.let { tune(it, fresh = true) }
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
            val on = channel
            if (args.live && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exo?.seekToDefaultPosition()
                exo?.prepare()
            } else if (untunnel(error)) {
                mark("tunneling off", error.errorCodeName)
            } else if (on != null && (on.origin == Origin.PLUTO || on.origin == Origin.RAKUTEN || on.origin == Origin.YOUTUBE) &&
                !plutoRetried) {
                // Pluto's session, the stream Rakuten gave or a YouTube live's address may have gone stale: asked for once more
                plutoRetried = true
                tune(on, fresh = true)
            } else if (on != null) {
                // En directo: this channel cannot be put on now; the player stays for another
                channelFailed = on.key
                if (!tunePictured) fallBack(on)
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
            // The file's ASS track made libass's renderer as the file opened
            scaleAss()
            if (args.subs == "ass" && !textSelected) selectAss(tracks)
            // Once a file, as its tracks are known: its audio, its subtitles and whether the translation starts
            if (!tracksChosen && tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }) {
                tracksChosen = true
                chooseTracks(tracks)
            }
            // A file Buscar subtítulos added: on as its track comes, with the audio that played before
            openSubs.pending?.let { id ->
                addedChoice(tracks, id)?.let { choice ->
                    openSubs.pending = null
                    keepAudio(tracks)
                    choose(choice)
                }
            }
            trackChanges++
            // Another audio or subtitles (the panel, the translation, the rules as the file opened): Jellyfin hears it
            exo?.let { player -> reported { reporter?.tracks(moment(player, tracks)) } }
        }
    }

    /**
     * A decoder or the sound's track that would not start tunneled: tunneling goes, once, and playback goes on
     * where it was (ExoPlayer keeps its position through an error). False when that was not the case.
     */
    private fun untunnel(error: PlaybackException): Boolean {
        val tracks = selector ?: return false
        if (tunnelDropped != null || !tracks.parameters.tunnelingEnabled || error.errorCode !in TUNNEL_SUSPECTS) return false
        tunnelDropped = error.errorCodeName
        tracks.setParameters(tracks.buildUponParameters().setTunnelingEnabled(false))
        exo?.prepare()
        return true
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
     * faltan). The panel's choices come after. A channel takes its own picks first (Audio y subtítulos over En directo).
     */
    private fun chooseTracks(tracks: Tracks) {
        val player = exo ?: return
        val remembered = keptChoice()
        val whose = if (channel != null) "the channel's" else "the series'"
        val audios = trackChoices(tracks, C.TRACK_TYPE_AUDIO)
        val infos = audios.map { it.info }
        val wanted = (remembered?.audio?.let { SeriesMemory.audioIn(it, infos) }
            ?: TrackRules.audioFor(settings.audio.language, infos))?.let { audios[it] }
        if (wanted != null && !wanted.selected) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(wanted.group.mediaTrackGroup, wanted.index)).build()
            mark("audio", "${TrackRules.language(wanted.info) ?: "?"}, ${if (remembered?.audio != null) whose else "ajustes"}")
        }
        val audio = wanted?.info ?: selectedAudio(tracks)
        val language = audio?.let { TrackRules.language(it) }
        // A library channel's episode takes its lines by the rules, never the translation (no question to Gemini for a
        // channel on in the background)
        val library = channel?.origin == Origin.LIBRARY
        val texts = trackChoices(tracks, C.TRACK_TYPE_TEXT)
        if (args.subs != "auto" && !library) {
            // A broadcaster's subtitles stay off unless the channel was watched with some its stream has (its captions)
            val pick = remembered?.subtitles?.let { SeriesMemory.subtitleIn(it, texts.map { t -> t.info }) }
            if (pick is SubtitlePick.Track) setSubtitles(texts[pick.index], whose)
            aiSubs.tracksKnown(language, false)
            return
        }
        val wantsSpanish = when (val pick = remembered?.subtitles?.let { SeriesMemory.subtitleIn(it, texts.map { t -> t.info }) }) {
            SubtitlePick.Off -> {
                setSubtitles(null, whose)
                false
            }
            is SubtitlePick.Track -> {
                setSubtitles(texts[pick.index], whose)
                false
            }
            // The translation the series was watched with, where the file has no full Spanish track
            SubtitlePick.Ai -> {
                bySettings(audio, texts)
                true
            }
            null -> bySettings(audio, texts)
        }
        // A full Spanish file Buscar subtítulos brought for this title before: the rule has its Spanish, no translation
        aiSubs.tracksKnown(language, wantsSpanish && settings.aiSubtitles && !library && !keptSpanish(texts))
    }

    /** Whether [texts] hold a full Spanish file from Buscar subtítulos (subs/), not only the signs. */
    private fun keptSpanish(texts: List<TrackChoice>): Boolean = texts.any { choice ->
        SubsTracks.isOurs(choice.group.getTrackFormat(choice.index).id) &&
            TrackRules.language(choice.info) == TrackRules.HOUSEHOLD && !TrackRules.forced(choice.info)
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

    /**
     * What the tracks are chosen by as they become known: over a channel its own picks (Audio y subtítulos over En
     * directo), and on a library channel the programme's series' where the channel has none of that kind; else the
     * series'. A channel's picks, as a series', only while Ajustes keeps them (Recordar audio y subtítulos por serie: the
     * user's choice, 9 December 2026).
     */
    private fun keptChoice(): SeriesChoice? {
        val on = channel ?: return seriesChoice()
        val mine = if (settings.rememberSeries) channelTracks.get(on.key) else null
        if (on.origin != Origin.LIBRARY) return mine
        val series = seriesChoice() ?: return mine
        return mine?.copy(audio = mine.audio ?: series.audio, subtitles = mine.subtitles ?: series.subtitles) ?: series
    }

    /** A pick in the panel: kept for the channel on, or for the series, while Ajustes says so. */
    private fun rememberPick(change: (SeriesChoice?) -> SeriesChoice) {
        if (!settings.rememberSeries) return
        channel?.let { on ->
            scope.launch(Dispatchers.IO) { channelTracks.change(on.key, change) }
            return
        }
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

    /**
     * A file from Buscar subtítulos (subs/), on the device, added to what plays as a track of its own and put on. Media3
     * reads side-loaded files only as an item is prepared: the item is set again with it, where playback is, paused or
     * playing as it was (the display keeps its mode: the same file, the same rate), and the track is put on as it comes
     * ([SubtitleSearch.pending], onTracksChanged). A file already among the tracks is only put on.
     */
    fun addSubtitle(track: SubsTrack) {
        val player = exo ?: return
        if (stopped || swapping) return
        addedChoice(player.currentTracks, track.id)?.let { choice ->
            choose(choice)
            return
        }
        val current = player.currentMediaItem ?: return
        val existing = current.localConfiguration?.subtitleConfigurations.orEmpty()
        openSubs.pending = track.id
        // Its track is on its way already (added a moment ago)
        if (existing.any { it.id == track.id }) return
        mark("subtitles added", "opensubtitles")
        // The file's own groups come back as new objects (renamed once merged with a side-loaded file), so the audio
        // picked before no longer matches its override: it is put back by its place as the tracks come
        audioBeforeAdd = trackChoices(player.currentTracks, C.TRACK_TYPE_AUDIO).indexOfFirst { it.selected }.takeIf { it >= 0 }
        player.setMediaItem(current.buildUpon().setSubtitleConfigurations(existing + track.configuration()).build(),
            player.currentPosition.coerceAtLeast(0L))
        player.prepare()
    }

    /** The audio track playing as a file was added (its place in the panel's list), put back as the item comes again. */
    private var audioBeforeAdd: Int? = null

    private fun keepAudio(tracks: Tracks) {
        val place = audioBeforeAdd ?: return
        audioBeforeAdd = null
        val player = exo ?: return
        val audio = trackChoices(tracks, C.TRACK_TYPE_AUDIO).getOrNull(place)?.takeIf { !it.selected } ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(audio.group.mediaTrackGroup, audio.index)).build()
    }

    /** The track of the file Buscar subtítulos added as [id], once Media3 lists it. */
    private fun addedChoice(tracks: Tracks, id: String): TrackChoice? = trackChoices(tracks, C.TRACK_TYPE_TEXT)
        .firstOrNull { SubsTracks.matches(it.group.getTrackFormat(it.index).id, id) }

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
                    subtitles.setAiCues(text?.let { listOf(ScreenCue.Builder().setText(it).build()) } ?: emptyList())
                }
                val next = if (player.isPlaying) AiSubs.nextChange(cues, at)?.let { (it * 1000).toLong() } else null
                delay((next ?: AI_LOOK_MS).coerceIn(AI_MIN_MS, AI_LOOK_MS))
            }
        }
    }

    private fun hideAi() {
        aiShowing?.cancel()
        aiShowing = null
        subtitles.setAiCues(emptyList())
    }

    /** Whether any subtitles show. */
    fun subtitlesOn(): Boolean = exo?.currentTracks?.groups.orEmpty().any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }

    /** Whether Audio y subtítulos has anything to choose in what plays (En directo's Right opens it only then). */
    fun hasTrackChoice(): Boolean =
        TrackRules.offersChoice(trackChoices(C.TRACK_TYPE_AUDIO).size, trackChoices(C.TRACK_TYPE_TEXT).size)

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

    /**
     * Aspecto de los subtítulos' size on libass's lines: its font scale (ASS keeps its own fonts, colours and places, so an
     * anime's signs stay where the file puts them). A file's renderer comes as its ASS track is read: the tracks' change
     * and the second's tick each look whether a new one needs it.
     */
    private fun scaleAss() {
        val render = ass?.render ?: return
        if (render === assScaled) return
        assScaled = render
        runCatching { render.setFontScale(subtitleLook.assScale) }
    }

    private suspend fun ticks() {
        while (!stopped) {
            delay(TICK_MS)
            val player = exo ?: continue
            scaleAss()
            if (args.live) trackDiscontinuities(player)
            if (!stopped) reported { reporter?.tick(moment(player)) }
            if (!stopped) followSegments(player)
            val on = channel
            if (on != null) {
                // En directo: a channel with no picture in 20 s cannot be put on now; the player stays for another
                if (!tunePictured && !liveStopped && channelFailed == null && now() - tunedAt > LIVE_PICTURE_MS) {
                    mark("no picture", on.origin.name.lowercase())
                    channelFailed = on.key
                    player.stop()
                    fallBack(on)
                }
                // Ahora en directo puts the channels watched last first: one counts once its picture has run a minute,
                // the household's plays alone (never the spike's runs from the computer)
                if (args.page && tunePictured && !liveStopped && channelFailed == null && watchMinute.add(on.key, TICK_MS)) {
                    mark("watched", on.origin.name.lowercase())
                    LiveWatched.note(activity.applicationContext, on.key)
                }
            } else if (firstFrameAt < 0 && now() > 45_000) {
                stop("no picture in 45 s")
            } else if (args.seconds > 0 && firstFrameAt >= 0 && now() - firstFrameAt >= args.seconds * 1000L) {
                stop("time")
            }
        }
    }

    /**
     * The skips' marks for the title that began (player/SegmentLookup.kt): what the device keeps at once, then the segment
     * databases' answers, each within 3 s; playback never waits. An episode's are asked by its series' ids, which the
     * server gives first: without them nothing is asked (a "none" would be kept for days). An answer for a title no longer
     * playing is dropped ([take]).
     */
    private fun lookUp(server: Server, item: org.jellyfin.sdk.model.api.BaseItemDto, title: SegmentLookup.Title) {
        val lookup = segmentLookup ?: return
        if (title.target.lengthMs <= 0) return
        scope.launch {
            try {
                take(title, withContext(Dispatchers.IO) { lookup.kept(title) })
                val series = if (item.type != BaseItemKind.EPISODE) null
                else seriesOf(server, item.seriesId ?: return@launch) ?: return@launch
                val full = SegmentLookup.titleOf(item, series, title.target.lengthMs, title.chapters, title.chapterCount)
                val found = withContext(Dispatchers.IO) {
                    lookup.find(full, jellyfin = { SegmentLookup.mediaSegments(server.api, item.id) }, what = "plays")
                }
                take(title, found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("segments: the look-up", e)
            }
        }
    }

    /** A look-up's plan, for the title still playing: the skip, the card, the end panel and the credits' mark follow it. */
    private fun take(title: SegmentLookup.Title, found: SkipPlan) {
        val playing = looked ?: return
        val item = lookedItem ?: return
        if (playing.id != title.id || playing.target.lengthMs != title.target.lengthMs || found == plan) return
        plan = found
        reported { reporter?.credits(item.id, SkipPlans.watchedFrom(found, title.target.lengthMs)) }
    }

    /** An episode's series as the server gives it (its ids, for the databases), asked once a playback; null without an answer. */
    private suspend fun seriesOf(server: Server, id: UUID): org.jellyfin.sdk.model.api.BaseItemDto? {
        seriesKept[id]?.let { return it }
        val series = try {
            kotlinx.coroutines.withTimeoutOrNull(SERIES_WAIT_MS) { withContext(Dispatchers.IO) { server.item(id) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (series == null) Out.i("segments: the series' ids did not come: nothing asked")
        else seriesKept[id] = series
        return series
    }

    /**
     * Each second, for the skips' look-ups: a file that plays longer or shorter than the server said (by more than 3 s) is
     * looked up again with its own length, once (the databases' releases and the cache go by it); and past an episode's
     * middle the next one is looked up, once, so its marks are there as it starts and its recap may skip by itself from
     * its first second (Kodyfin's).
     */
    private fun followSegments(player: ExoPlayer) {
        val lookup = segmentLookup ?: return
        val server = app.server() ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val title = looked
        val item = lookedItem
        if (!lengthMatched && title != null && item != null && player.playbackState == Player.STATE_READY) {
            lengthMatched = true
            if (kotlin.math.abs(duration - title.target.lengthMs) > SegmentCache.SAME_FILE_MS) {
                Out.i("segments: the file plays ${duration / 1000} s, not ${title.target.lengthMs / 1000} s: looked up again")
                val chapters = nowPlaying?.chapters.orEmpty()
                val again = SegmentLookup.titleOf(item, null, duration, Segments.of(chapters, duration), chapters.size)
                looked = again
                lookUp(server, item, again)
            }
        }
        val coming = next ?: return
        if (aheadFor == coming.id || player.currentPosition < duration / 2) return
        aheadFor = coming.id
        scope.launch {
            try {
                val following = withContext(Dispatchers.IO) { server.item(coming.id) }
                val series = seriesOf(server, following.seriesId ?: return@launch) ?: return@launch
                withContext(Dispatchers.IO) {
                    val length = (following.mediaSources?.firstOrNull()?.runTimeTicks ?: following.runTimeTicks ?: 0L) / 10_000L
                    val chapters = server.nowPlaying(following).chapters
                    val ahead = SegmentLookup.titleOf(following, series, length, Segments.of(chapters, length), chapters.size)
                    lookup.find(ahead, jellyfin = { SegmentLookup.mediaSegments(server.api, following.id) }, what = "ahead")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("segments: the look-up ahead", e)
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

    /**
     * Saltar episodios de relleno (Kodyfin's): with it on, the episode after [itemId] when a run of filler and recaps
     * starts right after it is the first one past the run, as the daily work saw it (anime/Filler.kt), only while the
     * server still lists the same episodes between (one request). Inside a run, the next one is simply the next one.
     */
    private suspend fun pastFiller(server: com.vesper.tv.jellyfin.Server, seriesId: UUID?, itemId: UUID,
                                   found: Episode?): Pair<Episode?, Filler.Run?> {
        if (found == null || seriesId == null || !settings.fillerSkip) return found to null
        val run = Filler.runAfter(FillerKeeper.marks(activity, seriesId), itemId) ?: return found to null
        val after = run.after ?: return found to null
        if (run.ids.first() != found.id) return found to null
        val between = try {
            server.episodesFrom(seriesId, found.id, run.ids.size + 1)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("player: the episodes past the filler", failed)
            return found to null
        }
        if (between.map { it.id } != run.ids + after) return found to null
        Out.i("player: the next episode skips ${run.ids.size} of filler or recaps")
        return between.last() to run
    }

    private fun play(episode: Episode, auto: Boolean) {
        // The card's count and the end can both ask: the first one plays it
        if (stopped || swapping) return
        swapping = true
        cameOverRun = nextSkips != null && episode.id == next?.id
        chain = if (auto) chain + 1 else 0
        // Its watched mark is Jellyfin's again as it plays, not one a card's menu set before
        Marked.forgetPlayed(episode.id)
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

    /**
     * Another copy of the film, picked in Info's Versión (Kodyfin's Elegir versión): in this same player, from where this
     * one is.
     */
    fun playCopy(id: UUID) {
        val player = exo ?: return
        if (stopped || swapping) return
        swapping = true
        val at = player.currentPosition
        scope.launch {
            runCatching { swap(id, at, copy = true) }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                Out.failure("player: the other copy failed", error)
                stop("failed")
            }
            swapping = false
        }
    }

    private suspend fun swap(id: UUID, startMs: Long, copy: Boolean = false) {
        val player = exo ?: return
        // The one that played ends for Jellyfin before the next one starts
        reported { reporter?.end(moment(player), failed = false) }
        if (copy) mark("another copy") else mark("next episode", if (chain > 0) "by itself, $chain in a row" else "asked")
        // At the end of the one that played: it goes with it (its minutes go on); another copy of the film ends with it
        if (sleep is Sleep.AtEnd) setSleepTimer(if (copy) Sleep.AtEnd(id) else null)
        ended = false
        started = false
        textSelected = false
        val source = jellyfinSource(id, exact = copy)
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
        if (stopped) return
        // Live TV has no place to come back to: it stops, and plays again from its live edge
        if (channel != null) {
            liveStopped = true
            player.stop()
            mark("background", "live stopped")
            return
        }
        if (reporter == null) return
        reported { reporter.end(moment(player), failed = false) }
        player.pause()
        mark("background", "paused")
    }

    /** Back in front: the title's next play starts for Jellyfin as it plays again. */
    fun foreground() {
        if (stopped) return
        if (liveStopped) {
            liveStopped = false
            tunedAt = now()
            tunePictured = false
            // A library channel comes back where its timeline has reached
            channel?.takeIf { it.origin == Origin.LIBRARY }?.let { on ->
                tune(on)
                mark("foreground", "library channel again")
                return
            }
            exo?.let { player ->
                player.seekToDefaultPosition()
                player.prepare()
                player.playWhenReady = true
            }
            mark("foreground", "live again")
            return
        }
        reported { reporter?.again() }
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
                // What the decoder put out (HDR10 is BT.2020 with PQ: standard 6, transfer 6), and how it was set up
                report.put("video_output", renderers?.videoOutput ?: JSONObject().put("dv", dv.name.lowercase()))
                report.put("tunnel", JSONObject().put("asked", args.tunnel == "on")
                    .put("on", selector?.parameters?.tunnelingEnabled == true)
                    .put("dropped_after", tunnelDropped ?: ""))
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

    /**
     * Detalles técnicos as the player is now (TechDetails.kt): the formats playing, the video's decoder, the sound's
     * way out, the buffer ahead, and the screen's mode from [display].
     */
    fun details(display: android.view.Display?, locale: java.util.Locale, mono: String, stereo: String): TechDetails {
        val video = exo?.videoFormat
        val audio = exo?.audioFormat
        return TechDetails(
            size = video?.takeIf { it.width > 0 && it.height > 0 }?.let { TechWords.size(it.width, it.height, it.frameRate, locale) },
            videoCodec = video?.let { TechWords.videoCodec(it.sampleMimeType, it.codecs) },
            hardware = TechWords.hardware(report.optString("video_decoder").ifEmpty { null }),
            range = TechWords.range(video?.sampleMimeType, video?.codecs, video?.colorInfo?.colorTransfer),
            visionProfile = TechWords.visionProfile(video?.codecs),
            screen = display?.mode?.let { TechWords.screen(it.physicalWidth, it.physicalHeight, it.refreshRate, locale) },
            audio = audio?.let { TechWords.audio(it.sampleMimeType, it.channelCount, it.sampleRate, locale, mono, stereo) },
            passthrough = passthrough,
            bufferSeconds = ((exo?.totalBufferedDuration ?: 0L) / 1000L).toInt(),
            dropped = framesDropped,
        )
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
        /** A channel whose picture has not come this long after it was put on cannot be put on now. */
        private const val LIVE_PICTURE_MS = 20_000L
        /** The player's ticks: the reports' progress, a channel's wait for its picture and its minute watched. */
        private const val TICK_MS = 1000L
        /** The series' ids are waited for this long at most, for the skips' look-up. */
        private const val SERIES_WAIT_MS = 5_000L
        /** A track of only the signs on screen, named so (Kodyfin's kodyfin.tracks reads the same words). */
        private val FORCED_WORDS = Regex("forzad|forced|signs|carteles|letreros", RegexOption.IGNORE_CASE)
        private val PCM = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_8BIT)
        /** The stops of a play that broke: its Stopped report says Failed. */
        private val FAILED = setOf("error", "failed", "no picture in 45 s")
        /** Errors a tunneled start may cause: the decoders' and the sound track's. */
        private val TUNNEL_SUSPECTS = setOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
    }
}

/** The Temporizador's warning comes a minute before, and its picture fades to black over 1.5 s (Kodyfin's). */
private const val SLEEP_WARN_MS = 60_000L
/** The translated lines are looked at this often at most, and at least this long apart. */
private const val AI_LOOK_MS = 250L
private const val AI_MIN_MS = 10L
/** What each series was watched with, in the app's files. */
private const val SERIES_FILE = "series_tracks.json"
/** What each channel was last watched with, beside it. */
private const val CHANNEL_FILE = "channel_tracks.json"
internal const val SLEEP_FADE_MS = 1_500L
/** How often "al terminar" looks at where playback is. */
private const val SLEEP_POLL_MS = 500L
/** The companion that puts the device to sleep (companion/: com.kodyfin.home's LaunchActivity, target=sleep). */
private const val COMPANION = "com.kodyfin.home"
