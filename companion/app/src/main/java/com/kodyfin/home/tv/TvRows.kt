package com.kodyfin.home.tv

/**
 * What other apps publish to Android TV's TvProvider (TvContract), read with READ_TV_LISTINGS:
 * Continue watching (watch_next_program) and preview channels (channel, preview_program).
 * Without ACCESS_ALL_EPG_DATA (signature|privileged) a reader sees only rows marked searchable,
 * the default (AOSP TvProvider.createSqlParams). Pure: TvListings fills these from the provider.
 */
data class WatchNextRow(
    val id: Long,
    val packageName: String,
    /** TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_*: 0 continue, 1 next, 2 new, 3 watchlist. */
    val watchNextType: Int,
    val title: String,
    val episodeTitle: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val posterUri: String? = null,
    val thumbnailUri: String? = null,
    val intentUri: String? = null,
    /** COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS: when the user last engaged with it. */
    val lastEngagementMs: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
) {
    val progress: Int
        get() = if (durationMs > 0 && positionMs > 0) ((positionMs * 100) / durationMs).toInt().coerceIn(0, 100) else 0
}

data class TvChannel(val id: Long, val packageName: String, val displayName: String, val browsable: Boolean)

data class PreviewProgram(
    val id: Long,
    val packageName: String,
    val channelId: Long,
    val title: String,
    val posterUri: String? = null,
    val thumbnailUri: String? = null,
    val intentUri: String? = null,
    val weight: Int = 0,
    val durationMs: Long = 0,
    /** COLUMN_AUTHOR: a video's channel on YouTube's rows (Kodyfin's YouTube row shows it). */
    val author: String? = null,
)

object TvRows {
    const val NETFLIX = "com.netflix.ninja"
    const val YOUTUBE = "com.google.android.youtube.tv"
    const val TYPE_CONTINUE = 0
    const val TYPE_NEXT = 1
    private const val DAY_MS = 24L * 3600 * 1000

    /** A row left this long ago is history, not something to continue (rows linger for months). */
    const val MAX_AGE_DAYS = 120L

    /**
     * An app's Continue watching, the latest first: rows it published as continue or next,
     * with somewhere to go, not finished (95 %), engaged within [MAX_AGE_DAYS], one per title.
     */
    fun continueWatching(rows: List<WatchNextRow>, packageName: String, nowMs: Long, limit: Int = 12): List<WatchNextRow> {
        val seen = HashSet<String>()
        return rows.asSequence()
            .filter { it.packageName == packageName && !it.intentUri.isNullOrBlank() && it.title.isNotBlank() }
            .filter { it.watchNextType == TYPE_CONTINUE || it.watchNextType == TYPE_NEXT }
            .filter { it.durationMs <= 0 || it.positionMs < it.durationMs * 95 / 100 }
            .filter { it.lastEngagementMs <= 0 || nowMs - it.lastEngagementMs <= MAX_AGE_DAYS * DAY_MS }
            .sortedByDescending { it.lastEngagementMs }
            .filter { seen.add(it.title.trim().lowercase()) }
            .take(limit)
            .toList()
    }

    /**
     * Every app's Continue watching (Netflix, Prime Video, Disney+, Max, Movistar Plus+,
     * atresplayer, RTVE Play... whichever publish), each app's rows as [continueWatching] keeps
     * them, at most [perApp] each, then all apps together the latest first. [exclude]: packages
     * whose rows are not other services' (this companion's own).
     */
    fun continueWatchingAll(
        rows: List<WatchNextRow>,
        nowMs: Long,
        exclude: Set<String> = emptySet(),
        perApp: Int = 10,
        limit: Int = 60,
    ): List<WatchNextRow> =
        rows.map { it.packageName }.distinct().filter { it.isNotEmpty() && it !in exclude }
            .flatMap { continueWatching(rows, it, nowMs, perApp) }
            .sortedByDescending { it.lastEngagementMs }
            .take(limit)

    /**
     * A short, stable key for the service a package belongs to, for Kodyfin's Mis servicios;
     * a package this list does not know is its own key.
     */
    fun provider(packageName: String): String = PROVIDERS[packageName] ?: packageName

    private val PROVIDERS = mapOf(
        NETFLIX to "netflix",
        YOUTUBE to "youtube",
        "com.amazon.amazonvideo.livingroom" to "primevideo",
        "com.disney.disneyplus" to "disneyplus",
        "com.wbd.stream" to "max",
        "org.jellyfin.androidtv" to "jellyfin",
        "com.plexapp.android" to "plex",
    )

    /** WATCH_NEXT_TYPE_* as words: continue, next, new, watchlist. */
    fun kind(watchNextType: Int): String = when (watchNextType) {
        TYPE_CONTINUE -> "continue"
        TYPE_NEXT -> "next"
        2 -> "new"
        3 -> "watchlist"
        else -> "other"
    }

    /** What apps put on their watchlist (WATCH_NEXT_TYPE_WATCHLIST), any app: for "Mi lista para todo". */
    fun watchlist(rows: List<WatchNextRow>, limit: Int = 20): List<WatchNextRow> =
        rows.filter { it.watchNextType == 3 && !it.intentUri.isNullOrBlank() && it.title.isNotBlank() }
            .sortedByDescending { it.lastEngagementMs }.take(limit)

    /** Names of the channel worth showing first: YouTube's own "recommended" channel. */
    val PREFERRED_CHANNELS = listOf(Regex("(?i)recomend|recommend|para ti|for you|personaliz"))

    /**
     * The channel of [packageName] to show and its programs in the app's order (weight, then
     * insertion). Every channel counts, browsable or not: with Google TV's home out of the way
     * nothing marks one browsable, and a reader that waits for it shows nothing.
     */
    fun channelPrograms(
        channels: List<TvChannel>,
        programs: List<PreviewProgram>,
        packageName: String,
        preferred: List<Regex> = PREFERRED_CHANNELS,
        limit: Int = 12,
    ): Pair<TvChannel, List<PreviewProgram>>? {
        val byChannel = programs.filter { it.packageName == packageName && !it.intentUri.isNullOrBlank() }
            .groupBy { it.channelId }
        val own = channels.filter { it.packageName == packageName && byChannel[it.id].orEmpty().isNotEmpty() }
        val chosen = own.firstOrNull { channel -> preferred.any { it.containsMatchIn(channel.displayName) } }
            ?: own.firstOrNull() ?: return null
        val list = byChannel[chosen.id].orEmpty().sortedWith(compareByDescending<PreviewProgram> { it.weight }.thenBy { it.id })
        return chosen to list.take(limit)
    }

    /** Counts per app for the diagnostics line in logcat (no titles). */
    fun summary(rows: List<WatchNextRow>, channels: List<TvChannel>, programs: List<PreviewProgram>): String {
        val next = rows.groupingBy { it.packageName }.eachCount()
        val chan = channels.groupingBy { it.packageName }.eachCount()
        val prog = programs.groupingBy { it.packageName }.eachCount()
        val packages = (next.keys + chan.keys + prog.keys).sorted()
        return packages.joinToString("; ") { "$it: watchnext=${next[it] ?: 0} channels=${chan[it] ?: 0} programs=${prog[it] ?: 0}" }
    }
}
