package com.vesper.tv.daily

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import java.util.UUID

/** One of the library's films or series in the index: its kind and its TMDb id, when Jellyfin knows one. */
data class IndexEntry(val kind: Kind, val tmdb: String?)

/**
 * The library's films and series with their TMDb ids (Kodyfin's server index, kodyfin.serverindex): read
 * whole at first and every [REBUILD_S], each day in between only what the server saved since the last
 * sync, and whole again when the server's count of a kind no longer matches the index's, as an update
 * cannot see what left. Every item is kept, with a TMDb id or not, so the counts can be compared. A title
 * in two copies is found as the first the index holds.
 */
data class ServerIndex(val builtAt: Long, val syncedAt: Long, val entries: Map<UUID, IndexEntry>) {
    private val byTmdb: Map<String, UUID> by lazy {
        val found = HashMap<String, UUID>()
        entries.forEach { (id, entry) -> entry.tmdb?.let { found.putIfAbsent(key(entry.kind, it), id) } }
        found
    }

    fun find(ref: TmdbRef): UUID? = byTmdb[key(ref.kind, ref.id.toString())]

    fun count(kind: Kind): Int = entries.values.count { it.kind == kind }

    /** What the server saved since the last sync, replacing the copies kept of the same items. */
    fun updated(saved: Map<UUID, IndexEntry>, at: Long): ServerIndex =
        ServerIndex(builtAt, at, LinkedHashMap(entries).apply { putAll(saved) })

    companion object {
        /** Read whole again after a week (Kodyfin's REBUILD_AFTER). */
        const val REBUILD_S = 7 * 86_400L
        /** Brought up to date once a day. */
        const val SYNC_EVERY_S = 86_400L
        /** An update asks for what was saved a day before the last sync, so a clock that disagrees loses nothing. */
        const val OVERLAP_S = 86_400L

        private const val HEAD = "vesper-index 2"

        fun key(kind: Kind, tmdb: String): String = (if (kind == Kind.SERIES) "tv:" else "movie:") + tmdb.trim()

        /** A TMDb id as Jellyfin gives it, when it is one: digits only. */
        fun tmdbOf(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

        /** As kept in the app's files: a head line with when it was built and synced, then an item a line. */
        fun write(index: ServerIndex): String = buildString {
            append(HEAD).append(' ').append(index.builtAt).append(' ').append(index.syncedAt).append('\n')
            for ((id, entry) in index.entries) {
                append(if (entry.kind == Kind.SERIES) 's' else 'm').append('\t').append(entry.tmdb.orEmpty()).append('\t')
                    .append(id).append('\n')
            }
        }

        fun read(text: String): ServerIndex? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext()) return null
            val head = lines.next().split(' ')
            if (head.size != 4 || "${head[0]} ${head[1]}" != HEAD) return null
            val builtAt = head[2].toLongOrNull() ?: return null
            val syncedAt = head[3].toLongOrNull() ?: return null
            val entries = LinkedHashMap<UUID, IndexEntry>()
            for (line in lines) {
                val parts = line.split('\t')
                if (parts.size != 3) continue
                val kind = when (parts[0]) {
                    "m" -> Kind.MOVIE
                    "s" -> Kind.SERIES
                    else -> continue
                }
                val id = runCatching { UUID.fromString(parts[2].trim()) }.getOrNull() ?: continue
                entries[id] = IndexEntry(kind, tmdbOf(parts[1]))
            }
            return ServerIndex(builtAt, syncedAt, entries)
        }
    }
}
