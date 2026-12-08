package com.vesper.tv.youtube

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * A YouTube stream's bytes for Media3, asked as YouTube's own apps ask googlevideo (NewPipe's YoutubeHttpDataSource):
 * a POST with the body "x\0", the request's number (rn) and the bytes wanted as a range parameter, with the visionOS
 * app's agent for its addresses. A long read goes in pieces of [CHUNK] (the length the address names, clen), so no
 * single request runs for a whole film and none is cut short by the server. Through the app's client, so the Guard
 * sees each (POST /videoplayback on googlevideo alone).
 */
@UnstableApi
class GoogleVideoSource(private val http: OkHttpClient) : BaseDataSource(true) {

    class Factory(private val http: OkHttpClient) : DataSource.Factory {
        override fun createDataSource(): DataSource = GoogleVideoSource(http)
    }

    private var spec: DataSpec? = null
    private var call: Call? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var opened = false
    /** The next byte to read in the file, and the last one wanted (-1 for the file's end where its length is unknown). */
    private var next = 0L
    private var last = -1L
    /** What is left of the piece open now. */
    private var pieceLeft = 0L
    private var requests = 0
    /** Pieces in a row that ended before giving a byte: a second one is an error, never a loop. */
    private var emptyPieces = 0

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        transferInitializing(dataSpec)
        val total = GoogleVideoUrl.contentLength(dataSpec.uri.toString())
        next = dataSpec.position
        last = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.position + dataSpec.length - 1
            total != null -> total - 1
            else -> -1L
        }
        openPiece(dataSpec)
        opened = true
        transferStarted(dataSpec)
        return if (last >= 0) last - dataSpec.position + 1 else C.LENGTH_UNSET.toLong()
    }

    /** The piece from [next] on: up to [CHUNK] bytes, or what is left of the file when its length is unknown. */
    private fun openPiece(dataSpec: DataSpec) {
        closePiece()
        val end = if (last >= 0) minOf(last, next + CHUNK - 1) else -1L
        val url = GoogleVideoUrl.piece(dataSpec.uri.toString(), ++requests, next, end)
        val request = Request.Builder().url(url).post(BODY.toRequestBody(null))
            .header("User-Agent", YouTube.agentFor(url))
            .header("Accept-Encoding", "identity")
            .build()
        val made = http.newCall(request)
        call = made
        val got = try {
            made.execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        if (!got.isSuccessful) {
            val headers = got.headers.toMultimap()
            got.close()
            throw HttpDataSource.InvalidResponseCodeException(got.code, got.message, null, headers, dataSpec, ByteArray(0))
        }
        response = got
        val body = got.body ?: throw HttpDataSource.HttpDataSourceException("no body", dataSpec,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        stream = body.byteStream()
        pieceLeft = if (end >= 0) end - next + 1 else body.contentLength().takeIf { it >= 0 } ?: Long.MAX_VALUE
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val dataSpec = spec ?: return C.RESULT_END_OF_INPUT
        if (last in 0 until next) return C.RESULT_END_OF_INPUT
        if (pieceLeft <= 0L) {
            if (last < 0) return C.RESULT_END_OF_INPUT
            openPiece(dataSpec)
        }
        val wanted = minOf(length.toLong(), pieceLeft).toInt()
        val read = try {
            stream?.read(buffer, offset, wanted) ?: -1
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_READ)
        }
        if (read < 0) {
            // A piece that ended early: the next one goes on from here, unless the file's end is unknown
            if (last < 0) return C.RESULT_END_OF_INPUT
            pieceLeft = 0
            if (next > last) return C.RESULT_END_OF_INPUT
            if (++emptyPieces >= 2) {
                throw HttpDataSource.HttpDataSourceException("googlevideo gave nothing", dataSpec,
                    androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSource.HttpDataSourceException.TYPE_READ)
            }
            return read(buffer, offset, length)
        }
        if (read > 0) emptyPieces = 0
        next += read
        pieceLeft -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap() ?: emptyMap()

    override fun close() {
        closePiece()
        if (opened) {
            opened = false
            transferEnded()
        }
        spec = null
    }

    private fun closePiece() {
        runCatching { stream?.close() }
        response?.close()
        stream = null
        response = null
        call = null
    }

    companion object {
        /** What YouTube's apps POST to googlevideo. */
        private val BODY = byteArrayOf(0x78, 0)
        /** A piece of a stream asked at once: 4 MB, two seconds of a 1080p trailer's picture, a song's sound whole. */
        const val CHUNK = 4L * 1024 * 1024
    }
}

/** A googlevideo address's parts: its length (clen) and a piece's request (rn, range). Pure, tested. */
object GoogleVideoUrl {
    fun contentLength(url: String): Long? =
        Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }

    /** The address for request number [number] of the bytes [from] to [to] (-1: to the end). */
    fun piece(url: String, number: Int, from: Long, to: Long): String {
        val joiner = if ('?' in url) "&" else "?"
        val range = if (from == 0L && to < 0) "" else "&range=$from-" + if (to >= 0) to.toString() else ""
        return "$url${joiner}rn=$number$range"
    }
}
