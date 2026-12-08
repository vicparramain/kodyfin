package com.vesper.tv.live

import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Samsung TV Plus's free channels, through the GitHub copy of the community mirror (docs/live-tv.md: the home
 * network's DNS blocks the mirror's own host, i.mjh.nz): its line-up with each channel's stream slug, and its XMLTV.
 * The streams go through the mirror's redirect host ([REDIRECT_HOST]) to Samsung's partners; when the household's DNS
 * blocks that host too, Samsung's channels are quietly not offered ([reachable]). A channel with a licence (Widevine)
 * is never offered.
 */
object Samsung {
    const val CHANNELS = "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/.channels.json.gz"
    const val GUIDE = "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/es.xml.gz"
    const val REDIRECT_HOST = "jmp2.uk"
    const val NAME = "Samsung TV Plus"
    private const val REGION = "es"

    fun key(id: String) = "samsung:$id"

    /**
     * The picked channels ([LiveCatalog.SAMSUNG]) that the mirror lists for Spain today without a licence, in the
     * picks' order: each with its stream through the redirect host, the user agent the mirror names, its logo.
     */
    fun channels(json: JSONObject, picks: List<LiveCatalog.Picked> = LiveCatalog.SAMSUNG): List<Channel> {
        val slug = json.optString("slug").takeIf { "{id}" in it } ?: return emptyList()
        val agent = json.optJSONObject("headers")?.let { headers ->
            headers.keys().asSequence().firstOrNull { it.equals("user-agent", ignoreCase = true) }?.let { headers.optString(it) }
        }?.takeIf { it.isNotBlank() }
        val listed = json.optJSONObject("regions")?.optJSONObject(REGION)?.optJSONObject("channels") ?: return emptyList()
        return picks.mapNotNull { pick ->
            val channel = listed.optJSONObject(pick.id) ?: return@mapNotNull null
            if (channel.optString("license_url").isNotBlank()) return@mapNotNull null
            val name = channel.optString("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val key = key(pick.id)
            Channel(key, name, pick.group, Origin.SAMSUNG,
                stream = "https://$REDIRECT_HOST/" + slug.replace("{id}", pick.id),
                agent = agent,
                logo = channel.optString("logo").takeIf { it.startsWith("https://") },
                tone = LiveCatalog.toneOf(key))
        }
    }

    /**
     * Whether the redirect host resolved to a public address: a DNS that blocks it answers the machine itself
     * (127.0.0.1, 0.0.0.0) or a private address of its own block page.
     */
    fun reachable(addresses: List<InetAddress>): Boolean = addresses.any(::public)

    private fun public(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        return when (address) {
            // 100.64.0.0/10, the carriers' shared space
            is Inet4Address -> !(bytes[0].toInt() and 0xFF == 100 && bytes[1].toInt() and 0xC0 == 64) && bytes[0].toInt() != 0
            // fc00::/7, unique local
            is Inet6Address -> bytes[0].toInt() and 0xFE != 0xFC
            else -> true
        }
    }
}
