package com.vesper.tv

import com.vesper.tv.apps.CastRitual
import com.vesper.tv.apps.CastWatch
import com.vesper.tv.apps.CastWatch.Event
import com.vesper.tv.apps.CastWatch.Known
import com.vesper.tv.apps.CastWatch.Link
import com.vesper.tv.apps.CastWatch.Pairing
import com.vesper.tv.apps.CastWatch.Phase
import com.vesper.tv.apps.CastWatch.Reason
import com.vesper.tv.apps.CastWatch.Record
import com.vesper.tv.apps.SelfAdb
import com.vesper.tv.apps.SelfAdb.Failure
import dadb.AdbAuthException
import dadb.AdbConnectException
import dadb.AdbConnectionClosedException
import dadb.AdbTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException

/** What Cast's keeper reads and decides (docs/launcher.md: Cast), on the computer. Pids and times are made up. */
class CastWatchTest {

    // ----- the receiver's lines ------------------------------------------------------------------------------

    private val log = """
        1765230001.250  2210  2290 W cast_shell: Retry loading factory credentials
        --------- beginning of main
        1765230005.500  2210  2290 E cast_shell: No private key, hence empty signature
        1765230009.001  2210  2291 I cast_shell: Created singleton instance of ClientAuthSigner
        1765230010.700  2210  2291 E cast_shell: ClientAuthSigner: signing failed
        not a line of the log at all
    """.trimIndent()

    @Test
    fun theReceiversLinesAreReadInOrder() {
        val lines = CastWatch.parse(log)
        assertEquals(listOf(Event.RETRY, Event.FAILURE, Event.SIGNER), lines.map { it.event })
        assertEquals(listOf(1765230001250L, 1765230005500L, 1765230009001L), lines.map { it.atMs })
        // Out of order in, in order out
        assertEquals(listOf(Event.RETRY, Event.SIGNER), CastWatch.parse(log.lines().let { listOf(it[3], it[0]) }.joinToString("\n")).map { it.event })
        assertTrue(CastWatch.parse("").isEmpty())
    }

    @Test
    fun theLogIsAskedSinceAnEpochTimeNeverACount() {
        assertEquals("1765230000.050", CastWatch.since(1765230000050L))
        val command = CastWatch.logCommand(1765230000050L)
        assertTrue(command.startsWith("logcat -d -v epoch -T 1765230000.050 -e '"))
        assertTrue(command.contains("No private key|Retry loading factory credentials|ClientAuthSigner"))
        assertTrue(command.endsWith("| tail -n 40"))
        assertEquals("pidof -s com.google.android.apps.mediashell", CastWatch.pidCommand())
        assertEquals(2210, CastWatch.pid("2210\n"))
        assertNull(CastWatch.pid(""))
        assertNull(CastWatch.pid("pidof: no such process"))
    }

    // ----- the watch's decision ------------------------------------------------------------------------------

    private fun line(at: Long, event: Event) = CastWatch.Line(at, event)

    @Test
    fun theLastLineDecides() {
        val signedLast = CastWatch.decide(listOf(line(1, Event.FAILURE), line(2, Event.SIGNER)), 2210, 2210, Known.MISSING)
        assertEquals(Known.READY, signedLast.known)
        assertFalse(signedLast.fix)
        val failedLast = CastWatch.decide(listOf(line(1, Event.SIGNER), line(2, Event.FAILURE)), 2210, 2210, Known.READY)
        assertEquals(Known.MISSING, failedLast.known)
        assertTrue(failedLast.fix)
        assertTrue(CastWatch.decide(listOf(line(3, Event.RETRY)), 2210, 2210, Known.READY).fix)
    }

    @Test
    fun aReceiverThatRestartedLostItsCredentials() {
        val verdict = CastWatch.decide(emptyList(), 3301, 2210, Known.READY)
        assertTrue(verdict.fix)
        assertEquals(Known.MISSING, verdict.known)
        assertEquals("receiver restarted", verdict.why)
    }

    @Test
    fun noNewsIsLeftAlone() {
        assertFalse(CastWatch.decide(emptyList(), 2210, 2210, Known.READY).fix)
        // The first look of a boot whose receiver nobody knew: its process noted, nothing done
        assertFalse(CastWatch.decide(emptyList(), 2210, null, Known.UNKNOWN).fix)
        // No receiver running: nothing to give the credentials to
        assertFalse(CastWatch.decide(emptyList(), null, 2210, Known.MISSING).fix)
        // Known to lack them (the boot's ritual failed): it still needs the ritual
        assertTrue(CastWatch.decide(emptyList(), 2210, 2210, Known.MISSING).fix)
    }

    @Test
    fun automaticRitualsKeepTheirDistance() {
        val minute = 60_000L
        assertTrue(CastWatch.mayRun(10 * minute, emptyList(), 0))
        assertFalse(CastWatch.mayRun(10 * minute, listOf(7 * minute), 0))
        assertTrue(CastWatch.mayRun(12 * minute, listOf(7 * minute), 0))
        // After failures: 10 minutes, then 30
        assertFalse(CastWatch.mayRun(15 * minute, listOf(7 * minute), 1))
        assertTrue(CastWatch.mayRun(17 * minute, listOf(7 * minute), 1))
        assertFalse(CastWatch.mayRun(30 * minute, listOf(7 * minute), 2))
        assertTrue(CastWatch.mayRun(37 * minute, listOf(7 * minute), 2))
        // Three failures in a boot: the household's turn
        assertFalse(CastWatch.mayRun(500 * minute, listOf(7 * minute), 3))
        // Four in an hour at most
        assertFalse(CastWatch.mayRun(40 * minute, listOf(5, 15, 25, 35).map { it * minute }, 0))
        assertTrue(CastWatch.mayRun(70 * minute, listOf(5, 15, 25, 35).map { it * minute }, 0))
    }

    // ----- the record ----------------------------------------------------------------------------------------

    @Test
    fun theRecordComesBackAsItWasKept() {
        val record = Record(allowed = true, boot = 12, known = Known.READY, pid = 2210, mark = 1765230009001L,
            pending = setOf(CastRitual.SETUPWRAITH, CastRitual.LAUNCHERX), attempts = listOf(61_000L, 400_000L), failures = 1,
            failure = Reason.NO_SIGNER, fixedAt = 1765230010000L,
            last = CastWatch.Run(1765230010000L, "boot", "fixed", 9, 1), counts = mapOf("fixed" to 2, "runs_boot" to 3))
        assertEquals(record, Record.parse(record.json()))
        assertEquals(Record(), Record.parse(Record().json()))
        val text = record.json()
        assertFalse("never an address", text.contains("127.0.0.1"))
    }

    @Test
    fun aNewBootKeepsWhatIsLeftOnAndTheConnectionsReasons() {
        val record = Record(allowed = true, boot = 12, known = Known.READY, pid = 2210, pending = setOf(CastRitual.LAUNCHERX),
            attempts = listOf(61_000L), failures = 2, failure = Reason.NO_SIGNER)
        val next = record.newBoot(13, Known.MISSING, mark = 1765300000000L)
        assertEquals(13, next.boot)
        assertEquals(Known.MISSING, next.known)
        assertNull(next.pid)
        assertEquals(setOf(CastRitual.LAUNCHERX), next.pending)
        assertTrue(next.attempts.isEmpty())
        assertEquals(0, next.failures)
        assertNull(next.failure)
        assertEquals(Reason.REFUSED, record.copy(failure = Reason.REFUSED).newBoot(13, Known.UNKNOWN, 0).failure)
        assertEquals(1, Record().counted("fixed").counted("looks").counts["fixed"])
    }

    // ----- what Ajustes says ---------------------------------------------------------------------------------

    private val ready = Record(allowed = true, boot = 12, known = Known.READY)

    @Test
    fun ajustesSaysWhatTheKeeperKnows() {
        fun view(record: Record = ready, home: Boolean = true, alone: Boolean = true, running: Boolean = false,
                 asking: Boolean = false) = CastWatch.view(home, alone, record, 12, running, asking)
        assertEquals(Phase.HIDDEN, view(home = false).phase)
        assertEquals(Phase.GOOGLE_TV, view(alone = false).phase)
        assertEquals(Phase.READY, view().phase)
        assertEquals(Phase.FIXING, view(running = true).phase)
        // The ritual's packages on meanwhile do not make it Google TV's
        assertEquals(Phase.FIXING, view(alone = false, running = true).phase)
        // A ritual that could not put Google TV back says so, until the next look does
        assertEquals(Reason.KEPT_GOOGLE_TV, view(ready.copy(pending = setOf(CastRitual.LAUNCHERX)), alone = false).reason)
        assertEquals(Phase.ASKING, view(running = true, asking = true).phase)
        assertEquals(Phase.NEEDS_PERMISSION, view(Record(boot = 12)).phase)
        assertEquals(Reason.NO_ANSWER, view(Record(boot = 12, failure = Reason.NO_ANSWER)).reason)
        assertEquals(Phase.FAILED, view(Record(boot = 12, failure = Reason.REFUSED)).phase)
        assertEquals(Phase.FAILED, view(ready.copy(failure = Reason.DEBUGGING_OFF)).phase)
        // The boot's ritual due: fixing; failed: why
        assertEquals(Phase.FIXING, view(ready.copy(known = Known.MISSING)).phase)
        assertEquals(Reason.NO_SIGNER, view(ready.copy(known = Known.MISSING, failure = Reason.NO_SIGNER, failures = 1)).reason)
        val tries = view(ready.copy(known = Known.MISSING, failure = Reason.NO_SIGNER, failures = 3))
        assertEquals(Reason.TRIES, tries.reason)
        assertEquals(3, tries.tries)
        assertEquals(Reason.RESCUE, view(ready.copy(failure = Reason.RESCUE, failures = 3)).reason)
        // A ritual's failure of another boot is past; a refusal is not
        assertEquals(Phase.READY, view(ready.copy(boot = 11, failure = Reason.NO_SIGNER)).phase)
        assertEquals(Phase.FAILED, view(Record(boot = 11, failure = Reason.REFUSED)).phase)
    }

    @Test
    fun everyRitualResultHasItsReason() {
        assertNull(CastWatch.reasonOf(CastRitual.Result.FIXED))
        assertNull(CastWatch.reasonOf(CastRitual.Result.RECOVERED))
        assertEquals(Reason.KEPT_GOOGLE_TV, CastWatch.reasonOf(CastRitual.Result.KEPT_GOOGLE_TV))
        assertEquals(Reason.CONNECTION, CastWatch.reasonOf(CastRitual.Result.LOST))
        assertEquals(Reason.RESCUE, CastWatch.reasonOf(CastRitual.Result.RESCUE))
        for (failure in Failure.entries) CastWatch.reasonOf(failure)
        assertEquals(Reason.DEBUGGING_OFF, CastWatch.reasonOf(Failure.DEBUGGING_OFF))
    }

    // ----- the wireless way in -------------------------------------------------------------------------------

    @Test
    fun theWayInIsKeptWithTheRecord() {
        val record = Record(allowed = true, boot = 12, via = "tls", legacyDue = true, legacyTries = 2, pairedAt = 1765230000000L)
        assertEquals(record, Record.parse(record.json()))
        // A record kept before the wireless way in reads as one with none of it
        assertEquals(Record(allowed = true), Record.parse("""{"allowed":true}"""))
    }

    @Test
    fun aNewBootHasItsLegacyPortToBringBack() {
        val record = Record(allowed = true, boot = 12, via = "tls", legacyDue = false, legacyTries = 3, pairedAt = 99L,
            failure = Reason.NOT_PAIRED)
        val next = record.newBoot(13, Known.MISSING, mark = 0L)
        assertTrue(next.legacyDue)
        assertEquals(0, next.legacyTries)
        assertEquals(99L, next.pairedAt)
        // Not paired holds across a boot, as the connection's reasons do
        assertEquals(Reason.NOT_PAIRED, next.failure)
    }

    @Test
    fun ajustesSaysHowVesperReachesTheTv() {
        val paired = Record(allowed = true, boot = 12, known = Known.READY)
        assertEquals(Link.PAIRED, CastWatch.link(paired, mayWrite = true, pairing = Pairing.IDLE))
        assertEquals(Link.PAIRING, CastWatch.link(paired, true, Pairing.WAITING))
        assertEquals(Link.PAIRING, CastWatch.link(Record(), true, Pairing.PAIRING))
        assertEquals(Link.NOT_PAIRED, CastWatch.link(Record(), true, Pairing.IDLE))
        assertEquals(Link.NOT_PAIRED, CastWatch.link(paired.copy(failure = Reason.NOT_PAIRED), true, Pairing.IDLE))
        // A pairing that failed leaves a key the TV already trusts trusted (the note says how it failed)
        assertEquals(Link.PAIRED, CastWatch.link(paired, true, Pairing.FAILED))
        // Trusted, but without the computer's grant a reboot could leave Vesper out
        assertEquals(Link.NO_PERMISSION, CastWatch.link(paired, mayWrite = false, pairing = Pairing.IDLE))
        assertEquals(Link.WIRELESS_OFF, CastWatch.link(paired.copy(failure = Reason.WIRELESS_OFF), true, Pairing.IDLE))
        assertEquals(Link.NO_NETWORK, CastWatch.link(paired.copy(failure = Reason.NO_NETWORK), true, Pairing.IDLE))
        assertEquals(Link.NOT_FOUND, CastWatch.link(paired.copy(failure = Reason.NOT_FOUND), true, Pairing.IDLE))
        // A ritual's trouble is Cast's line, not this one
        assertEquals(Link.PAIRED, CastWatch.link(paired.copy(failure = Reason.NO_SIGNER), true, Pairing.IDLE))
        // Cast's line: a key wireless debugging refused needs the pairing
        val view = CastWatch.view(true, true, paired.copy(failure = Reason.NOT_PAIRED), 12, running = false, asking = false)
        assertEquals(Phase.NEEDS_PERMISSION, view.phase)
        assertEquals(Reason.NOT_PAIRED, view.reason)
    }

    @Test
    fun theWirelessWaysReasonsHoldUntilAConnectionGetsThrough() {
        for (reason in listOf(Reason.NOT_PAIRED, Reason.WIRELESS_OFF, Reason.NO_PERMISSION, Reason.NO_NETWORK, Reason.NOT_FOUND)) {
            assertTrue(reason.name, reason.lasting)
        }
        assertFalse(Reason.WRONG_CODE.lasting)
        assertFalse(Reason.NO_SIGNER.lasting)
        assertEquals(Reason.NOT_PAIRED, CastWatch.reasonOf(Failure.NOT_PAIRED))
        assertEquals(Reason.WRONG_CODE, CastWatch.reasonOf(Failure.WRONG_CODE))
        assertEquals(Reason.NO_PERMISSION, CastWatch.reasonOf(Failure.NO_PERMISSION))
    }

    // ----- the connection ------------------------------------------------------------------------------------

    @Test
    fun dadbsFailuresAreToldApart() {
        // Nothing on 5555: dadb wraps the socket's refusal
        assertEquals(Failure.DEBUGGING_OFF, SelfAdb.classify(AdbConnectException("Failed to connect to 127.0.0.1:5555",
            ConnectException("Connection refused"))))
        // The TV asked and nobody answered: the handshake's read timed out
        assertEquals(Failure.NO_ANSWER, SelfAdb.classify(AdbConnectException("Connection handshake failed",
            SocketTimeoutException("Read timed out"))))
        assertEquals(Failure.NO_ANSWER, SelfAdb.classify(AdbTimeoutException("read timed out")))
        assertEquals(Failure.REFUSED, SelfAdb.classify(AdbAuthException("Device rejected authentication (unauthorized)")))
        assertEquals(Failure.CLOSED, SelfAdb.classify(AdbConnectException("Connection handshake failed", EOFException())))
        assertEquals(Failure.CLOSED, SelfAdb.classify(AdbConnectionClosedException("closed")))
        assertEquals(Failure.ERROR, SelfAdb.classify(IllegalStateException("odd")))
        assertEquals(Failure.REFUSED, SelfAdb.classify(SelfAdb.NotConnected(Failure.REFUSED)))
    }
}
