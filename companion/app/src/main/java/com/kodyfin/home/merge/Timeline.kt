package com.kodyfin.home.merge

import com.kodyfin.home.jellyfin.ContinueWatching
import com.kodyfin.home.jellyfin.ImageSize
import com.kodyfin.home.jellyfin.MediaItem
import com.kodyfin.home.jellyfin.Routes
import com.kodyfin.home.tv.WatchNextRow

/** Where a card of the merged Seguir viendo goes on OK. */
sealed interface CardAction {
    /** Kodyfin's play action from where it was left; its page is [pageId] (the series for an episode). */
    data class Kodyfin(val itemId: String, val ticks: Long, val pageId: String, val series: Boolean) : CardAction

    /** A row another app published to TvProvider: its own intent, read back by row id. */
    data class TvRow(val packageName: String, val rowId: Long) : CardAction
}

data class ContinueCard(
    val key: String,
    val source: String,
    val title: String,
    /** "T1 E5 · El faro", or "" for a film. */
    val episode: String,
    /** "Siguiente", "Quedan 17 min", or "". */
    val label: String,
    val progress: Int,
    val image: String?,
    /** Last activity, milliseconds since the epoch; 0 when nothing dates it. */
    val lastActivity: Long,
    val action: CardAction,
    /** continue, next, new or watchlist (TvRows.kind); Kodyfin's own cards are continue or next. */
    val kind: String = "continue",
)

/** The words a card needs, in the TV's language (the app's strings; tests pass their own). */
interface CardTexts {
    fun episode(season: Int?, number: Int?): String
    fun nextUp(): String
    fun remaining(minutes: Long): String
}

object Timeline {
    const val KODYFIN = "kodyfin"
    const val NETFLIX = "netflix"

    /**
     * Rows each in their own order (latest first), merged by last activity: at each step the most
     * recent head; on a tie, the earlier row in [rows]. Each row keeps its own order, so Kodyfin's
     * undated cards (a series no recent play dates) stay after its dated ones and after every
     * dated card of the other rows.
     */
    fun merge(rows: List<List<ContinueCard>>, limit: Int = 20): List<ContinueCard> {
        val heads = IntArray(rows.size)
        val merged = ArrayList<ContinueCard>()
        while (merged.size < limit) {
            var best = -1
            for (r in rows.indices) {
                val card = rows[r].getOrNull(heads[r]) ?: continue
                if (best < 0 || card.lastActivity > rows[best][heads[best]].lastActivity) best = r
            }
            if (best < 0) break
            merged.add(rows[best][heads[best]])
            heads[best]++
        }
        return merged
    }

    fun fromKodyfin(entries: List<ContinueWatching.Entry>, base: String, texts: CardTexts): List<ContinueCard> =
        entries.map { entry ->
            val item = entry.item
            val runtime = item.runTimeTicks / ContinueWatching.TICKS_PER_SECOND
            val position = if (entry.nextUp) 0 else item.user.positionTicks / ContinueWatching.TICKS_PER_SECOND
            val label = when {
                entry.nextUp -> texts.nextUp()
                runtime > position && position > 0 -> texts.remaining((runtime - position + 59) / 60)
                else -> ""
            }
            ContinueCard(
                key = "jf:" + item.id,
                source = KODYFIN,
                title = if (item.isEpisode) item.seriesName.orEmpty() else item.name,
                episode = if (item.isEpisode) texts.episode(item.season, item.number) +
                    (if (item.name.isNotBlank()) " · " + item.name else "") else "",
                label = label,
                progress = if (!entry.nextUp && runtime > 0) ((position * 100) / runtime).toInt().coerceIn(0, 100) else 0,
                image = landscape(item, base),
                lastActivity = ContinueWatching.epochMillis(entry.activity),
                action = CardAction.Kodyfin(
                    itemId = item.id,
                    ticks = if (entry.nextUp) 0 else item.user.positionTicks,
                    pageId = if (item.isEpisode) item.seriesId ?: item.id else item.id,
                    series = item.isEpisode && item.seriesId != null,
                ),
            )
        }

    /** Other apps' rows as cards, each under its service's key (TvRows.provider) unless [source] names one. */
    fun fromWatchNext(rows: List<WatchNextRow>, texts: CardTexts, source: String? = null): List<ContinueCard> =
        rows.map { row ->
            val season = row.season?.toIntOrNull()
            val number = row.episode?.toIntOrNull()
            val episode = if (season != null || number != null) {
                texts.episode(season, number) + (row.episodeTitle?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            } else ""
            val remaining = if (row.durationMs > row.positionMs && row.positionMs > 0)
                texts.remaining((row.durationMs - row.positionMs + 59_999) / 60_000) else ""
            ContinueCard(
                key = "tv:" + row.id,
                source = source ?: com.kodyfin.home.tv.TvRows.provider(row.packageName),
                title = row.title,
                episode = episode,
                label = if (row.watchNextType == 1) texts.nextUp() else remaining,
                progress = row.progress,
                image = row.thumbnailUri ?: row.posterUri,
                lastActivity = row.lastEngagementMs,
                action = CardAction.TvRow(row.packageName, row.id),
                kind = com.kodyfin.home.tv.TvRows.kind(row.watchNextType),
            )
        }

    /**
     * The other apps' cards without the titles Kodyfin's own row already has: Jellyfin wins a
     * duplicate (a title the household watches on the server and also began elsewhere).
     */
    fun withoutDuplicates(kodyfin: List<ContinueCard>, others: List<ContinueCard>): List<ContinueCard> {
        val own = kodyfin.map { plain(it.title) }.toSet()
        return others.filter { plain(it.title) !in own }
    }

    /** A title compared plainly: no case, accents, punctuation or a trailing year. */
    fun plain(title: String): String =
        java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .lowercase()
            .replace(Regex("""\(\d{4}\)\s*$"""), "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()

    /** Kodyfin's landscape art (present.artwork): thumb, else backdrop, else an episode's still. */
    fun landscape(item: MediaItem, base: String, size: ImageSize = ImageSize.LANDSCAPE): String? {
        if (base.isEmpty()) return null
        val thumb = if (item.isEpisode) item.parentThumbItemId to item.parentThumbImageTag
        else item.id to item.imageTags["Thumb"]
        val backdrop = if (item.isEpisode) item.parentBackdropItemId to item.parentBackdropImageTags.firstOrNull()
        else item.id to item.backdropTags.firstOrNull()
        return when {
            thumb.first != null && thumb.second != null ->
                Routes.imageUrl(base, thumb.first!!, "Thumb", thumb.second!!, null, size)
            backdrop.first != null && backdrop.second != null ->
                Routes.imageUrl(base, backdrop.first!!, "Backdrop", backdrop.second!!, 0, size)
            item.isEpisode && item.imageTags["Primary"] != null ->
                Routes.imageUrl(base, item.id, "Primary", item.imageTags.getValue("Primary"), null, size)
            else -> null
        }
    }
}
