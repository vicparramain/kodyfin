package com.vesper.tv

import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.RadioKept
import com.vesper.tv.music.RadioList
import com.vesper.tv.music.RadioLogo
import com.vesper.tv.music.RadioNow
import com.vesper.tv.music.RadioStream
import com.vesper.tv.music.Station
import com.vesper.tv.music.StationKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Radio en directo (music/Radio.kt): TDTChannels' radio list as read, in the shape it had on 9 December 2026 (countries,
 * ambits, channels with their options), the national stations first, the kept file, when the list is asked again, the
 * logos' sizes and the line a stream's title makes. The list here is invented: its addresses, its logos and all but the
 * national stations' names.
 */
class RadioTest {
    private fun option(format: String, url: String) = JSONObject().put("format", format).put("url", url)
        .put("geo2", JSONObject.NULL).put("res", JSONObject.NULL).put("lang", JSONObject.NULL)

    private fun channel(name: String, logo: String?, vararg options: JSONObject) = JSONObject().put("name", name)
        .put("web", "https://example.org/").put("logo", logo ?: JSONObject.NULL).put("epg_id", JSONObject.NULL)
        .put("options", JSONArray().apply { options.forEach { put(it) } }).put("extra_info", JSONArray())

    private fun ambit(name: String, vararg channels: JSONObject) = JSONObject().put("name", name)
        .put("channels", JSONArray().apply { channels.forEach { put(it) } })

    private fun list(vararg countries: Pair<String, List<JSONObject>>) = JSONObject()
        .put("license", JSONObject().put("source", "https://example.org/source"))
        .put("countries", JSONArray().apply {
            countries.forEach { (name, ambits) -> put(JSONObject().put("name", name).put("ambits", JSONArray().apply { ambits.forEach { put(it) } })) }
        })
        .put("updated", 1796500000)

    private val sample = list(
        "Spain" to listOf(
            ambit("Populares",
                channel("Radio Ficticia", "https://graph.facebook.com/radioficticia/picture?width=200&height=200",
                    option("mp3", "https://stream.example.org/ficticia.mp3")),
                channel("Onda Cero", "https://graph.facebook.com/ondacero-inventada/picture?width=200&height=200",
                    option("aac", "https://redirect.example.org/oc.aac"), option("m3u8", "https://hls.example.org/oc/master.m3u8")),
                channel("Cadena SER", "https://pbs.twimg.com/profile_images/1/ser_200x200.jpg",
                    option("aac", "https://redirect.example.org/ser.aac"), option("mp3", "https://redirect.example.org/ser.mp3")),
                channel("Radio Nacional", "https://graph.facebook.com/rne-inventada/picture?width=200&height=200",
                    option("m3u8", "https://hls.example.org/rne/main.m3u8")),
                channel("Solo HTTP FM", "https://example.org/solo.png", option("mp3", "http://plain.example.org/solo.mp3")),
            ),
            ambit("Musicales",
                channel("Radio 3 RNE", null, option("m3u8", "https://hls.example.org/r3/main.m3u8")),
                channel("LOS40", "https://graph.facebook.com/los40-inventada/picture?width=200&height=200",
                    option("aac", "https://redirect.example.org/los40.aac"), option("mp3", "http://plain.example.org/los40.mp3"),
                    option("mp3", "https://redirect.example.org/los40.mp3"), option("aac", "https://redirect.example.org/los40.aac")),
                channel("Música Inventada", "https://example.org/inventada.png",
                    option("stream", "https://stream.example.org/inventada.pls"), option("stream", "https://stream.example.org:8443/inventada")),
            ),
            ambit("Deportivas", channel("Gol Radio Inventada", "https://example.org/gol.png", option("stream", "https://gol.example.org/live"))),
            ambit("Andalucía",
                channel("Radio Nacional Andalucía", "https://example.org/rne-and.png", option("stream", "https://dispatch.example.org/rne1/and/mp3/high")),
                channel("Onda Inventada Sur", "http://example.org/sur.png", option("mp3", "https://sur.example.org/live.mp3")),
            ),
        ),
        "International" to listOf(ambit("Internacional", channel("World Radio Inventada", "https://example.org/w.png",
            option("mp3", "https://world.example.org/live.mp3")))),
    )

    @Test
    fun theNationalStationsComeFirstThenTheRestAsListed() {
        val stations = RadioList.stations(sample)
        assertEquals(listOf("Radio Nacional", "Radio 3 RNE", "Cadena SER", "Onda Cero", "LOS40",
            "Radio Ficticia", "Música Inventada", "Gol Radio Inventada", "Radio Nacional Andalucía", "Onda Inventada Sur"),
            stations.map { it.title })
        assertEquals(List(5) { StationKind.NATIONAL } + listOf(StationKind.TALK, StationKind.MUSIC, StationKind.SPORTS,
            StationKind.REGIONAL, StationKind.REGIONAL), stations.map { it.kind })
        // Only the autonomous communities' stations carry their region
        assertEquals(listOf(null, null, null, null, null, null, null, null, "Andalucía", "Andalucía"), stations.map { it.region })
        assertEquals(listOf("radio-nacional", "radio-3-rne", "cadena-ser", "onda-cero", "los40", "radio-ficticia",
            "musica-inventada", "gol-radio-inventada", "radio-nacional-andalucia", "onda-inventada-sur"), stations.map { it.id })
    }

    @Test
    fun onlyHttpsStreamsEachOnceInTheListsOrder() {
        val stations = RadioList.stations(sample).associateBy { it.title }
        // No HTTPS stream: not offered at all; another country's stations neither
        assertFalse("Solo HTTP FM" in stations)
        assertFalse("World Radio Inventada" in stations)
        assertEquals(listOf(RadioStream("https://redirect.example.org/los40.aac", false), RadioStream("https://redirect.example.org/los40.mp3", false)),
            stations.getValue("LOS40").streams)
        assertEquals(listOf(RadioStream("https://redirect.example.org/oc.aac", false), RadioStream("https://hls.example.org/oc/master.m3u8", true)),
            stations.getValue("Onda Cero").streams)
        assertTrue(stations.getValue("Radio Nacional").streams.single().hls)
        // A playlist Media3 cannot open (.pls) gives way to the station's plain stream
        assertEquals(listOf(RadioStream("https://stream.example.org:8443/inventada", false)), stations.getValue("Música Inventada").streams)
        // A logo over plain http is left out (Vesper sends none); one missing stays missing
        assertNull(stations.getValue("Onda Inventada Sur").cover)
        assertNull(stations.getValue("Radio 3 RNE").cover)
        assertEquals("https://example.org/rne-and.png", stations.getValue("Radio Nacional Andalucía").cover)
    }

    @Test
    fun theSameNameTwiceGetsTwoIdsAndOneNationalPlace() {
        val twice = list("Spain" to listOf(
            ambit("Populares", channel("COPE", null, option("mp3", "https://a.example.org/cope.mp3"))),
            ambit("Murcia", channel("COPE", null, option("mp3", "https://b.example.org/cope.mp3")))))
        val stations = RadioList.stations(twice)
        assertEquals(listOf("cope", "cope-2"), stations.map { it.id })
        assertEquals(listOf(StationKind.NATIONAL, StationKind.REGIONAL), stations.map { it.kind })
        assertEquals("Murcia", stations[1].region)
    }

    @Test
    fun aListOfAnotherShapeGivesNothing() {
        assertTrue(RadioList.stations(JSONObject()).isEmpty())
        assertTrue(RadioList.stations(JSONObject().put("countries", JSONArray().put(JSONObject().put("name", "Spain")))).isEmpty())
    }

    @Test
    fun theKeptListReadsAsWritten() {
        val stations = RadioList.stations(sample)
        val kept = RadioKept(1_000L, 2_000L, stations)
        val read = RadioKept.read(kept.write())!!
        assertEquals(1_000L, read.made)
        assertEquals(2_000L, read.tried)
        assertEquals(stations, read.stations)
        assertNull(RadioKept.read("not json"))
        assertNull(RadioKept.read(null))
        // A station without a stream it can play, or of a kind this Vesper lacks, is left out
        val odd = JSONObject().put("made", 1).put("tried", 1).put("stations", JSONArray()
            .put(JSONObject().put("id", "a").put("name", "A").put("kind", "SATELLITE").put("streams", JSONArray()
                .put(JSONObject().put("url", "https://a.example.org/a.mp3"))))
            .put(JSONObject().put("id", "b").put("name", "B").put("kind", "MUSIC").put("streams", JSONArray()
                .put(JSONObject().put("url", "http://b.example.org/b.mp3"))))
            .put(JSONObject().put("id", "c").put("name", "C").put("kind", "MUSIC").put("streams", JSONArray()
                .put(JSONObject().put("url", "https://c.example.org/c.m3u8").put("hls", true)))))
        assertEquals(listOf(Station("c", "C", null, StationKind.MUSIC, null, listOf(RadioStream("https://c.example.org/c.m3u8", true)))),
            RadioKept.read(odd.toString())!!.stations)
    }

    @Test
    fun theListIsAskedAtMostOnceADay() {
        val day = RadioKept.DAY_MS
        val hour = RadioKept.HOUR_MS
        val now = 100 * day
        // Never asked: at once
        assertTrue(RadioKept.due(0, 0, now))
        // Kept today: not again
        assertFalse(RadioKept.due(now - hour, now - hour, now))
        // A day old: again
        assertTrue(RadioKept.due(now - day, now - day, now))
        // A day old, but a try failed an hour ago: a day after that try
        assertFalse(RadioKept.due(now - 2 * day, now - hour, now))
        assertTrue(RadioKept.due(now - 2 * day, now - day, now))
        // None kept and a try failed: an hour later
        assertFalse(RadioKept.due(0, now - 30 * 60_000L, now))
        assertTrue(RadioKept.due(0, now - hour, now))
        // A clock that went back: at once
        assertTrue(RadioKept.due(now + hour, now + hour, now))
    }

    @Test
    fun logosAreAskedAtTheirDrawnSize() {
        assertEquals("https://graph.facebook.com/x/picture?width=260&height=260",
            RadioLogo.sized("https://graph.facebook.com/x/picture?width=200&height=200", 260))
        assertEquals("https://graph.facebook.com/x/picture?width=544&height=544",
            MusicParse.sized("https://graph.facebook.com/x/picture?width=200&height=200", 544))
        // Facebook's least and most
        assertEquals("https://graph.facebook.com/x/picture?width=48&height=48",
            RadioLogo.sized("https://graph.facebook.com/x/picture?width=200&height=200", 20))
        assertEquals("https://pbs.twimg.com/profile_images/1/a_400x400.jpg",
            MusicParse.sized("https://pbs.twimg.com/profile_images/1/a_200x200.jpg", 260))
        assertEquals("https://pbs.twimg.com/profile_images/1/a_200x200.jpg",
            MusicParse.sized("https://pbs.twimg.com/profile_images/1/a_200x200.jpg", 120))
        // Any other logo as it is, and YouTube Music's covers as before
        assertEquals("https://example.org/logo.png", MusicParse.sized("https://example.org/logo.png", 260))
        assertEquals("https://lh3.googleusercontent.com/abc=w260-h260-l90-rj",
            MusicParse.sized("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", 260))
    }

    @Test
    fun whatAStreamSaysBecomesALine() {
        // ICY's StreamTitle as the stream writes it
        assertEquals("Artista Inventada - Canción Inventada", RadioNow.line("Artista Inventada - Canción Inventada", null, "Radio Ficticia"))
        assertEquals("Artista Inventada - Canción", RadioNow.line("  Artista Inventada  -   Canción ", null, "Radio Ficticia"))
        // StreamTheWorld's and iHeart's way
        assertEquals("Grupo Inventado - Tema Inventado", RadioNow.line(
            "Grupo Inventado - text=\"Tema Inventado\" song_spot=\"M\" MediaBaseId=\"123\" length=\"00:03:30\"", null, "Radio Ficticia"))
        // An HLS stream's ID3 title and artist
        assertEquals("Grupo Inventado - Tema Inventado", RadioNow.line("Tema Inventado", "Grupo Inventado", "Radio Ficticia"))
        // Half a title: what there is
        assertEquals("Artista Inventada", RadioNow.line("Artista Inventada - ", null, "Radio Ficticia"))
        assertEquals("Canción Inventada", RadioNow.line(" - Canción Inventada", null, "Radio Ficticia"))
        // Nothing worth a line
        assertNull(RadioNow.line(null, null, "Radio Ficticia"))
        assertNull(RadioNow.line("   ", null, "Radio Ficticia"))
        assertNull(RadioNow.line(" - ", null, "Radio Ficticia"))
        assertNull(RadioNow.line("RADIO FICTICIA", null, "Radio Ficticia"))
        assertNull(RadioNow.line("https://radioficticia.example.org", null, "Radio Ficticia"))
        assertNull(RadioNow.line("Unknown", null, "Radio Ficticia"))
    }
}
