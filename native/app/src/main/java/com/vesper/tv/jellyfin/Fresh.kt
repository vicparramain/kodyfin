package com.vesper.tv.jellyfin

import java.time.LocalDateTime

/** What is new in a series the household watches: its chip says Nuevo episodio or Nueva temporada. */
enum class Fresh { EPISODE, SEASON }

/**
 * Kodyfin's rule for those chips (following.label, 30 November 2026), from Jellyfin alone: the series'
 * next episode for the household came to Jellyfin in the last [DAYS] days, after the last episode they
 * watched, and is not seen yet. It opens a new season when its season is past that last one's.
 */
object FreshRule {
    /** A chip shows while what arrived is this recent (Kodyfin's FRESH_DAYS). */
    const val DAYS = 14L

    /**
     * [arrived] the next episode's DateCreated, [season] its season; [watched] when the household last
     * played an episode of the series, [watchedSeason] that episode's season; all in UTC.
     */
    fun of(arrived: LocalDateTime?, season: Int?, watched: LocalDateTime?, watchedSeason: Int?, now: LocalDateTime): Fresh? {
        if (arrived == null || watched == null) return null
        if (!arrived.isAfter(watched) || arrived.isBefore(now.minusDays(DAYS))) return null
        return if ((season ?: 0) > (watchedSeason ?: 0)) Fresh.SEASON else Fresh.EPISODE
    }
}
