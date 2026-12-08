package com.vesper.tv.games

import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Where a console's emulator stands: on the device, on its way ([progress] 0 to 1, or -1 while its size is unknown), or failed. */
sealed interface CoreState {
    data object Missing : CoreState
    data class Downloading(val progress: Float) : CoreState
    data object Ready : CoreState
    data class Failed(val why: Why) : CoreState

    enum class Why { OFFLINE, REFUSED, BROKEN }
}

/**
 * The emulators (libretro's cores) Vesper plays with, through LibretroDroid: libretro's own 32-bit ARM builds
 * (`<core>_libretro_android.so`), fetched from libretro's buildbot the first time a console's game is played and
 * kept in the app's own files (cores/), read only once written. None is in the repository nor in the APK: they are
 * GPL, and only those of the consoles the household plays come.
 */
object Cores {
    const val BUILDBOT = "https://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/"
    private const val AGENT = "Vesper (Android TV)"

    fun fileName(core: String) = core + "_libretro_android.so"

    fun url(core: String) = BUILDBOT + fileName(core) + ".zip"

    fun folder(filesDir: File) = File(filesDir, "cores")

    fun file(filesDir: File, core: String) = File(folder(filesDir), fileName(core))

    fun installed(filesDir: File, core: String): Boolean = file(filesDir, core).let { it.isFile && it.length() > 0 }

    private val states = MutableStateFlow<Map<String, CoreState>>(emptyMap())
    private val fetching = Mutex()

    /** Each core's state while Vesper runs: a download under way, or one that failed. */
    val all: StateFlow<Map<String, CoreState>> get() = states

    fun stateOf(filesDir: File, core: String): CoreState =
        states.value[core]?.takeIf { it !is CoreState.Ready } ?: if (installed(filesDir, core)) CoreState.Ready else CoreState.Missing

    /**
     * The core's file, fetched first when it is not on the device yet (one download at a time). Throws
     * [CoreFailure] when it cannot be had; the state says why meanwhile.
     */
    suspend fun ensure(filesDir: File, http: OkHttpClient, core: String): File {
        val target = file(filesDir, core)
        if (installed(filesDir, core)) return target
        return fetching.withLock {
            if (installed(filesDir, core)) return@withLock target
            set(core, CoreState.Downloading(-1f))
            try {
                withContext(Dispatchers.IO) { download(http, core, target) }
                set(core, CoreState.Ready)
                Out.i("games: core $core fetched (${target.length() / 1024} KB)")
                target
            } catch (cancelled: CancellationException) {
                set(core, CoreState.Missing)
                throw cancelled
            } catch (failed: CoreFailure) {
                set(core, CoreState.Failed(failed.why))
                Out.i("games: core $core not fetched (${failed.why})")
                throw failed
            } catch (failed: IOException) {
                set(core, CoreState.Failed(CoreState.Why.OFFLINE))
                Out.i("games: core $core not fetched (${failed.javaClass.simpleName})")
                throw CoreFailure(CoreState.Why.OFFLINE)
            }
        }
    }

    private fun set(core: String, state: CoreState) = states.update { it + (core to state) }

    private fun download(http: OkHttpClient, core: String, target: File) {
        val request = Request.Builder().url(url(core)).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw CoreFailure(CoreState.Why.REFUSED)
            val body = response.body ?: throw CoreFailure(CoreState.Why.BROKEN)
            val length = body.contentLength()
            var last = -1
            val counted = Counting(body.byteStream()) { read ->
                if (length > 0) {
                    val percent = (read * 100 / length).toInt()
                    if (percent != last) {
                        last = percent
                        set(core, CoreState.Downloading(percent / 100f))
                    }
                }
            }
            extract(counted, fileName(core), target)
        }
    }

    /**
     * The one library [name] out of a zip read as it comes, written beside [target] and moved into place, read only
     * (Android 14 asks it of what an app loads: its safer dynamic code loading).
     */
    fun extract(zip: InputStream, name: String, target: File) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        ZipInputStream(zip).use { entries ->
            while (true) {
                val entry = entries.nextEntry ?: break
                if (entry.isDirectory || entry.name.substringAfterLast('/') != name) continue
                part.delete()
                part.outputStream().use { out -> entries.copyTo(out, 1 shl 16) }
                if (part.length() == 0L) break
                target.delete()
                if (!part.renameTo(target)) throw IOException("core not moved into place")
                target.setReadOnly()
                return
            }
        }
        part.delete()
        throw CoreFailure(CoreState.Why.BROKEN)
    }

    /** Every core on the device and its size, for Ajustes › Juegos. */
    fun onDevice(filesDir: File): List<Pair<String, Long>> = (folder(filesDir).listFiles() ?: emptyArray())
        .filter { it.isFile && it.name.endsWith("_libretro_android.so") }
        .map { it.name.removeSuffix("_libretro_android.so") to it.length() }
        .sortedBy { it.first }

    private class Counting(private val source: InputStream, private val onRead: (Long) -> Unit) : InputStream() {
        private var read = 0L

        override fun read(): Int = source.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, len).also { if (it > 0) count(it.toLong()) }

        private fun count(bytes: Long) {
            read += bytes
            onRead(read)
        }

        override fun close() = source.close()
    }
}

class CoreFailure(val why: CoreState.Why) : IOException("core: $why")
