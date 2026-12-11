package com.vesper.tv

import com.vesper.tv.apps.AdbShell
import com.vesper.tv.apps.CastRitual
import com.vesper.tv.apps.CastRitual.Result
import com.vesper.tv.apps.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale

/**
 * Cast's ritual over a fake TV (docs/launcher.md: Cast): every order and every way out, RescueParty's guard and the
 * wait's end. The fake TV counts each moment setupwraith is on while launcherx is off, which must never happen.
 */
class CastRitualTest {
    private val launcherx = CastRitual.LAUNCHERX
    private val setupwraith = CastRitual.SETUPWRAITH

    /** The TV as the shell sees it; its clock moves only with the ritual's sleeps. */
    private class FakeTv : AdbShell {
        var now = 1_765_230_000_000L
        val disabled = mutableSetOf(CastRitual.LAUNCHERX, CastRitual.SETUPWRAITH)
        var rescue = 1
        var crashes = 0
        var front = "com.vesper.tv/.HomeAlias"
        var receiverPid: Int? = 4321
        /** The signer comes this long after setupwraith is turned on; null: never. */
        var signerAfterMs: Long? = 7_000
        val log = mutableListOf<Pair<Long, String>>()
        val commands = mutableListOf<String>()
        /** Moments setupwraith was on with launcherx off. */
        var unsafe = 0
        /** Commands Android answers with an error. */
        var refuses: (String) -> Boolean = { false }
        /** Packages pm cannot turn off. */
        val stubborn = mutableSetOf<String>()
        /** The connection fails from this command on (1-based). */
        var dropAt: Int? = null
        var onCommand: (FakeTv, String) -> Unit = { _, _ -> }

        override fun run(command: String): ShellResult {
            commands += command
            dropAt?.let { if (commands.size >= it) throw IOException("closed") }
            onCommand(this, command)
            val answer = answer(command)
            if (CastRitual.SETUPWRAITH !in disabled && CastRitual.LAUNCHERX in disabled) unsafe++
            return answer
        }

        override fun close() = Unit

        private fun answer(command: String): ShellResult {
            val pkg = command.substringAfterLast(' ')
            return when {
                command == "pm list packages -d" -> ok(disabled.sorted().joinToString("") { "package:$it\n" })
                command.startsWith("pm enable --user 0 ") -> if (refuses(command)) ShellResult(1, "Error: refused\n") else {
                    disabled -= pkg
                    if (pkg == CastRitual.SETUPWRAITH) signerAfterMs?.let {
                        log += (now + it) to "I cast_shell: Created singleton instance of ClientAuthSigner"
                    }
                    ok("Package $pkg new state: enabled\n")
                }
                command.startsWith("pm disable-user --user 0 ") -> when {
                    refuses(command) -> ShellResult(1, "Error: refused\n")
                    pkg in stubborn -> ok("Package $pkg new state: enabled\n")
                    else -> {
                        disabled += pkg
                        ok("Package $pkg new state: disabled-user\n")
                    }
                }
                command == "getprop sys.rescue_boot_count" -> ok("$rescue\n")
                command.startsWith("dumpsys dropbox ") -> ok("$crashes\n")
                command.startsWith("logcat -d -v epoch -T ") -> logcat(command)
                command.startsWith("pidof -s ") -> ok(receiverPid?.let { "$it\n" } ?: "")
                command.startsWith("dumpsys activity activities") ->
                    ok("  topResumedActivity=ActivityRecord{1a2b3c u0 $front t7}\n")
                command.startsWith("am start ") -> {
                    front = "com.vesper.tv/.HomeAlias"
                    ok("Starting: Intent { act=android.intent.action.MAIN }\nStatus: ok\n")
                }
                command.startsWith("cmd package set-home-activity") -> ok("Success\n")
                else -> throw AssertionError("unexpected command: $command")
            }
        }

        private fun logcat(command: String): ShellResult {
            val since = Regex("""-T (\d+)\.(\d{3})""").find(command)!!.groupValues.let { it[1].toLong() * 1000 + it[2].toLong() }
            return ok(log.filter { (at, _) -> at in since..now }.sortedBy { it.first }.joinToString("") { (at, text) ->
                String.format(Locale.ROOT, "%d.%03d  1234  1250 %s\n", at / 1000, at % 1000, text)
            })
        }

        private fun ok(text: String) = ShellResult(0, text)

        fun indexOf(prefix: String) = commands.indexOfFirst { it.startsWith(prefix) }
        fun writes() = commands.filter { it.startsWith("pm enable") || it.startsWith("pm disable") }
    }

    private class Journal {
        val entries = mutableListOf<Pair<Int, Set<String>>>()
    }

    private fun ritual(tv: FakeTv, journal: Journal = Journal(), waitMs: Long = CastRitual.SIGNER_WAIT_MS) =
        CastRitual(tv, clock = { tv.now }, sleep = { tv.now += it },
            journal = { journal.entries += tv.commands.size to it }, signerWaitMs = waitMs)

    @Test
    fun theRitualTurnsTheLauncherOnFirstAndSetupwraithOffFirst() {
        val tv = FakeTv()
        val journal = Journal()
        val outcome = ritual(tv, journal).run()
        assertEquals(Result.FIXED, outcome.result)
        assertEquals(4321, outcome.pid)
        assertEquals(listOf("pm enable --user 0 $launcherx", "pm enable --user 0 $setupwraith",
            "pm disable-user --user 0 $setupwraith", "pm disable-user --user 0 $launcherx"), tv.writes())
        assertEquals(0, tv.unsafe)
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
        assertTrue(tv.indexOf("cmd package set-home-activity --user 0 com.vesper.tv/.HomeAlias") > tv.indexOf("pm disable-user --user 0 $launcherx"))
        // The signer 7 s after setupwraith, seen at the poll after it
        assertTrue(outcome.seconds in 7..9)
    }

    @Test
    fun theJournalHoldsEachChangeBeforeItIsMade() {
        val tv = FakeTv()
        val journal = Journal()
        ritual(tv, journal).run()
        val launcherOn = tv.indexOf("pm enable --user 0 $launcherx")
        val setupOn = tv.indexOf("pm enable --user 0 $setupwraith")
        // Written while the commands before the change were all that had run
        assertTrue(journal.entries.any { (at, on) -> at == launcherOn && on == setOf(launcherx) })
        assertTrue(journal.entries.any { (at, on) -> at == setupOn && on == setOf(launcherx, setupwraith) })
        assertEquals(emptySet<String>(), journal.entries.last().second)
    }

    @Test
    fun theReceiversRetriesAreCounted() {
        val tv = FakeTv()
        tv.signerAfterMs = 21_000
        tv.onCommand = { t, c ->
            if (c == "pm enable --user 0 ${CastRitual.SETUPWRAITH}") t.log += (t.now + 3_000) to "W cast_shell: Retry loading factory credentials"
        }
        val outcome = ritual(tv).run()
        assertEquals(Result.FIXED, outcome.result)
        assertEquals(1, outcome.retries)
        assertTrue(outcome.seconds in 21..23)
    }

    @Test
    fun noSignerInTheWaitPutsBothBack() {
        val tv = FakeTv()
        tv.signerAfterMs = null
        val outcome = ritual(tv).run()
        assertEquals(Result.NO_SIGNER, outcome.result)
        assertTrue(outcome.seconds >= 45)
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
        assertEquals(0, tv.unsafe)
        assertTrue(tv.indexOf("cmd package set-home-activity") >= 0)
    }

    @Test
    fun aQuietReceiverHadItsCredentials() {
        val quiet = ritual(FakeTv().apply { signerAfterMs = null }).run()
        assertEquals(Result.NO_SIGNER, quiet.result)
        assertTrue(quiet.hadThem)
        // A receiver that retries in the wait lacks them, signer or not
        val retrying = FakeTv().apply {
            signerAfterMs = null
            onCommand = { t, c ->
                if (c == "pm enable --user 0 ${CastRitual.SETUPWRAITH}") t.log += (t.now + 3_000) to "W cast_shell: Retry loading factory credentials"
            }
        }
        val retried = ritual(retrying).run()
        assertEquals(Result.NO_SIGNER, retried.result)
        assertFalse(retried.hadThem)
        // So does one that turns a phone down
        val refusing = FakeTv().apply {
            signerAfterMs = null
            onCommand = { t, c ->
                if (c == "pm enable --user 0 ${CastRitual.SETUPWRAITH}") t.log += (t.now + 3_000) to "E cast_shell: No private key, hence empty signature"
            }
        }
        val refused = ritual(refusing).run()
        assertTrue(refused.refused)
        assertFalse(refused.hadThem)
        // The signer seen is no NO_SIGNER at all
        assertFalse(ritual(FakeTv()).run().hadThem)
    }

    @Test
    fun aSignerAfterTheWaitIsNotWaitedFor() {
        val tv = FakeTv()
        tv.signerAfterMs = 60_000
        val outcome = ritual(tv).run()
        assertEquals(Result.NO_SIGNER, outcome.result)
        assertTrue(outcome.seconds < 50)
    }

    @Test
    fun nothingIsTouchedUnlessBothAreOff() {
        val launcherOn = FakeTv().apply { disabled -= CastRitual.LAUNCHERX }
        assertEquals(Result.NOT_EXPECTED, ritual(launcherOn).run().result)
        assertTrue(launcherOn.writes().isEmpty())
        // setupwraith on without the launcher (HomeCheck's SETUP_BACK) is the computer's to undo, not the keeper's
        val setupOn = FakeTv().apply { disabled -= CastRitual.SETUPWRAITH }
        assertEquals(Result.NOT_EXPECTED, ritual(setupOn).run().result)
        assertTrue(setupOn.writes().isEmpty())
    }

    @Test
    fun aNormalBootsRescueCountGoesAheadButTwoDoNot() {
        assertEquals(Result.FIXED, ritual(FakeTv().apply { rescue = 1 }).run().result)
        assertEquals(Result.FIXED, ritual(FakeTv().apply { rescue = 0 }).run().result)
        val restarted = FakeTv().apply { rescue = 2 }
        assertEquals(Result.RECENT_RESTART, ritual(restarted).run().result)
        assertTrue(restarted.writes().isEmpty())
    }

    @Test
    fun rescuePartyMovingMeanwhilePutsBothBackAtOnce() {
        val tv = FakeTv()
        tv.signerAfterMs = null
        var enabledAt = 0L
        tv.onCommand = { t, c ->
            if (c == "pm enable --user 0 ${CastRitual.SETUPWRAITH}") enabledAt = t.now
            if (c.startsWith("logcat") && enabledAt > 0 && t.now >= enabledAt + 4_000) t.rescue = 2
        }
        val outcome = ritual(tv).run()
        assertEquals(Result.RESCUE, outcome.result)
        assertTrue("put back long before the wait's end", outcome.seconds < 15)
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
        assertEquals(0, tv.unsafe)
    }

    @Test
    fun aSystemCrashMeanwhilePutsBothBackToo() {
        val tv = FakeTv()
        tv.signerAfterMs = null
        tv.onCommand = { t, c -> if (c == "pm enable --user 0 ${CastRitual.SETUPWRAITH}") t.crashes = 1 }
        val outcome = ritual(tv).run()
        assertEquals(Result.RESCUE, outcome.result)
        // Read right after the change: no wait at all
        assertEquals(-1, tv.indexOf("logcat"))
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
    }

    @Test
    fun aLauncherAndroidWillNotTurnOnLeavesSetupwraithAlone() {
        val tv = FakeTv()
        tv.refuses = { it == "pm enable --user 0 ${CastRitual.LAUNCHERX}" }
        val outcome = ritual(tv).run()
        assertEquals(Result.ENABLE_FAILED, outcome.result)
        assertFalse(tv.commands.any { it == "pm enable --user 0 $setupwraith" })
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
    }

    @Test
    fun aSetupwraithThatWillNotTurnOnTakesTheLauncherOffAgain() {
        val tv = FakeTv()
        tv.refuses = { it == "pm enable --user 0 ${CastRitual.SETUPWRAITH}" }
        val outcome = ritual(tv).run()
        assertEquals(Result.ENABLE_FAILED, outcome.result)
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
        assertEquals(0, tv.unsafe)
    }

    @Test
    fun aSetupwraithThatWillNotTurnOffKeepsTheLauncherOn() {
        val tv = FakeTv()
        tv.stubborn += CastRitual.SETUPWRAITH
        val outcome = ritual(tv).run()
        assertEquals(Result.KEPT_GOOGLE_TV, outcome.result)
        assertEquals(setOf(launcherx, setupwraith), outcome.left)
        // Tried twice, and the launcher never touched: Google TV's Home keeps RecoveryActivity away
        assertEquals(2, tv.commands.count { it == "pm disable-user --user 0 $setupwraith" })
        assertFalse(tv.commands.any { it == "pm disable-user --user 0 $launcherx" })
        assertFalse(launcherx in tv.disabled)
        assertEquals(0, tv.unsafe)
    }

    @Test
    fun aLauncherThatWillNotTurnOffIsSaid() {
        val tv = FakeTv()
        tv.stubborn += CastRitual.LAUNCHERX
        val outcome = ritual(tv).run()
        assertEquals(Result.KEPT_GOOGLE_TV, outcome.result)
        assertEquals(setOf(launcherx), outcome.left)
        assertTrue(setupwraith in tv.disabled)
        assertEquals(0, tv.unsafe)
    }

    @Test
    fun googleTvInFrontMeanwhileGivesWayToVesperBeforeTheLauncherGoes() {
        val tv = FakeTv()
        tv.onCommand = { t, c -> if (c.startsWith("logcat")) t.front = "${CastRitual.LAUNCHERX}/.home.HomeActivity" }
        assertEquals(Result.FIXED, ritual(tv).run().result)
        val back = tv.indexOf("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.vesper.tv/.HomeAlias")
        assertTrue(back >= 0)
        assertTrue(back < tv.indexOf("pm disable-user --user 0 $launcherx"))
        assertTrue(back > tv.indexOf("pm disable-user --user 0 $setupwraith"))
    }

    @Test
    fun vesperInFrontIsLeftThere() {
        val tv = FakeTv()
        assertEquals(Result.FIXED, ritual(tv).run().result)
        assertEquals(-1, tv.indexOf("am start"))
    }

    @Test
    fun aConnectionLostBeforeAnyChangeChangesNothing() {
        val tv = FakeTv()
        tv.dropAt = 1
        assertEquals(Result.CONNECTION, ritual(tv).run().result)
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
    }

    @Test
    fun aConnectionLostWithBothOnIsPutBackByTheRecovery() {
        val tv = FakeTv()
        val journal = Journal()
        tv.onCommand = { t, c -> if (c.startsWith("logcat")) t.dropAt = t.commands.size }
        val outcome = ritual(tv, journal).run()
        assertEquals(Result.LOST, outcome.result)
        assertEquals(setOf(launcherx, setupwraith), outcome.left)
        assertEquals(setOf(launcherx, setupwraith), journal.entries.last().second)
        // Google TV's Home meanwhile: on, both, so never RecoveryActivity
        assertTrue(tv.disabled.isEmpty())
        assertEquals(0, tv.unsafe)

        // The next connection: setupwraith off first, then the launcher
        tv.dropAt = null
        tv.onCommand = { _, _ -> }
        tv.commands.clear()
        val recovered = ritual(tv, journal).recover(journal.entries.last().second)
        assertEquals(Result.RECOVERED, recovered.result)
        assertEquals(listOf("pm disable-user --user 0 $setupwraith", "pm disable-user --user 0 $launcherx"), tv.writes())
        assertEquals(setOf(launcherx, setupwraith), tv.disabled)
        assertEquals(emptySet<String>(), journal.entries.last().second)
        assertEquals(0, tv.unsafe)
    }

    @Test
    fun theRecoveryNeverTakesTheLauncherFromASetupwraithItDidNotTurnOn() {
        // Cut short between the two: only the launcher is the ritual's, but setupwraith is on (an update turned it on)
        val tv = FakeTv()
        tv.disabled.clear()
        val outcome = ritual(tv).recover(setOf(launcherx))
        assertEquals(Result.KEPT_GOOGLE_TV, outcome.result)
        assertTrue(tv.writes().isEmpty())
    }

    @Test
    fun aRecoveryWithNothingLeftOnClearsTheJournal() {
        val tv = FakeTv()
        val journal = Journal()
        val outcome = ritual(tv, journal).recover(setOf(launcherx, setupwraith))
        assertEquals(Result.RECOVERED, outcome.result)
        assertTrue(tv.writes().isEmpty())
        assertNotNull(journal.entries.lastOrNull())
        assertEquals(emptySet<String>(), journal.entries.last().second)
    }

    @Test
    fun aConnectionLostOnTheWayBackLeavesWhatIsStillOn() {
        val tv = FakeTv()
        // Lost as the launcher was to go off: setupwraith off already, the launcher still on
        tv.onCommand = { _, c -> if (c == "pm disable-user --user 0 ${CastRitual.LAUNCHERX}") throw IOException("closed") }
        val outcome = ritual(tv).run()
        assertEquals(Result.LOST, outcome.result)
        assertEquals(setOf(launcherx), outcome.left)
        assertEquals(setOf(setupwraith), tv.disabled)
        assertEquals(0, tv.unsafe)
    }
}
