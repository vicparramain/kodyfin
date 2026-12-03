package com.kodyfin.home.jellyfin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutesTest {
    @Test
    fun seguirViendoAsksWhatKodyfinAsks() {
        val nextUp = Routes.nextUp("u1", "2025-11-30T00:00:00Z")
        assertEquals("/Shows/NextUp", nextUp.path)
        assertTrue(nextUp.target().contains("nextUpDateCutoff=2025-11-30T00%3A00%3A00Z"))
        assertTrue(nextUp.target().contains("enableRewatching=false"))
        val played = Routes.playedEpisodes("u1")
        assertTrue(played.target().contains("sortBy=DatePlayed%2CSortName"))
        assertTrue(played.target().contains("limit=100"))
        assertEquals("GET", Routes.resume("u1").method)
        assertEquals("POST", Routes.quickConnectInitiate().method)
        assertEquals("""{"Secret":"s"}""", Routes.authenticateWithQuickConnect("s").body)
    }

    @Test
    fun imagesAreResizedByTheServerAndCarryNoToken() {
        val url = Routes.imageUrl("https://jf.example/", "abc", "Thumb", "t1", null, ImageSize.LANDSCAPE)
        assertEquals("https://jf.example/Items/abc/Images/Thumb?tag=t1&quality=90&fillWidth=480&fillHeight=270", url)
        assertTrue(!url.contains("Token") && !url.contains("api_key"))
    }

    @Test
    fun theAuthorizationHeaderNamesTheDeviceAndOnlyThenTheToken() {
        val anonymous = Identity("Kodyfin Home", "Google TV Streamer", "dev1", "0.1.0")
        assertEquals("MediaBrowser Client=\"Kodyfin Home\", Device=\"Google TV Streamer\", DeviceId=\"dev1\", Version=\"0.1.0\"",
            anonymous.header())
        assertTrue(anonymous.copy(token = "tok").header().endsWith(", Token=\"tok\""))
        assertEquals("MediaBrowser Client=\"a b\", Device=\"x\", DeviceId=\"d\", Version=\"v\"",
            Identity("a,b", "\"x\"", "d", "v").header().replace("  ", " "))
    }

    @Test
    fun aFilmInTwoLibrariesShowsOnce() {
        fun film(id: String, tmdb: String?) =
            ContinueWatching.Entry(MediaItem(id, "Movie", providerIds = tmdb?.let { mapOf("Tmdb" to it) } ?: emptyMap()), false)
        val entries = listOf(film("hd", "603"), film("other", "604"), film("4k", "603"), film("unknown", null))
        assertEquals(listOf("hd", "other", "unknown"), SeguirViendo.oneCopyEach(entries).map { it.item.id })
    }

    @Test
    fun answersAreParsedByShape() {
        assertEquals(true, JellyfinClient.parse("true"))
        assertEquals(null, JellyfinClient.parse(" "))
        assertEquals("v", (JellyfinClient.parse("""{"a":"v"}""") as org.json.JSONObject).getString("a"))
    }
}
