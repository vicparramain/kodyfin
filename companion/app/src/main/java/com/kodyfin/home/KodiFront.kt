package com.kodyfin.home

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.kodyfin.home.kodi.KodiBridge
import com.kodyfin.home.kodi.KodiCommand
import com.kodyfin.home.kodi.KodiConnection
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Home to Kodyfin's Inicio as fast as Kodi allows.
 *
 * - Kodi running (its JSON-RPC socket accepts a connection, which the kernel does even while
 *   Android has Kodi frozen in the background): its own task comes forward straight to Main, a
 *   singleInstance activity with no intent filters, so Android 13+ takes the explicit intent and
 *   no Splash runs; and Inicio goes over the socket at once, answered the moment Kodi is unfrozen,
 *   so Inicio is there when Kodi's window shows.
 * - Kodi not running: [cold], Kodi's launcher intent through its Splash (which sets Kodi's
 *   environment up before Main; starting Main cold would skip that), and the wait for a cold Kodi
 *   in KodiCommandService.
 */
object KodiFront {
    private const val TAG = "KodyfinHome"
    private const val MAIN = "org.xbmc.kodi.Main"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private const val NETWORK_WAIT_MS = 20_000L

    /**
     * Waits for the default network (Wi-Fi or Ethernet) to be validated, or connected for 3 s, at
     * most [timeoutMs]; says how it went, for the log. On the worker thread.
     */
    fun waitForNetwork(context: Context, timeoutMs: Long): String {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
            ?: return "no connectivity service"
        val start = SystemClock.elapsedRealtime()
        var connectedSince = 0L
        while (true) {
            val waited = SystemClock.elapsedRealtime() - start
            val caps = manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }
            val connected = caps != null &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
            if (connected && caps!!.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return "network validated after $waited ms"
            }
            if (connected) {
                if (connectedSince == 0L) connectedSince = SystemClock.elapsedRealtime()
                if (SystemClock.elapsedRealtime() - connectedSince >= 3_000) return "network connected (not validated) after $waited ms"
            } else {
                connectedSince = 0L
            }
            if (waited >= timeoutMs) return "no network after $waited ms: starting anyway"
            Thread.sleep(250)
        }
    }

    /**
     * [command] to a Kodi that runs, from the caller's thread and with nothing brought forward: Home caught
     * inside Kodyfin (KodiCommand.Inicio) and the cover's end (KodiCommand.Entry). Each answer is awaited
     * [answerMs] at most. Returns whether Kodi answered, and what was done.
     */
    fun tell(context: Context, command: KodiCommand, answerMs: Int = 1_500): Pair<Boolean, String> {
        val connection = try {
            KodiConnection(connectTimeoutMs = 200)
        } catch (e: IOException) {
            return false to "Kodi not running"
        }
        return connection.use { c ->
            val bridge = KodiBridge(connect = { c }, answerMs = answerMs)
            val answered = try {
                bridge.run(c, command)
            } catch (e: IOException) {
                false
            }
            bridge.theme?.let { Prefs(context.applicationContext).kodyfinTheme = it }
            answered to if (answered) bridge.homeOutcome.ifEmpty { "told" } else "not answered"
        }
    }

    /** Kodi's task forward, its Main as it was left: no Splash, no animation. */
    fun bringRunning(context: Context): Boolean = try {
        val intent = Intent().setClassName(KodiApp.PACKAGE, MAIN).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION,
        )
        context.startActivity(intent, ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle())
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "Kodi's Main refused: ${e.message}")
        false
    }

    /**
     * [Kodi forward and] [command] to Kodyfin.
     * [cold] runs on the main thread when Kodi is not running (or its Main refused); [running] on a
     * worker thread when it is; [sent] there once Inicio was dealt with, with whether Kodi answered
     * and what was done (sent, already on Inicio, to Kodyfin's handler); [entry] just before it, with
     * whether Kodyfin plays its own entry after the cover (KodiBridge.entry).
     */
    fun home(
        context: Context,
        cold: () -> Unit,
        command: KodiCommand = KodiCommand.Home,
        entry: (Boolean) -> Unit = {},
        sent: (Boolean, String) -> Unit = { _, _ -> },
        running: () -> Unit = {},
        /** On the main thread, once Kodi's activity was asked for (either way). */
        started: () -> Unit = {},
        /** On the main thread, when Kodi is not running: a cold start, after the network, is coming. */
        coldStarting: () -> Unit = {},
        /** A running Kodi comes forward this long after the call. Inicio goes at once. */
        raiseAfterMs: Long = 0,
        /**
         * Whether a running Kodi is brought forward here: RedirectService's presses bring it
         * themselves, after Google TV's own Home launch (HandOver), and only want Inicio sent.
         */
        raise: Boolean = true,
    ) {
        val app = context.applicationContext
        val t0 = SystemClock.elapsedRealtime()
        worker.execute {
            val connection = try {
                KodiConnection(connectTimeoutMs = 200)
            } catch (e: IOException) {
                null
            }
            if (connection == null) {
                main.post(coldStarting)
                // Kodi started before the network has its web server fail, and fail again on every
                // resume (seen after a reboot): the network first
                val network = waitForNetwork(app, NETWORK_WAIT_MS)
                Log.i(TAG, "front: Kodi not running (no JSON-RPC socket): $network; cold start through its Splash")
                main.post {
                    cold()
                    started()
                }
                return@execute
            }
            Log.i(TAG, "front: Kodi running (socket in ${SystemClock.elapsedRealtime() - t0} ms)" +
                if (raise) ": its task forward" else "")
            running()
            if (raise) {
                main.postDelayed({
                    if (!bringRunning(app)) cold()
                    started()
                }, raiseAfterMs)
            } else {
                main.post(started)
            }
            connection.use { c ->
                val bridge = KodiBridge(connect = { c })
                val answered = try {
                    bridge.run(c, command)
                } catch (e: IOException) {
                    Log.w(TAG, "front: Inicio not sent: ${e.message}")
                    false
                }
                bridge.theme?.let { Prefs(app).kodyfinTheme = it }
                val outcome = if (answered) bridge.homeOutcome else "not answered"
                Log.i(TAG, "front: Inicio $outcome ${SystemClock.elapsedRealtime() - t0} ms after Home")
                entry(answered && bridge.entry)
                sent(answered, outcome)
            }
        }
    }
}
