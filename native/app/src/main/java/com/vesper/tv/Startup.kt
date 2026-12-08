package com.vesper.tv

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.window.SplashScreenView
import androidx.activity.ComponentActivity

/**
 * Android's splash screen at Vesper's start (Android 12's SplashScreen, res/values/themes.xml): Vesper's V and its
 * evening star on Noche, as the board's icon draws them (docs/redesign: Marca; res/drawable/splash_mark.xml). It stays
 * until Inicio has drawn its rows ([inicioShown]), [HOLD_MS] at most from the start, then fades into them in [FADE_MS]
 * (Movimiento's limit): the TV goes from the splash to Inicio with no frame of another ground between them, Claro's light
 * one included. A start a bench asked for (its intent names a screen) takes the splash away at once, so the bench's
 * frames hold none of its fade.
 */
object Startup {
    const val HOLD_MS = 2000L
    const val FADE_MS = 300L

    @Volatile
    private var shown = false

    /** Inicio has drawn its rows (once a start): the splash may go. */
    fun inicioShown() {
        shown = true
    }

    /** Called from the activity's onCreate, before its content: holds its first frame, and fades the splash out after it. */
    fun hold(activity: ComponentActivity, quick: Boolean) {
        val started = SystemClock.uptimeMillis()
        val content = activity.findViewById<View>(android.R.id.content)
        // While this says no, Android keeps the splash and asks again at the next frame; Compose composes and lays out
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val go = quick || shown || SystemClock.uptimeMillis() - started >= HOLD_MS
                if (go) content.viewTreeObserver.removeOnPreDrawListener(this)
                return go
            }
        })
        // The splash comes into Vesper's window once its first frame is drawn, over it: it fades, and goes
        activity.splashScreen.setOnExitAnimationListener { view: SplashScreenView ->
            if (quick) {
                view.remove()
            } else {
                view.animate().alpha(0f).setDuration(FADE_MS).withEndAction { view.remove() }.start()
            }
        }
    }
}
