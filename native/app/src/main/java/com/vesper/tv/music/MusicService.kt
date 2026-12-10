package com.vesper.tv.music

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.vesper.tv.MainActivity
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.youtube.GoogleVideoSource
import com.vesper.tv.youtube.YouTube
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * Music that keeps playing while the household browses Vesper (the household's wish, 8 December 2026): Media3's
 * ExoPlayer in a MediaSessionService, so Android keeps it alive with its session and the remote's media keys reach it.
 * Its items are songs by id ("ytm://<videoId>"), each turned into its sound's address as it is opened ([SongStreams]:
 * NewPipe's, kept some hours), its bytes asked as YouTube's apps ask them ([GoogleVideoSource]); a radio station's
 * stream by its own HTTPS address, and a podcast's episode by its own through the outside client ([MusicSources]). The
 * sound goes out as the video player's does (HDMI, the soundbar);
 * a video or a trailer takes the audio focus and the music stops for it. While it plays, the TV's own sleep is held off
 * ([MusicAwake]).
 */
@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null
    private var awake: MusicAwake.Keeper? = null

    override fun onCreate() {
        super.onCreate()
        val http = VesperApp.of(this).http
        val sources = ResolvingDataSource.Factory(GoogleVideoSource.Factory(http)) { spec ->
            val uri = spec.uri
            if (uri.scheme != SongStreams.SCHEME) spec else spec.withUri(Uri.parse(SongStreams.urlBlocking(http, uri.host.orEmpty())))
        }
        // A radio station's stream (HTTPS, its own host) goes by plain OkHttp: Media3 asks it for its ICY titles itself
        val stations = OkHttpDataSource.Factory(http).setUserAgent(STATION_AGENT)
        // A podcast's episode, from wherever its feed says, through the outside client (Guard.OutsideReads: reads, HTTPS,
        // as nobody, public addresses alone)
        val episodes = OkHttpDataSource.Factory(VesperApp.of(this).outside).setUserAgent(Podcasts.AGENT)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(MusicSources(DefaultMediaSourceFactory(sources), DefaultMediaSourceFactory(stations),
                DefaultMediaSourceFactory(episodes)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // Google TV's sleep (30 minutes after the last key) held off while music plays, back a minute after it stops
        awake = MusicAwake.Keeper(this).also(player::addListener)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // The session's pictures (the notification's, Google TV's media card) through the outside client
        // (Guard.OutsideReads) too: Media3's own loader fetched them with Android's HTTP, past the Guard, and a podcast's
        // artwork comes from wherever its feed says; the songs' and stations' covers are plain public reads as well
        val pictures = CacheBitmapLoader(DataSourceBitmapLoader.Builder(this)
            .setDataSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(VesperApp.of(this).outside)))
            .build())
        session = MediaSession.Builder(this, player).setSessionActivity(open).setBitmapLoader(pictures).build()
        Out.i("music: the service started")
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Vesper gone from the recent apps: music that does not play goes with it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // The TV's own sleep back at once: nothing plays any more
        awake?.end()
        awake = null
        session?.run {
            player.release()
            release()
        }
        session = null
        Out.i("music: the service stopped")
        super.onDestroy()
    }

    private companion object {
        const val STATION_AGENT = "Vesper/0.0.1 (radio)"
    }
}

/**
 * The player's sources: a song ("ytm://<videoId>") through YouTube's own way of asking ([songs]), a podcast's episode
 * (its id "episode:...") through the outside client ([episodes]), anything else (a radio station's HTTPS stream, plain or
 * HLS) through [stations].
 */
@OptIn(UnstableApi::class)
private class MusicSources(private val songs: MediaSource.Factory, private val stations: MediaSource.Factory,
                           private val episodes: MediaSource.Factory) : MediaSource.Factory {
    private val all get() = listOf(songs, stations, episodes)

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        all.forEach { it.setDrmSessionManagerProvider(drmSessionManagerProvider) }
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        all.forEach { it.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy) }
    }

    override fun getSupportedTypes(): IntArray = stations.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource = when {
        mediaItem.localConfiguration?.uri?.scheme == SongStreams.SCHEME -> songs.createMediaSource(mediaItem)
        mediaItem.mediaId.startsWith(MusicHub.EPISODE) -> episodes.createMediaSource(mediaItem)
        else -> stations.createMediaSource(mediaItem)
    }
}

/**
 * A song's sound for the player: its id in, the address of its best sound out (NewPipe's streams, [YouTube.streams]),
 * kept 4 hours (YouTube's addresses last about six) and asked once for each song however often the player opens it.
 */
object SongStreams {
    const val SCHEME = "ytm"
    private const val KEEP_MS = 4 * 3600_000L
    private val kept = object : LinkedHashMap<String, Pair<Long, String>>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, String>>?) = size > 200
    }

    fun uri(videoId: String): Uri = Uri.parse("$SCHEME://$videoId")

    /** Kept, or asked now: the player's loading thread waits for it (a second or two, once a song). */
    fun urlBlocking(http: OkHttpClient, videoId: String): String {
        known(videoId)?.let { return it }
        return try {
            runBlocking { url(http, videoId) }
        } catch (e: Exception) {
            throw IOException("no stream for this song", e)
        }
    }

    suspend fun url(http: OkHttpClient, videoId: String): String {
        known(videoId)?.let { return it }
        val chosen = YouTube.streams(http, videoId, picture = false, language = null)
        synchronized(kept) { kept[videoId] = System.currentTimeMillis() to chosen.audio.url }
        return chosen.audio.url
    }

    private fun known(videoId: String): String? = synchronized(kept) {
        kept[videoId]?.takeIf { System.currentTimeMillis() - it.first < KEEP_MS }?.second
    }
}
