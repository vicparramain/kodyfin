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
import org.schabi.newpipe.extractor.stream.VideoStream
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
                    val why = when (e) {
                        is AgeRestrictedContentException -> Unplayable.AGE
                        is GeographicRestrictionException -> Unplayable.REGION
                        is ReCaptchaException -> Unplayable.BLOCKED
                        is ContentNotAvailableException -> Unplayable.GONE
                        else -> Unplayable.FAILED
                    }
                    Out.failure("youtube: no streams (${why.name.lowercase()})", e)
                    throw YouTubeException(why, e)
                }
            }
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
