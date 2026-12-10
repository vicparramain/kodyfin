package com.vesper.tv

import com.vesper.tv.ui.InicioWait
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** How Inicio waits for Jellyfin at Vesper's start and after it (ui/InicioWait.kt), on the test's own clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class InicioWaitTest {
    @Test
    fun failuresWithinTheGraceAskAgainMoreSlowlyAndTellNothing() = runTest {
        val tries = mutableListOf<Long>()
        val aways = mutableListOf<Long>()
        var heardAt = -1L
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size < 4) null else "rows"
        }, wakes = Channel(Channel.CONFLATED), graceMs = InicioWait.GRACE_MS, away = { aways += currentTime }, heard = {
            assertEquals("rows", it)
            heardAt = currentTime
        })
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L), tries)
        assertEquals(emptyList<Long>(), aways)
        assertEquals(14_000L, heardAt)
    }

    @Test
    fun theWaitsStopGrowingAtTheLongest() = runTest {
        val tries = mutableListOf<Long>()
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size < 7) null else "rows"
        }, wakes = Channel(Channel.CONFLATED), graceMs = InicioWait.GRACE_MS, away = {}, heard = {})
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), tries.zipWithNext { a, b -> b - a })
    }

    @Test
    fun pastTheGraceAFailureBringsTheAppsWhileTheNextTryIsUnderWay() = runTest {
        val aways = mutableListOf<Long>()
        var tries = 0
        var heardAt = -1L
        InicioWait.untilHeard(attempt = {
            tries++
            when (tries) {
                1 -> null
                2 -> {
                    delay(45_000)
                    null
                }
                else -> "rows"
            }
        }, wakes = Channel(Channel.CONFLATED), graceMs = InicioWait.GRACE_MS, away = { aways += currentTime }, heard = {
            heardAt = currentTime
        })
        // At the grace's end, the second try still waiting; again as that try fails
        assertEquals(listOf(30_000L, 47_000L), aways)
        // Jellyfin's rows still come, after the next wait
        assertEquals(51_000L, heardAt)
    }

    @Test
    fun aSlowFirstTryWithNoneFailedHasLongerBeforeTheApps() = runTest {
        val aways = mutableListOf<Long>()
        var tries = 0
        var heardAt = -1L
        InicioWait.untilHeard(attempt = {
            tries++
            if (tries == 1) {
                delay(100_000)
                null
            } else {
                "rows"
            }
        }, wakes = Channel(Channel.CONFLATED), graceMs = InicioWait.GRACE_MS, away = { aways += currentTime }, heard = {
            heardAt = currentTime
        })
        assertEquals(listOf(InicioWait.GRACE_MS + InicioWait.SLOW_MS, 100_000L), aways)
        assertEquals(102_000L, heardAt)
    }

    @Test
    fun aSlowFirstTryThatAnswersNeverShowsTheApps() = runTest {
        val aways = mutableListOf<Long>()
        InicioWait.untilHeard(attempt = {
            delay(50_000)
            "rows"
        }, wakes = Channel(Channel.CONFLATED), graceMs = InicioWait.GRACE_MS, away = { aways += currentTime }, heard = {})
        assertEquals(emptyList<Long>(), aways)
    }

    @Test
    fun aNetworkThatComesAsksAgainAtOnceAndTheWaitsStartOver() = runTest {
        val wakes = Channel<Unit>(Channel.CONFLATED)
        val tries = mutableListOf<Long>()
        launch {
            delay(5_000)
            wakes.send(Unit)
        }
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size < 5) null else "rows"
        }, wakes = wakes, graceMs = InicioWait.GRACE_MS, away = {}, heard = {})
        assertEquals(listOf(0L, 2_000L, 5_000L, 7_000L, 11_000L), tries)
    }

    @Test
    fun aNetworkThatComesDuringATryAsksAgainRightAfterIt() = runTest {
        val wakes = Channel<Unit>(Channel.CONFLATED)
        val tries = mutableListOf<Long>()
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size == 1) {
                delay(1_000)
                wakes.send(Unit)
                delay(1_000)
                null
            } else {
                "rows"
            }
        }, wakes = wakes, graceMs = InicioWait.GRACE_MS, away = {}, heard = {})
        // Without the network's coming the second try would have waited until 4 s
        assertEquals(listOf(0L, 2_000L), tries)
    }

    @Test
    fun aNetworkAlreadyThereBeforeTheTryDoesNotHurryTheNext() = runTest {
        val wakes = Channel<Unit>(Channel.CONFLATED)
        wakes.send(Unit)
        val tries = mutableListOf<Long>()
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size < 2) null else "rows"
        }, wakes = wakes, graceMs = InicioWait.GRACE_MS, away = {}, heard = {})
        assertEquals(listOf(0L, 2_000L), tries)
    }

    @Test
    fun withNoGraceLeftTheAppsComeAtOnceAndAfterEachFailure() = runTest {
        val aways = mutableListOf<Long>()
        val tries = mutableListOf<Long>()
        InicioWait.untilHeard(attempt = {
            tries += currentTime
            if (tries.size < 3) null else "rows"
        }, wakes = Channel(Channel.CONFLATED), graceMs = 0L, away = { aways += currentTime }, heard = {})
        assertEquals(listOf(0L, 2_000L, 6_000L), tries)
        assertEquals(listOf(0L, 2_000L), aways)
    }

    @Test
    fun theGraceCountsFromVespersStart() {
        assertEquals(InicioWait.GRACE_MS, InicioWait.graceLeft(0L))
        assertEquals(InicioWait.GRACE_MS - 12_000L, InicioWait.graceLeft(12_000L))
        assertEquals(0L, InicioWait.graceLeft(InicioWait.GRACE_MS + 1L))
        assertEquals(InicioWait.GRACE_MS, InicioWait.graceLeft(-5L))
    }
}
