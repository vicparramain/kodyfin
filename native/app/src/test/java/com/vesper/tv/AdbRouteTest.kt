package com.vesper.tv

import com.vesper.tv.apps.AdbRoute
import com.vesper.tv.apps.AdbRoute.Legacy
import com.vesper.tv.apps.AdbRoute.Via
import com.vesper.tv.apps.AdbShell
import com.vesper.tv.apps.SelfAdb.Failure
import com.vesper.tv.apps.SelfAdb.NotConnected
import com.vesper.tv.apps.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * Vesper's way to the TV's adbd over a fake TV (docs/launcher.md: Cast): the legacy port first, else wireless
 * debugging, turned on, found and joined by TLS; the boot's run with the legacy port brought back last. The fake's clock
 * moves only with the route's sleeps.
 */
class AdbRouteTest {

    private class FakeTv : AdbRoute.Ports {
        var now = 0L
        val log = mutableListOf<String>()
        var legacyUp = false
        var legacyFailure: Failure? = null
        var networkAt = 0L
        var wireless = true
        var mayWrite = true
        var writeRefused = false
        var androidTakesItBack = false
        var port: Int? = 41_234
        var tlsFailure: Failure? = null
        var tcpipAnswer = "restarting in TCP mode port: 5555\n"
        var legacyAfterTcpip = true
        /** adbd restarts before its answer is read (the emulator, 9 December 2026). */
        var answerLost = false
        var workDrops = false

        inner class Shell(private val via: String) : AdbShell {
            override fun run(command: String): ShellResult {
                log += "$via: $command"
                if (workDrops) throw IOException("gone")
                return ShellResult(0, "1\n")
            }

            override fun tcpip(port: Int): String {
                log += "$via: tcpip:$port"
                if (answerLost) {
                    legacyUp = legacyAfterTcpip
                    throw IOException("adbd went")
                }
                if (tcpipAnswer.contains("restarting")) legacyUp = legacyAfterTcpip
                return tcpipAnswer
            }

            override fun close() {
                log += "$via: closed"
            }
        }

        override fun legacy(): AdbShell {
            log += "legacy?"
            legacyFailure?.let { throw NotConnected(it) }
            if (!legacyUp) throw NotConnected(Failure.DEBUGGING_OFF)
            return Shell("legacy")
        }

        override fun network() = now >= networkAt
        override fun wirelessOn() = wireless
        override fun mayTurnOn() = mayWrite

        override fun turnOn(): Boolean {
            log += "turn on"
            if (writeRefused) return false
            wireless = !androidTakesItBack
            return true
        }

        override fun find(waitMs: Long): Int? {
            log += "find"
            return port.takeIf { wireless }
        }

        override fun tls(port: Int): AdbShell {
            log += "tls $port"
            tlsFailure?.let { throw NotConnected(it) }
            return Shell("tls")
        }

        override fun legacyListening() = legacyUp
    }

    private fun route(tv: FakeTv) = AdbRoute(tv, clock = { tv.now }, sleep = { tv.now += it })

    private fun failure(block: () -> Unit): Failure {
        try {
            block()
        } catch (e: NotConnected) {
            return e.failure
        }
        fail("it got through")
        throw AssertionError()
    }

    // ----- the way in ------------------------------------------------------------------------------------------------

    @Test
    fun theLegacyPortFirstWhileAdbdListensThere() {
        val tv = FakeTv().apply { legacyUp = true; wireless = false }
        val opened = route(tv).open(legacyOk = true, waits = AdbRoute.WATCH)
        assertEquals(Via.LEGACY, opened.via)
        assertFalse(opened.turnedOn)
        // Wireless debugging left alone: off, and nobody looked for it
        assertEquals(listOf("legacy?"), tv.log)
    }

    @Test
    fun afterARebootWirelessDebuggingByTls() {
        val tv = FakeTv()
        val opened = route(tv).open(legacyOk = true, waits = AdbRoute.BOOT)
        assertEquals(Via.TLS, opened.via)
        assertFalse(opened.turnedOn)
        assertEquals(listOf("legacy?", "find", "tls 41234"), tv.log)
    }

    @Test
    fun wirelessDebuggingOffIsTurnedOnWhenVesperMay() {
        val tv = FakeTv().apply { wireless = false }
        val opened = route(tv).open(legacyOk = true, waits = AdbRoute.BOOT)
        assertEquals(Via.TLS, opened.via)
        assertTrue(opened.turnedOn)
        assertEquals(listOf("legacy?", "turn on", "find", "tls 41234"), tv.log)
        // Android was given its moment to take it back before the port was looked for
        assertEquals(AdbRoute.BOOT.settle, tv.now)
    }

    @Test
    fun androidTakingItBackIsWirelessOff() {
        val tv = FakeTv().apply { wireless = false; androidTakesItBack = true }
        assertEquals(Failure.WIRELESS_OFF, failure { route(tv).open(legacyOk = true, waits = AdbRoute.BOOT) })
        assertFalse("find" in tv.log)
    }

    @Test
    fun withoutTheComputersGrantVesperLeavesItOff() {
        val tv = FakeTv().apply { wireless = false; mayWrite = false }
        assertEquals(Failure.NO_PERMISSION, failure { route(tv).open(legacyOk = true, waits = AdbRoute.BOOT) })
        assertFalse("turn on" in tv.log)
        val refused = FakeTv().apply { wireless = false; writeRefused = true }
        assertEquals(Failure.NO_PERMISSION, failure { route(refused).open(legacyOk = true, waits = AdbRoute.BOOT) })
    }

    @Test
    fun theBootWaitsForItsNetworkTheWatchDoesNot() {
        val late = FakeTv().apply { networkAt = 30_000L }
        assertEquals(Via.TLS, route(late).open(legacyOk = true, waits = AdbRoute.BOOT).via)
        assertTrue(late.now in 30_000L..30_000L + AdbRoute.NETWORK_POLL_MS)
        val never = FakeTv().apply { networkAt = Long.MAX_VALUE }
        assertEquals(Failure.NO_NETWORK, failure { route(never).open(legacyOk = true, waits = AdbRoute.BOOT) })
        assertTrue(never.now >= AdbRoute.BOOT.network)
        val watch = FakeTv().apply { networkAt = 1L }
        assertEquals(Failure.NO_NETWORK, failure { route(watch).open(legacyOk = true, waits = AdbRoute.WATCH) })
        assertEquals(0L, watch.now)
    }

    @Test
    fun aPortFoundNowhereIsNotFound() {
        val tv = FakeTv().apply { port = null }
        assertEquals(Failure.NOT_FOUND, failure { route(tv).open(legacyOk = true, waits = AdbRoute.WATCH) })
        assertFalse(tv.log.any { it.startsWith("tls") })
    }

    @Test
    fun aKeyTheTlsRefusesIsNotPaired() {
        val tv = FakeTv().apply { tlsFailure = Failure.NOT_PAIRED }
        assertEquals(Failure.NOT_PAIRED, failure { route(tv).open(legacyOk = true, waits = AdbRoute.WATCH) })
    }

    @Test
    fun theLegacyPortsRefusalIsTheAnswer() {
        // The same key would fare no better by TLS: the household said no, or did not answer
        for (answer in listOf(Failure.REFUSED, Failure.NO_ANSWER, Failure.CLOSED)) {
            val tv = FakeTv().apply { legacyFailure = answer }
            assertEquals(answer, failure { route(tv).open(legacyOk = true, waits = AdbRoute.WATCH) })
            assertEquals(listOf("legacy?"), tv.log)
        }
    }

    @Test
    fun aKeyNotTrustedSkipsTheLegacyPortWhichWouldAsk() {
        val tv = FakeTv().apply { legacyUp = true }
        val opened = route(tv).open(legacyOk = false, waits = AdbRoute.WATCH)
        assertEquals(Via.TLS, opened.via)
        assertFalse("legacy?" in tv.log)
    }

    // ----- the boot's run --------------------------------------------------------------------------------------------

    @Test
    fun theBootsRunWorksThenBringsTheLegacyPortBackLast() {
        val tv = FakeTv().apply { wireless = false }
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.BOOT) { shell -> shell.run("getprop sys.boot_completed").out }
        assertEquals(Via.TLS, run.via)
        assertNull(run.failure)
        assertTrue(run.turnedOn)
        assertEquals("1\n", run.work)
        assertEquals(Legacy.BACK, run.legacy)
        val tls = tv.log.filter { it.startsWith("tls:") }
        assertEquals(listOf("tls: getprop sys.boot_completed", "tls: tcpip:5555", "tls: closed"), tls)
        assertTrue(tv.legacyUp)
    }

    @Test
    fun withTheLegacyPortThereNothingIsBroughtBack() {
        val tv = FakeTv().apply { legacyUp = true }
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.BOOT) { shell -> shell.run("pidof -s x") }
        assertEquals(Via.LEGACY, run.via)
        assertEquals(Legacy.THERE, run.legacy)
        assertEquals(listOf("legacy?", "legacy: pidof -s x", "legacy: closed"), tv.log)
    }

    @Test
    fun aRunThatNeedNotBringItBackOnlyCloses() {
        val tv = FakeTv()
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.WATCH, restore = false) { shell -> shell.run("x") }
        assertEquals(Legacy.NOT_TRIED, run.legacy)
        assertFalse(tv.log.any { "tcpip" in it })
        assertEquals("tls: closed", tv.log.last())
    }

    @Test
    fun aConnectionLostInTheWorkLeavesTheLegacyPortForLater() {
        val tv = FakeTv().apply { workDrops = true }
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.BOOT) { shell -> shell.run("x") }
        assertEquals(Via.TLS, run.via)
        assertEquals(Failure.CLOSED, run.failure)
        assertEquals(Legacy.NOT_TRIED, run.legacy)
        assertFalse(tv.log.any { "tcpip" in it })
        assertEquals("tls: closed", tv.log.last())
    }

    @Test
    fun aLegacyPortThatStaysSilentIsNotBack() {
        val silent = FakeTv().apply { legacyAfterTcpip = false }
        val run = route(silent).boot(legacyOk = true, waits = AdbRoute.BOOT) { "done" }
        assertEquals(Legacy.NOT_BACK, run.legacy)
        assertTrue(silent.now >= AdbRoute.LEGACY_BACK_MS)
        // adbd answering otherwise: not waited for
        val odd = FakeTv().apply { tcpipAnswer = "error: closed\n" }
        val oddRun = route(odd).boot(legacyOk = true, waits = AdbRoute.BOOT) { "done" }
        assertEquals(Legacy.NOT_BACK, oddRun.legacy)
        assertEquals(0L, odd.now)
    }

    @Test
    fun anAnswerLostAsAdbdRestartsStillBringsThePortBack() {
        val tv = FakeTv().apply { answerLost = true }
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.BOOT) { "done" }
        assertEquals(Legacy.BACK, run.legacy)
        assertEquals("tls: closed", tv.log.last())
    }

    @Test
    fun noWayInIsTheRunsAnswerAndNothingRuns() {
        val tv = FakeTv().apply { wireless = false; mayWrite = false }
        var worked = false
        val run = route(tv).boot(legacyOk = true, waits = AdbRoute.BOOT) { worked = true }
        assertNull(run.via)
        assertEquals(Failure.NO_PERMISSION, run.failure)
        assertEquals(Legacy.NOT_TRIED, run.legacy)
        assertFalse(worked)
    }
}
