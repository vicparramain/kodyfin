package com.kodyfin.home.jellyfin

import org.json.JSONArray
import org.json.JSONObject

/** The fields of a Jellyfin item (BaseItemDto) the launcher reads. */
data class MediaItem(
    val id: String,
    val type: String,
    val name: String = "",
    val seriesId: String? = null,
    val seriesName: String? = null,
    /** ParentIndexNumber: an episode's season. */
    val season: Int? = null,
    /** IndexNumber: an episode's number in its season. */
    val number: Int? = null,
    val runTimeTicks: Long = 0,
    /** When the server first listed the item: a next episode's arrival. */
    val dateCreated: String? = null,
    val productionYear: Int? = null,
    val user: UserData = UserData(),
    val imageTags: Map<String, String> = emptyMap(),
    val backdropTags: List<String> = emptyList(),
    val parentThumbItemId: String? = null,
    val parentThumbImageTag: String? = null,
    val parentBackdropItemId: String? = null,
    val parentBackdropImageTags: List<String> = emptyList(),
    val seriesPrimaryImageTag: String? = null,
    val providerIds: Map<String, String> = emptyMap(),
) {
    val isEpisode get() = type == "Episode"
    val isMovie get() = type == "Movie"

    companion object {
        fun from(o: JSONObject): MediaItem = MediaItem(
            id = o.str("Id") ?: "",
            type = o.str("Type") ?: "",
            name = o.str("Name") ?: "",
            seriesId = o.str("SeriesId"),
            seriesName = o.str("SeriesName"),
            season = o.int("ParentIndexNumber"),
            number = o.int("IndexNumber"),
            runTimeTicks = o.long("RunTimeTicks") ?: 0,
            dateCreated = o.str("DateCreated"),
            productionYear = o.int("ProductionYear"),
            user = o.optJSONObject("UserData")?.let { UserData.from(it) } ?: UserData(),
            imageTags = o.optJSONObject("ImageTags").strings(),
            backdropTags = o.optJSONArray("BackdropImageTags").strings(),
            parentThumbItemId = o.str("ParentThumbItemId"),
            parentThumbImageTag = o.str("ParentThumbImageTag"),
            parentBackdropItemId = o.str("ParentBackdropItemId"),
            parentBackdropImageTags = o.optJSONArray("ParentBackdropImageTags").strings(),
            seriesPrimaryImageTag = o.str("SeriesPrimaryImageTag"),
            providerIds = o.optJSONObject("ProviderIds").strings(),
        )

        /** The items of a query result ({Items: [...]}) or of a bare array. */
        fun list(result: Any?): List<MediaItem> {
            val array = when (result) {
                is JSONObject -> result.optJSONArray("Items")
                is JSONArray -> result
                else -> null
            } ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::from) }
                .filter { it.id.isNotEmpty() }
        }
    }
}

data class UserData(
    val played: Boolean = false,
    val positionTicks: Long = 0,
    val lastPlayedDate: String? = null,
    val playedPercentage: Double? = null,
) {
    companion object {
        fun from(o: JSONObject) = UserData(
            played = o.optBoolean("Played", false),
            positionTicks = o.long("PlaybackPositionTicks") ?: 0,
            lastPlayedDate = o.str("LastPlayedDate"),
            playedPercentage = if (o.has("PlayedPercentage") && !o.isNull("PlayedPercentage"))
                o.optDouble("PlayedPercentage") else null,
        )
    }
}

// Android's org.json gives "null" for an explicit null through optString: read nulls as absent
internal fun JSONObject.str(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

internal fun JSONObject.int(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

internal fun JSONObject.long(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

internal fun JSONObject?.strings(): Map<String, String> {
    if (this == null) return emptyMap()
    val found = LinkedHashMap<String, String>()
    for (key in keys()) str(key)?.let { found[key] = it }
    return found
}

internal fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { if (isNull(it)) null else optString(it).takeIf { s -> s.isNotEmpty() } }
}
