package com.vesper.tv

import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Genre
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.GuideFile
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.Lineup
import com.vesper.tv.live.Origin
import com.vesper.tv.live.PlutoGuide
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Samsung
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * Samsung TV Plus's mirror, Pluto TV's channels and timelines, the favourites and what the keeper writes: invented
 * answers in the services' shapes (never one of their real answers, and nothing of Pluto's boot).
 */
class LiveSourcesTest {
    @Test
    fun samsungsPickedFreeChannels() {
        val mirror = JSONObject("""
            {"slug": "stvp-{id}", "headers": {"user-agent": "test-agent/1.0"}, "regions": {
              "gb": {"channels": {"ES3200001F1": {"name": "Not this one"}}},
              "es": {"name": "Spain", "channels": {
                "ES3200001F1": {"name": "Naturaleza", "logo": "https://logos.example.invalid/n.png", "group": "Documentales", "license_url": ""},
                "ES260000968": {"name": "Noticias del mundo", "logo": "http://logos.example.invalid/plain.png"},
                "ES400002P5": {"name": "Una serie", "license_url": "https://licence.example.invalid/drm"},
                "ES999999999": {"name": "Nobody chose it"}
              }}}}
        """.trimIndent())
        val channels = Samsung.channels(mirror)
        // In the picks' order; the one with a licence (Widevine) never, nor one nobody picked
        assertEquals(listOf("samsung:ES260000968", "samsung:ES3200001F1"), channels.map { it.key })
        val nature = channels.first { it.key == "samsung:ES3200001F1" }
        assertEquals("https://jmp2.uk/stvp-ES3200001F1", nature.stream)
        assertEquals("test-agent/1.0", nature.agent)
        assertEquals(Group.NATURE, nature.group)
        assertEquals(Origin.SAMSUNG, nature.origin)
        assertEquals("https://logos.example.invalid/n.png", nature.logo)
        // A logo over plain HTTP is none
        assertNull(channels.first { it.key == "samsung:ES260000968" }.logo)
        assertEquals(emptyList<Channel>(), Samsung.channels(JSONObject("""{"regions": {}}""")))
    }

    @Test
    fun samsungOnlyWhereItsRedirectResolves() {
        fun at(vararg bytes: Int) = InetAddress.getByAddress(bytes.map { it.toByte() }.toByteArray())
        // A DNS that blocks it answers the machine itself, nothing, or a block page at home
        assertFalse(Samsung.reachable(listOf(at(127, 0, 0, 1))))
        assertFalse(Samsung.reachable(listOf(at(0, 0, 0, 0))))
        assertFalse(Samsung.reachable(listOf(at(192, 168, 1, 10))))
        assertFalse(Samsung.reachable(listOf(at(100, 64, 0, 1))))
        assertFalse(Samsung.reachable(emptyList()))
        assertTrue(Samsung.reachable(listOf(at(0, 0, 0, 0), at(203, 0, 113, 7))))
        assertFalse(Samsung.reachable(listOf(at(0xfd, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))))
        assertTrue(Samsung.reachable(listOf(at(0x20, 0x01, 0x0d, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))))
    }

    private val categories = JSONObject("""
        {"data": [
          {"name": "Novedades en Pluto TV", "channelIDs": ["c1", "c2", "c3"]},
          {"name": "Películas", "channelIDs": ["c1", "c2", "c3", "c4", "c5", "c6", "c7"]},
          {"name": "Anime", "channelIDs": ["c8"]},
          {"name": "Series de crímenes", "channelIDs": ["c1", "c9"]},
          {"name": "Cosas sueltas", "channelIDs": ["c10"]}
        ]}
    """.trimIndent())

    private fun plutoChannel(id: String, name: String, number: Int, extra: String = "") =
        """{"id": "$id", "name": "$name", "number": $number, "isStitched": true$extra,
           "images": [{"type": "featuredImage", "url": "https://images.example.invalid/f.jpg"},
                      {"type": "colorLogoPNG", "url": "https://images.example.invalid/$id.png"}]}"""

    @Test
    fun plutosChannelsByCategory() {
        val channels = JSONObject("""{"data": [
            ${plutoChannel("c2", "Cine dos", 2)}, ${plutoChannel("c1", "Cine uno", 1)}, ${plutoChannel("c3", "Cine tres", 3)},
            ${plutoChannel("c4", "Cine cuatro", 4)}, ${plutoChannel("c5", "Cine erótico", 5)}, ${plutoChannel("c6", "Cine seis", 6)},
            ${plutoChannel("c7", "Cine siete", 7)}, ${plutoChannel("c8", "Anime todo el día", 8)},
            ${plutoChannel("c9", "Crímenes", 9)}, ${plutoChannel("c10", "Suelto", 10)},
            ${plutoChannel("c11", "Oficina", 11, ", \"plutoOfficeOnly\": true")}
        ]}""")
        val lineup = PlutoGuide.lineup(channels, categories)
        val keys = lineup.map { it.key }
        // Novedades gathers others: the first category that maps decides; five a group at most, in Pluto's numbers;
        // the adults' never; one in no group, or the office's, not at all
        assertEquals(listOf("pluto:c1", "pluto:c2", "pluto:c3", "pluto:c4", "pluto:c6", "pluto:c8", "pluto:c9"), keys)
        assertEquals(Group.FILM, lineup.first { it.key == "pluto:c1" }.group)
        assertEquals(Group.ANIME, lineup.first { it.key == "pluto:c8" }.group)
        assertEquals(Group.SERIES, lineup.first { it.key == "pluto:c9" }.group)
        assertEquals("https://images.example.invalid/c1.png", lineup.first().logo)
        assertTrue(lineup.all { it.origin == Origin.PLUTO && it.stream == null })
        assertEquals("c1", PlutoGuide.idOf("pluto:c1"))
        assertNull(PlutoGuide.idOf("tdt:la1"))
        assertNull(PlutoGuide.groupOf("Destacados"))
        assertEquals(Group.KIDS, PlutoGuide.groupOf("Infantil y familia"))
        assertEquals(Group.FILM, PlutoGuide.groupOf("Movies"))
    }

    @Test
    fun plutosTimelines() {
        val timelines = JSONObject("""
            {"data": [{"channelId": "c1", "timelines": [
              {"start": "2026-12-08T20:00:00.000Z", "stop": "2026-12-08T21:30:00.000Z", "title": "El faro invisible",
               "episode": {"name": "El faro invisible", "description": "Un farero que no existe.", "genre": "Drama",
                           "featuredImage": {"path": "https://images.example.invalid/e1.jpg"}}},
              {"start": "2026-12-08T21:30:00.000Z", "stop": "2026-12-08T22:00:00.000Z", "title": "Noches de prueba",
               "episode": {"name": "La primera noche", "genre": "Comedy",
                           "series": {"featuredImage": {"path": "https://images.example.invalid/s1.jpg"}}}},
              {"start": "not a time", "stop": "2026-12-08T23:00:00.000Z", "title": "Roto"}
            ]}]}
        """.trimIndent())
        val programmes = PlutoGuide.programmes(timelines)["pluto:c1"]!!
        assertEquals(listOf("El faro invisible", "Noches de prueba"), programmes.map { it.title })
        assertEquals(1796760000L, programmes[0].start)
        // An episode's name the title holds is none; the series' picture where the episode has none
        assertNull(programmes[0].subtitle)
        assertEquals("La primera noche", programmes[1].subtitle)
        assertEquals(Genre.DRAMA, programmes[0].genre)
        assertEquals(Genre.COMEDY, programmes[1].genre)
        assertEquals("https://images.example.invalid/s1.jpg", programmes[1].art)
        assertEquals("Un farero que no existe.", programmes[0].plot)
        assertEquals("https://images.pluto.tv/x/y.jpg?fit=crop&fm=jpg&q=75&w=352&h=198",
            PlutoGuide.sized("https://images.pluto.tv/x/y.jpg?w=10", 352, 198))
    }

    @Test
    fun favouritesKeptInTheirOrder() {
        val none = Favourites.NONE
        val one = none.toggled("tdt:la1")
        val two = one.toggled("samsung:X1")
        assertTrue("tdt:la1" in two)
        assertEquals(listOf("tdt:la1", "samsung:X1"), two.keys)
        assertEquals(listOf("samsung:X1"), two.toggled("tdt:la1").keys)
        assertEquals(two, Favourites.decode(two.encode()))
        assertEquals(none, Favourites.decode(null))
        assertEquals(none, Favourites.decode("not json"))
        // Keys only, each once
        assertEquals(listOf("tdt:la1"), Favourites.decode("""["tdt:la1", "tdt:la1", "nonsense", 3]""").keys)
    }

    @Test
    fun theLineupAndTheGuideAsKept() {
        val lineup = Lineup.of(1000, mapOf("tdt:la1" to "https://rtvelivestream.rtve.es/t.m3u8"),
            listOf(Channel("samsung:X1", "Naturaleza", Group.NATURE, Origin.SAMSUNG, stream = "https://jmp2.uk/stvp-X1",
                agent = "a/1", logo = "https://l.example.invalid/x.png", tone = 3)),
            listOf(Channel("pluto:p1", "Cine", Group.FILM, Origin.PLUTO)))
        val read = Lineup.read(lineup.write())!!
        assertEquals(lineup.channels, read.channels)
        assertEquals(1000L, read.made)
        assertNull(Lineup.read("{}"))
        assertNull(Lineup.read("nonsense"))
        assertEquals("La 1", read.find("tdt:la1")?.name)

        val nine = 1796760000L
        val guide = Guide(nine, mapOf("tdt:la1" to listOf(Programme(nine, nine + 3600, "Islas", "Uno", "Un plan.", Genre.DOCUMENTARY,
            "https://a.example.invalid/1.jpg"), Programme(nine + 3600, nine + 7200, "Bosques"))))
        val kept = GuideFile.read(GuideFile.write(GuideFile.Kept(guide, mapOf(GuideFile.TDT to nine))))!!
        assertEquals(guide.channels, kept.guide.channels)
        assertEquals(nine, kept.sources[GuideFile.TDT])
        assertNull(GuideFile.read("[]"))

        // Fresh programmes merge in; what ended goes, and channels no longer offered with it
        val fresh = mapOf("tdt:la1" to listOf(Programme(nine + 3600, nine + 5400, "Bosques nuevos")),
            "tdt:gone" to listOf(Programme(nine, nine + 60, "Nada")))
        val merged = GuideFile.merged(guide, fresh, from = nine + 60, to = nine + 4000, offered = setOf("tdt:la1"), made = nine + 60)
        assertEquals(listOf("Islas", "Bosques nuevos"), merged["tdt:la1"].map { it.title })
        assertFalse("tdt:gone" in merged.channels)
        assertEquals(LiveCatalog.BROADCASTERS.first().key, "tdt:la1")
    }
}
