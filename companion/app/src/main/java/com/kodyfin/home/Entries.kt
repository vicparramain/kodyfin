package com.kodyfin.home

import android.app.Activity
import android.content.Intent
import android.media.tv.TvContract
import android.os.Bundle
import android.util.Log
import com.kodyfin.home.kodi.KodiCommand
import com.kodyfin.home.kodi.KodiCommandService
import com.kodyfin.home.tv.TvListings

/**
 * "Kodyfin" in Google TV's apps list (and on the star button when it is set to an app): opens
 * Kodyfin's Inicio the way Home does, Kodi to the front and then the JSON-RPC handover, so the
 * household sees Kodyfin's icon and banner rather than Kodi's. Leaves at once; with no Kodi, the
 * fallback launcher.
 */
class OpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        if (KodiApp.launchIntent(this) == null) {
            startActivity(Intent(this, FallbackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            KodiFront.home(this, cold = {
                if (KodiApp.bringToFront(app)) KodiCommandService.start(app, KodiCommand.Home, sync = true, cold = true)
            }, started = {
                finish()
                overridePendingTransition(0, 0)
            })
            return
        }
        finish()
        overridePendingTransition(0, 0)
    }
}

/**
 * Kodyfin asks for fresh data (after coming back from another app, or as Inicio loads):
 * StartAndroidActivity(com.kodyfin.home,,,,,,,,com.kodyfin.home.SyncActivity). Invisible; it
 * hands the work to KodiCommandService and leaves at once. No intent filter: Android 13+ then
 * accepts Kodi's explicit intent whatever its action and category. From 0.7.0 the companion syncs by
 * itself (BackgroundSync) and says so in status.json, and a Kodyfin that reads it starts this no more:
 * an activity starting over Kodi pauses it, and a video, for a moment. Kept for older Kodyfin versions,
 * for a Kodyfin whose companion's accessibility service is off, and for tools/tvnight.py's check.
 */
class SyncActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KodiCommandService.start(this, null, sync = true)
        finish()
        overridePendingTransition(0, 0)
    }
}

/**
 * Kodyfin opens other apps' things through here, so one place knows the device:
 *   target=app      package=<package>       an installed app (its TV entry)
 *   target=watchnext row=<id> package=<pkg>  a card of Netflix's Continue watching (its own intent)
 *   target=preview  row=<id> package=<pkg>   a card of YouTube's channel
 *   target=settings [page=wifi|bluetooth|display|sound|apps|screensaver|date|accessibility]
 *                                            Android's settings, or one of its pages
 *   target=sleep    minutes=<n> | now=1      standby after n minutes (0 cancels), or at once (Kodyfin's
 *                                            Temporizador, 0.9.0)
 *   target=tune     settle=<ms> stable=<ms> keys=home|off inkodyfin=on|off
 *                                            the Home hand-over's two delays, to measure them, the
 *                                            optional Home key filter for tests, and Home inside Kodyfin
 *   target=playstore                         the Play Store
 * Kodi passes them as StartAndroidActivity extras:
 *   StartAndroidActivity(com.kodyfin.home,,,,,[{"type":"string","key":"target","value":"settings"}],,,com.kodyfin.home.LaunchActivity)
 * A card's intent is read back from TvProvider by its row id, so nothing else can be launched.
 */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = launchIntent(intent)
        if (target != null) {
            try {
                startActivity(target)
            } catch (e: RuntimeException) {
                Log.w("KodyfinHome", "could not open ${intent.getStringExtra("target")}", e)
            }
        }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun launchIntent(request: Intent): Intent? {
        // Kodi's builtins split on commas, so Kodyfin may pass the request as a data URI instead of
        // JSON extras: StartAndroidActivity(com.kodyfin.home,,,kodyfin-home://launch?target=watchnext
        // &row=123&package=com.netflix.ninja,,,,,com.kodyfin.home.LaunchActivity)
        val data = request.data?.takeIf { it.scheme == "kodyfin-home" }
        fun param(name: String) = data?.getQueryParameter(name) ?: request.getStringExtra(name)
        val packageName = param("package").orEmpty()
        val row = data?.getQueryParameter("row")?.toLongOrNull() ?: request.getLongExtra("row", -1)
        return when (param("target")) {
            "settings" -> SystemTargets.settingsPage(this, param("page")) ?: SystemTargets.settings(this)
            "sleep" -> {
                // now=1: Kodyfin's Temporizador fired (playback already stopped): the device to sleep at once
                if (param("now") == "1") {
                    if (!com.kodyfin.home.home.RedirectService.sleepNow()) {
                        Log.w("KodyfinHome", "sleep now: the accessibility service is not bound; Kodyfin's screensaver stands in")
                    }
                } else {
                    val minutes = (data?.getQueryParameter("minutes") ?: request.getStringExtra("minutes"))?.toIntOrNull()
                    if (minutes != null) com.kodyfin.home.home.RedirectService.sleepAfter(minutes)
                }
                null
            }
            "playstore" -> SystemTargets.playStore(this)
            "app" -> packageManager.getLeanbackLaunchIntentForPackage(packageName)
                ?: packageManager.getLaunchIntentForPackage(packageName)
            "watchnext" -> rowIntent(TvContract.WatchNextPrograms.CONTENT_URI, row, packageName)
            "preview" -> rowIntent(TvContract.PreviewPrograms.CONTENT_URI, row, packageName)
            "kodyfin" -> KodiApp.launchIntent(this).also { KodiCommandService.start(this, KodiCommand.Home, sync = false) }
            // Tuning from the computer, to measure the hand-over (logged with each press):
            // am start -n com.kodyfin.home/.LaunchActivity --es target tune --es settle 300 --es stable 800
            // am start -n com.kodyfin.home/.LaunchActivity --es target tune --es keys home   (or off)
            // am start -n com.kodyfin.home/.LaunchActivity --es target tune --es inkodyfin off   (or on)
            "tune" -> {
                val prefs = Prefs(this)
                param("settle")?.toLongOrNull()?.let { prefs.raiseSettleMs = it }
                param("stable")?.toLongOrNull()?.let { prefs.stableMs = it }
                when (param("keys")) {
                    "home", "on" -> prefs.homeKeys = true
                    "off" -> prefs.homeKeys = false
                }
                when (param("inkodyfin")) {
                    "on" -> prefs.homeInKodyfin = true
                    "off" -> prefs.homeInKodyfin = false
                }
                com.kodyfin.home.home.RedirectService.settingsChanged()
                Log.i("KodyfinHome", "tune: settle ${prefs.raiseSettleMs} ms, stable ${prefs.stableMs} ms, " +
                    "Home key filter ${if (prefs.homeKeys) "on" else "off"}, " +
                    "Home inside Kodyfin ${if (prefs.homeInKodyfin) "on" else "off"}")
                null
            }
            else -> null
        }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** The row's own intent, kept to its own app: an intent naming another app's component is refused. */
    private fun rowIntent(table: android.net.Uri, row: Long, packageName: String): Intent? {
        if (row < 0 || packageName.isEmpty() || !TvListings.granted(this)) return null
        val uri = TvListings.intentUriOf(this, table, row, packageName) ?: return null
        val intent = try {
            Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        } catch (e: java.net.URISyntaxException) {
            return null
        }
        val component = intent.component
        if (component != null && component.packageName != packageName) return null
        intent.selector = null
        if (component == null) intent.setPackage(packageName)
        return intent
    }
}
