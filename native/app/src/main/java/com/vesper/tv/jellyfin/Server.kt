package com.vesper.tv.jellyfin

import android.content.Context
import com.vesper.tv.dev.Config
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.client.extensions.videoApi
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.SortOrder
import java.util.UUID

/** A card of a row: what Inicio draws and what the hero shows when the card has the focus. */
data class CardItem(
    val id: UUID,
    val title: String,
    val subtitle: String?,
    val overview: String?,
    /** The card's own picture at its drawn size (a poster, a still or a thumb). */
    val image: String?,
    /** The hero's full-screen backdrop, at 1920x1080. */
    val backdrop: String?,
    val progress: Float?,
    /** Whether OK plays it (a film or an episode; a series has no file of its own). */
    val playable: Boolean,
)

data class MediaRow(val title: String, val landscape: Boolean, val cards: List<CardItem>)

data class InicioData(val hero: CardItem?, val rows: List<MediaRow>)

/**
 * Jellyfin through the official SDK (1.9.4, the server's API 12.4.0): documented routes only, each
 * checked by native/tools/check_routes.py; reads only (every request goes through [Guard]).
 */
class Server(appContext: Context, val config: Config, http: OkHttpClient) {
    private val jellyfin = createJellyfin {
        // Inside the builder a bare `context` is its own property: name the app's apart, or it stays null
        // and the SDK throws "An Android context is required" (the TV, 7 December 2026)
        context = appContext.applicationContext
        clientInfo = ClientInfo(name = config.client, version = config.version)
        deviceInfo = DeviceInfo(id = config.deviceId, name = config.device)
        val factory = OkHttpFactory(http)
        apiClientFactory = factory
        socketConnectionFactory = factory
    }

    val api: ApiClient = jellyfin.createApi(baseUrl = config.server, accessToken = config.token)

    /** The header Media3 sends with a stream (the token stays out of every address). */
    val authorization: String
        get() = AuthorizationHeaderBuilder.buildHeader(config.client, config.version, config.deviceId, config.device,
            config.token)

    @Volatile
    private var userId: UUID? = null

    suspend fun userId(): UUID = userId ?: api.userApi.getCurrentUser().content.id.also { userId = it }

    /** Inicio's four Jellyfin rows, asked at once. */
    suspend fun inicio(titles: RowTitles): InicioData = coroutineScope {
        val user = userId()
        val images = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB)
        val fields = listOf(ItemFields.OVERVIEW)
        val resume = async {
            api.libraryApi.getResumeItems(
                userId = user, limit = 20, mediaTypes = listOf(MediaType.VIDEO), fields = fields,
                enableImageTypes = images, imageTypeLimit = 1, enableUserData = true,
            ).content.items
        }
        val nextUp = async {
            api.showApi.getNextUp(
                userId = user, limit = 20, fields = fields, enableImageTypes = images, imageTypeLimit = 1,
                enableUserData = true,
            ).content.items
        }
        val movies = async {
            api.libraryApi.getLatestMedia(
                userId = user, includeItemTypes = listOf(BaseItemKind.MOVIE), limit = 30, fields = fields,
                enableImageTypes = images, imageTypeLimit = 1,
            ).content
        }
        val series = async {
            api.libraryApi.getItems(
                userId = user, includeItemTypes = listOf(BaseItemKind.SERIES), recursive = true,
                sortBy = listOf(ItemSortBy.DATE_LAST_CONTENT_ADDED), sortOrder = listOf(SortOrder.DESCENDING),
                limit = 30, fields = fields, enableImageTypes = images, imageTypeLimit = 1,
                enableTotalRecordCount = false,
            ).content.items
        }
        val rows = listOf(
            MediaRow(titles.resume, landscape = true, resume.await().map { landscape(it) }),
            MediaRow(titles.nextUp, landscape = true, nextUp.await().map { landscape(it) }),
            MediaRow(titles.movies, landscape = false, movies.await().map { poster(it) }),
            MediaRow(titles.series, landscape = false, series.await().map { poster(it) }),
        ).filter { it.cards.isNotEmpty() }
        val hero = rows.firstNotNullOfOrNull { row -> row.cards.firstOrNull { it.backdrop != null } }
        InicioData(hero, rows)
    }

    /** One item, all its fields (media sources and streams, user data), for the player. */
    suspend fun item(id: UUID): BaseItemDto = api.libraryApi.getItem(itemId = id, userId = userId()).content

    /** The file as it is (static: no transcoding, nothing reported). */
    fun streamUrl(item: BaseItemDto, source: MediaSourceInfo): String =
        api.videoApi.getVideoStreamUrl(
            itemId = item.id, container = source.container, static = true, mediaSourceId = source.id,
        )

    fun imageUrl(itemId: UUID, type: ImageType, tag: String, width: Int, height: Int, blur: Int? = null): String =
        api.imageApi.getItemImageUrl(
            itemId = itemId, imageType = type, tag = tag, fillWidth = width, fillHeight = height, quality = 90,
            blur = blur,
        )

    /** The item's own backdrop, else its series'. */
    fun backdrop(item: BaseItemDto, width: Int = 1920, height: Int = 1080, blur: Int? = null): String? {
        item.backdropImageTags?.firstOrNull()?.let { return imageUrl(item.id, ImageType.BACKDROP, it, width, height, blur) }
        val parent = item.parentBackdropItemId ?: return null
        val tag = item.parentBackdropImageTags?.firstOrNull() ?: return null
        return imageUrl(parent, ImageType.BACKDROP, tag, width, height, blur)
    }

    private fun landscape(item: BaseItemDto): CardItem {
        val tags = item.imageTags.orEmpty()
        // An episode's Primary is its still (16:9); a film's is its poster, so a film takes its thumb
        // or its backdrop instead
        val still = if (item.type == BaseItemKind.EPISODE) tags[ImageType.PRIMARY] else null
        val picture = tags[ImageType.THUMB]?.let { imageUrl(item.id, ImageType.THUMB, it, LANDSCAPE_W, LANDSCAPE_H) }
            ?: still?.let { imageUrl(item.id, ImageType.PRIMARY, it, LANDSCAPE_W, LANDSCAPE_H) }
            ?: backdrop(item, LANDSCAPE_W, LANDSCAPE_H)
        val played = item.userData?.playedPercentage?.toFloat()?.div(100f)
        return CardItem(item.id, item.seriesName ?: item.name.orEmpty(), episodeLine(item), item.overview, picture,
            backdrop(item), played, playable(item))
    }

    private fun poster(item: BaseItemDto): CardItem {
        val tag = item.imageTags.orEmpty()[ImageType.PRIMARY]
        return CardItem(item.id, item.name.orEmpty(), item.productionYear?.toString(), item.overview,
            tag?.let { imageUrl(item.id, ImageType.PRIMARY, it, POSTER_W, POSTER_H) }, backdrop(item), null, playable(item))
    }

    private fun playable(item: BaseItemDto) = item.type == BaseItemKind.MOVIE || item.type == BaseItemKind.EPISODE ||
        item.type == BaseItemKind.VIDEO

    private fun episodeLine(item: BaseItemDto): String? {
        if (item.type != BaseItemKind.EPISODE) return item.productionYear?.toString()
        val season = item.parentIndexNumber
        val episode = item.indexNumber
        return listOfNotNull(if (season != null && episode != null) "T$season · E$episode" else null, item.name)
            .joinToString(" · ").ifBlank { null }
    }

    companion object {
        // Drawn sizes at 1080p with the focus's zoom (Inicio's cards: 252x142 dp and 132x198 dp at 2x)
        const val LANDSCAPE_W = 544
        const val LANDSCAPE_H = 306
        const val POSTER_W = 284
        const val POSTER_H = 426
    }
}

data class RowTitles(val resume: String, val nextUp: String, val movies: String, val series: String)
