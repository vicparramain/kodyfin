package com.kodyfin.home

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.kodyfin.home.home.LaunchGuard
import com.kodyfin.home.kodi.KodiCommand
import com.kodyfin.home.kodi.KodiCommandService

/**
 * The device's Home when Kodyfin is the home screen: it draws nothing (a translucent window, so
 * Kodi behind it is only paused, never stopped, when Home is pressed over it) and sends Kodi to
 * the front, then tells Kodyfin to go to Inicio. It stays in the back stack, under Kodi:
 * - Home pressed (or Google TV's home replaced by RedirectService): onNewIntent, Kodi + Inicio;
 * - Kodi gone (it quit or crashed): onResume with no new intent, Kodi again;
 * - more than LaunchGuard allows within a short time (Kodi failing, or Home pressed five times in
 *   a row on purpose): the fallback launcher instead, with Android's settings and the Play Store.
 */
class HomeActivity : Activity() {
    private var homePressed = false
    private val guard = LaunchGuard(maxStarts = 5, windowMs = 20_000)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        homePressed = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        homePressed = true
    }

    override fun onResume() {
        super.onResume()
        val home = homePressed
        homePressed = false
        val prefs = Prefs(this)
        val now = System.currentTimeMillis()
        val starts = prefs.kodiStarts
        if (!guard.allowed(starts, now) || KodiApp.launchIntent(this) == null) {
            prefs.kodiStarts = emptyList()
            startActivity(Intent(this, FallbackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        prefs.kodiStarts = guard.record(starts, now)
        val app = applicationContext
        // A running Kodi comes forward from its own task, Inicio sent at once (KodiFront); a cold one
        // through its Splash, with KodiCommandService waiting for it to answer
        KodiFront.home(this, cold = {
            if (KodiApp.bringToFront(app)) KodiCommandService.start(app, if (home) KodiCommand.Home else null, sync = true, cold = true)
        }, started = {
            // Once Kodi was asked for, so Home never finds this activity gone and nothing in front:
            // nothing of it stays over Google TV's home or under Kodi
            finish()
            overridePendingTransition(0, 0)
        })
    }
}
