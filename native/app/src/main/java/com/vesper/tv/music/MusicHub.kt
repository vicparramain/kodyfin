package com.vesper.tv.music

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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
 * or a trailer stops it ([pause]). Its calls are the main thread's.
 */
object MusicHub {
    /** The songs queued, the one playing (its place), whether it plays, whether it is being fetched. */
    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    /** One more for each song that comes, so a screen that shows the song reads its lyrics again. */
    var changes by mutableIntStateOf(0)
        private set

    val current: Song? get() = queue.getOrNull(index)
    /** Something is queued: the clock's capsule's mark and Sonando ahora have something to show. */
    val active: Boolean get() = current != null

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
        queue = songs
        index = start.coerceIn(0, songs.lastIndex)
        more = moreToken
        radio = playlistId
        loading = true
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
            val start = queue.songs.indexOfFirst { it.id == videoId }.coerceAtLeast(0)
            play(context, queue.songs, start, queue.playlistId ?: playlistId, queue.more)
        }
    }

    /** A song's lyrics (MusicLyrics): its lyrics' page from what plays after it (next), then the lyrics themselves. */
    suspend fun lyrics(context: Context, song: Song): Lyrics? {
        val words = MusicTube.lyrics(app(context))
        words.cached(song.id)?.let { return it.lyrics }
        val tube = tube(context)
        val page = runCatching { MusicParse.queue(tube.next(song.id, null)).lyrics }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
        return MusicTube.lyrics(app(context)).of(song, page)
    }

    /** A playlist or an album from its start, or shuffled. */
    fun playAll(context: Context, songs: List<Song>, shuffle: Boolean, playlistId: String?) {
        if (songs.isEmpty()) return
        play(context, if (shuffle) songs.shuffled() else songs, 0, playlistId)
    }

    /** More songs at the queue's end, in the player too (through the controller once it is there). */
    private fun append(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        queue = queue + songs
        connect(context) { it.addMediaItems(songs.map(::item)) }
    }

    fun toggle() {
        val player = controller ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun pause() {
        controller?.takeIf { it.playWhenReady }?.pause()
    }

    fun skipTo(position: Int) {
        val player = controller ?: return
        if (position in 0 until player.mediaItemCount) player.seekTo(position, 0L)
    }

    fun next() {
        controller?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
    }

    /** Back to the song's start, or to the one before within its first 3 s. */
    fun previous() {
        val player = controller ?: return
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0L) else player.seekToPreviousMediaItem()
    }

    fun seekBy(ms: Long) {
        val player = controller ?: return
        val end = player.duration.takeIf { it > 0 } ?: return
        player.seekTo((player.currentPosition + ms).coerceIn(0L, end - 500))
    }

    fun position(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
    fun duration(): Long = controller?.duration?.takeIf { it > 0 } ?: ((current?.seconds ?: 0) * 1000L)

    /** The shots' queue: songs on show, nothing played; [playing] as if it played (else paused). */
    internal fun preset(songs: List<Song>, at: Int, playing: Boolean = songs.isNotEmpty()) {
        queue = songs
        index = at
        this.playing = playing
    }

    /** Everything stops and the queue goes (Sonando ahora's Detener). */
    fun stop() {
        controller?.run {
            stop()
            clearMediaItems()
        }
        queue = emptyList()
        index = -1
        playing = false
        loading = false
        more = null
        radio = null
        changes++
    }

    private fun listener(context: Context) = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
            if (isPlaying) loading = false
            if (isPlaying) ping(context)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            loading = playbackState == Player.STATE_BUFFERING
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = controller ?: return
            index = player.currentMediaItemIndex
            changes++
            warmNext(context)
            if (index >= queue.size - 3) grow(context)
            ping(context)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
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
