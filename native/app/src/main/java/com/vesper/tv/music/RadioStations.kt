package com.vesper.tv.music

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Radio en directo's stations: TDTChannels' radio list ([RadioList]), asked as Música opens and at most once a day
 * ([RadioKept.due]), kept on the device ("radio-stations.json") as Vesper reads it. Nothing is asked in the background:
 * no timer, no keeper; a station's song comes inside its own stream (ICY). Logs carry counts only, never a station.
 */
object RadioStations {
    private const val FILE = "radio-stations.json"
    private const val AGENT = "Vesper/0.0.1 (radio)"

    /** The stations last read, for Música's row and Sonando ahora's list at once. */
    @Volatile
    var cached: List<Station> = emptyList()
        private set

    /** Every read and write of the file, and the times below, one at a time. */
    private val lock = Mutex()
    /** Whether the file was read (once in the app's life), when its list was made and when one was last asked for. */
    private var read = false
    private var made = 0L
    private var tried = 0L

    /** The stations kept on the device. */
    suspend fun kept(context: Context): List<Station> = lock.withLock {
        load(context)
        cached
    }

    /** The file read once, under [lock]: its stations and its times. */
    private suspend fun load(context: Context) {
        if (read) return
        read = true
        val kept = withContext(Dispatchers.IO) { RadioKept.read(readFile(context)) } ?: return
        made = kept.made
        tried = kept.tried
        if (cached.isEmpty()) cached = kept.stations
    }

    /**
     * TDTChannels' list again where the one kept is a day old, or none is (an hour between tries then): the new stations,
     * or null where nothing was asked or the answer could not be read (the kept list stays).
     */
    suspend fun refresh(context: Context): List<Station>? = lock.withLock {
        load(context)
        val now = System.currentTimeMillis()
        if (!RadioKept.due(made, tried, now)) return@withLock null
        tried = now
        val keptSince = made
        val keptStations = cached
        withContext(Dispatchers.IO) {
            // The try is noted first, so one that fails waits as long as one that succeeds
            writeFile(context, RadioKept(keptSince, now, keptStations).write())
            val started = System.currentTimeMillis()
            val stations = try {
                RadioList.stations(JSONObject(fetch(context)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.i("radio: the list did not come (${e.javaClass.simpleName})")
                return@withContext null
            }
            if (stations.isEmpty()) {
                Out.i("radio: the list held no station Vesper can play")
                return@withContext null
            }
            writeFile(context, RadioKept(now, now, stations).write())
            made = now
            cached = stations
            Out.i("radio: ${stations.size} stations (${stations.count { it.kind == StationKind.NATIONAL }} national, " +
                "${stations.count { s -> s.streams.any { it.hls } }} by HLS) in ${System.currentTimeMillis() - started} ms")
            stations
        }
    }

    /** The shots' stations: set by hand, as if asked just now, so nothing is read or asked. */
    internal fun preset(stations: List<Station>) {
        cached = stations
        read = true
        made = System.currentTimeMillis()
        tried = made
    }

    private fun fetch(context: Context): String {
        val http = VesperApp.of(context).http
        val request = Request.Builder().url(RadioList.URL).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body?.string() ?: throw IOException("no body")
        }
    }

    private fun readFile(context: Context): String? =
        File(context.filesDir, FILE).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    private fun writeFile(context: Context, text: String) {
        val target = File(context.filesDir, FILE)
        val incoming = File(context.filesDir, "$FILE.new")
        runCatching {
            incoming.writeText(text)
            if (!incoming.renameTo(target)) {
                target.delete()
                incoming.renameTo(target)
            }
        }.onFailure { Out.i("radio: the list was not kept (${it.javaClass.simpleName})") }
    }
}
