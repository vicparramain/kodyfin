package com.kodyfin.home.home

/**
 * When Google TV's own home screen is on show, Kodyfin takes its place: what each sign means for
 * RedirectService, which learns which window is in front, plus a few signs of Home itself (the
 * window manager's closeSystemDialogs to the cover, the "homekey" broadcast, the Home key when the
 * optional key filter is on), the Assistant called and a screensaver's end.
 *
 * One press per Home press, whatever reports it: a press begins with its first sign (REDIRECT) and
 * is in flight until RedirectService [complete]s it (the cover gone), and every sign meanwhile is
 * part of it. Google TV's home window during the press is RERAISE: Google TV's own Home launch, or
 * its coming back over Kodi, which only moves Kodi again. For [guardMs] after a press, Google TV's
 * home coming back by itself is a RERAISE that begins a short press of its own (Inicio kept); an
 * early sign of Home then makes it a real press.
 *
 * Never a loop of covers: when two presses within [gaveUpWindowMs] give up (Kodi never stayed in
 * front before their cap), Google TV's home is left alone for [pauseMs]; Home itself still works.
 *
 * Google TV shows a voice search's results in its home activity too (the Assistant sends
 * VIEW https://tv.google.com/... to launcherx): that window stays when it comes up within
 * [voiceStartMs] of the Assistant (or a launcherx deep link, or the assist key). The exception
 * lasts while those results stay in front and ends with Home, with any other app in front, or
 * after [voiceMaxMs].
 *
 * A window event of launcherx's that is not its home leaves one of its panels in front ([panelInFront]),
 * and Kodi coming back over it sends no event of its own: the screen's windows say it ([onScreen], 0.9.1).
 * Such an event came tens of ms after Kodi was back in front, as Google TV's home was torn down
 * (android.widget.FrameLayout, Apps only mode, 2 December 2026), and left Home inside Kodyfin off.
 */
class HomeRedirect(
    private val stockHome: Set<String>,
    private val stockPackage: String = STOCK_LAUNCHER,
    private val ownPackage: String = OWN,
    private val assistantPackages: Set<String> = setOf(ASSISTANT),
    /** Windows over the app in front that do not replace it (volume, toasts, keyboards). */
    private val neutralPackages: Set<String> = NEUTRAL,
    private val voiceStartMs: Long = 15_000,
    private val voiceMaxMs: Long = 10 * 60_000,
    /** A press never completed stops counting as in flight after this (a backstop: presses end themselves). */
    private val pressMaxMs: Long = 40_000,
    private val guardMs: Long = 3_000,
    /** The content watcher waits this long after a press began before it calls Google's home stuck. */
    private val stuckMs: Long = 2_500,
    private val gaveUpWindowMs: Long = 30_000,
    private val pauseMs: Long = 60_000,
) {
    enum class Action { REDIRECT, RERAISE, SKIP }

    data class Decision(val action: Action, val reason: String) {
        val redirect get() = action == Action.REDIRECT
    }

    /** The app in front as window changes tell it; null until one is seen. */
    var front: String? = null
        private set
    var frontIsStockHome = false
        private set

    /** A screensaver on show (ACTION_DREAMING_STARTED until ..._STOPPED): Home only ends it. */
    var dreaming = false
        private set
    private var voiceArmedAt: Long? = null
    private var voiceResultsSince: Long? = null
    private var pressAt: Long? = null
    private var completedAt: Long? = null
    private var guarded = true
    private var gaveUpAt: Long? = null
    private var pausedUntil: Long? = null

    /** The app in front as a press would see it. */
    val frontNow: Front
        get() = when (front) {
            null -> Front.UNKNOWN
            KODI -> Front.KODI
            stockPackage -> if (frontIsStockHome) Front.STOCK_HOME else Front.STOCK_PANEL
            else -> Front.OTHER
        }

    /** One of Google TV's panels in front, as window events told it: what [onScreen] checks. */
    val panelInFront: Boolean
        get() = front == stockPackage && !frontIsStockHome

    fun isNeutral(packageName: String?) = packageName == ownPackage || packageName in neutralPackages

    fun isAssistant(packageName: String?) = packageName in assistantPackages

    /** A press began and has not been completed. */
    fun inFlight(now: Long): Boolean {
        val at = pressAt ?: return false
        return completedAt == null && now - at < pressMaxMs
    }

    private fun guarding(now: Long): Boolean {
        val done = completedAt ?: (pressAt?.let { it + pressMaxMs }) ?: return false
        if (completedAt != null && !guarded) return false
        return now - done in 0 until guardMs
    }

    /** A press began without a decision of this class (the boot redirect). */
    fun begin(now: Long) {
        pressAt = now
        completedAt = null
    }

    /**
     * The press is over: the cover went. [guard]: Google TV's home back by itself within [guardMs]
     * is its late re-raise (not after another app, the Assistant or the fallback took the screen).
     * [gaveUp]: it reached its cap without Kodi staying in front; the second in a row pauses.
     */
    fun complete(now: Long, guard: Boolean = true, gaveUp: Boolean = false) {
        if (pressAt == null || completedAt != null) return
        completedAt = now
        guarded = guard
        val last = gaveUpAt
        when {
            !gaveUp -> gaveUpAt = null
            last != null && now - last <= gaveUpWindowMs -> {
                pausedUntil = now + pauseMs
                gaveUpAt = null
            }
            else -> gaveUpAt = now
        }
    }

    /** Two presses in a row gave up: Google TV's home no longer begins one by itself until then. */
    fun paused(now: Long): Boolean {
        val until = pausedUntil ?: return false
        if (now < until) return true
        pausedUntil = null
        return false
    }

    private fun armVoice(now: Long) {
        voiceArmedAt = now
    }

    private fun clearVoice() {
        voiceArmedAt = null
        voiceResultsSince = null
    }

    private fun voiceResultsOnShow(now: Long): Boolean {
        val since = voiceResultsSince ?: return false
        if (now - since > voiceMaxMs) {
            voiceResultsSince = null
            return false
        }
        return true
    }

    private fun redirect(now: Long, reason: String): Decision {
        begin(now)
        return Decision(Action.REDIRECT, reason)
    }

    /** Google TV's home back by itself after a press: a short press of its own begins. */
    private fun late(now: Long, reason: String): Decision {
        begin(now)
        return Decision(Action.RERAISE, reason)
    }

    private fun skip(reason: String) = Decision(Action.SKIP, reason)

    /**
     * A window came to the front (TYPE_WINDOW_STATE_CHANGED). [paneGone]: the event only says a pane inside
     * a window went (CONTENT_CHANGE_TYPE_PANE_DISAPPEARED), as a window's panes go when it is hidden: nothing
     * new is in front.
     */
    fun onWindow(packageName: String?, className: String?, now: Long, paneGone: Boolean = false): Decision {
        if (packageName == null) return skip("window without a package")
        if (isNeutral(packageName)) return skip("over the app in front: $packageName")
        if (paneGone) return skip("a pane of $packageName went: nothing new in front")
        if (packageName in assistantPackages) {
            armVoice(now)
            front = packageName
            frontIsStockHome = false
            return skip("the Assistant on screen: its results may follow")
        }
        if (packageName != stockPackage) {
            val changed = front != packageName
            front = packageName
            frontIsStockHome = false
            clearVoice()
            return skip(if (changed) "another app in front: $packageName" else "same app: $packageName")
        }
        front = packageName
        if (className != null && className.contains("DeepLink", ignoreCase = true)) {
            armVoice(now)
            frontIsStockHome = false
            return skip("launcherx deep link: the Assistant's results on their way")
        }
        if (className == null || className !in stockHome) {
            frontIsStockHome = false
            return skip("launcherx panel, not its home: $className")
        }
        frontIsStockHome = true
        val armed = voiceArmedAt
        if (armed != null && now - armed <= voiceStartMs) {
            voiceArmedAt = null
            voiceResultsSince = now
            return skip("the Assistant's results (${now - armed} ms after it)")
        }
        if (voiceResultsOnShow(now)) return skip("the Assistant's results still on show")
        if (inFlight(now)) return Decision(Action.RERAISE, "Google TV's home during the press in flight")
        if (paused(now)) return skip(PAUSED)
        if (guarding(now)) return late(now, "Google TV's home came back by itself")
        return redirect(now, "Google TV's home window")
    }

    /**
     * The screen's windows (AccessibilityService.getWindows(): the interactive ones, those no full-screen
     * window covers), read while one of Google TV's panels is in front as window events told it: Kodi's
     * application window active with nothing of launcherx's on screen is Kodi in front again. A launcherx
     * panel truly over Kodi lists a window of launcherx's; a window whose app cannot be read could be one.
     * The Assistant's results on their way (a deep link) and a screensaver are left alone; any other app
     * comes to the front with a window event of its own.
     */
    fun onScreen(windows: List<ScreenWindow>, now: Long): Decision {
        if (!panelInFront) return skip("no launcherx panel in front")
        if (dreaming) return skip("a screensaver on show")
        val armed = voiceArmedAt
        if ((armed != null && now - armed <= voiceStartMs) || voiceResultsOnShow(now)) {
            return skip("the Assistant's results on their way")
        }
        if (windows.any { it.packageName == stockPackage }) return skip("a window of launcherx's on screen")
        if (windows.any { it.application && it.packageName == null }) return skip("an application window of an unknown app")
        val active = windows.firstOrNull { it.application && it.active }
            ?: return skip("no application window active (${windows.size} windows)")
        if (active.packageName != KODI) return skip("${active.packageName}'s window active")
        front = KODI
        frontIsStockHome = false
        clearVoice()
        return skip("Kodi's window active, nothing of launcherx's on screen: Kodi in front")
    }

    /**
     * launcherx's content or the screen's windows changed while launcherx is in front (the caller
     * throttles): its home on show for a reason no window event tells (Home pressed while it was
     * already there, after boot, a dream gone).
     */
    fun onStockActivity(now: Long): Decision {
        if (front != stockPackage) return skip("launcherx not in front")
        if (!frontIsStockHome) return skip("a launcherx panel in front")
        if (voiceResultsOnShow(now)) return skip("the Assistant's results still on show")
        val at = pressAt
        if (inFlight(now) || (at != null && now - at < stuckMs)) return skip("part of the press in flight")
        if (paused(now)) return skip(PAUSED)
        if (guarding(now)) return late(now, "Google TV's home still on show after the press")
        return redirect(now, "Google TV's home still on show")
    }

    /**
     * Home is being handled (closeSystemDialogs or the broadcast with reason homekey, or the key's
     * release through the filter): Google TV's home is on its way, whatever is in front now. The
     * Assistant's results end too.
     */
    fun onHomeKey(now: Long): Decision {
        clearVoice()
        if (inFlight(now)) return skip("Home of the press in flight")
        if (front == stockPackage) frontIsStockHome = true // Home brings launcherx's home, whatever panel was there
        return redirect(now, "Home pressed over ${front ?: "nothing yet"}")
    }

    /**
     * The Home key released, as the optional key filter sees it (the key always goes on to the
     * system): a short press begins a press; a long press is Google TV's own (PhoneWindowManager
     * acts on it while the key is held), and over a screensaver Home only ends the screensaver.
     */
    fun onHomeKeyReleased(now: Long, heldMs: Long, longPressMs: Long, canceled: Boolean): Decision = when {
        canceled -> skip("Home key canceled")
        dreaming -> skip("Home over the screensaver: it only ends it")
        heldMs >= longPressMs -> skip("Home held $heldMs ms: a long press, Google TV's own")
        else -> onHomeKey(now)
    }

    /** The assist key or a voice interaction (reasons assist, voiceinteraction). */
    fun onAssist(now: Long): Decision {
        armVoice(now)
        return skip("the Assistant called: its results may follow")
    }

    fun onDreamStarted() {
        dreaming = true
    }

    /** A screensaver ended over whatever was in front. */
    fun onDreamStopped(now: Long): Decision {
        dreaming = false
        return when {
            inFlight(now) -> skip("part of the press in flight")
            paused(now) -> skip(PAUSED)
            frontIsStockHome && !voiceResultsOnShow(now) -> redirect(now, "Google TV's home after the screensaver")
            else -> skip("screensaver over ${front ?: "nothing yet"}")
        }
    }

    companion object {
        const val STOCK_LAUNCHER = "com.google.android.apps.tv.launcherx"
        const val ASSISTANT = "com.google.android.katniss"
        const val OWN = "com.kodyfin.home"
        const val KODI = com.kodyfin.home.KodiApp.PACKAGE
        const val PAUSED = "paused: two presses in a row could not keep Kodi in front"
        val NEUTRAL = setOf("com.android.systemui", "android", "com.google.android.inputmethod.latin",
            "com.google.android.tv.remote.service")
    }
}

/**
 * One window on screen as AccessibilityService.getWindows() lists it: its app ([packageName], from its root;
 * null when it cannot be read), whether it is an application's (TYPE_APPLICATION) and the [active] one.
 */
data class ScreenWindow(val packageName: String?, val application: Boolean, val active: Boolean)

/**
 * Keeps Home from looping when Kodi cannot start: after [maxStarts] starts within [windowMs]
 * the companion shows its own screen instead of sending Kodi again. Starts closer together than
 * [sameMs] are one (a redirect and its recheck).
 */
class LaunchGuard(private val maxStarts: Int = 3, private val windowMs: Long = 60_000, private val sameMs: Long = 2_000) {
    fun allowed(previousStarts: List<Long>, nowMs: Long): Boolean =
        previousStarts.count { nowMs - it in 0..windowMs } < maxStarts

    fun record(previousStarts: List<Long>, nowMs: Long): List<Long> {
        val recent = previousStarts.filter { nowMs - it in 0..windowMs }
        if (recent.isNotEmpty() && nowMs - recent.last() < sameMs) return recent
        return (recent + nowMs).takeLast(maxStarts + 1)
    }
}
