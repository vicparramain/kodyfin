package com.vesper.tv

import com.vesper.tv.sonos.Auto
import com.vesper.tv.sonos.SoundbarHours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The night's hours and each switch's automatic memory (sonos/Nights.kt, Kodyfin's sonos.Nights): what a play starting
 * does by night and by day, the put back a minute after it ends, and what the household set staying theirs.
 */
class SoundbarNightsTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val hours = SoundbarHours(23, zone)

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun theNightsHoursRunFromTheirStartUntilSeven() {
        assertFalse(hours.hold(at(9, 22, 59)))
        assertTrue(hours.hold(at(9, 23, 0)))
        assertTrue(hours.hold(at(10, 0, 30)))
        assertTrue(hours.hold(at(10, 6, 59)))
        assertFalse(hours.hold(at(10, 7, 0)))
        assertFalse(hours.hold(at(10, 15, 0)))
        // From 22, and after midnight: from 0 or 1 until 7 (Kodyfin's rule held for a start before midnight alone)
        assertTrue(SoundbarHours(22, zone).hold(at(9, 22, 0)))
        val fromMidnight = SoundbarHours(0, zone)
        assertFalse(fromMidnight.hold(at(9, 23, 30)))
        assertTrue(fromMidnight.hold(at(10, 0, 0)))
        assertFalse(fromMidnight.hold(at(10, 7, 0)))
        val fromOne = SoundbarHours(1, zone)
        assertFalse(fromOne.hold(at(10, 0, 59)))
        assertTrue(fromOne.hold(at(10, 1, 0)))
        assertFalse(fromOne.hold(at(10, 12, 0)))
        // Only the choices Ajustes offers
        assertEquals(listOf(22, 23, 0, 1), SoundbarHours.CHOICES)
        assertEquals(23, SoundbarHours.valid(5))
        assertEquals(0, SoundbarHours.valid(0))
    }

    @Test
    fun theMorningAndTheNextChange() {
        assertEquals(at(10, 7), hours.nextMorning(at(9, 23, 40)))
        assertEquals(at(10, 7), hours.nextMorning(at(10, 2)))
        assertEquals(at(11, 7), hours.nextMorning(at(10, 7)))
        assertEquals(at(9, 23) - at(9, 20), hours.untilChange(at(9, 20)))
        assertEquals(at(10, 7) - at(10, 1), hours.untilChange(at(10, 1)))
        // Over the end of daylight saving time (25 October 2026 in Madrid: 3:00 back to 2:00): still 7:00 local
        val october = LocalDateTime.of(2026, 10, 24, 23, 30).atZone(zone).toInstant().toEpochMilli()
        val morning = LocalDateTime.of(2026, 10, 25, 7, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(morning, hours.nextMorning(october))
        assertEquals(8 * 3_600_000L + 30 * 60_000L, morning - october)
    }

    @Test
    fun aPlayStartingAtNightTurnsItOnAndItGoesAMinuteAfter() {
        val auto = Auto()
        // By day nothing; at night, with the automatic switch on, read
        assertNull(auto.started(at(9, 21), hours, enabled = true))
        assertNull(auto.started(at(9, 23, 30), hours, enabled = false))
        assertEquals(Auto.Start.READ, auto.started(at(9, 23, 30), hours, enabled = true))
        // Off: turn it on
        assertTrue(auto.found(on = false, wall = at(9, 23, 30), hours = hours))
        auto.turnedOn()
        assertTrue(auto.auto)
        // The play ends: due a minute later
        auto.stopped(now = 1_000)
        assertFalse(auto.due(1_000 + Auto.PUT_BACK_AFTER_MS - 1))
        assertTrue(auto.due(1_000 + Auto.PUT_BACK_AFTER_MS))
        auto.putBack()
        assertFalse(auto.auto)
        assertFalse(auto.due(10_000_000))
    }

    @Test
    fun theNextEpisodeKeepsItOn() {
        val auto = Auto()
        auto.started(at(9, 23, 30), hours, enabled = true)
        auto.found(false, at(9, 23, 30), hours)
        auto.turnedOn()
        auto.stopped(now = 1_000)
        // The next one starts within the minute: nothing due, and it is still on, Vesper's
        assertEquals(Auto.Start.READ, auto.started(at(9, 23, 55), hours, enabled = true))
        assertFalse(auto.due(1_000 + Auto.PUT_BACK_AFTER_MS))
        assertFalse(auto.found(on = true, wall = at(9, 23, 55), hours = hours))
        assertTrue(auto.auto)
        // A play starting by day puts back what the night left on
        assertEquals(Auto.Start.BACK, auto.started(at(10, 10), hours, enabled = true))
    }

    @Test
    fun whatTheHouseholdSetStaysTheirs() {
        // Found on: theirs, never turned on by Vesper, never put back
        val theirs = Auto()
        assertEquals(Auto.Start.READ, theirs.started(at(9, 23, 30), hours, enabled = true))
        assertFalse(theirs.found(on = true, wall = at(9, 23, 30), hours = hours))
        assertFalse(theirs.auto)
        theirs.stopped(now = 1_000)
        assertFalse(theirs.due(1_000_000))
        // Turned off in Sonos's app after Vesper turned it on: off until the morning
        val app = Auto()
        app.started(at(9, 23, 10), hours, enabled = true)
        app.found(false, at(9, 23, 10), hours)
        app.turnedOn()
        assertEquals(Auto.Start.READ, app.started(at(10, 0, 10), hours, enabled = true))
        assertFalse(app.found(on = false, wall = at(10, 0, 10), hours = hours))
        assertFalse(app.auto)
        assertEquals(at(10, 7), app.held)
        assertNull(app.started(at(10, 1), hours, enabled = true))
        assertEquals(Auto.Start.READ, app.started(at(10, 23, 5), hours, enabled = true))
        // Turned off with Vesper's switch at night: the same; turned on, or off by day, holds nothing
        val switch = Auto()
        switch.turnedOn()
        switch.touched(on = false, wall = at(9, 23, 45), hours = hours)
        assertFalse(switch.auto)
        assertEquals(at(10, 7), switch.held)
        assertNull(switch.started(at(10, 2), hours, enabled = true))
        switch.touched(on = true, wall = at(10, 2), hours = hours)
        assertEquals(0L, switch.held)
        switch.touched(on = false, wall = at(10, 12), hours = hours)
        assertEquals(0L, switch.held)
    }

    @Test
    fun aPutBackNotTakenIsTriedAgainLaterAndWhatIsKeptComesBack() {
        val auto = Auto()
        auto.turnedOn()
        auto.stopped(now = 0)
        auto.retry(now = Auto.PUT_BACK_AFTER_MS)
        assertFalse(auto.due(Auto.PUT_BACK_AFTER_MS + Auto.RETRY_MS - 1))
        assertTrue(auto.due(Auto.PUT_BACK_AFTER_MS + Auto.RETRY_MS))
        auto.held = at(10, 7)
        val kept = Auto.of(auto.json())
        assertTrue(kept.auto)
        assertEquals(at(10, 7), kept.held)
        // Its moment is the device's uptime: not kept
        assertNull(kept.backAt)
        assertFalse(Auto.of(null).auto)
    }
}
