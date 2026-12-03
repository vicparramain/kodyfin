package com.kodyfin.home.kodi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.kodyfin.home.R
import com.kodyfin.home.Sync
import java.util.concurrent.Executors

/**
 * The few seconds of work after Kodi was sent to the front: refresh the files Kodyfin reads,
 * wait for Kodi's JSON-RPC to answer (a cold Kodi takes a while), then tell Kodyfin. A short
 * foreground service (Android 14's shortService, up to three minutes), so the companion is not
 * frozen as a cached app while Kodi starts.
 */
class KodiCommandService : Service() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        val command = intent?.let(::commandOf)
        val sync = intent?.getBooleanExtra(EXTRA_SYNC, false) ?: false
        val cold = intent?.getBooleanExtra(EXTRA_COLD, false) ?: false
        worker.execute {
            try {
                // Kodyfin's command first, the files after: the sync must never hold Inicio up
                if (command != null) send(listOf(command))
                if (cold) checkWebServer()
                val changed = if (sync) runCatching { Sync.run(this) }.getOrElse {
                    Log.w(TAG, "sync failed", it)
                    false
                } else false
                if (changed && command != KodiCommand.Updated) send(listOf(KodiCommand.Updated))
            } catch (e: Exception) {
                Log.w(TAG, "Kodi command failed", e)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    /**
     * After a cold start: Kodi's web server must be listening within 30 s, or it is restarted over
     * JSON-RPC (it fails when Kodi started before the network, and keeps failing on every resume).
     */
    private fun checkWebServer() {
        val bridge = KodiBridge(connect = { KodiConnection() })
        val connection = bridge.waitReady(timeoutMs = 30_000) ?: return
        connection.use { c ->
            val outcome = bridge.ensureWebServer(c, listening = ::listening)
            Log.i(TAG, "cold start: $outcome")
        }
    }

    private fun listening(port: Int): Boolean = try {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 500) }
        true
    } catch (e: java.io.IOException) {
        false
    }

    /** Waits for Kodi to answer (a cold Kodi takes seconds) and sends [todo]. */
    private fun send(todo: List<KodiCommand>) {
        val started = android.os.SystemClock.elapsedRealtime()
        val bridge = KodiBridge(connect = { KodiConnection() })
        val connection = bridge.waitReady()
        if (connection == null) {
            Log.w(TAG, "Kodi's JSON-RPC (127.0.0.1:9090) did not answer")
            if (KodiCommand.Home in todo) com.kodyfin.home.home.RedirectService.kodyfinHomeSent("not answered")
            return
        }
        connection.use { c ->
            Log.i(TAG, "Kodi answered after ${android.os.SystemClock.elapsedRealtime() - started} ms")
            todo.forEach { bridge.run(c, it) }
            bridge.theme?.let { com.kodyfin.home.Prefs(this).kodyfinTheme = it }
            Log.i(TAG, "sent $todo after ${android.os.SystemClock.elapsedRealtime() - started} ms (${bridge.homeOutcome})")
            // The overlay over Google TV's home may fade now
            if (KodiCommand.Home in todo) com.kodyfin.home.home.RedirectService.kodyfinHomeSent(bridge.homeOutcome)
        }
    }

    override fun onTimeout(startId: Int) {
        stopSelf(startId) // a shortService's three minutes are up
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.kodi_channel), NotificationManager.IMPORTANCE_MIN),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.kodi_opening))
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "KodyfinHome"
        private const val CHANNEL = "kodi"
        private const val NOTIFICATION_ID = 9090
        private const val EXTRA_COMMAND = "command"
        private const val EXTRA_SYNC = "sync"
        private const val EXTRA_COLD = "cold"
        private const val EXTRA_ID = "id"
        private const val EXTRA_TICKS = "ticks"
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_SERIES = "series"

        /** [cold]: Kodi was just started cold, so its web server is checked too. */
        fun start(context: Context, command: KodiCommand?, sync: Boolean, cold: Boolean = false) {
            val intent = Intent(context, KodiCommandService::class.java).putExtra(EXTRA_SYNC, sync)
                .putExtra(EXTRA_COLD, cold)
            when (command) {
                // Home's two ways come from the redirect service over KodiFront, never through here: as Home
                KodiCommand.Home, is KodiCommand.Inicio -> intent.putExtra(EXTRA_COMMAND, "home")
                KodiCommand.Entry -> Unit
                KodiCommand.Updated -> intent.putExtra(EXTRA_COMMAND, "updated")
                is KodiCommand.OpenPage -> intent.putExtra(EXTRA_COMMAND, "page")
                    .putExtra(EXTRA_ID, command.itemId).putExtra(EXTRA_SERIES, command.series)
                is KodiCommand.Resume -> intent.putExtra(EXTRA_COMMAND, "resume").putExtra(EXTRA_ID, command.itemId)
                    .putExtra(EXTRA_TICKS, command.ticks).putExtra(EXTRA_PAGE, command.pageId)
                    .putExtra(EXTRA_SERIES, command.series)
                null -> Unit
            }
            context.startForegroundService(intent)
        }

        private fun commandOf(intent: Intent): KodiCommand? {
            val id = intent.getStringExtra(EXTRA_ID).orEmpty()
            val series = intent.getBooleanExtra(EXTRA_SERIES, false)
            return when (intent.getStringExtra(EXTRA_COMMAND)) {
                "home" -> KodiCommand.Home
                "updated" -> KodiCommand.Updated
                "page" -> KodiCommand.OpenPage(id, series).takeIf { Kodyfin.isItemId(id) }
                "resume" -> {
                    val page = intent.getStringExtra(EXTRA_PAGE).orEmpty()
                    KodiCommand.Resume(id, intent.getLongExtra(EXTRA_TICKS, 0), page, series)
                        .takeIf { Kodyfin.isItemId(id) && Kodyfin.isItemId(page) }
                }
                else -> null
            }
        }
    }
}
