package com.vesper.tv.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Rakuten TV's free live channels in Spain as its own web player reaches them, with no account (docs/live-tv.md, checked
 * 9 December 2026): the line-up and each channel's programmes from its public listing, and a channel's stream asked for
 * as it plays, as HLS with no DRM (the web player's "HLS-NONE"): Rakuten's own channels send their segments under
 * AES-128 with the key their playlist names, which any HLS player asks for as Rakuten's own player does, and its partners'
 * channels in the clear. The channels offered follow a rule over Rakuten's tags, in Spanish only. Pure but for [RakutenTv].
 */
object Rakuten {
    const val NAME = "Rakuten TV"
    const val API = "https://gizmo.rakuten.tv/v3/"
    /** Spain's market, the age classification Rakuten's web player sends there (another refused), the web's device. */
    private const val MARKET = "es"
    private const val CLASSIFICATION = 5
    private const val DEVICE = "web"
    /** The most the listing gives a page. */
    const val PER_PAGE = 50
    /** The stream as the web player asks for it: HLS, no DRM. */
    private const val PLAYER = "web:HLS-NONE:NONE"
    /** Channels a group offers at most, in Rakuten's numbering. */
    const val PER_GROUP = 8
    /** The languages offered: Spanish, and none (music with no words). */
    private val LANGUAGES = setOf("SPA", "ZXX")

    /**
     * Rakuten's tags by the words of their names to Directo's groups; a channel takes the first group any of its tags
     * maps to, in this order (an anime series is Anime's, a crime film Cine's).
     */
    val GROUPS: List<Pair<String, Group>> = listOf(
        "anime" to Group.ANIME,
        "infantil" to Group.KIDS, "kids" to Group.KIDS,
        "noticia" to Group.NEWS, "news" to Group.NEWS,
        "deporte" to Group.SPORT, "sport" to Group.SPORT,
        "musica" to Group.MUSIC, "music" to Group.MUSIC,
        "document" to Group.NATURE, "naturaleza" to Group.NATURE,
        "pelicula" to Group.FILM, "cine" to Group.FILM, "movie" to Group.FILM,
        "serie" to Group.SERIES, "crime" to Group.SERIES, "crimen" to Group.SERIES, "coreano" to Group.SERIES,
        "drama" to Group.SERIES,
        "entretenimiento" to Group.ENTERTAINMENT, "estilo de vida" to Group.ENTERTAINMENT, "reality" to Group.ENTERTAINMENT,
        "cocina" to Group.ENTERTAINMENT, "viaje" to Group.ENTERTAINMENT, "slow tv" to Group.ENTERTAINMENT,
    )

    /** Tags never offered, whatever else the channel is. */
    private val DENY = listOf("religion", "adult", "erotic", "+18")

    fun key(id: String) = "rakuten:$id"

    fun idOf(key: String): String? = key.removePrefix("rakuten:").takeIf { key.startsWith("rakuten:") && it.isNotEmpty() }

    /**
     * A page of the listing; with [guideFrom] and [guideTo] (seconds since the epoch) each channel's programmes between
     * them, the start on its hour as the listing asks (it refuses another).
     */
    fun listing(page: Int, guideFrom: Long? = null, guideTo: Long? = null): String {
        val base = "${API}live_channels?classification_id=$CLASSIFICATION&device_identifier=$DEVICE&locale=$MARKET" +
            "&market_code=$MARKET&page=$page&per_page=$PER_PAGE"
        if (guideFrom == null || guideTo == null) return base
        val from = guideFrom / 3600 * 3600
        val to = maxOf(from + 3600, (guideTo + 3599) / 3600 * 3600)
        return "$base&epg_starts_at=${encode(stamp(from))}&epg_ends_at=${encode(stamp(to))}"
    }

    /** How many pages the listing has, from its first. */
    fun pages(json: JSONObject): Int =
        json.optJSONObject("meta")?.optJSONObject("pagination")?.optInt("total_pages", 1)?.coerceIn(1, 20) ?: 1

    /**
     * The channels offered from the listing's pages: in Spanish (or with no words), never one Rakuten rates adult or
     * tags as one of [DENY], each in the group of its first tag that maps to one, [PER_GROUP] a group at most in Rakuten's
     * numbering; its name without Rakuten's own tail ("Comedia - Rakuten TV" is "Comedia": its mark and line say whose),
     * its logo the white one Rakuten draws over its pictures.
     */
    fun lineup(pages: List<JSONObject>): List<Channel> {
        val found = pages.flatMap { page -> objects(page.optJSONArray("data")) }
            .filter { it.optString("type", "live_channels") == "live_channels" && it.optString("id").isNotEmpty() }
            .distinctBy { it.optString("id") }
            .sortedBy { it.optInt("channel_number", Int.MAX_VALUE) }
        val counts = HashMap<Group, Int>()
        return found.mapNotNull { channel ->
            val id = channel.optString("id")
            val name = cleanName(channel.optString("title")).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (channel.optJSONObject("classification")?.optBoolean("adult") == true) return@mapNotNull null
            val labels = channel.optJSONObject("labels")
            val languages = objects(labels?.optJSONArray("languages")).map { it.optString("id").uppercase() }
            if (languages.isNotEmpty() && languages.none { it in LANGUAGES }) return@mapNotNull null
            val tags = objects(labels?.optJSONArray("tags")).map { it.optString("name") }
            val group = groupOf(tags) ?: return@mapNotNull null
            val count = counts[group] ?: 0
            if (count >= PER_GROUP) return@mapNotNull null
            counts[group] = count + 1
            val key = key(id)
            val images = channel.optJSONObject("images")
            val logo = listOf("artwork_negative", "artwork_negative_webp").firstNotNullOfOrNull { kind ->
                images?.optString(kind)?.takeIf { it.startsWith("https://") }
            }
            Channel(key, name, group, Origin.RAKUTEN, logo = logo, tone = LiveCatalog.toneOf(key))
        }
    }

    /** A channel's group by its tags; none for one denied, or whose tags map to nothing. */
    fun groupOf(tags: List<String>): Group? {
        val folded = tags.map { Genres.fold(it).trim() }.filter { it.isNotEmpty() }
        if (folded.any { tag -> DENY.any { it in tag } }) return null
        return GROUPS.firstOrNull { (word, _) -> folded.any { word in it } }?.second
    }

    /** "Comedia - Rakuten TV" is "Comedia"; any other name as it is. */
    fun cleanName(name: String): String =
        name.trim().replace(Regex("""\s*[-–—|]\s*Rakuten TV$""", RegexOption.IGNORE_CASE), "").trim()

    /**
     * The programmes of the listing's pages, for the channels [wanted] (their keys): each one's times, title, episode, plot
     * and picture (Rakuten's smaller copy of it), in order.
     */
    fun programmes(pages: List<JSONObject>, wanted: Set<String>): Map<String, List<Programme>> {
        val out = LinkedHashMap<String, List<Programme>>()
        for (channel in pages.flatMap { objects(it.optJSONArray("data")) }) {
            val key = key(channel.optString("id").takeIf { it.isNotEmpty() } ?: continue)
            if (key !in wanted || key in out) continue
            out[key] = Schedule.tidy(objects(channel.optJSONArray("live_programs")).mapNotNull { item ->
                val start = time(item.optString("starts_at")) ?: return@mapNotNull null
                val stop = time(item.optString("ends_at")) ?: return@mapNotNull null
                val title = Xmltv.clean(text(item, "title")).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val subtitle = Xmltv.clean(text(item, "subtitle")).takeIf { it.isNotEmpty() && !title.contains(it, ignoreCase = true) }
                val images = item.optJSONObject("images")
                val art = listOf("snapshot_webp", "snapshot").firstNotNullOfOrNull { kind ->
                    images?.let { text(it, kind) }?.takeIf { it.startsWith("https://") }
                }
                Programme(start, stop, title, subtitle, text(item, "description").takeIf { it.isNotBlank() }?.let(Xmltv::plot),
                    art = art)
            })
        }
        return out
    }

    /** Where a channel's stream is asked for (a POST of [streamBody]). */
    fun streamAddress(): String = "${API}avod/streamings?classification_id=$CLASSIFICATION&device_identifier=$DEVICE" +
        "&device_stream_audio_quality=2.0&device_stream_hdr_type=NONE&device_stream_video_quality=FHD" +
        "&disable_dash_legacy_packages=false&locale=$MARKET&market_code=$MARKET"

    /** What asks for a channel's stream: HLS with no DRM, Spanish sound, no subtitles; [serial] this run's own device. */
    fun streamBody(id: String, serial: String): String = JSONObject()
        .put("audio_language", "SPA").put("audio_quality", "2.0").put("classification_id", CLASSIFICATION)
        .put("content_id", id).put("content_type", "live_channels").put("device_serial", serial).put("player", PLAYER)
        .put("strict_video_quality", false).put("subtitle_language", "MIS").put("video_type", "stream")
        .toString()

    /** The stream Rakuten answered with: its HLS over HTTPS, never one that names a licence (DRM). */
    fun stream(answer: JSONObject): String? {
        val infos = answer.optJSONObject("data")?.optJSONArray("stream_infos") ?: return null
        return objects(infos).firstNotNullOfOrNull { info ->
            if (info.optString("license_url").isNotBlank() || (info.has("drm") && !info.isNull("drm"))) return@firstNotNullOfOrNull null
            info.optString("url").takeIf { it.startsWith("https://") }
        }
    }

    private fun objects(array: JSONArray?): List<JSONObject> = (0 until (array?.length() ?: 0)).mapNotNull { array!!.optJSONObject(it) }

    /** A string field, "" when missing or null (org.json's optString gives "null" for a JSON null). */
    private fun text(json: JSONObject, key: String): String = if (json.isNull(key)) "" else json.optString(key).trim()

    private fun time(text: String?): Long? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }

    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'.000Z'").withZone(ZoneOffset.UTC)

    private fun stamp(epoch: Long): String = STAMP.format(Instant.ofEpochSecond(epoch))

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")
}

/**
 * Rakuten TV's requests: the listing's pages and a channel's stream. No account, no cookie; the device serial is made
 * anew for each run of Vesper and never kept. A stream's address is never logged (it carries Rakuten's ad parameters).
 */
object RakutenTv {
    private const val AGENT = "Vesper"
    private val serial: String by lazy { UUID.randomUUID().toString().replace("-", "") }
    private val JSON = "application/json".toMediaType()

    /** Every page of the listing (the line-up), or with a window each channel's programmes in it too. */
    suspend fun listing(http: OkHttpClient, guideFrom: Long? = null, guideTo: Long? = null,
                        between: suspend () -> Unit = {}): List<JSONObject> = withContext(Dispatchers.IO) {
        val first = get(http, Rakuten.listing(1, guideFrom, guideTo))
        val pages = arrayListOf(first)
        for (page in 2..Rakuten.pages(first)) {
            between()
            pages += get(http, Rakuten.listing(page, guideFrom, guideTo))
        }
        pages
    }

    /** A channel's stream as it plays, asked for anew each time. */
    suspend fun stream(http: OkHttpClient, id: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(Rakuten.streamAddress()).header("User-Agent", AGENT).header("Accept", "application/json")
            .post(Rakuten.streamBody(id, serial).toRequestBody(JSON)).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Rakuten TV answered ${response.code}")
            Rakuten.stream(JSONObject(response.body?.string().orEmpty())) ?: throw IOException("Rakuten TV gave no open stream")
        }
    }

    private fun get(http: OkHttpClient, url: String): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Rakuten TV answered ${response.code}")
            return JSONObject(response.body?.string().orEmpty())
        }
    }
}
