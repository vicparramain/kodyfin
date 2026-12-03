package com.kodyfin.home.merge

import com.kodyfin.home.jellyfin.ContinueWatching
import com.kodyfin.home.jellyfin.MediaItem
import com.kodyfin.home.jellyfin.UserData
import com.kodyfin.home.tv.WatchNextRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineTest {
    private val texts = object : CardTexts {
        override fun episode(season: Int?, number: Int?) = "T${season ?: "?"} E${number ?: "?"}"
        override fun nextUp() = "Siguiente"
        override fun remaining(minutes: Long) = "Quedan $minutes min"
    }

    private fun card(key: String, source: String, last: Long) =
        ContinueCard(key, source, key, "", "", 0, null, last, CardAction.TvRow("p", 0))

    @Test
    fun mergesByLastActivityKeepingEachRowsOrder() {
        val kodyfin = listOf(card("k1", "kodyfin", 900), card("k2", "kodyfin", 500), card("k3", "kodyfin", 0))
        val netflix = listOf(card("n1", "netflix", 700), card("n2", "netflix", 100))
        assertEquals(listOf("k1", "n1", "k2", "n2", "k3"), Timeline.merge(listOf(kodyfin, netflix)).map { it.key })
    }

    @Test
    fun aTieGoesToTheFirstRowAndTheLimitHolds() {
        val kodyfin = listOf(card("k1", "kodyfin", 500), card("k2", "kodyfin", 400))
        val netflix = listOf(card("n1", "netflix", 500))
        assertEquals(listOf("k1", "n1", "k2"), Timeline.merge(listOf(kodyfin, netflix)).map { it.key })
        assertEquals(listOf("k1", "n1"), Timeline.merge(listOf(kodyfin, netflix), limit = 2).map { it.key })
        assertEquals(emptyList<String>(), Timeline.merge(listOf(emptyList(), emptyList())).map { it.key })
    }

    @Test
    fun kodyfinCardsResumeOrOpenTheirSeries() {
        val minute = 60L * 10_000_000
        val episode = MediaItem("a".repeat(32), "Episode", name = "El faro", seriesId = "b".repeat(32), seriesName = "Orilla Norte",
            season = 2, number = 5, runTimeTicks = 52 * minute, user = UserData(positionTicks = 35 * minute),
            parentThumbItemId = "b".repeat(32), parentThumbImageTag = "tag1")
        val nextUp = episode.copy(id = "c".repeat(32), number = 6, user = UserData())
        val cards = Timeline.fromKodyfin(listOf(
            ContinueWatching.Entry(episode, false, "2026-11-29T20:00:00.0000000"),
            ContinueWatching.Entry(nextUp, true, ""),
        ), "https://jf.example", texts)
        val first = cards[0]
        assertEquals("Orilla Norte", first.title)
        assertEquals("T2 E5 · El faro", first.episode)
        assertEquals("Quedan 17 min", first.label)
        assertEquals(67, first.progress)
        assertEquals("https://jf.example/Items/${"b".repeat(32)}/Images/Thumb?tag=tag1&quality=90&fillWidth=480&fillHeight=270", first.image)
        assertEquals(CardAction.Kodyfin("a".repeat(32), 35 * minute, "b".repeat(32), true), first.action)
        assertEquals(1_795_982_400_000L, first.lastActivity)
        assertEquals("Siguiente", cards[1].label)
        assertEquals(0, cards[1].progress)
        assertEquals(0L, (cards[1].action as CardAction.Kodyfin).ticks)
    }

    @Test
    fun watchNextRowsCarryTheirEngagementTime() {
        val row = WatchNextRow(7, "com.netflix.ninja", 0, "Serie", episodeTitle = "Uno", season = "1", episode = "3",
            posterUri = "https://img/p.jpg", intentUri = "https://www.netflix.com/watch/1",
            lastEngagementMs = 1234, positionMs = 30 * 60_000, durationMs = 50 * 60_000)
        val card = Timeline.fromWatchNext(listOf(row), texts).single()
        assertEquals("T1 E3 · Uno", card.episode)
        assertEquals("Quedan 20 min", card.label)
        assertEquals(60, card.progress)
        assertEquals(1234L, card.lastActivity)
        assertEquals(CardAction.TvRow("com.netflix.ninja", 7), card.action)
        assertEquals("netflix", card.source)
        assertEquals("continue", card.kind)
        // Any other service keeps its package as its key, and a watchlist row says so
        val other = Timeline.fromWatchNext(listOf(row.copy(packageName = "es.example.tv", watchNextType = 3)), texts).single()
        assertEquals("es.example.tv", other.source)
        assertEquals("watchlist", other.kind)
    }

    @Test
    fun jellyfinWinsATitleBothHave() {
        val kodyfin = listOf(card("k1", "kodyfin", 500).copy(title = "Orilla Norte"))
        val others = listOf(
            card("p1", "primevideo", 900).copy(title = "orilla norte!"),
            card("p2", "primevideo", 800).copy(title = "Cobalto (2024)"),
            card("n1", "netflix", 700).copy(title = "Café"),
        )
        assertEquals(listOf("p2", "n1"), Timeline.withoutDuplicates(kodyfin, others).map { it.key })
        assertEquals("cafe", Timeline.plain("Café"))
        assertEquals("cobalto", Timeline.plain("Cobalto (2024)"))
        val merged = Timeline.merge(listOf(kodyfin, Timeline.withoutDuplicates(kodyfin, others)))
        assertEquals(listOf("p2", "n1", "k1"), merged.map { it.key })
    }

    @Test
    fun aFilmWithoutArtHasNoPicture() {
        assertNull(Timeline.landscape(MediaItem("m", "Movie"), "https://jf.example"))
        val film = MediaItem("m", "Movie", backdropTags = listOf("b1"))
        assertEquals("https://jf.example/Items/m/Images/Backdrop/0?tag=b1&quality=90&fillWidth=480&fillHeight=270",
            Timeline.landscape(film, "https://jf.example/"))
    }
}
