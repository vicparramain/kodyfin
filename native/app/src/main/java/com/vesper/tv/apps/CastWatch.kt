package com.vesper.tv.apps

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * What Cast's keeper reads and decides, pure (CastWatchTest): the receiver's lines in the log, whether its
 * credentials need the ritual, how often an automatic ritual may run, what is kept between runs, and what Ajustes
 * says. [CastKeeper] does the reading and the running.
 */
object CastWatch {
    /** Cast's receiver (Chromecast built-in): it keeps the device's credentials in its memory only. */
    const val RECEIVER = "com.google.android.apps.mediashell"

    enum class Event {
        /** "Created singleton instance of ClientAuthSigner" (tag cast_shell): the credentials loaded. */
        SIGNER,
        /** "No private key, hence empty signature": a phone tried to cast and the receiver could not sign. */
        FAILURE,
        /** "Retry loading factory credentials": the receiver came up without them and tries again later. */
        RETRY,
    }

    class Line(val atMs: Long, val event: Event)

    private const val PATTERN = "No private key|Retry loading factory credentials|ClientAuthSigner"
    private val EPOCH = Regex("""^\s*(\d+)\.(\d+)""")
    private val NOT_SIGNED = Regex("(?i)fail|error|no private|empty signature|retry")

    /** The receiver's lines since [sinceMs] (epoch ms), logcat's own filter, the last 40 only. */
    fun logCommand(sinceMs: Long): String = "logcat -d -v epoch -T ${since(sinceMs)} -e '$PATTERN' | tail -n 40"

    /** logcat's -T takes epoch seconds with their decimals ("sssss.mmm"): a bare number would be a count of lines. */
    fun since(ms: Long): String = String.format(Locale.ROOT, "%d.%03d", ms / 1000, ms % 1000)

    fun pidCommand(): String = "pidof -s $RECEIVER"

    /** pidof's answer: the receiver's process, or null when it does not run. */
    fun pid(text: String): Int? = text.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }

    /** `logcat -v epoch` lines -> the receiver's events, oldest first. Lines of anything else are left out. */
    fun parse(text: String): List<Line> = text.lineSequence().mapNotNull { line ->
        val time = EPOCH.find(line) ?: return@mapNotNull null
        val event = when {
            "No private key" in line -> Event.FAILURE
            "Retry loading factory credentials" in line -> Event.RETRY
            "ClientAuthSigner" in line && !NOT_SIGNED.containsMatchIn(line) -> Event.SIGNER
            else -> return@mapNotNull null
        }
        val millis = time.groupValues[2].padEnd(3, '0').take(3).toLong()
        Line(time.groupValues[1].toLong() * 1000 + millis, event)
    }.sortedBy { it.atMs }.toList()

    /** What the keeper knows of the receiver's credentials in this boot. */
    enum class Known { READY, MISSING, UNKNOWN }

    /** What the log and the receiver's process say: [known] now, and whether the ritual should run, and why. */
    class Verdict(val known: Known, val fix: Boolean, val why: String)

    /**
     * The receiver's [events] since the last look decide, the last one winning; without any, its process: one other
     * than [knownPid] restarted without its credentials (they live in its memory). A receiver known to lack them
     * still needs the ritual; one with no news is left alone.
     */
    fun decide(events: List<Line>, pid: Int?, knownPid: Int?, known: Known): Verdict {
        val last = events.maxByOrNull { it.atMs }
        return when {
            last?.event == Event.SIGNER -> Verdict(Known.READY, false, "signer")
            last != null -> Verdict(Known.MISSING, true, if (last.event == Event.FAILURE) "no private key" else "retrying")
            pid == null -> Verdict(known, false, "no receiver")
            knownPid != null && pid != knownPid -> Verdict(Known.MISSING, true, "receiver restarted")
            known == Known.MISSING -> Verdict(Known.MISSING, true, "missing")
            else -> Verdict(known, false, "quiet")
        }
    }

    /** Two automatic rituals never closer than this; after failures, 10 and 30 minutes. */
    const val MIN_GAP_MS = 5 * 60_000L
    const val MAX_PER_HOUR = 4
    /** Failed automatic rituals in a boot before the keeper waits for the household (or the next boot). */
    const val MAX_FAILURES = 3

    /** Whether an automatic ritual may run at [now] ([attempts]: this boot's, both on the elapsed-time clock). */
    fun mayRun(now: Long, attempts: List<Long>, failures: Int): Boolean {
        if (failures >= MAX_FAILURES) return false
        val last = attempts.maxOrNull() ?: return true
        val gap = when (failures) {
            0 -> MIN_GAP_MS
            1 -> 10 * 60_000L
            else -> 30 * 60_000L
        }
        if (now - last < gap) return false
        return attempts.count { now - it < 3_600_000L } < MAX_PER_HOUR
    }

    /** Why Cast cannot be kept, or Vesper's adb cannot get in, as Ajustes says it. */
    enum class Reason {
        DEBUGGING_OFF, REFUSED, NO_ANSWER, CONNECTION, ERROR, NO_SIGNER, RESCUE, RECENT_RESTART, KEPT_GOOGLE_TV, TRIES,
        /** Wireless debugging refused Vesper's key: pairing needed. */
        NOT_PAIRED,
        /** Wireless debugging off, and Android turned it back off when Vesper turned it on. */
        WIRELESS_OFF,
        /** Wireless debugging off, and Vesper may not turn it on: the computer's grant is missing. */
        NO_PERMISSION,
        NO_NETWORK,
        /** Wireless debugging on, its port found nowhere on the device. */
        NOT_FOUND,
        /** A pairing turned down: the code was not the TV's. */
        WRONG_CODE;

        /** The connection's reasons hold until a connection gets through; the ritual's are this boot's. */
        val lasting get() = this in CONNECTION_REASONS
    }

    private val CONNECTION_REASONS = setOf(Reason.DEBUGGING_OFF, Reason.REFUSED, Reason.NO_ANSWER, Reason.NOT_PAIRED,
        Reason.WIRELESS_OFF, Reason.NO_PERMISSION, Reason.NO_NETWORK, Reason.NOT_FOUND)

    fun reasonOf(failure: SelfAdb.Failure): Reason = when (failure) {
        SelfAdb.Failure.DEBUGGING_OFF -> Reason.DEBUGGING_OFF
        SelfAdb.Failure.NO_ANSWER -> Reason.NO_ANSWER
        SelfAdb.Failure.REFUSED -> Reason.REFUSED
        SelfAdb.Failure.CLOSED -> Reason.CONNECTION
        SelfAdb.Failure.ERROR -> Reason.ERROR
        SelfAdb.Failure.NOT_PAIRED -> Reason.NOT_PAIRED
        SelfAdb.Failure.NO_NETWORK -> Reason.NO_NETWORK
        SelfAdb.Failure.NO_PERMISSION -> Reason.NO_PERMISSION
        SelfAdb.Failure.WIRELESS_OFF -> Reason.WIRELESS_OFF
        SelfAdb.Failure.NOT_FOUND -> Reason.NOT_FOUND
        SelfAdb.Failure.WRONG_CODE -> Reason.WRONG_CODE
    }

    /** A ritual's result as a reason, null when it left Cast as it should be. */
    fun reasonOf(result: CastRitual.Result): Reason? = when (result) {
        CastRitual.Result.FIXED, CastRitual.Result.RECOVERED, CastRitual.Result.NOT_EXPECTED -> null
        CastRitual.Result.NO_SIGNER -> Reason.NO_SIGNER
        CastRitual.Result.RESCUE -> Reason.RESCUE
        CastRitual.Result.RECENT_RESTART -> Reason.RECENT_RESTART
        CastRitual.Result.KEPT_GOOGLE_TV -> Reason.KEPT_GOOGLE_TV
        CastRitual.Result.ENABLE_FAILED -> Reason.ERROR
        CastRitual.Result.CONNECTION, CastRitual.Result.LOST -> Reason.CONNECTION
    }

    /** One run, as the computer reads it back: never a key, never an address. */
    data class Run(val at: Long, val why: String, val result: String, val seconds: Int, val retries: Int)

    /**
     * What the keeper keeps between runs (cast-keeper.json in the app's private storage): whether the TV trusts
     * Vesper's key, this boot's knowledge of the receiver, where the log was read up to, what a ritual cut short
     * left on, this boot's automatic attempts and failures, the last run and the counts. And Vesper's adb: the way the
     * last connection got in ([via]: "legacy" or "tls"), whether this boot's legacy port is still to be brought back
     * and the tries at it, and when Vesper last paired itself by wireless debugging.
     */
    data class Record(
        val allowed: Boolean = false,
        val boot: Int = -1,
        val known: Known = Known.UNKNOWN,
        val pid: Int? = null,
        val mark: Long = 0L,
        val pending: Set<String> = emptySet(),
        val attempts: List<Long> = emptyList(),
        val failures: Int = 0,
        val failure: Reason? = null,
        val fixedAt: Long = 0L,
        val last: Run? = null,
        val counts: Map<String, Int> = emptyMap(),
        val via: String = "",
        val legacyDue: Boolean = false,
        val legacyTries: Int = 0,
        val pairedAt: Long = 0L,
    ) {
        /**
         * A new boot: the receiver is a new one, and Android forgot the legacy port (to bring back, [legacyDue]); what
         * a ritual left on and the connection's reasons stay.
         */
        fun newBoot(boot: Int, known: Known, mark: Long) = copy(boot = boot, known = known, pid = null, mark = mark,
            attempts = emptyList(), failures = 0, failure = failure?.takeIf { it.lasting }, legacyDue = true, legacyTries = 0)

        fun counted(key: String) = copy(counts = counts + (key to (counts[key] ?: 0) + 1))

        fun json(): String = JSONObject()
            .put("allowed", allowed).put("boot", boot).put("known", known.name).put("pid", pid ?: 0).put("mark", mark)
            .put("pending", JSONArray(pending.sorted())).put("attempts", JSONArray(attempts)).put("failures", failures)
            .put("failure", failure?.name ?: "").put("fixedAt", fixedAt)
            .put("last", last?.let { JSONObject().put("at", it.at).put("why", it.why).put("result", it.result)
                .put("seconds", it.seconds).put("retries", it.retries) } ?: JSONObject.NULL)
            .put("counts", JSONObject(counts))
            .put("via", via).put("legacyDue", legacyDue).put("legacyTries", legacyTries).put("pairedAt", pairedAt)
            .toString()

        companion object {
            fun parse(text: String): Record {
                val o = JSONObject(text)
                val pending = o.optJSONArray("pending")
                val attempts = o.optJSONArray("attempts")
                val last = o.optJSONObject("last")
                val counts = o.optJSONObject("counts")
                return Record(
                    allowed = o.optBoolean("allowed"),
                    boot = o.optInt("boot", -1),
                    known = runCatching { Known.valueOf(o.optString("known")) }.getOrDefault(Known.UNKNOWN),
                    pid = o.optInt("pid").takeIf { it > 0 },
                    mark = o.optLong("mark"),
                    pending = (0 until (pending?.length() ?: 0)).map { pending!!.getString(it) }.toSet(),
                    attempts = (0 until (attempts?.length() ?: 0)).map { attempts!!.getLong(it) },
                    failures = o.optInt("failures"),
                    failure = o.optString("failure").takeIf { it.isNotEmpty() }
                        ?.let { name -> Reason.entries.firstOrNull { it.name == name } },
                    fixedAt = o.optLong("fixedAt"),
                    last = last?.let { Run(it.optLong("at"), it.optString("why"), it.optString("result"),
                        it.optInt("seconds"), it.optInt("retries")) },
                    counts = counts?.let { c -> c.keys().asSequence().associateWith { c.optInt(it) } }.orEmpty(),
                    via = o.optString("via"),
                    legacyDue = o.optBoolean("legacyDue"),
                    legacyTries = o.optInt("legacyTries"),
                    pairedAt = o.optLong("pairedAt"),
                )
            }
        }
    }

    /** What Ajustes shows of Cast. */
    enum class Phase { HIDDEN, GOOGLE_TV, READY, FIXING, ASKING, NEEDS_PERMISSION, FAILED }

    /** How Vesper reaches the TV's adbd, as Ajustes' second line says it. */
    enum class Link {
        /** A connection got through with Vesper's key and nothing failed since: the TV trusts it. */
        PAIRED,
        /** The TV does not trust Vesper's key: never allowed, or wireless debugging refused it. */
        NOT_PAIRED,
        /** The computer's grant is missing: Vesper cannot turn wireless debugging on after a reboot. */
        NO_PERMISSION,
        /** Android turned wireless debugging back off when Vesper turned it on. */
        WIRELESS_OFF,
        NO_NETWORK,
        /** Wireless debugging on, its port found nowhere. */
        NOT_FOUND,
        /** A pairing under way. */
        PAIRING,
    }

    /** A pairing from Ajustes: waiting for the TV's pairing screen, pairing, or how it ended. */
    enum class Pairing { IDLE, WAITING, PAIRING, PAIRED, FAILED }

    data class View(val phase: Phase, val reason: Reason? = null, val tries: Int = 0, val fixedAt: Long = 0L,
                    val link: Link = Link.PAIRED, val pairing: Pairing = Pairing.IDLE, val pairingReason: Reason? = null)

    /**
     * Ajustes' second line: a pairing under way first; then whether the TV trusts Vesper's key; then whether Vesper
     * could get back in after a reboot (the computer's grant, which turns wireless debugging on); then the last way in's
     * trouble, else paired.
     */
    fun link(record: Record, mayWrite: Boolean, pairing: Pairing): Link {
        val failure = record.failure
        return when {
            pairing == Pairing.WAITING || pairing == Pairing.PAIRING -> Link.PAIRING
            !record.allowed || failure == Reason.NOT_PAIRED || failure == Reason.REFUSED || failure == Reason.NO_ANSWER ->
                Link.NOT_PAIRED
            !mayWrite || failure == Reason.NO_PERMISSION -> Link.NO_PERMISSION
            failure == Reason.WIRELESS_OFF -> Link.WIRELESS_OFF
            failure == Reason.NO_NETWORK -> Link.NO_NETWORK
            failure == Reason.NOT_FOUND -> Link.NOT_FOUND
            else -> Link.PAIRED
        }
    }

    /**
     * Ajustes' Chromecast from what the keeper knows: hidden until Vesper is the home ([home]); asking while the TV
     * asks; fixing while a ritual runs (its packages on meanwhile); Google TV kept on by a ritual that could not put
     * it back (the keeper tries again at its next look); Google TV's while its launcher or setup is on otherwise
     * ([alone] false); the permission while the TV does not trust Vesper's key; this boot's failure; fixing while the
     * boot's ritual is due; else ready.
     */
    fun view(home: Boolean, alone: Boolean, record: Record, bootNow: Int, running: Boolean, asking: Boolean): View {
        val thisBoot = record.boot == bootNow
        val failure = record.failure.takeIf { it != null && (thisBoot || it.lasting) }
        return when {
            !home -> View(Phase.HIDDEN)
            asking -> View(Phase.ASKING)
            running -> View(Phase.FIXING)
            !alone && record.pending.isNotEmpty() -> View(Phase.FAILED, Reason.KEPT_GOOGLE_TV)
            !alone -> View(Phase.GOOGLE_TV)
            failure == Reason.REFUSED || failure == Reason.DEBUGGING_OFF -> View(Phase.FAILED, failure)
            !record.allowed || failure == Reason.NOT_PAIRED -> View(Phase.NEEDS_PERMISSION, failure)
            failure == Reason.RESCUE -> View(Phase.FAILED, failure)
            failure != null && thisBoot && record.failures >= MAX_FAILURES -> View(Phase.FAILED, Reason.TRIES, record.failures)
            failure != null -> View(Phase.FAILED, failure)
            thisBoot && record.known == Known.MISSING -> View(Phase.FIXING)
            else -> View(Phase.READY, fixedAt = record.fixedAt)
        }
    }
}
