package com.vesper.tv.jellyfin

import com.vesper.tv.dev.DryRun
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidContentException
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * The marks a page and its menu set on a title, through the SDK (1.9.4's UserDataApi), each one of jellyfin/Guard.kt's
 * WRITES and checked by native/tools/check_routes.py: a favourite (Mi lista), a watched mark (and one at a play's date,
 * brought from Trakt), a like or a dislike. No user is named: the server takes the token's. Each returns the title's
 * user data as the server answers it, and throws when the server does not take it.
 */
object Marks {
    /** Mi lista's heart, Me encanta's favourite: POST or DELETE /UserFavoriteItems/{itemId}. */
    suspend fun favourite(api: ApiClient, id: UUID, on: Boolean): UserItemDataDto = kept(id, favourite = on) {
        (if (on) api.userDataApi.markFavoriteItem(itemId = id) else api.userDataApi.unmarkFavoriteItem(itemId = id)).content
    }

    /** Marcar como vista, or taken back: POST or DELETE /UserPlayedItems/{itemId} (the server dates it now). */
    suspend fun played(api: ApiClient, id: UUID, on: Boolean): UserItemDataDto = kept(id, played = on) {
        (if (on) api.userDataApi.markPlayedItem(itemId = id) else api.userDataApi.markUnplayedItem(itemId = id)).content
    }

    /**
     * A play brought from Trakt (trakt/TraktKeeper.kt): POST /UserPlayedItems/{itemId} with datePlayed, [at] in epoch
     * seconds. The SDK sends the device's wall time with its offset ("2026-11-29T19:21:00+01:00"), the same instant.
     */
    suspend fun playedOn(api: ApiClient, id: UUID, at: Long): UserItemDataDto = kept(id, played = true) {
        api.userDataApi.markPlayedItem(itemId = id,
            datePlayed = LocalDateTime.ofInstant(Instant.ofEpochSecond(at), ZoneId.systemDefault())).content
    }

    /**
     * Valorar: [likes] true (Me gusta, and Me encanta's like) or false (No me gusta), POST /UserItems/{itemId}/Rating with
     * likes; null takes the rating back, DELETE.
     */
    suspend fun likes(api: ApiClient, id: UUID, likes: Boolean?): UserItemDataDto = kept(id, likes = likes) {
        (if (likes == null) api.userDataApi.deleteUserItemRating(itemId = id)
        else api.userDataApi.updateUserItemRating(itemId = id, likes = likes)).content
    }

    /**
     * The dry run (dev/DryRun.kt) answers a mark in the Guard, unsent, with an empty 204, which the SDK cannot read as
     * user data: it throws InvalidContentException as it reads the answer. There the mark stands as asked, and the page
     * and the menu keep it: on the TV every watched mark of a dry run said «No se ha podido guardar en Jellyfin» and
     * went back (9 December 2026). The user data made up for it holds the mark asked for alone; nothing reads the rest.
     */
    private suspend fun kept(id: UUID, played: Boolean = false, favourite: Boolean = false, likes: Boolean? = null,
                             write: suspend () -> UserItemDataDto): UserItemDataDto =
        try {
            write()
        } catch (e: InvalidContentException) {
            if (!DryRun.on) throw e
            UserItemDataDto(playbackPositionTicks = 0, playCount = if (played) 1 else 0, isFavorite = favourite,
                likes = likes, played = played, key = "", itemId = id)
        }
}
