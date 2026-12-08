package com.vesper.tv.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.apps.CastWatch.Known
import com.vesper.tv.apps.CastWatch.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Cast), through Vesper's own adb connection ([SelfAdb]) and the computer's ritual ([CastRitual]):
 *
 * - **at every boot** (BOOT_COMPLETED, or Vesper's first start after one): a minute after it, with nothing playing in
 *   Vesper, as the receiver came up without its credentials;
 * - **a light watch**: while Vesper is in front (MainActivity's STARTED), every four minutes once nobody has pressed a
 *   key for 10 s and nothing plays in Vesper, one look at the receiver: its process (pidof) and its lines in the log since
 *   the last look ("No private key", "Retry loading factory credentials", the signer), read by logcat's own filter.
 *   Another app in front stops Vesper's activity and the watch with it, so it never runs while a video plays elsewhere;
 *   Vesper's own player makes it wait. A look costs one local connection and two short commands;
 * - **Arreglar ahora** in Ajustes › Ajustes de Android, and the computer's tvspike.py (home selfadb, home cast).
 *
 * The background's runs connect only once a connection of the household's got through: a key the TV does not trust
 * makes it ask on the screen, which only the household's own press (or the computer's step) may bring. Automatic
 * rituals keep their distance ([CastWatch.mayRun]) and stop after three failures in a boot until the household asks.
 * What the keeper knows lives in cast-keeper.json (the app's private storage). The log says states and counts.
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
    private const val FILE = "cast-keeper.json"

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

    /**
     * BOOT_COMPLETED, or Vesper's first start after a boot (the watch starts it): once a process. [settled] runs once
     * the boot's first look is done (a broadcast's goAsync ends there), before the ritual's wait.
     */
    fun boot(context: Context, settled: () -> Unit = {}) {
        val app = context.applicationContext
        if (!booted.compareAndSet(false, true)) {
            settled()
            return
        }
        bootWaiting = true
        scope.launch {
            var due = false
            try {
                val record = lock.withLock { firstLook(app) }
                due = record.known == Known.MISSING && record.allowed && SelfAdb.hasKey(app) && HomeCheck.state(app).alone
                publish(app, record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("cast: boot's first look", e)
            } finally {
                settled()
            }
            try {
                if (due) {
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
     * While Vesper is in front (MainActivity's STARTED): the boot's run if this is the first start after a boot, then a
     * look every four minutes once nobody has pressed a key for a while and nothing plays in Vesper. The activity's
     * scope runs on the main thread: the look and the ritual go to the IO threads. A ritual under way when the activity
     * stops runs to its end (its steps block, they do not suspend).
     */
    suspend fun watch(context: Context) {
        val app = context.applicationContext
        boot(app)
        delay(WATCH_FIRST_MS)
        while (true) {
            Quiet.await()
            val next = if (bootWaiting || busy || working) WATCH_EVERY_MS else try {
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

    /** The computer's way in (DevProvider "cast"): status, connect (the first connection, the TV asking), fix, forget. */
    fun call(context: Context, arg: String): Bundle {
        val app = context.applicationContext
        return when (arg) {
            "", "status" -> status(app)
            "connect" -> runBlocking { manual(app, Why.PC, fix = false) }.let { status(app).apply { putString("connect", it) } }
            "fix" -> runBlocking { manual(app, Why.PC) }.let { status(app).apply { putString("fix", it) } }
            "forget" -> forget(app).let { status(app).apply { putBoolean("forgotten", it) } }
            else -> Bundle().apply { putString("error", "unknown cast $arg") }
        }
    }

    /**
     * The household's own run: connect, asking the TV if need be, then a look, and the ritual when the look says the
     * credentials are gone ([fix] false: the connection only). Its outcome as a word for the computer.
     */
    private suspend fun manual(app: Context, why: Why, fix: Boolean = true): String {
        if (busy || working) return "busy"
        working = true
        publish(app)
        try {
            return lock.withLock {
                var record = current(app)
                val shell = try {
                    connectAsking(app)
                } catch (e: SelfAdb.NotConnected) {
                    noted(app, record, e.failure)
                    return@withLock e.failure.name.lowercase()
                }
                record = trusted(app, record)
                try {
                    shell.use {
                        if (!fix) return@withLock "allowed"
                        if (!HomeCheck.state(app).home) return@withLock "not_home"
                        if (record.pending.isNotEmpty()) record = recoverWith(app, it, record)
                        if (!HomeCheck.state(app).alone) return@withLock "google_tv"
                        val (looked, verdict) = look(app, it, record)
                        if (!verdict.fix) return@withLock "ready"
                        ritual(app, it, looked, why).last?.result ?: "?"
                    }
                } catch (e: IOException) {
                    save(app, load(app).copy(failure = CastWatch.Reason.CONNECTION))
                    "connection"
                }
            }
        } finally {
            working = false
            publish(app)
        }
    }

    /** The boot's ritual, or the watch's look and the ritual when it says so; the watch's next pause. */
    private suspend fun automatic(app: Context, why: Why): Long = lock.withLock {
        var record = current(app)
        val home = HomeCheck.state(app)
        if (!home.home || !(home.alone || record.pending.isNotEmpty()) || !record.allowed || !SelfAdb.hasKey(app)) {
            publish(app, record)
            return@withLock WATCH_EVERY_MS
        }
        val shell = try {
            SelfAdb.connect(app, SelfAdb.QUIET_MS)
        } catch (e: SelfAdb.NotConnected) {
            publish(app, noted(app, record, e.failure))
            return@withLock WATCH_SLOW_MS
        }
        record = trusted(app, record)
        try {
            shell.use {
                if (record.pending.isNotEmpty()) record = recoverWith(app, it, record)
                if (HomeCheck.state(app).alone) {
                    val (looked, verdict) = look(app, it, record)
                    record = looked
                    if (verdict.fix && CastWatch.mayRun(SystemClock.elapsedRealtime(), record.attempts, record.failures)) {
                        Out.i("cast: ${why.name.lowercase()}: ${verdict.why}, the ritual")
                        record = ritual(app, it, record, why)
                    } else if (verdict.fix) {
                        Out.i("cast: ${why.name.lowercase()}: ${verdict.why}, waiting (${record.failures} failed)")
                    }
                }
            }
        } catch (e: IOException) {
            record = load(app).copy(failure = CastWatch.Reason.CONNECTION)
            save(app, record)
            Out.i("cast: ${why.name.lowercase()}: the connection dropped")
        }
        publish(app, record)
        WATCH_EVERY_MS
    }

    /** This boot's record, a ritual cut short put back first (its packages on keep Google TV the home meanwhile). */
    private fun firstLook(app: Context): Record {
        val record = current(app)
        if (record.pending.isEmpty() || !record.allowed || !SelfAdb.hasKey(app)) return record
        return try {
            SelfAdb.connect(app, SelfAdb.QUIET_MS).use { recoverWith(app, it, trusted(app, record)) }
        } catch (e: SelfAdb.NotConnected) {
            noted(app, record, e.failure)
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
            // The connection went with packages on: a fresh one, once, puts them back
            next = try {
                SelfAdb.connect(app, SelfAdb.QUIET_MS).use { recoverWith(app, it, next) }
            } catch (e: IOException) {
                next
            }
        }
        val now = System.currentTimeMillis()
        val reason = CastWatch.reasonOf(outcome.result)
        next = when (outcome.result) {
            CastRitual.Result.FIXED -> next.copy(known = Known.READY, pid = outcome.pid ?: next.pid, mark = now - MARK_SLACK_MS,
                failures = 0, failure = null, fixedAt = now)
            CastRitual.Result.NOT_EXPECTED -> next
            // RescueParty moved: no more automatic rituals this boot
            CastRitual.Result.RESCUE -> next.copy(known = Known.MISSING, failures = CastWatch.MAX_FAILURES, failure = reason)
            else -> next.copy(known = Known.MISSING, failures = next.failures + 1, failure = reason)
        }
        val tally = when (outcome.result) {
            CastRitual.Result.FIXED -> "fixed"
            CastRitual.Result.NOT_EXPECTED -> "skipped"
            else -> "failed"
        }
        next = next.counted("runs_" + why.name.lowercase()).counted(tally).copy(last = CastWatch.Run(now, why.name.lowercase(),
            outcome.result.name.lowercase(), outcome.seconds, outcome.retries))
        save(app, next)
        Out.i("cast: ${why.name.lowercase()}: ${outcome.result.name.lowercase()} in ${outcome.seconds} s " +
            "(${outcome.retries} retries seen${if (outcome.left.isEmpty()) "" else ", ${outcome.left.size} package(s) left on"})")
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

    /** A connection that did not get through: unanswered or refused, the TV no longer trusts the key. */
    private fun noted(app: Context, record: Record, failure: SelfAdb.Failure): Record {
        val untrusted = failure == SelfAdb.Failure.NO_ANSWER || failure == SelfAdb.Failure.REFUSED
        val next = record.copy(allowed = record.allowed && !untrusted, failure = CastWatch.reasonOf(failure))
        save(app, next)
        Out.i("cast: adb ${failure.name.lowercase()}")
        return next
    }

    /** Vesper's key gone (tvspike.py home restore): the keeper can no longer get in, and says so. */
    private fun forget(app: Context): Boolean {
        val gone = SelfAdb.forget(app)
        runBlocking { lock.withLock { save(app, load(app).copy(allowed = false, failure = null)) } }
        publish(app)
        Out.i("cast: Vesper's adb key forgotten")
        return gone
    }

    /** States and counts for the computer: never a key, never an address. */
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

    private val COUNTS = listOf("runs_boot", "runs_watch", "runs_now", "runs_pc", "fixed", "failed", "skipped", "recovered", "looks")

    private fun publish(app: Context, record: Record = load(app)) {
        val home = HomeCheck.state(app)
        state.value = CastWatch.view(home.home, home.alone, record, bootCount(app), busy || working, asking)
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
}

/** BOOT_COMPLETED: the keeper's boot run, even when Vesper is not the screen Android starts with (a ritual cut short). */
class CastBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CastKeeper.boot(context) { pending.finish() }
    }
}
