package com.vesper.tv.live

import org.json.JSONObject
import java.net.URI

/**
 * TDTChannels' public list (https://www.tdtchannels.com/lists/tv.json), which carries only the broadcasters' own
 * stream addresses: read for the channels Vesper offers ([LiveCatalog.BROADCASTERS]), never for any other.
 */
object TdtList {
    const val URL = "https://www.tdtchannels.com/lists/tv.json"

    /**
     * Each curated channel's stream as the list has it today: the first HLS option on one of its hosts, in its hosts'
     * order, over HTTPS. A channel the list renamed, or whose stream moved to another host, is left out.
     */
    fun streams(json: JSONObject, picks: List<LiveCatalog.Broadcast> = LiveCatalog.BROADCASTERS): Map<String, String> {
        // Each channel by its name in the list (RTVE Play's own are "Cuéntame (RTVE)" there)
        val wanted = picks.associateBy { it.listed }
        // Each wanted name's HLS addresses, in the list's order (a channel may be listed in more than one ambit)
        val found = HashMap<String, MutableList<String>>()
        val countries = json.optJSONArray("countries") ?: return emptyMap()
        for (c in 0 until countries.length()) {
            val country = countries.optJSONObject(c) ?: continue
            if (country.optString("name") != "Spain") continue
            val ambits = country.optJSONArray("ambits") ?: continue
            for (a in 0 until ambits.length()) {
                val channels = ambits.optJSONObject(a)?.optJSONArray("channels") ?: continue
                for (i in 0 until channels.length()) {
                    val channel = channels.optJSONObject(i) ?: continue
                    val name = channel.optString("name")
                    if (name !in wanted) continue
                    val options = channel.optJSONArray("options") ?: continue
                    for (o in 0 until options.length()) {
                        val option = options.optJSONObject(o) ?: continue
                        if (option.optString("format") != "m3u8") continue
                        val url = option.optString("url")
                        if (url.startsWith("https://")) found.getOrPut(name) { mutableListOf() }.add(url)
                    }
                }
            }
        }
        val streams = LinkedHashMap<String, String>()
        for (pick in picks) {
            val urls = found[pick.listed] ?: continue
            for (host in pick.hosts) {
                val url = urls.firstOrNull { hostOf(it) == host } ?: continue
                streams[pick.key] = url
                break
            }
        }
        return streams
    }

    private fun hostOf(url: String): String? = runCatching { URI(url).host?.lowercase() }.getOrNull()
}
