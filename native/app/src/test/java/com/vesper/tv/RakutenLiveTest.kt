package com.vesper.tv

import com.vesper.tv.live.Channel
import com.vesper.tv.live.Group
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.Lineup
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Rakuten
import com.vesper.tv.live.TdtList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

/**
 * Rakuten TV's free channels (its listing, its programmes, the stream it gives), RTVE Play's and Mediaset Infinity's own
 * channels, and one channel per name across the sources: invented answers in the services' shapes, never one of theirs.
 */
class RakutenLiveTest {
    private fun channel(id: String, title: String, number: Int, tags: List<String>, language: String = "SPA",
                        adult: Boolean = false, programmes: String = "") = """
        {"type": "live_channels", "id": "$id", "numerical_id": $number, "title": "$title", "channel_number": $number,
         "classification": {"adult": $adult},
         "labels": {"tags": [${tags.joinToString(",") { "{\"name\": \"$it\"}" }}], "languages": [{"id": "$language"}]},
         "images": {"artwork": "https://images.example.invalid/$id.jpeg",
                    "artwork_negative": "https://images.example.invalid/$id-white.png"}
         ${if (programmes.isEmpty()) "" else ", \"live_programs\": [$programmes]"}}
    """

    private fun page(vararg channels: String, pages: Int = 1) = JSONObject("""
        {"data": [${channels.joinToString(",")}], "meta": {"pagination": {"page": 1, "total_pages": $pages}}}
    """)

    @Test
    fun rakutensChannelsInSpanishByTheirTags() {
        val first = page(
            channel("comedy-rt", "Comedia - Rakuten TV", 2, listOf("Películas")),
            channel("anime-one", "Anime Uno", 130, listOf("Anime", "Series")),
            channel("news-en", "World News", 910, listOf("Noticias"), language = "ENG"),
            channel("lounge", "Lounge", 539, listOf("Música"), language = "ZXX"),
            channel("faith", "Fe", 445, listOf("Religion")),
            channel("late", "Noches", 999, listOf("Entretenimiento"), adult = true),
            channel("untagged", "Sin etiqueta", 165, emptyList()),
            channel("crime-docs", "Crímenes", 790, listOf("Crime", "Entretenimiento")),
            pages = 2)
        val second = page(channel("comedy-rt", "Comedia - Rakuten TV", 2, listOf("Películas")),
            channel("kids", "Peques", 619, listOf("Infantil")))
        assertEquals(2, Rakuten.pages(first))
        val channels = Rakuten.lineup(listOf(first, second))
        // In Rakuten's numbering; English, the religious, the adult and the untagged left out; each once
        assertEquals(listOf("rakuten:comedy-rt", "rakuten:anime-one", "rakuten:lounge", "rakuten:kids", "rakuten:crime-docs"),
            channels.map { it.key })
        val comedy = channels.first()
        // Its own tail goes: its mark and its line say whose it is
        assertEquals("Comedia", comedy.name)
        assertEquals(Group.FILM, comedy.group)
        assertEquals(Origin.RAKUTEN, comedy.origin)
        assertNull(comedy.stream)
        assertEquals("https://images.example.invalid/comedy-rt-white.png", comedy.logo)
        // Anime before Series, crime among the series, music with no words kept
        assertEquals(Group.ANIME, channels[1].group)
        assertEquals(Group.MUSIC, channels[2].group)
        assertEquals(Group.SERIES, channels.last().group)
        assertEquals("rakuten:anime-one", Rakuten.key("anime-one"))
        assertEquals("anime-one", Rakuten.idOf("rakuten:anime-one"))
        assertNull(Rakuten.idOf("pluto:anime-one"))
    }

    @Test
    fun aGroupOffersEightAtMost() {
        val films = (1..12).map { channel("film-$it", "Cine $it", it, listOf("Películas")) }
        val channels = Rakuten.lineup(listOf(page(*films.toTypedArray())))
        assertEquals(Rakuten.PER_GROUP, channels.size)
        assertEquals("rakuten:film-1", channels.first().key)
    }

    @Test
    fun theGuideAsksForWholeHours() {
        val start = OffsetDateTime.parse("2026-12-09T20:42:10Z").toEpochSecond()
        val url = Rakuten.listing(2, start, start + 12 * 3600)
        assertTrue(url.startsWith(Rakuten.API + "live_channels?"))
        assertTrue("page=2" in url && "per_page=50" in url && "market_code=es" in url)
        // The listing refuses a start that is not on its hour
        assertTrue("epg_starts_at=2026-12-09T20%3A00%3A00.000Z" in url)
        assertTrue("epg_ends_at=2026-12-10T09%3A00%3A00.000Z" in url)
        assertFalse("epg_" in Rakuten.listing(1))
    }

    @Test
    fun programmesOfTheChannelsOffered() {
        val programmes = """
            {"title": "Una película", "subtitle": null, "description": "Dos hermanos cruzan el desierto.",
             "starts_at": "2026-12-09T21:00:01.000+01:00", "ends_at": "2026-12-09T22:30:00.000+01:00",
             "images": {"snapshot": "https://images.example.invalid/big.jpeg", "snapshot_webp": "https://images.example.invalid/small.webp"}},
            {"title": "Otra", "subtitle": "Capítulo 2", "description": "",
             "starts_at": "2026-12-09T22:30:01.000+01:00", "ends_at": "2026-12-09T23:00:00.000+01:00",
             "images": {"snapshot": null, "snapshot_webp": null}},
            {"title": "", "starts_at": "2026-12-09T23:00:01.000+01:00", "ends_at": "2026-12-09T23:30:00.000+01:00"}
        """
        val answer = page(channel("comedy-rt", "Comedia - Rakuten TV", 2, listOf("Películas"), programmes = programmes),
            channel("other", "Otro", 3, listOf("Películas"), programmes = programmes))
        val guide = Rakuten.programmes(listOf(answer), setOf("rakuten:comedy-rt"))
        assertEquals(setOf("rakuten:comedy-rt"), guide.keys)
        val shows = guide.getValue("rakuten:comedy-rt")
        // One with no title is no programme
        assertEquals(listOf("Una película", "Otra"), shows.map { it.title })
        assertEquals(OffsetDateTime.parse("2026-12-09T21:00:01+01:00").toEpochSecond(), shows[0].start)
        // Rakuten's smaller copy of a picture
        assertEquals("https://images.example.invalid/small.webp", shows[0].art)
        assertEquals("Dos hermanos cruzan el desierto.", shows[0].plot)
        assertNull(shows[1].art)
        assertEquals("Capítulo 2", shows[1].subtitle)
        assertNull(shows[1].plot)
    }

    @Test
    fun aStreamWithNoDrmOnly() {
        val body = JSONObject(Rakuten.streamBody("comedy-rt", "serial-1"))
        assertEquals("web:HLS-NONE:NONE", body.getString("player"))
        assertEquals("live_channels", body.getString("content_type"))
        assertEquals("comedy-rt", body.getString("content_id"))
        assertTrue(Rakuten.streamAddress().startsWith(Rakuten.API + "avod/streamings?"))
        val open = JSONObject("""{"data": {"stream_infos": [{"url": "https://stream.example.invalid/master.m3u8?x=1", "player": "x"}]}}""")
        assertEquals("https://stream.example.invalid/master.m3u8?x=1", Rakuten.stream(open))
        // One that names a licence or a DRM is never taken; nor one over plain HTTP
        assertNull(Rakuten.stream(JSONObject("""{"data": {"stream_infos": [{"url": "https://s.example.invalid/a.mpd", "license_url": "https://l.example.invalid"}]}}""")))
        assertNull(Rakuten.stream(JSONObject("""{"data": {"stream_infos": [{"url": "https://s.example.invalid/a.mpd", "drm": "widevine"}]}}""")))
        assertNull(Rakuten.stream(JSONObject("""{"data": {"stream_infos": [{"url": "http://s.example.invalid/a.m3u8"}]}}""")))
        assertNull(Rakuten.stream(JSONObject("""{"errors": [{"code": "exception"}]}""")))
    }

    @Test
    fun aChannelTwoSourcesCarryIsOfferedOnce() {
        val lineup = Lineup.of(1000, mapOf("tdt:somoscine" to "https://ztnr.rtve.es/ztnr/1.m3u8"),
            samsung = listOf(
                Channel("samsung:S1", "RTVE Somos Cine", Group.FILM, Origin.SAMSUNG, stream = "https://jmp2.uk/stvp-S1"),
                Channel("samsung:S2", "Comedia - Rakuten TV", Group.FILM, Origin.SAMSUNG, stream = "https://jmp2.uk/stvp-S2"),
                Channel("samsung:S3", "Cine del Oeste", Group.FILM, Origin.SAMSUNG, stream = "https://jmp2.uk/stvp-S3")),
            pluto = listOf(Channel("pluto:p1", "Cine del oeste", Group.FILM, Origin.PLUTO)),
            rakuten = listOf(Channel("rakuten:comedy-rt", "Comedia", Group.FILM, Origin.RAKUTEN)))
        val keys = LiveChannels.offered(lineup, emptyMap()).filter { it.group == Group.FILM }.map { it.key }
        // RTVE's own stream over Samsung's copy, Rakuten's own over Samsung's, Samsung's over Pluto's; then by source
        assertEquals(listOf("tdt:somoscine", "rakuten:comedy-rt", "samsung:S3"), keys)
        assertEquals("somoscine", LiveChannels.sameChannel(Channel("x", "RTVE Somos Cine", Group.FILM, Origin.SAMSUNG)))
        assertEquals("comedia", LiveChannels.sameChannel(Channel("x", "Comedia – Rakuten TV", Group.FILM, Origin.SAMSUNG)))
    }

    @Test
    fun rtvePlaysOwnChannelsByTheirListedNames() {
        val list = JSONObject("""
            {"countries": [{"name": "Spain", "ambits": [{"name": "Eventuales", "channels": [
              {"name": "Cuéntame (RTVE)", "options": [
                {"format": "m3u8", "url": "https://ztnr.rtve.es/ztnr/1.m3u8"},
                {"format": "m3u8", "url": "https://rtvelivestream.rtve.es/eventual/gofast/a.m3u8"}]},
              {"name": "Comedia (Mediaset Infinity)", "options": []}
            ]}]}]}
        """)
        val streams = TdtList.streams(list)
        assertEquals("https://ztnr.rtve.es/ztnr/1.m3u8", streams["tdt:cuentame"])
        val cuentame = LiveCatalog.BROADCASTERS.first { it.key == "tdt:cuentame" }
        assertEquals("Cuéntame", cuentame.name)
        assertEquals("Cuéntame (RTVE)", cuentame.listed)
        // Mediaset Infinity's own channels open in its app, on their live page, with TDTChannels' guide
        val comedia = LiveCatalog.APPS.first { it.key == "app:infinitycomedia" }
        assertEquals(listOf("tv.accedo.mitele_xdk"), comedia.packages)
        assertEquals("https://www.mediasetinfinity.es/directo/mitele-comedia/", comedia.link)
        assertEquals("app:infinitycomedia", LiveCatalog.guideIds(com.vesper.tv.live.GuideSource.TDT)["Mitele_Comedia.TV"])
        // Runtime's channels come through Samsung TV Plus
        assertTrue(LiveCatalog.SAMSUNG.any { it.id == "ESBD800004KU" })
    }
}
