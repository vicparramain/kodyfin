package com.vesper.tv.apps

import java.io.IOException

/**
 * Cast's device credentials back while Vesper is Android's home, through the shell (docs/launcher.md: Cast). Cast's
 * receiver (mediashell) reads them from setupwraith's CastInfoProvider and keeps them in its memory only: with
 * setupwraith off they are gone after every reboot or receiver restart ("No private key, hence empty signature").
 * The ritual, as tvspike.py home cast does it from the computer:
 *
 * 1. launcherx on first: while it is on, Home lands on Google TV (priority 2), never on setupwraith's RecoveryActivity
 *    (priority 1), whose first home transition takes the system down;
 * 2. setupwraith on, only once the package list says launcherx is on;
 * 3. the receiver's next try loads the credentials, "Created singleton instance of ClientAuthSigner" in the log (7 to
 *    30 s on the TV), waited for at most [signerWaitMs];
 * 4. setupwraith off and, only once the list says it is off, launcherx off, Vesper brought back in front first should
 *    Google TV have come there (Home pressed meanwhile), and Vesper's HOME set again.
 *
 * Never setupwraith on while launcherx is off: a step the list does not confirm leaves launcherx on (Google TV's Home,
 * which is safe) and says so (KEPT_GOOGLE_TV). RescueParty's boot count (a normal boot reads 1, seen on the TV) or the
 * dropbox's system crashes, up while the packages are on, put them back at once (RESCUE). What the ritual turned on goes
 * through [journal] before each change, so a ritual cut short (Vesper stopped, the TV restarted, the connection lost) is
 * put back by [recover] at the next chance. Synchronous, on the keeper's thread, with its clock (the wall clock: the
 * log's) and its sleep given, so CastRitualTest runs it over a fake TV.
 */
class CastRitual(
    private val shell: AdbShell,
    private val clock: () -> Long,
    private val sleep: (Long) -> Unit,
    private val journal: (Set<String>) -> Unit = {},
    private val progress: (Step) -> Unit = {},
    private val signerWaitMs: Long = SIGNER_WAIT_MS,
) {
    enum class Step { CHECKING, ENABLING, WAITING, RESTORING }

    enum class Result {
        /** The credentials loaded; Google TV's packages off again. */
        FIXED,
        /** What a ritual cut short had left on is off again. */
        RECOVERED,
        /** launcherx and setupwraith were not both off: not the keeper's case, nothing done. */
        NOT_EXPECTED,
        /** RescueParty counts two starts of the system in its window already: nothing done. */
        RECENT_RESTART,
        /** No signer in the wait; the packages off again. */
        NO_SIGNER,
        /** RescueParty or the dropbox moved while the packages were on; they are off again. */
        RESCUE,
        /** Android did not turn a package on; whatever was turned on is off again. */
        ENABLE_FAILED,
        /** setupwraith's (or launcherx's) way off was not confirmed: launcherx stays on, Google TV's Home. */
        KEPT_GOOGLE_TV,
        /** The connection failed before anything changed. */
        CONNECTION,
        /** The connection failed after a change: [Outcome.left] may still be on. */
        LOST,
    }

    /**
     * How a ritual ended: in [seconds], with the receiver's [retries] seen meanwhile and whether it [refused] a phone
     * ("No private key"), its process once [FIXED].
     */
    class Outcome(val result: Result, val seconds: Int = 0, val retries: Int = 0, val pid: Int? = null,
                  val left: Set<String> = emptySet(), val refused: Boolean = false) {
        /**
         * No signer, and the receiver neither retried nor turned a phone down while setupwraith was on: it had its
         * credentials all along. One without them retries within seconds ("Retry loading factory credentials", the
         * signer 7 to 30 s after setupwraith on the TV). On 11 December 2026 every ritual of the day ended so, on a
         * receiver a phone had just cast to, and the keeper took each for a failure: Ajustes said Cast had failed,
         * and the ritual came back at every start of Vesper.
         */
        val hadThem: Boolean get() = result == Result.NO_SIGNER && retries == 0 && !refused
    }

    /** What the system's health read: RescueParty's boot count and the dropbox's system crashes. */
    class Guard(val rescue: Int, val crashes: Int) {
        fun movedFrom(base: Guard) = rescue > base.rescue || crashes > base.crashes
    }

    fun run(): Outcome {
        val begun = clock()
        progress(Step.CHECKING)
        val base = try {
            val off = disabled()
            if (LAUNCHERX !in off || SETUPWRAITH !in off) return Outcome(Result.NOT_EXPECTED)
            guard()
        } catch (e: IOException) {
            return Outcome(Result.CONNECTION)
        }
        if (base.rescue >= RESCUE_ALARM) return Outcome(Result.RECENT_RESTART)
        // The log from a little before the change: the receiver's next try comes after it
        val mark = clock() - MARK_SLACK_MS
        val on = linkedSetOf<String>()
        var retries = 0
        return try {
            progress(Step.ENABLING)
            if (!enable(LAUNCHERX, on)) return restore(on, Result.ENABLE_FAILED, begun, retries)
            if (!enable(SETUPWRAITH, on)) return restore(on, Result.ENABLE_FAILED, begun, retries)
            if (guard().movedFrom(base)) return restore(on, Result.RESCUE, begun, retries)
            progress(Step.WAITING)
            val deadline = clock() + signerWaitMs
            var polls = 0
            var signed = false
            var refused = false
            while (true) {
                val events = CastWatch.parse(shell.run(CastWatch.logCommand(mark)).out)
                retries = events.count { it.event == CastWatch.Event.RETRY }
                refused = events.any { it.event == CastWatch.Event.FAILURE }
                signed = events.any { it.event == CastWatch.Event.SIGNER }
                if (signed || clock() >= deadline) break
                if (++polls % GUARD_EVERY == 0 && guard().movedFrom(base)) return restore(on, Result.RESCUE, begun, retries)
                sleep(POLL_MS)
            }
            restore(on, if (signed) Result.FIXED else Result.NO_SIGNER, begun, retries, refused)
        } catch (e: IOException) {
            Outcome(Result.LOST, seconds(begun), retries, left = on.toSet())
        }
    }

    /**
     * A ritual cut short: what it turned on ([pending]) and is still on goes off again, setupwraith first, launcherx
     * only once setupwraith is off, whoever turned that on.
     */
    fun recover(pending: Set<String>): Outcome {
        val begun = clock()
        return try {
            val off = disabled()
            val on = pending.filter { it in PACKAGES && it !in off }.toCollection(linkedSetOf())
            // What is still on of it: nothing at all clears the journal
            journal(on.toSet())
            restore(on, Result.RECOVERED, begun, 0)
        } catch (e: IOException) {
            Outcome(Result.LOST, seconds(begun), left = pending)
        }
    }

    /** [on] off again in the safe order; what stays on is in the journal and the outcome. */
    private fun restore(on: MutableSet<String>, result: Result, begun: Long, retries: Int, refused: Boolean = false): Outcome {
        progress(Step.RESTORING)
        if (SETUPWRAITH in on) {
            if (!disable(SETUPWRAITH)) return Outcome(Result.KEPT_GOOGLE_TV, seconds(begun), retries, left = on.toSet())
            on -= SETUPWRAITH
            journal(on.toSet())
        }
        if (LAUNCHERX in on) {
            // setupwraith surely off first, whoever turned it on: else launcherx keeps Home from its RecoveryActivity
            if (SETUPWRAITH !in disabled()) return Outcome(Result.KEPT_GOOGLE_TV, seconds(begun), retries, left = on.toSet())
            bringVesperBack()
            if (!disable(LAUNCHERX)) return Outcome(Result.KEPT_GOOGLE_TV, seconds(begun), retries, left = on.toSet())
            on -= LAUNCHERX
            journal(on.toSet())
        }
        shell.run("cmd package set-home-activity --user 0 $HOME_ALIAS")
        val pid = if (result == Result.FIXED) CastWatch.pid(shell.run(CastWatch.pidCommand()).out) else null
        return Outcome(result, seconds(begun), retries, pid, refused = refused)
    }

    /** [pkg] on, in the journal first; true once the package list says so. */
    private fun enable(pkg: String, on: MutableSet<String>): Boolean {
        on += pkg
        journal(on.toSet())
        val answer = shell.run("pm enable --user 0 $pkg")
        return answer.out.contains("new state: enabled") && pkg !in disabled()
    }

    /** [pkg] off, once more after a second if the list does not say so; true once it does. */
    private fun disable(pkg: String): Boolean {
        repeat(2) { attempt ->
            if (attempt > 0) sleep(RETRY_OFF_MS)
            shell.run("pm disable-user --user 0 $pkg")
            if (pkg in disabled()) return true
        }
        return false
    }

    /** Google TV in front (Home pressed while launcherx was on): Vesper's HOME first, so launcherx goes from behind it. */
    private fun bringVesperBack() {
        val front = FRONT.find(shell.run("dumpsys activity activities | grep -m1 topResumedActivity").out)?.groupValues?.get(1)
            ?: return
        if (front.substringBefore('/') !in PACKAGES) return
        shell.run("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n $HOME_ALIAS")
        sleep(BACK_IN_FRONT_MS)
    }

    private fun disabled(): Set<String> = shell.run("pm list packages -d").out.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("package:") }
        .map { it.removePrefix("package:").trim() }
        .toSet()

    private fun guard() = Guard(
        shell.run("getprop sys.rescue_boot_count").out.trim().toIntOrNull() ?: 0,
        shell.run("dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'").out.trim().toIntOrNull() ?: 0,
    )

    private fun seconds(begun: Long) = ((clock() - begun) / 1000).toInt()

    companion object {
        const val LAUNCHERX = HomeCheck.LAUNCHERX
        const val SETUPWRAITH = HomeCheck.SETUPWRAITH
        val PACKAGES = setOf(LAUNCHERX, SETUPWRAITH)
        const val HOME_ALIAS = "com.vesper.tv/.HomeAlias"
        /** The computer's ritual waited 40 s; the TV signed in 7 to 30. */
        const val SIGNER_WAIT_MS = 45_000L
        const val POLL_MS = 2_000L
        /** RescueParty and the dropbox read every this many looks at the log (about 10 s). */
        const val GUARD_EVERY = 5
        /** A normal boot reads 1 (PackageWatchdog counts each start of the system in its window): 2 is a restart. */
        const val RESCUE_ALARM = 2
        const val MARK_SLACK_MS = 2_000L
        const val RETRY_OFF_MS = 1_000L
        const val BACK_IN_FRONT_MS = 1_500L
        private val FRONT = Regex("""topResumedActivity=\S+ \S+ (\S+)""")
    }
}
