package com.vesper.tv

import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.FreshRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/** Kodyfin's rule for Nuevo episodio and Nueva temporada (following.label), as Vesper reads it from Jellyfin. */
class FreshTest {
    private val now = LocalDateTime.of(2026, 12, 8, 4, 0)

    @Test
    fun anEpisodeThatCameAfterTheLastWatchedIsNew() {
        assertEquals(Fresh.EPISODE, FreshRule.of(now.minusDays(2), 3, now.minusDays(9), 3, now))
    }

    @Test
    fun theFirstEpisodeOfALaterSeasonIsANewSeason() {
        assertEquals(Fresh.SEASON, FreshRule.of(now.minusDays(1), 4, now.minusDays(200), 3, now))
    }

    @Test
    fun whatCameBeforeTheLastEpisodeWatchedIsNotNew() {
        // Begun three days ago, with episodes the library had for ten: they are not new to the household
        assertNull(FreshRule.of(now.minusDays(10), 1, now.minusDays(3), 1, now))
    }

    @Test
    fun aChipGoesAfterTwoWeeks() {
        assertNull(FreshRule.of(now.minusDays(15), 2, now.minusDays(40), 2, now))
        assertEquals(Fresh.EPISODE, FreshRule.of(now.minusDays(13), 2, now.minusDays(40), 2, now))
    }

    @Test
    fun aSeriesNeverWatchedHasNoChip() {
        assertNull(FreshRule.of(now.minusDays(1), 1, null, null, now))
        assertNull(FreshRule.of(null, 1, now.minusDays(5), 1, now))
    }

    @Test
    fun specialsAreNoNewSeason() {
        // Season 0 holds the specials: one that came after the last episode watched is an episode
        assertEquals(Fresh.EPISODE, FreshRule.of(now.minusDays(1), 0, now.minusDays(5), 2, now))
    }
}
