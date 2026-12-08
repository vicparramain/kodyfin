package com.vesper.tv.youtube

import android.media.MediaCodecList
import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.downloader.Request as PipeRequest
import org.schabi.newpipe.extractor.downloader.Response as PipeResponse

/** Why a video's streams could not be had, in words the screens turn into their own. */
enum class Unplayable { GONE, AGE, REGION, BLOCKED, FAILED }

class YouTubeException(val why: Unplayable, cause: Throwable? = null) : Exception(why.name, cause)

/**
 * YouTube's streams through NewPipe Extractor (GPL-3.0, NewPipe's own library; v0.27.1 asks as YouTube's visionOS app
 * does and needs no poToken): a video's id in, its streams chosen for Media3 out ([StreamPick]). Every request goes
 * through the app's OkHttp client, so the Guard sees each (YouTube's InnerTube reads, the player's code, the streams).
 * Nothing here is signed in: a trailer and a song's bytes are asked as anyone would. The log names no video.
 */
object YouTube {
    /** NewPipe's own desktop agent, for what is not the visionOS client's (NewPipe's DownloaderImpl). */
    const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    @Volatile
    private var ready = false
    /** One extraction at a time: NewPipe keeps YouTube's player code in static fields, and the Streamer has few cores. */
    private val turn = Mutex()

    @Synchronized
    fun init(http: OkHttpClient) {
        if (ready) return
        NewPipe.init(Http(http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()), Localization("es", "ES"), ContentCountry("ES"))
        ready = true
    }

    /** The agent a stream's bytes must be asked with: the visionOS app's for its addresses, NewPipe's desktop one else. */
    fun agentFor(url: String): String =
        if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null) else AGENT

    /**
     * A video's streams: with [picture] a picture and its sound (a trailer), else the sound alone (a song). Throws
     * [YouTubeException] with why when there are none to play.
     */
    suspend fun streams(http: OkHttpClient, videoId: String, picture: Boolean, language: String? = "es"): Chosen =
        withContext(Dispatchers.IO) {
            init(http)
            turn.withLock {
                val started = System.nanoTime()
                try {
                    val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
                    extractor.fetchPage()
                    val audios = extractor.audioStreams.mapNotNull(::audioOf)
                    val audio = StreamPick.audio(audios, language) ?: throw YouTubeException(Unplayable.FAILED)
                    val video = if (!picture) null else {
                        StreamPick.video(extractor.videoOnlyStreams.mapNotNull(::videoOf), vp9 = Decoders.vp9)
                            ?: throw YouTubeException(Unplayable.FAILED)
                    }
                    val seconds = runCatching { extractor.length }.getOrDefault(0L)
                    Out.i("youtube: streams in ${(System.nanoTime() - started) / 1_000_000} ms" +
                        (video?.let { " (${it.height}p ${it.codec.substringBefore('.')})" } ?: "") + ", sound ${audio.codec.substringBefore('.')}")
                    Chosen(video, audio, runCatching { extractor.name }.getOrDefault(""), seconds)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YouTubeException) {
                    throw e
                } catch (e: Exception) {
                    throw unplayable("youtube: no streams", e)
                }
            }
        }

    /** A live stream now: its HLS address (YouTube's Apple app's, picture and sound apart), the agent its requests take, its frame rate where known. */
    data class Live(val hls: String, val agent: String, val fps: Float)

    /** The live last found for each live page, and when: kept a while, asked again after a play that failed. */
    private val lives = HashMap<String, Pair<Live, Long>>()
    private const val LIVE_KEPT_MS = 20 * 60_000L
    /** One finding at a time: OK while Directo's rest finds it waits for that one, and takes it. */
    private val liveTurn = Mutex()

    /**
     * What a channel's live page ([link], "https://www.youtube.com/channel/<id>/live") plays now, for Vesper's channel
     * player: the live's video as the page names it, then NewPipe's HLS address for that video. [fresh]: found again, not
     * the one kept. Throws [YouTubeException] where there is none (GONE while the channel is not live). The log names no
     * channel nor video.
     */
    suspend fun live(http: OkHttpClient, link: String, fresh: Boolean = false): Live = withContext(Dispatchers.IO) {
        liveTurn.withLock { findLive(http, link, fresh) }
    }

    private suspend fun findLive(http: OkHttpClient, link: String, fresh: Boolean): Live {
        if (!fresh) {
            synchronized(lives) { lives[link] }?.takeIf { System.currentTimeMillis() - it.second < LIVE_KEPT_MS }
                ?.let { return it.first }
        }
        init(http)
        val started = System.nanoTime()
        val videoId = try {
            liveVideoOf(http, link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.failure("youtube: the live page", e)
            throw YouTubeException(Unplayable.FAILED, e)
        }
        if (videoId == null) {
            Out.i("youtube: the channel is not live")
            throw YouTubeException(Unplayable.GONE)
        }
        return turn.withLock {
            try {
                val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
                extractor.fetchPage()
                if (extractor.streamType != StreamType.LIVE_STREAM) throw YouTubeException(Unplayable.GONE)
                val hls = extractor.hlsUrl.takeIf { it.isNotEmpty() } ?: throw YouTubeException(Unplayable.FAILED)
                // Its picture's rate, for the display's mode before the first frame (Spain's broadcasters: 25 or 50)
                val fps = runCatching {
                    (extractor.videoOnlyStreams + extractor.videoStreams).filter { it.height in 1..1080 }.maxOfOrNull { it.fps }
                }.getOrNull() ?: 0
                Out.i("youtube: live in ${(System.nanoTime() - started) / 1_000_000} ms" + if (fps > 0) " ($fps fps)" else "")
                Live(hls, YoutubeParsingHelper.getVisionOsUserAgent(null), fps.toFloat()).also { live ->
                    synchronized(lives) { lives[link] = live to System.currentTimeMillis() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: YouTubeException) {
                throw e
            } catch (e: Exception) {
                throw unplayable("youtube: no live", e)
            }
        }
    }

    /** The live's video on a channel's live page, null while the channel is not live (the page is then the channel's). */
    private fun liveVideoOf(http: OkHttpClient, link: String): String? {
        val request = Request.Builder().url(link).header("User-Agent", AGENT).header("Accept-Language", "es-ES,es;q=0.9")
            // NewPipe's consent cookie (YoutubeParsingHelper's SOCS): no consent page in the EU
            .header("Cookie", "SOCS=CAE=").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("answered ${response.code}")
            return liveVideoIn(response.body?.string().orEmpty())
        }
    }

    private val CANONICAL = Regex("""<link rel="canonical" href="https://www\.youtube\.com/watch\?v=([A-Za-z0-9_-]{11})""")

    /** The video a live page names: its canonical watch address while the channel is live, none else. Pure, tested. */
    fun liveVideoIn(page: String): String? = CANONICAL.find(page)?.groupValues?.get(1)

    /** Why [e] left nothing to play, logged after [what], as the screens' [YouTubeException]. */
    private fun unplayable(what: String, e: Exception): YouTubeException {
        val why = when (e) {
            is AgeRestrictedContentException -> Unplayable.AGE
            is GeographicRestrictionException -> Unplayable.REGION
            is ReCaptchaException -> Unplayable.BLOCKED
            is ContentNotAvailableException -> Unplayable.GONE
            else -> Unplayable.FAILED
        }
        Out.failure("$what (${why.name.lowercase()})", e)
        return YouTubeException(why, e)
    }

    private fun audioOf(stream: AudioStream): StreamFmt? {
        if (!stream.isUrl || stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) return null
        val format = stream.format ?: return null
        // Its bitrate in bits a second (the itag's); NewPipe's average bitrate is in kilobits (50, 70, 160 for Opus)
        val bitrate = stream.bitrate.takeIf { it > 0 } ?: (stream.averageBitrate * 1000)
        return StreamFmt(stream.content, stream.itag, format.mimeType, stream.codec.orEmpty(), bitrate = bitrate,
            language = stream.audioLocale?.language?.takeIf { it.isNotEmpty() },
            kind = when (stream.audioTrackType) {
                AudioTrackType.ORIGINAL -> AudioKind.ORIGINAL
                AudioTrackType.DUBBED -> AudioKind.DUBBED
                AudioTrackType.DESCRIPTIVE -> AudioKind.DESCRIPTIVE
                AudioTrackType.SECONDARY -> AudioKind.SECONDARY
                null -> AudioKind.UNKNOWN
            })
    }

    private fun videoOf(stream: VideoStream): StreamFmt? {
        if (!stream.isUrl || stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) return null
        val format = stream.format ?: return null
        return StreamFmt(stream.content, stream.itag, format.mimeType, stream.codec.orEmpty(), stream.width, stream.height,
            stream.fps, stream.bitrate)
    }

    /** NewPipe's requests on the app's OkHttp client (and so through the Guard), as NewPipe's own DownloaderImpl makes them. */
    private class Http(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: PipeRequest): PipeResponse {
            val body = request.dataToSend()?.toRequestBody()
            val builder = Request.Builder().url(request.url()).method(request.httpMethod(), body).header("User-Agent", AGENT)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            client.newCall(builder.build()).execute().use { response ->
                if (response.code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                return PipeResponse(response.code, response.message, response.headers.toMultimap(), response.body?.string(),
                    response.request.url.toString())
            }
        }
    }
}

/** Whether the device decodes VP9 in hardware (the Streamer's MediaTek does; a phone's emulator may not). */
object Decoders {
    val vp9: Boolean by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                !info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals("video/x-vnd.on2.vp9", ignoreCase = true) }
            }
        }.getOrDefault(false)
    }
}
