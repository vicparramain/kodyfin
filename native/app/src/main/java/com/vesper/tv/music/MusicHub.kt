package com.vesper.tv.music

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager

/**
 * The music that plays, app-wide (MusicService's player through a MediaController): the queue and the song on show for
 * Música, Sonando ahora and the clock's capsule, and what a pick starts. A radio's queue grows as it nears its end; a song that
 * plays 5 s goes into the account's YouTube Music history (its ping, signed in only: what the household wants). A video
 * or a trailer stops it ([pause]). A live radio station plays here too ([playStation]): the queue then holds it alone, as
 * a song named after it, so the capsule says "Sonando · <emisora>". A podcast's episode too ([playEpisode]): from where
 * it was left, its place kept on the device as it plays (PodcastStore). Its calls are the main thread's.
 */
object MusicHub {
    /** A station's song's id ("radio:<station>"): never a YouTube id, so no history, lyrics or radio is asked for it. */
    const val STATION = "radio:"
    /** An episode's song's id ("episode:<podcast id>|<episode id>"): never a YouTube id either. */
    const val EPISODE = "episode:"
    /** A station paused longer than this comes back to what airs now, not to what its buffer kept. */
    private const val RETUNE_AFTER_MS = 15_000L
    /** How often an episode's place is kept while it plays (and as it pauses, ends or gives way). */
    private const val KEEP_EVERY_MS = 15_000L

    /** The songs queued, the one playing (its place), whether it plays, whether it is being fetched. */
    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    /** Whether the player is asked to play, loading or not: a station's Pausa shows while it is, its Reproducir while not. */
    var wantsPlay by mutableStateOf(false)
        private set
    /** One more for each song that comes, so a screen that shows the song reads its lyrics again. */
    var changes by mutableIntStateOf(0)
        private set

    val current: Song? get() = queue.getOrNull(index)
    /** Something is queued: the clock's capsule's mark and Sonando ahora have something to show. */
    val active: Boolean get() = current != null

    /**
     * The station that plays (Radio en directo; null while songs do), what its stream says plays now ([onAir]: its ICY
     * title, where it sends one), and whether none of its streams could be heard ([stationFailed]: Sonando ahora says so,
     * and Reproducir tries again from its first).
     */
    var station by mutableStateOf<Station?>(null)
        private set
    var onAir by mutableStateOf<String?>(null)
        private set
    var stationFailed by mutableStateOf(false)
        private set
    /** The station's stream that plays, how many failed in a row, and when it was paused (0 while it plays). */
    private var streamAt = 0
    private var streamsFailed = 0
    private var pausedAt = 0L

    /**
     * The podcast's episode that plays (Pódcasts; null while songs or a station do), and whether it could not be heard
     * ([episodeFailed]: Sonando ahora says so, and Reproducir tries again).
     */
    var episode by mutableStateOf<PlayingEpisode?>(null)
        private set
    var episodeFailed by mutableStateOf(false)
        private set
    private var keeping: Job? = null
    /** The shots' place in an episode, with no player. */
    private var standInPosition: Long? = null
    /** The app, for an episode's place kept from the player's callbacks and [stop]. */
    private var app: Context? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var connecting = false
    private val waiting = ArrayList<(MediaController) -> Unit>()
    /** A radio's token for more songs, and its playlist. */
    private var more: String? = null
    private var radio: String? = null
    private var growing: Job? = null
    private var pinging: Job? = null

    private fun app(context: Context) = VesperApp.of(context)

    fun tube(context: Context): InnerTube = app(context).let { app -> MusicTube.of(app) }

    private fun connect(context: Context, then: (MediaController) -> Unit) {
        app = context.applicationContext
        controller?.let { return then(it) }
        waiting += then
        if (connecting) return
        connecting = true
        val app = context.applicationContext
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, MusicService::class.java))).buildAsync()
        future.addListener({
            connecting = false
            val made = runCatching { future.get() }.getOrNull()
            if (made == null) {
                Out.w("music: no controller")
                waiting.clear()
                return@addListener
            }
            controller = made
            made.addListener(listener(app))
            waiting.toList().forEach { it(made) }
            waiting.clear()
        }, ContextCompat.getMainExecutor(app))
    }

    private fun item(song: Song): MediaItem = MediaItem.Builder()
        .setMediaId(song.id)
        .setUri(SongStreams.uri(song.id))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.byline)
            .setAlbumTitle(song.album?.name).setArtworkUri(MusicParse.sized(song.cover, 544)?.let(Uri::parse)).build())
        .build()

    /**
     * Plays [songs] from [start]: an album's or a playlist's songs, a search's song with its radio after it ([radioFrom]:
     * YouTube Music's queue for it, asked first), the next ones growing as a radio's do ([moreToken]).
     */
    fun play(context: Context, songs: List<Song>, start: Int = 0, playlistId: String? = null, moreToken: String? = null) {
        if (songs.isEmpty()) return
        leaveStation()
        leaveEpisode(context)
        queue = songs
        index = start.coerceIn(0, songs.lastIndex)
        more = moreToken
        radio = playlistId
        loading = true
        wantsPlay = true
        changes++
        connect(context) { player ->
            player.setMediaItems(songs.map(::item), index, 0L)
            player.prepare()
            player.play()
        }
        warmNext(context)
    }

    /** A song and what YouTube Music plays after it (its radio: next with "RDAMVM<id>"), asked first. */
    fun radio(context: Context, song: Song) {
        play(context, listOf(song))
        scope.launch {
            val queue = runCatching { MusicParse.queue(tube(context).next(song.id, "RDAMVM${song.id}", "wAEB")) }
                .onFailure { if (it is CancellationException) throw it; Out.i("music: no radio (${it.javaClass.simpleName})") }.getOrNull()
                ?: return@launch
            // Each song's Me gusta, the one that plays and those to come, as the answer says them
            MusicLikes.learn(queue.likes)
            val after = queue.songs.dropWhile { it.id == song.id }.filter { it.id != song.id }
            if (current?.id != song.id || after.isEmpty()) return@launch
            append(context, after)
            more = queue.more
            radio = queue.playlistId ?: "RDAMVM${song.id}"
        }
    }

    /**
     * What an artist's Aleatorio or Mix starts (a watch endpoint: a song, a playlist, its params): YouTube Music's queue
     * for it, from the song it names.
     */
    fun radioFrom(context: Context, videoId: String, playlistId: String?, params: String?) {
        loading = true
        scope.launch {
            val queue = runCatching { MusicParse.queue(tube(context).next(videoId, playlistId, params)) }
                .onFailure { if (it is CancellationException) throw it; Out.i("music: no queue (${it.javaClass.simpleName})") }.getOrNull()
            if (queue == null || queue.songs.isEmpty()) {
                loading = false
                return@launch
            }
            MusicLikes.learn(queue.likes)
            val start = queue.songs.indexOfFirst { it.id == videoId }.coerceAtLeast(0)
            play(context, queue.songs, start, queue.playlistId ?: playlistId, queue.more)
        }
    }

    /**
     * A song's lyrics (MusicLyrics): its lyrics' page from what plays after it (next), then the lyrics themselves. That
     * answer says the song's Me gusta too (MusicLikes).
     */
    suspend fun lyrics(context: Context, song: Song): Lyrics? {
        val words = MusicTube.lyrics(app(context))
        words.cached(song.id)?.let { return it.lyrics }
        val tube = tube(context)
        val page = runCatching { MusicParse.queue(tube.next(song.id, null)).also { MusicLikes.learn(it.likes) }.lyrics }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
        return MusicTube.lyrics(app(context)).of(song, page)
    }

    /** A playlist or an album from its start, or shuffled. */
    fun playAll(context: Context, songs: List<Song>, shuffle: Boolean, playlistId: String?) {
        if (songs.isEmpty()) return
        play(context, if (shuffle) songs.shuffled() else songs, 0, playlistId)
    }

    /**
     * A live radio station from its first stream (Radio en directo): the queue holds it alone, as a song named after it
     * with its logo, for the capsule and Música's light. No seeking, no history; its song comes from its stream ([onAir]).
     */
    fun playStation(context: Context, station: Station) {
        if (station.streams.isEmpty()) return
        leaveEpisode(context)
        growing?.cancel()
        pinging?.cancel()
        queue = listOf(Song(STATION + station.id, station.title, cover = station.cover))
        index = 0
        more = null
        radio = null
        this.station = station
        onAir = null
        stationFailed = false
        streamsFailed = 0
        pausedAt = 0L
        loading = true
        wantsPlay = true
        changes++
        connect(context) { player -> tune(player, station, 0) }
        Out.i("radio: a station put on (${station.streams.size} streams, the first ${if (station.streams[0].hls) "HLS" else "a plain stream"})")
    }

    /** The station's stream [at] put on, at what airs now. */
    private fun tune(player: MediaController, station: Station, at: Int) {
        streamAt = at.coerceIn(0, station.streams.lastIndex)
        // Live from here: the play below must not tune it once more (onPlayWhenReadyChanged)
        pausedAt = 0L
        player.setMediaItem(stationItem(station, station.streams[streamAt]))
        player.prepare()
        player.play()
    }

    private fun stationItem(station: Station, stream: RadioStream): MediaItem = MediaItem.Builder()
        .setMediaId(STATION + station.id)
        .setUri(stream.url)
        .apply { if (stream.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
        // No title: the stream's own (its ICY StreamTitle) fills it, and the item's would cover it
        .setMediaMetadata(MediaMetadata.Builder().setStation(station.title).setDisplayTitle(station.title)
            .setArtworkUri(MusicParse.sized(station.cover, 544)?.let(Uri::parse)).build())
        .build()

    /**
     * A station's stream failed: an HLS stream left behind goes back to its live edge; else the station's next stream,
     * each once in a row. With none left the station waits ([stationFailed]) until Reproducir tries again from its first.
     */
    private fun stationError(station: Station, error: PlaybackException) {
        val player = controller ?: return
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        streamsFailed++
        Out.i("radio: a stream failed (${error.errorCodeName}), $streamsFailed of ${station.streams.size}")
        if (streamsFailed < station.streams.size) {
            loading = true
            tune(player, station, (streamAt + 1) % station.streams.size)
        } else {
            stationFailed = true
            loading = false
        }
    }

    /**
     * A podcast's episode from where it was left (PodcastStore; from its start once heard): the queue holds it alone, as a
     * song named after it, its podcast as its artist and the podcast's artwork as its cover. ±15 and 30 s go along it
     * ([seekBy]); its place is kept every 15 s while it plays, and as it pauses, ends or gives way.
     */
    fun playEpisode(context: Context, podcast: Podcast, episode: Episode) {
        leaveEpisode(context)
        leaveStation()
        growing?.cancel()
        pinging?.cancel()
        // Where it was left: Vesper's place, else YouTube's for one of its episodes (seen halfway on the phone)
        val start = PodcastStore.startAt(podcast.id, episode)
        queue = listOf(episodeSong(podcast, episode))
        index = 0
        more = null
        radio = null
        this.episode = PlayingEpisode(podcast, episode)
        episodeFailed = false
        standInPosition = null
        loading = true
        wantsPlay = true
        changes++
        connect(context) { player ->
            player.setMediaItem(episodeItem(podcast, episode), start)
            player.prepare()
            player.play()
        }
        keeping = scope.launch {
            while (true) {
                delay(KEEP_EVERY_MS)
                if (playing) noteEpisode()
            }
        }
        Out.i("podcasts: an episode put on${if (start > 0) ", where it was left" else ""}")
    }

    private fun episodeKey(podcast: Podcast, episode: Episode) = EPISODE + PodcastKept.key(podcast.id, episode.id)

    // A YouTube episode from a row knows its show's name alone: its own picture stands in for the show's artwork
    private fun episodeSong(podcast: Podcast, episode: Episode) = Song(episodeKey(podcast, episode), episode.title,
        listOf(ArtistRef(null, podcast.title)), seconds = episode.seconds, cover = podcast.cover ?: episode.cover)

    private fun episodeItem(podcast: Podcast, episode: Episode): MediaItem = MediaItem.Builder()
        .setMediaId(episodeKey(podcast, episode))
        .setUri(episode.audio)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(episode.title).setArtist(podcast.title)
            .setArtworkUri(MusicParse.sized(podcast.cover ?: episode.cover, 544)?.let(Uri::parse)).build())
        .build()

    /** Where the episode that plays was left, kept on the device ([ended]: heard to its end). */
    private fun noteEpisode(ended: Boolean = false) {
        val now = episode ?: return
        val context = app ?: return
        val player = controller ?: return
        if (player.currentMediaItem?.mediaId != episodeKey(now.podcast, now.episode)) return
        val length = player.duration.takeIf { it > 0 } ?: ((now.episode.seconds ?: 0) * 1000L)
        val at = if (ended) length else player.currentPosition
        if (at <= 0L) return
        PodcastStore.note(context, now.podcast.id, now.episode.id, at, length)
    }

    /** Anything else from now on: the episode's place kept, its state gone. */
    private fun leaveEpisode(context: Context?) {
        if (episode == null) return
        if (app == null) app = context?.applicationContext
        noteEpisode()
        keeping?.cancel()
        keeping = null
        episode = null
        episodeFailed = false
    }

    /** Songs from now on: the station's state goes. */
    private fun leaveStation() {
        station = null
        onAir = null
        stationFailed = false
        streamsFailed = 0
        pausedAt = 0L
    }

    /** More songs at the queue's end, in the player too (through the controller once it is there). */
    private fun append(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        queue = queue + songs
        connect(context) { it.addMediaItems(songs.map(::item)) }
    }

    /**
     * Pause or play. A station pauses and plays as asked (a long pause comes back to what airs now:
     * onPlayWhenReadyChanged), and one that could not be heard, or stopped, is tried again from its first stream.
     */
    fun toggle() {
        val player = controller ?: return
        val now = station
        if (now != null) {
            when {
                stationFailed || player.playbackState == Player.STATE_IDLE -> {
                    stationFailed = false
                    streamsFailed = 0
                    loading = true
                    tune(player, now, 0)
                }
                player.playWhenReady -> player.pause()
                else -> player.play()
            }
            return
        }
        // An episode that could not be heard, or that ended: again, from where it was (from its start once ended)
        if (episode != null && (episodeFailed || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            episodeFailed = false
            loading = true
            player.prepare()
            player.play()
            return
        }
        if (player.isPlaying) player.pause() else player.play()
    }

    fun pause() {
        controller?.takeIf { it.playWhenReady }?.pause()
    }

    /** Play again what was paused (an episode's sound, after its video opened from Sonando ahora). */
    fun resume() {
        controller?.takeIf { !it.playWhenReady }?.play()
    }

    /** A song of the queue; a station has none to go to. */
    fun skipTo(position: Int) {
        if (station != null) return
        val player = controller ?: return
        if (position in 0 until player.mediaItemCount) player.seekTo(position, 0L)
    }

    fun next() {
        if (station != null) return
        controller?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
    }

    /** Back to the song's start, or to the one before within its first 3 s (a station: nothing, it is live). */
    fun previous() {
        if (station != null) return
        val player = controller ?: return
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0L) else player.seekToPreviousMediaItem()
    }

    fun seekBy(ms: Long) {
        if (station != null) return
        val player = controller ?: return
        val end = player.duration.takeIf { it > 0 } ?: return
        player.seekTo((player.currentPosition + ms).coerceIn(0L, end - 500))
    }

    /** Straight to [ms] of what plays (Sonando ahora's bar); a station is live, with no place to go to. */
    fun seekTo(ms: Long) {
        if (station != null) return
        val player = controller
        if (player == null) {
            // The shots' stand-in, with no player: the place it shows goes there
            val end = duration()
            if (end > 0) standInPosition = ms.coerceIn(0L, end - 500)
            return
        }
        val end = player.duration.takeIf { it > 0 } ?: return
        player.seekTo(ms.coerceIn(0L, end - 500))
    }

    fun position(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: standInPosition ?: 0L
    fun duration(): Long = controller?.duration?.takeIf { it > 0 } ?: ((current?.seconds ?: 0) * 1000L)

    /** The shots' queue: songs on show, nothing played; [playing] as if it played (else paused). */
    internal fun preset(songs: List<Song>, at: Int, playing: Boolean = songs.isNotEmpty()) {
        queue = songs
        index = at
        this.playing = playing
        wantsPlay = playing
        leaveStation()
        episode = null
        episodeFailed = false
        standInPosition = null
    }

    /** The shots' episode: on show [at] ms in, nothing played; [playing] as if it played (else paused). */
    internal fun presetEpisode(podcast: Podcast, episode: Episode, at: Long, playing: Boolean = true) {
        preset(listOf(episodeSong(podcast, episode)), 0, playing)
        this.episode = PlayingEpisode(podcast, episode)
        standInPosition = at
    }

    /** The shots' station: on show with [onAir]'s line, nothing played; [playing] as if it played (else paused). */
    internal fun presetStation(station: Station, onAir: String?, playing: Boolean = true) {
        preset(listOf(Song(STATION + station.id, station.title, cover = station.cover)), 0, playing)
        this.station = station
        this.onAir = onAir
    }

    /** Everything stops and the queue goes (Sonando ahora's Detener). */
    fun stop() {
        leaveEpisode(null)
        controller?.run {
            stop()
            clearMediaItems()
        }
        queue = emptyList()
        index = -1
        playing = false
        loading = false
        wantsPlay = false
        more = null
        radio = null
        leaveStation()
        changes++
    }

    private fun listener(context: Context) = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
            if (isPlaying) loading = false
            if (isPlaying && station != null) {
                streamsFailed = 0
                stationFailed = false
            }
            if (isPlaying) episodeFailed = false
            // An episode paused (by hand, by a video, by the remote): where it was left
            if (!isPlaying && episode != null) noteEpisode()
            if (isPlaying) ping(context)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            loading = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED && episode != null) noteEpisode(ended = true)
        }

        /** A station paused (by hand, by a video, by the remote's key) and played again a while later: what airs now. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            wantsPlay = playWhenReady
            val now = station ?: return
            if (!playWhenReady) {
                pausedAt = SystemClock.elapsedRealtime()
                return
            }
            val paused = pausedAt
            pausedAt = 0L
            val player = controller ?: return
            if (paused != 0L && SystemClock.elapsedRealtime() - paused > RETUNE_AFTER_MS && player.playbackState != Player.STATE_IDLE) {
                loading = true
                tune(player, now, streamAt)
            }
        }

        /** What a station's stream says plays now (its ICY title), for Sonando ahora's line. */
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            val now = station ?: return
            if (controller?.currentMediaItem?.mediaId != STATION + now.id) return
            onAir = RadioNow.line(mediaMetadata.title, mediaMetadata.artist, now.title)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = controller ?: return
            index = player.currentMediaItemIndex
            changes++
            warmNext(context)
            if (index >= queue.size - 3) grow(context)
            ping(context)
        }

        override fun onPlayerError(error: PlaybackException) {
            station?.let { now -> return stationError(now, error) }
            if (episode != null) {
                Out.i("podcasts: an episode could not be heard (${error.errorCodeName})")
                episodeFailed = true
                loading = false
                return
            }
            Out.failure("music: playback failed", error)
            // A song that cannot be had gives way to the next
            val player = controller ?: return
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            }
        }
    }

    /** The next song's sound asked ahead, so it follows with no wait. */
    private fun warmNext(context: Context) {
        val next = queue.getOrNull(index + 1) ?: return
        val http = app(context).http
        scope.launch(Dispatchers.IO) { runCatching { SongStreams.url(http, next.id) } }
    }

    /** More of a radio as it nears its end. */
    private fun grow(context: Context) {
        val token = more ?: return
        if (growing?.isActive == true) return
        growing = scope.launch {
            val queue = runCatching { MusicParse.queue(tube(context).nextMore(token, radio)) }.getOrNull() ?: return@launch
            MusicLikes.learn(queue.likes)
            more = queue.more
            val known = this@MusicHub.queue.map { it.id }.toSet()
            append(context, queue.songs.filter { it.id !in known })
        }
    }

    /**
     * The song in the account's YouTube Music history once it has played 5 s (signed in only): the player answer's ping
     * (NewPipe's signature timestamp for it), as YouTube Music's own apps send it.
     */
    private fun ping(context: Context) {
        if (station != null || episode != null) return
        val song = current ?: return
        if (MusicStore.load(context) == null) return
        if (pinging?.isActive == true && pinged == song.id) return
        if (pinged == song.id) return
        pinging?.cancel()
        pinging = scope.launch {
            delay(5000)
            if (current?.id != song.id || !playing) return@launch
            pinged = song.id
            runCatching {
                withContext(Dispatchers.IO) {
                    val tube = tube(context)
                    val sts = runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(song.id) }.getOrNull()
                    val url = MusicParse.playbackPing(tube.player(song.id, radio, sts)) ?: return@withContext
                    tube.ping(url, InnerTube.cpn(), radio)
                    Out.i("music: a play in the history")
                }
            }.onFailure { if (it is CancellationException) throw it; Out.i("music: no history ping (${it.javaClass.simpleName})") }
        }
    }
    private var pinged: String? = null
}

/** The app's one InnerTube client, signed in with the account kept on the device while there is one; its lyrics. */
object MusicTube {
    @Volatile
    private var made: InnerTube? = null
    @Volatile
    private var words: MusicLyrics? = null

    fun of(app: VesperApp): InnerTube = made ?: synchronized(this) {
        made ?: InnerTube(app.http) { MusicStore.load(app) }.also { made = it }
    }

    fun lyrics(app: VesperApp): MusicLyrics = words ?: synchronized(this) {
        words ?: MusicLyrics(app.http, of(app)).also { words = it }
    }

    /** The shots' lyrics for a song, with no request. */
    internal fun presetLyrics(id: String, lyrics: Lyrics) {
        pending[id] = lyrics
    }

    /** Lyrics set before the lyrics' keeper was made (the shots'). */
    internal val pending = HashMap<String, Lyrics>()
}
