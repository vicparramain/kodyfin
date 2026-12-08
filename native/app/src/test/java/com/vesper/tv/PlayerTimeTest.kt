package com.vesper.tv

import com.vesper.tv.player.PlayerTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The player's times: under the seek bar, beside the clock and on the pause screen. */
class PlayerTimeTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    @Test
    fun timesAreWrittenAsTheBoardsWriteThem() {
        assertEquals("0:00", PlayerTime.of(0))
        assertEquals("1:32", PlayerTime.of(92_400))
        assertEquals("1:12:40", PlayerTime.of(4_360_000))
        assertEquals("2:49:00", PlayerTime.of(10_140_000))
        assertEquals("−22:38", PlayerTime.left(92_000, 1_450_000))
        assertEquals("−0:00", PlayerTime.left(5_000, 4_000))
    }

    @Test
    fun itEndsWhenWhatIsLeftHasPlayed() {
        val now = ZonedDateTime.of(2026, 12, 8, 21, 50, 0, 0, madrid).toInstant().toEpochMilli()
        assertEquals("21:50", PlayerTime.clock(now, madrid))
        assertEquals("22:14", PlayerTime.endsAt(now, 60_000, 25 * 60_000L, madrid))
        // Past midnight, on 24 hours
        assertEquals("0:39", PlayerTime.endsAt(now, 0, 169 * 60_000L, madrid))
    }
}
