package com.kodyfin.home.home

/** What told the companion about a Home press, in the order the TV can deliver them. */
enum class Signal(val label: String, val early: Boolean) {
    /** The Home key's release, through the optional key filter: before the system acts on it. */
    KEY("Home key", true),

    /**
     * closeSystemDialogs("homekey"), from the window manager to the cover's own window: sent as the
     * system handles Home (PhoneWindowManager.startDockOrHome), before Google TV's home is started.
     */
    DIALOGS("closeSystemDialogs", true),

    /** ACTION_CLOSE_SYSTEM_DIALOGS with reason homekey: the same moment, through the broadcast queue. */
    BROADCAST("homekey broadcast", true),

    /** Google TV's home window coming to the front. */
    WINDOW("Google TV's home window", false),

    /** Google TV's home on show with no window event (launcherx's content or the screen's windows). */
    CONTENT("Google TV's home still on show", false),

    /** A screensaver ended over Google TV's home. */
    DREAM("screensaver over", false),

    /** The service bound as the device started. */
    BOOT("boot", false),

    /** Google TV's home back by itself just after a press: Kodi forward again, Inicio kept. */
    LATE("Google TV's home back by itself", false),
}

/** The app in front as a press begins, as window changes told it. */
enum class Front { KODI, STOCK_HOME, STOCK_PANEL, OTHER, UNKNOWN }

/**
 * One Home press's hand-over to Kodyfin, from its first sign to the cover's one fade: when Kodi is
 * asked forward and when the press is over. Pure (the caller passes the time in), so tests drive
 * it; RedirectService carries its steps out and owns the cover, which stays up for the whole press.
 *
 * - Kodi comes forward [settleMs] after Google TV's home window (its own Home launch settles
 *   first, or it comes back over Kodi); after an early sign of the press, when no home window
 *   comes within [launchWaitMs]; and [reraiseSettleMs] after each time Google TV's home comes back
 *   over Kodi. It is asked again every [retryMs] while it does not come. A cold Kodi is never
 *   asked: its Splash brings it (HomeActivity, KodiCommandService).
 * - The press is over once Kodi has stayed in front for [stableMs] with nothing of Google TV's over
 *   it, Inicio was dealt with, and an early sign's home window had its time to come; or at once
 *   when another app, the Assistant or Kodyfin's fallback takes the screen; or at [capMs].
 */
class HandOver(
    val number: Int,
    val startedAt: Long,
    val source: Signal,
    front: Front,
    val settleMs: Long,
    val stableMs: Long,
    private val reraiseSettleMs: Long = RERAISE_SETTLE_MS,
    private val launchWaitMs: Long = LAUNCH_WAIT_MS,
    private val retryMs: Long = RETRY_MS,
    capMs: Long = WARM_CAP_MS,
) {
    sealed interface Step {
        /** Nothing to do yet. */
        data object Wait : Step

        /** Ask Kodi forward now (then [onRaised]). */
        data object Raise : Step

        /**
         * The press is over: the cover goes. [guard]: Google TV's home coming back by itself just
         * after is this press's late re-raise; not when another app, the Assistant or the fallback
         * took the screen (then Google TV's home later is a press of its own). [gaveUp]: the cap,
         * with Kodi never staying in front.
         */
        data class Done(val reason: String, val guard: Boolean = true, val gaveUp: Boolean = false) : Step
    }

    var capMs = capMs
        private set

    /** An early sign with Google TV's home not yet in front: its window is still to come. */
    private val launchAhead = source.early && front != Front.STOCK_HOME
    private var stockHomes = if (source.early || source == Signal.BOOT) 0 else 1
    private var raiseDue: Long? = startedAt + when {
        source == Signal.LATE -> reraiseSettleMs
        launchAhead -> launchWaitMs
        else -> settleMs
    }
    private var askedAt: Long? = null

    /** Since when Kodi has been in front with nothing of Google TV's over it (null: not now). */
    private var kodiSince: Long? = if (front == Front.KODI) startedAt else null
    private var ended: String? = null
    private var firstStockAt: Long? = if (stockHomes > 0) startedAt else null
    private var firstAskAt: Long? = null
    private var firstKodiAt: Long? = null
    private var coverAt: Long? = null
    private var inicioAt: Long? = null
    private var inicioOutcome = ""
    private val signals = linkedMapOf(source to startedAt)
    private val trail = mutableListOf<String>()

    /** Whether Kodi runs (its JSON-RPC socket answered): null until known, false for a cold start. */
    var kodiRunning: Boolean? = null
        private set

    /** How Kodi was reached, for the log ("running", "cold, after the network, through Kodi's Splash"). */
    var path = ""

    var reraises = 0
        private set
    var asks = 0
        private set

    /** A late re-raise that turned out to be a real Home press (an early sign came after it). */
    var upgraded = false
        private set

    /**
     * Kodyfin was told Home under the cover and said it plays its own entry (0.8.0): its own ground is under
     * the cover, which may go at once, and Inicio rises out of that ground when told.
     */
    var entry = false

    /** Another sign of this press (or of a press folded into it): only noted, first arrival each. */
    fun signal(kind: Signal, now: Long) {
        if (kind !in signals) signals[kind] = now
    }

    /** A late re-raise followed by an early sign: a real press after all, Inicio to send. */
    fun upgrade(now: Long) {
        upgraded = true
        inicioAt = null
        inicioOutcome = ""
        note(now, "a real Home press")
    }

    /** The cover's frame: from then on Google TV's home cannot be seen (one screen refresh later). */
    fun onCoverDrawn(now: Long) {
        if (coverAt == null) coverAt = now
    }

    /** Google TV's home window (or one of its panels) came to the front during the press. */
    fun onStockHome(now: Long, what: String = "Google TV's home") {
        if (firstStockAt == null) firstStockAt = now
        stockHomes++
        kodiSince = null
        if (askedAt != null) {
            reraises++
            raiseDue = now + reraiseSettleMs
            note(now, "$what over Kodi")
        } else {
            raiseDue = now + settleMs
            note(now, what)
        }
    }

    fun onKodiFront(now: Long) {
        if (kodiSince == null) {
            kodiSince = now
            note(now, "Kodi")
        }
        if (firstKodiAt == null) firstKodiAt = now
        raiseDue = null
    }

    fun onOtherApp(now: Long, packageName: String) = end(now, "another app in front: $packageName")

    fun onAssistant(now: Long) = end(now, "the Assistant called")

    fun onFallback(now: Long) = end(now, "Kodyfin's fallback launcher")

    private fun end(now: Long, reason: String) {
        if (ended == null) {
            ended = reason
            note(now, reason)
        }
    }

    fun onKodiRunning(running: Boolean) {
        kodiRunning = running
    }

    /** Kodi was not running: a cold start after the network, through Kodi's Splash. */
    fun coldStart() {
        kodiRunning = false
        capMs = COLD_CAP_MS
    }

    fun onInicio(now: Long, outcome: String) {
        if (inicioAt != null) return
        inicioAt = now
        inicioOutcome = outcome
        // Kodi answered over JSON-RPC: its Main runs, so it may be asked forward from now on
        if (outcome != NOT_ANSWERED && kodiRunning == false) kodiRunning = true
    }

    /** Kodi was just asked forward. */
    fun onRaised(now: Long) {
        askedAt = now
        if (firstAskAt == null) firstAskAt = now
        asks++
        raiseDue = now + retryMs
        note(now, "Kodi asked")
    }

    fun next(now: Long): Step {
        ended?.let { return Step.Done(it, guard = false) }
        if (now - startedAt >= capMs) return Step.Done("cap of $capMs ms reached", gaveUp = true)
        val since = kodiSince
        val due = raiseDue
        if (since == null && due != null && now >= due && kodiRunning == true) return Step.Raise
        val launchPending = launchAhead && stockHomes == 0 && now - startedAt < launchWaitMs
        if (since != null && now - since >= stableMs && inicioAt != null && !launchPending) {
            return Step.Done("Kodi stayed in front ${now - since} ms")
        }
        return Step.Wait
    }

    private fun note(now: Long, what: String) {
        if (trail.size < TRAIL_MAX) trail += "$what +${now - startedAt}"
    }

    /** The press's one log line (RedirectService prefixes it with PRESS). */
    fun summary(now: Long, reason: String, fadeMs: Long, keys: String): String {
        fun at(t: Long?) = if (t == null) "never" else "+${t - startedAt} ms"
        val signs = signals.entries.joinToString(", ") { (kind, t) -> "${kind.label} +${t - startedAt}" }
        return "#$number [${source.label}${if (upgraded) ", then a real press" else ""}] " +
            "signs: $signs; cover drawn ${at(coverAt)}; Google TV's home ${at(firstStockAt)} ($stockHomes); " +
            "Kodi ${path.ifEmpty { if (kodiRunning == true) "running" else "?" }}, asked ${at(firstAskAt)} ($asks), " +
            "in front ${at(firstKodiAt)}; Inicio ${inicioOutcome.ifEmpty { "not answered" }} ${at(inicioAt)}; " +
            "re-raises $reraises; cover down +${now - startedAt} ms ($reason), " +
            (if (entry && fadeMs == 0L) "to Kodyfin's own entry; " else "fade $fadeMs ms; ") +
            "settle $settleMs, stable $stableMs ms; keys $keys; trail: ${trail.joinToString(", ")}"
    }

    companion object {
        const val NOT_ANSWERED = "not answered"
        const val RERAISE_SETTLE_MS = 150L
        /** An early sign's home window may take this long; Kodi comes forward then anyway. */
        const val LAUNCH_WAIT_MS = 1_500L
        const val RETRY_MS = 700L
        /** A warm press's limit: the cover goes whatever happens. */
        const val WARM_CAP_MS = 4_000L
        /** A cold Kodi: up to 20 s for the network, then Kodi's own splash, which the cover matches. */
        const val COLD_CAP_MS = 30_000L
        private const val TRAIL_MAX = 24
    }
}

/** How long keys took to reach the key filter (each event's time to onKeyEvent), over the last [size]. */
class KeyDelays(private val size: Int = 256) {
    private val ring = LongArray(size)
    var count = 0L
        private set

    fun note(ms: Long) {
        ring[(count % size).toInt()] = ms.coerceAtLeast(0)
        count++
    }

    fun summary(): String {
        val n = minOf(count, size.toLong()).toInt()
        if (n == 0) return "no key through the filter yet"
        val sorted = ring.copyOf(n).sorted()
        fun at(share: Double) = sorted[Math.round((n - 1) * share).toInt()]
        return "$count keys through the filter; the last $n reached it in p50 ${at(0.5)} ms, " +
            "p95 ${at(0.95)} ms, max ${sorted.last()} ms"
    }
}
