package com.vesper.tv

import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.music.PodcastDirectory
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * The pódcasts' own client's rule (jellyfin/Guard.kt's OutsideReads): Apple's directory (by its documented routes alone),
 * a feed, its artwork and its sound are read by GET alone, by HTTPS alone, as nobody (no name, password, cookie or token),
 * from a public address reached directly. Nothing leaves the computer: the last interceptor stands in for the network,
 * the feeds' hosts are invented and the public addresses are the ones kept for documentation.
 */
class OutsideReadsTest {
    private val feed = "https://feeds.example.org/podcast.xml"

    private fun verdict(method: String, url: String, vararg headers: String) =
        Guard.OutsideReads.verdict(method, url.toHttpUrl(), headers.toSet())

    @Test
    fun readsByHttpsAsNobody() {
        assertNull(verdict("GET", feed, "User-Agent", "Accept", "Accept-Encoding", "Range"))
        assertNull(verdict("GET", "https://audio.example.org/1.mp3", "Range"))
        // GET alone: not even HEAD
        for (method in listOf("HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")) assertNotNull(method, verdict(method, feed))
        assertNotNull(verdict("GET", "http://feeds.example.org/podcast.xml"))
        assertNotNull(verdict("GET", "https://someone@feeds.example.org/podcast.xml"))
        assertNotNull(verdict("GET", "https://someone:secret@feeds.example.org/podcast.xml"))
        for (header in listOf("Authorization", "authorization", "Proxy-Authorization", "Cookie", "X-Emby-Authorization",
                "X-Emby-Token", "X-MediaBrowser-Token")) {
            assertNotNull(header, verdict("GET", feed, "Accept", header))
        }
    }

    @Test
    fun applesDirectoryByItsDocumentedRoutesAlone() {
        // The client's own addresses (music/Podcast.kt's PodcastDirectory)
        assertNull(verdict("GET", PodcastDirectory.chartUrl()))
        assertNull(verdict("GET", PodcastDirectory.lookupUrl(listOf("1000000001", "1000000002"))))
        assertNull(verdict("GET", PodcastDirectory.searchUrl("historia de España")))
        assertNull(verdict("GET", "https://rss.applemarketingtools.com/api/v2/es/podcasts/top/100/podcasts.json"))
        // Anything else of Apple's directory: never
        for (url in listOf("https://itunes.apple.com/es/podcast/id1000000001", "https://itunes.apple.com/WebObjects/MZStore.woa/wa/viewPodcast",
                "https://itunes.apple.com/search/more", "https://ITUNES.apple.com/rss/toppodcasts/limit=25/json",
                "https://rss.marketingtools.apple.com/api/v2/es/music/most-played/25/songs.json",
                "https://rss.marketingtools.apple.com/api/v2/es/podcasts/top/25/podcasts.json/../../x")) {
            assertNotNull(url, verdict("GET", url))
        }
        // Apple's artwork, a feed and its sound on any host, by any path
        assertNull(verdict("GET", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts/ab/cd/ef/600x600bb.jpg"))
        assertNull(verdict("GET", "https://feeds.example.org/any/path/feed.rss?format=xml"))
    }

    @Test
    fun publicAddressesAlone() {
        val inside = listOf("10.0.0.22", "172.16.4.1", "172.31.255.254", "192.168.1.10", "::ffff:192.168.1.10", "127.0.0.1",
            "169.254.10.20", "100.64.0.1", "100.100.100.100", "100.127.255.254", "0.0.0.0", "0.1.2.3", "224.0.0.251",
            "239.255.255.250", "240.0.0.1", "255.255.255.255", "192.0.0.8", "198.18.0.1", "198.19.255.254",
            "::", "::1", "fe80::1", "fc00::1", "fd12:3456::1", "ff02::fb")
        for (address in inside) assertFalse(address, Guard.OutsideReads.public(InetAddress.getByName(address)))
        // The ranges' edges too: the shared space (100.64/10), the private 172.16/12, the benchmark's 198.18/15
        val outside = listOf("192.0.2.10", "198.51.100.7", "203.0.113.9", "100.63.255.254", "100.128.0.1", "172.32.0.1",
            "198.20.0.1", "2001:db8::10")
        for (address in outside) assertTrue(address, Guard.OutsideReads.public(InetAddress.getByName(address)))
        assertFalse(Guard.OutsideReads.public(null))
    }

    @Test
    fun directlyToAPublicAddress() {
        val far = InetAddress.getByName("203.0.113.9")
        assertNull(Guard.OutsideReads.reach(Proxy.NO_PROXY, far))
        assertNotNull(Guard.OutsideReads.reach(Proxy.NO_PROXY, InetAddress.getByName("192.168.1.10")))
        assertNotNull(Guard.OutsideReads.reach(Proxy.NO_PROXY, null))
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example.org", 8080))
        assertNotNull(Guard.OutsideReads.reach(proxy, far))
    }

    @Test
    fun theClientSendsOnlyWhatMayGo() {
        val asked = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Guard.OutsideReads)
            .addInterceptor { chain ->
                asked += "${chain.request().method} ${chain.request().url}"
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("<rss/>".toResponseBody(null)).build()
            }
            .build()
        client.newCall(Request.Builder().url(feed).header("User-Agent", "Vesper").build()).execute().use {
            assertEquals(200, it.code)
        }
        val refused = listOf(
            Request.Builder().url(feed).post("x".toRequestBody(null)).build(),
            Request.Builder().url("http://feeds.example.org/podcast.xml").build(),
            Request.Builder().url(feed).header("Cookie", "a=b").build(),
            Request.Builder().url(feed).header("Authorization", "Bearer x").build(),
            Request.Builder().url("https://someone:secret@feeds.example.org/podcast.xml").build(),
        )
        for (request in refused) {
            try {
                client.newCall(request).execute().close()
                fail("sent: ${request.method} ${request.url}")
            } catch (_: Guard.OutsideRefused) {
            }
        }
        assertEquals(listOf("GET $feed"), asked)
    }
}
