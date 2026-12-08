package com.vesper.tv.jellyfin

import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.util.UUID

/**
 * The marks a page and its menu set on a title, through the SDK (1.9.4's UserDataApi), each one of jellyfin/Guard.kt's
 * WRITES and checked by native/tools/check_routes.py: a favourite (Mi lista), a watched mark, a like or a dislike. No
 * user is named: the server takes the token's. Each returns the title's user data as the server answers it, and throws
 * when the server does not take it.
 */
object Marks {
    /** Mi lista's heart, Me encanta's favourite: POST or DELETE /UserFavoriteItems/{itemId}. */
    suspend fun favourite(api: ApiClient, id: UUID, on: Boolean): UserItemDataDto =
        (if (on) api.userDataApi.markFavoriteItem(itemId = id) else api.userDataApi.unmarkFavoriteItem(itemId = id)).content

    /** Marcar como vista, or taken back: POST or DELETE /UserPlayedItems/{itemId} (the server dates it now). */
    suspend fun played(api: ApiClient, id: UUID, on: Boolean): UserItemDataDto =
        (if (on) api.userDataApi.markPlayedItem(itemId = id) else api.userDataApi.markUnplayedItem(itemId = id)).content

    /**
     * Valorar: [likes] true (Me gusta, and Me encanta's like) or false (No me gusta), POST /UserItems/{itemId}/Rating with
     * likes; null takes the rating back, DELETE.
     */
    suspend fun likes(api: ApiClient, id: UUID, likes: Boolean?): UserItemDataDto =
        (if (likes == null) api.userDataApi.deleteUserItemRating(itemId = id)
        else api.userDataApi.updateUserItemRating(itemId = id, likes = likes)).content
}
