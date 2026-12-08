package com.vesper.tv

import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.TdtList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** TDTChannels' list read for the chosen channels alone, each on its own hosts (an invented list, its shape TDTChannels'). */
class TdtListTest {
    private val list = JSONObject("""
        {"license": "x", "countries": [
          {"name": "Portugal", "ambits": [{"name": "Generalistas", "channels": [
            {"name": "La 1", "options": [{"format": "m3u8", "url": "https://rtvelivestream.rtve.es/elsewhere/la1.m3u8"}]}]}]},
          {"name": "Spain", "ambits": [
            {"name": "Generalistas", "channels": [
              {"name": "La 1", "epg_id": "La1.TV", "options": [
                {"format": "youtube", "url": "https://www.youtube.com/watch?v=abc"},
                {"format": "m3u8", "url": "https://stream.example.invalid/la1.m3u8"},
                {"format": "m3u8", "url": "https://rtvelivestream.rtve.es/test/la1/main.m3u8"}]},
              {"name": "Otro canal", "options": [{"format": "m3u8", "url": "https://rtvelivestream.rtve.es/test/otro.m3u8"}]},
              {"name": "TRECE", "options": [{"format": "m3u8", "url": "http://play.cdn.enetres.net/test/trece.m3u8"}]},
              {"name": "La 2 HD", "options": [{"format": "m3u8", "url": "https://rtvelivestream.rtve.es/test/la2.m3u8"}]}]},
            {"name": "Informativos", "channels": [
              {"name": "24h", "options": [
                {"format": "m3u8", "url": "https://rtvelivestream.rtve.es/test/24h.m3u8"},
                {"format": "m3u8", "url": "https://ztnr.rtve.es/test/24h.m3u8"}]}]},
            {"name": "Cataluña", "channels": [
              {"name": "3CatInfo", "options": [{"format": "m3u8", "url": "https://directes-tv-int.3catdirectes.cat/test/324.m3u8"}]}]}
          ]}
        ]}
    """.trimIndent())

    @Test
    fun eachChosenChannelOnItsFirstHost() {
        val streams = TdtList.streams(list)
        // The first host of its list wins, wherever the list puts it
        assertEquals("https://rtvelivestream.rtve.es/test/la1/main.m3u8", streams["tdt:la1"])
        assertEquals("https://ztnr.rtve.es/test/24h.m3u8", streams["tdt:24h"])
        // Its second host where the first is missing
        assertEquals("https://directes-tv-int.3catdirectes.cat/test/324.m3u8", streams["tdt:3catinfo"])
    }

    @Test
    fun nothingElseComesIn() {
        val streams = TdtList.streams(list)
        // A channel nobody chose, one renamed ("La 2 HD"), one over plain HTTP, and Portugal's are left out
        assertEquals(setOf("tdt:la1", "tdt:24h", "tdt:3catinfo"), streams.keys)
        assertFalse(streams.values.any { "elsewhere" in it || "otro" in it || "example" in it })
        assertEquals(emptyMap<String, String>(), TdtList.streams(JSONObject("{}")))
        assertEquals(3, LiveCatalog.BROADCASTERS.count { it.key in streams })
    }
}
