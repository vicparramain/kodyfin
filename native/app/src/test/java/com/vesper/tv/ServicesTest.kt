package com.vesper.tv

import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.TmdbRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mis servicios: which services are the household's, their switches and TMDb's logos. Invented apps and paths. */
class ServicesTest {
    private fun service(key: String) = Services.of(key)!!

    @Test
    fun aServicesAppIsFoundByItsPackageOrItsName() {
        // Invented packages, but Netflix's own
        val installed = mapOf("com.netflix.ninja" to "Netflix", "org.example.flixole" to "FlixOlé",
            "org.example.maxtv" to "HBO Max TV", "org.example.plexamp" to "Plexamp", "org.example.other" to "Movistar Plus+ Kids Club")
        assertEquals("com.netflix.ninja", Services.packageOnTv(service("netflix"), installed))
        // No case, accents or signs in a name, and a short tail
        assertEquals("org.example.flixole", Services.packageOnTv(service("flixole"), installed))
        assertEquals("org.example.maxtv", Services.packageOnTv(service("max"), installed))
        // Another tail is another app
        assertNull(Services.packageOnTv(service("movistar"), installed))
        assertNull(Services.packageOnTv(service("plex"), installed))
        assertNull(Services.packageOnTv(service("disney"), installed))
        assertEquals("movistarplus", Services.plain("Movistar Plus+"))
    }

    @Test
    fun aSwitchWinsOverTheApp() {
        val installed = mapOf("com.netflix.ninja" to "Netflix", "tv.pluto.android" to "Pluto TV")
        assertEquals(setOf("netflix", "pluto"), Services.chosen(emptyMap(), installed))
        val choices = mapOf("pluto" to false, "filmin" to true)
        assertEquals(setOf("netflix", "filmin"), Services.chosen(choices, installed))
    }

    @Test
    fun theSwitchesAreKeptAsText() {
        val choices = mapOf("pluto" to false, "filmin" to true)
        val text = Services.formatChoices(choices + ("gone" to true))
        assertEquals("filmin:1,pluto:0", text)
        assertEquals(choices, Services.parseChoices(text))
        assertEquals(mapOf("netflix" to true), Services.parseChoices("netflix:1,gone:1,max:2,,disney"))
        assertTrue(Services.parseChoices(null).isEmpty())
    }

    @Test
    fun aStoreCountsOnlyWithRentals() {
        assertEquals(listOf(119, 2100, 9), Services.discoverIds(service("prime"), rentals = false))
        assertEquals(listOf(119, 2100, 9, 10), Services.discoverIds(service("prime"), rentals = true))
        // Every provider names one service
        assertEquals(Services.ALL.sumOf { it.providers.size }, Services.serviceOf.size)
    }

    @Test
    fun tmdbsLogosAreReadAndKept() {
        val logos = TmdbRead.providers("""{"results":[{"provider_id":8,"provider_name":"X","logo_path":"/a.png"},
            {"provider_id":1796,"logo_path":null},{"provider_id":0,"logo_path":"/b.png"}]}""")!!
        assertEquals(mapOf(8 to "/a.png"), logos)
        assertNull(TmdbRead.providers("not json"))
        assertEquals("/a.png", Services.logoOf(service("netflix"), mapOf(1796 to "/c.png", 8 to "/a.png").minus(1796)))
        assertEquals("/c.png", Services.logoOf(service("netflix"), mapOf(1796 to "/c.png")))
        val kept = ProviderLogos.decode(ProviderLogos.encode(1765170000, mapOf(8 to "/a.png", 337 to "/d.png")))
        assertEquals(1765170000L to mapOf(8 to "/a.png", 337 to "/d.png"), kept)
        assertNull(ProviderLogos.decode("{}"))
    }
}
