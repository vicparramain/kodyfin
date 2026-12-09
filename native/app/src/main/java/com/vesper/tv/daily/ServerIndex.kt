package com.vesper.tv.daily

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

/**
 * One of the library's films or series in the index: its kind and its TMDb id, when Jellyfin knows one; and for
 * Explorar por género its genres (by [com.vesper.tv.ai.Genres]' names), its community rating and the day it came
 * (a series: its newest episode's), in days since 1970.
 */
data class IndexEntry(val kind: Kind, val tmdb: String?, val genres: List<String> = emptyList(), val rating: Float? = null,
                      val added: Int = 0)

/**
 * The library's films and series with their TMDb ids (Kodyfin's server index, kodyfin.serverindex): read
 * whole at first and every [REBUILD_S], each day in between only what the server saved since the last
 * sync, and whole again when the server's count of a kind no longer matches the index's, as an update
 * cannot see what left. Every item is kept, with a TMDb id or not, so the counts can be compared. A title
 * in two copies (a film in two libraries) is found as the first the index holds, and [copies] gives them all.
 */
data class ServerIndex(val builtAt: Long, val syncedAt: Long, val entries: Map<UUID, IndexEntry>,
                       /** Read whole with the titles' genres, ratings and days (a file of before them is read whole again). */
                       val detailed: Boolean = true) {
    /** Each title's copies by its kind and TMDb id, in the index's order. */
    private val groups: Map<String, List<UUID>> by lazy {
        val found = HashMap<String, MutableList<UUID>>()
        entries.forEach { (id, entry) -> entry.tmdb?.let { found.getOrPut(key(entry.kind, it)) { ArrayList(1) } += id } }
        found
    }

    fun find(ref: TmdbRef): UUID? = groups[key(ref.kind, ref.id.toString())]?.first()

    /**
     * Every copy of [id]'s title, itself among them, in the index's order (Kodyfin's group_ids): [id] alone when the
     * index knows no other, or knows not [id].
     */
    fun copies(id: UUID): List<UUID> {
        val entry = entries[id] ?: return listOf(id)
        val tmdb = entry.tmdb ?: return listOf(id)
        return groups[key(entry.kind, tmdb)] ?: listOf(id)
    }

    /**
     * Each film the index knows in several libraries, by every copy's id: all its copies, in the index's order ([copies];
     * a series' are its own titles, each with its episodes). Empty when no film has another copy.
     */
    fun filmGroups(): Map<UUID, List<UUID>> {
        val found = HashMap<UUID, List<UUID>>()
        for (ids in groups.values) {
            if (ids.size > 1 && entries[ids.first()]?.kind == Kind.MOVIE) ids.forEach { found[it] = ids }
        }
        return found
    }

    fun count(kind: Kind): Int = entries.values.count { it.kind == kind }

    /** A library title's TMDb key ([key]), which its copies share: null when the index knows no TMDb id for it. */
    fun keyOf(id: UUID): String? = entries[id]?.let { entry -> entry.tmdb?.let { key(entry.kind, it) } }

    /** What the server saved since the last sync, replacing the copies kept of the same items. */
    fun updated(saved: Map<UUID, IndexEntry>, at: Long): ServerIndex =
        ServerIndex(builtAt, at, LinkedHashMap(entries).apply { putAll(saved) }, detailed)

    companion object {
        /** Read whole again after a week (Kodyfin's REBUILD_AFTER). */
        const val REBUILD_S = 7 * 86_400L
        /** Brought up to date once a day. */
        const val SYNC_EVERY_S = 86_400L
        /** An update asks for what was saved a day before the last sync, so a clock that disagrees loses nothing. */
        const val OVERLAP_S = 86_400L

        private const val HEAD = "vesper-index 3"
        /** The index of before the genres: its kinds and TMDb ids still serve until the next whole read. */
        private const val HEAD_PLAIN = "vesper-index 2"

        fun key(kind: Kind, tmdb: String): String = (if (kind == Kind.SERIES) "tv:" else "movie:") + tmdb.trim()

        /**
         * A title's TMDb key for one entry per title (com.vesper.tv.jellyfin.OneEach): its own for a title from elsewhere,
         * the [index]'s for the library's; null when neither knows it (before the first index: names and years alone).
         */
        fun tmdbKey(index: ServerIndex?, title: Title): String? =
            title.elsewhere?.ref?.let { key(it.kind, it.id.toString()) } ?: index?.keyOf(title.id)

        /** A TMDb id as Jellyfin gives it, when it is one: digits only. */
        fun tmdbOf(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

        /**
         * As kept in the app's files: a head line with when it was built and synced, then an item a line: its kind, TMDb
         * id, Jellyfin id, rating, day and genres (joined by |), tab apart.
         */
        fun write(index: ServerIndex): String = buildString {
            append(HEAD).append(' ').append(index.builtAt).append(' ').append(index.syncedAt).append('\n')
            for ((id, entry) in index.entries) {
                append(if (entry.kind == Kind.SERIES) 's' else 'm').append('\t').append(entry.tmdb.orEmpty()).append('\t')
                    .append(id).append('\t').append(entry.rating?.toString().orEmpty()).append('\t').append(entry.added)
                    .append('\t').append(entry.genres.joinToString("|")).append('\n')
            }
        }

        /** The index as kept; one of before the genres ([HEAD_PLAIN]) reads with its kinds and TMDb ids alone. */
        fun read(text: String): ServerIndex? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext()) return null
            val head = lines.next().split(' ')
            if (head.size != 4) return null
            val detailed = when ("${head[0]} ${head[1]}") {
                HEAD -> true
                HEAD_PLAIN -> false
                else -> return null
            }
            val builtAt = head[2].toLongOrNull() ?: return null
            val syncedAt = head[3].toLongOrNull() ?: return null
            val entries = LinkedHashMap<UUID, IndexEntry>()
            // Titles share a few lists of genres: each held once
            val lists = HashMap<String, List<String>>()
            for (line in lines) {
                val parts = line.split('\t')
                if (parts.size != 3 && parts.size != 6) continue
                val kind = when (parts[0]) {
                    "m" -> Kind.MOVIE
                    "s" -> Kind.SERIES
                    else -> continue
                }
                val id = runCatching { UUID.fromString(parts[2].trim()) }.getOrNull() ?: continue
                entries[id] = if (parts.size == 3) IndexEntry(kind, tmdbOf(parts[1])) else IndexEntry(kind, tmdbOf(parts[1]),
                    genres = parts[5].takeIf { it.isNotEmpty() }?.let { joined -> lists.getOrPut(joined) { joined.split('|') } }.orEmpty(),
                    rating = parts[3].toFloatOrNull(), added = parts[4].toIntOrNull() ?: 0)
            }
            return ServerIndex(builtAt, syncedAt, entries, detailed)
        }
    }
}
