package com.vesper.tv.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Pluto TV's own endpoints, anonymous, as Kodyfin's En directo used them (kodyfin/livetv.py, git
 * 47b5d6d): boot's session token, the channels service it names, and a channel's stitched HLS with
 * the token alone in its address. Boot also answers with the network's city and rough coordinates:
 * never kept, never logged; nor the token, nor a stream's address. Pluto refuses a user agent naming
 * Kodi: Vesper's is "vesper".
 */
object Pluto {
    const val AGENT = "vesper"
    private const val BOOT = "https://boot.pluto.tv/v4/start"
    private const val CHANNELS_SERVICE = "https://service-channels.clusters.pluto.tv"
    private const val STREAM = "https://ipv4.pluto.tv/api/tn/video/playout/v2/stitch/hls/channel/%s/master.m3u8" +
        "?jwt=%s&includeExtendedEvents=true"
    private val APP = mapOf(
        "appName" to "web", "appVersion" to "9.20.0", "deviceVersion" to "122.0.0", "deviceModel" to "web",
        "deviceMake" to "chrome", "deviceType" to "web", "clientModelNumber" to "1.0.0", "serverSideAds" to "false",
        "drmCapabilities" to "", "blockingMode" to "", "notificationVersion" to "1", "appLaunchCount" to "",
        "lastAppLaunchDate" to "", "DNT" to "0",
    )

    class Session(val token: String, val channels: String) {
        override fun toString() = "Session(token hidden)"
    }

    data class Channel(val id: String, val name: String, val number: Int)

    suspend fun boot(http: OkHttpClient): Session = withContext(Dispatchers.IO) {
        val url = BOOT.toHttpUrl().newBuilder().apply {
            APP.forEach { (key, value) -> addQueryParameter(key, value) }
            addQueryParameter("clientID", UUID.randomUUID().toString().replace("-", ""))
            addQueryParameter("clientTime", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.000'Z'", Locale.ROOT)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date()))
        }.build()
        val json = get(http, url.toString(), null)
        val token = json.optString("sessionToken").ifEmpty { throw IOException("Pluto TV: no session") }
        val channels = json.optJSONObject("servers")?.optString("channels")?.takeIf { it.startsWith("https://") }
            ?: CHANNELS_SERVICE
        Session(token, channels.trimEnd('/'))
    }

    suspend fun channels(http: OkHttpClient, session: Session): List<Channel> = withContext(Dispatchers.IO) {
        val json = get(http, session.channels + "/v2/guide/channels?channelIds=&offset=0&limit=1000&sort=number%3Aasc",
            "Bearer " + session.token)
        val data = json.optJSONArray("data") ?: return@withContext emptyList()
        (0 until data.length()).mapNotNull { index ->
            val channel = data.optJSONObject(index) ?: return@mapNotNull null
            val id = channel.optString("id")
            if (id.isEmpty() || channel.optBoolean("plutoOfficeOnly") || !channel.optBoolean("isStitched", true)) null
            else Channel(id, channel.optString("name").trim(), channel.optInt("number"))
        }
    }

    fun stream(channel: Channel, session: Session): String =
        STREAM.format(URLEncoder.encode(channel.id, "UTF-8"), URLEncoder.encode(session.token, "UTF-8"))

    private fun get(http: OkHttpClient, url: String, authorization: String?): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "application/json")
            .apply { authorization?.let { header("Authorization", it) } }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Pluto TV answered ${response.code}")
            return JSONObject(response.body?.string().orEmpty())
        }
    }
}
