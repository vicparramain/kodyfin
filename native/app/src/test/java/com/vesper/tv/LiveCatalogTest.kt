package com.vesper.tv

import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Group
import com.vesper.tv.live.GuideSource
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.Lineup
import com.vesper.tv.live.Origin
import com.vesper.tv.youtube.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The channels Vesper offers: chosen by hand, each once, each in a group of its own, the apps' only with their app. */
class LiveCatalogTest {
    @Test
    fun everyChannelIsChosenOnceAndInAGroup() {
        val keys = LiveCatalog.BROADCASTERS.map { it.key } + LiveCatalog.APPS.map { it.key } + LiveCatalog.ON_YOUTUBE.map { it.key }
        assertEquals("a key twice", keys.size, keys.toSet().size)
        assertEquals("a TDTChannels name twice", LiveCatalog.BROADCASTERS.size, LiveCatalog.BROADCASTERS.map { it.listed }.toSet().size)
        assertEquals("a name twice", LiveCatalog.BROADCASTERS.size, LiveCatalog.BROADCASTERS.map { it.name }.toSet().size)
        assertTrue(LiveCatalog.BROADCASTERS.all { it.key.startsWith("tdt:") && it.hosts.isNotEmpty() })
        assertTrue(LiveCatalog.APPS.all { it.key.startsWith("app:") && (it.packages.isNotEmpty() || it.labels.isNotEmpty()) })
        assertTrue(LiveCatalog.ON_YOUTUBE.all { it.key.startsWith("yt:") && it.link.startsWith("https://www.youtube.com/channel/") &&
            it.link.endsWith("/live") })
        val samsung = LiveCatalog.SAMSUNG.map { it.id }
        assertEquals("a Samsung channel twice", samsung.size, samsung.toSet().size)
        // Favoritos is the household's own: no channel is filed there
        assertTrue((LiveCatalog.BROADCASTERS.map { it.group } + LiveCatalog.APPS.map { it.group } + LiveCatalog.SAMSUNG.map { it.group } +
            LiveCatalog.ON_YOUTUBE.map { it.group }).none { it == Group.FAVOURITES })
        assertTrue(LiveCatalog.PLUTO_GROUPS.none { it.second == Group.FAVOURITES })
        // Every key in the order is a channel of the table
        assertTrue(LiveCatalog.ORDER.all { it in keys })
        assertTrue(LiveCatalog.BROADCASTERS.all { it.tone in 0 until LiveCatalog.TONES } && LiveCatalog.APPS.all { it.tone in 0 until LiveCatalog.TONES } &&
            LiveCatalog.ON_YOUTUBE.all { it.tone in 0 until LiveCatalog.TONES })
    }

    @Test
    fun theGuidesNameTheirChannels() {
        val tdt = LiveCatalog.guideIds(GuideSource.TDT)
        assertEquals("tdt:la1", tdt["La1.TV"])
        assertEquals("app:telecinco", tdt["Telecinco.TV"])
        assertEquals("yt:laseptima", tdt["LaSeptima.TV"])
        // Atresmedia's only in dobleM's
        val doblem = LiveCatalog.guideIds(GuideSource.DOBLEM)
        assertEquals("app:antena3", doblem["Antena 3 HD"])
        assertEquals(6, doblem.size)
        assertTrue(doblem.values.none { it in tdt.values })
        assertEquals("samsung:ES3200001F1", LiveCatalog.guideIds(GuideSource.SAMSUNG)["ES3200001F1"])
    }

    @Test
    fun anAppChannelNeedsItsAppOnTheTv() {
        val antena3 = LiveCatalog.APPS.first { it.key == "app:antena3" }
        val telecinco = LiveCatalog.APPS.first { it.key == "app:telecinco" }
        val aragon = LiveCatalog.APPS.first { it.key == "app:aragontv" }
        assertEquals("com.antena3.atresplayer.tv", LiveCatalog.appOnTv(antena3, mapOf("com.antena3.atresplayer.tv" to "atresplayer")))
        // By its name, case and accents aside, with a tail such as TV
        assertEquals("es.example.infinity", LiveCatalog.appOnTv(telecinco, mapOf("es.example.infinity" to "Mediaset Infinity TV")))
        assertEquals("es.example.aragon", LiveCatalog.appOnTv(aragon, mapOf("es.example.aragon" to "Aragon Play")))
        // Not another app that only starts the same
        assertNull(LiveCatalog.appOnTv(telecinco, mapOf("es.example.other" to "Mediaset Infinity Kids Club")))
        assertNull(LiveCatalog.appOnTv(antena3, emptyMap()))
    }

    @Test
    fun directoListsTheKeptAndTheInstalledAppsGroupByGroup() {
        val lineup = Lineup.of(1000, mapOf("tdt:24h" to "https://ztnr.rtve.es/a.m3u8", "tdt:la1" to "https://rtvelivestream.rtve.es/b.m3u8"),
            samsung = listOf(Channel("samsung:X1", "Noticias del mundo", Group.NEWS, Origin.SAMSUNG, stream = "https://jmp2.uk/stvp-X1")),
            pluto = listOf(Channel("pluto:p1", "Cine de acción", Group.FILM, Origin.PLUTO)))
        val offered = LiveChannels.offered(lineup, mapOf("com.antena3.atresplayer.tv" to "atresplayer"))
        val keys = offered.map { it.key }
        // La 1 before Antena 3 in Generalistas, La Séptima right after laSexta; 24h's group before Cine's; Samsung's after
        // the broadcasters' in their group. An app's channel shows without its app too (Telecinco), its Play Store page then
        assertEquals(listOf("tdt:la1", "app:antena3", "app:cuatro", "app:telecinco", "app:lasexta", "yt:laseptima", "tdt:24h",
            "samsung:X1"), keys.take(8))
        assertTrue("app:neox" in keys)
        val telecinco = offered.first { it.key == "app:telecinco" }
        assertNull(telecinco.app)
        assertEquals("Mediaset Infinity", telecinco.storeName)
        assertEquals("market://details?id=tv.accedo.mitele_xdk", telecinco.storeLink)
        // La Séptima plays in Vesper from its YouTube live: no app to install for it
        val septima = offered.first { it.key == "yt:laseptima" }
        assertEquals(Group.GENERAL, septima.group)
        assertNull(septima.storeLink)
        assertTrue(keys.indexOf("pluto:p1") > keys.indexOf("samsung:X1"))
        val atres = offered.first { it.key == "app:antena3" }
        assertEquals(Origin.APP, atres.origin)
        assertEquals("com.antena3.atresplayer.tv", atres.app)
        // Atresplayer opens on the channel's live page (its /directos/ links)
        assertEquals("https://www.atresplayer.com/directos/antena3/", atres.link)
        assertNull(atres.storeLink)
        // The broadcasters go to 50 Hz before their first frame
        assertEquals(50f, offered.first { it.key == "tdt:la1" }.fps)
        assertEquals(0f, offered.first { it.key == "samsung:X1" }.fps)
    }

    /**
     * La Séptima airs on YouTube live: Vesper plays it as any channel, offered with no app on the TV, YouTube's app and its
     * live page kept for when its live cannot be had; no channel of an app's is YouTube's any more.
     */
    @Test
    fun laSeptimaPlaysInVesperFromYouTubeLive() {
        val lineup = Lineup.of(1000, mapOf("tdt:la1" to "https://rtvelivestream.rtve.es/b.m3u8"), emptyList(), emptyList())
        val offered = LiveChannels.offered(lineup, installed = emptyMap())
        val septima = offered.first { it.key == "yt:laseptima" }
        assertEquals(Origin.YOUTUBE, septima.origin)
        assertEquals(Group.GENERAL, septima.group)
        assertEquals(LiveCatalog.YOUTUBE, septima.app)
        assertEquals("https://www.youtube.com/channel/UCOCGPFW1UqPP9zdol7vEK1A/live", septima.link)
        // Among the general channels, right after laSexta (the user, 8 December 2026)
        assertEquals(offered.indexOfFirst { it.key == "app:lasexta" } + 1, offered.indexOf(septima))
        assertTrue(LiveCatalog.APPS.none { LiveCatalog.YOUTUBE in it.packages })
        // Its live page names the video it plays now in its canonical address; a channel not live names itself
        assertEquals("liveInvent1", YouTube.liveVideoIn("<head><title>La Séptima</title>" +
            "<link rel=\"canonical\" href=\"https://www.youtube.com/watch?v=liveInvent1\"><meta name=\"x\"></head>"))
        assertNull(YouTube.liveVideoIn("<link rel=\"canonical\" href=\"https://www.youtube.com/channel/UCinventadoSeptima000000\">"))
        assertNull(YouTube.liveVideoIn(""))
    }

    @Test
    fun favouritesComeFirst() {
        val channels = listOf(
            Channel("tdt:la1", "La 1", Group.GENERAL, Origin.BROADCASTER),
            Channel("tdt:24h", "24h", Group.NEWS, Origin.BROADCASTER),
            Channel("pluto:p1", "Cine", Group.FILM, Origin.PLUTO),
        )
        val none = LiveChannels.rows(channels, Favourites.NONE)
        assertEquals(listOf(Group.GENERAL, Group.NEWS, Group.FILM), none.map { it.first })
        val marked = Favourites(listOf("pluto:p1", "tdt:24h"))
        val rows = LiveChannels.rows(channels, marked)
        assertEquals(Group.FAVOURITES, rows.first().first)
        // In Directo's order, not the marking's
        assertEquals(listOf("tdt:24h", "pluto:p1"), rows.first().second.map { it.key })
        assertEquals(listOf("tdt:24h", "pluto:p1", "tdt:la1"), LiveChannels.favouritesFirst(channels, marked).map { it.key })
        // A favourite no longer offered is no card
        assertFalse(LiveChannels.rows(channels.take(1), marked).any { it.first == Group.FAVOURITES })
    }

    @Test
    fun aChannelsLettersAreShort() {
        assertEquals("24h", LiveCatalog.letters("24h"))
        assertEquals("NDM", LiveCatalog.letters("Noticias del mundo"))
        assertEquals("Tele", LiveCatalog.letters("Teledeporte"))
        assertEquals(LiveCatalog.toneOf("pluto:abc"), LiveCatalog.toneOf("pluto:abc"))
        assertTrue(LiveCatalog.toneOf("pluto:abc") in 0 until LiveCatalog.TONES)
    }
}
