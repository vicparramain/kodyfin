package com.kodyfin.home.jellyfin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO

/**
 * Against the real Jellyfin, only when the build passes -PkodyfinEnv=<kodyfin's .env>: the
 * Seguir viendo requests (GET), one resized image (GET, no token) and Quick Connect's start
 * (a request that expires unapproved: never approved here). Prints counts only: no address,
 * token, title or id.
 */
class LiveServerTest {
    private val env: Map<String, String> by lazy {
        val path = System.getProperty("kodyfin.env") ?: return@lazy emptyMap()
        File(path).takeIf { it.isFile }?.readLines()
            ?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") && "=" in it }
            ?.associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() } ?: emptyMap()
    }

    /** Kodyfin's dev tools' identity (tools/devenv.py), so the server sees the same device as ever. */
    private fun identity(token: String?) =
        Identity("kodyfin-dev", "kodyfin dev computer", env["JELLYFIN_DEVICE_ID"].orEmpty(), "0.1.0", token)

    @Test
    fun seguirViendoFromTheRealServer() {
        val base = env["JELLYFIN_URL"].orEmpty()
        val token = env["JELLYFIN_TOKEN"].orEmpty()
        assumeTrue("no -PkodyfinEnv", base.isNotEmpty() && token.isNotEmpty())
        val client = JellyfinClient(base, identity(token))
        val userId = client.get(Routes.me()).str("Id")!!
        val entries = SeguirViendo(client, userId).load()
        val series = entries.filter { it.item.isEpisode }.mapNotNull { it.item.seriesId }
        assertEquals("one card per series", series.size, series.toSet().size)
        val dated = entries.map { ContinueWatching.epochMillis(it.activity) }.filter { it > 0 }
        assertEquals("latest first", dated.sortedDescending(), dated)
        println("live: ${entries.size} cards (${entries.count { it.nextUp }} next, ${entries.count { it.item.isMovie }} films, " +
            "${dated.size} dated)")

        // One card's picture, as the TV would fetch it: public route, resized by the server
        val picture = entries.firstNotNullOfOrNull { com.kodyfin.home.merge.Timeline.landscape(it.item, base) }
        if (picture != null) {
            val connection = URL(picture).openConnection() as HttpURLConnection
            try {
                assertEquals(200, connection.responseCode)
                val image = connection.inputStream.use { ImageIO.read(it) }
                if (image != null) {
                    println("live: picture ${image.width}x${image.height} for a 480x270 fill")
                    assertTrue(image.width <= 480 + 1 && image.height <= 270 + 1)
                } else {
                    println("live: picture served as ${connection.contentType} (not decodable here)")
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    @Test
    fun quickConnectStartsWithoutAToken() {
        val base = env["JELLYFIN_URL"].orEmpty()
        assumeTrue("no -PkodyfinEnv", base.isNotEmpty())
        val client = JellyfinClient(base, identity(null))
        assertTrue(client.serverName().isNotEmpty())
        assumeTrue("Quick Connect is off", client.quickConnectEnabled())
        val code = client.initiate()
        assertEquals(6, code.code.length)
        assertFalse("nobody approved it", client.approved(code.secret))
        println("live: Quick Connect gave a ${code.code.length}-digit code; left unapproved")
    }
}
