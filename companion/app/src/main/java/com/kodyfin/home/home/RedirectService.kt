package com.kodyfin.home.home

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.kodyfin.home.FallbackActivity
import com.kodyfin.home.HomeActivity
import com.kodyfin.home.KodiApp
import com.kodyfin.home.KodiFront
import com.kodyfin.home.Prefs
import com.kodyfin.home.kodi.KodiCommand
import com.kodyfin.home.kodi.KodyfinLook
import com.kodyfin.home.sync.BackgroundSync
import java.util.concurrent.Executors

/**
 * Kodyfin as the home screen while Google TV's launcher stays enabled (its dashboard, profiles,
 * voice results, the remote's app buttons, Cast): whenever Google TV's home comes up, Kodyfin takes
 * its place, under one cover of Kodyfin's ground.
 *
 * - Home inside Kodyfin (0.8.0) never reaches Google TV: while Kodi is in front, and only then, the
 *   service filters keys, takes the remote's Home press whole (InsideHome) and tells Kodyfin, which goes
 *   to Inicio's first app the way it moves; every other key goes on at once, untouched. Elsewhere (Netflix,
 *   YouTube, Google TV's own screens) no key passes through here. A long press plays Google TV's own
 *   (all apps); with Kodi not answering, Google TV's Home runs and the cover stands in.
 * - The cover (Cover) is one accessibility overlay, ready from the moment the service connects and
 *   left out of the screen between presses: showing it is an attribute change on the next frame. It
 *   shows the page's ground alone (the K and its dot fade in only when Kodi starts cold, its splash next);
 *   Kodyfin, told so, lays its own ground over Inicio under it, so the cover goes at once and Inicio rises
 *   out of the ground as it does opening from a page.
 *   It goes up at the first sign of a Home press: the window manager's closeSystemDialogs to the
 *   cover's own window (sent before Google TV's home is started), the Home key's release when the
 *   optional key filter is on, the "homekey" broadcast, or Google TV's home window as it comes up.
 * - One press, one cover (HandOver): Google TV's home coming back over Kodi during the press only
 *   brings Kodi forward again; Inicio is sent once, at once (KodiFront); the cover fades once, when
 *   Kodi has stayed in front with Inicio. Google TV's home back by itself within a few seconds after
 *   that is a late re-raise: the cover again, logged as such.
 * - It learns which window is in front. Keys while Kodi is in front (Home inside Kodyfin, switched
 *   off with LaunchActivity target=tune inkodyfin=off), and everywhere when the filter is switched on for
 *   a test (target=tune keys=home): every key but Home inside Kodyfin goes on at once, untouched, and
 *   held keys keep repeating (the system repeats them after the filter). How long keys take to reach it
 *   is logged every 100 keys and in each PRESS line.
 * - A window event of launcherx's that is not its home leaves one of its panels in front, and Kodi coming
 *   back over it sends none of its own: the screen's windows are read again soon after, and as they change,
 *   and Kodi's window active with nothing of launcherx's on screen is Kodi in front (0.9.1, HomeRedirect.onScreen).
 *   A pane that went (a hidden window's) brings nothing to the front.
 * - One PRESS line per press in the log (tag KodyfinHome), with every sign's arrival.
 * - It hosts the companion's own sync (BackgroundSync, 0.7.0): Kodyfin's files kept fresh as Android's
 *   Watch Next, the preview channels, the apps or the app in front change, with no activity over Kodi.
 * Off until enabled over adb:
 *   settings put secure enabled_accessibility_services com.kodyfin.home/com.kodyfin.home.home.RedirectService
 *   settings put secure accessibility_enabled 1
 */
class RedirectService : AccessibilityService() {
    private lateinit var redirect: HomeRedirect
    private lateinit var cover: Cover
    private val handler = Handler(Looper.getMainLooper())
    /** Off the main thread, which the key filter waits on: Kodi's raises and the last-app note. */
    private val background = Executors.newSingleThreadExecutor()
    private var watchingStock = false
    private var filteringKeys = false
    private var lastStockCheck = 0L
    private var press: HandOver? = null
    private var presses = 0
    /** The last press's number and end, for a late re-raise's log line. */
    private var lastEnd: Pair<Int, Long>? = null
    private val keyDelays = KeyDelays()
    /** Home inside Kodyfin: each Home key event's verdict (0.8.0). */
    private var insideHome = InsideHome(ViewConfiguration.getLongPressTimeout().toLong())
    /** Home inside Kodyfin is on (Prefs.homeInKodyfin): the key filter while Kodi is in front. */
    private var inKodyfin = true
    /** Whether the key filter is asked for now. */
    private var keysRequested = false
    /** Kodyfin's JSON-RPC calls of the key and the cover's end: off the main thread, which the key filter waits on. */
    private val talk = Executors.newSingleThreadExecutor()
    /** Kodyfin's files kept fresh by the companion itself while this service runs. */
    @Volatile private var sync: BackgroundSync? = null
    /** The screen's windows, read off the main thread (each window's root asks its app, which may be busy). */
    private val screen = Executors.newSingleThreadExecutor()
    /** Window events so far: a read of the screen begun before the last one is stale. */
    private var windowEvents = 0
    /** The screen check's try in [SCREEN_TRIES_MS], what started it and when. */
    private var screenTry = 0
    private var screenFrom = ""
    private var screenAt = 0L
    /** A read of the screen is scheduled. */
    private var screenPending = false
    private val screenCheck = Runnable { readScreen() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = this
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(HomeRedirect.STOCK_LAUNCHER)
        val classes = packageManager.queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)
            .map { it.activityInfo.name }.toSet()
        redirect = HomeRedirect(stockHome = classes, ownPackage = packageName)
        cover = Cover(this, ::onSystemDialogs)
        val ready = cover.attach(look())
        filteringKeys = Prefs(this).homeKeys
        inKodyfin = Prefs(this).homeInKodyfin
        insideHome = InsideHome(ViewConfiguration.getLongPressTimeout().toLong())
        seedFront(SystemClock.elapsedRealtime())
        applyServiceInfo()
        registerSignals()
        sync?.stop()
        sync = BackgroundSync(this).also { it.start() }
        log("connected; Google TV's home activities: ${classes.ifEmpty { setOf("none found") }}; " +
            "cover ${if (ready) "ready (${Cover.TITLE}, out of the screen)" else "refused: made at each press"}; " +
            "Home inside Kodyfin ${if (inKodyfin) "on" else "off"} (${if (keysRequested) "Kodi in front: keys filtered" else "no keys"}); " +
            "Home key filter for tests ${if (filteringKeys) "on" else "off"}")
        // Bound as the device starts: Google TV's home may already be up, with no window event to come
        val now = SystemClock.elapsedRealtime()
        if (now < BOOT_WINDOW_MS) {
            redirect.begin(now)
            startPress(Signal.BOOT, now, "the device started")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!::redirect.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                onWindow(event.packageName?.toString(), event.className?.toString(), event.contentChangeTypes, now)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (!watchingStock) return
                // One of Google TV's panels in front: the windows changed, maybe it went with Kodi left in front
                if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED && redirect.panelInFront) {
                    checkScreen(fresh = false)
                }
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    event.packageName?.toString() != HomeRedirect.STOCK_LAUNCHER) return
                if (now - lastStockCheck < STOCK_THROTTLE_MS) return
                lastStockCheck = now
                val decision = redirect.onStockActivity(now)
                if (decision.action != HomeRedirect.Action.SKIP) {
                    act(decision, if (decision.action == HomeRedirect.Action.RERAISE) Signal.LATE else Signal.CONTENT, now)
                }
            }
        }
    }

    private fun onWindow(pkg: String?, cls: String?, changes: Int, now: Long) {
        // A pane that went (its window hidden: Google TV's home as Kodi comes back) brings nothing to the front
        val paneGone = (changes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0
        if (pkg != null && pkg != packageName && !paneGone) background.execute { noteLastApp(pkg) }
        windowEvents++
        val before = redirect.front
        val decision = redirect.onWindow(pkg, cls, now, paneGone)
        val p = press
        if (p != null && !paneGone) {
            when {
                pkg == KodiApp.PACKAGE -> p.onKodiFront(now)
                // Google TV's home: its own Home launch, or its coming back over Kodi
                decision.action == HomeRedirect.Action.RERAISE -> p.onStockHome(now)
                pkg == HomeRedirect.STOCK_LAUNCHER -> when {
                    // The Assistant's results on their way, or on show: they stay, the press ends
                    cls?.contains("DeepLink", ignoreCase = true) == true || redirect.frontIsStockHome -> p.onAssistant(now)
                    // One of Google TV's panels during the press: Kodi goes over it like over its home
                    else -> p.onStockHome(now, "launcherx ${cls?.substringAfterLast('.') ?: "panel"}")
                }
                redirect.isAssistant(pkg) -> p.onAssistant(now)
                pkg == packageName && cls == FallbackActivity::class.java.name -> p.onFallback(now)
                pkg != null && !redirect.isNeutral(pkg) -> p.onOtherApp(now, pkg)
            }
            tick()
        } else if (decision.action != HomeRedirect.Action.SKIP) {
            act(decision, if (decision.action == HomeRedirect.Action.RERAISE) Signal.LATE else Signal.WINDOW, now)
        } else if (pkg == HomeRedirect.STOCK_LAUNCHER || redirect.isAssistant(pkg) || before != redirect.front) {
            log("skip [window $pkg/${cls?.substringAfterLast('.')}${changesLabel(changes)}]: ${decision.reason}")
        }
        watchStock(redirect.front == HomeRedirect.STOCK_LAUNCHER)
        // One of Google TV's panels in front (or a pane gone over one): the screen says whether Kodi is back
        if (redirect.panelInFront) {
            screenFrom = "launcherx's ${cls?.substringAfterLast('.') ?: "window"}${changesLabel(changes)}"
            checkScreen(fresh = true)
        }
        updateKeys()
    }

    /** A window event's content change types for the log: a pane's (Android 9 on), else none. */
    private fun changesLabel(changes: Int): String {
        if (changes == 0) return ""
        val panes = listOfNotNull(
            "pane appeared".takeIf { (changes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED) != 0 },
            "pane gone".takeIf { (changes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0 },
            "pane title".takeIf { (changes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE) != 0 },
        )
        return ", " + panes.ifEmpty { listOf("changes 0x" + Integer.toHexString(changes)) }.joinToString(", ")
    }

    /**
     * One of Google TV's panels in front as window events told it: the screen's windows are read soon
     * (HomeRedirect.onScreen). [fresh], after a window event, starts the tries over; a change of the
     * windows brings one forward.
     */
    private fun checkScreen(fresh: Boolean) {
        if (fresh) {
            screenTry = 0
            screenAt = SystemClock.elapsedRealtime()
        }
        screenIn(if (fresh) SCREEN_TRIES_MS[0] else WINDOWS_SETTLE_MS)
    }

    private fun screenIn(delayMs: Long) {
        handler.removeCallbacks(screenCheck)
        handler.postDelayed(screenCheck, delayMs)
        screenPending = true
    }

    private fun readScreen() {
        screenPending = false
        if (!redirect.panelInFront) return
        val events = windowEvents
        screen.execute {
            val seen = screenWindows()
            handler.post { onScreenRead(seen, events) }
        }
    }

    /** The interactive windows on screen, each with its app (its root's package; none read for overlays). */
    private fun screenWindows(): List<ScreenWindow> = runCatching {
        windows.map { w ->
            ScreenWindow(
                packageName = if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) null
                    else w.root?.packageName?.toString(),
                application = w.type == AccessibilityWindowInfo.TYPE_APPLICATION,
                active = w.isActive,
            )
        }
    }.getOrDefault(emptyList())

    private fun onScreenRead(seen: List<ScreenWindow>, events: Int) {
        // A window event since the read began: its own check follows if it needs one
        if (events != windowEvents || !redirect.panelInFront) return
        val now = SystemClock.elapsedRealtime()
        val decision = redirect.onScreen(seen, now)
        if (redirect.front == KodiApp.PACKAGE) {
            log("front: ${decision.reason}, ${now - screenAt} ms after $screenFrom (try ${screenTry + 1})")
            handler.removeCallbacks(screenCheck)
            screenPending = false
            press?.let { p -> p.onKodiFront(now); tick() }
            watchStock(false)
            updateKeys()
            return
        }
        screenTry++
        if (screenPending) return // the windows changed meanwhile: that check is on its way
        if (screenTry < SCREEN_TRIES_MS.size) {
            screenIn(SCREEN_TRIES_MS[screenTry])
        } else if (screenTry == SCREEN_TRIES_MS.size) {
            log("front: launcherx's panel stays after $screenFrom: ${decision.reason}")
        }
    }

    /**
     * The app in front as the service connects (after an update, the service turned on): Kodi's window may
     * already be up, with no window event to come, and Home inside Kodyfin needs to know it.
     */
    private fun seedFront(now: Long) {
        val active = runCatching {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
                ?.root?.packageName?.toString()
        }.getOrNull()
        if (active == KodiApp.PACKAGE) redirect.onWindow(active, null, now)
    }

    /** A sign that is not a window: a press begins, or the one in flight notes it. */
    private fun act(decision: HomeRedirect.Decision, signal: Signal, now: Long) {
        val p = press
        if (p != null) {
            p.signal(signal, now)
            // Google TV's home back "by itself", then a sign of Home: it was a real press after all
            if (signal.early && p.source == Signal.LATE && !p.upgraded) {
                p.upgrade(now)
                sendInicio(p)
            }
            return
        }
        when (decision.action) {
            HomeRedirect.Action.SKIP -> log("skip [${signal.label}]: ${decision.reason}")
            else -> startPress(signal, now, decision.reason)
        }
    }

    private fun startPress(signal: Signal, now: Long, reason: String) {
        val prefs = Prefs(this)
        presses++
        val p = HandOver(number = presses, startedAt = now, source = signal, front = redirect.frontNow,
            settleMs = prefs.raiseSettleMs, stableMs = prefs.stableMs)
        press = p
        // The cover first, before anything else of the press: the page's ground, the K only for a cold start
        val covered = cover.show(look(), mark = false) { if (press === p) p.onCoverDrawn(SystemClock.elapsedRealtime()) }
        log("press #${p.number} [${signal.label}]: ${if (covered) "cover up" else "no cover (overlay refused)"}; $reason")
        if (signal == Signal.LATE) {
            val (number, endedAt) = lastEnd ?: (0 to now)
            log("late re-raise: Google TV's home ${now - endedAt} ms after press #$number's cover went; cover up again (press #${p.number})")
            p.path = "running, brought back"
            p.onKodiRunning(true)
            p.onInicio(now, "kept")
        } else {
            sendInicio(p)
        }
        updateKeys() // none while a press is in flight
        tick()
    }

    /**
     * Inicio, at once over JSON-RPC (KodiFront), while the press brings Kodi forward itself: under the
     * cover, which Kodyfin covers with its own ground if it says it plays its own entry.
     */
    private fun sendInicio(p: HandOver) {
        KodiFront.home(
            this,
            raise = false,
            command = KodiCommand.Inicio(cover = true),
            // Kodyfin heard Home under the cover only after the press ended (Kodi answered after the cap):
            // its ground is up with no cover over it now, so Inicio rises at once, not after its 6 s
            entry = { yes ->
                handler.post {
                    if (press === p) p.entry = yes
                    else if (yes) tellKodyfin(KodiCommand.Entry, "the cover went before Kodyfin heard Home")
                }
            },
            cold = {
                if (press === p) {
                    if (p.path.isEmpty()) p.path = "cold, through Kodi's Splash"
                    cover.markIn(MARK_MS)
                    startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            sent = { _, outcome -> handler.post { if (press === p) p.onInicio(SystemClock.elapsedRealtime(), outcome); tick() } },
            running = { handler.post { if (press === p) { p.onKodiRunning(true); if (p.path.isEmpty()) p.path = "running" }; tick() } },
            coldStarting = {
                if (press === p) {
                    p.path = "cold, after the network, through Kodi's Splash"
                    p.coldStart()
                    cover.markIn(MARK_MS) // Kodi's own splash, Kodyfin's start-up picture, comes next
                }
            },
        )
    }

    private val check = Runnable { tick() }

    /** What the press in flight needs now; every [CHECK_MS] while it lasts, and after each sign. */
    private fun tick() {
        val p = press ?: return
        handler.removeCallbacks(check)
        val now = SystemClock.elapsedRealtime()
        when (val step = p.next(now)) {
            HandOver.Step.Raise -> {
                p.onRaised(now)
                raiseKodi(p)
                handler.postDelayed(check, CHECK_MS)
            }
            is HandOver.Step.Done -> finish(p, now, step)
            HandOver.Step.Wait -> handler.postDelayed(check, CHECK_MS)
        }
    }

    /** Kodi's running task forward, straight to its Main (KodiFront); a refusal falls back to a cold start. */
    private fun raiseKodi(p: HandOver) {
        val app = applicationContext
        background.execute {
            if (!KodiFront.bringRunning(app)) handler.post {
                if (press === p) {
                    p.onKodiRunning(false)
                    p.path = "running, but its Main refused: cold, through Kodi's Splash"
                    cover.markIn(MARK_MS)
                    startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    /**
     * The press is over: the cover goes once, and one line says what happened and when. Over Kodyfin's own
     * ground (it plays its own entry, and the cover shows no K) the cover goes at once and Inicio rises out
     * of that ground; else it fades. Kodyfin's ground goes either way once Kodyfin laid it.
     */
    private fun finish(p: HandOver, now: Long, done: HandOver.Step.Done) {
        if (press !== p) return
        press = null
        handler.removeCallbacks(check)
        val pausedBefore = redirect.paused(now)
        redirect.complete(now, done.guard, done.gaveUp)
        lastEnd = p.number to now
        val atOnce = p.entry && !cover.marked
        if (atOnce) cover.hideNow { cover.refresh(look()) } else cover.fade(FADE_MS) { cover.refresh(look()) }
        if (p.entry) tellKodyfin(KodiCommand.Entry, "the cover went")
        log("PRESS " + p.summary(now, done.reason, if (atOnce) 0 else FADE_MS, keysState()))
        if (!pausedBefore && redirect.paused(now)) {
            log("${HomeRedirect.PAUSED}: Google TV's home left alone for a minute (Home still works)")
        }
        updateKeys()
    }

    /** [command] to Kodyfin off the main thread, logged with [what]. */
    private fun tellKodyfin(command: KodiCommand, what: String) {
        val app = applicationContext
        val at = SystemClock.elapsedRealtime()
        talk.execute {
            val (answered, outcome) = KodiFront.tell(app, command)
            log("$what: Kodyfin ${if (answered) outcome else "did not answer ($outcome)"} in ${SystemClock.elapsedRealtime() - at} ms")
        }
    }

    private fun keysState() = when {
        filteringKeys -> "on for a test (${keyDelays.summary()})"
        keyDelays.count > 0 -> "inside Kodyfin (${keyDelays.summary()})"
        else -> "off"
    }

    private fun look() = KodyfinLook.of(Prefs(this).kodyfinTheme)

    // ----- keys: Home inside Kodyfin, and the optional Home key filter for tests ---------------------------

    /** Kodi in front, nothing over it of another app's or the system's, no press of the cover in flight. */
    private fun kodiInFront() = ::redirect.isInitialized && redirect.front == KodiApp.PACKAGE && !redirect.dreaming &&
        press == null

    /**
     * Every key while the filter is on: noted (how long it took to get here) and, but for Home inside
     * Kodyfin, passed on at once, untouched. Home inside Kodyfin is taken whole (InsideHome) from the remote
     * itself (or the TV's, over HDMI-CEC): never a Home the system plays (Google TV's Home this service asks
     * for, or another's), which goes on. In the test's filter, the Home key's release begins a press before
     * the system starts Google TV's home (PhoneWindowManager acts on Home only once the filter has passed
     * the release on).
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        keyDelays.note(SystemClock.uptimeMillis() - event.eventTime)
        if (keyDelays.count % KEY_LOG_EVERY == 0L) log("keys: ${keyDelays.summary()}")
        if (event.keyCode == KeyEvent.KEYCODE_HOME &&
            (event.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD || event.isFromSource(InputDevice.SOURCE_HDMI))) {
            val verdict = insideHome.onKey(event.action == KeyEvent.ACTION_DOWN, event.repeatCount, event.downTime,
                event.eventTime, event.isCanceled, inKodyfin && kodiInFront())
            val heldMs = event.eventTime - event.downTime
            when (verdict) {
                InsideHome.Verdict.PASS -> Unit
                InsideHome.Verdict.TAKE -> {
                    if (!insideHome.holding) updateKeys() // a canceled press is over too
                    return true
                }
                InsideHome.Verdict.SHORT -> {
                    homeInKodyfin(heldMs)
                    updateKeys() // the press is over: off now if Kodi left the front meanwhile
                    return true
                }
                InsideHome.Verdict.LONG -> {
                    longHomeInKodyfin(heldMs)
                    updateKeys()
                    return true
                }
            }
        }
        if (filteringKeys && event.keyCode == KeyEvent.KEYCODE_HOME && event.action == KeyEvent.ACTION_UP &&
            ::redirect.isInitialized) {
            val now = SystemClock.elapsedRealtime()
            val decision = redirect.onHomeKeyReleased(now, event.eventTime - event.downTime,
                ViewConfiguration.getLongPressTimeout().toLong(), event.isCanceled)
            act(decision, Signal.KEY, now)
        }
        return false
    }

    /**
     * A short Home inside Kodyfin: Inicio, the way Kodyfin moves (its first app), with nothing over it. With
     * Kodi not answering in time, Google TV's own Home (the system's, which this service lets through), and
     * the cover and Kodi's raise stand in as for Home elsewhere.
     */
    private fun homeInKodyfin(heldMs: Long) {
        val app = applicationContext
        val at = SystemClock.elapsedRealtime()
        talk.execute {
            val (answered, outcome) = KodiFront.tell(app, KodiCommand.Inicio(cover = false))
            val took = SystemClock.elapsedRealtime() - at
            if (answered) {
                log("HOME in Kodyfin (held $heldMs ms): Inicio $outcome $took ms after the release")
            } else {
                handler.post {
                    log("HOME in Kodyfin (held $heldMs ms): Kodi did not answer in $took ms ($outcome): Google TV's own Home")
                    performGlobalAction(GLOBAL_ACTION_HOME)
                }
            }
        }
    }

    /**
     * A long Home inside Kodyfin: what Google TV does on its long press, played here as Android TV's
     * PhoneWindowManager does (config_longPressOnHomeBehavior 1 on TV: all apps, asked of the system's
     * home app). Check on the TV: dumpsys window policy | grep -i longPressOnHome.
     */
    private fun longHomeInKodyfin(heldMs: Long) {
        val intent = Intent(Intent.ACTION_ALL_APPS).setPackage(HomeRedirect.STOCK_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = try {
            startActivity(intent)
            true
        } catch (e: RuntimeException) {
            false
        }
        log("HOME in Kodyfin held $heldMs ms: Google TV's long press, all apps ${if (opened) "asked for" else "refused"}")
    }

    /**
     * The key filter while it is wanted: Kodi in front (Home inside Kodyfin), a Home taken and still held
     * (its up must come here too), or a test's.
     */
    private fun keysWanted() = filteringKeys || (inKodyfin && kodiInFront()) || insideHome.holding

    private fun updateKeys() {
        if (keysWanted() != keysRequested) applyServiceInfo()
    }

    // ----- the window manager's closeSystemDialogs, to the cover's window ----------------------------

    private fun onSystemDialogs(reason: String) {
        if (!::redirect.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        when (reason) {
            "homekey" -> act(redirect.onHomeKey(now), Signal.DIALOGS, now)
            "assist", "voiceinteraction" -> onAssistSign(now, "window: $reason")
        }
    }

    private fun onAssistSign(now: Long, source: String) {
        val decision = redirect.onAssist(now)
        val p = press
        if (p != null) {
            p.onAssistant(now)
            tick()
        } else {
            log("skip [$source]: ${decision.reason}")
        }
    }

    // ----- launcherx's content and windows, only while it is in front; the key filter --------------

    private fun watchStock(on: Boolean) {
        if (on == watchingStock) return
        watchingStock = on
        applyServiceInfo()
    }

    private fun applyServiceInfo() {
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (watchingStock) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED else 0)
        val flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        // The capability alone (redirect_service.xml) installs no filter: only this flag does. Inside
        // Kodyfin only, so other apps' keys never pass through here
        val keys = keysWanted()
        info.flags = if (keys) flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            else flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        keysRequested = keys
        serviceInfo = info
    }

    private fun onSettingsChanged() {
        val prefs = Prefs(this)
        val keys = prefs.homeKeys
        val inside = prefs.homeInKodyfin
        if (keys == filteringKeys && inside == inKodyfin) return
        if (!keys && filteringKeys) log("keys: ${keyDelays.summary()}")
        filteringKeys = keys
        inKodyfin = inside
        applyServiceInfo()
        log("Home key filter for tests ${if (keys) "on: every key passes through the service, and on at once" else "off"}; " +
            "Home inside Kodyfin ${if (inside) "on" else "off: Home goes to Google TV and the cover stands in"}")
    }

    // ----- Home, the Assistant, the screensaver: system broadcasts ---------------------------------

    private val signals = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!::redirect.isInitialized) return
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> when (val reason = intent.getStringExtra("reason")) {
                    "homekey" -> act(redirect.onHomeKey(now), Signal.BROADCAST, now)
                    "assist", "voiceinteraction" -> onAssistSign(now, "system: $reason")
                    else -> if (reason != null && press == null) log("system dialogs closed: $reason")
                }
                Intent.ACTION_DREAMING_STARTED -> redirect.onDreamStarted()
                Intent.ACTION_DREAMING_STOPPED -> {
                    act(redirect.onDreamStopped(now), Signal.DREAM, now)
                    if (redirect.panelInFront) {
                        screenFrom = "the screensaver's end"
                        checkScreen(fresh = true)
                    }
                }
            }
            updateKeys()
        }
    }

    private fun registerSignals() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            addAction(Intent.ACTION_DREAMING_STARTED)
            addAction(Intent.ACTION_DREAMING_STOPPED)
        }
        // Exported: they come from the system (only it may send CLOSE_SYSTEM_DIALOGS since Android 12)
        androidx.core.content.ContextCompat.registerReceiver(
            this, signals, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /**
     * The last app with a TV entry that was in front, for Kodyfin's "back to the last app": a new one
     * goes into apps.json at the background sync's next turn.
     */
    private fun noteLastApp(packageName: String) {
        if (packageName in NOT_APPS) return
        if (packageManager.getLeanbackLaunchIntentForPackage(packageName) == null) return
        val prefs = getSharedPreferences("kodyfin_home", MODE_PRIVATE)
        if (prefs.getString("last_app", null) == packageName) return
        prefs.edit().putString("last_app", packageName).apply()
        sync?.changed("the app in front: $packageName")
    }

    private val sleep = Runnable {
        log("sleep timer: standby")
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (running === this) running = null
        sync?.stop()
        sync = null
        runCatching { unregisterReceiver(signals) }
        if (::cover.isInitialized) cover.detach()
        press = null
        handler.removeCallbacksAndMessages(null)
        background.shutdown()
        talk.shutdown()
        screen.shutdown()
        super.onDestroy()
    }

    private fun log(message: String) = Log.i(TAG, "redirect: $message")

    companion object {
        private const val TAG = "KodyfinHome"
        private val NOT_APPS = setOf(KodiApp.PACKAGE, HomeRedirect.STOCK_LAUNCHER, HomeRedirect.ASSISTANT,
            "com.android.systemui", "com.android.tv.settings")
        @Volatile private var running: RedirectService? = null

        private const val BOOT_WINDOW_MS = 3 * 60_000L
        private const val STOCK_THROTTLE_MS = 300L
        /**
         * The screen check's tries after a window event left one of Google TV's panels in front, each this
         * long after the one before (150 ms, 0.6 s, 1.5 s, 4 s): a window of launcherx's on its way out goes.
         */
        private val SCREEN_TRIES_MS = longArrayOf(150, 450, 900, 2_500)
        /** A change of the screen's windows: the check after they settle. */
        private const val WINDOWS_SETTLE_MS = 100L
        private const val CHECK_MS = 50L
        /** The cover's one fade. */
        private const val FADE_MS = 200L
        /** The K and its dot coming in over the cover's ground: Kodi starts cold behind it. */
        private const val MARK_MS = 200L
        private const val KEY_LOG_EVERY = 100L

        /** KodiCommandService (a cold Kodi) has dealt with Inicio: the press may end. */
        fun kodyfinHomeSent(outcome: String = "sent") {
            val service = running ?: return
            service.handler.post {
                service.press?.onInicio(SystemClock.elapsedRealtime(), outcome)
                service.tick()
            }
        }

        /** LaunchActivity's tune changed the companion's settings: the key filter follows at once. */
        fun settingsChanged() {
            val service = running ?: return
            service.handler.post { service.onSettingsChanged() }
        }

        /**
         * Standby now (Kodyfin's Temporizador, playback already stopped): Android's lock-screen action, which
         * on Android 9 on is PowerManager.goToSleep and WindowManager.lockNow (SystemActionPerformer), a TV
         * with no keyguard simply asleep, and the TV and the soundbar after it over HDMI-CEC. False when this
         * service is not bound: Kodyfin, still awake, shows its screensaver.
         */
        fun sleepNow(): Boolean {
            val service = running ?: return false
            service.handler.post {
                service.handler.removeCallbacks(service.sleep)
                service.sleep.run()
            }
            return true
        }

        /** Standby after [minutes] (0 cancels): Android's lock-screen action, which puts a TV to sleep
         *  (and the TV itself through HDMI-CEC when it follows the box). Needs this service bound. */
        fun sleepAfter(minutes: Int): Boolean {
            val service = running ?: return false
            service.handler.removeCallbacks(service.sleep)
            if (minutes > 0) service.handler.postDelayed(service.sleep, minutes * 60_000L)
            service.log(if (minutes > 0) "sleep timer: $minutes min" else "sleep timer off")
            return true
        }
    }
}
