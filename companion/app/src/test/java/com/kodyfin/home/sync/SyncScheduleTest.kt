package com.kodyfin.home.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScheduleTest {
    private val schedule = SyncSchedule(quietMs = 3_000, maxWaitMs = 20_000, gapMs = 20_000)

    @Test
    fun nothingWaitsNothingIsDue() {
        assertNull(schedule.due())
    }

    @Test
    fun oneChangeSyncsAfterTheQuietTime() {
        schedule.change(1_000)
        assertEquals(4_000L, schedule.due())
    }

    @Test
    fun anAppsBurstOfRowsIsOneSync() {
        // Netflix rewrites several rows at once: each change moves the sync to 3 s after the last
        listOf(0L, 400L, 900L, 1_700L).forEach { schedule.change(it) }
        assertEquals(4_700L, schedule.due())
        assertFalse(schedule.start(4_700))
        assertNull(schedule.due())
    }

    @Test
    fun changesThatKeepComingAreNotPutOffForEver() {
        for (at in 0L..60_000L step 1_000L) schedule.change(at)
        assertEquals(20_000L, schedule.due()) // the first change's 20 s, however many came after it
    }

    @Test
    fun aSyncInFlightHoldsTheNextUntilItEnds() {
        schedule.change(0)
        schedule.start(3_000)
        schedule.change(4_000) // while it runs
        assertTrue(schedule.running)
        assertNull(schedule.due())
        schedule.finish()
        // Not sooner than 20 s after the last sync began, however quiet it is
        assertEquals(23_000L, schedule.due())
    }

    @Test
    fun anAppRewritingItsRowsCostsASyncEveryGapAtMost() {
        val starts = mutableListOf<Long>()
        var now = 0L
        // A change every 2 s for five minutes
        while (now <= 300_000L) {
            if (now % 2_000L == 0L) schedule.change(now)
            val due = schedule.due()
            if (due != null && due <= now) {
                schedule.start(now)
                starts.add(now)
                schedule.finish()
            }
            now += 100L
        }
        // The first change after a sync comes 2 s later and waits its 20 s at most: a sync every 22 s
        assertEquals((0..12).map { 20_000L + 22_000L * it }, starts)
    }

    @Test
    fun theAppsAreReadAgainWhenAnyWaitingChangeAskedForThem() {
        schedule.change(0, apps = true)
        schedule.change(500) // a row of Watch Next after the install
        assertTrue(schedule.start(3_500))
        schedule.finish()
        schedule.change(30_000)
        assertFalse(schedule.start(33_000)) // TvProvider's rows alone
    }

    @Test
    fun aChangeLongAfterTheLastSyncIsDueAfterTheQuietTimeAlone() {
        schedule.change(0)
        schedule.start(3_000)
        schedule.finish()
        schedule.change(100_000)
        assertEquals(103_000L, schedule.due())
    }
}
