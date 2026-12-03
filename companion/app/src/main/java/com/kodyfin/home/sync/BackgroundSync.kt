package com.kodyfin.home.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.tv.TvContract
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.kodyfin.home.BuildConfigVersion
import com.kodyfin.home.Prefs
import com.kodyfin.home.Sync
import com.kodyfin.home.kodi.KodiBridge
import com.kodyfin.home.kodi.KodiConnection
import com.kodyfin.home.tv.Handoff
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The companion's own sync (0.7.0): Kodyfin's files kept fresh with no activity over Kodi. Before it,
 * Kodyfin started SyncActivity on coming back and every half hour, and an activity starting over Kodi
 * pauses Kodi, and a playing video, for a moment.
 *
 * RedirectService hosts it from [start] to [stop]. Android binds an enabled accessibility service from
 * boot with BIND_AUTO_CREATE | BIND_FOREGROUND_SERVICE_WHILE_AWAKE, so this process is never cached:
 * neither the cached-app freezer nor the background limits reach it, and it needs no job, alarm or
 * foreground service of its own. Nothing polls: while nothing changes it costs an hourly status line.
 * - TvProvider's Watch Next and preview programs, observed (the provider notifies each row it inserts,
 *   updates or deletes): an app's Continue watching or channel that changed is in apps.json within
 *   SyncSchedule's delays, the apps as the last sync read them.
 * - An app installed, removed, updated, or switched on or off, and the TV's language: the apps and
 *   their banners read again.
 * - The app in front last, when it changed ([changed], from RedirectService): apps.json's last_app.
 * - Once after the service connects (boot, the companion updated, the service turned on), unless a sync
 *   (Home's cold start, an older Kodyfin's SyncActivity) ran just before.
 * - Kodyfin's service hears "updated" only from a Kodi that answers at once
 *   (KodiBridge.updatedIfAnswering): frozen behind another app, Kodi reads the files as it comes back.
 * - status.json beside apps.json (Handoff.status) says so: background while the observers are up, alive
 *   written at each sync, at wake, when the clock is set and hourly. While it is fresh Kodyfin starts no
 *   SyncActivity; once the service stops it says background false, and Kodyfin asks as before.
 */
class BackgroundSync(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    /** One sync at a time, at background priority: Kodi keeps the CPU it draws with. */
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "kodyfin-sync")
    }
    // Main thread only, from here to synced
    private val schedule = SyncSchedule()
    /** Why the waiting sync runs, for its log line. */
    private val reasons = LinkedHashSet<String>()
    private var started = false
    private var observing = false
    private var since = 0L
    private var synced = 0L
    private val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            changed(if (uri?.pathSegments?.firstOrNull() == PREVIEW_TABLE) "preview channels" else "Watch Next")
        }
    }

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart ?: return
            // Some apps switch their own components on and off as they run: only the whole app counts
            if (intent.action == Intent.ACTION_PACKAGE_CHANGED &&
                intent.getStringArrayExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST)?.contains(pkg) != true
            ) return
            changed("apps: $pkg", apps = true)
        }
    }

    private val device = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_LOCALE_CHANGED) changed("the TV's language", apps = true)
            else beat() // woken, or the clock set: alive as of now, by the clock Kodyfin reads it with
        }
    }

    /** Observers, receivers and status.json up; the first sync after [START_DELAY_MS]. Main thread. */
    fun start() {
        if (started) return
        started = true
        since = System.currentTimeMillis()
        observing = observe(TvContract.WatchNextPrograms.CONTENT_URI) and observe(TvContract.PreviewPrograms.CONTENT_URI)
        // Both from the system only, which reaches a receiver that is not exported
        ContextCompat.registerReceiver(context, packages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(context, device, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        log(if (observing) "on: Watch Next and preview channels observed, apps heard; Kodyfin asks nothing"
            else "TvProvider refused its observers: Kodyfin keeps asking (SyncActivity)")
        status()
        handler.postDelayed(heartbeat, HEARTBEAT_MS)
        handler.postDelayed(first, START_DELAY_MS)
    }

    /** All of it off; status.json says background false, so Kodyfin asks as before. Main thread. */
    fun stop() {
        if (!started) return
        started = false
        handler.removeCallbacksAndMessages(null)
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
        runCatching { context.unregisterReceiver(packages) }
        runCatching { context.unregisterReceiver(device) }
        write(statusJson(background = false))
        worker.shutdown() // the last status still goes out
        log("off: Kodyfin asks the companion again (SyncActivity)")
    }

    /** Something Kodyfin's files show changed: a sync within SyncSchedule's delays. Any thread. */
    fun changed(reason: String, apps: Boolean = false) {
        handler.post {
            if (!started) return@post
            reasons.add(reason)
            schedule.change(SystemClock.elapsedRealtime(), apps)
            plan()
        }
    }

    private fun observe(uri: Uri): Boolean = try {
        context.contentResolver.registerContentObserver(uri, true, observer)
        true
    } catch (e: RuntimeException) { // SecurityException: no such provider, or not for us
        Log.w(TAG, "background sync: no observer on $uri: ${e.message}")
        false
    }

    private fun plan() {
        handler.removeCallbacks(tick)
        val due = schedule.due() ?: return
        handler.postDelayed(tick, (due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    private val tick = Runnable {
        val now = SystemClock.elapsedRealtime()
        val due = schedule.due()
        when {
            due == null -> Unit
            due > now -> plan()
            else -> {
                val apps = schedule.start(now)
                val why = reasons.joinToString(", ")
                reasons.clear()
                try {
                    worker.execute { sync(why, apps) }
                } catch (e: RejectedExecutionException) {
                    schedule.finish()
                }
            }
        }
    }

    /**
     * On the worker: one sync, Kodyfin told when anything changed, and the next one planned whatever
     * happens. Nothing may leave the worker: an uncaught exception there would end the process, and the
     * accessibility service with it.
     */
    private fun sync(why: String, apps: Boolean) {
        var done = false
        try {
            val began = SystemClock.elapsedRealtime()
            val changed = Sync.run(context, apps = apps)
            val took = SystemClock.elapsedRealtime() - began
            val told = if (changed) tell() else "nothing new"
            log("synced ($why${if (apps) "; apps read again" else ""}) in $took ms: $told")
            done = true
        } catch (e: Exception) {
            Log.w(TAG, "background sync failed ($why)", e)
        } finally {
            val at = System.currentTimeMillis()
            handler.post {
                if (started) {
                    if (done) synced = at
                    schedule.finish()
                    status()
                    plan()
                }
            }
        }
    }

    /** "updated" to Kodyfin from a Kodi that answers at once; the overlay's colours as it says them. */
    private fun tell(): String {
        val bridge = KodiBridge(connect = { KodiConnection(connectTimeoutMs = 200) })
        val outcome = bridge.updatedIfAnswering(ANSWER_MS)
        bridge.theme?.let { Prefs(context).kodyfinTheme = it }
        return "Kodyfin $outcome"
    }

    private fun statusJson(background: Boolean) = Handoff.status(
        appVersion = installed?.versionName ?: BuildConfigVersion.NAME,
        appCode = installed?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L,
        background = background,
        sinceMs = since,
        aliveMs = System.currentTimeMillis(),
        syncedMs = synced,
    )

    /** status.json as of now, written on the worker. */
    private fun status() {
        if (started) write(statusJson(background = observing))
    }

    private fun write(status: JSONObject) {
        try {
            worker.execute {
                try {
                    Sync.writeStatus(context, status)
                } catch (e: Exception) { // shared storage not there yet: the next one writes it
                    Log.w(TAG, "background sync: status.json not written: ${e.message}")
                }
            }
        } catch (e: RejectedExecutionException) {
            // stopped
        }
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            status()
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    /** Alive as of now, the hourly beat counted from here. */
    private fun beat() {
        handler.removeCallbacks(heartbeat)
        heartbeat.run()
    }

    private val first = Runnable {
        val ago = SystemClock.elapsedRealtime() - Sync.lastRunAt
        if (Sync.lastRunAt > 0 && ago < RECENT_MS) log("connected: a sync ran $ago ms ago, none more")
        else changed("connected", apps = true)
    }

    private fun log(message: String) = Log.i(TAG, "background sync: $message")

    companion object {
        private const val TAG = "KodyfinHome"
        private const val PREVIEW_TABLE = "preview_program"
        /** After the service connects: a boot's cold start of Kodi goes first. */
        private const val START_DELAY_MS = 60_000L
        /** A sync this recent (Home's cold start, SyncActivity) makes the first one needless. */
        private const val RECENT_MS = 60_000L
        /** status.json's alive at least this often while the TV is on; Kodyfin allows three (apps.ALIVE_FOR). */
        private const val HEARTBEAT_MS = 3_600_000L
        /** How long a Kodi in front takes to answer; one frozen behind another app never does in time. */
        private const val ANSWER_MS = 1_500
    }
}
