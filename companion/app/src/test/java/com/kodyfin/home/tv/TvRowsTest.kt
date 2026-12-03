package com.kodyfin.home.tv

import com.kodyfin.home.merge.CardAction
import com.kodyfin.home.merge.ContinueCard
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvRowsTest {
    private val day = 24L * 3600 * 1000
    private val now = 400 * day

    private fun row(id: Long, title: String, last: Long, pkg: String = TvRows.NETFLIX, type: Int = 0,
                    position: Long = 0, duration: Long = 0, intent: String? = "https://www.netflix.com/watch/$id") =
        WatchNextRow(id, pkg, type, title, intentUri = intent, lastEngagementMs = last, positionMs = position, durationMs = duration)

    @Test
    fun netflixRowsTheLatestFirstOnePerTitle() {
        val rows = listOf(
            row(1, "Old", now - 10 * day),
            row(2, "New", now - day),
            row(3, "New", now - 2 * day), // the same title again
            row(4, "Other app", now, pkg = "com.example"),
            row(5, "Finished", now, position = 96, duration = 100),
            row(6, "Stale", now - 200 * day),
            row(7, "Watchlist", now, type = 3),
            row(8, "Nowhere to go", now, intent = null),
        )
        assertEquals(listOf(2L, 1L), TvRows.continueWatching(rows, TvRows.NETFLIX, now).map { it.id })
    }

    @Test
    fun everyServicesRowsTogetherTheLatestFirst() {
        val prime = "com.amazon.amazonvideo.livingroom"
        val rows = listOf(
            row(1, "Netflix old", now - 10 * day),
            row(2, "Prime new", now - day, pkg = prime),
            row(3, "atres", now - 3 * day, pkg = "com.example.atres"),
            row(4, "Mine", now, pkg = "com.kodyfin.home"),
            row(5, "Prime again", now - 2 * day, pkg = prime),
            row(6, "Prime third", now - 4 * day, pkg = prime),
        )
        val all = TvRows.continueWatchingAll(rows, now, exclude = setOf("com.kodyfin.home"), perApp = 2)
        assertEquals(listOf(2L, 5L, 3L, 1L), all.map { it.id }) // at most two of Prime's, none of ours
        assertEquals("primevideo", TvRows.provider(prime))
        assertEquals("com.example.atres", TvRows.provider("com.example.atres"))
        assertEquals("watchlist", TvRows.kind(3))
    }

    @Test
    fun youtubesRecommendedChannelBeforeItsOthers() {
        val channels = listOf(
            TvChannel(1, TvRows.YOUTUBE, "Tendencias", browsable = false),
            TvChannel(2, TvRows.YOUTUBE, "Recomendaciones", browsable = false),
            TvChannel(3, "com.example", "Recommended", browsable = true),
        )
        val programs = listOf(
            PreviewProgram(10, TvRows.YOUTUBE, 1, "t", intentUri = "x"),
            PreviewProgram(20, TvRows.YOUTUBE, 2, "low", intentUri = "x", weight = 1),
            PreviewProgram(21, TvRows.YOUTUBE, 2, "high", intentUri = "x", weight = 5),
            PreviewProgram(30, "com.example", 3, "e", intentUri = "x"),
        )
        val (channel, list) = TvRows.channelPrograms(channels, programs, TvRows.YOUTUBE)!!
        assertEquals(2L, channel.id)
        assertEquals(listOf(21L, 20L), list.map { it.id })
        // No recommended channel: the first one with programs
        val (fallback, _) = TvRows.channelPrograms(channels.take(1), programs, TvRows.YOUTUBE)!!
        assertEquals(1L, fallback.id)
        assertNull(TvRows.channelPrograms(channels, emptyList(), TvRows.YOUTUBE))
    }

    @Test
    fun theSummaryCountsWithoutTitles() {
        val summary = TvRows.summary(listOf(row(1, "Secret title", now)), emptyList(), emptyList())
        assertEquals("com.netflix.ninja: watchnext=1 channels=0 programs=0", summary)
    }

    @Test
    fun handoffNamesWhatKodyfinShowsAndLaunches() {
        val card = ContinueCard("tv:7", "netflix", "Serie", "T1 E3", "Quedan 20 min", 60, "https://img", 1234,
            CardAction.TvRow(TvRows.NETFLIX, 7))
        val kodyfinCard = card.copy(key = "jf:x", action = CardAction.Kodyfin("x", 0, "x", false))
        val json = Handoff.json(
            nowMs = 99, listingsGranted = true,
            apps = listOf(AppEntry(TvRows.NETFLIX, "Netflix", "banners/com.netflix.ninja.png", "banner")),
            continueCards = listOf(card, kodyfinCard),
            youtube = TvChannel(2, TvRows.YOUTUBE, "Recomendaciones", false) to
                listOf(PreviewProgram(21, TvRows.YOUTUBE, 2, "v", posterUri = "https://p", intentUri = "x", durationMs = 60_000,
                    author = "Canal")),
            system = mapOf("settings" to "com.android.tv.settings/.MainSettings"),
        )
        val parsed = JSONObject(json.toString())
        assertEquals(Handoff.VERSION, parsed.getInt("version"))
        assertEquals(1, parsed.getJSONArray("continue").length()) // Kodyfin's own cards are Kodyfin's
        val first = parsed.getJSONArray("continue").getJSONObject(0)
        assertEquals(7L, first.getLong("row"))
        assertEquals(1234L, first.getLong("last"))
        assertEquals("Recomendaciones", parsed.getJSONObject("youtube").getString("channel"))
        val video = parsed.getJSONObject("youtube").getJSONArray("items").getJSONObject(0)
        assertEquals(21L, video.getLong("row"))
        assertEquals("Canal", video.getString("author"))
        assertEquals("banners/com.netflix.ninja.png", parsed.getJSONArray("apps").getJSONObject(0).getString("image"))
        assertEquals("com.android.tv.settings/.MainSettings", parsed.getJSONObject("system").getString("settings"))
        assertTrue(Handoff.bannerFile("com.netflix.ninja").endsWith(".png"))
    }

    @Test
    fun theStatusTellsKodyfinTheCompanionSyncsByItself() {
        val json = JSONObject(Handoff.status(appVersion = "0.7.0", appCode = 8, background = true,
            sinceMs = 1_000, aliveMs = 2_000, syncedMs = 0).toString())
        // What kodyfin.apps.parse_status reads: the file's version, the companion's, and whether and how lately it syncs
        assertEquals(setOf("version", "app", "code", "background", "since", "alive", "synced"), json.keys().asSequence().toSet())
        assertEquals(Handoff.STATUS_VERSION, json.getInt("version"))
        assertEquals("0.7.0", json.getString("app"))
        assertEquals(8L, json.getLong("code"))
        assertTrue(json.getBoolean("background"))
        assertEquals(1_000L, json.getLong("since"))
        assertEquals(2_000L, json.getLong("alive"))
        assertEquals(0L, json.getLong("synced"))
        assertEquals("status.json", Handoff.STATUS_FILE)
        assertFalse(JSONObject(Handoff.status("0.7.0", 8, false, 1, 2, 3).toString()).getBoolean("background"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aBannerNameIsAPackageNameOnly() {
        Handoff.bannerFile("../../evil")
    }

    @Test(expected = IllegalArgumentException::class)
    fun aSmallBannerNameIsAPackageNameOnly() {
        Handoff.smallBannerFile("../../evil")
    }

    @Test
    fun eachAppHasABigBannerAndASmallCopyBesideIt() {
        assertEquals(listOf("banners/com.netflix.ninja.png" to Banners.Size(640, 360),
            "banners/com.netflix.ninja-small.png" to Banners.Size(352, 198)), Banners.of(TvRows.NETFLIX))
        // A package name holds no "-": no app's small copy is another app's banner
        val names = listOf(TvRows.NETFLIX, TvRows.YOUTUBE, "com.example.small").flatMap { Banners.of(it).map { (name, _) -> name } }
        assertEquals(names.size, names.toSet().size)
        assertTrue(Banners.of("com.example").all { (name, _) -> name.startsWith("banners/") && name.endsWith(".png") })
    }

    @Test
    fun aDrawingIsDrawnAgainOnlyWhenMissingOldOrAnotherSize() {
        val big = Banners.BIG
        // Missing, older than the app's update, unreadable, or at another size (0.6.0's 352x198 big one)
        assertTrue(Banners.stale(exists = false, modifiedMs = 0, appUpdatedMs = 10, drawn = null, wanted = big))
        assertTrue(Banners.stale(true, modifiedMs = 5, appUpdatedMs = 10, drawn = big, wanted = big))
        assertTrue(Banners.stale(true, modifiedMs = 20, appUpdatedMs = 10, drawn = null, wanted = big))
        assertTrue(Banners.stale(true, modifiedMs = 20, appUpdatedMs = 10, drawn = Banners.Size(352, 198), wanted = big))
        assertTrue(Banners.stale(true, modifiedMs = 20, appUpdatedMs = 10, drawn = big, wanted = Banners.SMALL))
        // Drawn since the app's last update, at its size: left alone
        assertFalse(Banners.stale(true, modifiedMs = 20, appUpdatedMs = 10, drawn = big, wanted = big))
        assertFalse(Banners.stale(true, modifiedMs = 20, appUpdatedMs = 10, drawn = Banners.SMALL, wanted = Banners.SMALL))
    }
}
