package com.kodyfin.home.jellyfin

/**
 * Seguir viendo as Kodyfin builds it: a port of kodyfin.rows.continue_watching
 * (script.module.kodyfin), kept rule for rule so the launcher's row and Kodyfin's Inicio agree.
 * Pure: no Android, no network. ContinueWatchingTest runs Kodyfin's own cases against it.
 */
object ContinueWatching {
    /** A title nobody touched for a year leaves the row (Jellyfin's web client's nextUpDateCutoff). */
    const val CUTOFF_DAYS = 365L

    /** The user's latest played episodes, which date each next episode by its series' last play. */
    const val PLAYED_WINDOW = 100

    /** Without a credits mark, a title is in its credits past this share of its length. */
    const val ENDED = 0.9
    const val TICKS_PER_SECOND = 10_000_000L

    /** A card: its item, whether it is the series' next episode, and its last activity as a [moment]
     *  ("" when the server dates nothing), which a row merged with other apps orders by. */
    data class Entry(val item: MediaItem, val nextUp: Boolean, val activity: String = "")

    private val MOMENT = Regex("""^(\d{4}-\d{2}-\d{2})(?:T(\d{2}:\d{2}:\d{2})(?:\.(\d+))?)?""")

    /** A server date as text that sorts as the date does, "" for none (Jellyfin writes up to seven decimals). */
    fun moment(value: String?): String {
        val match = MOMENT.find(value ?: "") ?: return ""
        val day = match.groups[1]?.value ?: return ""
        val clock = match.groups[2]?.value ?: "00:00:00"
        val fraction = (match.groups[3]?.value ?: "").padEnd(7, '0').take(7)
        return "${day}T$clock.$fraction"
    }

    fun lastPlayed(item: MediaItem): String = moment(item.user.lastPlayedDate)

    /** A [moment] as milliseconds since the epoch (the server writes UTC), 0 for none. */
    fun epochMillis(moment: String): Long {
        if (moment.length < 19) return 0
        return try {
            val seconds = java.time.LocalDateTime.parse(moment.substring(0, 19))
                .toEpochSecond(java.time.ZoneOffset.UTC)
            val fraction = moment.substringAfter('.', "").take(3).padEnd(3, '0')
            seconds * 1000 + (fraction.toIntOrNull() ?: 0)
        } catch (e: java.time.format.DateTimeParseException) {
            0
        }
    }

    /** An episode's place in its series: (season, number), compared as Python compares tuples. */
    private fun place(item: MediaItem) = (item.season ?: 0) to (item.number ?: 0)

    private fun isAfter(place: Pair<Int, Int>, than: Pair<Int, Int>) =
        place.first > than.first || (place.first == than.first && place.second > than.second)

    /**
     * Watched to its credits: Played with a position in its credits, which start [creditsAt]
     * seconds in (Kodyfin's segment marks), else at [ENDED] of its length.
     */
    fun finished(item: MediaItem, creditsAt: Double? = null): Boolean {
        val position = item.user.positionTicks / TICKS_PER_SECOND.toDouble()
        if (!item.user.played || position <= 0) return false
        if (creditsAt != null && creditsAt > 0) return position >= creditsAt
        val runtime = item.runTimeTicks / TICKS_PER_SECOND.toDouble()
        return runtime > 0 && position >= ENDED * runtime
    }

    /** What hiding a card remembers: its series (or film) and where it stood. */
    fun hideKey(item: MediaItem): Pair<String, String> {
        val marker = "${item.id}:${item.user.positionTicks}"
        return if (item.isEpisode && item.seriesId != null) item.seriesId to marker else item.id to marker
    }

    /**
     * One card per title, the most recent activity first, in progress or next alike.
     *
     * [resume]: items in progress (/UserItems/Resume); [nextUp]: each series' next episode
     * (/Shows/NextUp), both in the server's order; [played]: the latest played episodes
     * ([PLAYED_WINDOW] of them, the most recent first); [since]: a [moment] before which a title is
     * let go; [hidden]: {key: marker} from [hideKey]; [credits]: {item id: second its credits start}.
     */
    fun merge(
        resume: List<MediaItem>,
        nextUp: List<MediaItem>,
        limit: Int = 20,
        hidden: Map<String, String> = emptyMap(),
        played: List<MediaItem> = emptyList(),
        credits: Map<String, Double> = emptyMap(),
        since: String = "",
        window: Int = PLAYED_WINDOW,
    ): List<Entry> {
        // What each series had played or begun: (place, moment) of its episodes
        val episodes = HashMap<String, MutableList<Pair<Pair<Int, Int>, String>>>()
        for (item in played + resume + nextUp) {
            val whenPlayed = lastPlayed(item)
            val series = item.seriesId
            if (item.isEpisode && series != null && whenPlayed.isNotEmpty()) {
                episodes.getOrPut(series) { mutableListOf() }.add(place(item) to whenPlayed)
            }
        }

        fun latest(series: String?, after: Pair<Int, Int>? = null): String =
            (series?.let { episodes[it] }).orEmpty()
                .filter { (place, _) -> after == null || isAfter(place, after) }
                .maxOfOrNull { it.second } ?: ""

        val upcoming = LinkedHashMap<String?, MediaItem>()
        for (item in nextUp) upcoming.putIfAbsent(item.seriesId, item)
        // The next episodes' last activity; one without, the nearest after it in the server's order
        val active = nextUp.map { latest(it.seriesId) }.toMutableList()
        var carry = ""
        for (n in active.indices.reversed()) {
            if (active[n].isEmpty()) active[n] = carry
            carry = active[n]
        }
        // How far back the window reaches: every play before its oldest is missing from it
        val reach = if (played.size >= window) played.minOfOrNull { lastPlayed(it) } ?: "" else ""

        fun arrival(item: MediaItem): String {
            val arrived = moment(item.dateCreated)
            val known = latest(item.seriesId)
            val caughtUp = if (known.isNotEmpty()) arrived > known
            else reach.isNotEmpty() && arrived >= reach && isAfter(place(item), 1 to 1)
            return if (arrived.isNotEmpty() && caughtUp) arrived else ""
        }

        data class Card(val sortKey: String, val whenActive: String, val entry: Entry)

        val cards = mutableListOf<Card>()
        val claimed = HashSet<String?>()
        for (item in resume) {
            val series = if (item.isEpisode) item.seriesId else null
            if (series != null && series in claimed) continue
            if (finished(item, credits[item.id])) continue // a film leaves; a series moves on
            if (series != null && series in upcoming && latest(series, place(item)) > lastPlayed(item)) {
                continue // moved on: a later episode was played or begun since this one was left
            }
            if (series != null) claimed.add(series) // hidden or not: its next episode must not stand in
            val (key, marker) = hideKey(item)
            if (hidden[key] != marker) {
                val whenActive = if (series != null) latest(series) else lastPlayed(item)
                cards.add(Card(whenActive, whenActive, Entry(item, false, whenActive)))
            }
        }
        nextUp.forEachIndexed { n, item ->
            val series = item.seriesId
            if (series in claimed) return@forEachIndexed
            claimed.add(series)
            val (key, marker) = hideKey(item)
            if (hidden[key] != marker) {
                val whenActive = active[n]
                val key = arrival(item).ifEmpty { whenActive }
                cards.add(Card(key, whenActive, Entry(item, true, key)))
            }
        }
        val kept = if (since.isNotEmpty()) cards.filter { it.whenActive.isEmpty() || it.whenActive >= since } else cards
        // Stable: ties keep the order above (in progress first, then the server's orders)
        return kept.sortedByDescending { it.sortKey }.map { it.entry }.take(limit)
    }
}
