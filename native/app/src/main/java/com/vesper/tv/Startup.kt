package com.vesper.tv

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.window.SplashScreenView
import androidx.activity.ComponentActivity

/**
 * Vesper's start. Android's splash screen (Android 12's SplashScreen, res/values/themes.xml) draws Vesper's V and its
 * evening star on Noche, as the board's icon draws them (docs/redesign: Marca; res/drawable/splash_mark.xml), and Inicio's
 * first listing draws the same under its own cover (ui/EntryCover.kt), where and as large as the splash: the splash fades
 * into it in [FADE_MS] (Movimiento's limit) from Vesper's first frame, unseen, and the cover holds until Inicio's rows come
 * (ui/InicioWait.kt) and fades into them. A start as the TV's home, which Android gives no splash (the TV's boot,
 * 9 December 2026: Jellyfin's error on a dark ground), shows the window's own ground until that first frame: Noche too
 * (themes.xml), the page's ground from then on. A start a bench asked for (its intent names a screen) takes the splash away
 * at once, so the bench's frames hold none of its fade.
 */
object Startup {
    const val FADE_MS = 300L

    /** When Vesper's activity came (uptime): Inicio's cover waits for Jellyfin from it (InicioWait's grace). */
    @Volatile
    private var began = 0L

    @Volatile
    private var coverTaken = false

    /** How long since Vesper's activity came. */
    fun sinceStart(): Long = if (began == 0L) 0L else SystemClock.uptimeMillis() - began

    /** Whether Inicio's listing takes Vesper's cover: the first of each activity alone, and none for a bench's start. */
    fun takeCover(): Boolean {
        if (coverTaken) return false
        coverTaken = true
        return true
    }

    /** Called from the activity's onCreate, before its content. */
    fun begin(activity: ComponentActivity, quick: Boolean) {
        began = SystemClock.uptimeMillis()
        coverTaken = quick
        // Noche before the first frame (themes.xml), the page's ground under everything after it: the player's bars
        // and whatever leaves a part of the window clear stay as they were
        val content = activity.findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                content.viewTreeObserver.removeOnPreDrawListener(this)
                activity.window.setBackgroundDrawableResource(R.color.ground)
                return true
            }
        })
        // The splash comes into Vesper's window once its first frame is drawn, over it: it fades into the cover, and goes
        activity.splashScreen.setOnExitAnimationListener { view: SplashScreenView ->
            if (quick) {
                view.remove()
            } else {
                view.animate().alpha(0f).setDuration(FADE_MS).withEndAction { view.remove() }.start()
            }
        }
    }
}
