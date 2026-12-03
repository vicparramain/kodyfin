package com.kodyfin.home.home

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.kodyfin.home.R
import com.kodyfin.home.kodi.KodyfinLook

/**
 * Kodyfin's ground over Google TV's home, ready before any press: one accessibility overlay, added
 * when the service connects and kept at window alpha 0 between presses, which SurfaceFlinger leaves
 * out of the screen altogether (nothing composed, nothing drawn). Showing it is one attribute change
 * applied on the next frame, never a new window; it goes with one fade of its content, or at once
 * where Kodyfin's own ground lies under it ([hideNow]), after which the window is made transparent
 * again and its content whole, unseen, for the next press.
 *
 * The page's ground alone (0.8.0): Inicio then rises out of the same ground, as Kodyfin opens it, and
 * the K and its dot (Kodyfin's start-up picture, Kodi's own splash) come in only when Kodi is not
 * running and starts cold behind it ([markIn]), so the cover becomes the splash that follows.
 *
 * Above every app and Google TV's own transitions (accessibility overlays sit over the app
 * windows' layers, where activity transitions play). Never takes keys or touches.
 *
 * Its root view also hears closeSystemDialogs, which the window manager sends to every window with
 * a surface the moment the system handles Home (PhoneWindowManager.startDockOrHome), before Google
 * TV's home is started and before the "homekey" broadcast: [onSystemDialogs] gets the reason.
 */
class Cover(private val context: Context, private val onSystemDialogs: (String) -> Unit) {
    enum class State { DETACHED, HIDDEN, SHOWN, FADING }

    var state = State.DETACHED
        private set
    private val windows = context.getSystemService(WindowManager::class.java)
    private var root: Root? = null
    private var k: ImageView? = null
    private var dot: ImageView? = null
    private var params: WindowManager.LayoutParams? = null
    private var look: KodyfinLook? = null

    /** The K and its dot are on show (a cold start), not the ground alone. */
    var marked = false
        private set

    /** Adds the window, transparent; false when the system refuses it. */
    fun attach(look: KodyfinLook): Boolean {
        if (root != null) return true
        val view = Root(context, onSystemDialogs)
        val k = ImageView(context).apply { setImageResource(R.drawable.splash_k) }
        val dot = ImageView(context).apply { setImageResource(R.drawable.splash_dot) }
        for (image in listOf(k, dot)) {
            view.addView(image, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            windowAnimations = 0
            alpha = 0f
            // Its name in dumpsys window and SurfaceFlinger's layers (dumpsys SurfaceFlinger --list)
            title = TITLE
        }
        this.k = k
        this.dot = dot
        this.look = null
        apply(look, view)
        try {
            windows.addView(view, params)
        } catch (e: RuntimeException) {
            return false
        }
        root = view
        this.params = params
        state = State.HIDDEN
        return true
    }

    /**
     * Up at once, in [look]'s colours, the K and its dot only with [mark]. While it fades (a press over,
     * another one begun) it is whole again at once: the screen under it may be Google TV's home. [drawn]
     * runs in the frame that puts it up (its window already opaque for the window manager; on the screen
     * one refresh later).
     */
    fun show(look: KodyfinLook, mark: Boolean = false, drawn: () -> Unit = {}): Boolean {
        if (root == null && !attach(look)) return false
        val view = root ?: return false
        if (state == State.SHOWN) {
            drawn()
            return true
        }
        setMark(mark)
        view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                view.viewTreeObserver.removeOnPreDrawListener(this)
                drawn()
                return true
            }
        })
        when (state) {
            State.FADING -> {
                view.animate().cancel()
                view.alpha = 1f
                view.invalidate()
            }
            else -> {
                apply(look, view)
                view.alpha = 1f
                // A frame of its own as it goes up, so SurfaceFlinger's --latency for KodyfinCover
                // tells when it reached the screen
                view.invalidate()
                setWindowAlpha(1f)
            }
        }
        state = State.SHOWN
        return true
    }

    /**
     * The K and its dot in over [durationMs] while it is up: Kodi starts cold behind it, and its own splash,
     * Kodyfin's start-up picture, comes next.
     */
    fun markIn(durationMs: Long) {
        if (state != State.SHOWN || marked) return
        marked = true
        for (image in listOfNotNull(k, dot)) {
            image.animate().cancel()
            image.animate().alpha(1f).setDuration(durationMs).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    /**
     * Gone at once (its window transparent on the next frame), where Kodyfin's own ground lies under it:
     * Inicio then rises out of that ground itself. [after] runs then.
     */
    fun hideNow(after: () -> Unit = {}) {
        val view = root ?: return
        if (state != State.SHOWN && state != State.FADING) return
        view.animate().cancel()
        setWindowAlpha(0f)
        state = State.HIDDEN
        view.postDelayed({ if (state == State.HIDDEN) view.alpha = 1f }, RESET_MS)
        after()
    }

    /** One fade of [durationMs], then the window transparent again; [after] runs then. */
    fun fade(durationMs: Long, after: () -> Unit = {}) {
        val view = root ?: return
        if (state != State.SHOWN) return
        state = State.FADING
        view.animate().alpha(0f).setDuration(durationMs).setInterpolator(DecelerateInterpolator())
            .withLayer().withEndAction {
                if (state != State.FADING) return@withEndAction
                setWindowAlpha(0f)
                state = State.HIDDEN
                // Whole again only once the window is transparent (the change reaches the window
                // manager on the next frame), so the next press shows it at once
                view.postDelayed({ if (state == State.HIDDEN) view.alpha = 1f }, RESET_MS)
                after()
            }.start()
    }

    /** New colours while it is hidden (Kodyfin's theme changed), drawn unseen. */
    fun refresh(look: KodyfinLook) {
        val view = root ?: return
        if (state == State.HIDDEN) apply(look, view)
    }

    fun detach() {
        val view = root ?: return
        view.animate().cancel()
        runCatching { windows.removeView(view) }
        root = null
        params = null
        state = State.DETACHED
    }

    private fun setMark(mark: Boolean) {
        marked = mark
        for (image in listOfNotNull(k, dot)) {
            image.animate().cancel()
            image.alpha = if (mark) 1f else 0f
        }
    }

    private fun apply(look: KodyfinLook, view: Root) {
        if (look == this.look) return
        this.look = look
        view.setBackgroundColor(look.ground)
        k?.imageTintList = ColorStateList.valueOf(look.text)
        dot?.imageTintList = ColorStateList.valueOf(look.accentColour)
    }

    private fun setWindowAlpha(alpha: Float) {
        val view = root ?: return
        val params = params ?: return
        if (params.alpha == alpha) return
        params.alpha = alpha
        runCatching { windows.updateViewLayout(view, params) }
    }

    /**
     * The window's root. View.onCloseSystemDialogs(String) is a hidden View method (unsupported app
     * usage, so open to apps) that ViewRootImpl calls on a window's root view when the window
     * manager closes system dialogs; this one, of the same name and signature, takes its place.
     * proguard-rules.pro keeps it from being renamed or removed.
     */
    private class Root(context: Context, private val onSystemDialogs: (String) -> Unit) : FrameLayout(context) {
        @Suppress("unused")
        fun onCloseSystemDialogs(reason: String?) {
            onSystemDialogs(reason.orEmpty())
        }
    }

    companion object {
        const val TITLE = "KodyfinCover"
        private const val RESET_MS = 120L
    }
}
