package com.vesper.tv

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.NetworkFetcher
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.vesper.tv.dev.Config
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.player.ReportKind
import com.vesper.tv.player.ReportQueue
import com.vesper.tv.setup.SignInTarget
import io.github.oshai.kotlinlogging.DirectLoggerFactory
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The process's shared pieces: one OkHttp client for Jellyfin's API, its pictures and its streams
 * (every request through [Guard], which lets reads reach the server and, of its writes, the approved
 * ones alone), the server built from the config the computer wrote (dev/DevProvider.kt), the
 * reports' queue, Trakt, Coil's image loader, and the bench's way in.
 */
class VesperApp : Application(), SingletonImageLoader.Factory {

    init {
        // The SDK logs through kotlin-logging, whose Android build goes to slf4j unless this property
        // exists when it first loads (KotlinLoggingConfiguration.detectLogger): with no slf4j in the APK,
        // the SDK's first log line threw NoClassDefFoundError and Inicio never loaded (the TV, 7 December
        // 2026). Set here, as the app is made, before any content provider or screen touches the SDK.
        System.setProperty("kotlin-logging-to-android-native", "true")
        // A release build keeps none of the SDK's lines: its client logs each request at INFO with the whole
        // address, the server's name and the user's id in it (logcat on the TV, 9 December 2026)
        if (!BuildConfig.DEBUG) {
            KotlinLoggingConfiguration.direct.logLevel = Level.OFF
            KotlinLoggingConfiguration.loggerFactory = DirectLoggerFactory
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The PC's emulator: writes to Jellyfin answered here, never sent (dev/DryRun.kt); off on the TV
        com.vesper.tv.dev.DryRun.load(this)
        // Menos animaciones, read before the first frame (ui/look/Motion.kt)
        com.vesper.tv.ui.look.Motion.load(this)
        // The TV's sleep a run that ended mid-song held off goes back: no music plays yet (music/MusicAwake.kt)
        com.vesper.tv.music.MusicAwake.recover(this)
        // Vesper en el móvil: the phone's page on the home network while Vesper runs (phone/PhoneService.kt)
        com.vesper.tv.phone.PhoneService.start(this)
        // A ritual of Cast's keeper cut short (an update stopped Vesper mid-way) put back now, whatever started Vesper
        com.vesper.tv.apps.CastKeeper.putBack(this)
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // The playback reports may reach the configured server alone: the Guard asks which it is; the first-run
            // wizard's sign-in, the server it signs into alone (setup/SignInTarget)
            .addInterceptor(Guard(jellyfin = { server?.second?.config?.server }, signIn = { SignInTarget.address }))
            // Plain http only to the home network, checked on each connection's own address
            .addNetworkInterceptor(Guard.HomeNetworkOnly)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Música's pódcasts' own client (music/Podcasts.kt): Apple's directory, the feeds, their pictures and their episodes'
     * sound, on hosts the feeds name; and the music session's pictures (music/MusicService.kt). Its rule is the Guard's
     * [Guard.OutsideReads] alone (GET, HTTPS, as nobody, public addresses, Apple's documented routes), before each request
     * and on each connection; the Jellyfin rules of [http] are not for it (a feed's path may hold any word). It shares
     * [http]'s connections and threads, keeps no cookie and follows no redirect to plain http.
     */
    val outside: OkHttpClient by lazy {
        http.newBuilder()
            .apply {
                interceptors().clear()
                networkInterceptors().clear()
            }
            .addInterceptor(Guard.OutsideReads)
            .addNetworkInterceptor(Guard.OutsideReads)
            .cookieJar(CookieJar.NO_COOKIES)
            .followSslRedirects(false)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Coil's way to the pódcasts' pictures through [outside], for their requests alone (ImageRequest.fetcherFactory). */
    val outsideImages: NetworkFetcher.Factory by lazy { OkHttpNetworkFetcherFactory(callFactory = { outside }) }

    /**
     * Jellyfin hears what the app plays (player/PlayReports.kt): one report at a time, in order, off the main thread,
     * each through the server of the config on disk.
     */
    val reports: ReportQueue by lazy {
        ReportQueue(CoroutineScope(SupervisorJob() + Dispatchers.IO), send = { report ->
            val server = server() ?: throw IOException("no server configured")
            server.report(report)
            if (report.kind == ReportKind.STOPPED && !report.failed) afterPlay(server, report.itemId)
        }, clock = SystemClock::elapsedRealtime, heard = { report ->
            playLog.heard(report)
            // Trakt's scrobbles go as the reports do: only Jellyfin's titles have them (trakt/TraktLive.kt)
            trakt.heard(report)
            // The soundbar's night hours: a play starting in them, and its end (sonos/Soundbar.kt)
            soundbar.heard(report)
        })
    }

    /** The household's Sonos soundbar: Modo noche and Mejora de diálogos, by hand and by the night's hours (sonos/Soundbar.kt). */
    val soundbar: com.vesper.tv.sonos.Soundbar by lazy { com.vesper.tv.sonos.Soundbar.of(this, http) }

    /** Trakt: the account, the scrobbles, the outbox and the look (trakt/Trakt.kt). Nothing goes there without an account. */
    val trakt: com.vesper.tv.trakt.Trakt by lazy { com.vesper.tv.trakt.Trakt(this) }

    /** Tu resumen's play log: each play of a Jellyfin title the reports told, kept on the device (resumen/PlayLog.kt). */
    val playLog: com.vesper.tv.resumen.PlayLog by lazy {
        com.vesper.tv.resumen.PlayLog(this, CoroutineScope(SupervisorJob() + Dispatchers.IO), SystemClock::elapsedRealtime,
            System::currentTimeMillis)
    }

    /** Counts what a play's end changed besides the play itself (another copy marked watched): the pages read again. */
    val changed = MutableStateFlow(0)

    private val afterPlays = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Once Jellyfin heard a play end: a film it now counts as watched counts so in its other copies too
     * (jellyfin/Copies.kt, Kodyfin's rule), outside the reports' turn. The log says how many, never which.
     */
    private fun afterPlay(server: Server, id: UUID) {
        afterPlays.launch {
            try {
                val marked = server.watchedEverywhere(id)
                if (marked > 0) {
                    Out.i("copies: $marked more marked watched, as the one played")
                    changed.update { it + 1 }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.w("copies: not marked (${ReportQueue.reason(e)})")
            }
        }
    }

    val bench = BenchBus()

    /** Ponme al día and ¿Qué me he perdido?: the dialogue and the recaps kept, one question to Gemini at a time. */
    val recaps: com.vesper.tv.ai.Recaps by lazy { com.vesper.tv.ai.Recaps(this) }

    @Volatile
    private var server: Pair<Long, Server?>? = null

    /** The server of the config on disk, built again when the computer writes a new one. */
    fun server(): Server? {
        val file = ConfigStore.file(this)
        val stamp = if (file.exists()) file.lastModified() else -1L
        server?.let { (seen, built) -> if (seen == stamp) return built }
        val config: Config? = ConfigStore.load(this)
        val built = config?.let { Server(this, it, http) }
        server = stamp to built
        return built
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            // A picture fades in over 200 ms where its card already stands (look.md: nothing pops); one from memory shows at once
            .crossfade(200)
            .build()

    companion object {
        fun of(context: Context): VesperApp = context.applicationContext as VesperApp
    }
}

/** Logcat lines for tools/tvspike.py: tag "Vesper", results as JSON in parts the script joins. */
object Out {
    const val TAG = "Vesper"
    private const val PART = 3000

    fun i(message: String) {
        Log.i(TAG, message)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
    }

    /**
     * A failure the computer can read without its messages, which may hold the server's address: each
     * cause's type, a missing class's name (only a linkage error's message, a class name) and its first
     * frames, as R8 named them (native/app/build/outputs/mapping/release/mapping.txt turns them back).
     */
    fun failure(what: String, error: Throwable) {
        val causes = generateSequence(error) { it.cause }.take(4).map { e ->
            val missing = if (e is LinkageError || e is ClassNotFoundException) " (${e.message})" else ""
            val frames = e.stackTrace.take(5).joinToString(" < ") { "${it.className}.${it.methodName}:${it.lineNumber}" }
            "${e.javaClass.name}$missing at $frames"
        }
        Log.w(TAG, "$what: " + causes.joinToString(" | caused by "))
    }

    /** A step's state the script waits for: "VESPER_READY inicio". */
    fun ready(what: String) = i("VESPER_READY $what")

    /**
     * A result: logged as "VESPER_RESULT <id> <part>/<parts> <json piece>" (a logcat line holds about
     * 4 KB) and kept in the app's external files (Android/data/com.vesper.tv/files/results/<id>.json),
     * which adb can read on Android 14.
     */
    fun result(context: Context, kind: String, json: JSONObject) {
        val id = kind + "-" + System.currentTimeMillis()
        json.put("id", id).put("kind", kind)
        val text = json.toString()
        val parts = (text.length + PART - 1) / PART
        for (index in 0 until parts) {
            val piece = text.substring(index * PART, minOf(text.length, (index + 1) * PART))
            Log.i(TAG, "VESPER_RESULT $id ${index + 1}/$parts $piece")
        }
        runCatching {
            val folder = File(context.getExternalFilesDir(null), "results").apply { mkdirs() }
            File(folder, "$id.json").writeText(json.toString(1))
        }.onFailure { w("result file not written", it) }
    }
}

/** What the computer asks of the screen on show (dev/DevProvider.kt "run" and "mark"). */
interface BenchHost {
    /** Starts [plan] ("walk:rows:120:tap"...); false when one already runs or nothing can. */
    fun run(plan: String): Boolean

    /** "start" opens a manual window of frame timings (the user presses the remote), "stop" reports it. */
    fun mark(action: String): String
}

class BenchBus {
    @Volatile
    var host: BenchHost? = null
}
