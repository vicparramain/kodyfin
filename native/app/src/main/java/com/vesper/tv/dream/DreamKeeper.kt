package com.vesper.tv.dream

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The screensaver's work in the background (the daily work's rules, as DailyKeeper's): Apple's list of aerials read
 * again once a week, and the clips of Chimenea and Naturaleza tranquila downloaded one at a time, on Wi-Fi or a cable (never a metered network),
 * only while nobody presses a key and nothing plays ([Quiet]), a pause before each, under the room Ajustes allows;
 * a download stops the moment a key is pressed or something plays, and goes on from where it stopped later. MainActivity
 * runs [run] while Vesper is started and the screensaver while it shows (the household away): one at a time.
 * The log counts files and megabytes, never names.
 */
object DreamKeeper {
    /** After Inicio's own requests, the weather's and the daily pass's start. */
    private const val START_AFTER_MS = 90_000L
    private const val LOOK_EVERY_MS = 20 * 60_000L
    private const val PAUSE_MS = 1_500L
    /** What the device keeps free whatever the room allows. */
    private const val RESERVE_BYTES = 1_500L * 1024 * 1024
    private const val CHUNK = 64 * 1024
    /** A failed download is tried again after this. */
    private const val RETRY_MS = 6 * 3_600_000L

    private val turn = Mutex()
    @Volatile
    private var undecodable: Set<String>? = null
    private val failedAt = HashMap<String, Long>()

    suspend fun run(context: Context, startAfterMs: Long = START_AFTER_MS) {
        delay(startAfterMs)
        while (true) {
            try {
                turn.withLock { pass(context) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("dream: background work failed", failed)
            }
            delay(LOOK_EVERY_MS)
        }
    }

    private suspend fun pass(context: Context) {
        // Tus fotos: Send Files to TV's photos from Download into Fotos (local, no network)
        PhotoStore.intake()
        if (!unmetered(context)) return
        // Cuadros de museos: a few more paintings once a day
        Quiet.await()
        ArtStore.refresh(context, VesperApp.of(context).http)
        // Vistas aéreas: Apple's list read again once a week, while the scene may show
        if (DreamSettings.chosen(context).let { it == null || it == Scene.AERIAL }) {
            withContext(Dispatchers.IO) { AppleAerials.refresh(context, VesperApp.of(context).http, System.currentTimeMillis()) }
        }
        clips(context)
    }

    /** Whether the network is one to download on: Wi-Fi or a cable, not metered. */
    fun unmetered(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        val wired = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return wired && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** The clips' part: what is over the room goes, then the next clips come, one at a time, while it stays quiet. */
    private suspend fun clips(context: Context) {
        val manifest = ClipStore.manifest(context)
        if (manifest.isEmpty()) return
        val folder = ClipStore.folder(context)
        withContext(Dispatchers.IO) {
            val over = Clips.over(manifest, ClipStore.have(context), DreamSettings.capBytes(context), DreamSettings.chosen(context))
            for (id in over) manifest.firstOrNull { it.id == id }?.let { ClipStore.file(context, it).delete() }
            // Unknown files (a clip the manifest dropped) go too
            val names = manifest.flatMap { listOf(it.fileName, it.fileName + ".part") }.toSet()
            folder.listFiles().orEmpty().filter { it.name !in names }.forEach { it.delete() }
            if (over.isNotEmpty()) Out.i("dream: ${over.size} clips let go for the room")
        }
        val cannot = undecodable ?: withContext(Dispatchers.Default) { ClipStore.undecodable(context) }.also {
            undecodable = it
            if (it.isNotEmpty()) Out.i("dream: ${it.size} clips this device cannot decode")
        }
        val http = VesperApp.of(context).http
        while (true) {
            val now = System.currentTimeMillis()
            val recent = synchronized(failedAt) { failedAt.filterValues { now - it < RETRY_MS }.keys }
            val have = withContext(Dispatchers.IO) { ClipStore.have(context) }
            // The scene Ajustes chose first: it plays from the device sooner, and its loops cost no network
            val next = Clips.next(manifest, have, ClipStore.broken(context) + cannot + recent, DreamSettings.capBytes(context),
                prefer = DreamSettings.chosen(context)) ?: return
            if (!unmetered(context)) return
            if (folder.usableSpace - next.bytes < RESERVE_BYTES) {
                Out.i("dream: no room on the device for the next clip")
                return
            }
            Quiet.await()
            delay(PAUSE_MS)
            if (!Quiet.now()) continue
            when (withContext(Dispatchers.IO) { download(http, next, ClipStore.file(context, next)) }) {
                Fetch.DONE -> Out.i("dream: a clip came (${next.bytes / 1_000_000} MB), ${have.size + 1} kept")
                Fetch.STOPPED -> Unit
                Fetch.FAILED -> synchronized(failedAt) { failedAt[next.id] = System.currentTimeMillis() }
            }
        }
    }

    private enum class Fetch { DONE, STOPPED, FAILED }

    /**
     * [clip] into [target], going on from its .part when one is kept (a Range request); stopped as soon as the
     * household is busy again, the .part kept for later.
     */
    private fun download(http: OkHttpClient, clip: Clip, target: File): Fetch {
        val part = File(target.parentFile, target.name + ".part")
        val from = if (part.isFile) part.length() else 0L
        if (from >= clip.bytes) {
            return if (part.length() == clip.bytes && part.renameTo(target)) Fetch.DONE else {
                part.delete()
                Fetch.FAILED
            }
        }
        val request = Request.Builder().url(clip.url).header("User-Agent", AGENT)
            .apply { if (from > 0) header("Range", "bytes=$from-") }.build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Out.i("dream: a clip's source answered ${response.code}")
                    return Fetch.FAILED
                }
                val append = from > 0 && response.code == 206
                val body = response.body ?: return Fetch.FAILED
                FileOutputStream(part, append).use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(CHUNK)
                    while (true) {
                        if (!Quiet.now()) return Fetch.STOPPED
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
                when {
                    part.length() == clip.bytes -> if (part.renameTo(target)) Fetch.DONE else Fetch.FAILED
                    else -> {
                        Out.i("dream: a clip's size was not the manifest's (${part.length()} of ${clip.bytes})")
                        part.delete()
                        Fetch.FAILED
                    }
                }
            }
        } catch (failed: IOException) {
            Out.i("dream: a clip's download stopped (${failed.javaClass.simpleName})")
            Fetch.FAILED
        }
    }

    private const val AGENT = "Vesper (Android TV)"
}
