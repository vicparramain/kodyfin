package com.vesper.tv

import com.vesper.tv.music.Episode
import com.vesper.tv.music.EpisodeDay
import com.vesper.tv.music.FeedException
import com.vesper.tv.music.Heard
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastArt
import com.vesper.tv.music.PodcastDirectory
import com.vesper.tv.music.PodcastFeeds
import com.vesper.tv.music.PodcastKept
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pódcasts (music/Podcast.kt, PodcastFeeds.kt, PodcastStore.kt): a feed as Vesper reads it (RSS 2.0 with Apple's itunes:
 * tags, in the shapes two of Spain's top feeds had on 9 December 2026: RFC 822 and ISO dates, lengths in seconds and in
 * hh:mm:ss, notes in HTML), Apple's directory's answers (its chart, its lookup and its search, as they were that day), the
 * artwork's sizes, and what the device keeps. Everything here is invented: the podcasts, their ids, their feeds and hosts.
 */
class PodcastTest {
    private val itunes = "http://www.itunes.com/dtds/podcast-1.0.dtd"

    private fun feed(items: String, channelImage: String = "<itunes:image href=\"https://art.example.org/show.jpg\"/>") = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss xmlns:itunes="$itunes" xmlns:content="http://purl.org/rss/1.0/modules/content/" version="2.0">
          <channel>
            <title>La tertulia ficticia</title>
            <link>https://example.org/tertulia</link>
            <description><![CDATA[<p>Una tertulia <b>inventada</b> &amp; divertida.</p><p>Cada semana.</p>]]></description>
            <image><url>https://art.example.org/small.jpg</url><title>Otra cosa</title></image>
            <itunes:author>Radio Ficticia</itunes:author>
            $channelImage
            $items
          </channel>
        </rss>
    """.trimIndent()

    private fun item(title: String, guid: String?, date: String?, duration: String?, url: String, type: String? = "audio/mpeg",
                     image: String? = null, description: String? = null) = buildString {
        append("<item><title>$title</title>")
        guid?.let { append("<guid isPermaLink=\"false\">$it</guid>") }
        date?.let { append("<pubDate>$it</pubDate>") }
        duration?.let { append("<itunes:duration>$it</itunes:duration>") }
        image?.let { append("<itunes:image href=\"$it\"/>") }
        description?.let { append("<description>$it</description>") }
        append("<enclosure url=\"$url\" length=\"1000\"${type?.let { " type=\"$it\"" } ?: ""}/>")
        append("</item>")
    }

    private fun parse(text: String) = PodcastFeeds.parse(text.byteInputStream())

    private val madrid: ZoneId = ZoneId.of("Europe/Madrid")
    private fun at(text: String): Long = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun theChannelAndItsEpisodesAreRead() {
        val read = parse(feed(
            item("Episodio uno", "tertulia-1", "Sat, 05 Dec 2026 12:45:00 +0100", "00:53:15", "https://audio.example.org/1.mp3",
                image = "https://art.example.org/ep1.jpg",
                description = "<![CDATA[<p>Hablamos de <i>todo</i>&nbsp;un poco &#8212; y m&aacute;s.</p><p>Segunda parte.</p>]]>") +
                item("Episodio dos", "tertulia-2", "2026-12-09T01:35:16+01:00", "7310", "https://audio.example.org/2.m4a",
                    type = "audio/x-m4a", image = "https://art.example.org/show.jpg")))
        assertEquals("La tertulia ficticia", read.title)
        assertEquals("Radio Ficticia", read.author)
        assertEquals("Una tertulia inventada & divertida.\nCada semana.", read.summary)
        // itunes:image first, the RSS image's url only where it lacks
        assertEquals("https://art.example.org/show.jpg", read.cover)
        // Newest first
        assertEquals(listOf("tertulia-2", "tertulia-1"), read.episodes.map { it.id })
        val two = read.episodes[0]
        assertEquals(at("2026-12-09T01:35:16+01:00"), two.published)
        assertEquals(7310, two.seconds)
        assertEquals("audio/x-m4a", two.type)
        // The channel's own picture is no episode's own
        assertNull(two.cover)
        val one = read.episodes[1]
        assertEquals("Episodio uno", one.title)
        assertEquals(at("2026-12-05T12:45:00+01:00"), one.published)
        assertEquals(53 * 60 + 15, one.seconds)
        assertEquals("https://art.example.org/ep1.jpg", one.cover)
        assertEquals("https://audio.example.org/1.mp3", one.audio)
        assertEquals("Hablamos de todo un poco — y más.\nSegunda parte.", one.summary)
    }

    @Test
    fun plainHttpAndVideosAreLeftOut() {
        val read = parse(feed(
            item("Por http", "a", "Mon, 07 Dec 2026 08:00:00 GMT", "100", "http://audio.example.org/a.mp3") +
                item("Un vídeo", "b", "Mon, 07 Dec 2026 08:00:00 GMT", "100", "https://video.example.org/b.mp4", type = "video/mp4") +
                item("Sin tipo", "c", "Mon, 07 Dec 2026 08:00:00 GMT", "100", "https://audio.example.org/c.m4a?x=1", type = null) +
                item("Un PDF", "d", "Mon, 07 Dec 2026 08:00:00 GMT", "100", "https://example.org/d.pdf", type = "application/pdf") +
                item("Genérico", "e", "Mon, 07 Dec 2026 08:00:00 GMT", "100", "https://audio.example.org/e.mp3",
                    type = "application/octet-stream")))
        assertEquals(listOf("c", "e"), read.episodes.map { it.id })
    }

    @Test
    fun episodesWithoutGuidImageOrLengthStillCome() {
        val read = parse(feed(item("Sin nada", null, null, "00:00:00", "https://audio.example.org/x.mp3"), channelImage = ""))
        val only = read.episodes.single()
        // Its sound's address stands for its id; no date, no length, no picture of its own
        assertEquals("https://audio.example.org/x.mp3", only.id)
        assertEquals(0L, only.published)
        assertNull(only.seconds)
        assertNull(only.cover)
        // The channel's RSS image where it has no itunes:image
        assertEquals("https://art.example.org/small.jpg", read.cover)
    }

    @Test
    fun anOldestFirstFeedComesNewestFirstEachIdOnce() {
        val read = parse(feed(
            item("Uno", "1", "Thu, 01 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/1.mp3") +
                item("Dos", "2", "Thu, 08 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/2.mp3") +
                item("Sin fecha", "3", null, "60", "https://audio.example.org/3.mp3") +
                item("Tres", "4", "Thu, 15 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/4.mp3") +
                item("Tres otra vez", "4", "Thu, 15 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/4b.mp3")))
        assertEquals(listOf("Tres", "Dos", "Uno", "Sin fecha"), read.episodes.map { it.title })
    }

    @Test
    fun aFeedCutShortKeepsWhatCame() {
        val whole = feed(item("Uno", "1", "Thu, 01 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/1.mp3") +
            item("Dos", "2", "Thu, 08 Oct 2026 10:00:00 +0200", "60", "https://audio.example.org/2.mp3"))
        val cut = whole.substring(0, whole.indexOf("<item><title>Dos") + 30)
        assertEquals(listOf("1"), parse(cut).episodes.map { it.id })
    }

    @Test
    fun anythingElseIsNoFeed() {
        for (text in listOf("<html><body><p>Hola</p></body></html>", "no es XML", "")) {
            try {
                parse(text)
                fail("read as a feed: $text")
            } catch (_: FeedException) {
            }
        }
    }

    @Test
    fun aFeedFetchesNothingItNames() {
        val secret = File.createTempFile("vesper-podcast", ".txt").apply {
            writeText("palabras-que-no-deben-salir")
            deleteOnExit()
        }
        val text = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE rss [<!ENTITY fuera SYSTEM "${secret.toURI()}">]>
            <rss xmlns:itunes="$itunes" version="2.0"><channel><title>Antes &fuera; después</title>
            ${item("Uno", "1", null, "60", "https://audio.example.org/1.mp3")}
            </channel></rss>
        """.trimIndent()
        val read = try {
            parse(text)
        } catch (_: FeedException) {
            return
        }
        assertFalse(read.title.orEmpty().contains("palabras"))
    }

    @Test
    fun lengthsAsFeedsWriteThem() {
        val cases = mapOf("3195" to 3195, "53:15" to 3195, "00:53:15" to 3195, "1:02:03" to 3723, "3195.6" to 3196,
            " 45:00 " to 2700, "00:00:00" to null, "0" to null, "abc" to null, "" to null, "1:2:3:4" to null, "-5" to null,
            "99999999" to null)
        for ((text, seconds) in cases) {
            val read = parse(feed(item("X", "x", null, text, "https://audio.example.org/x.mp3"))).episodes.single()
            assertEquals("\"$text\"", seconds, read.seconds)
        }
    }

    @Test
    fun datesAsFeedsWriteThem() {
        val noon = at("2026-12-05T12:45:00+01:00")
        val same = listOf("Sat, 05 Dec 2026 12:45:00 +0100", "05 Dec 2026 11:45:00 GMT", "Sat, 5 Dec 2026 11:45:00 Z",
            "Mon, 05 Dec 2026 12:45:00 +0100", "Sat, 05 Dec 2026 06:45:00 EST", "sáb, 05 dic 2026 12:45:00 +0100",
            "Sat, 05 Dec 2026 12:45:00 +01:00", "2026-12-05T12:45:00+01:00", "2026-12-05T11:45:00Z",
            "2026-12-05T11:45:00.250Z", "Sat, 05 Dec 26 12:45:00 +0100")
        for (text in same) {
            val read = parse(feed(item("X", "x", text, "60", "https://audio.example.org/x.mp3"))).episodes.single()
            assertEquals(text, noon, read.published - read.published % 1000)
        }
        val noTime = parse(feed(item("X", "x", "Sat, 05 Dec 2026", "60", "https://audio.example.org/x.mp3"))).episodes.single()
        assertEquals(at("2026-12-05T00:00:00Z"), noTime.published)
        for (text in listOf("ayer", "32 Dec 2026 10:00:00 GMT", "2026-13-01")) {
            val read = parse(feed(item("X", "x", text, "60", "https://audio.example.org/x.mp3"))).episodes.single()
            assertEquals(text, 0L, read.published)
        }
    }

    @Test
    fun longNotesAreCutAtAWord() {
        val long = (1..800).joinToString(" ") { "palabra$it" }
        val read = parse(feed(item("X", "x", null, "60", "https://audio.example.org/x.mp3", description = long))).episodes.single()
        assertTrue(read.summary.length <= PodcastFeeds.SUMMARY_CHARS)
        assertTrue(read.summary.endsWith("…"))
        assertFalse(read.summary.removeSuffix("…").endsWith(" "))
    }

    // ----- Apple's directory ------------------------------------------------------------------------------------

    private fun chartEntry(id: String, name: String, genre: String?) = JSONObject().put("artistName", "Autor de $name")
        .put("id", id).put("name", name).put("kind", "podcasts")
        .put("artworkUrl100", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_$id.jpeg/100x100bb.png")
        .put("genres", JSONArray().apply { genre?.let { put(JSONObject().put("genreId", "1").put("name", it).put("url", "https://example.org/g")) } })
        .put("url", "https://example.org/podcast/$id")

    private fun result(id: Long, name: String, feed: String?, kind: String = "podcast", genre: String = "Comedia") = JSONObject()
        .put("wrapperType", "track").put("kind", kind).put("collectionId", id).put("trackId", id)
        .put("artistName", "Autor de $name").put("collectionName", name).put("trackName", name)
        .apply { feed?.let { put("feedUrl", it) } }
        .put("artworkUrl100", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_$id.jpeg/100x100bb.jpg")
        .put("artworkUrl600", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_$id.jpeg/600x600bb.jpg")
        .put("primaryGenreName", genre).put("genres", JSONArray().put(genre).put("Podcasts"))
        .put("trackCount", 120).put("country", "ESP")

    @Test
    fun theChartInItsOrder() {
        val chart = PodcastDirectory.chart(JSONObject().put("feed", JSONObject().put("title", "Top")
            .put("results", JSONArray().put(chartEntry("900001", "Primero", "Comedia")).put(chartEntry("900002", "Segundo", "Podcasts"))
                .put(chartEntry("no-digits", "Malo", null)).put(chartEntry("900001", "Repetido", null)))))
        assertEquals(listOf("900001", "900002"), chart.map { it.id })
        assertEquals("Comedia", chart[0].genre)
        // The directory's genre of every podcast says nothing
        assertNull(chart[1].genre)
    }

    @Test
    fun aLookupOrASearchKeepsHttpsFeedsAlone() {
        val found = PodcastDirectory.results(JSONObject().put("resultCount", 5).put("results", JSONArray()
            .put(result(900001, "Bueno", "https://feeds.example.org/bueno.xml"))
            .put(result(900002, "Por http", "http://feeds.example.org/http.xml"))
            .put(result(900003, "Sin feed", null))
            .put(result(900004, "Un episodio", "https://feeds.example.org/e.xml", kind = "podcast-episode"))
            .put(result(900005, "Genérico", "https://feeds.example.org/g.xml", genre = "Podcasts"))))
        assertEquals(listOf("900001", "900005"), found.map { it.id })
        val good = found[0]
        assertEquals("Bueno", good.title)
        assertEquals("Autor de Bueno", good.author)
        assertEquals("https://feeds.example.org/bueno.xml", good.feed)
        assertTrue(good.cover!!.endsWith("/600x600bb.jpg"))
        assertEquals("Comedia", good.genre)
        assertNull(found[1].genre)
    }

    @Test
    fun theChartTakesEachFeedFromTheLookup() {
        val chart = PodcastDirectory.chart(JSONObject().put("feed", JSONObject().put("results", JSONArray()
            .put(chartEntry("900002", "Segundo", "Historia")).put(chartEntry("900001", "Primero", "Comedia"))
            .put(chartEntry("900003", "Sin lookup", null)))))
        val looked = PodcastDirectory.results(JSONObject().put("results", JSONArray()
            .put(result(900001, "Primero", "https://feeds.example.org/1.xml"))
            .put(result(900002, "Segundo", "https://feeds.example.org/2.xml", genre = "Podcasts"))))
        val merged = PodcastDirectory.merge(chart, looked)
        assertEquals(listOf("900002", "900001"), merged.map { it.id })
        // The chart's genre where the lookup gives none
        assertEquals("Historia", merged[0].genre)
        assertEquals("https://feeds.example.org/2.xml", merged[0].feed)
    }

    @Test
    fun theDirectorysAddresses() {
        assertEquals("https://rss.marketingtools.apple.com/api/v2/es/podcasts/top/25/podcasts.json", PodcastDirectory.chartUrl())
        assertEquals("https://itunes.apple.com/lookup?id=1,22,333&country=ES&entity=podcast", PodcastDirectory.lookupUrl(listOf("1", "22", "333")))
        assertEquals("https://itunes.apple.com/search?media=podcast&entity=podcast&country=ES&limit=20&term=caf%C3%A9+con+le%C3%B1a",
            PodcastDirectory.searchUrl(" café con leña "))
    }

    @Test
    fun appleArtworkAtTheSizeDrawn() {
        val art = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_1.jpeg/600x600bb.jpg"
        assertTrue(PodcastArt.handles(art))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_1.jpeg/260x260bb.jpg", MusicParse.sized(art, 260))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Podcasts1/v4/aa/bb/cc/shots/mza_1.jpeg/480x480bb.jpg",
            MusicParse.sized(art.replace("600x600bb.jpg", "100x100bb.png"), 480))
        // A feed's own picture comes as it is
        assertFalse(PodcastArt.handles("https://art.example.org/show.jpg"))
        assertEquals("https://art.example.org/show.jpg", MusicParse.sized("https://art.example.org/show.jpg", 260))
    }

    // ----- what the device keeps ----------------------------------------------------------------------------------

    private val podcast = Podcast("900001", "La tertulia ficticia", "Radio Ficticia", "https://art.example.org/a.jpg",
        "https://feeds.example.org/a.xml", "Comedia")

    private fun episode(id: String) = Episode(id, "Episodio $id", 0L, 3600, "", null, "https://audio.example.org/$id.mp3")

    @Test
    fun keptAndReadAgain() {
        val kept = PodcastKept(listOf(podcast to 5L, podcast.copy(id = "900002", genre = null) to 4L),
            mapOf("900001|a" to Heard(60_000, 3_600_000, false, 9L), "900001|b" to Heard(3_590_000, 3_600_000, true, 8L)))
        val read = PodcastKept.read(kept.write())
        assertEquals(kept.followed, read.followed)
        assertEquals(kept.episodes, read.episodes)
        assertTrue(PodcastKept.read("no es JSON").followed.isEmpty())
        assertTrue(PodcastKept.read(null).episodes.isEmpty())
        // A podcast whose feed is not HTTPS is not read back
        val bad = JSONObject(kept.write()).apply { getJSONArray("followed").getJSONObject(0).put("feed", "http://x.example.org/f") }
        assertEquals(listOf("900002"), PodcastKept.read(bad.toString()).followed.map { it.first.id })
    }

    @Test
    fun heardToItsLastMinute() {
        val hour = 3_600_000L
        assertFalse(PodcastKept.heard(hour - 61_000, hour))
        assertTrue(PodcastKept.heard(hour - 60_000, hour))
        assertTrue(PodcastKept.heard(hour, hour))
        // A short one: its last tenth
        assertFalse(PodcastKept.heard(250_000, 300_000))
        assertTrue(PodcastKept.heard(271_000, 300_000))
        // Its length unknown, or not begun: never
        assertFalse(PodcastKept.heard(hour, 0))
        assertFalse(PodcastKept.heard(0, 30_000))
    }

    @Test
    fun resumedWhereItWasLeft() {
        assertEquals(0L, PodcastKept.resumeAt(null))
        assertEquals(0L, PodcastKept.resumeAt(Heard(10_000, 3_600_000, false, 1)))
        assertEquals(1_198_000L, PodcastKept.resumeAt(Heard(1_200_000, 3_600_000, false, 1)))
        assertEquals(0L, PodcastKept.resumeAt(Heard(3_590_000, 3_600_000, true, 1)))
    }

    @Test
    fun playPicksTheHalfHeardOneThenTheNewestNotHeard() {
        val episodes = listOf(episode("new"), episode("mid"), episode("old"), episode("older"))
        fun key(id: String) = PodcastKept.key(podcast.id, id)
        assertEquals("new", PodcastKept.next(podcast.id, episodes, emptyMap())?.id)
        assertEquals("mid", PodcastKept.next(podcast.id, episodes, mapOf(key("new") to Heard(3_600_000, 3_600_000, true, 1)))?.id)
        val halfway = mapOf(key("old") to Heard(600_000, 3_600_000, false, 3), key("older") to Heard(900_000, 3_600_000, false, 2),
            key("new") to Heard(5_000, 3_600_000, false, 4))
        assertEquals("old", PodcastKept.next(podcast.id, episodes, halfway)?.id)
        val all = episodes.associate { key(it.id) to Heard(3_600_000, 3_600_000, true, 1) }
        assertEquals("new", PodcastKept.next(podcast.id, episodes, all)?.id)
        assertNull(PodcastKept.next(podcast.id, emptyList(), emptyMap()))
    }

    @Test
    fun theNewestEpisodesAreKept() {
        val many = (1..(PodcastKept.MOST_EPISODES + 50)).associate { "900001|$it" to Heard(1, 2, false, it.toLong()) }
        val kept = PodcastKept.newest(many)
        assertEquals(PodcastKept.MOST_EPISODES, kept.size)
        assertTrue("900001|${PodcastKept.MOST_EPISODES + 50}" in kept)
        assertFalse("900001|1" in kept)
    }

    @Test
    fun anEpisodesDayAsItsLineSaysIt() {
        val now = at("2026-12-09T10:00:00+01:00")
        assertEquals(EpisodeDay.Today, EpisodeDay.of(at("2026-12-09T00:30:00+01:00"), now, madrid))
        assertEquals(EpisodeDay.Yesterday, EpisodeDay.of(at("2026-12-08T23:30:00+01:00"), now, madrid))
        assertEquals(EpisodeDay.Day(5, 12, null), EpisodeDay.of(at("2026-12-05T12:45:00+01:00"), now, madrid))
        assertEquals(EpisodeDay.Day(30, 11, 2025), EpisodeDay.of(at("2025-11-30T12:00:00+01:00"), now, madrid))
        assertNull(EpisodeDay.of(0L, now, madrid))
        assertNull(EpisodeDay.of(at("2026-12-20T12:00:00+01:00"), now, madrid))
    }
}
