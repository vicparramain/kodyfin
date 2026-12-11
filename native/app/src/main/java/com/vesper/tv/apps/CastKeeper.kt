package com.vesper.tv.apps

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.apps.CastWatch.Known
import com.vesper.tv.apps.CastWatch.Pairing
import com.vesper.tv.apps.CastWatch.Reason
import com.vesper.tv.apps.CastWatch.Record
import com.vesper.tv.apps.SelfAdb.Failure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Keeps Cast working by itself while Vesper is Android's home with Google TV's launcher and setup off (docs/launcher.md:
 * Cast), through Vesper's own adb ([AdbRoute]: the legacy port while adbd listens there, else wireless debugging's TLS)
 * and the computer's ritual ([CastRitual]):
 *
 * - **at every boot** (BOOT_COMPLETED, or Vesper's first start after one): a minute after it, with nothing playing in
 *   Vesper. After a reboot only wireless debugging is there: Vesper turns it on if Android left it off (the computer's
 *   grant, WRITE_SECURE_SETTINGS), finds its port, goes in by TLS with its key, runs the ritual as the receiver came up
 *   without its credentials, and last sends adb's tcpip:5555, so the legacy port (the computer's tools, the dadb path)
 *   is back. Whether Vesper is the home or not, that last part runs once its key is trusted: it is what keeps adb there;
 * - **a light watch**: while Vesper is in front (MainActivity's STARTED), every four minutes once nobody has pressed a
 *   key for 10 s and nothing plays in Vesper, one look at the receiver: its process (pidof) and its lines in the log since
 *   the last look ("No private key", "Retry loading factory credentials", the signer), read by logcat's own filter, by
 *   whichever way in answers. Another app in front stops Vesper's activity and the watch with it, so it never runs while
 *   a video plays elsewhere; Vesper's own player makes it wait. A look costs one local connection and two short commands.
 *   A legacy port found silent (a boot's run could not bring it back, or Android turned wireless debugging off as the
 *   Wi-Fi dropped, which with USB debugging off stops adbd) is brought back by the look that went in by TLS (three
 *   failed tries a boot at most);
 * - **Arreglar ahora** in Ajustes › Ajustes de Android, and the computer's tvspike.py (home selfadb, home cast);
 * - **the pairing**, which makes the TV trust Vesper's key by wireless debugging alone: the code the TV's pairing screen
 *   shows, read there by Vesper's own pairing reader (Ajustes' Emparejar con la tele, [PairingReader]) or typed on the
 *   computer (tvspike.py home pairing). Vesper cannot ask for it on its own screen: Android's settings stop pairing the
 *   moment their screen is left, and hide every other app's window over them.
 *
 * The background's runs connect only once a connection of the household's got through: a key the TV does not trust
 * makes it ask on the screen at the legacy port, which only the household's own press (or the computer's step) may
 * bring; TLS never asks. Automatic rituals keep their distance ([CastWatch.mayRun]) and stop after three failures in a
 * boot until the household asks. What the keeper knows lives in cast-keeper.json (the app's private storage). The log
 * says states and counts, never a key, a code or an address.
 *
 * At each start while Vesper is the home alone it also checks that its key service (the remote's app buttons) is still
 * among Android's accessibility services: an update of Vesper drops it (the TV, 9 December 2026), and with the
 * computer's grant Vesper puts it back, the others kept.
 */
object CastKeeper {
    enum class Why { BOOT, WATCH, NOW, PC }

    /** The boot's ritual a minute after the boot: Cast's receiver comes up with the system. */
    private const val BOOT_SETTLE_MS = 60_000L
    /** A first look this soon after the boot, with Google TV's setup off, knows the receiver came up without its credentials. */
    private const val BOOT_WINDOW_MS = 15 * 60_000L
    /** The watch's first look after Vesper comes in front, then one every four minutes while nobody presses a key. */
    private const val WATCH_FIRST_MS = 45_000L
    private const val WATCH_EVERY_MS = 4 * 60_000L
    /** After a connection that did not get through (debugging off, the key no longer trusted): less often. */
    private const val WATCH_SLOW_MS = 15 * 60_000L
    /** The TV's question gone this long, Vesper still not let in: refused (or put aside with Back). */
    private const val REFUSED_AFTER_MS = 2_500L
    private const val MARK_SLACK_MS = 2_000L
    /** tcpip:5555 restarts adbd: at most this many tries a boot, should the port not come back. */
    private const val LEGACY_TRIES = 3
    /** How long Ajustes' pairing waits for the TV's pairing screen (its code) before the reader goes off again. */
    private const val PAIRING_WINDOW_MS = 3 * 60_000L
    /** The pairing port by mDNS, when the computer gave the code alone. */
    private const val PAIRING_FIND_MS = 20_000L
    /** What a run proves the way in with when there is nothing of Cast's to do: one harmless read. */
    private const val PROOF = "getprop sys.boot_completed"
    private const val FILE = "cast-keeper.json"
    private const val ROUTE_FILE = "adb-route"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val booted = AtomicBoolean(false)
    private val state = MutableStateFlow(CastWatch.View(CastWatch.Phase.HIDDEN))

    /** Ajustes' Chromecast. */
    val view: StateFlow<CastWatch.View> = state.asStateFlow()

    /** A ritual under way: HomeCheck says nothing of the packages it has on for a moment. */
    @Volatile
    var busy = false
        private set

    /** The household's own run (Arreglar ahora, the computer's): Ajustes says so from the press on. */
    @Volatile private var working = false
    @Volatile private var asking = false
    @Volatile private var promptGoneAt = 0L
    @Volatile private var bootWaiting = false

    /** Wireless debugging's connect port as last found: tried first, as adbd keeps it until it restarts. */
    @Volatile private var lastFound: AdbFinder.Found? = null

    /** Ajustes' pairing: where it stands, why it failed, and the job that ends its wait. */
    @Volatile private var pairing = Pairing.IDLE
    @Volatile private var pairingReason: Reason? = null
    @Volatile private var pairingWait: Job? = null

    /**
     * BOOT_COMPLETED, or Vesper's first start after a boot (the watch starts it): once a process. [settled] runs once
     * the boot's first look is done (a broadcast's goAsync ends there), before the boot run's wait.
     */
    fun boot(context: Context, settled: () -> Unit = {}) {
        val app = context.applicationContext
        if (!booted.compareAndSet(false, true)) {
            settled()
            return
        }
        bootWaiting = true
        scope.launch {
            var record: Record? = null
            try {
                record = lock.withLock { firstLook(app) }
                publish(app, record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: boot's first look", e)
            } finally {
                settled()
            }
            try {
                if (record != null && record.allowed && SelfAdb.hasKey(app)) {
                    delay((BOOT_SETTLE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                    while (Quiet.playing) delay(5_000)
                    automatic(app, Why.BOOT)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: boot run", e)
            } finally {
                bootWaiting = false
                publish(app)
            }
        }
    }

    /**
     * Vesper's process started, by whatever started it (its key service, an update, the phone's page): a ritual cut
     * short is put back at once, not only once Vesper's screen opens ([boot]). On 11 December 2026 an install's compile
     * stopped Vesper mid-ritual, and its key service started it again with the TV asleep: Google TV's launcher stayed
     * the home, launcherx and setupwraith on, until someone opened Vesper.
     */
    fun putBack(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                lock.withLock {
                    if (load(app).pending.isNotEmpty()) publish(app, firstLook(app))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: putting a ritual back", e)
            }
        }
    }

    /**
     * While Vesper is in front (MainActivity's STARTED): its key service checked, the boot's run if this is the first
     * start after a boot, then a look every four minutes once nobody has pressed a key for a while and nothing plays in
     * Vesper. The activity's scope runs on the main thread: the look and the ritual go to the IO threads. A ritual under
     * way when the activity stops runs to its end (its steps block, they do not suspend).
     */
    suspend fun watch(context: Context) {
        val app = context.applicationContext
        withContext(Dispatchers.IO) { keysBack(app) }
        boot(app)
        delay(WATCH_FIRST_MS)
        while (true) {
            Quiet.await()
            val next = if (bootWaiting || busy || working || pairing == Pairing.PAIRING) WATCH_EVERY_MS else try {
                withContext(Dispatchers.IO) { automatic(app, Why.WATCH) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: watch", e)
                WATCH_SLOW_MS
            }
            delay(next)
        }
    }

    /** Ajustes' Arreglar ahora. */
    fun fixNow(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                manual(app, Why.NOW)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: fix now", e)
            }
        }
    }

    /** Ajustes: Vesper's window has the focus back after the TV's question took it. */
    fun promptGone() {
        if (asking) promptGoneAt = SystemClock.elapsedRealtime()
    }

    /** Ajustes' first look, on its own thread: the record and the packages, no connection. */
    fun peek(context: Context): CastWatch.View {
        publish(context.applicationContext)
        return state.value
    }

    /**
     * The computer's way in (DevProvider "cast"): status, connect (the first connection, the TV asking), fix, forget,
     * boot (the boot's run now), tls (wireless debugging alone, proved now), pairing (Ajustes' Emparejar, without the
     * press), pair:<code> or pair:<code>:<port> (the code the TV's pairing screen shows, handed over by the computer;
     * never logged), route:tls or route:auto (the PC's emulator, whose adbd always listens on 5555: its automatic runs
     * told to go by wireless debugging alone, as the TV's do after a reboot).
     */
    fun call(context: Context, arg: String): Bundle {
        val app = context.applicationContext
        return when {
            arg == "" || arg == "status" -> status(app)
            arg == "connect" -> runBlocking { manual(app, Why.PC, fix = false) }.let { status(app).apply { putString("connect", it) } }
            arg == "fix" -> runBlocking { manual(app, Why.PC) }.let { status(app).apply { putString("fix", it) } }
            arg == "forget" -> forget(app).let { status(app).apply { putBoolean("forgotten", it) } }
            arg == "boot" -> runBlocking { automatic(app, Why.PC) }.let { status(app) }
            arg == "tls" -> runBlocking { tlsCheck(app) }.let { status(app).apply { putString("tls", it) } }
            arg == "route:tls" || arg == "route:auto" -> {
                tlsOnly(app, arg == "route:tls")
                status(app)
            }
            arg == "pairing" -> startPairing(app).let { started ->
                if (started) openDeveloperOptions(app)
                status(app).apply { putBoolean("pairing_started", started) }
            }
            arg.startsWith("pair:") -> {
                val parts = arg.removePrefix("pair:").split(':')
                val outcome = runBlocking { pairNow(app, parts[0], parts.getOrNull(1)?.toIntOrNull(), "computer") }
                status(app).apply { putString("pair", outcome) }
            }
            else -> Bundle().apply { putString("error", "unknown cast $arg") }
        }
    }

    // ----- the runs ----------------------------------------------------------------------------------------------

    /**
     * Vesper's way to adbd: [legacyPort] the legacy port's connection (the household's, which may ask and wait for
     * their answer; the background's, which never waits long), else wireless debugging found and joined by TLS.
     */
    private fun route(app: Context, legacyPort: () -> AdbShell): AdbRoute {
        var found: AdbFinder.Found? = null
        val ports = object : AdbRoute.Ports {
            override fun legacy(): AdbShell = legacyPort()
            override fun network(): Boolean = SecureSettings.network(app)
            override fun wirelessOn(): Boolean = SecureSettings.wirelessOn(app)
            override fun mayTurnOn(): Boolean = SecureSettings.mayWrite(app)
            override fun turnOn(): Boolean = SecureSettings.turnWirelessOn(app)

            /** The port found last first (adbd keeps it until it restarts): a look need not ask mDNS, or sweep, each time. */
            override fun find(waitMs: Long): Int? {
                val known = lastFound?.takeIf { AdbFinder.isConnectPort(it.port) }
                found = known ?: AdbFinder.connectPort(app, waitMs)
                lastFound = found
                return found?.port
            }

            override fun tls(port: Int): AdbShell = try {
                AdbTls.connect(app, port, AdbFinder.hosts(found))
            } catch (e: SelfAdb.NotConnected) {
                // An unexpected failure told by its types and frames alone, for the computer to read
                if (e.failure == Failure.ERROR) e.cause?.let { Out.failure("adb: tls", it) }
                throw e
            }
            override fun legacyListening(): Boolean = SelfAdb.legacyListening()
        }
        return AdbRoute(ports, SystemClock::elapsedRealtime) { Thread.sleep(it) }
    }

    /**
     * The household's own run: a way in, asking the TV if need be at the legacy port, then a look, and the ritual when
     * the look says the credentials are gone ([fix] false: the connection only); the legacy port back last when it was
     * found silent ([restoreDue]). Its outcome as a word for the computer.
     */
    private suspend fun manual(app: Context, why: Why, fix: Boolean = true): String {
        if (busy || working) return "busy"
        working = true
        publish(app)
        try {
            return lock.withLock {
                var record = current(app)
                var word = "?"
                val run = withContext(Dispatchers.IO) {
                    route(app) { runBlocking { connectAsking(app) } }
                        .boot(legacyOk = true, waits = AdbRoute.MANUAL, restore = restoreDue(app, record)) { shell ->
                            record = trusted(app, record)
                            word = when {
                                !fix -> "allowed"
                                !HomeCheck.state(app).home -> "not_home"
                                else -> castWork(app, shell, record, why).let { (next, said) ->
                                    record = next
                                    said
                                }
                            }
                        }
                }
                afterRoute(app, run, why)
                when {
                    run.via == null -> run.failure?.name?.lowercase() ?: "?"
                    run.failure == Failure.CLOSED -> "connection"
                    else -> word
                }
            }
        } finally {
            working = false
            publish(app)
        }
    }

    /**
     * The boot's run, the watch's look, or the computer's boot: a way in without the TV's question, the ritual when the
     * look says so (Vesper the home alone), else one harmless read that proves the way in; the legacy port back last
     * when it was found silent ([restoreDue]). The watch's next pause.
     */
    private suspend fun automatic(app: Context, why: Why): Long = lock.withLock {
        var record = current(app)
        val home = HomeCheck.state(app)
        val cast = home.home && (home.alone || record.pending.isNotEmpty())
        if (!SelfAdb.hasKey(app) || !record.allowed || !(cast || legacyDue(record) || why != Why.WATCH)) {
            publish(app, record)
            return@withLock WATCH_EVERY_MS
        }
        val waits = if (why == Why.WATCH) AdbRoute.WATCH else if (why == Why.BOOT) AdbRoute.BOOT else AdbRoute.MANUAL
        val restore = restoreDue(app, record)
        val run = withContext(Dispatchers.IO) {
            route(app) { SelfAdb.connect(app, SelfAdb.QUIET_MS) }.boot(legacyOk = !tlsOnly(app), waits = waits, restore = restore) { shell ->
                record = trusted(app, record)
                if (cast) {
                    record = castWork(app, shell, record, why).first
                } else {
                    shell.run(PROOF)
                }
                Unit
            }
        }
        record = afterRoute(app, run, why)
        publish(app, record)
        if (run.via == null) WATCH_SLOW_MS else WATCH_EVERY_MS
    }

    /**
     * Wireless debugging alone, proved now (tvspike.py home pairing): Vesper's key by TLS, wireless debugging turned on if
     * Android left it off, the legacy port left as it is. "tls" when it got in, else why not.
     */
    private suspend fun tlsCheck(app: Context): String = lock.withLock {
        var record = current(app)
        val run = withContext(Dispatchers.IO) {
            route(app) { throw SelfAdb.NotConnected(Failure.DEBUGGING_OFF) }
                .boot(legacyOk = false, waits = AdbRoute.MANUAL, restore = false) { shell ->
                    shell.run(PROOF)
                    record = trusted(app, record)
                }
        }
        afterRoute(app, run, Why.PC)
        publish(app)
        val failure = run.failure
        when {
            failure != null -> failure.name.lowercase()
            else -> "tls"
        }
    }

    /** Android's developer options in a task of their own (the computer's pairing; Ajustes opens them in Vesper's). */
    private fun openDeveloperOptions(app: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure { Out.i("adb: developer options not opened (${it.javaClass.simpleName})") }
    }

    /**
     * The PC's emulator only: its adbd listens on 5555 whatever happens (no USB there), so its automatic runs never took
     * the way the TV's take after a reboot. Told so (route:tls), they leave the legacy port aside.
     */
    private fun tlsOnly(app: Context): Boolean = File(app.noBackupFilesDir, ROUTE_FILE).isFile

    private fun tlsOnly(app: Context, on: Boolean) {
        val file = File(app.noBackupFilesDir, ROUTE_FILE)
        if (on) file.writeText("tls") else file.delete()
        Out.i("adb: automatic runs by ${if (on) "wireless debugging alone" else "either way"}")
    }

    /** Whether this boot's legacy port is still to be brought back, and may be tried again. */
    private fun legacyDue(record: Record) = record.legacyDue && record.legacyTries < LEGACY_TRIES

    /**
     * Whether a run that goes in by wireless debugging brings the legacy port back last. With the legacy port tried
     * first, TLS means it was found silent: after a reboot, or after Android turned wireless debugging off (the Wi-Fi
     * dropped or changed access point), which with USB debugging off stops adbd, 5555 with it. So any such run brings
     * it back, while this boot has tries left. The emulator's runs (TLS alone, its 5555 always there) only after a boot.
     */
    private fun restoreDue(app: Context, record: Record) =
        legacyDue(record) || (!tlsOnly(app) && record.legacyTries < LEGACY_TRIES)

    /**
     * Over [shell]: a ritual cut short put back, then, Vesper the home alone, a look, and the ritual when it says so
     * (an automatic one only at its distance, [CastWatch.mayRun]). The record after, and a word for the computer.
     */
    private fun castWork(app: Context, shell: AdbShell, start: Record, why: Why): Pair<Record, String> {
        var record = start
        if (record.pending.isNotEmpty()) record = recoverWith(app, shell, record)
        if (!HomeCheck.state(app).alone) return record to "google_tv"
        val (looked, verdict) = look(app, shell, record)
        record = looked
        if (!verdict.fix) return record to "ready"
        val automatic = why == Why.BOOT || why == Why.WATCH
        if (automatic && !CastWatch.mayRun(SystemClock.elapsedRealtime(), record.attempts, record.failures)) {
            Out.i("cast: ${why.name.lowercase()}: ${verdict.why}, waiting (${record.failures} failed)")
            return record to "waiting"
        }
        Out.i("cast: ${why.name.lowercase()}: ${verdict.why}, the ritual")
        record = ritual(app, shell, record, why)
        return record to (record.last?.result ?: "?")
    }

    /**
     * A run's way in, kept: how it got in (or why not), whether Vesper turned wireless debugging on, and the legacy port
     * (there, back, or still gone with one more try spent).
     */
    private fun afterRoute(app: Context, run: AdbRoute.Boot<*>, why: Why): Record {
        val record = load(app)
        val via = run.via ?: return run.failure?.let { noted(app, record, it) } ?: record
        var next = record.copy(via = via.name.lowercase(),
            legacyDue = record.legacyDue && run.legacy != AdbRoute.Legacy.THERE && run.legacy != AdbRoute.Legacy.BACK,
            legacyTries = record.legacyTries + if (run.legacy == AdbRoute.Legacy.NOT_BACK) 1 else 0)
        if (via == AdbRoute.Via.TLS) next = next.counted("tls")
        if (run.turnedOn) next = next.counted("wireless_on")
        when (run.legacy) {
            AdbRoute.Legacy.BACK -> next = next.counted("legacy_back")
            AdbRoute.Legacy.NOT_BACK -> next = next.counted("legacy_not_back")
            else -> Unit
        }
        if (run.failure == Failure.CLOSED) next = next.copy(failure = Reason.CONNECTION)
        save(app, next)
        val legacy = when (run.legacy) {
            AdbRoute.Legacy.BACK -> ", the legacy port back"
            AdbRoute.Legacy.NOT_BACK -> ", the legacy port not back (${next.legacyTries} of $LEGACY_TRIES tries)"
            else -> ""
        }
        if (via == AdbRoute.Via.TLS || run.legacy != AdbRoute.Legacy.THERE || run.failure != null) {
            Out.i("adb: ${why.name.lowercase()}: in by ${via.name.lowercase()}${if (run.turnedOn) " (wireless debugging turned on)" else ""}" +
                legacy + if (run.failure == Failure.CLOSED) ", then the connection dropped" else "")
        }
        return next
    }

    /** This boot's record, a ritual cut short put back first (its packages on keep Google TV the home meanwhile). */
    private fun firstLook(app: Context): Record {
        val record = current(app)
        if (record.pending.isEmpty() || !record.allowed || !SelfAdb.hasKey(app)) return record
        return try {
            SelfAdb.connect(app, SelfAdb.QUIET_MS).use { recoverWith(app, it, trusted(app, record)) }
        } catch (e: SelfAdb.NotConnected) {
            // After a reboot nothing listens on the legacy port: the boot run comes by wireless debugging
            if (e.failure == Failure.DEBUGGING_OFF) record else noted(app, record, e.failure)
        } catch (e: IOException) {
            record
        }
    }

    /** The record of this boot: at the first look of a new boot, what the keeper knew is about the last one. */
    private fun current(app: Context): Record {
        val record = load(app)
        val boot = bootCount(app)
        if (record.boot == boot) return record
        // So soon after a boot, with Google TV's setup off, the receiver came up without its credentials, for sure
        val known = if (HomeCheck.state(app).alone && SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) Known.MISSING else Known.UNKNOWN
        val next = record.newBoot(boot, known, mark = System.currentTimeMillis() - SystemClock.elapsedRealtime())
        save(app, next)
        Out.i("cast: a new boot, Cast's credentials ${known.name.lowercase()}")
        return next
    }

    /** The receiver's process and its lines since the last look: what the keeper knows now. */
    private fun look(app: Context, shell: AdbShell, record: Record): Pair<Record, CastWatch.Verdict> {
        val readAt = System.currentTimeMillis()
        val pid = CastWatch.pid(shell.run(CastWatch.pidCommand()).out)
        val events = CastWatch.parse(shell.run(CastWatch.logCommand(record.mark)).out)
        val verdict = CastWatch.decide(events, pid, record.pid, record.known)
        var next = record.copy(known = verdict.known, pid = pid ?: record.pid, mark = readAt - MARK_SLACK_MS).counted("looks")
        // The signer seen (the computer's ritual, say): this boot's failures are past
        if (verdict.known == Known.READY && events.isNotEmpty()) next = next.copy(failures = 0, failure = next.failure?.takeIf { it.lasting })
        save(app, next)
        return next to verdict
    }

    private fun ritual(app: Context, shell: AdbShell, record: Record, why: Why): Record {
        val automatic = why == Why.BOOT || why == Why.WATCH
        var current = record.copy(attempts = if (automatic) record.attempts + SystemClock.elapsedRealtime() else record.attempts)
        save(app, current)
        busy = true
        publish(app, current)
        val outcome = try {
            CastRitual(shell, System::currentTimeMillis, { Thread.sleep(it) },
                journal = { on ->
                    current = current.copy(pending = on)
                    save(app, current)
                }).run()
        } finally {
            busy = false
        }
        var next = current
        if (outcome.result == CastRitual.Result.LOST) {
            // The connection went with packages on: a fresh one, once, puts them back (by whichever way answers)
            next = try {
                route(app) { SelfAdb.connect(app, SelfAdb.QUIET_MS) }.open(legacyOk = true, waits = AdbRoute.WATCH).shell
                    .use { recoverWith(app, it, next) }
            } catch (e: IOException) {
                next
            }
        }
        val now = System.currentTimeMillis()
        val reason = CastWatch.reasonOf(outcome.result)
        next = when {
            outcome.result == CastRitual.Result.FIXED -> next.copy(known = Known.READY, pid = outcome.pid ?: next.pid,
                mark = now - MARK_SLACK_MS, failures = 0, failure = null, fixedAt = now)
            outcome.result == CastRitual.Result.NOT_EXPECTED -> next
            // The receiver had its credentials all along: nothing failed, and nothing to do until its lines say otherwise
            outcome.hadThem -> next.copy(known = Known.UNKNOWN, mark = now - MARK_SLACK_MS, failures = 0, failure = null)
            // RescueParty moved: no more automatic rituals this boot
            outcome.result == CastRitual.Result.RESCUE ->
                next.copy(known = Known.MISSING, failures = CastWatch.MAX_FAILURES, failure = reason)
            else -> next.copy(known = Known.MISSING, failures = next.failures + 1, failure = reason)
        }
        val tally = when {
            outcome.result == CastRitual.Result.FIXED -> "fixed"
            outcome.result == CastRitual.Result.NOT_EXPECTED -> "skipped"
            outcome.hadThem -> "had_them"
            else -> "failed"
        }
        // A receiver that had its credentials says so in the last run too (the status, `home cast`), not no_signer
        next = next.counted("runs_" + why.name.lowercase()).counted(tally).copy(last = CastWatch.Run(now, why.name.lowercase(),
            if (outcome.hadThem) tally else outcome.result.name.lowercase(), outcome.seconds, outcome.retries))
        save(app, next)
        Out.i("cast: ${why.name.lowercase()}: ${outcome.result.name.lowercase()} in ${outcome.seconds} s " +
            "(${outcome.retries} retries seen${if (outcome.refused) ", a phone turned down" else ""}" +
            "${if (outcome.left.isEmpty()) "" else ", ${outcome.left.size} package(s) left on"})" +
            if (outcome.hadThem) ": the receiver had its credentials" else "")
        return next
    }

    /** A ritual cut short: what it left on goes off again, through [shell]. */
    private fun recoverWith(app: Context, shell: AdbShell, record: Record): Record {
        var current = record
        val outcome = CastRitual(shell, System::currentTimeMillis, { Thread.sleep(it) },
            journal = { on ->
                current = current.copy(pending = on)
                save(app, current)
            }).recover(record.pending)
        if (outcome.result == CastRitual.Result.RECOVERED) current = current.copy(pending = emptySet()).counted("recovered")
        save(app, current)
        Out.i("cast: a ritual cut short: ${outcome.result.name.lowercase()}" +
            if (outcome.left.isEmpty()) "" else ", ${outcome.left.size} package(s) still on")
        return current
    }

    /**
     * A connection the household asked for: up to [SelfAdb.ANSWER_MS] for their answer on the TV. Past
     * [SelfAdb.ASKING_AFTER_MS] the TV is asking, and Ajustes says so; the question gone (Vesper's window has the focus
     * back, [promptGone]) with Vesper still not let in is a refusal, and the connection, should it come later, is closed.
     */
    private suspend fun connectAsking(app: Context): AdbShell {
        val attempt = CompletableDeferred<Result<AdbShell>>()
        val handoff = Any()
        var abandoned = false
        promptGoneAt = 0L
        thread(name = "vesper-adb", isDaemon = true) {
            val result = runCatching { SelfAdb.connect(app, SelfAdb.ANSWER_MS) }
            val taken = synchronized(handoff) { !abandoned && attempt.complete(result) }
            if (!taken) result.getOrNull()?.let { runCatching { it.close() } }
        }
        val started = SystemClock.elapsedRealtime()
        try {
            while (true) {
                withTimeoutOrNull(250L) { attempt.await() }?.let { return it.getOrElse { e -> throw notConnected(e) } }
                if (!asking && SystemClock.elapsedRealtime() - started >= SelfAdb.ASKING_AFTER_MS) {
                    asking = true
                    Out.i("cast: adb asking on the TV")
                    publish(app)
                }
                val gone = promptGoneAt
                if (asking && gone != 0L && SystemClock.elapsedRealtime() - gone >= REFUSED_AFTER_MS) {
                    val late = synchronized(handoff) {
                        abandoned = true
                        attempt.isCompleted
                    }
                    if (late) return attempt.await().getOrElse { e -> throw notConnected(e) }
                    throw SelfAdb.NotConnected(SelfAdb.Failure.REFUSED)
                }
            }
        } finally {
            asking = false
        }
    }

    private fun notConnected(error: Throwable): SelfAdb.NotConnected =
        error as? SelfAdb.NotConnected ?: SelfAdb.NotConnected(SelfAdb.classify(error), error)

    /** A connection got through: the TV trusts Vesper's key, and the connection's reasons are past. */
    private fun trusted(app: Context, record: Record): Record {
        if (record.allowed && record.failure?.lasting != true) return record
        val next = record.copy(allowed = true, failure = record.failure?.takeIf { !it.lasting })
        save(app, next)
        Out.i("cast: adb allowed")
        return next
    }

    /** A connection that did not get through: unanswered, refused or not paired, the TV no longer trusts the key. */
    private fun noted(app: Context, record: Record, failure: SelfAdb.Failure): Record {
        val untrusted = failure == Failure.NO_ANSWER || failure == Failure.REFUSED || failure == Failure.NOT_PAIRED
        val next = record.copy(allowed = record.allowed && !untrusted, failure = CastWatch.reasonOf(failure))
        save(app, next)
        Out.i("cast: adb ${failure.name.lowercase()}")
        return next
    }

    // ----- the pairing ---------------------------------------------------------------------------------------------

    /**
     * Ajustes' Emparejar con la tele: Vesper's pairing reader among the accessibility services for a few minutes, while
     * the household opens wireless debugging's pairing screen ([PairingReader] reads its code there, and [codeSeen]
     * pairs). Without the computer's grant Vesper cannot turn its reader on, and says so.
     */
    fun startPairing(context: Context): Boolean {
        val app = context.applicationContext
        if (pairing == Pairing.PAIRING) return false
        if (!SecureSettings.mayWrite(app)) {
            pairing = Pairing.FAILED
            pairingReason = Reason.NO_PERMISSION
            publish(app)
            Out.i("adb: pairing: no permission for the reader")
            return false
        }
        SecureSettings.addService(app, PairingReader.component(app))
        pairing = Pairing.WAITING
        pairingReason = null
        publish(app)
        Out.i("adb: pairing: waiting for the TV's pairing screen")
        pairingWait?.cancel()
        pairingWait = scope.launch {
            delay(PAIRING_WINDOW_MS)
            if (pairing == Pairing.WAITING) {
                SecureSettings.removeService(app, PairingReader.component(app))
                pairing = Pairing.FAILED
                pairingReason = Reason.NOT_FOUND
                publish(app)
                Out.i("adb: pairing: no code seen in ${PAIRING_WINDOW_MS / 60_000} min")
            }
        }
        return true
    }

    /** Ajustes: the pairing put aside (Back on its panel), the reader off again. */
    fun stopPairing(context: Context) {
        val app = context.applicationContext
        if (pairing != Pairing.WAITING) return
        pairingWait?.cancel()
        SecureSettings.removeService(app, PairingReader.component(app))
        pairing = Pairing.IDLE
        publish(app)
    }

    /** Whether the reader should be reading: a pairing waits for its code. */
    val wantsCode: Boolean get() = pairing == Pairing.WAITING

    /**
     * The reader found the TV's pairing screen: its code and the port beside it. Vesper pairs, brings itself back in
     * front while its reader may still start it, and turns the reader off.
     */
    fun codeSeen(context: Context, code: String, port: Int?, back: () -> Unit) {
        val app = context.applicationContext
        if (pairing != Pairing.WAITING) return
        pairing = Pairing.PAIRING
        pairingWait?.cancel()
        publish(app)
        scope.launch {
            try {
                pairNow(app, code, port, "screen")
            } finally {
                runCatching(back)
                SecureSettings.removeService(app, PairingReader.component(app))
                publish(app)
            }
        }
    }

    /**
     * Pairs Vesper's key: [code] as the TV's pairing screen shows it, at [port] (else found by mDNS), then a first TLS
     * connection proves it. Its outcome as a word: paired, or the failure's name.
     */
    private suspend fun pairNow(app: Context, code: String, port: Int?, why: String): String {
        pairing = Pairing.PAIRING
        publish(app)
        val failure = withContext(Dispatchers.IO) {
            try {
                val found = port?.let { AdbFinder.Found(it, null) } ?: AdbFinder.mdns(app, AdbFinder.PAIRING, PAIRING_FIND_MS)
                    ?: throw SelfAdb.NotConnected(Failure.NOT_FOUND)
                AdbTls.pair(app, found.port, code, AdbFinder.hosts(found))
                null
            } catch (e: SelfAdb.NotConnected) {
                // What went wrong where, by its types and frames alone (never a message: an address may be in one)
                if (e.failure == Failure.ERROR || e.failure == Failure.CLOSED) e.cause?.let { Out.failure("adb: pairing", it) }
                e.failure
            } catch (e: Exception) {
                Out.failure("adb: pairing", e)
                Failure.ERROR
            }
        }
        lock.withLock {
            val record = current(app)
            val next = if (failure == null) {
                record.copy(allowed = true, pairedAt = System.currentTimeMillis(), failure = record.failure?.takeIf { !it.lasting })
                    .counted("paired")
            } else {
                record.counted("pair_failed")
            }
            save(app, next)
        }
        pairing = if (failure == null) Pairing.PAIRED else Pairing.FAILED
        pairingReason = failure?.let { CastWatch.reasonOf(it) }
        Out.i("adb: pairing ($why): ${failure?.name?.lowercase() ?: "paired"}")
        publish(app)
        return failure?.name?.lowercase() ?: "paired"
    }

    // ----- the key service -----------------------------------------------------------------------------------------

    /** Vesper the home alone: its key service back among the accessibility services if an update dropped it. */
    private fun keysBack(app: Context) {
        try {
            if (!HomeCheck.state(app).alone) return
            SecureSettings.ensureService(app, SecureSettings.keyService(app))
        } catch (e: Exception) {
            Out.failure("keys: the check", e)
        }
    }

    // ----- the record and Ajustes ----------------------------------------------------------------------------------

    /** Vesper's key gone (tvspike.py home restore): the keeper can no longer get in, and says so. */
    private fun forget(app: Context): Boolean {
        val gone = SelfAdb.forget(app)
        AdbTls.forget()
        runBlocking { lock.withLock { save(app, load(app).copy(allowed = false, failure = null, pairedAt = 0L)) } }
        publish(app)
        Out.i("cast: Vesper's adb key forgotten")
        return gone
    }

    /** States and counts for the computer: never a key, a code or an address. */
    private fun status(app: Context): Bundle {
        val record = load(app)
        publish(app, record)
        val view = state.value
        return Bundle().apply {
            putString("cast_state", view.phase.name.lowercase())
            putString("cast_reason", view.reason?.name?.lowercase() ?: "")
            putBoolean("allowed", record.allowed)
            putBoolean("key", SelfAdb.hasKey(app))
            putString("known", if (record.boot == bootCount(app)) record.known.name.lowercase() else "unknown")
            putInt("pending", record.pending.size)
            putString("link", view.link.name.lowercase())
            putString("pairing", view.pairing.name.lowercase())
            putString("pairing_reason", view.pairingReason?.name?.lowercase() ?: "")
            putString("via", record.via)
            putBoolean("tls_only", tlsOnly(app))
            putBoolean("legacy_due", record.legacyDue)
            putBoolean("legacy_listening", SelfAdb.legacyListening())
            putBoolean("wireless", SecureSettings.wirelessOn(app))
            putBoolean("may_write", SecureSettings.mayWrite(app))
            putBoolean("keys", SecureSettings.hasService(app, SecureSettings.keyService(app)))
            if (record.pairedAt > 0) putLong("paired_ago_s", ((System.currentTimeMillis() - record.pairedAt) / 1000).coerceAtLeast(0L))
            for (key in COUNTS) putInt(key, record.counts[key] ?: 0)
            record.last?.let { last ->
                putString("last_why", last.why)
                putString("last_result", last.result)
                putInt("last_seconds", last.seconds)
                putInt("last_retries", last.retries)
                putLong("last_ago_s", ((System.currentTimeMillis() - last.at) / 1000).coerceAtLeast(0L))
            }
        }
    }

    private val COUNTS = listOf("runs_boot", "runs_watch", "runs_now", "runs_pc", "fixed", "had_them", "failed", "skipped",
        "recovered", "looks", "tls", "wireless_on", "legacy_back", "legacy_not_back", "paired", "pair_failed")

    private fun publish(app: Context, record: Record = load(app)) {
        val home = HomeCheck.state(app)
        val view = CastWatch.view(home.home, home.alone, record, bootCount(app), busy || working, asking)
        state.value = view.copy(link = CastWatch.link(record, SecureSettings.mayWrite(app), pairing), pairing = pairing,
            pairingReason = pairingReason)
    }

    /** Android's count of boots (Settings.Global.BOOT_COUNT); unreadable, the boot's minute. */
    private fun bootCount(app: Context): Int = runCatching {
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT)
    }.getOrElse { ((System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000L).toInt() }

    private fun file(app: Context) = File(app.noBackupFilesDir, FILE)

    private fun load(app: Context): Record = runCatching { Record.parse(file(app).readText()) }.getOrDefault(Record())

    /** Written whole, then renamed over the last: a write cut short leaves the last record. */
    private fun save(app: Context, record: Record) {
        val target = file(app)
        val incoming = File(target.parentFile, "$FILE.new")
        runCatching {
            incoming.writeText(record.json())
            check(incoming.renameTo(target)) { "not renamed" }
        }.onFailure { Out.w("cast: record not saved (${it.javaClass.simpleName})") }
    }

    /** Vesper's own activity in front again (after the TV's pairing screen): its task, as it was left. */
    fun bringBack(context: Context) {
        val intent = Intent().setComponent(ComponentName(context.packageName, "com.vesper.tv.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        runCatching { context.startActivity(intent) }.onFailure { Out.i("adb: pairing: Vesper not brought back (${it.javaClass.simpleName})") }
    }
}

/** BOOT_COMPLETED: the keeper's boot run, even when Vesper is not the screen Android starts with (a ritual cut short). */
class CastBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CastKeeper.boot(context) { pending.finish() }
    }
}
