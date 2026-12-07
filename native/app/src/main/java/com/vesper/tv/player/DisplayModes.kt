package com.vesper.tv.player

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** A display mode as the choice needs it. */
data class ModeInfo(val id: Int, val width: Int, val height: Int, val refresh: Float) {
    fun json(): JSONObject = JSONObject().put("id", id).put("size", "${width}x$height").put("hz", refresh.toDouble())

    companion object {
        fun of(mode: Display.Mode) = ModeInfo(mode.modeId, mode.physicalWidth, mode.physicalHeight, mode.refreshRate)
    }
}

/**
 * Which display mode suits a video's frame rate. Pure: unit-tested with the Streamer's kind of list.
 * The current mode stays when its refresh rate is already a whole multiple of the video's (25 fps at
 * 50 Hz, 30 at 60): no switch, so no HDMI resync. Otherwise a mode of the same size whose rate is a
 * whole multiple of the video's: for films (under 24.5 fps) the lowest, their own rate (23.976 for
 * 23.976: 24 Hz would repeat a frame every 42 s); for the rest the lowest at 48 Hz or more (25 fps at
 * 50 Hz, 29.97 at 59.94), as few TVs like a 25 or 30 Hz signal. Null when none fits.
 */
object DisplayModes {
    /** 23.976 against 24 differ by 0.1 %: the tolerance must tell them apart. */
    private const val TOLERANCE = 0.0005f

    fun isMultiple(refresh: Float, fps: Float): Boolean {
        if (refresh <= 0f || fps <= 0f) return false
        val ratio = refresh / fps
        val whole = ratio.roundToInt()
        return whole >= 1 && abs(ratio - whole) / whole < TOLERANCE
    }

    fun choose(modes: List<ModeInfo>, current: ModeInfo, fps: Float): ModeInfo? {
        if (fps <= 0f || isMultiple(current.refresh, fps)) return null
        val fits = modes.filter { it.width == current.width && it.height == current.height && isMultiple(it.refresh, fps) }
        if (fps < 24.5f) return fits.minByOrNull { it.refresh }
        return fits.filter { it.refresh >= 48f }.minByOrNull { it.refresh } ?: fits.minByOrNull { it.refresh }
    }
}

/**
 * The display's mode changes as they happen, timed (DisplayManager's listener on the main thread), and
 * a wait for a given mode.
 */
class DisplayWatch(private val activity: Activity, private val onChange: (ModeInfo, Long) -> Unit) {
    private val manager = activity.getSystemService(DisplayManager::class.java)
    private var waiting: Pair<Int, CompletableDeferred<Unit>>? = null
    private var last: ModeInfo? = current()

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != display()?.displayId) return
            val mode = current() ?: return
            if (mode == last) return
            last = mode
            onChange(mode, SystemClock.elapsedRealtime())
            waiting?.let { (id, done) -> if (id == mode.id || id == ANY) done.complete(Unit) }
        }
    }

    init {
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    fun display(): Display? = activity.display

    fun current(): ModeInfo? = display()?.mode?.let { ModeInfo.of(it) }

    fun modes(): List<ModeInfo> = display()?.supportedModes.orEmpty().map { ModeInfo.of(it) }

    /** True once the display runs mode [id] ([ANY]: any change), false after [timeoutMs]. */
    suspend fun await(id: Int, timeoutMs: Long): Boolean {
        if (id != ANY && current()?.id == id) return true
        val done = CompletableDeferred<Unit>()
        waiting = id to done
        val reached = withTimeoutOrNull(timeoutMs) { done.await() } != null
        waiting = null
        return reached
    }

    fun release() = manager.unregisterDisplayListener(listener)

    companion object {
        const val ANY = -1
    }
}
