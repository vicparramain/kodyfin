package com.vesper.tv.keys

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.vesper.tv.Out
import com.vesper.tv.quick.HomeHold

/**
 * The remote's app buttons once Google TV's launcher is off. Android sends them as global keys to the
 * component the device's global_keys.xml names, which on the Streamer is in launcherx: with launcherx
 * disabled they would go nowhere. A key-filtering accessibility service sees every key first; this
 * one keeps only YouTube (190), Netflix (191) and the star (313) and lets everything else through at
 * once. Its cost on the rest (held volume and arrows repeating) is what the TV test measures.
 *
 * Home it only watches, never takes (Android goes home on it): held for Android's long press, it opens Panel rápido
 * (quick/QuickHold.kt), as Google TV's launcher opened its own panel (9 December 2026).
 */
class KeyService : AccessibilityService() {
    private val hold by lazy { HomeHold(this) }

    override fun onServiceConnected() {
        current = this
        Out.i("keys: connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) current = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_HOME) {
            hold.key(event)
            return false
        }
        val target = targets(packageName)[event.keyCode] ?: return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            val started = SystemClock.uptimeMillis()
            val opened = open(target)
            Out.i("keys: ${KeyEvent.keyCodeToString(event.keyCode)} -> $target ${if (opened) "opened" else "missing"}" +
                " in ${SystemClock.uptimeMillis() - started} ms, ${started - event.eventTime} ms after the release")
        }
        return true
    }

    private fun open(target: String): Boolean {
        val intent = (packageManager.getLeanbackLaunchIntentForPackage(target)
            ?: packageManager.getLaunchIntentForPackage(target))?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
        return runCatching { startActivity(intent) }.isSuccess
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        /** The service while Android has it on: the phone's keys go through Android's own moves where Vesper is not in front. */
        @Volatile
        var current: KeyService? = null
            private set

        fun targets(own: String) = mapOf(
            KeyEvent.KEYCODE_BUTTON_3 to "com.google.android.youtube.tv",
            KeyEvent.KEYCODE_BUTTON_4 to "com.netflix.ninja",
            KeyEvent.KEYCODE_MACRO_1 to own,
        )
    }
}
