package com.vesper.tv.anime

/**
 * MyAnimeList ids by a series' TVDb or TMDb id, season and episode (Kodyfin's segmentsources.AnimeMap), from Fribb's
 * anime-lists (anime-list-mini.json, kept on the device for look-ups only): which of the household's series are
 * anime, and which MyAnimeList entry and episode one of their episodes is.
 */
class AnimeMap(rows: List<Row>) {
    /**
     * A series entry of Fribb's list: its MyAnimeList id, and its TVDb and TMDb ids with the season and the episode
     * offset each names. A season of null is TVDb's absolute order; offsets default to 0.
     */
    data class Row(
        val mal: Int,
        val tvdb: Int?,
        val tvdbSeason: Int?,
        val tvdbOffset: Int,
        val tmdb: Int?,
        val tmdbSeason: Int?,
        val tmdbOffset: Int,
    )

    private data class Place(val season: Int?, val offset: Int, val mal: Int)

    private val byTvdb = HashMap<Int, MutableList<Place>>()
    private val byTmdb = HashMap<Int, MutableList<Place>>()

    /** How many entries it holds (counts for the log). */
    val size: Int = rows.size

    init {
        for (row in rows) {
            row.tvdb?.let { byTvdb.getOrPut(it) { ArrayList(1) } += Place(row.tvdbSeason, row.tvdbOffset, row.mal) }
            row.tmdb?.let { byTmdb.getOrPut(it) { ArrayList(1) } += Place(row.tmdbSeason, row.tmdbOffset, row.mal) }
        }
    }

    fun isAnime(tvdb: Int?, tmdb: Int?): Boolean = (tvdb != null && tvdb in byTvdb) || (tmdb != null && tmdb in byTmdb)

    /**
     * The MyAnimeList entries the map gives a series (its TVDb rows, then its TMDb ones), in the map's order, its
     * specials (season 0) left out: the lists a match may use.
     */
    fun malIds(tvdb: Int?, tmdb: Int?): List<Int> {
        val found = ArrayList<Int>()
        for (places in listOf(tvdb?.let { byTvdb[it] }, tmdb?.let { byTmdb[it] })) {
            for (place in places.orEmpty()) if (place.season != 0 && place.mal !in found) found += place.mal
        }
        return found
    }

    /**
     * The MyAnimeList entry and its episode number for an episode, or null. Exact mappings only: the entry must name the
     * season (an entry of TVDb's absolute order only when the server numbers the series' episodes absolutely), with the
     * largest offset under the episode; specials are never mapped, and two entries that could both hold it make it
     * ambiguous.
     */
    fun find(tvdb: Int?, tmdb: Int?, season: Int?, episode: Int?, absolute: Boolean = false): Pair<Int, Int>? {
        if (episode == null || episode < 1 || (!absolute && (season == null || season == 0))) return null
        for (places in listOf(tvdb?.let { byTvdb[it] }, tmdb?.let { byTmdb[it] })) {
            if (places.isNullOrEmpty()) continue
            val wanted = if (absolute) null else season
            val fitting = places.filter { it.season == wanted && it.offset < episode }
            if (fitting.isEmpty()) continue
            val best = fitting.maxOf { it.offset }
            val mals = fitting.filter { it.offset == best }.map { it.mal }.toSet()
            if (mals.size != 1) return null
            return mals.first() to episode - best
        }
        return null
    }

    companion object {
        /** Fribb's list on GitHub (about 1.2 MB compressed). */
        const val SOURCE = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"

        /** The kinds of entry a season of a series can be: films and music videos are left out. */
        val SERIES_TYPES = setOf("TV", "ONA", "OVA")

        /**
         * The row kept of one entry of Fribb's list (its fields as named there: type, mal_id, tvdb_id,
         * themoviedb_id.tv, season.tvdb and .tmdb, episode_offset.tvdb and .tmdb), or null for one that is not a
         * series, or has no MyAnimeList id or neither a TVDb nor a TMDb id (about 7,400 kept of 40,000).
         */
        fun row(type: String?, mal: Int?, tvdb: Int?, tmdbTv: Int?, tvdbSeason: Int?, tmdbSeason: Int?,
                tvdbOffset: Int?, tmdbOffset: Int?): Row? {
            if (type !in SERIES_TYPES) return null
            val malId = mal?.takeIf { it > 0 } ?: return null
            val tvdbId = tvdb?.takeIf { it > 0 }
            val tmdbId = tmdbTv?.takeIf { it > 0 }
            if (tvdbId == null && tmdbId == null) return null
            return Row(malId, tvdbId, tvdbSeason, tvdbOffset ?: 0, tmdbId, tmdbSeason, tmdbOffset ?: 0)
        }

        /** The rows as the device keeps them: a line each, seven fields split by tabs, an empty field for none. */
        fun write(rows: List<Row>): String = buildString {
            for (row in rows) {
                listOf(row.mal, row.tvdb, row.tvdbSeason, row.tvdbOffset, row.tmdb, row.tmdbSeason, row.tmdbOffset)
                    .joinTo(this, "\t") { it?.toString().orEmpty() }
                append('\n')
            }
        }

        /** The map from what [write] made; lines it cannot read are left out. */
        fun read(text: String): AnimeMap = AnimeMap(text.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 7) return@mapNotNull null
            val numbers = parts.map { it.toIntOrNull() }
            val mal = numbers[0] ?: return@mapNotNull null
            Row(mal, numbers[1], numbers[2], numbers[3] ?: 0, numbers[4], numbers[5], numbers[6] ?: 0)
        }.toList())
    }
}
