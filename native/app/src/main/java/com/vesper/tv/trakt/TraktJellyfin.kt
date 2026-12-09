package com.vesper.tv.trakt

import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.tmdb.TmdbRef
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Jellyfin as Trakt's side reads it (Kodyfin's jellyfin calls in traktservice.py and traktimport.py), through [Server]'s
 * reads: an item's kind, name, year, ids, numbers, the household's mark and when it was last watched; a series' DisplayOrder.
 */
object TraktJellyfin {
    /**
     * The SDK's dates are the device's wall time (its DateTimeSerializer and its UrlBuilder go through the system's zone):
     * as epoch seconds, and back.
     */
    fun epoch(date: LocalDateTime?): Long? = date?.atZone(ZoneId.systemDefault())?.toEpochSecond()

    fun date(epoch: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch), ZoneId.systemDefault())

    fun item(dto: BaseItemDto): JItem = JItem(
        id = dto.id,
        type = when (dto.type) {
            BaseItemKind.MOVIE -> JItem.Type.MOVIE
            BaseItemKind.SERIES -> JItem.Type.SERIES
            BaseItemKind.EPISODE -> JItem.Type.EPISODE
            else -> JItem.Type.OTHER
        },
        name = dto.name.orEmpty(),
        year = dto.productionYear?.takeIf { it > 0 },
        ids = TraktIds.ofJellyfin(dto.providerIds),
        seriesId = dto.seriesId,
        season = dto.parentIndexNumber,
        number = dto.indexNumber,
        numberEnd = dto.indexNumberEnd,
        played = dto.userData?.played == true,
        lastPlayed = epoch(dto.userData?.lastPlayedDate),
        displayOrder = dto.displayOrder,
        runtimeTicks = dto.runTimeTicks,
    )

    /**
     * Which server and user the catch-up's record is of (Kodyfin's serverindex.fingerprint): another one starts from
     * nothing. A digest, so the record holds neither the address nor the user's id.
     */
    fun source(server: String, user: UUID): String = MessageDigest.getInstance("SHA-256")
        .digest("$server|$user".toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

/** The import's reads ([ImportLibrary]) through [server], each after [pause], a hundred ids a request. */
class TraktLibrary(private val server: Server, private val pause: suspend () -> Unit) : ImportLibrary {
    override suspend fun items(ids: List<UUID>): List<JItem> = ids.chunked(IDS_A_REQUEST).flatMap { chunk ->
        pause()
        server.traktItems(chunk).map(TraktJellyfin::item)
    }

    override suspend fun episodes(seriesId: UUID): List<JItem> {
        pause()
        return server.traktEpisodes(seriesId).map(TraktJellyfin::item)
    }

    companion object {
        const val IDS_A_REQUEST = 100
    }
}

/**
 * The daily index as the import finds the library's titles ([ImportIndex]; DailyKeeper's [ServerIndex]): every copy that
 * shares a title's TMDb id, the one id the index keeps. A title Jellyfin knows by no TMDb id, or one Trakt names by none,
 * is not found: its plays wait, never marked by a guess.
 */
class TraktIndex(private val index: ServerIndex) : ImportIndex {
    override fun byIds(kind: Kind, ids: TraktIds): List<UUID> {
        val tmdb = ids.tmdb?.toIntOrNull() ?: return emptyList()
        val first = index.find(TmdbRef(kind, tmdb)) ?: return emptyList()
        return index.copies(first)
    }

    /** A series' newest arrival (the index's day of its newest episode), as text; "" for none. */
    override fun newest(copies: List<UUID>): String =
        copies.mapNotNull { index.entries[it]?.added?.takeIf { day -> day > 0 } }.maxOrNull()?.toString().orEmpty()
}
