package com.vesper.tv.quick

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import com.vesper.tv.Out

/**
 * Home held for Android's long press, told from the key's times alone (pure, for the tests). Android's own long press of
 * Home on Google TV opens its settings panel, which only Google TV's launcher answers: with it off (native/docs/launcher.md)
 * nothing opens and Android keeps the release, so Home never reaches the home. A key filter never sees Android's repeats
 * of a held key (InputDispatcher makes them after the filter), so the press is timed from its own start: still held
 * [SLACK] past the long press, the panel opens; a release past the long press that the look has not opened for (let go
 * within the slack, or the look late) opens it too, as Android took that Home all the same and nothing else would come.
 */
internal class HoldWatch(private val longPress: () -> Long) {
    private var downAt = -1L
    private var fired = false

    /** Home went down at [at] (uptime ms): when to look whether it is still held, or null for a key's repeat. */
    fun down(at: Long, repeat: Int): Long? {
        if (repeat > 0) return null
        downAt = at
        fired = false
        return at + longPress() + SLACK
    }

    /** The look at [now]: true, once, while the press goes on past Android's long press. */
    fun due(now: Long): Boolean {
        if (downAt < 0 || fired || now - downAt < longPress() + SLACK) return false
        fired = true
        return true
    }

    /** Home went up at [at]: true when it ended a long press (Android's: it kept that Home) the look did not open for. */
    fun up(at: Long, canceled: Boolean): Boolean {
        val held = downAt >= 0 && !fired && !canceled && at - downAt >= longPress()
        downAt = -1
        fired = false
        return held
    }

    companion object {
        /**
         * Past Android's own long press (InputDispatcher's first repeat comes the long press's timeout after the press,
         * and Android takes Home then): the panel never opens on a press that still goes to the home.
         */
        const val SLACK = 60L
    }
}

/** [HoldWatch] on KeyService's keys: Home is only watched, never taken from Android. */
internal class HomeHold(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val watch = HoldWatch { ViewConfiguration.getLongPressTimeout().toLong() }
    private val look = Runnable { if (watch.due(SystemClock.uptimeMillis())) QuickLaunch.toggle(context, "home held") }

    fun key(event: KeyEvent) {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> watch.down(event.eventTime, event.repeatCount)?.let { at ->
                handler.removeCallbacks(look)
                handler.postAtTime(look, at)
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(look)
                if (watch.up(event.eventTime, event.isCanceled)) QuickLaunch.toggle(context, "home released")
            }
        }
    }
}

/** Panel rápido's way in: from KeyService (Home held), from Inicio's capsule (its clock), over whatever shows. */
object QuickLaunch {
    /** A second open while the panel shows closes it (Home held again). */
    internal const val EXTRA_TOGGLE = "com.vesper.tv.quick.toggle"
    internal const val EXTRA_FROM = "com.vesper.tv.quick.from"

    /** MainActivity's extra: what the panel asks it to open (Vesper's Ajustes). */
    const val EXTRA_OPEN = "com.vesper.tv.quick.open"
    const val OPEN_SETTINGS = "settings"

    /** Opens the panel; [from] says where, for the log. */
    fun open(context: Context, from: String) = start(context, from, toggle = false)

    /** Opens the panel, or closes it where it shows. */
    fun toggle(context: Context, from: String) = start(context, from, toggle = true)

    private fun start(context: Context, from: String, toggle: Boolean) {
        val intent = Intent(context, QuickActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_TOGGLE, toggle)
            .putExtra(EXTRA_FROM, from)
        // Android's own move for a new task would slide over what shows: the panel comes in by itself (QuickPanel)
        runCatching { context.startActivity(intent, ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle()) }
            .onFailure { Out.w("quick: could not open from $from (${it.javaClass.simpleName})") }
    }
}
