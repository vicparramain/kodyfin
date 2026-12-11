package com.vesper.tv.jellyfin

import java.text.Normalizer

/**
 * Seguir viendo's order (Kodyfin's rules 2, 3 and 10, spec: Seguir viendo): the most recent activity first, in progress or
 * next alike, and the household's other services' cards among Jellyfin's by the same clock. Pure.
 */
object ContinueOrder {
    /** Seguir viendo's cards at most (Kodyfin's 20). */
    const val MOST = 20

    /**
     * A next episode's activity (Kodyfin's rule 3): its series' last play ([lastPlay]), or the episode's arrival in Jellyfin
     * ([arrived]) where it came after that play, as Netflix brings back a show with a new episode. Null for a series that is
     * not among the episodes watched last: Next Up's order keeps it after the dated ones.
     */
    fun nextActivity(lastPlay: Long?, arrived: Long?): Long? = when {
        lastPlay == null -> null
        arrived != null && arrived > lastPlay -> arrived
        else -> lastPlay
    }

    /** Jellyfin's cards by their [Title.activity], the latest first; ties, and the undated after every dated one, keep their order. */
    fun byActivity(cards: List<Title>): List<Title> = cards.withIndex()
        .sortedWith(compareBy<IndexedValue<Title>> { it.value.activity == null }
            .thenByDescending { it.value.activity ?: 0L }
            .thenBy { it.index })
        .map { it.value }

    /**
     * Seguir viendo with the services' cards ([theirs], the latest first) among Jellyfin's ([own], in its order): one row by
     * the last activity, as Kodyfin's rows.by_activity made it. Each side keeps its own order; at each step the more recent of
     * the two heads goes, Jellyfin's on a tie, so a card with no date of either side comes after every dated one of the other;
     * [most] at most. A service's card of a title Jellyfin's row shows stays out: one card a title, Jellyfin's ([sameName]).
     */
    fun merge(own: List<Title>, theirs: List<Title>, most: Int = MOST): List<Title> {
        if (theirs.isEmpty()) return own
        val shown = own.mapTo(HashSet()) { sameName(it.name) }
        val kept = theirs.filter { sameName(it.name) !in shown }
        val merged = ArrayList<Title>(minOf(most, own.size + kept.size))
        var mine = 0
        var other = 0
        while (merged.size < most && (mine < own.size || other < kept.size)) {
            val ownFirst = when {
                other >= kept.size -> true
                mine >= own.size -> false
                else -> {
                    val at = own[mine].activity
                    val their = kept[other].activity
                    when {
                        at == null -> their == null
                        their == null -> true
                        else -> at >= their
                    }
                }
            }
            if (ownFirst) merged += own[mine++] else merged += kept[other++]
        }
        return merged
    }

    /**
     * A title as the merge compares them (Kodyfin's apps.title_key): without case, accents, signs or a trailing "(year)", its
     * words one space apart. "Dune (2021)" and "dune" are one title; "Blade Runner 2049" stays itself.
     */
    fun sameName(name: String): String {
        val bare = TRAILING_YEAR.replace(name, "")
        val plain = Normalizer.normalize(bare, Normalizer.Form.NFKD).replace(MARKS, "").lowercase()
        return plain.replace(SIGNS, " ").trim().split(SPACES).joinToString(" ")
    }

    private val TRAILING_YEAR = Regex("""\s*\(\d{4}\)\s*$""")
    private val MARKS = Regex("""\p{M}+""")
    private val SIGNS = Regex("""[^\p{L}\p{N}\s]+""")
    private val SPACES = Regex("""\s+""")
}
